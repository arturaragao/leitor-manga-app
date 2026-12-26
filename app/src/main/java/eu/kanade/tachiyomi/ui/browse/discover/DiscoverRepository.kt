package eu.kanade.tachiyomi.ui.browse.discover

import android.app.Application
import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.await
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.util.lang.withIOContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

// KMK -->
@Immutable
@Serializable
data class DiscoverMedia(
    val id: Int,
    /** Melhor título: english -> romaji -> native. */
    val title: String,
    val coverUrl: String?,
    val averageScore: Int?,
    val popularity: Int,
    val countryOfOrigin: String?,
    val genres: List<String>,
    val tags: List<String> = emptyList(),
    val titleEnglish: String? = null,
    val titleRomaji: String? = null,
    val titleNative: String? = null,
    val description: String? = null,
    val status: String? = null,
    val chapters: Int? = null,
    val startYear: Int? = null,
    val bannerUrl: String? = null,
    val isAdult: Boolean = false,
    /** "Porque você leu X" (só Para você; nunca vai para o disco). */
    val because: String? = null,
    // Artur: sinônimos do AniList (ex.: "SSS-Class Suicide Hunter") para achar a obra nas extensões
    val synonyms: List<String> = emptyList(),
)

enum class DiscoverSort(val apiValue: String) {
    TRENDING("TRENDING_DESC"),
    TOP_RATED("SCORE_DESC"),
    POPULAR("POPULARITY_DESC"),
    UPDATED("UPDATED_AT_DESC"),
    NEWEST("START_DATE_DESC"),
    TITLE("TITLE_ENGLISH"),
}

/** Presets do Descobrir. Generos compostos (Romance KR, Isekai & Vilas...) agora sao generos da taxonomia. sort == null => consulta propria (Similares). */
enum class DiscoverPreset(val sort: DiscoverSort?) {
    TRENDING(DiscoverSort.TRENDING),
    TOP(DiscoverSort.TOP_RATED),
    POPULAR(DiscoverSort.POPULAR),
    FOR_YOU(DiscoverSort.TOP_RATED),
    SIMILAR(null),
}

/** Filtros escolhidos na folha; sobrescrevem o preset. */
@Immutable
data class DiscoverFilters(
    val sort: DiscoverSort? = null,
    val country: String? = null,
    val status: String? = null,
    val genres: Set<String> = emptySet(),
    val tags: Set<String> = emptySet(),
    /** Ids de DiscoverTaxonomy.GENRES escolhidos na folha. */
    val genreIds: Set<String> = emptySet(),
) {
    /** Ao sair do modo privado: tira só o que é privado (temas públicos e gêneros comuns ficam). */
    fun withoutAdult(): DiscoverFilters = copy(
        tags = DiscoverLogic.publicOnly(tags, DiscoverLogic.TAGS),
        genreIds = genreIds - DiscoverTaxonomy.ADULT_GENRE_IDS,
    )
}

/** Variáveis finais da consulta de catálogo. */
@Immutable
data class FeedParams(
    val sort: DiscoverSort,
    val country: String? = null,
    val status: String? = null,
    val genres: Set<String> = emptySet(),
    /** Temas em E (tag_in do AniList exige todos). */
    val tags: Set<String> = emptySet(),
    /** Temas em OU (gênero composto "qualquer"): uma consulta por tema, resultados unidos. */
    val anyTags: Set<String> = emptySet(),
)

@Immutable
@Serializable
data class DiscoverFeedPage(
    val items: List<DiscoverMedia>,
    val hasNextPage: Boolean,
    /** "Para você": alguma consulta de gênero falhou (429/erro) e o resultado está incompleto. */
    val partial: Boolean = false,
)

enum class DiscoverErrorKind { NO_INTERNET, RATE_LIMIT, OTHER }

@Immutable
data class DiscoverError(val kind: DiscoverErrorKind, val detail: String?)

class CachedFeed(val page: DiscoverFeedPage, val fresh: Boolean)

/** Obra da biblioteca/histórico reduzida ao que importa para o gosto (Para você). */
class LibraryTaste(
    val title: String,
    /** Gêneros e tags que a fonte informou. */
    val names: List<String>,
    val readCount: Long,
    /** Última leitura em ms (0 = nunca). */
    val lastRead: Long,
    val inCategory: Boolean,
)

@Immutable
class TasteEntry(val title: String, val names: Set<String>, val weight: Double, val read: Long)

/** Perfil de gosto: peso 0..1 por gênero/tag (nomes do AniList) + obras ordenadas por peso. */
@Immutable
class TasteProfile(val weights: Map<String, Double>, val entries: List<TasteEntry>) {
    /** Obras mais lidas/recentes: ponto de partida das recomendações do AniList. */
    fun seeds(n: Int): List<String> = entries.filter { it.read > 0 }.ifEmpty { entries }.take(n).map { it.title }

    fun top(n: Int, among: Set<String>): List<String> = weights.entries
        .filter { it.key in among }
        .sortedByDescending { it.value }
        .take(n)
        .map { it.key }

    /** Muda quando o gosto muda: entra na chave do cache de 12 h. */
    val signature: String = entries.take(8).joinToString("|") { it.title + ":" + it.read }
}

/** Funções puras do Descobrir (testáveis sem rede). */
object DiscoverLogic {
    /** Generos publicos conhecidos (da taxonomia; Ecchi e so do modo privado). */
    val GENRES: List<String> = DiscoverTaxonomy.GENRES.flatMap { it.genres }.distinct().filter { it != "Ecchi" }

    /** Temas publicos conhecidos (da taxonomia). */
    val TAGS: List<String> = (DiscoverTaxonomy.THEMES.map { it.tag } + DiscoverTaxonomy.GENRES.flatMap { it.tags }).distinct()

    private val ADULT_GENRES = listOf("Ecchi", "Hentai")

    /** Nomes (gênero ou tag) tratados como adultos fora do modo privado (igual ao web). */
    private val ADULT_NAMES = setOf("hentai", "ecchi", "smut", "erotica", "adult", "gore")

    fun feedParams(preset: DiscoverPreset, filters: DiscoverFilters): FeedParams {
        val defs = filters.genreIds.mapNotNull { DiscoverTaxonomy.genreById[it] }
        return FeedParams(
            sort = filters.sort ?: preset.sort ?: DiscoverSort.POPULAR,
            country = filters.country ?: defs.firstNotNullOfOrNull { it.country },
            status = filters.status,
            genres = filters.genres + defs.flatMap { it.genres },
            tags = filters.tags,
            anyTags = defs.flatMap { it.tags }.toSet(),
        )
    }

    /** Minúsculas, sem acento e só letras/dígitos. */
    fun normalizeTitle(raw: String?): String {
        val decomposed = Normalizer.normalize(raw.orEmpty(), Normalizer.Form.NFD)
        return buildString {
            decomposed.forEach { c ->
                if (c.category != CharCategory.NON_SPACING_MARK && c.isLetterOrDigit()) {
                    append(c.lowercaseChar())
                }
            }
        }
    }

    // Artur -->
    /** "950", "1,2 mil", "12 mil", "1,5 mi" (contagens curtas nos cards). */
    fun abreviarQuantidade(n: Int): String {
        fun umaCasa(v: Double): String {
            val arred = Math.round(v * 10) / 10.0
            return if (arred % 1.0 == 0.0) arred.toLong().toString() else arred.toString().replace('.', ',')
        }
        return when {
            n >= 1_000_000 -> "${umaCasa(n / 1_000_000.0)} mi"
            n >= 10_000 -> "${n / 1_000} mil"
            n >= 1_000 -> "${umaCasa(n / 1_000.0)} mil"
            else -> n.toString()
        }
    }
    // Artur <--

    fun titleKeys(media: DiscoverMedia): Set<String> =
        listOf(media.title, media.titleEnglish, media.titleRomaji, media.titleNative)
            .map { normalizeTitle(it) }
            .filter { it.isNotEmpty() }
            .toSet()

    fun isInLibrary(media: DiscoverMedia, libraryTitles: Set<String>): Boolean =
        libraryTitles.isNotEmpty() && titleKeys(media).any { it in libraryTitles }

    // KMK -->
    /**
     * Artur: termo para a Busca Global nas fontes (inglês -> romaji -> título) e os outros nomes como alternativas
     * (sem repetir pelo título normalizado).
     */
    fun termosBuscaFontes(media: DiscoverMedia): Pair<String, List<String>> {
        val nomes = listOfNotNull(media.titleEnglish, media.titleRomaji, media.title, media.titleNative)
            .map { it.trim() }
            .filter { normalizeTitle(it).isNotEmpty() }
            .distinctBy { normalizeTitle(it) }
        val termo = nomes.firstOrNull() ?: media.title
        return termo to nomes.drop(1)
    }
    // KMK <--

    /** Id da obra na biblioteca (mapa título normalizado -> id) ou null. */
    fun findInLibrary(media: DiscoverMedia, library: Map<String, Long>): Long? =
        titleKeys(media).firstNotNullOfOrNull { library[it] }

    /** Filtro de segurança no cliente: adulto/bloqueados. */
    fun isAllowed(
        media: DiscoverMedia,
        allowAdult: Boolean,
        blockedGenres: Set<String>,
        blockedTags: Set<String>,
    ): Boolean {
        if (!allowAdult) {
            if (media.isAdult) return false
            if (media.genres.any { it.lowercase() in ADULT_NAMES }) return false
            if (media.tags.any { it.lowercase() in ADULT_NAMES }) return false
        }
        if (blockedGenres.isNotEmpty() && media.genres.any { g -> blockedGenres.any { it.equals(g, ignoreCase = true) } }) {
            return false
        }
        if (blockedTags.isNotEmpty() && media.tags.any { t -> blockedTags.any { it.equals(t, ignoreCase = true) } }) {
            return false
        }
        return true
    }

    fun filterAllowed(
        items: List<DiscoverMedia>,
        allowAdult: Boolean,
        blockedGenres: Set<String>,
        blockedTags: Set<String>,
    ): List<DiscoverMedia> = items
        .filter { isAllowed(it, allowAdult, blockedGenres, blockedTags) }
        .distinctBy { it.id }

    /** "Para você": junta consultas de 1 gênero (OR), sem repetir id, fora da biblioteca, por nota. */
    fun mergeByScore(
        lists: List<List<DiscoverMedia>>,
        libraryTitles: Set<String>,
        limit: Int,
    ): List<DiscoverMedia> = lists.flatten()
        .distinctBy { it.id }
        .filterNot { isInLibrary(it, libraryTitles) }
        .sortedByDescending { it.averageScore ?: -1 }
        .take(limit)

    /** Gêneros mais frequentes da biblioteca (só os que o AniList conhece); sem dado = Romance + Fantasy. */
    fun forYouGenres(
        libraryGenres: List<String>,
        excluded: Set<String>,
        allowAdult: Boolean,
        n: Int = 3,
    ): List<String> {
        val canon = (GENRES + if (allowAdult) ADULT_GENRES else emptyList()).associateBy { it.lowercase() }
        val top = libraryGenres
            .mapNotNull { canon[it.trim().lowercase()] }
            .filter { g -> excluded.none { it.equals(g, ignoreCase = true) } }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(n)
            .map { it.key }
        return top.ifEmpty { listOf("Romance", "Fantasy") }
    }

    /** Nome em minúsculas (inglês ou rótulo PT) -> nome canônico do AniList. */
    private fun knownNames(allowAdult: Boolean): Map<String, String> {
        val known = HashMap<String, String>()
        (GENRES + TAGS + if (allowAdult) ADULT_GENRES else emptyList()).forEach { known[it.lowercase()] = it }
        DiscoverTaxonomy.THEMES.forEach { known[it.label.lowercase()] = it.tag }
        DiscoverTaxonomy.GENRES
            .filter { it.genres.size == 1 && it.tags.isEmpty() && it.country == null }
            .filter { allowAdult || it.id !in DiscoverTaxonomy.ADULT_GENRE_IDS }
            .forEach { known[it.label.lowercase()] = it.genres[0] }
        if (!allowAdult) ADULT_NAMES.forEach { known.remove(it) }
        return known
    }

    /** Peso de uma obra: capítulos lidos (log) x recência (meia-vida de 120 dias) x categoria. */
    fun entryWeight(e: LibraryTaste, nowMs: Long): Double {
        val read = ln(1.0 + e.readCount.coerceAtLeast(0L).toDouble())
        val ageDays = if (e.lastRead <= 0L) 365.0 else (nowMs - e.lastRead).coerceAtLeast(0L) / 86_400_000.0
        val recency = 0.5.pow(ageDays / 120.0)
        return (0.5 + read) * (0.25 + 0.75 * recency) * (if (e.inCategory) 1.25 else 1.0)
    }

    fun buildTaste(library: List<LibraryTaste>, nowMs: Long, allowAdult: Boolean): TasteProfile {
        val known = knownNames(allowAdult)
        val entries = library.map { e ->
            val names = e.names.mapNotNull { known[it.trim().lowercase()] }.toSet()
            TasteEntry(e.title, names, entryWeight(e, nowMs), e.readCount)
        }.filter { it.names.isNotEmpty() } // obra só com gênero adulto/oculto não vira semente
            .sortedByDescending { it.weight }
        val sums = HashMap<String, Double>()
        entries.forEach { en -> en.names.forEach { n -> sums[n] = (sums[n] ?: 0.0) + en.weight } }
        val max = sums.values.maxOrNull() ?: 1.0
        return TasteProfile(sums.mapValues { it.value / max }, entries)
    }

    fun affinity(media: DiscoverMedia, profile: TasteProfile): Double {
        val names = (media.genres + media.tags).distinct()
        if (names.isEmpty()) return 0.0
        return names.sumOf { profile.weights[it] ?: 0.0 } / sqrt(names.size.toDouble())
    }

    /** Afinidade x popularidade (log, normalizada pelo maior do lote). */
    fun forYouScore(media: DiscoverMedia, profile: TasteProfile, maxPopularity: Int): Double {
        val pop = if (maxPopularity <= 0) 0.0 else ln(1.0 + media.popularity) / ln(1.0 + maxPopularity)
        return (affinity(media, profile) + 0.1) * (0.4 + 0.6 * pop)
    }

    /** Obra da biblioteca que mais explica a recomendação (mais peso x gêneros/tags em comum). */
    fun becauseOf(media: DiscoverMedia, profile: TasteProfile): String? {
        val names = (media.genres + media.tags).toSet()
        return profile.entries
            .filter { en -> en.names.any { it in names } }
            .maxByOrNull { en -> en.weight * en.names.count { it in names } }
            ?.title
    }

    /** Sem repetir id, fora da biblioteca, ordenado por afinidade x popularidade, com "porque você leu". */
    fun rankForYou(
        candidates: List<DiscoverMedia>,
        profile: TasteProfile,
        libraryTitles: Set<String>,
        limit: Int,
    ): List<DiscoverMedia> {
        val pool = candidates.distinctBy { it.id }.filterNot { isInLibrary(it, libraryTitles) }
        val maxPop = pool.maxOfOrNull { it.popularity } ?: 0
        return pool
            .sortedByDescending { forYouScore(it, profile, maxPop) }
            .take(limit)
            .map { m -> if (m.because != null) m else m.copy(because = becauseOf(m, profile)) }
    }

    /** Une listas de consultas por tema: sem repetir id; ordem pela ordenação ativa (intercala quando não há campo). */
    fun mergeAnyTags(lists: List<List<DiscoverMedia>>, sort: DiscoverSort): List<DiscoverMedia> {
        val interleaved = buildList {
            val max = lists.maxOfOrNull { it.size } ?: 0
            for (i in 0 until max) lists.forEach { l -> l.getOrNull(i)?.let { add(it) } }
        }.distinctBy { it.id }
        return when (sort) {
            DiscoverSort.POPULAR -> interleaved.sortedByDescending { it.popularity }
            DiscoverSort.TOP_RATED -> interleaved.sortedByDescending { it.averageScore ?: -1 }
            DiscoverSort.NEWEST -> interleaved.sortedByDescending { it.startYear ?: -1 }
            else -> interleaved
        }
    }
    fun feedCacheKey(
        params: FeedParams,
        excludedGenres: Set<String>,
        excludedTags: Set<String>,
        isAdult: Boolean,
        page: Int,
    ): String = "feed:${params.sort.name}:${params.country.orEmpty()}:${params.status.orEmpty()}:" +
        "${params.genres.sorted().joinToString(",")}:${params.tags.sorted().joinToString(",")}:${params.anyTags.sorted().joinToString(",")}:" +
        "${excludedGenres.sorted().joinToString(",")}:${excludedTags.sorted().joinToString(",")}:$isAdult:$page"

    /** Espera do 429: cabeçalho Retry-After (segundos), limitada a 1..10 s; sem cabeçalho = 2 s. */
    fun retryAfterMs(header: String?): Long {
        val seconds = header?.trim()?.toLongOrNull() ?: 2L
        return seconds.coerceIn(1L, 10L) * 1000L
    }

    fun classifyError(t: Throwable): DiscoverErrorKind {
        for (c in generateSequence(t) { it.cause }.take(5)) {
            when (c) {
                is HttpException -> return if (c.code == 429) DiscoverErrorKind.RATE_LIMIT else DiscoverErrorKind.OTHER
                is UnknownHostException, is ConnectException, is SocketTimeoutException -> return DiscoverErrorKind.NO_INTERNET
                else -> Unit
            }
        }
        return if (t is IOException) DiscoverErrorKind.NO_INTERNET else DiscoverErrorKind.OTHER
    }

    fun toError(t: Throwable): DiscoverError = DiscoverError(classifyError(t), t.message)

    /**
     * Fora do modo privado, só nomes públicos (listas fixas) entram na consulta e na chave do cache em disco:
     * bloqueios de temas privados nunca aparecem em texto claro no disco.
     */
    fun publicOnly(names: Set<String>, allowed: List<String>): Set<String> =
        names.filter { n -> allowed.any { it.equals(n, ignoreCase = true) } }.toSet()

    /** Tira spoilers (~!..!~), <br> e tags HTML da sinopse do AniList. */
    fun cleanDescription(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace(Regex("~!.*?!~", RegexOption.DOT_MATCHES_ALL), "")
            .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
        return cleaned.ifBlank { null }
    }
}

class DiscoverRepository(
    private val networkHelper: NetworkHelper? = Injekt.get(),
    private val json: Json = Json { ignoreUnknownKeys = true },
    cacheDir: File? = runCatching { Injekt.get<Application>().cacheDir }.getOrNull(),
) {
    private val cache = ConcurrentHashMap<String, Pair<Long, List<DiscoverMedia>>>()
    private val feedPageCache = ConcurrentHashMap<String, Pair<Long, DiscoverFeedPage>>()
    private val forYouCache = ConcurrentHashMap<String, Pair<Long, DiscoverFeedPage>>()
    private val diskDir: File? = cacheDir?.let { File(it, "discover") }
    private val diskJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Serializable
    private class DiskEntry(val key: String, val ts: Long, val page: DiscoverFeedPage)

    private fun safeGenres(names: Set<String>, isAdult: Boolean): Set<String> =
        if (isAdult) names else DiscoverLogic.publicOnly(names, DiscoverLogic.GENRES)

    private fun safeTags(names: Set<String>, isAdult: Boolean): Set<String> =
        if (isAdult) names else DiscoverLogic.publicOnly(names, DiscoverLogic.TAGS)

    /** Ao trancar o cofre / desligar +18: esquece tudo que foi buscado em modo privado (só memória). */
    fun clearAdultCaches() {
        forYouCache.clear() // traz títulos da biblioteca do escopo (privado ou não): nunca atravessa o cofre
        feedPageCache.keys.filter { it.contains(":true:") }.forEach { feedPageCache.remove(it) }
        cache.keys.filter { it.endsWith(":true") }.forEach { cache.remove(it) }
    }

    /** Lê do cache (memória e disco, até 7 dias). `fresh` = dentro do TTL de 6 h. Chamar fora da thread principal. */
    fun cachedFeedPage(
        params: FeedParams,
        excludedGenres: Set<String>,
        excludedTags: Set<String>,
        isAdult: Boolean,
        page: Int,
    ): CachedFeed? {
        val key = DiscoverLogic.feedCacheKey(
            params,
            safeGenres(excludedGenres, isAdult),
            safeTags(excludedTags, isAdult),
            isAdult,
            page,
        )
        val now = System.currentTimeMillis()
        feedPageCache[key]?.let { (ts, cached) ->
            if (now - ts < STALE_MAX_MS) return CachedFeed(cached, now - ts < CACHE_TTL_MS)
        }
        if (isAdult) return null // nada do modo privado vai para o disco
        val entry = readDisk(key) ?: return null
        if (now - entry.ts >= STALE_MAX_MS) return null
        feedPageCache[key] = entry.ts to entry.page
        return CachedFeed(entry.page, now - entry.ts < CACHE_TTL_MS)
    }

    /** Cache fresco ou rede. */
    suspend fun feedPage(
        params: FeedParams,
        excludedGenres: Set<String>,
        excludedTags: Set<String>,
        isAdult: Boolean,
        page: Int,
        forceRefresh: Boolean = false,
    ): DiscoverFeedPage {
        if (!forceRefresh) {
            val hit = withIOContext { cachedFeedPage(params, excludedGenres, excludedTags, isAdult, page) }
            if (hit != null && hit.fresh) return hit.page
        }
        return fetchFeedPage(params, excludedGenres, excludedTags, isAdult, page)
    }

    /** Sempre rede; grava em memória e (fora do modo privado) em disco. */
    suspend fun fetchFeedPage(
        params: FeedParams,
        excludedGenres: Set<String>,
        excludedTags: Set<String>,
        isAdult: Boolean,
        page: Int,
    ): DiscoverFeedPage {
        if (params.anyTags.size > 1) return fetchAnyTagsPage(params, excludedGenres, excludedTags, isAdult, page)
        val params = if (params.anyTags.size == 1) {
            params.copy(tags = params.tags + params.anyTags, anyTags = emptySet())
        } else {
            params
        }
        val exGenres = safeGenres(excludedGenres, isAdult)
        val exTags = safeTags(excludedTags, isAdult)
        val query = """
            query (${'$'}page: Int, ${'$'}sort: [MediaSort], ${'$'}country: CountryCode, ${'$'}status: MediaStatus, ${'$'}genreIn: [String], ${'$'}tagIn: [String], ${'$'}genreNotIn: [String], ${'$'}tagNotIn: [String], ${'$'}isAdult: Boolean) {
              Page(page: ${'$'}page, perPage: $PER_PAGE) {
                pageInfo { hasNextPage }
                media(type: MANGA, isAdult: ${'$'}isAdult, sort: ${'$'}sort, countryOfOrigin: ${'$'}country, status: ${'$'}status, genre_in: ${'$'}genreIn, tag_in: ${'$'}tagIn, genre_not_in: ${'$'}genreNotIn, tag_not_in: ${'$'}tagNotIn) {
                  $MEDIA_FIELDS
                }
              }
            }
        """.trimIndent()

        val variables = buildJsonObject {
            put("page", page)
            put("isAdult", isAdult)
            putJsonArray("sort") { add(JsonPrimitive(params.sort.apiValue)) }
            if (!params.country.isNullOrBlank()) put("country", params.country)
            if (!params.status.isNullOrBlank()) put("status", params.status)
            if (params.genres.isNotEmpty()) {
                putJsonArray("genreIn") { params.genres.forEach { add(JsonPrimitive(it)) } }
            }
            if (params.tags.isNotEmpty()) {
                putJsonArray("tagIn") { params.tags.forEach { add(JsonPrimitive(it)) } }
            }
            if (exGenres.isNotEmpty()) {
                putJsonArray("genreNotIn") { exGenres.forEach { add(JsonPrimitive(it)) } }
            }
            if (exTags.isNotEmpty()) {
                putJsonArray("tagNotIn") { exTags.forEach { add(JsonPrimitive(it)) } }
            }
        }
        val body = executeGraphQl(query, variables)
        val items = DiscoverLogic.filterAllowed(parsePageMediaList(body), isAdult, exGenres, exTags)
        val hasNextPage = json.parseToJsonElement(body).jsonObject["data"]
            ?.jsonObjectOrNull()
            ?.get("Page")
            ?.jsonObjectOrNull()
            ?.get("pageInfo")
            ?.jsonObjectOrNull()
            ?.get("hasNextPage")
            ?.jsonPrimitive
            ?.booleanOrNull ?: (items.size >= PER_PAGE)
        val result = DiscoverFeedPage(items = items, hasNextPage = hasNextPage)
        val key = DiscoverLogic.feedCacheKey(params, exGenres, exTags, isAdult, page)
        val now = System.currentTimeMillis()
        feedPageCache[key] = now to result
        if (!isAdult) writeDisk(DiskEntry(key, now, result))
        return result
    }

    /**
     * Busca por título no AniList (catálogo público, isAdult sempre false). Sem cache em memória nem disco:
     * o que a pessoa digita não fica guardado.
     */
    suspend fun searchTitle(
        text: String,
        excludedGenres: Set<String>,
        excludedTags: Set<String>,
        page: Int,
    ): DiscoverFeedPage {
        val exGenres = safeGenres(excludedGenres, false)
        val exTags = safeTags(excludedTags, false)
        val query = """
            query (${'$'}page: Int, ${'$'}search: String, ${'$'}genreNotIn: [String], ${'$'}tagNotIn: [String]) {
              Page(page: ${'$'}page, perPage: $PER_PAGE) {
                pageInfo { hasNextPage }
                media(type: MANGA, isAdult: false, search: ${'$'}search, sort: SEARCH_MATCH, genre_not_in: ${'$'}genreNotIn, tag_not_in: ${'$'}tagNotIn) {
                  $MEDIA_FIELDS
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            put("page", page)
            put("search", text)
            if (exGenres.isNotEmpty()) {
                putJsonArray("genreNotIn") { exGenres.forEach { add(JsonPrimitive(it)) } }
            }
            if (exTags.isNotEmpty()) {
                putJsonArray("tagNotIn") { exTags.forEach { add(JsonPrimitive(it)) } }
            }
        }
        val body = executeGraphQl(query, variables)
        val items = DiscoverLogic.filterAllowed(parsePageMediaList(body), false, exGenres, exTags)
        val hasNextPage = json.parseToJsonElement(body).jsonObject["data"]
            ?.jsonObjectOrNull()
            ?.get("Page")
            ?.jsonObjectOrNull()
            ?.get("pageInfo")
            ?.jsonObjectOrNull()
            ?.get("hasNextPage")
            ?.jsonPrimitive
            ?.booleanOrNull ?: (items.size >= PER_PAGE)
        return DiscoverFeedPage(items = items, hasNextPage = hasNextPage)
    }

    /**
     * "Para você": uma consulta por gênero (OR de verdade), mescladas por nota, fora da biblioteca.
     * [base] traz ordenação/país/status/tags; o gênero de cada consulta vem de [genres].
     */
    suspend fun fetchForYouPage(
        base: FeedParams,
        genres: List<String>,
        page: Int,
        libraryTitles: Set<String>,
        excludedGenres: Set<String>,
        excludedTags: Set<String>,
        isAdult: Boolean,
        forceRefresh: Boolean = false,
    ): DiscoverFeedPage = coroutineScope {
        val results = genres.take(3).map { genre ->
            async {
                runCatching {
                    feedPage(
                        params = base.copy(genres = setOf(genre)),
                        excludedGenres = excludedGenres,
                        excludedTags = excludedTags,
                        isAdult = isAdult,
                        page = page,
                        forceRefresh = forceRefresh,
                    )
                }
            }
        }.awaitAll()
        val ok = results.mapNotNull { it.getOrNull() }
        if (ok.isEmpty()) {
            results.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
        }
        DiscoverFeedPage(
            items = DiscoverLogic.mergeByScore(ok.map { it.items }, libraryTitles, PER_PAGE),
            hasNextPage = ok.any { it.hasNextPage },
            partial = ok.size < results.size,
        )
    }

    /**
     * Gênero composto em modo "qualquer" (ex.: Isekai OU Vilãs): uma consulta por tema (a mesma página N de cada,
     * com os outros filtros em E), sem repetir id e ordenado pela ordenação ativa.
     */
    private suspend fun fetchAnyTagsPage(
        params: FeedParams,
        excludedGenres: Set<String>,
        excludedTags: Set<String>,
        isAdult: Boolean,
        page: Int,
    ): DiscoverFeedPage {
        val results = coroutineScope {
            params.anyTags.sorted().map { tag ->
                async {
                    runCatching {
                        fetchFeedPage(
                            params.copy(tags = params.tags + tag, anyTags = emptySet()),
                            excludedGenres,
                            excludedTags,
                            isAdult,
                            page,
                        )
                    }
                }
            }.awaitAll()
        }
        val ok = results.mapNotNull { it.getOrNull() }
        if (ok.isEmpty()) results.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
        val result = DiscoverFeedPage(
            items = DiscoverLogic.mergeAnyTags(ok.map { it.items }, params.sort),
            hasNextPage = ok.any { it.hasNextPage },
            partial = ok.size < results.size,
        )
        val key = DiscoverLogic.feedCacheKey(
            params,
            safeGenres(excludedGenres, isAdult),
            safeTags(excludedTags, isAdult),
            isAdult,
            page,
        )
        val now = System.currentTimeMillis()
        feedPageCache[key] = now to result
        if (!isAdult) writeDisk(DiskEntry(key, now, result))
        return result
    }
    /**
     * "Para você": candidatos = recomendações do AniList das obras mais lidas + busca pelos top gêneros/tags,
     * fora da biblioteca, ranking afinidade x popularidade. Só memória (12 h); limpo ao trancar o cofre.
     */
    suspend fun fetchForYou(
        profile: TasteProfile,
        libraryTitles: Set<String>,
        excludedGenres: Set<String>,
        excludedTags: Set<String>,
        isAdult: Boolean,
        unlocked: Boolean,
        forceRefresh: Boolean = false,
    ): DiscoverFeedPage {
        val key = "foryou:$unlocked:$isAdult:${profile.signature}:" +
            "${excludedGenres.sorted().joinToString(",")}:${excludedTags.sorted().joinToString(",")}"
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            forYouCache[key]?.let { (ts, cached) -> if (now - ts < FOR_YOU_TTL_MS) return cached }
        }
        val page = coroutineScope {
            val recJobs = profile.seeds(3).map { seed ->
                async {
                    runCatching {
                        fetchSimilarTo(seed, libraryTitles, excludedGenres, excludedTags, isAdult, forceRefresh)
                            .map { it.copy(because = seed) }
                    }
                }
            }
            val topGenres = profile.top(2, DiscoverLogic.GENRES.toSet()).ifEmpty { listOf("Romance", "Fantasy") }
            val topTags = profile.top(1, DiscoverLogic.TAGS.toSet())
            val searches = topGenres.map { FeedParams(DiscoverSort.POPULAR, genres = setOf(it)) } +
                topTags.map { FeedParams(DiscoverSort.POPULAR, tags = setOf(it)) }
            val searchJobs = searches.map { params ->
                async {
                    runCatching {
                        feedPage(params, excludedGenres, excludedTags, isAdult, 1, forceRefresh).items
                    }
                }
            }
            val all = recJobs.awaitAll() + searchJobs.awaitAll()
            val ok = all.mapNotNull { it.getOrNull() }
            if (ok.isEmpty()) {
                all.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
            }
            DiscoverFeedPage(
                items = DiscoverLogic.rankForYou(ok.flatten(), profile, libraryTitles, FOR_YOU_LIMIT),
                hasNextPage = false,
                partial = ok.size < all.size,
            )
        }
        if (page.items.isNotEmpty()) forYouCache[key] = now to page
        return page
    }

    suspend fun fetchSimilarTo(
        title: String,
        libraryTitles: Set<String>,
        excludedGenres: Set<String> = emptySet(),
        excludedTags: Set<String> = emptySet(),
        isAdult: Boolean = false,
        forceRefresh: Boolean = false,
    ): List<DiscoverMedia> {
        if (title.isBlank()) return emptyList()
        val key = "similar:${title.trim().lowercase()}:$isAdult"
        val raw = getCached(key, forceRefresh) ?: run {
            val query = """
                query (${'$'}search: String, ${'$'}isAdult: Boolean) {
                  Media(search: ${'$'}search, type: MANGA, isAdult: ${'$'}isAdult) {
                    recommendations(sort: RATING_DESC, page: 1, perPage: $PER_PAGE) {
                      nodes {
                        mediaRecommendation {
                          $MEDIA_FIELDS
                        }
                      }
                    }
                  }
                }
            """.trimIndent()
            val variables = buildJsonObject {
                put("search", title)
                put("isAdult", isAdult)
            }
            val body = try {
                executeGraphQl(query, variables)
            } catch (e: HttpException) {
                if (e.code == 404) return emptyList() // obra não encontrada no AniList
                throw e
            }
            val parsed = parseRecommendationsList(body, allowAdult = isAdult)
            cache[key] = System.currentTimeMillis() to parsed
            parsed
        }
        return DiscoverLogic.filterAllowed(raw, isAdult, excludedGenres, excludedTags)
            .filterNot { DiscoverLogic.isInLibrary(it, libraryTitles) }
            .take(PER_PAGE)
    }

    private fun getCached(key: String, forceRefresh: Boolean): List<DiscoverMedia>? {
        if (forceRefresh) return null
        val entry = cache[key] ?: return null
        return if (System.currentTimeMillis() - entry.first < CACHE_TTL_MS) entry.second else null
    }

    private fun diskFile(key: String): File? = diskDir?.let { File(it, Integer.toHexString(key.hashCode()) + ".json") }

    private fun readDisk(key: String): DiskEntry? = runCatching {
        val file = diskFile(key)?.takeIf { it.isFile } ?: return null
        diskJson.decodeFromString(DiskEntry.serializer(), file.readText()).takeIf { it.key == key }
    }.getOrNull()

    private fun writeDisk(entry: DiskEntry) {
        runCatching {
            val dir = diskDir ?: return
            dir.mkdirs()
            diskFile(entry.key)?.writeText(diskJson.encodeToString(DiskEntry.serializer(), entry))
            val files = dir.listFiles().orEmpty()
            if (files.size > MAX_DISK_FILES) {
                files.sortedBy { it.lastModified() }.take(files.size - MAX_DISK_FILES).forEach { it.delete() }
            }
        }
    }

    private class RawResponse(val code: Int, val body: String, val retryAfter: String?)

    private suspend fun postOnce(helper: NetworkHelper, payload: String): RawResponse {
        val request = Request.Builder()
            .url(ANILIST_URL)
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        return helper.client.newCall(request).await().use { response ->
            RawResponse(response.code, response.body.string(), response.header("Retry-After"))
        }
    }

    /** POST no AniList; em 429 espera o Retry-After e tenta 1 vez a mais. */
    internal suspend fun executeGraphQl(query: String, variables: JsonObject): String = withIOContext {
        val helper = networkHelper ?: error("NetworkHelper not available")
        val payload = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }.toString()
        var res = postOnce(helper, payload)
        if (res.code == 429) {
            delay(DiscoverLogic.retryAfterMs(res.retryAfter))
            res = postOnce(helper, payload)
        }
        if (res.code !in 200..299) throw HttpException(res.code)
        res.body
    }

    internal fun parsePageMediaList(jsonString: String): List<DiscoverMedia> {
        val root = json.parseToJsonElement(jsonString).jsonObject
        val mediaArray = root["data"]
            ?.jsonObjectOrNull()
            ?.get("Page")
            ?.jsonObjectOrNull()
            ?.get("media")
            ?.jsonArrayOrNull()
            ?: return emptyList()
        return mediaArray.mapNotNull { parseMediaNode(it.jsonObjectOrNull()) }
    }

    internal fun parseRecommendationsList(
        jsonString: String,
        allowAdult: Boolean = false,
        excludedGenres: Set<String> = emptySet(),
        excludedTags: Set<String> = emptySet(),
    ): List<DiscoverMedia> {
        val root = json.parseToJsonElement(jsonString).jsonObject
        val nodes = root["data"]
            ?.jsonObjectOrNull()
            ?.get("Media")
            ?.jsonObjectOrNull()
            ?.get("recommendations")
            ?.jsonObjectOrNull()
            ?.get("nodes")
            ?.jsonArrayOrNull()
            ?: return emptyList()
        return nodes.mapNotNull { node ->
            val mediaObj = node.jsonObjectOrNull()?.get("mediaRecommendation")?.jsonObjectOrNull()
                ?: return@mapNotNull null
            if (!allowAdult && mediaObj["isAdult"]?.jsonPrimitive?.contentOrNull == "true") {
                return@mapNotNull null
            }
            val parsed = parseMediaNode(mediaObj) ?: return@mapNotNull null
            if (isMediaExcluded(parsed, excludedGenres, excludedTags)) {
                return@mapNotNull null
            }
            parsed
        }
    }

    private fun isMediaExcluded(
        media: DiscoverMedia,
        excludedGenres: Set<String>,
        excludedTags: Set<String>,
    ): Boolean {
        if (excludedGenres.isNotEmpty() && media.genres.any { g -> excludedGenres.any { it.equals(g, ignoreCase = true) } }) {
            return true
        }
        if (excludedTags.isNotEmpty() && media.tags.any { t -> excludedTags.any { it.equals(t, ignoreCase = true) } }) {
            return true
        }
        return false
    }

    internal fun parseMediaNode(obj: JsonObject?): DiscoverMedia? {
        if (obj == null) return null
        val id = obj["id"]?.jsonPrimitive?.intOrNull ?: return null
        val titleObj = obj["title"]?.jsonObjectOrNull()
        val english = titleObj?.get("english")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val romaji = titleObj?.get("romaji")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val native = titleObj?.get("native")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val title = english ?: romaji ?: native ?: return null
        val coverUrl = obj["coverImage"]?.jsonObjectOrNull()?.get("large")?.jsonPrimitive?.contentOrNull
        val averageScore = obj["averageScore"]?.jsonPrimitive?.intOrNull
        val popularity = obj["popularity"]?.jsonPrimitive?.intOrNull ?: 0
        val country = obj["countryOfOrigin"]?.jsonPrimitive?.contentOrNull
        val genres = obj["genres"]?.jsonArrayOrNull()
            ?.mapNotNull { it.jsonPrimitive.contentOrNull }
            ?: emptyList()
        val tags = obj["tags"]?.jsonArrayOrNull()
            ?.mapNotNull { it.jsonObjectOrNull()?.get("name")?.jsonPrimitive?.contentOrNull }
            ?: emptyList()
        return DiscoverMedia(
            id = id,
            title = title,
            coverUrl = coverUrl,
            averageScore = averageScore,
            popularity = popularity,
            countryOfOrigin = country,
            genres = genres,
            tags = tags,
            titleEnglish = english,
            titleRomaji = romaji,
            titleNative = native,
            description = DiscoverLogic.cleanDescription(obj["description"]?.jsonPrimitive?.contentOrNull),
            status = obj["status"]?.jsonPrimitive?.contentOrNull,
            chapters = obj["chapters"]?.jsonPrimitive?.intOrNull,
            startYear = obj["startDate"]?.jsonObjectOrNull()?.get("year")?.jsonPrimitive?.intOrNull,
            bannerUrl = obj["bannerImage"]?.jsonPrimitive?.contentOrNull,
            isAdult = obj["isAdult"]?.jsonPrimitive?.booleanOrNull ?: false,
            synonyms = obj["synonyms"]?.jsonArrayOrNull()
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf { s -> s.isNotBlank() } }
                ?.take(10)
                ?: emptyList(),
        )
    }

    private fun JsonElement.jsonObjectOrNull(): JsonObject? = this as? JsonObject
    private fun JsonElement.jsonArrayOrNull(): JsonArray? = this as? JsonArray

    companion object {
        private const val ANILIST_URL = "https://graphql.anilist.co"
        private const val CACHE_TTL_MS = 6 * 60 * 60 * 1000L
        private const val STALE_MAX_MS = 7 * 24 * 60 * 60 * 1000L
        private const val MAX_DISK_FILES = 80
        private const val PER_PAGE = 24
        private const val FOR_YOU_LIMIT = 48
        private const val FOR_YOU_TTL_MS = 12 * 60 * 60 * 1000L
        private const val MEDIA_FIELDS = """
            id
            isAdult
            title { english romaji native }
            synonyms
            coverImage { large }
            bannerImage
            averageScore
            popularity
            countryOfOrigin
            genres
            tags { name }
            status
            chapters
            startDate { year }
            description(asHtml: false)
        """
    }
}
// KMK <--

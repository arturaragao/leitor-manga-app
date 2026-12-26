package eu.kanade.tachiyomi.ui.manga.recomendacoes

import android.app.Application
import eu.kanade.tachiyomi.network.HttpException
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverMedia
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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
import tachiyomi.core.common.util.lang.withIOContext
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File

// KMK -->
/** Obra base achada no AniList + as recomendações da comunidade dela. */
class BaseAniList(val base: RecMedia, val recomendacoes: List<RecMedia>)

/** Resultado salvo/recuperado do cache em disco (24 h por obra). */
class RecCache(val base: RecMedia, val candidatos: List<RecMedia>, val parcial: Boolean)

/** Candidatos extras (busca por gêneros/tema): [parcial] = alguma consulta falhou. */
class Extras(val itens: List<RecMedia>, val parcial: Boolean)

/**
 * Rede e cache de "Parecidos com". Reaproveita o cliente GraphQL do Descobrir
 * ([DiscoverRepository.executeGraphQl], 429 com Retry-After) e o parser de card ([DiscoverRepository.parseMediaNode]).
 */
class RecomendacoesRepository(
    private val discover: DiscoverRepository = DiscoverRepository(),
    cacheDir: File? = runCatching { Injekt.get<Application>().cacheDir }.getOrNull(),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val diskJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val diskDir: File? = cacheDir?.let { File(it, "recomendacoes") }

    @Serializable
    private class DiskEntry(
        val mangaId: Long,
        val ts: Long,
        val base: RecMedia,
        val candidatos: List<RecMedia>,
        val parcial: Boolean = false,
    )

    /**
     * Acha a obra no AniList: por [anilistId] se veio; senão tenta cada título de [buscas] em ordem.
     * null = não achou. Sem filtro isAdult: a obra base é a que a pessoa está vendo; o filtro vale nos candidatos.
     */
    suspend fun acharBase(anilistId: Int?, buscas: List<String>): BaseAniList? {
        if (anilistId != null) {
            consultarBase(id = anilistId, search = null)?.let { return it }
        }
        val titulos = buscas.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        for (titulo in titulos) {
            consultarBase(id = null, search = titulo)?.let { return it }
        }
        return null
    }

    private suspend fun consultarBase(id: Int?, search: String?): BaseAniList? {
        val query = """
            query (${'$'}id: Int, ${'$'}search: String) {
              Media(id: ${'$'}id, search: ${'$'}search, type: MANGA) {
                $FIELDS
                recommendations(sort: RATING_DESC, page: 1, perPage: $REC_PER_PAGE) {
                  nodes {
                    rating
                    mediaRecommendation {
                      $FIELDS
                    }
                  }
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            if (id != null) put("id", id)
            if (search != null) put("search", search)
        }
        val body = try {
            discover.executeGraphQl(query, variables)
        } catch (e: HttpException) {
            if (e.code == 404) return null // AniList responde 404 quando não acha a obra
            throw e
        }
        return parseBase(body)
    }

    /**
     * Candidatos extras: 2 primeiros gêneros da obra base e o tema de maior rank, por popularidade e por nota.
     * No máximo 2 consultas ao mesmo tempo; cada uma falha sozinha (parcial).
     */
    suspend fun candidatosExtras(base: RecMedia, allowAdult: Boolean): Extras {
        val generos = base.media.genres.take(2)
        val tema = RecomendacaoLogic.temaPrincipal(base)
        val consultas = buildList {
            if (generos.isNotEmpty()) {
                add(Consulta(SORT_POPULAR, generos, emptyList()))
                add(Consulta(SORT_SCORE, generos, emptyList()))
            }
            if (tema != null) add(Consulta(SORT_POPULAR, generos.take(1), listOf(tema)))
        }
        if (consultas.isEmpty()) return Extras(emptyList(), false)
        val limite = Semaphore(MAX_SIMULTANEAS)
        val resultados = coroutineScope {
            consultas.map { c ->
                async { limite.withPermit { runCatching { consultarPagina(c, allowAdult) } } }
            }.awaitAll()
        }
        val ok = resultados.mapNotNull { it.getOrNull() }
        if (ok.isEmpty()) {
            resultados.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { throw it }
        }
        return Extras(ok.flatten(), parcial = ok.size < resultados.size)
    }

    private class Consulta(val sort: String, val generos: List<String>, val temas: List<String>)

    private suspend fun consultarPagina(c: Consulta, allowAdult: Boolean): List<RecMedia> {
        val query = """
            query (${'$'}sort: [MediaSort], ${'$'}genreIn: [String], ${'$'}tagIn: [String], ${'$'}isAdult: Boolean) {
              Page(page: 1, perPage: $EXTRA_PER_PAGE) {
                media(type: MANGA, isAdult: ${'$'}isAdult, sort: ${'$'}sort, genre_in: ${'$'}genreIn, tag_in: ${'$'}tagIn) {
                  $FIELDS
                }
              }
            }
        """.trimIndent()
        val variables = buildJsonObject {
            putJsonArray("sort") { add(JsonPrimitive(c.sort)) }
            // fora do modo privado só o catálogo público; com +18 ligado, tudo (null = sem filtro)
            if (!allowAdult) put("isAdult", false)
            if (c.generos.isNotEmpty()) putJsonArray("genreIn") { c.generos.forEach { add(JsonPrimitive(it)) } }
            if (c.temas.isNotEmpty()) putJsonArray("tagIn") { c.temas.forEach { add(JsonPrimitive(it)) } }
        }
        return parsePagina(discover.executeGraphQl(query, variables))
    }

    /** Busca por título (folha "Buscar pelo título"): catálogo público, como a lupa do Descobrir. */
    suspend fun buscarTitulo(texto: String, blockedGenres: Set<String>, blockedTags: Set<String>): List<DiscoverMedia> =
        discover.searchTitle(texto, blockedGenres, blockedTags, 1).items

    // ---- parse ----

    internal fun parseBase(body: String): BaseAniList? {
        val media = json.parseToJsonElement(body).jsonObject["data"]?.obj()?.get("Media")?.obj() ?: return null
        val base = parseRecMedia(media, recRating = 0) ?: return null
        val nodes = media["recommendations"]?.obj()?.get("nodes")?.arr().orEmpty()
        val recs = nodes.mapNotNull { node ->
            val n = node.obj() ?: return@mapNotNull null
            val rating = n["rating"]?.jsonPrimitive?.intOrNull ?: 0
            parseRecMedia(n["mediaRecommendation"]?.obj(), recRating = rating)
        }
        return BaseAniList(base, recs)
    }

    internal fun parsePagina(body: String): List<RecMedia> {
        val lista = json.parseToJsonElement(body).jsonObject["data"]
            ?.obj()
            ?.get("Page")
            ?.obj()
            ?.get("media")
            ?.arr()
            ?: return emptyList()
        return lista.mapNotNull { parseRecMedia(it.obj(), recRating = 0) }
    }

    private fun parseRecMedia(obj: JsonObject?, recRating: Int): RecMedia? {
        if (obj == null) return null
        val media = discover.parseMediaNode(obj) ?: return null
        val synonyms = obj["synonyms"]?.arr()
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            .orEmpty()
        val tagRanks = obj["tags"]?.arr()
            ?.mapNotNull { el ->
                val t = el.obj() ?: return@mapNotNull null
                if (t["isMediaSpoiler"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
                val name = t["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                TagRank(name, t["rank"]?.jsonPrimitive?.intOrNull ?: 0)
            }
            .orEmpty()
        return RecMedia(media = media, synonyms = synonyms, tagRanks = tagRanks, recRating = recRating)
    }

    private fun JsonElement.obj(): JsonObject? = this as? JsonObject
    private fun JsonElement.arr(): JsonArray? = this as? JsonArray

    // ---- cache em disco (24 h por obra; nunca conteúdo adulto/privado) ----

    /** Lê o cache da obra; com [anilistId] só vale se a base salva for a mesma obra. Chamar fora da thread principal. */
    fun lerCache(mangaId: Long, anilistId: Int?): RecCache? = runCatching {
        val file = arquivo(mangaId)?.takeIf { it.isFile } ?: return null
        val e = diskJson.decodeFromString(DiskEntry.serializer(), file.readText())
        if (e.mangaId != mangaId) return null
        if (System.currentTimeMillis() - e.ts >= CACHE_TTL_MS) return null
        if (anilistId != null && e.base.media.id != anilistId) return null
        RecCache(e.base, e.candidatos, e.parcial)
    }.getOrNull()

    /** Grava só o catálogo público: obra base adulta não grava; candidatos adultos ficam fora. */
    fun gravarCache(mangaId: Long, base: RecMedia, candidatos: List<RecMedia>, parcial: Boolean) {
        if (base.media.isAdult) return
        runCatching {
            val dir = diskDir ?: return
            dir.mkdirs()
            val publicos = candidatos.filter {
                DiscoverLogic.isAllowed(it.media, allowAdult = false, blockedGenres = emptySet(), blockedTags = emptySet())
            }
            val entry = DiskEntry(mangaId, System.currentTimeMillis(), base, publicos, parcial)
            arquivo(mangaId)?.writeText(diskJson.encodeToString(DiskEntry.serializer(), entry))
            val files = dir.listFiles().orEmpty()
            if (files.size > MAX_DISK_FILES) {
                files.sortedBy { it.lastModified() }.take(files.size - MAX_DISK_FILES).forEach { it.delete() }
            }
        }
    }

    /** Apaga o cache desta obra (ex.: obra secreta, para nada dela ficar no disco). */
    fun apagarCache(mangaId: Long) {
        runCatching { arquivo(mangaId)?.delete() }
    }

    private fun arquivo(mangaId: Long): File? = diskDir?.let { File(it, "$mangaId.json") }

    suspend fun lerCacheIO(mangaId: Long, anilistId: Int?): RecCache? = withIOContext { lerCache(mangaId, anilistId) }

    companion object {
        private const val CACHE_TTL_MS = 24 * 60 * 60 * 1000L
        private const val MAX_DISK_FILES = 60
        private const val REC_PER_PAGE = 25
        private const val EXTRA_PER_PAGE = 30
        private const val MAX_SIMULTANEAS = 2
        private const val SORT_POPULAR = "POPULARITY_DESC"
        private const val SORT_SCORE = "SCORE_DESC"

        /** Campos do card do Descobrir + sinônimos e temas com rank/spoiler (para a fórmula). */
        private const val FIELDS = """
            id
            isAdult
            title { english romaji native }
            synonyms
            coverImage { large }
            bannerImage
            averageScore
            popularity
            countryOfOrigin
            format
            genres
            tags { name rank isMediaSpoiler }
            status
            chapters
            startDate { year }
            description(asHtml: false)
        """
    }
}
// KMK <--

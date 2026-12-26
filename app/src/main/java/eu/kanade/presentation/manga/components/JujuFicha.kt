package eu.kanade.presentation.manga.components

import android.app.Application
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.presentation.components.AdaptiveSheet
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.interactor.GetTracks
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

// Artur -->
@Immutable
data class JujuScore(val valor: Double, val votos: Int)

@Immutable
data class JujuLink(val nome: String, val url: String)

@Immutable
data class JujuFonte(val nome: String, val valor: Double)

@Immutable
data class JujuMeta(
    val comunidade: JujuScore?,
    val mal: JujuScore?,
    val status: String?,
    val descricao: String?,
    val links: List<JujuLink>,
    /** Rótulos PT de `classificacao`: gêneros e depois temas (vazio com resposta antiga). */
    val generos: List<String> = emptyList(),
    val temas: List<String> = emptyList(),
    /** `notas.fontes` (AniList, MyAnimeList, MangaUpdates...). */
    val fontes: List<JujuFonte> = emptyList(),
    /** `notas.comunidade.confianca`: "alta", "media" ou "baixa". */
    val confianca: String? = null,
    // Artur: nomes da obra em cada idioma (AniList/MangaUpdates, buscados no aparelho) e ids achados
    val nomes: JujuNomes? = null,
    // Artur: títulos traduzidos para PT-BR pelo Worker (para casar fontes PT-BR quando a obra está em inglês)
    val titulosPt: List<String> = emptyList(),
) {
    /** Linha discreta "AniList 8.4 · MAL 8.21 · MU 8.0"; null se não há fontes. */
    val linhaFontes: String?
        get() = fontes.takeIf { it.isNotEmpty() }?.joinToString(" · ") {
            val (nome, casas) = when (it.nome) {
                "MyAnimeList" -> "MAL" to 2
                "MangaUpdates" -> "MU" to 1
                else -> it.nome to 1
            }
            "$nome " + "%.${casas}f".format(java.util.Locale.US, it.valor)
        }
}

/** Nomes da obra por idioma (pt = título da fonte), país de origem e ids AniList/MAL achados no aparelho. */
@Immutable
data class JujuNomes(
    val en: String? = null,
    val romaji: String? = null,
    val nativo: String? = null,
    val pais: String? = null,
    val outros: List<String> = emptyList(),
    val anilistId: Int? = null,
    val malId: Int? = null,
) {
    /** Todos os nomes conhecidos, sem repetir (para buscas em qualquer idioma). */
    fun todos(): List<String> = (listOfNotNull(en, romaji, nativo) + outros)
        .filter { it.isNotBlank() }
        .distinctBy { eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic.normalizeTitle(it) }

    /** Rótulo do idioma do nome nativo pelo país: KR, JP, CN, TW. */
    val rotuloNativo: String
        get() = when (pais) {
            "KR" -> "KR"
            "CN" -> "CN"
            "TW" -> "TW"
            else -> "JP"
        }
}

/** Cliente do `/api/meta` (Juju Mangá). Cache em memória por obra; qualquer falha devolve null (bloco some). */
object JujuMetaRepository {
    internal val BASE_URL: String = BuildConfig.JUJU_API_URL.trimEnd('/')
    private const val ANILIST_URL = "https://graphql.anilist.co"
    private val json = Json { ignoreUnknownKeys = true }

    private class AniListInfo(
        val id: Int?,
        val score: Int?,
        val votos: Int?,
        val tags: String,
        val generos: String,
        val nomes: JujuNomes? = null,
    )

    /** "Nome:rank|Outra:rank" só com rank >= 40 (spoilers já saíram); `|` e `:` no nome são removidos. */
    internal fun formatarTags(tags: List<Pair<String, Int>>): String = tags
        .filter { it.second >= 40 }
        .joinToString("|") { "${it.first.replace("|", " ").replace(":", " ")}:${it.second}" }

    private suspend fun fetchAniList(helper: NetworkHelper, search: String?, id: Int?): AniListInfo? {
        return try {
            val query = """
                query (${'$'}search: String, ${'$'}id: Int) {
                  Media(search: ${'$'}search, id: ${'$'}id, type: MANGA) {
                    id idMal averageScore popularity genres countryOfOrigin synonyms
                    title { romaji english native }
                    tags { name rank isMediaSpoiler }
                    stats { scoreDistribution { amount } }
                  }
                }
            """.trimIndent()
            val payload = buildJsonObject {
                put("query", query)
                put(
                    "variables",
                    buildJsonObject {
                        if (id != null) put("id", id) else put("search", search.orEmpty().trim())
                    },
                )
            }.toString()
            val req = Request.Builder()
                .url(ANILIST_URL)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()
            val body = helper.client.newCall(req).awaitSuccess().use { it.body.string() }
            val media = json.parseToJsonElement(body).jsonObject["data"]?.jsonObject?.get("Media")?.jsonObject ?: return null
            val id = media["id"]?.jsonPrimitive?.intOrNull
            val score = media["averageScore"]?.jsonPrimitive?.intOrNull
            val dist = media["stats"]?.jsonObject?.get("scoreDistribution")?.jsonArray
                ?.sumOf { (it as? JsonObject)?.get("amount")?.jsonPrimitive?.intOrNull ?: 0 } ?: 0
            val votes = if (dist > 0) dist else media["popularity"]?.jsonPrimitive?.intOrNull
            val generos = (media["genres"] as? JsonArray).orEmpty().mapNotNull { it.text() }
            val tags = (media["tags"] as? JsonArray).orEmpty().mapNotNull {
                val o = it as? JsonObject ?: return@mapNotNull null
                if (o["isMediaSpoiler"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
                val nome = o["name"].text() ?: return@mapNotNull null
                val rank = o["rank"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                nome to rank
            }
            val t = media["title"] as? JsonObject
            val nomes = JujuNomes(
                en = t?.get("english").text(),
                romaji = t?.get("romaji").text(),
                nativo = t?.get("native").text(),
                pais = media["countryOfOrigin"].text(),
                outros = (media["synonyms"] as? JsonArray).orEmpty().mapNotNull { it.text() }.take(8),
                anilistId = id,
                malId = media["idMal"]?.jsonPrimitive?.intOrNull,
            )
            AniListInfo(id, score, votes, formatarTags(tags), generos.joinToString("|"), nomes)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private val cacheMem = ConcurrentHashMap<Long, JujuMeta?>()

    private fun cacheFile(mangaId: Long): File =
        File(Injekt.get<Application>().cacheDir, "juju_ficha3").apply { mkdirs() }.resolve("$mangaId.json")

    /** Nomes por idioma e ids já achados para a obra (memória ou disco), sem rede. */
    fun nomesEmCache(mangaId: Long): JujuNomes? {
        cacheMem[mangaId]?.nomes?.let { return it }
        return lerCache(mangaId)?.takeIf { it.first }?.let { parse(it.second)?.nomes }
    }

    /** Apaga o cache (memória e disco) da obra, ex.: depois de trocar o vínculo. */
    fun limparCache(mangaId: Long) {
        cacheMem.remove(mangaId)
        runCatching { cacheFile(mangaId).delete() }
    }

    /** Ficha da obra: cache em disco (7 dias; falha 1 h), depois AniList no aparelho + `/api/meta`. */
    suspend fun fetch(mangaId: Long, ident: JujuIdentificacao): JujuMeta? {
        if (BuildConfig.JUJU_APP_KEY.isBlank() || BASE_URL.isBlank() || (ident.buscas.isEmpty() && ident.anilistId == null && ident.malId == null)) return null
        if (cacheMem.containsKey(mangaId)) cacheMem[mangaId]?.let { return it }
        return try {
            withIOContext {
                lerCache(mangaId)
                    ?.takeUnless { (ok, _) -> !ok && ident.anilistId != null }
                    ?.let { (ok, body) -> return@withIOContext if (ok) parse(body) else null }
                val body = baixar(ident)
                val meta = body?.let { parse(it) }
                runCatching {
                    cacheFile(mangaId).writeText(
                        buildJsonObject {
                            put("t", System.currentTimeMillis())
                            put("ok", meta != null)
                            put("body", if (meta != null) body else "")
                        }.toString(),
                    )
                }
                meta
            }?.also { cacheMem[mangaId] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    private fun lerCache(mangaId: Long): Pair<Boolean, String>? = runCatching {
        val f = cacheFile(mangaId)
        if (!f.exists()) return null
        val o = json.parseToJsonElement(f.readText()).jsonObject
        val ok = o["ok"]?.jsonPrimitive?.booleanOrNull ?: false
        val t = o["t"]?.jsonPrimitive?.longOrNull ?: 0L
        if (!JujuFichaIds.cacheValido(t, ok, System.currentTimeMillis())) return null
        ok to (o["body"]?.jsonPrimitive?.contentOrNull ?: "")
    }.getOrNull()

    private suspend fun baixar(ident: JujuIdentificacao): String? {
        val helper: NetworkHelper = Injekt.get()
        // AniList no aparelho: por id se houver; senão, em paralelo, cada título (conferindo que é a mesma obra),
        // o MangaDex (que conhece títulos em pt-br e traz os ids do AniList/MAL) e o MangaUpdates (nomes associados).
        var ani: AniListInfo? = null
        var malExterno: Int? = null
        if (ident.anilistId != null) ani = fetchAniList(helper, null, ident.anilistId)
        var extras = emptyList<String>()
        if (ani == null && ident.anilistId == null) {
            coroutineScope {
                val porTitulo = ident.buscas.take(4).map { b ->
                    async { fetchAniList(helper, b, null)?.takeIf { it.mesmaObra(b) } }
                }
                val md = async { idsMangaDex(helper, ident.buscas) }
                val mu = async { nomesMangaUpdates(helper, ident.buscas) }
                ani = porTitulo.firstNotNullOfOrNull { it.await() }
                if (ani == null) {
                    val ids = md.await()
                    malExterno = ids?.mal
                    ids?.anilist?.let { ani = fetchAniList(helper, null, it) }
                }
                if (ani == null) {
                    extras = mu.await()
                    ani = extras.filter { JujuFichaIds.latino(it) }.take(3)
                        .map { b -> async { fetchAniList(helper, b, null)?.takeIf { it.mesmaObra(b) } } }
                        .firstNotNullOfOrNull { it.await() }
                }
                porTitulo.forEach { it.cancel() }
                md.cancel()
                mu.cancel()
            }
        }
        // Artur: inclui sinônimos latinos do AniList (ex.: "SSS-Class Suicide Hunter") para o Worker traduzir para PT-BR
        val sinonimosLatinos = ani?.nomes?.outros.orEmpty().filter { n -> n.all { it.code <= 0x24F } }
        val buscas = (ident.buscas + listOfNotNull(ani?.nomes?.en) + sinonimosLatinos + listOfNotNull(ani?.nomes?.romaji) + extras)
            .distinctBy { eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic.normalizeTitle(it) }
            .take(8)
        val builder = "$BASE_URL/api/meta".toHttpUrl().newBuilder()
            .addQueryParameter("title", buscas.firstOrNull().orEmpty())
        buscas.drop(1).takeIf { it.isNotEmpty() }
            ?.let { builder.addQueryParameter("alt", it.joinToString("|") { t -> t.replace("|", " ") }) }
        (ani?.id ?: ident.anilistId)?.takeIf { it > 0 }?.let { builder.addQueryParameter("anilist", it.toString()) }
        (ident.malId ?: ani?.nomes?.malId ?: malExterno)?.takeIf { it > 0 }
            ?.let { builder.addQueryParameter("mal", it.toString()) }
        ani?.score?.takeIf { it > 0 }?.let { builder.addQueryParameter("anilist_score", it.toString()) }
        ani?.votos?.takeIf { it > 0 }?.let { builder.addQueryParameter("anilist_votes", it.toString()) }
        ani?.tags?.takeIf { it.isNotBlank() }?.let { builder.addQueryParameter("anilist_tags", it) }
        ani?.generos?.takeIf { it.isNotBlank() }?.let { builder.addQueryParameter("anilist_genres", it) }
        val request = Request.Builder()
            .url(builder.build())
            .header("X-Juju-App-Key", BuildConfig.JUJU_APP_KEY)
            .build()
        val body = try {
            helper.client.newCall(request).awaitSuccess().use { it.body.string() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val nomes = ani?.nomes?.let { n -> if (n.malId == null && malExterno != null) n.copy(malId = malExterno) else n }
        return comNomes(body, nomes)
    }

    private fun AniListInfo.mesmaObra(busca: String): Boolean =
        nomes != null && JujuFichaIds.mesmaObra(busca, nomes.todos())

    private class IdsExternos(val anilist: Int?, val mal: Int?)

    /** MangaDex (do aparelho): obra cujo título ou título alternativo (qualquer idioma) é igual à busca. */
    private suspend fun idsMangaDex(helper: NetworkHelper, buscas: List<String>): IdsExternos? {
        for (busca in buscas.take(3)) {
            try {
                val url = "https://api.mangadex.org/manga".toHttpUrl().newBuilder()
                    .addQueryParameter("title", busca.trim())
                    .addQueryParameter("limit", "5")
                    .addQueryParameter("contentRating[]", "safe")
                    .addQueryParameter("contentRating[]", "suggestive")
                    .addQueryParameter("contentRating[]", "erotica")
                    .build()
                val body = helper.client.newCall(
                    Request.Builder().url(url).header("User-Agent", "LeitorManga/1.0").build(),
                ).awaitSuccess().use { it.body.string() }
                val alvo = JujuFichaIds.normalizar(busca)
                val lista = json.parseToJsonElement(body).jsonObject["data"] as? JsonArray ?: continue
                for (item in lista) {
                    val attr = (item as? JsonObject)?.get("attributes") as? JsonObject ?: continue
                    val titulos = buildList {
                        (attr["title"] as? JsonObject)?.values?.forEach { v -> v.text()?.let(::add) }
                        (attr["altTitles"] as? JsonArray).orEmpty().forEach { o ->
                            (o as? JsonObject)?.values?.forEach { v -> v.text()?.let(::add) }
                        }
                    }
                    if (titulos.none { JujuFichaIds.normalizar(it) == alvo }) continue
                    val links = attr["links"] as? JsonObject
                    val al = links?.get("al").text()?.toIntOrNull()
                    val mal = links?.get("mal").text()?.toIntOrNull()
                    if (al != null || mal != null) return IdsExternos(al, mal)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                continue
            }
        }
        return null
    }

    /** Junta os nomes achados no aparelho ao JSON do /api/meta (vai junto para o cache). */
    private fun comNomes(body: String?, nomes: JujuNomes?): String? {
        if (nomes == null) return body
        val root = body?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
        val obj = buildJsonObject {
            put("en", nomes.en)
            put("romaji", nomes.romaji)
            put("nativo", nomes.nativo)
            put("pais", nomes.pais)
            put("anilist", nomes.anilistId)
            put("mal", nomes.malId)
            put("outros", JsonArray(nomes.outros.map { kotlinx.serialization.json.JsonPrimitive(it) }))
        }
        return JsonObject((root ?: JsonObject(emptyMap())) + ("nomes_aparelho" to obj)).toString()
    }

    /**
     * MangaUpdates (do aparelho): acha a série cujo título ou nome associado é igual (sem acento/pontuação) a uma
     * das buscas e devolve o título principal + nomes associados (inglês, romaji, coreano, japonês...).
     */
    private suspend fun nomesMangaUpdates(helper: NetworkHelper, buscas: List<String>): List<String> {
        val norm = eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic::normalizeTitle
        for (busca in buscas.take(3)) {
            try {
                val payload = buildJsonObject {
                    put("search", busca.trim())
                    put("perpage", 5)
                }.toString()
                val req = Request.Builder()
                    .url("https://api.mangaupdates.com/v1/series/search")
                    .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                val body = helper.client.newCall(req).awaitSuccess().use { it.body.string() }
                val results = json.parseToJsonElement(body).jsonObject["results"] as? JsonArray ?: continue
                val alvo = norm(busca)
                val achado = results.mapNotNull { it as? JsonObject }.firstOrNull { r ->
                    val rec = r["record"] as? JsonObject
                    norm(r["hit_title"].text()) == alvo || norm(rec?.get("title").text()) == alvo
                } ?: continue
                val rec = achado["record"] as? JsonObject ?: continue
                val id = rec["series_id"]?.jsonPrimitive?.longOrNull ?: continue
                val principal = rec["title"].text()
                val serie = helper.client.newCall(Request.Builder().url("https://api.mangaupdates.com/v1/series/$id").build())
                    .awaitSuccess().use { it.body.string() }
                val associados = (json.parseToJsonElement(serie).jsonObject["associated"] as? JsonArray).orEmpty()
                    .mapNotNull { (it as? JsonObject)?.get("title").text() }
                // nomes em alfabeto latino primeiro (o AniList busca melhor por eles)
                return (listOfNotNull(principal) + associados.sortedBy { n -> n.any { it.code > 0x24F } })
                    .filterNot { norm(it) == alvo }
                    .distinctBy { norm(it) }
                    .take(10)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                continue
            }
        }
        return emptyList()
    }

    /** Resultado da busca manual no AniList. */
    @Immutable
    data class Candidato(val id: Int, val titulo: String, val ano: Int?, val formato: String?, val capa: String?)

    suspend fun buscarAniList(termo: String): List<Candidato> = try {
        withIOContext {
            val helper: NetworkHelper = Injekt.get()
            val query = """
                query (${'$'}s: String) {
                  Page(perPage: 15) {
                    media(search: ${'$'}s, type: MANGA) {
                      id format startDate { year } coverImage { medium }
                      title { romaji english }
                    }
                  }
                }
            """.trimIndent()
            val payload = buildJsonObject {
                put("query", query)
                put("variables", buildJsonObject { put("s", termo.trim()) })
            }.toString()
            val req = Request.Builder().url(ANILIST_URL)
                .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType())).build()
            val body = helper.client.newCall(req).awaitSuccess().use { it.body.string() }
            val lista = json.parseToJsonElement(body).jsonObject["data"]?.jsonObject?.get("Page")?.jsonObject
                ?.get("media") as? JsonArray ?: return@withIOContext emptyList()
            lista.mapNotNull {
                val o = it as? JsonObject ?: return@mapNotNull null
                val id = o["id"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
                val t = o["title"] as? JsonObject
                val titulo = t?.get("english").text() ?: t?.get("romaji").text() ?: return@mapNotNull null
                Candidato(
                    id,
                    titulo,
                    (o["startDate"] as? JsonObject)?.get("year")?.jsonPrimitive?.intOrNull,
                    o["format"].text(),
                    (o["coverImage"] as? JsonObject)?.get("medium").text(),
                )
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    internal fun parse(jsonString: String): JujuMeta? {
        val root = json.parseToJsonElement(jsonString) as? JsonObject ?: return null
        val notas = root["notas"] as? JsonObject
        val comunidade = notas.score("comunidade")
        val mal = notas.score("mal")
        val descricao = root["descricao"].text()
        val links = (root["links"] as? JsonArray).orEmpty().mapNotNull {
            val obj = it as? JsonObject ?: return@mapNotNull null
            val nome = obj["nome"].text() ?: return@mapNotNull null
            val url = obj["url"].text() ?: return@mapNotNull null
            JujuLink(nome, url)
        }
        val classificacao = root["classificacao"] as? JsonObject
        val generos = classificacao.rotulos("generos")
        val temas = classificacao.rotulos("temas")
        val fontes = (notas?.get("fontes") as? JsonArray).orEmpty().mapNotNull {
            val o = it as? JsonObject ?: return@mapNotNull null
            val nome = o["nome"].text() ?: return@mapNotNull null
            val valor = o["valor"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
            JujuFonte(nome, valor)
        }
        val confianca = ((notas?.get("comunidade") as? JsonObject)?.get("confianca")).text()
        val nomes = (root["nomes_aparelho"] as? JsonObject)?.let { n ->
            JujuNomes(
                en = n["en"].text(),
                romaji = n["romaji"].text(),
                nativo = n["nativo"].text(),
                pais = n["pais"].text(),
                outros = (n["outros"] as? JsonArray).orEmpty().mapNotNull { it.text() },
                anilistId = n["anilist"]?.jsonPrimitive?.intOrNull,
                malId = n["mal"]?.jsonPrimitive?.intOrNull,
            )
        }
        val titulosPt = (root["titulos_pt"] as? JsonArray).orEmpty().mapNotNull { it.text() }
        if (comunidade == null && mal == null && descricao == null && links.isEmpty() && generos.isEmpty() &&
            temas.isEmpty() && nomes == null && titulosPt.isEmpty()
        ) {
            return null
        }
        return JujuMeta(
            comunidade,
            mal,
            root["status"].text(),
            descricao,
            links,
            generos,
            temas,
            fontes,
            confianca,
            nomes,
            titulosPt,
        )
    }

    private fun JsonObject?.rotulos(key: String): List<String> = (this?.get(key) as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonObject)?.get("rotulo").text() }

    private fun JsonObject?.score(key: String): JujuScore? {
        val obj = this?.get(key) as? JsonObject ?: return null
        val valor = obj["valor"]?.jsonPrimitive?.doubleOrNull ?: return null
        return JujuScore(valor, obj["votos"]?.jsonPrimitive?.intOrNull ?: 0)
    }

    private fun JsonElement?.text(): String? = this?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
}

/** Estado da ficha de uma obra: `meta` (null se não achou), `carregando` e `vincular` (vínculo manual com um id do AniList). */
@Stable
class JujuFichaState(
    val meta: JujuMeta?,
    val carregando: Boolean,
    val vincular: (Int) -> Unit,
    /** Títulos para buscar a obra (fonte + alternativos da descrição + nomes achados). */
    val buscas: List<String> = emptyList(),
)

private fun chaveVinculo(mangaId: Long) = "juju_vinculo_$mangaId"

/** id do AniList da mesma obra em outra fonte: membros do grupo ou entrada da biblioteca com o mesmo título. */
private suspend fun anilistDaMesmaObra(manga: Manga): Int? {
    val grupo = eu.kanade.tachiyomi.ui.manga.fontes.ObraGrupo
    grupo.outros(manga.id).firstNotNullOfOrNull { JujuMetaRepository.nomesEmCache(it)?.anilistId }?.let { return it }
    grupo.chaveDe(manga.id)?.takeIf { it.startsWith("a") }?.drop(1)?.toIntOrNull()?.let { return it }
    val norm = eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic::normalizeTitle
    val alvos = setOf(norm(manga.ogTitle), norm(manga.title)).filter { it.length >= 4 }.toSet()
    if (alvos.isEmpty()) return null
    val iguais = runCatching { Injekt.get<tachiyomi.domain.manga.interactor.GetLibraryManga>().await() }
        .getOrDefault(emptyList())
        .map { it.manga }
        .filter { it.id != manga.id && (norm(it.ogTitle) in alvos || norm(it.title) in alvos) }
    for (outra in iguais) {
        val id = JujuMetaRepository.nomesEmCache(outra.id)?.anilistId ?: continue
        grupo.chave(id, null)?.let { grupo.registrar(it, outra.id) }
        return id
    }
    return null
}

/**
 * Identifica a obra e carrega a ficha (cache ou rede); também põe a obra no grupo da mesma obra em outras fontes e
 * traz a leitura feita nelas. [aoCarregar] recebe a ficha assim que ela chega (antes do grupo e da sincronização).
 */
suspend fun carregarFicha(manga: Manga, aoCarregar: (JujuMeta?) -> Unit = {}): Pair<JujuMeta?, List<String>> {
    val tracks = withIOContext {
        runCatching { Injekt.get<GetTracks>().await(manga.id) }.getOrDefault(emptyList())
    }.map { it.trackerId to it.remoteId }
    val manual = Injekt.get<PreferenceStore>().getString(chaveVinculo(manga.id)).get().toIntOrNull()
    // Artur: sem vínculo próprio, usa o AniList da mesma obra em outra fonte (grupo ou mesmo título na biblioteca)
    val daMesmaObra = if (manual == null) withIOContext { anilistDaMesmaObra(manga) } else null
    val ident = JujuFichaIds.identificar(tracks, manual ?: daMesmaObra, manga.title, manga.description)
    val meta = JujuMetaRepository.fetch(manga.id, ident)
    aoCarregar(meta)
    // mesma obra em várias fontes: entra no grupo e traz a leitura feita nas outras fontes
    eu.kanade.tachiyomi.ui.manga.fontes.ObraGrupo.chave(meta?.nomes?.anilistId ?: daMesmaObra, meta?.nomes?.en)
        ?.let { eu.kanade.tachiyomi.ui.manga.fontes.ObraGrupo.registrar(it, manga.id) }
    eu.kanade.tachiyomi.ui.manga.fontes.ObraGrupo.sincronizarLeitura(manga.id)
    return meta to ident.buscas
}

/** Fichas da biblioteca carregadas em segundo plano (abre a página da obra já com a ficha). */
suspend fun preaquecerFichas(mangas: List<Manga>, max: Int = 25) {
    var feitas = 0
    for (m in mangas) {
        if (feitas >= max) break
        if (JujuMetaRepository.nomesEmCache(m.id) != null) continue
        feitas++
        try {
            carregarFicha(m)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // segue para a próxima obra
        }
    }
}

@Composable
fun rememberJujuFicha(manga: Manga): JujuFichaState {
    var recarga by remember(manga.id) { mutableIntStateOf(0) }
    val buscasBase = remember(manga.id, manga.title, manga.description) {
        listOf(manga.title) + JujuFichaIds.titulosAlternativos(manga.description)
    }
    val resultado by produceState<Pair<JujuMeta?, Boolean>>(null to true, manga.id, manga.title, recarga) {
        value = null to true
        val (meta, buscas) = carregarFicha(manga) { value = it to false }
        // Artur: obra da biblioteca sem MAL => vincula sozinho quando a correspondência é segura
        if (manga.favorite) {
            runCatching {
                eu.kanade.tachiyomi.data.track.AutoRastreioMal.vincular(manga, meta?.nomes, buscas)
            }
        }
    }
    return remember(resultado, manga.id) {
        val nomes = resultado.first?.nomes?.todos().orEmpty()
        val buscas = (buscasBase + nomes)
            .filter { it.isNotBlank() }
            .distinctBy { eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic.normalizeTitle(it) }
        JujuFichaState(resultado.first, resultado.second, { id ->
            Injekt.get<PreferenceStore>().getString(chaveVinculo(manga.id)).set(id.toString())
            JujuMetaRepository.limparCache(manga.id)
            recarga++
        }, buscas)
    }
}

/** Ficha com os 3 estados: carregando, ficha (com "Trocar obra") ou "não encontrada · Buscar". */
@Composable
fun JujuFichaHost(
    ficha: JujuFichaState,
    titulo: String,
    showOriginal: Boolean,
    onToggleOriginal: () -> Unit,
    tituloPt: String? = null,
    notasNoCabecalho: Boolean = false,
    // Artur: com [sinopseComoBotao], a sinopse fica no botão "Sinopse" da fileira de ações (abaixo da capa), que abre
    // o painel (SinopseSheet, desenhado pela página da obra) com a traduzida e "Ver original"
    sinopseComoBotao: Boolean = false,
) {
    var buscando by remember { mutableStateOf(false) }
    val meta = ficha.meta
    when {
        meta != null -> JujuFicha(
            meta,
            showOriginal,
            onToggleOriginal,
            onTrocar = null,
            tituloPt = tituloPt,
            notasNoCabecalho = notasNoCabecalho,
            sinopseNaFileira = sinopseComoBotao,
        )
        ficha.carregando -> Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
            Text(
                stringResource(KMR.strings.ficha_loading),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
        }
        else -> Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = { buscando = true },
                modifier = Modifier.weight(1f, fill = false),
            ) { Text(stringResource(KMR.strings.ficha_not_found_search)) }
        }
    }
    if (buscando) {
        JujuBuscaSheet(
            // Artur: o título da fonte costuma estar em português; começa pelos nomes em alfabeto latino (inglês)
            alternativas = (ficha.buscas.drop(1).filter { JujuFichaIds.latino(it) } + titulo).distinct(),
            onEscolher = {
                buscando = false
                ficha.vincular(it)
            },
            onDismiss = { buscando = false },
        )
    }
}

@Composable
private fun JujuBuscaSheet(alternativas: List<String>, onEscolher: (Int) -> Unit, onDismiss: () -> Unit) {
    var indice by remember { mutableIntStateOf(0) }
    var termo by remember { mutableStateOf(alternativas.firstOrNull().orEmpty()) }
    var lista by remember { mutableStateOf<List<JujuMetaRepository.Candidato>?>(null) }
    LaunchedEffect(termo) {
        lista = null
        if (termo.isBlank()) {
            lista = emptyList()
            return@LaunchedEffect
        }
        delay(500)
        val achados = JujuMetaRepository.buscarAniList(termo)
        // nada com este nome => tenta sozinho o próximo nome conhecido da obra
        if (achados.isEmpty() && termo == alternativas.getOrNull(indice) && indice + 1 < alternativas.size) {
            indice++
            termo = alternativas[indice]
            return@LaunchedEffect
        }
        lista = achados
    }
    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = termo,
                onValueChange = { termo = it },
                singleLine = true,
                label = { Text(stringResource(KMR.strings.ficha_search_hint)) },
                modifier = Modifier.fillMaxWidth(),
            )
            val itens = lista
            when {
                itens == null -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                itens.isEmpty() -> Text(
                    stringResource(KMR.strings.ficha_search_empty),
                    style = MaterialTheme.typography.bodyMedium,
                )
                else -> LazyColumn(
                    modifier = Modifier.heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(itens, key = { it.id }) { c ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable { onEscolher(c.id) },
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(
                                model = c.capa,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(width = 44.dp, height = 62.dp).clip(RoundedCornerShape(6.dp)),
                            )
                            Column {
                                Text(c.titulo, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
                                Text(
                                    listOfNotNull(c.ano?.toString(), c.formato).joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun JujuFicha(
    meta: JujuMeta,
    showOriginal: Boolean,
    onToggleOriginal: () -> Unit,
    modifier: Modifier = Modifier,
    onTrocar: (() -> Unit)? = null,
    tituloPt: String? = null,
    // Artur: notas, status e links já aparecem ao lado da capa (3ª rodada)
    notasNoCabecalho: Boolean = false,
    // Artur: sinopse no botão da fileira de ações (o "Ver original" fica dentro do painel)
    sinopseNaFileira: Boolean = false,
) {
    // Artur: ficha compacta (25/12): notas numa linha, nomes por idioma, gêneros/temas em pílulas pequenas
    val uriHandler = LocalUriHandler.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!notasNoCabecalho && (meta.comunidade != null || meta.mal != null || meta.linhaFontes != null)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                meta.comunidade?.let { ScoreBlock(label = "★", score = it, big = true) }
                meta.mal?.let { ScoreBlock(label = "MAL", score = it, big = false) }
                meta.linhaFontes?.let {
                    Text(
                        text = if (meta.confianca == "baixa") "$it · ${stringResource(KMR.strings.ficha_few_votes)}" else it,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        meta.status?.takeIf { !notasNoCabecalho }?.let {
            Text(text = it, style = MaterialTheme.typography.bodySmall)
        }
        meta.nomes?.let { NomesDaObra(it, tituloPt) }
        if (meta.generos.isNotEmpty() || meta.temas.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(meta.generos.size) { i -> Pilula(meta.generos[i], destaque = true) }
                items(meta.temas.size) { i -> Pilula(meta.temas[i], destaque = false) }
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (!notasNoCabecalho) {
                    items(meta.links) { link ->
                        Pilula(link.nome, destaque = false, onClick = { uriHandler.openUri(link.url) })
                    }
                }
            }
            if (!sinopseNaFileira && meta.descricao != null) {
                TextButton(onClick = onToggleOriginal, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(
                        stringResource(
                            if (showOriginal) KMR.strings.ficha_view_translated else KMR.strings.ficha_view_original,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            onTrocar?.let {
                TextButton(onClick = it, contentPadding = PaddingValues(horizontal = 6.dp)) {
                    Text(stringResource(KMR.strings.ficha_change_work), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** Nomes da obra: só inglês, português (título da fonte em PT) e o original; tocar copia o nome. */
@Composable
private fun NomesDaObra(nomes: JujuNomes, tituloPt: String?) {
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val itens = buildList {
        (nomes.en ?: nomes.romaji)?.let { add("EN" to it) }
        tituloPt?.let { add("PT" to it) }
        nomes.nativo?.let { add(nomes.rotuloNativo to it) }
    }.distinctBy { eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic.normalizeTitle(it.second) }
    if (itens.isEmpty()) return
    // Artur: sem o rótulo "Também conhecido como" (3ª rodada); só as pílulas EN/PT/original
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(itens.size) { i ->
                val (rotulo, nome) = itens[i]
                Pilula(
                    texto = "$rotulo · $nome",
                    destaque = false,
                    onClick = {
                        clipboard.setText(AnnotatedString(nome))
                        context.toast(nome)
                    },
                )
            }
        }
    }
}

@Composable
private fun Pilula(texto: String, destaque: Boolean, onClick: (() -> Unit)? = null) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (destaque) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
        border = if (destaque) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = if (onClick != null) Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick) else Modifier,
    ) {
        Text(
            text = texto,
            style = MaterialTheme.typography.labelMedium,
            color = if (destaque) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp).widthIn(max = 240.dp),
        )
    }
}

@Composable
private fun ScoreBlock(label: String, score: JujuScore, big: Boolean, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (big) "%.1f".format(score.valor) else "%.2f".format(score.valor),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = if (big) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            if (score.votos > 0) {
                Text(
                    text = abreviar(score.votos),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun abreviar(n: Int): String = when {
    n >= 1_000_000 -> "%.1f mi".format(n / 1_000_000.0)
    n >= 1_000 -> "${n / 1_000} mil"
    else -> n.toString()
}
// Artur <--

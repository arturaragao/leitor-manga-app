package eu.kanade.tachiyomi.ui.manga.fontes

import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getAndSet
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/**
 * Artur: o que "Fontes desta obra" aprende por obra (chave = a do [ObraGrupo]: id AniList ou título inglês), só no
 * aparelho: apelidos (títulos que as fontes PT-BR usam), fontes vinculadas (sourceId+url, não precisa buscar de
 * novo), candidatos rejeitados ("Não é") e nomes PT de fora (MangaDex/MangaUpdates, renovados a cada 14 dias).
 */
object ApelidosObra {

    private const val VALIDADE_EXTERNOS_MS = 14L * 24 * 60 * 60 * 1000
    private val json = Json { ignoreUnknownKeys = true }
    private val prefs get() = Injekt.get<PreferenceStore>()

    private fun pref(nome: String, chave: String) = prefs.getString(Preference.appStateKey("artur_${nome}_$chave"), "")

    private fun norm(s: String) = FontesDaObraLogic.normalizar(s).ifEmpty { s.lowercase() }

    /** Apelidos confirmados (mais novo primeiro). */
    fun apelidos(chave: String?): List<String> = chave?.let { FontesPtLogic.linhas(pref("apelidos", it).get()) }.orEmpty()

    /** Nomes PT vindos de fora (MangaDex/MangaUpdates/AniList), já guardados. */
    fun externosGuardados(chave: String?): List<String> =
        chave?.let { FontesPtLogic.linhas(pref("apelidos_ext", it).get()) }.orEmpty()

    fun vinculos(chave: String?): List<FontesPtLogic.Vinculo> =
        chave?.let { FontesPtLogic.linhas(pref("vinculos", it).get()).mapNotNull(FontesPtLogic::decodificar) }.orEmpty()

    fun rejeitados(chave: String?): Set<String> = chave?.let { FontesPtLogic.linhas(pref("rejeitados", it).get()).toSet() }.orEmpty()

    fun aprenderApelido(chave: String?, titulo: String?) {
        if (chave == null || titulo.isNullOrBlank() || FontesDaObraLogic.normalizar(titulo).length < 3) return
        pref("apelidos", chave).getAndSet { FontesPtLogic.adicionarLinha(it, titulo, FontesPtLogic.MAX_APELIDOS, ::norm) }
    }

    /**
     * Guarda a fonte vinculada (uma por fonte) e o título dela como apelido ([apelido] = false para fontes que não são
     * PT-BR: o título é inglês e não precisa virar termo das fontes PT); tira dos rejeitados.
     */
    fun vincular(chave: String?, v: FontesPtLogic.Vinculo, apelido: Boolean = true) {
        if (chave == null) return
        if (apelido) aprenderApelido(chave, v.titulo)
        pref("vinculos", chave).getAndSet {
            FontesPtLogic.adicionarLinha(it, FontesPtLogic.codificar(v), FontesPtLogic.MAX_VINCULOS) { l -> l.substringBefore('\t') }
        }
        val rejeito = FontesPtLogic.chaveRejeito(v.sourceId, v.url)
        pref("rejeitados", chave).getAndSet { t -> FontesPtLogic.linhas(t).filter { it != rejeito }.joinToString("\n") }
    }

    fun rejeitar(chave: String?, sourceId: Long, url: String) {
        if (chave == null) return
        pref("rejeitados", chave).getAndSet {
            FontesPtLogic.adicionarLinha(it, FontesPtLogic.chaveRejeito(sourceId, url), FontesPtLogic.MAX_REJEITADOS)
        }
    }

    /**
     * Nomes com cara de português que outras bases conhecem: altTitles pt/pt-br do MangaDex (a obra com o mesmo id
     * AniList ou título igual) e nomes associados do MangaUpdates. Busca na rede no máximo a cada 14 dias.
     */
    suspend fun externos(chave: String?, ingles: String?, anilistId: Int?): List<String> {
        if (chave == null || ingles.isNullOrBlank()) return emptyList()
        val tempo = prefs.getLong(Preference.appStateKey("artur_apelidos_ext_t_$chave"), 0L)
        if (System.currentTimeMillis() - tempo.get() < VALIDADE_EXTERNOS_MS) return externosGuardados(chave)
        val helper = Injekt.get<NetworkHelper>()
        val achados = coroutineScope {
            val md = async { ptMangaDex(helper, ingles, anilistId) }
            val mu = async { ptMangaUpdates(helper, ingles) }
            (md.await() + mu.await()).distinctBy(::norm).take(FontesPtLogic.MAX_APELIDOS)
        }
        pref("apelidos_ext", chave).set(achados.joinToString("\n"))
        tempo.set(System.currentTimeMillis())
        return achados
    }

    private fun JsonElement?.texto(): String? = (this as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private suspend fun ptMangaDex(helper: NetworkHelper, ingles: String, anilistId: Int?): List<String> = try {
        val url = "https://api.mangadex.org/manga".toHttpUrl().newBuilder()
            .addQueryParameter("title", ingles.trim())
            .addQueryParameter("limit", "5")
            .addQueryParameter("contentRating[]", "safe")
            .addQueryParameter("contentRating[]", "suggestive")
            .addQueryParameter("contentRating[]", "erotica")
            .build()
        val body = helper.client.newCall(Request.Builder().url(url).header("User-Agent", "LeitorManga/1.0").build())
            .awaitSuccess().use { it.body.string() }
        val alvo = norm(ingles)
        val lista = (json.parseToJsonElement(body).jsonObject["data"] as? JsonArray).orEmpty()
        val obra = lista.mapNotNull { (it as? JsonObject)?.get("attributes") as? JsonObject }.firstOrNull { attr ->
            val al = (attr["links"] as? JsonObject)?.get("al").texto()?.toIntOrNull()
            if (anilistId != null && al != null) {
                al == anilistId
            } else {
                val titulos = (attr["title"] as? JsonObject)?.values.orEmpty() +
                    (attr["altTitles"] as? JsonArray).orEmpty().flatMap { (it as? JsonObject)?.values.orEmpty() }
                titulos.any { t -> t.texto()?.let(::norm) == alvo }
            }
        }
        (obra?.get("altTitles") as? JsonArray).orEmpty().flatMap { o ->
            (o as? JsonObject)?.entries.orEmpty().mapNotNull { (lang, v) ->
                v.texto()?.takeIf { lang.lowercase().startsWith("pt") || FontesPtLogic.pareceNomePt(it) }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    private suspend fun ptMangaUpdates(helper: NetworkHelper, ingles: String): List<String> = try {
        val payload = buildJsonObject {
            put("search", ingles.trim())
            put("perpage", 5)
        }.toString()
        val req = Request.Builder()
            .url("https://api.mangaupdates.com/v1/series/search")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        val body = helper.client.newCall(req).awaitSuccess().use { it.body.string() }
        val alvo = norm(ingles)
        val achado = (json.parseToJsonElement(body).jsonObject["results"] as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .firstOrNull { r ->
                norm(r["hit_title"].texto().orEmpty()) == alvo ||
                    norm((r["record"] as? JsonObject)?.get("title").texto().orEmpty()) == alvo
            }
        val id = (achado?.get("record") as? JsonObject)?.get("series_id")?.jsonPrimitive?.longOrNull
        if (id == null) {
            emptyList()
        } else {
            val serie = helper.client.newCall(Request.Builder().url("https://api.mangaupdates.com/v1/series/$id").build())
                .awaitSuccess().use { it.body.string() }
            (json.parseToJsonElement(serie).jsonObject["associated"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.get("title").texto() }
                .filter(FontesPtLogic::pareceNomePt)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
}
// KMK <--

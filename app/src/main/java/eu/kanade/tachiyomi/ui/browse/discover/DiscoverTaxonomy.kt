package eu.kanade.tachiyomi.ui.browse.discover

import android.app.Application
import androidx.compose.runtime.Immutable
import eu.kanade.presentation.manga.components.JujuMetaRepository
import eu.kanade.tachiyomi.BuildConfig
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import logcat.LogPriority
import okhttp3.Request
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import kotlin.coroutines.cancellation.CancellationException

// KMK -->
/**
 * Taxonomia do Descobrir: generos (inclui compostos e por pais), temas agrupados e faixas padrao.
 * Fonte unica: worker/src/taxonomia.json do juju-manga (GET /api/taxonomia). Vale a copia do Worker guardada em disco
 * ou, sem ela, o asset embutido taxonomia.json (gerado por tools/gerar_taxonomia.mjs).
 * `genres` e `tags` de um genero entram na consulta como OR (genre_in / tag_in do AniList); `country` filtra o formato.
 */
@Immutable
data class DiscoverGenre(
    val id: String,
    val label: String,
    val genres: List<String>,
    val tags: List<String>,
    val country: String?,
)

@Immutable
data class DiscoverTheme(val label: String, val tag: String, val group: String)

/** Conteudo carregado: generos, temas e ids das faixas padrao (formato do Android: p:<preset> / g:<id>). */
class DiscoverTaxonomyData(
    val genres: List<DiscoverGenre>,
    val themes: List<DiscoverTheme>,
    val defaultRails: List<String>,
) {
    val themeGroups: List<String> = themes.map { it.group }.distinct()
    val genreById: Map<String, DiscoverGenre> = genres.associateBy { it.id }

    companion object {
        private val PRESET_RAIL = mapOf(
            "trending" to "p:trending",
            "top" to "p:top",
            "popular" to "p:popular",
            "recent" to "p:newest",
            "for-you" to "p:foryou",
        )
        private val json = Json { ignoreUnknownKeys = true }

        /** JSON do Worker/asset -> dados; null se faltar algo (nunca deixa o app sem taxonomia). */
        fun parse(text: String): DiscoverTaxonomyData? = try {
            val root = json.parseToJsonElement(text).jsonObject
            fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull
            fun JsonObject.strs(k: String) = (this[k] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
            val genres = root["generos"]!!.jsonArray.map {
                val o = it.jsonObject
                DiscoverGenre(o.str("id")!!, o.str("rotulo")!!, o.strs("genres"), o.strs("tags"), o.str("country"))
            }
            // Tema com "tag": null (ex.: slow-burn) existe só para a ficha, não serve de filtro do Navegar: ignorado aqui.
            val themes = root["temas"]!!.jsonArray.mapNotNull {
                val o = it.jsonObject
                val tag = o.str("tag") ?: return@mapNotNull null
                DiscoverTheme(o.str("rotulo")!!, tag, o.str("grupo")!!)
            }
            val ids = genres.map { it.id }.toSet()
            val rails = root["faixasPadrao"]!!.jsonArray.mapNotNull {
                val o = it.jsonObject
                val sel = o.strs("sel").firstOrNull()
                if (sel != null) "g:$sel".takeIf { sel in ids } else PRESET_RAIL[o.str("preset")]
            }
            if (genres.isEmpty() || themes.isEmpty() || rails.isEmpty()) null else DiscoverTaxonomyData(genres, themes, rails)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }
}

object DiscoverTaxonomy {
    private const val ASSET = "taxonomia.json"

    @Volatile
    private var data: DiscoverTaxonomyData = load()

    val GENRES: List<DiscoverGenre> get() = data.genres
    val THEMES: List<DiscoverTheme> get() = data.themes

    /** Ordem dos grupos de temas na folha de filtros. */
    val THEME_GROUPS: List<String> get() = data.themeGroups

    /** Ids das faixas padrao (formato do Android), na ordem. */
    val DEFAULT_RAILS: List<String> get() = data.defaultRails

    /** Generos que so existem no modo privado (cofre aberto + +18). Ficam so no app, nunca no Worker. */
    val ADULT_GENRE_IDS: Set<String> = setOf("ecchi")

    val genreById: Map<String, DiscoverGenre> get() = data.genreById

    private fun cacheFile(): File = File(Injekt.get<Application>().cacheDir, ASSET)

    // copia do Worker em disco (se valida e baixada DEPOIS da ultima atualizacao do app) > asset embutido.
    // Copia velha de antes de atualizar o app perdia para o asset novo (temas novos nao apareciam).
    // (em teste de unidade o asset entra como resource)
    private fun load(): DiscoverTaxonomyData {
        runCatching {
            val app = Injekt.get<Application>()
            val f = cacheFile()
            val instalado = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            if (f.lastModified() >= instalado) DiscoverTaxonomyData.parse(f.readText()) else null
        }.getOrNull()?.let { return it }
        val embedded = runCatching { Injekt.get<Application>().assets.open(ASSET).bufferedReader().use { it.readText() } }.getOrNull()
            ?: DiscoverTaxonomy::class.java.classLoader?.getResourceAsStream(ASSET)?.bufferedReader()?.use { it.readText() }
        return DiscoverTaxonomyData.parse(embedded ?: error("taxonomia.json embutido ausente"))
            ?: error("taxonomia.json embutido invalido")
    }

    /** Busca /api/taxonomia e guarda em disco para a proxima abertura; qualquer falha mantem a copia atual. */
    suspend fun refresh() {
        if (BuildConfig.JUJU_APP_KEY.isBlank()) return
        try {
            withIOContext {
                val request = Request.Builder()
                    .url("${JujuMetaRepository.BASE_URL}/api/taxonomia")
                    .header("X-Juju-App-Key", BuildConfig.JUJU_APP_KEY)
                    .build()
                val body = Injekt.get<NetworkHelper>().client.newCall(request).awaitSuccess().use { it.body.string() }
                if (DiscoverTaxonomyData.parse(body) != null) cacheFile().writeText(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.WARN, e) { "taxonomia: sem atualizacao do Worker" }
        }
    }
}
// KMK <--

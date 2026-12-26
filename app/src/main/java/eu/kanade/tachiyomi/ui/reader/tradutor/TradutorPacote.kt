package eu.kanade.tachiyomi.ui.reader.tradutor

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// KMK -->
/** `pacote.json` (formato em tools/tradutor/README.md). Coordenadas nas páginas ORIGINAIS. */
@Serializable
data class TradutorPacote(
    val paginas: List<Pagina> = emptyList(),
) {
    @Serializable
    data class Pagina(
        val indice: Int,
        val w: Int,
        val h: Int,
        val regioes: List<Regiao> = emptyList(),
    )

    @Serializable
    data class Regiao(
        val id: String = "",
        val x: Int = 0,
        val y: Int = 0,
        val w: Int = 0,
        val h: Int = 0,
        val patch: String? = null,
        val caixa_texto: Caixa,
        val fonte_px: Double = 20.0,
        val cor: String = "#000000",
        val contorno: String = "#ffffff",
        val pt: String = "",
    )

    @Serializable
    data class Caixa(val x: Double, val y: Double, val w: Double, val h: Double)

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true // id numérico do Colab vira String
            coerceInputValues = true // contorno/cor null -> padrão
        }

        fun parse(texto: String): TradutorPacote? = try {
            json.decodeFromString<TradutorPacote>(texto).takeIf { it.paginas.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }
}
// KMK <--

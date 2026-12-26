package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.ui.manga.fontes.FontesPtLogic

// KMK -->
/** Artur: funções puras da troca de fonte quando um capítulo não abre (testáveis sem rede). */
object CapituloOutraFonteLogic {

    /** Uma fonte onde a mesma obra existe. [mangaIdLocal] = obra já no banco (capítulos e downloads locais). */
    data class Opcao(
        val sourceId: Long,
        val lang: String,
        val url: String,
        val titulo: String,
        val mangaIdLocal: Long? = null,
    )

    /** Mesmo número de capítulo (91.0999… = 91.1); números desconhecidos (< 0) nunca casam. */
    fun mesmoNumero(a: Double, b: Double): Boolean =
        a >= 0 && b >= 0 && FontesPtLogic.arredondar(a) == FontesPtLogic.arredondar(b)

    /**
     * Ordem de tentativa: PT-BR primeiro, depois as demais; obra já no banco antes de vínculo/busca; uma por fonte;
     * sem a fonte que falhou, as que já falharam há pouco e as desativadas. No resto, a ordem em que foram achadas.
     */
    fun ordenar(opcoes: List<Opcao>, atual: Long, falhas: Set<Long>, desativadas: Set<Long>): List<Opcao> =
        opcoes
            .filter {
                it.sourceId != atual && it.sourceId !in falhas && it.sourceId !in desativadas && it.url.isNotBlank()
            }
            .sortedWith(
                compareBy({ if (FontesPtLogic.ehPt(it.lang)) 0 else 1 }, { if (it.mangaIdLocal != null) 0 else 1 }),
            )
            .distinctBy { it.sourceId }

    /** O primeiro capítulo da lista (ordem da fonte) com o mesmo número. */
    fun <T> achar(capitulos: List<T>, numero: Double, numeroDe: (T) -> Double): T? =
        capitulos.firstOrNull { mesmoNumero(numeroDe(it), numero) }
}
// KMK <--

package eu.kanade.tachiyomi.ui.history

// KMK -->
/**
 * Artur: regras puras do Histórico (testáveis sem banco).
 * - Uma linha por obra: as entradas das várias fontes da mesma obra (grupo [eu.kanade.tachiyomi.ui.manga.fontes.ObraGrupo]
 *   ou mesmo título) viram uma só, mostrando a leitura mais recente de verdade.
 * - O leitor só grava histórico quando o capítulo foi lido de fato (página mostrada e o usuário ficou ou mudou de página).
 */
object HistoricoPorObra {

    /** Tempo mínimo com o capítulo na tela para contar como leitura (sem mudar de página). */
    const val LEITURA_MINIMA_MS = 5_000L

    /** Entrada com menos tempo de leitura acumulado que isso não vira a linha da obra se houver outra melhor. */
    const val DURACAO_REAL_MS = 3_000L

    data class Linha<T>(val principal: T, val membros: List<T>)

    /**
     * Capítulo lido de verdade: a 1ª página apareceu na tela em [inicioMs] e o usuário passou por pelo menos 2 páginas
     * ou ficou [LEITURA_MINIMA_MS]. Sem página mostrada (abriu em segundo plano, falhou, só pré-carregou) = não.
     */
    fun leituraReal(inicioMs: Long?, paginasDistintas: Int, agoraMs: Long): Boolean =
        inicioMs != null && (paginasDistintas >= 2 || agoraMs - inicioMs >= LEITURA_MINIMA_MS)

    /**
     * Junta as entradas que têm alguma chave em comum ([chaves]: grupo da obra, títulos normalizados…). A linha fica com
     * a entrada mais recente que tem leitura real ([DURACAO_REAL_MS]) ou, se nenhuma tem, a mais recente. Linhas em
     * ordem de leitura (mais recente primeiro).
     */
    fun <T> agrupar(
        itens: List<T>,
        chaves: (T) -> List<String>,
        lidoEm: (T) -> Long,
        duracao: (T) -> Long,
    ): List<Linha<T>> {
        val pai = IntArray(itens.size) { it }
        fun raiz(i: Int): Int {
            var r = i
            while (pai[r] != r) r = pai[r]
            var j = i
            while (pai[j] != r) {
                val p = pai[j]
                pai[j] = r
                j = p
            }
            return r
        }
        val dono = HashMap<String, Int>()
        itens.forEachIndexed { i, item ->
            chaves(item).forEach { chave ->
                val outro = dono.putIfAbsent(chave, i)
                if (outro != null) {
                    val a = raiz(outro)
                    val b = raiz(i)
                    if (a != b) pai[b] = a
                }
            }
        }
        return itens.indices.groupBy(::raiz).values
            .map { indices ->
                val membros = indices.map { itens[it] }.sortedByDescending(lidoEm)
                Linha(membros.firstOrNull { duracao(it) >= DURACAO_REAL_MS } ?: membros.first(), membros)
            }
            .sortedByDescending { lidoEm(it.principal) }
    }
}
// KMK <--

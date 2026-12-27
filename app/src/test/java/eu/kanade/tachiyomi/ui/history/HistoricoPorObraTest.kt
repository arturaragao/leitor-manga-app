package eu.kanade.tachiyomi.ui.history

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HistoricoPorObraTest {

    private data class H(val manga: Long, val cap: Double, val em: Long, val dur: Long, val chaves: List<String>)

    private fun agrupar(vararg itens: H) =
        HistoricoPorObra.agrupar(itens.toList(), { it.chaves }, { it.em }, { it.dur })

    @Test
    fun `fontes da mesma obra viram uma linha com a leitura mais recente`() {
        val linhas = agrupar(
            H(1, 54.0, em = 300, dur = 60_000, chaves = listOf("a1", "tsss")),
            H(2, 53.0, em = 200, dur = 60_000, chaves = listOf("a1")),
            H(3, 53.0, em = 200, dur = 60_000, chaves = listOf("tsss")),
            H(9, 10.0, em = 250, dur = 60_000, chaves = listOf("toutra")),
        )
        linhas.size shouldBe 2
        linhas[0].principal.manga shouldBe 1L
        linhas[0].membros.map { it.manga }.toSet() shouldBe setOf(1L, 2L, 3L)
        linhas[1].principal.manga shouldBe 9L
    }

    @Test
    fun `entrada sem leitura real nao esconde a leitura de verdade`() {
        val linhas = agrupar(
            H(1, 80.0, em = 500, dur = 200, chaves = listOf("a1")),
            H(2, 53.0, em = 400, dur = 90_000, chaves = listOf("a1")),
        )
        linhas.single().principal.cap shouldBe 53.0
    }

    @Test
    fun `sem nenhuma leitura real fica a mais recente`() {
        val linhas = agrupar(
            H(1, 2.0, em = 500, dur = 0, chaves = listOf("a1")),
            H(2, 1.0, em = 400, dur = 0, chaves = listOf("a1")),
        )
        linhas.single().principal.cap shouldBe 2.0
    }

    @Test
    fun `chaves ligam em cadeia e obras sem chave ficam separadas`() {
        val linhas = agrupar(
            H(1, 1.0, em = 3, dur = 9_000, chaves = listOf("a")),
            H(2, 1.0, em = 2, dur = 9_000, chaves = listOf("a", "b")),
            H(3, 1.0, em = 1, dur = 9_000, chaves = listOf("b")),
            H(4, 1.0, em = 4, dur = 9_000, chaves = emptyList()),
            H(5, 1.0, em = 5, dur = 9_000, chaves = emptyList()),
        )
        linhas.map { it.principal.manga } shouldBe listOf(5L, 4L, 1L)
    }

    @Test
    fun `leitura real so com pagina mostrada e tempo ou troca de pagina`() {
        HistoricoPorObra.leituraReal(null, 0, 100_000) shouldBe false
        HistoricoPorObra.leituraReal(1_000, 1, 2_000) shouldBe false
        HistoricoPorObra.leituraReal(1_000, 2, 2_000) shouldBe true
        HistoricoPorObra.leituraReal(1_000, 1, 1_000 + HistoricoPorObra.LEITURA_MINIMA_MS) shouldBe true
    }
}

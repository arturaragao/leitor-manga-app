package eu.kanade.tachiyomi.ui.browse.extension

import eu.kanade.presentation.browse.SourceUiModel
import eu.kanade.tachiyomi.ui.browse.source.SourcesScreenModel
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.source.model.Source

class FontesAtalhosTest {

    private fun fonte(id: Long, lang: String = "pt-BR", usada: Boolean = false) =
        Source(id = id, lang = lang, name = "F$id", supportsLatest = true, isStub = false, isUsedLast = usada)

    // 1 e 2 são da extensão A, 3 da B; 0 é a Local (sem extensão)
    private val pacote = mapOf(1L to "a", 2L to "a", 3L to "b")

    private val itens = listOf(
        SourceUiModel.Header(SourcesScreenModel.LAST_USED_KEY, false),
        SourceUiModel.Item(fonte(3, usada = true)),
        SourceUiModel.Header(SourcesScreenModel.PINNED_KEY, false),
        SourceUiModel.Item(fonte(2)),
        SourceUiModel.Header("other", false),
        SourceUiModel.Item(fonte(0, lang = "other")),
        SourceUiModel.Header("pt-BR", false),
        SourceUiModel.Item(fonte(1)),
    )

    @Test
    fun `topo tem ultima usada, fixadas e fontes sem extensao`() {
        val topo = FontesAtalhos.itensDoTopo(itens) { pacote.containsKey(it.id) }
        topo.size shouldBe 6
        topo.filterIsInstance<SourceUiModel.Item>().map { it.source.id } shouldBe listOf(3L, 2L, 0L)
    }

    @Test
    fun `fontes da extensao juntam todos os grupos`() {
        FontesAtalhos.fontesDaExtensao(itens, "a") { pacote[it.id] }.map { it.id } shouldBe listOf(2L, 1L)
        FontesAtalhos.fontesDaExtensao(itens, "b") { pacote[it.id] }.map { it.id } shouldBe listOf(3L)
    }
}

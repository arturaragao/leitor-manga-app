package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.tachiyomi.ui.reader.loader.CapituloOutraFonteLogic.Opcao
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CapituloOutraFonteLogicTest {

    private fun op(id: Long, lang: String, local: Long? = null, url: String = "/obra/$id") =
        Opcao(sourceId = id, lang = lang, url = url, titulo = "Obra", mangaIdLocal = local)

    @Test
    fun `pt-br primeiro, sem a atual, falhas e desativadas`() {
        val opcoes = listOf(op(1, "en"), op(2, "pt-BR"), op(3, "pt-BR"), op(4, "es"), op(5, "pt"), op(6, "en"))
        CapituloOutraFonteLogic.ordenar(opcoes, atual = 3, falhas = setOf(6), desativadas = setOf(4))
            .map { it.sourceId } shouldBe listOf(2L, 5L, 1L)
    }

    @Test
    fun `uma por fonte, obra do banco antes do vinculo`() {
        val opcoes = listOf(op(7, "pt-BR"), op(7, "pt-BR", local = 70), op(8, "en", url = ""))
        val r = CapituloOutraFonteLogic.ordenar(opcoes, atual = 1, falhas = emptySet(), desativadas = emptySet())
        r.size shouldBe 1
        r.single().mangaIdLocal shouldBe 70L
    }

    @Test
    fun `acha o mesmo numero de capitulo`() {
        val caps = listOf(55.0 to "c55", 54.0 to "c54", 54.0 to "c54 outro grupo", 53.5 to "extra")
        CapituloOutraFonteLogic.achar(caps, 54.0) { it.first }?.second shouldBe "c54"
        CapituloOutraFonteLogic.achar(caps, 53.5) { it.first }?.second shouldBe "extra"
        CapituloOutraFonteLogic.achar(caps, 60.0) { it.first } shouldBe null
        CapituloOutraFonteLogic.mesmoNumero(91.0999999, 91.1) shouldBe true
        CapituloOutraFonteLogic.mesmoNumero(-1.0, -1.0) shouldBe false
    }
}

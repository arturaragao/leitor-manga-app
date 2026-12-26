package eu.kanade.tachiyomi.ui.library

import eu.kanade.tachiyomi.ui.library.ContagemCapitulos.Capitulo
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ContagemCapitulosTest {

    @Test
    fun `mesmo numero de scans diferentes conta uma vez`() {
        val capitulos = listOf(
            Capitulo(1.0, "Cap. 1", lido = false),
            Capitulo(1.0, "Chapter 1", lido = false),
            Capitulo(2.0, "Cap. 2", lido = false),
            Capitulo(2.0, "Capítulo 2", lido = false),
            Capitulo(2.0, "Ch. 2", lido = false),
        )
        ContagemCapitulos.naoLidos(capitulos) shouldBe 2
    }

    @Test
    fun `numero lido em qualquer scan conta como lido`() {
        val capitulos = listOf(
            Capitulo(1.0, "Cap. 1", lido = true),
            Capitulo(1.0, "Chapter 1", lido = false),
            Capitulo(1.5, "Cap. 1.5", lido = false),
        )
        ContagemCapitulos.naoLidos(capitulos) shouldBe 1
    }

    @Test
    fun `sem numero conta pelo nome`() {
        val capitulos = listOf(
            Capitulo(-1.0, "Aviso", lido = false),
            Capitulo(-1.0, " aviso ", lido = false),
            Capitulo(-1.0, "Extra", lido = false),
        )
        ContagemCapitulos.naoLidos(capitulos) shouldBe 2
    }

    @Test
    fun `lista vazia da zero`() {
        ContagemCapitulos.naoLidos(emptyList()) shouldBe 0
    }
}

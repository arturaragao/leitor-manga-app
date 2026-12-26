package eu.kanade.tachiyomi.ui.manga.abrir

import eu.kanade.tachiyomi.ui.manga.abrir.AbrirObraDiretoLogic.Achado
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// Artur -->
class AbrirObraDiretoLogicTest {

    @Test
    fun `PT-BR vence EN mesmo com casamento pior`() {
        val achados = listOf(
            Achado(prioridade = 2, casamento = 0, ordem = 0, item = "en"),
            Achado(prioridade = 0, casamento = 2, ordem = 5, item = "pt"),
        )
        AbrirObraDiretoLogic.melhor(achados)?.item shouldBe "pt"
    }

    @Test
    fun `no mesmo idioma titulo igual vence e empate fica com a primeira fonte`() {
        val achados = listOf(
            Achado(0, 1, 0, "contem"),
            Achado(0, 0, 3, "igual-b"),
            Achado(0, 0, 2, "igual-a"),
        )
        AbrirObraDiretoLogic.melhor(achados)?.item shouldBe "igual-a"
        AbrirObraDiretoLogic.melhor(emptyList<Achado<String>>()) shouldBe null
    }

    @Test
    fun `so para quando nenhuma fonte pendente tem idioma melhor`() {
        val en = Achado(2, 0, 0, "en")
        val pt = Achado(0, 2, 0, "pt")
        AbrirObraDiretoLogic.podeParar(en, listOf(0, 2)) shouldBe false
        AbrirObraDiretoLogic.podeParar(en, listOf(2)) shouldBe true
        AbrirObraDiretoLogic.podeParar(pt, listOf(0, 1, 2)) shouldBe true
        AbrirObraDiretoLogic.podeParar(en, emptyList()) shouldBe true
        AbrirObraDiretoLogic.podeParar(null, emptyList()) shouldBe false
    }

    @Test
    fun `nomes sem repetir pelo titulo normalizado`() {
        AbrirObraDiretoLogic.nomes(
            "SSS-Class Suicide Hunter",
            listOf("sss class suicide hunter", " ", "SSS-Geup Jasal Hunter"),
        ) shouldBe listOf("SSS-Class Suicide Hunter", "SSS-Geup Jasal Hunter")
    }
}
// Artur <--

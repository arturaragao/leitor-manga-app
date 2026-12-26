package eu.kanade.tachiyomi.ui.manga.abrir

import eu.kanade.tachiyomi.ui.manga.abrir.AbrirObraDiretoLogic.Achado
import eu.kanade.tachiyomi.ui.manga.fontes.FontesDaObraLogic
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

    @Test
    fun `termos da fonte PT usam apelidos e dicionario antes do ingles`() {
        AbrirObraDiretoLogic.termos(
            pt = true,
            ingles = "SSS-Class Revival Hunter",
            nomes = listOf("SSS-Class Revival Hunter", "SSS-Class Suicide Hunter"),
            apelidos = listOf("Caçador Suicida Rank-SSS"),
            candidatosPt = listOf("Caçador Suicida", "Suicida", "Caçador"),
        ) shouldBe listOf("Caçador Suicida Rank-SSS", "Caçador Suicida", "Suicida", "SSS-Class Revival Hunter")
    }

    @Test
    fun `termos das outras fontes usam ingles e nomes latinos`() {
        AbrirObraDiretoLogic.termos(
            pt = false,
            ingles = "SSS-Class Revival Hunter",
            nomes = listOf("SSS-Class Revival Hunter", "SSS-Class Suicide Hunter", "SSS급 자살헌터", "SSS-geup Jasal Hunter"),
            apelidos = emptyList(),
            candidatosPt = listOf("Caçador Suicida"),
        ) shouldBe listOf("SSS-Class Revival Hunter", "SSS-Class Suicide Hunter", "SSS-geup Jasal Hunter")
    }

    @Test
    fun `MangaDex sai primeiro e casamento pelo nome`() {
        AbrirObraDiretoLogic.ordemFonte("MangaDex", "all") shouldBe -1
        AbrirObraDiretoLogic.ordemFonte("Outra", "pt-BR") shouldBe 0
        AbrirObraDiretoLogic.ordemFonte("Outra", "en") shouldBe 2
        val nomes = listOf("SSS-Class Revival Hunter", "SSS-Class Suicide Hunter")
        val chaves = FontesDaObraLogic.chaves(nomes)
        val palavras = nomes.map { FontesDaObraLogic.palavrasSignificativas(it).toSet() }
        AbrirObraDiretoLogic.casamentoNome("SSS-Class Suicide Hunter", nomes, chaves, nomes[0], palavras) shouldBe 0
        AbrirObraDiretoLogic.casamentoNome("Tower of God", nomes, chaves, nomes[0], palavras) shouldBe null
        AbrirObraDiretoLogic.casamentoNome(null, nomes, chaves, nomes[0], palavras) shouldBe null
    }

    @Test
    fun `so guarda vinculo com titulo igual contem ou capa`() {
        AbrirObraDiretoLogic.vinculoSeguro(0) shouldBe true
        AbrirObraDiretoLogic.vinculoSeguro(1) shouldBe true
        AbrirObraDiretoLogic.vinculoSeguro(2) shouldBe false
        AbrirObraDiretoLogic.vinculoSeguro(AbrirObraDiretoLogic.CASAMENTO_CAPA) shouldBe true
    }
}
// Artur <--

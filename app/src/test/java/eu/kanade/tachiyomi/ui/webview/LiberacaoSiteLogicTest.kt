package eu.kanade.tachiyomi.ui.webview

import eu.kanade.tachiyomi.ui.webview.LiberacaoSiteLogic.Resultado
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.IOException

class LiberacaoSiteLogicTest {

    @Test
    fun `erros que pedem liberacao`() {
        LiberacaoSiteLogic.precisaLiberar(IOException("HTTP error 403")) shouldBe true
        LiberacaoSiteLogic.precisaLiberar(IOException("HTTP error 503")) shouldBe true
        LiberacaoSiteLogic.precisaLiberar(RuntimeException("falhou", IOException("HTTP error 403"))) shouldBe true
        LiberacaoSiteLogic.precisaLiberar(IOException("Verificação de segurança falhou")) shouldBe true
        LiberacaoSiteLogic.precisaLiberar(IOException("Failed to bypass Cloudflare")) shouldBe true
        LiberacaoSiteLogic.precisaLiberar(IOException("HTTP error 404")) shouldBe false
        LiberacaoSiteLogic.precisaLiberar(IOException("HTTP error 4030")) shouldBe false
        LiberacaoSiteLogic.precisaLiberar(IOException("Unable to resolve host")) shouldBe false
        LiberacaoSiteLogic.precisaLiberar(null) shouldBe false
    }

    @Test
    fun `pagina de desafio por titulo, texto ou widget`() {
        LiberacaoSiteLogic.paginaDeDesafio("Just a moment...", "", false) shouldBe true
        LiberacaoSiteLogic.paginaDeDesafio(
            "Leitor de Mangás",
            "Um passo para ler\nConfirme que você é humano\nVerificação rápida antes de liberar a leitura.",
            false,
        ) shouldBe true
        LiberacaoSiteLogic.paginaDeDesafio("Capítulo 12", "Verificando...", true) shouldBe true
        LiberacaoSiteLogic.paginaDeDesafio("Obra - Capítulo 12", "Próximo capítulo\nComentários", false) shouldBe false
        LiberacaoSiteLogic.paginaDeDesafio(null, null, false) shouldBe false
    }

    @Test
    fun `detector libera quando o desafio some`() {
        val d = LiberacaoSiteLogic.Detector(estavelMs = 2_500)
        d.avaliar(desafioAgora = true, cookie = "a=1", msDesdeCarregou = 500) shouldBe false
        d.avaliar(desafioAgora = true, cookie = "a=1", msDesdeCarregou = 1_500) shouldBe false
        d.avaliar(desafioAgora = false, cookie = "a=1", msDesdeCarregou = 2_000) shouldBe true
        d.viuDesafio shouldBe true
    }

    @Test
    fun `detector libera quando o cookie muda com o widget ainda na tela`() {
        val d = LiberacaoSiteLogic.Detector()
        d.avaliar(true, "a=1", 0) shouldBe false
        d.avaliar(true, "a=1", 800) shouldBe false
        d.avaliar(true, "a=1; gate=ok", 1_600) shouldBe true
    }

    @Test
    fun `detector sem desafio espera a pagina estabilizar`() {
        val d = LiberacaoSiteLogic.Detector(estavelMs = 2_500)
        d.avaliar(false, null, 0) shouldBe false
        d.avaliar(false, null, 1_000) shouldBe false
        d.avaliar(false, null, 2_600) shouldBe true
        d.viuDesafio shouldBe false
    }

    @Test
    fun `limite de uma tentativa por dominio a cada 10 minutos`() {
        val dez = 10L * 60 * 1000
        val limite = LiberacaoSiteLogic.LimitePorDominio(dez)
        limite.recente("leitordemangas.com", 0) shouldBe null
        limite.registrar("leitordemangas.com", 0, Resultado.DESAFIO)
        limite.recente("LeitorDeMangas.com", 60_000) shouldBe Resultado.DESAFIO
        limite.recente("outro.com", 60_000) shouldBe null
        limite.recente("leitordemangas.com", dez + 1) shouldBe null

        limite.tentar("site.net", 0) shouldBe true
        limite.tentar("site.net", 5_000) shouldBe false
        limite.tentar("site.net", dez) shouldBe true
    }
}

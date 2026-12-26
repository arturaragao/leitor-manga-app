package eu.kanade.tachiyomi.ui.browse.source.saude

import eu.kanade.tachiyomi.ui.browse.source.saude.SaudeFontesMotivo.Motivo
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class SaudeFontesMotivoTest {

    @Test
    fun `classifica erros comuns`() {
        SaudeFontesMotivo.classificar("HTTP error 521") shouldBe Motivo.ForaDoAr(521)
        SaudeFontesMotivo.classificar("HTTP error 403") shouldBe Motivo.Cloudflare(403)
        SaudeFontesMotivo.classificar("Failed to bypass Cloudflare") shouldBe Motivo.Cloudflare(null)
        SaudeFontesMotivo.classificar("Please login with Discord on WebView") shouldBe Motivo.Login(discord = true)
        SaudeFontesMotivo.classificar("Log in via WebView") shouldBe Motivo.Login(discord = false)
        SaudeFontesMotivo.classificar("HTTP error 404") shouldBe Motivo.EnderecoMudou(404)
        SaudeFontesMotivo.classificar("HTTP error 429") shouldBe Motivo.MuitosPedidos
        SaudeFontesMotivo.classificar("Unable to resolve host \"x.com\"") shouldBe Motivo.SemConexao
        SaudeFontesMotivo.classificar("Tempo esgotado") shouldBe Motivo.Demorou
        SaudeFontesMotivo.classificar("timeout") shouldBe Motivo.Demorou
        SaudeFontesMotivo.classificar("Exclusiva para assinantes") shouldBe Motivo.Assinantes
        SaudeFontesMotivo.classificar("algo estranho") shouldBe Motivo.Outro("algo estranho")
        SaudeFontesMotivo.classificar("  ") shouldBe null
    }

    @Test
    fun `so login e cloudflare levam ao site`() {
        SaudeFontesMotivo.abrirSiteAjuda(Motivo.Login(false)) shouldBe true
        SaudeFontesMotivo.abrirSiteAjuda(Motivo.Cloudflare(403)) shouldBe true
        SaudeFontesMotivo.abrirSiteAjuda(Motivo.ForaDoAr(502)) shouldBe false
    }

    @Test
    fun `detecta verificacao anti-robo pela mensagem`() {
        SaudeFontesMotivo.antiRobo("Verificação de segurança falhou, tente novamente") shouldBe true
        SaudeFontesMotivo.antiRobo("VERIFICACAO DE SEGURANCA FALHOU") shouldBe true
        SaudeFontesMotivo.antiRobo("Failed to bypass Cloudflare") shouldBe true
        SaudeFontesMotivo.antiRobo("Turnstile token not found") shouldBe true
        SaudeFontesMotivo.antiRobo("Captcha required") shouldBe true
        SaudeFontesMotivo.antiRobo("Challenge needs interaction") shouldBe true
        SaudeFontesMotivo.antiRobo("HTTP error 404") shouldBe false
        SaudeFontesMotivo.antiRobo("Espaço insuficiente") shouldBe false
        SaudeFontesMotivo.antiRobo(null as String?) shouldBe false
    }

    private class CaptchaException : Exception()

    @Test
    fun `detecta verificacao anti-robo pelo tipo e pela causa`() {
        SaudeFontesMotivo.antiRobo(CaptchaException()) shouldBe true
        SaudeFontesMotivo.antiRobo(RuntimeException("x", java.io.IOException("Verificação de segurança falhou"))) shouldBe true
        SaudeFontesMotivo.antiRobo(java.io.IOException("timeout")) shouldBe false
        SaudeFontesMotivo.antiRobo(null as Throwable?) shouldBe false
    }

    @Test
    fun `verificacao da fonte vira pede login`() {
        SaudeFontesMotivo.classificar("Verificação de segurança falhou, tente novamente") shouldBe
            Motivo.Login(discord = false, verificacao = true)
        SaudeFontesMotivo.classificar("Failed to bypass Cloudflare") shouldBe Motivo.Cloudflare(null)
    }
}

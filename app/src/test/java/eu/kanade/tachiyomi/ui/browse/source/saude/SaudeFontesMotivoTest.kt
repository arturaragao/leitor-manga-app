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
}

package eu.kanade.tachiyomi.ui.manga.fontes

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LoginFonteTest {

    @Test
    fun `enderecos pela familia da extensao`() {
        LoginFonte.enderecos("https://site.com/", listOf("minhafonte", "madara")) shouldBe
            LoginFonte.Enderecos("https://site.com/wp-login.php", "https://site.com/wp-login.php?action=register")
        LoginFonte.enderecos("https://site.com", listOf("x", "heancms")) shouldBe
            LoginFonte.Enderecos("https://site.com/login", "https://site.com/register")
        LoginFonte.enderecos("https://site.com", listOf("keyoapp")).criarConta shouldBe "https://site.com/register"
        LoginFonte.enderecos("https://site.com/", listOf("outra")) shouldBe LoginFonte.Enderecos("https://site.com", null)
    }

    @Test
    fun `mesmo site ignora subdominio`() {
        LoginFonte.mesmoSite("www.templescan.net", "templescan.net") shouldBe true
        LoginFonte.mesmoSite("m.site.com.br", "site.com.br") shouldBe true
        LoginFonte.mesmoSite("ads.outro.com", "templescan.net") shouldBe false
        LoginFonte.mesmoSite("outro.com.br", "site.com.br") shouldBe false
        LoginFonte.mesmoSite(null, "site.com") shouldBe true
    }
}

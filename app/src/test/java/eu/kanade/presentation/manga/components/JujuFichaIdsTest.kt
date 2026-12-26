package eu.kanade.presentation.manga.components

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// Artur -->
class JujuFichaIdsTest {

    @Test
    fun `vinculo manual vence rastreamento e descarta o MAL dele`() {
        val r = JujuFichaIds.identificar(listOf(1L to 11L, 2L to 22L), 99, "Titulo", null)
        r.anilistId shouldBe 99
        r.malId shouldBe null
    }

    @Test
    fun `sem vinculo manual usa o rastreamento e traz MAL`() {
        val r = JujuFichaIds.identificar(listOf(1L to 11L, 2L to 22L), null, "Titulo", null)
        r.anilistId shouldBe 22
        r.malId shouldBe 11
    }

    @Test
    fun `sem rastreamento usa o vinculo manual`() {
        val r = JujuFichaIds.identificar(emptyList(), 99, "Titulo", null)
        r.anilistId shouldBe 99
        r.malId shouldBe null
    }

    @Test
    fun `sem ids busca por titulo e alternativos sem repetir`() {
        val desc = "Sinopse...\nAlternative Titles: Foo Bar; titulo; Baz | Qux\nfim"
        val r = JujuFichaIds.identificar(emptyList(), null, "Titulo", desc)
        r.anilistId shouldBe null
        r.buscas shouldBe listOf("Titulo", "Foo Bar", "Baz", "Qux")
    }

    @Test
    fun `parse de titulos alternativos em portugues e limite`() {
        JujuFichaIds.titulosAlternativos("Títulos alternativos: A1; B2; C3; D4; E5; F6; G7; H8").size shouldBe 8
        JujuFichaIds.titulosAlternativos("Também conhecido como nada") shouldBe emptyList()
        JujuFichaIds.titulosAlternativos(null) shouldBe emptyList()
        JujuFichaIds.titulosAlternativos("Also known as: \"One\" / Two") shouldBe listOf("One", "Two")
    }

    @Test
    fun `titulo alternativo em lista nas linhas seguintes`() {
        val desc = "Eu também quero uma habilidade Rank-S!\n\nTítulo alternativo:\n • SSS-Class Revival Hunter\n - SSS급 죽어야 사는 헌터\nOutro parágrafo - com traço"
        JujuFichaIds.titulosAlternativos(desc) shouldBe listOf("SSS-Class Revival Hunter", "SSS급 죽어야 사는 헌터")
        JujuFichaIds.identificar(emptyList(), null, "Caçador Suicida Rank-SSS", desc).buscas shouldBe
            listOf("Caçador Suicida Rank-SSS", "SSS-Class Revival Hunter", "SSS급 죽어야 사는 헌터")
    }

    @Test
    fun `descricao em markdown e html e bloco de nomes escondido`() {
        val md = "Sinopse.\n\n**Alternative Names:**\n\n- Cazador Suicida de Clase SSS\n- SSS-Class Suicide Hunter\n- SSS급 자살헌터\n\n**Links:**\n- MyAnimeList"
        JujuFichaIds.titulosAlternativos(md) shouldBe
            listOf("Cazador Suicida de Clase SSS", "SSS-Class Suicide Hunter", "SSS급 자살헌터")
        JujuFichaIds.semNomesAlternativos(md) shouldBe "Sinopse.\n\n**Links:**\n- MyAnimeList"
        val html = "<p>Sinopse</p><b>Título alternativo:</b><ul><li>SSS-Class Revival Hunter</li></ul>"
        JujuFichaIds.titulosAlternativos(html) shouldBe listOf("SSS-Class Revival Hunter")
    }

    @Test
    fun `confere se o AniList devolveu a mesma obra`() {
        JujuFichaIds.mesmaObra("SSS-Class Revival Hunter", listOf("SSS-Class Suicide Hunter", "SSS-Class Revival Hunter")) shouldBe true
        JujuFichaIds.mesmaObra("Caçador Suicida Rank-SSS", listOf("SSS-Class Suicide Hunter")) shouldBe false
        JujuFichaIds.mesmaObra("Tomb Raider King", listOf("Tomb Raider King", "Dogul Wang")) shouldBe true
    }

    @Test
    fun `validade do cache 7 dias ok e 1 hora falha`() {
        val h = 3600L * 1000
        JujuFichaIds.cacheValido(0, true, 6 * 24 * h) shouldBe true
        JujuFichaIds.cacheValido(0, true, 8 * 24 * h) shouldBe false
        JujuFichaIds.cacheValido(0, false, h / 2) shouldBe true
        JujuFichaIds.cacheValido(0, false, 2 * h) shouldBe false
    }
}
// Artur <--

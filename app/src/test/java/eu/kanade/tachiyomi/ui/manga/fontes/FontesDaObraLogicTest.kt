package eu.kanade.tachiyomi.ui.manga.fontes

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// KMK -->
class FontesDaObraLogicTest {

    private val nomes = listOf("Caçador Suicida Rank-SSS", "SSS-Class Revival Hunter", "SSS급 죽어야 사는 헌터")
    private val chaves = FontesDaObraLogic.chaves(nomes)
    private val ingles = "SSS-Class Revival Hunter"

    private fun fonte(
        id: Long,
        caps: Int?,
        data: Long? = null,
        lang: String = "en",
        nome: String = "Fonte $id",
        ultimo: Double? = caps?.toDouble(),
        extras: Int = 0,
    ) = FonteAchada(id, nome, lang, "/m/$id", "T", null, caps, data, ultimo = ultimo, extras = extras)

    @Test
    fun `titulo igual normalizado casa em qualquer idioma`() {
        FontesDaObraLogic.casamento("sss class revival hunter", chaves, ingles) shouldBe 0
        FontesDaObraLogic.casamento("Caçador Suicida — Rank SSS", chaves, ingles) shouldBe 0
        FontesDaObraLogic.casamento("SSS급 죽어야 사는 헌터", chaves, ingles) shouldBe 0
    }

    @Test
    fun `contem o ingles com ate 3 caracteres a mais`() {
        FontesDaObraLogic.casamento("SSS-Class Revival Hunter (Novel)", chaves, ingles) shouldBe null
        FontesDaObraLogic.casamento("SSS-Class Revival Hunter S2", chaves, ingles) shouldBe 1
        FontesDaObraLogic.casamento("The SSS-Class Revival Hunter", chaves, ingles) shouldBe 1
        FontesDaObraLogic.casamento("SSS-Class Revival Hunter Remake", chaves, ingles) shouldBe null
    }

    @Test
    fun `nao casa titulo diferente nem vazio`() {
        FontesDaObraLogic.casamento("Revival Hunter", chaves, ingles) shouldBe null
        FontesDaObraLogic.casamento("", chaves, ingles) shouldBe null
        FontesDaObraLogic.casamento(null, chaves, ingles) shouldBe null
        // Nome inglês curto demais não vale para "contém".
        FontesDaObraLogic.casamento("Himx", setOf("outra"), "Him") shouldBe null
    }

    @Test
    fun `melhor prefere igual a contem`() {
        val r = listOf("SSS-Class Revival Hunter S2", "Outra obra", "SSS-Class Revival Hunter")
        FontesDaObraLogic.melhor(r, { it }, chaves, ingles) shouldBe "SSS-Class Revival Hunter"
        FontesDaObraLogic.melhor(listOf("Nada"), { it }, chaves, ingles) shouldBe null
    }

    @Test
    fun `termos de busca no maximo 2 sem repetir`() {
        FontesDaObraLogic.termosBusca(ingles, "Caçador Suicida Rank-SSS", nomes) shouldBe
            listOf("SSS-Class Revival Hunter", "Caçador Suicida Rank-SSS")
        FontesDaObraLogic.termosBusca(null, "sss class revival hunter", nomes) shouldBe
            listOf("sss class revival hunter", "Caçador Suicida Rank-SSS")
    }

    @Test
    fun `adivinha o ingles entre os nomes`() {
        FontesDaObraLogic.adivinharIngles(nomes, "Caçador Suicida Rank-SSS") shouldBe "SSS-Class Revival Hunter"
        FontesDaObraLogic.adivinharIngles(listOf("Só Português"), null) shouldBe null
        FontesDaObraLogic.adivinharIngles(listOf("Solo Leveling"), "Solo Leveling") shouldBe "Solo Leveling"
    }

    @Test
    fun `ranking com capitulos primeiro, mais capitulos, mais recente e PT-BR no empate`() {
        val dia = FontesDaObraLogic.DIA_MS
        val lista = listOf(
            fonte(1, 0, lang = "all", nome = "MangaDex"),
            fonte(2, 120, 10 * dia),
            fonte(3, 150, 5 * dia),
            fonte(4, 150, 9 * dia + 1000, lang = "pt-BR"),
            fonte(5, 150, 9 * dia + 5000, lang = "en"),
            fonte(6, null),
        )
        FontesDaObraLogic.ranquear(lista).map { it.sourceId } shouldBe listOf(4L, 5L, 3L, 2L, 6L, 1L)
    }

    @Test
    fun `ultima data e dias desde`() {
        FontesDaObraLogic.ultimaData(listOf(0L, 5L, 3L, -1L)) shouldBe 5L
        FontesDaObraLogic.ultimaData(listOf(0L)) shouldBe null
        val dia = FontesDaObraLogic.DIA_MS
        FontesDaObraLogic.diasDesde(10 * dia, 12 * dia + 10) shouldBe 2
        FontesDaObraLogic.diasDesde(20 * dia, 12 * dia) shouldBe 0
    }

    @Test
    fun `capitulos reais contam cada numero uma vez`() {
        val lista = listOf(
            164.0 to "Episode 164",
            164.0 to "Chapter 164",
            164.0 to "Chapter 164",
            163.0 to "Chapter 163",
            163.5 to "Chapter 163.5",
            -1.0 to "Prólogo",
            -1.0 to "prólogo",
        )
        FontesDaObraLogic.capitulosReais(lista) shouldBe 4
    }

    @Test
    fun `ranking pelo ultimo capitulo, depois data, depois extras`() {
        val dia = FontesDaObraLogic.DIA_MS
        val lista = listOf(
            // 328 entradas, mas o último é o 162 (o resto são extras)
            fonte(1, 328, 10 * dia, ultimo = 162.0, extras = 166),
            fonte(2, 164, 9 * dia, ultimo = 164.0),
            fonte(3, 164, 10 * dia, ultimo = 164.0),
            fonte(4, 164, 10 * dia, ultimo = 164.5, extras = 3),
        )
        FontesDaObraLogic.ranquear(lista).map { it.sourceId } shouldBe listOf(4L, 3L, 2L, 1L)
    }

    @Test
    fun `resumo separa ultimo capitulo e extras`() {
        val lista = listOf(
            162.0 to "Chapter 162",
            162.0 to "Chapter 162",
            161.0 to "Chapter 161",
            50.0 to "Chapter 50: Special Training",
            1.0 to "Side Story 1",
            2.0 to "Side Story 2",
            2.0 to "Side story 2",
            200.0 to "Extra 200",
            120.5 to "Chapter 120.5 (Extra)",
            -1.0 to "Aviso de hiato",
            -1.0 to "Aviso de hiato",
        )
        val r = FontesDaObraLogic.resumir(lista)
        r.ultimo shouldBe 162.0
        r.extras shouldBe 5
        FontesDaObraLogic.ehExtra(10.0, "Episódio 10") shouldBe false
        FontesDaObraLogic.ehExtra(3.0, "Especial 3") shouldBe true
        FontesDaObraLogic.ehExtra(0.0, "Ch. 0 Prologue") shouldBe false
        FontesDaObraLogic.resumir(listOf(-1.0 to "Oneshot")).ultimo shouldBe null
    }

    @Test
    fun `ordena fontes com erro priorizando PT-BR, Multi e EN`() {
        val erros = listOf(
            FonteComErro(3L, "B En", "en", "https://b.en", "HTTP error 403"),
            FonteComErro(2L, "MangaDex", "all", "https://mangadex.org", "Tempo esgotado"),
            FonteComErro(1L, "Z Pt", "pt-BR", "https://z.pt", "HTTP error 403"),
            FonteComErro(4L, "A Pt", "pt", "https://a.pt", "HTTP error 502"),
        )
        FontesDaObraLogic.ordenarErros(erros).map { it.sourceId } shouldBe listOf(4L, 1L, 2L, 3L)
    }

    @Test
    fun `fonte achada aceita erro mantendo ranking`() {
        val lista = listOf(
            fonte(1, null).copy(erro = "HTTP error 403"),
            fonte(2, 100, ultimo = 100.0),
            fonte(3, 0),
        )
        FontesDaObraLogic.ranquear(lista).map { it.sourceId } shouldBe listOf(2L, 1L, 3L)
    }

    @Test
    fun `identificacao cruzada PT-BR e EN casa variacoes e rejeita novel`() {
        val alvos = listOf("SSS-Class Suicide Hunter", "Caçador Suicida Classe SSS")
        val palavras = alvos.map { FontesDaObraLogic.palavrasSignificativas(it).toSet() }
        FontesDaObraLogic.casamento("Caçador Suicida Rank-SSS", chaves, ingles, palavras) shouldBe 0
        FontesDaObraLogic.casamento(
            "Caçador Suicida Rank-SSS",
            FontesDaObraLogic.chaves(alvos),
            "SSS-Class Suicide Hunter",
            palavras,
        ) shouldBe 2
        FontesDaObraLogic.casamento(
            "Caçador Suicida Rank-SSS (Novel)",
            FontesDaObraLogic.chaves(alvos),
            "SSS-Class Suicide Hunter",
            palavras,
        ) shouldBe null
        val tPt = FontesDaObraLogic.termosBuscaPorIdioma(
            lang = "pt-BR",
            ingles = "SSS-Class Suicide Hunter",
            tituloFonte = "SSS-Class Suicide Hunter",
            nomes = alvos,
            titulosPt = listOf("Caçador de Renascimento Classe SSS", "Caçador Suicida Classe SSS"),
        )
        tPt.first() shouldBe "Caçador de Renascimento Classe SSS"
        (tPt.contains("Caçador Suicida Classe SSS")) shouldBe true
        (tPt.contains("cacador suicida")) shouldBe true
        (tPt.size <= 5) shouldBe true
    }
}
// KMK <--

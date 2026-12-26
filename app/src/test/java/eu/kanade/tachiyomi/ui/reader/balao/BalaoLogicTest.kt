package eu.kanade.tachiyomi.ui.reader.balao

import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test

// KMK -->
class BalaoLogicTest {

    private fun p(t: String, l: Float, top: Float, fim: Boolean = false) = BalaoLogic.Palavra(t, l, top, l + 40f, top + 20f, fim)

    private val blocos = listOf(
        BalaoLogic.Bloco(listOf(p("HELLO", 0f, 0f), p("WORLD", 50f, 0f, true))),
        BalaoLogic.Bloco(listOf(p("FAR", 500f, 500f))),
    )

    @Test
    fun `acha a palavra sob o dedo`() {
        BalaoLogic.acharPalavra(blocos, 60f, 10f, 5f) shouldBe BalaoLogic.Achado(0, 1)
    }

    @Test
    fun `usa tolerancia e escolhe a mais proxima`() {
        // entre as duas caixas (40..50), 3px da primeira e 7px da segunda
        BalaoLogic.acharPalavra(blocos, 43f, 10f, 8f) shouldBe BalaoLogic.Achado(0, 0)
        BalaoLogic.acharPalavra(blocos, 43f, 10f, 2f) shouldBe null
    }

    @Test
    fun `fora do texto nao acha nada`() {
        BalaoLogic.acharPalavra(blocos, 300f, 300f, 20f) shouldBe null
    }

    @Test
    fun `estende em qualquer ordem`() {
        BalaoLogic.estender(2, 5) shouldBe (2..5)
        BalaoLogic.estender(5, 2) shouldBe (2..5)
        BalaoLogic.estender(3, 3) shouldBe (3..3)
    }

    @Test
    fun `junta hifen de fim de linha`() {
        val ps = listOf(p("TRANS-", 0f, 0f, true), p("LATE", 0f, 30f), p("IT", 50f, 30f, true))
        val t = BalaoLogic.tokens(ps)
        t.map { it.texto } shouldBe listOf("TRANSLATE", "IT")
        BalaoLogic.tokenDaPalavra(t, 1) shouldBe 0
        t[0].palavras shouldBe listOf(0, 1)
    }

    @Test
    fun `hifen no meio da linha ou sem letra nao junta`() {
        BalaoLogic.tokens(listOf(p("WELL-", 0f, 0f, false), p("KNOWN", 50f, 0f)))
            .map { it.texto } shouldBe listOf("WELL-", "KNOWN")
        BalaoLogic.tokens(listOf(p("-", 0f, 0f, true), p("OK", 0f, 30f))).map { it.texto } shouldBe listOf("-", "OK")
    }

    @Test
    fun `normaliza maiusculas`() {
        BalaoLogic.normalizarCaixa("I DON'T KNOW. WHAT IS I?") shouldBe "I don't know. What is I?"
        BalaoLogic.normalizarCaixa("Already Mixed") shouldBe "Already Mixed"
        BalaoLogic.normalizarCaixa("123 !?") shouldBe "123 !?"
    }

    @Test
    fun `limpa palavra e monta url`() {
        BalaoLogic.limparPalavra("\"HELLO!?") shouldBe "hello"
        BalaoLogic.limparPalavra("DON'T,") shouldBe "don't"
        BalaoLogic.urlWiktionary("Hello!") shouldBe "https://en.wiktionary.org/api/rest_v1/page/definition/hello"
        BalaoLogic.urlWiktionary("ice cream") shouldBe "https://en.wiktionary.org/api/rest_v1/page/definition/ice%20cream"
    }

    @Test
    fun `parseia resposta real do wiktionary`() {
        val json = javaClass.getResourceAsStream("/balao/wiktionary_translate.json")!!.readBytes().decodeToString()
        val r = BalaoLogic.parseWiktionary(json)
        r.shouldNotBeEmpty()
        r[0].classe shouldBe "Verb"
        r[0].definicoes.size shouldBe 3
        r.forEach { e -> e.definicoes.forEach { it shouldNotContain "<" } }
        r[0].definicoes[0].startsWith("To change spoken words") shouldBe true
    }

    @Test
    fun `json invalido ou sem en devolve vazio`() {
        BalaoLogic.parseWiktionary("nao e json") shouldBe emptyList()
        BalaoLogic.parseWiktionary("""{"pt":[]}""") shouldBe emptyList()
    }

    @Test
    fun `recorte de webtoon fica em volta do toque e preso aos limites`() {
        val r = BalaoLogic.recorte(800, 12000, 6000f)
        r.altura shouldBe 1040
        r.amostra shouldBe 1
        (6000 in r.top..(r.top + r.altura)) shouldBe true
        BalaoLogic.recorte(800, 12000, 10f).top shouldBe 0
        val fim = BalaoLogic.recorte(800, 12000, 11990f)
        (fim.top + fim.altura) shouldBe 12000
    }

    @Test
    fun `recorte amostra paginas largas e usa pagina inteira se baixa`() {
        BalaoLogic.recorte(3200, 4000, 100f).amostra shouldBe 2
        val baixa = BalaoLogic.recorte(800, 1000, 500f)
        baixa.top shouldBe 0
        baixa.altura shouldBe 1000
        // toques vizinhos caem no mesmo recorte (cache)
        BalaoLogic.recorte(800, 12000, 6000f).top shouldBe BalaoLogic.recorte(800, 12000, 6040f).top
    }

    @Test
    fun `mapeamento recorte e origem e reversivel`() {
        val ocr = BalaoLogic.paraOcr(5700f, 5000f, 0.5f)
        ocr shouldBe 350f
        BalaoLogic.deOcr(ocr, 5000f, 0.5f) shouldBe 5700f
    }

    @Test
    fun `plano junta blocos em ordem de leitura com faixas e bases`() {
        val b = listOf(
            BalaoLogic.Bloco(listOf(p("A", 0f, 0f), p("B", 50f, 0f))),
            BalaoLogic.Bloco(emptyList()),
            BalaoLogic.Bloco(listOf(p("TRANS-", 0f, 100f, true), p("LATE", 0f, 130f), p("C", 60f, 130f))),
        )
        val pl = BalaoLogic.plano(b)
        pl.palavras.size shouldBe 5
        pl.tokens.map { it.texto } shouldBe listOf("A", "B", "TRANSLATE", "C")
        pl.tokens[2].palavras shouldBe listOf(2, 3)
        pl.faixas shouldBe listOf(0..1, 2..1, 2..3)
        pl.baseBloco shouldBe listOf(0, 2, 2)
    }

    @Test
    fun `faixa visivel cobre os blocos tocados pela selecao`() {
        val faixas = listOf(0..2, 3..5, 6..8)
        BalaoLogic.faixaVisivel(faixas, 1..1) shouldBe 0..2
        BalaoLogic.faixaVisivel(faixas, 2..7) shouldBe 0..8
        BalaoLogic.faixaVisivel(faixas, 4..5) shouldBe 3..5
        BalaoLogic.faixaDoToken(faixas, 4) shouldBe 3..5
    }

    @Test
    fun `token mais proximo atravessa blocos e respeita a tolerancia`() {
        val pl = BalaoLogic.plano(blocos)
        BalaoLogic.tokenMaisProximo(pl.palavras, pl.tokens, 510f, 505f, 10f) shouldBe 2
        BalaoLogic.tokenMaisProximo(pl.palavras, pl.tokens, 300f, 300f, 10f) shouldBe null
    }

    @Test
    fun `alca de inicio e fim mantem a ponta oposta e pode cruzar`() {
        BalaoLogic.ajustarAlca(3..6, inicio = true, alvo = 1) shouldBe 1..6
        BalaoLogic.ajustarAlca(3..6, inicio = true, alvo = 8) shouldBe 6..8
        BalaoLogic.ajustarAlca(3..6, inicio = false, alvo = 9) shouldBe 3..9
        BalaoLogic.ajustarAlca(3..6, inicio = false, alvo = 0) shouldBe 0..3
    }

    @Test
    fun `recortes da pagina cobrem tudo sem repetir e casam com o toque`() {
        // página de mangá 1000x1450: dois recortes (topo 0 e 150)
        val ys = BalaoLogic.recortesDaPagina(1000, 1450, 5)
        ys.map { BalaoLogic.recorte(1000, 1450, it).top } shouldBe listOf(0, 150)
        // página baixa: um só
        BalaoLogic.recortesDaPagina(1000, 900, 5) shouldBe listOf(0f)
        // tira de webtoon: limitado e com topos crescentes e distintos
        val tops = BalaoLogic.recortesDaPagina(800, 8000, 4).map { BalaoLogic.recorte(800, 8000, it).top }
        tops.size shouldBe 4
        tops shouldBe tops.distinct().sorted()
        // toque no fim da página cai num recorte já pré-aquecido
        val topToque = BalaoLogic.recorte(1000, 1450, 1440f).top
        (topToque in ys.map { BalaoLogic.recorte(1000, 1450, it).top }) shouldBe true
    }

    @Test
    fun `caixa do bloco volta para a origem`() {
        val bloco = BalaoLogic.Bloco(listOf(p("A", 10f, 20f), p("B", 60f, 20f)))
        BalaoLogic.caixaNaOrigem(bloco, escala = 0.5f, offsetY = 100f) shouldBe
            BalaoLogic.Caixa(20f, 140f, 200f, 180f)
    }

    @Test
    fun `blocos repetidos de recortes sobrepostos viram um so`() {
        val grande = BalaoLogic.Caixa(0f, 0f, 100f, 100f)
        val cortado = BalaoLogic.Caixa(0f, 50f, 100f, 100f)
        val outro = BalaoLogic.Caixa(0f, 300f, 50f, 350f)
        val r = BalaoLogic.semRepetidos(listOf(cortado to "meio", outro to "outro", grande to "inteiro"))
        r.map { it.second } shouldBe listOf("inteiro", "outro")
    }
}
// KMK <--

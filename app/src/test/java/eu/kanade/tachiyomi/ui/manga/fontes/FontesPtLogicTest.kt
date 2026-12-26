package eu.kanade.tachiyomi.ui.manga.fontes

import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// KMK -->
class FontesPtLogicTest {

    private val sinopseEn = "Kim Gong-ja has a skill that lets him copy the abilities of whoever kills him. " +
        "After dying, Kim Gong-ja returns to the past to become an SSS-Class hunter."
    private val sinopsePt = "Kim Gong-ja tem uma habilidade que copia o poder de quem o mata. " +
        "Depois de morrer, Kim Gong-ja volta ao passado para virar um caçador Rank-SSS."

    @Test
    fun `termo de rank sai do titulo ingles`() {
        FontesPtLogic.termoRank(listOf("SSS-Class Revival Hunter")) shouldBe "SSS"
        FontesPtLogic.termoRank(listOf("Caçador Suicida Rank-SSS")) shouldBe "SSS"
        FontesPtLogic.termoRank(listOf("Solo Leveling")) shouldBe null
        // "SSS급" (letra coreana colada) não conta
        FontesPtLogic.termoRank(listOf("SSS급 죽어야 사는 헌터")) shouldBe null
    }

    @Test
    fun `palavra distintiva em portugues mantem acento e pula genericas`() {
        FontesPtLogic.palavraDistintiva(listOf("Caçador de Renascimento Classe SSS")) shouldBe "Renascimento"
        FontesPtLogic.palavraDistintiva(listOf("Caçador Suicida Rank-SSS")) shouldBe "Caçador"
        FontesPtLogic.palavraDistintiva(listOf("O Retorno do Mundo")) shouldBe null
    }

    @Test
    fun `protagonista repetido na sinopse`() {
        FontesPtLogic.nomeProtagonista(sinopseEn) shouldBe "Kim Gong-ja"
        FontesPtLogic.nomeProtagonista(null) shouldBe null
    }

    @Test
    fun `termos curtos e termos PT com apelido primeiro`() {
        val curtos = FontesPtLogic.termosCurtos(
            titulos = listOf("SSS-Class Revival Hunter"),
            titulosPt = listOf("Caçador de Renascimento Classe SSS"),
            sinopse = sinopseEn,
        )
        curtos shouldBe listOf("SSS", "Renascimento", "Kim Gong-ja")
        val termos = FontesPtLogic.termosPt(
            base = listOf("Caçador de Renascimento Classe SSS", "cacador renascimento", "SSS-Class Revival Hunter"),
            apelidos = listOf("Caçador Suicida Rank-SSS"),
            ingles = "SSS-Class Revival Hunter",
            tituloFonte = "SSS-Class Revival Hunter",
            curtos = curtos,
        )
        termos shouldBe listOf(
            "Caçador Suicida Rank-SSS",
            "Caçador de Renascimento Classe SSS",
            "SSS-Class Revival Hunter",
            "SSS",
            "Renascimento",
            "Kim Gong-ja",
        )
        termos.size shouldBeLessThanOrEqual FontesPtLogic.MAX_TERMOS_PT
        // nomes do dicionário de scans entram logo depois do título PT, antes do inglês
        FontesPtLogic.termosPt(
            base = listOf("Caçador de Renascimento Classe SSS"),
            apelidos = emptyList(),
            ingles = "SSS-Class Revival Hunter",
            tituloFonte = null,
            curtos = listOf("SSS"),
            candidatos = listOf("Caçador Suicida", "Suicida", "Caçador"),
        ) shouldBe listOf(
            "Caçador de Renascimento Classe SSS",
            "Caçador Suicida",
            "Suicida",
            "SSS-Class Revival Hunter",
            "SSS",
        )
    }

    @Test
    fun `nomes PT provaveis saem de todos os nomes e nao so do titulo ingles principal`() {
        val c = FontesPtLogic.candidatosPt(
            listOf("SSS-Class Revival Hunter", "SSS-Class Suicide Hunter", "SSS-Geup Jasal Hunter", "SSS급 자살헌터"),
        )
        c shouldContain "Caçador Suicida"
        c shouldContain "Rank-SSS"
        c shouldContain "Suicida"
        c.first() shouldBe "Caçador Suicida"
        // com um nome traduzido por inteiro, a frase meio traduzida fica de fora
        c shouldNotContain "Caçador Revival"
        c.size shouldBeLessThanOrEqual FontesPtLogic.MAX_CANDIDATOS_PT
    }

    @Test
    fun `dicionario de scans mantem a ordem com of e poe o nucleo primeiro sem of`() {
        FontesPtLogic.candidatosPt(listOf("Tower of God")) shouldContain "Torre de Deus"
        FontesPtLogic.candidatosPt(listOf("Omniscient Reader")) shouldContain "Leitor Onisciente"
        FontesPtLogic.candidatosPt(listOf("S-Rank Necromancer")).let {
            it shouldContain "Necromante"
            it shouldContain "Rank-S"
        }
        // nome que já é português ou em outro alfabeto não vira candidato
        FontesPtLogic.candidatosPt(listOf("Caçador Suicida", "전지적 독자 시점")) shouldBe emptyList()
    }

    @Test
    fun `sugestoes em portugues com apelido aprendido primeiro`() {
        FontesPtLogic.sugestoesPt(
            apelidos = listOf("Caçador Suicida Rank-SSS"),
            externos = listOf("O Caçador Suicida de Rank SSS"),
            nomes = listOf("SSS-Class Revival Hunter", "SSS-Class Suicide Hunter"),
            titulosPt = listOf("Caçador Revival Classe SSS"),
        ).take(3) shouldBe listOf("Caçador Suicida Rank-SSS", "O Caçador Suicida de Rank SSS", "Caçador Suicida")
    }

    @Test
    fun `titulo parecido pela sigla ou palavra em comum`() {
        val nomes = listOf("SSS-Class Revival Hunter", "Caçador de Renascimento Classe SSS")
        FontesPtLogic.tituloParecido("Caçador Suicida Rank-SSS", nomes, "SSS") shouldBe true
        FontesPtLogic.tituloParecido("O Caçador Solitário", nomes, null) shouldBe true
        FontesPtLogic.tituloParecido("Romance na Academia", nomes, "SSS") shouldBe false
    }

    @Test
    fun `dhash e distancia`() {
        val gradiente = IntArray(72) { i -> 255 - (i % 9) * 20 }
        val oposto = IntArray(72) { i -> (i % 9) * 20 }
        val a = FontesPtLogic.dHash(gradiente)
        a shouldBe -1L // todos os bits 1 (esquerda mais clara)
        FontesPtLogic.dHash(oposto) shouldBe 0L
        FontesPtLogic.distancia(a, a) shouldBe 0
        FontesPtLogic.distancia(a, 0L) shouldBe 64
        FontesPtLogic.menorDistancia(a, listOf(0L, a)) shouldBe 0
        FontesPtLogic.menorDistancia(null, listOf(a)) shouldBe null
        FontesPtLogic.menorDistancia(a, emptyList()) shouldBe null
    }

    @Test
    fun `sinopse parecida pelos nomes proprios mesmo traduzida`() {
        FontesPtLogic.nomesProprios(sinopseEn) shouldContain "kim"
        FontesPtLogic.nomesProprios(sinopseEn) shouldNotContain "after"
        val s = FontesPtLogic.similaridadeSinopse(sinopseEn, sinopsePt)!!
        (s >= 0.8) shouldBe true
        FontesPtLogic.similaridadeSinopse(sinopseEn, "Uma garota entra na Academia Real de Magia.") shouldBe 0.0
        FontesPtLogic.similaridadeSinopse(sinopseEn, null) shouldBe null
    }

    @Test
    fun `classificacao alta media e baixa`() {
        // capa igual + capítulos próximos => entra
        FontesPtLogic.classificar(SinaisCandidato(distCapa = 3, capitulosCand = 160, capitulosRef = 164)) shouldBe Confianca.ALTA
        // capa igual + sinopse com os mesmos nomes
        FontesPtLogic.classificar(SinaisCandidato(distCapa = 4, sinopse = 1.0, tituloParecido = true)) shouldBe Confianca.ALTA
        // só a capa parecida => talvez
        FontesPtLogic.classificar(SinaisCandidato(distCapa = 4)) shouldBe Confianca.MEDIA
        FontesPtLogic.classificar(SinaisCandidato(distCapa = 9, tituloParecido = true)) shouldBe Confianca.MEDIA
        // capa diferente e nada mais => fora
        FontesPtLogic.classificar(SinaisCandidato(distCapa = 30, tituloParecido = true)) shouldBe Confianca.BAIXA
        FontesPtLogic.classificar(SinaisCandidato(tituloParecido = true)) shouldBe Confianca.BAIXA
        // capa diferente, sinopse sem nomes em comum, capítulos longe
        FontesPtLogic.classificar(SinaisCandidato(distCapa = 28, sinopse = 0.0, capitulosCand = 20, capitulosRef = 164)) shouldBe
            Confianca.BAIXA
        FontesPtLogic.pontuar(SinaisCandidato()) shouldBe 0.0
    }

    @Test
    fun `nome com cara de portugues`() {
        FontesPtLogic.pareceNomePt("Caçador Suicida Rank-SSS") shouldBe true
        FontesPtLogic.pareceNomePt("O Retorno do Caçador de Classe SSS") shouldBe true
        FontesPtLogic.pareceNomePt("SSS-Class Revival Hunter") shouldBe false
        FontesPtLogic.pareceNomePt("El cazador de rango SSS") shouldBe false
        FontesPtLogic.pareceNomePt("SSS급 죽어야 사는 헌터") shouldBe false
    }

    @Test
    fun `lista de apelidos sem repetir e com limite`() {
        val norm = { s: String -> FontesDaObraLogic.normalizar(s) }
        var t = ""
        t = FontesPtLogic.adicionarLinha(t, "Caçador Suicida Rank-SSS", 2, norm)
        t = FontesPtLogic.adicionarLinha(t, "Outro Nome", 2, norm)
        t = FontesPtLogic.adicionarLinha(t, "caçador suicida rank sss", 2, norm)
        FontesPtLogic.linhas(t) shouldBe listOf("caçador suicida rank sss", "Outro Nome")
        t = FontesPtLogic.adicionarLinha(t, "Terceiro", 2, norm)
        FontesPtLogic.linhas(t) shouldBe listOf("Terceiro", "caçador suicida rank sss")
        FontesPtLogic.adicionarLinha(t, "  ", 2, norm) shouldBe t
    }

    @Test
    fun `vinculo codifica e decodifica`() {
        val v = FontesPtLogic.Vinculo(123L, MotivoFonte.VINCULADA, "/obra/cacador", "Caçador\tSuicida")
        val volta = FontesPtLogic.decodificar(FontesPtLogic.codificar(v))!!
        volta.sourceId shouldBe 123L
        volta.motivo shouldBe MotivoFonte.VINCULADA
        volta.url shouldBe "/obra/cacador"
        volta.titulo shouldBe "Caçador Suicida"
        FontesPtLogic.decodificar("lixo") shouldBe null
        FontesPtLogic.decodificar("1\tXYZ\t/u\tT")!!.motivo shouldBe MotivoFonte.VINCULADA
    }

    @Test
    fun `numero de capitulo arredondado`() {
        FontesPtLogic.numeroCapitulo(91.09999999999) shouldBe "91.1"
        FontesPtLogic.numeroCapitulo(164.0) shouldBe "164"
        FontesPtLogic.numeroCapitulo(163.5) shouldBe "163.5"
        FontesPtLogic.numeroCapitulo(12.25) shouldBe "12.25"
        FontesPtLogic.arredondar(91.0999999) shouldBe 91.1
        FontesPtLogic.arredondar(-1.0) shouldBe -1.0
        // 91.0999… e 91.1 contam como um capítulo só
        FontesDaObraLogic.capitulosReais(listOf(91.0999999 to "Cap 91.1", 91.1 to "Capítulo 91.1")) shouldBe 1
        FontesDaObraLogic.resumir(listOf(91.0999999 to "Cap 91.1", 90.0 to "Cap 90")).ultimo shouldBe 91.1
    }

    @Test
    fun `melhor ignora fonte isolada destoante e parada`() {
        val agora = 1_000L * FontesDaObraLogic.DIA_MS
        fun f(id: Long, ultimo: Double, diasAtras: Int) = FonteAchada(
            sourceId = id,
            nomeFonte = "F$id",
            lang = "en",
            url = "/$id",
            titulo = "T",
            thumbnailUrl = null,
            capitulos = ultimo.toInt(),
            ultimaData = agora - diasAtras * FontesDaObraLogic.DIA_MS,
            ultimo = ultimo,
        )
        val isolada = f(1, 300.0, 120)
        val boa = f(2, 164.0, 1)
        val outra = f(3, 160.0, 5)
        val ranking = FontesDaObraLogic.ranquear(listOf(boa, isolada, outra))
        ranking.first().sourceId shouldBe 1L
        FontesPtLogic.melhorId(ranking, agora) shouldBe 2L
        // destoante mas atualizada recentemente continua "melhor"
        val recente = f(4, 300.0, 2)
        FontesPtLogic.melhorId(FontesDaObraLogic.ranquear(listOf(recente, boa)), agora) shouldBe 4L
        // sozinha não tem com quem comparar
        FontesPtLogic.melhorId(listOf(isolada), agora) shouldBe 1L
        FontesPtLogic.melhorId(emptyList(), agora) shouldBe null
    }
}
// KMK <--

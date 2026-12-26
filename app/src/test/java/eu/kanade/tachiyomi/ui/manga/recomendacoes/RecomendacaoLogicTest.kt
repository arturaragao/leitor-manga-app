package eu.kanade.tachiyomi.ui.manga.recomendacoes

import eu.kanade.tachiyomi.ui.browse.discover.DiscoverMedia
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverRepository
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

// KMK -->
class RecomendacaoLogicTest {

    private fun media(
        id: Int,
        title: String = "T$id",
        score: Int? = null,
        popularity: Int = 0,
        country: String? = "KR",
        genres: List<String> = emptyList(),
        tags: List<String> = emptyList(),
        isAdult: Boolean = false,
        english: String? = null,
        romaji: String? = null,
        native: String? = null,
    ) = DiscoverMedia(
        id = id,
        title = title,
        coverUrl = null,
        averageScore = score,
        popularity = popularity,
        countryOfOrigin = country,
        genres = genres,
        tags = tags,
        titleEnglish = english,
        titleRomaji = romaji,
        titleNative = native,
        isAdult = isAdult,
    )

    private fun rec(
        id: Int,
        score: Int? = null,
        popularity: Int = 0,
        country: String? = "KR",
        genres: List<String> = emptyList(),
        tags: List<TagRank> = emptyList(),
        rating: Int = 0,
        synonyms: List<String> = emptyList(),
        title: String = "T$id",
        isAdult: Boolean = false,
    ) = RecMedia(
        media = media(id, title, score, popularity, country, genres, tags.map { it.name }, isAdult),
        synonyms = synonyms,
        tagRanks = tags,
        recRating = rating,
    )

    @Test
    fun `G e Jaccard dos generos e 0 com os dois vazios`() {
        RecomendacaoLogic.jaccardGeneros(listOf("Romance", "Drama"), listOf("Romance", "Fantasy")) shouldBe
            (1.0 / 3 plusOrMinus 1e-9)
        RecomendacaoLogic.jaccardGeneros(emptyList(), emptyList()) shouldBe 0.0
        RecomendacaoLogic.jaccardGeneros(listOf("Romance"), listOf("Romance")) shouldBe 1.0
    }

    @Test
    fun `T e Jaccard ponderado por rank`() {
        val a = listOf(TagRank("Isekai", 90), TagRank("Villainess", 80))
        val b = listOf(TagRank("Isekai", 60), TagRank("Magic", 40))
        // comuns: min(90,60)=60; união: 90 + 80 + 40 = 210
        RecomendacaoLogic.jaccardTags(a, b) shouldBe (60.0 / 210 plusOrMinus 1e-9)
        RecomendacaoLogic.jaccardTags(emptyList(), emptyList()) shouldBe 0.0
        RecomendacaoLogic.jaccardTags(a, a) shouldBe (1.0 plusOrMinus 1e-9)
    }

    @Test
    fun `O, R, Q e P`() {
        RecomendacaoLogic.origem("KR", "KR") shouldBe 1.0
        RecomendacaoLogic.origem("KR", "JP") shouldBe 0.0
        RecomendacaoLogic.origem(null, null) shouldBe 0.0

        RecomendacaoLogic.rec(50, 200) shouldBe 0.25
        RecomendacaoLogic.rec(0, 200) shouldBe 0.0
        RecomendacaoLogic.rec(-3, 200) shouldBe 0.0
        RecomendacaoLogic.rec(10, 0) shouldBe 0.0

        RecomendacaoLogic.qualidade(84) shouldBe (0.84 plusOrMinus 1e-9)
        RecomendacaoLogic.qualidade(null) shouldBe 0.55

        RecomendacaoLogic.popularidade(999, 999) shouldBe (1.0 plusOrMinus 1e-9)
        RecomendacaoLogic.popularidade(0, 999) shouldBe 0.0
        RecomendacaoLogic.popularidade(9, 999) shouldBe (1.0 / 3 plusOrMinus 1e-9) // log10(10)/log10(1000)
        RecomendacaoLogic.popularidade(5, 0) shouldBe 0.0
    }

    @Test
    fun `semelhanca e prioridade seguem a formula`() {
        val base = rec(1, genres = listOf("Romance", "Drama"), tags = listOf(TagRank("Isekai", 90), TagRank("Villainess", 80)))
        val cand = rec(
            2,
            score = 80,
            popularity = 99,
            genres = listOf("Romance", "Fantasy"),
            tags = listOf(TagRank("Isekai", 60), TagRank("Magic", 40)),
            rating = 50,
        )
        val t = 60.0 / 210
        val g = 1.0 / 3
        val esperado = 0.40 * t + 0.35 * g + 0.15 * 1.0 + 0.10 * (50.0 / 200)
        val sim = RecomendacaoLogic.semelhanca(base, cand, maxRating = 200)
        sim shouldBe (esperado plusOrMinus 1e-9)
        // P = log10(100)/log10(10000) = 0.5
        RecomendacaoLogic.prioridade(sim, 80, 99, 9999) shouldBe (0.60 * esperado + 0.25 * 0.8 + 0.15 * 0.5 plusOrMinus 1e-9)
        RecomendacaoLogic.percent(0.456) shouldBe 46
        RecomendacaoLogic.percent(0.454) shouldBe 45
    }

    @Test
    fun `ordenar tira a propria obra, une repetidos e ordena por prioridade`() {
        val base = rec(1, genres = listOf("Romance"), tags = listOf(TagRank("Isekai", 90)))
        val parecida = rec(2, score = 70, popularity = 100, genres = listOf("Romance"), tags = listOf(TagRank("Isekai", 90)))
        val diferente = rec(3, score = 90, popularity = 1000, country = "JP", genres = listOf("Action"))
        val lista = RecomendacaoLogic.ordenar(
            base,
            listOf(base, diferente, parecida, parecida.copy(recRating = 40), parecida.copy(recRating = 10)),
        )
        lista.map { it.item.media.id } shouldContainExactly listOf(2, 3)
        lista[0].item.recRating shouldBe 40
        lista[0].generosComuns shouldContainExactly listOf("Romance")
        lista[1].generosComuns shouldContainExactly emptyList()
        // 2: T=1, G=1, O=1, R=1 -> sim = 1.0
        lista[0].percent shouldBe 100
    }

    @Test
    fun `filtros rapidos`() {
        val base = rec(1, country = "KR", genres = listOf("Romance"))
        val kr = rec(2, score = 85, country = "KR", genres = listOf("Romance"), title = "Na Biblioteca")
        val jp = rec(3, score = 70, country = "JP", genres = listOf("Romance"))
        val lista = RecomendacaoLogic.ordenar(base, listOf(kr, jp))
        val biblioteca = mapOf(RecomendacaoLogic.normalizar("Na Biblioteca") to 99L)

        RecomendacaoLogic.filtrar(lista, RecFiltro.TUDO, "KR", biblioteca).size shouldBe 2
        RecomendacaoLogic.filtrar(lista, RecFiltro.MESMO_TIPO, "KR", biblioteca).map { it.item.media.id } shouldContainExactly listOf(2)
        RecomendacaoLogic.filtrar(lista, RecFiltro.NOTA_8, "KR", biblioteca).map { it.item.media.id } shouldContainExactly listOf(2)
        RecomendacaoLogic.filtrar(lista, RecFiltro.FORA_BIBLIOTECA, "KR", biblioteca).map { it.item.media.id } shouldContainExactly listOf(3)
    }

    @Test
    fun `titulosParaBusca sem repetir e naBiblioteca por sinonimo`() {
        val item = RecMedia(
            media = media(5, title = "The Villainess", english = "The Villainess", romaji = "Akuyaku Reijou", native = "悪役令嬢"),
            synonyms = listOf("the villainess", "A Vilã", "  ", "Akuyaku Reijou!"),
        )
        RecomendacaoLogic.titulosParaBusca(item) shouldContainExactly
            listOf("The Villainess", "Akuyaku Reijou", "悪役令嬢", "A Vilã")
        RecomendacaoLogic.naBiblioteca(item, mapOf(RecomendacaoLogic.normalizar("a vila") to 7L)) shouldBe 7L
        RecomendacaoLogic.naBiblioteca(item, mapOf("outra" to 1L)).shouldBeNull()
    }

    @Test
    fun `nota, popularidade abreviada, resumo e tema principal`() {
        RecomendacaoLogic.notaDez(84) shouldBe "8,4"
        RecomendacaoLogic.notaDez(90) shouldBe "9,0"
        RecomendacaoLogic.abreviarPopularidade(950) shouldBe "950"
        RecomendacaoLogic.abreviarPopularidade(1_234) shouldBe "1,2 mil"
        RecomendacaoLogic.abreviarPopularidade(3_000) shouldBe "3 mil"
        RecomendacaoLogic.abreviarPopularidade(12_345) shouldBe "12 mil"
        RecomendacaoLogic.abreviarPopularidade(1_250_000) shouldBe "1,2 mi"

        val base = rec(1, genres = listOf("Romance"), tags = listOf(TagRank("A", 10), TagRank("B", 95), TagRank("C", 50)))
        RecomendacaoLogic.resumoBase(base, temas = 2) shouldContainExactly listOf("Romance", "B", "C")
        RecomendacaoLogic.temaPrincipal(base) shouldBe "B"
        RecomendacaoLogic.temaPrincipal(rec(2)).shouldBeNull()
    }

    @Test
    fun `parseBase tira tema spoiler e le rating e sinonimos`() {
        val repo = RecomendacoesRepository(DiscoverRepository(networkHelper = null, cacheDir = null), cacheDir = null)
        val body = """
            {"data":{"Media":{
              "id":10,"isAdult":false,"title":{"english":null,"romaji":"Base","native":"ベース"},
              "synonyms":["Base Alt"],"averageScore":80,"popularity":500,"countryOfOrigin":"KR",
              "genres":["Romance"],
              "tags":[{"name":"Isekai","rank":90,"isMediaSpoiler":false},{"name":"Twist","rank":70,"isMediaSpoiler":true}],
              "recommendations":{"nodes":[
                {"rating":33,"mediaRecommendation":{"id":11,"isAdult":false,"title":{"english":"Rec"},
                  "synonyms":[],"popularity":10,"genres":["Romance"],"tags":[{"name":"Isekai","rank":40,"isMediaSpoiler":false}]}},
                {"rating":5,"mediaRecommendation":null}
              ]}
            }}}
        """.trimIndent()
        val achada = repo.parseBase(body).shouldNotBeNull()
        achada.base.media.title shouldBe "Base"
        achada.base.synonyms shouldContainExactly listOf("Base Alt")
        achada.base.tagRanks shouldContainExactly listOf(TagRank("Isekai", 90))
        achada.recomendacoes.map { it.media.id } shouldContainExactly listOf(11)
        achada.recomendacoes[0].recRating shouldBe 33
    }

    @Test
    fun `cache em disco guarda so o publico e respeita o id escolhido`(@TempDir dir: File) {
        val repo = RecomendacoesRepository(DiscoverRepository(networkHelper = null, cacheDir = null), cacheDir = dir)
        val base = rec(1, genres = listOf("Romance"))
        repo.gravarCache(42L, base, listOf(rec(2), rec(3, isAdult = true), rec(4, genres = listOf("Hentai"))), parcial = true)
        val lido = repo.lerCache(42L, anilistId = null).shouldNotBeNull()
        lido.candidatos.map { it.media.id } shouldContainExactly listOf(2)
        lido.parcial shouldBe true
        repo.lerCache(42L, anilistId = 1).shouldNotBeNull()
        repo.lerCache(42L, anilistId = 999).shouldBeNull()
        repo.lerCache(43L, anilistId = null).shouldBeNull()

        repo.gravarCache(50L, rec(9, isAdult = true), listOf(rec(2)), parcial = false)
        repo.lerCache(50L, anilistId = null).shouldBeNull()

        repo.apagarCache(42L)
        repo.lerCache(42L, anilistId = null).shouldBeNull()
    }
}
// KMK <--

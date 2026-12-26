package eu.kanade.tachiyomi.ui.browse.discover

import eu.kanade.tachiyomi.network.HttpException
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.net.UnknownHostException

// KMK -->
class DiscoverRepositoryTest {

    private val repo = DiscoverRepository(networkHelper = null, cacheDir = null)

    private fun media(
        id: Int,
        title: String,
        score: Int? = null,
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
        popularity = 0,
        countryOfOrigin = null,
        genres = genres,
        tags = tags,
        titleEnglish = english,
        titleRomaji = romaji,
        titleNative = native,
        isAdult = isAdult,
    )

    @Test
    fun `parsePageMediaList extracts scores, country, genres and title fallback`() {
        val sample = """
            {
              "data": {
                "Page": {
                  "media": [
                    {
                      "id": 101,
                      "title": { "english": "Solo Leveling", "romaji": "Na Honjaman Level Up", "native": "나 혼자만 레벨업" },
                      "coverImage": { "large": "https://example.com/101.jpg" },
                      "averageScore": 86,
                      "popularity": 250000,
                      "countryOfOrigin": "KR",
                      "genres": ["Action", "Adventure", "Fantasy"],
                      "status": "FINISHED",
                      "chapters": 200,
                      "startDate": { "year": 2018 },
                      "description": "Hunters.<br>Spoiler ~!hidden!~ end"
                    },
                    {
                      "id": 102,
                      "title": { "english": null, "romaji": "Vagabond", "native": "バガボンド" },
                      "coverImage": { "large": "https://example.com/102.jpg" },
                      "averageScore": 95,
                      "popularity": 180000,
                      "countryOfOrigin": "JP",
                      "genres": ["Action", "Drama"]
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val result = repo.parsePageMediaList(sample)
        result shouldHaveSize 2
        result[0].title shouldBe "Solo Leveling"
        result[0].averageScore shouldBe 86
        result[0].countryOfOrigin shouldBe "KR"
        result[0].genres shouldBe listOf("Action", "Adventure", "Fantasy")
        result[0].status shouldBe "FINISHED"
        result[0].chapters shouldBe 200
        result[0].startYear shouldBe 2018
        result[0].description shouldBe "Hunters.\nSpoiler  end"
        result[0].titleRomaji shouldBe "Na Honjaman Level Up"
        result[1].title shouldBe "Vagabond"
        result[1].averageScore shouldBe 95
        result[1].titleEnglish shouldBe null
        result[1].description shouldBe null
    }

    @Test
    fun `parseRecommendationsList filters out adult entries`() {
        val sample = """
            {
              "data": {
                "Media": {
                  "recommendations": {
                    "nodes": [
                      {
                        "mediaRecommendation": {
                          "id": 201,
                          "isAdult": false,
                          "title": { "english": "Omniscient Reader", "romaji": "Jeonjijeok Dokja Sijeom" },
                          "coverImage": { "large": "https://example.com/201.jpg" },
                          "averageScore": 89,
                          "popularity": 120000,
                          "countryOfOrigin": "KR",
                          "genres": ["Action", "Fantasy"]
                        }
                      },
                      {
                        "mediaRecommendation": {
                          "id": 202,
                          "isAdult": true,
                          "title": { "english": "Hidden", "romaji": "Hidden" },
                          "coverImage": { "large": null },
                          "averageScore": 70,
                          "popularity": 1000,
                          "countryOfOrigin": "JP",
                          "genres": ["Action"]
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val result = repo.parseRecommendationsList(sample)
        result shouldHaveSize 1
        result[0].id shouldBe 201
        result[0].title shouldBe "Omniscient Reader"

        val resultWithPrivate = repo.parseRecommendationsList(sample, allowAdult = true)
        resultWithPrivate shouldHaveSize 2
    }

    @Test
    fun `parseRecommendationsList excludes blocked genres and tags`() {
        val sample = """
            {
              "data": {
                "Media": {
                  "recommendations": {
                    "nodes": [
                      {
                        "mediaRecommendation": {
                          "id": 301,
                          "isAdult": false,
                          "title": { "english": "Solo Leveling" },
                          "genres": ["Action", "Fantasy"],
                          "tags": [{ "name": "Dungeon" }]
                        }
                      },
                      {
                        "mediaRecommendation": {
                          "id": 302,
                          "isAdult": false,
                          "title": { "english": "BL Story" },
                          "genres": ["Romance", "Drama"],
                          "tags": [{ "name": "Boys' Love" }]
                        }
                      },
                      {
                        "mediaRecommendation": {
                          "id": 303,
                          "isAdult": false,
                          "title": { "english": "Sport Story" },
                          "genres": ["Sports"],
                          "tags": []
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val result = repo.parseRecommendationsList(
            sample,
            excludedGenres = setOf("Sports"),
            excludedTags = setOf("Boys' Love"),
        )
        result shouldHaveSize 1
        result[0].id shouldBe 301
    }

    @Test
    fun `feedParams uses preset defaults`() {
        val trending = DiscoverLogic.feedParams(DiscoverPreset.TRENDING, DiscoverFilters())
        trending shouldBe FeedParams(DiscoverSort.TRENDING, null, null, emptySet(), emptySet())
        DiscoverLogic.feedParams(DiscoverPreset.TOP, DiscoverFilters()).sort shouldBe DiscoverSort.TOP_RATED
        DiscoverLogic.feedParams(DiscoverPreset.POPULAR, DiscoverFilters()).sort shouldBe DiscoverSort.POPULAR
    }

    @Test
    fun `taxonomy genres compose genres tags and country`() {
        val romanceKr = DiscoverLogic.feedParams(DiscoverPreset.POPULAR, DiscoverFilters(genreIds = setOf("romance-qr")))
        romanceKr shouldBe FeedParams(DiscoverSort.POPULAR, "KR", null, setOf("Romance"), emptySet())

        val isekai = DiscoverLogic.feedParams(DiscoverPreset.POPULAR, DiscoverFilters(genreIds = setOf("isekai-viloes")))
        isekai.tags shouldBe emptySet()
        isekai.anyTags shouldBe setOf("Isekai", "Villainess")
        isekai.genres shouldBe emptySet()

        val manhua = DiscoverLogic.feedParams(DiscoverPreset.POPULAR, DiscoverFilters(genreIds = setOf("manhua")))
        manhua.country shouldBe "CN"

        // Gêneros e temas vêm do taxonomia.json (cresce com o Worker): só exige listas não vazias
        (DiscoverTaxonomy.GENRES.size > 0) shouldBe true
        (DiscoverTaxonomy.THEMES.size > 0) shouldBe true
    }

    @Test
    fun `taste profile weights read chapters and recency and explains recommendations`() {
        val now = 1_000_000_000_000L
        val day = 86_400_000L
        val library = listOf(
            LibraryTaste("Lida", listOf("Romance", "Drama"), readCount = 100, lastRead = now - 2 * day, inCategory = false),
            LibraryTaste("Velha", listOf("Horror"), readCount = 100, lastRead = now - 900 * day, inCategory = false),
            LibraryTaste("Privada", listOf("Ecchi"), readCount = 50, lastRead = now, inCategory = true),
        )
        val profile = DiscoverLogic.buildTaste(library, now, allowAdult = false)
        (profile.weights["Romance"] ?: 0.0) shouldBe 1.0
        ((profile.weights["Horror"] ?: 0.0) < (profile.weights["Romance"] ?: 0.0)) shouldBe true
        profile.weights.containsKey("Ecchi") shouldBe false
        profile.seeds(1) shouldBe listOf("Lida")

        val a = media(id = 1, title = "A", genres = listOf("Romance"))
        val b = media(id = 2, title = "B", genres = listOf("Horror"))
        val ranked = DiscoverLogic.rankForYou(listOf(b, a), profile, emptySet(), limit = 5)
        ranked.map { it.id } shouldBe listOf(1, 2)
        ranked[0].because shouldBe "Lida"
    }

    @Test
    fun `mergeAnyTags dedupes by id and orders by active sort`() {
        val a = media(id = 1, title = "A", score = 70)
        val b = media(id = 2, title = "B", score = 90)
        val c = media(id = 3, title = "C", score = 80)
        DiscoverLogic.mergeAnyTags(listOf(listOf(a, b), listOf(b, c)), DiscoverSort.TOP_RATED).map { it.id } shouldBe listOf(2, 3, 1)
        // sem campo de ordenação: intercala (a, b da lista 2, b duplicado cai, c)
        DiscoverLogic.mergeAnyTags(listOf(listOf(a, b), listOf(c)), DiscoverSort.TRENDING).map { it.id } shouldBe listOf(1, 3, 2)
    }

    @Test
    fun `filters override the preset`() {
        val params = DiscoverLogic.feedParams(
            DiscoverPreset.POPULAR,
            DiscoverFilters(
                sort = DiscoverSort.NEWEST,
                country = "JP",
                status = "FINISHED",
                genres = setOf("Action"),
                tags = setOf("Magic"),
            ),
        )
        params shouldBe FeedParams(DiscoverSort.NEWEST, "JP", "FINISHED", setOf("Action"), setOf("Magic"))
    }

    @Test
    fun `normalizeTitle drops accents, case and punctuation`() {
        DiscoverLogic.normalizeTitle("  Pokémon: Aventuras! ") shouldBe "pokemonaventuras"
        DiscoverLogic.normalizeTitle("Solo Leveling") shouldBe "sololeveling"
        DiscoverLogic.normalizeTitle(null) shouldBe ""
    }

    @Test
    fun `findInLibrary matches english, romaji or native without accents`() {
        val library = mapOf(
            DiscoverLogic.normalizeTitle("Jeonjijeok Dokja Sijeom") to 7L,
            DiscoverLogic.normalizeTitle("Vagabundo") to 9L,
        )
        val byRomaji = media(1, "Omniscient Reader", english = "Omniscient Reader", romaji = "Jeonjijeok Dokja Sijeom")
        DiscoverLogic.findInLibrary(byRomaji, library) shouldBe 7L

        val accent = media(2, "Vagabundó", english = "Vagabundó")
        DiscoverLogic.findInLibrary(accent, library) shouldBe 9L

        val none = media(3, "Outro", english = "Outro")
        DiscoverLogic.findInLibrary(none, library) shouldBe null
        DiscoverLogic.isInLibrary(byRomaji, library.keys) shouldBe true
        DiscoverLogic.isInLibrary(none, library.keys) shouldBe false
    }

    @Test
    fun `isAllowed blocks adult outside private mode and honours blocked lists`() {
        val adultFlag = media(1, "A", isAdult = true)
        val ecchi = media(2, "B", genres = listOf("Romance", "Ecchi"))
        val smutTag = media(3, "C", tags = listOf("Smut"))
        val normal = media(4, "D", genres = listOf("Romance"), tags = listOf("Magic"))

        DiscoverLogic.isAllowed(adultFlag, false, emptySet(), emptySet()) shouldBe false
        DiscoverLogic.isAllowed(ecchi, false, emptySet(), emptySet()) shouldBe false
        DiscoverLogic.isAllowed(smutTag, false, emptySet(), emptySet()) shouldBe false
        DiscoverLogic.isAllowed(normal, false, emptySet(), emptySet()) shouldBe true

        // modo privado: adulto liberado
        DiscoverLogic.isAllowed(adultFlag, true, emptySet(), emptySet()) shouldBe true
        DiscoverLogic.isAllowed(ecchi, true, emptySet(), emptySet()) shouldBe true

        // bloqueados valem nos dois modos (ignora maiúsculas)
        DiscoverLogic.isAllowed(normal, true, setOf("romance"), emptySet()) shouldBe false
        DiscoverLogic.isAllowed(normal, false, emptySet(), setOf("MAGIC")) shouldBe false

        DiscoverLogic.filterAllowed(listOf(adultFlag, normal, normal), false, emptySet(), emptySet()) shouldBe listOf(normal)
    }

    @Test
    fun `mergeByScore dedupes by id, drops library titles and sorts by score`() {
        val a = media(1, "Alpha", score = 70)
        val b = media(2, "Beta", score = 90)
        val c = media(3, "Gamma", score = 80)
        val inLibrary = media(4, "Delta", score = 99, english = "Delta")
        val noScore = media(5, "Epsilon")

        val merged = DiscoverLogic.mergeByScore(
            lists = listOf(listOf(a, b, inLibrary), listOf(b, c, noScore)),
            libraryTitles = setOf(DiscoverLogic.normalizeTitle("Delta")),
            limit = 10,
        )
        merged.map { it.id } shouldBe listOf(2, 3, 1, 5)

        DiscoverLogic.mergeByScore(listOf(listOf(a, b, c)), emptySet(), limit = 2).map { it.id } shouldBe listOf(2, 3)
    }

    @Test
    fun `forYouGenres picks most frequent known genres with fallback`() {
        val library = listOf("Romance", "romance", "Drama", "Action", "Drama", "Romance", "Ação", "Ecchi")
        DiscoverLogic.forYouGenres(library, emptySet(), allowAdult = false) shouldBe listOf("Romance", "Drama", "Action")
        // excluído sai da lista
        DiscoverLogic.forYouGenres(library, setOf("Romance"), allowAdult = false, n = 2) shouldBe listOf("Drama", "Action")
        // Ecchi só no modo privado
        DiscoverLogic.forYouGenres(listOf("Ecchi", "Ecchi"), emptySet(), allowAdult = true) shouldBe listOf("Ecchi")
        DiscoverLogic.forYouGenres(listOf("Ecchi"), emptySet(), allowAdult = false) shouldBe listOf("Romance", "Fantasy")
        DiscoverLogic.forYouGenres(emptyList(), emptySet(), allowAdult = false) shouldBe listOf("Romance", "Fantasy")
    }

    @Test
    fun `retryAfterMs clamps header and has a default`() {
        DiscoverLogic.retryAfterMs(null) shouldBe 2000L
        DiscoverLogic.retryAfterMs("5") shouldBe 5000L
        DiscoverLogic.retryAfterMs("0") shouldBe 1000L
        DiscoverLogic.retryAfterMs("120") shouldBe 10000L
        DiscoverLogic.retryAfterMs("abc") shouldBe 2000L
    }

    @Test
    fun `classifyError tells offline, rate limit and other`() {
        DiscoverLogic.classifyError(HttpException(429)) shouldBe DiscoverErrorKind.RATE_LIMIT
        DiscoverLogic.classifyError(HttpException(500)) shouldBe DiscoverErrorKind.OTHER
        DiscoverLogic.classifyError(UnknownHostException("x")) shouldBe DiscoverErrorKind.NO_INTERNET
        DiscoverLogic.classifyError(RuntimeException("wrap", UnknownHostException("x"))) shouldBe DiscoverErrorKind.NO_INTERNET
        DiscoverLogic.classifyError(IllegalStateException("boom")) shouldBe DiscoverErrorKind.OTHER
    }

    @Test
    fun `feedCacheKey changes with every variable`() {
        val base = FeedParams(DiscoverSort.POPULAR, "KR", null, setOf("Romance"), emptySet())
        val k1 = DiscoverLogic.feedCacheKey(base, emptySet(), emptySet(), false, 1)
        k1 shouldBe DiscoverLogic.feedCacheKey(base, emptySet(), emptySet(), false, 1)
        (k1 == DiscoverLogic.feedCacheKey(base, emptySet(), emptySet(), false, 2)) shouldBe false
        (k1 == DiscoverLogic.feedCacheKey(base, setOf("Sports"), emptySet(), false, 1)) shouldBe false
        (k1 == DiscoverLogic.feedCacheKey(base.copy(status = "FINISHED"), emptySet(), emptySet(), false, 1)) shouldBe false
        (k1 == DiscoverLogic.feedCacheKey(base, emptySet(), emptySet(), true, 1)) shouldBe false
    }

    @Test
    fun `termos da busca nas fontes comecam pelo ingles e trazem os outros nomes`() {
        val m = media(1, "Solo Leveling", english = "Solo Leveling", romaji = "Na Honjaman Level Up", native = "나 혼자만 레벨업")
        DiscoverLogic.termosBuscaFontes(m) shouldBe ("Solo Leveling" to listOf("Na Honjaman Level Up", "나 혼자만 레벨업"))
        DiscoverLogic.termosBuscaFontes(media(2, "Berserk", romaji = "Berserk")) shouldBe ("Berserk" to emptyList())
    }

    // Artur
    @Test
    fun `abrevia contagens dos cards`() {
        DiscoverLogic.abreviarQuantidade(950) shouldBe "950"
        DiscoverLogic.abreviarQuantidade(1_000) shouldBe "1 mil"
        DiscoverLogic.abreviarQuantidade(1_234) shouldBe "1,2 mil"
        DiscoverLogic.abreviarQuantidade(12_345) shouldBe "12 mil"
        DiscoverLogic.abreviarQuantidade(999_999) shouldBe "999 mil"
        DiscoverLogic.abreviarQuantidade(1_500_000) shouldBe "1,5 mi"
        DiscoverLogic.abreviarQuantidade(2_000_000) shouldBe "2 mi"
    }
}
// KMK <--

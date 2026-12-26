package eu.kanade.presentation.manga.components

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// Artur -->
class JujuMetaRepositoryTest {

    @Test
    fun `parse extracts scores, description and links`() {
        val sample = """
            {
              "status": "Em andamento",
              "notas": {
                "comunidade": {"valor": 8.4, "votos": 1234},
                "mal": {"valor": 8.52, "votos": 900},
                "kitsu": null
              },
              "descricao": "Texto em português",
              "links": [{"nome": "MyAnimeList", "url": "https://myanimelist.net/manga/1"}, {"nome": "x"}]
            }
        """.trimIndent()

        val meta = JujuMetaRepository.parse(sample)!!

        meta.comunidade shouldBe JujuScore(8.4, 1234)
        meta.mal shouldBe JujuScore(8.52, 900)
        meta.status shouldBe "Em andamento"
        meta.descricao shouldBe "Texto em português"
        meta.links shouldBe listOf(JujuLink("MyAnimeList", "https://myanimelist.net/manga/1"))
    }

    @Test
    fun `parse returns null when there is nothing to show`() {
        JujuMetaRepository.parse("""{"notas": {"comunidade": null}, "descricao": null, "links": []}""") shouldBe null
    }

    @Test
    fun `parse reads classificacao, fontes and confianca`() {
        val sample = """
            {
              "notas": {
                "comunidade": {"valor": 8.3, "votos": 50, "confianca": "baixa"},
                "fontes": [
                  {"nome": "AniList", "valor": 8.4, "votos": 9000},
                  {"nome": "MyAnimeList", "valor": 8.21, "votos": 6000},
                  {"nome": "MangaUpdates", "valor": 8.0, "votos": 234}
                ]
              },
              "classificacao": {
                "generos": [{"id": "romance-epoca", "rotulo": "Romance de época"}],
                "temas": [{"id": "slow-burn", "rotulo": "Slow burn", "grupo": "Romance", "fontes": ["MangaUpdates"]}]
              }
            }
        """.trimIndent()

        val meta = JujuMetaRepository.parse(sample)!!

        meta.generos shouldBe listOf("Romance de época")
        meta.temas shouldBe listOf("Slow burn")
        meta.confianca shouldBe "baixa"
        meta.linhaFontes shouldBe "AniList 8.4 · MAL 8.21 · MU 8.0"
    }

    @Test
    fun `resposta antiga sem classificacao continua funcionando`() {
        val meta = JujuMetaRepository.parse("""{"notas": {"comunidade": {"valor": 7.0, "votos": 10}}}""")!!
        meta.generos shouldBe emptyList()
        meta.linhaFontes shouldBe null
        meta.confianca shouldBe null
    }

    @Test
    fun `formata anilist_tags so com rank 40 ou mais`() {
        JujuMetaRepository.formatarTags(listOf("Slow Burn" to 80, "Ruim" to 39, "A:B|C" to 40)) shouldBe "Slow Burn:80|A B C:40"
    }
}
// Artur <--

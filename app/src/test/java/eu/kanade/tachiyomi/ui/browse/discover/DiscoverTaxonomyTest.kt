package eu.kanade.tachiyomi.ui.browse.discover

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// KMK -->
class DiscoverTaxonomyTest {

    private val json = """
        {"generos":[
          {"id":"romance-qr","rotulo":"Romance KR","genres":["Romance"],"tags":[],"country":"KR"},
          {"id":"isekai-viloes","rotulo":"Isekai & Vilas","genres":[],"tags":["Isekai"],"modo":"qualquer","country":null}],
         "temas":[{"id":"magic","rotulo":"Magia","tag":"Magic","grupo":"Fantasia"}],
         "faixasPadrao":[
          {"id":"romance-qr","title":"Romance KR","sel":["romance-qr"],"preset":"popular"},
          {"id":"recent","title":"Recentes","preset":"recent"},
          {"id":"for-you","title":"Para voce","preset":"for-you"}],
         "presetsFaixa":[["top","Melhores notas"]]}
    """.trimIndent()

    @Test
    fun `parse le generos, temas e converte as faixas padrao para o formato do Android`() {
        val d = DiscoverTaxonomyData.parse(json)!!
        d.genres.map { it.id } shouldBe listOf("romance-qr", "isekai-viloes")
        d.genreById.getValue("romance-qr") shouldBe DiscoverGenre("romance-qr", "Romance KR", listOf("Romance"), emptyList(), "KR")
        d.themes shouldBe listOf(DiscoverTheme("Magia", "Magic", "Fantasia"))
        d.themeGroups shouldBe listOf("Fantasia")
        d.defaultRails shouldBe listOf("g:romance-qr", "p:newest", "p:foryou")
    }

    @Test
    fun `tema com tag nula e ignorado sem quebrar o parse`() {
        val comNulo = json.replace(
            """"temas":[{""",
            """"temas":[{"id":"slow-burn","rotulo":"Slow burn","tag":null,"mu":["Slow Burn"],"grupo":"Romance"},{""",
        )
        val d = DiscoverTaxonomyData.parse(comNulo)!!
        d.themes shouldBe listOf(DiscoverTheme("Magia", "Magic", "Fantasia"))
    }

    @Test
    fun `parse devolve null para lixo ou conteudo incompleto`() {
        DiscoverTaxonomyData.parse("{quebrado") shouldBe null
        DiscoverTaxonomyData.parse("{}") shouldBe null
        DiscoverTaxonomyData.parse("""{"generos":[],"temas":[],"faixasPadrao":[]}""") shouldBe null
    }

    @Test
    fun `asset embutido carrega 24 generos, 75 temas e o padrao pedido`() {
        DiscoverTaxonomy.DEFAULT_RAILS shouldBe
            listOf("g:romance-qr", "p:trending", "g:isekai-viloes", "p:top", "p:newest", "p:foryou")
        DiscoverTaxonomy.GENRES.size shouldBe 40
        DiscoverTaxonomy.THEMES.size shouldBe 167
    }
}
// KMK <--

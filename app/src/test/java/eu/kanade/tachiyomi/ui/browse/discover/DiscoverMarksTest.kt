package eu.kanade.tachiyomi.ui.browse.discover

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// KMK -->
class DiscoverMarksTest {

    @Test
    fun `bloquear tira dos favoritos`() {
        val (b, f) = DiscoverMarks.setBlocked(emptySet(), setOf("acao", "drama"), "Action", "acao", true)
        b shouldBe setOf("Action")
        f shouldBe setOf("drama")
    }

    @Test
    fun `desbloquear mantem favoritos e remove so o bloqueado`() {
        val (b, f) = DiscoverMarks.setBlocked(setOf("Action", "Drama"), setOf("x"), "Action", "acao", false)
        b shouldBe setOf("Drama")
        f shouldBe setOf("x")
    }

    @Test
    fun `favoritar desbloqueia e favorito de genero nao bloqueavel nao mexe nos bloqueados`() {
        val (b, f) = DiscoverMarks.setFavorite(setOf("Action"), emptySet(), "Action", "acao", true)
        b shouldBe emptySet()
        f shouldBe setOf("acao")
        val (b2, f2) = DiscoverMarks.setFavorite(setOf("Romance"), emptySet(), null, "romance-qr", true)
        b2 shouldBe setOf("Romance")
        f2 shouldBe setOf("romance-qr")
        DiscoverMarks.setFavorite(b2, f2, null, "romance-qr", false).second shouldBe emptySet()
    }

    @Test
    fun `genero adulto nao e marcavel nem favorito valido`() {
        DiscoverMarks.isMarkable("ecchi") shouldBe false
        DiscoverMarks.blockKey(DiscoverTaxonomy.genreById.getValue("ecchi")) shouldBe null
        DiscoverMarks.validGenreFavorites(setOf("acao", "ecchi")) shouldBe setOf("acao")
    }

    @Test
    fun `blockKey so para genero simples e ids invalidos de favoritos somem`() {
        DiscoverMarks.blockKey(DiscoverTaxonomy.genreById.getValue("acao")) shouldBe "Action"
        DiscoverMarks.blockKey(DiscoverTaxonomy.genreById.getValue("romance-qr")) shouldBe null
        DiscoverMarks.blockKey(DiscoverTaxonomy.genreById.getValue("drama-romance")) shouldBe null
        DiscoverMarks.genreIdOfBlockKey("Action") shouldBe "acao"
        DiscoverMarks.validGenreFavorites(setOf("acao", "lixo")) shouldBe setOf("acao")
    }
}
// KMK <--

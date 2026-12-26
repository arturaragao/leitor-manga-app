package eu.kanade.tachiyomi.ui.browse.discover

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// KMK -->
class DiscoverRailsTest {

    private fun ids(list: List<RailEntry>) = list.map { it.id }

    @Test
    fun `padrao tem a ordem pedida e tudo ligado`() {
        val d = DiscoverRails.default()
        ids(d) shouldBe listOf("g:romance-qr", "p:trending", "g:isekai-viloes", "p:top", "p:newest", "p:foryou")
        d.all { it.enabled } shouldBe true
    }

    @Test
    fun `parse descarta ids desconhecidos e repetidos e preserva desligadas`() {
        val list = DiscoverRails.parse("p:top,-g:romance,x:lixo,g:naoexiste,p:top,t:Isekai, p:foryou")
        list shouldBe listOf(
            RailEntry("p:top"),
            RailEntry("g:romance", enabled = false),
            RailEntry("t:Isekai"),
            RailEntry("p:foryou"),
        )
    }

    @Test
    fun `parse de vazio, nulo ou lixo volta ao padrao`() {
        DiscoverRails.parse(null) shouldBe DiscoverRails.default()
        DiscoverRails.parse("  ") shouldBe DiscoverRails.default()
        DiscoverRails.parse("foo,bar") shouldBe DiscoverRails.default()
    }

    @Test
    fun `serialize e parse sao inversos`() {
        val list = listOf(RailEntry("p:top", false), RailEntry("t:4-koma"), RailEntry("g:manhwa"))
        DiscoverRails.serialize(list) shouldBe "-p:top,t:4-koma,g:manhwa"
        DiscoverRails.parse(DiscoverRails.serialize(list)) shouldBe list
    }

    @Test
    fun `moveBy respeita as pontas`() {
        val d = DiscoverRails.default()
        ids(DiscoverRails.moveBy(d, "p:trending", -1)).take(2) shouldBe listOf("p:trending", "g:romance-qr")
        DiscoverRails.moveBy(d, "g:romance-qr", -1) shouldBe d
        DiscoverRails.moveBy(d, "p:foryou", 1) shouldBe d
        DiscoverRails.moveBy(d, "p:nada", 1) shouldBe d
        ids(DiscoverRails.moveBy(d, "g:romance-qr", 1)).take(2) shouldBe listOf("p:trending", "g:romance-qr")
    }

    @Test
    fun `add ignora repetida e desconhecida, remove so as adicionadas`() {
        val d = DiscoverRails.default()
        DiscoverRails.add(d, "p:top") shouldBe d
        DiscoverRails.add(d, "g:nada") shouldBe d
        val added = DiscoverRails.add(d, DiscoverRails.themeId("Magic"))
        added.last() shouldBe RailEntry("t:Magic")
        DiscoverRails.remove(added, "t:Magic") shouldBe d
        DiscoverRails.remove(d, "p:top") shouldBe d
    }

    @Test
    fun `toggle liga e desliga e visible esconde Ecchi sem modo privado`() {
        val list = DiscoverRails.add(DiscoverRails.default(), "g:ecchi")
        val off = DiscoverRails.toggle(list, "p:top")
        off.first { it.id == "p:top" }.enabled shouldBe false
        ids(DiscoverRails.visible(off, adult = false)).contains("p:top") shouldBe false
        ids(DiscoverRails.visible(off, adult = false)).contains("g:ecchi") shouldBe false
        ids(DiscoverRails.visible(off, adult = true)).contains("g:ecchi") shouldBe true
    }

    @Test
    fun `params e Ver tudo geram a mesma consulta`() {
        for (id in DiscoverRails.DEFAULT_IDS + listOf("p:popular", "t:Magic", "g:manga")) {
            val all = DiscoverRails.viewAll(id)!!
            val fromGrid = DiscoverLogic.feedParams(all.preset, all.filters)
            if (id == DiscoverRails.FOR_YOU) {
                DiscoverRails.params(id) shouldBe null
            } else {
                DiscoverRails.params(id) shouldBe fromGrid
            }
        }
        DiscoverRails.params("g:romance-qr")!!.country shouldBe "KR"
        DiscoverRails.params("g:romance-qr")!!.genres shouldBe setOf("Romance")
        DiscoverRails.params("g:isekai-viloes")!!.anyTags shouldBe setOf("Isekai", "Villainess")
        DiscoverRails.viewAll("lixo") shouldBe null
    }
}
// KMK <--

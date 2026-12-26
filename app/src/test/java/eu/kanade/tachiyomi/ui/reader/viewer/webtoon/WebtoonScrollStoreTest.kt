package eu.kanade.tachiyomi.ui.reader.viewer.webtoon

import io.kotest.matchers.floats.plusOrMinus
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class WebtoonScrollStoreTest {

    @Test
    fun `parse e serialize preservam posicoes validas e ignoram lixo`() {
        val map = mapOf(
            10L to SavedScrollPosition(
                chapterId = 10L,
                pageIndex = 3,
                offsetFraction = 0.4256f,
                updatedAt = 1000L,
                reportedPage = 6,
            ),
            20L to SavedScrollPosition(
                chapterId = 20L,
                pageIndex = 0,
                offsetFraction = 0.0f,
                updatedAt = 2000L,
            ),
        )
        val raw = WebtoonScrollStore.serialize(map)
        val parsed = WebtoonScrollStore.parse("$raw;invalido;99:x:0.5:10;30:-1:0.2:10;40:1:NaN:10;50:1:0.2:10:abc")
        parsed.size shouldBe 2
        parsed[10L]?.pageIndex shouldBe 3
        parsed[10L]?.offsetFraction shouldBe (0.4256f plusOrMinus 0.0002f)
        parsed[10L]?.updatedAt shouldBe 1000L
        parsed[10L]?.reportedPage shouldBe 6
        parsed[20L]?.pageIndex shouldBe 0
        parsed[20L]?.offsetFraction shouldBe (0.0f plusOrMinus 0.0001f)
        parsed[20L]?.reportedPage shouldBe -1
    }

    @Test
    fun `serialize respeita limite mantendo os mais recentes`() {
        val map = (1L..120L).associateWith { id ->
            SavedScrollPosition(chapterId = id, pageIndex = 1, offsetFraction = 0.25f, updatedAt = id * 10L)
        }
        val parsed = WebtoonScrollStore.parse(WebtoonScrollStore.serialize(map, maxEntries = 100))
        parsed.size shouldBe 100
        parsed.containsKey(1L) shouldBe false
        parsed.containsKey(20L) shouldBe false
        parsed.containsKey(21L) shouldBe true
        parsed.containsKey(120L) shouldBe true
    }

    @Test
    fun `computeOffsetFraction e computeOffsetPx calculam deslocamento exato`() {
        WebtoonScrollStore.computeOffsetFraction(childTop = 0, childHeight = 1000) shouldBe (0f plusOrMinus 0.0001f)
        WebtoonScrollStore.computeOffsetFraction(childTop = 200, childHeight = 1000) shouldBe (0f plusOrMinus 0.0001f)
        WebtoonScrollStore.computeOffsetFraction(childTop = -350, childHeight = 1000) shouldBe (0.35f plusOrMinus 0.0001f)
        WebtoonScrollStore.computeOffsetFraction(childTop = -5000, childHeight = 1000) shouldBe (0.999f plusOrMinus 0.0001f)
        WebtoonScrollStore.computeOffsetFraction(childTop = -100, childHeight = 0) shouldBe (0f plusOrMinus 0.0001f)

        WebtoonScrollStore.computeOffsetPx(childHeight = 1000, offsetFraction = 0.35f) shouldBe -350
        WebtoonScrollStore.computeOffsetPx(childHeight = 1000, offsetFraction = 0f) shouldBe 0
        WebtoonScrollStore.computeOffsetPx(childHeight = 1000, offsetFraction = 1.5f) shouldBe -999
        WebtoonScrollStore.computeOffsetPx(childHeight = 0, offsetFraction = 0.5f) shouldBe 0
    }

    @Test
    fun `isCompatible casa pagina reportada e respeita capitulo lido`() {
        val withReported = SavedScrollPosition(
            chapterId = 1L,
            pageIndex = 2,
            offsetFraction = 0.4f,
            updatedAt = 100L,
            reportedPage = 6,
        )
        WebtoonScrollStore.isCompatible(withReported, requestedPage = 6, pageCount = 10) shouldBe true
        WebtoonScrollStore.isCompatible(withReported, requestedPage = 7, pageCount = 10) shouldBe true
        WebtoonScrollStore.isCompatible(withReported, requestedPage = 5, pageCount = 10) shouldBe true
        WebtoonScrollStore.isCompatible(withReported, requestedPage = 2, pageCount = 10) shouldBe false
        WebtoonScrollStore.isCompatible(withReported, requestedPage = 9, pageCount = 10) shouldBe false

        // Capitulo curto ja concluido: reset para pagina 0 nao deve pular de volta para a pagina 2
        val readShort = SavedScrollPosition(
            chapterId = 2L,
            pageIndex = 2,
            offsetFraction = 0.5f,
            updatedAt = 100L,
            reportedPage = 2,
        )
        WebtoonScrollStore.isCompatible(
            readShort,
            requestedPage = 0,
            pageCount = 3,
            isChapterRead = true,
        ) shouldBe false
        WebtoonScrollStore.isCompatible(
            readShort,
            requestedPage = 2,
            pageCount = 3,
            isChapterRead = true,
        ) shouldBe true

        // Formato legado sem reportedPage
        val legacy = SavedScrollPosition(chapterId = 3L, pageIndex = 5, offsetFraction = 0.4f, updatedAt = 100L)
        WebtoonScrollStore.isCompatible(legacy, requestedPage = 9, pageCount = 12) shouldBe true
        WebtoonScrollStore.isCompatible(legacy, requestedPage = 2, pageCount = 12) shouldBe false
        WebtoonScrollStore.isCompatible(legacy, requestedPage = 5, pageCount = 5) shouldBe false
        WebtoonScrollStore.isCompatible(legacy, requestedPage = 0, pageCount = 0) shouldBe false
    }
}

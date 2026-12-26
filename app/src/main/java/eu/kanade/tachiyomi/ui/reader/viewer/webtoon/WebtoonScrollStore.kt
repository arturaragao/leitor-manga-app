package eu.kanade.tachiyomi.ui.reader.viewer.webtoon

import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class SavedScrollPosition(
    val chapterId: Long,
    val pageIndex: Int,
    val offsetFraction: Float,
    val updatedAt: Long,
    val reportedPage: Int = -1,
)

object WebtoonScrollStore {

    private const val MAX_ENTRIES = 100
    private const val MAX_OFFSET_FRACTION = 0.999f
    private const val MAX_LEGACY_BACK_DRIFT = 8
    private const val MAX_LEGACY_FWD_DRIFT = 1
    private const val MAX_REPORTED_DRIFT = 1

    fun parse(raw: String): Map<Long, SavedScrollPosition> {
        if (raw.isBlank()) return emptyMap()
        val result = LinkedHashMap<Long, SavedScrollPosition>()
        for (entry in raw.split(';')) {
            if (entry.isBlank()) continue
            val parts = entry.split(':')
            if (parts.size != 4 && parts.size != 5) continue
            val chapterId = parts[0].toLongOrNull() ?: continue
            val pageIndex = parts[1].toIntOrNull()?.takeIf { it >= 0 } ?: continue
            val fraction = parts[2].toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, MAX_OFFSET_FRACTION)
                ?: continue
            val updatedAt = parts[3].toLongOrNull()?.takeIf { it >= 0L } ?: continue
            val reportedPage = if (parts.size == 5) {
                parts[4].toIntOrNull()?.takeIf { it >= 0 } ?: continue
            } else {
                -1
            }
            val existing = result[chapterId]
            if (existing == null || updatedAt >= existing.updatedAt) {
                result[chapterId] = SavedScrollPosition(
                    chapterId = chapterId,
                    pageIndex = pageIndex,
                    offsetFraction = fraction,
                    updatedAt = updatedAt,
                    reportedPage = reportedPage,
                )
            }
        }
        return result
    }

    fun serialize(
        map: Map<Long, SavedScrollPosition>,
        maxEntries: Int = MAX_ENTRIES,
    ): String {
        if (map.isEmpty() || maxEntries <= 0) return ""
        return map.values
            .sortedByDescending { it.updatedAt }
            .take(maxEntries)
            .joinToString(";") { pos ->
                val clamped = pos.offsetFraction.takeIf { it.isFinite() }?.coerceIn(0f, MAX_OFFSET_FRACTION) ?: 0f
                val formatted = String.format(Locale.US, "%.4f", clamped)
                if (pos.reportedPage >= 0) {
                    "${pos.chapterId}:${pos.pageIndex}:$formatted:${pos.updatedAt}:${pos.reportedPage}"
                } else {
                    "${pos.chapterId}:${pos.pageIndex}:$formatted:${pos.updatedAt}"
                }
            }
    }

    fun computeOffsetFraction(childTop: Int, childHeight: Int): Float {
        if (childHeight <= 0) return 0f
        return (-childTop.toFloat() / childHeight.toFloat()).coerceIn(0f, MAX_OFFSET_FRACTION)
    }

    fun computeOffsetPx(childHeight: Int, offsetFraction: Float): Int {
        if (childHeight <= 0) return 0
        val clamped = offsetFraction.takeIf { it.isFinite() }?.coerceIn(0f, MAX_OFFSET_FRACTION) ?: 0f
        return -(clamped * childHeight).roundToInt()
    }

    fun isCompatible(
        saved: SavedScrollPosition,
        requestedPage: Int,
        pageCount: Int,
        isChapterRead: Boolean = false,
    ): Boolean {
        if (pageCount <= 0 || saved.pageIndex !in 0 until pageCount) return false
        if (isChapterRead && requestedPage == 0 && saved.pageIndex > 0) return false
        if (saved.reportedPage >= 0) {
            return abs(saved.reportedPage - requestedPage) <= MAX_REPORTED_DRIFT
        }
        return saved.pageIndex in (requestedPage - MAX_LEGACY_BACK_DRIFT)..(requestedPage + MAX_LEGACY_FWD_DRIFT)
    }

    fun save(
        prefs: ReaderPreferences,
        chapterId: Long,
        pageIndex: Int,
        offsetFraction: Float,
        reportedPage: Int = pageIndex,
        now: Long = System.currentTimeMillis(),
    ) {
        if (pageIndex < 0) return
        val current = parse(prefs.webtoonScrollPositions().get()).toMutableMap()
        val clamped = offsetFraction.takeIf { it.isFinite() }?.coerceIn(0f, MAX_OFFSET_FRACTION) ?: 0f
        current[chapterId] = SavedScrollPosition(
            chapterId = chapterId,
            pageIndex = pageIndex,
            offsetFraction = clamped,
            updatedAt = now,
            reportedPage = reportedPage.coerceAtLeast(-1),
        )
        prefs.webtoonScrollPositions().set(serialize(current))
    }

    fun load(
        prefs: ReaderPreferences,
        chapterId: Long,
    ): SavedScrollPosition? {
        return parse(prefs.webtoonScrollPositions().get())[chapterId]
    }
}

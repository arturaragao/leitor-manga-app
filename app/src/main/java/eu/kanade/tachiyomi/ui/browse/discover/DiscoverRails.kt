package eu.kanade.tachiyomi.ui.browse.discover

import androidx.compose.runtime.Immutable

// KMK -->
/** Uma faixa da tela inicial do Descobrir. Ids: "p:<preset>", "g:<id de genero da taxonomia>", "t:<tag de tema>". */
@Immutable
data class RailEntry(val id: String, val enabled: Boolean = true)

/** "Ver tudo": preset + filtros que abrem a grade igual a faixa. */
@Immutable
data class RailViewAll(val preset: DiscoverPreset, val filters: DiscoverFilters)

/** Logica pura das faixas (padrao, normalizacao do que foi salvo, mover, adicionar, remover). */
object DiscoverRails {
    const val TRENDING = "p:trending"
    const val TOP = "p:top"
    const val POPULAR = "p:popular"
    const val NEWEST = "p:newest"
    const val FOR_YOU = "p:foryou"

    private val PRESET_IDS = setOf(TRENDING, TOP, POPULAR, NEWEST, FOR_YOU)

    /** Faixas padrao: vem da taxonomia (worker/src/taxonomia.json). */
    val DEFAULT_IDS: List<String> get() = DiscoverTaxonomy.DEFAULT_RAILS

    /** Ordem das faixas que podem ser adicionadas como preset. */
    val PRESETS: List<String> = listOf(TRENDING, TOP, POPULAR, NEWEST, FOR_YOU)

    fun default(): List<RailEntry> = DEFAULT_IDS.map { RailEntry(it) }

    fun genreId(id: String): String = "g:$id"

    fun themeId(tag: String): String = "t:$tag"

    fun isKnown(id: String): Boolean = when {
        id.startsWith("p:") -> id in PRESET_IDS
        id.startsWith("g:") -> id.removePrefix("g:") in DiscoverTaxonomy.genreById
        id.startsWith("t:") -> DiscoverTaxonomy.THEMES.any { it.tag == id.removePrefix("t:") }
        else -> false
    }

    /** As faixas do padrao so podem ser desligadas, nao removidas. */
    fun isBuiltin(id: String): Boolean = id in DEFAULT_IDS

    /** Texto salvo -> lista valida: ids desconhecidos e repetidos saem; vazio/lixo volta ao padrao. */
    fun parse(raw: String?): List<RailEntry> {
        if (raw.isNullOrBlank()) return default()
        val seen = HashSet<String>()
        val out = ArrayList<RailEntry>()
        raw.split(",").forEach { token ->
            val t = token.trim()
            val id = t.removePrefix("-")
            if (isKnown(id) && seen.add(id)) out += RailEntry(id, enabled = !t.startsWith("-"))
        }
        return out.ifEmpty { default() }
    }

    // Faixas de gênero adulto nunca vão para o disco (só valem na sessão com o cofre aberto)
    fun serialize(list: List<RailEntry>): String =
        list.filterNot { it.id.startsWith("g:") && it.id.removePrefix("g:") in DiscoverTaxonomy.ADULT_GENRE_IDS }
            .joinToString(",") { (if (it.enabled) "" else "-") + it.id }

    fun toggle(list: List<RailEntry>, id: String): List<RailEntry> =
        list.map { if (it.id == id) it.copy(enabled = !it.enabled) else it }

    /** Move a faixa [id] por [delta] posicoes (-1 sobe, +1 desce), sem passar das pontas. */
    fun moveBy(list: List<RailEntry>, id: String, delta: Int): List<RailEntry> {
        val from = list.indexOfFirst { it.id == id }
        if (from < 0) return list
        val to = (from + delta).coerceIn(0, list.lastIndex)
        if (to == from) return list
        return list.toMutableList().also { it.add(to, it.removeAt(from)) }
    }

    fun add(list: List<RailEntry>, id: String): List<RailEntry> =
        if (!isKnown(id) || list.any { it.id == id }) list else list + RailEntry(id)

    fun remove(list: List<RailEntry>, id: String): List<RailEntry> =
        if (isBuiltin(id)) list else list.filterNot { it.id == id }

    /** Faixas ligadas; as de genero privado (Ecchi) so aparecem com o modo privado ativo. */
    fun visible(list: List<RailEntry>, adult: Boolean): List<RailEntry> = list.filter {
        it.enabled && (adult || !(it.id.startsWith("g:") && it.id.removePrefix("g:") in DiscoverTaxonomy.ADULT_GENRE_IDS))
    }

    /** Consulta da faixa; null = "Para você" (consulta propria). */
    fun params(id: String): FeedParams? = when {
        id == TRENDING -> FeedParams(DiscoverSort.TRENDING)
        id == TOP -> FeedParams(DiscoverSort.TOP_RATED)
        id == POPULAR -> FeedParams(DiscoverSort.POPULAR)
        id == NEWEST -> FeedParams(DiscoverSort.NEWEST, status = "RELEASING")
        id.startsWith("g:") -> viewAll(id)?.let { DiscoverLogic.feedParams(it.preset, it.filters) }
        id.startsWith("t:") -> FeedParams(DiscoverSort.POPULAR, tags = setOf(id.removePrefix("t:")))
        else -> null
    }

    /** Grade que "Ver tudo" abre; gera a mesma consulta (e o mesmo cache) da faixa. */
    fun viewAll(id: String): RailViewAll? = when {
        id == TRENDING -> RailViewAll(DiscoverPreset.TRENDING, DiscoverFilters())
        id == TOP -> RailViewAll(DiscoverPreset.TOP, DiscoverFilters())
        id == POPULAR -> RailViewAll(DiscoverPreset.POPULAR, DiscoverFilters())
        id == FOR_YOU -> RailViewAll(DiscoverPreset.FOR_YOU, DiscoverFilters())
        id == NEWEST -> RailViewAll(
            DiscoverPreset.POPULAR,
            DiscoverFilters(sort = DiscoverSort.NEWEST, status = "RELEASING"),
        )
        id.startsWith("g:") && isKnown(id) ->
            RailViewAll(DiscoverPreset.POPULAR, DiscoverFilters(genreIds = setOf(id.removePrefix("g:"))))
        id.startsWith("t:") && isKnown(id) ->
            RailViewAll(DiscoverPreset.POPULAR, DiscoverFilters(tags = setOf(id.removePrefix("t:"))))
        else -> null
    }
}
// KMK <--

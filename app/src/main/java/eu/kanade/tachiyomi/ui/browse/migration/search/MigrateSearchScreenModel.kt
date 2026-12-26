package eu.kanade.tachiyomi.ui.browse.migration.search

import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.library.FonteReserva
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SearchItemResult
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SearchScreenModel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

class MigrateSearchScreenModel(
    val mangaId: Long,
    // KMK -->
    private val paraReserva: Boolean = false,
    // KMK <--
    getManga: GetManga = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val sourcePreferences: SourcePreferences = Injekt.get(),
) : SearchScreenModel() {

    private val migrationSources by lazy { sourcePreferences.migrationSources().get() }

    override val sortComparator = { map: Map<Source, SearchItemResult> ->
        compareBy<Source>(
            { (map[it] as? SearchItemResult.Success)?.isEmpty ?: true },
            { migrationSources.indexOf(it.id) },
        )
    }

    init {
        screenModelScope.launch {
            val manga = getManga.await(mangaId)!!
            mutableState.update {
                it.copy(
                    from = manga,
                    searchQuery = manga.title,
                )
            }
            search()
        }

        // KMK -->
        shouldPinnedSourcesHidden()
        // KMK <--
    }

    override fun getEnabledSources(): List<Source> {
        // KMK --> escolher reserva sem fontes de migração configuradas: usa as fontes da Busca Global
        if (paraReserva && migrationSources.isEmpty()) return super.getEnabledSources()
        // KMK <--
        return migrationSources.mapNotNull { sourceManager.get(it) }
    }

    // KMK -->
    /** Grava [alvo] como fonte reserva da obra de origem; false se for a própria obra. */
    fun definirReserva(alvo: Manga): Boolean {
        val origem = state.value.from ?: return false
        if (alvo.id == origem.id || (alvo.source == origem.source && alvo.url == origem.url)) return false
        FonteReserva.definir(
            origem.source,
            origem.url,
            FonteReserva.Reserva(alvo.source, alvo.url, alvo.ogTitle),
        )
        return true
    }
    // KMK <--
}

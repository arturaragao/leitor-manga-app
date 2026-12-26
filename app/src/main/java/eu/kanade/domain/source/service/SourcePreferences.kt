package eu.kanade.domain.source.service

import eu.kanade.domain.source.interactor.SetMigrateSorting
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.SourceFilter
import eu.kanade.tachiyomi.util.system.LocaleHelper
import kotlinx.coroutines.flow.map
import mihon.domain.migration.models.MigrationFlag
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getEnum
import tachiyomi.core.common.preference.getLongArray
import tachiyomi.domain.library.model.LibraryDisplayMode

class SourcePreferences(
    private val preferenceStore: PreferenceStore,
) {

    fun sourceDisplayMode() = preferenceStore.getObjectFromString(
        "pref_display_mode_catalogue",
        LibraryDisplayMode.default,
        LibraryDisplayMode.Serializer::serialize,
        LibraryDisplayMode.Serializer::deserialize,
    )

    fun enabledLanguages() = preferenceStore.getStringSet("source_languages", LocaleHelper.getDefaultEnabledLanguages())

    fun disabledSources() = preferenceStore.getStringSet("hidden_catalogues", emptySet())

    fun incognitoExtensions() = preferenceStore.getStringSet("incognito_extensions", emptySet())

    fun pinnedSources() = preferenceStore.getStringSet(
        // KMK -->
        PINNED_SOURCES_PREF_KEY,
        // KMK <--
        emptySet(),
    )

    fun lastUsedSource() = preferenceStore.getLong(
        Preference.appStateKey("last_catalogue_source"),
        -1,
    )

    fun showNsfwSource() = preferenceStore.getBoolean("show_nsfw_source", true)

    fun migrationSortingMode() = preferenceStore.getEnum("pref_migration_sorting", SetMigrateSorting.Mode.ALPHABETICAL)

    fun migrationSortingDirection() = preferenceStore.getEnum(
        "pref_migration_direction",
        SetMigrateSorting.Direction.ASCENDING,
    )

    fun hideInLibraryItems() = preferenceStore.getBoolean("browse_hide_in_library_items", false)

    // KMK -->
    fun hideInLibraryFeedItems() = preferenceStore.getBoolean("feed_hide_in_library_items", false)
    // KMK <--

    @Deprecated("Use ExtensionRepoRepository instead", replaceWith = ReplaceWith("ExtensionRepoRepository.getAll()"))
    fun extensionRepos() = preferenceStore.getStringSet("extension_repos", emptySet())

    fun extensionUpdatesCount() = preferenceStore.getInt("ext_updates_count", 0)

    // KMK: atualizar extensões sozinho (Shizuku/privado instalam; instaladores padrão só avisam)
    fun autoUpdateExtensions() = preferenceStore.getBoolean("auto_update_extensions", true)

    // Artur: repo keiyoushi pré-configurado uma única vez (não recoloca se for removido depois)
    fun keiyoushiSeeded() = preferenceStore.getBoolean(Preference.appStateKey("artur_keiyoushi_seeded"), false)

    // Artur: loja keiyoushi com URL antiga (404) trocada pela atual, uma única vez
    fun keiyoushiUrlMigrada() = preferenceStore.getBoolean(Preference.appStateKey("artur_keiyoushi_url_v2"), false)

    // Artur: extensões recomendadas instaladas sozinhas uma vez (ExtensoesRecomendadas)
    fun extensoesRecomendadasFeito() =
        preferenceStore.getBoolean(Preference.appStateKey("artur_ext_recomendadas_v1"), false)

    // Artur: extensões desativadas (Yomu Comics, Kagane) desinstaladas uma vez
    fun extensoesDesativadasRemovidas() =
        preferenceStore.getBoolean(Preference.appStateKey("artur_ext_desativadas_v1"), false)

    // Artur: nomes das extensões cuja atualização automática falhou e já foram avisadas (não repete o aviso)
    fun falhasAtualizacaoAvisadas() =
        preferenceStore.getStringSet(Preference.appStateKey("artur_ext_falhas_avisadas"), emptySet())

    fun trustedExtensions() = preferenceStore.getStringSet(
        Preference.appStateKey("trusted_extensions"),
        emptySet(),
    )

    // KMK -->
    /** Consecutive failed library updates per entry, as "mangaId:count" (kept out of the DB schema). */
    private fun libraryUpdateFailures() = preferenceStore.getStringSet(
        Preference.appStateKey("library_update_failures"),
        emptySet(),
    )

    @Synchronized
    fun getLibraryUpdateFailureCounts(): Map<Long, Int> {
        return libraryUpdateFailures().get().mapNotNull {
            val (id, count) = it.split(":").takeIf { parts -> parts.size == 2 } ?: return@mapNotNull null
            (id.toLongOrNull() ?: return@mapNotNull null) to (count.toIntOrNull() ?: return@mapNotNull null)
        }.toMap()
    }

    fun libraryUpdateFailureCountFlow() = libraryUpdateFailures().changes().map { it.size }

    @Synchronized
    private fun setLibraryUpdateFailureCounts(counts: Map<Long, Int>) {
        libraryUpdateFailures().set(counts.map { "${it.key}:${it.value}" }.toSet())
    }

    @Synchronized
    fun incrementLibraryUpdateFailure(mangaId: Long) {
        val counts = getLibraryUpdateFailureCounts()
        setLibraryUpdateFailureCounts(counts + (mangaId to (counts[mangaId] ?: 0) + 1))
    }

    @Synchronized
    fun clearLibraryUpdateFailure(mangaId: Long) {
        val counts = getLibraryUpdateFailureCounts()
        if (mangaId in counts) setLibraryUpdateFailureCounts(counts - mangaId)
    }

    @Synchronized
    fun retainLibraryUpdateFailures(mangaIds: Set<Long>) {
        val counts = getLibraryUpdateFailureCounts()
        val kept = counts.filterKeys { it in mangaIds }
        if (kept.size != counts.size) setLibraryUpdateFailureCounts(kept)
    }

    /** Fonte reserva por obra: JSON {"sourceId|url": {sourceId, url, titulo}} (ver FonteReserva). */
    fun fonteReserva() = preferenceStore.getString("artur_fonte_reserva", "")
    // KMK <--

    fun globalSearchFilterState() = preferenceStore.getBoolean(
        Preference.appStateKey("has_filters_toggle_state"),
        false,
    )

    fun migrationSources() = preferenceStore.getLongArray("migration_sources", emptyList())

    fun migrationFlags() = preferenceStore.getObjectFromInt(
        key = "migration_flags",
        defaultValue = MigrationFlag.entries.toSet(),
        serializer = { MigrationFlag.toBit(it) },
        deserializer = { value: Int -> MigrationFlag.fromBit(value) },
    )

    fun migrationDeepSearchMode() = preferenceStore.getBoolean("migration_deep_search", false)

    // KMK -->
    fun migrationPrioritizeByChapters() = preferenceStore.getBoolean("migration_prioritize_by_chapters", true)
    // KMK <--

    fun migrationHideUnmatched() = preferenceStore.getBoolean("migration_hide_unmatched", false)

    fun migrationHideWithoutUpdates() = preferenceStore.getBoolean("migration_hide_without_updates", false)

    // KMK -->
    fun migrationSmartSearchSingleEntry() = preferenceStore.getBoolean("migration_smart_search_single_entry", false)

    fun globalSearchPinnedState() = preferenceStore.getEnum(
        Preference.appStateKey("global_search_pinned_toggle_state"),
        SourceFilter.PinnedOnly,
    )

    fun disabledRepos() = preferenceStore.getStringSet("disabled_repos", emptySet())
    // KMK <--

    // SY -->
    fun enableSourceBlacklist() = preferenceStore.getBoolean("eh_enable_source_blacklist", true)

    fun sourcesTabCategories() = preferenceStore.getStringSet("sources_tab_categories", mutableSetOf())

    fun sourcesTabCategoriesFilter() = preferenceStore.getBoolean("sources_tab_categories_filter", false)

    fun sourcesTabSourcesInCategories() = preferenceStore.getStringSet("sources_tab_source_categories", mutableSetOf())

    fun dataSaver() = preferenceStore.getEnum("data_saver", DataSaver.NONE)

    fun dataSaverIgnoreJpeg() = preferenceStore.getBoolean("ignore_jpeg", false)

    fun dataSaverIgnoreGif() = preferenceStore.getBoolean("ignore_gif", true)

    fun dataSaverImageQuality() = preferenceStore.getInt("data_saver_image_quality", 80)

    fun dataSaverImageFormatJpeg() = preferenceStore.getBoolean("data_saver_image_format_jpeg", false)

    fun dataSaverServer() = preferenceStore.getString("data_saver_server", "")

    fun dataSaverColorBW() = preferenceStore.getBoolean("data_saver_color_bw", false)

    fun dataSaverExcludedSources() = preferenceStore.getStringSet("data_saver_excluded", emptySet())

    fun dataSaverDownloader() = preferenceStore.getBoolean("data_saver_downloader", true)

    enum class DataSaver {
        NONE,
        BANDWIDTH_HERO,
        WSRV_NL,
    }

    fun allowLocalSourceHiddenFolders() = preferenceStore.getBoolean("allow_local_source_hidden_folders", false)

    fun preferredMangaDexId() = preferenceStore.getString("preferred_mangaDex_id", "0")

    fun mangadexSyncToLibraryIndexes() = preferenceStore.getStringSet(
        "pref_mangadex_sync_to_library_indexes",
        emptySet(),
    )

    fun recommendationSearchFlags() = preferenceStore.getInt("rec_search_flags", Int.MAX_VALUE)
    // SY <--

    // KMK -->
    fun relatedMangas() = preferenceStore.getBoolean("related_mangas", true)

    companion object {
        const val PINNED_SOURCES_PREF_KEY = "pinned_catalogues"

        /** Consecutive failed updates after which the entry's source is considered broken. */
        const val BROKEN_SOURCE_FAILURES = 3
    }
    // KMK <--
}

package eu.kanade.tachiyomi.ui.browse.discover

import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import logcat.LogPriority
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetLibraryManga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.coroutines.cancellation.CancellationException

// KMK -->
class DiscoverScreenModel(
    private val repository: DiscoverRepository = DiscoverRepository(),
    private val getLibraryManga: GetLibraryManga = Injekt.get(),
    private val securityPreferences: SecurityPreferences = Injekt.get(),
    private val uiPreferences: UiPreferences = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
) : StateScreenModel<DiscoverScreenModel.State>(
    State(
        blockedGenres = uiPreferences.discoverBlockedGenres().get(),
        blockedTags = uiPreferences.discoverBlockedTags().get(),
        favGenres = DiscoverMarks.validGenreFavorites(uiPreferences.discoverFavGenres().get()),
        favTags = uiPreferences.discoverFavTags().get(),
        rails = DiscoverRails.parse(uiPreferences.discoverRails().get()),
    ),
) {

    private var loadJob: Job? = null
    private var moreJob: Job? = null
    private var debounceJob: Job? = null
    private var railsJob: Job? = null

    /** No máximo 2 consultas de faixa ao AniList ao mesmo tempo. */
    private val railSemaphore = Semaphore(RAIL_CONCURRENCY)

    /** Geração do feed: carregamentos/paginações antigos (de outro preset/escopo) não podem mais gravar. */
    @Volatile
    private var reloadGen = 0

    private fun invalidateLoads() {
        reloadGen++
        debounceJob?.cancel()
        loadJob?.cancel()
        moreJob?.cancel()
        railsJob?.cancel()
    }

    init {
        screenModelScope.launchIO { DiscoverTaxonomy.refresh() } // taxonomia nova do Worker vale na proxima abertura
        SecretVaultManager.isUnlocked
            .onEach { unlocked ->
                val changed = state.value.isVaultUnlocked != unlocked
                if (changed) {
                    invalidateLoads()
                    repository.clearAdultCaches()
                }
                mutableState.update {
                    val next = it.copy(
                        isVaultUnlocked = unlocked,
                        adultModeEnabled = if (unlocked) it.adultModeEnabled else false,
                        filters = if (unlocked) it.filters else it.filters.withoutAdult(),
                        // a lista de obras para "Similares" muda com o cofre: não deixar título secreto para trás
                        similarSeed = if (changed) null else it.similarSeed,
                    )
                    if (changed) {
                        // nada do escopo anterior (cofre aberto/fechado) pode ficar na tela
                        next.copy(
                            isLoading = true,
                            isRefreshing = false,
                            isLoadingMore = false,
                            error = null,
                            loadMoreError = null,
                            partial = false,
                            feedPage = 1,
                            hasMoreFeed = true,
                            feed = persistentListOf(),
                            libraryChoices = persistentListOf(),
                            libraryTitleToId = emptyMap(),
                            taste = null,
                            railStates = emptyMap(),
                        )
                    } else {
                        next
                    }
                }
                reload(force = false, keepFeed = false)
            }
            .launchIn(screenModelScope)

        uiPreferences.discoverBlockedGenres().changes()
            .onEach { blocked ->
                mutableState.update {
                    it.copy(
                        blockedGenres = blocked,
                        filters = it.filters.copy(
                            genres = it.filters.genres - blocked,
                            genreIds = it.filters.genreIds.filterNot { id ->
                                DiscoverTaxonomy.genreById[id]?.genres.orEmpty().any { g -> g in blocked }
                            }.toSet(),
                        ),
                    )
                }
            }
            .launchIn(screenModelScope)

        uiPreferences.discoverBlockedTags().changes()
            .onEach { blocked ->
                mutableState.update {
                    it.copy(
                        blockedTags = blocked,
                        filters = it.filters.copy(tags = it.filters.tags - blocked),
                    )
                }
            }
            .launchIn(screenModelScope)
    }

    fun refresh() {
        reload(force = true, keepFeed = true)
    }

    fun retry() {
        reload(force = false, keepFeed = false)
    }

    fun selectPreset(preset: DiscoverPreset) {
        if (state.value.preset == preset && !state.value.home) return
        mutableState.update { it.copy(preset = preset, home = false) }
        reload(force = false, keepFeed = false)
    }

    /** Volta à tela inicial em faixas. */
    fun showHome() {
        if (state.value.home) return
        // refaz as faixas (bloqueios/escopo podem ter mudado); o cache em disco de 6 h evita rede
        mutableState.update { it.copy(home = true, railStates = emptyMap()) }
        reload(force = false, keepFeed = false)
    }

    /** "Ver tudo" de uma faixa: abre a grade já filtrada pelo preset/gênero/tema dela. */
    fun openRail(id: String) {
        val all = DiscoverRails.viewAll(id) ?: return
        mutableState.update {
            it.copy(
                home = false,
                preset = all.preset,
                filters = all.filters.copy(
                    genres = all.filters.genres - it.blockedGenres,
                    tags = all.filters.tags - it.blockedTags,
                ),
            )
        }
        reload(force = false, keepFeed = false)
    }

    fun retryRail(id: String) {
        mutableState.update { it.copy(railStates = it.railStates - id) }
        loadRails(reloadGen, force = false)
    }

    /** Folha "Personalizar faixas": aplica a mudança, grava na preferência e busca só o que faltar. */
    fun updateRails(transform: (List<RailEntry>) -> List<RailEntry>) {
        val next = transform(state.value.rails)
        if (next == state.value.rails) return
        uiPreferences.discoverRails().set(DiscoverRails.serialize(next))
        mutableState.update { it.copy(rails = next) }
        if (state.value.home && !state.value.isSearching) loadRails(reloadGen, force = false)
    }

    /** Busca por título no catálogo (AniList); null/vazio volta ao que estava na tela. */
    fun search(query: String?) {
        val wasSearching = state.value.isSearching
        mutableState.update { it.copy(searchQuery = query) }
        if (state.value.isSearching) {
            debounceJob?.cancel()
            debounceJob = screenModelScope.launch {
                delay(SEARCH_DEBOUNCE_MS)
                reload(force = false, keepFeed = false)
            }
        } else if (wasSearching) {
            reload(force = false, keepFeed = false)
        }
    }

    /** Escolhe a obra-base de "Similares" (da biblioteca ou digitada). */
    fun selectSimilarSeed(title: String) {
        val clean = title.trim()
        if (clean.isBlank()) return
        mutableState.update { it.copy(preset = DiscoverPreset.SIMILAR, similarSeed = clean, home = false) }
        reload(force = false, keepFeed = false)
    }

    fun toggleAdultMode() {
        val current = state.value
        if (!current.isVaultUnlocked) return
        val next = !current.adultModeEnabled
        if (!next) repository.clearAdultCaches()
        mutableState.update {
            it.copy(
                adultModeEnabled = next,
                filters = if (!next) it.filters.withoutAdult() else it.filters,
                railStates = emptyMap(), // nada de outro escopo (privado ou não) fica nas faixas
            )
        }
        reload(force = false, keepFeed = false)
    }

    fun selectSort(sort: DiscoverSort?) {
        if (state.value.filters.sort == sort) return
        mutableState.update { it.copy(filters = it.filters.copy(sort = sort), home = false) }
        reload(force = false, keepFeed = false)
    }

    fun selectCountry(country: String?) {
        if (state.value.filters.country == country) return
        mutableState.update { it.copy(filters = it.filters.copy(country = country), home = false) }
        reload(force = false, keepFeed = false)
    }

    // Artur: status AniList (null = todos, "RELEASING", "FINISHED")
    fun selectStatus(status: String?) {
        if (state.value.filters.status == status) return
        mutableState.update { it.copy(filters = it.filters.copy(status = status), home = false) }
        reload(force = false, keepFeed = false)
    }

    /** "Limpar": zera ordem/formato/status/gêneros/temas e exclusões temporárias; mantém os bloqueios definitivos. */
    fun clearFilters() {
        mutableState.update {
            it.copy(
                filters = DiscoverFilters(),
                tempExcludedGenres = emptySet(),
                tempExcludedTags = emptySet(),
            )
        }
        reload(force = false, keepFeed = false)
    }

    fun toggleGenre(genre: String) {
        if (genre in state.value.tempExcludedGenres) {
            mutableState.update { it.copy(tempExcludedGenres = it.tempExcludedGenres - genre) }
            reloadDebounced()
            return
        }
        mutableState.update {
            val next = if (genre in it.filters.genres) it.filters.genres - genre else it.filters.genres + genre
            it.copy(filters = it.filters.copy(genres = next))
        }
        reloadDebounced()
    }

    /** Liga/desliga um gênero da taxonomia (simples, composto ou por país). */
    fun toggleGenreId(id: String) {
        val def = DiscoverTaxonomy.genreById[id] ?: return
        if (id in DiscoverTaxonomy.ADULT_GENRE_IDS && !state.value.effectiveAdult) return
        val single = def.genres.singleOrNull()
        if (single != null && def.tags.isEmpty() && single in state.value.tempExcludedGenres) {
            mutableState.update { it.copy(tempExcludedGenres = it.tempExcludedGenres - single) }
            reloadDebounced()
            return
        }
        mutableState.update {
            val next = if (id in it.filters.genreIds) it.filters.genreIds - id else it.filters.genreIds + id
            it.copy(filters = it.filters.copy(genreIds = next))
        }
        reloadDebounced()
    }

    fun toggleTag(tag: String) {
        if (tag in state.value.tempExcludedTags) {
            mutableState.update { it.copy(tempExcludedTags = it.tempExcludedTags - tag) }
            reloadDebounced()
            return
        }
        mutableState.update {
            val next = if (tag in it.filters.tags) it.filters.tags - tag else it.filters.tags + tag
            it.copy(filters = it.filters.copy(tags = next))
        }
        reloadDebounced()
    }

    fun toggleTempExcludeGenre(genre: String) {
        mutableState.update { current ->
            val next = if (genre in current.tempExcludedGenres) {
                current.tempExcludedGenres - genre
            } else {
                current.tempExcludedGenres + genre
            }
            current.copy(
                tempExcludedGenres = next,
                filters = current.filters.copy(genres = current.filters.genres - next),
            )
        }
        reloadDebounced()
    }

    fun toggleTempExcludeTag(tag: String) {
        mutableState.update { current ->
            val next = if (tag in current.tempExcludedTags) {
                current.tempExcludedTags - tag
            } else {
                current.tempExcludedTags + tag
            }
            current.copy(
                tempExcludedTags = next,
                filters = current.filters.copy(tags = current.filters.tags - next),
            )
        }
        reloadDebounced()
    }

    fun clearTempExclusions() {
        mutableState.update {
            it.copy(
                tempExcludedGenres = emptySet(),
                tempExcludedTags = emptySet(),
            )
        }
        reloadDebounced()
    }

    /** Bloqueia/desbloqueia (nome do gênero no AniList ou tag); ao bloquear, sai dos favoritos. */
    fun setFilterBlocked(apiName: String, isTag: Boolean, blocked: Boolean) {
        if (isTag) {
            val (updated, favs) = DiscoverMarks.setBlocked(
                uiPreferences.discoverBlockedTags().get(),
                uiPreferences.discoverFavTags().get(),
                apiName,
                apiName,
                blocked,
            )
            uiPreferences.discoverBlockedTags().set(updated)
            uiPreferences.discoverFavTags().set(favs)
            mutableState.update {
                it.copy(
                    blockedTags = updated,
                    favTags = favs,
                    filters = if (blocked) it.filters.copy(tags = it.filters.tags - apiName) else it.filters,
                )
            }
        } else {
            if (DiscoverTaxonomy.GENRES.any { it.id in DiscoverTaxonomy.ADULT_GENRE_IDS && apiName in it.genres }) return
            val (updated, favs) = DiscoverMarks.setBlocked(
                uiPreferences.discoverBlockedGenres().get(),
                uiPreferences.discoverFavGenres().get(),
                apiName,
                DiscoverMarks.genreIdOfBlockKey(apiName) ?: apiName,
                blocked,
            )
            uiPreferences.discoverBlockedGenres().set(updated)
            uiPreferences.discoverFavGenres().set(favs)
            mutableState.update {
                it.copy(
                    blockedGenres = updated,
                    favGenres = favs,
                    filters = if (blocked) it.filters.copy(genres = it.filters.genres - apiName) else it.filters,
                )
            }
        }
        reloadDebounced()
    }

    /** Favorita/desfavorita (id da taxonomia para gênero, tag para tema); ao favoritar, sai dos bloqueados. */
    fun setFilterFavorite(key: String, isTag: Boolean, favorite: Boolean) {
        if (isTag) {
            val (blocked, favs) = DiscoverMarks.setFavorite(
                uiPreferences.discoverBlockedTags().get(),
                uiPreferences.discoverFavTags().get(),
                key,
                key,
                favorite,
            )
            uiPreferences.discoverBlockedTags().set(blocked)
            uiPreferences.discoverFavTags().set(favs)
            mutableState.update { it.copy(blockedTags = blocked, favTags = favs) }
        } else {
            if (!DiscoverMarks.isMarkable(key)) return
            val blockKey = DiscoverTaxonomy.genreById[key]?.let(DiscoverMarks::blockKey)
            val (blocked, favs) = DiscoverMarks.setFavorite(
                uiPreferences.discoverBlockedGenres().get(),
                uiPreferences.discoverFavGenres().get(),
                blockKey,
                key,
                favorite,
            )
            uiPreferences.discoverBlockedGenres().set(blocked)
            uiPreferences.discoverFavGenres().set(favs)
            mutableState.update { it.copy(blockedGenres = blocked, favGenres = favs) }
        }
    }

    /** Gênero/tema mudam em rajada (toques seguidos): espera 600 ms, como o web. */
    private fun reloadDebounced() {
        mutableState.update { it.copy(home = false) }
        debounceJob?.cancel()
        debounceJob = screenModelScope.launch {
            delay(DEBOUNCE_MS)
            reload(force = false, keepFeed = false)
        }
    }

    /**
     * Recarrega a página 1. Com cache (mesmo velho) abre na hora e atualiza por trás;
     * [keepFeed] mantém a lista atual enquanto atualiza (puxar/atualizar).
     */
    private fun reload(force: Boolean, keepFeed: Boolean) {
        invalidateLoads()
        val gen = reloadGen
        if (!keepFeed) {
            // síncrono: a lista antiga (outro preset/escopo) some antes de qualquer coisa assíncrona
            mutableState.update {
                it.copy(
                    isLoading = true,
                    isRefreshing = false,
                    isLoadingMore = false,
                    error = null,
                    loadMoreError = null,
                    partial = false,
                    feedPage = 1,
                    hasMoreFeed = true,
                    feed = persistentListOf(),
                )
            }
        }
        loadJob = screenModelScope.launchIO {
            try {
                refreshLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e)
                mutableState.update {
                    it.copy(
                        libraryTitleToId = emptyMap(),
                        libraryChoices = persistentListOf(),
                        taste = null,
                    )
                }
            }
            if (gen != reloadGen) return@launchIO
            val prepared = state.value
            if (prepared.preset == DiscoverPreset.SIMILAR && prepared.similarSeed == null) {
                mutableState.update { it.copy(similarSeed = it.libraryChoices.firstOrNull()) }
            }
            val snap = state.value
            if (snap.home && !snap.isSearching) {
                // tela inicial em faixas: não carrega a grade; cada faixa usa o cache em disco de 6 h
                updateGen(gen) { it.copy(isLoading = false, isRefreshing = false, error = null) }
                loadRails(gen, force)
                return@launchIO
            }
            val cached = if (force || snap.isSearching || snap.preset == DiscoverPreset.FOR_YOU || snap.preset == DiscoverPreset.SIMILAR) {
                null
            } else {
                repository.cachedFeedPage(
                    params = DiscoverLogic.feedParams(snap.preset, snap.filters),
                    excludedGenres = snap.allExcludedGenres,
                    excludedTags = snap.allExcludedTags,
                    isAdult = snap.effectiveAdult,
                    page = 1,
                )
            }
            when {
                cached != null -> updateGen(gen) {
                    it.copy(
                        isLoading = false,
                        isRefreshing = !cached.fresh,
                        isLoadingMore = false,
                        error = null,
                        loadMoreError = null,
                        feedPage = 1,
                        hasMoreFeed = cached.page.hasNextPage,
                        feed = cached.page.items.toImmutableList(),
                    )
                }
                keepFeed -> updateGen(gen) {
                    it.copy(
                        isLoading = it.feed.isEmpty(),
                        isRefreshing = it.feed.isNotEmpty(),
                        isLoadingMore = false,
                        error = null,
                        loadMoreError = null,
                    )
                }
                else -> Unit // já limpo de forma síncrona acima
            }
            if (cached != null && cached.fresh) return@launchIO
            try {
                val result = fetchPage(snap, page = 1, force = force)
                updateGen(gen) {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        error = null,
                        partial = result.partial,
                        feedPage = 1,
                        hasMoreFeed = result.hasNextPage,
                        feed = result.items.toImmutableList(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e)
                updateGen(gen) {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        // com cache na tela, a falha de atualização em segundo plano fica silenciosa
                        error = if (cached != null) null else DiscoverLogic.toError(e),
                    )
                }
            }
        }
    }

    private fun updateGen(gen: Int, transform: (State) -> State) {
        mutableState.update { if (gen != reloadGen) it else transform(it) }
    }

    /** Busca as faixas visíveis que ainda faltam (ou falharam); no máximo [RAIL_CONCURRENCY] ao mesmo tempo. */
    private fun loadRails(gen: Int, force: Boolean) {
        railsJob?.cancel()
        val snap = state.value
        val todo = DiscoverRails.visible(snap.rails, snap.effectiveAdult).map { it.id }.filter { id ->
            val st = snap.railStates[id]
            force || st == null || st.loading || st.error != null
        }
        if (todo.isEmpty()) return
        updateGen(gen) { cur ->
            cur.copy(
                railStates = cur.railStates + todo.associateWith {
                    RailState(items = if (force) cur.railStates[it]?.items.orEmpty() else emptyList(), loading = true)
                },
            )
        }
        railsJob = screenModelScope.launchIO {
            coroutineScope {
                todo.forEach { id ->
                    launch {
                        val result = try {
                            railSemaphore.withPermit { RailState(fetchRail(snap, id, force).items, loading = false) }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            logcat(LogPriority.WARN, e)
                            RailState(items = emptyList(), loading = false, error = DiscoverLogic.toError(e))
                        }
                        updateGen(gen) { it.copy(railStates = it.railStates + (id to result)) }
                    }
                }
            }
        }
    }

    private suspend fun fetchRail(s: State, id: String, force: Boolean): DiscoverFeedPage {
        val params = DiscoverRails.params(id)
            ?: return fetchPage(s.copy(preset = DiscoverPreset.FOR_YOU, searchQuery = null), page = 1, force = force)
        return repository.feedPage(
            params = params,
            excludedGenres = s.allExcludedGenres,
            excludedTags = s.allExcludedTags,
            isAdult = s.effectiveAdult,
            page = 1,
            forceRefresh = force,
        )
    }

    private suspend fun fetchPage(s: State, page: Int, force: Boolean): DiscoverFeedPage {
        val adult = s.effectiveAdult
        val exGenres = s.allExcludedGenres
        val exTags = s.allExcludedTags
        if (s.isSearching) {
            // catálogo público (isAdult false), respeitando os bloqueios; sem cache
            return repository.searchTitle(s.searchQuery.orEmpty().trim(), exGenres, exTags, page)
        }
        return when (s.preset) {
            DiscoverPreset.FOR_YOU -> {
                val taste = s.taste
                if (taste == null || page > 1) {
                    DiscoverFeedPage(emptyList(), hasNextPage = false)
                } else {
                    repository.fetchForYou(
                        profile = taste,
                        libraryTitles = s.libraryTitleToId.keys,
                        excludedGenres = exGenres,
                        excludedTags = exTags,
                        isAdult = adult,
                        unlocked = s.isVaultUnlocked,
                        forceRefresh = force,
                    )
                }
            }
            DiscoverPreset.SIMILAR -> {
                val seed = s.similarSeed
                if (seed.isNullOrBlank() || page > 1) {
                    DiscoverFeedPage(emptyList(), hasNextPage = false)
                } else {
                    DiscoverFeedPage(
                        items = repository.fetchSimilarTo(
                            title = seed,
                            libraryTitles = s.libraryTitleToId.keys,
                            excludedGenres = exGenres,
                            excludedTags = exTags,
                            isAdult = adult,
                            forceRefresh = force,
                        ),
                        hasNextPage = false,
                    )
                }
            }
            else -> repository.feedPage(
                params = DiscoverLogic.feedParams(s.preset, s.filters),
                excludedGenres = exGenres,
                excludedTags = exTags,
                isAdult = adult,
                page = page,
                forceRefresh = force,
            )
        }
    }

    fun loadMoreFeed() {
        val current = state.value
        if (current.isLoading || current.isRefreshing || current.isLoadingMore || !current.hasMoreFeed || current.loadMoreError != null) return
        mutableState.update { it.copy(isLoadingMore = true) }
        val gen = reloadGen
        moreJob = screenModelScope.launchIO {
            try {
                val existing = current.feed.asSequence().map { it.id }.toHashSet()
                var page = current.feedPage
                var hasNext = true
                var novos = emptyList<DiscoverMedia>()
                var tries = 0
                var partial = false
                // páginas inteiras filtradas (já na biblioteca/bloqueadas) não podem travar o scroll
                while (hasNext && novos.isEmpty() && tries < MAX_EMPTY_PAGES) {
                    page++
                    tries++
                    val result = fetchPage(current, page, force = false)
                    hasNext = result.hasNextPage
                    partial = partial || result.partial
                    novos = result.items.filterNot { it.id in existing }
                }
                // resultado de outro preset/escopo (geração antiga) é descartado
                updateGen(gen) { st ->
                    st.copy(
                        isLoadingMore = false,
                        partial = st.partial || partial,
                        feedPage = page,
                        hasMoreFeed = hasNext && novos.isNotEmpty(),
                        feed = (st.feed + novos).toImmutableList(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.WARN, e)
                updateGen(gen) { it.copy(isLoadingMore = false, loadMoreError = DiscoverLogic.toError(e)) }
            }
        }
    }

    fun retryLoadMore() {
        mutableState.update { it.copy(loadMoreError = null) }
        loadMoreFeed()
    }

    /** Biblioteca do escopo atual (cofre aberto = só secretas; fechado = só normais): índice por título, escolhas de Similares e gêneros do "Para você". */
    private suspend fun refreshLibrary() {
        val unlocked = SecretVaultManager.isUnlocked.value
        val secretCategoryIds = securityPreferences.secretCategories().get()
            .mapNotNull { it.toLongOrNull() }
            .toSet()
        val secretSourceIds = SecretVaultManager.getSecretSourceIds(
            securityPreferences.secretExtensions().get(),
            extensionManager,
        )
        val scopedLibrary = getLibraryManga.await().filter { lib ->
            val isSecret = SecretVaultManager.isProtected(
                sourceId = lib.manga.source,
                categoryIds = lib.categories,
                secretCategoryIds = secretCategoryIds,
                secretSourceIds = secretSourceIds,
            )
            if (unlocked) isSecret else !isSecret
        }

        val titleToId = LinkedHashMap<String, Long>()
        scopedLibrary.forEach { lib ->
            val key = DiscoverLogic.normalizeTitle(lib.manga.title)
            if (key.isNotEmpty() && key !in titleToId) titleToId[key] = lib.manga.id
        }
        val choices = scopedLibrary
            .sortedByDescending { maxOf(it.lastRead, it.manga.dateAdded) }
            .map { it.manga.title }
            .distinct()
            .take(MAX_SEED_CHOICES)
        val current = state.value
        // Perfil só com o escopo atual (já filtrado pelo cofre): obras/categorias privadas nunca entram com o cofre trancado
        val taste = DiscoverLogic.buildTaste(
            library = scopedLibrary.map { lib ->
                LibraryTaste(
                    title = lib.manga.title,
                    names = lib.manga.genre.orEmpty(),
                    readCount = lib.readCount,
                    lastRead = lib.lastRead,
                    inCategory = lib.categories.isNotEmpty(),
                )
            },
            nowMs = System.currentTimeMillis(),
            allowAdult = unlocked && current.adultModeEnabled,
        )
        mutableState.update {
            it.copy(
                libraryTitleToId = titleToId,
                libraryChoices = choices.toImmutableList(),
                taste = taste,
            )
        }
    }

    /** Uma faixa da tela inicial: carregando (esqueleto), com erro ("Tentar de novo") ou com obras. */
    @Immutable
    data class RailState(
        val items: List<DiscoverMedia> = emptyList(),
        val loading: Boolean = true,
        val error: DiscoverError? = null,
    )

    @Immutable
    data class State(
        val isLoading: Boolean = true,
        val isRefreshing: Boolean = false,
        val error: DiscoverError? = null,
        val isVaultUnlocked: Boolean = false,
        val adultModeEnabled: Boolean = false,
        val blockedGenres: Set<String> = emptySet(),
        val blockedTags: Set<String> = emptySet(),
        val favGenres: Set<String> = emptySet(),
        val favTags: Set<String> = emptySet(),
        val tempExcludedGenres: Set<String> = emptySet(),
        val tempExcludedTags: Set<String> = emptySet(),
        val preset: DiscoverPreset = DiscoverPreset.TRENDING,
        val filters: DiscoverFilters = DiscoverFilters(),
        val similarSeed: String? = null,
        val feed: ImmutableList<DiscoverMedia> = persistentListOf(),
        val feedPage: Int = 1,
        val hasMoreFeed: Boolean = true,
        val isLoadingMore: Boolean = false,
        val loadMoreError: DiscoverError? = null,
        /** "Para você": alguma consulta de gênero falhou, a lista pode estar incompleta. */
        val partial: Boolean = false,
        /** Título normalizado (sem acento) -> id na biblioteca do escopo atual. */
        val libraryTitleToId: Map<String, Long> = emptyMap(),
        val libraryChoices: ImmutableList<String> = persistentListOf(),
        /** Perfil de gosto do escopo atual (cofre aberto = só obras secretas); base do Para você. */
        val taste: TasteProfile? = null,
        /** Tela inicial em faixas (true) ou grade filtrada (false). */
        val home: Boolean = true,
        /** Faixas configuradas (ordem, ligadas/desligadas). */
        val rails: List<RailEntry> = DiscoverRails.default(),
        /** Estado de cada faixa por id; limpo ao abrir/trancar o cofre. */
        val railStates: Map<String, RailState> = emptyMap(),
        /** Texto da lupa do Navegar com a aba Descobrir ativa (null = fora da busca). */
        val searchQuery: String? = null,
    ) {
        val isSearching: Boolean
            get() = !searchQuery.isNullOrBlank()

        val effectiveAdult: Boolean
            get() = isVaultUnlocked && adultModeEnabled

        val allExcludedGenres: Set<String>
            get() = blockedGenres + tempExcludedGenres

        val allExcludedTags: Set<String>
            get() = blockedTags + tempExcludedTags

        /** Número mostrado em "Filtros (N)". */
        val activeFilterCount: Int
            get() = (if (filters.sort != null) 1 else 0) +
                (if (filters.country != null) 1 else 0) +
                (if (filters.status != null) 1 else 0) +
                filters.genres.size + filters.tags.size + filters.genreIds.size +
                tempExcludedGenres.size + tempExcludedTags.size
    }

    private companion object {
        const val DEBOUNCE_MS = 600L
        const val SEARCH_DEBOUNCE_MS = 500L
        const val RAIL_CONCURRENCY = 2
        const val MAX_EMPTY_PAGES = 4
        const val MAX_SEED_CHOICES = 300
    }
}
// KMK <--

package eu.kanade.tachiyomi.ui.manga.recomendacoes

import androidx.compose.runtime.Immutable
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.domain.ui.UiPreferences
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverError
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverMedia
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import logcat.LogPriority
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.interactor.GetManga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.coroutines.cancellation.CancellationException

// KMK -->
class RecomendacoesScreenModel(
    private val mangaId: Long,
    private val titulo: String,
    private val buscas: List<String>,
    private val anilistId: Int?,
    private val repository: RecomendacoesRepository = RecomendacoesRepository(),
    private val getLibraryManga: GetLibraryManga = Injekt.get(),
    private val getManga: GetManga = Injekt.get(),
    private val securityPreferences: SecurityPreferences = Injekt.get(),
    private val uiPreferences: UiPreferences = Injekt.get(),
    private val extensionManager: ExtensionManager = Injekt.get(),
) : StateScreenModel<RecomendacoesScreenModel.State>(
    State(cofreAberto = SecretVaultManager.isUnlocked.value),
) {

    private var loadJob: Job? = null
    private var buscaJob: Job? = null

    /** Obra escolhida na folha "Buscar pelo título" (vale mais que o id/títulos recebidos). */
    private var anilistEscolhido: Int? = null

    /** A obra aberta está numa categoria/extensão secreta (null = ainda não conferido). */
    private var baseProtegida: Boolean? = null

    @Volatile
    private var geracao = 0

    init {
        SecretVaultManager.isUnlocked
            .drop(1)
            .onEach { aberto ->
                if (aberto == state.value.cofreAberto) return@onEach
                mutableState.update { it.copy(cofreAberto = aberto, adulto = if (aberto) it.adulto else false) }
                if (!aberto && baseProtegida == true) {
                    // obra secreta e cofre trancado: nada dela fica na tela
                    loadJob?.cancel()
                    mutableState.update { State(cofreAberto = false, fechar = true) }
                } else {
                    carregar(force = false)
                }
            }
            .launchIn(screenModelScope)
        carregar(force = false)
    }

    fun tentarDeNovo() = carregar(force = false)

    fun atualizar() = carregar(force = true)

    fun selecionarFiltro(filtro: RecFiltro) {
        mutableState.update { it.copy(filtro = filtro) }
    }

    /** +18 só com o cofre aberto (igual ao Descobrir); ao desligar, refaz sem conteúdo adulto. */
    fun alternarAdulto() {
        if (!state.value.cofreAberto) return
        mutableState.update { it.copy(adulto = !it.adulto) }
        carregar(force = true)
    }

    // ---- busca pelo título (obra não achada ou errada) ----

    fun abrirBusca() {
        mutableState.update { it.copy(busca = BuscaState(texto = titulo)) }
        buscar(titulo)
    }

    fun fecharBusca() {
        buscaJob?.cancel()
        mutableState.update { it.copy(busca = null) }
    }

    fun buscar(texto: String) {
        val limpo = texto.trim()
        mutableState.update { s -> s.copy(busca = s.busca?.copy(texto = texto)) }
        buscaJob?.cancel()
        if (limpo.isEmpty()) {
            mutableState.update { s -> s.copy(busca = s.busca?.copy(carregando = false, resultados = emptyList(), erro = null)) }
            return
        }
        buscaJob = screenModelScope.launchIO {
            delay(BUSCA_DEBOUNCE_MS)
            mutableState.update { s -> s.copy(busca = s.busca?.copy(carregando = true, erro = null)) }
            try {
                val itens = repository.buscarTitulo(
                    limpo,
                    uiPreferences.discoverBlockedGenres().get(),
                    uiPreferences.discoverBlockedTags().get(),
                )
                mutableState.update { s -> s.copy(busca = s.busca?.copy(carregando = false, resultados = itens)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                mutableState.update { s ->
                    s.copy(busca = s.busca?.copy(carregando = false, erro = DiscoverLogic.toError(e)))
                }
            }
        }
    }

    /** Usa a obra escolhida na busca como base. */
    fun escolherBase(media: DiscoverMedia) {
        buscaJob?.cancel()
        anilistEscolhido = media.id
        mutableState.update { it.copy(busca = null, filtro = RecFiltro.TUDO) }
        carregar(force = true)
    }

    // ---- carregamento ----

    private fun carregar(force: Boolean) {
        loadJob?.cancel()
        val gen = ++geracao
        loadJob = screenModelScope.launchIO {
            mutableState.update {
                it.copy(
                    carregando = it.todas.isEmpty(),
                    atualizando = it.todas.isNotEmpty(),
                    erro = null,
                    naoAchou = false,
                )
            }
            try {
                atualizarBiblioteca(gen)
                val protegida = baseProtegida ?: conferirProtegida().also { baseProtegida = it }
                if (protegida) repository.apagarCache(mangaId) // obra secreta: nada dela no disco
                val adulto = state.value.efetivoAdulto
                val podeDisco = !adulto && !protegida
                val idDesejado = anilistEscolhido ?: anilistId

                if (!force && podeDisco) {
                    val cache = repository.lerCacheIO(mangaId, idDesejado)
                    if (cache != null) {
                        aplicar(gen, cache.base, cache.candidatos, cache.parcial)
                        return@launchIO
                    }
                }

                val achada = repository.acharBase(idDesejado, buscas.ifEmpty { listOf(titulo) })
                if (achada == null) {
                    atualizarSe(gen) {
                        it.copy(carregando = false, atualizando = false, naoAchou = true, base = null, todas = emptyList())
                    }
                    return@launchIO
                }
                val extras = repository.candidatosExtras(achada.base, allowAdult = adulto)
                val candidatos = achada.recomendacoes + extras.itens
                if (podeDisco && !state.value.efetivoAdulto) {
                    repository.gravarCache(mangaId, achada.base, candidatos, extras.parcial)
                }
                aplicar(gen, achada.base, candidatos, extras.parcial)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                logcat(LogPriority.WARN, e) { "Recomendacoes: falha ao carregar" }
                atualizarSe(gen) { it.copy(carregando = false, atualizando = false, erro = DiscoverLogic.toError(e)) }
            }
        }
    }

    /** Filtro adulto/bloqueados igual ao Descobrir, depois pontua e ordena. */
    private fun aplicar(gen: Int, base: RecMedia, candidatos: List<RecMedia>, parcial: Boolean) {
        val s = state.value
        val blockedGenres = uiPreferences.discoverBlockedGenres().get()
        val blockedTags = uiPreferences.discoverBlockedTags().get()
        val permitidos = candidatos.filter {
            DiscoverLogic.isAllowed(it.media, s.efetivoAdulto, blockedGenres, blockedTags)
        }
        val ordenadas = RecomendacaoLogic.ordenar(base, permitidos)
        atualizarSe(gen) {
            it.copy(
                carregando = false,
                atualizando = false,
                erro = null,
                naoAchou = false,
                base = base,
                todas = ordenadas,
                parcial = parcial,
            )
        }
    }

    private fun atualizarSe(gen: Int, transform: (State) -> State) {
        if (gen != geracao) return
        mutableState.update(transform)
    }

    private suspend fun conferirProtegida(): Boolean = runCatching {
        val manga = getManga.await(mangaId) ?: return@runCatching false
        SecretVaultManager.isProtectedManga(mangaId, manga.source, securityPreferences)
    }.getOrDefault(true) // na dúvida, trata como secreta (não grava no disco)

    /**
     * Títulos da biblioteca para o selo "Na biblioteca": cofre trancado = só obras normais;
     * cofre aberto = todas (nada privado aparece fora do cofre).
     */
    private suspend fun atualizarBiblioteca(gen: Int) {
        val aberto = SecretVaultManager.isUnlocked.value
        val secretCategoryIds = securityPreferences.secretCategories().get()
            .mapNotNull { it.toLongOrNull() }
            .toSet()
        val secretSourceIds = SecretVaultManager.getSecretSourceIds(
            securityPreferences.secretExtensions().get(),
            extensionManager,
        )
        val mapa = LinkedHashMap<String, Long>()
        getLibraryManga.await()
            .filter { lib ->
                aberto || !SecretVaultManager.isProtected(
                    sourceId = lib.manga.source,
                    categoryIds = lib.categories,
                    secretCategoryIds = secretCategoryIds,
                    secretSourceIds = secretSourceIds,
                )
            }
            .forEach { lib ->
                val chave = DiscoverLogic.normalizeTitle(lib.manga.title)
                if (chave.isNotEmpty() && chave !in mapa) mapa[chave] = lib.manga.id
            }
        atualizarSe(gen) { it.copy(biblioteca = mapa) }
    }

    @Immutable
    data class BuscaState(
        val texto: String = "",
        val carregando: Boolean = false,
        val resultados: List<DiscoverMedia> = emptyList(),
        val erro: DiscoverError? = null,
    )

    @Immutable
    data class State(
        val carregando: Boolean = true,
        val atualizando: Boolean = false,
        val erro: DiscoverError? = null,
        /** Obra não achada no AniList (nenhum id/título bateu). */
        val naoAchou: Boolean = false,
        val base: RecMedia? = null,
        /** Todas as recomendações já filtradas (adulto/bloqueados) e ordenadas. */
        val todas: List<Recomendacao> = emptyList(),
        val filtro: RecFiltro = RecFiltro.TUDO,
        /** Título normalizado -> id na biblioteca. */
        val biblioteca: Map<String, Long> = emptyMap(),
        /** Alguma consulta extra falhou: a lista pode estar incompleta. */
        val parcial: Boolean = false,
        val cofreAberto: Boolean = false,
        /** +18 (só vale com o cofre aberto; nunca gravado). */
        val adulto: Boolean = false,
        /** Folha "Buscar pelo título" aberta. */
        val busca: BuscaState? = null,
        /** Cofre trancou com uma obra secreta aberta: a tela fecha. */
        val fechar: Boolean = false,
    ) {
        val efetivoAdulto: Boolean
            get() = cofreAberto && adulto
    }

    private companion object {
        const val BUSCA_DEBOUNCE_MS = 400L
    }
}
// KMK <--

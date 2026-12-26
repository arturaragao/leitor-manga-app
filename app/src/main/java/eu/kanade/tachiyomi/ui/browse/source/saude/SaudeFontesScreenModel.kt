package eu.kanade.tachiyomi.ui.browse.source.saude

import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import eu.kanade.domain.source.interactor.GetEnabledSources
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.core.common.util.lang.launchIO
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.LocalSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/**
 * "Saúde das fontes": abre a lista popular (página 1) de cada fonte ativa, 4 de cada vez, com tempo-limite de 10 s.
 * Com o cofre trancado, fontes e obras secretas ficam de fora.
 */
class SaudeFontesScreenModel(
    private val getEnabledSources: GetEnabledSources = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val getLibraryManga: GetLibraryManga = Injekt.get(),
    private val securityPreferences: SecurityPreferences = Injekt.get(),
) : StateScreenModel<SaudeFontesScreenModel.State>(State()) {

    sealed interface Resultado {
        data object Pendente : Resultado
        data object Testando : Resultado
        data class Ok(val ms: Long, val obras: Int) : Resultado
        data class Falha(val ms: Long, val erro: String?, val tempoEsgotado: Boolean = false) : Resultado
    }

    data class Item(
        val sourceId: Long,
        val nome: String,
        val resultado: Resultado = Resultado.Pendente,
        /** Obras da biblioteca nesta fonte (para migrar se ela estiver quebrada). */
        val obras: List<Long> = emptyList(),
        /** Artur: site da fonte, aberto ao tocar numa fonte com falha (login, Cloudflare). */
        val url: String? = null,
    )

    data class State(
        val carregando: Boolean = true,
        val itens: List<Item> = emptyList(),
    ) {
        val testando: Boolean get() = itens.any { it.resultado is Resultado.Pendente || it.resultado is Resultado.Testando }
        val falhas: Int get() = itens.count { it.resultado is Resultado.Falha }
    }

    private var job: Job? = null

    init {
        testar()
    }

    fun testar() {
        job?.cancel()
        job = screenModelScope.launchIO {
            val trancado = !SecretVaultManager.isUnlocked.value
            val fontesSecretas = if (trancado) {
                SecretVaultManager.getSecretSourceIds(SecretVaultManager.getSecretExtensionPkgs())
            } else {
                emptySet()
            }
            val categoriasSecretas = if (trancado) {
                securityPreferences.secretCategories().get().mapNotNull { it.toLongOrNull() }.toSet()
            } else {
                emptySet()
            }
            val fontes = getEnabledSources.subscribe().first()
                .filter { !it.isStub && it.id != LocalSource.ID && it.id !in fontesSecretas }
                .distinctBy { it.id }
                .sortedBy { it.visualName.lowercase() }
            val obrasPorFonte = getLibraryManga.await()
                .filterNot {
                    SecretVaultManager.isProtected(it.manga.source, it.categories, categoriasSecretas, fontesSecretas)
                }
                .groupBy({ it.manga.source }, { it.id })
            mutableState.update {
                State(
                    carregando = false,
                    itens = fontes.map {
                        Item(
                            it.id,
                            it.visualName,
                            obras = obrasPorFonte[it.id].orEmpty(),
                            url = runCatching { (sourceManager.get(it.id) as? HttpSource)?.getHomeUrl() }.getOrNull()
                                ?.takeIf { u -> u.isNotBlank() },
                        )
                    },
                )
            }
            val limite = Semaphore(PARALELO)
            coroutineScope {
                fontes.map { f -> async { limite.withPermit { testarFonte(f.id) } } }.awaitAll()
            }
        }
    }

    /** Artur: testa só uma fonte de novo (depois de entrar no site ou passar pelo Cloudflare). */
    fun testarUma(id: Long) {
        screenModelScope.launchIO { testarFonte(id) }
    }

    private suspend fun testarFonte(id: Long) {
        atualizar(id, Resultado.Testando)
        val fonte = sourceManager.get(id) as? CatalogueSource
        if (fonte == null) {
            atualizar(id, Resultado.Falha(0, null))
            return
        }
        val inicio = System.currentTimeMillis()
        var primeiroErro: String? = null
        var algumTimeout = false

        suspend fun tentar(acao: suspend () -> eu.kanade.tachiyomi.source.model.MangasPage): Int? {
            return try {
                val pagina = withTimeoutOrNull(TEMPO_LIMITE_MS) { acao() }
                when {
                    pagina == null -> {
                        algumTimeout = true
                        null
                    }
                    pagina.mangas.isNotEmpty() -> pagina.mangas.size
                    else -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                if (primeiroErro == null) primeiroErro = e.message ?: e::class.simpleName
                null
            }
        }

        // Evita falso positivo quando o popular falha ou vem vazio (ex.: filtros/layout diferente na aba popular).
        val achados = tentar { fonte.getPopularManga(1) }
            ?: (if (fonte.supportsLatest) tentar { fonte.getLatestUpdates(1) } else null)
            ?: tentar { fonte.getSearchManga(1, "a", fonte.getFilterList()) }

        val ms = System.currentTimeMillis() - inicio
        val resultado = if (achados != null) {
            Resultado.Ok(ms, achados)
        } else {
            Resultado.Falha(ms, primeiroErro, tempoEsgotado = primeiroErro == null && algumTimeout)
        }
        atualizar(id, resultado)
    }

    private fun atualizar(id: Long, resultado: Resultado) {
        mutableState.update { s ->
            s.copy(itens = s.itens.map { if (it.sourceId == id) it.copy(resultado = resultado) else it })
        }
    }

    companion object {
        private const val PARALELO = 4
        private const val TEMPO_LIMITE_MS = 18_000L
    }
}
// KMK <--

package eu.kanade.tachiyomi.ui.manga.abrir

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.isLocalOrStub
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.manga.fontes.FontesDaObraLogic
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import exh.log.xLogE
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import mihon.domain.manga.model.toDomainManga
import tachiyomi.core.common.util.QuerySanitizer.sanitize
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// Artur -->
/** Escolha pura do resultado (testável sem rede): idioma da fonte, qualidade do casamento do título, ordem da fonte. */
object AbrirObraDiretoLogic {

    data class Achado<T>(val prioridade: Int, val casamento: Int, val ordem: Int, val item: T)

    /** PT-BR vence Multi, que vence EN; no mesmo idioma, título igual vence "contém" e variação; empate = ordem. */
    fun <T> melhor(achados: List<Achado<T>>): Achado<T>? =
        achados.minWithOrNull(compareBy<Achado<T>>({ it.prioridade }, { it.casamento }, { it.ordem }))

    /** Já dá para abrir: nenhuma fonte ainda pendente tem idioma melhor que o do melhor resultado achado. */
    fun podeParar(melhor: Achado<*>?, prioridadesPendentes: Collection<Int>): Boolean =
        melhor != null && (prioridadesPendentes.isEmpty() || melhor.prioridade <= prioridadesPendentes.min())

    /** Nomes para casar (sem repetir pelo título normalizado) e o inglês provável. */
    fun nomes(titulo: String, outros: List<String>): List<String> =
        (listOf(titulo) + outros)
            .map { it.trim() }
            .filter { FontesDaObraLogic.normalizar(it).isNotEmpty() }
            .distinctBy { FontesDaObraLogic.normalizar(it) }
}

/**
 * Descobrir, Parecidos e recomendações: em vez da Busca Global, procura a obra nas extensões instaladas (PT-BR → Multi
 * → EN, mesmo filtro de "Fontes desta obra": idiomas ativos, fontes não desativadas, secretas fora com o cofre
 * trancado), pega o 1º resultado que é a mesma obra e abre a página dela, que já mostra "Fontes desta obra".
 * Até [TEMPO_LIMITE_MS]; sem resultado devolve null (quem chama cai na Busca Global).
 */
object AbrirObraDireto {

    private const val PARALELO = 6
    const val TEMPO_LIMITE_MS = 10_000L
    private const val MAX_TERMOS = 2

    private fun idiomaHabilitado(lang: String, habilitados: Set<String>): Boolean =
        habilitados.any {
            it.equals(lang, ignoreCase = true) ||
                (it.equals("pt", ignoreCase = true) && lang.equals("pt-BR", ignoreCase = true))
        }

    private suspend fun fontes(): List<CatalogueSource> {
        val sourcePreferences = Injekt.get<SourcePreferences>()
        val enabledLanguages = sourcePreferences.enabledLanguages().get()
        val disabledSources = sourcePreferences.disabledSources().get()
        val secretas = if (SecretVaultManager.isUnlocked.value) {
            emptySet()
        } else {
            runCatching {
                SecretVaultManager.getSecretSourceIds(
                    SecretVaultManager.getSecretExtensionPkgs(),
                    Injekt.get<ExtensionManager>(),
                )
            }.getOrDefault(emptySet())
        }
        // Artur: extensões que ele tirou (só para assinantes / site morto) ficam de fora
        val desativadas = runCatching { Injekt.get<ExtensionManager>().idsFontesDesativadas() }.getOrDefault(emptySet())
        return Injekt.get<SourceManager>().getVisibleSources()
            .asSequence()
            .filterIsInstance<CatalogueSource>()
            .filter {
                it.id != MERGED_SOURCE_ID &&
                    it.id !in desativadas &&
                    !eu.kanade.tachiyomi.extension.ExtensoesRecomendadas.desativada(null, it.name) &&
                    !it.isLocalOrStub() &&
                    FontesDaObraLogic.prioridadeIdioma(it.lang) <= 2 &&
                    idiomaHabilitado(it.lang, enabledLanguages) &&
                    "${it.id}" !in disabledSources &&
                    it.id !in secretas
            }
            .sortedWith(compareBy({ FontesDaObraLogic.prioridadeIdioma(it.lang) }, { it.name.lowercase() }))
            .toList()
    }

    /** Roda fora da tela (buscas presas em rede não seguram quem chamou depois do tempo-limite). */
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun procurar(nomes: List<String>, inglesDado: String?): Manga? = withIOContext {
        val lista = fontes()
        if (lista.isEmpty() || nomes.isEmpty()) return@withIOContext null
        val ingles = inglesDado?.takeIf { it.isNotBlank() } ?: FontesDaObraLogic.adivinharIngles(nomes, null)
        val chaves = FontesDaObraLogic.chaves(nomes)
        val chavesPalavras = nomes.map { FontesDaObraLogic.palavrasSignificativas(it).toSet() }
            .filter { it.size >= 2 }
            .distinct()
        val termos = FontesDaObraLogic.termosBusca(ingles, null, nomes).take(MAX_TERMOS)

        val trava = Mutex()
        val achados = mutableListOf<AbrirObraDiretoLogic.Achado<Pair<CatalogueSource, SManga>>>()
        val pendentes = lista.indices.toMutableSet()
        val pronto = CompletableDeferred<Unit>()
        val semaforo = Semaphore(PARALELO)
        val trabalho: Job = escopo.launch {
            lista.forEachIndexed { i, fonte ->
                launch {
                    // qualquer erro inesperado de uma extensão conta como "não achou" (nunca derruba o app)
                    val achado = try {
                        semaforo.withPermit { procurarNaFonte(fonte, termos, chaves, ingles, chavesPalavras) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        xLogE("Abrir obra: erro em ${fonte.name}", e)
                        null
                    }
                    trava.withLock {
                        pendentes.remove(i)
                        if (achado != null) {
                            achados += AbrirObraDiretoLogic.Achado(
                                prioridade = FontesDaObraLogic.prioridadeIdioma(fonte.lang),
                                casamento = achado.second,
                                ordem = i,
                                item = fonte to achado.first,
                            )
                        }
                        val prioridades = pendentes.map { FontesDaObraLogic.prioridadeIdioma(lista[it].lang) }
                        if (pendentes.isEmpty() || AbrirObraDiretoLogic.podeParar(AbrirObraDiretoLogic.melhor(achados), prioridades)) {
                            pronto.complete(Unit)
                        }
                    }
                }
            }
        }
        try {
            withTimeoutOrNull(TEMPO_LIMITE_MS) { pronto.await() }
        } finally {
            trabalho.cancel()
        }
        val escolhido = trava.withLock { AbrirObraDiretoLogic.melhor(achados) } ?: return@withIOContext null
        val (fonte, sManga) = escolhido.item
        Injekt.get<NetworkToLocalManga>()(sManga.toDomainManga(fonte.id), updateInfo = false)
    }

    /** Resultado da busca que é a mesma obra e a qualidade do casamento (0 = igual, 1 = contém, 2 = variação). */
    private suspend fun procurarNaFonte(
        fonte: CatalogueSource,
        termos: List<String>,
        chaves: Set<String>,
        ingles: String?,
        chavesPalavras: List<Set<String>>,
    ): Pair<SManga, Int>? {
        for (termo in termos) {
            val resultados = try {
                fonte.getSearchManga(1, termo.sanitize(), fonte.getFilterList()).mangas
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                xLogE("Abrir obra: busca falhou em ${fonte.name}", e)
                continue
            }
            val titulo: (SManga) -> String? = { runCatching { it.title }.getOrNull() }
            val m = FontesDaObraLogic.melhor(resultados, titulo, chaves, ingles, chavesPalavras) ?: continue
            val nota = FontesDaObraLogic.casamento(titulo(m), chaves, ingles, chavesPalavras) ?: continue
            return m to nota
        }
        return null
    }
}

/** Abre a obra direto numa fonte (ver [AbrirObraDireto]); [aoFalhar] = o que fazer se não achar (Busca Global). */
fun interface AbrirObra {
    fun abrir(titulo: String, outrosNomes: List<String>, ingles: String?, aoFalhar: () -> Unit)
}

/** Diálogo curto "Procurando…" com Cancelar e Busca Global; ao achar, abre a página da obra na fonte. */
@Composable
fun rememberAbrirObraDireto(): AbrirObra {
    val navigator = LocalNavigator.currentOrThrow
    val scope = rememberCoroutineScope()
    var procurando by remember { mutableStateOf<String?>(null) }
    var trabalho by remember { mutableStateOf<Job?>(null) }
    var plano by remember { mutableStateOf<(() -> Unit)?>(null) }
    procurando?.let { titulo ->
        AlertDialog(
            onDismissRequest = {
                trabalho?.cancel()
                procurando = null
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        trabalho?.cancel()
                        procurando = null
                        plano?.invoke()
                    },
                ) { Text(stringResource(MR.strings.action_global_search)) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        trabalho?.cancel()
                        procurando = null
                    },
                ) { Text(stringResource(MR.strings.action_cancel)) }
            },
            title = { Text(titulo, maxLines = 2) },
            text = {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(KMR.strings.abrir_obra_procurando))
                }
            },
        )
    }
    return remember(navigator, scope) {
        AbrirObra { titulo, outrosNomes, ingles, aoFalhar ->
            trabalho?.cancel()
            procurando = titulo
            plano = aoFalhar
            trabalho = scope.launch {
                val manga = try {
                    AbrirObraDireto.procurar(AbrirObraDiretoLogic.nomes(titulo, outrosNomes), ingles)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    xLogE("Abrir obra: falhou", e)
                    null
                }
                procurando = null
                if (manga != null) navigator.push(MangaScreen(manga.id, true)) else aoFalhar()
            }
        }
    }
}
// Artur <--

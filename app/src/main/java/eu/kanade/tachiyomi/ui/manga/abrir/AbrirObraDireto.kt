package eu.kanade.tachiyomi.ui.manga.abrir

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.manga.components.JujuFichaIds
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.isLocalOrStub
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.manga.fontes.ApelidosObra
import eu.kanade.tachiyomi.ui.manga.fontes.FontesDaObra
import eu.kanade.tachiyomi.ui.manga.fontes.FontesDaObraLogic
import eu.kanade.tachiyomi.ui.manga.fontes.FontesPtLogic
import eu.kanade.tachiyomi.ui.manga.fontes.MotivoFonte
import eu.kanade.tachiyomi.ui.manga.fontes.ObraGrupo
import eu.kanade.tachiyomi.ui.manga.fontes.ProcurarPtDialog
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import exh.log.xLogE
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import mihon.domain.manga.model.toDomainManga
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// Artur -->
/** O que se sabe da obra tocada no Navegar/recomendações (nomes do AniList, id e capa para conferir). */
data class PedidoAbrir(
    val titulo: String,
    val outrosNomes: List<String> = emptyList(),
    val ingles: String? = null,
    val anilistId: Int? = null,
    val capaUrl: String? = null,
)

/** Escolha pura do resultado (testável sem rede): idioma da fonte, qualidade do casamento do título, ordem da fonte. */
object AbrirObraDiretoLogic {

    const val MAX_TERMOS = 3
    const val MAX_TERMOS_PT = 4

    /** Casamento só pela capa (o nome não casou): pior que qualquer casamento por nome. */
    const val CASAMENTO_CAPA = 3

    data class Achado<T>(val prioridade: Int, val casamento: Int, val ordem: Int, val item: T)

    /** PT-BR vence Multi, que vence EN; no mesmo idioma, título igual vence "contém" e variação; empate = ordem. */
    fun <T> melhor(achados: List<Achado<T>>): Achado<T>? =
        achados.minWithOrNull(compareBy<Achado<T>>({ it.prioridade }, { it.casamento }, { it.ordem }))

    /** Já dá para abrir: nenhuma fonte ainda pendente tem idioma melhor que o do melhor resultado achado. */
    fun podeParar(melhor: Achado<*>?, prioridadesPendentes: Collection<Int>): Boolean =
        melhor != null && (prioridadesPendentes.isEmpty() || melhor.prioridade <= prioridadesPendentes.min())

    /** Nomes para casar (sem repetir pelo título normalizado). */
    fun nomes(titulo: String, outros: List<String>): List<String> =
        (listOf(titulo) + outros)
            .map { it.trim() }
            .filter { FontesDaObraLogic.normalizar(it).isNotEmpty() }
            .distinctBy { FontesDaObraLogic.normalizar(it) }

    /**
     * Termos de uma fonte. PT-BR: apelidos aprendidos e nomes PT de fora (MangaDex/MangaUpdates, até 2) → nomes do
     * dicionário de scans (até 2) → inglês → outros nomes. Outras: inglês → nomes latinos (romaji, sinônimos).
     */
    fun termos(pt: Boolean, ingles: String?, nomes: List<String>, apelidos: List<String>, candidatosPt: List<String>): List<String> {
        val lista = if (pt) {
            apelidos.take(2) + candidatosPt.take(2) + listOfNotNull(ingles) + nomes
        } else {
            listOfNotNull(ingles) + nomes.filter(JujuFichaIds::latino)
        }
        return lista.map { it.trim() }
            .filter { FontesDaObraLogic.normalizar(it).isNotEmpty() }
            .distinctBy { FontesDaObraLogic.normalizar(it) }
            .take(if (pt) MAX_TERMOS_PT else MAX_TERMOS)
    }

    /** MangaDex sai primeiro (tem quase tudo: reserva forte); depois PT-BR → Multi → EN. */
    fun ordemFonte(nome: String, lang: String): Int =
        if (nome.contains("mangadex", ignoreCase = true)) -1 else FontesDaObraLogic.prioridadeIdioma(lang)

    /**
     * Casamento pelo nome: o de "Fontes desta obra" (0 igual, 1 contém o inglês, 2 variação) ou, na falta dele, o da
     * ficha ([JujuFichaIds.mesmaObra]: um contém o outro com 70% do tamanho) como 2; null = não é a obra pelo nome.
     */
    fun casamentoNome(
        titulo: String?,
        nomes: List<String>,
        chaves: Set<String>,
        ingles: String?,
        chavesPalavras: List<Set<String>>,
    ): Int? {
        if (titulo.isNullOrBlank()) return null
        FontesDaObraLogic.casamento(titulo, chaves, ingles, chavesPalavras)?.let { return it }
        return if (JujuFichaIds.mesmaObra(titulo, nomes)) 2 else null
    }

    /** Vínculo que vale guardar (abre sem buscar da próxima vez): título igual, contém o inglês ou capa conferida. */
    fun vinculoSeguro(casamento: Int): Boolean = casamento <= 1 || casamento == CASAMENTO_CAPA
}

/**
 * Descobrir, Parecidos e recomendações: abre a página da obra direto, como na biblioteca, sem Busca Global.
 * Ordem: obra local já do mesmo grupo (aberta antes) → fonte vinculada antes (aprendida) → busca nas extensões
 * instaladas (MangaDex primeiro, PT-BR → Multi → EN, até [PARALELO] ao mesmo tempo) com todos os nomes do AniList,
 * apelidos, nomes PT de fora e do dicionário de scans; aceita a mesma obra pelo nome ou, nas buscas das fontes
 * PT-BR, pela capa. Aprende o vínculo para abrir instantâneo da próxima vez. Sem achar em [TEMPO_LIMITE_MS], null.
 */
object AbrirObraDireto {

    private const val PARALELO = 6
    const val TEMPO_LIMITE_MS = 20_000L

    /** Achou numa fonte de idioma pior que outra ainda pendente: espera no máximo isto por ela antes de abrir. */
    private const val FOLGA_MS = 2_000L
    private const val TEMPO_EXTERNOS_MS = 3_000L
    private const val CAPA_MAX_DISTANCIA = 10
    private const val CAPAS_POR_TERMO = 3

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
            .sortedWith(compareBy({ AbrirObraDiretoLogic.ordemFonte(it.name, it.lang) }, { it.name.lowercase() }))
            .toList()
    }

    /** Roda fora da tela (buscas presas em rede não seguram quem chamou depois do tempo-limite). */
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Chave do aprendizado (a do [ObraGrupo]): id AniList ou título inglês. */
    fun chaveObra(p: PedidoAbrir): String? =
        ObraGrupo.chave(p.anilistId, p.ingles?.takeIf { it.isNotBlank() } ?: p.titulo)

    /** Nomes PT para sugerir em "Procurar em português" (apelidos, nomes de fora, dicionário de scans). */
    fun sugestoesPt(p: PedidoAbrir): List<String> {
        val chave = chaveObra(p)
        return FontesPtLogic.sugestoesPt(
            ApelidosObra.apelidos(chave),
            ApelidosObra.externosGuardados(chave),
            AbrirObraDiretoLogic.nomes(p.titulo, listOfNotNull(p.ingles) + p.outrosNomes),
            emptyList(),
        )
    }

    suspend fun procurar(p: PedidoAbrir): Manga? = withIOContext {
        val nomes = AbrirObraDiretoLogic.nomes(p.titulo, p.outrosNomes)
        if (nomes.isEmpty()) return@withIOContext null
        val ingles = p.ingles?.takeIf { it.isNotBlank() } ?: FontesDaObraLogic.adivinharIngles(nomes, null)
        val chave = chaveObra(p)
        val lista = fontes()
        val porId = lista.associateBy { it.id }

        // 1) já aberta antes por uma fonte (mesmo grupo): abre na hora, a da biblioteca primeiro
        if (chave != null) {
            val getManga = Injekt.get<GetManga>()
            val locais = ObraGrupo.membros(chave).mapNotNull { getManga.await(it) }
                .filter { it.favorite || it.source in porId }
            locais.minWithOrNull(
                compareBy<Manga>(
                    { !it.favorite },
                    { porId[it.source]?.let { f -> FontesDaObraLogic.prioridadeIdioma(f.lang) } ?: 9 },
                ),
            )?.let { return@withIOContext it }
        }

        // 2) fonte já vinculada a esta obra (aprendida antes): abre sem buscar
        ApelidosObra.vinculos(chave)
            .filter { it.sourceId in porId }
            .minByOrNull { FontesDaObraLogic.prioridadeIdioma(porId.getValue(it.sourceId).lang) }
            ?.let { v ->
                val local = Injekt.get<NetworkToLocalManga>()(
                    Manga.create().copy(url = v.url, ogTitle = v.titulo, source = v.sourceId),
                    updateInfo = false,
                )
                chave?.let { ObraGrupo.registrar(it, local.id) }
                return@withIOContext local
            }

        // 3) busca nas extensões
        if (lista.isEmpty()) return@withIOContext null
        val achado = buscar(p, lista, nomes, ingles, chave) ?: return@withIOContext null
        val (fonte, sManga) = achado.item
        val local = Injekt.get<NetworkToLocalManga>()(sManga.toDomainManga(fonte.id), updateInfo = false)
        if (chave != null) {
            ObraGrupo.registrar(chave, local.id)
            if (AbrirObraDiretoLogic.vinculoSeguro(achado.casamento)) {
                val titulo = runCatching { sManga.title }.getOrDefault(local.title)
                val motivo = if (achado.casamento == AbrirObraDiretoLogic.CASAMENTO_CAPA) MotivoFonte.CAPA else MotivoFonte.NOME
                runCatching {
                    ApelidosObra.vincular(
                        chave,
                        FontesPtLogic.Vinculo(fonte.id, motivo, sManga.url, titulo),
                        apelido = FontesPtLogic.ehPt(fonte.lang),
                    )
                }
            }
        }
        local
    }

    /** Contexto de uma busca (o mesmo para todas as fontes). */
    private class Busca(
        val nomes: List<String>,
        val ingles: String?,
        val chaves: Set<String>,
        val chavesPalavras: List<Set<String>>,
        val candidatosPt: List<String>,
        val rank: String?,
        val apelidos: Deferred<List<String>>,
        val capaRef: Deferred<Long?>?,
    )

    private suspend fun buscar(
        p: PedidoAbrir,
        lista: List<CatalogueSource>,
        nomesBase: List<String>,
        ingles: String?,
        chave: String?,
    ): AbrirObraDiretoLogic.Achado<Pair<CatalogueSource, SManga>>? {
        val aprendidos = ApelidosObra.apelidos(chave)
        val nomes = (nomesBase + aprendidos + ApelidosObra.externosGuardados(chave))
            .distinctBy { FontesDaObraLogic.normalizar(it) }
        val trava = Mutex()
        val achados = mutableListOf<AbrirObraDiretoLogic.Achado<Pair<CatalogueSource, SManga>>>()
        val pendentes = lista.indices.toMutableSet()
        val pronto = CompletableDeferred<Unit>()
        val semaforo = Semaphore(PARALELO)
        var folga: Job? = null
        val trabalho: Job = escopo.launch {
            // nomes PT de fora (cache de 14 dias): as fontes PT-BR esperam no máximo alguns segundos por eles
            val apelidos = async {
                val fora = runCatching {
                    withTimeoutOrNull(TEMPO_EXTERNOS_MS) { ApelidosObra.externos(chave, ingles, p.anilistId) }
                }.getOrNull() ?: ApelidosObra.externosGuardados(chave)
                (aprendidos + fora).distinctBy { FontesDaObraLogic.normalizar(it) }
            }
            val busca = Busca(
                nomes = nomes,
                ingles = ingles,
                chaves = FontesDaObraLogic.chaves(nomes),
                chavesPalavras = nomes.map { FontesDaObraLogic.palavrasSignificativas(it).toSet() }
                    .filter { it.size >= 2 }
                    .distinct(),
                candidatosPt = FontesPtLogic.candidatosPt(listOfNotNull(ingles) + nomesBase),
                rank = FontesPtLogic.termoRank(listOfNotNull(ingles) + nomesBase),
                apelidos = apelidos,
                capaRef = p.capaUrl?.takeIf { it.isNotBlank() }?.let { url -> async { FontesDaObra.hashCapa(url) } },
            )
            lista.forEachIndexed { i, fonte ->
                launch {
                    // qualquer erro inesperado de uma extensão conta como "não achou" (nunca derruba o app)
                    val achado = try {
                        semaforo.withPermit { procurarNaFonte(fonte, busca) }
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
                            // achou: abre logo (só espera um pouco por uma fonte de idioma melhor ainda pendente)
                            if (folga == null) {
                                folga = escopo.launch {
                                    delay(FOLGA_MS)
                                    pronto.complete(Unit)
                                }
                            }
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
            folga?.cancel()
        }
        return trava.withLock { AbrirObraDiretoLogic.melhor(achados) }
    }

    /**
     * Resultado da busca que é a mesma obra e a qualidade do casamento (0 igual, 1 contém, 2 variação, 3 só capa).
     * A capa só é conferida nas fontes PT-BR, em resultados cujo título lembra a obra.
     */
    private suspend fun procurarNaFonte(fonte: CatalogueSource, b: Busca): Pair<SManga, Int>? {
        val pt = FontesPtLogic.ehPt(fonte.lang)
        val apelidos = if (pt) b.apelidos.await() else emptyList()
        val termos = AbrirObraDiretoLogic.termos(pt, b.ingles, b.nomes, apelidos, b.candidatosPt)
        val nomes = if (apelidos.isEmpty()) b.nomes else (b.nomes + apelidos).distinctBy { FontesDaObraLogic.normalizar(it) }
        val chaves = if (apelidos.isEmpty()) b.chaves else FontesDaObraLogic.chaves(nomes)
        val titulo: (SManga) -> String? = { runCatching { it.title }.getOrNull() }
        for (termo in termos) {
            val resultados = try {
                FontesDaObra.buscarComCache(fonte, termo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                xLogE("Abrir obra: busca falhou em ${fonte.name}", e)
                continue
            }
            resultados
                .mapNotNull { r ->
                    AbrirObraDiretoLogic.casamentoNome(titulo(r), nomes, chaves, b.ingles, b.chavesPalavras)?.let { r to it }
                }
                .minByOrNull { it.second }
                ?.let { return it }
            if (pt) conferirPelaCapa(fonte, resultados, titulo, nomes + b.candidatosPt, b)?.let { return it }
        }
        return null
    }

    private suspend fun conferirPelaCapa(
        fonte: CatalogueSource,
        resultados: List<SManga>,
        titulo: (SManga) -> String?,
        nomesParecido: List<String>,
        b: Busca,
    ): Pair<SManga, Int>? {
        val ref = b.capaRef?.await() ?: return null
        for (r in resultados.take(CAPAS_POR_TERMO)) {
            if (!FontesPtLogic.tituloParecido(titulo(r), nomesParecido, b.rank)) continue
            val thumb = runCatching { r.thumbnail_url }.getOrNull()?.takeIf { it.isNotBlank() } ?: continue
            val dist = FontesDaObra.hashCapa(FontesDaObra.capaDe(fonte.id, thumb))?.let { FontesPtLogic.distancia(it, ref) }
            if (dist != null && dist <= CAPA_MAX_DISTANCIA) return r to AbrirObraDiretoLogic.CASAMENTO_CAPA
        }
        return null
    }

    /** "Procurar em português" achou e ele tocou em "Vincular": aprende e devolve a obra local. */
    suspend fun abrirVinculada(p: PedidoAbrir, r: FontesDaObra.ResultadoManual): Manga = withIOContext {
        val chave = chaveObra(p)
        val local = Injekt.get<NetworkToLocalManga>()(
            Manga.create().copy(url = r.url, ogTitle = r.titulo, source = r.sourceId, ogThumbnailUrl = r.thumbnailUrl),
            updateInfo = false,
        )
        if (chave != null) {
            ObraGrupo.registrar(chave, local.id)
            runCatching {
                ApelidosObra.vincular(
                    chave,
                    FontesPtLogic.Vinculo(r.sourceId, MotivoFonte.VINCULADA, r.url, r.titulo),
                    apelido = FontesPtLogic.ehPt(r.lang),
                )
            }
        }
        local
    }
}

/** Abre a obra direto numa fonte (ver [AbrirObraDireto]); [escolherManual] = Busca Global, só se ele tocar. */
fun interface AbrirObra {
    fun abrir(pedido: PedidoAbrir, escolherManual: () -> Unit)
}

/**
 * Carregamento discreto (pílula no topo, com cancelar) enquanto procura; ao achar, abre a página da obra. Sem achar:
 * aviso curto com "Procurar em português" e "Escolher manualmente" (nunca cai sozinho na Busca Global).
 */
@Composable
fun rememberAbrirObraDireto(): AbrirObra {
    val navigator = LocalNavigator.currentOrThrow
    val scope = rememberCoroutineScope()
    var procurando by remember { mutableStateOf<PedidoAbrir?>(null) }
    var trabalho by remember { mutableStateOf<Job?>(null) }
    var naoAchou by remember { mutableStateOf<Pair<PedidoAbrir, () -> Unit>?>(null) }
    var procurarPt by remember { mutableStateOf<PedidoAbrir?>(null) }

    procurando?.let { p ->
        val topo = with(LocalDensity.current) { 64.dp.roundToPx() }
        Popup(
            alignment = Alignment.TopCenter,
            offset = IntOffset(0, topo),
            properties = PopupProperties(focusable = false),
        ) {
            Surface(
                shape = RoundedCornerShape(50),
                tonalElevation = 3.dp,
                shadowElevation = 3.dp,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Text(
                        text = stringResource(KMR.strings.abrir_obra_abrindo, p.titulo),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 240.dp),
                    )
                    IconButton(
                        onClick = {
                            trabalho?.cancel()
                            procurando = null
                        },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(MR.strings.action_cancel),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }

    naoAchou?.let { (p, escolherManual) ->
        AlertDialog(
            onDismissRequest = { naoAchou = null },
            title = { Text(p.titulo, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = { Text(stringResource(KMR.strings.abrir_obra_nao_achou)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        naoAchou = null
                        procurarPt = p
                    },
                ) { Text(stringResource(KMR.strings.fontes_obra_procurar_pt)) }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        naoAchou = null
                        escolherManual()
                    },
                ) { Text(stringResource(KMR.strings.abrir_obra_escolher_manual)) }
            },
        )
    }

    procurarPt?.let { p ->
        val sugestoes = remember(p) { AbrirObraDireto.sugestoesPt(p) }
        // obra "de mentira" só para o diálogo listar as fontes PT-BR (nenhuma é a fonte atual)
        val alvo = remember(p) { Manga.create().copy(ogTitle = p.titulo, source = -1L) }
        ProcurarPtDialog(
            manga = alvo,
            textoInicial = sugestoes.firstOrNull() ?: p.ingles ?: p.titulo,
            sugestoes = sugestoes,
            onVincular = { r ->
                procurarPt = null
                scope.launch {
                    val local = try {
                        AbrirObraDireto.abrirVinculada(p, r)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        xLogE("Abrir obra: vincular falhou", e)
                        null
                    }
                    if (local != null) navigator.push(MangaScreen(local.id, true))
                }
            },
            onDismiss = { procurarPt = null },
        )
    }

    return remember(navigator, scope) {
        AbrirObra { pedido, escolherManual ->
            trabalho?.cancel()
            naoAchou = null
            procurando = pedido
            trabalho = scope.launch {
                val manga = try {
                    AbrirObraDireto.procurar(pedido)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    xLogE("Abrir obra: falhou", e)
                    null
                }
                procurando = null
                if (manga != null) {
                    navigator.push(MangaScreen(manga.id, true))
                } else {
                    naoAchou = pedido to escolherManual
                }
            }
        }
    }
}
// Artur <--

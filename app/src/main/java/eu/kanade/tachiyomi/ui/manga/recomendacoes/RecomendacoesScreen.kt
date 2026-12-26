package eu.kanade.tachiyomi.ui.manga.recomendacoes

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverMedia
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverMessage
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverSkeletonGrid
import eu.kanade.tachiyomi.ui.browse.discover.countryLabel
import eu.kanade.tachiyomi.ui.browse.discover.discoverErrorText
import eu.kanade.tachiyomi.ui.browse.discover.statusLabel
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.GlobalSearchScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.manga.abrir.PedidoAbrir
import eu.kanade.tachiyomi.ui.manga.abrir.rememberAbrirObraDireto
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/**
 * "Parecidos com <obra>": recomendações do AniList pontuadas pela fórmula de [RecomendacaoLogic],
 * no visual do Descobrir (cards, folha de detalhe, "Procurar nas fontes").
 *
 * @param mangaId obra aberta (chave do cache de 24 h e da checagem do cofre).
 * @param titulo título mostrado no topo (e reserva de busca).
 * @param buscas títulos para achar a obra no AniList, em ordem (fonte + alternativos).
 * @param anilistId id no AniList quando já conhecido (rastreamento/vínculo).
 */
class RecomendacoesScreen(
    private val mangaId: Long,
    private val titulo: String,
    buscas: List<String>,
    private val anilistId: Int? = null,
) : Screen() {

    // ArrayList: o Screen do Voyager é Serializable
    private val buscas: ArrayList<String> = ArrayList(buscas)

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val screenModel = rememberScreenModel {
            RecomendacoesScreenModel(mangaId, titulo, buscas.toList(), anilistId)
        }
        val state by screenModel.state.collectAsState()
        // Artur: tocar abre a obra da biblioteca ou a obra achada sozinha numa extensão; sem achar, aviso com
        // "Procurar em português" / "Escolher manualmente" (Busca Global só se ele tocar)
        val abrirObra = rememberAbrirObraDireto()
        val abrir: (RecMedia) -> Unit = { item ->
            val libraryId = RecomendacaoLogic.naBiblioteca(item, state.biblioteca)
            if (libraryId != null) {
                navigator.push(MangaScreen(libraryId))
            } else {
                val (termo, alternativas) = DiscoverLogic.termosBuscaFontes(item.media)
                val outros = (alternativas + item.synonyms + item.media.synonyms)
                    .filter { DiscoverLogic.normalizeTitle(it).isNotEmpty() }
                    .distinctBy { DiscoverLogic.normalizeTitle(it) }
                    .filter { DiscoverLogic.normalizeTitle(it) != DiscoverLogic.normalizeTitle(termo) }
                val pedido = PedidoAbrir(
                    titulo = termo,
                    outrosNomes = outros,
                    ingles = item.media.titleEnglish,
                    anilistId = item.media.id,
                    capaUrl = item.media.coverUrl,
                )
                abrirObra.abrir(pedido) {
                    navigator.push(GlobalSearchScreen(termo, alternativas = outros.take(3)))
                }
            }
        }
        // Artur: depois de confirmar que a obra base está certa, o aviso "Obra errada?" some (troca fica no menu)
        val confirmadaPref = remember(mangaId) { basePref(mangaId) }
        var baseConfirmada by remember(mangaId) { mutableStateOf(confirmadaPref.get()) }

        LaunchedEffect(state.fechar) {
            if (state.fechar) navigator.pop()
        }

        val visiveis = remember(state.todas, state.filtro, state.base, state.biblioteca) {
            RecomendacaoLogic.filtrar(state.todas, state.filtro, state.base?.media?.countryOfOrigin, state.biblioteca)
        }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(KMR.strings.recomendacoes_titulo, titulo),
                    navigateUp = navigator::pop,
                    actions = {
                        AppBarActions(
                            persistentListOf(
                                AppBar.Action(
                                    title = stringResource(MR.strings.action_retry),
                                    icon = Icons.Outlined.Refresh,
                                    onClick = screenModel::atualizar,
                                    enabled = !state.carregando && !state.atualizando,
                                ),
                                AppBar.OverflowAction(
                                    title = stringResource(KMR.strings.recomendacoes_trocar_base),
                                    onClick = screenModel::abrirBusca,
                                ),
                            ),
                        )
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { contentPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = contentPadding.calculateTopPadding()),
            ) {
                state.base?.takeIf { !baseConfirmada }?.let { base ->
                    BaseResumo(
                        base = base,
                        onTrocar = screenModel::abrirBusca,
                        onConfirmar = {
                            confirmadaPref.set(true)
                            baseConfirmada = true
                        },
                    )
                }
                FiltrosBar(
                    filtro = state.filtro,
                    cofreAberto = state.cofreAberto,
                    adulto = state.adulto,
                    onFiltro = screenModel::selecionarFiltro,
                    onAdulto = screenModel::alternarAdulto,
                )
                Box(modifier = Modifier.weight(1f)) {
                    val bottomPadding = contentPadding.calculateBottomPadding()
                    val erro = state.erro
                    when {
                        state.carregando && state.todas.isEmpty() -> DiscoverSkeletonGrid(bottomPadding)
                        erro != null && state.todas.isEmpty() -> DiscoverMessage(
                            text = discoverErrorText(erro),
                            actionLabel = stringResource(MR.strings.action_retry),
                            onAction = screenModel::tentarDeNovo,
                        )
                        state.naoAchou -> DiscoverMessage(
                            text = stringResource(KMR.strings.recomendacoes_nao_achou),
                            actionLabel = stringResource(KMR.strings.recomendacoes_buscar_titulo),
                            onAction = screenModel::abrirBusca,
                        )
                        state.todas.isEmpty() -> DiscoverMessage(
                            text = stringResource(KMR.strings.recomendacoes_vazio),
                            actionLabel = stringResource(KMR.strings.recomendacoes_buscar_titulo),
                            onAction = screenModel::abrirBusca,
                        )
                        visiveis.isEmpty() -> DiscoverMessage(
                            text = stringResource(KMR.strings.recomendacoes_vazio_filtro),
                            actionLabel = stringResource(KMR.strings.recomendacoes_tudo),
                            onAction = { screenModel.selecionarFiltro(RecFiltro.TUDO) },
                        )
                        else -> RecGrade(
                            itens = visiveis,
                            filtro = state.filtro,
                            biblioteca = state.biblioteca,
                            atualizando = state.atualizando,
                            parcial = state.parcial,
                            bottomPadding = bottomPadding,
                            onClick = abrir,
                        )
                    }
                }
            }

            state.busca?.let { busca ->
                BuscaSheet(
                    busca = busca,
                    onTexto = screenModel::buscar,
                    onEscolher = screenModel::escolherBase,
                    onDismiss = screenModel::fecharBusca,
                )
            }
        }
    }
}

/** "A obra base destas recomendações está certa" (só neste aparelho). */
private fun basePref(mangaId: Long) =
    Injekt.get<PreferenceStore>().getBoolean(Preference.appStateKey("artur_rec_base_ok_$mangaId"), false)

/** Aviso discreto "Obra base: X · Obra errada?" com "Está certa" (some) e "Trocar". */
@Composable
private fun BaseResumo(base: RecMedia, onTrocar: () -> Unit, onConfirmar: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 4.dp),
    ) {
        Text(
            text = stringResource(KMR.strings.recomendacoes_base_aviso, base.media.title),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onConfirmar, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text(stringResource(KMR.strings.recomendacoes_base_certa), style = MaterialTheme.typography.labelSmall)
        }
        TextButton(onClick = onTrocar, contentPadding = PaddingValues(horizontal = 6.dp)) {
            Text(stringResource(KMR.strings.recomendacoes_trocar_obra), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun FiltrosBar(
    filtro: RecFiltro,
    cofreAberto: Boolean,
    adulto: Boolean,
    onFiltro: (RecFiltro) -> Unit,
    onAdulto: () -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(RecFiltro.entries, key = { it.name }) { f ->
            FilterChip(
                selected = filtro == f,
                onClick = { onFiltro(f) },
                label = { Text(text = filtroLabel(f), maxLines = 1) },
            )
        }
        // +18 só aparece com o cofre aberto (igual ao Descobrir)
        if (cofreAberto) {
            item(key = "adulto") {
                FilterChip(
                    selected = adulto,
                    onClick = onAdulto,
                    label = { Text(text = stringResource(KMR.strings.discover_adult_toggle), maxLines = 1) },
                )
            }
        }
    }
}

@Composable
private fun filtroLabel(f: RecFiltro): String = stringResource(
    when (f) {
        RecFiltro.TUDO -> KMR.strings.recomendacoes_tudo
        RecFiltro.MESMO_TIPO -> KMR.strings.recomendacoes_mesmo_tipo
        RecFiltro.NOTA_8 -> KMR.strings.recomendacoes_nota_8
        RecFiltro.FORA_BIBLIOTECA -> KMR.strings.recomendacoes_fora_biblioteca
    },
)

@Composable
private fun RecGrade(
    itens: List<Recomendacao>,
    filtro: RecFiltro,
    biblioteca: Map<String, Long>,
    atualizando: Boolean,
    parcial: Boolean,
    bottomPadding: Dp,
    onClick: (RecMedia) -> Unit,
) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(filtro) { gridState.scrollToItem(0) }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 104.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = bottomPadding + 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (atualizando) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "atualizando") {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
        if (parcial) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "parcial") {
                Text(
                    text = stringResource(KMR.strings.discover_partial_error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        items(itens, key = { "rec_${it.item.media.id}" }) { rec ->
            val naBiblioteca = remember(rec.item.media.id, biblioteca) {
                RecomendacaoLogic.naBiblioteca(rec.item, biblioteca) != null
            }
            RecCard(
                rec = rec,
                naBiblioteca = naBiblioteca,
                onClick = { onClick(rec.item) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecCard(
    rec: Recomendacao,
    naBiblioteca: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val media = rec.item.media
    val pct = "${rec.percent}%"
    val descricao = stringResource(KMR.strings.recomendacoes_card_desc, media.title, pct)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = descricao },
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            if (!media.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = media.coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // selo de semelhança: o destaque do card
            Surface(
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp),
            ) {
                Text(
                    text = pct,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimary,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
            media.averageScore?.let { score ->
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                ) {
                    Text(
                        text = "★ ${RecomendacaoLogic.notaDez(score)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            if (naBiblioteca) {
                Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.95f),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(KMR.strings.discover_in_library),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        modifier = Modifier.padding(vertical = 3.dp),
                    )
                }
            }
        }
        Text(
            text = media.title,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Person,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = listOfNotNull(
                    RecomendacaoLogic.abreviarPopularidade(media.popularity),
                    statusLabel(media.status) ?: countryLabel(media.countryOfOrigin),
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (rec.generosComuns.isNotEmpty()) {
            Text(
                text = rec.generosComuns.take(2).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Folha "Buscar pelo título": acha a obra certa no AniList e usa como base. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BuscaSheet(
    busca: RecomendacoesScreenModel.BuscaState,
    onTexto: (String) -> Unit,
    onEscolher: (DiscoverMedia) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = busca.texto,
                onValueChange = onTexto,
                singleLine = true,
                label = { Text(stringResource(KMR.strings.recomendacoes_busca_hint)) },
                modifier = Modifier.fillMaxWidth(),
            )
            val erro = busca.erro
            when {
                busca.carregando -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                }
                erro != null -> Text(
                    text = discoverErrorText(erro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
                busca.resultados.isEmpty() && busca.texto.isNotBlank() -> Text(
                    text = stringResource(KMR.strings.recomendacoes_busca_vazia),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 16.dp),
                )
                else -> LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 480.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(busca.resultados, key = { it.id }) { media ->
                        BuscaLinha(media = media, onClick = { onEscolher(media) })
                    }
                }
            }
        }
    }
}

@Composable
private fun BuscaLinha(media: DiscoverMedia, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 4.dp),
    ) {
        Box(
            modifier = Modifier
                .width(44.dp)
                .height(64.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            if (!media.coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = media.coverUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = media.title,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = listOfNotNull(
                media.averageScore?.let { "★ ${RecomendacaoLogic.notaDez(it)}" },
                statusLabel(media.status),
                countryLabel(media.countryOfOrigin),
                media.startYear?.toString(),
            ).joinToString(" · ")
            if (sub.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = sub,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}
// KMK <--

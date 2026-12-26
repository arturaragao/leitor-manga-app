package eu.kanade.tachiyomi.ui.browse.discover

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import coil3.compose.AsyncImage
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.TabContent
import eu.kanade.presentation.manga.components.JujuIdentificacao
import eu.kanade.presentation.manga.components.JujuMeta
import eu.kanade.presentation.manga.components.JujuMetaRepository
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.GlobalSearchScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.manga.abrir.PedidoAbrir
import eu.kanade.tachiyomi.ui.manga.abrir.rememberAbrirObraDireto
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

// KMK -->
private data class DiscoverFilter(
    val apiName: String,
    val label: String,
    val isTag: Boolean,
)

// Só no modo privado (cofre aberto + +18).
private val DISCOVER_PRIVATE_THEMES = listOf(
    DiscoverFilter("Full Color", "Colorido", isTag = true),
    DiscoverFilter("MILF", "Maduras", isTag = true),
    DiscoverFilter("Female Harem", "Harém", isTag = true),
    DiscoverFilter("Netorare", "NTR", isTag = true),
    DiscoverFilter("Netori", "Netori", isTag = true),
    DiscoverFilter("Netorase", "Netorase", isTag = true),
    DiscoverFilter("Cohabitation", "Morando Juntos", isTag = true),
    DiscoverFilter("Office Lady", "Escritório", isTag = true),
    DiscoverFilter("School", "Escolar", isTag = true),
    DiscoverFilter("College", "Faculdade", isTag = true),
    DiscoverFilter("Teacher", "Professora", isTag = true),
    DiscoverFilter("Gyaru", "Gyaru", isTag = true),
    DiscoverFilter("Large Breasts", "Curvilíneas", isTag = true),
    DiscoverFilter("Age Gap", "Diferença de Idade", isTag = true),
    DiscoverFilter("Love Triangle", "Triângulo Amoroso", isTag = true),
    DiscoverFilter("Virginity", "Primeira Vez", isTag = true),
    DiscoverFilter("Threesome", "Ménage", isTag = true),
    DiscoverFilter("Group Sex", "Grupo", isTag = true),
    DiscoverFilter("Swapping", "Troca de Casais", isTag = true),
    DiscoverFilter("Oyakodon", "Mãe e Filha", isTag = true),
    DiscoverFilter("Shimaidon", "Irmãs", isTag = true),
    DiscoverFilter("Elf", "Elfos", isTag = true),
    DiscoverFilter("Maids", "Maids", isTag = true),
    DiscoverFilter("Monster Girl", "Garotas Monstro", isTag = true),
    DiscoverFilter("Demons", "Demônios", isTag = true),
    DiscoverFilter("Yuri", "Yuri", isTag = true),
    DiscoverFilter("Boys' Love", "Boys' Love", isTag = true),
    DiscoverFilter("Bondage", "Bondage", isTag = true),
    DiscoverFilter("Femdom", "Dominação Fem.", isTag = true),
    DiscoverFilter("Exhibitionism", "Exibicionismo", isTag = true),
    DiscoverFilter("Public Sex", "Em Público", isTag = true),
    DiscoverFilter("Voyeur", "Voyeur", isTag = true),
    DiscoverFilter("Futanari", "Futanari", isTag = true),
    DiscoverFilter("Tentacles", "Tentáculos", isTag = true),
    DiscoverFilter("Nudity", "Nudez", isTag = true),
    DiscoverFilter("Ahegao", "Ahegao", isTag = true),
    DiscoverFilter("Tomboy", "Tomboy", isTag = true),
    DiscoverFilter("Tsundere", "Tsundere", isTag = true),
    DiscoverFilter("Yandere", "Yandere", isTag = true),
    DiscoverFilter("Prostitution", "Acompanhante", isTag = true),
)

@Composable
fun discoverTab(
    screenModel: DiscoverScreenModel,
): TabContent {
    val navigator = LocalNavigator.currentOrThrow
    val state by screenModel.state.collectAsState()
    var showFilters by remember { mutableStateOf(false) }
    var showSeedPicker by remember { mutableStateOf(false) }
    var showRailsSheet by remember { mutableStateOf(false) }
    // Artur: tocar na obra vai direto para a página dela: a da biblioteca, ou a obra achada sozinha numa extensão
    // (a página já mostra "Fontes desta obra"). Sem achar, aviso com "Procurar em português" / "Escolher manualmente"
    // (Busca Global só se ele tocar).
    val abrirObra = rememberAbrirObraDireto()
    val onMediaClick: (DiscoverMedia) -> Unit = { media ->
        val libraryId = DiscoverLogic.findInLibrary(media, state.libraryTitleToId)
        if (libraryId != null) {
            navigator.push(MangaScreen(libraryId))
        } else {
            val (termo, alternativas) = DiscoverLogic.termosBuscaFontes(media)
            val pedido = PedidoAbrir(
                titulo = termo,
                outrosNomes = alternativas + media.synonyms,
                ingles = media.titleEnglish,
                anilistId = media.id,
                capaUrl = media.coverUrl,
            )
            abrirObra.abrir(pedido) {
                navigator.push(GlobalSearchScreen(termo, alternativas = alternativas))
            }
        }
    }

    // Cofre trancado: fecha tudo que pode mostrar obra/título privado.
    LaunchedEffect(state.isVaultUnlocked) {
        if (!state.isVaultUnlocked) {
            showSeedPicker = false
            showFilters = false
            showRailsSheet = false
        }
    }

    return TabContent(
        titleRes = KMR.strings.label_discover,
        // a lupa do Navegar busca no catálogo (AniList) quando esta aba está ativa; o texto vive no DiscoverScreenModel
        searchEnabled = true,
        // Artur (25/12): o globo da Busca Global saiu (a lupa › "Fontes" e tocar de novo em Navegar abrem a mesma busca);
        // o botão Filtros saiu da fileira de presets e virou ícone com contador aqui no topo.
        actions = persistentListOf<AppBar.AppBarAction>(
            AppBar.Action(
                title = stringResource(MR.strings.action_update_library),
                icon = Icons.Outlined.Refresh,
                onClick = screenModel::refresh,
            ),
        ).let { acoes ->
            if (state.isSearching) {
                acoes
            } else {
                val titulo = if (state.activeFilterCount > 0) {
                    stringResource(KMR.strings.discover_filters_count, state.activeFilterCount)
                } else {
                    stringResource(KMR.strings.discover_filters)
                }
                acoes.add(
                    AppBar.ActionCompose(title = titulo) {
                        DiscoverFiltrosIcone(
                            contagem = state.activeFilterCount,
                            descricao = titulo,
                            onClick = { showFilters = true },
                        )
                    },
                )
            }
        },
        content = { contentPadding, _ ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = contentPadding.calculateTopPadding()),
            ) {
                if (state.isSearching) {
                    DiscoverSearchModeBar(
                        onSources = { navigator.push(GlobalSearchScreen(state.searchQuery.orEmpty().trim())) },
                    )
                } else {
                    DiscoverPresetBar(
                        state = state,
                        onShowHome = screenModel::showHome,
                        onSelectPreset = screenModel::selectPreset,
                    )
                }
                if (state.preset == DiscoverPreset.SIMILAR && !state.home && !state.isSearching) {
                    DiscoverSeedBar(
                        seed = state.similarSeed,
                        onPick = { showSeedPicker = true },
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    val bottomPadding = contentPadding.calculateBottomPadding()
                    val error = state.error
                    when {
                        state.home && !state.isSearching -> DiscoverRailsHome(
                            state = state,
                            bottomPadding = bottomPadding,
                            onSeeAll = screenModel::openRail,
                            onRetry = screenModel::retryRail,
                            onMediaClick = onMediaClick,
                            onCustomize = { showRailsSheet = true },
                        )
                        state.isLoading && state.feed.isEmpty() -> DiscoverSkeletonGrid(bottomPadding)
                        error != null && state.feed.isEmpty() -> DiscoverMessage(
                            text = discoverErrorText(error),
                            actionLabel = stringResource(MR.strings.action_retry),
                            onAction = screenModel::retry,
                        )
                        state.feed.isEmpty() -> DiscoverMessage(
                            text = stringResource(KMR.strings.discover_empty),
                            actionLabel = if (state.activeFilterCount > 0) {
                                stringResource(KMR.strings.discover_clear_filters)
                            } else {
                                stringResource(MR.strings.action_retry)
                            },
                            onAction = if (state.activeFilterCount > 0) screenModel::clearFilters else screenModel::retry,
                        )
                        else -> DiscoverGrid(
                            state = state,
                            bottomPadding = bottomPadding,
                            onLoadMore = screenModel::loadMoreFeed,
                            onRetryMore = screenModel::retryLoadMore,
                            onMediaClick = onMediaClick,
                        )
                    }
                }
            }

            if (showFilters) {
                DiscoverFilterSheet(
                    state = state,
                    screenModel = screenModel,
                    onDismiss = { showFilters = false },
                )
            }
            if (showRailsSheet) {
                DiscoverRailsSheet(
                    rails = state.rails,
                    adult = state.effectiveAdult,
                    onUpdate = screenModel::updateRails,
                    onDismiss = { showRailsSheet = false },
                )
            }
            if (showSeedPicker) {
                DiscoverSeedDialog(
                    choices = state.libraryChoices,
                    onPick = {
                        showSeedPicker = false
                        screenModel.selectSimilarSeed(it)
                    },
                    onDismiss = { showSeedPicker = false },
                )
            }
        },
    )
}

@Composable
private fun presetLabel(preset: DiscoverPreset): String = stringResource(
    when (preset) {
        DiscoverPreset.TRENDING -> KMR.strings.discover_trending
        DiscoverPreset.TOP -> KMR.strings.discover_top_rated
        DiscoverPreset.POPULAR -> KMR.strings.discover_popular
        DiscoverPreset.FOR_YOU -> KMR.strings.discover_preset_for_you
        DiscoverPreset.SIMILAR -> KMR.strings.discover_preset_similar
    },
)

@Composable
internal fun discoverErrorText(error: DiscoverError): String = when (error.kind) {
    DiscoverErrorKind.NO_INTERNET -> stringResource(KMR.strings.discover_error_offline)
    DiscoverErrorKind.RATE_LIMIT -> stringResource(KMR.strings.discover_error_rate_limit)
    DiscoverErrorKind.OTHER -> stringResource(KMR.strings.discover_error) +
        (error.detail?.let { "\n$it" } ?: "")
}

/** KR/JP/CN viram Manhwa/Mangá/Manhua; outros países mostram o código. */
@Composable
internal fun countryLabel(code: String?): String? = when (code) {
    null, "" -> null
    "KR" -> stringResource(KMR.strings.discover_manhwa)
    "JP" -> stringResource(KMR.strings.discover_manga)
    "CN" -> stringResource(KMR.strings.discover_manhua)
    else -> code
}

// Artur: também usado nos Parecidos e na tela de recomendações
@Composable
internal fun statusLabel(status: String?): String? = when (status) {
    "RELEASING" -> stringResource(KMR.strings.discover_status_releasing)
    "FINISHED" -> stringResource(KMR.strings.discover_status_finished)
    "HIATUS" -> stringResource(KMR.strings.discover_status_hiatus)
    "CANCELLED" -> stringResource(KMR.strings.discover_status_cancelled)
    "NOT_YET_RELEASED" -> stringResource(KMR.strings.discover_status_upcoming)
    else -> null
}

/** Uma fileira rolável de presets (o botão Filtros fica no topo, ver [DiscoverFiltrosIcone]). */
@Composable
private fun DiscoverPresetBar(
    state: DiscoverScreenModel.State,
    onShowHome: () -> Unit,
    onSelectPreset: (DiscoverPreset) -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "home") {
            FilterChip(
                selected = state.home,
                onClick = onShowHome,
                label = { Text(text = stringResource(KMR.strings.discover_home), maxLines = 1) },
            )
        }
        items(DiscoverPreset.entries, key = { it.name }) { preset ->
            FilterChip(
                selected = !state.home && state.preset == preset,
                onClick = { onSelectPreset(preset) },
                label = { Text(text = presetLabel(preset), maxLines = 1) },
            )
        }
    }
}

// KMK -->
/** Artur: ícone de filtro no topo do Navegar, com contador quando há filtros ativos (não ocupa a fileira de presets). */
@Composable
private fun DiscoverFiltrosIcone(
    contagem: Int,
    descricao: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick) {
        BadgedBox(
            badge = {
                if (contagem > 0) {
                    Badge { Text(text = contagem.toString()) }
                }
            },
        ) {
            Icon(
                imageVector = Icons.Outlined.FilterList,
                contentDescription = descricao,
                tint = if (contagem > 0) MaterialTheme.colorScheme.primary else LocalContentColor.current,
            )
        }
    }
}
// KMK <--

@Composable
private fun DiscoverSeedBar(
    seed: String?,
    onPick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
    ) {
        Text(
            text = if (seed != null) {
                stringResource(KMR.strings.discover_similar_to, seed)
            } else {
                stringResource(KMR.strings.discover_pick_hint)
            },
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onPick, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(KMR.strings.discover_pick_title))
        }
    }
}

@Composable
internal fun DiscoverMessage(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Button(onClick = onAction, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(actionLabel)
        }
    }
}

@Composable
internal fun DiscoverSkeletonGrid(bottomPadding: Dp) {
    val transition = rememberInfiniteTransition(label = "discoverSkeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 800), RepeatMode.Reverse),
        label = "discoverSkeletonAlpha",
    )
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 104.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = bottomPadding + 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        userScrollEnabled = false,
        modifier = Modifier.fillMaxSize(),
    ) {
        items(SKELETON_COUNT) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(2f / 3f)
                        .alpha(pulse)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.8f)
                        .height(12.dp)
                        .alpha(pulse)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
            }
        }
    }
}

private const val SKELETON_COUNT = 12

@Composable
private fun railTitle(id: String): String = when {
    id == DiscoverRails.TRENDING -> stringResource(KMR.strings.discover_trending)
    id == DiscoverRails.TOP -> stringResource(KMR.strings.discover_top_rated)
    id == DiscoverRails.POPULAR -> stringResource(KMR.strings.discover_popular)
    id == DiscoverRails.NEWEST -> stringResource(KMR.strings.discover_rail_newest)
    id == DiscoverRails.FOR_YOU -> stringResource(KMR.strings.discover_preset_for_you)
    id.startsWith("g:") -> DiscoverTaxonomy.genreById[id.removePrefix("g:")]?.label ?: id
    id.startsWith("t:") -> DiscoverTaxonomy.THEMES.firstOrNull { it.tag == id.removePrefix("t:") }?.label ?: id
    else -> id
}

private val RAIL_CARD_WIDTH = 112.dp

/** Seletor "Catálogo | Fontes" no topo dos resultados da lupa: Fontes leva o mesmo termo à Busca Global. */
@Composable
private fun DiscoverSearchModeBar(onSources: () -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        FilterChip(
            selected = true,
            onClick = {},
            label = { Text(stringResource(KMR.strings.discover_search_catalog), maxLines = 1) },
        )
        FilterChip(
            selected = false,
            onClick = onSources,
            label = { Text(stringResource(KMR.strings.discover_search_sources_tab), maxLines = 1) },
        )
    }
}

/** Tela inicial: uma faixa horizontal por preset/gênero/tema configurado, cada uma com "Ver tudo". */
@Composable
private fun DiscoverRailsHome(
    state: DiscoverScreenModel.State,
    bottomPadding: Dp,
    onSeeAll: (String) -> Unit,
    onRetry: (String) -> Unit,
    onMediaClick: (DiscoverMedia) -> Unit,
    onCustomize: () -> Unit,
) {
    val visible = remember(state.rails, state.effectiveAdult) {
        DiscoverRails.visible(state.rails, state.effectiveAdult)
    }
    LazyColumn(
        contentPadding = PaddingValues(top = 8.dp, bottom = bottomPadding + 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(visible, key = { it.id }) { entry ->
            val rail = state.railStates[entry.id]
            // faixa que carregou sem nada (ex.: "Para você" sem biblioteca) não ocupa espaço
            if (rail == null || rail.loading || rail.error != null || rail.items.isNotEmpty()) {
                DiscoverRail(
                    id = entry.id,
                    rail = rail,
                    state = state,
                    onSeeAll = { onSeeAll(entry.id) },
                    onRetry = { onRetry(entry.id) },
                    onMediaClick = onMediaClick,
                )
            }
        }
        item(key = "customize") {
            IconButton(
                onClick = onCustomize,
                modifier = Modifier.padding(horizontal = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Tune,
                    contentDescription = stringResource(KMR.strings.discover_customize_rails),
                )
            }
        }
    }
}

@Composable
private fun DiscoverRail(
    id: String,
    rail: DiscoverScreenModel.RailState?,
    state: DiscoverScreenModel.State,
    onSeeAll: () -> Unit,
    onRetry: () -> Unit,
    onMediaClick: (DiscoverMedia) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp),
        ) {
            Text(
                text = railTitle(id),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSeeAll, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(KMR.strings.discover_see_all))
            }
        }
        val error = rail?.error
        val items = rail?.items.orEmpty()
        when {
            error != null -> Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            ) {
                Text(
                    text = discoverErrorText(error),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(MR.strings.action_retry))
                }
            }
            rail == null || (rail.loading && items.isEmpty()) -> DiscoverRailSkeleton()
            else -> LazyRow(
                contentPadding = PaddingValues(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(items, key = { _, media -> "rail_${id}_${media.id}" }) { index, media ->
                    val inLibrary = remember(media.id, state.libraryTitleToId) {
                        DiscoverLogic.findInLibrary(media, state.libraryTitleToId) != null
                    }
                    DiscoverCard(
                        media = media,
                        inLibrary = inLibrary,
                        onClick = { onMediaClick(media) },
                        onLongClick = { onMediaClick(media) },
                        rank = if (id == DiscoverRails.TRENDING) index + 1 else null,
                        modifier = Modifier.width(RAIL_CARD_WIDTH),
                    )
                }
            }
        }
    }
}

@Composable
private fun DiscoverRailSkeleton() {
    val transition = rememberInfiniteTransition(label = "discoverRailSkeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(tween(durationMillis = 800), RepeatMode.Reverse),
        label = "discoverRailSkeletonAlpha",
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(horizontal = 12.dp),
    ) {
        repeat(RAIL_SKELETON_COUNT) {
            Box(
                modifier = Modifier
                    .width(RAIL_CARD_WIDTH)
                    .aspectRatio(2f / 3f)
                    .alpha(pulse)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            )
        }
    }
}

private const val RAIL_SKELETON_COUNT = 4

/** Folha "Personalizar faixas": ligar/desligar, reordenar (↑↓), adicionar, remover as adicionadas, restaurar. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DiscoverRailsSheet(
    rails: List<RailEntry>,
    adult: Boolean,
    onUpdate: ((List<RailEntry>) -> List<RailEntry>) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var adding by remember { mutableStateOf(false) }
    // faixa de gênero privado (Ecchi) nem aparece na lista com o cofre trancado / +18 desligado
    val shown = rails.filter { DiscoverRails.visible(listOf(it.copy(enabled = true)), adult).isNotEmpty() }
    val taken = rails.map { it.id }.toSet()
    val moveUp = stringResource(KMR.strings.action_move_up)
    val moveDown = stringResource(KMR.strings.action_move_down)

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = stringResource(KMR.strings.discover_customize_rails),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            shown.forEachIndexed { index, entry ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Switch(
                        checked = entry.enabled,
                        onCheckedChange = { onUpdate { list -> DiscoverRails.toggle(list, entry.id) } },
                    )
                    Text(
                        text = railTitle(entry.id),
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp),
                    )
                    TextButton(
                        onClick = { onUpdate { list -> DiscoverRails.moveBy(list, entry.id, -1) } },
                        enabled = index > 0,
                        modifier = Modifier
                            .width(48.dp)
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = moveUp },
                    ) { Text("↑") }
                    TextButton(
                        onClick = { onUpdate { list -> DiscoverRails.moveBy(list, entry.id, 1) } },
                        enabled = index < shown.lastIndex,
                        modifier = Modifier
                            .width(48.dp)
                            .heightIn(min = 48.dp)
                            .semantics { contentDescription = moveDown },
                    ) { Text("↓") }
                    if (!DiscoverRails.isBuiltin(entry.id)) {
                        TextButton(
                            onClick = { onUpdate { list -> DiscoverRails.remove(list, entry.id) } },
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(KMR.strings.discover_rails_remove)) }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = { adding = !adding }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(KMR.strings.discover_rails_add))
                }
                TextButton(
                    onClick = { onUpdate { DiscoverRails.default() } },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(KMR.strings.discover_rails_restore)) }
            }
            if (adding) {
                val presets = DiscoverRails.PRESETS.filter { it !in taken }
                val genres = DiscoverTaxonomy.GENRES
                    .filter { it.id !in DiscoverTaxonomy.ADULT_GENRE_IDS || adult }
                    .filter { DiscoverRails.genreId(it.id) !in taken }
                val themes = DiscoverTaxonomy.THEMES.filter { DiscoverRails.themeId(it.tag) !in taken }
                FilterSectionText(stringResource(KMR.strings.discover_rails_presets)) {
                    presets.forEach { id ->
                        DiscoverChip(
                            label = railTitle(id),
                            selected = false,
                            excluded = false,
                            onClick = { onUpdate { list -> DiscoverRails.add(list, id) } },
                        )
                    }
                }
                FilterSectionText(stringResource(KMR.strings.discover_rails_genres)) {
                    genres.forEach { def ->
                        DiscoverChip(
                            label = def.label,
                            selected = false,
                            excluded = false,
                            onClick = { onUpdate { list -> DiscoverRails.add(list, DiscoverRails.genreId(def.id)) } },
                        )
                    }
                }
                FilterSectionText(stringResource(KMR.strings.discover_rails_themes)) {
                    themes.forEach { theme ->
                        DiscoverChip(
                            label = theme.label,
                            selected = false,
                            excluded = false,
                            onClick = { onUpdate { list -> DiscoverRails.add(list, DiscoverRails.themeId(theme.tag)) } },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverGrid(
    state: DiscoverScreenModel.State,
    bottomPadding: Dp,
    onLoadMore: () -> Unit,
    onRetryMore: () -> Unit,
    onMediaClick: (DiscoverMedia) -> Unit,
) {
    val gridState = rememberLazyGridState()

    // Troca de preset/filtro/obra-base: volta ao topo.
    LaunchedEffect(state.preset, state.filters, state.similarSeed) {
        gridState.scrollToItem(0)
    }

    LaunchedEffect(gridState, state.feed.size, state.hasMoreFeed, state.isLoadingMore, state.loadMoreError) {
        snapshotFlow {
            val info = gridState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            lastVisible to info.totalItemsCount
        }.collect { (lastVisible, total) ->
            if (total > 0 && lastVisible >= total - 6 && state.hasMoreFeed && !state.isLoadingMore &&
                !state.isLoading && !state.isRefreshing && state.loadMoreError == null
            ) {
                onLoadMore()
            }
        }
    }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Adaptive(minSize = 104.dp),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = bottomPadding + 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (state.isRefreshing) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "loading_bar") {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        if (state.partial) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "partial_warning") {
                Text(
                    text = stringResource(KMR.strings.discover_partial_error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }

        items(state.feed, key = { "feed_${it.id}" }) { media ->
            val inLibrary = remember(media.id, state.libraryTitleToId) {
                DiscoverLogic.findInLibrary(media, state.libraryTitleToId) != null
            }
            DiscoverCard(
                media = media,
                inLibrary = inLibrary,
                onClick = { onMediaClick(media) },
                onLongClick = { onMediaClick(media) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (state.isLoadingMore) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "feed_loading_more") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.5.dp)
                }
            }
        }

        val moreError = state.loadMoreError
        if (moreError != null) {
            item(span = { GridItemSpan(maxLineSpan) }, key = "feed_load_more_error") {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(KMR.strings.discover_load_more_error) + ": " +
                            discoverErrorText(moreError),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetryMore, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(MR.strings.action_retry))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverCard(
    media: DiscoverMedia,
    inLibrary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Toque longo = prévia (capa, nota, gêneros, sinopse). */
    onLongClick: (() -> Unit)? = null,
    /** Posição no ranking ("Em alta"). */
    rank: Int? = null,
) {
    val description = media.averageScore
        ?.let { stringResource(KMR.strings.discover_card_desc, media.title, it) }
        ?: media.title
    val country = countryLabel(media.countryOfOrigin)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(role = Role.Button, onClick = onClick, onLongClick = onLongClick)
            .semantics(mergeDescendants = true) { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(4.dp),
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
            if (country != null) {
                Surface(
                    color = Color.Black.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(4.dp),
                ) {
                    Text(
                        text = country,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            if (media.averageScore != null) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(4.dp),
                ) {
                    Text(
                        text = "★ ${media.averageScore}%",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                    )
                }
            }
            if (inLibrary) {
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
            text = (rank?.let { "#$it " } ?: "") + media.title,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        // Artur: leitores (popularidade do AniList = pessoas com a obra na lista) e status, abaixo do título
        val detalhes = listOfNotNull(
            media.popularity.takeIf { it > 0 }
                ?.let { stringResource(KMR.strings.discover_card_leitores, DiscoverLogic.abreviarQuantidade(it)) },
            statusLabel(media.status),
        )
        if (detalhes.isNotEmpty()) {
            Text(
                text = detalhes.joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        media.because?.let { because ->
            Text(
                text = stringResource(KMR.strings.discover_because, because),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun DiscoverFilterSheet(
    state: DiscoverScreenModel.State,
    screenModel: DiscoverScreenModel,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val filters = state.filters
    val inAdultMode = state.isVaultUnlocked && state.adultModeEnabled

    var query by remember { mutableStateOf("") }
    val q = DiscoverLogic.normalizeTitle(query)
    // Bloqueados continuam na lista (apagados) para poder desbloquear com um toque; os compostos que usam um
    // gênero bloqueado somem, como antes.
    val genreDefs = DiscoverTaxonomy.GENRES.filter { def ->
        (inAdultMode || def.id !in DiscoverTaxonomy.ADULT_GENRE_IDS) &&
            (DiscoverMarks.blockKey(def) != null || def.genres.none { it in state.blockedGenres }) &&
            (q.isEmpty() || DiscoverLogic.normalizeTitle(def.label).contains(q))
    }
    val themes = DiscoverTaxonomy.THEMES.filter { theme ->
        (q.isEmpty() || DiscoverLogic.normalizeTitle(theme.label).contains(q))
    }
    // Temas privados que não repetem os públicos da taxonomia
    val privateThemes = DISCOVER_PRIVATE_THEMES.filter { item ->
        item.apiName !in DiscoverLogic.TAGS &&
            (q.isEmpty() || DiscoverLogic.normalizeTitle(item.label).contains(q))
    }
    val favGenreDefs = genreDefs.filter { it.id in state.favGenres }
    val favThemes = themes.filter { it.tag in state.favTags }

    @Composable
    fun GenreChip(def: DiscoverGenre) {
        val blockKey = DiscoverMarks.blockKey(def)
        val blocked = blockKey != null && blockKey in state.blockedGenres
        val single = def.genres.singleOrNull()?.takeIf { def.tags.isEmpty() }
        DiscoverMarkChip(
            label = def.label,
            selected = def.id in filters.genreIds,
            excluded = single != null && single in state.tempExcludedGenres,
            blocked = blocked,
            favorite = def.id in state.favGenres,
            canBlock = blockKey != null,
            markable = DiscoverMarks.isMarkable(def.id),
            onClick = {
                if (blocked && blockKey != null) {
                    screenModel.setFilterBlocked(blockKey, false, false)
                } else {
                    screenModel.toggleGenreId(def.id)
                }
            },
            onDoubleClick = single?.let { g -> { screenModel.toggleTempExcludeGenre(g) } },
            onBlock = { blockKey?.let { screenModel.setFilterBlocked(it, false, !blocked) } },
            onFavorite = { screenModel.setFilterFavorite(def.id, false, def.id !in state.favGenres) },
        )
    }

    @Composable
    fun ThemeChip(item: DiscoverTheme) {
        val blocked = item.tag in state.blockedTags
        DiscoverMarkChip(
            label = item.label,
            selected = item.tag in filters.tags,
            excluded = item.tag in state.tempExcludedTags,
            blocked = blocked,
            favorite = item.tag in state.favTags,
            canBlock = true,
            markable = true,
            onClick = {
                if (blocked) screenModel.setFilterBlocked(item.tag, true, false) else screenModel.toggleTag(item.tag)
            },
            onDoubleClick = { screenModel.toggleTempExcludeTag(item.tag) },
            onBlock = { screenModel.setFilterBlocked(item.tag, true, !blocked) },
            onFavorite = { screenModel.setFilterFavorite(item.tag, true, item.tag !in state.favTags) },
        )
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (state.activeFilterCount > 0) {
                        stringResource(KMR.strings.discover_filters_count, state.activeFilterCount)
                    } else {
                        stringResource(KMR.strings.discover_filters)
                    },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = screenModel::clearFilters,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(KMR.strings.discover_filters_clear))
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text(stringResource(KMR.strings.discover_filters_search)) },
                modifier = Modifier.fillMaxWidth(),
            )

            if (favGenreDefs.isNotEmpty() || favThemes.isNotEmpty()) {
                FilterSection(KMR.strings.discover_favorites) {
                    favGenreDefs.forEach { GenreChip(it) }
                    favThemes.forEach { ThemeChip(it) }
                }
            }

            FilterSection(KMR.strings.discover_sort_by) {
                val sorts = listOf(
                    null to KMR.strings.discover_sort_default,
                    DiscoverSort.UPDATED to KMR.strings.discover_sort_updated,
                    DiscoverSort.NEWEST to KMR.strings.discover_sort_newest,
                    DiscoverSort.TITLE to KMR.strings.discover_sort_title,
                )
                sorts.forEach { (sort, labelRes) ->
                    DiscoverChip(
                        label = stringResource(labelRes),
                        selected = filters.sort == sort,
                        excluded = false,
                        onClick = { screenModel.selectSort(sort) },
                    )
                }
            }

            FilterSection(KMR.strings.discover_status) {
                val statuses = listOf(
                    null to KMR.strings.discover_all,
                    "RELEASING" to KMR.strings.discover_status_releasing,
                    "FINISHED" to KMR.strings.discover_status_finished,
                )
                statuses.forEach { (code, labelRes) ->
                    DiscoverChip(
                        label = stringResource(labelRes),
                        selected = filters.status == code,
                        excluded = false,
                        onClick = { screenModel.selectStatus(code) },
                    )
                }
            }

            Text(
                text = stringResource(KMR.strings.discover_filters_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (genreDefs.isNotEmpty()) {
                FilterSectionText(
                    stringResource(KMR.strings.discover_genres) +
                        countSuffix(genreDefs.count { it.id in filters.genreIds }),
                ) {
                    genreDefs.forEach { GenreChip(it) }
                }
            }

            DiscoverTaxonomy.THEME_GROUPS.forEach { group ->
                val items = themes.filter { it.group == group }
                if (items.isNotEmpty()) {
                    FilterSectionText(
                        stringResource(KMR.strings.discover_themes) + " · " + group +
                            countSuffix(items.count { it.tag in filters.tags }),
                    ) {
                        items.forEach { ThemeChip(it) }
                    }
                }
            }
            // Modo privado: só com o cofre aberto; os temas privados só com +18 ligado.
            if (state.isVaultUnlocked) {
                FilterSection(KMR.strings.discover_private_section) {
                    DiscoverChip(
                        label = stringResource(KMR.strings.discover_adult_toggle),
                        selected = state.adultModeEnabled,
                        excluded = false,
                        isAlertSelected = true,
                        onClick = screenModel::toggleAdultMode,
                    )
                }
                if (inAdultMode && privateThemes.isNotEmpty()) {
                    FilterSection(KMR.strings.discover_private_themes) {
                        privateThemes.forEach { item ->
                            // Temas privados: sem bloquear/favoritar (nada privado vai para o disco); só desbloqueia
                            // o que já estava bloqueado de antes.
                            val blocked = item.apiName in state.blockedTags
                            DiscoverChip(
                                label = item.label,
                                selected = item.apiName in filters.tags,
                                excluded = item.apiName in state.tempExcludedTags,
                                blocked = blocked,
                                onClick = {
                                    if (blocked) {
                                        screenModel.setFilterBlocked(item.apiName, true, false)
                                    } else {
                                        screenModel.toggleTag(item.apiName)
                                    }
                                },
                                onDoubleClick = { screenModel.toggleTempExcludeTag(item.apiName) },
                            )
                        }
                    }
                }
            }

            if (state.tempExcludedGenres.isNotEmpty() || state.tempExcludedTags.isNotEmpty()) {
                TextButton(
                    onClick = screenModel::clearTempExclusions,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(KMR.strings.discover_clear_excluded))
                }
            }
        }
    }
}

private fun countSuffix(n: Int): String = if (n > 0) " ($n)" else ""

@Composable
private fun FilterSection(
    title: dev.icerock.moko.resources.StringResource,
    content: @Composable () -> Unit,
) = FilterSectionText(stringResource(title), content)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterSectionText(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun DiscoverSeedDialog(
    choices: List<String>,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(choices, query) {
        val q = DiscoverLogic.normalizeTitle(query)
        if (q.isEmpty()) {
            choices.take(SEED_LIST_LIMIT)
        } else {
            choices.filter { DiscoverLogic.normalizeTitle(it).contains(q) }.take(SEED_LIST_LIMIT)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(KMR.strings.discover_pick_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(KMR.strings.discover_pick_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (query.isNotBlank()) {
                    TextButton(
                        onClick = { onPick(query) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(KMR.strings.discover_similar_use_text, query.trim()))
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 320.dp),
                ) {
                    items(filtered, key = { it }) { title ->
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { onPick(title) }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(MR.strings.action_close))
            }
        },
    )
}

private const val SEED_LIST_LIMIT = 60

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DiscoverChip(
    label: String,
    selected: Boolean,
    excluded: Boolean,
    onClick: () -> Unit,
    onDoubleClick: (() -> Unit)? = null,
    isAlertSelected: Boolean = false,
    blocked: Boolean = false,
    onLongClick: (() -> Unit)? = null,
) {
    val containerColor = when {
        excluded -> MaterialTheme.colorScheme.errorContainer
        selected && isAlertSelected -> MaterialTheme.colorScheme.errorContainer
        selected -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val contentColor = when {
        excluded -> MaterialTheme.colorScheme.onErrorContainer
        selected && isAlertSelected -> MaterialTheme.colorScheme.onErrorContainer
        selected -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val border = if (selected || excluded) {
        null
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    }

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = containerColor,
        contentColor = contentColor,
        border = border,
        modifier = Modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .alpha(if (blocked) 0.4f else 1f)
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onDoubleClick = onDoubleClick,
                onLongClick = onLongClick,
            ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(horizontal = 12.dp),
        ) {
            if (blocked) {
                Icon(
                    painter = painterResource(R.drawable.ic_skull),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
            if (excluded) {
                Icon(
                    imageVector = Icons.Outlined.Close,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                textDecoration = if (excluded || blocked) TextDecoration.LineThrough else null,
                maxLines = 1,
            )
        }
    }
}

/**
 * Chip de gênero/tema: toque curto seleciona (ou desbloqueia, se apagado); toque longo mostra ao lado dois botões
 * pequenos, caveira (bloquear/desbloquear) e coração (favoritar/desfavoritar).
 */
@Composable
private fun DiscoverMarkChip(
    label: String,
    selected: Boolean,
    excluded: Boolean,
    blocked: Boolean,
    favorite: Boolean,
    canBlock: Boolean,
    markable: Boolean,
    onClick: () -> Unit,
    onDoubleClick: (() -> Unit)?,
    onBlock: () -> Unit,
    onFavorite: () -> Unit,
) {
    var actionsOpen by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        DiscoverChip(
            label = label,
            selected = selected,
            excluded = excluded,
            blocked = blocked,
            onClick = onClick,
            onDoubleClick = onDoubleClick,
            onLongClick = if (markable) ({ actionsOpen = !actionsOpen }) else null,
        )
        if (actionsOpen && markable) {
            if (canBlock) {
                IconButton(
                    onClick = {
                        onBlock()
                        actionsOpen = false
                    },
                    modifier = Modifier.size(32.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_skull),
                        contentDescription = stringResource(
                            if (blocked) KMR.strings.discover_unblock else KMR.strings.discover_block,
                        ),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            IconButton(
                onClick = {
                    onFavorite()
                    actionsOpen = false
                },
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Favorite,
                    contentDescription = stringResource(
                        if (favorite) KMR.strings.discover_unfavorite else KMR.strings.discover_favorite,
                    ),
                    tint = if (favorite) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}
// KMK <--

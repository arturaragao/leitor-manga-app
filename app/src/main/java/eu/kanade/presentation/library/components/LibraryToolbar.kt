package eu.kanade.presentation.library.components

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDone
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material.icons.outlined.FlipToBack
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.components.SearchToolbar
import eu.kanade.tachiyomi.ui.library.LibraryScreenModel.SyncIndicator
import eu.kanade.tachiyomi.ui.library.StatusLeitura
import kotlinx.collections.immutable.persistentListOf
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.i18n.sy.SYMR
import tachiyomi.presentation.core.components.Pill
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.theme.active

@Composable
fun LibraryToolbar(
    hasActiveFilters: Boolean,
    selectedCount: Int,
    title: LibraryToolbarTitle,
    onClickUnselectAll: () -> Unit,
    onClickSelectAll: () -> Unit,
    onClickInvertSelection: () -> Unit,
    onClickFilter: () -> Unit,
    onClickRefresh: () -> Unit,
    onClickGlobalUpdate: () -> Unit,
    onClickOpenRandomManga: () -> Unit,
    onClickSyncNow: () -> Unit,
    // SY -->
    onClickSyncExh: (() -> Unit)?,
    isSyncEnabled: Boolean,
    // SY <--
    searchQuery: String?,
    onSearchQueryChange: (String?) -> Unit,
    scrollBehavior: TopAppBarScrollBehavior?,
    onInvalidateDownloadCache: (Context) -> Unit,
    // KMK -->
    isSecretMode: Boolean = false,
    onClickSecretTab: () -> Unit = {},
    onClickConfigureSecretTab: () -> Unit = {},
    syncIndicator: SyncIndicator = SyncIndicator.HIDDEN,
    onClickSyncIndicator: () -> Unit = {},
    filtroStatus: StatusLeitura? = StatusLeitura.LENDO,
    onFiltroStatus: (StatusLeitura?) -> Unit = {},
    // KMK <--
) = when {
    selectedCount > 0 -> LibrarySelectionToolbar(
        selectedCount = selectedCount,
        onClickUnselectAll = onClickUnselectAll,
        onClickSelectAll = onClickSelectAll,
        onClickInvertSelection = onClickInvertSelection,
    )
    else -> LibraryRegularToolbar(
        title = title,
        hasFilters = hasActiveFilters,
        searchQuery = searchQuery,
        onSearchQueryChange = onSearchQueryChange,
        onClickFilter = onClickFilter,
        onClickRefresh = onClickRefresh,
        onClickGlobalUpdate = onClickGlobalUpdate,
        onClickOpenRandomManga = onClickOpenRandomManga,
        onClickSyncNow = onClickSyncNow,
        // SY -->
        onClickSyncExh = onClickSyncExh,
        isSyncEnabled = isSyncEnabled,
        // SY <--
        scrollBehavior = scrollBehavior,
        onInvalidateDownloadCache = onInvalidateDownloadCache,
        // KMK -->
        isSecretMode = isSecretMode,
        onClickSecretTab = onClickSecretTab,
        onClickConfigureSecretTab = onClickConfigureSecretTab,
        syncIndicator = syncIndicator,
        onClickSyncIndicator = onClickSyncIndicator,
        filtroStatus = filtroStatus,
        onFiltroStatus = onFiltroStatus,
        // KMK <--
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LibraryRegularToolbar(
    title: LibraryToolbarTitle,
    hasFilters: Boolean,
    searchQuery: String?,
    onSearchQueryChange: (String?) -> Unit,
    onClickFilter: () -> Unit,
    onClickRefresh: () -> Unit,
    onClickGlobalUpdate: () -> Unit,
    @Suppress("UNUSED_PARAMETER")
    onClickOpenRandomManga: () -> Unit,
    onClickSyncNow: () -> Unit,
    // SY -->
    @Suppress("UNUSED_PARAMETER")
    onClickSyncExh: (() -> Unit)?,
    isSyncEnabled: Boolean,
    // SY <--
    scrollBehavior: TopAppBarScrollBehavior?,
    @Suppress("UNUSED_PARAMETER")
    onInvalidateDownloadCache: (Context) -> Unit,
    // KMK -->
    isSecretMode: Boolean = false,
    onClickSecretTab: () -> Unit = {},
    onClickConfigureSecretTab: () -> Unit = {},
    syncIndicator: SyncIndicator = SyncIndicator.HIDDEN,
    onClickSyncIndicator: () -> Unit = {},
    filtroStatus: StatusLeitura? = StatusLeitura.LENDO,
    onFiltroStatus: (StatusLeitura?) -> Unit = {},
    // KMK <--
) {
    val pillAlpha = if (isSystemInDarkTheme()) 0.12f else 0.08f
    Column(modifier = Modifier.fillMaxWidth()) {
        SearchToolbar(
            titleContent = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.combinedClickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = {},
                        onLongClick = onClickSecretTab,
                    ),
                ) {
                    Text(
                        text = title.text,
                        maxLines = 1,
                        modifier = Modifier.weight(1f, false),
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (title.numberOfManga != null) {
                        Pill(
                            text = "${title.numberOfManga}",
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = pillAlpha),
                            fontSize = 14.sp,
                        )
                    }
                    // KMK -->
                    if (syncIndicator != SyncIndicator.HIDDEN) {
                        val (icon, tint) = when (syncIndicator) {
                            SyncIndicator.SYNCING -> Icons.Outlined.Sync to LocalContentColor.current.copy(alpha = 0.55f)
                            SyncIndicator.SYNCED -> Icons.Outlined.CloudDone to LocalContentColor.current.copy(alpha = 0.5f)
                            SyncIndicator.ERROR -> Icons.Outlined.CloudOff to MaterialTheme.colorScheme.error
                            SyncIndicator.HIDDEN -> Icons.Outlined.CloudDone to LocalContentColor.current
                        }
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier
                                .padding(start = 6.dp)
                                .size(16.dp)
                                .let { mod ->
                                    if (syncIndicator == SyncIndicator.ERROR) {
                                        mod.clickable(onClick = onClickSyncIndicator)
                                    } else {
                                        mod
                                    }
                                },
                        )
                    }
                    // KMK <--
                }
            },
            searchQuery = searchQuery,
            onChangeSearchQuery = onSearchQueryChange,
            actions = {
                val filterTint = if (hasFilters) MaterialTheme.colorScheme.active else LocalContentColor.current
                AppBarActions(
                    persistentListOf(
                        AppBar.Action(
                            title = stringResource(MR.strings.action_filter),
                            icon = Icons.Outlined.FilterList,
                            iconTint = filterTint,
                            onClick = onClickFilter,
                        ),
                        AppBar.OverflowAction(
                            title = stringResource(MR.strings.action_update_library),
                            onClick = onClickGlobalUpdate,
                        ),
                        AppBar.OverflowAction(
                            title = stringResource(MR.strings.action_update_category),
                            onClick = onClickRefresh,
                        ),
                    ).builder().apply {
                        // KMK -->
                        if (isSecretMode) {
                            add(
                                0,
                                AppBar.Action(
                                    title = stringResource(KMR.strings.action_lock_secret_tab),
                                    icon = Icons.Outlined.LockOpen,
                                    iconTint = MaterialTheme.colorScheme.active,
                                    onClick = onClickSecretTab,
                                ),
                            )
                            add(
                                AppBar.OverflowAction(
                                    title = stringResource(KMR.strings.action_configure_secret_tab),
                                    onClick = onClickConfigureSecretTab,
                                ),
                            )
                        }
                        // KMK <--
                        // SY -->
                        if (isSyncEnabled) {
                            add(
                                AppBar.OverflowAction(
                                    title = stringResource(SYMR.strings.sync_library),
                                    onClick = onClickSyncNow,
                                ),
                            )
                        }
                        // SY <--
                    }.build(),
                )
            },
            scrollBehavior = scrollBehavior,
        )
        // KMK -->
        // Artur: filtros de status numa fileira própria abaixo do título para não cortar nenhum nome
        if (searchQuery == null) {
            FiltroStatusChips(
                selecionado = filtroStatus,
                onSelecionar = onFiltroStatus,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        // KMK <--
    }
}

@Composable
private fun LibrarySelectionToolbar(
    selectedCount: Int,
    onClickUnselectAll: () -> Unit,
    onClickSelectAll: () -> Unit,
    onClickInvertSelection: () -> Unit,
) {
    AppBar(
        titleContent = { Text(text = "$selectedCount") },
        actions = {
            AppBarActions(
                persistentListOf(
                    AppBar.Action(
                        title = stringResource(MR.strings.action_select_all),
                        icon = Icons.Outlined.SelectAll,
                        onClick = onClickSelectAll,
                    ),
                    AppBar.Action(
                        title = stringResource(MR.strings.action_select_inverse),
                        icon = Icons.Outlined.FlipToBack,
                        onClick = onClickInvertSelection,
                    ),
                ),
            )
        },
        isActionMode = true,
        onCancelActionMode = onClickUnselectAll,
    )
}

// KMK -->
/** Artur: chips compactos de status ao lado do título (Lendo, Plano de ler, Em pausa, Concluído, Todos). */
@Composable
private fun FiltroStatusChips(
    selecionado: StatusLeitura?,
    onSelecionar: (StatusLeitura?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val opcoes = listOf(
        StatusLeitura.LENDO to KMR.strings.status_leitura_lendo,
        StatusLeitura.PLANO to KMR.strings.status_leitura_plano,
        StatusLeitura.PAUSA to KMR.strings.status_leitura_pausa,
        StatusLeitura.CONCLUIDO to KMR.strings.status_leitura_concluido,
        null to KMR.strings.status_leitura_todos,
    )
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.horizontalScroll(rememberScrollState()),
    ) {
        opcoes.forEach { (status, texto) ->
            val ativo = status == selecionado
            Surface(
                onClick = { onSelecionar(status) },
                shape = CircleShape,
                color = if (ativo) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                contentColor = if (ativo) {
                    MaterialTheme.colorScheme.onSecondaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                border = if (ativo) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Text(
                    text = stringResource(texto),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}
// KMK <--

@Immutable
data class LibraryToolbarTitle(
    val text: String,
    val numberOfManga: Int? = null,
)

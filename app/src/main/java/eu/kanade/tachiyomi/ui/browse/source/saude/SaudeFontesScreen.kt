package eu.kanade.tachiyomi.ui.browse.source.saude

import android.webkit.CookieManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.presentation.components.AppBar
import eu.kanade.presentation.components.AppBarActions
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import kotlinx.collections.immutable.persistentListOf
import mihon.feature.migration.config.MigrationConfigScreen
import mihon.feature.migration.list.MigrationListScreen
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.components.material.Scaffold
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.screens.LoadingScreen
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.Locale

// KMK -->
/** Navegar › Extensões › ⋮ › "Saúde das fontes": verde/vermelho por fonte, tempo e erro; migração das obras de fonte quebrada. */
class SaudeFontesScreen : Screen() {

    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow
        val screenModel = rememberScreenModel { SaudeFontesScreenModel() }
        val state by screenModel.state.collectAsState()
        var ultimoWebViewId by rememberSaveable { mutableStateOf<Long?>(null) }

        // Ao voltar do WebView (login/Cloudflare), grava os cookies e retesta a fonte sozinho.
        LaunchedEffect(Unit) {
            val id = ultimoWebViewId
            if (id != null) {
                ultimoWebViewId = null
                runCatching { CookieManager.getInstance().flush() }
                screenModel.testarUma(id)
            }
        }

        Scaffold(
            topBar = { scrollBehavior ->
                AppBar(
                    title = stringResource(KMR.strings.saude_fontes_titulo),
                    subtitle = if (state.carregando) {
                        null
                    } else {
                        stringResource(KMR.strings.saude_fontes_resumo, state.itens.size - state.falhas, state.falhas)
                    },
                    navigateUp = navigator::pop,
                    actions = {
                        AppBarActions(
                            persistentListOf(
                                AppBar.Action(
                                    title = stringResource(KMR.strings.saude_fontes_testar_de_novo),
                                    icon = Icons.Outlined.Refresh,
                                    onClick = screenModel::testar,
                                    enabled = !state.testando,
                                ),
                            ),
                        )
                    },
                    scrollBehavior = scrollBehavior,
                )
            },
        ) { contentPadding ->
            if (state.carregando) {
                LoadingScreen()
                return@Scaffold
            }
            LazyColumn(contentPadding = contentPadding) {
                items(state.itens, key = { it.sourceId }) { item ->
                    LinhaFonte(
                        item = item,
                        // KMK --> Artur: tocar numa fonte com falha abre o site dela (login, Cloudflare)
                        onAbrirSite = item.url?.let { url ->
                            {
                                ultimoWebViewId = item.sourceId
                                navigator.push(WebViewScreen(url = url, initialTitle = item.nome, sourceId = item.sourceId))
                            }
                        },
                        onTestar = { screenModel.testarUma(item.sourceId) },
                        // KMK <--
                        onMigrar = {
                            val migrationSources = Injekt.get<SourcePreferences>().migrationSources().get()
                            navigator.push(
                                if (migrationSources.isNotEmpty()) {
                                    MigrationListScreen(item.obras, null)
                                } else {
                                    MigrationConfigScreen(item.obras)
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}

private val VerdeSaude = Color(0xFF7CC49A)
private val VermelhoSaude = Color(0xFFE5898B)

@Composable
private fun LinhaFonte(
    item: SaudeFontesScreenModel.Item,
    onAbrirSite: (() -> Unit)?,
    onTestar: () -> Unit,
    onMigrar: () -> Unit,
) {
    val r = item.resultado
    val falhou = r is SaudeFontesScreenModel.Resultado.Falha
    val motivo = (r as? SaudeFontesScreenModel.Resultado.Falha)?.erro?.let { SaudeFontesMotivo.classificar(it) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = falhou && onAbrirSite != null) { onAbrirSite?.invoke() }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(modifier = Modifier.size(14.dp), contentAlignment = Alignment.Center) {
            when (r) {
                SaudeFontesScreenModel.Resultado.Testando -> CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                )
                else -> Box(
                    modifier = Modifier
                        .size(12.dp)
                        .background(
                            color = when (r) {
                                is SaudeFontesScreenModel.Resultado.Ok -> VerdeSaude
                                is SaudeFontesScreenModel.Resultado.Falha -> VermelhoSaude
                                else -> MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = CircleShape,
                        ),
                )
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = item.nome,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = detalhe(item),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (r is SaudeFontesScreenModel.Resultado.Falha && item.obras.isNotEmpty()) {
            TextButton(onClick = onMigrar) {
                Text(stringResource(KMR.strings.saude_fontes_migrar, item.obras.size))
            }
        }
        // KMK -->
        if (falhou && onAbrirSite != null && SaudeFontesMotivo.abrirSiteAjuda(motivo)) {
            TextButton(onClick = onAbrirSite) {
                Text(stringResource(KMR.strings.saude_fontes_abrir_webview))
            }
        }
        if (falhou) {
            IconButton(onClick = onTestar) {
                Icon(
                    imageVector = Icons.Outlined.Refresh,
                    contentDescription = stringResource(KMR.strings.saude_fontes_testar_de_novo),
                )
            }
        }
        // KMK <--
    }
}

@Composable
private fun detalhe(item: SaudeFontesScreenModel.Item): String {
    val biblioteca = if (item.obras.isEmpty()) {
        ""
    } else {
        " · " + stringResource(KMR.strings.saude_fontes_na_biblioteca, item.obras.size)
    }
    return when (val r = item.resultado) {
        SaudeFontesScreenModel.Resultado.Pendente -> stringResource(KMR.strings.saude_fontes_na_fila)
        SaudeFontesScreenModel.Resultado.Testando -> stringResource(KMR.strings.saude_fontes_testando)
        is SaudeFontesScreenModel.Resultado.Ok ->
            stringResource(KMR.strings.saude_fontes_ok, segundos(r.ms), r.obras) + biblioteca
        is SaudeFontesScreenModel.Resultado.Falha -> {
            val motivo = when {
                r.tempoEsgotado -> stringResource(KMR.strings.saude_fontes_tempo_esgotado)
                r.erro.isNullOrBlank() -> stringResource(KMR.strings.saude_fontes_vazia)
                // KMK -->
                else -> motivoClaro(SaudeFontesMotivo.classificar(r.erro), r.erro.orEmpty())
                // KMK <--
            }
            stringResource(KMR.strings.saude_fontes_falhou, segundos(r.ms), motivo) + biblioteca
        }
    }
}

// KMK -->
@Composable
private fun motivoClaro(motivo: SaudeFontesMotivo.Motivo?, cru: String): String = when (motivo) {
    is SaudeFontesMotivo.Motivo.ForaDoAr -> stringResource(KMR.strings.saude_fontes_motivo_fora_do_ar, motivo.codigo)
    is SaudeFontesMotivo.Motivo.Cloudflare -> stringResource(KMR.strings.saude_fontes_motivo_cloudflare)
    is SaudeFontesMotivo.Motivo.Login -> if (motivo.discord) {
        stringResource(KMR.strings.saude_fontes_motivo_login_discord)
    } else if (motivo.verificacao) {
        stringResource(KMR.strings.fontes_obra_erro_verificacao)
    } else {
        stringResource(KMR.strings.saude_fontes_motivo_login)
    }
    is SaudeFontesMotivo.Motivo.EnderecoMudou -> stringResource(KMR.strings.saude_fontes_motivo_endereco, motivo.codigo)
    SaudeFontesMotivo.Motivo.MuitosPedidos -> stringResource(KMR.strings.saude_fontes_motivo_muitos)
    SaudeFontesMotivo.Motivo.SemConexao -> stringResource(KMR.strings.saude_fontes_motivo_sem_conexao)
    SaudeFontesMotivo.Motivo.Certificado -> stringResource(KMR.strings.saude_fontes_motivo_certificado)
    is SaudeFontesMotivo.Motivo.OutroHttp -> stringResource(KMR.strings.saude_fontes_motivo_http, motivo.codigo)
    SaudeFontesMotivo.Motivo.Assinantes -> stringResource(KMR.strings.fontes_obra_erro_assinantes)
    SaudeFontesMotivo.Motivo.Demorou -> stringResource(KMR.strings.saude_fontes_tempo_esgotado)
    is SaudeFontesMotivo.Motivo.Outro, null -> cru
}
// KMK <--

private fun segundos(ms: Long): String = String.format(Locale.getDefault(), "%.1f s", ms / 1000.0)
// KMK <--

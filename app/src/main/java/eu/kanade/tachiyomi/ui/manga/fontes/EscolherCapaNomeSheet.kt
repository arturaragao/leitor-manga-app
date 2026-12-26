package eu.kanade.tachiyomi.ui.manga.fontes

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

// KMK -->
private sealed interface OpcaoCapa {
    data object Atual : OpcaoCapa
    data class Url(val url: String, val sourceId: Long?) : OpcaoCapa
}

/**
 * Folha "Escolher capa e nome": capas (a atual primeiro, depois as das fontes achadas em "Fontes desta obra" e as
 * [capas] extras, ex. AniList/MangaDex) e nomes com rádio ([opcoesNome] = rótulo → nome; padrão = EN quando existir).
 * "Aplicar" grava nome personalizado e capa personalizada; "Voltar ao original" tira os dois.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EscolherCapaNomeSheet(
    manga: Manga,
    opcoesNome: List<Pair<String, String>>,
    capas: List<String>,
    onDismiss: () -> Unit,
    onVerCapa: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fontes by remember(manga.id, manga.source, manga.url) { FontesDaObra.estado(manga) }.collectAsState()

    val opcoesCapa = remember(manga.ogThumbnailUrl, fontes.capas, capas) {
        val daFonte = fontes.capas.associate { it.url to it.sourceId }
        val atual = setOfNotNull(manga.ogThumbnailUrl, manga.thumbnailUrl)
        listOf<OpcaoCapa>(OpcaoCapa.Atual) +
            (fontes.capas.map { it.url } + capas)
                .map { it.trim() }
                .filter { it.startsWith("http") && it !in atual }
                .distinct()
                .map { OpcaoCapa.Url(it, daFonte[it]) }
    }
    val rotuloAtual = stringResource(KMR.strings.capa_nome_atual)
    val nomes = remember(opcoesNome, manga.title, rotuloAtual) {
        val limpos = opcoesNome.filter { it.second.isNotBlank() }.distinctBy { FontesDaObraLogic.normalizar(it.second) }
        if (limpos.any { it.second.trim() == manga.title }) limpos else listOf(rotuloAtual to manga.title) + limpos
    }
    var capaEscolhida by remember(manga.id) { mutableStateOf<OpcaoCapa>(OpcaoCapa.Atual) }
    var nomeEscolhido by remember(manga.id, nomes) {
        mutableStateOf(
            nomes.indexOfFirst { it.first.equals("EN", ignoreCase = true) }
                .takeIf { it >= 0 }
                ?: nomes.indexOfFirst { it.second.trim() == manga.title }.coerceAtLeast(0),
        )
    }
    var ocupado by remember { mutableStateOf(false) }

    val textoAplicado = stringResource(KMR.strings.capa_nome_ok)
    val textoOriginal = stringResource(KMR.strings.capa_nome_original_ok)

    fun avisar(resultado: CapaNomeAplicar.Resultado, ok: String) {
        when (resultado) {
            CapaNomeAplicar.Resultado.Ok -> {
                context.toast(ok)
                onDismiss()
            }
            CapaNomeAplicar.Resultado.SoBiblioteca -> context.toast(KMR.strings.capa_nome_so_biblioteca)
            is CapaNomeAplicar.Resultado.Erro -> context.toast(
                context.stringResource(KMR.strings.capa_nome_erro, resultado.mensagem),
            )
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(KMR.strings.capa_nome_titulo),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (onVerCapa != null) {
                    TextButton(onClick = {
                        onDismiss()
                        onVerCapa()
                    }) { Text(stringResource(KMR.strings.capa_nome_ver_capa)) }
                }
            }

            Text(text = stringResource(KMR.strings.capa_nome_capas), style = MaterialTheme.typography.titleSmall)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                opcoesCapa.forEachIndexed { i, opcao ->
                    val modelo: Any = when (opcao) {
                        OpcaoCapa.Atual -> manga
                        is OpcaoCapa.Url -> if (opcao.sourceId != null) {
                            // Fetcher de capa do app: usa cliente e headers da fonte.
                            MangaCover(
                                mangaId = -1L - i,
                                sourceId = opcao.sourceId,
                                isMangaFavorite = false,
                                ogUrl = opcao.url,
                                lastModified = 0L,
                            )
                        } else {
                            opcao.url
                        }
                    }
                    val selecionada = capaEscolhida == opcao
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        AsyncImage(
                            model = modelo,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(76.dp)
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(8.dp))
                                .border(
                                    width = if (selecionada) 3.dp else 1.dp,
                                    color = if (selecionada) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    shape = RoundedCornerShape(8.dp),
                                )
                                .clickable { capaEscolhida = opcao },
                        )
                        if (opcao == OpcaoCapa.Atual) {
                            Text(text = rotuloAtual, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            Text(text = stringResource(KMR.strings.capa_nome_nomes), style = MaterialTheme.typography.titleSmall)
            Column {
                nomes.forEachIndexed { i, (rotulo, nome) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .selectable(selected = nomeEscolhido == i, role = Role.RadioButton) { nomeEscolhido = i }
                            .padding(vertical = 2.dp),
                    ) {
                        RadioButton(selected = nomeEscolhido == i, onClick = null, modifier = Modifier.padding(8.dp))
                        Text(
                            text = rotulo,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.width(52.dp),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = nome,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                TextButton(
                    enabled = !ocupado,
                    onClick = {
                        ocupado = true
                        scope.launch {
                            avisar(CapaNomeAplicar.voltarAoOriginal(manga), textoOriginal)
                            ocupado = false
                        }
                    },
                ) {
                    Text(stringResource(KMR.strings.capa_nome_original))
                }
                Spacer(modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_cancel)) }
                Button(
                    enabled = !ocupado,
                    onClick = {
                        val capa = capaEscolhida as? OpcaoCapa.Url
                        val nome = nomes.getOrNull(nomeEscolhido)?.second?.trim()?.takeUnless { it == manga.title }
                        if (capa == null && nome == null) {
                            onDismiss()
                        } else {
                            ocupado = true
                            scope.launch {
                                avisar(CapaNomeAplicar.aplicar(manga, nome, capa?.url, capa?.sourceId), textoAplicado)
                                ocupado = false
                            }
                        }
                    },
                ) {
                    Text(stringResource(KMR.strings.capa_nome_aplicar))
                }
            }
        }
    }
}
// KMK <--

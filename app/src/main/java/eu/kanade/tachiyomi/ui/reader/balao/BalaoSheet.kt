package eu.kanade.tachiyomi.ui.reader.balao

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

// KMK -->
/** Folha inferior do toque longo no texto: palavras tocáveis, abas Dicionário | Tradução (automáticas), Copiar, Abrir em outro app. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BalaoSheet(
    estado: BalaoController.Estado,
    onOpcoesPagina: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val view = LocalView.current
    var verOriginal by remember(estado.traducao, estado.dicionario) { mutableStateOf(false) }
    // Abre na Tradução (aba 0); o Dicionário só busca quando o usuário toca na aba (aba 1).
    var aba by remember { mutableStateOf(0) }
    val abaDicionario = estado.umaPalavra && aba == 1
    LaunchedEffect(estado.selecao, abaDicionario) {
        if (abaDicionario && estado.dicionario == null) BalaoController.dicionario()
    }
    BackHandler(onBack = onDismiss)
    DisposableEffect(Unit) { onDispose { BalaoController.painelTopo = Float.MAX_VALUE } }

    // Painel sem fundo escuro e sem capturar toques fora dele: dá para arrastar as alças na página.
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = 380.dp)
            .onGloballyPositioned {
                val loc = IntArray(2)
                view.getLocationOnScreen(loc)
                BalaoController.painelTopo = it.positionInRoot().y + loc[1]
            },
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 3.dp,
        shadowElevation = 8.dp,
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                estado.visiveis.forEach { i ->
                    val token = estado.tokens[i]
                    val sel = i in estado.selecao
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.clickable { BalaoController.tocarPalavra(i) },
                    ) {
                        Text(
                            text = token.texto,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }
                }
            }

            // Tradução primeiro (já selecionada); o Dicionário só com 1 palavra e quando o usuário tocar na aba.
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                FilterChip(
                    selected = !abaDicionario,
                    onClick = { aba = 0 },
                    label = { Text(stringResource(KMR.strings.balao_traduzir)) },
                )
                FilterChip(
                    selected = abaDicionario,
                    onClick = { aba = 1 },
                    enabled = estado.umaPalavra,
                    label = { Text(stringResource(KMR.strings.balao_dicionario)) },
                )
                TextButton(onClick = BalaoController::balaoInteiro) { Text(stringResource(KMR.strings.balao_inteiro)) }
            }

            if (abaDicionario) {
                Aviso(estado.avisoDicionario)
                estado.dicionario?.let { lista ->
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text(
                            estado.textoSelecionado,
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { verOriginal = !verOriginal }) {
                            Text(stringResource(if (verOriginal) KMR.strings.balao_ver_traducao else KMR.strings.balao_ver_original))
                        }
                    }
                    lista.forEach { entrada ->
                        Text(
                            entrada.classe,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        (if (verOriginal) entrada.original else entrada.traduzido).forEachIndexed { n, d ->
                            Text("${n + 1}. $d", style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            } else {
                Aviso(estado.avisoTraducao)
                estado.traducao?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { copiar(context, estado) }) { Text(stringResource(KMR.strings.balao_copiar)) }
                TextButton(onClick = { abrirEmOutroApp(context, estado) }) { Text(stringResource(KMR.strings.balao_abrir_em)) }
            }
            TextButton(onClick = onOpcoesPagina) {
                Text(
                    stringResource(KMR.strings.balao_opcoes_pagina),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Aviso(aviso: BalaoController.Aviso) {
    when (aviso) {
        BalaoController.Aviso.Nenhum -> Unit
        BalaoController.Aviso.Baixando -> Progresso(stringResource(KMR.strings.balao_baixando))
        BalaoController.Aviso.Trabalhando -> Progresso(stringResource(KMR.strings.balao_traduzindo))
        BalaoController.Aviso.SemConexao -> Mensagem(stringResource(KMR.strings.balao_sem_conexao))
        BalaoController.Aviso.SemDefinicao -> Mensagem(stringResource(KMR.strings.balao_sem_definicao))
        BalaoController.Aviso.ErroTraducao -> Mensagem(stringResource(KMR.strings.balao_erro_traducao))
    }
}

@Composable
private fun Progresso(texto: String) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(texto, style = MaterialTheme.typography.bodyMedium)
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun Mensagem(texto: String) {
    Text(texto, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
}

/** Texto a copiar/compartilhar: a tradução, se houver; senão o trecho selecionado. */
private fun textoAtual(e: BalaoController.Estado) = e.traducao ?: e.textoSelecionado

private fun copiar(context: Context, e: BalaoController.Estado) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("balao", textoAtual(e)))
}

private fun abrirEmOutroApp(context: Context, e: BalaoController.Estado) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_TEXT, e.textoSelecionado)
    }
    context.startActivity(Intent.createChooser(intent, null))
}
// KMK <--

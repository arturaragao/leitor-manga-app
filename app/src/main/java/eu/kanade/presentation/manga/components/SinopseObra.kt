package eu.kanade.presentation.manga.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.kanade.presentation.components.AdaptiveSheet
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

// Artur -->
/**
 * Painel flutuante com a sinopse: traduzida (ficha) por padrão, com "Ver original" quando as duas existem.
 * Sem nenhuma das duas mostra o texto padrão de "sem descrição".
 */
@Composable
fun SinopseSheet(
    traduzida: String?,
    original: String?,
    mostrarOriginal: Boolean,
    onAlternar: () -> Unit,
    onDismiss: () -> Unit,
) {
    val traducao = traduzida?.takeIf { it.isNotBlank() }
    val fonte = original?.takeIf { it.isNotBlank() }
    val texto = (if (mostrarOriginal) fonte ?: traducao else traducao ?: fonte)
        ?: stringResource(MR.strings.description_placeholder)
    AdaptiveSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(KMR.strings.obra_sinopse),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (traducao != null && fonte != null && traducao != fonte) {
                    TextButton(onClick = onAlternar) {
                        Text(
                            stringResource(
                                if (mostrarOriginal) KMR.strings.ficha_view_translated else KMR.strings.ficha_view_original,
                            ),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
            SelectionContainer(
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                MarkdownRender(content = texto, loadImages = false)
            }
        }
    }
}
// Artur <--

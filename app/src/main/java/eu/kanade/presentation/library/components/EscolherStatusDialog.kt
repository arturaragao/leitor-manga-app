package eu.kanade.presentation.library.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.ui.library.StatusLeitura
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

// KMK -->
/**
 * Artur: ao tocar em "Adicionar à biblioteca", escolhe o status na hora (Plano de ler já marcado).
 */
@Composable
fun EscolherStatusDialog(
    onDismissRequest: () -> Unit,
    onConfirm: (StatusLeitura) -> Unit,
) {
    var escolhido by rememberSaveable { mutableStateOf(StatusLeitura.PLANO) }
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(MR.strings.add_to_library)) },
        text = {
            Column {
                listOf(
                    StatusLeitura.LENDO to KMR.strings.status_leitura_lendo,
                    StatusLeitura.PLANO to KMR.strings.status_leitura_plano,
                    StatusLeitura.PAUSA to KMR.strings.status_leitura_pausa,
                    StatusLeitura.CONCLUIDO to KMR.strings.status_leitura_concluido,
                ).forEach { (status, texto) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { escolhido = status }
                            .padding(vertical = 2.dp),
                    ) {
                        RadioButton(selected = escolhido == status, onClick = { escolhido = status })
                        Text(stringResource(texto))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(escolhido) }) { Text(stringResource(MR.strings.action_add)) }
        },
        dismissButton = {
            TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_cancel)) }
        },
    )
}
// KMK <--

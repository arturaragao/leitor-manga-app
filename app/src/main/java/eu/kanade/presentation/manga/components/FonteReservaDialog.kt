package eu.kanade.presentation.manga.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import eu.kanade.tachiyomi.data.library.FonteReserva
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

// KMK -->
/** Menu "Fonte reserva" da obra: mostra a reserva atual e deixa escolher (busca global), abrir ou remover. */
@Composable
fun FonteReservaDialog(
    reserva: FonteReserva.Reserva?,
    nomeFonte: String?,
    onEscolher: () -> Unit,
    onAbrir: () -> Unit,
    onRemover: () -> Unit,
    onDismissRequest: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = { Text(stringResource(KMR.strings.fonte_reserva)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (reserva == null) {
                    Text(stringResource(KMR.strings.fonte_reserva_vazia))
                } else {
                    Text(stringResource(KMR.strings.fonte_reserva_atual, reserva.titulo, nomeFonte.orEmpty()))
                }
                Text(stringResource(KMR.strings.fonte_reserva_explicacao))
            }
        },
        confirmButton = {
            if (reserva == null) {
                TextButton(onClick = onEscolher) { Text(stringResource(KMR.strings.fonte_reserva_escolher)) }
            } else {
                TextButton(onClick = onAbrir) { Text(stringResource(KMR.strings.fonte_reserva_abrir)) }
            }
        },
        dismissButton = {
            if (reserva != null) {
                TextButton(onClick = onRemover) { Text(stringResource(KMR.strings.fonte_reserva_remover)) }
                TextButton(onClick = onEscolher) { Text(stringResource(KMR.strings.fonte_reserva_trocar)) }
            } else {
                TextButton(onClick = onDismissRequest) { Text(stringResource(MR.strings.action_cancel)) }
            }
        },
    )
}
// KMK <--

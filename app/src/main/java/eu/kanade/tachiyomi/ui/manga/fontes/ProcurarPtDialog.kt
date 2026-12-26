package eu.kanade.tachiyomi.ui.manga.fontes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.source.CatalogueSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

// KMK -->
/**
 * Artur: "Procurar em português" — busca livre nas fontes PT-BR (uma ou todas), lista com capa e "Vincular",
 * que grava a fonte como da obra (aprendido para as próximas buscas).
 */
@Composable
fun ProcurarPtDialog(
    manga: Manga,
    textoInicial: String,
    // Artur: nomes prováveis (apelidos, nomes PT de fora, dicionário de scans) para tocar e buscar
    sugestoes: List<String> = emptyList(),
    onVincular: (FontesDaObra.ResultadoManual) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var texto by rememberSaveable { mutableStateOf(textoInicial) }
    var fonteId by rememberSaveable { mutableStateOf<Long?>(null) }
    var buscando by remember { mutableStateOf(false) }
    var buscou by remember { mutableStateOf(false) }
    var resultados by remember { mutableStateOf<List<FontesDaObra.ResultadoManual>>(emptyList()) }
    var vinculados by remember { mutableStateOf<Set<String>>(emptySet()) }
    var job by remember { mutableStateOf<Job?>(null) }
    val fontes by produceState<List<CatalogueSource>?>(null, manga.id) { value = FontesDaObra.fontesPt(manga) }

    fun buscar() {
        val lista = fontes.orEmpty().filter { fonteId == null || it.id == fonteId }
        if (texto.isBlank() || lista.isEmpty()) return
        job?.cancel()
        buscando = true
        job = scope.launch {
            resultados = FontesDaObra.buscarManual(lista, texto)
            buscando = false
            buscou = true
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(KMR.strings.fontes_obra_procurar_pt)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (sugestoes.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        // Artur: sem chave (nunca o título)
                        items(sugestoes) { s ->
                            SuggestionChip(
                                onClick = {
                                    texto = s
                                    buscar()
                                },
                                label = { Text(s, maxLines = 1) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = texto,
                    onValueChange = { texto = it },
                    singleLine = true,
                    label = { Text(stringResource(KMR.strings.fontes_obra_pt_dica)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { buscar() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                val lista = fontes
                when {
                    lista == null -> CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    lista.isEmpty() -> Text(
                        stringResource(KMR.strings.fontes_obra_pt_sem_fontes),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            FilterChip(
                                selected = fonteId == null,
                                onClick = { fonteId = null },
                                label = { Text(stringResource(KMR.strings.fontes_obra_pt_todas)) },
                            )
                        }
                        items(lista, key = { it.id }) { f ->
                            FilterChip(
                                selected = fonteId == f.id,
                                onClick = { fonteId = f.id },
                                label = { Text(f.name, maxLines = 1) },
                            )
                        }
                    }
                }
                if (buscando) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                } else if (buscou && resultados.isEmpty()) {
                    Text(stringResource(KMR.strings.fontes_obra_pt_nada), style = MaterialTheme.typography.bodySmall)
                }
                LazyColumn(modifier = Modifier.heightIn(max = 340.dp)) {
                    // Artur: sem chave (nunca o título)
                    items(resultados) { r ->
                        val k = "${r.sourceId}|${r.url}"
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            AsyncImage(
                                model = r.thumbnailUrl?.let { url ->
                                    MangaCover(
                                        mangaId = -2000L - (k.hashCode().toLong() and 0x7fffffff),
                                        sourceId = r.sourceId,
                                        isMangaFavorite = false,
                                        ogUrl = url,
                                        lastModified = 0L,
                                    )
                                },
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .width(40.dp)
                                    .aspectRatio(2f / 3f)
                                    .clip(RoundedCornerShape(6.dp)),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    r.titulo,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    r.nomeFonte,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            TextButton(
                                enabled = k !in vinculados,
                                onClick = {
                                    vinculados = vinculados + k
                                    onVincular(r)
                                },
                            ) {
                                Text(stringResource(KMR.strings.fontes_obra_pt_vincular))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { buscar() }, enabled = !buscando && texto.isNotBlank()) {
                Text(stringResource(MR.strings.action_search))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(MR.strings.action_close)) }
        },
    )
}
// KMK <--

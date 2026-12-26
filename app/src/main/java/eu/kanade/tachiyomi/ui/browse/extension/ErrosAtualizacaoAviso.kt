package eu.kanade.tachiyomi.ui.browse.extension

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import eu.kanade.tachiyomi.ui.libraryUpdateError.LibraryUpdateErrorScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.libraryUpdateError.interactor.GetLibraryUpdateErrorWithRelations
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/**
 * Artur: aviso discreto no topo de Navegar › Extensões com as obras que falharam na última atualização
 * da biblioteca (substitui a entrada "Erros na atualização" de Mais/Biblioteca). Os dados de erro ficam
 * onde sempre ficaram; obras do cofre só aparecem com o cofre aberto.
 */
@Composable
fun ErrosAtualizacaoAviso(modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    val dados by produceState(ErrosAtualizacao()) {
        val sourceManager = Injekt.get<SourceManager>()
        combine(
            Injekt.get<GetLibraryUpdateErrorWithRelations>().subscribeAll(),
            SecretVaultManager.isUnlocked,
            ::Pair,
        ).collectLatest { (erros, cofreAberto) ->
            value = withIOContext {
                var ocultas = 0
                val linhas = erros
                    .filter { it.favorite }
                    .distinctBy { it.mangaId }
                    .filter { erro ->
                        val visivel = cofreAberto ||
                            !SecretVaultManager.isProtectedManga(erro.mangaId, erro.mangaSource)
                        if (!visivel) ocultas++
                        visivel
                    }
                    .map { ErroLinha(it.mangaId, it.mangaTitle, sourceManager.getOrStub(it.mangaSource).name) }
                ErrosAtualizacao(linhas, ocultas)
            }
        }
    }
    if (dados.linhas.isEmpty()) return

    var aberto by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f)),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { aberto = !aberto }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.ErrorOutline,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(KMR.strings.erros_atualizacao_aviso, dados.linhas.size),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 8.dp),
            )
            Icon(
                imageVector = if (aberto) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
        }
        if (aberto) {
            dados.linhas.forEach { linha ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { navigator?.push(MangaScreen(linha.mangaId)) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Text(
                        text = linha.titulo,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = linha.fonte,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
            }
            // A tela antiga mostra tudo (inclusive obras do cofre): só com nada escondido
            if (dados.ocultas == 0) {
                TextButton(
                    onClick = { navigator?.push(LibraryUpdateErrorScreen()) },
                    modifier = Modifier
                        .align(Alignment.End)
                        .padding(end = 4.dp),
                ) {
                    Text(stringResource(KMR.strings.erros_atualizacao_detalhes))
                }
            }
        }
    }
}

@Immutable
private data class ErroLinha(val mangaId: Long, val titulo: String, val fonte: String)

@Immutable
private data class ErrosAtualizacao(val linhas: List<ErroLinha> = emptyList(), val ocultas: Int = 0)
// KMK <--

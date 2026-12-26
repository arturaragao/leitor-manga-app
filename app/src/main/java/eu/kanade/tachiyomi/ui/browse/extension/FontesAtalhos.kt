package eu.kanade.tachiyomi.ui.browse.extension

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import eu.kanade.domain.source.model.installedExtension
import eu.kanade.presentation.browse.SourceHeader
import eu.kanade.presentation.browse.SourceItem
import eu.kanade.presentation.browse.SourceUiModel
import eu.kanade.tachiyomi.ui.browse.source.SourcesScreenModel
import eu.kanade.tachiyomi.ui.browse.source.browse.BrowseSourceScreenModel.Listing
import tachiyomi.domain.source.model.Source
import tachiyomi.i18n.MR
import tachiyomi.presentation.core.i18n.stringResource

// KMK -->
/**
 * Artur (25/12): a antiga aba "Fontes" do Navegar mora agora em Extensões.
 * - No topo: "Última usada", "Fixadas", categorias de fontes e fontes sem extensão (ex.: Local), com Recentes e alfinete.
 * - Tocar numa extensão instalada abre a fonte (ou pergunta qual, se ela tem várias); a engrenagem abre a extensão.
 */
object FontesAtalhos {

    /** Grupos que não são de uma extensão comum: última usada, fixadas, categorias e fontes sem extensão (Local etc.). */
    fun itensDoTopo(
        items: List<SourceUiModel>,
        temExtensao: (Source) -> Boolean = { it.installedExtension != null },
    ): List<SourceUiModel> {
        val saida = mutableListOf<SourceUiModel>()
        var header: SourceUiModel.Header? = null
        var grupo = mutableListOf<SourceUiModel.Item>()
        fun fechar() {
            val h = header ?: return
            val especial = h.isCategory ||
                h.language == SourcesScreenModel.LAST_USED_KEY ||
                h.language == SourcesScreenModel.PINNED_KEY
            val manter = if (especial) grupo else grupo.filterNot { temExtensao(it.source) }
            if (manter.isNotEmpty()) {
                saida += h
                saida += manter
            }
        }
        items.forEach { model ->
            when (model) {
                is SourceUiModel.Header -> {
                    fechar()
                    header = model
                    grupo = mutableListOf()
                }
                is SourceUiModel.Item -> grupo += model
            }
        }
        fechar()
        return saida
    }

    /** Fontes ativas de uma extensão (cada uma uma vez, mesmo se aparece em Fixadas/Última usada). */
    fun fontesDaExtensao(
        items: List<SourceUiModel>,
        pkgName: String,
        pacoteDe: (Source) -> String? = { it.installedExtension?.pkgName },
    ): List<Source> =
        items.filterIsInstance<SourceUiModel.Item>()
            .map { it.source }
            .filter { pacoteDe(it) == pkgName }
            .distinctBy { it.id }
}

fun LazyListScope.fontesAtalhos(
    itens: List<SourceUiModel>,
    showLatest: Boolean,
    showPin: Boolean,
    onClickItem: (Source, Listing) -> Unit,
    onLongClickItem: (Source) -> Unit,
    onClickPin: (Source) -> Unit,
) {
    itens.forEach { model ->
        when (model) {
            is SourceUiModel.Header -> item(
                key = "fonte-atalho-header-${model.language}-${model.isCategory}",
                contentType = "header",
            ) {
                SourceHeader(
                    language = model.language,
                    isCategory = model.isCategory,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            is SourceUiModel.Item -> item(
                key = "fonte-atalho-${model.source.key()}",
                contentType = "item",
            ) {
                SourceItem(
                    source = model.source,
                    showLatest = showLatest,
                    showPin = showPin,
                    onClickItem = onClickItem,
                    onLongClickItem = onLongClickItem,
                    onClickPin = onClickPin,
                )
            }
        }
    }
}

/** Extensão com várias fontes (idiomas): escolher qual abrir. */
@Composable
fun EscolherFonteDialog(
    titulo: String,
    fontes: List<Source>,
    showLatest: Boolean,
    showPin: Boolean,
    onClickItem: (Source, Listing) -> Unit,
    onLongClickItem: (Source) -> Unit,
    onClickPin: (Source) -> Unit,
    onOpenExtension: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        title = { Text(text = titulo) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                fontes.forEach { fonte ->
                    SourceItem(
                        source = fonte,
                        showLatest = showLatest,
                        showPin = showPin,
                        onClickItem = { s, l ->
                            onDismiss()
                            onClickItem(s, l)
                        },
                        onLongClickItem = {
                            onDismiss()
                            onLongClickItem(it)
                        },
                        onClickPin = onClickPin,
                    )
                }
            }
        },
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onOpenExtension()
            }) {
                Text(text = stringResource(MR.strings.label_extension_info))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = stringResource(MR.strings.action_cancel))
            }
        },
    )
}
// KMK <--

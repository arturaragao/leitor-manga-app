package eu.kanade.presentation.manga.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

// Artur -->
/**
 * Topo da página da obra (25/12, 3ª rodada): sem autor/desenhista; as notas da ficha ficam ao lado da capa e cada
 * nota abre o site dela; tocar no título abre "Capa e nome".
 */
@Immutable
data class CabecalhoObra(
    val notas: (@Composable () -> Unit)? = null,
    val onTitulo: (() -> Unit)? = null,
    val esconderAutores: Boolean = false,
)

val LocalCabecalhoObra = staticCompositionLocalOf { CabecalhoObra() }

object NotasLogic {
    /** Acha o link do site de uma nota ("MyAnimeList", "AniList", "Kitsu", "MangaUpdates"…) pelo nome. */
    fun linkDe(nome: String, links: List<JujuLink>): String? {
        val alvo = nome.lowercase().take(5)
        return links.firstOrNull { it.nome.lowercase().startsWith(alvo) }?.url
    }

    fun rotuloCurto(nome: String): String = when (nome) {
        "MyAnimeList" -> "MAL"
        "MangaUpdates" -> "MU"
        else -> nome
    }
}

/** Notas ao lado da capa: comunidade maior, MAL média, as outras (e os links sem nota) menores; tudo tocável. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NotasCabecalho(meta: JujuMeta) {
    val uri = LocalUriHandler.current
    val malLink = NotasLogic.linkDe("MyAnimeList", meta.links)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            meta.comunidade?.let { Nota("★", "%.1f".format(it.valor), it.votos, grande = true, onClick = null) }
            meta.mal?.let { Nota("MAL", "%.2f".format(it.valor), it.votos, grande = false, onClick = malLink?.let { l -> { uri.openUri(l) } }) }
        }
        val outras = meta.fontes.filterNot { it.nome == "MyAnimeList" }
        val semNota = meta.links.filter { l ->
            meta.fontes.none { NotasLogic.linkDe(it.nome, listOf(l)) != null } && !l.nome.startsWith("MyAnime")
        }
        if (outras.isNotEmpty() || semNota.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                outras.forEach { f ->
                    val link = NotasLogic.linkDe(f.nome, meta.links)
                    LinkPequeno(
                        texto = "${NotasLogic.rotuloCurto(f.nome)} " + "%.1f".format(f.valor),
                        onClick = link?.let { l -> { uri.openUri(l) } },
                    )
                }
                semNota.forEach { l -> LinkPequeno(l.nome) { uri.openUri(l.url) } }
            }
        }
        if (meta.confianca == "baixa") {
            Text(
                stringResource(KMR.strings.ficha_few_votes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Nota(rotulo: String, valor: String, votos: Int, grande: Boolean, onClick: (() -> Unit)?) {
    val corTexto = if (grande) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (grande) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
        modifier = if (onClick != null) Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick) else Modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(rotulo, style = MaterialTheme.typography.labelSmall, color = corTexto)
            Text(
                valor,
                style = if (grande) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = corTexto,
            )
            if (votos > 0) {
                Text(
                    if (votos >= 1000) "${votos / 1000} mil" else votos.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = corTexto,
                )
            }
        }
    }
}

@Composable
private fun LinkPequeno(texto: String, onClick: (() -> Unit)?) {
    Text(
        text = texto,
        style = MaterialTheme.typography.labelMedium,
        color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
    )
}
// Artur <--

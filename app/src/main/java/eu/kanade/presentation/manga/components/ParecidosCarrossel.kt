package eu.kanade.presentation.manga.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.browse.discover.statusLabel
import eu.kanade.tachiyomi.ui.manga.RelatedManga
import eu.kanade.tachiyomi.ui.manga.abrir.PedidoAbrir
import eu.kanade.tachiyomi.ui.manga.abrir.rememberAbrirObraDireto
import eu.kanade.tachiyomi.ui.manga.recomendacoes.Recomendacao
import eu.kanade.tachiyomi.ui.manga.recomendacoes.RecomendacaoLogic
import eu.kanade.tachiyomi.ui.manga.recomendacoes.RecomendacoesRepository
import kotlinx.coroutines.CancellationException
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.asMangaCover
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource

// Artur -->
/** Um card do carrossel: recomendação pontuada (AniList), obra sugerida pela fonte, ou as duas casadas. */
@Immutable
data class ItemParecido(
    val titulo: String,
    val capa: Any?,
    val nota: Int?,
    val percent: Int?,
    val nativa: Manga?,
    /** Status no formato do AniList ("FINISHED", "RELEASING"…), para "Concluído"/"Em andamento". */
    val status: String? = null,
    /** Artur: nomes da obra (AniList) e o inglês, para achá-la sozinho nas extensões ao tocar. */
    val nomes: List<String> = emptyList(),
    val ingles: String? = null,
    // Artur: id AniList e capa do AniList (abrir direto aprende o vínculo e confere pela capa)
    val anilistId: Int? = null,
    val capaUrl: String? = null,
)

object ParecidosLogic {
    /** Status da extensão (SManga) no formato do AniList; desconhecido = null. */
    fun statusDaFonte(status: Long): String? = when (status.toInt()) {
        SManga.ONGOING -> "RELEASING"
        SManga.COMPLETED, SManga.PUBLISHING_FINISHED -> "FINISHED"
        SManga.ON_HIATUS -> "HIATUS"
        SManga.CANCELLED -> "CANCELLED"
        else -> null
    }

    /**
     * Junta as recomendações pontuadas com as sugestões da própria fonte: a sugestão que é a mesma obra de uma
     * recomendação vira o atalho dela (abre direto na fonte); as que sobram entram no fim, sem nota nem %.
     */
    fun juntar(recs: List<Recomendacao>, nativas: List<Manga>, max: Int = 20): List<ItemParecido> {
        val sobras = nativas.distinctBy { it.id }.toMutableList()
        val itens = recs.map { r ->
            val chaves = RecomendacaoLogic.titulosParaBusca(r.item).map { RecomendacaoLogic.normalizar(it) }.toSet()
            val casada = sobras.firstOrNull { RecomendacaoLogic.normalizar(it.title) in chaves }
            if (casada != null) sobras.remove(casada)
            ItemParecido(
                titulo = r.item.media.titleEnglish ?: r.item.media.title,
                capa = casada?.asMangaCover() ?: r.item.media.coverUrl,
                nota = r.item.media.averageScore,
                percent = r.percent,
                nativa = casada,
                status = r.item.media.status ?: casada?.let { statusDaFonte(it.status) },
                nomes = RecomendacaoLogic.titulosParaBusca(r.item),
                ingles = r.item.media.titleEnglish,
                anilistId = r.item.media.id,
                capaUrl = r.item.media.coverUrl,
            )
        }
        return (itens + sobras.map { ItemParecido(it.title, it.asMangaCover(), null, null, it, statusDaFonte(it.status)) }).take(max)
    }
}

/**
 * Carrossel "Parecidos" na página da obra: recomendações por semelhança + nota + popularidade (mesma fórmula da tela
 * completa) unidas às sugestões nativas da fonte, sem repetir. A seta abre a tela completa com filtros.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ParecidosCarrossel(
    mangaId: Long,
    buscas: List<String>,
    anilistId: Int?,
    relacionadas: List<RelatedManga>?,
    onAbrirNativa: (Manga) -> Unit,
    onSegurarNativa: (Manga) -> Unit,
    onBuscar: (String) -> Unit,
    onVerTodos: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val recs by produceState<List<Recomendacao>?>(null, mangaId, anilistId, buscas.firstOrNull(), buscas.size) {
        value = try {
            withIOContext {
                val repo = RecomendacoesRepository()
                val cache = repo.lerCache(mangaId, anilistId)
                if (cache != null) {
                    RecomendacaoLogic.ordenar(cache.base, cache.candidatos)
                } else {
                    repo.acharBase(anilistId, buscas)?.let { RecomendacaoLogic.ordenar(it.base, it.recomendacoes) }
                        .orEmpty()
                }
            }.filterNot { it.item.media.isAdult }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }
    val nativas = remember(relacionadas) {
        relacionadas.orEmpty().filterIsInstance<RelatedManga.Success>().flatMap { it.mangaList }
    }
    val itens = remember(recs, nativas) { ParecidosLogic.juntar(recs.orEmpty(), nativas) }
    val carregando = recs == null || relacionadas?.any { it is RelatedManga.Loading } == true
    // Artur: obra só do AniList abre direto numa extensão; sem achar, aviso (Busca Global só se ele tocar)
    val abrirObra = rememberAbrirObraDireto()
    if (!carregando && itens.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(KMR.strings.parecidos_titulo),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onVerTodos) {
                Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null)
            }
        }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Artur: sem chave (duas obras do AniList podem ter o mesmo título, ex.: mangá e novel; chave repetida fecha o app)
            items(itens) { item ->
                Column(
                    modifier = Modifier
                        .width(104.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .combinedClickable(
                            onClick = {
                                item.nativa?.let(onAbrirNativa)
                                    ?: abrirObra.abrir(
                                        PedidoAbrir(item.titulo, item.nomes, item.ingles, item.anilistId, item.capaUrl),
                                    ) { onBuscar(item.titulo) }
                            },
                            onLongClick = { item.nativa?.let(onSegurarNativa) },
                        ),
                ) {
                    Box {
                        AsyncImage(
                            model = item.capa,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(2f / 3f)
                                .clip(RoundedCornerShape(8.dp)),
                        )
                        item.percent?.let { p ->
                            Surface(
                                color = MaterialTheme.colorScheme.primary,
                                shape = RoundedCornerShape(bottomEnd = 8.dp, topStart = 8.dp),
                            ) {
                                Text(
                                    text = "$p%",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = item.titulo,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    val linha = listOfNotNull(item.nota?.let { "★ %.1f".format(it / 10.0) }, statusLabel(item.status))
                    if (linha.isNotEmpty()) {
                        Text(
                            text = linha.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (carregando) {
                item {
                    Box(Modifier.width(104.dp).aspectRatio(2f / 3f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                }
            }
        }
    }
}
// Artur <--

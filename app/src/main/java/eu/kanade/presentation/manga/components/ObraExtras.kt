package eu.kanade.presentation.manga.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.manga.RelatedManga
import eu.kanade.tachiyomi.ui.manga.fontes.EscolherCapaNomeSheet
import eu.kanade.tachiyomi.ui.manga.fontes.FonteAchada
import eu.kanade.tachiyomi.ui.manga.fontes.FontesDaObraSection
import eu.kanade.tachiyomi.ui.manga.fontes.ObraGrupo
import eu.kanade.tachiyomi.ui.manga.fontes.TrocarFonte
import eu.kanade.tachiyomi.ui.manga.fontes.TrocarFonteDialog
import eu.kanade.tachiyomi.ui.webview.WebViewScreen
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import mihon.domain.migration.models.MigrationFlag
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// Artur -->
/**
 * Parte unificada da página da obra (25/12): carrossel "Parecidos" (recomendações + sugestões nativas da fonte),
 * "Fontes desta obra" (a mesma obra nas outras extensões, ranqueada) e "Capa e nome".
 */
@Composable
fun ObraExtras(
    manga: Manga,
    sourceLang: String,
    ficha: JujuFichaState,
    relacionadas: List<RelatedManga>?,
    onAbrirManga: (Manga) -> Unit,
    onSegurarManga: (Manga) -> Unit,
    onBuscar: (String) -> Unit,
    onVerTodos: () -> Unit,
) {
    val nomes = ficha.meta?.nomes
    val scope = rememberCoroutineScope()
    val buscas = ficha.buscas.ifEmpty { listOf(manga.title) }
    // Artur: "Ler aqui" (obra da biblioteca): troca a fonte da mesma obra, sem duplicar na biblioteca
    val navigator = LocalNavigator.currentOrThrow
    val context = LocalContext.current
    var pedido by remember(manga.id) { mutableStateOf<FonteAchada?>(null) }
    var trocandoId by remember(manga.id) { mutableStateOf<Long?>(null) }
    fun trocar(fonte: FonteAchada, flags: Set<MigrationFlag>) {
        trocandoId = fonte.sourceId
        val chave = ObraGrupo.chave(nomes?.anilistId, nomes?.en)
        val tarefa = TrocarFonte.trocar(manga, fonte.sourceId, fonte.url, fonte.titulo, flags, chave)
        scope.launch {
            val nova = tarefa.await()
            trocandoId = null
            if (nova != null) {
                context.toast(context.stringResource(KMR.strings.trocar_fonte_ok, fonte.nomeFonte))
                navigator.replace(MangaScreen(nova.id))
            } else {
                context.toast(context.stringResource(KMR.strings.trocar_fonte_erro, fonte.nomeFonte))
            }
        }
    }
    pedido?.let { fonte ->
        TrocarFonteDialog(
            nomeFonte = fonte.nomeFonte,
            onConfirmar = { flags, naoPerguntar ->
                TrocarFonte.salvar(flags, naoPerguntar)
                pedido = null
                trocar(fonte, flags)
            },
            onDismiss = { pedido = null },
        )
    }
    Column {
        HorizontalDivider()
        ParecidosCarrossel(
            mangaId = manga.id,
            buscas = buscas,
            anilistId = nomes?.anilistId,
            relacionadas = relacionadas,
            onAbrirNativa = onAbrirManga,
            onSegurarNativa = onSegurarManga,
            onBuscar = onBuscar,
            onVerTodos = onVerTodos,
            modifier = Modifier.padding(vertical = 4.dp),
        )
        FontesDaObraSection(
            manga = manga,
            nomes = buscas,
            onAbrir = { sourceId, url, titulo ->
                scope.launch {
                    val local = withIOContext {
                        Injekt.get<NetworkToLocalManga>()(
                            Manga.create().copy(url = url, ogTitle = titulo, source = sourceId),
                            updateInfo = false,
                        )
                    }
                    // a obra na outra fonte entra no grupo desta (leitura e capa compartilhadas)
                    eu.kanade.tachiyomi.ui.manga.fontes.ObraGrupo.chaveDe(manga.id)
                        ?.let { eu.kanade.tachiyomi.ui.manga.fontes.ObraGrupo.registrar(it, local.id) }
                    onAbrirManga(local)
                }
            },
            modifier = Modifier.padding(horizontal = 16.dp),
            buscarSozinho = manga.favorite,
            ingles = nomes?.en,
            onLerAqui = if (manga.favorite) {
                { fonte: FonteAchada ->
                    if (TrocarFonte.perguntar()) {
                        pedido = fonte
                    } else {
                        trocar(fonte, TrocarFonte.flagsSalvas())
                    }
                }
            } else {
                null
            },
            trocandoId = trocandoId,
            onAbrirWebView = { sourceId, url, titulo ->
                navigator.push(
                    WebViewScreen(
                        url = url,
                        initialTitle = titulo,
                        sourceId = sourceId,
                    ),
                )
            },
            titulosPt = ficha.meta?.titulosPt.orEmpty(),
            // Artur: o que "Fontes desta obra" aprende fica na chave do grupo (AniList > título EN > esta obra)
            chaveObra = ObraGrupo.chave(nomes?.anilistId, nomes?.en)
                ?: ObraGrupo.chaveDe(manga.id)
                ?: manga.id.takeIf { it > 0 }?.let { "m$it" },
            sinopses = listOfNotNull(manga.description, ficha.meta?.descricao).filter { it.isNotBlank() },
            anilistId = nomes?.anilistId,
        )
        HorizontalDivider()
    }
}

/** "Capa e nome" (abre ao tocar na capa ou no título da obra): nome padrão em inglês, capa única para o grupo. */
@Composable
fun CapaNomeSheetHost(
    manga: Manga,
    sourceLang: String,
    nomes: JujuNomes?,
    onVerCapa: () -> Unit,
    onDismiss: () -> Unit,
) {
    EscolherCapaNomeSheet(
        manga = manga,
        opcoesNome = buildList {
            (nomes?.en ?: nomes?.romaji)?.let { add("EN" to it) }
            if (sourceLang.startsWith("pt")) add("PT" to manga.ogTitle)
            nomes?.nativo?.let { add(nomes.rotuloNativo to it) }
            add("Fonte" to manga.ogTitle)
        },
        capas = emptyList(),
        onDismiss = onDismiss,
        onVerCapa = onVerCapa,
    )
}
// Artur <--

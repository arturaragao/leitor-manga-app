package eu.kanade.tachiyomi.ui.manga.fontes

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil3.compose.AsyncImage
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.browse.source.saude.SaudeFontesMotivo
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.delay
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import tachiyomi.presentation.core.icons.FlagEmoji
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
private const val LINHAS_VISIVEIS = 6
private const val ESPERA_NOMES_MS = 4_000L

/**
 * Seção compacta "Fontes desta obra" da página da obra. Só busca quando o usuário toca em "Procurar", ou sozinha
 * com [buscarSozinho] (obra da biblioteca) se ainda não buscou nesta sessão. [ingles] é opcional: sem ele, o nome
 * inglês é adivinhado entre [nomes]. Tocar numa linha (que não seja a "atual") chama [onAbrir], ou [onLerAqui]
 * quando ele existe (aí segurar a linha chama [onAbrir]).
 */
@Composable
fun FontesDaObraSection(
    manga: Manga,
    nomes: List<String>,
    onAbrir: (sourceId: Long, url: String, titulo: String) -> Unit,
    modifier: Modifier = Modifier,
    buscarSozinho: Boolean = false,
    ingles: String? = null,
    // Artur: obra da biblioteca => tocar numa fonte é "Ler aqui" (troca a fonte da mesma obra); segurar só abre
    onLerAqui: ((FonteAchada) -> Unit)? = null,
    trocandoId: Long? = null,
    onAbrirWebView: ((sourceId: Long, url: String, titulo: String) -> Unit)? = null,
    titulosPt: List<String> = emptyList(),
    // Artur: aprendizado (chave do ObraGrupo), sinopses para conferir candidatos e id AniList (nomes PT de fora)
    chaveObra: String? = null,
    sinopses: List<String> = emptyList(),
    anilistId: Int? = null,
) {
    val fluxo = remember(manga.id, manga.source, manga.url) { FontesDaObra.estado(manga) }
    val estado by fluxo.collectAsState()
    val nomesAtuais by rememberUpdatedState(nomes)
    val inglesAtual by rememberUpdatedState(ingles)
    val titulosPtAtuais by rememberUpdatedState(titulosPt)
    val temNomes = nomes.size > 1 || titulosPt.isNotEmpty()
    var verTodas by rememberSaveable(manga.id) { mutableStateOf(false) }
    var verErros by rememberSaveable(manga.id) { mutableStateOf(false) }
    var buscouComPt by rememberSaveable(manga.id) { mutableStateOf(false) }
    var procurandoPt by rememberSaveable(manga.id) { mutableStateOf(false) }
    val chaveAtual by rememberUpdatedState(chaveObra)
    val sinopsesAtuais by rememberUpdatedState(sinopses)
    val anilistAtual by rememberUpdatedState(anilistId)

    LaunchedEffect(manga.id, chaveObra) { FontesDaObra.registrarChave(manga, chaveObra) }

    LaunchedEffect(manga.id, buscarSozinho, temNomes, titulosPt) {
        if (!buscarSozinho) return@LaunchedEffect
        val chegouPtAgora = titulosPt.isNotEmpty() && !buscouComPt
        if (!chegouPtAgora && (estado.buscou || estado.buscando)) return@LaunchedEffect
        // Os nomes por idioma chegam depois (ficha); espera um pouco por eles antes de buscar só pelo título.
        if (!temNomes) delay(ESPERA_NOMES_MS)
        if (titulosPtAtuais.isNotEmpty()) buscouComPt = true
        FontesDaObra.buscar(
            manga,
            nomesAtuais,
            inglesAtual,
            forcar = chegouPtAgora && estado.buscou,
            titulosPt = titulosPtAtuais,
            chaveObra = chaveAtual,
            sinopses = sinopsesAtuais,
            anilistId = anilistAtual,
        )
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(KMR.strings.fontes_obra_titulo),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            if (estado.buscando) {
                Text(
                    text = stringResource(KMR.strings.fontes_obra_procurando, estado.feitas, estado.total),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                CircularProgressIndicator(
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .padding(start = 8.dp, end = 12.dp)
                        .size(16.dp),
                )
            } else {
                TextButton(
                    onClick = {
                        FontesDaObra.buscar(
                            manga,
                            nomes,
                            ingles,
                            forcar = estado.buscou,
                            titulosPt = titulosPt,
                            chaveObra = chaveObra,
                            sinopses = sinopses,
                            anilistId = anilistId,
                        )
                    },
                ) {
                    Text(
                        text = stringResource(
                            if (estado.buscou) KMR.strings.fontes_obra_procurar_de_novo else KMR.strings.fontes_obra_procurar,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        val achadas = estado.achadas
        if (estado.buscou && !estado.buscando && achadas.none { !it.atual }) {
            Text(
                text = stringResource(KMR.strings.fontes_obra_nenhuma),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
        val agora = remember(achadas) { System.currentTimeMillis() }
        // Artur: fonte isolada com número destoante e parada há muito tempo não ganha "melhor"
        val melhorId = remember(achadas) { FontesPtLogic.melhorId(achadas, agora) }
        (if (verTodas) achadas else achadas.take(LINHAS_VISIVEIS)).forEach { fonte ->
            LinhaFonte(
                fonte = fonte,
                melhor = fonte.sourceId == melhorId,
                agora = agora,
                onClick = {
                    FontesDaObra.aprenderDe(manga, fonte)
                    onAbrir(fonte.sourceId, fonte.url, fonte.titulo)
                },
                onLerAqui = onLerAqui?.let {
                    {
                        FontesDaObra.aprenderDe(manga, fonte)
                        it(fonte)
                    }
                },
                trocando = trocandoId == fonte.sourceId,
                ocupado = trocandoId != null,
                onAbrirWebView = onAbrirWebView,
            )
        }
        if (achadas.size > LINHAS_VISIVEIS) {
            TextButton(onClick = { verTodas = !verTodas }) {
                Text(
                    text = if (verTodas) {
                        stringResource(KMR.strings.fontes_obra_ver_menos)
                    } else {
                        stringResource(KMR.strings.fontes_obra_ver_todas, achadas.size)
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
        // Artur: candidatos de confiança média da busca larga PT-BR
        if (estado.conferindo) {
            Text(
                text = stringResource(KMR.strings.fontes_obra_conferindo),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp),
            )
        }
        if (estado.talvez.isNotEmpty()) {
            Text(
                text = stringResource(KMR.strings.fontes_obra_talvez, estado.talvez.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            )
            estado.talvez.forEach { fonte ->
                LinhaTalvez(
                    fonte = fonte,
                    agora = agora,
                    onEEsta = { FontesDaObra.vincular(manga, fonte.sourceId, fonte.url, fonte.titulo, fonte.thumbnailUrl) },
                    onNaoE = { FontesDaObra.rejeitar(manga, fonte) },
                )
            }
        }
        if (!estado.buscando) {
            TextButton(onClick = { procurandoPt = true }) {
                Text(stringResource(KMR.strings.fontes_obra_procurar_pt), style = MaterialTheme.typography.labelLarge)
            }
        }
        if (procurandoPt) {
            val context = androidx.compose.ui.platform.LocalContext.current
            // Artur: apelidos aprendidos → nomes PT de fora → dicionário de scans (todos os nomes) → tradução do servidor
            val sugestoes = remember(chaveObra, nomes, ingles, titulosPt) {
                FontesPtLogic.sugestoesPt(
                    ApelidosObra.apelidos(chaveObra),
                    ApelidosObra.externosGuardados(chaveObra),
                    listOfNotNull(ingles) + nomes,
                    titulosPt,
                )
            }
            ProcurarPtDialog(
                manga = manga,
                textoInicial = sugestoes.firstOrNull() ?: ingles ?: manga.title,
                sugestoes = sugestoes,
                onVincular = { r ->
                    FontesDaObra.vincular(manga, r.sourceId, r.url, r.titulo, r.thumbnailUrl)
                    context.toast(context.stringResource(KMR.strings.fontes_obra_pt_vinculada, r.nomeFonte))
                },
                onDismiss = { procurandoPt = false },
            )
        }
        val comErro = estado.comErro
        if (comErro.isNotEmpty()) {
            val mostrarErros = verErros || comErro.size <= 3
            Text(
                text = stringResource(KMR.strings.fontes_obra_com_erro, comErro.size),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = comErro.size > 3) { verErros = !verErros }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
            )
            if (mostrarErros) {
                comErro.forEach { item ->
                    LinhaFonteComErro(
                        item = item,
                        onAbrirWebView = onAbrirWebView,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LinhaFonte(
    fonte: FonteAchada,
    melhor: Boolean,
    agora: Long,
    onClick: () -> Unit,
    onLerAqui: (() -> Unit)? = null,
    trocando: Boolean = false,
    ocupado: Boolean = false,
    onAbrirWebView: ((sourceId: Long, url: String, titulo: String) -> Unit)? = null,
) {
    val motivoErro = fonte.erro?.let { SaudeFontesMotivo.classificar(it) }
    val mostraWebView = onAbrirWebView != null && fonte.erro != null && SaudeFontesMotivo.abrirSiteAjuda(motivoErro)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .combinedClickable(
                enabled = !fonte.atual && !ocupado,
                onClick = onLerAqui ?: onClick,
                onLongClick = onClick.takeIf { onLerAqui != null },
            )
            .padding(vertical = 6.dp, horizontal = 4.dp),
    ) {
        IconeFonte(fonte.sourceId)
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "${fonte.nomeFonte} ${FlagEmoji.getEmojiLangFlag(fonte.lang)}",
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // Artur: selo do porquê a fonte entrou
                if (!fonte.atual) fonte.motivo?.let { SeloMotivo(it) }
            }
            Text(
                text = if (fonte.erro != null && fonte.capitulos == null) {
                    motivoFonte(motivoErro, fonte.erro)
                } else {
                    resumoCapitulos(fonte, agora)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (fonte.erro != null) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (mostraWebView) {
            TextButton(
                onClick = {
                    val base = runCatching {
                        (Injekt.get<SourceManager>().get(fonte.sourceId) as? HttpSource)?.baseUrl
                    }.getOrNull()
                    val url = base?.takeIf { it.isNotBlank() } ?: fonte.url
                    onAbrirWebView(fonte.sourceId, url, fonte.nomeFonte)
                },
            ) {
                Text(stringResource(KMR.strings.fontes_obra_abrir_webview), style = MaterialTheme.typography.labelLarge)
            }
        }
        if (fonte.atual) Selo(stringResource(KMR.strings.fontes_obra_atual), MaterialTheme.colorScheme.secondaryContainer)
        if (melhor) Selo(stringResource(KMR.strings.fontes_obra_melhor), MaterialTheme.colorScheme.primaryContainer)
        if (onLerAqui != null && !fonte.atual) {
            if (trocando) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(horizontal = 12.dp).size(16.dp))
            } else {
                TextButton(onClick = onLerAqui, enabled = !ocupado) {
                    Text(stringResource(KMR.strings.fontes_obra_ler_aqui), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun LinhaFonteComErro(
    item: FonteComErro,
    onAbrirWebView: ((sourceId: Long, url: String, titulo: String) -> Unit)?,
) {
    val motivo = SaudeFontesMotivo.classificar(item.erro)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = onAbrirWebView != null && !item.url.isNullOrBlank()) {
                item.url?.let { onAbrirWebView?.invoke(item.sourceId, it, item.nomeFonte) }
            }
            .padding(vertical = 6.dp, horizontal = 4.dp),
    ) {
        IconeFonte(item.sourceId)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${item.nomeFonte} ${FlagEmoji.getEmojiLangFlag(item.lang)}",
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = motivoFonte(motivo, item.erro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onAbrirWebView != null && !item.url.isNullOrBlank()) {
            TextButton(onClick = { onAbrirWebView(item.sourceId, item.url, item.nomeFonte) }) {
                Text(stringResource(KMR.strings.fontes_obra_abrir_webview), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

@Composable
private fun motivoFonte(motivo: SaudeFontesMotivo.Motivo?, cru: String): String = when (motivo) {
    is SaudeFontesMotivo.Motivo.ForaDoAr -> stringResource(KMR.strings.saude_fontes_motivo_fora_do_ar, motivo.codigo)
    is SaudeFontesMotivo.Motivo.Cloudflare -> stringResource(KMR.strings.saude_fontes_motivo_cloudflare)
    is SaudeFontesMotivo.Motivo.Login -> if (motivo.discord) {
        stringResource(KMR.strings.saude_fontes_motivo_login_discord)
    } else {
        stringResource(KMR.strings.saude_fontes_motivo_login)
    }
    is SaudeFontesMotivo.Motivo.EnderecoMudou -> stringResource(KMR.strings.saude_fontes_motivo_endereco, motivo.codigo)
    SaudeFontesMotivo.Motivo.MuitosPedidos -> stringResource(KMR.strings.saude_fontes_motivo_muitos)
    SaudeFontesMotivo.Motivo.SemConexao -> stringResource(KMR.strings.saude_fontes_motivo_sem_conexao)
    SaudeFontesMotivo.Motivo.Certificado -> stringResource(KMR.strings.saude_fontes_motivo_certificado)
    is SaudeFontesMotivo.Motivo.OutroHttp -> stringResource(KMR.strings.saude_fontes_motivo_http, motivo.codigo)
    is SaudeFontesMotivo.Motivo.Outro, null -> cru
}

@Composable
private fun resumoCapitulos(fonte: FonteAchada, agora: Long): String {
    val caps = fonte.capitulos ?: return stringResource(KMR.strings.fontes_obra_caps_indisponiveis)
    if (caps == 0) return stringResource(KMR.strings.fontes_obra_sem_capitulos)
    // Artur: "Cap. 164 · hoje · +3 extras" (último capítulo em vez do total; sem número => total como antes)
    val partes = mutableListOf(
        fonte.ultimo?.let { stringResource(KMR.strings.fontes_obra_ultimo, numeroCapitulo(it)) }
            ?: stringResource(KMR.strings.fontes_obra_caps, caps),
    )
    fonte.ultimaData?.let { data ->
        partes += when (val dias = FontesDaObraLogic.diasDesde(data, agora)) {
            0 -> stringResource(KMR.strings.fontes_obra_hoje)
            1 -> stringResource(KMR.strings.fontes_obra_ontem)
            else -> stringResource(KMR.strings.fontes_obra_dias, dias)
        }
    }
    when {
        fonte.extras == 1 -> partes += stringResource(KMR.strings.fontes_obra_extra_um)
        fonte.extras > 1 -> partes += stringResource(KMR.strings.fontes_obra_extras, fonte.extras)
    }
    return partes.joinToString(" · ")
}

/** 164.0 -> "164"; 163.5 -> "163.5"; 91.0999… -> "91.1". */
private fun numeroCapitulo(n: Double): String = FontesPtLogic.numeroCapitulo(n)

@Composable
private fun SeloMotivo(motivo: MotivoFonte) {
    val texto = when (motivo) {
        MotivoFonte.NOME -> stringResource(KMR.strings.fontes_obra_motivo_nome)
        MotivoFonte.APELIDO -> stringResource(KMR.strings.fontes_obra_motivo_apelido)
        MotivoFonte.CAPA -> stringResource(KMR.strings.fontes_obra_motivo_capa)
        MotivoFonte.VINCULADA -> stringResource(KMR.strings.fontes_obra_motivo_vinculada)
    }
    Text(
        text = texto,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.tertiary,
        maxLines = 1,
    )
}

/** Candidato "Talvez seja esta": capa, título na fonte, capítulos e "É esta" / "Não é". */
@Composable
private fun LinhaTalvez(fonte: FonteAchada, agora: Long, onEEsta: () -> Unit, onNaoE: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp, horizontal = 4.dp),
    ) {
        AsyncImage(
            model = fonte.thumbnailUrl?.let { url ->
                MangaCover(
                    mangaId = -3000L - (url.hashCode().toLong() and 0x7fffffff),
                    sourceId = fonte.sourceId,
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
                text = fonte.titulo,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${fonte.nomeFonte} ${FlagEmoji.getEmojiLangFlag(fonte.lang)} · ${resumoCapitulos(fonte, agora)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            TextButton(onClick = onEEsta) {
                Text(stringResource(KMR.strings.fontes_obra_e_esta), style = MaterialTheme.typography.labelLarge)
            }
            TextButton(onClick = onNaoE) {
                Text(
                    stringResource(KMR.strings.fontes_obra_nao_e),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Selo(texto: String, cor: Color) {
    Surface(shape = RoundedCornerShape(50), color = cor) {
        Text(
            text = texto,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun IconeFonte(sourceId: Long) {
    val icone by produceState<ImageBitmap?>(initialValue = null, sourceId) {
        value = withIOContext {
            runCatching {
                Injekt.get<ExtensionManager>().getAppIconForSource(sourceId)?.toBitmap()?.asImageBitmap()
            }.getOrNull()
        }
    }
    val mod = Modifier
        .size(24.dp)
        .clip(RoundedCornerShape(6.dp))
    val bitmap = icone
    if (bitmap != null) {
        Image(bitmap = bitmap, contentDescription = null, modifier = mod)
    } else {
        Image(painter = painterResource(R.mipmap.ic_default_source), contentDescription = null, modifier = mod)
    }
}
// KMK <--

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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

    // Artur: ao voltar do site (login/Cloudflare), testa de novo sozinho as fontes que ele abriu
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(manga.id, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, evento ->
            if (evento == Lifecycle.Event.ON_RESUME) FontesDaObra.testarPendentes(manga)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(manga.id) { FontesDaObra.testarPendentes(manga) }
    val abrirSite: ((sourceId: Long, url: String, titulo: String) -> Unit)? = onAbrirWebView?.let { abrir ->
        { sourceId, url, titulo ->
            FontesDaObra.marcarParaTestar(manga, sourceId)
            abrir(sourceId, url, titulo)
        }
    }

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
                onAbrirWebView = abrirSite,
                testando = fonte.sourceId in estado.testando,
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
        // Artur (26/12): "Fontes com erro (N)" pequeno e discreto, sempre fechado; toca para ver
        val comErro = estado.comErro
        if (comErro.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { verErros = !verErros }
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                Text(
                    text = stringResource(KMR.strings.fontes_obra_com_erro, comErro.size),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                )
                Icon(
                    imageVector = if (verErros) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f),
                    modifier = Modifier.size(16.dp),
                )
            }
            if (verErros) {
                comErro.forEach { item ->
                    LinhaFonteComErro(
                        item = item,
                        onAbrirWebView = abrirSite,
                        testando = item.sourceId in estado.testando,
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
    testando: Boolean = false,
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
                text = if (testando) {
                    stringResource(KMR.strings.fontes_obra_testando)
                } else if (fonte.erro != null && fonte.capitulos == null) {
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
        if (testando) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(horizontal = 12.dp).size(16.dp))
        } else if (mostraWebView && onAbrirWebView != null) {
            val base = remember(fonte.sourceId) {
                runCatching { (Injekt.get<SourceManager>().get(fonte.sourceId) as? HttpSource)?.baseUrl }.getOrNull()
            }
            BotoesSite(
                sourceId = fonte.sourceId,
                nomeFonte = fonte.nomeFonte,
                urlSite = base?.takeIf { it.isNotBlank() } ?: fonte.url,
                motivo = motivoErro,
                onAbrirWebView = onAbrirWebView,
            )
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
    testando: Boolean = false,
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
                text = if (testando) stringResource(KMR.strings.fontes_obra_testando) else motivoFonte(motivo, item.erro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (testando) {
            CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.padding(horizontal = 12.dp).size(16.dp))
        } else if (onAbrirWebView != null && !item.url.isNullOrBlank() && motivo !is SaudeFontesMotivo.Motivo.Assinantes) {
            BotoesSite(
                sourceId = item.sourceId,
                nomeFonte = item.nomeFonte,
                urlSite = item.url,
                motivo = motivo,
                onAbrirWebView = onAbrirWebView,
            )
        }
    }
}

/**
 * Artur (26/12): fonte que pede login ganha "Entrar" e "Criar conta" (endereços pela família da extensão, no WebView
 * do app para o login ficar nos cookies do app); as demais, "WebView" na página inicial do site.
 */
@Composable
private fun BotoesSite(
    sourceId: Long,
    nomeFonte: String,
    urlSite: String,
    motivo: SaudeFontesMotivo.Motivo?,
    onAbrirWebView: (sourceId: Long, url: String, titulo: String) -> Unit,
) {
    if (motivo is SaudeFontesMotivo.Motivo.Login) {
        val enderecos = remember(sourceId) { LoginFonte.daFonte(sourceId) }
        Column(horizontalAlignment = Alignment.End) {
            TextButton(onClick = { onAbrirWebView(sourceId, enderecos?.entrar ?: urlSite, nomeFonte) }) {
                Text(stringResource(KMR.strings.fontes_obra_entrar), style = MaterialTheme.typography.labelLarge)
            }
            enderecos?.criarConta?.let { cadastro ->
                TextButton(onClick = { onAbrirWebView(sourceId, cadastro, nomeFonte) }) {
                    Text(stringResource(KMR.strings.fontes_obra_criar_conta), style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    } else {
        TextButton(onClick = { onAbrirWebView(sourceId, urlSite, nomeFonte) }) {
            Text(stringResource(KMR.strings.fontes_obra_abrir_webview), style = MaterialTheme.typography.labelLarge)
        }
    }
}

/** Artur (26/12): motivo curto e claro ("Pede login", "Site fora do ar", "Só para assinantes", "Demorou demais"…). */
@Composable
private fun motivoFonte(motivo: SaudeFontesMotivo.Motivo?, cru: String): String = when (motivo) {
    is SaudeFontesMotivo.Motivo.ForaDoAr -> stringResource(KMR.strings.fontes_obra_erro_fora)
    is SaudeFontesMotivo.Motivo.Cloudflare -> stringResource(KMR.strings.fontes_obra_erro_cloudflare)
    is SaudeFontesMotivo.Motivo.Login -> if (motivo.discord) {
        stringResource(KMR.strings.fontes_obra_erro_login_discord)
    } else if (motivo.verificacao) {
        // Artur: Turnstile/captcha da fonte (ex.: ToonLivre); com a conta logada a fonte não pede
        stringResource(KMR.strings.fontes_obra_erro_verificacao)
    } else {
        stringResource(KMR.strings.fontes_obra_erro_login)
    }
    is SaudeFontesMotivo.Motivo.EnderecoMudou -> stringResource(KMR.strings.fontes_obra_erro_endereco)
    SaudeFontesMotivo.Motivo.MuitosPedidos -> stringResource(KMR.strings.fontes_obra_erro_muitos)
    SaudeFontesMotivo.Motivo.SemConexao -> stringResource(KMR.strings.fontes_obra_erro_sem_conexao)
    SaudeFontesMotivo.Motivo.Certificado -> stringResource(KMR.strings.fontes_obra_erro_certificado)
    is SaudeFontesMotivo.Motivo.OutroHttp -> stringResource(KMR.strings.fontes_obra_erro_http, motivo.codigo)
    SaudeFontesMotivo.Motivo.Assinantes -> stringResource(KMR.strings.fontes_obra_erro_assinantes)
    SaudeFontesMotivo.Motivo.Demorou -> stringResource(KMR.strings.fontes_obra_erro_demorou)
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

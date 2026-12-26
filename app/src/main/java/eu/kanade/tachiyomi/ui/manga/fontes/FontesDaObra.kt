package eu.kanade.tachiyomi.ui.manga.fontes

import android.app.Application
import android.graphics.Bitmap
import coil3.asDrawable
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import eu.kanade.domain.manga.model.toSManga
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.extension.ExtensoesRecomendadas
import eu.kanade.tachiyomi.source.CatalogueSource
import eu.kanade.tachiyomi.source.isLocalOrStub
import eu.kanade.tachiyomi.source.model.SChapter
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.browse.source.saude.SaudeFontesMotivo
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import eu.kanade.tachiyomi.util.system.getBitmapOrNull
import exh.log.xLogE
import exh.source.MERGED_SOURCE_ID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.core.common.util.QuerySanitizer.sanitize
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MangaCover
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap

// KMK -->
/**
 * "Fontes desta obra": procura a MESMA obra nas extensões instaladas e habilitadas (mesmo filtro da Busca Global:
 * idiomas ativos, fontes não desativadas, fontes secretas fora com o cofre trancado; ordem PT-BR → Multi → EN),
 * mede nº de capítulos e data do mais recente e ranqueia. Até 5 fontes ao mesmo tempo, 15 s por fonte (25 s nas
 * PT-BR), resultados aparecem à medida que chegam. Cache em memória por obra durante a sessão do app.
 *
 * Artur (26/12): nas fontes PT-BR a busca é larga (apelidos aprendidos, nomes PT do MangaDex/MangaUpdates, título
 * PT, inglês, sigla de rank, palavra distintiva, protagonista; até 5 consultas) e quem não casa pelo nome é
 * conferido pela capa (dHash), sinopse e nº de capítulos: alta confiança entra, média vai para "Talvez seja esta".
 * Fontes vinculadas (por ele ou ao abrir/ler por elas) entram direto, sem buscar.
 */
object FontesDaObra {

    private const val PARALELO = 5
    private const val TEMPO_LIMITE_MS = 15_000L
    private const val TEMPO_LIMITE_PT_MS = 25_000L

    /** Artur: fonte lenta que estourou o tempo tenta mais uma vez com este tempo antes de virar erro. */
    private const val TEMPO_NOVA_TENTATIVA_MS = 25_000L
    private const val TEMPO_ESGOTADO = "Tempo esgotado"
    private const val FOLGA_MIN_CAPITULOS_MS = 500L
    private const val TEMPO_EXTERNOS_MS = 6_000L
    private const val PARALELO_CONFERIR = 4
    private const val TEMPO_CONFERIR_MS = 12_000L
    private const val CANDIDATOS_POR_TERMO = 6
    private const val CANDIDATOS_POR_FONTE = 3
    private const val MAX_CONFERIR = 16
    private const val MAX_CACHE_BUSCAS = 300

    data class CapaDeFonte(val url: String, val sourceId: Long)

    data class Estado(
        val buscando: Boolean = false,
        val buscou: Boolean = false,
        val feitas: Int = 0,
        val total: Int = 0,
        val achadas: List<FonteAchada> = emptyList(),
        val comErro: List<FonteComErro> = emptyList(),
        /** Artur: candidatos de confiança média ("Talvez seja esta"), um por fonte. */
        val talvez: List<FonteAchada> = emptyList(),
        /** Artur: conferindo capas/sinopses dos candidatos da busca larga. */
        val conferindo: Boolean = false,
        /** Artur: fontes com erro sendo testadas de novo (depois de voltar do site/login). */
        val testando: Set<Long> = emptySet(),
    ) {
        /** Capas que vieram de cada fonte achada (para "Escolher capa e nome"). */
        val capas: List<CapaDeFonte>
            get() = achadas
                .mapNotNull { f -> f.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { CapaDeFonte(it, f.sourceId) } }
                .distinctBy { it.url }
    }

    /** Resultado da busca manual "Procurar em português". */
    data class ResultadoManual(
        val sourceId: Long,
        val nomeFonte: String,
        val lang: String,
        val url: String,
        val titulo: String,
        val thumbnailUrl: String?,
    )

    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val estados = ConcurrentHashMap<String, MutableStateFlow<Estado>>()
    private val trabalhos = ConcurrentHashMap<String, Job>()

    /** Chave do aprendizado (a do [ObraGrupo]) de cada obra aberta nesta sessão. */
    private val chavesObra = ConcurrentHashMap<String, String>()

    /** Artur: última busca de cada obra, para testar de novo só uma fonte (argumento = id da fonte). */
    private val ultimasBuscas = ConcurrentHashMap<String, suspend (Long) -> Unit>()

    /** Artur: fontes que ele abriu no site (login/Cloudflare) e devem ser testadas de novo ao voltar. */
    private val pendentes = ConcurrentHashMap<String, Set<Long>>()

    /** Cache de buscas da sessão ("sourceId|termo" → resultados). */
    private val cacheBuscas = ConcurrentHashMap<String, List<SManga>>()

    private fun chave(manga: Manga): String = if (manga.id > 0) "id:${manga.id}" else "${manga.source}:${manga.url}"

    private fun fluxo(manga: Manga): MutableStateFlow<Estado> = estados.getOrPut(chave(manga)) { MutableStateFlow(Estado()) }

    fun estado(manga: Manga): StateFlow<Estado> = fluxo(manga).asStateFlow()

    /**
     * Começa a busca (no escopo do app: termina e fica em cache mesmo se a página fechar).
     * Sem [forcar], não repete se já buscou ou está buscando nesta sessão. [chaveObra] = chave do [ObraGrupo]
     * (aprendizado); [sinopses] = sinopse da fonte e a traduzida (conferência dos candidatos).
     */
    fun buscar(
        manga: Manga,
        nomes: List<String>,
        ingles: String? = null,
        forcar: Boolean = false,
        titulosPt: List<String> = emptyList(),
        chaveObra: String? = null,
        sinopses: List<String> = emptyList(),
        anilistId: Int? = null,
    ) {
        val chave = chave(manga)
        chaveObra?.let { chavesObra[chave] = it }
        val fluxo = fluxo(manga)
        val atual = fluxo.value
        if (!forcar && (atual.buscando || atual.buscou)) return
        trabalhos.remove(chave)?.cancel()
        fluxo.update { it.copy(buscando = true) }
        ultimasBuscas[chave] = { somente ->
            executar(manga, nomes, ingles, titulosPt, chaveObra, sinopses, anilistId, fluxo, somente)
        }
        trabalhos[chave] = escopo.launch {
            try {
                executar(manga, nomes, ingles, titulosPt, chaveObra, sinopses, anilistId, fluxo)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                xLogE("Fontes desta obra: busca interrompida", e)
            }
            fluxo.update { it.copy(buscando = false, buscou = true, conferindo = false) }
            testarPendentes(manga)
        }
    }

    /** Artur: ele vai abrir o site desta fonte (login/Cloudflare); ao voltar, [testarPendentes] testa de novo. */
    fun marcarParaTestar(manga: Manga, sourceId: Long) {
        pendentes.merge(chave(manga), setOf(sourceId)) { a, b -> a + b }
    }

    /** Testa de novo as fontes marcadas (fica para o fim da busca geral se ela ainda está rodando). */
    fun testarPendentes(manga: Manga) {
        val chave = chave(manga)
        if (fluxo(manga).value.buscando) return
        pendentes.remove(chave)?.forEach { testarDeNovo(manga, it) }
    }

    /**
     * Refaz a busca só nesta fonte (com erro na lista ou achada sem capítulos). Se agora funciona, sai de
     * "Fontes com erro" (achou = entra na lista; respondeu sem achar = só some do erro).
     */
    fun testarDeNovo(manga: Manga, sourceId: Long) {
        val refazer = ultimasBuscas[chave(manga)] ?: return
        val fluxo = fluxo(manga)
        val e = fluxo.value
        if (e.buscando || sourceId in e.testando) return
        val antigo = e.comErro.firstOrNull { it.sourceId == sourceId }
        if (antigo == null && e.achadas.none { it.sourceId == sourceId && it.erro != null }) return
        fluxo.update { it.copy(testando = it.testando + sourceId) }
        escopo.launch {
            try {
                refazer(sourceId)
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                xLogE("Fontes desta obra: novo teste falhou", ex)
            }
            // o erro antigo só fica se o novo teste não publicou outro erro nem achou a obra (aí ele já foi trocado)
            fluxo.update { s ->
                val falhouDeNovo = s.comErro.any { it.sourceId == sourceId && it !== antigo }
                s.copy(
                    comErro = if (falhouDeNovo) s.comErro else s.comErro.filterNot { it === antigo },
                    testando = s.testando - sourceId,
                    conferindo = false,
                )
            }
        }
    }

    private fun idiomaHabilitado(lang: String, habilitados: Set<String>): Boolean =
        habilitados.any {
            it.equals(lang, ignoreCase = true) ||
                (it.equals("pt", ignoreCase = true) && lang.equals("pt-BR", ignoreCase = true))
        }

    private suspend fun fontesHabilitadas(atualId: Long): List<CatalogueSource> {
        val sourcePreferences = Injekt.get<SourcePreferences>()
        val sourceManager = Injekt.get<SourceManager>()
        val enabledLanguages = sourcePreferences.enabledLanguages().get()
        val disabledSources = sourcePreferences.disabledSources().get()
        val secretas = if (SecretVaultManager.isUnlocked.value) {
            emptySet()
        } else {
            runCatching {
                SecretVaultManager.getSecretSourceIds(
                    SecretVaultManager.getSecretExtensionPkgs(),
                    Injekt.get<ExtensionManager>(),
                )
            }.getOrDefault(emptySet())
        }
        // Artur: extensões que ele tirou (só para assinantes / site morto) não são procuradas
        val desativadas = runCatching { Injekt.get<ExtensionManager>().idsFontesDesativadas() }.getOrDefault(emptySet())
        return sourceManager.getVisibleSources()
            .asSequence()
            .filterIsInstance<CatalogueSource>()
            .filter {
                it.id != atualId &&
                    it.id !in desativadas &&
                    !ExtensoesRecomendadas.desativada(null, it.name) &&
                    it.id != MERGED_SOURCE_ID &&
                    !it.isLocalOrStub() &&
                    idiomaHabilitado(it.lang, enabledLanguages) &&
                    "${it.id}" !in disabledSources &&
                    it.id !in secretas
            }
            .sortedWith(compareBy({ FontesDaObraLogic.prioridadeIdioma(it.lang) }, { it.name.lowercase() }))
            .toList()
    }

    /** Fontes PT-BR habilitadas (sem a da obra), para "Procurar em português". */
    suspend fun fontesPt(manga: Manga): List<CatalogueSource> =
        fontesHabilitadas(manga.source).filter { FontesPtLogic.ehPt(it.lang) }

    private sealed interface ResultadoBusca {
        data class Achada(val fonte: FonteAchada) : ResultadoBusca
        data class Falha(val erro: FonteComErro) : ResultadoBusca
        data object NaoAchada : ResultadoBusca
    }

    private data class CapitulosResultado(val lista: List<SChapter>?, val erro: String? = null)

    /** Candidato da busca larga (não casou pelo nome) para conferir pela capa/sinopse/capítulos. */
    private class Candidato(val fonte: CatalogueSource, val manga: SManga, val parecido: Boolean)

    private suspend fun executar(
        manga: Manga,
        nomes: List<String>,
        inglesDado: String?,
        titulosPt: List<String>,
        chaveObra: String?,
        sinopses: List<String>,
        anilistId: Int?,
        fluxo: MutableStateFlow<Estado>,
        // Artur: só esta fonte (novo teste depois do login), sem zerar a lista
        somente: Long? = null,
    ) {
        val fonteAtual = (Injekt.get<SourceManager>().get(manga.source) as? CatalogueSource)
            ?.takeUnless { it.id == MERGED_SOURCE_ID || it.isLocalOrStub() }
            ?.takeIf { somente == null || it.id == somente }
        // Artur: obra aberta por uma fonte PT-BR => o título dela é apelido da obra (vale para as outras fontes PT)
        if (fonteAtual != null && FontesPtLogic.ehPt(fonteAtual.lang)) {
            ApelidosObra.aprenderApelido(chaveObra, manga.ogTitle)
        }
        val baseNomes = (nomes + titulosPt + manga.title + manga.ogTitle).filter { it.isNotBlank() }
        val ingles = inglesDado?.takeIf { it.isNotBlank() } ?: FontesDaObraLogic.adivinharIngles(baseNomes, manga.ogTitle)
        val aprendidos = ApelidosObra.apelidos(chaveObra)
        val fontes = fontesHabilitadas(manga.source).filter { somente == null || it.id == somente }
        val rejeitados = ApelidosObra.rejeitados(chaveObra)
        val vinculos = ApelidosObra.vinculos(chaveObra).associateBy { it.sourceId }
        val rank = FontesPtLogic.termoRank(listOfNotNull(ingles) + baseNomes)
        // Artur: nomes PT prováveis (dicionário de scans) a partir de todos os nomes — só termos, o resultado é conferido
        val candidatosPt = FontesPtLogic.candidatosPt(listOfNotNull(ingles) + baseNomes)
        if (somente == null) {
            fluxo.value = Estado(buscando = true, total = fontes.size + (if (fonteAtual != null) 1 else 0))
        }
        val candidatos = java.util.Collections.synchronizedList(mutableListOf<Candidato>())

        fun publicar(resultado: ResultadoBusca) {
            fluxo.update { e ->
                when (resultado) {
                    is ResultadoBusca.Achada -> {
                        val achada = resultado.fonte
                        val lista = e.achadas.filterNot { it.sourceId == achada.sourceId } + achada
                        e.copy(
                            feitas = e.feitas + 1,
                            achadas = FontesDaObraLogic.ranquear(lista),
                            comErro = e.comErro.filterNot { it.sourceId == achada.sourceId },
                            talvez = e.talvez.filterNot { it.sourceId == achada.sourceId },
                        )
                    }
                    is ResultadoBusca.Falha -> {
                        val falha = resultado.erro
                        val erros = e.comErro.filterNot { it.sourceId == falha.sourceId } + falha
                        e.copy(feitas = e.feitas + 1, comErro = FontesDaObraLogic.ordenarErros(erros))
                    }
                    ResultadoBusca.NaoAchada -> e.copy(feitas = e.feitas + 1)
                }
            }
        }

        val semaforo = Semaphore(PARALELO)
        coroutineScope {
            // Nomes PT de fora (cache de 14 dias): as fontes PT-BR esperam no máximo alguns segundos por eles.
            val externos = async {
                val fora = runCatching {
                    withTimeoutOrNull(TEMPO_EXTERNOS_MS) { ApelidosObra.externos(chaveObra, ingles, anilistId) }
                }.getOrNull() ?: ApelidosObra.externosGuardados(chaveObra)
                fora + nomes.filter(FontesPtLogic::pareceNomePt)
            }
            val tarefas = buildList {
                if (fonteAtual != null) {
                    add(
                        async {
                            semaforo.withPermit {
                                val r = daFonteAtual(fonteAtual, manga)
                                ensureActive()
                                publicar(ResultadoBusca.Achada(r))
                            }
                        },
                    )
                }
                fontes.forEach { fonte ->
                    add(
                        async {
                            semaforo.withPermit {
                                val vinculo = vinculos[fonte.id]
                                val r = if (vinculo != null) {
                                    daVinculada(fonte, vinculo)
                                } else {
                                    val pt = FontesPtLogic.ehPt(fonte.lang)
                                    val apelidos = (if (pt) aprendidos + externos.await() else aprendidos)
                                        .distinctBy { FontesDaObraLogic.normalizar(it) }
                                    val todosNomes = baseNomes + apelidos
                                    val base = FontesDaObraLogic.termosBuscaPorIdioma(
                                        lang = fonte.lang,
                                        ingles = ingles,
                                        tituloFonte = manga.ogTitle,
                                        nomes = todosNomes,
                                        titulosPt = titulosPt,
                                    )
                                    val termos = if (pt) {
                                        FontesPtLogic.termosPt(
                                            base = base,
                                            apelidos = apelidos,
                                            ingles = ingles,
                                            tituloFonte = manga.ogTitle,
                                            curtos = FontesPtLogic.termosCurtos(
                                                titulos = listOfNotNull(ingles) + baseNomes,
                                                titulosPt = titulosPt + apelidos,
                                                sinopse = sinopses.firstOrNull(),
                                            ),
                                            candidatos = candidatosPt,
                                        )
                                    } else {
                                        base
                                    }
                                    procurarNaFonte(
                                        fonte = fonte,
                                        termos = termos,
                                        todosNomes = todosNomes,
                                        apelidos = apelidos,
                                        ingles = ingles,
                                        rejeitados = rejeitados,
                                        coletar = if (pt) ({ candidatos += it }) else null,
                                        rank = rank,
                                        nomesParecido = todosNomes + candidatosPt,
                                    )
                                }
                                ensureActive()
                                publicar(r)
                            }
                        },
                    )
                }
            }
            tarefas.awaitAll()
        }

        // Artur: 2ª fase — confere pela capa/sinopse/capítulos os candidatos PT-BR das fontes que não acharam pelo nome.
        val jaAchadas = fluxo.value.achadas.map { it.sourceId }.toSet()
        val conferir = synchronized(candidatos) { candidatos.toList() }
            .filter { it.fonte.id !in jaAchadas }
            .groupBy { it.fonte.id }
            .values
            .flatMap { lista -> lista.sortedByDescending { it.parecido }.take(CANDIDATOS_POR_FONTE) }
            .sortedByDescending { it.parecido }
            .take(MAX_CONFERIR)
        if (conferir.isEmpty()) return
        fluxo.update { it.copy(conferindo = true) }
        conferirCandidatos(manga, conferir, sinopses, fluxo)
    }

    private suspend fun conferirCandidatos(
        manga: Manga,
        conferir: List<Candidato>,
        sinopses: List<String>,
        fluxo: MutableStateFlow<Estado>,
    ) {
        val achadas = fluxo.value.achadas
        val referencias = buildList {
            hashCapa(manga)?.let(::add)
            achadas.filterNot { it.atual }.take(3).forEach { f ->
                f.thumbnailUrl?.takeIf { it.isNotBlank() }?.let { url -> hashCapa(capaDe(f.sourceId, url))?.let(::add) }
            }
        }
        val capRef = achadas.mapNotNull { it.ultimo?.toInt() ?: it.capitulos }.filter { it > 0 }.maxOrNull()
        val semaforo = Semaphore(PARALELO_CONFERIR)
        coroutineScope {
            conferir.map { c ->
                async {
                    semaforo.withPermit {
                        val r = withTimeoutOrNull(TEMPO_CONFERIR_MS) {
                            try {
                                conferirUm(c, referencias, sinopses, capRef)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                xLogE("Fontes desta obra: conferir candidato falhou em ${c.fonte.name}", e)
                                null
                            }
                        } ?: return@withPermit
                        val (achada, confianca) = r
                        fluxo.update { e -> juntarConferido(e, achada, confianca) }
                    }
                }
            }.awaitAll()
        }
    }

    private fun juntarConferido(e: Estado, achada: FonteAchada, confianca: Confianca): Estado {
        if (e.achadas.any { it.sourceId == achada.sourceId }) return e
        return when (confianca) {
            Confianca.ALTA -> e.copy(
                achadas = FontesDaObraLogic.ranquear(e.achadas + achada),
                talvez = e.talvez.filterNot { it.sourceId == achada.sourceId },
            )
            Confianca.MEDIA -> {
                val outra = e.talvez.firstOrNull { it.sourceId == achada.sourceId }
                if (outra != null && (outra.pontos ?: 0.0) >= (achada.pontos ?: 0.0)) {
                    e
                } else {
                    e.copy(
                        talvez = (e.talvez.filterNot { it.sourceId == achada.sourceId } + achada)
                            .sortedByDescending { it.pontos ?: 0.0 },
                    )
                }
            }
            Confianca.BAIXA -> e
        }
    }

    /** Confere um candidato: capa primeiro (barata, com cache do Coil); capa muito diferente sem título parecido para aí. */
    private suspend fun conferirUm(
        c: Candidato,
        referencias: List<Long>,
        sinopses: List<String>,
        capRef: Int?,
    ): Pair<FonteAchada, Confianca>? {
        val thumb = runCatching { c.manga.thumbnail_url }.getOrNull()
        val dist = FontesPtLogic.menorDistancia(
            thumb?.takeIf { it.isNotBlank() }?.let { hashCapa(capaDe(c.fonte.id, it)) },
            referencias,
        )
        if (dist != null && dist > 20 && !c.parecido) return null
        val update = c.fonte.getMangaUpdate(c.manga, emptyList(), fetchDetails = true, fetchChapters = true)
        val titulo = runCatching { c.manga.title }.getOrDefault("")
        val resumo = resumoDe(titulo, update.chapters)
        val descricao = runCatching { update.manga.description }.getOrNull()
        val sinopse = sinopses.mapNotNull { FontesPtLogic.similaridadeSinopse(it, descricao) }.maxOrNull()
        val sinais = SinaisCandidato(
            distCapa = dist,
            sinopse = sinopse,
            capitulosCand = resumo.ultimo?.toInt() ?: resumo.reais,
            capitulosRef = capRef,
            tituloParecido = c.parecido,
        )
        val confianca = FontesPtLogic.classificar(sinais)
        if (confianca == Confianca.BAIXA) return null
        val achada = FonteAchada(
            sourceId = c.fonte.id,
            nomeFonte = c.fonte.name,
            lang = c.fonte.lang,
            url = c.manga.url,
            titulo = titulo,
            thumbnailUrl = thumb,
            capitulos = resumo.reais,
            ultimaData = FontesDaObraLogic.ultimaData(update.chapters.map { it.date_upload }),
            ultimo = resumo.ultimo,
            extras = resumo.extras,
            motivo = MotivoFonte.CAPA,
            pontos = FontesPtLogic.pontuar(sinais),
        )
        return achada to confianca
    }

    fun capaDe(sourceId: Long, url: String): MangaCover = MangaCover(
        mangaId = -1000L - (url.hashCode().toLong() and 0x7fffffff),
        sourceId = sourceId,
        isMangaFavorite = false,
        ogUrl = url,
        lastModified = 0L,
    )

    /** dHash da capa (carregada pelo Coil com o cliente e os headers da fonte); null se não carregou. */
    suspend fun hashCapa(data: Any): Long? = try {
        val ctx = Injekt.get<Application>()
        val req = ImageRequest.Builder(ctx).data(data).size(96, 144).allowHardware(false).build()
        val bmp = ctx.imageLoader.execute(req).image?.asDrawable(ctx.resources)?.getBitmapOrNull()
        bmp?.let {
            val pequena = Bitmap.createScaledBitmap(it, 9, 8, true)
            val px = IntArray(72)
            pequena.getPixels(px, 0, 9, 0, 0, 9, 8)
            FontesPtLogic.dHash(
                IntArray(72) { i ->
                    val c = px[i]
                    (((c shr 16) and 0xff) * 299 + ((c shr 8) and 0xff) * 587 + (c and 0xff) * 114) / 1000
                },
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun daFonteAtual(fonte: CatalogueSource, manga: Manga): FonteAchada {
        val resCaps = capitulosDe(fonte, manga.toSManga(), TEMPO_LIMITE_MS, TEMPO_NOVA_TENTATIVA_MS)
        val capitulos = resCaps.lista
        val (resumo, ultima) = if (capitulos != null) {
            resumoDe(manga.title, capitulos) to FontesDaObraLogic.ultimaData(capitulos.map { it.date_upload })
        } else if (manga.id > 0) {
            // Fonte fora do ar: usa o que já está no aparelho.
            val locais = runCatching { Injekt.get<GetChaptersByMangaId>().await(manga.id) }.getOrDefault(emptyList())
            if (locais.isEmpty()) {
                null to null
            } else {
                FontesDaObraLogic.resumir(locais.map { it.chapterNumber to it.name }) to
                    FontesDaObraLogic.ultimaData(locais.map { it.dateUpload })
            }
        } else {
            null to null
        }
        return FonteAchada(
            sourceId = fonte.id,
            nomeFonte = fonte.name,
            lang = fonte.lang,
            url = manga.url,
            titulo = manga.title,
            thumbnailUrl = manga.ogThumbnailUrl,
            capitulos = resumo?.reais,
            ultimaData = ultima,
            atual = true,
            ultimo = resumo?.ultimo,
            extras = resumo?.extras ?: 0,
            erro = if (capitulos == null) resCaps.erro else null,
        )
    }

    /** Fonte já vinculada a esta obra: não busca, só lê os capítulos. */
    private suspend fun daVinculada(fonte: CatalogueSource, v: FontesPtLogic.Vinculo): ResultadoBusca {
        val sManga = SManga.create().apply {
            url = v.url
            title = v.titulo
        }
        val resCaps = capitulosDe(fonte, sManga, TEMPO_LIMITE_MS, TEMPO_NOVA_TENTATIVA_MS)
        return ResultadoBusca.Achada(montarAchada(fonte, sManga, resCaps, v.motivo))
    }

    private fun montarAchada(
        fonte: CatalogueSource,
        sManga: SManga,
        resCaps: CapitulosResultado,
        motivo: MotivoFonte?,
    ): FonteAchada {
        val titulo = runCatching { sManga.title }.getOrDefault("")
        val capitulos = resCaps.lista
        val resumo = capitulos?.let { resumoDe(titulo, it) }
        return FonteAchada(
            sourceId = fonte.id,
            nomeFonte = fonte.name,
            lang = fonte.lang,
            url = sManga.url,
            titulo = titulo,
            thumbnailUrl = runCatching { sManga.thumbnail_url }.getOrNull(),
            capitulos = resumo?.reais,
            ultimaData = capitulos?.let { lista -> FontesDaObraLogic.ultimaData(lista.map { it.date_upload }) },
            ultimo = resumo?.ultimo,
            extras = resumo?.extras ?: 0,
            erro = if (capitulos == null) resCaps.erro else null,
            motivo = motivo,
        )
    }

    /** Busca na fonte com cache da sessão (a exceção sobe para quem chamou). */
    suspend fun buscarComCache(fonte: CatalogueSource, termo: String): List<SManga> {
        val k = "${fonte.id}|${FontesDaObraLogic.normalizar(termo).ifEmpty { termo }}"
        cacheBuscas[k]?.let { return it }
        val r = fonte.getSearchManga(1, termo.sanitize(), fonte.getFilterList()).mangas
        if (cacheBuscas.size > MAX_CACHE_BUSCAS) cacheBuscas.clear()
        cacheBuscas[k] = r
        return r
    }

    private suspend fun procurarNaFonte(
        fonte: CatalogueSource,
        termos: List<String>,
        todosNomes: List<String>,
        apelidos: List<String>,
        ingles: String?,
        rejeitados: Set<String>,
        coletar: ((Candidato) -> Unit)?,
        rank: String?,
        nomesParecido: List<String> = todosNomes,
        // Artur: 2ª tentativa de fonte que demorou demais (tempo 50% maior)
        segunda: Boolean = false,
    ): ResultadoBusca {
        val chaves = FontesDaObraLogic.chaves(todosNomes)
        val chavesApelidos = FontesDaObraLogic.chaves(apelidos) -
            FontesDaObraLogic.chaves(todosNomes.filterNot { it in apelidos })
        val chavesPalavras = todosNomes.map { FontesDaObraLogic.palavrasSignificativas(it).toSet() }
            .filter { it.size >= 2 }
            .distinct()
        val tempo = (if (coletar != null) TEMPO_LIMITE_PT_MS else TEMPO_LIMITE_MS).let { if (segunda) it * 3 / 2 else it }
        val inicio = System.currentTimeMillis()
        var ultimoErro: String? = null
        var respondeu = false
        val vistos = mutableSetOf<String>()
        val achado = withTimeoutOrNull(tempo) {
            for (termo in termos) {
                val brutos = try {
                    buscarComCache(fonte, termo).also { respondeu = true }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    xLogE("Fontes desta obra: busca falhou em ${fonte.name}", e)
                    ultimoErro = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                    emptyList()
                }
                val resultados = brutos.filter { r ->
                    runCatching { FontesPtLogic.chaveRejeito(fonte.id, r.url) !in rejeitados }.getOrDefault(false)
                }
                val m = FontesDaObraLogic.melhor(
                    resultados,
                    { runCatching { it.title }.getOrNull() },
                    chaves,
                    ingles,
                    chavesPalavras,
                )
                if (m != null) return@withTimeoutOrNull m
                if (coletar != null) {
                    resultados.take(CANDIDATOS_POR_TERMO).forEach { r ->
                        val url = runCatching { r.url }.getOrNull() ?: return@forEach
                        if (vistos.add(url)) {
                            val t = runCatching { r.title }.getOrNull()
                            coletar(Candidato(fonte, r, FontesPtLogic.tituloParecido(t, nomesParecido, rank)))
                        }
                    }
                }
            }
            null
        }
        if (achado == null) {
            // Artur: se alguma consulta respondeu, a fonte funciona (só não achou); erro só se nenhuma respondeu.
            val expirou = System.currentTimeMillis() - inicio >= tempo
            val erroFinal = when {
                respondeu -> null
                ultimoErro != null -> ultimoErro
                expirou -> TEMPO_ESGOTADO
                else -> null
            }
            // Artur: fonte lenta tenta mais uma vez antes de ir para "Fontes com erro"
            if (erroFinal != null && !segunda && demorou(erroFinal)) {
                return procurarNaFonte(fonte, termos, todosNomes, apelidos, ingles, rejeitados, coletar, rank, nomesParecido, segunda = true)
            }
            return if (erroFinal != null) {
                ResultadoBusca.Falha(
                    FonteComErro(
                        sourceId = fonte.id,
                        nomeFonte = fonte.name,
                        lang = fonte.lang,
                        url = (fonte as? HttpSource)?.baseUrl,
                        erro = erroFinal,
                    ),
                )
            } else {
                ResultadoBusca.NaoAchada
            }
        }
        val motivo = if (FontesDaObraLogic.normalizar(runCatching { achado.title }.getOrNull()) in chavesApelidos) {
            MotivoFonte.APELIDO
        } else {
            MotivoFonte.NOME
        }
        // Artur: capítulos que estouram o tempo ganham mais uma tentativa antes de virar erro
        val resto = (tempo - (System.currentTimeMillis() - inicio)).coerceAtLeast(FOLGA_MIN_CAPITULOS_MS)
        val resCaps = capitulosDe(fonte, achado, resto, TEMPO_NOVA_TENTATIVA_MS)
        return ResultadoBusca.Achada(montarAchada(fonte, achado, resCaps, motivo))
    }

    // ---------- aprendizado e busca manual ----------

    /** Ele abriu ou leu a obra por uma fonte PT-BR da lista: o título dela vira apelido e a fonte fica vinculada. */
    fun aprenderDe(manga: Manga, f: FonteAchada) {
        if (f.atual || !FontesPtLogic.ehPt(f.lang)) return
        val chaveObra = chavesObra[chave(manga)] ?: return
        val motivo = if (f.motivo == MotivoFonte.NOME) MotivoFonte.NOME else MotivoFonte.VINCULADA
        escopo.launch {
            runCatching { ApelidosObra.vincular(chaveObra, FontesPtLogic.Vinculo(f.sourceId, motivo, f.url, f.titulo)) }
        }
    }

    /** "Não é": some de "Talvez seja esta" e não é sugerida de novo para esta obra. */
    fun rejeitar(manga: Manga, f: FonteAchada) {
        fluxo(manga).update { e -> e.copy(talvez = e.talvez.filterNot { it.sourceId == f.sourceId && it.url == f.url }) }
        val chaveObra = chavesObra[chave(manga)]
        escopo.launch { runCatching { ApelidosObra.rejeitar(chaveObra, f.sourceId, f.url) } }
    }

    /**
     * "É esta" / "Vincular": grava como fonte da obra (apelido + vínculo) e põe na lista com o selo
     * "vinculada por você", lendo os capítulos.
     */
    fun vincular(manga: Manga, sourceId: Long, url: String, titulo: String, thumbnailUrl: String?) {
        val fluxo = fluxo(manga)
        val chaveObra = chavesObra[chave(manga)]
        fluxo.update { e -> e.copy(talvez = e.talvez.filterNot { it.sourceId == sourceId }) }
        escopo.launch {
            try {
                ApelidosObra.vincular(chaveObra, FontesPtLogic.Vinculo(sourceId, MotivoFonte.VINCULADA, url, titulo))
                val fonte = Injekt.get<SourceManager>().get(sourceId) as? CatalogueSource ?: return@launch
                val sManga = SManga.create().apply {
                    this.url = url
                    this.title = titulo
                    thumbnail_url = thumbnailUrl
                }
                val achada = montarAchada(
                    fonte,
                    sManga,
                    capitulosDe(fonte, sManga, TEMPO_LIMITE_MS, TEMPO_NOVA_TENTATIVA_MS),
                    MotivoFonte.VINCULADA,
                )
                fluxo.update { e ->
                    e.copy(
                        achadas = FontesDaObraLogic.ranquear(e.achadas.filterNot { it.sourceId == sourceId } + achada),
                        comErro = e.comErro.filterNot { it.sourceId == sourceId },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                xLogE("Fontes desta obra: vincular falhou", e)
            }
        }
    }

    /** Guarda a chave de aprendizado da obra assim que a ficha a descobre (mesmo sem buscar de novo). */
    fun registrarChave(manga: Manga, chaveObra: String?) {
        chaveObra?.let { chavesObra[chave(manga)] = it }
    }

    /** Busca livre nas fontes dadas (até 4 ao mesmo tempo, 15 s cada, 10 resultados por fonte). */
    suspend fun buscarManual(fontes: List<CatalogueSource>, texto: String): List<ResultadoManual> {
        if (texto.isBlank()) return emptyList()
        val semaforo = Semaphore(PARALELO_CONFERIR)
        return coroutineScope {
            fontes.map { fonte ->
                async {
                    semaforo.withPermit {
                        withTimeoutOrNull(TEMPO_LIMITE_MS) {
                            try {
                                buscarComCache(fonte, texto.trim()).take(10).mapNotNull { m ->
                                    runCatching {
                                        ResultadoManual(fonte.id, fonte.name, fonte.lang, m.url, m.title, m.thumbnail_url)
                                    }.getOrNull()
                                }.distinctBy { it.url }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                xLogE("Procurar em português: busca falhou em ${fonte.name}", e)
                                emptyList()
                            }
                        }.orEmpty()
                    }
                }
            }.awaitAll().flatten()
        }
    }

    /**
     * Nº real de capítulos (o mesmo número de vários grupos ou em partes conta uma vez), último capítulo e extras.
     */
    private fun resumoDe(titulo: String, capitulos: List<SChapter>): ResumoCapitulos = FontesDaObraLogic.resumir(
        capitulos.map {
            tachiyomi.domain.chapter.service.ChapterRecognition
                .parseChapterNumber(titulo, it.name, it.chapter_number.toDouble()) to it.name
        },
    )

    /**
     * Lista de capítulos da fonte (como a fonte reserva lê), preservando o erro se falhou ou estourou o tempo.
     * Artur: se demorou demais e há [novaTentativaMs], tenta mais uma vez com esse tempo.
     */
    private suspend fun capitulosDe(
        fonte: CatalogueSource,
        sManga: SManga,
        tempoMs: Long,
        novaTentativaMs: Long? = null,
    ): CapitulosResultado {
        var erro: String? = null
        val lista = withTimeoutOrNull(tempoMs) {
            try {
                fonte.getMangaUpdate(sManga, emptyList(), fetchDetails = false, fetchChapters = true).chapters
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                xLogE("Fontes desta obra: capítulos falharam em ${fonte.name}", e)
                erro = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
                null
            }
        }
        return when {
            lista != null -> CapitulosResultado(lista, null)
            novaTentativaMs != null && demorou(erro) -> capitulosDe(fonte, sManga, novaTentativaMs)
            else -> CapitulosResultado(null, erro ?: TEMPO_ESGOTADO)
        }
    }

    /** Artur: sem erro (estourou o nosso tempo) ou erro de tempo da rede = vale tentar de novo. */
    private fun demorou(erro: String?): Boolean =
        erro == null || SaudeFontesMotivo.classificar(erro) == SaudeFontesMotivo.Motivo.Demorou
}
// KMK <--

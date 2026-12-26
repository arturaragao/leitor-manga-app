package eu.kanade.tachiyomi.ui.reader.loader

import android.content.Context
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.source.online.all.MergedSource
import eu.kanade.tachiyomi.ui.manga.fontes.FontesPtLogic
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.setting.ReaderPreferences
import eu.kanade.tachiyomi.ui.webview.LiberacaoSite
import eu.kanade.tachiyomi.ui.webview.LiberacaoSiteLogic
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.core.archive.archiveReader
import mihon.core.archive.epubReader
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.manga.model.MergedMangaReference
import tachiyomi.domain.source.model.StubSource
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.source.local.LocalSource
import tachiyomi.source.local.io.Format

// KMK -->
private const val NOVA_TENTATIVA_MS = 1_500L
private const val TEMPO_RESERVA_MS = 45_000L
private const val MAX_FONTES_RESERVA = 5
// KMK <--

/**
 * Loader used to retrieve the [PageLoader] for a given chapter.
 */
class ChapterLoader(
    private val context: Context,
    private val downloadManager: DownloadManager,
    private val downloadProvider: DownloadProvider,
    private val manga: Manga,
    private val source: Source,
    // SY -->
    private val sourceManager: SourceManager,
    private val readerPrefs: ReaderPreferences,
    private val mergedReferences: List<MergedMangaReference>,
    private val mergedManga: Map<Long, Manga>?,
    // SY <--
) {

    /**
     * Assigns the chapter's page loader and loads the its pages. Returns immediately if the chapter
     * is already loaded.
     */
    suspend fun loadChapter(chapter: ReaderChapter /* SY --> */, page: Int? = null/* SY <-- */) {
        if (chapterIsReady(chapter)) {
            return
        }

        chapter.state = ReaderChapter.State.Loading
        withIOContext {
            logcat { "Loading pages for ${chapter.chapter.name}" }
            try {
                var loader = getPageLoader(chapter)
                chapter.pageLoader = loader

                // KMK -->
                // Artur: download quebrado ou apagado (ex.: "apagar ao ler") => lê pela internet em vez de fechar o leitor
                val brutas = try {
                    try {
                        loader.getPages().also { if (it.isEmpty() && loader is DownloadPageLoader) error("vazio") }
                    } catch (e: Throwable) {
                        val online = source as? HttpSource
                        if (loader !is DownloadPageLoader || online == null || source is MergedSource) throw e
                        logcat(LogPriority.WARN, e) { "Download de ${chapter.chapter.name} falhou; lendo online" }
                        runCatching { loader.recycle() }
                        loader = HttpPageLoader(chapter, online)
                        chapter.pageLoader = loader
                        loader.getPages()
                    }
                } catch (e: Throwable) {
                    // Artur: a fonte não entregou as páginas (rede, Cloudflare/Turnstile, HTTP…) => outra fonte
                    val online = chapter.pageLoader as? HttpPageLoader
                    if (e is CancellationException || online == null || source is MergedSource) throw e
                    paginasDeReserva(chapter, online, e)
                }
                val pages = brutas.onEach { it.chapter = chapter }
                // KMK <--

                if (pages.isEmpty()) {
                    throw Exception(context.stringResource(MR.strings.page_list_empty_error))
                }

                // If the chapter is partially read, set the starting page to the last the user read
                // otherwise use the requested page.
                if (!chapter.chapter.read /* --> EH */ ||
                    readerPrefs
                        .preserveReadingPosition()
                        .get() ||
                    page != null // <-- EH
                ) {
                    chapter.requestedPage = /* SY --> */ page ?: /* SY <-- */ chapter.chapter.last_page_read
                }

                chapter.state = ReaderChapter.State.Loaded(pages)
            } catch (e: Throwable) {
                chapter.state = ReaderChapter.State.Error(e)
                throw e
            }
        }
    }

    // KMK -->
    /**
     * Artur: tenta mais uma vez em silêncio e, se falhar de novo, lê o mesmo capítulo por outra fonte da mesma obra
     * (PT-BR primeiro; [CapituloOutraFonte]) com um aviso curto. O progresso continua no capítulo da obra aberta
     * ([chapter]). Sem outra fonte com o capítulo, o erro original sobe (tela de erro com "Tentar de novo").
     */
    private suspend fun paginasDeReserva(chapter: ReaderChapter, online: HttpPageLoader, erro: Throwable): List<ReaderPage> {
        logcat(LogPriority.WARN, erro) { "Páginas de ${chapter.chapter.name} falharam; tentando de novo" }
        // Artur: barreira do site (403/Cloudflare/Turnstile) => liberação silenciosa num WebView invisível antes de
        // tentar de novo; se a verificação não passa sozinha, segue direto para outra fonte
        val http = source as? HttpSource
        val liberacao = if (http != null && LiberacaoSite.precisa(erro)) {
            val url = runCatching { http.getChapterUrl(chapter.chapter) }.getOrNull()?.takeIf { it.isNotBlank() }
            url?.let { LiberacaoSite.liberar(http, it) }
        } else {
            null
        }
        if (liberacao == null) delay(NOVA_TENTATIVA_MS)
        if (liberacao != LiberacaoSiteLogic.Resultado.DESAFIO) {
            try {
                return online.getPages()
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
            }
        }
        CapituloOutraFonte.marcarFalha(manga.source)
        val numero = chapter.chapter.chapter_number.toDouble()
        if (numero < 0) throw erro
        val opcoes = try {
            CapituloOutraFonte.opcoes(manga)
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            logcat(LogPriority.ERROR, e) { "Outras fontes da obra não responderam" }
            emptyList()
        }
        for (op in opcoes.take(MAX_FONTES_RESERVA)) {
            val alvo = try {
                CapituloOutraFonte.capitulo(op, numero)
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                null
            }
            if (alvo == null) continue
            val reserva = ReaderChapter(alvo.chapter)
            val local = alvo.mangaLocal
            val baixado = local != null && downloadManager.isChapterDownloaded(
                chapterName = alvo.chapter.name,
                chapterScanlator = alvo.chapter.scanlator,
                chapterUrl = alvo.chapter.url,
                mangaTitle = local.ogTitle,
                sourceId = local.source,
                skipCache = true,
            )
            val novo: PageLoader = if (baixado && local != null) {
                DownloadPageLoader(reserva, local, alvo.source, downloadManager, downloadProvider)
            } else {
                HttpPageLoader(reserva, alvo.source)
            }
            val paginas = try {
                withTimeoutOrNull(TEMPO_RESERVA_MS) { novo.getPages() }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                null
            }
            if (paginas.isNullOrEmpty()) {
                runCatching { novo.recycle() }
                CapituloOutraFonte.marcarFalha(op.sourceId)
                continue
            }
            runCatching { online.recycle() }
            chapter.pageLoader = novo
            logcat { "${chapter.chapter.name} lido pela fonte ${alvo.nomeFonte}" }
            withUIContext {
                context.toast(
                    context.stringResource(KMR.strings.leitor_outra_fonte, FontesPtLogic.numeroCapitulo(numero), alvo.nomeFonte),
                )
            }
            return paginas
        }
        throw erro
    }
    // KMK <--

    /**
     * Checks [chapter] to be loaded based on present pages and loader in addition to state.
     */
    private fun chapterIsReady(chapter: ReaderChapter): Boolean {
        return chapter.state is ReaderChapter.State.Loaded && chapter.pageLoader != null
    }

    /**
     * Returns the page loader to use for this [chapter].
     */
    private fun getPageLoader(chapter: ReaderChapter): PageLoader {
        val dbChapter = chapter.chapter
        val isDownloaded = downloadManager.isChapterDownloaded(
            chapterName = dbChapter.name,
            chapterScanlator = dbChapter.scanlator,
            chapterUrl = dbChapter.url,
            // SY -->
            mangaTitle = manga.ogTitle,
            // SY <--
            sourceId = manga.source,
            skipCache = true,
        )
        return when {
            // SY -->
            source is MergedSource -> {
                val mangaReference = mergedReferences.firstOrNull {
                    it.mangaId == chapter.chapter.manga_id
                } ?: error("Merge reference null")
                val source = sourceManager.get(mangaReference.mangaSourceId)
                    ?: error("Source ${mangaReference.mangaSourceId} was null")
                val manga = mergedManga?.get(chapter.chapter.manga_id) ?: error("Manga for merged chapter was null")
                val isMergedMangaDownloaded = downloadManager.isChapterDownloaded(
                    chapterName = chapter.chapter.name,
                    chapterScanlator = chapter.chapter.scanlator,
                    chapterUrl = chapter.chapter.url,
                    mangaTitle = manga.ogTitle,
                    sourceId = manga.source,
                    skipCache = true,
                )
                when {
                    isMergedMangaDownloaded -> DownloadPageLoader(
                        chapter = chapter,
                        manga = manga,
                        source = source,
                        downloadManager = downloadManager,
                        downloadProvider = downloadProvider,
                    )
                    source is HttpSource -> HttpPageLoader(chapter, source)
                    source is LocalSource -> source.getFormat(chapter.chapter).let { format ->
                        when (format) {
                            is Format.Directory -> DirectoryPageLoader(format.file)
                            is Format.Archive -> ArchivePageLoader(format.file.archiveReader(context))
                            is Format.Epub -> EpubPageLoader(format.file.epubReader(context))
                        }
                    }
                    else -> error(context.stringResource(MR.strings.loader_not_implemented_error))
                }
            }
            // SY <--
            isDownloaded -> DownloadPageLoader(
                chapter,
                manga,
                source,
                downloadManager,
                downloadProvider,
            )
            source is LocalSource -> source.getFormat(chapter.chapter).let { format ->
                when (format) {
                    is Format.Directory -> DirectoryPageLoader(format.file)
                    is Format.Archive -> ArchivePageLoader(format.file.archiveReader(context))
                    is Format.Epub -> EpubPageLoader(format.file.epubReader(context))
                }
            }
            source is HttpSource -> HttpPageLoader(chapter, source)
            source is StubSource -> error(context.stringResource(MR.strings.source_not_installed, source.toString()))
            else -> error(context.stringResource(MR.strings.loader_not_implemented_error))
        }
    }
}

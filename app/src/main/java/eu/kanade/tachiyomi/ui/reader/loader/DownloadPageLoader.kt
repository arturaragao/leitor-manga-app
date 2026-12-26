package eu.kanade.tachiyomi.ui.reader.loader

import android.app.Application
import android.net.Uri
import com.hippo.unifile.UniFile
import eu.kanade.tachiyomi.data.database.models.toDomainChapter
import eu.kanade.tachiyomi.data.download.DownloadManager
import eu.kanade.tachiyomi.data.download.DownloadProvider
import eu.kanade.tachiyomi.source.Source
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.util.lang.compareToCaseInsensitiveNaturalOrder
import mihon.core.archive.archiveReader
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.injectLazy
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal fun listarEntradasImagemZip(
    zf: ZipFile,
    isImage: (ZipEntry, ZipFile) -> Boolean,
): List<ZipEntry> {
    return zf.entries()
        .asSequence()
        .filter { !it.isDirectory && it.size > 0L && isImage(it, zf) }
        .sortedWith { a, b -> a.name.compareToCaseInsensitiveNaturalOrder(b.name) }
        .toList()
}

/**
 * Loader used to load a chapter from the downloaded chapters.
 */
internal class DownloadPageLoader(
    private val chapter: ReaderChapter,
    private val manga: Manga,
    private val source: Source,
    private val downloadManager: DownloadManager,
    private val downloadProvider: DownloadProvider,
) : PageLoader() {

    private val context: Application by injectLazy()

    private var archivePageLoader: ArchivePageLoader? = null
    private var zipFile: ZipFile? = null
    private var zipTmpFile: File? = null
    private val zipLock = Any()

    override var isLocal: Boolean = true

    override suspend fun getPages(): List<ReaderPage> {
        val dbChapter = chapter.chapter
        val chapterPath = downloadProvider.findChapterDir(
            dbChapter.name,
            dbChapter.scanlator,
            dbChapter.url,
            // SY -->
            manga.ogTitle,
            // SY <--
            source,
        )
        return if (chapterPath?.isFile == true) {
            getPagesFromArchive(chapterPath)
        } else {
            getPagesFromDirectory()
        }
    }

    override fun recycle() {
        super.recycle()
        archivePageLoader?.recycle()
        synchronized(zipLock) {
            runCatching { zipFile?.close() }
            zipFile = null
            zipTmpFile?.delete()
            zipTmpFile = null
        }
    }

    private suspend fun getPagesFromArchive(file: UniFile): List<ReaderPage> {
        // KMK -->
        // Artur: usa ZipFile (lê o Central Directory) para suportar CBZ STORED + Data Descriptor
        // e evitar o crash nativo (SIGSEGV em libarchive-jni.so) no Android 17
        val paginasZip = abrirZip(file)
        if (!paginasZip.isNullOrEmpty()) return paginasZip
        // KMK <--
        val loader = ArchivePageLoader(file.archiveReader(context)).also { archivePageLoader = it }
        return loader.getPages()
    }

    private fun abrirZip(file: UniFile): List<ReaderPage>? {
        runCatching {
            context.externalCacheDir
                ?.listFiles { f -> f.isDirectory && f.name.startsWith("reader_zip_") }
                ?.forEach { it.deleteRecursively() }
        }
        var tmpCriado: File? = null
        var zf: ZipFile? = null
        return try {
            val direto = file.filePath?.let(::File)?.takeIf { it.isFile && it.canRead() }
            val arquivoAlvo = if (direto != null) {
                direto
            } else {
                val entrada = context.contentResolver.openInputStream(file.uri) ?: return null
                val destino = File(
                    context.cacheDir,
                    "reader_cbz_${chapter.chapter.id ?: file.uri.hashCode()}_${System.nanoTime()}.cbz",
                )
                tmpCriado = destino
                entrada.use { input ->
                    destino.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                if (destino.length() == 0L) {
                    destino.delete()
                    return null
                }
                destino
            }
            zf = ZipFile(arquivoAlvo)
            val entries = listarEntradasImagemZip(zf) { entry, zip ->
                ImageUtil.isImage(entry.name) { zip.getInputStream(entry) }
            }
            if (entries.isEmpty()) {
                runCatching { zf.close() }
                tmpCriado?.delete()
                return null
            }
            synchronized(zipLock) {
                zipFile = zf
                zipTmpFile = tmpCriado
            }
            val aberto = zf
            entries.mapIndexed { index, entry ->
                ReaderPage(index).apply {
                    stream = { lerEntradaZip(aberto, entry) }
                    status = Page.State.Ready
                }
            }
        } catch (_: Throwable) {
            runCatching { zf?.close() }
            tmpCriado?.delete()
            null
        }
    }

    private fun lerEntradaZip(zf: ZipFile, entry: ZipEntry): ByteArrayInputStream {
        val bytes = synchronized(zipLock) {
            check(!isRecycled && zipFile === zf) { "Capítulo fechado" }
            zf.getInputStream(entry).use { it.readBytes() }
        }
        return ByteArrayInputStream(bytes)
    }

    private fun getPagesFromDirectory(): List<ReaderPage> {
        val pages = downloadManager.buildPageList(source, manga, chapter.chapter.toDomainChapter()!!)
        return pages.map { page ->
            ReaderPage(page.index, page.url, page.imageUrl) {
                context.contentResolver.openInputStream(page.uri ?: Uri.EMPTY)!!
            }.apply {
                status = Page.State.Ready
            }
        }
    }

    override suspend fun loadPage(page: ReaderPage) {
        archivePageLoader?.loadPage(page)
    }
}

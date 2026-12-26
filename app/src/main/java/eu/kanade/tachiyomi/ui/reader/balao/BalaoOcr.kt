package eu.kanade.tachiyomi.ui.reader.balao

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.util.Log
import android.util.LruCache
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import eu.kanade.tachiyomi.source.model.Page
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.decoder.ImageDecoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

// KMK -->
/** Converte uma Task do Google em suspend (sem depender de kotlinx-coroutines-play-services). */
internal suspend fun <T> Task<T>.aguardar(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}

/**
 * OCR no aparelho (ML Kit, alfabeto latino, empacotado) da página inteira, com cache pequeno por página
 * para o 2º toque ser instantâneo. Nada sai do aparelho.
 */
object BalaoOcr {

    /** [escala]: px do bitmap do OCR por px da imagem de origem; [offsetY]: px de origem em que o recorte começa. */
    class Resultado(val blocos: List<BalaoLogic.Bloco>, val escala: Float, val offsetY: Float = 0f)

    private data class Chave(val page: ReaderPage, val top: Int)

    private val cache = LruCache<Chave, Resultado>(8)
    private val emAndamento = HashMap<Chave, Deferred<Resultado?>>()

    /** Leituras em andamento sobrevivem a quem pediu (o resultado vai para o cache); Main sem "immediate". */
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private const val TAG = "Balao"
    private const val MAX_PIXELS = 10_000_000L

    /**
     * Reconhece só um recorte em volta de [yToque] (webtoon: a tira inteira seria reduzida e as letras sumiriam).
     * Se o decodificador de regiões falhar, cai na página inteira.
     */
    suspend fun reconhecer(page: ReaderPage, larguraOrigem: Int, alturaOrigem: Int, yToque: Float): Resultado? {
        val stream = page.stream ?: run {
            Log.d(TAG, "página sem stream")
            return null
        }
        val rec = BalaoLogic.recorte(larguraOrigem, alturaOrigem, yToque)
        val chave = Chave(page, rec.top)
        cache.get(chave)?.let { return it }
        // O mesmo recorte já sendo lido (pré-aquecimento): espera esse em vez de ler duas vezes.
        val trabalho = synchronized(emAndamento) {
            emAndamento.getOrPut(chave) {
                escopo.async {
                    try {
                        ler(page, stream, rec, larguraOrigem)
                    } finally {
                        synchronized(emAndamento) { emAndamento.remove(chave) }
                    }
                }
            }
        }
        return trabalho.await()
    }

    /**
     * Pré-aquecimento: lê em segundo plano os recortes que cobrem a página (no máx. [maxRecortes]) para o toque
     * longo achar tudo no cache. Espera a página carregar; cancelável entre um recorte e outro.
     */
    suspend fun preAquecer(page: ReaderPage, maxRecortes: Int = 3) {
        val tamanho = tamanhoDaPagina(page) ?: return
        for (y in BalaoLogic.recortesDaPagina(tamanho.first, tamanho.second, maxRecortes)) {
            currentCoroutineContext().ensureActive()
            try {
                reconhecer(page, tamanho.first, tamanho.second, y)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.d(TAG, "pré-aquecimento: ${e.message}")
                return
            }
        }
    }

    /**
     * Blocos de texto da página toda (recortes sobrepostos, sem repetir balão), com a caixa em px de origem.
     * Usado pelo "Traduzir página". Lista vazia = sem texto; null = página indisponível.
     */
    suspend fun blocosDaPagina(page: ReaderPage, maxRecortes: Int = 8): List<Pair<BalaoLogic.Caixa, String>>? {
        val tamanho = tamanhoDaPagina(page) ?: return null
        val itens = mutableListOf<Pair<BalaoLogic.Caixa, String>>()
        for (y in BalaoLogic.recortesDaPagina(tamanho.first, tamanho.second, maxRecortes)) {
            val r = reconhecer(page, tamanho.first, tamanho.second, y) ?: continue
            r.blocos.forEach { bloco ->
                val caixa = BalaoLogic.caixaNaOrigem(bloco, r.escala, r.offsetY) ?: return@forEach
                itens.add(caixa to BalaoLogic.textoDoBloco(bloco))
            }
        }
        return BalaoLogic.semRepetidos(itens)
    }

    /** Espera a página ficar pronta (até 30 s) e lê só o cabeçalho da imagem: (largura, altura) em px de origem. */
    private suspend fun tamanhoDaPagina(page: ReaderPage): Pair<Int, Int>? {
        withTimeoutOrNull(30_000) { page.statusFlow.first { it == Page.State.Ready } } ?: return null
        val stream = page.stream ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                stream().use { BitmapFactory.decodeStream(it, null, bounds) }
                (bounds.outWidth to bounds.outHeight).takeIf { it.first > 0 && it.second > 0 }
            }.getOrNull()
        }
    }

    private suspend fun ler(
        page: ReaderPage,
        stream: () -> java.io.InputStream,
        rec: BalaoLogic.Recorte,
        larguraOrigem: Int,
    ): Resultado? {
        val regiao = withContext(Dispatchers.IO) { decodificarRegiao(stream, rec) }
        val bmp: Bitmap
        val offset: Float
        if (regiao != null) {
            bmp = regiao
            offset = rec.top.toFloat()
        } else {
            Log.d(TAG, "recorte falhou; tentando a página inteira")
            bmp = withContext(Dispatchers.IO) { decodificar(stream) } ?: run {
                Log.d(TAG, "decodificação falhou")
                return null
            }
            offset = 0f
        }
        try {
            val escala = bmp.width.toFloat() / larguraOrigem
            val texto = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS).use { client ->
                client.process(InputImage.fromBitmap(bmp, 0)).aguardar()
            }
            val blocos = texto.textBlocks.mapNotNull { bloco ->
                val palavras = bloco.lines.flatMap { linha ->
                    val els = linha.elements
                    els.mapIndexedNotNull { i, el ->
                        val r = el.boundingBox ?: return@mapIndexedNotNull null
                        BalaoLogic.Palavra(
                            el.text,
                            r.left.toFloat(),
                            r.top.toFloat(),
                            r.right.toFloat(),
                            r.bottom.toFloat(),
                            fimDeLinha = i == els.lastIndex,
                        )
                    }
                }
                palavras.takeIf { it.isNotEmpty() }?.let { BalaoLogic.Bloco(it) }
            }
            Log.d(TAG, "OCR: ${blocos.size} blocos (bitmap ${bmp.width}x${bmp.height}, offsetY=$offset)")
            return Resultado(blocos, escala, offset).also { cache.put(Chave(page, rec.top), it) }
        } finally {
            bmp.recycle()
        }
    }

    @Suppress("DEPRECATION")
    private fun decodificarRegiao(stream: () -> java.io.InputStream, rec: BalaoLogic.Recorte): Bitmap? = runCatching {
        val dec = stream().use { BitmapRegionDecoder.newInstance(it, false) } ?: return@runCatching null
        try {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = rec.amostra
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val top = rec.top.coerceIn(0, (dec.height - 1).coerceAtLeast(0))
            val base = (top + rec.altura).coerceAtMost(dec.height)
            dec.decodeRegion(Rect(0, top, dec.width, base), opts)
        } finally {
            dec.recycle()
        }
    }.onFailure { Log.d(TAG, "região: ${it.message}") }.getOrNull()

    private fun decodificar(stream: () -> java.io.InputStream): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        stream().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth > 0) {
            var amostra = 1
            while ((bounds.outWidth.toLong() / amostra) * (bounds.outHeight / amostra) > MAX_PIXELS) amostra *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = amostra
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            stream().use { BitmapFactory.decodeStream(it, null, opts) }?.let { return it }
        }
        // Formatos que o Android não abre (ex.: JXL/AVIF antigos): decoder do app.
        return runCatching { ImageDecoder.newInstance(stream())?.decode() }.getOrNull()
    }
}
// KMK <--

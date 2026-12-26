package eu.kanade.tachiyomi.ui.reader.balao

import android.graphics.RectF
import android.util.Log
import android.util.LruCache
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference

// KMK -->
/**
 * "Traduzir página": OCR da página toda (mesmo cache do toque longo), tradução ML Kit no aparelho e o texto em
 * português desenhado por cima de cada bloco. Ligado, acompanha a troca de página até ser desligado.
 */
object BalaoPagina {

    sealed interface Aviso {
        data object Baixando : Aviso
        data object SemTexto : Aviso
        data object Erro : Aviso
    }

    private val _ativo = MutableStateFlow(false)
    val ativo: StateFlow<Boolean> = _ativo

    private val _trabalhando = MutableStateFlow(false)
    val trabalhando: StateFlow<Boolean> = _trabalhando

    private val cache = LruCache<ReaderPage, List<Pair<RectF, String>>>(12)
    private var job: Job? = null
    private var viewRef: WeakReference<ReaderPageImageView>? = null
    private const val TAG = "Balao"

    /**
     * Liga/desliga. Ligando, traduz [page] já. [view] acha a view da página quando o resultado fica pronto
     * (a página pode ter sido reciclada enquanto traduzia).
     */
    fun alternar(scope: CoroutineScope, page: ReaderPage?, view: (ReaderPage) -> ReaderPageImageView?, aviso: (Aviso) -> Unit) {
        if (_ativo.value) {
            desligar()
        } else {
            _ativo.value = true
            page?.let { mostrar(scope, it, view, aviso) }
        }
    }

    /** Página nova com o modo ligado: tira a tradução da anterior e traduz esta. */
    fun mostrar(scope: CoroutineScope, page: ReaderPage, view: (ReaderPage) -> ReaderPageImageView?, aviso: (Aviso) -> Unit) {
        if (!_ativo.value) return
        job?.cancel()
        limparView()
        cache.get(page)?.let {
            aplicar(view(page), it)
            return
        }
        job = scope.launch {
            _trabalhando.value = true
            try {
                val blocos = BalaoOcr.blocosDaPagina(page)
                if (blocos.isNullOrEmpty()) {
                    aviso(Aviso.SemTexto)
                    return@launch
                }
                val origem = BalaoTraducao.detectarOrigem(blocos.joinToString(" ") { it.second })
                if (BalaoTraducao.precisaBaixar(origem)) aviso(Aviso.Baixando)
                val traduzidos = BalaoTraducao.traduzir(blocos.map { it.second }, origem)
                val itens = blocos.zip(traduzidos) { (c, _), pt -> RectF(c.l, c.t, c.r, c.b) to pt }
                cache.put(page, itens)
                if (_ativo.value) aplicar(view(page), itens)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.d(TAG, "traduzir página: ${e.message}")
                aviso(Aviso.Erro)
            } finally {
                _trabalhando.value = false
            }
        }
    }

    fun desligar() {
        _ativo.value = false
        job?.cancel()
        job = null
        _trabalhando.value = false
        limparView()
    }

    private fun aplicar(v: ReaderPageImageView?, itens: List<Pair<RectF, String>>) {
        v ?: return
        v.setTraducoes(itens)
        viewRef = WeakReference(v)
    }

    private fun limparView() {
        viewRef?.get()?.setTraducoes(emptyList())
        viewRef = null
    }
}
// KMK <--

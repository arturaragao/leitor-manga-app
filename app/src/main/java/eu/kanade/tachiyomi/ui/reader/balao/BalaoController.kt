package eu.kanade.tachiyomi.ui.reader.balao

import android.graphics.RectF
import android.util.Log
import android.view.MotionEvent
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.viewer.ReaderPageImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import kotlin.math.hypot

// KMK -->
/**
 * Estado do painel "toque longo no texto do balão" (OCR → seleção → traduzir/dicionário).
 * Um painel por vez; o destaque é desenhado pela própria [ReaderPageImageView] (acompanha zoom/rolagem).
 */
object BalaoController {

    sealed interface Aviso {
        data object Nenhum : Aviso
        data object Baixando : Aviso
        data object Trabalhando : Aviso
        data object SemConexao : Aviso
        data object SemDefinicao : Aviso
        data object ErroTraducao : Aviso
    }

    data class DefinicaoPt(val classe: String, val original: List<String>, val traduzido: List<String>)

    data class Estado(
        val palavras: List<BalaoLogic.Palavra>,
        val tokens: List<BalaoLogic.Token>,
        /** Intervalo de tokens de cada bloco do recorte (a seleção pode atravessar blocos). */
        val faixas: List<IntRange>,
        val ancora: Int,
        val selecao: IntRange,
        val page: ReaderPage,
        val traducao: String? = null,
        val dicionario: List<DefinicaoPt>? = null,
        val avisoTraducao: Aviso = Aviso.Nenhum,
        val avisoDicionario: Aviso = Aviso.Nenhum,
    ) {
        val textoSelecionado: String get() = selecao.joinToString(" ") { tokens[it].texto }
        val umaPalavra: Boolean get() = selecao.first == selecao.last

        /** Tokens mostrados no painel: os blocos tocados pela seleção. */
        val visiveis: IntRange get() = BalaoLogic.faixaVisivel(faixas, selecao)
    }

    /** Gesto em curso: seleção por arrasto depois do toque longo, uma das alças, ou toque fora (só fecha). */
    private enum class Modo { Nenhum, Selecao, AlcaInicio, AlcaFim, Descartar }

    private val _estado = MutableStateFlow<Estado?>(null)
    val estado: StateFlow<Estado?> = _estado

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var jobAgenda: Job? = null
    private var jobTraducao: Job? = null
    private var jobDicionario: Job? = null
    private var viewRef: WeakReference<ReaderPageImageView>? = null
    private var modo = Modo.Nenhum
    private var ultimoX = 0f
    private var ultimoY = 0f
    private var precisaCancelar = false

    /** Topo (px de tela) do painel; toques abaixo dele vão para o painel, acima disso mexem na seleção. */
    @Volatile
    var painelTopo = Float.MAX_VALUE
    private var escalaOcr = 1f
    private var offsetOcr = 0f
    private const val TAG = "Balao"
    private const val TOLERANCIA_DP = 40f
    private const val DEBOUNCE_MS = 400L
    private const val ALCA_TOQUE_DP = 32f
    private const val ALCA_DEDO_DP = 24f

    /**
     * Tenta abrir o painel para o toque longo em ([rawX], [rawY]) sobre [view]. false = não há texto sob o
     * dedo (ou OCR indisponível): quem chamou deve mostrar o diálogo antigo de opções da página.
     */
    suspend fun abrir(view: ReaderPageImageView, page: ReaderPage, rawX: Float, rawY: Float): Boolean {
        val ponto = view.telaParaOrigem(rawX, rawY) ?: run {
            Log.d(TAG, "sem ponto na imagem (view não pronta)")
            return false
        }
        val (larguraOrigem, alturaOrigem) = view.tamanhoOrigem() ?: run {
            Log.d(TAG, "sem tamanho da imagem")
            return false
        }
        val ocr = runCatching { BalaoOcr.reconhecer(page, larguraOrigem, alturaOrigem, ponto.y) }
            .onFailure { Log.d(TAG, "OCR falhou: ${it.message}") }.getOrNull() ?: run {
            Log.d(TAG, "OCR nulo")
            return false
        }
        if (ocr.blocos.isEmpty()) {
            Log.d(TAG, "OCR sem blocos de texto")
            return false
        }
        // O mais próximo do dedo vence: dentro da palavra (16 dp) ou, na falta, a mais perto até ~40 dp.
        val tolTela = TOLERANCIA_DP * view.resources.displayMetrics.density
        val tolOcr = tolTela / view.escalaTela() * ocr.escala
        val achado = BalaoLogic.acharPalavra(
            ocr.blocos,
            BalaoLogic.paraOcr(ponto.x, 0f, ocr.escala),
            BalaoLogic.paraOcr(ponto.y, ocr.offsetY, ocr.escala),
            tolOcr,
        ) ?: run {
            Log.d(TAG, "nenhuma palavra perto do toque")
            return false
        }
        val plano = BalaoLogic.plano(ocr.blocos)
        val idx = BalaoLogic.tokenDaPalavra(plano.tokens, plano.baseBloco[achado.bloco] + achado.palavra).coerceAtLeast(0)
        fechar()
        viewRef = WeakReference(view)
        escalaOcr = ocr.escala
        offsetOcr = ocr.offsetY
        _estado.value = Estado(plano.palavras, plano.tokens, plano.faixas, idx, idx..idx, page)
        destacar()
        if (modo == Modo.Selecao) {
            // O dedo ainda está na tela: segue o arrasto (a tradução só roda ao soltar).
            arrastar(ultimoX, ultimoY)
        } else {
            agendar(0)
        }
        return true
    }

    fun tocarPalavra(i: Int) = atualizarSelecao { BalaoLogic.estender(it.ancora, i) }

    fun balaoInteiro() = atualizarSelecao { BalaoLogic.faixaDoToken(it.faixas, it.ancora) }

    private fun atualizarSelecao(novaAncora: ((Estado) -> Int)? = null, f: (Estado) -> IntRange) {
        cancelarJobs()
        _estado.update { e ->
            e?.copy(
                selecao = f(e),
                ancora = novaAncora?.invoke(e) ?: e.ancora,
                traducao = null,
                dicionario = null,
                avisoTraducao = Aviso.Nenhum,
                avisoDicionario = Aviso.Nenhum,
            )
        }
        destacar()
        if (modo == Modo.Nenhum) agendar(DEBOUNCE_MS)
    }

    // --- Seleção por arrasto (estilo Kindle) e alças ---

    /** Chamado no toque longo (antes do OCR): a partir daqui o leitor não rola e os MOVE/UP vêm para cá. */
    fun iniciarSelecao(rawX: Float, rawY: Float) {
        modo = Modo.Selecao
        ultimoX = rawX
        ultimoY = rawY
        precisaCancelar = true
    }

    /** Toque longo sem texto (diálogo antigo): devolve os gestos ao leitor. */
    fun cancelarSelecao() {
        if (modo == Modo.Selecao) modo = Modo.Nenhum
    }

    /** true uma única vez após começar a consumir o gesto: a activity manda CANCEL ao leitor para ele largar o toque. */
    fun consumirCancelamento(): Boolean = precisaCancelar.also { precisaCancelar = false }

    /** Chamado por `ReaderActivity.dispatchTouchEvent`; true = o evento é nosso e não vai ao leitor. */
    fun interceptar(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            modo = Modo.Nenhum
            if (_estado.value == null || ev.rawY >= painelTopo) return false
            modo = alcaSob(ev.rawX, ev.rawY) ?: Modo.Descartar
            if (modo == Modo.Descartar) fechar()
            return true
        }
        if (modo == Modo.Nenhum) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                ultimoX = ev.rawX
                ultimoY = ev.rawY
                arrastar(ev.rawX, ev.rawY)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val eraSelecao = modo != Modo.Descartar
                modo = Modo.Nenhum
                if (eraSelecao && _estado.value != null) agendar(DEBOUNCE_MS)
            }
        }
        return true
    }

    private fun alcaSob(x: Float, y: Float): Modo? {
        val view = viewRef?.get() ?: return null
        val (ini, fim) = view.alcasTela() ?: return null
        val raio = ALCA_TOQUE_DP * view.resources.displayMetrics.density
        val di = hypot(x - ini.x, y - ini.y)
        val df = hypot(x - fim.x, y - fim.y)
        return when {
            di <= raio && di <= df -> Modo.AlcaInicio
            df <= raio -> Modo.AlcaFim
            else -> null
        }
    }

    private fun arrastar(x: Float, y: Float) {
        val e = _estado.value ?: return
        val view = viewRef?.get() ?: return
        val yDedo = if (modo == Modo.Selecao) y else y - ALCA_DEDO_DP * view.resources.displayMetrics.density
        val ponto = view.telaParaOrigem(x, yDedo) ?: return
        val tolOcr = TOLERANCIA_DP * view.resources.displayMetrics.density / view.escalaTela() * escalaOcr
        val alvo = BalaoLogic.tokenMaisProximo(
            e.palavras,
            e.tokens,
            BalaoLogic.paraOcr(ponto.x, 0f, escalaOcr),
            BalaoLogic.paraOcr(ponto.y, offsetOcr, escalaOcr),
            tolOcr,
        ) ?: return
        val nova = when (modo) {
            Modo.Selecao -> BalaoLogic.estender(e.ancora, alvo)
            Modo.AlcaInicio -> BalaoLogic.ajustarAlca(e.selecao, true, alvo)
            Modo.AlcaFim -> BalaoLogic.ajustarAlca(e.selecao, false, alvo)
            else -> return
        }
        if (nova == e.selecao) return
        when (modo) {
            Modo.AlcaInicio -> atualizarSelecao({ it.selecao.last }) { nova }
            Modo.AlcaFim -> atualizarSelecao({ it.selecao.first }) { nova }
            else -> atualizarSelecao { nova }
        }
    }

    /** Estilo Kindle: depois de [espera] ms sem mudar a seleção, já traduz (o dicionário só roda quando o usuário abre a aba). */
    private fun agendar(espera: Long) {
        jobAgenda?.cancel()
        jobAgenda = scope.launch {
            if (espera > 0) delay(espera)
            traduzir()
        }
    }

    private fun cancelarJobs() {
        jobAgenda?.cancel()
        jobTraducao?.cancel()
        jobDicionario?.cancel()
    }

    fun fechar() {
        cancelarJobs()
        viewRef?.get()?.setDestaques(emptyList())
        viewRef = null
        painelTopo = Float.MAX_VALUE
        _estado.value = null
    }

    private fun destacar() {
        val e = _estado.value ?: return
        val rects = e.selecao.flatMap { e.tokens[it].palavras }.map { e.palavras[it] }.map {
            RectF(
                BalaoLogic.deOcr(it.l, 0f, escalaOcr),
                BalaoLogic.deOcr(it.t, offsetOcr, escalaOcr),
                BalaoLogic.deOcr(it.r, 0f, escalaOcr),
                BalaoLogic.deOcr(it.b, offsetOcr, escalaOcr),
            )
        }
        viewRef?.get()?.setDestaques(rects)
    }

    fun traduzir() {
        val e = _estado.value ?: return
        val texto = e.textoSelecionado
        jobTraducao?.cancel()
        jobTraducao = scope.launch {
            try {
                val origem = BalaoTraducao.detectarOrigem(texto)
                _estado.update { it?.copy(avisoTraducao = if (BalaoTraducao.precisaBaixar(origem)) Aviso.Baixando else Aviso.Trabalhando) }
                val pt = BalaoTraducao.traduzir(listOf(texto), origem).first()
                _estado.update { it?.copy(traducao = pt, avisoTraducao = Aviso.Nenhum) }
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (_: Exception) {
                _estado.update { it?.copy(avisoTraducao = Aviso.ErroTraducao) }
            }
        }
    }

    fun dicionario() {
        val e = _estado.value ?: return
        if (!e.umaPalavra) return
        val palavra = e.textoSelecionado
        jobDicionario?.cancel()
        jobDicionario = scope.launch {
            _estado.update { it?.copy(avisoDicionario = Aviso.Trabalhando) }
            val entradas = try {
                BalaoTraducao.definicoes(palavra)
            } catch (ex: kotlin.coroutines.cancellation.CancellationException) {
                throw ex
            } catch (_: Exception) {
                _estado.update { it?.copy(avisoDicionario = Aviso.SemConexao) }
                return@launch
            }
            if (entradas.isEmpty()) {
                _estado.update { it?.copy(avisoDicionario = Aviso.SemDefinicao) }
                return@launch
            }
            try {
                if (BalaoTraducao.precisaBaixar("en")) _estado.update { it?.copy(avisoDicionario = Aviso.Baixando) }
                val todas = entradas.flatMap { it.definicoes }
                val pt = BalaoTraducao.traduzir(todas, "en").iterator()
                val lista = entradas.map { en -> DefinicaoPt(en.classe, en.definicoes, en.definicoes.map { pt.next() }) }
                _estado.update { it?.copy(dicionario = lista, avisoDicionario = Aviso.Nenhum) }
            } catch (ex: kotlin.coroutines.cancellation.CancellationException) {
                throw ex
            } catch (_: Exception) {
                // Sem modelo/offline: mostra as definições originais mesmo assim.
                val lista = entradas.map { DefinicaoPt(it.classe, it.definicoes, it.definicoes) }
                _estado.update { it?.copy(dicionario = lista, avisoDicionario = Aviso.ErroTraducao) }
            }
        }
    }
}
// KMK <--

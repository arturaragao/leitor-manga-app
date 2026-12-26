package eu.kanade.tachiyomi.ui.webview

import android.app.Application
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.webview.LiberacaoSiteLogic.Resultado
import eu.kanade.tachiyomi.util.system.WebViewUtil
import eu.kanade.tachiyomi.util.system.setDefaultSettings
import eu.kanade.tachiyomi.util.system.setUserAgent
import eu.kanade.tachiyomi.util.system.toWebViewHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import logcat.LogPriority
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import kotlin.coroutines.resume

// KMK -->
/**
 * Artur: "liberação silenciosa". Quando a fonte leva 403/Cloudflare/Turnstile ao abrir um capítulo, carrega a página do
 * capítulo num WebView invisível do app (mesmo user-agent da fonte) e espera a verificação passar sozinha (Turnstile
 * gerenciado costuma passar). O cookie de liberação fica no mesmo cookie jar que a fonte usa, então a próxima
 * tentativa abre. No máximo uma vez por domínio a cada 10 min.
 */
object LiberacaoSite {

    private const val TEMPO_MAX_MS = 15_000L
    private const val PASSO_MS = 750L
    private const val INTERVALO_MS = 10L * 60 * 1000

    private val limite = LiberacaoSiteLogic.LimitePorDominio(INTERVALO_MS)

    /** Aberturas do WebView visível (verificação com toque), também uma por domínio a cada 10 min. */
    private val limiteVisivel = LiberacaoSiteLogic.LimitePorDominio(INTERVALO_MS)
    private val mutex = Mutex()

    /** Lê título, texto e se há widget de verificação na página (objeto JSON). */
    private const val JS_LER = "(function(){try{var b=document.body?document.body.innerText:'';" +
        "var w=!!document.querySelector('iframe[src*=\"challenges.cloudflare.com\"],.cf-turnstile,#challenge-form," +
        "#cf-challenge-running,#challenge-running,iframe[src*=\"hcaptcha.com\"],iframe[src*=\"recaptcha/api2/anchor\"]');" +
        "return {t:document.title||'',b:b.slice(0,3000),w:w};}catch(e){return null}})()"

    fun precisa(erro: Throwable?): Boolean = LiberacaoSiteLogic.precisaLiberar(erro)

    fun appNaFrente(): Boolean =
        runCatching { ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) }
            .getOrDefault(false)

    /** Pode abrir o WebView visível de verificação para [url] agora (marca a abertura). */
    fun podeAbrirVisivel(url: String): Boolean {
        val host = url.toHttpUrlOrNull()?.host ?: return false
        return limiteVisivel.tentar(host, SystemClock.elapsedRealtime())
    }

    /** A página atual de [view] é uma verificação? null se não deu para ler. Chamar na thread principal. */
    suspend fun lerDesafio(view: WebView): Boolean? = suspendCancellableCoroutine { cont ->
        try {
            view.evaluateJavascript(JS_LER) { json ->
                val r = runCatching {
                    val o = JSONObject(json)
                    LiberacaoSiteLogic.paginaDeDesafio(o.optString("t"), o.optString("b"), o.optBoolean("w"))
                }.getOrNull()
                if (cont.isActive) cont.resume(r)
            }
        } catch (e: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }

    fun cookie(url: String): String? = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()

    /**
     * Tenta liberar [url] (página do capítulo em [source]). LIBEROU ou SEM_DESAFIO: vale tentar o capítulo de novo;
     * DESAFIO: a verificação não passou sozinha. Dentro de 10 min do mesmo domínio devolve o resultado anterior.
     */
    suspend fun liberar(source: HttpSource, url: String): Resultado {
        val host = url.toHttpUrlOrNull()?.host ?: return Resultado.SEM_DESAFIO
        val context = Injekt.get<Application>()
        if (!WebViewUtil.supportsWebView(context)) return Resultado.DESAFIO
        return mutex.withLock {
            limite.recente(host, SystemClock.elapsedRealtime())?.let { return@withLock it }
            val resultado = try {
                withUIContext { executar(context, source, url) }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                logcat(LogPriority.ERROR, e) { "Liberação de $host falhou" }
                Resultado.DESAFIO
            }
            logcat(LogPriority.INFO) { "Liberação de $host: $resultado" }
            limite.registrar(host, SystemClock.elapsedRealtime(), resultado)
            resultado
        }
    }

    private suspend fun executar(context: Application, source: HttpSource, url: String): Resultado {
        val headers = runCatching { source.headers.toWebViewHeaders() }.getOrDefault(emptyMap())
        val userAgent = headers.entries.firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
            ?: Injekt.get<NetworkHelper>().defaultUserAgentProvider()
        var carregouEm = 0L
        var morto = false
        val webView = WebView(context)
        try {
            webView.setDefaultSettings()
            webView.setUserAgent(userAgent)
            webView.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    if (carregouEm == 0L) carregouEm = SystemClock.elapsedRealtime()
                }

                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    // sem tratar, o app cai junto
                    morto = true
                    return true
                }
            }
            webView.loadUrl(url, headers)
            val detector = LiberacaoSiteLogic.Detector()
            val inicio = SystemClock.elapsedRealtime()
            while (!morto && SystemClock.elapsedRealtime() - inicio < TEMPO_MAX_MS) {
                delay(PASSO_MS)
                if (morto) break
                val desafio = lerDesafio(webView) ?: continue
                val ms = if (carregouEm == 0L) 0L else SystemClock.elapsedRealtime() - carregouEm
                if (detector.avaliar(desafio, cookie(url), ms)) {
                    return if (detector.viuDesafio) Resultado.LIBEROU else Resultado.SEM_DESAFIO
                }
            }
            return Resultado.DESAFIO
        } finally {
            if (!morto) runCatching { webView.stopLoading() }
            runCatching { webView.destroy() }
            runCatching { CookieManager.getInstance().flush() }
        }
    }
}
// KMK <--

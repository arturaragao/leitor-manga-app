package eu.kanade.tachiyomi.ui.webview

import eu.kanade.tachiyomi.ui.browse.source.saude.SaudeFontesMotivo
import java.text.Normalizer

// KMK -->
/**
 * Artur: funções puras da "liberação silenciosa" (verificação anti-robô do site passada num WebView do app, para a
 * fonte voltar a abrir os capítulos com o cookie de liberação). Testáveis sem Android.
 */
object LiberacaoSiteLogic {

    enum class Resultado {
        /** Havia verificação na página e ela passou. */
        LIBEROU,

        /** A página abriu sem verificação nenhuma (nada a liberar). */
        SEM_DESAFIO,

        /** A verificação continuou na tela até o tempo acabar (ou o WebView não abriu). */
        DESAFIO,
    }

    private val httpRegex = Regex("""\bhttp\s*(?:error|erro)?\s*:?\s*(403|503)\b""", RegexOption.IGNORE_CASE)

    private val SINAIS_DESAFIO = listOf(
        "just a moment", "checking your browser", "verify you are human", "verify you are a human",
        "verifying you are human", "performing security verification", "attention required", "ddos-guard",
        "confirme que voce e humano", "verificando se voce e humano", "um passo para ler", "verificacao rapida antes",
    )

    private fun normalizar(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

    /** O erro do carregamento parece barreira do site (403/503, Cloudflare, Turnstile, captcha…). */
    fun precisaLiberar(erro: Throwable?): Boolean =
        SaudeFontesMotivo.antiRobo(erro) ||
            generateSequence(erro) { e -> e.cause?.takeIf { it !== e } }
                .take(6)
                .any { e -> e.message?.let { httpRegex.containsMatchIn(it) } == true }

    /**
     * A página no WebView é uma verificação: título ou texto com os avisos conhecidos (Cloudflare "Just a moment",
     * "Confirme que você é humano"…) ou o widget (Turnstile/hCaptcha/reCAPTCHA) na tela.
     */
    fun paginaDeDesafio(titulo: String?, texto: String?, widget: Boolean): Boolean {
        if (widget) return true
        val t = normalizar(titulo.orEmpty())
        val corpo = normalizar(texto.orEmpty().take(3000))
        return SINAIS_DESAFIO.any { t.contains(it) || corpo.contains(it) }
    }

    /**
     * Acompanha a página a cada leitura. Liberou quando: a verificação apareceu e sumiu; ou continua na tela mas o
     * cookie do site mudou depois que ela apareceu (o widget às vezes fica com "Sucesso"); ou a página ficou
     * [estavelMs] carregada sem verificação nenhuma.
     */
    class Detector(private val estavelMs: Long = 2_500L) {
        var viuDesafio = false
            private set
        private var cookieNoDesafio: String? = null

        fun avaliar(desafioAgora: Boolean, cookie: String?, msDesdeCarregou: Long): Boolean {
            if (desafioAgora) {
                if (!viuDesafio) {
                    viuDesafio = true
                    cookieNoDesafio = cookie
                    return false
                }
                return cookie != cookieNoDesafio
            }
            return viuDesafio || msDesdeCarregou >= estavelMs
        }
    }

    /** No máximo uma tentativa por domínio a cada [intervaloMs]; dentro do prazo vale o resultado da última. */
    class LimitePorDominio(private val intervaloMs: Long) {
        private val ultimas = HashMap<String, Pair<Long, Resultado>>()

        /** Resultado da tentativa recente neste domínio, ou null se pode tentar agora. */
        @Synchronized
        fun recente(dominio: String, agora: Long): Resultado? {
            val (quando, resultado) = ultimas[dominio.lowercase()] ?: return null
            return resultado.takeIf { agora - quando < intervaloMs }
        }

        @Synchronized
        fun registrar(dominio: String, agora: Long, resultado: Resultado) {
            ultimas[dominio.lowercase()] = agora to resultado
        }

        /** Marca a tentativa se pode tentar agora; false se já houve uma há pouco. */
        @Synchronized
        fun tentar(dominio: String, agora: Long, resultado: Resultado = Resultado.DESAFIO): Boolean {
            if (recente(dominio, agora) != null) return false
            registrar(dominio, agora, resultado)
            return true
        }
    }
}
// KMK <--

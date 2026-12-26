package eu.kanade.tachiyomi.ui.browse.source.saude

// KMK -->
/** Artur: traduz o erro cru da fonte num motivo claro e diz se o conserto é no site (login/Cloudflare) ou não tem conserto no app. */
object SaudeFontesMotivo {

    sealed interface Motivo {
        /** Erro 5xx: o servidor do site caiu. Não tem conserto no app. */
        data class ForaDoAr(val codigo: Int) : Motivo

        /** 403 ou Cloudflare: abrir o site no navegador do app costuma liberar. */
        data class Cloudflare(val codigo: Int?) : Motivo

        /** O site pede conta (ex.: Discord). */
        data class Login(val discord: Boolean) : Motivo

        /** 404/410: endereço mudou; a extensão pode precisar de atualização. */
        data class EnderecoMudou(val codigo: Int) : Motivo

        /** Artur: o site virou só para assinantes (pago). */
        data object Assinantes : Motivo

        /** Artur: a fonte demorou demais para responder (tempo esgotado). */
        data object Demorou : Motivo

        data object MuitosPedidos : Motivo
        data object SemConexao : Motivo
        data object Certificado : Motivo
        data class OutroHttp(val codigo: Int) : Motivo
        data class Outro(val texto: String) : Motivo
    }

    private val httpRegex = Regex("""http\s*(?:error|erro)?\s*:?\s*(\d{3})""", RegexOption.IGNORE_CASE)

    fun classificar(erro: String?): Motivo? {
        val texto = erro?.trim().orEmpty()
        if (texto.isEmpty()) return null
        val t = texto.lowercase()
        val codigo = httpRegex.find(texto)?.groupValues?.get(1)?.toIntOrNull()
        return when {
            t.contains("assinante") || t.contains("subscriber") || t.contains("subscription") -> Motivo.Assinantes
            t.contains("cloudflare") -> Motivo.Cloudflare(codigo)
            t.contains("discord") -> Motivo.Login(discord = true)
            t.contains("login") || t.contains("log in") || t.contains("sign in") || t.contains("entrar") ||
                t.contains("webview") || codigo == 401 -> Motivo.Login(discord = false)
            codigo != null && codigo in 500..599 -> Motivo.ForaDoAr(codigo)
            codigo == 403 -> Motivo.Cloudflare(codigo)
            codigo == 404 || codigo == 410 -> Motivo.EnderecoMudou(codigo)
            codigo == 429 -> Motivo.MuitosPedidos
            codigo != null -> Motivo.OutroHttp(codigo)
            t.contains("tempo esgotado") || t.contains("timeout") || t.contains("timed out") -> Motivo.Demorou
            t.contains("unable to resolve host") || t.contains("unknownhost") || t.contains("failed to connect") ||
                t.contains("connection refused") -> Motivo.SemConexao
            t.contains("ssl") || t.contains("certificate") || t.contains("certpath") -> Motivo.Certificado
            else -> Motivo.Outro(texto)
        }
    }

    /** Tocar na linha abre o site para o ajuste manual (login, Cloudflare). */
    fun abrirSiteAjuda(motivo: Motivo?): Boolean = motivo is Motivo.Cloudflare || motivo is Motivo.Login
}
// KMK <--

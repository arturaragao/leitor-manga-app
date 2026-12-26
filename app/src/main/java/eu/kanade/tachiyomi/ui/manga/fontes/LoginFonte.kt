package eu.kanade.tachiyomi.ui.manga.fontes

import eu.kanade.tachiyomi.source.online.HttpSource
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/**
 * Artur (26/12): endereços de "Entrar" e "Criar conta" de uma fonte que pede login, pela família da extensão
 * (classes da cadeia da fonte: Madara, MangaThemesia, HeanCms, Keyoapp…). Família desconhecida = página inicial e
 * sem "Criar conta". Abertos no WebView do app, para o login ficar nos cookies do app.
 */
object LoginFonte {

    data class Enderecos(val entrar: String, val criarConta: String?)

    /** [familias] = nomes simples das classes da cadeia da fonte, em minúsculas. */
    fun enderecos(baseUrl: String, familias: List<String>): Enderecos {
        val base = baseUrl.trimEnd('/')
        val wordpress = familias.any { it.contains("madara") || it.contains("mangathemesia") || it.contains("wpcomics") }
        val heanOuKeyo = familias.any { it.contains("heancms") || it.contains("keyoapp") }
        return when {
            wordpress -> Enderecos("$base/wp-login.php", "$base/wp-login.php?action=register")
            heanOuKeyo -> Enderecos("$base/login", "$base/register")
            else -> Enderecos(base, null)
        }
    }

    /**
     * Mesmo site (ignora subdomínio: www., m.…; "site.com.br" conta três partes). Usado no WebView para oferecer
     * "Voltar para o site" quando a página foi para anúncio/redirecionamento.
     */
    fun mesmoSite(hostA: String?, hostB: String?): Boolean {
        val a = dominio(hostA) ?: return true
        val b = dominio(hostB) ?: return true
        return a == b
    }

    private fun dominio(host: String?): String? {
        val partes = host?.trim()?.lowercase()?.trimEnd('.')?.split('.')?.filter { it.isNotEmpty() }
        if (partes.isNullOrEmpty()) return null
        val n = if (partes.size >= 3 && partes.last().length == 2 && partes[partes.size - 2] in SEGUNDO_NIVEL) 3 else 2
        return partes.takeLast(n).joinToString(".")
    }

    const val TOONLIVRE_ID = 2834885536325274328L

    private val SEGUNDO_NIVEL = setOf("com", "net", "org", "co", "gov", "edu")

    /** Endereços da fonte instalada [sourceId]; null se não é uma fonte de site. */
    fun daFonte(sourceId: Long): Enderecos? {
        val fonte = runCatching { Injekt.get<SourceManager>().get(sourceId) as? HttpSource }.getOrNull() ?: return null
        val base = runCatching { fonte.baseUrl }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        // Artur: ToonLivre (pt.mangalivre) entra pela página inicial (lá ficam Entrar/Cadastrar); logado, ela não
        // pede a verificação Turnstile para abrir os capítulos
        if (sourceId == TOONLIVRE_ID) return Enderecos(base.trimEnd('/'), null)
        val familias = generateSequence<Class<*>>(fonte.javaClass) { it.superclass }
            .takeWhile { it != HttpSource::class.java && it != Any::class.java }
            .map { it.simpleName.lowercase() }
            .toList()
        return enderecos(base, familias)
    }
}
// KMK <--

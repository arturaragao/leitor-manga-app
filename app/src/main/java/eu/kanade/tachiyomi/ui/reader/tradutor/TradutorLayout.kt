package eu.kanade.tachiyomi.ui.reader.tradutor

import kotlin.math.max

// KMK -->
/**
 * Porte fiel de `tools/tradutor/layout.py` (referência de quebra/tamanho do texto traduzido).
 * Maiúsculas, centralizado; quebra SÓ entre palavras (nunca hifeniza); se uma palavra não cabe, reduz a fonte.
 * `medir(texto, tamanhoPx)` é injetável (testes usam medidor falso; o app usa Paint com a Gochi Hand).
 */
object TradutorLayout {
    const val MARGEM = 0.06
    const val ALTURA_LINHA = 0.85
    const val ALTURA_CAIXA_ALTA = 0.56
    const val TAM_MIN_ALTURA = 0.6
    const val TAM_ABSOLUTO_MIN = 6

    data class Linha(val texto: String, val cx: Double, val cy: Double)

    data class Resultado(val tam: Int, val linhas: List<Linha>, val linhaH: Double, val excede: Boolean)

    private val reEspacos = Regex("""\s+""")
    private val reSinais = Regex("""([,;:!?…])(?=\p{L})""")
    private val rePonto = Regex("""(?<=\p{L})(\.)(?=\p{L})""")
    private val reReticencias = Regex("""(\.{2,})(?=\p{L})""")

    fun prepararTexto(pt: String?): String {
        var t = (pt ?: "").trim().replace(reEspacos, " ").uppercase()
        t = reSinais.replace(t, "$1 ")
        t = rePonto.replace(t, "$1 ")
        t = reReticencias.replace(t, "$1 ")
        return t
    }

    private fun guloso(palavras: List<String>, largura: Double, tam: Int, medir: (String, Int) -> Double): List<String> {
        val linhas = mutableListOf<String>()
        var atual = ""
        for (p in palavras) {
            val cand = if (atual.isEmpty()) p else "$atual $p"
            if (atual.isNotEmpty() && medir(cand, tam) > largura) {
                linhas.add(atual)
                atual = p
            } else {
                atual = cand
            }
        }
        if (atual.isNotEmpty()) linhas.add(atual)
        return linhas
    }

    /** Quebra entre palavras em linhas balanceadas. null se alguma palavra não cabe. */
    fun quebrar(palavras: List<String>, largura: Double, tam: Int, medir: (String, Int) -> Double): List<String>? {
        if (palavras.isEmpty()) return emptyList()
        val maior = palavras.maxOf { medir(it, tam) }
        if (maior > largura) return null
        val n = guloso(palavras, largura, tam, medir).size
        var lo = maior
        var hi = largura
        var melhor = guloso(palavras, hi, tam, medir)
        repeat(14) {
            if (hi - lo < 1) return@repeat
            val mid = (lo + hi) / 2
            val c = guloso(palavras, mid, tam, medir)
            if (c.size <= n) {
                melhor = c
                hi = mid
            } else {
                lo = mid
            }
        }
        return melhor
    }

    fun ajustar(texto: String?, caixaW: Double, caixaH: Double, fontePx: Double, medir: (String, Int) -> Double): Resultado {
        val t = prepararTexto(texto)
        val palavras = if (t.isNotEmpty()) t.split(" ") else emptyList()
        val mx = caixaW * MARGEM
        val my = caixaH * MARGEM
        val utilW = max(1.0, caixaW - 2 * mx)
        val utilH = max(1.0, caixaH - 2 * my)
        val fonte = max(TAM_ABSOLUTO_MIN, Math.rint(fontePx).toInt())
        val pisoAltura = max(TAM_ABSOLUTO_MIN, (fonte * TAM_MIN_ALTURA).toInt())
        var res: Triple<Int, List<String>, Double>? = null
        var tam = fonte
        while (tam >= TAM_ABSOLUTO_MIN) {
            val linhas = quebrar(palavras, utilW, tam, medir)
            if (linhas != null) {
                val lh = tam * ALTURA_LINHA
                res = Triple(tam, linhas, lh)
                if (linhas.size * lh <= utilH || tam <= pisoAltura) break
            }
            tam -= 1
        }
        if (res == null) { // palavra gigante: usa o piso, uma palavra por linha (nunca corta palavra)
            res = Triple(TAM_ABSOLUTO_MIN, palavras, TAM_ABSOLUTO_MIN * ALTURA_LINHA)
        }
        val (tamF, linhas, lh) = res
        val total = linhas.size * lh
        val topo = (caixaH - total) / 2
        val out = linhas.mapIndexed { i, l -> Linha(l, caixaW / 2, topo + (i + 0.5) * lh) }
        return Resultado(tamF, out, lh, total > utilH + 0.5)
    }
}
// KMK <--

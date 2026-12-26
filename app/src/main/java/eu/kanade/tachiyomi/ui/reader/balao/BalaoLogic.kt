package eu.kanade.tachiyomi.ui.reader.balao

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.net.URLEncoder
import kotlin.math.hypot

// KMK -->
/**
 * Lógica pura do "toque longo no texto do balão" (OCR → palavra sob o dedo → seleção → dicionário).
 * Sem Android: coordenadas em floats no espaço do bitmap do OCR. Testada em BalaoLogicTest.
 */
object BalaoLogic {

    /** Palavra do OCR com a caixa (esq, topo, dir, base) e se é a última da linha. */
    data class Palavra(
        val texto: String,
        val l: Float,
        val t: Float,
        val r: Float,
        val b: Float,
        val fimDeLinha: Boolean = false,
    )

    /** Balão/bloco do OCR, palavras em ordem de leitura. */
    data class Bloco(val palavras: List<Palavra>)

    /** Item tocável do painel: uma palavra, ou duas unidas por hífen de fim de linha. */
    data class Token(val texto: String, val palavras: List<Int>)

    data class Achado(val bloco: Int, val palavra: Int)

    /** Palavra mais próxima do ponto; só vale se a caixa (inflada) a no máximo [tolerancia] do ponto. */
    fun acharPalavra(blocos: List<Bloco>, x: Float, y: Float, tolerancia: Float): Achado? {
        var melhor: Achado? = null
        var melhorDist = Float.MAX_VALUE
        blocos.forEachIndexed { bi, bloco ->
            bloco.palavras.forEachIndexed { wi, p ->
                val dx = maxOf(p.l - x, 0f, x - p.r)
                val dy = maxOf(p.t - y, 0f, y - p.b)
                val d = hypot(dx, dy)
                if (d <= tolerancia && d < melhorDist) {
                    melhorDist = d
                    melhor = Achado(bi, wi)
                }
            }
        }
        return melhor
    }

    /** Faixa da página a reconhecer: [top] e [altura] em px de origem; [amostra] = inSampleSize (potência de 2). */
    data class Recorte(val top: Int, val altura: Int, val amostra: Int)

    /**
     * Recorte em volta do toque: largura total (amostrada para no máx. [larguraMax] px), altura ~[proporcao]x a
     * largura, centrada em [yToque] (arredondado a 1/4 da altura, para o cache servir toques próximos) e presa
     * aos limites. Página mais baixa que isso: página inteira.
     */
    fun recorte(largura: Int, altura: Int, yToque: Float, larguraMax: Int = 1600, proporcao: Float = 1.3f): Recorte {
        var amostra = 1
        while (largura / amostra > larguraMax) amostra *= 2
        val h = (largura * proporcao).toInt().coerceAtLeast(1)
        if (altura <= h) return Recorte(0, altura, amostra)
        val passo = (h / 4f).coerceAtLeast(1f)
        val centro = Math.round(yToque / passo) * passo
        val top = (centro - h / 2f).toInt().coerceIn(0, altura - h)
        return Recorte(top, h, amostra)
    }

    /**
     * Pontos y (px de origem) cujos [recorte]s, juntos, cobrem a página de cima para baixo, sem repetir recorte
     * (mesma quantização do toque, para o cache do pré-aquecimento servir ao toque longo). No máx. [max].
     */
    fun recortesDaPagina(largura: Int, altura: Int, max: Int, larguraMax: Int = 1600, proporcao: Float = 1.3f): List<Float> {
        if (largura <= 0 || altura <= 0 || max <= 0) return emptyList()
        val h = (largura * proporcao).toInt().coerceAtLeast(1)
        if (altura <= h) return listOf(0f)
        val passo = (h / 4f).coerceAtLeast(1f)
        val vistos = mutableSetOf<Int>()
        val ys = mutableListOf<Float>()
        var y = 0f
        // Anda de meio recorte em meio recorte: cada novo recorte sobrepõe o anterior (texto na emenda não se perde).
        while (ys.size < max) {
            val yy = y.coerceAtMost(altura.toFloat())
            val top = recorte(largura, altura, yy, larguraMax, proporcao).top
            if (vistos.add(top)) ys.add(yy)
            if (yy >= altura) break
            y += maxOf(passo, h / 2f)
        }
        return ys
    }

    /** Caixa em px de origem (esq, topo, dir, base). */
    data class Caixa(val l: Float, val t: Float, val r: Float, val b: Float) {
        val cx: Float get() = (l + r) / 2
        val cy: Float get() = (t + b) / 2
        fun contem(x: Float, y: Float) = x in l..r && y in t..b
    }

    /** Caixa de um bloco do OCR convertida para px de origem. */
    fun caixaNaOrigem(bloco: Bloco, escala: Float, offsetY: Float): Caixa? {
        if (bloco.palavras.isEmpty() || escala <= 0f) return null
        return Caixa(
            bloco.palavras.minOf { it.l } / escala,
            deOcr(bloco.palavras.minOf { it.t }, offsetY, escala),
            bloco.palavras.maxOf { it.r } / escala,
            deOcr(bloco.palavras.maxOf { it.b }, offsetY, escala),
        )
    }

    /** Texto corrido do bloco (palavras separadas por espaço). */
    fun textoDoBloco(bloco: Bloco): String = bloco.palavras.joinToString(" ") { it.texto }

    /**
     * Junta blocos de recortes sobrepostos: um bloco cujo centro cai dentro de outro já aceito é o mesmo balão
     * lido duas vezes; fica o de maior área (o recorte que pegou o balão inteiro).
     */
    fun <T> semRepetidos(itens: List<Pair<Caixa, T>>): List<Pair<Caixa, T>> {
        val aceitos = mutableListOf<Pair<Caixa, T>>()
        for (item in itens.sortedByDescending { (c, _) -> (c.r - c.l) * (c.b - c.t) }) {
            val c = item.first
            if (aceitos.none { (a, _) -> a.contem(c.cx, c.cy) || c.contem(a.cx, a.cy) }) aceitos.add(item)
        }
        return aceitos.sortedWith(compareBy({ it.first.t }, { it.first.l }))
    }

    /** Coordenada da origem -> bitmap do OCR (recorte começa em [offset] px de origem; [escala] = px OCR por px origem). */
    fun paraOcr(v: Float, offset: Float, escala: Float): Float = (v - offset) * escala

    /** Coordenada do bitmap do OCR -> origem. */
    fun deOcr(v: Float, offset: Float, escala: Float): Float = v / escala + offset

    /** Seleção contínua entre a âncora e o item tocado (qualquer ordem). */
    fun estender(ancora: Int, toque: Int): IntRange = minOf(ancora, toque)..maxOf(ancora, toque)

    /**
     * Todas as palavras/tokens do recorte do OCR em ordem de leitura (bloco após bloco), para a seleção poder
     * atravessar balões. [faixas] = intervalo de tokens de cada bloco (vazio se o bloco não tem palavras);
     * [baseBloco] = índice (na lista plana de palavras) da 1ª palavra de cada bloco.
     */
    data class Plano(
        val palavras: List<Palavra>,
        val tokens: List<Token>,
        val faixas: List<IntRange>,
        val baseBloco: List<Int>,
    )

    fun plano(blocos: List<Bloco>): Plano {
        val palavras = mutableListOf<Palavra>()
        val tokens = mutableListOf<Token>()
        val faixas = mutableListOf<IntRange>()
        val bases = mutableListOf<Int>()
        for (b in blocos) {
            val base = palavras.size
            val t0 = tokens.size
            bases += base
            palavras += b.palavras
            tokens(b.palavras).forEach { tokens += Token(it.texto, it.palavras.map { w -> w + base }) }
            faixas += (t0 until tokens.size)
        }
        return Plano(palavras, tokens, faixas, bases)
    }

    /** Faixa de tokens dos blocos tocados pela seleção (do início do 1º ao fim do último bloco). */
    fun faixaVisivel(faixas: List<IntRange>, selecao: IntRange): IntRange {
        val a = faixas.firstOrNull { selecao.first in it } ?: return selecao
        val b = faixas.firstOrNull { selecao.last in it } ?: return selecao
        return a.first..b.last
    }

    /** Faixa do bloco que contém o token (ou o próprio token, se nenhuma). */
    fun faixaDoToken(faixas: List<IntRange>, token: Int): IntRange = faixas.firstOrNull { token in it } ?: token..token

    /** Token cuja palavra está mais perto de (x, y), a no máx. [tolerancia]; null se nenhuma. */
    fun tokenMaisProximo(palavras: List<Palavra>, tokens: List<Token>, x: Float, y: Float, tolerancia: Float): Int? {
        val achado = acharPalavra(listOf(Bloco(palavras)), x, y, tolerancia) ?: return null
        return tokenDaPalavra(tokens, achado.palavra).takeIf { it >= 0 }
    }

    /** Arrastar uma alça: a ponta oposta fica fixa e a alça vai para [alvo] (pode cruzar a outra ponta). */
    fun ajustarAlca(selecao: IntRange, inicio: Boolean, alvo: Int): IntRange =
        estender(if (inicio) selecao.last else selecao.first, alvo)

    /**
     * Agrupa as palavras em tokens; "TRANS-" no fim da linha + "LATE" vira "TRANSLATE".
     * Só junta se o hífen vem depois de letra e a próxima palavra começa com letra.
     */
    fun tokens(palavras: List<Palavra>): List<Token> {
        val out = mutableListOf<Token>()
        var i = 0
        while (i < palavras.size) {
            val p = palavras[i]
            val prox = palavras.getOrNull(i + 1)
            val hifenFinal = p.fimDeLinha && p.texto.length >= 2 && p.texto.endsWith("-") &&
                p.texto[p.texto.length - 2].isLetter()
            if (hifenFinal && prox != null && prox.texto.firstOrNull()?.isLetter() == true) {
                out += Token(p.texto.dropLast(1) + prox.texto, listOf(i, i + 1))
                i += 2
            } else {
                out += Token(p.texto, listOf(i))
                i++
            }
        }
        return out
    }

    /** Índice do token que contém a palavra [palavra]. */
    fun tokenDaPalavra(tokens: List<Token>, palavra: Int): Int = tokens.indexOfFirst { palavra in it.palavras }

    /**
     * Mangá vem em MAIÚSCULAS: se não há nenhuma minúscula, passa para minúsculas com a 1ª letra de cada
     * frase maiúscula (e "I" sozinho). Texto já misto não é mexido.
     */
    fun normalizarCaixa(texto: String): String {
        val temLetra = texto.any { it.isLetter() }
        if (!temLetra || texto.any { it.isLowerCase() }) return texto
        val sb = StringBuilder()
        var inicioDeFrase = true
        for (c in texto.lowercase()) {
            if (c.isLetter() && inicioDeFrase) {
                sb.append(c.uppercaseChar())
                inicioDeFrase = false
            } else {
                sb.append(c)
                if (c == '.' || c == '!' || c == '?' || c == '…') {
                    inicioDeFrase = true
                } else if (c.isLetter()) {
                    inicioDeFrase = false
                }
            }
        }
        return Regex("\\bi\\b").replace(sb.toString(), "I")
    }

    /** Palavra para o dicionário: minúscula, sem pontuação nas pontas (mantém apóstrofo/hífen internos). */
    fun limparPalavra(texto: String): String =
        texto.trim { !it.isLetterOrDigit() }.lowercase().replace('’', '\'')

    fun urlWiktionary(palavra: String): String {
        val p = URLEncoder.encode(limparPalavra(palavra), "UTF-8").replace("+", "%20")
        return "https://en.wiktionary.org/api/rest_v1/page/definition/$p"
    }

    data class Entrada(val classe: String, val definicoes: List<String>)

    private val tag = Regex("<[^>]+>")
    private val liAbre = Regex("<li[^>]*>")
    private val liFim = Regex("</li>|<ol|<ul|<dl")
    private val espacos = Regex("\\s+")

    private fun limparHtml(html: String): String = tag.replace(html, "")
        .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
        .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
        .replace(espacos, " ").trim()

    /** Lê a resposta do Wiktionary (REST): seção "en", até 3 classes gramaticais com até 3 definições cada. */
    fun parseWiktionary(json: String): List<Entrada> {
        val raiz = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return emptyList()
        val en = raiz["en"] as? JsonArray ?: return emptyList()
        return en.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val classe = (o["partOfSpeech"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val defs = (o["definitions"] as? JsonArray).orEmpty().flatMap { d ->
                val html = ((d as? JsonObject)?.get("definition") as? JsonPrimitive)?.contentOrNull.orEmpty()
                // Sub-sentidos vêm em <li> (nem sempre fechados): cada <li> até o próximo bloco vira uma definição.
                val itens = html.split(liAbre).drop(1).map { limparHtml(it.substringBefore(liFim.find(it)?.value ?: "\u0000")) }
                    .filter { it.isNotBlank() }
                if (itens.isNotEmpty()) itens else listOf(limparHtml(html))
            }.filter { it.isNotBlank() }.take(3)
            if (defs.isEmpty()) null else Entrada(classe, defs)
        }.take(3)
    }
}
// KMK <--

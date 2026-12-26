package eu.kanade.tachiyomi.ui.manga.fontes

import eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic
import java.text.Normalizer

// KMK -->
/** Uma fonte onde a mesma obra foi achada. [capitulos] null = a lista de capítulos não respondeu. */
data class FonteAchada(
    val sourceId: Long,
    val nomeFonte: String,
    val lang: String,
    val url: String,
    val titulo: String,
    val thumbnailUrl: String?,
    val capitulos: Int?,
    val ultimaData: Long?,
    val atual: Boolean = false,
    /** Artur: número do último capítulo (sem contar extras) e quantos extras (side story, especial, sem número…). */
    val ultimo: Double? = null,
    val extras: Int = 0,
    val erro: String? = null,
    /** Artur: por que entrou (selo) e, para candidatos da busca larga, a pontuação 0..1. */
    val motivo: MotivoFonte? = null,
    val pontos: Double? = null,
)

/** Fonte que falhou durante a busca da obra (ex.: 403/Cloudflare/timeout) — não some da lista. */
data class FonteComErro(
    val sourceId: Long,
    val nomeFonte: String,
    val lang: String,
    val url: String?,
    val erro: String,
)

/** Resumo da lista de capítulos de uma fonte. */
data class ResumoCapitulos(val reais: Int, val ultimo: Double?, val extras: Int)

/** Funções puras de "Fontes desta obra": casamento de títulos e ranking (testáveis sem rede). */
object FontesDaObraLogic {

    const val MAX_TERMOS = 2
    const val TOLERANCIA_CARACTERES = 3
    private const val MIN_INGLES_CONTIDO = 4
    const val DIA_MS = 24L * 60 * 60 * 1000
    private val STOP_TITULO = setOf(
        "de", "da", "do", "dos", "das", "o", "a", "os", "as", "e", "em", "para", "por", "um", "uma",
        "the", "of", "in", "an", "to", "classe", "class", "rank", "nivel", "level",
    )

    fun normalizar(raw: String?): String = DiscoverLogic.normalizeTitle(raw)

    fun chaves(nomes: Collection<String?>): Set<String> = nomes.map { normalizar(it) }.filter { it.isNotEmpty() }.toSet()

    fun palavrasSignificativas(raw: String?): List<String> =
        Normalizer.normalize(raw.orEmpty(), Normalizer.Form.NFD)
            .filter { it.category != CharCategory.NON_SPACING_MARK }
            .lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() && it !in STOP_TITULO }

    fun prefixoCurto(titulo: String): String? {
        val p = palavrasSignificativas(titulo)
        return if (p.size >= 3) p.take(2).joinToString(" ") else null
    }

    /**
     * 0 = título igual (normalizado) a um dos nomes; 1 = contém o nome inglês inteiro com no máximo
     * [TOLERANCIA_CARACTERES] caracteres a mais; 2 = variação traduzida equivalente (PT ↔ EN); null = não é a obra.
     */
    fun casamento(
        titulo: String?,
        chaves: Set<String>,
        ingles: String?,
        chavesPalavras: List<Set<String>> = emptyList(),
    ): Int? {
        val t = normalizar(titulo)
        if (t.isEmpty()) return null
        if (t in chaves) return 0
        val en = normalizar(ingles)
        if (en.length >= MIN_INGLES_CONTIDO && t.contains(en) && t.length - en.length <= TOLERANCIA_CARACTERES) return 1
        if (chavesPalavras.isNotEmpty()) {
            val pCand = palavrasSignificativas(titulo).toSet()
            if (pCand.size >= 2) {
                val alvoTemNovel = chavesPalavras.any { "novel" in it }
                if (("novel" in pCand) == alvoTemNovel) {
                    val numCand = pCand.filter { w -> w.all { it.isDigit() } }.toSet()
                    for (pAlvo in chavesPalavras) {
                        if (pAlvo.size < 2) continue
                        val inter = pCand.count { it in pAlvo }
                        if (inter < 2) continue
                        val numAlvo = pAlvo.filter { w -> w.all { it.isDigit() } }.toSet()
                        if (numCand != numAlvo) continue
                        val jaccard = inter.toDouble() / (pCand.size + pAlvo.size - inter)
                        val menor = minOf(pCand.size, pAlvo.size)
                        val maior = maxOf(pCand.size, pAlvo.size)
                        if (jaccard >= 0.65 || (menor >= 2 && maior <= menor + 2 && inter == menor)) return 2
                    }
                }
            }
        }
        return null
    }

    /** Melhor resultado de uma busca (igual vence "contém", que vence variação traduzida; empate = o primeiro da fonte). */
    fun <T> melhor(
        resultados: List<T>,
        titulo: (T) -> String?,
        chaves: Set<String>,
        ingles: String?,
        chavesPalavras: List<Set<String>> = emptyList(),
    ): T? =
        resultados
            .mapNotNull { r -> casamento(titulo(r), chaves, ingles, chavesPalavras)?.let { r to it } }
            .minByOrNull { it.second }
            ?.first

    /** Nome inglês provável quando não vem explícito: o 1º nome só com letras latinas sem acento e diferente do título da fonte. */
    fun adivinharIngles(nomes: List<String>, tituloFonte: String?): String? {
        val fonte = normalizar(tituloFonte)
        val latinos = nomes.filter { n -> normalizar(n).isNotEmpty() && n.all { it.code < 128 } }
        return latinos.firstOrNull { normalizar(it) != fonte } ?: latinos.firstOrNull()
    }

    /** Termos de busca: inglês e título da fonte (no máximo [MAX_TERMOS], sem repetir). */
    fun termosBusca(ingles: String?, tituloFonte: String?, nomes: List<String>): List<String> =
        (listOfNotNull(ingles, tituloFonte) + nomes)
            .map { it.trim() }
            .filter { normalizar(it).isNotEmpty() }
            .distinctBy { normalizar(it) }
            .take(MAX_TERMOS)

    /** Termos priorizados pelo idioma da fonte: fontes PT-BR intercalam títulos PT e prefixo curto antes do inglês. */
    fun termosBuscaPorIdioma(
        lang: String,
        ingles: String?,
        tituloFonte: String?,
        nomes: List<String>,
        titulosPt: List<String> = emptyList(),
    ): List<String> {
        if (!lang.lowercase().startsWith("pt")) return termosBusca(ingles, tituloFonte, nomes)
        val intercalados = buildList {
            for (t in titulosPt) {
                if (t.isBlank()) continue
                add(t)
                prefixoCurto(t)?.let(::add)
            }
        }
        return (intercalados + listOfNotNull(tituloFonte, ingles) + nomes)
            .map { it.trim() }
            .filter { normalizar(it).isNotEmpty() }
            .distinctBy { normalizar(it) }
            .take(5)
    }

    fun prioridadeIdioma(lang: String): Int = when (lang.lowercase()) {
        "pt-br", "pt" -> 0
        "all" -> 1
        "en" -> 2
        else -> 3
    }

    /** Data do capítulo mais recente (datas 0 ou negativas = desconhecidas). */
    fun ultimaData(datas: List<Long>): Long? = datas.filter { it > 0 }.maxOrNull()

    fun diasDesde(data: Long, agora: Long): Int = ((agora - data) / DIA_MS).coerceAtLeast(0).toInt()

    private fun grupo(capitulos: Int?): Int = when {
        capitulos == null -> 1
        capitulos > 0 -> 0
        else -> 2
    }

    /**
     * Com capítulos primeiro (0 capítulos no fim), maior último capítulo (sem as frações), atualização mais recente
     * (por dia), mais extras, mais capítulos, PT-BR no empate.
     */
    val ordem: Comparator<FonteAchada> = compareBy(
        { grupo(it.capitulos) },
        { -kotlin.math.floor(it.ultimo ?: (it.capitulos ?: 0).toDouble()) },
        { -((it.ultimaData ?: 0L) / DIA_MS) },
        { -it.extras },
        { -(it.capitulos ?: 0) },
        { prioridadeIdioma(it.lang) },
        { it.nomeFonte.lowercase() },
        { it.sourceId },
    )

    fun ranquear(fontes: List<FonteAchada>): List<FonteAchada> = fontes.sortedWith(ordem)

    fun ordenarErros(fontes: List<FonteComErro>): List<FonteComErro> =
        fontes.sortedWith(compareBy({ prioridadeIdioma(it.lang) }, { it.nomeFonte.lowercase() }, { it.sourceId }))

    /**
     * Conta capítulos pelo número: "Chapter 164" de 4 grupos (ou "164 parte 1/2") vale 1. Sem número reconhecido
     * (< 0), conta pelo nome sem repetir.
     */
    fun capitulosReais(capitulos: List<Pair<Double, String>>): Int {
        // Artur: 91.0999… e 91.1 são o mesmo capítulo (arredonda em 2 casas antes de contar)
        val comNumero = capitulos.filter { it.first >= 0 }.map { FontesPtLogic.arredondar(it.first) }.toSet().size
        val semNumero = capitulos.filter { it.first < 0 }.map { it.second.trim().lowercase() }.toSet().size
        return comNumero + semNumero
    }

    private val PALAVRAS_EXTRA = setOf(
        "side", "sidestory", "extra", "extras", "special", "specials", "especial", "especiais", "bonus", "omake",
        "gaiden", "epilogue", "epilogo", "prologue", "prologo", "afterstory", "spinoff", "hiatus", "notice", "aviso",
        "announcement", "anuncio", "oneshot",
    )

    private fun palavras(texto: String): List<String> =
        Normalizer.normalize(texto, Normalizer.Form.NFD)
            .filter { it.category != CharCategory.NON_SPACING_MARK }
            .lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.isNotEmpty() }

    /**
     * Extra = sem número reconhecido, ou com palavra de extra (side story, especial, bônus, epílogo, aviso…) antes do
     * primeiro número do nome (ou em qualquer lugar se o número é fracionado, ex.: "120.5 (Extra)").
     */
    fun ehExtra(numero: Double, nome: String): Boolean {
        if (numero < 0) return true
        val antes = nome.takeWhile { !it.isDigit() }
        if (palavras(antes).any { it in PALAVRAS_EXTRA }) return true
        return numero % 1.0 != 0.0 && palavras(nome).any { it in PALAVRAS_EXTRA }
    }

    /**
     * Último capítulo = maior número entre os que não são extras; extras contados pelo nome sem repetir (o mesmo
     * extra de vários grupos vale 1).
     */
    fun resumir(capitulos: List<Pair<Double, String>>): ResumoCapitulos {
        val (extras, normais) = capitulos.partition { ehExtra(it.first, it.second) }
        return ResumoCapitulos(
            reais = capitulosReais(capitulos),
            ultimo = normais.maxOfOrNull { it.first }?.let(FontesPtLogic::arredondar),
            extras = extras.map { normalizar(it.second).ifEmpty { it.second.trim().lowercase() } }.toSet().size,
        )
    }
}
// KMK <--

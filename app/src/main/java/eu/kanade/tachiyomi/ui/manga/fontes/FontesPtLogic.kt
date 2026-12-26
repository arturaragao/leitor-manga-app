package eu.kanade.tachiyomi.ui.manga.fontes

import java.text.Normalizer

// KMK -->
/** Artur: por que uma fonte entrou em "Fontes desta obra" (selo na linha). */
enum class MotivoFonte { NOME, APELIDO, CAPA, VINCULADA }

/** Quão certo é que um candidato achado pela busca larga é a mesma obra. */
enum class Confianca { ALTA, MEDIA, BAIXA }

/**
 * Sinais de um candidato da busca larga (nenhum depende do nome): [distCapa] = distância de Hamming do dHash da
 * capa (0 = igual, 64 = oposta), [sinopse] = 0..1, capítulos do candidato e da obra, e se o título lembra a obra.
 */
data class SinaisCandidato(
    val distCapa: Int? = null,
    val sinopse: Double? = null,
    val capitulosCand: Int? = null,
    val capitulosRef: Int? = null,
    val tituloParecido: Boolean = false,
)

/**
 * Artur: lógica pura da busca larga nas fontes PT-BR (nome de scan não é tradução: "SSS-Class Revival Hunter" vira
 * "Caçador Suicida Rank-SSS"). Termos curtos, conferência por capa/sinopse/capítulos, apelidos aprendidos e o
 * "melhor" sem fonte isolada parada.
 */
object FontesPtLogic {

    const val MAX_TERMOS_PT = 6
    const val MAX_CANDIDATOS_PT = 8
    const val MAX_APELIDOS = 15
    const val MAX_VINCULOS = 30
    const val MAX_REJEITADOS = 60

    private fun semAcento(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).filter { it.category != CharCategory.NON_SPACING_MARK }

    fun ehPt(lang: String): Boolean = lang.lowercase().startsWith("pt")

    // ---------- termos de busca ----------

    private val RANK = Regex("(?<![\\p{L}\\p{N}])([SABCDEF]{2,3}|[SABCDEF]-?Rank|Rank-?[SABCDEF]{1,3})(?![\\p{L}\\p{N}])")

    /** Palavras de título genéricas demais para buscar sozinhas. */
    private val GENERICAS = setOf(
        "classe", "class", "rank", "nivel", "level", "volta", "retorno", "return", "returns", "sistema", "system",
        "mundo", "world", "vida", "life", "novel", "manga", "manhwa", "webtoon", "historia", "story",
    )

    /** "SSS", "S-Rank", "Rank-SSS" de qualquer um dos títulos (letras de rank em maiúsculas). */
    fun termoRank(titulos: List<String>): String? =
        titulos.firstNotNullOfOrNull { t -> RANK.find(t)?.groupValues?.get(1) }
            ?.let { r -> Regex("[SABCDEF]{2,3}").find(r)?.value ?: r }

    /** Palavra mais longa e distintiva dos títulos em português (com acento, como no título): ex. "Caçador". */
    fun palavraDistintiva(titulosPt: List<String>): String? =
        titulosPt.asSequence()
            .flatMap { it.split(Regex("[^\\p{L}\\p{N}]+")).asSequence() }
            .filter { w -> w.length >= 5 && w.any { it.isLetter() } }
            .filter { w ->
                val n = semAcento(w).lowercase()
                n !in GENERICAS && FontesDaObraLogic.palavrasSignificativas(w).isNotEmpty()
            }
            .maxByOrNull { it.length }

    /** Palavras com maiúscula comuns (início de frase, pronomes) que não são nomes próprios. */
    private val STOP_CAP = setOf(
        "the", "and", "but", "when", "after", "before", "his", "her", "hers", "him", "she", "they", "their", "this",
        "that", "with", "for", "from", "one", "its", "however", "now", "what", "who", "will", "can", "there", "then",
        "while", "during", "only", "every", "all", "yet", "once", "even", "after", "because", "although", "into",
        "ele", "ela", "eles", "elas", "mas", "quando", "depois", "antes", "seu", "sua", "seus", "suas", "com", "para",
        "isso", "este", "esta", "esse", "essa", "agora", "porem", "entao", "que", "por", "mais", "sem", "como", "onde",
        "apos", "durante", "apenas", "todos", "todas", "cada", "uma", "uns", "umas", "nao", "sim", "tudo", "nada",
        "mesmo", "assim", "ainda", "pois", "porque", "embora", "entre", "sobre", "ate", "dos", "das", "nos", "nas",
        "chapter", "chapters", "capitulo", "capitulos", "manga", "manhwa", "manhua", "webtoon", "novel", "season",
        "temporada", "source", "fonte", "official", "oficial", "translation", "traducao", "scan", "scans", "status",
        "ongoing", "completed", "author", "autor", "artist", "artista", "genres", "generos", "synopsis", "sinopse",
        "alternative", "names", "nomes", "titles", "titulos", "description", "descricao",
    )

    /** Tokens que parecem nomes próprios (maiúscula, 3+ letras, fora da lista comum) ou siglas como "SSS". */
    fun nomesProprios(texto: String?): Set<String> {
        if (texto.isNullOrBlank()) return emptySet()
        return Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}'’-]*").findAll(texto)
            .map { it.value.trim('-', '\'', '’') }
            .filter { w -> w.length >= 3 && w.first().isUpperCase() }
            .map { semAcento(it).lowercase() }
            .filter { it !in STOP_CAP }
            .toSet()
    }

    /**
     * Nome provável do protagonista na sinopse: a sequência de 1–3 palavras com maiúscula (fora da lista comum) que
     * mais se repete (2+ vezes); sem repetição, a 1ª de 2+ palavras ("Kim Gong-ja").
     */
    fun nomeProtagonista(sinopse: String?): String? {
        if (sinopse.isNullOrBlank()) return null
        val sequencias = mutableListOf<String>()
        for (frase in sinopse.split(Regex("[.!?;:\\n()\"“”«»\\[\\]]+"))) {
            val atual = mutableListOf<String>()
            fun fechar() {
                if (atual.isNotEmpty()) sequencias += atual.take(3).joinToString(" ")
                atual.clear()
            }
            for (w in frase.split(Regex("[\\s,]+"))) {
                val limpa = w.trim('-', '\'', '’')
                val nome = limpa.length >= 2 && limpa.first().isUpperCase() &&
                    limpa.any { it.isLowerCase() } && semAcento(limpa).lowercase() !in STOP_CAP
                if (nome) atual += limpa else fechar()
            }
            fechar()
        }
        if (sequencias.isEmpty()) return null
        val contagem = sequencias.groupingBy { it }.eachCount()
        val repetida = contagem.filter { it.value >= 2 }.maxByOrNull { it.value * 10 + it.key.split(' ').size }?.key
        return repetida ?: sequencias.firstOrNull { it.contains(' ') }
    }

    /** Termos curtos e distintivos (sigla de rank, palavra distintiva PT, protagonista), no máximo 3. */
    fun termosCurtos(titulos: List<String>, titulosPt: List<String>, sinopse: String?): List<String> =
        listOfNotNull(termoRank(titulos), palavraDistintiva(titulosPt), nomeProtagonista(sinopse))
            .distinctBy { semAcento(it).lowercase() }
            .take(3)

    /**
     * Termos para uma fonte PT-BR: apelidos aprendidos (até 2) → 1º termo da lista normal (título PT) → nomes PT
     * prováveis do dicionário de scans ([candidatos], até 2) → inglês → título da fonte → termos curtos → o resto;
     * sem repetir; no máximo [MAX_TERMOS_PT].
     */
    fun termosPt(
        base: List<String>,
        apelidos: List<String>,
        ingles: String?,
        tituloFonte: String?,
        curtos: List<String>,
        candidatos: List<String> = emptyList(),
    ): List<String> =
        (apelidos.take(2) + base.take(1) + candidatos.take(2) + listOfNotNull(ingles, tituloFonte) + curtos + base.drop(1))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { FontesDaObraLogic.normalizar(it).ifEmpty { it.lowercase() } }
            .take(MAX_TERMOS_PT)

    // ---------- nomes PT prováveis (como as scans BR costumam traduzir) ----------

    /** Palavras comuns de título em inglês → forma que as scans BR costumam usar. */
    private val DICIONARIO = mapOf(
        "hunter" to "Caçador", "hunters" to "Caçadores", "suicide" to "Suicida", "regression" to "Regressão",
        "regressor" to "Regressor", "regressed" to "Regressor", "return" to "Retorno", "returns" to "Retorna",
        "returned" to "Retornou", "returner" to "Retornado", "player" to "Jogador", "players" to "Jogadores",
        "academy" to "Academia", "villainess" to "Vilã", "villain" to "Vilão", "duke" to "Duque", "duchess" to "Duquesa",
        "reincarnated" to "Reencarnado", "reincarnation" to "Reencarnação", "martial" to "Marcial", "sword" to "Espada",
        "swordsman" to "Espadachim", "tower" to "Torre", "level" to "Nível", "solo" to "Solo",
        "necromancer" to "Necromante", "overpowered" to "OP", "op" to "OP", "genius" to "Gênio", "mage" to "Mago",
        "magician" to "Mago", "archmage" to "Arquimago", "knight" to "Cavaleiro", "hero" to "Herói", "heroes" to "Heróis",
        "king" to "Rei", "queen" to "Rainha", "emperor" to "Imperador", "empress" to "Imperatriz", "prince" to "Príncipe",
        "princess" to "Princesa", "demon" to "Demônio", "demonic" to "Demoníaco", "god" to "Deus", "gods" to "Deuses",
        "dragon" to "Dragão", "devil" to "Diabo", "lord" to "Lorde", "master" to "Mestre", "legend" to "Lenda",
        "legendary" to "Lendário", "dungeon" to "Masmorra", "system" to "Sistema", "warrior" to "Guerreiro",
        "assassin" to "Assassino", "killer" to "Assassino", "reader" to "Leitor", "omniscient" to "Onisciente",
        "daughter" to "Filha", "son" to "Filho", "lady" to "Dama", "young" to "Jovem", "death" to "Morte",
        "revenge" to "Vingança", "magic" to "Magia", "mercenary" to "Mercenário", "monster" to "Monstro",
        "doctor" to "Médico", "max" to "Máximo", "strongest" to "Mais Forte", "talent" to "Talento",
        "infinite" to "Infinito", "heavenly" to "Celestial", "sect" to "Seita", "clan" to "Clã", "healer" to "Curandeiro",
        "summoner" to "Invocador", "tamer" to "Domador", "chronicles" to "Crônicas", "chronicle" to "Crônica",
        "peak" to "Pico", "world" to "Mundo", "life" to "Vida", "game" to "Jogo", "star" to "Estrela",
        "shadow" to "Sombra", "blade" to "Lâmina", "spear" to "Lança", "archer" to "Arqueiro", "saint" to "Santo",
        "beast" to "Fera", "slayer" to "Matador", "dead" to "Morto", "eternal" to "Eterno", "immortal" to "Imortal",
        "tyrant" to "Tirano", "count" to "Conde", "noble" to "Nobre", "hidden" to "Oculto", "superhuman" to "Super-Humano",
    )

    /** Palavras de "classe/rank" (inclui o coreano "geup") que só valem junto das letras de rank. */
    private val PALAVRAS_RANK = setOf("class", "rank", "ranked", "grade", "tier", "geup")
    private val LETRAS_RANK = Regex("[SABCDEF]{1,3}")
    private val SIGLA_RANK = Regex("[SABCDEF]{2,3}")

    /** Palavras de ligação do inglês que somem na tradução ("of" vira "de"). */
    private val LIGACAO_EN = setOf(
        "the", "a", "an", "to", "is", "has", "have", "was", "s", "i", "my", "me", "and", "at", "on", "as", "in",
        "with", "who", "that", "becomes", "became",
    )

    private class Traducao(val frase: String?, val palavras: List<String>, val completude: Double, val rank: String?)

    /** Traduz um nome latino pelo dicionário: frase (núcleo primeiro: "Suicide Hunter" → "Caçador Suicida"), palavras e rank. */
    private fun traduzir(nome: String): Traducao? {
        if (nome.any { it.code > 0x24F } || pareceNomePt(nome)) return null
        val tokens = nome.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        var rank: String? = null
        val fora = BooleanArray(tokens.size)
        tokens.forEachIndexed { i, t ->
            if (SIGLA_RANK.matches(t)) {
                rank = rank ?: t
                fora[i] = true
            } else if (t.lowercase() in PALAVRAS_RANK) {
                val vizinho = listOf(i - 1, i + 1).firstOrNull { j -> tokens.getOrNull(j)?.let { v -> LETRAS_RANK.matches(v) } == true }
                if (vizinho != null) {
                    rank = rank ?: tokens[vizinho]
                    fora[i] = true
                    fora[vizinho] = true
                }
            }
        }
        val resto = tokens.filterIndexed { i, _ -> !fora[i] }
        val temDe = resto.any { it.equals("of", ignoreCase = true) }
        val conteudo = resto.filter { it.lowercase() !in LIGACAO_EN && !it.equals("of", ignoreCase = true) }
        if (conteudo.isEmpty()) return Traducao(null, emptyList(), 0.0, rank)
        val traduzidas = conteudo.map { DICIONARIO[it.lowercase()] }
        val completude = traduzidas.count { it != null }.toDouble() / conteudo.size
        val pt = conteudo.mapIndexed { i, t -> traduzidas[i] ?: t }
        val frase = when {
            completude == 0.0 || conteudo.size > 3 -> null
            // "Tower of God" → "Torre de Deus" (mantém a ordem)
            temDe -> resto.filter { it.lowercase() !in LIGACAO_EN }
                .joinToString(" ") { t -> if (t.equals("of", ignoreCase = true)) "de" else DICIONARIO[t.lowercase()] ?: t }
            // núcleo (última palavra) primeiro: "Omniscient Reader" → "Leitor Onisciente"
            else -> (listOf(pt.last()) + pt.dropLast(1)).joinToString(" ")
        }
        // palavras distintivas traduzidas: as que não são o núcleo vêm antes (o núcleo — Hunter, Hero — é comum)
        val palavras = (traduzidas.dropLast(1).filterNotNull() + listOfNotNull(traduzidas.last()))
            .filter { w -> w.length >= 5 && semAcento(w).lowercase() !in GENERICAS }
        return Traducao(frase, palavras, completude, rank)
    }

    /**
     * Nomes PT prováveis a partir de TODOS os nomes da obra (sinônimos ingleses, associados...): frases traduzidas
     * pelo dicionário de scans (nomes mais bem traduzidos primeiro), depois palavras distintivas ("Suicida") e o rank
     * ("Rank-SSS", "Classe SSS"). São só termos de busca: o resultado ainda é conferido (nome/capa) antes de aceitar.
     */
    fun candidatosPt(nomes: List<String>): List<String> {
        val traducoes = nomes.distinctBy { FontesDaObraLogic.normalizar(it) }
            .mapNotNull(::traduzir)
            .sortedByDescending { it.completude }
        val originais = nomes.map { FontesDaObraLogic.normalizar(it) }.toSet()
        val rank = traducoes.firstNotNullOfOrNull { it.rank }
        // com algum nome traduzido por inteiro, frases meio traduzidas ("Caçador Revival") ficam de fora
        val completas = traducoes.filter { it.frase != null && it.completude >= 1.0 }
        val frases = completas.ifEmpty { traducoes.filter { it.frase != null } }.mapNotNull { it.frase }
        return (
            frases +
                traducoes.flatMap { it.palavras } +
                listOfNotNull(rank?.let { "Rank-$it" }, rank?.let { "Classe $it" })
            )
            .filter { FontesDaObraLogic.normalizar(it).let { n -> n.isNotEmpty() && n !in originais } }
            .distinctBy { FontesDaObraLogic.normalizar(it) }
            .take(MAX_CANDIDATOS_PT)
    }

    /**
     * Sugestões de "Procurar em português": apelidos aprendidos (prioridade máxima), nomes PT de fora (MangaDex/
     * MangaUpdates), nomes prováveis do dicionário de scans e, por último, a tradução do servidor; sem repetir.
     */
    fun sugestoesPt(apelidos: List<String>, externos: List<String>, nomes: List<String>, titulosPt: List<String>): List<String> =
        (apelidos + externos + candidatosPt(nomes) + titulosPt)
            .map { it.trim() }
            .filter { FontesDaObraLogic.normalizar(it).isNotEmpty() }
            .distinctBy { FontesDaObraLogic.normalizar(it) }
            .take(MAX_CANDIDATOS_PT)

    /** O título do candidato lembra a obra: divide palavra significativa (4+ letras) com um nome ou tem a sigla. */
    fun tituloParecido(titulo: String?, nomes: List<String>, rank: String?): Boolean {
        if (titulo.isNullOrBlank()) return false
        if (rank != null && Regex("(?<![\\p{L}])${Regex.escape(rank)}(?![\\p{L}])").containsMatchIn(titulo)) return true
        val cand = FontesDaObraLogic.palavrasSignificativas(titulo).filter { it.length >= 4 && it !in GENERICAS }.toSet()
        if (cand.isEmpty()) return false
        return nomes.any { n -> FontesDaObraLogic.palavrasSignificativas(n).any { it in cand } }
    }

    // ---------- conferência sem depender do nome ----------

    /** dHash 8x8: [cinza] = 72 valores (9 colunas x 8 linhas, por linha); bit = pixel mais claro que o da direita. */
    fun dHash(cinza: IntArray): Long {
        require(cinza.size == 72) { "esperado 9x8" }
        var h = 0L
        var bit = 0
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                if (cinza[y * 9 + x] > cinza[y * 9 + x + 1]) h = h or (1L shl bit)
                bit++
            }
        }
        return h
    }

    fun distancia(a: Long, b: Long): Int = java.lang.Long.bitCount(a xor b)

    /** Menor distância entre a capa do candidato e as capas conhecidas da obra (null se não há o que comparar). */
    fun menorDistancia(cand: Long?, referencias: Collection<Long>): Int? =
        cand?.let { c -> referencias.minOfOrNull { distancia(c, it) } }

    /** Sinopses parecidas pelos nomes próprios em comum (sobrevivem à tradução); null se uma delas não tem nomes. */
    fun similaridadeSinopse(a: String?, b: String?): Double? {
        val na = nomesProprios(a)
        val nb = nomesProprios(b)
        if (na.isEmpty() || nb.isEmpty()) return null
        return when (na.count { it in nb }) {
            0 -> 0.0
            1 -> 0.45
            2 -> 0.8
            else -> 1.0
        }
    }

    fun notaCapa(dist: Int): Double = when {
        dist <= 5 -> 1.0
        dist <= 10 -> 0.7
        dist <= 14 -> 0.35
        else -> 0.0
    }

    fun notaCapitulos(cand: Int, ref: Int): Double? {
        if (cand <= 0 || ref <= 0) return null
        val r = kotlin.math.abs(cand - ref).toDouble() / maxOf(cand, ref)
        return when {
            r <= 0.12 -> 1.0
            r <= 0.30 -> 0.5
            else -> 0.0
        }
    }

    /** Pontuação 0..1 (média ponderada dos sinais conhecidos: capa 45%, sinopse 30%, capítulos 15%, título 10%). */
    fun pontuar(s: SinaisCandidato): Double {
        var soma = 0.0
        var pesos = 0.0
        s.distCapa?.let {
            soma += 0.45 * notaCapa(it)
            pesos += 0.45
        }
        s.sinopse?.let {
            soma += 0.30 * it
            pesos += 0.30
        }
        if (s.capitulosCand != null && s.capitulosRef != null) {
            notaCapitulos(s.capitulosCand, s.capitulosRef)?.let {
                soma += 0.15 * it
                pesos += 0.15
            }
        }
        soma += 0.10 * (if (s.tituloParecido) 1.0 else 0.0)
        pesos += 0.10
        return if (s.distCapa == null && s.sinopse == null) 0.0 else soma / pesos
    }

    /**
     * ALTA = entra como fonte da obra (nota ≥ 0,72, capa ou sinopse forte e pelo menos 2 sinais além do título);
     * MÉDIA = "Talvez seja esta" (nota ≥ 0,45 com capa ou sinopse razoável); senão BAIXA (descarta).
     */
    fun classificar(s: SinaisCandidato): Confianca {
        val nota = pontuar(s)
        val capa = s.distCapa?.let(::notaCapa) ?: 0.0
        val sin = s.sinopse ?: 0.0
        val caps = if (s.capitulosCand != null && s.capitulosRef != null) notaCapitulos(s.capitulosCand, s.capitulosRef) else null
        val sinais = listOfNotNull(s.distCapa, s.sinopse, caps).size
        return when {
            nota >= 0.72 && (capa >= 0.7 || sin >= 0.6) && sinais >= 2 -> Confianca.ALTA
            nota >= 0.45 && (capa >= 0.35 || sin >= 0.45) -> Confianca.MEDIA
            else -> Confianca.BAIXA
        }
    }

    // ---------- apelidos aprendidos ----------

    private val PT_PALAVRAS = setOf(
        "de", "da", "dos", "das", "os", "um", "uma", "com", "sem", "nas", "nos", "pelo", "pela", "rei", "rainha",
        "cacador", "classe", "nivel", "heroi", "mago", "espada", "morte", "guerreiro", "jogador", "retorno", "sistema",
        "demonio", "deus", "senhor", "filha", "filho", "princesa", "principe", "renascimento", "suicida", "vinganca",
        "torre", "masmorra", "cavaleiro", "lenda", "lendario", "imperador", "academia", "assassino", "duque",
    )
    private val ES_PALAVRAS = setOf("el", "los", "del", "y", "las", "cazador")

    /** Nome em alfabeto latino com cara de português (acento de PT ou palavra típica; sem "ñ"/palavras do espanhol). */
    fun pareceNomePt(nome: String): Boolean {
        if (nome.isBlank() || nome.any { it.code > 0x24F } || nome.contains('ñ', ignoreCase = true)) return false
        val palavras = semAcento(nome).lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
        if (palavras.any { it in ES_PALAVRAS }) return false
        if (nome.any { it in "ãõçÃÕÇâêôÂÊÔ" }) return true
        return palavras.any { it in PT_PALAVRAS }
    }

    /** Lista guardada uma por linha, mais nova primeiro: põe [novo] no topo (sem repetir por [chave]) e corta em [max]. */
    fun adicionarLinha(texto: String, novo: String, max: Int, chave: (String) -> String = { it }): String {
        val linha = novo.replace('\n', ' ').trim()
        if (linha.isEmpty()) return texto
        val k = chave(linha)
        return (listOf(linha) + linhas(texto).filter { chave(it) != k }).take(max).joinToString("\n")
    }

    fun linhas(texto: String): List<String> = texto.lines().map { it.trim() }.filter { it.isNotEmpty() }

    /** Vínculo guardado: "sourceId\tmotivo\turl\ttítulo". */
    data class Vinculo(val sourceId: Long, val motivo: MotivoFonte, val url: String, val titulo: String)

    fun codificar(v: Vinculo): String =
        listOf(v.sourceId.toString(), v.motivo.name, v.url, v.titulo).joinToString("\t") { it.replace('\t', ' ').replace('\n', ' ') }

    fun decodificar(linha: String): Vinculo? {
        val p = linha.split('\t')
        if (p.size < 4) return null
        val id = p[0].toLongOrNull() ?: return null
        val motivo = runCatching { MotivoFonte.valueOf(p[1]) }.getOrNull() ?: MotivoFonte.VINCULADA
        if (p[2].isBlank()) return null
        return Vinculo(id, motivo, p[2], p[3])
    }

    /** Chave de "fonte + obra" (para vínculos únicos por fonte e para a lista de rejeitados). */
    fun chaveRejeito(sourceId: Long, url: String): String = "$sourceId\t$url"

    // ---------- números e "melhor" ----------

    /** 164.0 → "164"; 91.0999… → "91.1"; 12.25 → "12.25" (arredonda em 2 casas). */
    fun numeroCapitulo(n: Double): String =
        java.math.BigDecimal(n).setScale(2, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

    /** Número de capítulo arredondado em 2 casas (91.0999… e 91.1 são o mesmo). */
    fun arredondar(n: Double): Double = if (n < 0) n else Math.round(n * 100.0) / 100.0

    /**
     * Fonte isolada destoante: o último capítulo passa muito das outras (10+ capítulos e 20%+ a mais que a maior
     * das outras), ela está parada há mais de [diasParada] dias e alguma outra atualizou nos últimos 30 dias.
     */
    fun isoladaParada(f: FonteAchada, outras: List<FonteAchada>, agora: Long, diasParada: Int = 60): Boolean {
        val ultimo = f.ultimo ?: return false
        val maiorOutras = outras.mapNotNull { it.ultimo }.maxOrNull() ?: return false
        val destoa = ultimo - maiorOutras >= maxOf(10.0, 0.2 * maiorOutras)
        val data = f.ultimaData ?: return false
        val parada = FontesDaObraLogic.diasDesde(data, agora) > diasParada
        val outraAtualizou = outras.any { o -> o.ultimaData?.let { FontesDaObraLogic.diasDesde(it, agora) <= 30 } == true }
        return destoa && parada && outraAtualizou
    }

    /** Fonte que ganha o selo "melhor": a 1ª do ranking com capítulos que não é isolada destoante e parada. */
    fun melhorId(achadas: List<FonteAchada>, agora: Long): Long? {
        val comCaps = achadas.filter { (it.capitulos ?: 0) > 0 }
        return comCaps.firstOrNull { f -> !isoladaParada(f, comCaps.filter { it !== f }, agora) }?.sourceId
    }
}
// KMK <--

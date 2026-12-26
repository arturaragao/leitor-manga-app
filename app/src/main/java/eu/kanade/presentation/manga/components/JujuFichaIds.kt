package eu.kanade.presentation.manga.components

// Artur -->
/** Como achar a obra no AniList/MAL: ids já conhecidos e, na falta deles, títulos para buscar. */
data class JujuIdentificacao(
    val anilistId: Int?,
    val malId: Int?,
    val buscas: List<String>,
)

/** Lógica pura da ficha: escolha de identificadores, títulos alternativos e validade do cache. */
object JujuFichaIds {
    const val TRACKER_MAL = 1L
    const val TRACKER_ANILIST = 2L
    const val TTL_OK_MS = 7L * 24 * 3600 * 1000
    const val TTL_FALHA_MS = 3600L * 1000
    private const val MAX_ALT = 30

    private val rotuloAlt = Regex(
        """^\s*(?:alternative(?:\s+(?:titles?|names?))?|associated\s+names?|alt\.?\s*titles?|t[ií]tulos?\s+alternativos?|also\s+known\s+as|a\.?k\.?a\.?|synonyms?|sin[oó]nimos?|outros\s+nomes?)\s*[:：]\s*(.+)$""",
        RegexOption.IGNORE_CASE,
    )

    /** `tracks` = pares (trackerId, remoteId). Ordem: vínculo manual ("Trocar obra"), rastreamento, títulos. */
    fun identificar(
        tracks: List<Pair<Long, Long>>,
        vinculoManual: Int?,
        titulo: String,
        descricao: String?,
    ): JujuIdentificacao {
        val manual = vinculoManual?.takeIf { it > 0 }
        val ani = manual ?: tracks.firstOrNull { it.first == TRACKER_ANILIST && it.second > 0 }?.second?.toInt()
        // com vínculo manual, o MAL do rastreamento pode ser de outra obra: o servidor acha o MAL pelo AniList
        val mal = if (manual != null) null else tracks.firstOrNull { it.first == TRACKER_MAL && it.second > 0 }?.second?.toInt()
        val buscas = (listOf(titulo) + titulosAlternativos(descricao).sortedBy { !latino(it) })
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
        return JujuIdentificacao(ani, mal, buscas)
    }

    private val rotuloSozinho = Regex(
        """^\s*(?:alternative(?:\s+(?:titles?|names?))?|alt\.?\s*titles?|t[ií]tulos?\s+alternativos?|also\s+known\s+as|a\.?k\.?a\.?|synonyms?|sin[oó]nimos?|outros\s+nomes?|associated\s+names?|nomes?\s+alternativos?)\s*[:：]?\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val marcador = Regex("""^\s*(?:[•\-*·▪◦‣]|\d+[.)])\s*(.+)$""")

    /**
     * Extrai os títulos alternativos da descrição: "Alternative titles: A; B | C" na mesma linha ou o rótulo
     * sozinho seguido de linhas com marcador ("• SSS-Class Revival Hunter"). Até 6, sem repetir.
     */
    fun titulosAlternativos(descricao: String?): List<String> {
        if (descricao.isNullOrBlank()) return emptyList()
        val achados = mutableListOf<String>()
        var emLista = false
        for (linha in limpar(descricao).lines()) {
            if (emLista) {
                val item = marcador.find(linha)?.groupValues?.get(1)
                when {
                    item != null -> {
                        achados += item
                        continue
                    }
                    linha.isBlank() && achados.isEmpty() -> continue
                    else -> emLista = false
                }
            }
            rotuloAlt.find(linha)?.groupValues?.get(1)?.let {
                achados += it
                continue
            }
            if (rotuloSozinho.matches(linha)) emLista = true
        }
        return achados.asSequence()
            .flatMap { it.split(';', '|', '/', '\u00b7').asSequence() }
            .map { it.trim().trim('"', '\u201c', '\u201d', '.', ',') }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase() }
            .take(MAX_ALT)
            .toList()
    }

    private val tagHtml = Regex("<[^>]+>")

    /** Descrição em markdown/HTML vira texto simples com um item por linha (para achar rótulos e listas). */
    fun limpar(descricao: String): String = descricao
        .replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</li>"), "\n")
        .replace(Regex("(?i)<li[^>]*>"), "\n• ")
        .replace(tagHtml, "")
        .replace("&amp;", "&").replace("&nbsp;", " ").replace("&quot;", "\"").replace("&#39;", "'")
        .lines()
        .joinToString("\n") { l -> l.replace("**", "").replace("__", "").trimStart('#', ' ').trimEnd() }

    /**
     * Tira da descrição o bloco de nomes alternativos (o rótulo e a lista abaixo, ou a linha "Alt titles: …"):
     * a ficha já mostra só inglês, português e o original.
     */
    fun semNomesAlternativos(descricao: String?): String? {
        if (descricao.isNullOrBlank()) return descricao
        val saida = mutableListOf<String>()
        var emLista = false
        for (linha in descricao.lines()) {
            val simples = limpar(linha)
            if (emLista) {
                if (marcador.find(simples) != null || simples.isBlank()) continue
                emLista = false
            }
            if (rotuloAlt.find(simples) != null) continue
            if (rotuloSozinho.matches(simples)) {
                emLista = true
                continue
            }
            saida += linha
        }
        return saida.joinToString("\n").trim()
    }

    /** Nome em alfabeto latino (o AniList e o MAL buscam melhor por ele). */
    fun latino(nome: String): Boolean = nome.none { it.code > 0x24F }

    /**
     * Confere se a obra que o AniList devolveu é mesmo a procurada: algum nome dela (normalizado) é igual à busca, ou
     * um contém o outro com pelo menos 8 letras e 70% do tamanho. Evita ficha de outra obra parecida.
     */
    fun mesmaObra(busca: String, nomesDaObra: Collection<String>): Boolean {
        val alvo = normalizar(busca)
        if (alvo.length < 2) return false
        return nomesDaObra.map { normalizar(it) }.filter { it.isNotEmpty() }.any { n ->
            n == alvo || run {
                val (curto, longo) = if (n.length <= alvo.length) n to alvo else alvo to n
                curto.length >= 8 && curto.length * 10 >= longo.length * 7 && longo.contains(curto)
            }
        }
    }

    fun normalizar(raw: String?): String {
        val decomposed = java.text.Normalizer.normalize(raw.orEmpty(), java.text.Normalizer.Form.NFD)
        return buildString {
            decomposed.forEach { c ->
                if (c.category != CharCategory.NON_SPACING_MARK && c.isLetterOrDigit()) append(c.lowercaseChar())
            }
        }
    }

    fun cacheValido(gravadoEm: Long, ok: Boolean, agora: Long): Boolean =
        agora - gravadoEm in 0..(if (ok) TTL_OK_MS else TTL_FALHA_MS)
}
// Artur <--

package eu.kanade.tachiyomi.ui.library

// KMK -->
/**
 * Artur: status de leitura de cada obra na Biblioteca (Lendo, Plano de ler, Em pausa, Concluído).
 * Automático pelos capítulos lidos; a escolha manual (toque longo › Status) vence o automático.
 * A escolha manual fica numa preferência só do aparelho ("mangaId:STATUS"), sem tabela nova.
 */
enum class StatusLeitura {
    LENDO,
    PLANO,
    PAUSA,
    CONCLUIDO,
}

object StatusLeituraLogic {

    /** Status que a obra mostra: o manual, se houver; senão pelos capítulos lidos. */
    fun efetivo(lidos: Long, total: Long, manual: StatusLeitura?): StatusLeitura = when {
        manual != null -> manual
        total > 0 && lidos >= total -> StatusLeitura.CONCLUIDO
        lidos > 0 -> StatusLeitura.LENDO
        else -> StatusLeitura.PLANO
    }

    /** Filtro do topo: null = Todos. */
    fun passa(filtro: StatusLeitura?, status: StatusLeitura): Boolean = filtro == null || filtro == status

    /** Lê a preferência ("mangaId:STATUS"); entradas inválidas são ignoradas. */
    fun ler(entradas: Set<String>): Map<Long, StatusLeitura> = entradas.mapNotNull { entrada ->
        val id = entrada.substringBefore(':').toLongOrNull() ?: return@mapNotNull null
        val status = StatusLeitura.entries.firstOrNull { it.name == entrada.substringAfter(':', "") }
            ?: return@mapNotNull null
        id to status
    }.toMap()

    /** Grava [status] (null = volta ao automático) para [ids], mantendo as outras obras. */
    fun aplicar(entradas: Set<String>, ids: Collection<Long>, status: StatusLeitura?): Set<String> {
        val atual = ler(entradas).toMutableMap()
        ids.forEach { id -> if (status == null) atual.remove(id) else atual[id] = status }
        return atual.map { (id, s) -> "$id:${s.name}" }.toSet()
    }

    /** Grava o filtro do topo com a hora ("STATUS|horaMs"; TODOS = Todos). */
    fun gravarFiltro(filtro: StatusLeitura?, agoraMs: Long): String = "${filtro?.name ?: TODOS}|$agoraMs"

    /**
     * Filtro gravado há menos de [JANELA_MS] (Result com null = Todos); null = não restaurar (abre em Lendo).
     */
    fun filtroRecente(valor: String, agoraMs: Long): Result<StatusLeitura?>? {
        val hora = valor.substringAfterLast('|', "").toLongOrNull() ?: return null
        if (agoraMs - hora !in 0..JANELA_MS) return null
        val nome = valor.substringBeforeLast('|')
        if (nome == TODOS) return Result.success(null)
        return StatusLeitura.entries.firstOrNull { it.name == nome }?.let { Result.success(it) }
    }

    private const val TODOS = "TODOS"
    private const val JANELA_MS = 30 * 60_000L

    /** Lê a preferência sincronizável ("sourceId|url|STATUS"); entradas inválidas são ignoradas. */
    fun lerSync(entradas: Set<String>): Map<String, StatusLeitura> = entradas.mapNotNull { entrada ->
        val chave = entrada.substringBeforeLast('|', "")
        val nomeStatus = entrada.substringAfterLast('|', "")
        if (chave.isEmpty() || !chave.contains('|')) return@mapNotNull null
        val status = StatusLeitura.entries.firstOrNull { it.name == nomeStatus } ?: return@mapNotNull null
        chave to status
    }.toMap()

    /** Serializa mapa "sourceId|url" -> StatusLeitura para gravação em preferência sincronizável. */
    fun gravarSync(mapa: Map<String, StatusLeitura>): Set<String> =
        mapa.map { (chave, status) -> "$chave|${status.name}" }.toSet()
}
// KMK <--

package eu.kanade.tachiyomi.data.library

// KMK -->
/** Lógica pura do lembrete de obra parada (sem Android; testada em ObraParadaTest). */
object ObraParada {

    const val DIA_MS = 24L * 60 * 60 * 1000

    data class Candidata(
        val id: Long,
        val titulo: String,
        /** Última leitura (ms); 0 = nunca lida. */
        val ultimaLeitura: Long,
        val naoLidos: Long,
        /** Obra em categoria secreta ou de extensão secreta: nunca entra no lembrete. */
        val protegida: Boolean,
    )

    /**
     * Obras lidas alguma vez, paradas há [dias]+ dias, com capítulos não lidos, fora do cofre e não avisadas nos
     * últimos [dias] dias ([avisos] = id -> dia epoch do último aviso). As abandonadas mais recentemente primeiro.
     */
    fun selecionar(
        itens: List<Candidata>,
        agoraMs: Long,
        dias: Int,
        avisos: Map<Long, Long>,
        hoje: Long,
        max: Int = 5,
    ): List<Candidata> = itens
        .asSequence()
        .filter { !it.protegida && it.naoLidos > 0 && it.ultimaLeitura > 0 }
        .filter { agoraMs - it.ultimaLeitura >= dias * DIA_MS }
        .filter { c -> avisos[c.id]?.let { hoje - it >= dias } ?: true }
        .sortedByDescending { it.ultimaLeitura }
        .take(max)
        .toList()

    fun diasParada(agoraMs: Long, ultimaLeitura: Long): Long = (agoraMs - ultimaLeitura) / DIA_MS

    fun lerAvisos(salvo: Set<String>): Map<Long, Long> = salvo.mapNotNull { linha ->
        val (id, dia) = linha.split(':').takeIf { it.size == 2 } ?: return@mapNotNull null
        (id.toLongOrNull() ?: return@mapNotNull null) to (dia.toLongOrNull() ?: return@mapNotNull null)
    }.toMap()

    /** Registra os avisos de hoje e descarta os que já não bloqueiam nada (mais velhos que [dias]). */
    fun gravarAvisos(avisos: Map<Long, Long>, novos: List<Long>, hoje: Long, dias: Int): Set<String> =
        (avisos + novos.associateWith { hoje })
            .filterValues { hoje - it < dias }
            .map { (id, dia) -> "$id:$dia" }
            .toSet()
}
// KMK <--

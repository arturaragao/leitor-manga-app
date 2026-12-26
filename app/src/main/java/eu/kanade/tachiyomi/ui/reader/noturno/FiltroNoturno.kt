package eu.kanade.tachiyomi.ui.reader.noturno

// KMK -->
/**
 * Filtro noturno automático do leitor: dentro do horário escolhido escurece e esquenta a tela sem mexer nas
 * escolhas manuais de brilho/filtro (nada é gravado; só a sobreposição muda enquanto vale o horário).
 */
object FiltroNoturno {

    /** Escurecimento da sobreposição (mesma escala do brilho personalizado: -100..0). */
    const val BRILHO = -30

    /** Cor quente opaca usada com mistura "Multiplicar": corta parte do azul e um pouco do verde. */
    const val COR = 0xFFFFC890.toInt()

    /**
     * true se [minutoDoDia] (0..1439) está no horário de [inicioHora] até [fimHora] (horas cheias, 0..23), que
     * pode atravessar a meia-noite (21 → 6). Início igual ao fim = desligado.
     */
    fun dentroDoHorario(minutoDoDia: Int, inicioHora: Int, fimHora: Int): Boolean {
        val inicio = inicioHora.coerceIn(0, 23) * 60
        val fim = fimHora.coerceIn(0, 23) * 60
        return when {
            inicio == fim -> false
            inicio < fim -> minutoDoDia in inicio until fim
            else -> minutoDoDia >= inicio || minutoDoDia < fim
        }
    }

    /** Milissegundos até a virada do próximo minuto (para checar o horário uma vez por minuto). */
    fun msAteProximoMinuto(agoraMs: Long): Long = 60_000L - (agoraMs % 60_000L)
}
// KMK <--

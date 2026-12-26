package eu.kanade.tachiyomi.ui.library

// KMK -->
/**
 * Artur: número de não lidos no card da Biblioteca sem contar capítulos duplicados. O mesmo número vindo de scans
 * diferentes ("Capítulo 12" de 3 grupos) conta uma vez, e conta como lido se qualquer um deles foi lido.
 * Capítulo sem número reconhecido (< 0) conta pelo nome, sem repetir.
 */
object ContagemCapitulos {

    data class Capitulo(val numero: Double, val nome: String, val lido: Boolean)

    fun naoLidos(capitulos: List<Capitulo>): Long =
        capitulos
            .groupBy { if (it.numero >= 0) "n:${it.numero}" else "t:${it.nome.trim().lowercase()}" }
            .count { (_, mesmos) -> mesmos.none { it.lido } }
            .toLong()
}
// KMK <--

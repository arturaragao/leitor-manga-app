package eu.kanade.tachiyomi.data.library

import eu.kanade.tachiyomi.data.library.ObraParada.Candidata
import eu.kanade.tachiyomi.data.library.ObraParada.DIA_MS
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ObraParadaTest {

    private val hoje = 20_000L
    private val agora = hoje * DIA_MS

    private fun obra(id: Long, diasAtras: Long, naoLidos: Long = 3, protegida: Boolean = false, nuncaLida: Boolean = false) =
        Candidata(id, "Obra $id", if (nuncaLida) 0 else agora - diasAtras * DIA_MS, naoLidos, protegida)

    @Test
    fun `seleciona so obras paradas com capitulos nao lidos e fora do cofre`() {
        val itens = listOf(
            obra(1, 40),
            obra(2, 10),
            obra(3, 50, naoLidos = 0),
            obra(4, 60, protegida = true),
            obra(5, 0, nuncaLida = true),
            obra(6, 30),
        )
        ObraParada.selecionar(itens, agora, 30, emptyMap(), hoje).map { it.id } shouldBe listOf(6L, 1L)
    }

    @Test
    fun `nao repete obra avisada ha menos de N dias e respeita o limite`() {
        val itens = (1L..8L).map { obra(it, 30 + it) }
        val avisos = mapOf(1L to hoje - 5, 2L to hoje - 30)
        val r = ObraParada.selecionar(itens, agora, 30, avisos, hoje, max = 3)
        r.map { it.id } shouldBe listOf(2L, 3L, 4L)
    }

    @Test
    fun `avisos ida e volta e limpeza dos velhos`() {
        val salvo = ObraParada.gravarAvisos(mapOf(1L to hoje - 40, 2L to hoje - 3), listOf(3L), hoje, 30)
        ObraParada.lerAvisos(salvo) shouldBe mapOf(2L to hoje - 3, 3L to hoje)
        ObraParada.lerAvisos(setOf("x:1", "5", "7:9")) shouldBe mapOf(7L to 9L)
    }

    @Test
    fun `dias parada`() {
        ObraParada.diasParada(agora, agora - 45 * DIA_MS + 1000) shouldBe 44L
    }
}

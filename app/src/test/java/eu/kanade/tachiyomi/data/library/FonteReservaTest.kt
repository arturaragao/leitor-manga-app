package eu.kanade.tachiyomi.data.library

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class FonteReservaTest {

    @Test
    fun `ida e volta do mapa de reservas`() {
        val mapa = mapOf(
            FonteReserva.chave(1L, "/obra/a") to FonteReserva.Reserva(2L, "/b?id=1", "Título \"com\" aspas | barra"),
            FonteReserva.chave(-5L, "https://x/y") to FonteReserva.Reserva(9L, "/z", "Z"),
        )
        FonteReserva.ler(FonteReserva.gravar(mapa)) shouldBe mapa
    }

    @Test
    fun `texto vazio ou quebrado vira mapa vazio`() {
        FonteReserva.ler("") shouldBe emptyMap()
        FonteReserva.ler("{quebrado") shouldBe emptyMap()
        FonteReserva.ler("""{"1|/a":{"sourceId":2,"url":"/b","titulo":"B","extra":1}}""") shouldBe
            mapOf("1|/a" to FonteReserva.Reserva(2L, "/b", "B"))
    }
}

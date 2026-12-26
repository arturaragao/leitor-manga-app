package eu.kanade.tachiyomi.ui.reader.noturno

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class FiltroNoturnoTest {

    private fun m(h: Int, min: Int = 0) = h * 60 + min

    @Test
    fun `horario que atravessa a meia-noite`() {
        FiltroNoturno.dentroDoHorario(m(21), 21, 6) shouldBe true
        FiltroNoturno.dentroDoHorario(m(23, 59), 21, 6) shouldBe true
        FiltroNoturno.dentroDoHorario(m(0), 21, 6) shouldBe true
        FiltroNoturno.dentroDoHorario(m(5, 59), 21, 6) shouldBe true
        FiltroNoturno.dentroDoHorario(m(6), 21, 6) shouldBe false
        FiltroNoturno.dentroDoHorario(m(12), 21, 6) shouldBe false
        FiltroNoturno.dentroDoHorario(m(20, 59), 21, 6) shouldBe false
    }

    @Test
    fun `horario no mesmo dia`() {
        FiltroNoturno.dentroDoHorario(m(13), 13, 15) shouldBe true
        FiltroNoturno.dentroDoHorario(m(14, 59), 13, 15) shouldBe true
        FiltroNoturno.dentroDoHorario(m(15), 13, 15) shouldBe false
        FiltroNoturno.dentroDoHorario(m(12, 59), 13, 15) shouldBe false
    }

    @Test
    fun `inicio igual ao fim desliga`() {
        FiltroNoturno.dentroDoHorario(m(10), 10, 10) shouldBe false
    }

    @Test
    fun `proximo minuto`() {
        FiltroNoturno.msAteProximoMinuto(120_000L) shouldBe 60_000L
        FiltroNoturno.msAteProximoMinuto(125_500L) shouldBe 54_500L
    }
}

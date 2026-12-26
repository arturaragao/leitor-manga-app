package eu.kanade.tachiyomi.ui.reader.tradutor

import io.kotest.matchers.doubles.shouldBeLessThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import kotlin.math.abs

// KMK -->
/** Mesmos casos de tools/tradutor/test_layout.py (medidor falso: largura proporcional ao nº de caracteres). */
class TradutorLayoutTest {

    private val medirFake: (String, Int) -> Double = { t, tam -> t.length * tam * 0.5 }

    private fun palavras(r: TradutorLayout.Resultado) = r.linhas.flatMap { it.texto.split(" ") }

    @Test
    fun `assustou nunca quebra`() {
        val r = TradutorLayout.ajustar("você me assustou", 60.0, 120.0, 40.0, medirFake)
        val p = palavras(r)
        (p.contains("ASSUSTOU")) shouldBe true
        p.any { it == "ASSUST" || it == "OU" } shouldBe false
        r.linhas.forEach { medirFake(it.texto, r.tam) shouldBeLessThanOrEqual 60.5 }
    }

    @Test
    fun `palavras preservadas na ordem`() {
        val t = "EU NÃO ACREDITO QUE VOCÊ FEZ ISSO COMIGO"
        palavras(TradutorLayout.ajustar(t, 200.0, 100.0, 30.0, medirFake)) shouldBe t.split(" ")
    }

    @Test
    fun `reduz fonte quando palavra nao cabe`() {
        val r = TradutorLayout.ajustar("EXTRAORDINARIAMENTE", 100.0, 60.0, 40.0, medirFake)
        r.tam shouldBeLessThan 40
        medirFake("EXTRAORDINARIAMENTE", r.tam) shouldBeLessThanOrEqual 100 - 2 * 100 * TradutorLayout.MARGEM + 0.5
    }

    @Test
    fun `fonte mantida quando cabe`() {
        val r = TradutorLayout.ajustar("OI", 300.0, 100.0, 30.0, medirFake)
        r.tam shouldBe 30
        r.linhas.size shouldBe 1
    }

    @Test
    fun `espaco depois de virgula e ponto`() {
        TradutorLayout.prepararTexto("oi,tudo bem?sim.claro") shouldBe "OI, TUDO BEM? SIM. CLARO"
        TradutorLayout.prepararTexto("custa 1,5 e 3.14") shouldBe "CUSTA 1,5 E 3.14"
        TradutorLayout.prepararTexto("espera...não") shouldBe "ESPERA... NÃO"
    }

    @Test
    fun `maiusculas e acentos`() {
        TradutorLayout.prepararTexto("  não  é   você ") shouldBe "NÃO É VOCÊ"
    }

    @Test
    fun `linhas centralizadas na caixa`() {
        val r = TradutorLayout.ajustar("UMA FRASE UM POUCO MAIS LONGA", 200.0, 150.0, 28.0, medirFake)
        r.linhas.all { abs(it.cx - 100.0) < 1e-6 } shouldBe true
        val cys = r.linhas.map { it.cy }
        (abs((cys.first() + cys.last()) / 2 - 75.0) < 1e-6) shouldBe true
        cys shouldBe cys.sorted()
    }

    @Test
    fun `balanceia linhas`() {
        val r = TradutorLayout.ajustar("AAAA BBBB CCCC DDDD", 140.0, 200.0, 20.0, medirFake)
        r.linhas.map { it.texto.split(" ").size } shouldBe listOf(2, 2)
    }

    @Test
    fun `texto vazio`() {
        TradutorLayout.ajustar("", 100.0, 50.0, 20.0, medirFake).linhas.size shouldBe 0
    }
}
// KMK <--

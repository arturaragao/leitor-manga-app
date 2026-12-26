package eu.kanade.tachiyomi.ui.reader.tradutor

import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test

class TradutorPacoteTest {
    // Formato real gerado pelo traduzir_lote.py (id numérico, contorno null, campos extras).
    private val real = """
        {"versao":1,"obra":"marriage-of-convenience","capitulo":"8535b6","fonte":"Gochi Hand","paginas":[
          {"indice":1,"arquivo":"001.jpg","w":720,"h":10023,"regioes":[
            {"id":2,"caixa_texto":{"x":140,"y":6571,"w":343,"h":184},"fonte_px":44,"cor":"#000100",
             "contorno":null,"en":"THERE WAS A TIME","pt":"HOUVE UMA ÉPOCA","hash":"778d","x":173,"y":6587,
             "w":282,"h":157,"patch":"UklGRg=="}]}]}
    """.trimIndent()

    @Test
    fun `aceita o pacote real do Colab`() {
        val p = TradutorPacote.parse(real)
        p shouldNotBe null
        val r = p!!.paginas.single().regioes.single()
        r.id shouldBe "2"
        r.pt shouldBe "HOUVE UMA ÉPOCA"
        r.contorno shouldBe "#ffffff"
        p.paginas.single().w shouldBe 720
    }
}

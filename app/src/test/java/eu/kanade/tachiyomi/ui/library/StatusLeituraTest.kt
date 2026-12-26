package eu.kanade.tachiyomi.ui.library

import eu.kanade.tachiyomi.ui.library.StatusLeitura.CONCLUIDO
import eu.kanade.tachiyomi.ui.library.StatusLeitura.LENDO
import eu.kanade.tachiyomi.ui.library.StatusLeitura.PAUSA
import eu.kanade.tachiyomi.ui.library.StatusLeitura.PLANO
import eu.kanade.tachiyomi.ui.library.StatusLeituraLogic.efetivo
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class StatusLeituraTest {

    @Test
    fun `automatico pelos capitulos lidos`() {
        efetivo(lidos = 0, total = 10, manual = null) shouldBe PLANO
        efetivo(lidos = 0, total = 0, manual = null) shouldBe PLANO
        efetivo(lidos = 3, total = 10, manual = null) shouldBe LENDO
        efetivo(lidos = 10, total = 10, manual = null) shouldBe CONCLUIDO
    }

    @Test
    fun `capitulo novo nao lido volta a Lendo no automatico`() {
        efetivo(lidos = 10, total = 11, manual = null) shouldBe LENDO
    }

    @Test
    fun `escolha manual vence o automatico`() {
        // Concluir sem ler a história paralela
        efetivo(lidos = 120, total = 126, manual = CONCLUIDO) shouldBe CONCLUIDO
        // Concluído manual continua Concluído com capítulo novo
        efetivo(lidos = 126, total = 127, manual = CONCLUIDO) shouldBe CONCLUIDO
        efetivo(lidos = 5, total = 10, manual = PAUSA) shouldBe PAUSA
        efetivo(lidos = 10, total = 10, manual = LENDO) shouldBe LENDO
        efetivo(lidos = 4, total = 10, manual = PLANO) shouldBe PLANO
    }

    @Test
    fun `filtro Todos deixa passar tudo`() {
        StatusLeitura.entries.forEach { StatusLeituraLogic.passa(null, it) shouldBe true }
        StatusLeituraLogic.passa(LENDO, LENDO) shouldBe true
        StatusLeituraLogic.passa(LENDO, PAUSA) shouldBe false
    }

    @Test
    fun `preferencia grava, le e volta ao automatico`() {
        val gravado = StatusLeituraLogic.aplicar(setOf("7:LENDO", "lixo", "8:XYZ"), listOf(1L, 2L), CONCLUIDO)
        StatusLeituraLogic.ler(gravado) shouldBe mapOf(7L to LENDO, 1L to CONCLUIDO, 2L to CONCLUIDO)
        val automatico = StatusLeituraLogic.aplicar(gravado, listOf(1L), null)
        StatusLeituraLogic.ler(automatico) shouldBe mapOf(7L to LENDO, 2L to CONCLUIDO)
    }

    @Test
    fun `status sincronizavel serializa e ignora entradas invalidas`() {
        val mapa = mapOf("1|/manga/a" to CONCLUIDO, "2|/manga/b|parte" to PAUSA)
        val gravado = StatusLeituraLogic.gravarSync(mapa)
        StatusLeituraLogic.lerSync(gravado + setOf("invalido", "3|/x|XYZ", "|CONCLUIDO")) shouldBe mapa
    }

    @Test
    fun `filtro recente volta so dentro de 30 min`() {
        val gravado = StatusLeituraLogic.gravarFiltro(PAUSA, 1_000L)
        StatusLeituraLogic.filtroRecente(gravado, 1_000L + 60_000L)?.getOrNull() shouldBe PAUSA
        StatusLeituraLogic.filtroRecente(gravado, 1_000L + 31 * 60_000L) shouldBe null
        val todos = StatusLeituraLogic.gravarFiltro(null, 1_000L)
        StatusLeituraLogic.filtroRecente(todos, 2_000L)?.isSuccess shouldBe true
        StatusLeituraLogic.filtroRecente(todos, 2_000L)?.getOrNull() shouldBe null
        StatusLeituraLogic.filtroRecente("", 2_000L) shouldBe null
    }
}

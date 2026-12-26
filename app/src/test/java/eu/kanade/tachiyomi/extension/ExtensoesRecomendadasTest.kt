package eu.kanade.tachiyomi.extension

import eu.kanade.tachiyomi.extension.model.InstallStep
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

class ExtensoesRecomendadasTest {

    private val mangadex = "eu.kanade.tachiyomi.extension.all.mangadex"
    private val taiyo = "eu.kanade.tachiyomi.extension.pt.taiyo"
    private val weeb = "eu.kanade.tachiyomi.extension.en.weebcentral"

    @Test
    fun `faltando pula instaladas e as que a loja nao tem, na ordem da lista`() {
        val disponiveis = setOf(weeb, taiyo, mangadex, "eu.kanade.tachiyomi.extension.pt.outra")
        ExtensoesRecomendadas.faltando(disponiveis, listOf(mangadex)) shouldContainExactly listOf(taiyo, weeb)
    }

    @Test
    fun `desativadas ficam fora das recomendadas`() {
        val yomu = "eu.kanade.tachiyomi.extension.pt.sssscanlator"
        ExtensoesRecomendadas.desativada(yomu, null) shouldBe true
        ExtensoesRecomendadas.desativada(null, "Kagane") shouldBe true
        ExtensoesRecomendadas.desativada(null, " Yomu Comics ") shouldBe true
        ExtensoesRecomendadas.desativada(taiyo, "Taiyō") shouldBe false
        (yomu in ExtensoesRecomendadas.PACOTES) shouldBe false
        ExtensoesRecomendadas.faltando(setOf(yomu, taiyo), emptyList()) shouldContainExactly listOf(taiyo)
    }

    @Test
    fun `lista sem repeticao`() {
        ExtensoesRecomendadas.PACOTES.toSet().size shouldBe ExtensoesRecomendadas.PACOTES.size
    }

    @Test
    fun `aguardarFim termina num StateFlow que nunca completa`() = runBlocking {
        MutableStateFlow(InstallStep.Installed).aguardarFim() shouldBe InstallStep.Installed
        flowOf(InstallStep.Pending, InstallStep.Downloading, InstallStep.Error).aguardarFim() shouldBe InstallStep.Error
    }
}

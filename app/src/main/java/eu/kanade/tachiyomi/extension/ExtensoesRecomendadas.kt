package eu.kanade.tachiyomi.extension

import eu.kanade.tachiyomi.extension.model.InstallStep
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

// KMK -->
/**
 * Artur: extensões recomendadas da loja keiyoushi (avaliação de 25/12/2026, foco PT-BR e EN; catálogo e notas em
 * /mnt/project-files/leitor-manga/extensoes-avaliacao.md). Instaladas sozinhas uma vez
 * ([ExtensionManager.instalarRecomendadas]) e de novo pelo menu da aba Extensões.
 */
object ExtensoesRecomendadas {
    private const val PREFIXO = "eu.kanade.tachiyomi.extension."

    /** Ordem = prioridade (PT-BR primeiro). */
    val PACOTES: List<String> = listOf(
        // PT-BR (e multilíngues com PT-BR)
        "all.mangadex",
        "pt.mangalivreto",
        "pt.mangalivre",
        "pt.taiyo",
        "pt.leitordemangas",
        "pt.sssscanlator",
        "pt.randomscan",
        "pt.flowermanga",
        "pt.mangaonline",
        "pt.mangasbrasuka",
        "pt.remangas",
        "pt.huntersscans",
        "pt.tsundokutraducoes",
        "pt.imperiodabritannia",
        "all.mangaplus",
        // EN (MangaFire também tem PT-BR)
        "all.mangafire",
        "en.weebcentral",
        "en.atsumaru",
        "en.asurascans",
        "en.flamecomics",
        "en.mangabuddy",
        "en.mangakakalot",
        "en.toonily",
        "en.mangago",
        "en.kingofshojo",
        "all.webtoons",
        "en.drakescans",
        "en.mangakatana",
        "en.manhuaplus",
    ).map { PREFIXO + it }

    /** Recomendadas que a loja oferece e ainda não estão instaladas, na ordem de [PACOTES]. */
    fun faltando(disponiveis: Collection<String>, instaladas: Collection<String>): List<String> =
        PACOTES.filter { it in disponiveis && it !in instaladas }
}

/**
 * Espera a instalação terminar. O fluxo do instalador é um StateFlow que nunca completa sozinho, então um
 * `collect { }` ficava preso na 1ª extensão (as demais nunca atualizavam). Passou de 3 min ou fluxo vazio = erro.
 */
suspend fun Flow<InstallStep>.aguardarFim(): InstallStep =
    withTimeoutOrNull(3.minutes) { firstOrNull { it.isCompleted() } } ?: InstallStep.Error
// KMK <--

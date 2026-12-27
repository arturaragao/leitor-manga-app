package eu.kanade.tachiyomi.extension

import eu.kanade.tachiyomi.extension.model.Extension
import eu.kanade.tachiyomi.extension.model.InstallStep
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

// KMK -->
/**
 * Artur: extensões recomendadas da loja keiyoushi (avaliação de 25/12/2026, foco PT-BR e EN). Instaladas sozinhas
 * uma vez ([ExtensionManager.instalarRecomendadas]) e de novo pelo menu da aba Extensões.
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
        // Artur (27/12): MangaBuddy virou "MangaK" (mangak.io) na keiyoushi; mesmo pacote e mesmo id de fonte
        // (5020395055978987501), então as obras antigas continuam abrindo e a atualização chega sozinha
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

    /**
     * Artur (26/12): extensões que ele tirou (só para assinantes ou site morto): Yomu Comics (pacote sssscanlator,
     * virou exclusiva para assinantes) e Kagane (saiu da loja, site com erro 521). Não entram nas recomendadas,
     * não são procuradas em "Fontes desta obra"/abrir obra e são desinstaladas uma vez
     * ([ExtensionManager.removerDesativadas]).
     */
    val DESATIVADAS_PACOTES: Set<String> = setOf(PREFIXO + "pt.sssscanlator")
    private val DESATIVADAS_NOMES = setOf("yomu comics", "yomu", "kagane")

    fun desativada(pkgName: String?, nome: String?): Boolean =
        pkgName in DESATIVADAS_PACOTES || nome?.trim()?.lowercase() in DESATIVADAS_NOMES

    /** Ids das fontes das extensões desativadas (pelo pacote ou pelo nome da extensão/fonte). */
    fun idsDesativados(extensoes: Collection<Extension.Installed>): Set<Long> =
        extensoes.flatMap { ext ->
            val toda = desativada(ext.pkgName, ext.name)
            ext.sources.filter { toda || desativada(null, it.name) }.map { it.id }
        }.toSet()

    /** Recomendadas que a loja oferece e ainda não estão instaladas, na ordem de [PACOTES]. */
    fun faltando(disponiveis: Collection<String>, instaladas: Collection<String>): List<String> =
        PACOTES.filter { it in disponiveis && it !in instaladas && it !in DESATIVADAS_PACOTES }
}

/**
 * Espera a instalação terminar. O fluxo do instalador é um StateFlow que nunca completa sozinho, então um
 * `collect { }` ficava preso na 1ª extensão (as demais nunca atualizavam). Passou de 3 min ou fluxo vazio = erro.
 */
suspend fun Flow<InstallStep>.aguardarFim(): InstallStep =
    withTimeoutOrNull(3.minutes) { firstOrNull { it.isCompleted() } } ?: InstallStep.Error
// KMK <--

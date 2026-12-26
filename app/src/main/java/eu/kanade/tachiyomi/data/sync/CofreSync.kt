package eu.kanade.tachiyomi.data.sync

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue
import eu.kanade.tachiyomi.data.library.FonteReserva

// KMK -->
/**
 * Artur: o que fica fora da nuvem é só o que está na aba secreta (cofre): obras das categorias secretas e tudo das
 * extensões secretas. O resto sincroniza, inclusive obras de fontes +18 que não estão no cofre.
 *
 * Lógica pura (sem banco nem Injekt), para dar para testar.
 *
 * @param fontesSecretas ids das fontes das extensões secretas.
 * @param obrasSecretas obras protegidas deste aparelho, como "fonte|url" (ver [chave]).
 * @param categoriasSecretas nomes das categorias secretas deste aparelho.
 */
data class CofreSync(
    val fontesSecretas: Set<Long> = emptySet(),
    val obrasSecretas: Set<String> = emptySet(),
    val categoriasSecretas: Set<String> = emptySet(),
) {

    fun protege(sourceId: Long, url: String): Boolean =
        sourceId in fontesSecretas || chave(sourceId, url) in obrasSecretas

    /** Tira do backup tudo o que é da aba secreta, antes de ele ir para a nuvem (ou de voltar dela). */
    fun limpar(backup: Backup): Backup {
        val ordensSecretas = backup.backupCategories
            .filter { it.name in categoriasSecretas }
            .map { it.order }
            .toSet()
        return backup.copy(
            backupManga = backup.backupManga.filterNot { manga ->
                protege(manga.source, manga.url) || manga.categories.any { it in ordensSecretas }
            },
            backupCategories = backup.backupCategories.filterNot { it.name in categoriasSecretas },
            backupSources = backup.backupSources.filterNot { it.sourceId in fontesSecretas },
            backupPreferences = backup.backupPreferences.mapNotNull { pref ->
                val valor = pref.value
                when {
                    pref.key == CHAVE_STATUS_LEITURA_LOCAL -> null
                    pref.key == CHAVE_FONTE_RESERVA && valor is StringPreferenceValue ->
                        pref.copy(value = StringPreferenceValue(fonteReservaSemCofre(valor.value)))
                    pref.key == CHAVE_STATUS_LEITURA_SYNC && valor is StringSetPreferenceValue ->
                        pref.copy(value = StringSetPreferenceValue(statusSyncSemCofre(valor.value)))
                    else -> pref
                }
            },
            backupSourcePreferences = backup.backupSourcePreferences.filterNot {
                it.sourceKey.removePrefix("source_").toLongOrNull() in fontesSecretas
            },
            backupSavedSearches = backup.backupSavedSearches.filterNot { it.source in fontesSecretas },
            backupFeeds = backup.backupFeeds.filterNot {
                it.source in fontesSecretas || it.savedSearch?.source in fontesSecretas
            },
        )
    }

    /** Fonte reserva sem as obras do cofre (o mapa guarda título e endereço da obra). */
    fun fonteReservaSemCofre(texto: String): String {
        val mapa = FonteReserva.ler(texto)
        val limpo = mapa.filterNot { (chave, reserva) -> reservaProtegida(chave, reserva) }
        return if (limpo.size == mapa.size) texto else FonteReserva.gravar(limpo)
    }

    /** Ao restaurar o que veio da nuvem, as reservas das obras do cofre deste aparelho continuam como estão. */
    fun fonteReservaRestaurada(remoto: String, local: String): String {
        val doCofre = FonteReserva.ler(local).filter { (chave, reserva) -> reservaProtegida(chave, reserva) }
        val daNuvem = FonteReserva.ler(remoto).filterNot { (chave, reserva) -> reservaProtegida(chave, reserva) }
        return FonteReserva.gravar(daNuvem + doCofre)
    }

    /** Status manual sincronizável sem as obras do cofre. */
    fun statusSyncSemCofre(entradas: Set<String>): Set<String> =
        entradas.filterNot { entrada -> chaveProtegida(entrada.substringBeforeLast('|', "")) }.toSet()

    /** Ao restaurar, mantém os status manuais das obras do cofre deste aparelho e traz o resto da nuvem. */
    fun statusSyncRestaurado(remotas: Set<String>, locais: Set<String>): Set<String> {
        val doCofre = locais.filter { entrada -> chaveProtegida(entrada.substringBeforeLast('|', "")) }.toSet()
        val daNuvem = remotas.filterNot { entrada -> chaveProtegida(entrada.substringBeforeLast('|', "")) }.toSet()
        return daNuvem + doCofre
    }

    /** Preferências que vão ser restauradas: mantém a parte do cofre deste aparelho (fonte reserva e status manual). */
    fun prefsParaRestaurar(
        remotas: List<BackupPreference>,
        fonteReservaLocal: String,
        statusLeituraSyncLocal: Set<String> = emptySet(),
    ): List<BackupPreference> = remotas.mapNotNull { pref ->
        val valor = pref.value
        when {
            pref.key == CHAVE_STATUS_LEITURA_LOCAL -> null
            pref.key == CHAVE_FONTE_RESERVA && valor is StringPreferenceValue ->
                pref.copy(value = StringPreferenceValue(fonteReservaRestaurada(valor.value, fonteReservaLocal)))
            pref.key == CHAVE_STATUS_LEITURA_SYNC && valor is StringSetPreferenceValue ->
                pref.copy(
                    value = StringSetPreferenceValue(
                        statusSyncRestaurado(valor.value, statusLeituraSyncLocal),
                    ),
                )
            else -> pref
        }
    }

    private fun chaveProtegida(chave: String): Boolean {
        if (!chave.contains('|')) return false
        val fonte = chave.substringBefore('|').toLongOrNull() ?: return false
        return protege(fonte, chave.substringAfter('|'))
    }

    private fun reservaProtegida(chave: String, reserva: FonteReserva.Reserva): Boolean {
        if (chaveProtegida(chave)) return true
        return protege(reserva.sourceId, reserva.url)
    }

    companion object {
        const val CHAVE_FONTE_RESERVA = "artur_fonte_reserva"
        const val CHAVE_STATUS_LEITURA_LOCAL = "artur_status_leitura"
        const val CHAVE_STATUS_LEITURA_SYNC = "artur_status_leitura_sync"

        fun chave(sourceId: Long, url: String): String = "$sourceId|$url"
    }
}
// KMK <--

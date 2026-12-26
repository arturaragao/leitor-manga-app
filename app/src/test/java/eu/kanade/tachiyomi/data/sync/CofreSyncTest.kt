package eu.kanade.tachiyomi.data.sync

import eu.kanade.tachiyomi.data.backup.models.Backup
import eu.kanade.tachiyomi.data.backup.models.BackupCategory
import eu.kanade.tachiyomi.data.backup.models.BackupFeed
import eu.kanade.tachiyomi.data.backup.models.BackupManga
import eu.kanade.tachiyomi.data.backup.models.BackupPreference
import eu.kanade.tachiyomi.data.backup.models.BackupSavedSearch
import eu.kanade.tachiyomi.data.backup.models.BackupSource
import eu.kanade.tachiyomi.data.backup.models.BackupSourcePreferences
import eu.kanade.tachiyomi.data.backup.models.StringPreferenceValue
import eu.kanade.tachiyomi.data.backup.models.StringSetPreferenceValue
import eu.kanade.tachiyomi.data.library.FonteReserva
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

// KMK -->
class CofreSyncTest {

    private val fonteSecreta = 99L
    private val fonteComum = 1L
    private val fonteMais18ForaDoCofre = 2L

    private val cofre = CofreSync(
        fontesSecretas = setOf(fonteSecreta),
        obrasSecretas = setOf(CofreSync.chave(fonteComum, "/secreta")),
        categoriasSecretas = setOf("Cofre"),
    )

    private fun manga(source: Long, url: String, categories: List<Long> = emptyList()) =
        BackupManga(source = source, url = url, title = url).apply { this.categories = categories }

    private fun reserva(vararg pares: Pair<String, FonteReserva.Reserva>) =
        FonteReserva.gravar(mapOf(*pares))

    @Test
    fun `only the secret tab stays out, 18+ sources outside the vault sync`() {
        val backup = Backup(
            backupManga = listOf(
                manga(fonteComum, "/comum", listOf(1)),
                manga(fonteMais18ForaDoCofre, "/mais18", listOf(1)),
                manga(fonteComum, "/secreta"),
                manga(fonteSecreta, "/da-extensao-secreta"),
                // Came from another device inside a category that is secret here
                manga(fonteComum, "/outra", listOf(2)),
            ),
            backupCategories = listOf(BackupCategory(name = "Lendo", order = 1), BackupCategory(name = "Cofre", order = 2)),
        )

        val limpo = cofre.limpar(backup)

        limpo.backupManga.map { it.url } shouldContainExactly listOf("/comum", "/mais18")
        limpo.backupCategories.map { it.name } shouldContainExactly listOf("Lendo")
    }

    @Test
    fun `sources, source settings, saved searches and feeds of secret extensions stay out`() {
        val busca = BackupSavedSearch(name = "x", source = fonteSecreta)
        val backup = Backup(
            backupManga = emptyList(),
            backupSources = listOf(BackupSource("A", fonteComum), BackupSource("S", fonteSecreta)),
            backupSourcePreferences = listOf(
                BackupSourcePreferences("source_$fonteComum", emptyList()),
                BackupSourcePreferences("source_$fonteSecreta", emptyList()),
            ),
            backupSavedSearches = listOf(busca, BackupSavedSearch(name = "y", source = fonteComum)),
            backupFeeds = listOf(
                BackupFeed(source = fonteComum),
                BackupFeed(source = fonteSecreta),
                BackupFeed(source = fonteComum, savedSearch = busca),
            ),
        )

        val limpo = cofre.limpar(backup)

        limpo.backupSources.map { it.sourceId } shouldContainExactly listOf(fonteComum)
        limpo.backupSourcePreferences.map { it.sourceKey } shouldContainExactly listOf("source_$fonteComum")
        limpo.backupSavedSearches.map { it.name } shouldContainExactly listOf("y")
        limpo.backupFeeds shouldContainExactly listOf(BackupFeed(source = fonteComum))
    }

    @Test
    fun `fallback source map loses vault entries on upload and keeps them on restore`() {
        val comum = CofreSync.chave(fonteComum, "/comum") to FonteReserva.Reserva(fonteComum, "/r1", "Comum")
        val secreta = CofreSync.chave(fonteComum, "/secreta") to FonteReserva.Reserva(fonteComum, "/r2", "Secreta")
        val local = reserva(comum, secreta)

        val enviado = Backup(
            backupManga = emptyList(),
            backupPreferences = listOf(BackupPreference(CofreSync.CHAVE_FONTE_RESERVA, StringPreferenceValue(local))),
        ).let { cofre.limpar(it) }
        val valorEnviado = (enviado.backupPreferences.single().value as StringPreferenceValue).value
        FonteReserva.ler(valorEnviado).keys shouldBe setOf(comum.first)

        // The cloud only has the common entry, maybe edited on the other device
        val remoto = reserva(comum.first to FonteReserva.Reserva(fonteComum, "/r3", "Comum"))
        val restaurado = cofre.prefsParaRestaurar(
            listOf(BackupPreference(CofreSync.CHAVE_FONTE_RESERVA, StringPreferenceValue(remoto))),
            local,
        )
        val mapa = FonteReserva.ler((restaurado.single().value as StringPreferenceValue).value)
        mapa[comum.first]?.url shouldBe "/r3"
        mapa[secreta.first]?.url shouldBe "/r2"
    }

    @Test
    fun `nothing is protected with an empty vault`() {
        val backup = Backup(backupManga = listOf(manga(fonteSecreta, "/a"), manga(fonteComum, "/b")))
        CofreSync().limpar(backup).backupManga.size shouldBe 2
    }

    @Test
    fun `manual reading status drops local ids and keeps vault entries only locally`() {
        val comumSync = "${CofreSync.chave(fonteComum, "/comum")}|CONCLUIDO"
        val secretaSync = "${CofreSync.chave(fonteComum, "/secreta")}|PAUSA"
        val remotoSync = "${CofreSync.chave(fonteComum, "/comum")}|LENDO"
        val backup = Backup(
            backupManga = emptyList(),
            backupPreferences = listOf(
                BackupPreference(CofreSync.CHAVE_STATUS_LEITURA_LOCAL, StringSetPreferenceValue(setOf("1:CONCLUIDO"))),
                BackupPreference(CofreSync.CHAVE_STATUS_LEITURA_SYNC, StringSetPreferenceValue(setOf(comumSync, secretaSync))),
            ),
        )
        val limpo = cofre.limpar(backup)
        limpo.backupPreferences.map { it.key } shouldContainExactly listOf(CofreSync.CHAVE_STATUS_LEITURA_SYNC)
        (limpo.backupPreferences.single().value as StringSetPreferenceValue).value shouldBe setOf(comumSync)

        val restaurado = cofre.prefsParaRestaurar(
            listOf(
                BackupPreference(CofreSync.CHAVE_STATUS_LEITURA_LOCAL, StringSetPreferenceValue(setOf("9:PAUSA"))),
                BackupPreference(CofreSync.CHAVE_STATUS_LEITURA_SYNC, StringSetPreferenceValue(setOf(remotoSync))),
            ),
            fonteReservaLocal = "",
            statusLeituraSyncLocal = setOf(comumSync, secretaSync),
        )
        restaurado.map { it.key } shouldContainExactly listOf(CofreSync.CHAVE_STATUS_LEITURA_SYNC)
        (restaurado.single().value as StringSetPreferenceValue).value shouldBe setOf(remotoSync, secretaSync)
    }
}
// KMK <--

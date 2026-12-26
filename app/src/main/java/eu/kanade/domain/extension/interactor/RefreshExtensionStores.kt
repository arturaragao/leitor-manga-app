package eu.kanade.domain.extension.interactor

import eu.kanade.domain.source.service.SourcePreferences
import mihon.domain.extension.interactor.UpdateExtensionStores
import mihon.domain.extension.model.ChangedExtensionStore
import mihon.domain.extension.model.remapIndexUrls
import mihon.domain.extension.repository.ExtensionStoreRepository
import tachiyomi.core.common.preference.getAndSet

/**
 * Refreshes the saved extension stores.
 *
 * A refresh can move a store to a new index URL (e.g. a legacy `repo.json` that now points to an
 * `index_v2`). Disabled stores are saved by URL, so they are moved along to stay disabled.
 */
class RefreshExtensionStores(
    private val updateExtensionStores: UpdateExtensionStores,
    private val sourcePreferences: SourcePreferences,
) {
    /**
     * @return the enabled stores that weren't refreshed because their URL now serves another store.
     * Disabled stores are left out: nothing is fetched from them, so the user doesn't need to act.
     */
    suspend operator fun invoke(): List<ChangedExtensionStore> {
        val refresh = updateExtensionStores()
        if (refresh.renamed.isNotEmpty()) {
            sourcePreferences.disabledRepos().getAndSet { it.remapIndexUrls(refresh.renamed) }
        }
        // A store that isn't refreshed keeps its URL, so the disabled list doesn't need remapping for it
        val disabledRepos = sourcePreferences.disabledRepos().get()
        return refresh.changed.filterNot { it.store.indexUrl in disabledRepos }
    }
}

// Artur -->
/** URL que o keiyoushi serve hoje (o index.min.json/repo.json antigos deram 404). */
const val KEIYOUSHI_URL = "https://github.com/keiyoushi/extensions/raw/repo/index.pb"

private val KEIYOUSHI_ANTIGAS = Regex(
    """^https://(?:raw\.githubusercontent\.com|github\.com)/keiyoushi/extensions/(?:raw/)?repo/(?:index\.min\.json|repo\.json|index\.json)$""",
    RegexOption.IGNORE_CASE,
)

/** [KEIYOUSHI_URL] se [indexUrl] é uma URL antiga do keiyoushi; senão null. */
fun keiyoushiUrlAtual(indexUrl: String): String? = KEIYOUSHI_URL.takeIf { KEIYOUSHI_ANTIGAS.matches(indexUrl) }

/**
 * Migração única: loja keiyoushi salva com URL antiga passa para [KEIYOUSHI_URL] (a antiga nunca se recupera sozinha
 * no refresh porque a URL deu 404). Mantém a loja desativada se estava. Só marca como feita se tudo deu certo.
 */
class MigrateKeiyoushiStore(
    private val repository: ExtensionStoreRepository,
    private val sourcePreferences: SourcePreferences,
) {
    suspend operator fun invoke() {
        val feito = sourcePreferences.keiyoushiUrlMigrada()
        if (feito.get()) return
        val salvas = repository.getAll().map { it.indexUrl }
        val trocas = salvas.mapNotNull { velha -> keiyoushiUrlAtual(velha)?.let { velha to it } }.toMap()
        var ok = true
        for ((velha, nova) in trocas) {
            if (nova !in salvas && repository.insert(nova).isFailure) {
                ok = false
                continue
            }
            repository.remove(velha)
        }
        if (trocas.isNotEmpty()) sourcePreferences.disabledRepos().getAndSet { it.remapIndexUrls(trocas) }
        if (ok) feito.set(true)
    }
}
// Artur <--

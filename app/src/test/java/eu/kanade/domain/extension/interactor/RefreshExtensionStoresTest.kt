package eu.kanade.domain.extension.interactor

import eu.kanade.domain.source.service.SourcePreferences
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import mihon.domain.extension.interactor.UpdateExtensionStores
import mihon.domain.extension.model.ChangedExtensionStore
import mihon.domain.extension.model.ExtensionStore
import mihon.domain.extension.model.ExtensionStoresRefresh
import mihon.domain.extension.repository.ExtensionStoreRepository
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.InMemoryPreferenceStore.InMemoryPreference

class RefreshExtensionStoresTest {

    private val disabledRepos = InMemoryPreference<Set<String>>("disabled_repos", null, emptySet())
    private val sourcePreferences = mockk<SourcePreferences> {
        every { disabledRepos() } returns this@RefreshExtensionStoresTest.disabledRepos
    }
    private val updateExtensionStores = mockk<UpdateExtensionStores>()
    private val refreshExtensionStores = RefreshExtensionStores(updateExtensionStores, sourcePreferences)

    @Test
    fun `moves disabled stores to their new URL`() = runBlocking<Unit> {
        disabledRepos.set(setOf(KEI_OLD, OTHER))
        coEvery { updateExtensionStores() } returns ExtensionStoresRefresh(renamed = mapOf(KEI_OLD to KEI_NEW))

        refreshExtensionStores() shouldBe emptyList()
        disabledRepos.get() shouldBe setOf(KEI_NEW, OTHER)
    }

    @Test
    fun `reports changed stores only if they are enabled`() = runBlocking<Unit> {
        disabledRepos.set(setOf(OTHER))
        val enabled = ChangedExtensionStore(store(YU), servedName = "Keiyoushi")
        val disabled = ChangedExtensionStore(store(OTHER), servedName = "Someone else")
        coEvery { updateExtensionStores() } returns ExtensionStoresRefresh(changed = listOf(enabled, disabled))

        refreshExtensionStores() shouldContainExactly listOf(enabled)
        disabledRepos.get() shouldBe setOf(OTHER)
    }

    @Test
    fun `reconhece as URLs antigas do keiyoushi e ignora as outras`() {
        keiyoushiUrlAtual("https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.min.json") shouldBe KEI_NEW
        keiyoushiUrlAtual(KEI_OLD) shouldBe KEI_NEW
        keiyoushiUrlAtual(KEI_NEW) shouldBe null
        keiyoushiUrlAtual(YU) shouldBe null
    }

    @Test
    fun `migra a loja keiyoushi antiga mantendo-a desativada e so uma vez`() = runBlocking<Unit> {
        val feito = InMemoryPreference<Boolean>("feito", null, false)
        val prefs = mockk<SourcePreferences> {
            every { disabledRepos() } returns this@RefreshExtensionStoresTest.disabledRepos
            every { keiyoushiUrlMigrada() } returns feito
        }
        val repo = mockk<ExtensionStoreRepository>(relaxed = true)
        coEvery { repo.getAll() } returns listOf(store(KEI_OLD), store(OTHER))
        coEvery { repo.insert(KEI_NEW) } returns Result.success(Unit)
        disabledRepos.set(setOf(KEI_OLD, OTHER))

        MigrateKeiyoushiStore(repo, prefs)()

        coVerify { repo.insert(KEI_NEW) }
        coVerify { repo.remove(KEI_OLD) }
        disabledRepos.get() shouldBe setOf(KEI_NEW, OTHER)
        feito.get() shouldBe true

        MigrateKeiyoushiStore(repo, prefs)()
        coVerify(exactly = 1) { repo.insert(KEI_NEW) }
    }

    private fun store(indexUrl: String) = ExtensionStore(
        indexUrl = indexUrl,
        name = indexUrl,
        badgeLabel = indexUrl,
        signingKey = "key",
        contact = ExtensionStore.Contact(website = indexUrl, discord = null),
        isLegacy = false,
        extensionListUrl = null,
    )

    private companion object {
        const val KEI_OLD = "https://raw.githubusercontent.com/keiyoushi/extensions/repo/repo.json"
        const val KEI_NEW = "https://github.com/keiyoushi/extensions/raw/repo/index.pb"
        const val YU = "https://github.com/yuzono/manga-repo/raw/repo/index.pb"
        const val OTHER = "https://example.org/index.pb"
    }
}

package eu.kanade.tachiyomi.ui.security

import android.content.Context
import android.content.ContextWrapper
import androidx.fragment.app.FragmentActivity
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.util.system.AuthenticatorUtil
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.manga.interactor.GetLibraryManga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
object SecretVaultManager {

    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    private val _requiresReauth = MutableStateFlow(false)
    val requiresReauth: StateFlow<Boolean> = _requiresReauth.asStateFlow()

    @Volatile
    private var reauthCancelled = false

    fun unlock() {
        _isUnlocked.value = true
        _requiresReauth.value = false
        reauthCancelled = false
    }

    fun lock() {
        _isUnlocked.value = false
        _requiresReauth.value = false
        reauthCancelled = false
    }

    fun confirmReauth() {
        _requiresReauth.value = false
        reauthCancelled = false
    }

    fun cancelReauth() {
        lock()
        reauthCancelled = true
    }

    fun consumeReauthCancelled(): Boolean {
        val wasCancelled = reauthCancelled
        reauthCancelled = false
        return wasCancelled
    }

    fun onApplicationStopped() {
        if (!AuthenticatorUtil.isAuthenticating && _isUnlocked.value) {
            _requiresReauth.value = true
        }
    }

    fun getSecretSourceIds(
        secretExtensionPkgs: Set<String>,
        extensionManager: ExtensionManager = Injekt.get(),
    ): Set<Long> {
        if (secretExtensionPkgs.isEmpty()) return emptySet()
        return extensionManager.installedExtensionsFlow.value
            .asSequence()
            .filter { it.pkgName in secretExtensionPkgs }
            .flatMap { ext -> ext.sources.asSequence().map { it.id } }
            .toSet()
    }

    /**
     * Extensões "secretas": as marcadas manualmente ∪ as instaladas cujas obras da biblioteca
     * estão TODAS em categorias secretas (com pelo menos 1 obra).
     * [libraryManga] = pares (sourceId, categoryIds).
     */
    fun computeSecretExtensionPkgs(
        markedPkgs: Set<String>,
        secretCategoryIds: Set<Long>,
        libraryManga: List<Pair<Long, List<Long>>>,
        pkgSourceIds: Map<String, Set<Long>>,
    ): Set<String> {
        if (secretCategoryIds.isEmpty()) return markedPkgs
        val bySource = libraryManga.groupBy({ it.first }, { it.second })
        val auto = pkgSourceIds.filter { (_, ids) ->
            val mangas = ids.flatMap { bySource[it].orEmpty() }
            mangas.isNotEmpty() && mangas.all { cats -> cats.any { it in secretCategoryIds } }
        }.keys
        return markedPkgs + auto
    }

    suspend fun getSecretExtensionPkgs(
        securityPreferences: SecurityPreferences = Injekt.get(),
        getLibraryManga: GetLibraryManga = Injekt.get(),
        extensionManager: ExtensionManager = Injekt.get(),
    ): Set<String> {
        val marked = securityPreferences.secretExtensions().get()
        val secretCategoryIds = securityPreferences.secretCategories().get()
            .mapNotNull { it.toLongOrNull() }.toSet()
        if (secretCategoryIds.isEmpty()) return marked
        return computeSecretExtensionPkgs(
            marked,
            secretCategoryIds,
            getLibraryManga.await().map { it.manga.source to it.categories },
            extensionManager.installedExtensionsFlow.value.associate { ext ->
                ext.pkgName to ext.sources.map { it.id }.toSet()
            },
        )
    }

    fun isProtected(
        sourceId: Long,
        categoryIds: Collection<Long>,
        secretCategoryIds: Set<Long>,
        secretSourceIds: Set<Long>,
    ): Boolean {
        if (sourceId in secretSourceIds) return true
        return categoryIds.any { it in secretCategoryIds }
    }

    suspend fun isProtectedManga(
        mangaId: Long,
        sourceId: Long,
        securityPreferences: SecurityPreferences = Injekt.get(),
        getCategories: GetCategories = Injekt.get(),
        extensionManager: ExtensionManager = Injekt.get(),
    ): Boolean {
        val secretExtensionPkgs = securityPreferences.secretExtensions().get()
        if (secretExtensionPkgs.isNotEmpty() &&
            sourceId in getSecretSourceIds(secretExtensionPkgs, extensionManager)
        ) {
            return true
        }
        val secretCategoryIds = securityPreferences.secretCategories().get()
            .mapNotNull { it.toLongOrNull() }
            .toSet()
        if (secretCategoryIds.isEmpty()) return false
        return getCategories.await(mangaId).any { it.id in secretCategoryIds }
    }
}

tailrec fun Context.findFragmentActivity(): FragmentActivity? = when (this) {
    is FragmentActivity -> this
    is ContextWrapper -> baseContext.findFragmentActivity()
    else -> null
}
// KMK <--

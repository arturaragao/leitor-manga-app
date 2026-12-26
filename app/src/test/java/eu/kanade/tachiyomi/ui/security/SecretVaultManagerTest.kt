package eu.kanade.tachiyomi.ui.security

import eu.kanade.tachiyomi.util.system.AuthenticatorUtil
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

// KMK -->
class SecretVaultManagerTest {

    @AfterEach
    fun tearDown() {
        AuthenticatorUtil.isAuthenticating = false
        SecretVaultManager.lock()
    }

    @Test
    fun `isProtected returns true for secret category`() {
        SecretVaultManager.isProtected(
            sourceId = 10L,
            categoryIds = listOf(1L, 5L),
            secretCategoryIds = setOf(5L),
            secretSourceIds = emptySet(),
        ) shouldBe true
    }

    @Test
    fun `isProtected returns true for secret extension source`() {
        SecretVaultManager.isProtected(
            sourceId = 99L,
            categoryIds = listOf(1L),
            secretCategoryIds = emptySet(),
            secretSourceIds = setOf(99L),
        ) shouldBe true
    }

    @Test
    fun `isProtected returns false when neither category nor source is secret`() {
        SecretVaultManager.isProtected(
            sourceId = 99L,
            categoryIds = listOf(1L),
            secretCategoryIds = setOf(5L),
            secretSourceIds = setOf(42L),
        ) shouldBe false
    }

    @Test
    fun `unlock and lock update state`() {
        SecretVaultManager.isUnlocked.value shouldBe false
        SecretVaultManager.unlock()
        SecretVaultManager.isUnlocked.value shouldBe true
        SecretVaultManager.lock()
        SecretVaultManager.isUnlocked.value shouldBe false
    }

    @Test
    fun `onApplicationStopped sets requiresReauth without locking when unlocked`() {
        SecretVaultManager.unlock()
        AuthenticatorUtil.isAuthenticating = true
        SecretVaultManager.onApplicationStopped()
        SecretVaultManager.isUnlocked.value shouldBe true
        SecretVaultManager.requiresReauth.value shouldBe false

        AuthenticatorUtil.isAuthenticating = false
        SecretVaultManager.onApplicationStopped()
        SecretVaultManager.isUnlocked.value shouldBe true
        SecretVaultManager.requiresReauth.value shouldBe true

        SecretVaultManager.confirmReauth()
        SecretVaultManager.isUnlocked.value shouldBe true
        SecretVaultManager.requiresReauth.value shouldBe false

        SecretVaultManager.onApplicationStopped()
        SecretVaultManager.requiresReauth.value shouldBe true
        SecretVaultManager.lock()
        SecretVaultManager.isUnlocked.value shouldBe false
        SecretVaultManager.requiresReauth.value shouldBe false
    }

    @Test
    fun `cancelReauth locks vault and sets one-shot cancelled flag`() {
        SecretVaultManager.unlock()
        SecretVaultManager.onApplicationStopped()
        SecretVaultManager.cancelReauth()

        SecretVaultManager.isUnlocked.value shouldBe false
        SecretVaultManager.requiresReauth.value shouldBe false
        SecretVaultManager.consumeReauthCancelled() shouldBe true
        SecretVaultManager.consumeReauthCancelled() shouldBe false

        SecretVaultManager.cancelReauth()
        SecretVaultManager.unlock()
        SecretVaultManager.consumeReauthCancelled() shouldBe false
    }

    @Test
    fun `computeSecretExtensionPkgs une marcadas e extensoes so com obras em categorias secretas`() {
        val pkgs = mapOf("a" to setOf(1L), "b" to setOf(2L), "c" to setOf(3L), "d" to setOf(4L))
        val library = listOf(
            1L to listOf(10L), // a: toda secreta
            2L to listOf(10L),
            2L to listOf(20L), // b: mista
            // c: sem obras
        )
        SecretVaultManager.computeSecretExtensionPkgs(
            markedPkgs = setOf("d"),
            secretCategoryIds = setOf(10L),
            libraryManga = library,
            pkgSourceIds = pkgs,
        ) shouldBe setOf("a", "d")
    }

    @Test
    fun `computeSecretExtensionPkgs sem categorias secretas devolve so as marcadas`() {
        SecretVaultManager.computeSecretExtensionPkgs(
            setOf("x"),
            emptySet(),
            listOf(1L to listOf(10L)),
            mapOf("a" to setOf(1L)),
        ) shouldBe setOf("x")
    }
}
// KMK <--

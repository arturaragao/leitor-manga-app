package eu.kanade.tachiyomi.data.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.domain.history.interactor.GetNextChapters
import tachiyomi.domain.manga.interactor.GetLibraryManga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.TimeUnit

// KMK -->
/**
 * Artur: deixa sempre baixados os próximos [QUANTOS] capítulos não lidos de cada obra da biblioteca que está sendo
 * lida (já tem capítulo lido e ainda tem não lidos). Roda de 6 em 6 h e ao abrir o app. Ao ler, o leitor já baixa o
 * seguinte (autoDownloadWhileReading = 5) e apaga o lido (removeAfterMarkedAsRead). Obras secretas ficam de fora:
 * a notificação de download mostraria o título sem a digital.
 */
class ProximosCapitulosJob(context: Context, workerParams: WorkerParameters) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            if (!ativo().get()) return Result.success()
            baixar()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            xLogE("Pré-download dos próximos capítulos falhou", e)
            Result.retry()
        }
    }

    private suspend fun baixar() {
        val security = Injekt.get<SecurityPreferences>()
        val categoriasSecretas = security.secretCategories().get().mapNotNull { it.toLongOrNull() }.toSet()
        val fontesSecretas = SecretVaultManager.getSecretSourceIds(SecretVaultManager.getSecretExtensionPkgs())
        val getNextChapters = Injekt.get<GetNextChapters>()
        val downloadManager = Injekt.get<DownloadManager>()
        var enfileirou = false
        Injekt.get<GetLibraryManga>().await()
            .filter { it.hasStarted && it.unreadCount > 0 }
            .filterNot {
                SecretVaultManager.isProtected(it.manga.source, it.categories, categoriasSecretas, fontesSecretas)
            }
            .sortedByDescending { it.lastRead }
            .forEach { item ->
                val manga = item.manga
                val faltam = getNextChapters.await(manga.id, onlyUnread = true)
                    .take(QUANTOS)
                    .filterNot {
                        downloadManager.isChapterDownloaded(it.name, it.scanlator, it.url, manga.ogTitle, manga.source)
                    }
                if (faltam.isNotEmpty()) {
                    downloadManager.downloadChapters(manga, faltam, autoStart = false)
                    enfileirou = true
                }
            }
        if (enfileirou) downloadManager.startDownloads()
    }

    companion object {
        private const val TAG = "ProximosCapitulosJob"
        private const val TAG_AGORA = "ProximosCapitulosJobAgora"
        const val QUANTOS = 5

        fun ativo() = Injekt.get<PreferenceStore>().getBoolean("artur_baixar_proximos", true)

        private fun restricoes() = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .setRequiresStorageNotLow(true)
            .build()

        fun setupTask(context: Context, enabled: Boolean = ativo().get()) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelAllWorkByTag(TAG)
                return
            }
            val request = PeriodicWorkRequestBuilder<ProximosCapitulosJob>(6, TimeUnit.HOURS, 1, TimeUnit.HOURS)
                .addTag(TAG)
                .setConstraints(restricoes())
                .build()
            wm.enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        /** Uma rodada já (ao abrir o app e depois da atualização da biblioteca). */
        fun runNow(context: Context) {
            if (!ativo().get()) return
            val request = OneTimeWorkRequestBuilder<ProximosCapitulosJob>()
                .addTag(TAG_AGORA)
                .setConstraints(restricoes())
                .setInitialDelay(30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(TAG_AGORA, ExistingWorkPolicy.KEEP, request)
        }
    }
}
// KMK <--

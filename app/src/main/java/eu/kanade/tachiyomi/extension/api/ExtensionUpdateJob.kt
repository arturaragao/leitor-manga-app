package eu.kanade.tachiyomi.extension.api

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.ExtensionManager
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.TimeUnit

// KMK -->
/**
 * Atualização automática de extensões (Onda 4; de hora em hora desde 26/12, com rede). Com o instalador privado
 * (padrão do fork desde 25/12) ou Shizuku instala as atualizações sem confirmação; com os instaladores padrão só
 * avisa (notificação do próprio checkForUpdates).
 */
class ExtensionUpdateJob(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result = coroutineScope {
        try {
            if (!Injekt.get<SourcePreferences>().autoUpdateExtensions().get()) {
                cancelTask(context)
                return@coroutineScope Result.success()
            }
            val manager = Injekt.get<ExtensionManager>()
            if (manager.instaladorSilencioso()) {
                // Artur: carrega a lista da loja no gerenciador (sem ela o update vinha vazio e falhava calado),
                // que instala sozinho tudo que tiver atualização; espera terminar antes de encerrar o job.
                manager.findAvailableExtensions(avisarErro = false)
                manager.aguardarAtualizacaoAutomatica()
            } else {
                // Instaladores padrão: só avisa (notificação do próprio checkForUpdates)
                ExtensionApi().checkForUpdates(context)
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            xLogE("Unable to check extension updates", e)
            Result.failure()
        }
    }

    companion object {
        private const val TAG = "ExtensionUpdateJob"

        fun setupTask(context: Context, enabled: Boolean = Injekt.get<SourcePreferences>().autoUpdateExtensions().get()) {
            if (!enabled) {
                cancelTask(context)
                return
            }
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<ExtensionUpdateJob>(1, TimeUnit.HOURS, 15, TimeUnit.MINUTES)
                .addTag(TAG)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun cancelTask(context: Context) {
            WorkManager.getInstance(context).cancelAllWorkByTag(TAG)
        }
    }
}
// KMK <--

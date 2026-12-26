package eu.kanade.tachiyomi.data.library

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import eu.kanade.tachiyomi.util.system.notify
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.library.service.LibraryPreferences
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.time.LocalDate
import java.util.concurrent.TimeUnit

// KMK -->
/**
 * Uma vez por dia avisa das obras da biblioteca paradas há N dias com capítulos não lidos (uma notificação
 * agrupada no máximo por dia; obras/categorias/extensões secretas nunca entram, com o cofre aberto ou não).
 */
class ObraParadaJob(private val context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        return try {
            verificar()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            xLogE("Lembrete de obra parada falhou", e)
            Result.failure()
        }
    }

    private suspend fun verificar() {
        val prefs = Injekt.get<LibraryPreferences>()
        if (!prefs.lembreteObraParada().get()) return
        val hoje = LocalDate.now().toEpochDay()
        if (prefs.lembreteObraParadaUltimoDia().get() == hoje) return
        val dias = prefs.lembreteObraParadaDias().get()
        val security = Injekt.get<SecurityPreferences>()
        val categoriasSecretas = security.secretCategories().get().mapNotNull { it.toLongOrNull() }.toSet()
        val fontesSecretas = SecretVaultManager.getSecretSourceIds(SecretVaultManager.getSecretExtensionPkgs())
        val itens = Injekt.get<GetLibraryManga>().await().map {
            ObraParada.Candidata(
                id = it.id,
                titulo = it.manga.title,
                ultimaLeitura = it.lastRead,
                naoLidos = it.unreadCount,
                protegida = SecretVaultManager.isProtected(
                    it.manga.source,
                    it.categories,
                    categoriasSecretas,
                    fontesSecretas,
                ),
            )
        }
        val agora = System.currentTimeMillis()
        val avisos = ObraParada.lerAvisos(prefs.lembreteObraParadaAvisos().get())
        val escolhidas = ObraParada.selecionar(itens, agora, dias, avisos, hoje)
        prefs.lembreteObraParadaUltimoDia().set(hoje)
        if (escolhidas.isEmpty()) return
        notificar(escolhidas, agora, security.hideNotificationContent().get())
        prefs.lembreteObraParadaAvisos().set(ObraParada.gravarAvisos(avisos, escolhidas.map { it.id }, hoje, dias))
    }

    private fun notificar(obras: List<ObraParada.Candidata>, agora: Long, esconder: Boolean) {
        val primeira = obras.first()
        val titulo = when {
            esconder -> context.stringResource(KMR.strings.obra_parada_titulo_oculto)
            obras.size == 1 -> context.stringResource(
                KMR.strings.obra_parada_titulo_uma,
                ObraParada.diasParada(agora, primeira.ultimaLeitura),
                primeira.titulo,
            )
            else -> context.stringResource(KMR.strings.obra_parada_titulo_varias, obras.size)
        }
        val texto = if (obras.size == 1) {
            context.stringResource(KMR.strings.obra_parada_texto_uma, primeira.naoLidos)
        } else {
            context.stringResource(KMR.strings.obra_parada_texto_varias)
        }
        val intent = if (obras.size == 1) {
            NotificationReceiver.openEntryPendingActivity(context, primeira.id)
        } else {
            PendingIntent.getActivity(
                context,
                Notifications.ID_OBRA_PARADA,
                Intent(context, MainActivity::class.java)
                    .setAction(Constants.SHORTCUT_LIBRARY)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        context.notify(Notifications.ID_OBRA_PARADA, Notifications.CHANNEL_NEW_CHAPTERS) {
            setContentTitle(titulo)
            setContentText(texto)
            setSmallIcon(R.drawable.ic_komikku)
            setColor(ContextCompat.getColor(context, R.color.ic_launcher))
            setAutoCancel(true)
            setContentIntent(intent)
            if (obras.size > 1 && !esconder) {
                setStyle(
                    NotificationCompat.InboxStyle().also { estilo ->
                        obras.forEach { o ->
                            estilo.addLine(
                                context.stringResource(
                                    KMR.strings.obra_parada_linha,
                                    o.titulo,
                                    ObraParada.diasParada(agora, o.ultimaLeitura),
                                    o.naoLidos,
                                ),
                            )
                        }
                    },
                )
            }
        }
    }

    companion object {
        private const val TAG = "ObraParadaJob"

        fun setupTask(
            context: Context,
            enabled: Boolean = Injekt.get<LibraryPreferences>().lembreteObraParada().get(),
        ) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(TAG)
                return
            }
            val request = PeriodicWorkRequestBuilder<ObraParadaJob>(1, TimeUnit.DAYS, 2, TimeUnit.HOURS)
                .addTag(TAG)
                .build()
            wm.enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
// KMK <--

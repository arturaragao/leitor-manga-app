package eu.kanade.tachiyomi.data.library

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import eu.kanade.tachiyomi.R
import eu.kanade.tachiyomi.core.security.SecurityPreferences
import eu.kanade.tachiyomi.data.notification.NotificationReceiver
import eu.kanade.tachiyomi.data.notification.Notifications
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.ui.main.MainActivity
import eu.kanade.tachiyomi.util.system.notify
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.core.common.Constants
import tachiyomi.core.common.i18n.stringResource
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.i18n.kmk.KMR
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/**
 * Parte automática da fonte reserva: depois da atualização da biblioteca, para cada obra cuja fonte principal
 * falhou e que tem reserva, só LÊ a lista de capítulos da reserva (nada é gravado na obra principal nem trocado
 * sozinho). Se a reserva responde, uma notificação agrupada oferece abrir a obra pela reserva.
 */
object FonteReservaAviso {

    private const val MAX_OBRAS = 10
    private const val TEMPO_LIMITE_MS = 20_000L

    suspend fun verificar(context: Context, falhas: List<Manga>) {
        // Artur: obra da aba secreta nunca entra no aviso (título e fonte apareceriam sem a digital)
        val comReserva = falhas
            .filterNot {
                runCatching {
                    eu.kanade.tachiyomi.ui.security.SecretVaultManager.isProtectedManga(it.id, it.source)
                }.getOrDefault(true)
            }
            .mapNotNull { m -> FonteReserva.de(m.source, m.url)?.let { m to it } }
            .take(MAX_OBRAS)
        if (comReserva.isEmpty()) return
        val sourceManager = Injekt.get<SourceManager>()
        val vivas = comReserva.mapNotNull { (manga, reserva) ->
            try {
                val fonte = sourceManager.get(reserva.sourceId) ?: return@mapNotNull null
                val sManga = SManga.create().apply {
                    url = reserva.url
                    title = reserva.titulo
                }
                val capitulos = withTimeoutOrNull(TEMPO_LIMITE_MS) {
                    fonte.getMangaUpdate(sManga, emptyList(), fetchDetails = false, fetchChapters = true).chapters
                }
                if (capitulos.isNullOrEmpty()) null else Triple(manga, reserva, capitulos.size)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                xLogE("Fonte reserva da obra ${manga.id} também falhou", e)
                null
            }
        }
        if (vivas.isEmpty()) return
        val esconder = Injekt.get<SecurityPreferences>().hideNotificationContent().get()
        val (manga, reserva, total) = vivas.first()
        val titulo = if (vivas.size == 1 && !esconder) {
            context.stringResource(KMR.strings.fonte_reserva_aviso_uma, manga.title)
        } else {
            context.stringResource(KMR.strings.fonte_reserva_aviso_varias, vivas.size)
        }
        val texto = if (vivas.size == 1) {
            val nomeFonte = Injekt.get<SourceManager>().getOrStub(reserva.sourceId).name
            context.stringResource(KMR.strings.fonte_reserva_aviso_texto, nomeFonte, total)
        } else {
            context.stringResource(KMR.strings.fonte_reserva_aviso_texto_varias)
        }
        val intent = if (vivas.size == 1) {
            NotificationReceiver.openEntryPendingActivity(context, FonteReserva.idLocal(reserva))
        } else {
            PendingIntent.getActivity(
                context,
                Notifications.ID_FONTE_RESERVA,
                Intent(context, MainActivity::class.java)
                    .setAction(Constants.SHORTCUT_LIBRARY_UPDATE_ERRORS)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        context.notify(Notifications.ID_FONTE_RESERVA, Notifications.CHANNEL_LIBRARY_ERROR) {
            setContentTitle(titulo)
            setContentText(texto)
            setSmallIcon(R.drawable.ic_komikku)
            setColor(ContextCompat.getColor(context, R.color.ic_launcher))
            setAutoCancel(true)
            setContentIntent(intent)
        }
    }
}
// KMK <--

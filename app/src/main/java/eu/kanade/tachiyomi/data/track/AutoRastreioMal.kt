package eu.kanade.tachiyomi.data.track

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.kanade.presentation.manga.components.JujuFichaIds
import eu.kanade.presentation.manga.components.JujuMetaRepository
import eu.kanade.presentation.manga.components.JujuNomes
import eu.kanade.tachiyomi.data.track.model.TrackSearch
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import tachiyomi.domain.manga.interactor.GetLibraryManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.track.interactor.GetTracks
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.TimeUnit

// KMK -->
/**
 * Artur: vincula sozinho ao MyAnimeList as obras da biblioteca que ainda não têm vínculo, quando a correspondência é
 * segura (id do MAL que o AniList informa, ou um único resultado da busca com nome igual em algum idioma). Depois do
 * vínculo o progresso sobe sozinho a cada capítulo lido (TrackChapter). Obras secretas nunca vão ao MAL.
 */
object AutoRastreioMal {

    /** Escolhe o resultado só se for o único cujo título normalizado bate com algum dos nomes conhecidos. */
    fun escolher(resultados: List<Pair<Long, String>>, nomes: Collection<String>): Long? {
        val alvos = nomes.map { DiscoverLogic.normalizeTitle(it) }.filter { it.length >= 3 }.toSet()
        val iguais = resultados.filter { DiscoverLogic.normalizeTitle(it.second) in alvos }.distinctBy { it.first }
        return iguais.singleOrNull()?.first
    }

    suspend fun vincular(manga: Manga, nomesConhecidos: JujuNomes? = null, buscas: List<String> = emptyList()): Boolean {
        if (!manga.favorite) return false
        val mal = Injekt.get<TrackerManager>().myAnimeList
        if (!mal.isLoggedIn) return false
        if (Injekt.get<GetTracks>().await(manga.id).any { it.trackerId == mal.id }) return false
        if (SecretVaultManager.isProtectedManga(manga.id, manga.source)) return false
        val nomes = nomesConhecidos
            ?: JujuMetaRepository.nomesEmCache(manga.id)
            ?: JujuMetaRepository.fetch(
                manga.id,
                JujuFichaIds.identificar(emptyList(), null, manga.title, manga.description),
            )?.nomes
        val item: TrackSearch? = nomes?.malId?.let { mal.searchById(it.toString()) } ?: run {
            val todos = (
                buscas + listOf(manga.title) + JujuFichaIds.titulosAlternativos(manga.description) +
                    nomes?.todos().orEmpty()
                )
                .filter { it.isNotBlank() }
                .distinctBy { DiscoverLogic.normalizeTitle(it) }
            // busca no MAL pelos nomes em alfabeto latino (o MAL não acha por título em português)
            val consultas = (listOfNotNull(nomes?.en, nomes?.romaji) + todos)
                .filter { n -> n.none { it.code > 0x24F } }
                .distinctBy { DiscoverLogic.normalizeTitle(it) }
                .take(3)
            for (q in consultas) {
                val resultados = runCatching { mal.search(q) }.getOrNull().orEmpty()
                val id = escolher(resultados.map { it.remote_id to it.title }, todos) ?: continue
                return@run resultados.first { it.remote_id == id }
            }
            null
        }
        item ?: return false
        mal.register(item, manga.id)
        return true
    }
}

/** Uma vez por dia: prepara até 25 fichas e tenta vincular até 15 obras sem MAL (as lidas mais recentemente primeiro). */
class AutoRastreioMalJob(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        return try {
            // Artur: fichas da biblioteca já ficam prontas (página da obra abre sem esperar a busca)
            val biblioteca = Injekt.get<GetLibraryManga>().await().sortedByDescending { it.lastRead }
            eu.kanade.presentation.manga.components.preaquecerFichas(biblioteca.map { it.manga })
            if (!Injekt.get<TrackerManager>().myAnimeList.isLoggedIn) return Result.success()
            val malId = Injekt.get<TrackerManager>().myAnimeList.id
            val getTracks = Injekt.get<GetTracks>()
            var tentativas = 0
            for (item in biblioteca) {
                if (tentativas >= 15) break
                if (getTracks.await(item.manga.id).any { it.trackerId == malId }) continue
                tentativas++
                try {
                    AutoRastreioMal.vincular(item.manga)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // segue para a próxima obra
                }
            }
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            xLogE("Vínculo automático com o MyAnimeList falhou", e)
            Result.retry()
        }
    }

    companion object {
        private const val TAG = "AutoRastreioMalJob"

        fun setupTask(context: Context) {
            val request = PeriodicWorkRequestBuilder<AutoRastreioMalJob>(1, TimeUnit.DAYS, 2, TimeUnit.HOURS)
                .addTag(TAG)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(TAG, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
// KMK <--

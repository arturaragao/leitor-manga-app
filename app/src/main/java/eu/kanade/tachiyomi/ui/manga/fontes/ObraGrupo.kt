package eu.kanade.tachiyomi.ui.manga.fontes

import eu.kanade.domain.chapter.interactor.SetReadStatus
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic
import exh.log.xLogE
import kotlinx.coroutines.CancellationException
import tachiyomi.core.common.preference.Preference
import tachiyomi.core.common.preference.PreferenceStore
import tachiyomi.core.common.preference.getAndSet
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/**
 * Artur: a mesma obra em várias extensões vira um grupo (chave = id do AniList, ou o título em inglês normalizado).
 * Serve para levar a leitura de uma fonte para outra (capítulos lidos até o maior número lido nas outras) e para
 * aplicar a mesma capa e o mesmo nome em todas. Fica só no aparelho (os ids das obras mudam entre aparelhos).
 */
object ObraGrupo {

    private val prefs get() = Injekt.get<PreferenceStore>()

    private fun membrosPref(chave: String) =
        prefs.getStringSet(Preference.appStateKey("artur_obra_grupo_$chave"), emptySet())

    private fun chaveDePref(mangaId: Long) = prefs.getString(Preference.appStateKey("artur_obra_de_$mangaId"), "")

    /** "a<id AniList>" ou "t<título inglês normalizado>" (pelo menos 4 letras); null se não dá para saber. */
    fun chave(anilistId: Int?, tituloIngles: String?): String? =
        anilistId?.takeIf { it > 0 }?.let { "a$it" }
            ?: DiscoverLogic.normalizeTitle(tituloIngles).takeIf { it.length >= 4 }?.let { "t$it" }

    fun registrar(chave: String, mangaId: Long) {
        if (mangaId <= 0) return
        val anterior = chaveDePref(mangaId).get()
        if (anterior == chave) {
            if (mangaId.toString() in membrosPref(chave).get()) return
        } else if (anterior.isNotEmpty()) {
            // a obra mudou de grupo (ex.: "Trocar obra"): sai do grupo antigo
            membrosPref(anterior).getAndSet { it - mangaId.toString() }
        }
        chaveDePref(mangaId).set(chave)
        membrosPref(chave).getAndSet { it + mangaId.toString() }
    }

    /** Obras locais já registradas neste grupo (Artur: abrir direto do Navegar sem buscar de novo). */
    fun membros(chave: String): Set<Long> = membrosPref(chave).get().mapNotNull { it.toLongOrNull() }.toSet()

    fun chaveDe(mangaId: Long): String? = chaveDePref(mangaId).get().ifEmpty { null }

    /** Outras obras do mesmo grupo (sem a própria). */
    fun outros(mangaId: Long): Set<Long> {
        val chave = chaveDe(mangaId) ?: return emptySet()
        return membrosPref(chave).get().mapNotNull { it.toLongOrNull() }.filter { it != mangaId }.toSet()
    }

    /** Maior número de capítulo lido entre as obras dadas (null se nenhum lido). */
    fun maiorLido(lidos: List<Double>): Double? = lidos.filter { it >= 0 }.maxOrNull()

    /**
     * Marca como lidos os capítulos desta obra até o maior número lido nas outras fontes da mesma obra.
     * Devolve quantos capítulos foram marcados.
     */
    suspend fun sincronizarLeitura(mangaId: Long): Int = withIOContext {
        try {
            val outros = outros(mangaId)
            if (outros.isEmpty()) return@withIOContext 0
            val getChapters = Injekt.get<GetChaptersByMangaId>()
            val maior = maiorLido(
                outros.flatMap { id -> getChapters.await(id).filter { it.read }.map { it.chapterNumber } },
            ) ?: return@withIOContext 0
            val marcar = getChapters.await(mangaId).filter { !it.read && it.chapterNumber >= 0 && it.chapterNumber <= maior }
            if (marcar.isNotEmpty()) {
                Injekt.get<SetReadStatus>().await(true, *marcar.toTypedArray(), manually = false)
            }
            marcar.size
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            xLogE("Sincronizar leitura entre fontes falhou", e)
            0
        }
    }
}
// KMK <--

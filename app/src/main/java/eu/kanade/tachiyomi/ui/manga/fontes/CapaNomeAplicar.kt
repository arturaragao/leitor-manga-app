package eu.kanade.tachiyomi.ui.manga.fontes

import eu.kanade.domain.manga.interactor.UpdateManga
import eu.kanade.tachiyomi.data.cache.CoverCache
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.util.editCover
import kotlinx.coroutines.CancellationException
import okhttp3.Headers
import tachiyomi.core.common.util.lang.withIOContext
import tachiyomi.core.common.util.system.ImageUtil
import tachiyomi.domain.manga.interactor.GetCustomMangaInfo
import tachiyomi.domain.manga.interactor.SetCustomMangaInfo
import tachiyomi.domain.manga.model.CustomMangaInfo
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import tachiyomi.source.local.isLocal
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/**
 * Grava a capa e o nome escolhidos em "Escolher capa e nome". Nome: [SetCustomMangaInfo] mantendo autor, artista,
 * descrição, gêneros e status já personalizados. Capa: baixa a imagem (com cliente e headers da fonte quando a URL
 * veio de uma fonte) e grava como capa personalizada pelo mesmo caminho de "Editar capa" ([editCover]).
 * Como o app só lê dados personalizados de obras da biblioteca, obras fora dela (ou locais) não são alteradas.
 */
object CapaNomeAplicar {

    sealed interface Resultado {
        data object Ok : Resultado
        data object SoBiblioteca : Resultado
        data class Erro(val mensagem: String) : Resultado
    }

    suspend fun aplicar(manga: Manga, nome: String?, capaUrl: String?, capaSourceId: Long?): Resultado = withIOContext {
        if (manga.isLocal() || !manga.favorite) return@withIOContext Resultado.SoBiblioteca
        try {
            val updateManga = Injekt.get<UpdateManga>()
            val bytes = capaUrl?.let { baixar(it, capaSourceId) }
            // Artur: a mesma capa e o mesmo nome em todas as fontes da obra que estão na biblioteca
            val getManga = Injekt.get<tachiyomi.domain.manga.interactor.GetManga>()
            val alvos = listOf(manga) + ObraGrupo.outros(manga.id)
                .mapNotNull { getManga.await(it) }
                .filter { it.favorite && !it.isLocal() }
            for (alvo in alvos) {
                if (bytes != null) {
                    alvo.editCover(Injekt.get(), bytes.inputStream(), updateManga, Injekt.get<CoverCache>())
                }
                if (nome != null) {
                    val getCustom = Injekt.get<GetCustomMangaInfo>()
                    val titulo = nome.trim().takeUnless { it.isEmpty() || it == alvo.ogTitle }
                    val atual = getCustom.get(alvo.id) ?: CustomMangaInfo(alvo.id, null)
                    Injekt.get<SetCustomMangaInfo>().set(atual.copy(title = titulo))
                    // Muda o banco para a página da obra reler a obra (o nome personalizado é lido ao criar a Manga).
                    updateManga.awaitUpdateCoverLastModified(alvo.id)
                }
            }
            Resultado.Ok
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Resultado.Erro(e.message ?: e::class.java.simpleName)
        }
    }

    /** Tira o nome e a capa personalizados (mantém autor, descrição etc. personalizados). */
    suspend fun voltarAoOriginal(manga: Manga): Resultado = withIOContext {
        if (manga.isLocal()) return@withIOContext Resultado.SoBiblioteca
        try {
            Injekt.get<CoverCache>().deleteCustomCover(manga.id)
            Injekt.get<GetCustomMangaInfo>().get(manga.id)?.let {
                Injekt.get<SetCustomMangaInfo>().set(it.copy(title = null, thumbnailUrl = null))
            }
            Injekt.get<UpdateManga>().awaitUpdateCoverLastModified(manga.id)
            Resultado.Ok
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Resultado.Erro(e.message ?: e::class.java.simpleName)
        }
    }

    private suspend fun baixar(url: String, sourceId: Long?): ByteArray {
        val fonte = sourceId?.let { Injekt.get<SourceManager>().get(it) as? HttpSource }
        val client = fonte?.client ?: Injekt.get<NetworkHelper>().client
        val headers = fonte?.headers ?: Headers.Builder().build()
        val bytes = client.newCall(GET(url, headers)).awaitSuccess().use { it.body.bytes() }
        // Não grava página de erro/HTML como capa.
        checkNotNull(ImageUtil.findImageType { bytes.inputStream() }) { "Not an image" }
        return bytes
    }
}
// KMK <--

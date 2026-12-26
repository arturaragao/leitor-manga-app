package eu.kanade.tachiyomi.data.library

import eu.kanade.domain.source.service.SourcePreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

// KMK -->
/**
 * Fonte reserva por obra, guardada em preferência (sem SQL). A chave é "fonte|url" da obra principal (e não o id
 * do banco), para o mapa continuar certo em outro aparelho se as preferências forem sincronizadas.
 */
object FonteReserva {

    @Serializable
    data class Reserva(val sourceId: Long, val url: String, val titulo: String)

    private val json = Json { ignoreUnknownKeys = true }
    private val serializador = MapSerializer(String.serializer(), Reserva.serializer())

    fun chave(sourceId: Long, url: String): String = "$sourceId|$url"

    fun ler(texto: String): Map<String, Reserva> =
        if (texto.isBlank()) emptyMap() else runCatching { json.decodeFromString(serializador, texto) }.getOrDefault(emptyMap())

    fun gravar(mapa: Map<String, Reserva>): String = json.encodeToString(serializador, mapa)

    private val prefs get() = Injekt.get<SourcePreferences>().fonteReserva()

    fun de(sourceId: Long, url: String): Reserva? = ler(prefs.get())[chave(sourceId, url)]

    /** Id local da obra reserva (insere a obra fora da biblioteca se ainda não existe no banco). */
    suspend fun idLocal(r: Reserva): Long {
        Injekt.get<GetManga>().await(r.url, r.sourceId)?.let { return it.id }
        val nova = Manga.create().copy(url = r.url, ogTitle = r.titulo, source = r.sourceId)
        return Injekt.get<NetworkToLocalManga>()(nova, updateInfo = false).id
    }

    @Synchronized
    fun definir(sourceId: Long, url: String, reserva: Reserva?) {
        val mapa = ler(prefs.get())
        val novo = if (reserva == null) mapa - chave(sourceId, url) else mapa + (chave(sourceId, url) to reserva)
        prefs.set(gravar(novo))
    }
}
// KMK <--

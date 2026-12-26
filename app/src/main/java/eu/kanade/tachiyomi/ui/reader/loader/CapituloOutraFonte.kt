package eu.kanade.tachiyomi.ui.reader.loader

import eu.kanade.domain.chapter.model.toDbChapter
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.data.database.models.Chapter
import eu.kanade.tachiyomi.data.database.models.ChapterImpl
import eu.kanade.tachiyomi.data.library.FonteReserva
import eu.kanade.tachiyomi.extension.ExtensionManager
import eu.kanade.tachiyomi.source.model.SManga
import eu.kanade.tachiyomi.source.online.HttpSource
import eu.kanade.tachiyomi.ui.manga.fontes.ApelidosObra
import eu.kanade.tachiyomi.ui.manga.fontes.FontesDaObra
import eu.kanade.tachiyomi.ui.manga.fontes.ObraGrupo
import eu.kanade.tachiyomi.ui.reader.loader.CapituloOutraFonteLogic.Opcao
import eu.kanade.tachiyomi.ui.security.SecretVaultManager
import kotlinx.coroutines.withTimeoutOrNull
import tachiyomi.domain.chapter.interactor.GetChaptersByMangaId
import tachiyomi.domain.chapter.service.ChapterRecognition
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.ConcurrentHashMap
import tachiyomi.domain.chapter.model.Chapter as DomainChapter

// KMK -->
/**
 * Artur: acha o mesmo capítulo em outra fonte da mesma obra, para o leitor (e o download) não pararem quando a fonte
 * falha (Cloudflare/Turnstile, fora do ar…). Fontes da obra: grupo da mesma obra ([ObraGrupo], já no banco), fonte
 * reserva, vínculos aprendidos ([ApelidosObra]) e o resultado de "Fontes desta obra" desta sessão (sem busca nova).
 */
object CapituloOutraFonte {

    private const val TEMPO_CAPITULOS_MS = 20_000L
    private const val VALIDADE_FALHA_MS = 10L * 60 * 1000

    /** Fontes que falharam há pouco (id → quando), puladas por [VALIDADE_FALHA_MS]. */
    private val falhas = ConcurrentHashMap<Long, Long>()

    data class Capitulo(val source: HttpSource, val chapter: Chapter, val mangaLocal: Manga?, val nomeFonte: String)

    fun marcarFalha(sourceId: Long) {
        falhas[sourceId] = System.currentTimeMillis()
    }

    private fun falhasRecentes(): Set<Long> {
        val agora = System.currentTimeMillis()
        falhas.entries.removeIf { agora - it.value > VALIDADE_FALHA_MS }
        return falhas.keys.toSet()
    }

    private fun desativadas(): Set<Long> =
        runCatching { Injekt.get<SourcePreferences>().disabledSources().get().mapNotNull { it.toLongOrNull() }.toSet() }
            .getOrDefault(emptySet()) +
            runCatching { Injekt.get<ExtensionManager>().idsFontesDesativadas() }.getOrDefault(emptySet())

    /** Outras fontes da obra, na ordem de tentativa. */
    suspend fun opcoes(manga: Manga): List<Opcao> {
        val sourceManager = Injekt.get<SourceManager>()
        fun lang(id: Long) = sourceManager.get(id)?.lang.orEmpty()
        val lista = mutableListOf<Opcao>()
        val getManga = Injekt.get<GetManga>()
        ObraGrupo.outros(manga.id).forEach { id ->
            getManga.await(id)?.let { m -> lista += Opcao(m.source, lang(m.source), m.url, m.title, m.id) }
        }
        FonteReserva.de(manga.source, manga.url)?.let { r ->
            lista += Opcao(r.sourceId, lang(r.sourceId), r.url, r.titulo)
        }
        ApelidosObra.vinculos(ObraGrupo.chaveDe(manga.id)).forEach { v ->
            lista += Opcao(v.sourceId, lang(v.sourceId), v.url, v.titulo)
        }
        FontesDaObra.estado(manga).value.achadas
            .filter { it.erro == null && (it.capitulos ?: 0) > 0 }
            .forEach { f -> lista += Opcao(f.sourceId, f.lang, f.url, f.titulo) }
        return CapituloOutraFonteLogic.ordenar(lista, manga.source, falhasRecentes(), desativadas())
    }

    /** O capítulo de número [numero] nesta fonte: do banco se a obra já está lá, senão da lista da fonte. */
    suspend fun capitulo(op: Opcao, numero: Double): Capitulo? {
        val source = Injekt.get<SourceManager>().get(op.sourceId) as? HttpSource ?: return null
        val local = op.mangaIdLocal?.let { Injekt.get<GetManga>().await(it) }
        if (local != null) {
            CapituloOutraFonteLogic.achar(Injekt.get<GetChaptersByMangaId>().await(local.id), numero) { it.chapterNumber }
                ?.let { return Capitulo(source, it.toDbChapter(), local, source.name) }
        }
        val sManga = SManga.create().apply {
            url = op.url
            title = op.titulo
        }
        val lista = withTimeoutOrNull(TEMPO_CAPITULOS_MS) {
            source.getMangaUpdate(sManga, emptyList(), fetchDetails = false, fetchChapters = true).chapters
        } ?: return null
        val achado = CapituloOutraFonteLogic.achar(lista, numero) {
            ChapterRecognition.parseChapterNumber(op.titulo, it.name, it.chapter_number.toDouble())
        } ?: return null
        val chapter = ChapterImpl().apply {
            // sem id do banco: só serve para ler as páginas (o progresso fica no capítulo da obra aberta)
            id = -1L
            manga_id = local?.id ?: -1L
            url = achado.url
            name = achado.name
            scanlator = achado.scanlator
            chapter_number = numero.toFloat()
            date_upload = achado.date_upload
        }
        return Capitulo(source, chapter, local, source.name)
    }

    /**
     * Para o download: o mesmo capítulo numa obra do grupo que já está no banco (fora da aba secreta), para baixar por
     * lá. Null se não há.
     */
    suspend fun paraBaixar(manga: Manga, chapter: DomainChapter): Pair<Manga, DomainChapter>? {
        val numero = chapter.chapterNumber
        if (numero < 0) return null
        val getManga = Injekt.get<GetManga>()
        val getChapters = Injekt.get<GetChaptersByMangaId>()
        for (op in opcoes(manga)) {
            val local = op.mangaIdLocal?.let { getManga.await(it) } ?: continue
            if (Injekt.get<SourceManager>().get(local.source) !is HttpSource) continue
            if (runCatching { SecretVaultManager.isProtectedManga(local.id, local.source) }.getOrDefault(true)) continue
            val ch = CapituloOutraFonteLogic.achar(getChapters.await(local.id), numero) { it.chapterNumber } ?: continue
            return local to ch
        }
        return null
    }
}
// KMK <--

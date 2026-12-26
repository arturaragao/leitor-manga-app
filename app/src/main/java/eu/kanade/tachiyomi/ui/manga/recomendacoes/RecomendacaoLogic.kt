package eu.kanade.tachiyomi.ui.manga.recomendacoes

import androidx.compose.runtime.Immutable
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverLogic
import eu.kanade.tachiyomi.ui.browse.discover.DiscoverMedia
import kotlinx.serialization.Serializable
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

// KMK -->
/** Tema do AniList com o rank (0–100) que a comunidade deu para esta obra. Spoilers nunca entram aqui. */
@Immutable
@Serializable
data class TagRank(val name: String, val rank: Int)

/**
 * Obra do AniList para "Parecidos com": o card do Descobrir + o que a fórmula precisa
 * (sinônimos, temas com rank e a nota da recomendação da comunidade).
 */
@Immutable
@Serializable
data class RecMedia(
    val media: DiscoverMedia,
    val synonyms: List<String> = emptyList(),
    val tagRanks: List<TagRank> = emptyList(),
    /** Rating da recomendação da comunidade AniList (0 = não veio das recomendações). */
    val recRating: Int = 0,
)

/** Uma obra recomendada já pontuada. */
@Immutable
data class Recomendacao(
    val item: RecMedia,
    /** Semelhança 0..1. */
    val sim: Double,
    /** Prioridade final (ordem da lista). */
    val prioridade: Double,
    /** Gêneros em comum com a obra base, na ordem da obra recomendada. */
    val generosComuns: List<String>,
) {
    /** "NN% parecido". */
    val percent: Int get() = RecomendacaoLogic.percent(sim)
}

enum class RecFiltro { TUDO, MESMO_TIPO, NOTA_8, FORA_BIBLIOTECA }

/**
 * Fórmula de "Parecidos com" (mesma do app web; manter igual):
 * sim = 0.40·T + 0.35·G + 0.15·O + 0.10·R; prioridade = 0.60·sim + 0.25·Q + 0.15·P.
 */
object RecomendacaoLogic {

    const val PESO_TAGS = 0.40
    const val PESO_GENEROS = 0.35
    const val PESO_ORIGEM = 0.15
    const val PESO_REC = 0.10

    const val PESO_SIM = 0.60
    const val PESO_QUALIDADE = 0.25
    const val PESO_POPULARIDADE = 0.15

    /** Qualidade de quem não tem nota no AniList. */
    const val QUALIDADE_SEM_NOTA = 0.55

    /** Nota mínima do filtro "Nota 8+" (averageScore 0–100). */
    const val NOTA_8 = 80

    fun normalizar(raw: String?): String = DiscoverLogic.normalizeTitle(raw)

    /** english, romaji, native e sinônimos, sem repetir (comparando sem acento/maiúsculas) e sem vazios. */
    fun titulosParaBusca(media: DiscoverMedia, synonyms: List<String> = emptyList()): List<String> {
        val vistos = HashSet<String>()
        return (listOf(media.titleEnglish, media.titleRomaji, media.titleNative, media.title) + synonyms)
            .mapNotNull { it?.trim()?.takeIf { t -> t.isNotEmpty() } }
            .filter { t ->
                val chave = normalizar(t).ifEmpty { t.lowercase() }
                vistos.add(chave)
            }
    }

    fun titulosParaBusca(item: RecMedia): List<String> = titulosParaBusca(item.media, item.synonyms)

    /** Id da obra na biblioteca (título normalizado -> id), olhando english/romaji/native e sinônimos. */
    fun naBiblioteca(item: RecMedia, biblioteca: Map<String, Long>): Long? {
        if (biblioteca.isEmpty()) return null
        DiscoverLogic.findInLibrary(item.media, biblioteca)?.let { return it }
        return item.synonyms
            .map { normalizar(it) }
            .filter { it.isNotEmpty() }
            .firstNotNullOfOrNull { biblioteca[it] }
    }

    /** G: Jaccard dos gêneros (0 se ambos vazios). */
    fun jaccardGeneros(a: Collection<String>, b: Collection<String>): Double {
        val sa = a.toSet()
        val sb = b.toSet()
        val uniao = sa union sb
        if (uniao.isEmpty()) return 0.0
        return (sa intersect sb).size.toDouble() / uniao.size
    }

    /** T: Σ_comuns min(rankA, rankB) / Σ_união max(rankA, rankB); tag ausente = 0; 0 se a soma da união é 0. */
    fun jaccardTags(a: List<TagRank>, b: List<TagRank>): Double {
        val ma = rankMap(a)
        val mb = rankMap(b)
        var inter = 0.0
        var uniao = 0.0
        (ma.keys + mb.keys).forEach { nome ->
            val ra = ma[nome] ?: 0
            val rb = mb[nome] ?: 0
            inter += min(ra, rb)
            uniao += max(ra, rb)
        }
        if (uniao <= 0.0) return 0.0
        return inter / uniao
    }

    private fun rankMap(tags: List<TagRank>): Map<String, Int> {
        val m = HashMap<String, Int>()
        tags.forEach { t -> m[t.name] = max(m[t.name] ?: 0, t.rank.coerceIn(0, 100)) }
        return m
    }

    /** O: 1 se mesmo countryOfOrigin (ambos conhecidos), senão 0. */
    fun origem(a: String?, b: String?): Double =
        if (!a.isNullOrBlank() && a == b) 1.0 else 0.0

    /** R: rating da recomendação / maior rating da lista (0 se não veio das recomendações ou rating ≤ 0). */
    fun rec(rating: Int, maxRating: Int): Double =
        if (rating <= 0 || maxRating <= 0) 0.0 else (rating.toDouble() / maxRating).coerceIn(0.0, 1.0)

    fun semelhanca(base: RecMedia, cand: RecMedia, maxRating: Int): Double =
        PESO_TAGS * jaccardTags(base.tagRanks, cand.tagRanks) +
            PESO_GENEROS * jaccardGeneros(base.media.genres, cand.media.genres) +
            PESO_ORIGEM * origem(base.media.countryOfOrigin, cand.media.countryOfOrigin) +
            PESO_REC * rec(cand.recRating, maxRating)

    /** Q: averageScore/100 (sem nota = 0.55). */
    fun qualidade(averageScore: Int?): Double =
        averageScore?.let { (it / 100.0).coerceIn(0.0, 1.0) } ?: QUALIDADE_SEM_NOTA

    /** P: log10(pop+1)/log10(maxPop+1). */
    fun popularidade(popularity: Int, maxPopularity: Int): Double {
        if (maxPopularity <= 0) return 0.0
        return (log10(popularity.coerceAtLeast(0) + 1.0) / log10(maxPopularity + 1.0)).coerceIn(0.0, 1.0)
    }

    fun prioridade(sim: Double, averageScore: Int?, popularity: Int, maxPopularity: Int): Double =
        PESO_SIM * sim + PESO_QUALIDADE * qualidade(averageScore) +
            PESO_POPULARIDADE * popularidade(popularity, maxPopularity)

    fun percent(sim: Double): Int = (sim * 100).roundToInt().coerceIn(0, 100)

    /**
     * Junta candidatos do mesmo id: fica o maior rating de recomendação e os temas/sinônimos mais completos.
     */
    fun unir(candidatos: List<RecMedia>): List<RecMedia> {
        val porId = LinkedHashMap<Int, RecMedia>()
        candidatos.forEach { c ->
            val atual = porId[c.media.id]
            porId[c.media.id] = if (atual == null) {
                c
            } else {
                atual.copy(
                    recRating = max(atual.recRating, c.recRating),
                    tagRanks = if (c.tagRanks.size > atual.tagRanks.size) c.tagRanks else atual.tagRanks,
                    synonyms = (atual.synonyms + c.synonyms).distinct(),
                )
            }
        }
        return porId.values.toList()
    }

    /** Sem repetir, sem a própria obra, pontuado e em ordem decrescente de prioridade. */
    fun ordenar(base: RecMedia, candidatos: List<RecMedia>): List<Recomendacao> {
        val pool = unir(candidatos).filter { it.media.id != base.media.id }
        val maxRating = pool.maxOfOrNull { it.recRating } ?: 0
        val maxPop = pool.maxOfOrNull { it.media.popularity } ?: 0
        val baseGeneros = base.media.genres.toSet()
        return pool.map { c ->
            val sim = semelhanca(base, c, maxRating)
            Recomendacao(
                item = c,
                sim = sim,
                prioridade = prioridade(sim, c.media.averageScore, c.media.popularity, maxPop),
                generosComuns = c.media.genres.filter { it in baseGeneros },
            )
        }.sortedByDescending { it.prioridade }
    }

    fun filtrar(
        lista: List<Recomendacao>,
        filtro: RecFiltro,
        paisBase: String?,
        biblioteca: Map<String, Long>,
    ): List<Recomendacao> = when (filtro) {
        RecFiltro.TUDO -> lista
        RecFiltro.MESMO_TIPO -> lista.filter { origem(paisBase, it.item.media.countryOfOrigin) == 1.0 }
        RecFiltro.NOTA_8 -> lista.filter { (it.item.media.averageScore ?: 0) >= NOTA_8 }
        RecFiltro.FORA_BIBLIOTECA -> lista.filter { naBiblioteca(it.item, biblioteca) == null }
    }

    /** Gêneros e os temas de maior rank da obra base (linha discreta do topo). */
    fun resumoBase(base: RecMedia, temas: Int = 3): List<String> =
        (base.media.genres + base.tagRanks.sortedByDescending { it.rank }.take(temas).map { it.name }).distinct()

    /** Tema de maior rank (para buscar candidatos extras). */
    fun temaPrincipal(base: RecMedia): String? =
        base.tagRanks.filter { it.rank > 0 }.maxByOrNull { it.rank }?.name

    /** averageScore 0–100 -> "8,4". */
    fun notaDez(averageScore: Int): String {
        val s = averageScore.coerceIn(0, 100)
        return "${s / 10},${s % 10}"
    }

    /** 950 -> "950"; 1.234 -> "1,2 mil"; 12.345 -> "12 mil"; 1.234.567 -> "1,2 mi". */
    fun abreviarPopularidade(n: Int): String {
        val v = n.coerceAtLeast(0)
        fun umaCasa(x: Int, div: Int): String {
            val dez = (x.toLong() * 10 / div).toInt()
            return if (dez % 10 == 0) "${dez / 10}" else "${dez / 10},${dez % 10}"
        }
        return when {
            v < 1_000 -> v.toString()
            v < 10_000 -> umaCasa(v, 1_000) + " mil"
            v < 1_000_000 -> "${v / 1_000} mil"
            v < 10_000_000 -> umaCasa(v, 1_000_000) + " mi"
            else -> "${v / 1_000_000} mi"
        }
    }
}
// KMK <--

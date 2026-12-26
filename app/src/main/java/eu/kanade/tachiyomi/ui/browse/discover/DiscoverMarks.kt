package eu.kanade.tachiyomi.ui.browse.discover

// KMK -->
/**
 * Bloqueados e favoritos dos filtros do Descobrir (lógica pura, testada em `DiscoverMarksTest`).
 * Bloqueio de gênero usa o nome do gênero no AniList (`Action`), o de tema usa a tag; favorito de gênero usa o id
 * da taxonomia (`acao`), o de tema a tag. Os dois são exclusivos: marcar um desmarca o outro.
 */
object DiscoverMarks {
    /** Gênero que pode ser bloqueado (simples, sem tags nem país); null = só favoritável. */
    fun blockKey(def: DiscoverGenre): String? =
        def.genres.singleOrNull()?.takeIf { def.tags.isEmpty() && def.country == null && isMarkable(def.id) }

    /** Gênero adulto (cofre) nunca é bloqueado/favoritado: nada privado vai para o disco. */
    fun isMarkable(genreId: String): Boolean = genreId !in DiscoverTaxonomy.ADULT_GENRE_IDS

    /** Id da taxonomia do gênero bloqueável com esse nome do AniList (para tirar dos favoritos ao bloquear). */
    fun genreIdOfBlockKey(apiName: String): String? =
        DiscoverTaxonomy.GENRES.firstOrNull { blockKey(it) == apiName }?.id

    /** Bloqueia/desbloqueia. Ao bloquear, sai dos favoritos. Retorna (bloqueados, favoritos). */
    fun setBlocked(
        blocked: Set<String>,
        favorites: Set<String>,
        blockKey: String,
        favKey: String,
        on: Boolean,
    ): Pair<Set<String>, Set<String>> =
        if (on) (blocked + blockKey) to (favorites - favKey) else (blocked - blockKey) to favorites

    /** Favorita/desfavorita. Ao favoritar, sai dos bloqueados (blockKey null = não bloqueável). */
    fun setFavorite(
        blocked: Set<String>,
        favorites: Set<String>,
        blockKey: String?,
        favKey: String,
        on: Boolean,
    ): Pair<Set<String>, Set<String>> =
        if (on) {
            (if (blockKey != null) blocked - blockKey else blocked) to (favorites + favKey)
        } else {
            blocked to (favorites - favKey)
        }

    /** Mantém só os favoritos que ainda existem na taxonomia (ids antigos somem sem erro). */
    fun validGenreFavorites(favorites: Set<String>): Set<String> =
        favorites.filter { it in DiscoverTaxonomy.genreById && isMarkable(it) }.toSet()
}
// KMK <--

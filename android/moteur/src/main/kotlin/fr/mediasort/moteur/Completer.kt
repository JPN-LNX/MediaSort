package fr.mediasort.moteur

/** Remplir les tags manquants morceau par morceau : ce qui manque, et ce qu'on peut proposer. */
val A_COMPLETER = listOf(Tag.TITRE, Tag.ARTISTE, Tag.ALBUM, Tag.GENRE)

val GENRES_PROPOSES = listOf(
    "Ambient", "Blues", "Chanson française", "Classique", "Country", "Dance", "Disco", "Drum & Bass", "Électro", "Enfants", "Folk", "Funk",
    "Gospel", "Hard rock", "Hip-hop", "House", "Jazz", "Jeu vidéo", "Livre audio", "Metal", "Musique de film", "Musique du monde", "Musique latine", "New wave",
    "Noël", "Opéra", "Podcast", "Pop", "Punk", "R&B", "Raï", "Rap", "Reggae", "Rock", "Rock alternatif", "Salsa",
    "Soul", "Techno", "Trance", "Variété française", "Zouk",
)

/** Des logiciels inscrivent ces mots quand ils ne connaissent pas le genre. */
private val GENRES_VIDES = setOf("other", "unknown", "unknown genre", "undefined", "none", "misc", "divers", "genre", "autre", "inconnu", "genre inconnu", "non défini")

fun manque(m: Morceau, k: Tag) = m.t(k).trim().let { it.isEmpty() || k == Tag.GENRE && it.lowercase() in GENRES_VIDES }

/** Les genres déjà présents, le plus fréquent d'abord. */
fun genresUtilises(l: List<Morceau>): List<String> =
    l.filter { !manque(it, Tag.GENRE) }.groupingBy { it.t(Tag.GENRE) }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }.distinctBy { it.lowercase() }

/** « rock » écrit à la main devient « Rock » si ce genre existe déjà ainsi. */
fun genreConnu(t: String, utilises: List<String>): String = t.trim().let { x -> (utilises + GENRES_PROPOSES).find { it.equals(x, true) } ?: x }

private fun memeAlbum(a: Morceau, b: Morceau) =
    a.t(Tag.ALBUM).isNotEmpty() && a.fichier.dossier == b.fichier.dossier && cle(a.t(Tag.ALBUM)) == cle(b.t(Tag.ALBUM))
private fun memeArtiste(a: Morceau, b: Morceau) = a.t(Tag.ARTISTE).isNotEmpty() && cle(a.t(Tag.ARTISTE)) == cle(b.t(Tag.ARTISTE))

/**
 * Les morceaux de [lot] qui iront sans doute avec [m], et ce qui les réunit. Même album d'abord, sinon même artiste.
 * Un titre n'appartient qu'à un morceau, et un artiste n'a pas qu'un album.
 */
fun compagnons(m: Morceau, k: Tag, lot: List<Morceau>): Pair<String, List<Morceau>> {
    val autres = lot.filter { it !== m }
    if (k == Tag.GENRE || k == Tag.ARTISTE) autres.filter { memeAlbum(m, it) }.let { if (it.isNotEmpty()) return "de cet album" to it }
    if (k == Tag.GENRE) autres.filter { memeArtiste(m, it) }.let { if (it.isNotEmpty()) return "de cet artiste" to it }
    return "" to emptyList()
}

/** Valeurs probables pour le tag [k] de [m], la meilleure d'abord. [choix] : ce qui vient d'être choisi et pas encore inscrit. */
fun suggestions(m: Morceau, k: Tag, tous: List<Morceau>, choix: Map<Morceau, String>): List<String> {
    fun valeur(x: Morceau) = choix[x] ?: if (manque(x, k)) "" else x.t(k)
    fun chez(meme: (Morceau) -> Boolean) = tous.filter { it !== m && meme(it) }.map(::valeur).filter { it.isNotEmpty() }
        .groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { it.key }
    val r = ArrayList<String>()
    if (k != Tag.TITRE) r += chez { memeAlbum(m, it) }.take(2)
    if (k != Tag.GENRE) tagsDuNom(m.nom)[k]?.let { r += it }
    if (k == Tag.GENRE || k == Tag.ALBUM) r += chez { memeArtiste(m, it) }.take(3)
    if (k == Tag.ARTISTE || k == Tag.ALBUM) r += chez { it.fichier.dossier == m.fichier.dossier }.take(2)
    return r.filter { it.isNotBlank() }.distinctBy { it.lowercase() }.take(5)
}

/** Prépare l'inscription des valeurs choisies, et d'elles seules. */
fun proposerChoix(k: Tag, choix: Map<Morceau, String>): List<Morceau> {
    val l = choix.filterValues { it.isNotBlank() }
    oublier(l.keys.toList())
    for ((m, v) in l) m.proposes = mapOf(k to v.trim())
    return l.keys.toList()
}

package fr.mediasort.moteur

import java.io.File
import java.io.IOException

/** Trier la musique : tags d'après les noms, noms d'après les tags, rangement par artiste et album. */
class Morceau(val fichier: Fichier) {
    var son = Son.AUTRE
    var tags: Tags = emptyMap()

    /** Tags que l'utilisateur ou le nom du fichier propose, pas encore inscrits. */
    var proposes: Tags = emptyMap()

    /** Le fichier contient une image. */
    var illustre = false
    var pochette: ChoixPochette? = null

    /** Change à chaque lecture et à chaque écriture. La taille ne suffit pas : l'étiquette a de la place libre. */
    var lecture = 0L

    val chemin get() = fichier.chemin
    val nom get() = fichier.nom
    val ecrivable get() = son != Son.AUTRE
    fun t(x: Tag) = tags[x].orEmpty()
}

fun lireMorceau(f: File): Morceau = Morceau(Fichier(f, Lieux.volumeDe(f)).also { it.taille = f.length(); it.modif = heureLocale(f.lastModified()) }).also(::relire)

private val lectures = java.util.concurrent.atomic.AtomicLong()

private fun relire(m: Morceau) {
    m.lecture = lectures.incrementAndGet()
    val x = try { lireTags(m.chemin) } catch (_: IOException) { LectureTags(Son.AUTRE, emptyMap()) }
    m.son = x.son
    m.tags = x.tags
    m.illustre = x.pochette != null
}

/** Les fichiers des applications (messages vocaux, sonneries) ne sont pas de la musique à trier. */
fun chercherMusique(racine: File, progression: Progression, stop: Stop): List<Morceau> {
    progression("Recherche de la musique", 0, 0)
    val l = lister(racine, false, stop).filter { extension(it.name) in MUSIQUES }
    return enParallele(l, "Lecture des tags", progression, stop, ::lireMorceau)
}

// ------------------------------------------------------------- tags d'après le nom

const val AUTO = ""
val MODELES_LECTURE = listOf(
    AUTO to "Automatique",
    "{artiste} - {titre}" to "Artiste - Titre",
    "{titre} - {artiste}" to "Titre - Artiste",
    "{piste} - {titre}" to "01 - Titre",
    "{piste} - {artiste} - {titre}" to "01 - Artiste - Titre",
    "{artiste} - {album} - {piste} - {titre}" to "Artiste - Album - 01 - Titre",
    "{artiste} - {album} - {titre}" to "Artiste - Album - Titre",
    "{titre}" to "Titre seul",
)
private val PAR_CLE = mapOf("titre" to Tag.TITRE, "artiste" to Tag.ARTISTE, "album" to Tag.ALBUM, "piste" to Tag.PISTE, "annee" to Tag.ANNEE)
internal val RE_PUB = Regex("[(\\[](?:official|officiel|clip|lyrics?|paroles|audio|vid[eé]o|hd|hq|4k|music video)[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE)
private val RE_PISTE = Regex("^([0-9]{1,3})(\\s*[.)_-]\\s*|\\s+)(?=\\S)")
private val RE_SEPARE = Regex("[.)-]\\s+$")
private val RE_VOCAL = Regex("^(?:AUD|PTT)-[0-9]{8}")
private val RE_TIRET = Regex("\\s+[-–—]\\s+")

private fun mots(t: String) = t.replace('_', ' ').replace(Regex("\\s+"), " ").trim { it in " .-–—" }

/** Morceaux du nom, séparés par des tirets entourés d'espaces, et numéro de piste. */
private fun decouper(nom: String): List<String> {
    var n = tige(nom).replace(RE_PUB, " ").replace(Regex("\\s*\\([0-9]\\)$"), "")
    if (' ' !in n.trim()) n = n.replace("_-_", " - ").replace('_', ' ')
    return n.split(RE_TIRET).map(::mots).filter { it.isNotEmpty() }
}

private fun numero(t: String) = t.takeIf { x -> x.length in 1..3 && x.all { it in '0'..'9' } }?.toInt()?.takeIf { it > 0 }

/** Lit les tags dans le nom, selon [modele] ou en devinant. Vide si le nom ne correspond pas. */
fun tagsDuNom(nom: String, modele: String = AUTO): Tags {
    val l = decouper(nom)
    if (l.isEmpty() || RE_VOCAL.containsMatchIn(nom)) return emptyMap()
    fun piste(n: Int) = Tag.PISTE to n.toString()
    if (modele != AUTO) {
        val champs = Regex("\\{([a-z]+)\\}").findAll(modele).map { PAR_CLE.getValue(it.groupValues[1]) }.toList()
        var x = l
        if (champs[0] == Tag.PISTE && numero(l[0]) == null) {
            // « 01 Titre » ou « 01. Titre »
            val g = RE_PISTE.find(l[0]) ?: return emptyMap()
            x = listOf(g.groupValues[1], mots(l[0].substring(g.value.length))) + l.drop(1)
        }
        if (x.size < champs.size) return emptyMap()
        // les tirets en trop font partie du titre
        val i = champs.indexOf(Tag.TITRE)
        val trop = x.size - champs.size
        x = x.take(i) + x.subList(i, i + trop + 1).joinToString(" - ") + x.drop(i + trop + 1)
        return champs.zip(x).associate { (c, v) -> if (c == Tag.PISTE) piste(numero(v) ?: return emptyMap()) else c to v }
    }
    var x = l
    val r = LinkedHashMap<Tag, String>()
    val seul = numero(x[0])
    if (seul != null && x.size > 1) { r += piste(seul); x = x.drop(1) }
    else RE_PISTE.find(x[0])?.let { g ->
        // « 50 Cent - In da club » : un nombre suivi d'une simple espace n'est une piste que s'il commence par zéro
        val n = numero(g.groupValues[1])
        val sur = RE_SEPARE.containsMatchIn(g.groupValues[2]) || g.groupValues[1].startsWith("0")
        if (n != null && sur) { r += piste(n); x = listOf(mots(x[0].substring(g.value.length))) + x.drop(1) }
    }
    val milieu = if (Tag.PISTE in r) -1 else (1 until x.size - 1).firstOrNull { numero(x[it]) != null } ?: -1
    if (milieu > 0) {
        r += piste(numero(x[milieu])!!)
        r[Tag.ARTISTE] = x[0]
        if (milieu > 1) r[Tag.ALBUM] = x.subList(1, milieu).joinToString(" - ")
        r[Tag.TITRE] = x.drop(milieu + 1).joinToString(" - ")
        return r
    }
    when (x.size) {
        1 -> r[Tag.TITRE] = x[0]
        2 -> { r[Tag.ARTISTE] = x[0]; r[Tag.TITRE] = x[1] }
        else -> { r[Tag.ARTISTE] = x[0]; r[Tag.ALBUM] = x[1]; r[Tag.TITRE] = x.drop(2).joinToString(" - ") }
    }
    return if (r[Tag.TITRE]!!.any { it.isLetter() }) r else emptyMap()
}

fun pochetteDe(f: File): Pochette? = try { lireTags(f).pochette } catch (_: IOException) { null }

/** Oublie ce qui était proposé et pas encore inscrit. */
fun oublier(l: List<Morceau>) = l.forEach { it.proposes = emptyMap(); it.pochette = null }

/** Prépare les tags lus dans les noms. Un tag déjà rempli n'est changé que si [remplacer]. */
fun proposerTags(l: List<Morceau>, modele: String, remplacer: Boolean) {
    oublier(l)
    for (m in l) m.proposes = if (!m.ecrivable) emptyMap() else tagsDuNom(m.nom, modele).filter { (k, v) ->
        v != m.t(k) && (m.t(k).isEmpty() || remplacer && !(k == Tag.PISTE && m.t(k).substringBefore('/').trim().toIntOrNull() == v.toIntOrNull()))
    }
}

/** Inscrit les tags proposés. Renvoie le nombre de fichiers changés et les erreurs. */
fun inscrireTags(lot: List<Morceau>, progression: Progression, stop: Stop): Pair<Int, List<String>> {
    var ok = 0
    val erreurs = ArrayList<String>()
    Journal("Tags de ${fichiers(lot.size)}").use { j ->
        for ((i, m) in lot.withIndex()) {
            if (stop()) break
            try {
                if (inscrire(m, j, i)) ok++
            } catch (e: IOException) {
                erreurs += "${m.nom} : ${e.raison()}"
            }
            progression("Écriture des tags", i + 1, lot.size)
        }
    }
    return ok to erreurs
}

private fun inscrire(m: Morceau, j: Journal, i: Int): Boolean {
    val p = m.chemin
    val avant = lireTags(p)
    val champs = m.proposes.mapValues { (k, v) -> normal(k, v) }.filter { (k, v) -> v != avant.tags[k].orEmpty() }
    val image = m.pochette?.takeIf { x -> if (x.neuve == null) avant.pochette != null else avant.pochette?.donnees?.contentEquals(x.neuve.donnees) != true }
    if (champs.isEmpty() && image == null) return false
    val neuf = File(p.parentFile, ".mediasort-${System.nanoTime()}.tmp")
    try {
        ecrireTags(p, champs, neuf, image)
        // relu et comparé avant de prendre la place de l'original
        val apres = lireTags(neuf)
        val voulue = if (image == null) avant.pochette else image.neuve
        val memeImage = if (voulue == null) apres.pochette == null else apres.pochette?.donnees?.contentEquals(voulue.donnees) == true
        if (apres.son != avant.son || !memeImage || Tag.entries.any { apres.tags[it].orEmpty() != (champs[it] ?: avant.tags[it].orEmpty()) })
            throw IOException("les tags n’ont pas pu être inscrits, fichier laissé tel quel")
        j.remplacerPar(p, neuf, i)
        m.tags = apres.tags
        m.illustre = apres.pochette != null
        m.lecture = lectures.incrementAndGet()
        m.proposes = emptyMap()
        m.pochette = null
        m.fichier.taille = p.length()
    } finally {
        neuf.delete()
    }
    return true
}

// ------------------------------------------------------------- noms d'après les tags

val MODELES_MORCEAU = listOf(
    "{piste} - {titre}" to "01 - Titre",
    "{artiste} - {titre}" to "Artiste - Titre",
    "{piste} - {artiste} - {titre}" to "01 - Artiste - Titre",
    "{artiste} - {album} - {piste} - {titre}" to "Artiste - Album - 01 - Titre",
    "{titre}" to "Titre seul",
)

/** Nouveau nom, ou vide sans titre. Un tag absent est sauté avec son tiret. */
fun nomDuMorceau(m: Morceau, modele: String): String {
    if (m.t(Tag.TITRE).isEmpty()) return ""
    val x = Regex("\\{([a-z]+)\\}").findAll(modele).map { PAR_CLE.getValue(it.groupValues[1]) }.map { k ->
        val v = m.t(k)
        if (k == Tag.PISTE) v.substringBefore('/').trim().toIntOrNull()?.let { "%02d".format(it) }.orEmpty() else propre(v)
    }.filter { it.isNotEmpty() }.toList()
    var s = x.joinToString(" - ")
    while (s.toByteArray().size > 230) s = s.dropLast(1)
    s = s.trim()
    return if (s.isEmpty()) "" else s + m.fichier.ext
}

fun planifierNomsMusique(l: List<Morceau>, modele: String) {
    val pris = HashMap<File, MutableSet<String>>()
    for (m in l.sortedBy { it.chemin.path }) {
        val f = m.fichier
        val p = pris.getOrPut(f.dossier) { (f.dossier.list() ?: emptyArray()).mapTo(HashSet()) { it.lowercase() } }
        val voulu = nomDuMorceau(m, modele)
        f.nouveau = if (voulu.isEmpty() || voulu == f.nom) "" else libre(voulu, f.nom, p)
        if (f.nouveau == f.nom) f.nouveau = ""
        if (f.nouveau.isNotEmpty()) p += f.nouveau.lowercase()
    }
}

/** [voulu], ou « nom-2 » s'il est pris par un autre fichier que [actuel]. */
private fun libre(voulu: String, actuel: String, pris: Set<String>): String {
    var essai = voulu
    var k = 1
    while (essai.lowercase() in pris && essai.lowercase() != actuel.lowercase()) essai = "${tige(voulu)}-${++k}${voulu.substring(tige(voulu).length)}"
    return essai
}

// ------------------------------------------------------------- rangement

const val DIVERS = "Artistes divers"

/** Artiste / Album. Sans artiste, le morceau ne bouge pas. Un album à plusieurs artistes reste entier. */
fun planifierMusique(l: List<Morceau>, dest: File): List<Etape> {
    val divers = l.filter { it.t(Tag.ALBUM).isNotEmpty() && it.t(Tag.ARTISTE_ALBUM).isEmpty() }
        .groupBy { it.fichier.dossier to it.t(Tag.ALBUM).lowercase() }
        .filterValues { g -> g.map { it.t(Tag.ARTISTE).lowercase() }.filter { it.isNotEmpty() }.distinct().size >= 3 }.keys
    fun artiste(m: Morceau) = if (m.fichier.dossier to m.t(Tag.ALBUM).lowercase() in divers) DIVERS
        else propre(m.t(Tag.ARTISTE_ALBUM).ifEmpty { m.t(Tag.ARTISTE) }).take(100).trim()
    fun album(m: Morceau) = propre(m.t(Tag.ALBUM)).take(100).trim()
    // « beatles » et « Beatles » désignent le même dossier : l'écriture la plus fréquente l'emporte
    val usage = l.flatMap { listOf(artiste(it), album(it)) }.groupBy { it.lowercase() }
        .mapValues { (_, x) -> x.groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key == it.key.lowercase() }).first().key }
    val dossiers = HashMap<String, String>()
    fun dossier(parent: File, n: String): File =
        File(parent, dossiers.getOrPut(File(parent, n).path.lowercase()) { parent.list()?.find { it.equals(n, true) } ?: usage.getValue(n.lowercase()) })
    val pris = HashMap<File, HashMap<String, File>>()
    return l.sortedBy { it.chemin.path }.map { m ->
        val f = m.fichier
        val album = album(m)
        val artiste = artiste(m)
        if (artiste.isEmpty()) return@map Etape(f, f.chemin, Etat.SANS_DATE)
        val d = dossier(dest, artiste).let { if (album.isEmpty()) it else dossier(it, album) }
        if (d == f.dossier) return@map Etape(f, f.chemin, Etat.EN_PLACE)
        val p = pris.getOrPut(d) { d.list().orEmpty().associateTo(HashMap()) { it.lowercase() to File(d, it) } }
        var n = f.nom
        var k = 1
        while (true) {
            val x = p[n.lowercase()] ?: break
            if (memeContenu(x, f.chemin)) return@map Etape(f, x, Etat.DEJA)
            n = "${tige(f.nom)}-${++k}${f.nom.substring(tige(f.nom).length)}"
        }
        p[n.lowercase()] = f.chemin
        Etape(f, File(d, n), Etat.DEPLACER)
    }
}

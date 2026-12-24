package fr.mediasort.moteur

/** Remettre au propre les tags de plusieurs morceaux à la fois. */
enum class Casse { INCHANGEE, MOTS, DEBUT }

data class Nettoyage(
    val espaces: Boolean = true, val mentions: Boolean = true, val invites: Boolean = true, val casse: Casse = Casse.INCHANGEE,
    val chercher: String = "", val remplacer: String = "", val numeroter: Boolean = false,
)

private val TEXTES = listOf(Tag.TITRE, Tag.ARTISTE, Tag.ALBUM, Tag.ARTISTE_ALBUM, Tag.GENRE, Tag.COMPOSITEUR, Tag.EDITEUR)
private val RE_ROMAIN = Regex("[IVX]{2,}")
private const val INVITE = "(?:feat\\.|ft\\.|featuring\\b)"
/** Entre parenthèses, « feat » et « ft » se passent du point. */
private val RE_INVITE_PAR = Regex("\\s*[(\\[]\\s*(?:feat\\.?|ft\\.?|featuring)\\s+([^)\\]]+)[)\\]]", RegexOption.IGNORE_CASE)
private val RE_INVITE_NU = Regex("\\s+$INVITE\\s*(.+?)(?=\\s+[-–(\\[]|$)", RegexOption.IGNORE_CASE)
private val RE_INVITE_ARTISTE = Regex("\\s+(?:$INVITE|(?:feat|ft)\\s)\\s*(.+)$", RegexOption.IGNORE_CASE)

private fun majuscule(mot: String): String {
    val i = mot.indexOfFirst { it.isLetter() }
    // « 2nd », « 80s » : le chiffre commence déjà le mot
    return if (i < 0 || mot.take(i).any { it.isDigit() }) mot else mot.take(i) + mot[i].uppercaseChar() + mot.drop(i + 1)
}

/** AC/DC, DJ, iPhone, McCartney : une majuscule ailleurs qu'au début est voulue. */
private fun sigle(mot: String) = mot.filter { it.isLetter() }.drop(1).any { it.isUpperCase() }

fun changerCasse(t: String, casse: Casse): String {
    if (casse == Casse.INCHANGEE) return t
    // un titre entier en capitales n'est pas un sigle, sauf s'il tient en un mot court
    val crie = t.any { it.isLetter() } && t.none { it.isLowerCase() } && (t.trim().contains(' ') || t.count { it.isLetter() } > 5)
    var premier = true
    return t.split(' ').joinToString(" ") { mot ->
        val x = if (sigle(mot) && !(crie && !RE_ROMAIN.matches(mot.filter { it.isLetter() }) && '/' !in mot)) return@joinToString mot.also { premier = false } else mot.lowercase()
        val seul = mot.filter { it.isLetter() } == "I"
        (if (casse == Casse.MOTS) x.split('-').joinToString("-") { majuscule(it) } else if (premier || seul) majuscule(x) else x)
            .also { if (mot.any { c -> c.isLetterOrDigit() }) premier = false }
    }
}

/** « Artiste feat. X » et « Titre » deviennent « Artiste » et « Titre (feat. X) ». */
private fun placerInvites(t: MutableMap<Tag, String>) {
    val titre = t[Tag.TITRE].orEmpty()
    if (titre.isEmpty()) return
    var invites = ""
    var reste = titre
    for (re in listOf(RE_INVITE_PAR, RE_INVITE_NU)) if (invites.isEmpty()) re.find(titre)?.takeIf { it.range.first > 0 }?.let { g ->
        invites = g.groupValues[1].trim()
        reste = titre.removeRange(g.range).trim()
    }
    for (re in listOf(RE_INVITE_PAR, RE_INVITE_ARTISTE)) re.find(t[Tag.ARTISTE].orEmpty())?.takeIf { it.range.first > 0 }?.let { g ->
        if (invites.isEmpty()) invites = g.groupValues[1].trim()
        t[Tag.ARTISTE] = t.getValue(Tag.ARTISTE).removeRange(g.range).trim()
    }
    if (invites.isNotEmpty()) t[Tag.TITRE] = "$reste (feat. $invites)"
}

private val RE_NOMBRES = Regex("[0-9]+|[^0-9]+")
/** « 2 » avant « 10 ». */
private val NATUREL = Comparator<String> { a, b ->
    val x = RE_NOMBRES.findAll(a.lowercase()).map { it.value }.toList()
    val y = RE_NOMBRES.findAll(b.lowercase()).map { it.value }.toList()
    for (i in 0 until minOf(x.size, y.size)) {
        val c = if (x[i][0].isDigit() && y[i][0].isDigit()) x[i].toBigInteger().compareTo(y[i].toBigInteger()) else x[i].compareTo(y[i])
        if (c != 0) return@Comparator c
    }
    x.size - y.size
}

/** Prépare les tags remis au propre, sans rien inscrire. */
fun proposerNettoyage(l: List<Morceau>, n: Nettoyage) {
    oublier(l)
    val bons = l.filter { it.ecrivable }
    for (m in bons) {
        val t = m.tags.toMutableMap()
        for (k in TEXTES) {
            var v = t[k] ?: continue
            if (n.mentions && k == Tag.TITRE) v = v.replace(RE_PUB, " ").replace(Regex(" {2,}"), " ").trim().ifEmpty { v }
            if (n.espaces) v = (if (' ' in v.trim()) v else v.replace('_', ' ')).replace(Regex("\\s+"), " ").trim()
            if (n.chercher.isNotEmpty()) v = v.replace(n.chercher, n.remplacer, ignoreCase = true).trim()
            t[k] = v
        }
        if (n.invites) placerInvites(t)
        for (k in TEXTES) t[k]?.let { v ->
            // une phrase n'a qu'une majuscule, mais un nom d'artiste les garde toutes
            t[k] = changerCasse(v, if (n.casse == Casse.DEBUT && k != Tag.TITRE && k != Tag.ALBUM) Casse.INCHANGEE else n.casse)
                .replace(Regex("\\(feat\\. ", RegexOption.IGNORE_CASE), "(feat. ")
        }
        m.proposes = t.filter { (k, v) -> v != m.t(k) }
    }
    if (n.numeroter) for (g in bons.groupBy { it.fichier.dossier to (numeroDe(it.t(Tag.DISQUE)) ?: 1) }.values)
        for ((i, m) in g.sortedWith { a, b -> NATUREL.compare(a.nom, b.nom) }.withIndex()) {
            val v = "${i + 1}/${g.size}"
            if (v != m.t(Tag.PISTE)) m.proposes = m.proposes + (Tag.PISTE to v)
        }
}

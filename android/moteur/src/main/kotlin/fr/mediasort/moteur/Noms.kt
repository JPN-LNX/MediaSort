package fr.mediasort.moteur

import java.io.File
import java.text.Normalizer
import java.time.format.DateTimeFormatter

/** Nouveaux noms. */
private val RE_PREFIXE = Regex(
    "^_?(?:(?:DSC[NF]?|IMGP?|PICT|MOV|MVIMG|MVI|VID|PXL|signal|Screenshot|Attach[A-Za-z0-9_]{0,2}|GOPR|mms_img)" +
        "[-_ ]*(?=[0-9]|$|[-_ ])[0-9]*|(?:Photo|PA|P|WP|SAM)[-_ ]?[0-9]+)(?![a-zà-ÿ])", RegexOption.IGNORE_CASE
)
const val MODELE_DEFAUT = "{date}_{heure}_{texte}"
val MODELES_NOM = listOf(
    MODELE_DEFAUT to "Date, heure et mots de l’ancien nom",
    "{date}_{heure}" to "Date et heure",
    "{date}_{heure}_{ville}" to "Date, heure et ville",
    "{date}_{heure}_{dossier}" to "Date, heure et nom du dossier",
    "{date}_{heure}_{appareil}" to "Date, heure et appareil",
    "{date}_{heure}_{original}" to "Date, heure et ancien nom complet",
)
private val RE_CHAMP = Regex("\\{([a-z]+)\\}")

fun nettoyer(t: String): String {
    var s = Normalizer.normalize(t, Normalizer.Form.NFC)
    s = s.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), "")
    s = s.trim().replace(Regex("\\s+"), "-")
    return s.replace(Regex("-{2,}"), "-").trim { it in " .-_" }
}

/** Mots porteurs de sens dans l'ancien nom, sans dates ni codes d'appareil. */
fun texteUtile(nom: String): String {
    var t = RE_CONFLIT.replace(tige(nom), "")
    dateDansTexte(t)?.let { t = t.substring(0, it.second.first) + " " + t.substring(it.second.last + 1) }
    t = RE_PREFIXE.replaceFirst(t.trim(), " ")
    t = t.replace(Regex("(?<![\\p{L}\\p{N}_])WA[0-9]+(?![\\p{L}\\p{N}_])|\\([0-9]+\\)"), " ")
    t = nettoyer(t)
    return if (t.count { it.isLetter() } >= 2) t else ""
}

fun composer(f: Fichier, modele: String = MODELE_DEFAUT): String {
    val r = f.retenue
    if (!f.media || r == null) return ""
    val v = mapOf(
        "date" to r.d.format(DateTimeFormatter.ofPattern(when (r.p) {
            Precision.ANNEE -> "yyyy"; Precision.MOIS -> "yyyy-MM"; else -> "yyyy-MM-dd"
        })),
        "heure" to if (r.p == Precision.SECONDE) r.d.format(DateTimeFormatter.ofPattern("HH-mm-ss")) else "",
        "texte" to texteUtile(f.nom), "dossier" to nettoyer(f.dossier.name), "appareil" to nettoyer(f.appareil),
        "original" to nettoyer(tige(f.nom)), "ville" to nettoyer(f.ville), "pays" to nettoyer(f.pays),
    )
    var s = RE_CHAMP.replace(modele) { v[it.groupValues[1]] ?: "" }
    s = nettoyer(s.replace(Regex("([_\\- ])[_\\- ]+"), "$1"))
    val ext = if (f.ext == ".jpeg") ".jpg" else f.ext
    while (s.toByteArray().size > 240 - ext.length) s = s.dropLast(1)
    return if (s.isEmpty()) "" else s + ext
}

fun nomValide(n: String) = n.isNotBlank() && !n.startsWith(".") && n.none { it in "<>:\"/\\|?*" || it < ' ' } && n.toByteArray().size <= 250

/** Calcule le nouveau nom de chaque fichier, sans jamais viser un nom déjà pris. */
fun planifierNoms(fichiers: List<Fichier>, modele: String = MODELE_DEFAUT) {
    val pris = HashMap<File, MutableSet<String>>()
    for (f in fichiers.sortedBy { it.chemin.path }) {
        val p = pris.getOrPut(f.dossier) { (f.dossier.list() ?: emptyArray()).mapTo(HashSet()) { it.lowercase() } }
        // une application ne retrouverait plus ses fichiers sous un autre nom
        val voulu = if (Lieux.dApplication(f.chemin)) "" else f.nomManuel.ifEmpty { composer(f, modele) }
        if (voulu.isEmpty() || voulu == f.nom) { f.nouveau = ""; continue }
        var essai = voulu
        var k = 1
        while (essai.lowercase() in p && essai.lowercase() != f.nom.lowercase()) {
            k++
            essai = "${tige(voulu)}-$k${voulu.substring(tige(voulu).length)}"
        }
        f.nouveau = if (essai == f.nom) "" else essai
        p += essai.lowercase()
    }
}

/** Les retouches (.xmp, .aae), les sous-titres (.srt) et les paroles (.lrc) suivent leur fichier. */
internal fun suivre(a: File, b: File, j: Journal) {
    File(a.path + ".xmp").let { if (it.isFile) j.bouger(it, File(b.path + ".xmp")) }
    val suites = when (extension(a.name)) {
        in MUSIQUES -> listOf(".lrc")
        in PHOTOS -> listOf(".xmp", ".aae", ".AAE")
        in VIDEOS -> listOf(".srt", ".aae", ".AAE")
        else -> emptyList()
    }
    for (e in suites) {
        val x = File(a.parentFile, tige(a.name) + e)
        val y = File(b.parentFile, tige(b.name) + e)
        if (x.isFile && !existe(y)) j.bouger(x, y)
    }
}

/** Renvoie le nombre de fichiers renommés et les erreurs. */
fun renommer(lot: List<Fichier>, progression: Progression, stop: Stop): Pair<Int, List<String>> {
    var ok = 0
    val erreurs = ArrayList<String>()
    val aFaire = lot.filter { it.nouveau.isNotEmpty() }
    if (aFaire.isEmpty()) return 0 to erreurs
    Journal("Renommage de ${fichiers(aFaire.size)}").use { j ->
        for ((i, f) in aFaire.withIndex()) {
            if (stop()) break
            val a = f.chemin
            val b = File(f.dossier, f.nouveau)
            try {
                if (!nomValide(f.nouveau)) throw java.io.IOException("nom non valide")
                j.bouger(a, b)
                f.chemin = b
                f.nomManuel = ""
                f.nouveau = ""
                ok++
                suivre(a, b, j)
            } catch (e: java.io.IOException) {
                erreurs += "${a.name} : ${e.raison()}"
            }
            progression("Renommage", i + 1, aFaire.size)
        }
    }
    return ok to erreurs
}

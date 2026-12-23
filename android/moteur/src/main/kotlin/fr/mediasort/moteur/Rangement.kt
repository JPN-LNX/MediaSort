package fr.mediasort.moteur

import java.io.File
import java.io.IOException

/** Ranger les photos et vidéos par année et par mois. */
val MODELES_RANGEMENT = listOf(
    Triple("Année, mois et nom du dossier actuel", "2004 / 2004-08 Italie", "{annee}/{annee}-{mois} {evenement}"),
    Triple("Année et mois", "2004 / 2004-08", "{annee}/{annee}-{mois}"),
    Triple("Année, mois et ville", "2004 / 2004-08 Milan", "{annee}/{annee}-{mois} {ville}"),
    Triple("Année et jour", "2004 / 2004-08-15", "{annee}/{annee}-{mois}-{jour}"),
    Triple("Année seulement", "2004", "{annee}"),
)
private val RE_TECHNIQUE = Regex(
    "^(dcim|camera|appareil photo|[0-9]{3}[\\p{L}\\p{N}_-]{0,5}|images?|photos?|vid[ée]os?|pictures|movies|t[ée]l[ée]chargements|" +
        "downloads?|nouveau dossier.*|sans titre.*|whatsapp.*|screenshots?|captures?.*|bluetooth|messenger|messages?|instagram|" +
        "snapchat|facebook|telegram.*|signal|documents?|sauvegardes?.*|backups?.*|copies?.*|archives?|sent|private|restored|raw)$", RegexOption.IGNORE_CASE
)

enum class Etat { DEPLACER, EN_PLACE, SANS_DATE, DEJA }
class Etape(val fichier: Fichier, val cible: File, val etat: Etat)

fun propre(t: String) = t.replace(Regex("[<>:\"/\\\\|?*\\x00-\\x1f]"), " ").replace(Regex("\\s+"), " ").trim { it in " .-_" }

/** « Alpes février 2020 » donne « Alpes ». Vide si le nom du dossier ne dit rien d'utile. */
fun evenement(dossier: File, racine: File, dest: File): String {
    var n = dossier.name
    val pos = dateDansTexte(n)?.second
    if (pos == null && (dossier == racine || dossier == dest)) return ""
    if (pos != null) n = n.substring(0, pos.first) + " " + n.substring(pos.last + 1)
    n = propre(n.replace(Regex("\\(\\s*\\)"), " "))
    return if (RE_TECHNIQUE.matches(n) || !Regex("\\p{L}{2}").containsMatchIn(n)) "" else n
}

fun dossierCible(f: Fichier, modele: String, racine: File, dest: File): File {
    val r = f.retenue!!
    val v = mapOf(
        "annee" to "%04d".format(r.d.year),
        "mois" to if (r.p == Precision.ANNEE) "" else "%02d".format(r.d.monthValue),
        "jour" to if (r.p == Precision.SECONDE || r.p == Precision.JOUR) "%02d".format(r.d.dayOfMonth) else "",
        "evenement" to evenement(f.dossier, racine, dest), "ville" to propre(f.ville), "pays" to propre(f.pays),
    )
    var d = dest
    var avant = ""
    for (m in modele.split("/")) {
        // une année seule : « 1984 », pas « 1984/1984- »
        val t = propre(Regex("\\{([a-z]+)\\}").replace(m) { v[it.groupValues[1]] ?: "" })
        if (t.isNotEmpty() && t != avant) { d = File(d, t); avant = t }
    }
    return d
}

private fun memeContenu(a: File, b: File) = try { a.length() == b.length() && empreinte(a) == empreinte(b) } catch (_: IOException) { false }

fun planifierRangement(fichiers: List<Fichier>, dest: File, modele: String, racine: File): List<Etape> {
    val libres = fichiers.filter { !Lieux.dApplication(it.chemin) }       // une application ne retrouverait plus les siens
    val pris = HashMap<File, HashMap<String, File>>()
    return libres.filter { it.media }.sortedBy { it.chemin.path }.map { f ->
        if (f.retenue == null) return@map Etape(f, f.chemin, Etat.SANS_DATE)
        val d = dossierCible(f, modele, racine, dest)
        if (d == f.dossier) return@map Etape(f, f.chemin, Etat.EN_PLACE)
        val p = pris.getOrPut(d) { d.list().orEmpty().associateTo(HashMap()) { it.lowercase() to File(d, it) } }
        var n = f.nom
        var k = 1
        while (true) {
            val x = p[n.lowercase()] ?: break
            if (memeContenu(x, f.chemin)) return@map Etape(f, x, Etat.DEJA)
            k++
            n = "${tige(f.nom)}-$k${f.nom.substring(tige(f.nom).length)}"
        }
        p[n.lowercase()] = f.chemin
        Etape(f, File(d, n), Etat.DEPLACER)
    }
}

fun ranger(plan: List<Etape>, racine: File, vider: Boolean, progression: Progression, stop: Stop): Pair<Int, List<String>> {
    val lot = plan.filter { it.etat == Etat.DEPLACER }
    val erreurs = ArrayList<String>()
    val sources = HashSet<File>()
    var ok = 0
    Journal("Rangement de ${fichiers(lot.size)}").use { j ->
        for ((i, e) in lot.withIndex()) {
            if (stop()) break
            val a = e.fichier.chemin
            try {
                j.creerDossiers(e.cible.parentFile!!)
                j.bouger(a, e.cible)
                sources += a.parentFile!!
                e.fichier.chemin = e.cible
                ok++
                File(a.path + ".xmp").let { if (it.isFile) j.bouger(it, File(e.cible.path + ".xmp")) }
            } catch (x: IOException) {
                erreurs += "${a.name} : ${x.raison()}"
            }
            progression("Rangement", i + 1, lot.size)
        }
        if (vider) for (s in sources.sortedByDescending { it.path.length }) {
            var d: File? = s
            while (d != null && d.path.startsWith(racine.path + "/") && !Lieux.protege(d) && d.list()?.isEmpty() == true) {
                try { j.retirerDossier(d) } catch (_: IOException) { break }
                d = d.parentFile
            }
        }
    }
    return ok to erreurs
}

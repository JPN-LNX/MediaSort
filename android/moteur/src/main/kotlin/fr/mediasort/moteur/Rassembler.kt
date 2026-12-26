package fr.mediasort.moteur

import java.io.File
import java.text.Normalizer

/** « Tout rassembler » : réunir dans un seul dossier les fichiers éparpillés, classés par type. */
const val RASSEMBLE = "Tout rassemblé"
val GENRES_RASSEMBLES = listOf("Images" to "Photos", "Vidéos" to "Vidéos", "Documents" to "Documents", "Musique" to "Musique et sons")
    .associate { it.second to it.first }

/** Souvent des icônes ou des vignettes. */
const val PETITE_IMAGE = 10_000L

/** Fichiers sans intérêt propre : leur présence ne dit pas qu'un dossier appartient à une application. */
private val ANODINS = setOf(".xmp", ".lrc", ".srt", ".sub", ".aae", ".thm", ".url", ".lnk", ".vcf", ".ics", ".m3u", ".m3u8", ".torrent")
private val NOMS_ANODINS = setOf("thumbs.db", "desktop.ini")
private val RESERVES = setOf(".nomedia", ".git", ".stfolder", ".sync")

/** À la racine, sur les anciens téléphones : ces applications y cherchent encore leurs fichiers. */
private val MESSAGERIES = setOf("whatsapp", "whatsapp business", "telegram", "viber", "signal")

/** Sonneries choisies dans les réglages du téléphone. */
private val SONNERIES = setOf("ringtones", "alarms", "notifications")

/** Un dossier d'origine et ce qu'il contient. [reserve] : il semble servir à une application, à un projet ou à une synchronisation. */
class Origine(val dossier: File, val reserve: Boolean, val fichiers: List<Fichier>) {
    val taille = fichiers.sumOf { it.taille }
}

class Eparpilles(val origines: List<Origine>, val dApplications: Int)

private fun anodin(f: File) = f.name.lowercase() in NOMS_ANODINS || extension(f.name) in ANODINS ||
    extension(f.name) == ".json" && typeDe(File(tige(f.name))) != AUTRES        // Google Takeout : « photo.jpg.json »

/** Parcourt [racine] sans entrer dans [dest]. Les fichiers sont regroupés par dossier : « Download », « Vacances »… */
fun chercherEparpilles(racine: File, dest: File, progression: Progression, stop: Stop): Eparpilles {
    class Bloc { var reserve = false; val fichiers = ArrayList<Fichier>() }
    val blocs = LinkedHashMap<File, Bloc>()
    var applications = 0
    var vus = 0

    fun voir(d: File, bloc: File) {
        if (stop()) return
        val volume = Lieux.volumeDe(d)
        for (f in d.listFiles().orEmpty().sortedBy { it.name.lowercase() }) {
            if (java.nio.file.Files.isSymbolicLink(f.toPath())) continue
            if (f.name.startsWith(".")) {
                if (f.name.lowercase() in RESERVES && !Lieux.protege(bloc)) blocs.getOrPut(bloc, ::Bloc).reserve = true
                continue
            }
            if (f.isDirectory) {
                if (simplifie(f.path) == simplifie(dest.path) || Lieux.interdit(f)) continue
                val nom = f.name.lowercase()
                if (Lieux.dApplication(f) || d == volume && nom in MESSAGERIES)
                    applications += lister(f, true, stop).count { typeDe(it) in GENRES_RASSEMBLES }
                else if (d != volume || nom !in SONNERIES) voir(f, if (Lieux.protege(f) || Lieux.protege(bloc) || bloc == racine) f else bloc)
            } else if (f.isFile) {
                val b = blocs.getOrPut(bloc, ::Bloc)
                if (typeDe(f) in GENRES_RASSEMBLES) b.fichiers += Fichier(f, racine).also { it.taille = f.length() }
                else if (typeDe(f) == AUTRES && !anodin(f) && !Lieux.protege(bloc)) b.reserve = true
                if (++vus % 50 == 0) progression("Recherche des fichiers : $vus", 0, 0)
            }
        }
    }
    if (Lieux.dApplication(racine)) applications = lister(racine, true, stop).count { typeDe(it) in GENRES_RASSEMBLES }
    else if (!(racine.path + "/").startsWith(dest.path + "/", true)) voir(racine, racine)
    return Eparpilles(blocs.filterValues { it.fichiers.isNotEmpty() }.map { (d, b) -> Origine(d, b.reserve, b.fichiers) }, applications)
}

fun choisis(o: Origine, genres: Set<String>, sansPetites: Boolean) =
    o.fichiers.filter { f -> typeDe(f.chemin).let { it in genres && !(sansPetites && it == "Photos" && f.taille < PETITE_IMAGE) } }

/** La mémoire du téléphone confond « É » et « é », et les deux façons d'écrire un accent. */
internal fun simplifie(n: String) = Normalizer.normalize(n, Normalizer.Form.NFC).lowercase()

/** « photo (2).jpg », sans dépasser la longueur permise pour un nom. */
private fun numeroter(nom: String, k: Int): String {
    var t = tige(nom)
    val fin = " ($k)" + nom.substring(t.length)
    while ((t + fin).toByteArray().size > 250 && t.length > 1) t = t.dropLast(if (t.last().isLowSurrogate()) 2 else 1)
    return t.trimEnd() + fin
}

/** Rien n'est remplacé ni laissé de côté : à nom égal, « photo (2).jpg ». */
fun planifierSansEcraser(l: List<Pair<Fichier, File>>): List<Etape> {
    val pris = HashMap<File, HashSet<String>>()
    return l.map { (f, d) ->
        val p = pris.getOrPut(d) { d.list().orEmpty().mapTo(HashSet(), ::simplifie) }
        var n = f.nom
        var k = 1
        while (!p.add(simplifie(n))) n = numeroter(f.nom, ++k)
        Etape(f, File(d, n), Etat.DEPLACER)
    }
}

fun planifierRassemblement(origines: List<Origine>, dest: File, genres: Set<String>, sansPetites: Boolean, garderDossiers: Boolean): List<Etape> {
    val dossiers = HashMap<String, File>()
    return planifierSansEcraser(origines.flatMap { o ->
        choisis(o, genres, sansPetites).map { f ->
            var d = File(dest, GENRES_RASSEMBLES.getValue(typeDe(f.chemin)))
            if (garderDossiers && !Lieux.protege(o.dossier))
                d = File(d, f.dossier.relativeTo(o.dossier.parentFile!!).path).let { dossiers.getOrPut(it.path.lowercase()) { it } }
            f to d
        }
    })
}

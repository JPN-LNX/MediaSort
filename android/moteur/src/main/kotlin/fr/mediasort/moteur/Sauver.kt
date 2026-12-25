package fr.mediasort.moteur

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * « Faire la sauvegarde » : copier sur une autre mémoire les fichiers nouveaux ou modifiés, et relire chaque copie.
 * L'original n'est jamais modifié. Rien n'est effacé dans la sauvegarde : une version remplacée va dans « Anciennes versions ».
 */
const val SAUVEGARDE = "Sauvegarde MediaSort"
private const val ANCIENNES = "Anciennes versions"
private const val INDEX = "Index"
private const val FAT32 = 4_294_967_295L
private val RE_TEMPORAIRE = Regex("mediasort-[0-9]+\\.tmp")

/** WhatsApp garde ici une copie chiffrée par jour, inutilisable hors de l'application. */
private val RE_BASE_WHATSAPP = Regex("msgstore.*\\.crypt[0-9]+", RegexOption.IGNORE_CASE)

/** L'endroit où l'on copie : une carte mémoire, ou un dossier que seul le système sait écrire (clé USB). Chemins « a/b/c.jpg ». */
interface Coffre {
    /** Place libre, ou rien si elle est inconnue. */
    fun libre(): Long?
    fun disponible(): Boolean
    /** Chemin et taille de tous les fichiers sous [base]. */
    fun lister(base: String, stop: Stop): Map<String, Long>
    fun existe(p: String): Boolean
    fun lire(p: String): InputStream
    /** Crée [p], qui n'existe pas encore, et attend qu'il soit vraiment écrit. */
    fun ecrire(p: String, date: Long, contenu: (java.io.OutputStream) -> Unit)
    /** Ne remplace jamais un fichier. */
    fun deplacer(a: String, b: String)
    fun effacer(p: String)
}

class CoffreFichiers(private val base: File) : Coffre {
    private fun f(p: String) = File(base, p)
    override fun libre() = base.usableSpace.takeIf { base.totalSpace > 0 }
    override fun disponible() = base.isDirectory && base.canWrite()
    override fun lister(base: String, stop: Stop): Map<String, Long> {
        val d = f(base)
        return if (d.isDirectory) lister(d, true, stop).associate { it.relativeTo(this.base).path to it.length() } else emptyMap()
    }
    override fun existe(p: String) = existe(f(p))
    override fun lire(p: String): InputStream = FileInputStream(f(p))
    override fun ecrire(p: String, date: Long, contenu: (java.io.OutputStream) -> Unit) {
        val x = f(p)
        x.parentFile!!.mkdirs()
        FileOutputStream(x).use { contenu(it); it.fd.sync() }
        x.setLastModified(date)
    }
    override fun deplacer(a: String, b: String) {
        f(b).parentFile!!.mkdirs()
        renommerSansEcraser(f(a), f(b))
        fixerSurDisque(f(b))
    }
    override fun effacer(p: String) { f(p).delete() }
}

enum class EtatCopie { NOUVEAU, CHANGE, BOUGE }
/** [cible] : place dans la sauvegarde. [ancien] : où se trouve déjà la copie d'un fichier qui a changé de place. */
class Copie(val source: File, val cible: String, val etat: EtatCopie, val ancien: String = "") {
    val taille = source.length()
}

class PlanSauvegarde internal constructor(val copies: List<Copie>, val aJour: Int, val disparus: Int, val illisibles: List<File>, internal val base: String, internal val index: Index) {
    /** Place qu'il faudra. */
    val poids = copies.filter { it.etat != EtatCopie.BOUGE }.sumOf { it.taille }
}

class ResultatSauvegarde(val copies: Int, val bouges: Int, val erreurs: List<String>, val interrompu: Boolean)

/** Ce que la sauvegarde contient : l'original, sa date et son empreinte. Perdu ou abîmé, il se reconstruit en comparant les contenus. */
internal class Index(private val coffre: Coffre, private val chemin: String) {
    class Ligne(val origine: String, val taille: Long, val modif: Long, val empreinte: String)
    val lignes = HashMap<String, Ligne>()

    init {
        try {
            if (coffre.existe(chemin)) coffre.lire(chemin).bufferedReader().useLines { l ->
                for (x in l) try {
                    JSONObject(x).let { lignes[it.getString("p")] = Ligne(it.getString("o"), it.getLong("t"), it.getLong("m"), it.getString("h")) }
                } catch (_: JSONException) { }
            }
        } catch (_: IOException) { }
    }

    fun ecrire() {
        val tmp = temporaire(chemin)
        try {
            coffre.ecrire(tmp, System.currentTimeMillis()) { s ->
                val w = s.bufferedWriter()
                for ((p, x) in lignes) w.write(JSONObject().put("p", p).put("o", x.origine).put("t", x.taille).put("m", x.modif).put("h", x.empreinte).toString() + "\n")
                w.flush()
            }
            if (coffre.existe(chemin)) coffre.effacer(chemin)
            coffre.deplacer(tmp, chemin)
        } catch (_: IOException) {
            // les fichiers, eux, sont bien copiés : ils seront seulement relus la prochaine fois
            try { coffre.effacer(tmp) } catch (_: IOException) { }
        }
    }
}

private fun temporaire(p: String) = p.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } + "mediasort-${System.nanoTime()}.tmp"

private fun hacher(e: InputStream, stop: Stop, vers: java.io.OutputStream? = null): String {
    val h = MessageDigest.getInstance("SHA-256")
    val t = ByteArray(1 shl 18)
    e.use {
        while (true) {
            if (stop()) throw Arret()
            val n = it.read(t)
            if (n < 0) break
            h.update(t, 0, n)
            vers?.write(t, 0, n)
        }
    }
    return h.digest().joinToString("") { "%02x".format(it) }
}

/** Une clé USB refuse ces caractères, et les points ou les espaces à la fin d'un nom. */
private fun nomDeCle(n: String) = n.replace(Regex("[\"*:<>?\\\\|\\x00-\\x1f]"), "_").replace(Regex("[. ]$"), "_")

/** Compare [racine] à la sauvegarde. [nom] : celui du téléphone ou de la carte. Rien n'est écrit, sauf le retrait de copies interrompues. */
fun preparerSauvegarde(racine: File, coffre: Coffre, nom: String, progression: Progression, stop: Stop): PlanSauvegarde {
    val volume = Lieux.volumeDe(racine)
    val base = "$SAUVEGARDE/${nomDeCle(nom)}"
    progression("Lecture de vos fichiers", 0, 0)
    val illisibles = ArrayList<File>()
    val sources = lister(racine, true, stop) { illisibles += it }.filter { !RE_BASE_WHATSAPP.matches(it.name) }
    if (stop()) throw Arret()
    progression("Lecture de la sauvegarde", 0, 0)
    val index = Index(coffre, "$SAUVEGARDE/$INDEX/${nomDeCle(nom)}.jsonl")
    val la = HashMap<String, Pair<String, Long>>()          // une clé ne distingue pas « A.JPG » de « a.jpg »
    for ((p, t) in coffre.lister(base, stop)) if (RE_TEMPORAIRE.matches(p.substringAfterLast('/'))) coffre.effacer(p) else la[simplifie(p)] = p to t
    if (stop()) throw Arret()

    val cibles = LinkedHashMap<String, Pair<String, File>>()
    for (f in sources) {
        val rel = f.relativeTo(volume).path
        var c = "$base/" + rel.split("/").joinToString("/", transform = ::nomDeCle)
        if (simplifie(c) in cibles) {
            val m = MessageDigest.getInstance("SHA-256").digest(rel.toByteArray()).take(3).joinToString("") { "%02x".format(it) }
            val n = c.substringAfterLast('/')
            c = c.removeSuffix(n) + "${tige(n)} ($m)${n.substring(tige(n).length)}"
        }
        cibles[simplifie(c)] = c to f
    }
    val portee = simplifie("$base/" + racine.relativeTo(volume).path.let { r -> if (r.isEmpty()) "" else r.split("/").joinToString("/", transform = ::nomDeCle) + "/" })
    fun existeEncore(p: String) = File(volume, index.lignes[p]?.origine ?: p.removePrefix("$base/")).isFile
    val orphelins = la.filter { (k, v) -> k !in cibles && !existeEncore(v.first) }.toMutableMap()
    val parTaille = orphelins.entries.groupBy { it.value.second }

    val copies = ArrayList<Copie>()
    var aJour = 0
    for ((i, x) in cibles.values.withIndex()) {
        if (stop()) throw Arret()
        val (c, f) = x
        val deja = la[simplifie(c)]
        try {
            val t = f.length()
            if (deja == null) {
                val candidats = if (t == 0L) emptyList() else parTaille[t].orEmpty().filter { it.key in orphelins }
                val h = if (candidats.isEmpty()) "" else empreinte(f, stop)
                val ancien = candidats.find { o -> (index.lignes[o.value.first]?.takeIf { it.taille == t }?.empreinte ?: hacher(coffre.lire(o.value.first), stop)) == h }
                if (ancien != null) orphelins.remove(ancien.key)
                copies += Copie(f, c, if (ancien == null) EtatCopie.NOUVEAU else EtatCopie.BOUGE, ancien?.value?.first.orEmpty())
            } else {
                val (p, taille) = deja
                val l = index.lignes[p]
                if (taille != t) copies += Copie(f, p, EtatCopie.CHANGE)
                else if (l != null && l.taille == t && Math.abs(l.modif - f.lastModified()) <= 2000) aJour++
                else {
                    val h = empreinte(f, stop)
                    if (h == hacher(coffre.lire(p), stop)) {
                        aJour++
                        index.lignes[p] = Index.Ligne(f.relativeTo(volume).path, t, f.lastModified(), h)
                    } else copies += Copie(f, p, EtatCopie.CHANGE)
                }
            }
        } catch (e: Arret) {
            throw e
        } catch (_: IOException) {
            if (f.canRead()) copies += Copie(f, deja?.first ?: c, if (deja == null) EtatCopie.NOUVEAU else EtatCopie.CHANGE) else illisibles += f
        }
        progression("Comparaison avec la sauvegarde", i + 1, cibles.size)
    }
    return PlanSauvegarde(copies, aJour, orphelins.keys.count { it.startsWith(portee) }, illisibles, base, index)
}

fun sauvegarder(plan: PlanSauvegarde, coffre: Coffre, progression: Progression, stop: Stop): ResultatSauvegarde {
    val erreurs = ArrayList<String>()
    val date = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH'h'mm ss"))
    val volume = plan.copies.firstOrNull()?.let { Lieux.volumeDe(it.source) }
    // sinon la galerie montrerait chaque photo deux fois
    try { "$SAUVEGARDE/.nomedia".let { if (!coffre.existe(it)) coffre.ecrire(it, System.currentTimeMillis()) { } } } catch (_: IOException) { }
    var ok = 0
    var bouges = 0
    var suite = 0
    var interrompu = false
    // les déplacements d'abord : ils libèrent des noms et ne prennent pas de place
    val lot = plan.copies.sortedBy { it.etat != EtatCopie.BOUGE }
    try {
        for ((i, c) in lot.withIndex()) {
            if (stop()) throw Arret()
            val f = c.source
            try {
                val t = f.length()
                val m = f.lastModified()
                val tmp = temporaire(c.cible)
                val h: String
                if (c.etat == EtatCopie.BOUGE) {
                    h = empreinte(f, stop)
                    if (hacher(coffre.lire(c.ancien), stop) != h) throw IOException("a changé entre-temps, recommencez la sauvegarde")
                    if (coffre.existe(c.cible)) throw IOException("ce nom est déjà pris")
                    coffre.deplacer(c.ancien, c.cible)
                    plan.index.lignes.remove(c.ancien)
                    bouges++
                } else try {
                    if (coffre.libre()?.let { it < t } == true) throw IOException("plus assez de place sur la sauvegarde")
                    var lu = ""
                    coffre.ecrire(tmp, m) { s -> lu = hacher(FileInputStream(f), stop, s) }
                    if (f.length() != t || f.lastModified() != m) throw IOException("a changé pendant la copie, recommencez la sauvegarde")
                    if (hacher(coffre.lire(tmp), stop) != lu) throw IOException("la copie ne correspond pas à l’original, la clé ou la carte est peut-être abîmée")
                    if (coffre.existe(c.cible)) coffre.deplacer(c.cible, c.cible.replaceFirst(plan.base, "$SAUVEGARDE/$ANCIENNES/${plan.base.substringAfter('/')}/$date"))
                    coffre.deplacer(tmp, c.cible)
                    h = lu
                    ok++
                } finally {
                    try { if (coffre.existe(tmp)) coffre.effacer(tmp) } catch (_: IOException) { }
                }
                plan.index.lignes[c.cible] = Index.Ligne(f.relativeTo(volume!!).path, t, m, h)
                suite = 0
            } catch (e: Arret) {
                throw e
            } catch (e: IOException) {
                erreurs += "${f.name} : " + if (f.length() >= FAT32 && coffre.libre()?.let { it > f.length() } != false) "plus de 4 Go, trop gros pour le format de cette clé" else e.raison()
                if (++suite >= 3 && !coffre.disponible()) { erreurs += "La clé ou la carte ne répond plus."; interrompu = true; break }
            }
            progression("Copie et contrôle", i + 1, lot.size)
            if (i % 200 == 199) plan.index.ecrire()
        }
    } catch (_: Arret) {
        interrompu = true
    }
    if (!interrompu || coffre.disponible()) plan.index.ecrire()
    return ResultatSauvegarde(ok, bouges, erreurs, interrompu)
}

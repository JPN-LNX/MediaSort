package fr.mediasort.moteur

import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.Executors

val PHOTOS = setOf(
    ".jpg", ".jpeg", ".png", ".heic", ".heif", ".avif", ".tif", ".tiff", ".bmp", ".gif", ".webp",
    ".dng", ".cr2", ".cr3", ".nef", ".arw", ".orf", ".rw2", ".raf", ".pef"
)
val VIDEOS = setOf(".mp4", ".mov", ".mts", ".m2ts", ".3gp", ".avi", ".mkv", ".m4v", ".mpg", ".mpeg", ".wmv", ".webm")

enum class Anomalie(val gravite: Int, val libelle: String) {
    NOM(3, "Le nom ne correspond pas"),
    DOSSIER(3, "Le dossier ne correspond pas"),
    IMPOSSIBLE(3, "Date impossible"),
    VOISINS(3, "Date loin des photos voisines"),
    SCAN(2, "Photo numérisée"),
    SECONDAIRE(2, "Deux dates différentes"),
    AVANT(2, "Modifiée avant la prise de vue"),
    SANS_DATE(2, "Sans date"),
    COPIE(1, "Date du fichier décalée"),
}

typealias Progression = (String, Int, Int) -> Unit
typealias Stop = () -> Boolean

class Arret : IOException("arrêté")

class Fichier(var chemin: File, val racine: File) {
    var taille = 0L
    var prise: LocalDateTime? = null
    var secondaire: LocalDateTime? = null
    var modif: LocalDateTime = LocalDateTime.MIN
    var appareil = ""
    var duree = 0.0
    var ecrivable = false
    var duNom: Moment? = null
    var duDossier: Moment? = null
    val anomalies = LinkedHashMap<Anomalie, String>()
    var retenue: Moment? = null
    var source = ""
    var manuelle: Moment? = null
    var nomManuel = ""
    var gps: Pair<Double, Double>? = null
    var ville = ""
    var pays = ""
    var nouveau = ""

    /** Date des photos voisines quand celle-ci s'en écarte, avec l'explication. */
    var voisins: Pair<String, Moment?>? = null

    val nom: String get() = chemin.name
    val dossier: File get() = chemin.parentFile!!
    val ext get() = extension(nom)
    val video get() = ext in VIDEOS
    val media get() = ext in PHOTOS || ext in VIDEOS
    val lieu get() = listOf(ville, pays).filter { it.isNotEmpty() }.joinToString(", ")
    val gravite get() = anomalies.keys.maxOfOrNull { it.gravite } ?: 0
    val scan get() = "scan" in appareil.lowercase()
}

/** Emplacements de travail, réglés une fois au démarrage. */
object Lieux {
    lateinit var base: File                 // journaux et originaux
    var volumes: List<File> = emptyList()   // mémoire interne, carte SD, clé USB

    fun volumeDe(f: File): File =
        volumes.filter { f.path == it.path || f.path.startsWith(it.path + "/") }.maxByOrNull { it.path.length } ?: File("/")

    private fun relatif(f: File) = f.path.removePrefix(volumeDe(f).path).trimStart('/')

    /** Données que le système interdit de lire. */
    fun interdit(d: File) = relatif(d).lowercase().let { it == "android/data" || it == "android/obb" }

    /** Fichiers tenus par une application (WhatsApp…) : elle les cherche à cet endroit et sous ce nom. */
    fun dApplication(f: File) = relatif(f).startsWith("Android/", true) || relatif(f).equals("Android", true)

    /** Dossiers habituels du téléphone, jamais retirés même vides. */
    fun protege(d: File) = relatif(d).lowercase() in HABITUELS
    private val HABITUELS = setOf(
        "", "dcim", "dcim/camera", "pictures", "movies", "download", "documents", "music", "podcasts", "ringtones", "alarms",
        "notifications", "audiobooks", "recordings", "android", "pictures/screenshots", "dcim/screenshots"
    )
}

fun heureLocale(ms: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochSecond(Math.floorDiv(ms, 1000L)), ZoneId.systemDefault())
fun enMillis(d: LocalDateTime) = d.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

/** Fichiers visibles d'un dossier et de ses sous-dossiers. */
fun lister(racine: File, applications: Boolean, stop: Stop = { false }, illisible: (File) -> Unit = {}): List<File> {
    val r = ArrayList<File>()
    fun voir(d: File) {
        if (stop()) return
        val l = d.listFiles() ?: return illisible(d)
        l.sortBy { it.name }
        for (f in l) {
            if (f.name.startsWith(".")) continue
            if (f.isDirectory) {
                if (Lieux.interdit(f) || !applications && Lieux.dApplication(f)) continue
                if (f.canonicalPath == f.absolutePath || !java.nio.file.Files.isSymbolicLink(f.toPath())) voir(f)
            } else if (f.isFile && !java.nio.file.Files.isSymbolicLink(f.toPath())) r += f
        }
    }
    voir(racine)
    return r
}

/** Exécute [f] sur chaque élément avec quelques fils, en gardant l'ordre. S'arrête proprement. */
fun <A, B> enParallele(l: List<A>, titre: String, progression: Progression, stop: Stop, f: (A) -> B): List<B> {
    val ex = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
    try {
        val r = ArrayList<B>(l.size)
        l.chunked(64).forEach { lot ->
            if (stop()) return r
            ex.invokeAll(lot.map { Callable { f(it) } }).forEach { r += it.get() }
            progression(titre, r.size, l.size)
        }
        return r
    } catch (e: java.util.concurrent.ExecutionException) {
        throw e.cause ?: e
    } finally {
        ex.shutdown()
    }
}

fun lireFichier(f: File): Fichier {
    val x = Fichier(f, Lieux.volumeDe(f))
    x.taille = f.length()
    x.modif = heureLocale(f.lastModified())
    if (x.media) {
        val m = try { lireMeta(f) } catch (_: IOException) { Meta() }
        x.prise = m.prise
        x.secondaire = m.secondaire
        x.appareil = m.appareil
        x.duree = m.duree
        x.ecrivable = m.ecrivable
        x.gps = m.gps
        m.gps?.let { (la, lo) -> Geo.lieu(la, lo).let { x.ville = it.first; x.pays = it.second } }
    }
    evaluer(x)
    return x
}

/** Photos et vidéos d'un dossier (tous les fichiers si [tout]). */
fun analyser(racine: File, tout: Boolean, progression: Progression, stop: Stop): List<Fichier> {
    progression("Recherche des fichiers", 0, 0)
    val l = lister(racine, true, stop).filter { tout || extension(it.name) in PHOTOS || extension(it.name) in VIDEOS }
    return enParallele(l, "Lecture des dates", progression, stop, ::lireFichier).also(::reperer)
}

private val RE_COPIE = Regex("sauvegarde|backup|archive|copie", RegexOption.IGNORE_CASE)

/** Date écrite dans le nom du dossier daté le plus proche. */
fun dateDuDossier(f: File, racine: File): Moment? {
    var d = f.parentFile
    while (d != null) {
        // « Sauvegarde 2018 » donne la date de la copie, pas celle des photos
        if (!RE_COPIE.containsMatchIn(d.name)) dateDansTexte(d.name)?.let { return it.first }
        if (d == racine) return null
        d = d.parentFile
    }
    return null
}

private val JOUR: Duration = Duration.ofDays(1)

internal fun marge(p: Precision): Duration = when (p) {
    Precision.MOIS -> JOUR.multipliedBy(5)
    Precision.ANNEE -> JOUR.multipliedBy(10)
    else -> JOUR
}

/** Date que prend un appareil dont l'horloge n'a jamais été réglée : 8 décembre 2002 (puce MediaTek), ou 1er janvier à minuit. */
private fun horlogeRemise(p: LocalDateTime) =
    p.toLocalDate() == LocalDate.of(2002, 12, 8) || p.dayOfYear == 1 && p.hour == 0

/** Remplit les anomalies, la date retenue et sa source. */
fun evaluer(f: Fichier, utiliserModif: Boolean = false) {
    f.duNom = if (f.prise == null) dateDuNomLarge(f.nom) else dateDuNom(f.nom)
    f.duDossier = dateDuDossier(f.chemin, f.racine)
    val a = f.anomalies
    a.clear()
    val p = f.prise
    val nom = f.duNom
    val dos = f.duDossier
    var fiable = p != null
    var nomOk = false
    val modifie = if (f.video) "Vidéo modifiée" else "Photo modifiée"
    if (f.media) {
        if (p == null) a[Anomalie.SANS_DATE] = "Aucune date de prise de vue dans le fichier"
        else {
            // après correction, la date de numérisation reste dans la date secondaire
            val sec = f.secondaire
            val secLoin = sec != null && Duration.between(sec, p).abs() > JOUR
            // photo ancienne datée exprès : numérisée puis corrigée, même date dans le nom, ou « midi » (jour choisi à la main)
            val voulue = f.scan && secLoin || nom != null && nom.ecart(p) <= JOUR || p.hour == 12 && p.minute == 0 && p.second == 0
            if (p.year < 1990 && !voulue || p > LocalDateTime.now().plusDays(1)) {
                a[Anomalie.IMPOSSIBLE] = "Prise de vue annoncée le ${p.jour()}"
                fiable = false
            }
            if (f.scan && !secLoin) {
                a[Anomalie.SCAN] = "Le ${p.jour()} est la date de numérisation, pas celle de la photo"
                fiable = false
            }
            if (nom != null) {
                val e = nom.ecart(p)
                val tol = Duration.ofSeconds(120 + (if (f.video) f.duree.toLong() else 0))
                // vidéos : certains appareils écrivent l'heure locale au lieu de l'heure universelle
                val fuseau = f.video && (1L..2L).any { e.minusHours(it).abs() <= tol }
                nomOk = e <= tol || fuseau
                if (!nomOk) {
                    a[Anomalie.NOM] = "Le nom dit ${nom.texte()}, la photo dit ${p.complet()}"
                    if (nom.p == Precision.ANNEE || nom.p == Precision.MOIS || e > JOUR && horlogeRemise(p)) fiable = false
                }
            }
            if (!f.scan && secLoin) a[Anomalie.SECONDAIRE] = "Une autre date est inscrite dans la photo : ${sec!!.complet()}"
            if (Duration.between(f.modif, p) > Duration.ofMinutes(1584))
                a[Anomalie.AVANT] = "$modifie le ${f.modif.jour()}, avant la prise de vue (${p.jour()})"
        }
    }
    val ref = p ?: nom?.takeIf { it.p == Precision.SECONDE || it.p == Precision.JOUR }?.d
    if (f.media && dos != null && ref != null && dos.ecart(ref) > marge(dos.p)) {
        a[Anomalie.DOSSIER] = "Le dossier dit ${dos.texte()}, la photo dit ${ref.jour()}"
        if (p != null && !(nom != null && nomOk)) fiable = false    // horloge d'appareil probablement déréglée
    }
    f.voisins?.let { a[Anomalie.VOISINS] = it.first; fiable = false }
    val base = if (fiable) Moment(p!!) else nom
    if (f.media && base != null && Anomalie.AVANT !in a && Duration.between(base.bornes().second, f.modif) > JOUR.multipliedBy(2))
        a[Anomalie.COPIE] = "Le fichier est daté du ${f.modif.jour()}, la photo du ${base.texte()}"
    val man = f.manuelle
    when {
        man != null -> { f.retenue = man; f.source = "choisie par vous" }
        fiable -> { f.retenue = Moment(p!!); f.source = "prise de vue" }
        nom != null -> { f.retenue = nom; f.source = "nom du fichier" }
        f.voisins?.second != null -> { f.retenue = f.voisins!!.second; f.source = "photos voisines" }
        utiliserModif && f.media && p == null && !(dos != null && dos.ecart(f.modif) > marge(dos.p)) -> {
            f.retenue = Moment(f.modif); f.source = "date du fichier"
        }
        else -> { f.retenue = null; f.source = "" }
    }
}

fun nombre(n: Int, un: String, plusieurs: String = un + "s") = if (n < 2) "$n $un" else "%,d %s".format(java.util.Locale.FRANCE, n, plusieurs)
fun fichiers(n: Int) = nombre(n, "fichier")

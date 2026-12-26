package fr.mediasort.ui

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import fr.mediasort.moteur.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

sealed interface Ecran {
    data object Accueil : Ecran
    data object Bilan : Ecran
    data object Dates : Ecran
    data object Noms : Ecran
    data object Ranger : Ecran
    data object Rassembler : Ecran
    data object Sauver : Ecran
    data object Dossiers : Ecran
    data object TriRapide : Ecran
    data object Documents : Ecran
    data object Menage : Ecran
    data object Doublons : Ecran
    data object Carte : Ecran
    data object Sauvegarde : Ecran
    data object Abimes : Ecran
    data object Tous : Ecran
    data object Place : Ecran
    data object Ratees : Ecran
    data object Lieu : Ecran
    class Musique(val atelier: Atelier) : Ecran
    class EditerTags(val l: List<Morceau>) : Ecran
    /** Remplir le tag [tag] de chaque morceau de [l], l'un après l'autre. */
    class Completer(val tag: Tag, val l: List<Morceau>) : Ecran {
        var rang by mutableIntStateOf(0)
        var choix by mutableStateOf<Map<Morceau, String>>(emptyMap())
    }
    /** Recherche des tags d'un album, ou d'un seul titre, sur Internet. */
    class Album(val l: List<Morceau>) : Ecran {
        val seul = l.size == 1 && l[0].t(Tag.ALBUM).isEmpty()
        private val lus = tagsDuNom(l[0].nom) + l[0].tags
        var artiste by mutableStateOf(l.map { it.t(Tag.ARTISTE_ALBUM).ifEmpty { it.t(Tag.ARTISTE) } }.filter { it.isNotEmpty() && it != DIVERS }.let { x ->
            // une compilation se cherche mieux sans artiste
            if (x.distinctBy(::cle).size > 2) "" else x.firstOrNull() ?: lus[Tag.ARTISTE].orEmpty().takeIf { seul }.orEmpty()
        })
        var texte by mutableStateOf(if (seul) lus[Tag.TITRE].orEmpty() else l[0].t(Tag.ALBUM))
        var editions by mutableStateOf<List<Edition>?>(null)
        var edition by mutableStateOf<Edition?>(null)
        var image by mutableStateOf<Pochette?>(null)
        var pistes by mutableStateOf<Map<Morceau, Piste>>(emptyMap())
        var remplacer by mutableStateOf(false)
        var avecImage by mutableStateOf(true)
    }
    data object Corbeille : Ecran
    data object Aide : Ecran
    class Detail(val f: Fichier) : Ecran
    /** Photos comparées deux par deux : la photo [tenue] contre la suivante. */
    class Comparer(val g: Groupe) : Ecran {
        val photos = listOf(g.proposee ?: g.chemins[0]).let { it + (g.chemins - it.toSet()) }
        var tenue by mutableStateOf(photos[0])
        var rang by mutableIntStateOf(1)
    }
    class ChoixDossier(val titre: String, val depart: File?, val choisi: (File) -> Unit) : Ecran
}

class Tache(val titre: String) {
    var texte by mutableStateOf("Un instant…")
    var n by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    var arret by mutableStateOf(false)
}

/** Compte rendu affiché après une action. */
class Message(
    val titre: String, val texte: String = "", val erreurs: List<String> = emptyList(), val annulable: Boolean = false,
    val bouton: String = "", val action: () -> Unit = {}
)

/** Où va la sauvegarde. [adresse] : un chemin pour une carte SD, ou l'adresse donnée par le sélecteur d'Android. */
class Destination(val adresse: String, val nom: String)

private val VOTRE_CHOIX = listOf("votre choix")

class Modele(app: Application) : AndroidViewModel(app) {
    private val ctx: Context get() = getApplication()
    private val reglages = app.getSharedPreferences("mediasort", 0)

    var accesFichiers by mutableStateOf(false)
    var accesLieux by mutableStateOf(false)
    val pile = mutableStateListOf<Ecran>(Ecran.Accueil)
    var volumes by mutableStateOf<List<Pair<File, String>>>(emptyList())
    var racine by mutableStateOf(Environment.getExternalStorageDirectory())
        private set
    var tache by mutableStateOf<Tache?>(null)
    var message by mutableStateOf<Message?>(null)
    var derniere by mutableStateOf<Pair<String, String>?>(null)
    var jetes by mutableIntStateOf(0)

    /** Augmente à chaque changement des fichiers lus : les listes se recalculent. */
    var version by mutableIntStateOf(0)
    var fichiers by mutableStateOf<List<Fichier>?>(null)
    var partiel by mutableStateOf(false)
    var controlePartiel by mutableStateOf(false)
    private var racineAvant: File? = null
    private var arrete = false
    private var avecTout = false
    var utiliserModif by mutableStateOf(false)

    // résultats gardés quand on ouvre une photo puis qu'on revient
    var doublons by mutableStateOf<List<Groupe>?>(null)
    var aJeter by mutableStateOf<Set<File>>(emptySet())
    var controles by mutableStateOf<List<Controle>?>(null)
    var bilan by mutableStateOf<Bilan?>(null)
    var bilanRacine: File? = null
    var eparpilles by mutableStateOf<Eparpilles?>(null)
    var planSauvegarde by mutableStateOf<PlanSauvegarde?>(null)
    var placeLibre: Long? = null
    private var coffre: Coffre? = null
    var destination by mutableStateOf<Destination?>(null)
        private set
    var dossiers by mutableStateOf<Dossiers?>(null)
    var dossiersCoches by mutableStateOf<Set<File>>(emptySet())
    var tri by mutableStateOf<ATrier?>(null)
    var triFaits by mutableStateOf<List<File>>(emptyList())
        private set
    private val carnet by lazy { CarnetTri() }
    var documents by mutableStateOf<List<DocumentLu>?>(null)
    var documentsCoches by mutableStateOf<Set<DocumentLu>>(emptySet())
    var gros by mutableStateOf<List<Gros>?>(null)
    var ratees by mutableStateOf<List<Ratee>?>(null)
    var musique by mutableStateOf<List<Morceau>?>(null)
    var morceauxCoches by mutableStateOf<Set<Morceau>>(emptySet())

    init {
        Internet.version = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()
        Geo.ouvrir = { ctx.assets.open(it) }
        preparerPdf(ctx)
        reprendre()
        reglages.getString("dossier", null)?.let { File(it) }?.takeIf { it.isDirectory }?.let { racine = it }
        reglages.getString("sauvegarde", null)?.let { a -> destination = Destination(a, reglages.getString("sauvegarde_nom", null).orEmpty()) }
    }

    /** À chaque retour dans l'application : autorisations, cartes mémoire, dernière action. */
    fun reprendre() {
        fun a(p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
        accesFichiers = if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else a(Manifest.permission.WRITE_EXTERNAL_STORAGE) && a(Manifest.permission.READ_EXTERNAL_STORAGE)
        accesLieux = Build.VERSION.SDK_INT < 29 || a(Manifest.permission.ACCESS_MEDIA_LOCATION)
        val interne = Environment.getExternalStorageDirectory()
        val v = arrayListOf(interne to "Mémoire du téléphone")
        if (Build.VERSION.SDK_INT >= 30) {
            for (x in ctx.getSystemService(StorageManager::class.java).storageVolumes) {
                val d = x.directory ?: continue
                if (d != interne) v += d to (x.getDescription(ctx) ?: "Carte mémoire")
            }
        } else for (d in ctx.getExternalFilesDirs(null).filterNotNull()) {
            val r = File(d.path.substringBefore("/Android/data"))
            if (r != interne) v += r to "Carte mémoire"
        }
        volumes = v
        Lieux.volumes = v.map { it.first }
        Lieux.base = File(interne, ".MediaSort")
        if (accesFichiers) viewModelScope.launch { rafraichir() }
    }

    private suspend fun rafraichir() {
        val (d, n) = withContext(Dispatchers.IO) { dernierJournal()?.let(::titreJournal) to Corbeille.contenu().size }
        derniere = d
        jetes = n
    }

    // ------------------------------------------------ navigation

    fun aller(e: Ecran) { pile += e }

    fun retour() {
        if (pile.size > 1) pile.removeAt(pile.lastIndex)
        // chaque étape du grand ménage repart de zéro, comme depuis l'accueil
        if (pile.size == 1 || pile.last() == Ecran.Menage) { tri = null; triFaits = emptyList(); documents = null; documentsCoches = emptySet(); doublons = null; aJeter = emptySet(); controles = null; bilan = null; eparpilles = null; planSauvegarde = null; coffre = null; dossiers = null; dossiersCoches = emptySet(); gros = null; ratees = null; musique = null; morceauxCoches = emptySet() }
    }

    /** L'accueil, ou le grand ménage s'il est en cours. */
    fun accueil() { while (pile.size > 1 && pile.last() != Ecran.Menage) retour() }

    fun choisirRacine(d: File) {
        racine = d
        fichiers = null
        reglages.edit().putString("dossier", d.path).apply()
    }

    fun nomDossier(d: File): String {
        if (d == volumes.firstOrNull()?.first) return "Tout le téléphone"
        volumes.find { it.first == d }?.let { return it.second }
        val v = Lieux.volumeDe(d)
        val r = d.path.removePrefix(v.path).trimStart('/')
        if (r == "DCIM") return "Appareil photo"
        val carte = volumes.drop(1).find { it.first == v }?.let { it.second + " / " }.orEmpty()
        return carte + r.replace("/", " / ")
    }

    // ------------------------------------------------ grand ménage

    private var suivi: SuiviMenage? = null
    val menage get() = suivi ?: SuiviMenage(racine).also { suivi = it }
    var menageVersion by mutableIntStateOf(0)
        private set
    /** L'étape dont l'outil vient d'être ouvert. */
    var etapeVue by mutableStateOf<EtapeMenage?>(null)
        private set

    fun ouvrirMenage() { suivi = null; etapeVue = null; aller(Ecran.Menage) }
    fun choisirMenage(d: File) { menage.choisir(d); etapeVue = null; menageVersion++ }
    fun faireEtape(e: EtapeMenage, ou: Ecran) {
        val d = if (e == EtapeMenage.COPIE || e == EtapeMenage.RASSEMBLER) menage.dossier else menage.cible()
        if (racine != d) choisirRacine(d)
        etapeVue = e
        aller(ou)
    }
    fun noterEtape(e: EtapeMenage) { menage.noter(e); etapeVue = null; menageVersion++ }
    fun passerEtape(e: EtapeMenage) { menage.passer(e); etapeVue = null; menageVersion++ }
    fun recommencerMenage() { menage.recommencer(); etapeVue = null; menageVersion++ }

    /** Un outil a fini son travail : s'il a été ouvert depuis le grand ménage, l'étape est faite. */
    private fun etapeFaite(e: EtapeMenage, cible: File? = null) {
        if (Ecran.Menage !in pile || etapeVue != e) return
        menage.noter(e, if (e == EtapeMenage.COPIE) "" else dernierJournal()?.name.orEmpty(), cible)
        menageVersion++
    }

    // ------------------------------------------------ travail en arrière-plan

    fun <T> lancer(titre: String, travail: suspend CoroutineScope.(Progression, Stop) -> T, fin: (T) -> Unit) {
        if (tache != null) return
        val t = Tache(titre)
        tache = t
        var dernier = 0L
        val p: Progression = { x, n, total ->
            val m = System.currentTimeMillis()
            if (m - dernier > 80 || n == total) { dernier = m; t.texte = x; t.n = n; t.total = total }
        }
        viewModelScope.launch {
            try {
                val r = withContext(Dispatchers.IO) { travail(p) { t.arret } }
                rafraichir()
                tache = null
                arrete = t.arret
                fin(r)
            } catch (e: IOException) {
                tache = null
                message = Message("Impossible de terminer", e.raison().replaceFirstChar { it.uppercase() })
            } catch (_: OutOfMemoryError) {
                tache = null
                message = Message("Pas assez de mémoire", "Choisissez un dossier plus petit.")
            }
        }
    }

    /** Lit le dossier si ce n'est pas déjà fait. */
    fun charger(tout: Boolean, force: Boolean = false) {
        if (!force && fichiers != null && avecTout == tout) return
        fichiers = null
        val r = racine
        lancer("Lecture de vos fichiers", { p, s ->
            analyser(r, tout, p, s).also { l -> if (utiliserModif) l.forEach { evaluer(it, true) } }
        }) { l ->
            avecTout = tout
            partiel = arrete
            fichiers = l
            version++
        }
    }

    fun reevaluer(l: List<Fichier>) { l.forEach { evaluer(it, utiliserModif) }; version++ }

    private fun signaler(l: Collection<File>) {
        if (l.isNotEmpty()) MediaScannerConnection.scanFile(ctx, l.map { it.path }.toTypedArray(), null, null)
    }

    // ------------------------------------------------ actions

    fun corriger(l: List<Fichier>, redater: Boolean) {
        val avant = l.map { it.chemin }
        lancer("Correction des dates", { p, s -> corrigerDates(l, redater, p, s) }) { r -> corrige(avant, l, r) }
    }

    private fun corrige(avant: List<File>, l: List<Fichier>, r: Corrections) {
        signaler((avant + l.map { it.chemin }).distinct())
        suivre(avant, l)
        // une copie corrigée n'est plus forcément identique aux autres
        val x = l.mapTo(HashSet()) { it.chemin }
        if (r.internes > 0 && doublons?.any { g -> g.identiques && g.chemins.any { it in x } } == true) { doublons = null; aJeter = emptySet() }
        version++
        val t = listOfNotNull(
            if (r.internes > 0) "${nombre(r.internes, "date inscrite", "dates inscrites")} dans vos photos et vidéos." else null,
            if (r.redates > 0) "${nombre(r.redates, "fichier remis", "fichiers remis")} à la bonne date." else null,
            if (r.renommes > 0) "Date corrigée dans le nom de ${fichiers(r.renommes)}." else null
        ).joinToString("\n")
        val n = r.internes + r.redates + r.renommes
        if (n > 0) etapeFaite(EtapeMenage.DATES)
        message = Message(if (n > 0) "C’est fait" else "Rien n’a changé", t, r.erreurs, n > 0)
    }

    fun renommerFichiers(l: List<Fichier>) {
        val avant = l.map { it.chemin }
        lancer("Changement des noms", { p, s -> renommer(l, p, s) }) { (n, e) ->
            signaler(avant + l.map { it.chemin })
            suivre(avant, l)
            reevaluer(l)
            message = Message(if (n > 0) "C’est fait" else "Rien n’a changé", nombre(n, "fichier renommé", "fichiers renommés") + ".", e, n > 0)
        }
    }

    fun rangerFichiers(plan: List<Etape>, vider: Boolean) {
        val avant = plan.map { it.fichier.chemin }
        val r = racine
        lancer("Rangement", { p, s -> ranger(plan, r, vider, p, s) }) { (n, e) ->
            signaler(avant + plan.map { it.fichier.chemin })
            suivre(avant, plan.map { it.fichier })
            reevaluer(plan.map { it.fichier })
            if (n > 0) etapeFaite(EtapeMenage.RANGER)
            message = Message(if (n > 0) "C’est rangé" else "Rien n’a changé", nombre(n, "fichier rangé", "fichiers rangés") + ".", e, n > 0)
        }
    }

    fun chercherEparpilles(dest: File) {
        val r = racine
        eparpilles = null
        lancer("Recherche des fichiers", { p, s -> chercherEparpilles(r, dest, p, s) }) {
            if (arrete) { retour(); message = Message("Recherche arrêtée", "Rien n’a été modifié.") } else eparpilles = it
        }
    }

    fun rassembler(plan: List<Etape>, dest: File, vider: Boolean) {
        val avant = plan.map { it.fichier.chemin }
        val r = racine
        lancer("Rassemblement", { p, s -> ranger(plan, r, vider, p, s, "Rassemblement") }) { (n, e) ->
            signaler(avant + plan.map { it.fichier.chemin })
            val enMenage = Ecran.Menage in pile
            if (n > 0 && n == plan.size) etapeFaite(EtapeMenage.RASSEMBLER, dest)
            accueil()
            // la suite se fait sur le nouveau dossier
            if (n > 0) { racineAvant = r; choisirRacine(dest) }
            message = Message(if (n == 0) "Rien n’a changé" else if (n < plan.size) "Rassemblement incomplet" else "Tout est rassemblé", nombre(n, "fichier réuni", "fichiers réunis") + " dans « ${nomDossier(dest)} »." +
                if (n > 0 && !enMenage) " MediaSort travaille maintenant sur ce dossier : vous pouvez y chercher les doublons, puis ranger vos photos par date." else "",
                e, n > 0, if (n > 0 && !enMenage) "Chercher les doublons" else "") { aller(Ecran.Doublons) }
        }
    }

    // ------------------------------------------------ sauvegarde

    /** Les autres mémoires où l'on peut écrire directement. */
    fun cartes() = Lieux.volumeDe(racine).let { ici -> volumes.map { it.first }.filter { it != ici && it.canWrite() } }

    private fun destiner(d: Destination) {
        destination = d
        planSauvegarde = null
        reglages.edit().putString("sauvegarde", d.adresse).putString("sauvegarde_nom", d.nom).apply()
    }

    fun choisirCarte(d: File) = destiner(Destination(d.path, nomDossier(d)))

    fun choisirCle(u: Uri) {
        val (volume, chemin) = CoffreDocuments.place(u) ?: (null to "")
        val source = Lieux.volumeDe(racine)
        if (if (volume == "primary") source == volumes[0].first else volume != null && source.name == volume) {
            message = Message("C’est la même mémoire", "Une sauvegarde doit être ailleurs que les originaux : si le téléphone est perdu, elle serait perdue avec lui. Choisissez une clé USB ou une carte SD.")
            return
        }
        // une carte que l'on sait lire directement : plus rapide que par le sélecteur
        val carte = volumes.find { volume != null && it.first.name == volume && it.first.canWrite() }?.first?.let { File(it, chemin) }
        if (carte != null) return choisirCarte(if (carte.name == SAUVEGARDE) carte.parentFile!! else carte)
        try {
            ctx.contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: SecurityException) { }      // il faudra seulement la choisir de nouveau la prochaine fois
        val racineCle = ctx.getSystemService(StorageManager::class.java).storageVolumes.find { it.uuid == volume }?.getDescription(ctx) ?: "Clé USB"
        destiner(Destination(u.toString(), listOf(racineCle, chemin.replace("/", " / ")).filter { it.isNotEmpty() }.joinToString(" / ")))
    }

    fun preparerLaSauvegarde() {
        val d = destination ?: return
        val r = racine
        planSauvegarde = null
        val v = Lieux.volumeDe(r)
        if (!d.adresse.startsWith("content:") && Lieux.volumeDe(File(d.adresse)) == v) {
            message = Message("C’est la même mémoire", "Une sauvegarde doit être ailleurs que les originaux. Choisissez une clé USB ou une autre carte.")
            return
        }
        val nom = if (v == volumes[0].first) "Téléphone ${Build.MODEL}" else "Carte ${v.name}"
        lancer("Préparation de la sauvegarde", { p, s ->
            val c = if (d.adresse.startsWith("content:")) CoffreDocuments(ctx, Uri.parse(d.adresse)) else CoffreFichiers(File(d.adresse))
            if (!c.disponible()) throw IOException("« ${d.nom} » est introuvable. Branchez la clé ou la carte, attendez quelques secondes et réessayez. Si cela ne suffit pas, choisissez-la de nouveau.")
            try { Triple(c, preparerSauvegarde(r, c, nom, p, s), c.libre()) } catch (_: Arret) { null }
        }) { x -> if (x != null) { coffre = x.first; placeLibre = x.third; planSauvegarde = x.second; if (x.second.copies.isEmpty()) sauvegardeFaite(x.second) } }
    }

    /** Une sauvegarde d'un autre dossier, ou à laquelle il manque des fichiers, ne compte pas pour le grand ménage. */
    private fun sauvegardeFaite(p: PlanSauvegarde) {
        if (p.illisibles.isEmpty() && (menage.dossier.path + "/").startsWith(racine.path + "/")) etapeFaite(EtapeMenage.COPIE)
    }

    fun faireLaSauvegarde() {
        val plan = planSauvegarde ?: return
        val c = coffre ?: return
        lancer("Sauvegarde", { p, s -> sauvegarder(plan, c, p, s) }) { r ->
            planSauvegarde = null
            if (!r.interrompu && r.erreurs.isEmpty()) sauvegardeFaite(plan)
            val fait = nombre(r.copies, "fichier copié et contrôlé", "fichiers copiés et contrôlés") + "." +
                if (r.bouges > 0) " " + nombre(r.bouges, "copie remise à la bonne place", "copies remises à la bonne place") + "." else ""
            message = if (r.interrompu) Message("Sauvegarde arrêtée avant la fin", "$fait Relancez-la pour copier le reste.", r.erreurs)
            else if (r.erreurs.isEmpty()) Message("Sauvegarde terminée", "$fait Votre sauvegarde est à jour.")
            else Message("Sauvegarde incomplète", fait, r.erreurs)
        }
    }

    // ------------------------------------------------ dossiers vides ou en double

    fun chercherLesDossiers() {
        val r = racine
        lancer("Recherche des dossiers", { p, s -> try { chercherDossiers(r, p, s) } catch (_: Arret) { null } }) {
            if (it == null) { retour(); message = Message("Recherche arrêtée", "Rien n’a été modifié.") }
            else { dossiersCoches = it.vides.toSet(); dossiers = it }
        }
    }

    fun retirerLesDossiers() {
        val d = dossiers ?: return
        val l = dossiersCoches
        val touches = d.doubles.flatMap { it.chemins }.filter { it in l }
        lancer("Retrait des dossiers", { p, s ->
            val f = touches.flatMap { x -> x.walk().filter { it.isFile }.toList() }
            retirerDossiers(d, l, p, s) to f
        }) { (r, f) ->
            signaler(f)
            fichiers = null
            dossiers = null
            version++
            retour()
            message = Message(if (r.first.isEmpty()) "Rien n’a changé" else "C’est fait", nombre(r.first.size, "dossier retiré", "dossiers retirés") + ".", r.second, r.first.isNotEmpty())
        }
    }

    // ------------------------------------------------ documents

    private var documentsDe: Triple<File, File, Boolean>? = null
    var photosDePapiers by mutableStateOf(false)

    fun chercherDocuments(dest: File) {
        val r = racine
        // retour du choix d'un dossier sans rien changer : les classements faits à la main restent
        if (documents != null && documentsDe == Triple(r, dest, photosDePapiers)) return
        val photos = photosDePapiers
        documentsDe = Triple(r, dest, photos)
        // les classements faits à la main survivent à une nouvelle recherche
        val choisis = documents.orEmpty().filter { it.classement.mots == VOTRE_CHOIX }.associate { it.fichier.chemin to it.classement }
        documents = null
        documentsCoches = emptySet()
        chercher("Lecture des documents", { p, s ->
            // le classement des scans reste dans la partie privée de l'application
            LecteurAndroid(ctx).use { chercherDocuments(r, dest, p, s, it, MemoireScans(File(ctx.noBackupFilesDir, "scans.txt")), photos) }
        }) { x ->
            val l = x.map { d -> choisis[d.fichier.chemin]?.let { DocumentLu(d.fichier, it, d.lecture) } ?: d }
            documentsCoches = l.filterTo(HashSet()) { it.classement.sure }
            documents = l
        }
    }

    fun reclasser(d: DocumentLu, categorie: String) {
        val n = DocumentLu(d.fichier, Classement(categorie, true, VOTRE_CHOIX), d.lecture)
        documents = documents?.map { if (it == d) n else it }
        documentsCoches = documentsCoches - d + n
    }

    fun rangerDocuments(dest: File, vider: Boolean) {
        val l = documentsCoches.sortedBy { it.fichier.chemin.path }
        val avant = l.map { it.fichier.chemin }
        val r = racine
        lancer("Rangement des documents", { p, s -> ranger(planifierDocuments(l.map { it.fichier to it.classement.categorie }, dest), r, vider, p, s, "Rangement des documents") }) { (n, e) ->
            signaler(avant + l.map { it.fichier.chemin })
            fichiers = null
            version++
            accueil()
            message = Message(if (n > 0) "C’est rangé" else "Rien n’a changé", nombre(n, "document rangé", "documents rangés") + " dans « ${nomDossier(dest)} ».", e, n > 0)
        }
    }

    // ------------------------------------------------ tri rapide

    fun chercherTri() {
        val r = racine
        triFaits = emptyList()
        chercher("Recherche des photos", { p, s -> chercherATrier(r, carnet, p, s) }) { tri = it }
    }

    fun trier(f: File, garder: Boolean) {
        val t = tri ?: return
        if (t.restantes.firstOrNull() != f) return      // deux gestes trop rapprochés
        carnet.noter(f, garder)
        triFaits = triFaits + f
        tri = ATrier(t.restantes.drop(1), if (garder) t.aJeter else t.aJeter + f, t.gardees + if (garder) 1 else 0)
    }

    fun revenirTri() {
        val t = tri ?: return
        val f = triFaits.lastOrNull() ?: return
        val garde = carnet.choixDe(f) == true
        carnet.noter(f, null)
        triFaits = triFaits.dropLast(1)
        tri = ATrier(listOf(f) + t.restantes, t.aJeter - f, t.gardees - if (garde) 1 else 0)
    }

    fun revoirTri() { carnet.toutOublier(); tri = null; chercherTri() }

    fun jeterTri() {
        val t = tri ?: return
        // une photo changée depuis le choix n'est plus celle que l'on a écartée
        val l = t.aJeter.filter { carnet.choixDe(it) == false }
        jeter(l) {
            val partis = t.aJeter.filterTo(HashSet()) { !it.exists() }
            carnet.oublier(partis)
            triFaits = triFaits - partis
            tri = ATrier(t.restantes, t.aJeter.filter { it !in partis }, t.gardees)
        }
    }

    fun chercherDoublons(genre: String?, images: Boolean) {
        val r = racine
        doublons = null
        lancer("Recherche des doublons", { p, s ->
            p("Recherche des fichiers", 0, 0)
            val l = lister(r, true, s).filter { genre == null || typeDe(it) == genre }
            val g = identiques(l, p, s)
            if (images && !s()) g + semblables(l, g, p, s, { verifier(it, DecodeurAndroid).sante.let { x -> x == Sante.ABIME || x == Sante.DOUTE } }, ::signer) else g
        }) { g ->
            aJeter = emptySet()
            doublons = if (arrete) null else g
        }
    }

    /** Une recherche arrêtée en route ramène à l'accueil : une liste incomplète tromperait. */
    private fun <T> chercher(titre: String, travail: (Progression, Stop) -> T, fin: (T) -> Unit) = lancer(titre, { p, s -> travail(p, s) }) {
        if (arrete) { accueil(); message = Message("Recherche arrêtée", "Rien n’a été modifié.") } else fin(it)
    }

    fun chercherPlace() { val r = racine; if (gros == null) chercher("Recherche des gros fichiers", { p, s -> chercherGros(r, p, s) }) { gros = it } }
    fun chercherRatees() { val r = racine; if (ratees == null) chercher("Examen des photos", { p, s -> chercherRatees(r, p, s, ::grisDe) }) { ratees = it } }
    fun chercherMusique() { val r = racine; if (musique == null) chercher("Lecture de votre musique", { p, s -> chercherMusique(r, p, s) }) { musique = it } }

    fun donnerLieu(l: List<Pair<Fichier, Pair<Double, Double>>>) =
        lancer("Ajout du lieu", { p, s -> inscrireLieux(l, p, s) }) { (n, e) ->
            signaler(l.map { it.first.chemin })
            version++
            message = Message(if (n > 0) "C’est fait" else "Rien n’a changé", if (n > 0) "Lieu ajouté à ${nombre(n, "photo")}. ${if (n > 1) "Vous les verrez" else "Vous la verrez"} sur la carte." else "", e, n > 0)
        }

    fun ecrireTags(l: List<Morceau>) = lancer("Écriture des tags", { p, s -> inscrireTags(l, p, s) }) { (n, e) ->
        signaler(l.map { it.chemin })
        version++
        message = Message(if (n > 0) "C’est fait" else "Rien n’a changé", if (n > 0) "Tags inscrits dans ${fichiers(n)}." else "", e, n > 0)
    }

    fun corrigerTags(l: List<Souci>) = lancer("Préparation", { _, _ -> proposerCorrections(l) }) { ecrireTags(it) }

    /** Demandé une fois : la recherche envoie des mots à un site. */
    var internetPermis by mutableStateOf(reglages.getBoolean("internet", false))
        private set
    fun permettreInternet() { internetPermis = true; reglages.edit().putBoolean("internet", true).apply() }

    fun chercherAlbum(e: Ecran.Album) = lancer("Recherche sur Internet", { p, _ ->
        p("Interrogation de MusicBrainz", 0, 0)
        if (e.seul) Internet.chercherTitre(e.artiste, e.texte) else Internet.chercherAlbums(e.artiste, e.texte)
    }) { if (!arrete) {
        // les éditions qui ont autant de pistes que le dossier d'abord
        e.editions = it.sortedByDescending { x -> !e.seul && e.l.size > 3 && x.nbPistes == e.l.size && x.note >= 50 }
        e.edition = null
    } }

    fun chargerAlbum(e: Ecran.Album, id: String) = lancer("Recherche sur Internet", { p, _ ->
        p("Lecture de l’album", 0, 0)
        val x = Internet.charger(id)
        p("Lecture de la pochette", 0, 0)
        // les tags restent utiles sans l'image
        val image = try { Internet.pochette(x) } catch (_: IOException) { null }
        Triple(x, image, associer(e.l, x))
    }) { (x, image, pistes) -> if (!arrete) { e.image = image; e.pistes = pistes; e.edition = x } }

    fun controler() {
        val r = racine
        lancer("Contrôle des fichiers", { p, s -> chercherAbimes(r, DecodeurAndroid, p, s) }) { controlePartiel = arrete; controles = it }
    }

    /** Dates, doublons identiques et fichiers abîmés en une seule fois. */
    fun faireBilan() {
        val r = racine
        fichiers = null
        doublons = null
        controles = null
        lancer("Bilan du dossier", { p, s ->
            fun etape(n: Int): Progression = { x, i, t -> p("Étape $n sur 3. $x", i, t) }
            val l = analyser(r, false, etape(1), s)
            if (utiliserModif) l.forEach { evaluer(it, true) }
            val g = if (s()) emptyList() else { etape(2)("Recherche des fichiers", 0, 0); identiques(lister(r, true, s), etape(2), s) }
            val c = if (s()) emptyList() else chercherAbimes(r, DecodeurAndroid, etape(3), s)
            Triple(l, g, c)
        }) { (l, g, c) ->
            if (arrete) { retour(); message = Message("Bilan arrêté", "Rien n’a été modifié."); return@lancer }
            avecTout = false
            partiel = false
            controlePartiel = false
            fichiers = l
            aJeter = emptySet()
            doublons = g
            controles = c
            version++
        }
    }

    fun ouvrirDetail(f: File) = aller(Ecran.Detail(fichiers?.find { it.chemin == f } ?: lireFichier(f)))

    /** Les fichiers ont changé de nom ou de dossier : les résultats déjà affichés suivent. */
    private fun suivre(avant: List<File>, l: List<Fichier>) {
        val t = avant.zip(l.map { it.chemin }).toMap()
        fun n(f: File) = t[f] ?: f
        doublons = doublons?.map { g -> Groupe(g.identiques, g.chemins.map(::n), g.infos.mapKeys { n(it.key) }) }
        aJeter = aJeter.mapTo(HashSet(), ::n)
        controles = controles?.map { Controle(n(it.fichier), it.sante, it.raison) }
        gros = gros?.map { Gros(n(it.fichier), it.taille, it.date) }
        ratees = ratees?.map { Ratee(n(it.fichier), it.genre, it.taille, it.date) }
        musique?.forEach { x -> if (x.fichier !in l) x.fichier.chemin = n(x.chemin) }
    }

    fun jeterLesDoublons() {
        val g = doublons ?: return
        val l = aJeter
        lancer("Mise à la corbeille", { p, s -> jeterDoublons(g, l, p, s) }) { (ok, e) ->
            val x = ok.toSet()
            doublons = g.onEach { it.chemins = it.chemins - x }.filter { it.chemins.size > 1 }
            aJeter = l - x
            if (ok.isNotEmpty()) etapeFaite(EtapeMenage.DOUBLONS)
            finCorbeille(ok, e)
        }
    }

    fun jeter(l: List<File>, suite: () -> Unit = {}) =
        lancer("Mise à la corbeille", { p, s -> Corbeille.jeterTous(l, p, s) }) { (ok, e) ->
            if (ok.isNotEmpty()) etapeFaite(EtapeMenage.RATEES)
            finCorbeille(ok, e)
            if (ok.isNotEmpty()) suite()
        }

    private fun finCorbeille(ok: List<File>, e: List<String>) {
        signaler(ok)
        val x = ok.toSet()
        fichiers = fichiers?.filter { it.chemin !in x }
        controles = controles?.filter { it.fichier !in x }
        gros = gros?.filter { it.fichier !in x }
        ratees = ratees?.filter { it.fichier !in x }
        musique = musique?.filter { it.chemin !in x }
        version++
        message = Message(
            if (ok.isEmpty()) "Rien n’a changé" else "${fichiers(ok.size)} à la corbeille",
            if (ok.isEmpty()) "" else "La place sera libérée quand vous viderez la corbeille.", e, ok.isNotEmpty(),
            if (ok.isEmpty() || pile.last() == Ecran.Corbeille) "" else "Voir la corbeille"
        ) { aller(Ecran.Corbeille) }
    }

    fun annulerDerniere() = lancer("Annulation", { p, _ -> dernierJournal()?.let { it.name to annuler(it, p) } }) { x ->
        val (journal, r) = x ?: return@lancer
        menage.annuler(journal)
        menageVersion++
        signaler(r.touches)
        fichiers = null
        doublons = null
        controles = null
        accueil()
        // le dossier de travail vient peut-être de disparaître avec l'action annulée
        if (!racine.isDirectory) choisirRacine(racineAvant?.takeIf { it.isDirectory } ?: volumes[0].first)
        message = Message("Action annulée", nombre(r.retablis, "fichier rétabli", "fichiers rétablis") + ".", r.erreurs)
    }

    fun restaurer(l: List<Corbeille.Element>, fin: () -> Unit) = lancer("Restauration", { p, s ->
        val ok = ArrayList<File>(); val e = ArrayList<String>()
        for ((i, x) in l.withIndex()) {
            if (s()) break
            try { ok += Corbeille.restaurer(x) } catch (z: IOException) { e += "${x.origine.name} : ${z.raison()}" }
            p("Restauration", i + 1, l.size)
        }
        ok to e
    }) { (ok, e) ->
        signaler(ok)
        fichiers = null
        message = Message("${fichiers(ok.size)} de retour à sa place".let { if (ok.size > 1) it.replace("sa place", "leur place") else it }, "", e)
        fin()
    }

    fun viderCorbeille(l: List<Corbeille.Element>, fin: () -> Unit) = lancer("Suppression", { p, s ->
        val e = ArrayList<String>()
        for ((i, x) in l.withIndex()) {
            if (s()) break
            try { Corbeille.supprimer(x) } catch (z: IOException) { e += "${x.origine.name} : ${z.raison()}" }
            p("Suppression", i + 1, l.size)
        }
        e
    }) { e -> message = Message("Corbeille vidée", "", e); fin() }

    fun exporter(nom: String, lignes: List<List<String>>) {
        lancer("Export", { _, _ ->
            val d = File(volumes[0].first, "Download").also { it.mkdirs() }
            var f = File(d, "$nom.csv")
            var k = 1
            while (f.exists()) f = File(d, "$nom-${++k}.csv")
            f.writeText("\uFEFF" + lignes.joinToString("\r\n") { l -> l.joinToString(";") { "\"" + it.replace("\"", "\"\"") + "\"" } })
            f
        }) { f ->
            signaler(listOf(f))
            message = Message("Liste enregistrée", "Elle est dans vos téléchargements, sous le nom ${f.name}. Un tableur peut l’ouvrir.",
                bouton = "Partager") { partager(ctx, f) }
        }
    }
}

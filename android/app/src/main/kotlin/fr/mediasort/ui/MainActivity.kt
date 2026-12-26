package fr.mediasort.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.saveable.rememberSaveableStateHolder

class MainActivity : ComponentActivity() {
    private val m: Modele by viewModels()

    override fun onCreate(etat: Bundle?) {
        super.onCreate(etat)
        enableEdgeToEdge()
        setContent { Theme { Surface(Modifier.fillMaxSize(), color = Couleurs.creme) { Application(m) } } }
    }

    override fun onResume() {
        super.onResume()
        m.reprendre()
    }
}

@Composable
private fun Application(m: Modele) {
    if (!m.accesFichiers || !m.accesLieux) return Autorisations(m)
    BackHandler(m.pile.size > 1 && m.tache == null) { m.retour() }
    val e = m.pile.last()
    val garde = rememberSaveableStateHolder()
    // chaque écran garde sa position quand on ouvre une photo puis qu'on revient
    garde.SaveableStateProvider(m.pile.size.toString() + e::class.simpleName + ((e as? Ecran.Musique)?.atelier ?: "")) {
        when (e) {
            Ecran.Accueil -> Accueil(m)
            Ecran.Bilan -> EcranBilan(m)
            is Ecran.Comparer -> EcranComparer(m, e)
            Ecran.Dates -> EcranDates(m)
            Ecran.Noms -> EcranNoms(m)
            Ecran.Ranger -> EcranRanger(m)
            Ecran.Rassembler -> EcranRassembler(m)
            Ecran.Sauver -> EcranSauver(m)
            Ecran.Dossiers -> EcranDossiers(m)
            Ecran.TriRapide -> EcranTriRapide(m)
            Ecran.Documents -> EcranDocuments(m)
            Ecran.Menage -> EcranMenage(m)
            Ecran.Doublons -> EcranDoublons(m)
            Ecran.Carte -> EcranCarte(m)
            Ecran.Sauvegarde -> EcranSauvegarde(m)
            Ecran.Abimes -> EcranAbimes(m)
            Ecran.Tous -> EcranTous(m)
            Ecran.Place -> EcranPlace(m)
            Ecran.Ratees -> EcranRatees(m)
            Ecran.Lieu -> EcranLieu(m)
            is Ecran.Musique -> EcranMusique(m, e.atelier)
            is Ecran.EditerTags -> EcranEditer(m, e.l)
            is Ecran.Completer -> EcranCompleter(m, e)
            is Ecran.Album -> EcranAlbum(m, e)
            Ecran.Corbeille -> EcranCorbeille(m)
            Ecran.Aide -> EcranAide(m)
            is Ecran.Detail -> EcranDetail(m, e.f)
            is Ecran.ChoixDossier -> EcranDossier(m, e)
        }
    }
    m.tache?.let { Attente(it) }
    m.message?.let { Compte(m, it) }
}

@Composable
private fun Attente(t: Tache) {
    val v = LocalView.current
    DisposableEffect(t) { v.keepScreenOn = true; onDispose { v.keepScreenOn = false } }
    BackHandler { }
    AlertDialog({}, title = { Text(t.titre, fontWeight = FontWeight.Bold, fontSize = 21.sp) }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (t.arret) "Arrêt en cours…" else if (t.total > 0) "${t.texte} : ${t.n} sur ${t.total}" else t.texte)
            if (t.total > 0) LinearProgressIndicator({ t.n.toFloat() / t.total }, Modifier.fillMaxWidth().height(8.dp)) else LinearProgressIndicator(Modifier.fillMaxWidth().height(8.dp))
            Petit("Laissez MediaSort ouvert pendant ce temps.")
        }
    }, confirmButton = { BoutonSimple("Arrêter", actif = !t.arret) { t.arret = true } })
}

@Composable
private fun Compte(m: Modele, x: Message) {
    fun fermer() { m.message = null }
    AlertDialog(::fermer, title = { Text(x.titre, fontWeight = FontWeight.Bold, fontSize = 21.sp) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            if (x.texte.isNotEmpty()) Text(x.texte)
            if (x.erreurs.isNotEmpty()) {
                Text("${fr.mediasort.moteur.nombre(x.erreurs.size, "fichier laissé", "fichiers laissés")} de côté :", fontWeight = FontWeight.Bold)
                x.erreurs.take(30).forEach { Petit(it) }
                if (x.erreurs.size > 30) Petit("… et ${x.erreurs.size - 30} autres")
            }
        }
    }, confirmButton = {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            GrosBouton("OK", action = ::fermer)
            if (x.bouton.isNotEmpty()) BoutonSimple(x.bouton) { fermer(); x.action() }
            if (x.annulable) BoutonSimple("Annuler cette action") { fermer(); m.annulerDerniere() }
        }
    })
}

@Composable
private fun Autorisations(m: Modele) {
    val c = androidx.compose.ui.platform.LocalContext.current
    fun reglages(action: String) {
        try { c.startActivity(Intent(action, Uri.parse("package:" + c.packageName))) }
        catch (_: ActivityNotFoundException) { c.startActivity(Intent(Settings.ACTION_SETTINGS)) }
    }
    var refus by remember { mutableStateOf(false) }
    val demande = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { m.reprendre(); refus = !(m.accesFichiers && m.accesLieux) }
    fun demander() {
        if (refus) return reglages(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        demande.launch(buildList {
            if (Build.VERSION.SDK_INT >= 33) { add(Manifest.permission.READ_MEDIA_IMAGES); add(Manifest.permission.READ_MEDIA_VIDEO) }
            else add(Manifest.permission.READ_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT < 30) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACCESS_MEDIA_LOCATION)
        }.toTypedArray())
    }
    val deux = Build.VERSION.SDK_INT >= 30
    Column(Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), Arrangement.spacedBy(16.dp)) {
        Text("Bienvenue dans MediaSort", fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, color = Couleurs.bleu)
        Text("Pour trier vos photos et vos fichiers, MediaSort a besoin de votre accord. Vos fichiers ne sont jamais envoyés sur Internet.")
        if (deux) Carton {
            Text("1. Accès aux fichiers", fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Spacer(Modifier.height(6.dp))
            if (m.accesFichiers) Text("C’est fait.", color = Couleurs.bleu) else {
                Text("Sur l’écran qui s’ouvre, activez l’interrupteur, puis revenez ici.")
                Spacer(Modifier.height(12.dp))
                GrosBouton("Autoriser") { if (Build.VERSION.SDK_INT >= 30) reglages(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION) }
            }
        }
        if (!deux || m.accesFichiers) Carton {
            Text(if (deux) "2. Accès aux photos" else "Accès aux fichiers", fontWeight = FontWeight.Bold, fontSize = 19.sp)
            Spacer(Modifier.height(6.dp))
            Text(if (refus) "L’accord a été refusé. Ouvrez les réglages, puis « Autorisations », et autorisez toutes les photos et vidéos."
            else "Choisissez « Tout autoriser ». Cela permet aussi de lire le lieu des photos.")
            Spacer(Modifier.height(12.dp))
            GrosBouton(if (refus) "Ouvrir les réglages" else "Autoriser", action = ::demander)
        }
    }
}

private class Bouton(val texte: String, val icone: ImageVector, val ecran: Ecran, val precision: String = "")

private val TOUS_FICHIERS = listOf(
    Bouton("Faire la sauvegarde", Icons.Outlined.Save, Ecran.Sauver, "Sur une clé ou une carte SD"),
    Bouton("Vérifier une sauvegarde", Icons.Outlined.VerifiedUser, Ecran.Sauvegarde),
    Bouton("Dossiers vides ou en double", Icons.Outlined.FolderCopy, Ecran.Dossiers),
    Bouton("Fichiers abîmés", Icons.Outlined.BrokenImage, Ecran.Abimes),
    Bouton("Faire de la place", Icons.Outlined.CleaningServices, Ecran.Place),
    Bouton("Ranger les documents", Icons.Outlined.Description, Ecran.Documents, "Factures, banque, santé…"),
    Bouton("Voir tous les fichiers", Icons.Outlined.GridView, Ecran.Tous),
)

private val IMAGES = listOf(
    Bouton("Corriger les dates", Icons.Outlined.EditCalendar, Ecran.Dates),
    Bouton("Renommer", Icons.Outlined.DriveFileRenameOutline, Ecran.Noms),
    Bouton("Ranger par date", Icons.Outlined.CreateNewFolder, Ecran.Ranger),
    Bouton("Voir sur une carte", Icons.Outlined.Map, Ecran.Carte),
    Bouton("Ajouter un lieu", Icons.Outlined.AddLocationAlt, Ecran.Lieu, "Photos seulement"),
    Bouton("Trier les photos ratées", Icons.Outlined.BlurOn, Ecran.Ratees),
)

private val MUSIQUE = listOf(
    Bouton("Contrôler les tags", Icons.Outlined.FactCheck, Ecran.Musique(Atelier.CONTROLER), "Oublis et incohérences"),
    Bouton("Chercher sur Internet", Icons.Outlined.TravelExplore, Ecran.Musique(Atelier.INTERNET), "Tags et pochettes"),
    Bouton("Remplir les tags", Icons.Outlined.AutoFixHigh, Ecran.Musique(Atelier.REMPLIR), "D’après les noms"),
    Bouton("Nettoyer les tags", Icons.Outlined.TextFields, Ecran.Musique(Atelier.NETTOYER), "Majuscules, espaces, « feat. »"),
    Bouton("Renommer les morceaux", Icons.Outlined.DriveFileRenameOutline, Ecran.Musique(Atelier.RENOMMER), "D’après les tags"),
    Bouton("Ranger par artiste et album", Icons.Outlined.LibraryMusic, Ecran.Musique(Atelier.RANGER)),
)

/** Une partie de l'accueil : un bandeau de couleur avec son titre, puis ses boutons sur un fond pâle de la même couleur. */
@Composable
private fun Section(titre: String, detail: String, couleur: Color, contenu: @Composable ColumnScope.() -> Unit) = Column(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(couleur.copy(alpha = 0.16f).compositeOver(Color.White))
) {
    Column(Modifier.fillMaxWidth().background(couleur).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(titre, Modifier.semantics { heading() }, color = Color.White, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold)
        if (detail.isNotEmpty()) Text(detail, color = Color.White, fontSize = 14.sp, lineHeight = 18.sp)
    }
    Column(Modifier.padding(10.dp), Arrangement.spacedBy(10.dp), content = contenu)
}

@Composable
private fun Grille(m: Modele, boutons: List<Bouton>, couleur: Color) {
    for (paire in boutons.chunked(2)) Row(Modifier.height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
        for (b in paire) Column(
            Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp)).background(Color.White)
                .clickable(role = Role.Button) { m.aller(b.ecran) }.heightIn(min = 96.dp).padding(12.dp),
            Arrangement.SpaceBetween
        ) {
            Icon(b.icone, null, Modifier.size(34.dp), tint = couleur)
            Column(Modifier.padding(top = 8.dp)) {
                Text(b.texte, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
                if (b.precision.isNotEmpty()) Petit(b.precision)
            }
        }
    }
}

@Composable
private fun BoutonLarge(titre: String, detail: String, icone: ImageVector, couleur: Color, action: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White).clickable(role = Role.Button, onClick = action).padding(14.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Icon(icone, null, Modifier.size(36.dp), tint = couleur)
    Column(Modifier.padding(start = 14.dp)) {
        Text(titre, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold)
        Petit(detail)
    }
}

@Composable
private fun Accueil(m: Modele) {
    var annuler by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp)) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 12.dp), Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("MediaSort", Modifier.weight(1f), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Couleurs.bleu)
            IconButton({ m.aller(Ecran.Aide) }) { Icon(Icons.AutoMirrored.Outlined.HelpOutline, "Aide", tint = Couleurs.bleu) }
        }
        Section("Dossier", "", Couleurs.bleu) {
            BoutonLarge("Où chercher ?", m.nomDossier(m.racine), Icons.Outlined.FolderOpen, Couleurs.bleu) {
                m.aller(Ecran.ChoixDossier("Où chercher ?", m.racine) { m.choisirRacine(it) })
            }
            BoutonLarge("Faire le bilan", "Doublons, dates, fichiers abîmés", Icons.Outlined.Checklist, Couleurs.bleu) { m.aller(Ecran.Bilan) }
            BoutonLarge("Grand ménage", "Pas à pas, de la sauvegarde au rangement", Icons.Outlined.AutoAwesome, Couleurs.bleu) { m.ouvrirMenage() }
        }
        Section("Tous les fichiers", "Photos, vidéos, musique, documents…", Couleurs.vert) {
            BoutonLarge("Trouver les doublons", "Fichiers identiques et photos qui se ressemblent", Icons.Outlined.ContentCopy, Couleurs.vert) { m.aller(Ecran.Doublons) }
            BoutonLarge("Tout rassembler", "Des fichiers partout ? Réunissez-les dans un seul dossier", Icons.Outlined.MoveToInbox, Couleurs.vert) { m.aller(Ecran.Rassembler) }
            Grille(m, TOUS_FICHIERS, Couleurs.vert)
        }
        Section("Images et vidéos", "", Couleurs.orange) {
            BoutonLarge("Tri rapide", "Une photo à la fois : à droite on garde, à gauche on jette", Icons.Outlined.Swipe, Couleurs.orange) { m.aller(Ecran.TriRapide) }
            Grille(m, IMAGES, Couleurs.orange)
        }
        Section("Musique", "", Couleurs.violet) {
            BoutonLarge("Modifier les tags", "Titre, artiste, album, pochette, paroles…", Icons.Outlined.Edit, Couleurs.violet) { m.aller(Ecran.Musique(Atelier.MODIFIER)) }
            Grille(m, MUSIQUE, Couleurs.violet)
        }
    }
        // toujours visibles, même sur un petit écran
        Row(Modifier.padding(vertical = 8.dp).height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
            Secondaire("Annuler la dernière action", Icons.AutoMirrored.Outlined.Undo, m.derniere != null, Modifier.weight(1f)) { annuler = true }
            Secondaire(if (m.jetes > 0) "Corbeille (${m.jetes})" else "Corbeille", Icons.Outlined.Delete, true, Modifier.weight(1f)) { m.aller(Ecran.Corbeille) }
        }
    }
    val d = m.derniere
    if (annuler && d != null) Dialogue("Annuler la dernière action ?", "Oui, annuler", { annuler = false }, non = "Non, revenir", action = m::annulerDerniere) {
        Text("${d.first}, le ${d.second}.")
        Text("Tout sera remis comme avant.")
    }
}

@Composable
private fun Secondaire(t: String, i: ImageVector, actif: Boolean, modifier: Modifier, action: () -> Unit) = Row(
    modifier.fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(Color.White).clickable(actif, role = Role.Button, onClick = action)
        .heightIn(min = 64.dp).padding(14.dp), verticalAlignment = Alignment.CenterVertically
) {
    val c = if (actif) Couleurs.bleu else Color(0xFF8B9593)
    Icon(i, null, tint = c)
    Text(t, Modifier.padding(start = 10.dp), color = c, fontWeight = FontWeight.Bold, fontSize = 15.sp, lineHeight = 19.sp)
}

@Composable
private fun EcranAide(m: Modele) = Page("Aide", m::retour) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
        for ((t, x) in listOf(
            "Vous gardez toujours la main" to "MediaSort vous montre ce qu’il va faire avant d’agir. « Annuler la dernière action », sur l’accueil, remet tout comme avant.",
            "Où vont les fichiers jetés ?" to "Dans la corbeille de MediaSort. Ils y restent, et prennent de la place, jusqu’à ce que vous la vidiez. Pensez à la vider avant de désinstaller l’application.",
            "Comment marche la sauvegarde ?" to "« Faire la sauvegarde » copie sur une clé ou une carte ce qui est nouveau ou modifié, puis relit chaque copie. Tout se trouve dans « Sauvegarde MediaSort », dans des dossiers ordinaires : vous pouvez l’ouvrir sur un ordinateur. Rien n’y est jamais effacé, même si vous effacez l’original.",
            "Par où commencer ?" to "Par « Grand ménage ». Il enchaîne sauvegarde, rassemblement, doublons, photos ratées, dates et rangement. Vous pouvez passer une étape, vous arrêter et reprendre plus tard.",
            "Vous ne retrouvez plus rien ?" to "« Tout rassembler » déplace vos images, vidéos, documents et musiques dans un seul dossier, « Tout rassemblé », classés par type. Les fichiers cachés et ceux de WhatsApp et des autres applications restent à leur place.",
            "Pourquoi une date est-elle fausse ?" to "L’horloge de l’appareil était mal réglée, la photo a été numérisée, ou une copie a changé la date du fichier. MediaSort compare la date inscrite dans la photo, le nom du fichier et celui du dossier. Si une photo est datée très loin de ses voisines numérotées, elle est signalée aussi.",
            "Quelle photo garder ?" to "Quand des photos se ressemblent, « Comparer côte à côte » les montre deux par deux. MediaSort propose la plus grande, puis la plus nette. C’est vous qui choisissez : rien n’est coché d’avance.",
            "Et mes photos WhatsApp ?" to "WhatsApp et les autres applications cherchent leurs fichiers à un endroit précis. MediaSort ne les renomme pas, ne les range pas et ne les coche jamais d’office. Vous pouvez leur donner une date.",
            "Comment sont classés les documents ?" to "« Ranger les documents » lit le nom et le texte des fichiers, sur le téléphone, et cherche des mots comme « facture » ou « ordonnance ». Il ne coche que les cas sûrs. Il lit aussi les PDF scannés et, si vous le demandez, les photos de papiers. Le texte lu n’est ni gardé ni envoyé.",
            "Comment compléter les genres ?" to "Ouvrez « Contrôler les tags », puis « Compléter un par un ». Écoutez le morceau, touchez un genre de la liste ou écrivez le vôtre, et le suivant arrive. Rien n’est inscrit avant « Enregistrer », et vous pouvez annuler.",
            "Et le tri rapide ?" to "Vos choix sont retenus même si vous quittez l’application. Rien ne part à la corbeille avant que vous touchiez « Terminer » et confirmiez.",
            "Et ma musique ?" to "Un morceau porte des tags : titre, artiste, album, année, numéro et genre. MediaSort peut les remplir d’après le nom du fichier, ou renommer et ranger les fichiers d’après leurs tags. Le son ne change jamais.",
            "Que fait MediaSort sur Internet ?" to "Une seule chose, et seulement si vous le demandez : chercher les tags et la pochette d’une musique dans les bases libres MusicBrainz et Cover Art Archive. Seuls l’artiste et l’album, ou le titre, sont envoyés, avec l’adresse de la page GitHub de MediaSort. Vos fichiers ne quittent jamais le téléphone.",
            "Google Photos" to "Google Photos sauvegarde d’office les photos de l’appareil photo, pas forcément celles des autres dossiers. Après un rangement, vérifiez dans ses réglages les dossiers sauvegardés.",
            "Les limites" to "La date ne peut pas être inscrite dans les vidéos AVI, MKV et MTS, ni dans les images GIF et BMP. Le lieu s’ajoute aux photos JPEG, PNG, WebP et TIFF. Les tags s’écrivent dans les fichiers MP3, M4A, FLAC, OGG et OPUS. Une photo légèrement bougée peut passer pour nette. Un défaut au milieu d’une photo HEIC ou RAW peut échapper au contrôle des fichiers abîmés. Les fichiers cachés ne sont pas examinés.",
        )) Carton { Text(t, fontWeight = FontWeight.Bold, fontSize = 18.sp); Spacer(Modifier.height(4.dp)); Text(x) }
        val poids by produceState(0L, m.version) { value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { fr.mediasort.moteur.poidsOriginaux() } }
        if (poids > 0) Carton {
            Text("Originaux conservés : ${fr.mediasort.moteur.taille(poids)}", fontWeight = FontWeight.Bold, fontSize = 18.sp)
            Text("Copies gardées pour pouvoir annuler une date, un lieu ou des tags.")
            var sur by remember { mutableStateOf(false) }
            Spacer(Modifier.height(8.dp))
            BoutonSimple("Effacer ces copies") { sur = true }
            if (sur) Dialogue("Effacer ces copies ?", "Oui, effacer", { sur = false }, action = {
                m.lancer("Suppression", { _, _ -> fr.mediasort.moteur.dossierOriginaux().deleteRecursively() }) { m.version++ }
            }) { Text("Vos fichiers ne sont pas touchés, mais certaines dates, certains lieux et certains tags ne pourront plus être annulés.") }
        }
        Petit("Tags de musique : MusicBrainz, données CC0. Pochettes : Cover Art Archive.")
        Petit("Villes : GeoNames, licence CC BY 4.0. Contours des pays : Natural Earth, domaine public.")
        Petit("Lecture des PDF : PdfBox-Android. Lecture des scans : Tesseract et Tesseract4Android, avec Leptonica, libjpeg et libpng. Licence Apache 2.0 pour les trois premiers.")
        Petit("MediaSort pour Android, version 1.16")
    }
}

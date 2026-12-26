package fr.mediasort.ui

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import fr.mediasort.moteur.*
import java.io.File
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/** Le texte des trois premières pages. Vide si le PDF est numérisé, protégé ou abîmé. */
fun preparerPdf(ctx: Context) {
    PDFBoxResourceLoader.init(ctx)
    val brouillon = ctx.cacheDir
    lirePdf = { f ->
        val t = FutureTask {
            PDDocument.load(f, MemoryUsageSetting.setupMixed(8L shl 20).setTempDir(brouillon)).use { d ->
                PDFTextStripper().apply { endPage = 3 }.getText(d)
            }
        }
        // un fichier abîmé peut occuper la bibliothèque sans fin, ou remplir la mémoire : il compte comme illisible
        thread(isDaemon = true) { t.run() }
        try { t.get(20, TimeUnit.SECONDS) } catch (_: TimeoutException) { t.cancel(true); "" } catch (_: ExecutionException) { "" }
    }
}

/** Les documents classés d'après leur nom et leur texte. Seuls les cas sûrs sont cochés. */
@Composable
fun EcranDocuments(m: Modele) {
    var dans by rememberSaveable { mutableStateOf("") }
    val parent = if (dans.isNotEmpty()) File(dans) else if (m.volumes.any { it.first == m.racine }) File(m.racine, "Documents") else m.racine
    val dest = if (parent.name == CLASSES) parent else File(parent, CLASSES)
    var vider by rememberSaveable { mutableStateOf(false) }
    var confirmer by remember { mutableStateOf(false) }
    var ouvert by remember { mutableStateOf<DocumentLu?>(null) }
    LaunchedEffect(m.racine, dest) { m.chercherDocuments(dest) }
    val l = m.documents
    val lot = m.documentsCoches
    val c = LocalContext.current
    Page("Ranger les documents", m::retour, bas = if (l.isNullOrEmpty()) null else ({
        GrosBouton(if (lot.isEmpty()) "Cochez les documents à ranger" else "Ranger ${nombre(lot.size, "document")}", lot.isNotEmpty()) { confirmer = true }
    })) {
        if (l == null) return@Page
        val groupes = remember(l) { (CATEGORIES + "").map { x -> x to l.filter { it.classement.categorie == x }.sortedBy { !it.classement.sure } }.filter { it.second.isNotEmpty() } }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text("MediaSort lit le nom et le texte de vos documents, sur le téléphone et sans Internet, puis les classe par sujet. Touchez un document pour l’ouvrir ou changer son classement.") }
            item { Reglage("Chercher dans", m.nomDossier(m.racine)) { m.aller(Ecran.ChoixDossier("Chercher dans", m.racine) { m.choisirRacine(it) }) } }
            item { Reglage("Ranger dans", m.nomDossier(dest)) { m.aller(Ecran.ChoixDossier("Ranger dans", parent) { dans = it.path }) } }
            item {
                Carton {
                    Interrupteur("Lire aussi les photos de papiers", m.photosDePapiers) { m.photosDePapiers = it; m.chercherDocuments(dest) }
                    Petit("Factures, tickets, ordonnances photographiés… C’est long s’il y a beaucoup de photos : plusieurs secondes pour chacune. Rien n’est relu la fois suivante.")
                    Interrupteur("Retirer les dossiers devenus vides", vider) { vider = it }
                }
            }
            if (l.isEmpty()) item { Text("Aucun document à ranger ici.", fontWeight = FontWeight.Bold) } else item {
                val d = l.count { it.classement.categorie.isNotEmpty() && !it.classement.sure }
                if (d > 0) Box(Modifier.padding(top = 8.dp)) {
                    val f = l.count { it.lecture == Lecture.PHOTO }
                    Petit("${nombre(d, "document est", "documents sont")} à vérifier : MediaSort n’en est pas sûr et ${if (d > 1) "ne les a pas cochés" else "ne l’a pas coché"}." + if (f > 0) " Les photos de papiers ne sont jamais cochées d’avance." else "") }
            }
            for ((nom, x) in groupes) {
                item(key = "c$nom") {
                    Text("${nom.ifEmpty { "Non reconnus, laissés en place" }} (${x.size})", Modifier.padding(top = 10.dp), fontWeight = FontWeight.Bold, color = if (nom.isEmpty()) Couleurs.gris else Couleurs.vert)
                    if (nom.isEmpty()) Petit("Texte trop court, illisible ou sans mot connu. Touchez un document pour le classer vous-même.")
                }
                items(x, key = { it.fichier.chemin.path }) { d ->
                    Row(Modifier.fillMaxWidth().clickable { ouvert = d }.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (nom.isNotEmpty()) Checkbox(d in lot, { m.documentsCoches = if (d in lot) lot - d else lot + d }) else Spacer(Modifier.width(16.dp))
                        if (d.lecture == Lecture.PHOTO) Vignette(d.fichier.chemin, Modifier.padding(end = 10.dp).size(56.dp))
                        Column(Modifier.weight(1f)) {
                            Nom(d.fichier.nom)
                            Petit(m.nomDossier(d.fichier.dossier))
                            if (nom.isNotEmpty()) Petit((if (!d.classement.sure) "À vérifier : " else if (d.lecture == Lecture.SCAN) "Lu sur le scan : " else "Mots : ") + d.classement.mots.joinToString(), if (d.classement.sure) Couleurs.gris else Couleurs.brique)
                        }
                    }
                }
            }
        }
    }
    ouvert?.let { d ->
        AlertDialog({ ouvert = null }, title = { Text("Classer ce document", fontWeight = FontWeight.Bold) }, text = {
            LazyColumn {
                item { Text(d.fichier.nom, fontWeight = FontWeight.Bold); Spacer(Modifier.height(8.dp)); BoutonSimple("Ouvrir le document") { ouvrir(c, d.fichier.chemin) } }
                items(CATEGORIES) { x ->
                    Row(Modifier.fillMaxWidth().clickable { m.reclasser(d, x); ouvert = null }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(d.classement.categorie == x, null, Modifier.padding(end = 12.dp)); Text(x)
                    }
                }
            }
        }, confirmButton = { BoutonSimple("Fermer") { ouvert = null } })
    }
    if (confirmer) {
        val poids = remember { lot.sumOf { it.fichier.taille } }
        val plein = remember { Lieux.volumeDe(dest).let { it != Lieux.volumeDe(m.racine) && it.usableSpace < poids } }
        Dialogue("Ranger ${nombre(lot.size, "document")} ?", "Oui, ranger", { confirmer = false }, !plein, action = { m.rangerDocuments(dest, vider) }) {
            Text("Ils seront déplacés dans « ${m.nomDossier(dest)} », avec un dossier par sujet. Aucun fichier ne sera remplacé. Vous pourrez annuler.")
            if (plein) Text("Il n’y a pas assez de place à cet endroit : il faut ${taille(poids)}.", color = Couleurs.brique)
        }
    }
}

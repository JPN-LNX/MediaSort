package fr.mediasort.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.mediasort.moteur.*
import java.io.File

// ------------------------------------------------------------- faire la sauvegarde

@Composable
fun EcranSauver(m: Modele) {
    var choix by remember { mutableStateOf(false) }
    var confirmer by remember { mutableStateOf(false) }
    val selecteur = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u -> if (u != null) m.choisirCle(u) }
    fun ouvrir() = try { selecteur.launch(null) } catch (_: ActivityNotFoundException) { m.message = Message("Impossible de choisir une clé", "Ce téléphone n’a pas de sélecteur de dossiers.") }
    val dest = m.destination
    val plan = m.planSauvegarde
    fun changer() = if (m.cartes().isEmpty()) ouvrir() else choix = true
    Page("Faire la sauvegarde", m::retour, bas = {
        if (plan == null) {
            if (dest == null) GrosBouton("Choisir la clé ou la carte", action = ::changer)
            else GrosBouton("Voir ce qu’il faut copier", action = m::preparerLaSauvegarde)
        } else if (plan.copies.isNotEmpty()) GrosBouton("Sauvegarder ${fichiers(plan.copies.size)} (${taille(plan.poids)})") { confirmer = true }
    }) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text("MediaSort copie vos fichiers nouveaux ou modifiés sur une carte SD ou une clé USB, puis relit chaque copie pour vérifier qu’elle est bonne.")
            Reglage("Vos fichiers", m.nomDossier(m.racine)) { m.aller(Ecran.ChoixDossier("Vos fichiers", m.racine) { m.choisirRacine(it); m.planSauvegarde = null }) }
            Reglage("Sauvegarder sur", dest?.nom ?: "À choisir", action = ::changer)
            if (plan == null) {
                Petit("Vos fichiers ne sont jamais modifiés. Rien n’est effacé dans la sauvegarde : si un fichier a changé, l’ancienne version est gardée dans « Anciennes versions ».")
                Petit("La première fois peut durer plus d’une heure. Vous pouvez arrêter et reprendre plus tard.")
            } else Carton {
                val n = plan.copies.groupingBy { it.etat }.eachCount()
                if (plan.copies.isEmpty()) Text(if (plan.aJour == 0) "Aucun fichier à sauvegarder." else "Votre sauvegarde est à jour.", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, color = Couleurs.bleu)
                for ((e, un, deux) in listOf(Triple(EtatCopie.NOUVEAU, "nouveau fichier à copier", "nouveaux fichiers à copier"), Triple(EtatCopie.CHANGE, "fichier modifié à copier", "fichiers modifiés à copier"),
                    Triple(EtatCopie.BOUGE, "fichier à changer de place dans la sauvegarde", "fichiers à changer de place dans la sauvegarde"))) n[e]?.let { Text(nombre(it, un, deux), fontWeight = FontWeight.Bold) }
                if (plan.aJour > 0) Text(nombre(plan.aJour, "fichier déjà sauvegardé", "fichiers déjà sauvegardés"))
                if (plan.disparus > 0) Text(nombre(plan.disparus, "fichier effacé du téléphone reste dans la sauvegarde", "fichiers effacés du téléphone restent dans la sauvegarde"))
                if (plan.illisibles.isNotEmpty()) Text("${nombre(plan.illisibles.size, "élément illisible ne sera pas copié", "éléments illisibles ne seront pas copiés")} : ${plan.illisibles.take(5).joinToString { it.name }}", color = Couleurs.brique)
                m.placeLibre?.let { l -> if (l < plan.poids) Text("Il n’y a que ${taille(l)} de libre : tout ne tiendra pas.", color = Couleurs.brique) else Petit("${taille(l)} de libre") }
            }
            Petit("Ne sont pas copiés : les fichiers cachés, les données privées des applications et les bases de messages chiffrées de WhatsApp. Les photos reçues dans WhatsApp sont copiées.")
        }
    }
    if (choix) Choix<File?>("Sauvegarder sur", m.cartes() + null, m.cartes().find { it.path == dest?.adresse } ?: if (dest == null) File("") else null, { choix = false },
        { if (it == null) "Clé USB ou autre dossier…" to "Android vous demandera de la choisir" else m.nomDossier(it) to "${taille(it.usableSpace)} de libre" }) { if (it == null) ouvrir() else m.choisirCarte(it) }
    if (confirmer) Dialogue("Sauvegarder ${fichiers(plan?.copies?.size ?: 0)} ?", "Oui, sauvegarder", { confirmer = false }, action = m::faireLaSauvegarde) {
        Text("Les copies iront dans « $SAUVEGARDE », sur « ${dest?.nom} ».")
        Text("Laissez MediaSort ouvert et ne retirez pas la clé ou la carte avant la fin.")
    }
}

// ------------------------------------------------------------- dossiers vides ou en double

@Composable
fun EcranDossiers(m: Modele) {
    LaunchedEffect(Unit) { if (m.dossiers == null) m.chercherLesDossiers() }
    var confirmer by remember { mutableStateOf(false) }
    val r = m.dossiers
    val lot = m.dossiersCoches
    Page("Dossiers vides ou en double", m::retour, bas = if (r == null || r.vides.isEmpty() && r.doubles.isEmpty()) null else ({
        GrosBouton(if (lot.isEmpty()) "Cochez ce qu’il faut retirer" else "Retirer ${nombre(lot.size, "dossier")}", lot.isNotEmpty()) { confirmer = true }
    })) {
        if (r == null) return@Page
        if (r.vides.isEmpty() && r.doubles.isEmpty()) return@Page Vide("Aucun dossier vide ni en double dans « ${m.nomDossier(m.racine)} ».")
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (r.doubles.isNotEmpty()) item {
                Text("Dossiers en double (${r.doubles.size})", fontWeight = FontWeight.Bold, color = Couleurs.vert)
                Petit("Ils contiennent exactement les mêmes fichiers. Cochez ceux à retirer : il en reste toujours un.")
            }
            items(r.doubles, key = { "d" + it.chemins[0].path }) { g ->
                Carton {
                    Text("${g.chemins.size} dossiers identiques", fontWeight = FontWeight.Bold)
                    Petit("${fichiers(g.nombre)}, ${taille(g.taille)} chacun")
                    for (d in g.chemins) {
                        val fixe = Lieux.protege(d)
                        LigneDossier(m, d, d in lot, !fixe && (d in lot || g.chemins.count { it !in lot } > 1), if (fixe) "Dossier habituel du téléphone, gardé" else "")
                    }
                }
            }
            if (r.vides.isNotEmpty()) item {
                Text("Dossiers vides (${r.vides.size})", Modifier.padding(top = 8.dp), fontWeight = FontWeight.Bold, color = Couleurs.vert)
                val n = r.vides.count { it in lot }
                ToutCocher(n, r.vides.size) { x -> m.dossiersCoches = if (x) lot + r.vides else lot - r.vides.toSet() }
            }
            items(r.vides, key = { "v" + it.path }) { d -> LigneDossier(m, d, d in lot, true, "") }
        }
    }
    if (confirmer) Dialogue("Retirer ${nombre(lot.size, "dossier")} ?", "Oui, retirer", { confirmer = false }, action = m::retirerLesDossiers) {
        Text("MediaSort compare une dernière fois les dossiers en double. Leurs fichiers iront à la corbeille. Vous pourrez annuler.")
    }
}

@Composable
private fun LigneDossier(m: Modele, d: File, coche: Boolean, actif: Boolean, note: String) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Checkbox(coche, { m.dossiersCoches = if (coche) m.dossiersCoches - d else m.dossiersCoches + d }, enabled = actif)
    Column(Modifier.weight(1f)) {
        Text(m.nomDossier(d))
        if (note.isNotEmpty()) Petit(note)
    }
}

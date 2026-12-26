package fr.mediasort.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.mediasort.moteur.*

private class Pas(val titre: String, val texte: String, val ecran: Ecran)

private val PAS = mapOf(
    EtapeMenage.COPIE to Pas("Faire la sauvegarde", "Copie tout sur une clé ou une carte, avant de toucher à quoi que ce soit", Ecran.Sauver),
    EtapeMenage.RASSEMBLER to Pas("Tout rassembler", "Réunit les fichiers éparpillés dans un seul dossier", Ecran.Rassembler),
    EtapeMenage.DOUBLONS to Pas("Trouver les doublons", "Retire les fichiers présents plusieurs fois", Ecran.Doublons),
    EtapeMenage.RATEES to Pas("Trier les photos ratées", "Montre les photos floues, trop sombres et les captures d’écran", Ecran.Ratees),
    EtapeMenage.DATES to Pas("Corriger les dates", "Propose une date juste pour les photos mal datées", Ecran.Dates),
    EtapeMenage.RANGER to Pas("Ranger par date", "Classe les photos par année et par mois", Ecran.Ranger),
)

/** Les outils habituels, dans le bon ordre. Chacun garde son aperçu et sa confirmation. */
@Composable
fun EcranMenage(m: Modele) {
    val s = m.menage
    m.menageVersion      // l'écran se redessine à chaque étape
    var sans by remember { mutableStateOf<(() -> Unit)?>(null) }
    var zero by remember { mutableStateOf(false) }
    val suivante = s.suivante()
    // l'étape à faire reste toujours visible
    val vers = remember { BringIntoViewRequester() }
    LaunchedEffect(suivante, m.etapeVue) { if (suivante != EtapeMenage.COPIE) vers.bringIntoView() }
    fun avecAccord(e: EtapeMenage?, suite: () -> Unit) { if (e != EtapeMenage.COPIE && s.aAvertir()) sans = suite else suite() }
    fun faire(e: EtapeMenage) = avecAccord(e) { m.faireEtape(e, PAS.getValue(e).ecran) }
    Page("Grand ménage", m::retour) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(10.dp)) {
            Text("Six étapes, dans le bon ordre. Rien ne change sans votre accord. Vous pouvez en passer, vous arrêter et reprendre plus tard.")
            Reglage("À nettoyer", m.nomDossier(s.dossier)) { m.aller(Ecran.ChoixDossier("Que faut-il nettoyer ?", s.dossier) { m.choisirMenage(it) }) }
            if (s.cible() != s.dossier) Petit("Les étapes suivantes travaillent dans « ${m.nomDossier(s.cible())} ».")
            for (e in EtapeMenage.entries) {
                val x = PAS.getValue(e)
                val ici = e == suivante
                val fait = s.fait(e)
                val reussie = s.reussie(e)
                Carton(if (ici) Modifier.border(2.dp, Couleurs.bleu, RoundedCornerShape(16.dp)).bringIntoViewRequester(vers) else Modifier) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(38.dp).background(if (ici) Couleurs.bleu else if (reussie) Couleurs.vert else Color(0xFF7D8886), CircleShape), Alignment.Center) {
                            if (reussie) Icon(Icons.Outlined.Check, "Fait", tint = Color.White) else Text("${e.ordinal + 1}", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(x.titre, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Petit(if (reussie) "Fait $fait" else if (fait == PASSEE) "Étape passée" else x.texte)
                        }
                        if (!ici) TextButton({ faire(e) }) { Text(if (reussie) "Refaire" else "Ouvrir") }
                    }
                    if (ici) {
                        // l'outil a été ouvert sans rien changer : seul l'utilisateur sait s'il a fini
                        val vue = m.etapeVue == e
                        Spacer(Modifier.height(12.dp))
                        GrosBouton(if (vue) "Continuer cette étape" else "Commencer") { faire(e) }
                        Spacer(Modifier.height(8.dp))
                        if (vue && e != EtapeMenage.COPIE) BoutonSimple("C’est fini, étape suivante") { m.noterEtape(e) }
                        else BoutonSimple("Passer cette étape") { avecAccord(null) { m.passerEtape(e) } }
                    }
                }
            }
            if (suivante == null) Carton(Modifier.bringIntoViewRequester(vers)) {
                Text("Le grand ménage est terminé.", fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Couleurs.vert)
                Text("Refaites une sauvegarde : elle suivra les fichiers déplacés sans tout recopier. « Ranger les documents » et « Dossiers vides ou en double », sur l’accueil, peuvent finir le travail.")
            }
            if (EtapeMenage.entries.any { s.fait(it).isNotEmpty() }) BoutonSimple("Tout recommencer") { zero = true }
        }
    }
    sans?.let { suite ->
        Dialogue("Pas de sauvegarde", "Continuer sans sauvegarde", { sans = null }, action = { m.menage.averti(); suite() }) {
            Text("La sauvegarde de ce dossier n’est pas faite. Sans elle, une erreur ou une panne pendant le ménage pourrait vous coûter des fichiers.")
        }
    }
    if (zero) Dialogue("Tout recommencer ?", "Oui, recommencer", { zero = false }, action = m::recommencerMenage) {
        Text("MediaSort oubliera les étapes déjà faites pour ce dossier. Vos fichiers ne changent pas.")
    }
}

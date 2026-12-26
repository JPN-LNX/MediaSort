package fr.mediasort.ui

import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.Lifecycle
import fr.mediasort.moteur.*

/** Un seul morceau joué à la fois, arrêté dès qu'on en change ou qu'on sort de l'application. */
private class Ecoute {
    private var lecteur: MediaPlayer? = null
    var joue by mutableStateOf(false)
        private set
    var refuse by mutableStateOf(false)
        private set

    fun lancer(m: Morceau) {
        arreter()
        val x = MediaPlayer()
        lecteur = x
        // un fichier abîmé peut échouer tout de suite ou plus tard
        fun echec() { if (lecteur === x) { arreter(); refuse = true } }
        try {
            x.setOnPreparedListener { if (lecteur === x) it.start() }
            x.setOnCompletionListener { if (lecteur === x) arreter() }
            x.setOnErrorListener { _, _, _ -> echec(); true }
            x.setDataSource(m.chemin.path)
            x.prepareAsync()
            joue = true
        } catch (_: Exception) { echec() }
    }

    fun arreter() { lecteur?.release(); lecteur = null; joue = false; refuse = false }
}

private val ARTICLES = mapOf(Tag.TITRE to "titre", Tag.ARTISTE to "artiste", Tag.ALBUM to "album", Tag.GENRE to "genre")

/** Un morceau à la fois. Un appui retient la valeur et passe au suivant. Rien n'est inscrit avant « Enregistrer ». */
@Composable
fun EcranCompleter(m: Modele, e: Ecran.Completer) {
    val tous = m.musique.orEmpty()
    val nom = ARTICLES.getValue(e.tag)
    val ecoute = remember { Ecoute() }
    var quitter by remember { mutableStateOf(false) }
    val utilises = remember { if (e.tag == Tag.GENRE) genresUtilises(tous) else emptyList() }
    DisposableEffect(e.rang) { onDispose { ecoute.arreter() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { ecoute.arreter() }

    fun partir() { if (e.choix.isNotEmpty()) quitter = true else m.retour() }
    BackHandler(onBack = ::partir)
    val x = e.l.getOrNull(e.rang)
    Page(if (x == null) "Terminé" else "${e.tag.titre} : ${e.rang + 1} sur ${e.l.size}", ::partir, bas = {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BoutonSimple("Précédent", Modifier.weight(1f), e.rang > 0) { e.rang-- }
            if (x != null) BoutonSimple(if (x in e.choix) "Suivant" else "Passer", Modifier.weight(1f)) { e.rang++ }
        }
        GrosBouton(if (e.choix.isEmpty()) "Rien à enregistrer" else "Enregistrer (${nombre(e.choix.size, "morceau", "morceaux")})", e.choix.isNotEmpty()) {
            val lot = proposerChoix(e.tag, e.choix)
            m.retour()
            m.ecrireTags(lot)
        }
    }) {
        if (x == null) {
            val reste = e.l.size - e.choix.size
            return@Page Vide(if (e.choix.isEmpty()) "Vous avez passé tous les morceaux." else "${nombre(e.choix.size, "morceau est prêt", "morceaux sont prêts")}. Touchez « Enregistrer » pour finir." +
                if (reste > 0) "\n\n${nombre(reste, "morceau reste", "morceaux restent")} sans $nom." else "")
        }
        key(e.rang) { UnMorceau(e, x, tous, utilises, nom, ecoute) }
    }
    if (quitter) Dialogue("Quitter sans enregistrer ?", "Oui, quitter", { quitter = false }, action = m::retour) { Text("Vos choix pour ${nombre(e.choix.size, "morceau", "morceaux")} seront perdus.") }
}

@Composable
private fun ColumnScope.UnMorceau(e: Ecran.Completer, x: Morceau, tous: List<Morceau>, utilises: List<String>, nom: String, ecoute: Ecoute) {
    val deja = e.choix[x]
    // ceux qui ont déjà reçu une valeur gardent la leur
    val (lien, autres) = remember { compagnons(x, e.tag, e.l.filter { it !in e.choix }) }
    val proposes = remember { suggestions(x, e.tag, tous, e.choix) }
    var ensemble by remember { mutableStateOf(false) }
    var saisie by remember { mutableStateOf(deja ?: "") }
    fun retenir(v: String) {
        val t = if (e.tag == Tag.GENRE) genreConnu(v, utilises + e.choix.values) else v.trim()
        if (t.isEmpty()) return
        e.choix = e.choix + (x to t) + if (ensemble) autres.associateWith { t } else emptyMap()
        // les morceaux déjà remplis d'un coup ne sont pas redemandés
        e.rang = (e.rang + 1 until e.l.size).firstOrNull { e.l[it] !in e.choix } ?: e.l.size
    }
    @Composable
    fun champ() = OutlinedTextField(saisie, { saisie = it }, Modifier.fillMaxWidth(), singleLine = true,
        label = { Text(if (e.tag == Tag.GENRE) "Autre genre, à écrire" else "${e.tag.titre}, à écrire") },
        trailingIcon = { if (saisie.isNotBlank()) TextButton({ retenir(saisie) }) { Text("OK", fontWeight = FontWeight.Bold) } },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { retenir(saisie) }))
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(10.dp)) {
        Carton {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Vignette(x.chemin, Modifier.size(76.dp).clip(RoundedCornerShape(10.dp)), variante = x.lecture)
                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                    Nom(x.t(Tag.TITRE).ifEmpty { x.nom })
                    listOf(x.t(Tag.ARTISTE), x.t(Tag.ALBUM)).filter { it.isNotEmpty() }.joinToString(" · ").let { if (it.isNotEmpty()) Petit(it) }
                    Petit("${x.fichier.dossier.name} / ${x.nom}")
                }
            }
            BoutonSimple(if (ecoute.joue) "Arrêter" else "Écouter", Modifier.padding(top = 10.dp)) { if (ecoute.joue) ecoute.arreter() else ecoute.lancer(x) }
            if (ecoute.refuse) Petit("Ce morceau ne peut pas être lu.", Couleurs.brique)
        }
        if (autres.isNotEmpty()) Interrupteur("Aussi pour ${if (autres.size > 1) "les ${autres.size} autres" else "l’autre"} $lien", ensemble) { ensemble = it }
        Valeurs("Proposés", proposes, deja, ::retenir)
        if (e.tag == Tag.GENRE) {
            val connus = utilises.filter { u -> proposes.none { it.equals(u, true) } }.take(12)
            Valeurs("Déjà dans votre musique", connus, deja, ::retenir)
            champ()
            Valeurs("Autres genres", GENRES_PROPOSES.filter { g -> (proposes + connus).none { it.equals(g, true) } }, deja, ::retenir)
        } else champ()
        if (deja != null) BoutonSimple("Ne plus lui donner ce $nom".replace("ce artiste", "cet artiste").replace("ce album", "cet album")) { e.choix = e.choix - x; saisie = "" }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Valeurs(titre: String, l: List<String>, choisie: String?, choisir: (String) -> Unit) {
    if (l.isEmpty()) return
    Text(titre, Modifier.semantics { heading() }, color = Couleurs.violet, fontWeight = FontWeight.Bold, fontSize = 17.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (v in l) FilterChip(v == choisie, { choisir(v) }, { Text(v, Modifier.padding(vertical = 10.dp), fontSize = 16.sp) })
    }
}

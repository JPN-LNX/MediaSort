package fr.mediasort.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.mediasort.moteur.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// ------------------------------------------------------------- bilan du dossier

@Composable
fun EcranBilan(m: Modele) {
    // au retour d'un écran de détail, les résultats sont encore là
    LaunchedEffect(Unit) { if (m.doublons == null && m.controles == null) m.faireBilan() }
    m.version
    Page("Bilan", m::retour, bas = { BoutonSimple("Refaire le bilan", action = m::faireBilan) }) {
        if (m.tache != null) return@Page
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text(m.nomDossier(m.racine), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            val g = m.doublons
            val copies = g?.sumOf { it.chemins.size - 1 }
            Resultat("Doublons", copies, "Aucun fichier en double.", copies?.let { nombre(it, "fichier en double", "fichiers en double") },
                g?.let { "${taille(it.sumOf { x -> x.gain })} à libérer. Une version de chaque fichier sera gardée." }, "Voir les doublons") { m.aller(Ecran.Doublons) }
            val l = m.fichiers
            val dates = l?.count(::dateDouteuse)
            val decales = l?.count { !dateDouteuse(it) && fichierARedater(it) } ?: 0
            Resultat("Dates", dates, "Toutes les photos ont une date sûre.", dates?.let { nombre(it, "date douteuse", "dates douteuses") },
                l?.let {
                    listOfNotNull(
                        it.count { f -> interneACorriger(f) || conflitNom(f) }.takeIf { n -> n > 0 }?.let { n -> "MediaSort propose une correction pour ${nombre(n, "fichier", "fichiers")}." },
                        it.count(::aVerifier).takeIf { n -> n > 0 }?.let { n -> "Pour ${if (it.any { f -> interneACorriger(f) || conflitNom(f) }) nombre(n, "autre", "autres") else nombre(n, "fichier", "fichiers")}, c’est à vous de la donner." }
                    ).joinToString(" ")
                }, "Corriger les dates",
                if (decales > 0) nombre(decales, "copie dont la date de fichier peut être remise à celle de la photo", "copies dont la date de fichier peut être remise à celle de la photo") + "." else "") { m.aller(Ecran.Dates) }
            val c = m.controles
            val abimes = c?.count { it.sante == Sante.ABIME || it.sante == Sante.DOUTE }
            Resultat("Fichiers abîmés", abimes, "Aucun fichier abîmé.", abimes?.let { nombre(it, "fichier abîmé ou à vérifier", "fichiers abîmés ou à vérifier") },
                "Cherchez-en une bonne copie dans vos sauvegardes avant de les jeter.", "Voir les fichiers abîmés") { m.aller(Ecran.Abimes) }
            Petit("Rien n’a été modifié pendant le bilan.")
        }
    }
}

@Composable
private fun Resultat(titre: String, n: Int?, rien: String, trouve: String?, suite: String?, bouton: String, note: String = "", action: () -> Unit) = Carton {
    Text(titre, color = Couleurs.gris)
    if (n == null) Text("Le dossier a changé depuis. Refaites le bilan.")
    else {
        Text(if (n == 0) rien else trouve!!, fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = if (n == 0) Couleurs.bleu else Couleurs.brique)
        if (n > 0 && !suite.isNullOrEmpty()) Petit(suite)
        if (note.isNotEmpty()) Petit(note)
        if (n > 0 || note.isNotEmpty()) { Spacer(Modifier.height(12.dp)); GrosBouton(bouton, action = action) }
    }
}

// ------------------------------------------------------------- comparer côte à côte

@Composable
fun Badge(suite: String = "", modifier: Modifier = Modifier) = Text(
    if (suite.isEmpty()) "Proposée" else "Proposée : $suite",
    modifier.padding(vertical = 2.dp).background(Couleurs.bleu, RoundedCornerShape(8.dp)).padding(8.dp, 2.dp),
    color = Color.White, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold
)

/** Zoom et déplacement communs aux deux photos. */
private class Loupe {
    var zoom by mutableFloatStateOf(1f)
    var place by mutableStateOf(Offset.Zero)

    fun bouger(centre: Offset, pan: Offset, z: Float, l: Int, h: Int) {
        val avant = zoom
        zoom = (zoom * z).coerceIn(1f, 8f)
        val c = centre - Offset(l / 2f, h / 2f)
        val p = (place - c) * (zoom / avant) + c + pan
        val x = (zoom - 1) * l / 2
        val y = (zoom - 1) * h / 2
        place = Offset(p.x.coerceIn(-x, x), p.y.coerceIn(-y, y))
    }
}

@Composable
fun EcranComparer(m: Modele, e: Ecran.Comparer) {
    val g = e.g
    val suivante = e.photos.getOrNull(e.rang)
    val loupe = remember(e.rang) { Loupe() }
    fun suite() { if (e.rang + 1 < e.photos.size) e.rang++ else m.retour() }
    fun garder(f: File, autre: File) {
        m.aJeter = m.aJeter - f + autre
        e.tenue = f
        suite()
    }
    val titre = if (e.photos.size > 2) "Comparer ${e.rang} sur ${e.photos.size - 1}" else "Comparer"
    Page(titre, m::retour, bas = suivante?.let { s -> { BoutonSimple("Garder les deux") { m.aJeter -= setOf(e.tenue, s); suite() } } }) {
        if (suivante == null) return@Page
        val paire = listOf(e.tenue, suivante)
        Petit2("Écartez deux doigts pour agrandir les deux photos en même temps.")
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
            // des photos larges sur un écran debout se comparent mieux l'une au-dessus de l'autre
            val empile = maxHeight > maxWidth && (g.infos[e.tenue]?.ratio ?: 1.0) > 1.0
            if (empile) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in paire) Volet(m, g, f, loupe, false, Modifier.weight(1f)) { garder(f, paire.first { it != f }) }
            } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in paire) Volet(m, g, f, loupe, this@BoxWithConstraints.maxWidth < 600.dp, Modifier.weight(1f)) { garder(f, paire.first { it != f }) }
            }
        }
    }
}

@Composable
private fun Volet(m: Modele, g: Groupe, f: File, loupe: Loupe, etroit: Boolean, modifier: Modifier, garder: () -> Unit) = Column(
    modifier.clip(RoundedCornerShape(16.dp)).background(Color.White)
) {
    Box(Modifier.weight(1f).fillMaxWidth().clipToBounds().background(Couleurs.voile)
        .pointerInput(loupe) { detectTransformGestures { c, pan, z, _ -> loupe.bouger(c, pan, z, size.width, size.height) } }
        .pointerInput(loupe) { detectTapGestures(onDoubleTap = { loupe.bouger(it, Offset.Zero, if (loupe.zoom > 1f) 0.01f else 3f, size.width, size.height) }) }
    ) {
        // une photo de l'écran précédent ne doit pas rester affichée pendant la lecture
        key(f) {
            Vignette(f, Modifier.fillMaxSize().graphicsLayer {
                scaleX = loupe.zoom; scaleY = loupe.zoom; translationX = loupe.place.x; translationY = loupe.place.y
            }, 1600, entiere = true)
        }
        if (f == g.proposee) Badge(remember(g) { avantage(g.infos.filterKeys { it in g.chemins }) }, Modifier.padding(6.dp))
    }
    val prise by produceState("", f) { value = withContext(Dispatchers.IO) { lireFichier(f).prise?.jour() ?: "Sans date" } }
    val textes: @Composable ColumnScope.() -> Unit = {
        Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 14.sp)
        val px = g.infos[f]?.pixels ?: 0
        Petit(listOf("%.1f Mpx".format(px / 1e6).replace('.', ','), taille(f.length())).joinToString(" · "))
        Petit(prise)
        if (g.infos[f]?.abime == true) Petit("Fichier abîmé", Couleurs.brique, true)
        if (Lieux.dApplication(f)) Petit("Utilisée par une application", Couleurs.brique)
    }
    if (etroit) Column(Modifier.padding(10.dp)) {
        textes()
        Spacer(Modifier.height(8.dp))
        BoutonGarder(Modifier.fillMaxWidth(), garder)
    } else Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp), content = textes)
        BoutonGarder(Modifier, garder)
    }
}

@Composable
private fun BoutonGarder(modifier: Modifier, action: () -> Unit) = Button(
    action, modifier.heightIn(min = 52.dp), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 12.dp)
) { Text("Garder celle-ci", fontWeight = FontWeight.Bold) }

package fr.mediasort.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.mediasort.moteur.*
import kotlinx.coroutines.launch
import java.io.File

/** Une photo à la fois : à droite on garde, à gauche on jette. Rien ne part à la corbeille avant la fin. */
@Composable
fun EcranTriRapide(m: Modele) {
    LaunchedEffect(Unit) { if (m.tri == null) m.chercherTri() }
    var confirmer by remember { mutableStateOf(false) }
    val t = m.tri
    fun sortir() { if (t != null && t.aJeter.isNotEmpty()) confirmer = true else m.retour() }
    BackHandler(t != null && t.aJeter.isNotEmpty() && m.tache == null) { confirmer = true }
    Page("Tri rapide", ::sortir, actions = { if (t != null && t.aJeter.isNotEmpty()) TextButton({ confirmer = true }) { Text("Terminer") } }) {
        if (t == null) return@Page
        val f = t.restantes.firstOrNull()
        if (f == null) {
            if (t.aJeter.isNotEmpty()) return@Page Vide("Toutes les photos sont triées. ${nombre(t.aJeter.size, "photo attend", "photos attendent")} d’être jetée${if (t.aJeter.size > 1) "s" else ""}.", "Jeter ${nombre(t.aJeter.size, "photo")}") { confirmer = true }
            return@Page if (t.gardees == 0) Vide("Aucune photo dans « ${m.nomDossier(m.racine)} ».")
            else Vide("Toutes les photos sont déjà triées : ${nombre(t.gardees, "gardée")}.", "Tout revoir depuis le début") { m.revoirTri() }
        }
        var vue by remember(f) { mutableStateOf<Boolean?>(null) }
        Petit2("Glissez à droite pour garder, à gauche pour jeter. ${nombre(t.restantes.size, "photo")} à voir, ${t.aJeter.size} à jeter.")
        Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp)) {
            // la suivante est déjà prête dessous
            t.restantes.getOrNull(1)?.let { s -> key(s) { Carte(s, Modifier) {} } }
            key(f) { CarteMobile(f, vue == true, { vue = it }) { garder -> m.trier(f, garder) } }
        }
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(f.name, maxLines = 1, fontWeight = FontWeight.Medium)
            Petit("${m.nomDossier(f.parentFile!!)} · ${taille(f.length())}")
            if (vue == false) Petit("Cette photo ne peut pas être affichée : MediaSort ne vous laisse pas la jeter sans la voir.", Couleurs.brique)
            else if (Lieux.dApplication(f)) Petit("Utilisée par une application : jetée, elle disparaîtra aussi de ses conversations.", Couleurs.brique)
        }
        Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Button({ m.trier(f, false) }, Modifier.weight(1f).heightIn(min = 60.dp), vue == true, shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = Couleurs.brique), contentPadding = PaddingValues(8.dp)) {
                Icon(Icons.Outlined.Delete, null); Text("Jeter", Modifier.padding(start = 8.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            OutlinedIconButton({ m.revenirTri() }, Modifier.size(60.dp), enabled = m.triFaits.isNotEmpty(), shape = RoundedCornerShape(16.dp)) { Icon(Icons.AutoMirrored.Outlined.Undo, "Revenir à la photo précédente") }
            Button({ m.trier(f, true) }, Modifier.weight(1f).heightIn(min = 60.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = Couleurs.vert), contentPadding = PaddingValues(8.dp)) {
                Icon(Icons.Outlined.Check, null); Text("Garder", Modifier.padding(start = 8.dp), fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    if (confirmer && t != null) AlertDialog({ confirmer = false }, title = { Text("Jeter ${nombre(t.aJeter.size, "photo")} ?", fontWeight = FontWeight.Bold, fontSize = 21.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text((if (t.aJeter.size > 1) "Elles iront" else "Elle ira") + " à la corbeille (${taille(t.aJeter.sumOf { it.length() })}). Vous pourrez annuler.")
                if (t.aJeter.any(Lieux::dApplication)) Text("Certaines viennent d’une application : elles n’y seront plus visibles.", color = Couleurs.brique)
            }
        }, confirmButton = {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                GrosBouton("Oui, à la corbeille") { confirmer = false; m.jeterTri() }
                if (t.restantes.isNotEmpty()) BoutonSimple("Continuer le tri") { confirmer = false }
                BoutonSimple("Plus tard, garder mes choix") { confirmer = false; m.retour() }
            }
        })
}

@Composable
private fun Carte(f: File, modifier: Modifier, fini: (Boolean) -> Unit) = Box(modifier.fillMaxSize().clip(RoundedCornerShape(20.dp)).background(Couleurs.voile)) {
    Vignette(f, Modifier.fillMaxSize(), 1600, entiere = true, fini = fini)
}

@Composable
private fun CarteMobile(f: File, jetable: Boolean, fini: (Boolean) -> Unit, choisir: (Boolean) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val place = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val portee = rememberCoroutineScope()
    val large = constraints.maxWidth.toFloat()
    var parti by remember { mutableStateOf(false) }
    Carte(f, Modifier
        .pointerInput(f, jetable) {
            detectDragGestures(onDragEnd = {
                val x = place.value.x
                if (!parti) portee.launch {
                    if (x > large * 0.28f || jetable && x < -large * 0.28f) {
                        parti = true
                        place.animateTo(Offset(if (x > 0) large * 1.3f else -large * 1.3f, place.value.y), tween(160))
                        choisir(x > 0)
                    } else place.animateTo(Offset.Zero)
                }
            }, onDragCancel = { portee.launch { place.animateTo(Offset.Zero) } }) { e, d ->
                e.consume()
                if (!parti) portee.launch { place.snapTo(place.value + Offset(d.x, d.y * 0.3f)) }
            }
        }
        .graphicsLayer { translationX = place.value.x; translationY = place.value.y; rotationZ = place.value.x / large * 12f }, fini)
    val x = place.value.x / large
    if (x > 0.06f || jetable && x < -0.06f) Text(if (x > 0) "GARDER" else "JETER", Modifier.align(if (x > 0) Alignment.TopStart else Alignment.TopEnd).padding(20.dp)
        .graphicsLayer { alpha = (kotlin.math.abs(x) * 4).coerceAtMost(1f) }
        .background(if (x > 0) Couleurs.vert else Couleurs.brique, RoundedCornerShape(12.dp)).padding(18.dp, 8.dp), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
}

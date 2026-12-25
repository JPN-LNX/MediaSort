package fr.mediasort.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.mediasort.moteur.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Pour ceux qui ne retrouvent plus rien : tout réunir dans un seul dossier, classé par type. */
@Composable
fun EcranRassembler(m: Modele) {
    var dans by rememberSaveable { mutableStateOf("") }
    // sur la même mémoire que les fichiers : rien à recopier, et pas de place à prévoir
    val parent = if (dans.isEmpty()) Lieux.volumeDe(m.racine) else File(dans)
    val dest = if (parent.name == RASSEMBLE) parent else File(parent, RASSEMBLE)
    var genres by rememberSaveable { mutableStateOf(GENRES_RASSEMBLES.keys.toHashSet() as Set<String>) }
    var sansPetites by rememberSaveable { mutableStateOf(true) }
    var garder by rememberSaveable { mutableStateOf(false) }
    var vider by rememberSaveable { mutableStateOf(true) }
    var confirmer by remember { mutableStateOf(false) }
    LaunchedEffect(m.racine, dest) { m.chercherEparpilles(dest) }
    val e = m.eparpilles
    var changes by rememberSaveable { mutableStateOf<Set<File>>(emptySet()) }       // dossiers dont la case a été touchée
    fun coche(o: Origine) = o.reserve == (o.dossier in changes)
    val lignes = remember(e, genres, sansPetites) {
        e?.origines.orEmpty().map { o -> o to choisis(o, genres, sansPetites) }.filter { it.second.isNotEmpty() }.sortedByDescending { it.second.size }
    }
    val lot = lignes.filter { coche(it.first) }
    val n = lot.sumOf { it.second.size }
    val poids = remember(lignes, changes) { lot.sumOf { x -> x.second.sumOf { it.taille } } }

    Page("Tout rassembler", m::retour, bas = if (e == null) null else ({
        GrosBouton(if (n == 0) "Rien à rassembler" else "Rassembler ${fichiers(n)} (${taille(poids)})", n > 0) { confirmer = true }
    })) {
        if (e == null) return@Page
        val compte = remember(e) { e.origines.flatMap { it.fichiers }.groupingBy { typeDe(it.chemin) }.eachCount() }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                Text("Vos fichiers sont éparpillés ? MediaSort les déplace dans un seul dossier, classés par type. Vous pourrez annuler.")
            }
            item {
                Carton {
                    Text("Que faut-il rassembler ?", fontWeight = FontWeight.Bold)
                    for ((g, nom) in GENRES_RASSEMBLES) Coche("$nom (${compte[g] ?: 0})", g in genres) { genres = if (it) genres + g else genres - g }
                }
            }
            item { Reglage("Chercher dans", m.nomDossier(m.racine)) { m.aller(Ecran.ChoixDossier("Chercher dans", m.racine) { m.choisirRacine(it) }) } }
            item { Reglage("Rassembler dans", m.nomDossier(dest)) { m.aller(Ecran.ChoixDossier("Rassembler dans", parent) { dans = it.path }) } }
            item {
                Carton {
                    Interrupteur("Garder les noms des dossiers, par exemple « Images / Vacances »", garder) { garder = it }
                    Interrupteur("Laisser les images de moins de 10 Ko, souvent des icônes", sansPetites) { sansPetites = it }
                    Interrupteur("Retirer les dossiers devenus vides", vider) { vider = it }
                }
            }
            if (e.dApplications > 0) item {
                Petit("${nombre(e.dApplications, "fichier")} de WhatsApp ou d’autres applications ${if (e.dApplications > 1) "restent à leur place : déplacés, ils disparaîtraient" else "reste à sa place : déplacé, il disparaîtrait"} des conversations.")
            }
            item {
                Text(if (lignes.isEmpty()) "Aucun fichier à rassembler." else "D’où viennent-ils ?", Modifier.padding(top = 8.dp), fontWeight = FontWeight.Bold)
                if (lignes.isNotEmpty()) Petit("Décochez les dossiers auxquels il ne faut pas toucher.")
            }
            items(lignes, key = { it.first.dossier.path }) { (o, l) ->
                val oui = coche(o)
                fun changer() { changes = if (o.dossier in changes) changes - o.dossier else changes + o.dossier }
                Carton(Modifier.clip(RoundedCornerShape(16.dp)).clickable(role = Role.Checkbox) { changer() }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(oui, null, Modifier.padding(end = 12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(if (m.volumes.any { it.first == o.dossier }) "Hors de tout dossier" else m.nomDossier(o.dossier), fontWeight = FontWeight.Bold)
                            Petit("${fichiers(l.size)}, ${taille(l.sumOf { it.taille })}")
                            if (o.reserve) Petit("Peut servir à une application, à un projet ou à une synchronisation", Couleurs.brique)
                        }
                    }
                    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(6.dp)) { l.take(4).forEach { Vignette(it.chemin, Modifier.size(56.dp)) } }
                }
            }
        }
    }
    if (confirmer) {
        val plan by produceState<List<Etape>?>(null) {
            val o = lot.map { it.first }
            value = withContext(Dispatchers.IO) { planifierRassemblement(o, dest, genres, sansPetites, garder) }
        }
        // d'une mémoire à l'autre, il faut de la place pour tout copier
        val plein = remember { Lieux.volumeDe(dest).let { it != Lieux.volumeDe(m.racine) && it.usableSpace < poids } }
        Dialogue("Rassembler ${fichiers(n)} ?", "Oui, rassembler", { confirmer = false }, plan != null && !plein, action = { m.rassembler(plan!!, dest, vider) }) {
            Text("Ils seront déplacés dans « ${m.nomDossier(dest)} ». Aucun fichier ne sera remplacé. Vous pourrez annuler.")
            if (plein) Text("Il n’y a pas assez de place à cet endroit : il faut ${taille(poids)}. Choisissez un autre endroit ou décochez des dossiers.", color = Couleurs.brique)
            if (lot.any { it.first.reserve }) Text("Vous avez coché des dossiers qui servent peut-être à une application : elle pourrait ne plus retrouver ses fichiers.", color = Couleurs.brique)
            if (lot.any { x -> x.second.any { "/DCIM/" in it.chemin.path } })
                Text("Si vous utilisez Google Photos, vérifiez ensuite dans ses réglages que ce dossier est bien sauvegardé.")
        }
    }
}

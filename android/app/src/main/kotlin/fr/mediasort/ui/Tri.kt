package fr.mediasort.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.mediasort.moteur.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

@Composable
private fun DialogueJeter(m: Modele, l: List<File>, fermer: () -> Unit, suite: () -> Unit) =
    Dialogue("Jeter ${fichiers(l.size)} ?", "Oui, à la corbeille", fermer, action = { m.jeter(l, suite) }) {
        Text("La place sera libérée quand vous viderez la corbeille. D’ici là, vous pourrez tout restaurer.")
        if (l.any(Lieux::dApplication)) Text("Certains fichiers cochés sont utilisés par une application : ils n’y seront plus visibles.", color = Couleurs.brique)
    }

// ------------------------------------------------------------- faire de la place

private const val VIEILLES = "Vieilles vidéos"

@Composable
fun EcranPlace(m: Modele) {
    LaunchedEffect(Unit) { m.chercherPlace() }
    var vue by rememberSaveable { mutableStateOf<String?>(null) }
    var coches by remember { mutableStateOf<Set<File>>(emptySet()) }
    var confirmer by remember { mutableStateOf(false) }
    val l = m.gros
    val liste = remember(l, vue) { l.orEmpty().filter { vue == null || if (vue == VIEILLES) vieilleVideo(it) else typeDe(it.fichier) == vue } }
    val lot = l.orEmpty().filter { it.fichier in coches }
    Page("Faire de la place", m::retour, bas = if (l.isNullOrEmpty()) null else ({
        GrosBouton(if (lot.isEmpty()) "Cochez ce qu’il faut jeter" else "Jeter ${fichiers(lot.size)} (${taille(lot.sumOf { it.taille })})", lot.isNotEmpty()) { confirmer = true }
    })) {
        if (l == null) return@Page
        if (l.isEmpty()) return@Page Vide("Aucun fichier de plus de ${taille(GROS)} dans « ${m.nomDossier(m.racine)} ».")
        val types = remember(l) { l.map { typeDe(it.fichier) }.distinct() }
        Filtres(listOf<Pair<String?, String>>(null to "Tout") + (if (l.any { vieilleVideo(it) }) listOf(VIEILLES to VIEILLES) else emptyList()) +
            (TYPES.keys + AUTRES).filter { it in types }.map { it to it }, vue) { vue = it }
        Note("${fichiers(liste.size)} de plus de ${taille(GROS)}, ${taille(liste.sumOf { it.taille })} en tout. Les plus lourds d’abord." + if (vue == VIEILLES) " Vidéos de plus d’un an." else "")
        LazyColumn(Modifier.weight(1f)) {
            items(liste, key = { it.fichier.path }) { x ->
                val f = x.fichier
                Ligne(f, f in coches, { coches = if (f in coches) coches - f else coches + f }, { m.ouvrirDetail(f) }) {
                    Nom(f.name)
                    Petit("${taille(x.taille)} · ${x.date.jour()}", Couleurs.bleu, true)
                    Petit(m.nomDossier(f.parentFile!!))
                    if (Lieux.dApplication(f)) Petit("Utilisé par une application", Couleurs.brique)
                    else if (typeDe(f) == AUTRES) Petit("Une application peut en avoir besoin", Couleurs.brique)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    if (confirmer) DialogueJeter(m, lot.map { it.fichier }, { confirmer = false }) { coches = emptySet() }
}

// ------------------------------------------------------------- photos ratées

@Composable
fun EcranRatees(m: Modele) {
    LaunchedEffect(Unit) { m.chercherRatees() }
    var choisi by rememberSaveable { mutableStateOf<Rate?>(null) }
    var coches by remember { mutableStateOf<Set<File>>(emptySet()) }
    var confirmer by remember { mutableStateOf(false) }
    val l = m.ratees
    val vue = choisi ?: Rate.entries.find { g -> l.orEmpty().any { it.genre == g } } ?: Rate.FLOUE
    val liste = remember(l, vue) { l.orEmpty().filter { it.genre == vue }.sortedByDescending { it.date } }
    val lot = l.orEmpty().filter { it.fichier in coches }
    Page("Trier les photos ratées", m::retour, bas = if (l.isNullOrEmpty()) null else ({
        GrosBouton(if (lot.isEmpty()) "Cochez ce qu’il faut jeter" else "Jeter ${nombre(lot.size, "photo")} (${taille(lot.sumOf { it.taille })})", lot.isNotEmpty()) { confirmer = true }
    })) {
        if (l == null) return@Page
        if (l.isEmpty()) return@Page Vide("Aucune photo floue, trop sombre ni capture d’écran.")
        Filtres(Rate.entries.map { g -> g to "${g.titre} (${l.count { it.genre == g }})" }, vue) { choisi = it }
        if (liste.isEmpty()) return@Page Vide("Rien dans cette catégorie.")
        Note(if (vue == Rate.CAPTURE) "Touchez une image pour la voir en grand." else "Regardez avant de jeter : une photo peut être ratée et rester précieuse. Touchez-la pour la voir en grand.")
        val ici = liste.count { it.fichier in coches }
        ToutCocher(ici, liste.size) { x -> liste.map { it.fichier }.let { coches = if (x) coches + it else coches - it.toSet() } }
        LazyVerticalGrid(GridCells.Adaptive(150.dp), Modifier.weight(1f), contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(liste, key = { it.fichier.path }) { x ->
                val f = x.fichier
                Box(Modifier.aspectRatio(1f).clip(RoundedCornerShape(12.dp)).clickable { m.ouvrirDetail(f) }) {
                    Vignette(f, Modifier.fillMaxSize(), 400)
                    Checkbox(f in coches, { coches = if (f in coches) coches - f else coches + f },
                        Modifier.padding(4.dp).background(Color.White.copy(alpha = .85f), RoundedCornerShape(12.dp)))
                    if (Lieux.dApplication(f)) Box(Modifier.align(Alignment.BottomStart).background(Color.White.copy(alpha = .85f)).padding(6.dp, 2.dp)) { Petit("Application") }
                }
            }
        }
    }
    if (confirmer) DialogueJeter(m, lot.map { it.fichier }, { confirmer = false }) { coches = emptySet() }
}

// ------------------------------------------------------------- ajouter un lieu

private fun quand(f: Fichier) = f.prise ?: f.retenue?.d ?: f.modif

@Composable
fun EcranLieu(m: Modele) {
    LaunchedEffect(Unit) { m.charger(false) }
    var coches by remember { mutableStateOf<Set<Fichier>>(emptySet()) }
    var chercher by remember { mutableStateOf(false) }
    var ville by remember { mutableStateOf<Ville?>(null) }
    var proches by remember { mutableStateOf(false) }
    val l = m.fichiers
    val sans = remember(l, m.version) { l.orEmpty().filter(::peutRecevoirLieu).sortedByDescending(::quand) }
    val jours = remember(sans) { sans.groupBy { quand(it).toLocalDate() }.entries.toList() }
    val propositions = remember(l, m.version) { lieuxProposes(l.orEmpty()) }
    val lot = sans.filter { it in coches }
    Page("Ajouter un lieu", m::retour, bas = if (sans.isEmpty()) null else ({
        GrosBouton(if (lot.isEmpty()) "Cochez des photos" else "Choisir le lieu de ${nombre(lot.size, "photo")}", lot.isNotEmpty()) { chercher = true }
    })) {
        if (l == null) return@Page
        val refuses = l.count { it.gps == null && !peutRecevoirLieu(it) }
        val autres = if (refuses > 0) " ${nombre(refuses, "autre fichier, une vidéo ou une photo", "autres fichiers, des vidéos ou des photos")} d’un format qui n’accepte pas de lieu, ${if (refuses > 1) "ne sont pas montrés" else "n’est pas montré"}." else ""
        if (sans.isEmpty()) return@Page Vide((if (l.isEmpty()) "Aucune photo dans ce dossier." else "Aucune photo à compléter.") + autres)
        LazyColumn(Modifier.weight(1f)) {
            item("note") { Note("${nombre(sans.size, "photo")} sans lieu. Cochez celles prises au même endroit.$autres") }
            if (propositions.isNotEmpty()) item("proches") {
                Carton(Modifier.padding(16.dp, 8.dp)) {
                    Text("${nombre(propositions.size, "photo a été prise", "photos ont été prises")} à moins de trois heures d’une photo dont le lieu est connu.")
                    Spacer(Modifier.height(8.dp))
                    BoutonSimple(if (propositions.size > 1) "Leur donner le même lieu" else "Lui donner le même lieu") { proches = true }
                }
            }
            for ((jour, x) in jours) {
                item("j$jour") {
                    val n = x.count { it in coches }
                    Row(Modifier.fillMaxWidth().background(Couleurs.voile).clickable { coches = if (n < x.size) coches + x else coches - x.toSet() }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(n == x.size, null, Modifier.padding(16.dp))
                        Text("${jourEnClair(jour)} (${x.size})", fontWeight = FontWeight.Bold)
                    }
                }
                items(x, key = { it.chemin.path }) { f ->
                    Ligne(f.chemin, f in coches, { coches = if (f in coches) coches - f else coches + f }, { m.aller(Ecran.Detail(f)) }) {
                        Nom(f.nom)
                        Petit(m.nomDossier(f.dossier))
                        propositions[f]?.let { Petit("Peut-être ${it.lieu.ifEmpty { "au même endroit que ${it.nom}" }}", Couleurs.bleu) }
                    }
                }
            }
        }
    }
    // la liste des villes se prépare pendant que les photos sont cochées
    LaunchedEffect(Unit) { withContext(Dispatchers.Default) { chercherVilles("paris") } }
    if (chercher) DialogueVille({ chercher = false }) { chercher = false; ville = it }
    ville?.let { v ->
        Dialogue("Ajouter ce lieu à ${nombre(lot.size, "photo")} ?", "Oui, ajouter", { ville = null }, action = { m.donnerLieu(lot.map { it to (v.la to v.lo) }); coches = emptySet() }) {
            Text("${v.nom}, ${v.pays}", fontWeight = FontWeight.Bold)
            Text("Le centre de la ville sera inscrit dans les photos. L’image et la date ne changent pas. Vous pourrez annuler.")
        }
    }
    if (proches) Dialogue("Donner le même lieu à ${nombre(propositions.size, "photo")} ?", "Oui, ajouter", { proches = false }, action = { m.donnerLieu(propositions.map { (f, x) -> f to x.gps!! }) }) {
        propositions.values.groupingBy { it.lieu.ifEmpty { "Loin de toute ville" } }.eachCount().entries.sortedByDescending { it.value }.take(8).forEach { Text("${it.key} : ${nombre(it.value, "photo")}") }
        Text("Chaque photo reçoit la position de la photo située la plus proche dans le temps. Vous pourrez annuler.")
    }
}

private val MOIS_CLAIRS = listOf("janvier", "février", "mars", "avril", "mai", "juin", "juillet", "août", "septembre", "octobre", "novembre", "décembre")
private fun jourEnClair(d: LocalDate) = "${if (d.dayOfMonth == 1) "1er" else d.dayOfMonth} ${MOIS_CLAIRS[d.monthValue - 1]} ${d.year}"

@Composable
private fun DialogueVille(fermer: () -> Unit, choisir: (Ville) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    val r by produceState<List<Ville>?>(emptyList(), q) {
        if (q.trim().length < 2) { value = emptyList(); return@produceState }
        value = null
        delay(250)
        value = withContext(Dispatchers.Default) { chercherVilles(q) }
    }
    AlertDialog(fermer, title = { Text("Où ont-elles été prises ?", fontWeight = FontWeight.Bold) }, text = {
        Column {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), singleLine = true, placeholder = { Text("Nom de la ville") }, leadingIcon = { Icon(Icons.Filled.Search, null) }, shape = RoundedCornerShape(16.dp))
            val l = r
            if (q.trim().length < 2) Petit("Tapez le début du nom, par exemple « Lyon ». Ajoutez le pays après une virgule si plusieurs villes portent ce nom.")
            else if (l == null) Petit("Recherche…")
            else if (l.isEmpty()) Petit("Aucune ville trouvée. Essayez la ville la plus proche.")
            LazyColumn(Modifier.heightIn(max = 300.dp)) {
                items(l.orEmpty()) { v ->
                    Row(Modifier.fillMaxWidth().clickable { choisir(v) }.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Place, null, tint = Couleurs.bleu)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(v.nom, fontWeight = FontWeight.Medium)
                            Petit(v.pays + if (v.repere.isNotEmpty()) ", vers ${v.repere}" else "")
                        }
                    }
                }
            }
        }
    }, confirmButton = { BoutonSimple("Non, revenir", action = fermer) })
}

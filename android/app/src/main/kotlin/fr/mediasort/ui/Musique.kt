package fr.mediasort.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.mediasort.moteur.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

enum class Atelier { MODIFIER, CONTROLER, INTERNET, REMPLIR, NETTOYER, RENOMMER, RANGER }

/** Les écrans de musique travaillent tous sur la même liste, lue une seule fois. */
@Composable
fun EcranMusique(m: Modele, atelier: Atelier) {
    LaunchedEffect(Unit) { m.chercherMusique() }
    val l = m.musique ?: return Page("Musique", m::retour) {}
    if (l.isEmpty()) return Page("Musique", m::retour) { Vide("Aucune musique dans « ${m.nomDossier(m.racine)} ».") }
    when (atelier) {
        Atelier.MODIFIER -> TagsALaMain(m, l)
        Atelier.CONTROLER -> ControlerTags(m, l)
        Atelier.INTERNET -> ChoisirAlbum(m, l)
        Atelier.REMPLIR -> TagsDesNoms(m, l)
        Atelier.NETTOYER -> NettoyerTags(m, l)
        Atelier.RENOMMER -> NomsDesTags(m, l)
        Atelier.RANGER -> RangerMusique(m, l)
    }
}

private fun resume(x: Tags) = listOf(Tag.PISTE, Tag.TITRE, Tag.ARTISTE, Tag.ALBUM, Tag.ANNEE).mapNotNull { x[it] }.joinToString(" · ")

@Composable
private fun TagsDesNoms(m: Modele, l: List<Morceau>) {
    var modele by rememberSaveable { mutableStateOf(AUTO) }
    var remplacer by rememberSaveable { mutableStateOf(false) }
    var exclus by remember { mutableStateOf<Set<Morceau>>(emptySet()) }
    var choix by remember { mutableStateOf(false) }
    var confirmer by remember { mutableStateOf(false) }
    val liste = remember(l, m.version, modele, remplacer) { proposerTags(l, modele, remplacer); l.filter { it.proposes.isNotEmpty() } }
    val lignes = liste.map { it to it.proposes }
    val lot = liste.filter { it !in exclus }
    Page("Remplir les tags", m::retour, bas = {
        GrosBouton(if (lot.isEmpty()) "Rien à remplir" else "Remplir les tags de ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
    }) {
        Reglage("Le nom contient", MODELES_LECTURE.first { it.first == modele }.second, Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp)) { choix = true }
        Interrupteur("Remplacer aussi les tags déjà remplis", remplacer, Modifier.padding(horizontal = 16.dp)) { remplacer = it }
        if (liste.isEmpty()) return@Page Vide("Rien à ajouter : les tags sont déjà remplis, ou les noms ne correspondent pas à ce modèle.")
        ToutCocher(lot.size, liste.size) { exclus = if (it) emptySet() else liste.toSet() }
        LazyColumn(Modifier.weight(1f)) {
            items(lignes, key = { it.first.chemin.path }) { (x, proposes) ->
                val change = { exclus = if (x in exclus) exclus - x else exclus + x }
                Ligne(x.chemin, x !in exclus, change, change) {
                    Petit(x.nom)
                    for ((k, v) in proposes) Petit("${k.titre} : $v" + if (x.t(k).isNotEmpty()) " (avant : ${x.t(k)})" else "", Couleurs.bleu, true)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    if (choix) Choix("Le nom contient", MODELES_LECTURE.map { it.first }, modele, { choix = false }, { x ->
        MODELES_LECTURE.first { it.first == x }.second to if (x == AUTO) "MediaSort reconnaît les formes habituelles" else ""
    }) { modele = it; exclus = emptySet() }
    if (confirmer) Dialogue("Remplir les tags de ${fichiers(lot.size)} ?", "Oui, remplir", { confirmer = false }, action = { m.ecrireTags(lot) }) {
        lot.take(3).forEach { Petit("${it.nom}\n→ ${resume(it.proposes)}") }
        Text("Le son et la pochette ne changent pas. Vous pourrez annuler.")
    }
}

@Composable
private fun TagsALaMain(m: Modele, l: List<Morceau>) {
    m.version
    val libres = remember(l) { l.filter { it.ecrivable } }
    val lot = libres.filter { it in m.morceauxCoches }
    Page("Modifier les tags", m::retour, bas = {
        GrosBouton(if (lot.isEmpty()) "Cochez des morceaux" else "Modifier les tags de ${fichiers(lot.size)}", lot.isNotEmpty()) { m.aller(Ecran.EditerTags(lot)) }
    }) {
        val refuses = l.size - libres.size
        Note("Touchez un morceau pour changer ses tags, ou cochez-en plusieurs pour leur donner le même album, le même artiste ou la même pochette." +
            if (refuses > 0) " ${nombre(refuses, "fichier")} d’un format sans tags, ou abîmé, ${if (refuses > 1) "ne sont pas montrés" else "n’est pas montré"}." else "")
        if (libres.isEmpty()) return@Page
        ToutCocher(lot.size, libres.size) { m.morceauxCoches = if (it) libres.toSet() else emptySet() }
        LazyColumn(Modifier.weight(1f)) {
            items(libres.map { Triple(it, it.tags, it.lecture) }, key = { it.first.chemin.path }) { (x, tags, lecture) ->
                val coche = x in m.morceauxCoches
                Ligne(x.chemin, coche, { m.morceauxCoches = if (coche) m.morceauxCoches - x else m.morceauxCoches + x }, { m.aller(Ecran.EditerTags(listOf(x))) }, variante = lecture) {
                    Nom(x.nom)
                    Petit(resume(tags).ifEmpty { "Aucun tag" }, if (tags.isEmpty()) Couleurs.brique else Couleurs.gris)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun NomsDesTags(m: Modele, l: List<Morceau>) {
    var modele by rememberSaveable { mutableStateOf(MODELES_MORCEAU[0].first) }
    var exclus by remember { mutableStateOf<Set<Morceau>>(emptySet()) }
    var choix by remember { mutableStateOf(false) }
    var confirmer by remember { mutableStateOf(false) }
    // le nouveau nom fait partie de la liste : sans lui, changer de modèle ne rafraîchirait rien
    val liste by produceState<List<Pair<Morceau, String>>?>(null, l, m.version, modele) {
        value = withContext(Dispatchers.IO) { planifierNomsMusique(l, modele); l.map { it to it.fichier.nouveau }.filter { it.second.isNotEmpty() } }
    }
    val noms = liste.orEmpty()
    val x = noms.map { it.first }
    val lot = x.filter { it !in exclus }
    val sans = remember(l, m.version) { l.count { it.t(Tag.TITRE).isEmpty() } }
    Page("Renommer les morceaux", m::retour, bas = {
        GrosBouton(if (lot.isEmpty()) "Rien à renommer" else "Renommer ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
    }) {
        Reglage("Nouveau nom", MODELES_MORCEAU.first { it.first == modele }.second, Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp)) { choix = true }
        if (sans > 0) Note("${fichiers(sans)} sans titre ${if (sans > 1) "garderont leur nom" else "gardera son nom"}.")
        if (liste == null) return@Page
        if (x.isEmpty()) return@Page Vide("Les noms sont déjà bons, ou les tags sont vides.")
        ToutCocher(lot.size, x.size) { exclus = if (it) emptySet() else x.toSet() }
        LazyColumn(Modifier.weight(1f)) {
            items(noms, key = { it.first.chemin.path }) { (f, nouveau) ->
                val change = { exclus = if (f in exclus) exclus - f else exclus + f }
                Ligne(f.chemin, f !in exclus, change, change) { Petit(f.nom); Nom(nouveau) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    if (choix) Choix("Nouveau nom", MODELES_MORCEAU.map { it.first }, modele, { choix = false }, { a -> MODELES_MORCEAU.first { it.first == a }.second to "" }) { modele = it }
    if (confirmer) Dialogue("Renommer ${fichiers(lot.size)} ?", "Oui, renommer", { confirmer = false }, action = { m.renommerFichiers(lot.map { it.fichier }) }) {
        lot.take(3).forEach { Petit("${it.nom}\n→ ${it.fichier.nouveau}") }
        Text("Aucun fichier ne sera remplacé. Vous pourrez annuler.")
    }
}

@Composable
private fun RangerMusique(m: Modele, l: List<Morceau>) {
    var dest by rememberSaveable { mutableStateOf("") }
    var vider by rememberSaveable { mutableStateOf(true) }
    var confirmer by remember { mutableStateOf(false) }
    val d = if (dest.isNotEmpty()) File(dest) else if (m.volumes.any { it.first == m.racine }) File(m.racine, "Music") else m.racine
    val plan by produceState<List<Etape>?>(null, l, m.version, d) { value = null; value = withContext(Dispatchers.IO) { planifierMusique(l, d) } }
    val p = plan
    val lot = p.orEmpty().filter { it.etat == Etat.DEPLACER }
    Page("Ranger la musique", m::retour, bas = if (p == null) null else ({
        Interrupteur("Retirer les dossiers devenus vides", vider) { vider = it }
        GrosBouton(if (lot.isEmpty()) "Rien à ranger" else "Ranger ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
    })) {
        Reglage("Ranger dans", m.nomDossier(d), Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp)) { m.aller(Ecran.ChoixDossier("Ranger dans", d) { dest = it.path }) }
        if (p == null) return@Page Vide("Préparation…")
        val n = p.groupingBy { it.etat }.eachCount()
        Note((listOf("Un dossier par artiste, puis un par album.") + listOfNotNull(
            n[Etat.EN_PLACE]?.let { nombre(it, "déjà à sa place", "déjà à leur place") + "." },
            n[Etat.SANS_DATE]?.let { nombre(it, "sans artiste, qui ne bougera pas", "sans artiste, qui ne bougeront pas") + "." },
            n[Etat.DEJA]?.let { nombre(it, "dont une copie identique est déjà rangée, laissé en place", "dont une copie identique est déjà rangée, laissés en place") + "." },
        )).joinToString(" "))
        if (lot.isEmpty()) return@Page Vide("Rien à déplacer.")
        val groupes = remember(p) { lot.groupBy { it.cible.parentFile!! }.toSortedMap() }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(groupes.entries.toList(), key = { it.key.path }) { (dossier, x) ->
                Carton {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Folder, null, tint = Couleurs.bleu)
                        Text(dossier.relativeToOrSelf(d).path.replace("/", " / "), Modifier.padding(start = 10.dp).weight(1f), fontWeight = FontWeight.Bold)
                        Petit("${x.size}")
                    }
                    x.take(3).forEach { Petit(it.fichier.nom) }
                    if (x.size > 3) Petit("… et ${x.size - 3} de plus")
                }
            }
        }
    }
    if (confirmer) Dialogue("Ranger ${fichiers(lot.size)} ?", "Oui, ranger", { confirmer = false }, action = { m.rangerFichiers(lot, vider) }) {
        Text("Ils iront dans « ${m.nomDossier(d)} ». Aucun fichier ne sera remplacé. Vous pourrez annuler.")
        Text("Les listes de lecture enregistrées dans des fichiers ne suivront pas.")
    }
}

package fr.mediasort.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import fr.mediasort.moteur.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Trier la musique : quatre étapes indépendantes, dans l'ordre où elles servent d'habitude. */
@Composable
fun EcranMusique(m: Modele, onglet: Int) {
    LaunchedEffect(Unit) { m.chercherMusique() }
    var vue by rememberSaveable { mutableIntStateOf(onglet) }
    val l = m.musique ?: return Page("Trier la musique", m::retour) {}
    if (l.isEmpty()) return Page("Trier la musique", m::retour) { Vide("Aucune musique dans « ${m.nomDossier(m.racine)} ».") }
    val onglets: @Composable () -> Unit = {
        // deux lignes : les quatre choix restent visibles sans faire défiler
        for (ligne in listOf(0 to "Remplir les tags", 1 to "Modifier les tags", 2 to "Renommer", 3 to "Ranger").chunked(2))
            Row(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
                for ((v, t) in ligne) FilterChip(v == vue, { vue = v }, { Text(t, Modifier.padding(vertical = 8.dp)) }, Modifier.weight(1f))
            }
    }
    key(vue) {
        when (vue) {
            0 -> TagsDesNoms(m, l, onglets)
            1 -> TagsALaMain(m, l, onglets)
            2 -> NomsDesTags(m, l, onglets)
            else -> RangerMusique(m, l, onglets)
        }
    }
}

private fun resume(x: Tags) = listOf(Tag.PISTE, Tag.TITRE, Tag.ARTISTE, Tag.ALBUM, Tag.ANNEE).mapNotNull { x[it] }.joinToString(" · ")

@Composable
private fun TagsDesNoms(m: Modele, l: List<Morceau>, onglets: @Composable () -> Unit) {
    var modele by rememberSaveable { mutableStateOf(AUTO) }
    var remplacer by rememberSaveable { mutableStateOf(false) }
    var exclus by remember { mutableStateOf<Set<Morceau>>(emptySet()) }
    var choix by remember { mutableStateOf(false) }
    var confirmer by remember { mutableStateOf(false) }
    val liste = remember(l, m.version, modele, remplacer) { proposerTags(l, modele, remplacer); l.filter { it.proposes.isNotEmpty() } }
    val lignes = liste.map { it to it.proposes }
    val lot = liste.filter { it !in exclus }
    Page("Trier la musique", m::retour, bas = {
        GrosBouton(if (lot.isEmpty()) "Rien à remplir" else "Remplir les tags de ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
    }) {
        onglets()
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
private fun TagsALaMain(m: Modele, l: List<Morceau>, onglets: @Composable () -> Unit) {
    var coches by remember { mutableStateOf<Set<Morceau>>(emptySet()) }
    var editer by remember { mutableStateOf<List<Morceau>?>(null) }
    m.version
    val libres = remember(l) { l.filter { it.ecrivable } }
    val lot = libres.filter { it in coches }
    Page("Trier la musique", m::retour, bas = {
        GrosBouton(if (lot.isEmpty()) "Cochez des morceaux" else "Modifier les tags de ${fichiers(lot.size)}", lot.isNotEmpty()) { editer = lot }
    }) {
        onglets()
        val refuses = l.size - libres.size
        Note("Touchez un morceau pour changer ses tags, ou cochez-en plusieurs pour leur donner le même album ou le même artiste." +
            if (refuses > 0) " ${nombre(refuses, "fichier")} d’un format sans tags, ou abîmé, ${if (refuses > 1) "ne sont pas montrés" else "n’est pas montré"}." else "")
        if (libres.isEmpty()) return@Page
        ToutCocher(lot.size, libres.size) { coches = if (it) libres.toSet() else emptySet() }
        LazyColumn(Modifier.weight(1f)) {
            items(libres.map { it to it.tags }, key = { it.first.chemin.path }) { (x, tags) ->
                Ligne(x.chemin, x in coches, { coches = if (x in coches) coches - x else coches + x }, { editer = listOf(x) }) {
                    Nom(x.nom)
                    Petit(resume(tags).ifEmpty { "Aucun tag" }, if (tags.isEmpty()) Couleurs.brique else Couleurs.gris)
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    editer?.let { x -> DialogueTags(x, { editer = null }) { champs -> x.forEach { it.proposes = champs }; m.ecrireTags(x) } }
}

/** Un seul morceau : un champ vidé est effacé. Plusieurs : seuls les champs touchés changent. */
@Composable
private fun DialogueTags(l: List<Morceau>, fermer: () -> Unit, choisir: (Tags) -> Unit) {
    val seul = l.size == 1
    val depart = remember { Tag.entries.associateWith { k -> l.map { it.t(k) }.distinct().singleOrNull() } }
    val saisie = remember { mutableStateMapOf<Tag, String>().apply { depart.forEach { (k, v) -> put(k, v ?: "") } } }
    val change = Tag.entries.filter { saisie[it]!!.trim() != depart[it].orEmpty() }
    val piste = saisie[Tag.PISTE]!!.trim()
    val pisteBonne = piste.isEmpty() || Tag.PISTE !in change || Regex("[0-9]{1,3}(/[0-9]{1,3})?").matches(piste)
    Dialogue(if (seul) "Tags du morceau" else "Tags de ${fichiers(l.size)}", "Enregistrer", fermer, change.isNotEmpty() && pisteBonne,
        action = { choisir(change.associateWith { saisie[it]!!.trim() }) }) {
        Petit(if (seul) l[0].nom else "Seuls les champs que vous changez seront inscrits, dans tous ces fichiers.")
        for (k in Tag.entries) if (seul || k != Tag.TITRE && k != Tag.PISTE) OutlinedTextField(saisie[k]!!, { saisie[k] = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(k.titre) }, placeholder = { if (depart[k] == null) Text("Plusieurs valeurs") },
            keyboardOptions = if (k == Tag.ANNEE) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default)
        if (!pisteBonne) Petit("Le numéro de piste s’écrit 3 ou 3/12.", Couleurs.brique)
    }
}

@Composable
private fun NomsDesTags(m: Modele, l: List<Morceau>, onglets: @Composable () -> Unit) {
    var modele by rememberSaveable { mutableStateOf(MODELES_MORCEAU[0].first) }
    var exclus by remember { mutableStateOf<Set<Morceau>>(emptySet()) }
    var choix by remember { mutableStateOf(false) }
    var confirmer by remember { mutableStateOf(false) }
    val liste by produceState<List<Morceau>?>(null, l, m.version, modele) {
        value = withContext(Dispatchers.IO) { planifierNomsMusique(l, modele); l.filter { it.fichier.nouveau.isNotEmpty() } }
    }
    val x = liste.orEmpty()
    val lot = x.filter { it !in exclus }
    val sans = remember(l, m.version) { l.count { it.t(Tag.TITRE).isEmpty() } }
    Page("Trier la musique", m::retour, bas = {
        GrosBouton(if (lot.isEmpty()) "Rien à renommer" else "Renommer ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
    }) {
        onglets()
        Reglage("Nouveau nom", MODELES_MORCEAU.first { it.first == modele }.second, Modifier.padding(16.dp, 8.dp, 16.dp, 0.dp)) { choix = true }
        if (sans > 0) Note("${fichiers(sans)} sans titre ${if (sans > 1) "garderont leur nom" else "gardera son nom"}.")
        if (liste == null) return@Page
        if (x.isEmpty()) return@Page Vide("Les noms sont déjà bons, ou les tags sont vides.")
        ToutCocher(lot.size, x.size) { exclus = if (it) emptySet() else x.toSet() }
        LazyColumn(Modifier.weight(1f)) {
            items(x.map { it to it.fichier.nouveau }, key = { it.first.chemin.path }) { (f, nouveau) ->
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
private fun RangerMusique(m: Modele, l: List<Morceau>, onglets: @Composable () -> Unit) {
    var dest by rememberSaveable { mutableStateOf("") }
    var vider by rememberSaveable { mutableStateOf(true) }
    var confirmer by remember { mutableStateOf(false) }
    val d = if (dest.isNotEmpty()) File(dest) else if (m.volumes.any { it.first == m.racine }) File(m.racine, "Music") else m.racine
    val plan by produceState<List<Etape>?>(null, l, m.version, d) { value = null; value = withContext(Dispatchers.IO) { planifierMusique(l, d) } }
    val p = plan
    val lot = p.orEmpty().filter { it.etat == Etat.DEPLACER }
    Page("Trier la musique", m::retour, bas = if (p == null) null else ({
        Interrupteur("Retirer les dossiers devenus vides", vider) { vider = it }
        GrosBouton(if (lot.isEmpty()) "Rien à ranger" else "Ranger ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
    })) {
        onglets()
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

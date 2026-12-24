package fr.mediasort.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.mediasort.moteur.*

@Composable
fun <T> Filtres(l: List<Pair<T, String>>, actuel: T, choisir: (T) -> Unit) = Row(
    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)
) {
    for ((v, t) in l) FilterChip(v == actuel, { choisir(v) }, { Text(t, Modifier.padding(vertical = 8.dp)) })
}

/** Case « tout cocher » au-dessus d'une liste. */
@Composable
fun ToutCocher(n: Int, total: Int, change: (Boolean) -> Unit) = Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
    Checkbox(n == total && total > 0, { change(n < total) }, Modifier.padding(4.dp))
    Text(if (n == 0) "Rien n’est coché" else "${nombre(n, "coché", "cochés")} sur $total")
}

private fun enregistrer(m: Modele, l: List<Fichier>) = m.exporter("MediaSort-liste", listOf(
    listOf("Fichier", "Dossier", "Prise de vue", "Date du fichier", "Date proposée", "Provenance", "Remarques", "Lieu", "Taille (octets)")
) + l.map { f ->
    listOf(f.nom, f.dossier.path, f.prise?.complet() ?: "", f.modif.complet(), f.retenue?.texte() ?: "", f.source, f.anomalies.values.joinToString(" | "), f.lieu, f.taille.toString())
})

// ------------------------------------------------------------- corriger les dates

@Composable
fun EcranDates(m: Modele) {
    LaunchedEffect(Unit) { m.charger(false) }
    var vue by rememberSaveable { mutableIntStateOf(0) }
    var coches by remember { mutableStateOf<Set<Fichier>?>(null) }
    var redater by rememberSaveable { mutableStateOf(true) }
    var confirmer by remember { mutableStateOf(false) }
    var dater by remember { mutableStateOf(false) }
    val l = m.fichiers
    val (a, b) = remember(l, m.version, redater) {
        l.orEmpty().filter { interneACorriger(it) || conflitNom(it) || redater && fichierARedater(it) } to l.orEmpty().filter(::aVerifier)
    }
    val liste = when (vue) { 0 -> a; 1 -> b; else -> l.orEmpty().filter { it.media } }
    // ce qui est proposé est coché d'office, sauf quand un doute reste (voir aCocher)
    val choisis = coches ?: a.filterTo(HashSet(), ::aCocher)
    val lot = remember(choisis, a) { a.filter { it in choisis } }
    val ici = remember(choisis, liste) { liste.filter { it in choisis } }
    // la date vient d'être choisie : il ne reste qu'à confirmer
    fun choisies(x: List<Fichier>) {
        m.reevaluer(x)
        coches = x.toSet()
        vue = 0
        confirmer = true
    }
    Page("Corriger les dates", m::retour, bas = if (l == null) null else ({
        if (vue == 0) {
            Interrupteur("Remettre aussi la date des fichiers", redater) { redater = it }
            GrosBouton(if (lot.isEmpty()) "Rien à corriger" else "Corriger ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
        }
        // sans rien cocher, le bouton vaut pour toute la liste, sauf les fichiers des applications
        val avecNom = remember(ici, liste, m.version) { ici.ifEmpty { liste.filter { !Lieux.dApplication(it.chemin) } }.filter(::nomUtile) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BoutonSimple(if (avecNom.isEmpty()) "Pas de date dans les noms" else "Prendre la date du nom (${avecNom.size})", Modifier.weight(1f), avecNom.isNotEmpty()) {
                for (f in avecNom) f.manuelle = dateChoisieDuNom(f.nom)
                choisies(avecNom)
            }
            BoutonSimple(if (vue == 0) "Donner une autre date" else "Donner une date", Modifier.weight(1f), ici.isNotEmpty()) { dater = true }
        }
    })) {
        if (l == null) return@Page
        if (m.partiel) Note("Lecture arrêtée avant la fin : liste incomplète.")
        Filtres(listOf(0 to "À corriger (${a.size})", 1 to "Sans date sûre (${b.size})", 2 to "Toutes"), vue) { vue = it; coches = if (it == 0) null else emptySet() }
        if (liste.isEmpty()) return@Page Vide(if (vue == 0) "Aucune date à corriger ici." else if (vue == 1) "Toutes les photos ont une date." else "Aucune photo ni vidéo dans ce dossier.")
        ToutCocher(ici.size, liste.size) { coches = if (it) liste.toSet() else emptySet() }
        LazyColumn(Modifier.weight(1f)) {
            items(liste, key = { it.chemin.path }) { f ->
                Ligne(f.chemin, f in choisis, { coches = if (f in choisis) choisis - f else choisis + f }, { m.aller(Ecran.Detail(f)) }) {
                    Nom(f.nom)
                    val d = dateAEcrire(f)
                    if (interneACorriger(f) && secondaireSeule(f)) {
                        Petit("Une deuxième date est fausse : ${f.secondaire!!.jour()}")
                        Petit("Proposée partout : ${d!!.jour()} (${f.source})", Couleurs.bleu, true)
                    } else if (interneACorriger(f)) {
                        Petit("Date actuelle : ${f.prise?.jour() ?: "aucune"}")
                        Petit("Proposée : ${d!!.jour()} (${f.source})", Couleurs.bleu, true)
                        f.anomalies[Anomalie.VOISINS]?.let { Petit(it, Couleurs.brique) }
                    } else if (conflitNom(f)) {
                        Petit("Le nom dit ${f.duNom!!.d.jour()}")
                        Petit("Proposée : ${d!!.jour()} (${f.source})", Couleurs.bleu, true)
                        Petit("Nouveau nom : ${remplacerDate(f.nom, d)}")
                        if (!aCocher(f)) Petit("À vérifier : la prise de vue est peut-être fausse", Couleurs.brique)
                    } else if (fichierARedater(f)) {
                        Petit("Fichier daté du ${f.modif.jour()}")
                        Petit("Proposée : ${d!!.jour()} (${f.source})", Couleurs.bleu, true)
                    } else {
                        Petit(f.retenue?.texte() ?: "Pas de date sûre")
                        f.anomalies.entries.maxByOrNull { it.key.gravite }?.let { Petit(it.value, Couleurs.brique) }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    if (confirmer && lot.isEmpty()) Dialogue("Rien à corriger", "D’accord", { confirmer = false }, non = "", action = {}) { Text("Ces fichiers portent déjà cette date.") }
    else if (confirmer) Dialogue("Corriger ${fichiers(lot.size)} ?", "Oui, corriger", { confirmer = false }, action = { m.corriger(lot, redater); coches = null }) {
        val n = lot.count(::interneACorriger)
        if (n > 0) Text("La bonne date sera inscrite dans ${nombre(n, "photo ou vidéo", "photos et vidéos")}. L’image elle-même ne change pas.")
        val midi = lot.count { interneACorriger(it) && it.retenue?.p == Precision.JOUR }
        if (midi > 0) Text("Pour $midi d’entre elles, seul le jour est connu : l’heure sera midi.")
        val sans = lot.count { dateAEcrire(it) != it.prise && !it.ecrivable }
        if (sans > 0) Text("$sans ont un format qui n’accepte pas de date : seule la date du fichier changera.")
        val noms = lot.count(::conflitNom)
        if (noms > 0) Text("La date sera corrigée dans le nom de ${fichiers(noms)}.")
        Text("Vous pourrez annuler.")
    }
    if (dater) {
        val s = remember { ici.sortedBy { it.prise ?: it.modif } }
        val ecarts = s.size > 1 && s.all { it.prise != null }
        DialogueDate(if (s.size > 1) "Vraie date de la première photo" else "Vraie date", s.firstOrNull()?.let { it.retenue?.d ?: it.prise }, s.size > 1, ecarts, { dater = false }, sources(s, ::choisies)) { d, suivre ->
            for (f in s) f.manuelle = if (suivre) Moment(d.d + java.time.Duration.between(s[0].prise, f.prise)) else d
            choisies(s)
        }
    }
}

/** Le nom donne une date que la photo n'a pas encore. */
private fun nomUtile(f: Fichier): Boolean {
    val n = dateChoisieDuNom(f.nom) ?: return false
    return f.media && f.prise?.let { n.ecart(it).isZero } != true
}

/** Dates que chaque fichier porte déjà, à reprendre telles quelles. */
private fun sources(l: List<Fichier>, fin: (List<Fichier>) -> Unit): List<Pair<String, () -> Unit>> {
    fun prendre(x: List<Fichier>, date: (Fichier) -> Moment?): () -> Unit = { x.forEach { it.manuelle = date(it) }; fin(x) }
    val noms = l.filter { dateChoisieDuNom(it.nom) != null }
    val jour = noms.singleOrNull()?.takeIf { l.size == 1 }?.let { " : ${dateChoisieDuNom(it.nom)!!.texte()}" }
    return listOfNotNull(
        if (l.all { it.prise != null } && l.any { it.retenue?.d != it.prise }) "Ou garder la date de prise de vue" to prendre(l) { Moment(it.prise!!) } else null,
        if (noms.isNotEmpty()) "Ou prendre la date du nom" + (jour ?: if (noms.size < l.size) " (${noms.size} sur ${l.size})" else "") to prendre(noms) { dateChoisieDuNom(it.nom) } else null,
        "Ou prendre la date de modification" to prendre(l) { Moment(it.modif) },
    )
}

// ------------------------------------------------------------- renommer

@Composable
fun EcranNoms(m: Modele) {
    LaunchedEffect(Unit) { m.charger(false) }
    var modele by rememberSaveable { mutableStateOf(MODELE_DEFAUT) }
    var exclus by remember { mutableStateOf<Set<Fichier>?>(null) }
    var choix by remember { mutableStateOf(false) }
    var confirmer by remember { mutableStateOf(false) }
    var editer by remember { mutableStateOf<Fichier?>(null) }
    val l = m.fichiers
    // le nouveau nom fait partie de la liste : sans lui, changer de modèle ne rafraîchirait rien
    val noms by produceState<List<Pair<Fichier, String>>?>(null, l, m.version, modele) {
        value = if (l == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { planifierNoms(l, modele); l.map { it to it.nouveau }.filter { it.second.isNotEmpty() } }
    }
    val x = noms?.map { it.first }
    // une date qui étonne donnerait un mauvais nom : ces photos ne sont pas cochées d'office
    fun doute(f: Fichier) = if (f.manuelle != null) null else f.anomalies.entries.find { it.key.gravite >= 3 }?.value
    val sans = exclus ?: x.orEmpty().filterTo(HashSet()) { doute(it) != null }
    val lot = x.orEmpty().filter { it !in sans }
    Page("Renommer", m::retour, bas = if (x == null) null else ({
        GrosBouton(if (lot.isEmpty()) "Rien à renommer" else "Renommer ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
    })) {
        if (l == null || x == null) return@Page
        Reglage("Nouveau nom", MODELES_NOM.find { it.first == modele }?.second ?: modele, Modifier.padding(horizontal = 16.dp)) { choix = true }
        Interrupteur("Si une photo n’a pas de date, prendre celle du fichier (moins sûr)", m.utiliserModif, Modifier.padding(horizontal = 16.dp)) { m.utiliserModif = it; m.reevaluer(l) }
        if (x.isEmpty()) return@Page Vide(if (l.isEmpty()) "Aucune photo ni vidéo dans ce dossier." else "Les noms sont déjà bons, ou les photos n’ont pas de date.")
        ToutCocher(lot.size, x.size) { exclus = if (it) emptySet() else x.toSet() }
        LazyColumn(Modifier.weight(1f)) {
            items(noms.orEmpty(), key = { it.first.chemin.path }) { (f, nouveau) ->
                Ligne(f.chemin, f !in sans, { exclus = if (f in sans) sans - f else sans + f }, { editer = f }) {
                    Petit(f.nom)
                    Nom(nouveau)
                    doute(f)?.let { Petit(it, Couleurs.brique) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    if (choix) Choix("Nouveau nom", MODELES_NOM.map { it.first }, modele, { choix = false }, { x ->
        MODELES_NOM.first { it.first == x }.second to x.replace("{date}", "2004-08-15").replace("{heure}", "14-30-05").replace("{texte}", "plage")
            .replace("{ville}", "Milan").replace("{dossier}", "Italie").replace("{appareil}", "Canon-EOS-70D").replace("{original}", "IMG_1234")
    }) { modele = it }
    editer?.let { f -> DialogueNom(f.nouveau, { editer = null }) { f.nomManuel = it; m.version++ } }
    if (confirmer) Dialogue("Renommer ${fichiers(lot.size)} ?", "Oui, renommer", { confirmer = false }, action = { m.renommerFichiers(lot) }) {
        lot.take(3).forEach { Petit("${it.nom}\n→ ${it.nouveau}") }
        Text("Aucun fichier ne sera remplacé. Vous pourrez annuler.")
    }
}

@Composable
private fun DialogueNom(depart: String, fermer: () -> Unit, choisir: (String) -> Unit) {
    val ext = extension(depart)
    var n by remember { mutableStateOf(tige(depart)) }
    Dialogue("Changer le nom", "Utiliser ce nom", fermer, nomValide(n), action = { choisir(n.trim() + ext) }) {
        OutlinedTextField(n, { n = it }, Modifier.fillMaxWidth(), suffix = { Text(ext) })
        if (!nomValide(n)) Petit("Le nom ne peut pas être vide ni contenir / \\ : * ? \" < > |", Couleurs.brique)
    }
}

// ------------------------------------------------------------- tous les fichiers

@Composable
fun EcranTous(m: Modele) {
    LaunchedEffect(Unit) { m.charger(true) }
    var cherche by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf<String?>(null) }
    val l = m.fichiers
    val liste = remember(l, m.version, cherche, type) {
        val q = sansAccent(cherche.trim()).lowercase()
        l.orEmpty().filter { f ->
            (type == null || typeDe(f.chemin) == type) && (q.isEmpty() || q in sansAccent(f.chemin.path + " " + f.lieu).lowercase())
        }.sortedByDescending { it.retenue?.d ?: it.modif }
    }
    Page("Voir tous les fichiers", m::retour, actions = {
        if (!l.isNullOrEmpty()) TextButton({ enregistrer(m, liste) }) { Text("Enregistrer la liste") }
    }) {
        if (l == null) return@Page
        OutlinedTextField(cherche, { cherche = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
            placeholder = { Text("Nom, dossier ou ville") }, leadingIcon = { Icon(Icons.Filled.Search, null) }, shape = RoundedCornerShape(16.dp),
            trailingIcon = { if (cherche.isNotEmpty()) IconButton({ cherche = "" }) { Icon(Icons.Filled.Close, "Effacer") } })
        Spacer(Modifier.height(8.dp))
        Filtres(listOf<Pair<String?, String>>(null to "Tout") + TYPES.keys.map { it to it } + (AUTRES to AUTRES), type) { type = it }
        Note(fichiers(liste.size) + ", " + taille(liste.sumOf { it.taille }) + if (m.partiel) " (lecture arrêtée avant la fin)" else "")
        if (liste.isEmpty()) return@Page Vide("Aucun fichier trouvé.")
        LazyColumn(Modifier.weight(1f)) {
            items(liste, key = { it.chemin.path }) { f ->
                Ligne(f.chemin, null, {}, { m.aller(Ecran.Detail(f)) }) {
                    Nom(f.nom)
                    Petit(listOf(f.retenue?.texte() ?: f.modif.jour(), taille(f.taille), f.lieu).filter { it.isNotEmpty() }.joinToString(" · "))
                    f.anomalies.entries.filter { it.key.gravite >= 2 }.maxByOrNull { it.key.gravite }?.let { Petit(it.key.libelle, Couleurs.brique) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

// ------------------------------------------------------------- une photo

@Composable
fun EcranDetail(m: Modele, f: Fichier) {
    m.version       // relit l'écran après chaque changement
    val c = LocalContext.current
    var dater by remember { mutableStateOf(false) }
    var nommer by remember { mutableStateOf(false) }
    var jeter by remember { mutableStateOf(false) }
    val libre = !Lieux.dApplication(f.chemin)
    Page(f.nom, m::retour) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            if (f.media) Vignette(f.chemin, Modifier.fillMaxWidth().height(300.dp).clip(RoundedCornerShape(16.dp)), 1200, entiere = true)
            Carton {
                Info("Nom", f.nom)
                Info("Dossier", m.nomDossier(f.dossier))
                Info("Taille", taille(f.taille))
                if (f.media) Info("Prise de vue", f.prise?.complet() ?: "Aucune date dans le fichier")
                Info("Date du fichier", f.modif.complet())
                if (f.appareil.isNotEmpty()) Info("Appareil", f.appareil)
                if (f.gps != null) Info("Lieu", f.lieu.ifEmpty { "Loin de toute ville" })
                f.anomalies.values.forEach { Petit(it, Couleurs.brique) }
            }
            if (f.media && aCorriger(f)) GrosBouton(if (conflitNom(f)) "Corriger le nom avec la date du ${f.prise!!.jour()}" else "Mettre la date du ${dateAEcrire(f)!!.jour()}") { m.corriger(listOf(f), true) }
            val duNom = dateChoisieDuNom(f.nom)
            if (duNom != null && nomUtile(f) && duNom.d != f.retenue?.d) BoutonSimple("Prendre la date du nom : ${duNom.texte()}") { f.manuelle = duNom; m.reevaluer(listOf(f)); m.corriger(listOf(f), true) }
            if (f.media) BoutonSimple("Choisir une autre date") { dater = true }
            BoutonSimple("Ouvrir") { ouvrir(c, f.chemin) }
            f.gps?.let { g -> BoutonSimple("Voir l’endroit sur une carte") { ouvrirCarte(c, g.first, g.second) } }
            if (libre) {
                BoutonSimple("Changer le nom") { nommer = true }
            } else Petit("Ce fichier appartient à une application, WhatsApp par exemple. Elle ne le retrouverait plus s’il changeait de nom.")
            BoutonSimple("Mettre à la corbeille") { jeter = true }
        }
    }
    if (dater) DialogueDate("Vraie date", f.retenue?.d ?: f.prise ?: f.modif, false, false, { dater = false }, sources(listOf(f)) { m.reevaluer(it); m.corriger(it, true) }) { d, _ -> f.manuelle = d; m.reevaluer(listOf(f)); m.corriger(listOf(f), true) }
    if (nommer) DialogueNom(f.nom, { nommer = false }) { if (it != f.nom) { f.nouveau = it; m.renommerFichiers(listOf(f)) } }
    if (jeter) Dialogue("Mettre à la corbeille ?", "Oui, à la corbeille", { jeter = false }, action = { m.jeter(listOf(f.chemin)) { m.retour() } }) {
        Text("${f.nom} pourra être restauré tant que la corbeille n’est pas vidée.")
    }
}

@Composable
private fun Info(t: String, v: String) = Column(Modifier.padding(bottom = 8.dp)) {
    Petit(t)
    Text(v, fontWeight = FontWeight.Medium)
}

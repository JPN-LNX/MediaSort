package fr.mediasort.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.SdCard
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import fr.mediasort.moteur.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

// ------------------------------------------------------------- choisir un dossier

@Composable
fun EcranDossier(m: Modele, e: Ecran.ChoixDossier) {
    var ici by remember { mutableStateOf<File?>(null) }
    val vol = ici?.let { d -> m.volumes.find { d == it.first } }
    fun haut() { ici = if (vol != null) null else ici?.parentFile }
    androidx.activity.compose.BackHandler(ici != null) { haut() }
    fun prendre(d: File) { m.retour(); e.choisi(d) }
    Page(e.titre, { if (ici != null) haut() else m.retour() }, bas = ici?.let { d -> { GrosBouton("Choisir ce dossier") { prendre(d) } } }) {
        val d = ici
        if (d == null) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((i, v) in m.volumes.withIndex())
                    LigneDossier(if (i == 0) "Tout le téléphone" else v.second, if (i == 0) Icons.Outlined.PhoneAndroid else Icons.Outlined.SdCard) { prendre(v.first) }
                val dcim = File(m.volumes[0].first, "DCIM")
                if (dcim.isDirectory) LigneDossier("Appareil photo", Icons.Outlined.PhotoCamera) { prendre(dcim) }
                for ((i, v) in m.volumes.withIndex())
                    LigneDossier(if (i == 0) "Un dossier du téléphone…" else "Un dossier de « ${v.second} »…", Icons.Outlined.Folder) { ici = v.first }
            }
        } else {
            Text(if (vol != null) vol.second else m.nomDossier(d), Modifier.padding(16.dp, 8.dp), fontWeight = FontWeight.Bold)
            val sous by produceState<List<File>?>(null, d) {
                value = withContext(Dispatchers.IO) { d.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") && !Lieux.interdit(it) }.sortedBy { it.name.lowercase() } }
            }
            LazyColumn(Modifier.weight(1f)) {
                item { LigneDossier("Dossier précédent", Icons.Outlined.ArrowUpward, ::haut) }
                items(sous.orEmpty(), key = { it.path }) { s -> LigneDossier(s.name, Icons.Outlined.Folder) { ici = s } }
                if (sous?.isEmpty() == true) item { Note("Pas d’autre dossier ici.") }
            }
        }
    }
}

@Composable
private fun LigneDossier(t: String, i: ImageVector, action: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(onClick = action).heightIn(min = 60.dp).padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically
) {
    Icon(i, null, tint = Couleurs.bleu)
    Text(t, Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp), style = MaterialTheme.typography.bodyLarge)
}

// ------------------------------------------------------------- ranger

@Composable
fun EcranRanger(m: Modele) {
    LaunchedEffect(Unit) { m.charger(false) }
    var modele by rememberSaveable { mutableIntStateOf(0) }
    var dest by rememberSaveable { mutableStateOf("") }
    var vider by rememberSaveable { mutableStateOf(true) }
    var choix by remember { mutableStateOf(false) }
    var confirmer by remember { mutableStateOf(false) }
    val l = m.fichiers
    // sur tout le téléphone, les années vont dans « Pictures » plutôt qu'au milieu des dossiers du système
    val d = if (dest.isNotEmpty()) File(dest) else if (m.volumes.any { it.first == m.racine }) File(m.racine, "Pictures") else m.racine
    val plan by produceState<List<Etape>?>(null, l, m.version, modele, d) {
        value = null
        if (l != null) value = withContext(Dispatchers.IO) { planifierRangement(l, d, MODELES_RANGEMENT[modele].third, m.racine) }
    }
    val p = plan
    val lot = p.orEmpty().filter { it.etat == Etat.DEPLACER }
    Page("Ranger par date", m::retour, bas = if (p == null) null else ({
        Interrupteur("Retirer les dossiers devenus vides", vider) { vider = it }
        GrosBouton(if (lot.isEmpty()) "Rien à ranger" else "Ranger ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
    })) {
        if (l == null) return@Page
        Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
            Reglage("Rangement", MODELES_RANGEMENT[modele].second) { choix = true }
            Reglage("Ranger dans", m.nomDossier(d)) { m.aller(Ecran.ChoixDossier("Ranger dans", d) { dest = it.path }) }
        }
        if (p == null) return@Page Vide("Préparation…")
        val n = p.groupingBy { it.etat }.eachCount()
        Note(listOfNotNull(
            n[Etat.EN_PLACE]?.let { nombre(it, "déjà à sa place", "déjà à leur place") + "." },
            n[Etat.SANS_DATE]?.let { nombre(it, "sans date sûre, qui ne bougera pas", "sans date sûre, qui ne bougeront pas") + "." },
            n[Etat.DEJA]?.let { nombre(it, "dont une copie identique est déjà rangée, laissé en place", "dont une copie identique est déjà rangée, laissés en place") + "." },
        ).joinToString(" "))
        if (lot.isEmpty()) return@Page Vide(if (l.isEmpty()) "Aucune photo ni vidéo dans ce dossier." else "Rien à déplacer.")
        val groupes = remember(p) { lot.groupBy { it.cible.parentFile!! }.toSortedMap() }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(groupes.entries.toList(), key = { it.key.path }) { (dossier, x) ->
                Carton {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Folder, null, tint = Couleurs.bleu)
                        Text(dossier.relativeToOrSelf(d).path.replace("/", " / "), Modifier.padding(start = 10.dp).weight(1f), fontWeight = FontWeight.Bold)
                        Petit("${x.size}")
                    }
                    Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(6.dp)) { x.take(4).forEach { Vignette(it.fichier.chemin, Modifier.size(60.dp)) } }
                }
            }
        }
    }
    if (choix) Choix("Rangement", MODELES_RANGEMENT.indices.toList(), modele, { choix = false }, { MODELES_RANGEMENT[it].second to MODELES_RANGEMENT[it].first }) { modele = it }
    if (confirmer) Dialogue("Ranger ${fichiers(lot.size)} ?", "Oui, ranger", { confirmer = false }, action = { m.rangerFichiers(lot, vider) }) {
        Text("Ils iront dans « ${m.nomDossier(d)} ». Aucun fichier ne sera remplacé. Vous pourrez annuler.")
        if (lot.any { "/DCIM/" in it.fichier.chemin.path } && !d.path.contains("/DCIM"))
            Text("Si vous utilisez Google Photos, vérifiez ensuite dans ses réglages que ce dossier est bien sauvegardé.")
    }
}

// ------------------------------------------------------------- doublons

@Composable
fun EcranDoublons(m: Modele) {
    var genre by rememberSaveable { mutableStateOf<String?>(null) }
    var images by rememberSaveable { mutableStateOf(false) }
    var confirmer by remember { mutableStateOf(false) }
    var alerte by remember { mutableStateOf(false) }
    val g = m.doublons
    if (g == null) return Page("Trouver les doublons", m::retour, bas = { GrosBouton("Chercher") { m.chercherDoublons(genre, images) } }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp), Arrangement.spacedBy(16.dp)) {
            Text("MediaSort cherche les fichiers présents plusieurs fois dans « ${m.nomDossier(m.racine)} ». Vous choisirez ensuite quoi jeter.", Modifier.padding(horizontal = 16.dp))
            Filtres(listOf<Pair<String?, String>>(null to "Tout") + TYPES.keys.map { it to it }, genre) { genre = it }
            if (genre == null || genre == "Photos") Carton(Modifier.padding(horizontal = 16.dp)) {
                Interrupteur("Chercher aussi les photos qui se ressemblent", images) { images = it }
                Petit("Photos réduites, recompressées ou prises en rafale. C’est plus long, et à vérifier à l’œil.")
            }
        }
    }
    val poids = remember(g, m.aJeter) { g.sumOf { x -> x.taille.takeIf { x.identiques }?.let { t -> t * x.chemins.count { it in m.aJeter } } ?: x.chemins.filter { it in m.aJeter }.sumOf { it.length() } } }
    Page("Doublons", m::retour, bas = if (g.isEmpty()) null else ({
        GrosBouton(if (m.aJeter.isEmpty()) "Cochez ce qu’il faut jeter" else "Jeter ${fichiers(m.aJeter.size)} (${taille(poids)})", m.aJeter.isNotEmpty()) { confirmer = true }
    })) {
        if (g.isEmpty()) return@Page Vide("Aucun doublon trouvé.", "Chercher autre chose") { m.doublons = null }
        Row(Modifier.padding(horizontal = 8.dp)) {
            TextButton({ m.aJeter += g.flatMap { x -> x.jetables.takeIf { x.chemins.none { it in m.aJeter } }.orEmpty() } }) { Text("Cocher les copies identiques") }
            TextButton({ m.aJeter = emptySet() }) { Text("Tout décocher") }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            items(g, key = { it.chemins[0].path + it.identiques }) { x ->
                Column(Modifier.background(Color.White, RoundedCornerShape(16.dp)).padding(vertical = 8.dp)) {
                    Text(if (x.identiques) "${x.chemins.size} fichiers identiques" else "${x.chemins.size} photos qui se ressemblent", Modifier.padding(horizontal = 16.dp), fontWeight = FontWeight.Bold)
                    Petit2(if (x.identiques) "${taille(x.gain)} à libérer" else "À vérifier avant de jeter")
                    if (!x.identiques) BoutonSimple("Comparer côte à côte", Modifier.padding(16.dp, 8.dp)) { m.aller(Ecran.Comparer(x)) }
                    val proposee = if (x.identiques) null else x.proposee
                    if (x.identiques && typeDe(x.chemins[0]) == AUTRES) Petit2("Une application peut avoir besoin de chaque copie. En cas de doute, ne jetez rien.")
                    for (f in x.chemins) {
                        val jete = f in m.aJeter
                        Ligne(f, jete, {
                            if (jete) m.aJeter -= f
                            else if (x.chemins.count { it !in m.aJeter } > 1) m.aJeter += f
                            else alerte = true
                        }, { m.ouvrirDetail(f) }) {
                            Nom(f.name)
                            Petit(m.nomDossier(f.parentFile!!) + if (x.identiques) "" else " · ${taille(f.length())}")
                            if (f == proposee) Badge()
                            if (x.infos[f]?.abime == true) Petit("Fichier abîmé", Couleurs.brique, true)
                            if (jete) Petit("À jeter", Couleurs.brique, true)
                            else if (Lieux.dApplication(f)) Petit("Utilisé par une application")
                            else Petit("Gardé", Couleurs.bleu, true)
                        }
                    }
                }
            }
        }
    }
    if (alerte) Dialogue("Une version doit rester", "D’accord", { alerte = false }, non = "", action = {}) { Text("Décochez d’abord celle que vous voulez garder.") }
    if (confirmer) Dialogue("Jeter ${fichiers(m.aJeter.size)} ?", "Oui, à la corbeille", { confirmer = false }, action = m::jeterLesDoublons) {
        Text("Une version de chaque fichier est gardée. MediaSort vérifie une dernière fois qu’elle est intacte avant de jeter l’autre.")
        if (m.aJeter.any(Lieux::dApplication)) Text("Certains fichiers cochés sont utilisés par une application : ils n’y seront plus visibles.", color = Couleurs.brique)
        Text("Vous pourrez annuler, ou les restaurer depuis la corbeille.")
    }
}

@Composable
fun Petit2(t: String) = Box(Modifier.padding(horizontal = 16.dp)) { Petit(t) }

// ------------------------------------------------------------- fichiers abîmés

@Composable
fun EcranAbimes(m: Modele) {
    var coches by remember { mutableStateOf<Set<File>>(emptySet()) }
    var confirmer by remember { mutableStateOf(false) }
    val r = m.controles
    if (r == null) return Page("Fichiers abîmés", m::retour, bas = {
        GrosBouton("Contrôler", action = m::controler)
    }) {
        Text("MediaSort ouvre chaque photo, vidéo, musique, document et archive de « ${m.nomDossier(m.racine)} » pour vérifier qu’il se lit. Rien n’est modifié.", Modifier.padding(16.dp))
        Note("Pour les vidéos, seuls le début et la structure sont contrôlés. Un défaut au milieu d’une photo HEIC ou RAW peut aussi échapper au contrôle.")
    }
    val mauvais = remember(r) { r.filter { it.sante == Sante.ABIME || it.sante == Sante.DOUTE } }
    val n = r.groupingBy { it.sante }.eachCount()
    val lot = coches.filter { x -> mauvais.any { it.fichier == x } }
    Page("Fichiers abîmés", m::retour, bas = if (mauvais.isEmpty()) null else ({
        GrosBouton(if (lot.isEmpty()) "Cochez ce qu’il faut jeter" else "Jeter ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
    })) {
        val inconnus = n[Sante.INCONNU] ?: 0
        Note((if (m.controlePartiel) "Contrôle arrêté avant la fin. " else "") + nombre(n[Sante.OK] ?: 0, "fichier en bon état", "fichiers en bon état") + "." +
            if (inconnus > 0) " " + nombre(inconnus, "autre dont le format ne peut pas être contrôlé", "autres dont le format ne peut pas être contrôlé") + "." else "")
        if (mauvais.isEmpty()) return@Page Vide("Aucun fichier abîmé.")
        Note("Avant de jeter un fichier abîmé, cherchez-en une bonne copie dans vos sauvegardes.")
        LazyColumn(Modifier.weight(1f)) {
            items(mauvais, key = { it.fichier.path }) { x ->
                Ligne(x.fichier, x.fichier in coches, { coches = if (x.fichier in coches) coches - x.fichier else coches + x.fichier }, { m.ouvrirDetail(x.fichier) }) {
                    Nom(x.fichier.name)
                    Petit((if (x.sante == Sante.DOUTE) "À vérifier. " else "") + x.raison, Couleurs.brique)
                    Petit(m.nomDossier(x.fichier.parentFile!!))
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    if (confirmer) Dialogue("Jeter ${fichiers(lot.size)} ?", "Oui, à la corbeille", { confirmer = false }, action = { m.jeter(lot) { coches = emptySet() } }) { Text("Vous pourrez les restaurer tant que la corbeille n’est pas vidée.") }
}

// ------------------------------------------------------------- vérifier une sauvegarde

@Composable
fun EcranSauvegarde(m: Modele) {
    var a by rememberSaveable { mutableStateOf(m.racine.path) }
    var b by rememberSaveable { mutableStateOf("") }
    val r = m.bilan
    if (r == null) return Page("Vérifier une sauvegarde", m::retour, bas = {
        GrosBouton("Vérifier", b.isNotEmpty()) {
            m.lancer("Vérification", { p, s -> comparerSauvegarde(File(a), File(b), p, s) }) { m.bilanRacine = File(a); m.bilan = it }
        }
    }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
            Text("MediaSort vérifie que chaque fichier est bien dans la sauvegarde, avec le même contenu, même s’il a changé de nom ou de dossier. Rien n’est modifié.")
            Reglage("Vos fichiers", m.nomDossier(File(a))) { m.aller(Ecran.ChoixDossier("Vos fichiers", null) { a = it.path }) }
            Reglage("La sauvegarde", if (b.isEmpty()) "À choisir" else m.nomDossier(File(b))) { m.aller(Ecran.ChoixDossier("La sauvegarde", null) { b = it.path }) }
            Petit("La sauvegarde peut être sur une carte mémoire ou une clé USB branchée au téléphone. Un gros dossier peut prendre plus d’une heure. Les fichiers cachés et les données privées des applications ne sont pas comparés.")
        }
    }
    val base = m.bilanRacine!!
    val groupes = listOf(
        Triple("Absents de la sauvegarde", r.absents.map { it to "" }, true),
        Triple("Différents dans la sauvegarde", r.differents.map { it to "Ancienne version, ou copie abîmée" }, true),
        Triple("Illisibles, non vérifiés", r.illisibles.map { it to "" }, true),
        Triple("Bien sauvegardés, mais sous un autre nom ou ailleurs", r.ailleurs.map { it.first to it.second.path }, false),
    ).filter { it.second.isNotEmpty() }
    Page("Vérifier une sauvegarde", m::retour, bas = {
        if (groupes.isNotEmpty()) BoutonSimple("Enregistrer la liste") {
            m.exporter("MediaSort-sauvegarde", listOf(listOf("État", "Fichier", "Remarque")) + groupes.flatMap { g -> g.second.map { listOf(g.first, it.first.path, it.second) } })
        }
        BoutonSimple("Vérifier un autre dossier") { m.bilan = null }
    }) {
        Carton(Modifier.padding(16.dp)) {
            Text(when {
                r.interrompu -> "Vérification arrêtée avant la fin"
                r.total == 0 -> "Il n’y a aucun fichier à vérifier"
                r.complete -> "La sauvegarde est complète"
                else -> "La sauvegarde n’est pas complète"
            }, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, color = if (r.complete) Couleurs.bleu else Couleurs.brique)
            Text("${nombre(r.ok, "fichier")} sur ${r.total} ${if (r.ok < 2) "s’y trouve" else "s’y trouvent"}, avec un contenu identique.")
        }
        LazyColumn(Modifier.weight(1f)) {
            for ((t, l, grave) in groupes) {
                item(t) { Text("$t : ${l.size}", Modifier.padding(16.dp, 12.dp, 16.dp, 4.dp), fontWeight = FontWeight.Bold, color = if (grave) Couleurs.brique else Couleurs.bleu) }
                items(l, key = { t + it.first.path }) { (f, x) ->
                    Column(Modifier.fillMaxWidth().padding(16.dp, 6.dp)) { Nom(if (f.path.startsWith(base.path + "/")) f.relativeTo(base).path else f.path); if (x.isNotEmpty()) Petit(x) }
                }
            }
        }
    }
}

// ------------------------------------------------------------- corbeille

@Composable
fun EcranCorbeille(m: Modele) {
    var tour by remember { mutableIntStateOf(0) }
    var coches by remember { mutableStateOf<Set<File>>(emptySet()) }
    var vider by remember { mutableStateOf(false) }
    val l by produceState<List<Corbeille.Element>?>(null, tour) { value = withContext(Dispatchers.IO) { Corbeille.contenu() } }
    val x = l ?: return
    val choix = x.filter { it.fichier in coches }
    fun fin() { tour++; coches = emptySet() }
    Page("Corbeille", m::retour, bas = if (x.isEmpty()) null else ({
        BoutonSimple(if (choix.isEmpty()) "Tout restaurer" else "Restaurer ${fichiers(choix.size)}") { m.restaurer(choix.ifEmpty { x }, ::fin) }
        GrosBouton(if (choix.isEmpty()) "Vider la corbeille" else "Supprimer ${fichiers(choix.size)}") { vider = true }
    })) {
        if (x.isEmpty()) return@Page Vide("La corbeille est vide.")
        Note("${fichiers(x.size)}, ${taille(x.sumOf { it.fichier.length() })}")
        LazyColumn(Modifier.weight(1f)) {
            items(x, key = { it.fichier.path }) { e ->
                val change = { coches = if (e.fichier in coches) coches - e.fichier else coches + e.fichier }
                Ligne(e.fichier, e.fichier in coches, change, change) {
                    Nom(e.origine.name)
                    Petit("${m.nomDossier(e.origine.parentFile!!)} · ${taille(e.fichier.length())}")
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    if (vider) {
        val lot = choix.ifEmpty { x }
        var compris by remember { mutableStateOf(false) }
        Dialogue("Supprimer pour toujours ${fichiers(lot.size)} ?", "Supprimer pour toujours", { vider = false }, compris, action = { m.viderCorbeille(lot, ::fin) }) {
            Text("${taille(lot.sumOf { it.fichier.length() })} seront libérés. Personne ne pourra récupérer ces fichiers.")
            Coche("Je comprends que ces fichiers seront perdus", compris) { compris = it }
        }
    }
}

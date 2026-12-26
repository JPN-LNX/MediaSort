package fr.mediasort.ui

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.mediasort.moteur.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun Couverture(x: Pochette?, modifier: Modifier) {
    val image by produceState<Bitmap?>(null, x) { value = x?.let { withContext(Dispatchers.IO) { imageDe(it.donnees, 400) } } }
    Box(modifier.clip(RoundedCornerShape(12.dp)).background(Couleurs.voile), contentAlignment = Alignment.Center) {
        val i = image
        if (i != null) Image(i.asImageBitmap(), "Pochette", Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        else Icon(Icons.Outlined.Album, "Aucune pochette", Modifier.size(48.dp), tint = Couleurs.violet)
    }
}

@Composable
private fun Partie(t: String) = Text(t, Modifier.semantics { heading() }.padding(top = 6.dp), color = Couleurs.violet, fontWeight = FontWeight.Bold, fontSize = 19.sp)

// ------------------------------------------------------------- modifier

private val UTILES = listOf(Tag.TITRE, Tag.ARTISTE, Tag.ALBUM, Tag.ARTISTE_ALBUM, Tag.ANNEE, Tag.GENRE)
private val AUTRES = listOf(Tag.COMPOSITEUR, Tag.EDITEUR, Tag.TEMPO, Tag.COMMENTAIRE, Tag.PAROLES)

/** Un seul morceau : un champ vidé est effacé. Plusieurs : seuls les champs touchés changent. */
@Composable
fun EcranEditer(m: Modele, l: List<Morceau>) {
    val c = LocalContext.current
    val portee = rememberCoroutineScope()
    val seul = l.size == 1
    val champs = if (seul) UTILES + AUTRES else (UTILES + AUTRES) - Tag.TITRE - Tag.PAROLES
    fun commun(f: (Morceau) -> String) = l.map(f).distinct().singleOrNull()
    fun n(x: Int?) = x?.toString().orEmpty()
    val depart = remember { champs.associateWith { k -> commun { it.t(k) } } }
    val saisie = remember { mutableStateMapOf<Tag, String>().apply { depart.forEach { (k, v) -> put(k, v ?: "") } } }
    // « 3/12 » se saisit en deux cases
    val nombres = remember { listOf(commun { n(numeroDe(it.t(Tag.PISTE))) }, commun { n(totalDe(it.t(Tag.PISTE))) }, commun { n(numeroDe(it.t(Tag.DISQUE))) }, commun { n(totalDe(it.t(Tag.DISQUE))) }) }
    val cases = remember { nombres.map { it ?: "" }.toMutableStateList() }
    val compilation = remember { commun { it.t(Tag.COMPILATION) } }
    var compil by remember { mutableStateOf(compilation == "1") }
    var compilTouchee by remember { mutableStateOf(false) }
    var image by remember { mutableStateOf<ChoixPochette?>(null) }
    var refusee by remember { mutableStateOf(false) }
    var quitter by remember { mutableStateOf(false) }
    var genres by remember { mutableStateOf(false) }
    val illustres = l.count { it.illustre }
    val actuelle by produceState<Pochette?>(null, l) { value = l.find { it.illustre }?.let { withContext(Dispatchers.IO) { pochetteDe(it.chemin) } } }
    val choisir = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u ->
        if (u != null) portee.launch { val x = withContext(Dispatchers.IO) { preparerPochette(c, u) }; refusee = x == null; if (x != null) image = ChoixPochette(x) }
    }

    val changes = champs.filter { saisie[it]!!.trim() != depart[it].orEmpty() }
    val touches = cases.indices.filter { cases[it] != nombres[it].orEmpty() }
    val change = changes.isNotEmpty() || touches.isNotEmpty() || image != null || compilTouchee && compil != (compilation == "1")
    // un total sans numéro n'a pas de place dans les fichiers
    val totalSeul = seul && (cases[0].isEmpty() && cases[1].isNotEmpty() || cases[2].isEmpty() && cases[3].isNotEmpty())
    fun enregistrer() {
        for (x in l) {
            val t = changes.associateWith { saisie[it]!!.trim() }.toMutableMap()
            for ((k, i) in listOf(Tag.PISTE to 0, Tag.DISQUE to 2)) if (i in touches || i + 1 in touches) {
                val num = if (i in touches) cases[i].toIntOrNull() else numeroDe(x.t(k))
                val total = if (i + 1 in touches) cases[i + 1].toIntOrNull() else totalDe(x.t(k))
                t[k] = surTotal(num, total)
            }
            if (compilTouchee) t[Tag.COMPILATION] = if (compil) "1" else ""
            x.proposes = t
            x.pochette = image
        }
        m.retour()
        m.ecrireTags(l)
    }
    fun partir() { if (change) quitter = true else m.retour() }
    BackHandler(onBack = ::partir)
    Page(if (seul) "Tags du morceau" else "Tags de ${fichiers(l.size)}", ::partir, bas = { GrosBouton("Enregistrer", change && !totalSeul, action = ::enregistrer) }) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(10.dp)) {
            Petit(if (seul) l[0].nom else "Seuls les champs que vous changez seront inscrits, dans tous ces fichiers.")
            Partie("Pochette")
            Row(verticalAlignment = Alignment.CenterVertically) {
                val choix = image
                Couverture(if (choix != null) choix.neuve else actuelle, Modifier.size(132.dp))
                Column(Modifier.padding(start = 12.dp), Arrangement.spacedBy(8.dp)) {
                    BoutonSimple("Choisir une image") { choisir.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
                    if (choix != null) BoutonSimple("Garder l’ancienne") { image = null }
                    else if (illustres > 0) BoutonSimple("Supprimer") { image = ChoixPochette(null) }
                }
            }
            val choix = image
            if (refusee) Petit("Cette image ne peut pas être lue.", Couleurs.brique)
            else if (choix != null) Petit(if (choix.neuve == null) "La pochette sera supprimée à l’enregistrement." else "Cette image sera inscrite à l’enregistrement.", Couleurs.brique)
            else if (!seul) Petit(if (illustres == 0) "Aucun de ces fichiers n’a d’image." else "$illustres sur ${l.size} ont une image. Celle-ci vient du premier.")

            @Composable
            fun champ(k: Tag) = OutlinedTextField(saisie[k]!!, { saisie[k] = if (k == Tag.TEMPO) it.filter(Char::isDigit).take(3) else it }, Modifier.fillMaxWidth(),
                singleLine = k != Tag.PAROLES && k != Tag.COMMENTAIRE, minLines = if (k == Tag.PAROLES) 4 else 1, maxLines = if (k == Tag.PAROLES) 14 else 4,
                label = { Text(k.titre) }, placeholder = { if (depart[k] == null) Text("Plusieurs valeurs") },
                keyboardOptions = if (k == Tag.ANNEE || k == Tag.TEMPO) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default)

            @Composable
            fun RowScope.nombre(i: Int, titre: String) = OutlinedTextField(cases[i], { x -> cases[i] = x.filter(Char::isDigit).take(3).trimStart('0') }, Modifier.weight(1f),
                singleLine = true, label = { Text(titre, maxLines = 1) }, placeholder = { if (nombres[i] == null) Text("Plusieurs") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))

            Partie("Informations")
            for (k in UTILES) if (k in champs) champ(k)
            BoutonSimple("Choisir le genre dans une liste") { genres = true }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { if (seul) nombre(0, "Piste"); nombre(1, if (seul) "sur" else "Nombre de pistes") }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { nombre(2, "Disque"); nombre(3, "sur") }
            if (totalSeul) Petit("Indiquez aussi le numéro, à gauche du total.", Couleurs.brique)
            Partie("Autres tags")
            for (k in AUTRES) if (k in champs) champ(k)
            Interrupteur("Album à plusieurs artistes (compilation)", compil) { compil = it; compilTouchee = true }
        }
    }
    if (genres) {
        val utilises = remember { genresUtilises(m.musique.orEmpty()) }
        Choix("Genre", (utilises + GENRES_PROPOSES).distinctBy { it.lowercase() }, saisie[Tag.GENRE], { genres = false }, { it.orEmpty() to "" }) { saisie[Tag.GENRE] = it.orEmpty() }
    }
    if (quitter) Dialogue("Quitter sans enregistrer ?", "Oui, quitter", { quitter = false }, action = m::retour) { Text("Vos changements seront perdus.") }
}

// ------------------------------------------------------------- nettoyer

private val CASSES = mapOf(Casse.INCHANGEE to ("Ne pas changer" to ""), Casse.MOTS to ("À chaque mot" to "Back In Black"), Casse.DEBUT to ("Au début seulement" to "Back in black. Les noms d’artistes ne changent pas."))

/** Une proposition figée au moment où elle est affichée. */
private class Avant(val m: Morceau, val tags: Tags, val anciens: Tags) {
    val illustre = m.illustre
}

@Composable
fun NettoyerTags(m: Modele, l: List<Morceau>) {
    var espaces by rememberSaveable { mutableStateOf(true) }
    var mentions by rememberSaveable { mutableStateOf(true) }
    var invites by rememberSaveable { mutableStateOf(true) }
    var numeroter by rememberSaveable { mutableStateOf(false) }
    var casse by rememberSaveable { mutableStateOf(Casse.INCHANGEE) }
    var chercher by rememberSaveable { mutableStateOf("") }
    var remplacer by rememberSaveable { mutableStateOf("") }
    var exclus by remember { mutableStateOf<Set<Morceau>>(emptySet()) }
    var choix by remember { mutableStateOf(false) }
    var confirmer by remember { mutableStateOf(false) }
    val n = Nettoyage(espaces, mentions, invites, casse, chercher, remplacer, numeroter)
    val liste by produceState<List<Avant>?>(null, l, m.version, n) {
        delay(250)
        value = withContext(Dispatchers.Default) { proposerNettoyage(l, n); l.filter { it.proposes.isNotEmpty() }.map { Avant(it, it.proposes, it.tags) } }
    }
    val x = liste.orEmpty()
    val lot = x.filter { it.m !in exclus }
    Page("Nettoyer les tags", m::retour, bas = {
        GrosBouton(if (lot.isEmpty()) "Rien à nettoyer" else "Nettoyer ${fichiers(lot.size)}", lot.isNotEmpty()) { confirmer = true }
    }) {
        LazyColumn(Modifier.weight(1f)) {
            item {
                Column(Modifier.padding(16.dp, 0.dp, 16.dp, 8.dp), Arrangement.spacedBy(2.dp)) {
                    Interrupteur("Enlever les espaces en trop et les « _ »", espaces) { espaces = it }
                    Interrupteur("Enlever « (Official Video) » et les mentions du même genre", mentions) { mentions = it }
                    Interrupteur("Mettre les invités dans le titre : « Titre (feat. X) »", invites) { invites = it }
                    Interrupteur("Numéroter les pistes de chaque dossier, dans l’ordre des noms", numeroter) { numeroter = it }
                    Reglage("Majuscules", CASSES.getValue(casse).first) { choix = true }
                    Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(chercher, { chercher = it }, Modifier.weight(1f), singleLine = true, label = { Text("Chercher") })
                        OutlinedTextField(remplacer, { remplacer = it }, Modifier.weight(1f), singleLine = true, label = { Text("Remplacer par") })
                    }
                }
            }
            if (liste != null && x.isEmpty()) item { Note("Rien à changer avec ces réglages.") }
            if (x.isNotEmpty()) item { ToutCocher(lot.size, x.size) { exclus = if (it) emptySet() else x.mapTo(HashSet()) { a -> a.m } } }
            items(x, key = { it.m.chemin.path }) { a ->
                val change = { exclus = if (a.m in exclus) exclus - a.m else exclus + a.m }
                Ligne(a.m.chemin, a.m !in exclus, change, change, variante = a.m.lecture) { Changements(a.m.nom, a.tags, a.anciens) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    if (choix) Choix("Majuscules", Casse.entries, casse, { choix = false }, { CASSES.getValue(it) }) { casse = it }
    if (confirmer) Dialogue("Nettoyer ${fichiers(lot.size)} ?", "Oui, nettoyer", { confirmer = false }, action = { ecrire(m, lot) }) {
        Text("Les changements affichés seront inscrits dans les fichiers. Vous pourrez annuler.")
    }
}

private fun ecrire(m: Modele, l: List<Avant>) {
    oublier(l.map { it.m })
    l.forEach { it.m.proposes = it.tags }
    m.ecrireTags(l.map { it.m })
}

@Composable
private fun Changements(nom: String, tags: Tags, anciens: Tags) {
    Petit(nom)
    for ((k, v) in tags) {
        val a = anciens[k].orEmpty()
        Petit("${k.titre} : $v", Couleurs.bleu, true)
        if (a.isNotEmpty()) Petit("avant : $a")
    }
}

// ------------------------------------------------------------- contrôler

@Composable
fun ControlerTags(m: Modele, l: List<Morceau>) {
    var coches by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmer by remember { mutableStateOf(false) }
    val soucis by produceState<List<Souci>?>(null, l, m.version) { value = withContext(Dispatchers.Default) { controler(l) } }
    val x = soucis
    fun cleDe(s: Souci) = "${s.defaut} ${s.titre} ${s.morceaux.firstOrNull()?.chemin}"
    val lot = x.orEmpty().filter { it.corrigeable && cleDe(it) in coches }
    val possibles = x.orEmpty().filter { it.corrigeable }
    Page("Contrôler les tags", m::retour, bas = if (possibles.isEmpty()) null else ({
        GrosBouton(if (lot.isEmpty()) "Cochez ce qu’il faut corriger" else "Corriger ${nombre(lot.size, "point")}", lot.isNotEmpty()) { confirmer = true }
    })) {
        if (x == null) return@Page Vide("Contrôle…")
        if (x.isEmpty()) return@Page Vide("Tout est en ordre : ${nombre(l.count { it.ecrivable }, "morceau contrôlé", "morceaux contrôlés")}.")
        if (possibles.isNotEmpty()) ToutCocher(lot.size, possibles.size) { coches = if (it) possibles.mapTo(HashSet(), ::cleDe) else emptySet() }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((d, g) in x.groupBy { it.defaut }) {
                item(key = d.name) { Partie("${d.titre} (${g.size})") }
                items(g, key = ::cleDe) { s ->
                    val c = cleDe(s)
                    val change = { coches = if (c in coches) coches - c else coches + c }
                    Carton(onClick = if (s.corrigeable) change else null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (s.corrigeable) Checkbox(c in coches, { change() })
                            Column(Modifier.weight(1f)) {
                                Text(s.titre, fontWeight = FontWeight.Bold)
                                if (s.detail.isNotEmpty()) Petit(s.detail)
                                if (s.corrigeable && (d == Defaut.ARTISTE || d == Defaut.ALBUM)) Petit("Proposé : « ${s.titre} » partout.", Couleurs.bleu, true)
                            }
                        }
                        s.manquant?.let { k ->
                            GrosBouton("Compléter un par un", modifier = Modifier.padding(top = 8.dp)) { m.aller(Ecran.Completer(k, s.morceaux.sortedBy { it.chemin.path })) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton({ m.morceauxCoches = s.morceaux.toSet(); m.aller(Ecran.EditerTags(s.morceaux)) }) { Text(if (s.morceaux.size == 1) "Modifier ce morceau" else if (s.manquant != null) "Donner la même valeur aux ${s.morceaux.size}" else "Modifier ces ${s.morceaux.size} morceaux") }
                            if (d == Defaut.POCHETTE && s.source == null) TextButton({ m.aller(Ecran.Album(s.morceaux)) }) { Text("Chercher sur Internet") }
                        }
                    }
                }
            }
        }
    }
    if (confirmer) {
        val touches = lot.flatMap { it.morceaux }.distinct().size
        Dialogue("Corriger ${fichiers(touches)} ?", "Oui, corriger", { confirmer = false }, action = {
            m.corrigerTags(lot)
            coches = emptySet()
        }) {
            lot.take(6).forEach { Petit("${it.defaut.titre} : ${it.titre}") }
            if (lot.size > 6) Petit("… et ${lot.size - 6} de plus")
            Text("Vous pourrez annuler.")
        }
    }
}

// ------------------------------------------------------------- chercher sur Internet

private class Lot(val titre: String, val detail: String, val l: List<Morceau>)

@Composable
fun ChoisirAlbum(m: Modele, l: List<Morceau>) {
    val lots = remember(l, m.version) {
        val bons = l.filter { it.ecrivable }
        val (avec, sans) = bons.partition { it.t(Tag.ALBUM).isNotEmpty() }
        val albums = avec.groupBy { it.fichier.dossier to cle(it.t(Tag.ALBUM)) }.values.map { g ->
            val artistes = g.map { it.t(Tag.ARTISTE_ALBUM).ifEmpty { it.t(Tag.ARTISTE) } }.filter { it.isNotEmpty() }.distinct()
            Lot(g[0].t(Tag.ALBUM), (if (artistes.size > 2) DIVERS else artistes.joinToString(", ").ifEmpty { "Artiste inconnu" }) + " · " + nombre(g.size, "morceau", "morceaux") +
                if (g.none { it.illustre }) " · sans pochette" else "", g)
        }.sortedBy { it.titre.lowercase() }
        albums to sans.map { x -> Lot(x.nom, x.fichier.dossier.name, listOf(x)) }.sortedBy { it.titre.lowercase() }
    }
    Page("Chercher sur Internet", m::retour) {
        Note("Choisissez un album ou un morceau. MediaSort cherche dans la base libre MusicBrainz. Seuls l’artiste et l’album, ou le titre, sont envoyés, jamais vos fichiers.")
        LazyColumn(Modifier.weight(1f)) {
            for ((titre, x) in listOf("Albums" to lots.first, "Morceaux sans album" to lots.second)) if (x.isNotEmpty()) {
                item(key = titre) { Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { Partie("$titre (${x.size})") } }
                items(x, key = { it.l[0].chemin.path }) { a ->
                    val image = a.l.find { it.illustre } ?: a.l[0]
                    Ligne(image.chemin, null, {}, { m.aller(Ecran.Album(a.l)) }, variante = image.lecture) { Nom(a.titre); Petit(a.detail) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

/** MusicBrainz a deux codes à lui : l'Europe et le monde entier. */
private fun pays(code: String) = when (code) {
    "XE" -> "Europe"
    "XW" -> "Monde entier"
    else -> if (code.length == 2) java.util.Locale.Builder().setRegion(code).build().getDisplayCountry(java.util.Locale.FRENCH) else code
}

@Composable
fun EcranAlbum(m: Modele, e: Ecran.Album) {
    var demander by remember { mutableStateOf(false) }
    val edition = e.edition
    // on revient d'abord à la liste des réponses
    BackHandler(edition != null) { e.edition = null }
    if (edition != null) return Apercu(m, e, edition)
    Page(if (e.seul) "Chercher un morceau" else "Chercher un album", m::retour) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item { Petit(if (e.l.size == 1) e.l[0].nom else "${fichiers(e.l.size)} dans « ${e.l[0].fichier.dossier.name} »") }
            item { OutlinedTextField(e.artiste, { e.artiste = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Artiste") }) }
            item { OutlinedTextField(e.texte, { e.texte = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(if (e.seul) "Titre" else "Album") }) }
            item { GrosBouton("Chercher", e.texte.isNotBlank()) { if (m.internetPermis) m.chercherAlbum(e) else demander = true } }
            val x = e.editions
            if (x != null) item { Petit(if (x.isEmpty()) "Rien trouvé. Vérifiez l’orthographe, ou cherchez sans l’artiste." else "Touchez l’édition qui ressemble le plus à la vôtre. Rien ne sera encore inscrit.") }
            items(x.orEmpty(), key = { it.id }) { a ->
                Carton(onClick = { m.chargerAlbum(e, a.id) }) {
                    Text(a.titre, fontWeight = FontWeight.Bold)
                    Petit(a.artiste)
                    Petit(listOf(a.annee, pays(a.pays), if (a.nbPistes > 0) nombre(a.nbPistes, "piste") else "", a.support).filter { it.isNotEmpty() }.joinToString(" · "))
                }
            }
        }
    }
    if (demander) Dialogue("Chercher sur Internet ?", "Oui, chercher", { demander = false }, action = { m.permettreInternet(); m.chercherAlbum(e) }) {
        Text("L’artiste et ${if (e.seul) "le titre" else "l’album"} seront envoyés au site MusicBrainz, une base de données libre et gratuite. MediaSort s’y présente avec l’adresse de sa page GitHub. Vos fichiers restent sur le téléphone.")
        Text("Cette question ne sera plus posée.")
    }
}

@Composable
private fun Apercu(m: Modele, e: Ecran.Album, x: Edition) {
    var choisir by remember { mutableStateOf<Morceau?>(null) }
    val liste = remember(e.pistes, e.remplacer, e.avecImage, e.image) {
        oublier(e.l)
        proposerEdition(e.pistes, x, e.image.takeIf { e.avecImage }, e.remplacer)
        e.l.map { Avant(it, it.proposes, it.tags) to it.pochette }
    }
    val lot = liste.filter { (a, i) -> a.tags.isNotEmpty() || i != null }
    Page("Tags trouvés", { e.edition = null }, bas = {
        GrosBouton(if (lot.isEmpty()) "Rien à ajouter" else "Inscrire dans ${fichiers(lot.size)}", lot.isNotEmpty()) {
            for ((a, i) in liste) { a.m.proposes = a.tags; a.m.pochette = i }
            m.retour()
            m.ecrireTags(lot.map { it.first.m })
        }
    }) {
        LazyColumn(Modifier.weight(1f)) {
            item {
                Column(Modifier.padding(16.dp, 8.dp), Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Couverture(e.image, Modifier.size(112.dp))
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(x.titre, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            Text(x.artiste)
                            Petit(listOf(x.annee, x.genre, x.editeur).filter { it.isNotEmpty() }.joinToString(" · "))
                            if (e.image == null) Petit("Aucune pochette trouvée.")
                        }
                    }
                    Interrupteur("Remplacer aussi ce qui est déjà rempli", e.remplacer) { e.remplacer = it }
                    if (e.image != null) Interrupteur("Ajouter la pochette", e.avecImage) { e.avecImage = it }
                    Petit("Touchez un morceau pour choisir une autre piste de l’album.")
                }
            }
            items(liste, key = { it.first.m.chemin.path }) { (a, i) ->
                val p = e.pistes[a.m]
                Ligne(a.m.chemin, null, {}, { choisir = a.m }, variante = a.m.lecture) {
                    if (p == null) { Petit(a.m.nom); Petit("Piste non reconnue : ne changera pas.", Couleurs.brique) }
                    else {
                        Changements(a.m.nom, a.tags, a.anciens)
                        if (i != null) Petit(if (a.illustre) "Pochette : remplacée" else "Pochette : ajoutée", Couleurs.bleu, true)
                        if (a.tags.isEmpty() && i == null) Petit("Piste ${p.numero}, « ${p.titre} » : rien à ajouter.")
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
    choisir?.let { f ->
        Choix<Piste?>("Quelle piste est « ${f.nom} » ?", listOf<Piste?>(null) + x.pistes, e.pistes[f], { choisir = null },
            { p -> if (p == null) "Aucune" to "Ce fichier ne changera pas" else "${if (x.disques > 1) "${p.disque}." else ""}${p.numero}. ${p.titre}" to if (p.artiste != x.artiste) p.artiste else "" }) { p ->
            // une piste ne sert qu'une fois
            e.pistes = e.pistes.filterValues { it !== p }.filterKeys { it !== f } + if (p == null) emptyMap() else mapOf(f to p)
        }
    }
}

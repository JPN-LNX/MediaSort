package fr.mediasort.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import fr.mediasort.moteur.Moment
import fr.mediasort.moteur.Precision
import java.io.File
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime

object Couleurs {
    val bleu = Color(0xFF24566B)
    val brique = Color(0xFFB04A28)
    // les parties de l'accueil, comme dans la version Debian
    val vert = Color(0xFF3F7D58)
    val orange = Color(0xFFB3561C)
    val violet = Color(0xFF6A4C93)
    val creme = Color(0xFFF4EFE4)
    val voile = Color(0xFFE3E8E6)
    val texte = Color(0xFF23302F)
    val gris = Color(0xFF5B6664)
}

@Composable
fun Theme(contenu: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(
        primary = Couleurs.bleu, onPrimary = Color.White, secondary = Couleurs.brique, onSecondary = Color.White,
        background = Couleurs.creme, onBackground = Couleurs.texte, surface = Couleurs.creme, onSurface = Couleurs.texte,
        onSurfaceVariant = Couleurs.gris, surfaceVariant = Couleurs.voile, secondaryContainer = Color(0xFFCFE0E6),
        onSecondaryContainer = Couleurs.bleu, primaryContainer = Color(0xFFCFE0E6), onPrimaryContainer = Couleurs.bleu,
        surfaceContainerHigh = Color.White, surfaceContainerHighest = Couleurs.voile, surfaceContainer = Color.White,
        surfaceContainerLow = Color.White, outline = Color(0xFF7D8886), outlineVariant = Color(0xFFD5D3C8), error = Couleurs.brique,
    ),
    typography = Typography().run {
        copy(bodyLarge = bodyLarge.copy(fontSize = 17.sp, lineHeight = 24.sp), bodyMedium = bodyMedium.copy(fontSize = 15.sp, lineHeight = 21.sp),
            labelLarge = labelLarge.copy(fontSize = 16.sp))
    }, content = contenu
)

/** Écran avec titre, retour et zone d'action en bas. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Page(titre: String, retour: () -> Unit, actions: @Composable RowScope.() -> Unit = {}, bas: (@Composable ColumnScope.() -> Unit)? = null,
         contenu: @Composable ColumnScope.() -> Unit) = Scaffold(
    topBar = {
        TopAppBar(title = { Text(titre, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis) }, actions = actions,
            navigationIcon = { IconButton(retour) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Retour") } })
    },
    bottomBar = {
        if (bas != null) Surface(color = Color.White, shadowElevation = 8.dp) {
            Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(16.dp, 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = bas)
        }
    },
    contentWindowInsets = WindowInsets.safeDrawing,
) { p -> Column(Modifier.padding(p).fillMaxSize(), content = contenu) }

@Composable
fun GrosBouton(texte: String, actif: Boolean = true, modifier: Modifier = Modifier, action: () -> Unit) = Button(
    action, modifier.fillMaxWidth().heightIn(min = 56.dp), enabled = actif, shape = RoundedCornerShape(16.dp)
) { Text(texte, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }

@Composable
fun BoutonSimple(texte: String, modifier: Modifier = Modifier, actif: Boolean = true, action: () -> Unit) = OutlinedButton(
    action, modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = actif, shape = RoundedCornerShape(16.dp)
) { Text(texte, fontSize = 17.sp, textAlign = TextAlign.Center) }

@Composable
fun Note(texte: String, modifier: Modifier = Modifier) =
    Text(texte, modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = Couleurs.gris, style = MaterialTheme.typography.bodyMedium)

/** Message au centre quand il n'y a rien à montrer. */
@Composable
fun Vide(texte: String, bouton: String = "", action: () -> Unit = {}) = Column(
    Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally
) {
    Text(texte, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    if (bouton.isNotEmpty()) { Spacer(Modifier.height(20.dp)); BoutonSimple(bouton, action = action) }
}

@Composable
fun Carton(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, contenu: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White)
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp), content = contenu
)

/** Réglage : un titre, la valeur actuelle, et « Changer ». */
@Composable
fun Reglage(titre: String, valeur: String, modifier: Modifier = Modifier, action: () -> Unit) = Row(
    modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White).clickable(onClick = action).padding(16.dp, 12.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Column(Modifier.weight(1f)) {
        Text(titre, color = Couleurs.gris, style = MaterialTheme.typography.bodyMedium)
        Text(valeur, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
    }
    Text("Changer", color = Couleurs.bleu, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
}

@Composable
fun Interrupteur(texte: String, valeur: Boolean, modifier: Modifier = Modifier, change: (Boolean) -> Unit) = Row(
    modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Switch) { change(!valeur) }.padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Text(texte, Modifier.weight(1f).padding(end = 12.dp))
    Switch(valeur, null)
}

@Composable
fun Coche(texte: String, valeur: Boolean, change: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.Checkbox) { change(!valeur) }.heightIn(min = 48.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    Checkbox(valeur, null, Modifier.padding(end = 12.dp))
    Text(texte)
}

/** Ligne de liste : case à cocher, vignette, textes. */
@Composable
fun Ligne(f: File, coche: Boolean?, change: () -> Unit, ouvrir: () -> Unit, modifier: Modifier = Modifier, variante: Long = 0, textes: @Composable ColumnScope.() -> Unit) = Row(
    modifier.fillMaxWidth().clickable(onClick = ouvrir).padding(end = 12.dp).heightIn(min = 84.dp), verticalAlignment = Alignment.CenterVertically
) {
    if (coche != null) Checkbox(coche, { change() }, Modifier.padding(4.dp)) else Spacer(Modifier.width(16.dp))
    Vignette(f, Modifier.padding(vertical = 6.dp).size(68.dp).clip(RoundedCornerShape(10.dp)), variante = variante)
    Column(Modifier.padding(start = 12.dp).weight(1f), content = textes)
}

@Composable
fun Nom(t: String) = Text(t, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, style = MaterialTheme.typography.bodyMedium)

@Composable
fun Petit(t: String, couleur: Color = Couleurs.gris, gras: Boolean = false) =
    Text(t, color = couleur, fontSize = 14.sp, lineHeight = 19.sp, fontWeight = if (gras) FontWeight.Bold else null)

@Composable
fun Dialogue(titre: String, oui: String, fermer: () -> Unit, actif: Boolean = true, non: String = "Non, revenir", action: () -> Unit,
             contenu: @Composable ColumnScope.() -> Unit) = AlertDialog(
    onDismissRequest = fermer, title = { Text(titre, fontWeight = FontWeight.Bold, fontSize = 21.sp) },
    text = { Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp), content = contenu) },
    confirmButton = {
        Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
            GrosBouton(oui, actif) { fermer(); action() }
            if (non.isNotEmpty()) BoutonSimple(non, action = fermer)
        }
    }
)

@Composable
fun <T> Choix(titre: String, options: List<T>, actuel: T, fermer: () -> Unit, libelle: (T) -> Pair<String, String>, choisir: (T) -> Unit) = AlertDialog(
    onDismissRequest = fermer, title = { Text(titre, fontWeight = FontWeight.Bold, fontSize = 21.sp) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (o in options) Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(role = Role.RadioButton) { fermer(); choisir(o) }.padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(o == actuel, null, Modifier.padding(end = 12.dp))
                Column {
                    val (a, b) = libelle(o)
                    Text(a, style = MaterialTheme.typography.bodyLarge)
                    if (b.isNotEmpty()) Petit(b)
                }
            }
        }
    }, confirmButton = { BoutonSimple("Fermer", action = fermer) }
)

/** Choix d'une date avec de simples cases : plus rapide qu'un calendrier pour une photo de 1984. */
@Composable
fun DialogueDate(titre: String, depart: LocalDateTime?, plusieurs: Boolean, ecarts: Boolean, fermer: () -> Unit, sources: List<Pair<String, () -> Unit>>, choisir: (Moment, Boolean) -> Unit) {
    var j by remember { mutableStateOf(depart?.dayOfMonth?.toString() ?: "") }
    var m by remember { mutableStateOf(depart?.monthValue?.toString() ?: "") }
    var a by remember { mutableStateOf(depart?.year?.toString() ?: "") }
    var h by remember { mutableStateOf(depart?.hour?.toString() ?: "") }
    var mi by remember { mutableStateOf(depart?.minute?.let { "%02d".format(it) } ?: "") }
    var heure by remember { mutableStateOf(depart != null) }
    var garder by remember { mutableStateOf(ecarts) }
    var source by remember { mutableStateOf<Int?>(null) }
    val d = try {
        LocalDate.of(a.toInt(), m.toInt(), j.toInt()).takeIf { it.year in 1826..LocalDate.now().year && !it.isAfter(LocalDate.now()) }
            ?.let { if (heure) it.atTime(h.toInt(), mi.toInt(), depart?.second ?: 0) else it.atTime(12, 0) }
    } catch (_: NumberFormatException) { null } catch (_: DateTimeException) { null }
    Dialogue(titre, "Utiliser cette date", fermer, source != null || d != null, action = {
        source?.let { sources[it].second() } ?: choisir(Moment(d!!, if (heure) Precision.SECONDE else Precision.JOUR), heure && garder && ecarts)
    }) {
        if (source == null) {
            if (plusieurs) Text(if (ecarts && heure && garder) "Donnez la vraie date de la première photo. Les autres suivront avec le même décalage."
            else "Toutes les photos cochées auront cette date.")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chiffres("Jour", j, 2, 1f) { j = it }; Chiffres("Mois", m, 2, 1f) { m = it }; Chiffres("Année", a, 4, 1.4f) { a = it }
            }
            Interrupteur("Je connais l’heure", heure) { heure = it }
            if (heure) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chiffres("Heure", h, 2, 1f) { h = it }; Chiffres("Minutes", mi, 2, 1f) { mi = it }
            }
            if (plusieurs && ecarts && heure) Coche("Garder les écarts de temps entre les photos", garder) { garder = it }
            if (d == null) Petit("Cette date n’existe pas ou elle est dans le futur.", Couleurs.brique)
        }
        for ((i, s) in sources.withIndex()) Coche(s.first, source == i) { source = if (it) i else null }
        if (source == sources.lastIndex) Petit("Attention : une copie ou une retouche a pu changer cette date.", Couleurs.brique)
    }
}

@Composable
private fun RowScope.Chiffres(titre: String, v: String, n: Int, poids: Float, change: (String) -> Unit) = OutlinedTextField(
    v, { x -> change(x.filter { it.isDigit() }.take(n)) }, Modifier.weight(poids), label = { Text(titre, maxLines = 1) }, singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
)

private fun lien(c: Context, f: File) = FileProvider.getUriForFile(c, "fr.mediasort.app.fichiers", f)
private fun genre(f: File) = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"

private fun demarrer(c: Context, i: Intent) = try {
    c.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
} catch (_: ActivityNotFoundException) {
    Toast.makeText(c, "Aucune application ne peut l’ouvrir.", Toast.LENGTH_LONG).show()
}

fun ouvrir(c: Context, f: File) = demarrer(c, Intent(Intent.ACTION_VIEW).setDataAndType(lien(c, f), genre(f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))

fun partager(c: Context, f: File) = demarrer(c, Intent.createChooser(
    Intent(Intent.ACTION_SEND).setType(genre(f)).putExtra(Intent.EXTRA_STREAM, lien(c, f)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null))

fun ouvrirCarte(c: Context, la: Double, lo: Double) {
    val p = "%.6f,%.6f".format(java.util.Locale.US, la, lo)
    demarrer(c, Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:$p?q=$p")))
}

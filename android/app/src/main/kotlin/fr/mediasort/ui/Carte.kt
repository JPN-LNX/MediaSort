package fr.mediasort.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import fr.mediasort.moteur.Fichier
import fr.mediasort.moteur.Geo
import fr.mediasort.moteur.nombre
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.tan

/** Mercator, monde ramené à un carré de côté 1. */
private fun px(lo: Double) = (lo + 180) / 360
private fun py(la: Double) = 0.5 - ln(tan(PI / 4 + Math.toRadians(la.coerceIn(-84.0, 84.0)) / 2)) / (2 * PI)

private class Contour(val x: DoubleArray, val y: DoubleArray) {
    val gauche = x.min(); val droite = x.max(); val haut = y.min(); val bas = y.max()
}
private class Fond(val pays: List<Contour>, val vx: DoubleArray, val vy: DoubleArray)
private class Amas(val x: Double, val y: Double, val l: MutableList<Fichier>)

/** Un pays à cheval sur la ligne de changement de date (Russie, Fidji) est dessiné des deux côtés de la carte. */
private fun contours(x: DoubleArray, y: DoubleArray): List<Contour> {
    val s = x.copyOf()
    for (i in 1 until s.size) s[i] += Math.rint(s[i - 1] - s[i])
    // l'Antarctique fait le tour du monde : son contour est déjà complet
    if (s.indices.all { s[it] == x[it] } || kotlin.math.abs(s.last() - s.first()) > 0.5) return listOf(Contour(x, y))
    return listOf(-1.0, 0.0, 1.0).map { d -> Contour(DoubleArray(s.size) { s[it] + d }, y) }.filter { it.droite > 0 && it.gauche < 1 }
}

/** Coupe un polygone par un rectangle (Sutherland-Hodgman), pour ne jamais dessiner à des distances énormes. */
private fun couper(x: DoubleArray, y: DoubleArray, g: Double, h: Double, d: Double, b: Double): Pair<DoubleArray, DoubleArray> {
    var ax = x; var ay = y
    for (cote in 0..3) {
        val sx = DoubleArray(ax.size * 2 + 2); val sy = DoubleArray(ax.size * 2 + 2)
        var n = 0
        fun dedans(i: Int) = when (cote) { 0 -> ax[i] >= g; 1 -> ax[i] <= d; 2 -> ay[i] >= h; else -> ay[i] <= b }
        for (i in ax.indices) {
            val j = if (i == 0) ax.size - 1 else i - 1
            if (dedans(i) != dedans(j)) {
                val t = if (cote < 2) ((if (cote == 0) g else d) - ax[j]) / (ax[i] - ax[j]) else ((if (cote == 2) h else b) - ay[j]) / (ay[i] - ay[j])
                sx[n] = ax[j] + t * (ax[i] - ax[j]); sy[n++] = ay[j] + t * (ay[i] - ay[j])
            }
            if (dedans(i)) { sx[n] = ax[i]; sy[n++] = ay[i] }
        }
        ax = sx.copyOf(n); ay = sy.copyOf(n)
        if (n == 0) break
    }
    return ax to ay
}

@Composable
fun EcranCarte(m: Modele) {
    LaunchedEffect(Unit) { m.charger(false) }
    val l = m.fichiers
    val places = remember(l, m.version) { l.orEmpty().filter { it.gps != null } }
    var choix by remember { mutableStateOf<List<Fichier>>(emptyList()) }
    val fond by produceState<Fond?>(null) {
        value = withContext(Dispatchers.Default) {
            Fond(Geo.pays.flatMap { p -> p.anneaux.flatMap { a -> contours(DoubleArray(a.size / 2) { px(a[2 * it].toDouble()) }, DoubleArray(a.size / 2) { py(a[2 * it + 1].toDouble()) }) } },
                Geo.villes.let { v -> DoubleArray(v.lo.size) { px(v.lo[it].toDouble()) } }, Geo.villes.let { v -> DoubleArray(v.la.size) { py(v.la[it].toDouble()) } })
        }
    }
    Page("Carte des photos", m::retour, bas = if (choix.isEmpty()) null else ({
        Text("${nombre(choix.size, "photo ou vidéo", "photos et vidéos")} · ${choix.groupingBy { it.lieu.ifEmpty { "lieu inconnu" } }.eachCount().let { e -> e.maxBy { it.value }.key + if (e.size > 1) " et ailleurs" else "" }}", fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(choix, key = { it.chemin.path }) { f -> Vignette(f.chemin, Modifier.size(88.dp).clip(RoundedCornerShape(12.dp)).clickable { m.aller(Ecran.Detail(f)) }) }
        }
    })) {
        if (l == null) return@Page
        val f = fond
        if (places.isEmpty()) return@Page Vide("Aucune photo de ce dossier ne contient de lieu.\n\nLes photos reçues par messagerie perdent presque toujours cette information.")
        if (f == null) return@Page Vide("Préparation de la carte…")
        Note("${nombre(places.size, "photo située", "photos situées")}. Touchez un rond pour voir les photos.")
        Monde(f, places, choix, Modifier.weight(1f)) { choix = it }
    }
}

@Composable
private fun Monde(fond: Fond, places: List<Fichier>, actif: List<Fichier>, modifier: Modifier, choisir: (List<Fichier>) -> Unit) {
    val pts = remember(places) { places.map { Triple(px(it.gps!!.second), py(it.gps!!.first), it) } }
    var cx by rememberSaveable { mutableDoubleStateOf(0.5) }
    var cy by rememberSaveable { mutableDoubleStateOf(0.4) }
    var ech by rememberSaveable { mutableDoubleStateOf(0.0) }
    var t by remember { mutableStateOf(Size.Zero) }
    val mesure = rememberTextMeasurer(200)
    val dens = androidx.compose.ui.platform.LocalDensity.current.density
    fun borner() { ech = ech.coerceIn(maxOf(t.width, 300f).toDouble(), 3e6 * dens); cx = cx.coerceIn(0.0, 1.0); cy = cy.coerceIn(0.0, 1.0) }
    fun toutVoir() {
        val g = pts.minOf { it.first }; val d = pts.maxOf { it.first }; val h = pts.minOf { it.second }; val b = pts.maxOf { it.second }
        cx = (g + d) / 2; cy = (h + b) / 2
        ech = minOf(t.width * .75 / maxOf(d - g, .002), t.height * .75 / maxOf(b - h, .002))
        borner()
    }
    fun zoomer(z: Double, o: Offset = Offset(t.width / 2, t.height / 2)) {
        val x = cx + (o.x - t.width / 2) / ech; val y = cy + (o.y - t.height / 2) / ech
        ech *= z; borner()
        cx = x - (o.x - t.width / 2) / ech; cy = y - (o.y - t.height / 2) / ech
        borner()
    }
    val amas = remember(pts, ech, t) {
        val pas = 44 * dens
        val g = HashMap<Pair<Int, Int>, Amas>()
        for ((x, y, f) in pts) {
            val i = (x * ech / pas).toInt(); val j = (y * ech / pas).toInt()
            val v = (-1..1).firstNotNullOfOrNull { a -> (-1..1).firstNotNullOfOrNull { b -> g[i + a to j + b]?.takeIf { hypot(it.x - x, it.y - y) * ech < pas } } }
            if (v != null) v.l += f else g[i to j] = g[i to j]?.also { it.l += f } ?: Amas(x, y, mutableListOf(f))
        }
        g.values.toList()
    }
    fun rayon(n: Int) = (minOf(26.0, 13 + 2.5 * log2(n.toDouble())) * dens).toFloat()
    fun ecran(x: Double, y: Double) = Offset(((x - cx) * ech + t.width / 2).toFloat(), ((y - cy) * ech + t.height / 2).toFloat())
    val aJour by rememberUpdatedState(amas)
    Canvas(modifier.fillMaxWidth().clipToBounds().onSizeChanged {
        val premier = ech == 0.0
        t = Size(it.width.toFloat(), it.height.toFloat())
        if (premier) toutVoir() else borner()
    }.pointerInput(Unit) {
        detectTransformGestures { centre, glisse, zoom, _ ->
            cx -= glisse.x / ech; cy -= glisse.y / ech
            if (zoom != 1f) zoomer(zoom.toDouble(), centre) else borner()
        }
    }.pointerInput(Unit) {
        detectTapGestures(onDoubleTap = { zoomer(2.0, it) }) { o ->
            aJour.map { it to (ecran(it.x, it.y) - o).getDistance() }.filter { (a, d) -> d <= rayon(a.l.size) + 8 * dens }.minByOrNull { it.second }
                ?.let { (a, _) -> choisir(a.l.sortedBy { it.prise ?: it.modif }) }
        }
    }) {
        drawRect(Color(0xFFCFE0EA))
        if (ech == 0.0) return@Canvas
        val g = cx - (t.width / 2 + 20) / ech; val d = cx + (t.width / 2 + 20) / ech
        val h = cy - (t.height / 2 + 20) / ech; val b = cy + (t.height / 2 + 20) / ech
        val terre = Path()
        for (c in fond.pays) {
            if (c.droite < g || c.gauche > d || c.bas < h || c.haut > b || maxOf(c.droite - c.gauche, c.bas - c.haut) * ech < 1.5) continue
            val (x, y) = if (c.gauche >= g && c.droite <= d && c.haut >= h && c.bas <= b) c.x to c.y else couper(c.x, c.y, g, h, d, b)
            if (x.size < 3) continue
            var av = ecran(x[0], y[0])
            terre.moveTo(av.x, av.y)
            for (i in 1 until x.size) ecran(x[i], y[i]).let { if ((it - av).getDistanceSquared() > 1.5f || i == x.size - 1) { terre.lineTo(it.x, it.y); av = it } }
            terre.close()
        }
        drawPath(terre, Color(0xFFF7F3E9))
        drawPath(terre, Color(0xFFA9A290), style = Stroke(1f * dens.coerceAtLeast(1f) / 1.5f))
        val pris = amas.mapTo(ArrayList()) { a -> ecran(a.x, a.y).let { o -> rayon(a.l.size).let { r -> Rect(o, r) } } }
        // villes, de la plus grande à la plus petite, sans superposer les noms
        val seuil = 2e10 / (ech / dens).pow(1.6)
        var n = 0
        val v = Geo.villes
        for (i in v.noms.indices) {
            if (v.pop[i] < seuil || n >= 40) break
            if (fond.vx[i] !in g..d || fond.vy[i] !in h..b) continue
            val o = ecran(fond.vx[i], fond.vy[i])
            val approx = Rect(o.x, o.y - 9 * dens, o.x + v.noms[i].length * 7 * dens + 6 * dens, o.y + 9 * dens)
            if (approx.right > t.width || pris.any { it.overlaps(approx) }) continue
            pris += approx
            n++
            drawCircle(Color(0xFF4A4A45), 2 * dens, o)
            val x = mesure.measure(v.noms[i], TextStyle(Color(0xFF4A4A45), 12.sp), maxLines = 1)
            drawText(x, topLeft = Offset(o.x + 5 * dens, o.y - x.size.height / 2f))
        }
        for (a in amas) {
            val o = ecran(a.x, a.y); val r = rayon(a.l.size)
            if (o.x < -r || o.y < -r || o.x > t.width + r || o.y > t.height + r) continue
            val sel = actif.isNotEmpty() && actif.size == a.l.size && a.l[0] in actif
            drawCircle(if (sel) Couleurs.bleu else Color.White, r + 2.5f * dens, o)
            drawCircle(Couleurs.brique, r, o)
            val x = mesure.measure(a.l.size.toString(), TextStyle(Color.White, 14.sp, FontWeight.Bold))
            drawText(x, topLeft = Offset(o.x - x.size.width / 2f, o.y - x.size.height / 2f))
        }
    }
    Row(Modifier.fillMaxWidth().padding(12.dp, 8.dp), Arrangement.spacedBy(8.dp)) {
        BoutonSimple("Zoom +", Modifier.weight(1f)) { zoomer(1.8) }
        BoutonSimple("Zoom −", Modifier.weight(1f)) { zoomer(1 / 1.8) }
        BoutonSimple("Tout voir", Modifier.weight(1f)) { toutVoir() }
    }
}


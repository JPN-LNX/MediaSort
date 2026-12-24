package fr.mediasort.moteur

import java.io.File
import kotlin.math.sqrt

/** Photos floues, photos trop sombres et captures d'écran. À vérifier à l'œil : rien n'est jamais coché d'avance. */
enum class Rate(val titre: String) { FLOUE("Floues"), SOMBRE("Trop sombres"), CAPTURE("Captures d’écran") }
class Ratee(val fichier: File, val genre: Rate, val taille: Long, val date: Long)

private val RE_CAPTURE = Regex("screen[ _-]?shot|(?<![\\p{L}])captures?[ _-]*(?:d[ _'’-]?)?[ _-]*[ée]cran|bildschirmfoto|captura de pantalla", RegexOption.IGNORE_CASE)
private val RE_DOSSIER_CAPTURE = Regex("screen[ _-]?shots?|captures?(?:[ _-]*(?:d[ _'’-]?)?[ _-]*[ée]cran)?", RegexOption.IGNORE_CASE)

fun estCapture(f: File): Boolean = java.text.Normalizer.normalize(f.name, java.text.Normalizer.Form.NFC).let(RE_CAPTURE::containsMatchIn) ||
    RE_DOSSIER_CAPTURE.matches(java.text.Normalizer.normalize(f.parentFile?.name.orEmpty(), java.text.Normalizer.Form.NFC))

/** Côté de l'image réduite sur laquelle les seuils ont été réglés. */
const val COTE_ANALYSE = 512
private const val COTE_CASES = 8
private const val SEUIL_CONTOURS = 0.12
private const val SEUIL_BOUGE = 0.05
private const val SOMBRE_95 = 45
private const val SOMBRE_99 = 90

/** Trop sombre : même les zones les plus claires sont presque noires. */
fun tropSombre(gris: IntArray): Boolean {
    val h = IntArray(256)
    for (g in gris) h[g.coerceIn(0, 255)]++
    fun centile(p: Double): Int {
        var n = 0
        for (i in h.indices) { n += h[i]; if (n >= gris.size * p) return i }
        return 255
    }
    return centile(.95) < SOMBRE_95 && centile(.99) < SOMBRE_99
}

/**
 * Floue : même les cases les plus nettes de la photo manquent de détails fins, ce qui épargne les portraits à fond flou.
 * Un bougé n'efface les détails que dans un sens : la direction la plus pauvre est donc regardée aussi.
 */
fun floue(gris: IntArray, l: Int, h: Int): Boolean {
    val contours = ArrayList<Double>()
    val sens = ArrayList<Double>()
    val pas = intArrayOf(1, l, l + 1, l - 1)
    for (cy in 0 until COTE_CASES) for (cx in 0 until COTE_CASES) {
        val x0 = cx * l / COTE_CASES; val x1 = (cx + 1) * l / COTE_CASES
        val y0 = cy * h / COTE_CASES; val y1 = (cy + 1) * h / COTE_CASES
        if (x1 - x0 < 4 || y1 - y0 < 4) continue
        val tout = Ecart()
        for (y in y0 until y1) for (x in x0 until x1) tout += gris[y * l + x]
        if (sqrt(tout.variance) <= 10) continue        // ciel, mur : rien à juger
        val lap = Ecart()
        val d = Array(4) { Ecart() }
        for (y in y0 + 1 until y1 - 1) for (x in x0 + 1 until x1 - 1) {
            val i = y * l + x
            lap += 4 * gris[i] - gris[i - 1] - gris[i + 1] - gris[i - l] - gris[i + l]
            for (k in 0..3) d[k] += 2 * gris[i] - gris[i - pas[k]] - gris[i + pas[k]]
        }
        val v = tout.variance + 20
        contours += lap.variance / v
        sens += d.minOf { it.variance } / v
    }
    if (contours.isEmpty()) return false
    fun quatrieme(a: List<Double>) = a.sortedDescending()[minOf(3, a.size - 1)]
    return quatrieme(contours) < SEUIL_CONTOURS || quatrieme(sens) < SEUIL_BOUGE
}

private class Ecart {
    private var s = 0L
    private var s2 = 0L
    private var n = 0
    operator fun plusAssign(v: Int) { s += v; s2 += v.toLong() * v; n++ }
    val variance get() = if (n == 0) 0.0 else s2.toDouble() / n - (s.toDouble() / n).let { it * it }
}

class Gris(val px: IntArray, val l: Int, val h: Int)

/** [gris] : la photo réduite à [COTE_ANALYSE], ou null si elle est illisible. */
fun chercherRatees(racine: File, progression: Progression, stop: Stop, gris: (File) -> Gris?): List<Ratee> {
    progression("Recherche des photos", 0, 0)
    val l = lister(racine, true, stop).filter { extension(it.name) in PHOTOS }
    return enParallele(l, "Examen des photos", progression, stop) { f ->
        val genre = if (estCapture(f)) Rate.CAPTURE else gris(f)?.let { g ->
            if (tropSombre(g.px)) Rate.SOMBRE else if (floue(g.px, g.l, g.h)) Rate.FLOUE else null
        }
        genre?.let { Ratee(f, it, f.length(), f.lastModified()) }
    }.filterNotNull()
}

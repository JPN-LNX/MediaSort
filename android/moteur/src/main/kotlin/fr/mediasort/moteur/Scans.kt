package fr.mediasort.moteur

import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Une page ou une photo, prête à être lue. Le dessin et la reconnaissance du texte dépendent d'Android. */
interface ImageALire {
    /** La même image réduite à [cote], en gris. */
    fun gris(cote: Int): Gris
    /** Tournée de [degres] dans le sens des aiguilles d'une montre. */
    fun tourner(degres: Float): ImageALire
    /** Les mots reconnus, avec une confiance de 0 à 100. */
    fun mots(): List<Pair<String, Float>>
}

interface LecteurScans {
    /** Les deux premières pages d'un PDF, ou une photo. */
    fun pages(f: File): Sequence<ImageALire>
    /** Tri rapide avant une lecture bien plus longue. */
    fun ressembleAUnPapier(f: File): Boolean
}

/** Un PDF qui contient moins de lettres est une image, ou presque. */
const val LETTRES_MIN = 40
const val PAGES_LUES = 2
private const val MOTS_SURS = 8
private const val CONFIANCE = 60f
private const val COTE_PENTE = 900
private const val PENTE_MAX = 12f

private fun sur(m: Pair<String, Float>) = m.second >= CONFIANCE && m.first.count { it.isLetter() } >= 3

/** Le texte d'une image, ou rien si trop peu de mots sont sûrs. Une page penchée ou couchée est redressée. */
fun lireImage(image: ImageALire, stop: Stop): String {
    val (pente, couchee) = image.gris(COTE_PENTE).let { pente(it.px, it.l, it.h) }
    val droite = if (abs(pente) >= 1f) image.tourner(-pente) else image
    for (quart in if (couchee) listOf(90f, 270f, 0f, 180f) else listOf(0f, 180f, 90f, 270f)) {
        if (stop()) return ""
        val l = (if (quart == 0f) droite else droite.tourner(quart)).mots()
        if (l.count(::sur) >= MOTS_SURS) return l.filter { it.second >= CONFIANCE }.joinToString(" ") { it.first }
    }
    return ""
}

/**
 * De combien de degrés penchent les lignes, et si elles sont verticales (page couchée).
 * Dans le bon sens, les lignes de texte et les blancs entre elles s'opposent nettement.
 */
fun pente(gris: IntArray, l: Int, h: Int): Pair<Float, Boolean> {
    val encre = encre(gris, l, h)
    if (encre.size < 50) return 0f to false
    fun note(degres: Float): Pair<Double, Double> {
        val a = Math.toRadians(degres.toDouble())
        val c = cos(a).toFloat(); val s = sin(a).toFloat()
        val d = l + h
        val lignes = IntArray(2 * d + 2); val colonnes = IntArray(2 * d + 2)
        for (i in encre) {
            val x = i % l; val y = i / l
            lignes[(y * c - x * s).roundToInt() + d]++
            colonnes[(x * c + y * s).roundToInt() + d]++
        }
        fun ecarts(t: IntArray): Double { var r = 0.0; for (k in 1 until t.size) (t[k] - t[k - 1]).let { r += it.toDouble() * it }; return r }
        return ecarts(lignes) to ecarts(colonnes)
    }
    var mieux = 0f; var couchee = false; var max = -1.0
    fun essayer(a: Float) { val (x, y) = note(a); if (maxOf(x, y) > max) { max = maxOf(x, y); mieux = a; couchee = y > x } }
    var a = -PENTE_MAX
    while (a <= PENTE_MAX) { essayer(a); a += 1f }
    val gros = mieux
    for (k in listOf(-0.5f, 0.5f)) essayer(gros + k)
    return mieux to couchee
}

/** Les points nettement plus sombres que leur entourage, dans les zones claires : l'écriture, pas la table ni l'ombre. */
private fun encre(g: IntArray, l: Int, h: Int): IntArray {
    val sommes = LongArray((l + 1) * (h + 1))
    for (y in 0 until h) { var s = 0L; for (x in 0 until l) { s += g[y * l + x]; sommes[(y + 1) * (l + 1) + x + 1] = sommes[y * (l + 1) + x + 1] + s } }
    val clair = centile(g, .95) * .45
    val r = 12
    val t = IntArray(l * h); var n = 0
    for (y in r until h - r) for (x in r until l - r) {
        val m = (sommes[(y + r + 1) * (l + 1) + x + r + 1] - sommes[(y - r) * (l + 1) + x + r + 1] - sommes[(y + r + 1) * (l + 1) + x - r] + sommes[(y - r) * (l + 1) + x - r]) / ((2 * r + 1) * (2 * r + 1)).toDouble()
        if (m >= clair && g[y * l + x] < m * .82) t[n++] = y * l + x
    }
    return t.copyOf(n)
}

private fun centile(g: IntArray, p: Double): Int {
    val t = IntArray(256)
    for (x in g) t[x.coerceIn(0, 255)]++
    var n = 0
    for (i in t.indices) { n += t[i]; if (n >= g.size * p) return i }
    return 255
}

/** Une grande partie de l'image est claire et presque sans couleur. [px] : pixels 0xRRVVBB de l'image réduite. */
fun ressembleAUnPapier(px: IntArray): Boolean {
    val fort = IntArray(px.size) { px[it].let { p -> maxOf(p shr 16 and 255, p shr 8 and 255, p and 255) } }
    val seuil = centile(fort, .95)
    if (seuil < 70) return false
    // une lumière chaude jaunit le papier, une ombre en assombrit une partie
    val n = px.indices.count { i -> fort[i] >= seuil * .5 && fort[i] - px[i].let { p -> minOf(p shr 16 and 255, p shr 8 and 255, p and 255) } <= fort[i] * .35 }
    return n >= px.size * .3
}

/**
 * Le classement des scans déjà lus, pour ne pas les relire : c'est long. Le texte lu n'est jamais gardé.
 * [f] doit être dans le dossier privé de l'application.
 */
class MemoireScans(private val f: File) {
    private val vus = HashMap<String, Classement>()
    private val essais = HashMap<String, Int>()

    init {
        try {
            if (f.isFile) {
                var n = 0
                f.forEachLine { x ->
                    val c = x.split('\t')
                    if (c.size == 5 && c[0] == REGLES) { n++; vus[c[1]] = Classement(c[2], c[3] == "1", c[4].split('|').filter { it.isNotEmpty() }); essais.remove(c[1]) }
                    else if (c.size == 2 && c[0] == REGLES) { n++; essais.merge(c[1], 1, Int::plus) }
                    else if (c.size == 3 && c[0] == REGLES) essais.merge(c[1], -1, Int::plus)
                }
                if (n > 1000 && n > vus.size * 3) f.writeText(vus.entries.joinToString("") { ligne(it.key, it.value) })
            }
        } catch (_: IOException) { }
    }

    private fun cle(x: File) = "${x.length()} ${x.lastModified()} ${x.path}"
    private fun ligne(k: String, c: Classement) = "$REGLES\t$k\t${c.categorie}\t${if (c.sure) 1 else 0}\t${c.mots.joinToString("|")}\n"
    private fun ecrire(t: String) = try { f.parentFile?.mkdirs(); f.appendText(t) } catch (_: IOException) { }

    @Synchronized fun connu(x: File): Classement? = vus[cle(x)]

    /** Faux si ce fichier a déjà arrêté l'application deux fois : il est laissé de côté. */
    @Synchronized fun commencer(x: File): Boolean {
        val k = cle(x)
        if ((essais[k] ?: 0) >= 2) return false
        if ('\n' !in k && '\t' !in k) ecrire("$REGLES\t$k\n")
        return true
    }

    @Synchronized fun noter(x: File, c: Classement) {
        val k = cle(x)
        vus[k] = c
        if ('\n' !in k && '\t' !in k) ecrire(ligne(k, c))
    }

    /** Arrêt demandé par l'utilisateur : le fichier n'y est pour rien. */
    @Synchronized fun abandonner(x: File) { val k = cle(x); if ('\n' !in k && '\t' !in k) ecrire("$REGLES\t$k\toubli\n") }

    private companion object { const val REGLES = "1" }
}

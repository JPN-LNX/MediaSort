package fr.mediasort.moteur

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.math.BigInteger
import java.security.MessageDigest
import java.time.Duration
import java.time.LocalDateTime

/** Doublons : identiques (contenu vérifié en entier) et photos semblables (à vérifier à l'œil). */
const val AUTRES = "Autres fichiers"
val TYPES: Map<String, Set<String>> = linkedMapOf(
    "Photos" to PHOTOS,
    "Vidéos" to VIDEOS,
    "Musique et sons" to setOf(".mp3", ".m4a", ".flac", ".ogg", ".opus", ".wav", ".wma", ".aac", ".aiff", ".mid", ".amr"),
    "Documents" to setOf(".pdf", ".doc", ".docx", ".odt", ".rtf", ".txt", ".md", ".xls", ".xlsx", ".ods", ".csv", ".ppt",
        ".pptx", ".odp", ".epub", ".mobi", ".djvu", ".pages", ".numbers", ".eml"),
    "Archives" to setOf(".zip", ".rar", ".7z", ".tar", ".gz", ".tgz", ".bz2", ".xz", ".zst", ".iso", ".img", ".deb", ".rpm",
        ".dmg", ".apk"),
)

fun typeDe(f: File) = extension(f.name).let { e -> TYPES.entries.find { e in it.value }?.key ?: AUTRES }

/** Le premier chemin est celui qu'il est proposé de garder. */
class Groupe(val identiques: Boolean, var chemins: List<File>, val infos: Map<File, Signature> = emptyMap()) {
    val taille = chemins[0].length()
    val gain get() = taille * (chemins.size - 1)

    /** Pour des photos semblables, la meilleure de celles qui restent. Aucune si elles sont toutes abîmées. */
    val proposee get() = infos.filterKeys { it in chemins }.let { l -> if (l.values.all { it.abime }) null else meilleure(l) }

    /** Copies qu'on peut proposer de jeter d'office : jamais celles dont une application a besoin. */
    val jetables get() = if (!identiques || chemins.any { typeDe(it) == AUTRES }) emptyList()
    else chemins.drop(1).filter { !Lieux.dApplication(it) }
}

private fun partielle(f: File): String {
    val h = MessageDigest.getInstance("SHA-256")
    RandomAccessFile(f, "r").use { r ->
        val t = r.length()
        val b = ByteArray(65536)
        for (p in listOf(0L, t / 2, maxOf(0L, t - 65536))) {
            r.seek(p)
            var n = 0
            while (n < b.size) { val k = r.read(b, n, b.size - n); if (k < 0) break; n += k }
            h.update(b, 0, n)
        }
    }
    return BigInteger(1, h.digest()).toString(16)
}

private val RE_MARQUE = Regex("\\([0-9]+\\)|copie|copy|sync-conflict|-[0-9]$", RegexOption.IGNORE_CASE)

private val RE_SAUVEGARDE = Regex("/[^/]*(sauvegarde|backup|archive|copie)[^/]*/", RegexOption.IGNORE_CASE)

/** Garder de préférence hors des applications et des dossiers de sauvegarde, sans marque de copie, puis rangé dans un sous-dossier. */
private val ORDRE = compareBy<File>({ Lieux.dApplication(it) }, { RE_SAUVEGARDE.containsMatchIn(it.path) }, { RE_MARQUE.containsMatchIn(tige(it.name)) },
    { -it.path.count { c -> c == '/' } }, { it.lastModified() }, { it.path })

fun identiques(chemins: List<File>, progression: Progression, stop: Stop): List<Groupe> {
    var lots = chemins.groupBy { it.length() }.filter { it.key > 0 && it.value.size > 1 }.values.toList()
    for (partiel in listOf(true, false)) {
        val plat = lots.withIndex().flatMap { (i, l) -> l.map { i to it } }
        val h = enParallele(plat, "Comparaison des fichiers", progression, stop) { (i, f) ->
            try {
                Triple(i, if (partiel) partielle(f) else empreinte(f, stop), f)
            } catch (_: IOException) { null }
        }
        if (stop()) return emptyList()
        lots = h.filterNotNull().groupBy { it.first to it.second }.values.map { l -> l.map { it.third } }.filter { it.size > 1 }
    }
    // les groupes qui libèrent le plus de place d'abord
    return lots.map { Groupe(true, it.sortedWith(ORDRE)) }.sortedWith(compareBy({ -it.gain }, { it.chemins[0].path }))
}

/** [zones] : netteté de chaque case d'un quadrillage de l'image. [abime] : le contrôle a trouvé un défaut dans le fichier. */
class Signature(val bits: BigInteger, val pixels: Long, val ratio: Double, val nettete: Double = 0.0, val zones: DoubleArray? = null, val abime: Boolean = false) {
    fun abimee() = Signature(bits, pixels, ratio, nettete, zones, true)
}

private const val CASES = 8

fun zonesNettes(gris: IntArray, l: Int, h: Int) = DoubleArray(CASES * CASES) { i ->
    val x = i % CASES
    val y = i / CASES
    nettete(gris, l, h, x * l / CASES, y * h / CASES, (x + 1) * l / CASES, (y + 1) * h / CASES)
}

/** Netteté : force des contours fins (variance du laplacien). Ne se compare qu'entre images réduites à la même taille. */
fun nettete(gris: IntArray, l: Int, h: Int, x0: Int = 0, y0: Int = 0, x1: Int = l, y1: Int = h): Double {
    var s = 0.0
    var s2 = 0.0
    var n = 0
    for (y in maxOf(1, y0) until minOf(h - 1, y1)) for (x in maxOf(1, x0) until minOf(l - 1, x1)) {
        val i = y * l + x
        val v = (4 * gris[i] - gris[i - 1] - gris[i + 1] - gris[i - l] - gris[i + l]).toDouble()
        s += v; s2 += v * v; n++
    }
    return if (n == 0) 0.0 else s2 / n - s / n * (s / n)
}

/** Formats dont le téléphone affiche les défauts sans les signaler. */
private val INCONTROLABLES = setOf(".heic", ".heif", ".avif")

/**
 * Netteté de chaque photo. Une zone brouillée ressemble à des détails très fins : quand un format ne peut pas être
 * contrôlé en entier, les quelques cases où les photos diffèrent le plus ne comptent pas.
 */
private fun nettetes(l: Map<File, Signature>): Map<File, Double> {
    val z = l.values.mapNotNull { it.zones }
    if (z.size < l.size || l.keys.none { extension(it.name) in INCONTROLABLES }) return l.mapValues { it.value.nettete }
    val ecart = z[0].indices.sortedByDescending { i -> z.maxOf { it[i] } - z.minOf { it[i] } }
    val comptees = ecart.drop(z[0].size / 8)
    return l.mapValues { (_, s) -> comptees.sumOf { s.zones!![it] } / comptees.size }
}

/** Les photos entre lesquelles la netteté départage : intactes si possible, et parmi les plus grandes. */
private fun finalistes(l: Map<File, Signature>): Map<File, Signature> {
    val saines = l.filterValues { !it.abime }.ifEmpty { l }
    val max = saines.values.maxOf { it.pixels }
    return saines.filterValues { it.pixels >= max * 0.9 }
}

/** La meilleure version : d'abord la taille de l'image, puis la netteté, puis le fichier le moins compressé. */
fun meilleure(l: Map<File, Signature>): File {
    val n = nettetes(finalistes(l))
    val net = n.values.max()
    return n.filterValues { it >= net * 0.9 }.keys.sortedWith(compareByDescending<File> { it.length() }.then(ORDRE)).first()
}

/** Ce qui distingue la meilleure des autres, en quelques mots. */
fun avantage(l: Map<File, Signature>): String {
    val m = meilleure(l)
    val n = nettetes(finalistes(l))
    val autres = n - m
    return when {
        l.values.any { it.abime } && l.all { it.key == m || it.value.abime } -> "la seule intacte"
        autres.isEmpty() -> "la plus grande"
        autres.values.all { it < n.getValue(m) * 0.9 } -> "la plus nette"
        autres.keys.all { it.length() < m.length() } -> "la moins compressée"
        else -> ""
    }
}

/** Empreinte visuelle : [gris] est l'image réduite à 17 × 16 niveaux de gris. Null si elle est presque unie. */
fun signature(gris: IntArray, largeur: Int, hauteur: Int): Signature? {
    if (gris.max() - gris.min() < 24) return null
    var b = BigInteger.ZERO
    for (y in 0 until 16) for (x in 0 until 16) if (gris[y * 17 + x] > gris[y * 17 + x + 1]) b = b.setBit(y * 16 + x)
    return Signature(b, largeur.toLong() * hauteur, largeur.toDouble() / hauteur)
}

/** Réduit une image ARGB par moyenne de surface. */
fun reduireGris(px: IntArray, l: Int, h: Int): IntArray = IntArray(17 * 16) { i ->
    val x = i % 17
    val y = i / 17
    val x0 = x * l / 17; val x1 = maxOf(x0 + 1, (x + 1) * l / 17)
    val y0 = y * h / 16; val y1 = maxOf(y0 + 1, (y + 1) * h / 16)
    var s = 0L
    for (v in y0 until y1) for (u in x0 until x1) px[v * l + u].let {
        s += (it shr 16 and 255) * 11 + (it shr 8 and 255) * 16 + (it and 255) * 5
    }
    (s / (32L * (x1 - x0) * (y1 - y0))).toInt()
}

private const val SEUIL = 12        // bits différents sur 256
private const val SEUIL_RAFALE = 72 // le sujet bouge ; deux photos sans rapport : 100 à 128
private val ECART_RAFALE: Duration = Duration.ofSeconds(10)

private fun memeForme(a: Signature, b: Signature) = Math.abs(a.ratio - b.ratio) < 0.04
private fun ecart(a: Signature, b: Signature) = a.bits.xor(b.bits).bitCount()

/** Photos prises à la suite par le même appareil, dans le même dossier, et qui se ressemblent encore assez. */
private fun rafales(l: List<Vue>): List<Pair<File, File>> =
    l.filter { it.prise != null }.groupBy { it.f.parent to it.appareil }.values.flatMap { s ->
        s.sortedWith(compareBy({ it.prise }, { it.f.name })).zipWithNext()
            .filter { (a, b) -> Duration.between(a.prise, b.prise) <= ECART_RAFALE && memeForme(a.s, b.s) && ecart(a.s, b.s) <= SEUIL_RAFALE }
            .map { (a, b) -> a.f to b.f }
    }

private class Vue(val f: File, val s: Signature, val prise: LocalDateTime?, val appareil: String)

fun semblables(chemins: List<File>, deja: List<Groupe>, progression: Progression, stop: Stop, abime: (File) -> Boolean = { false }, signer: (File) -> Signature?): List<Groupe> {
    val exclus = deja.flatMapTo(HashSet()) { it.chemins.drop(1) }
    val photos = chemins.filter { extension(it.name) in PHOTOS && it !in exclus }
    val sig = enParallele(photos, "Comparaison des images", progression, stop) { f -> signer(f)?.let { s -> lireFichier(f).let { Vue(f, s, it.prise, it.appareil) } } }.filterNotNull()
        .sortedWith(compareBy({ -it.s.pixels }, { -it.f.length() }, { it.f.path }))
    val g = ArrayList<Pair<Signature, LinkedHashMap<File, Signature>>>()
    for (v in sig) {
        if (stop()) return emptyList()
        val x = g.find { memeForme(it.first, v.s) && ecart(it.first, v.s) <= SEUIL }
        if (x != null) x.second[v.f] = v.s else g += v.s to linkedMapOf(v.f to v.s)
    }
    for ((a, b) in rafales(sig)) {
        val x = g.first { a in it.second }
        val y = g.first { b in it.second }
        if (x !== y) { x.second += y.second; g.remove(y) }
    }
    // une photo abîmée ne doit pas être proposée comme la meilleure
    val groupes = g.map { it.second }.filter { it.size > 1 }
    val mauvaises = enParallele(groupes.flatMap { it.keys }, "Contrôle des photos semblables", progression, stop) { f -> f.takeIf(abime) }.filterNotNull().toSet()
    if (stop()) return emptyList()
    for (l in groupes) for (f in l.keys.filter { it in mauvaises }) l[f] = l.getValue(f).abimee()
    return groupes.map { l -> meilleure(l).let { m -> Groupe(false, listOf(m) + (l.keys - m), l) } }
}

/** Met à la corbeille les fichiers choisis, après avoir revérifié que la version gardée existe toujours. */
fun jeterDoublons(groupes: List<Groupe>, choisis: Set<File>, progression: Progression, stop: Stop): Pair<List<File>, List<String>> {
    val ok = ArrayList<File>()
    val erreurs = ArrayList<String>()
    val total = groupes.sumOf { g -> g.chemins.count { it in choisis } }
    var n = 0
    Journal("Mise à la corbeille de ${fichiers(total)} en double").use { j ->
        for (g in groupes) {
            val gardes = g.chemins.filter { it !in choisis }
            for (f in g.chemins.filter { it in choisis }) {
                if (stop()) return ok to erreurs
                try {
                    val sur = if (g.identiques) empreinte(f).let { h -> gardes.any { it.isFile && it.length() == f.length() && empreinte(it) == h } }
                    else gardes.any { it.isFile }
                    if (!sur) throw IOException("laissé en place, la version à garder a changé ou disparu")
                    Corbeille.jeter(f, j)
                    ok += f
                } catch (e: IOException) {
                    erreurs += "${f.name} : ${e.raison()}"
                }
                progression("Mise à la corbeille", ++n, total)
            }
        }
    }
    return ok to erreurs
}

fun taille(n: Long): String {
    var v = n.toDouble()
    for (u in listOf("o", "Ko", "Mo")) {
        if (v < 1000) return "%.0f %s".format(v, u)
        v /= 1000
    }
    return "%.1f Go".format(v).replace('.', ',')
}

package fr.mediasort.moteur

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Photos brutes (RAW) et TIFF : le téléphone ne sait pas toujours les ouvrir. On vérifie que chaque morceau annoncé
 * (bandes, tuiles, aperçus) tient dans le fichier, et que l'aperçu JPEG inclus se lit. Renvoie l'explication, ou null.
 */
fun controlerBrut(f: File): String? = RandomAccessFile(f, "r").use { r ->
    val taille = r.length()
    val tete = ByteArray(minOf(120, taille).toInt()).also { r.readFully(it) }
    if (String(tete, Charsets.ISO_8859_1).startsWith("FUJIFILM")) {
        fun u32(p: Int) = (0..3).fold(0L) { a, i -> a shl 8 or (tete[p + i].toLong() and 255) }
        return if (tete.size < 108) COUPE else morceaux(r, listOf(u32(84) to u32(88), u32(100) to u32(104)))
    }
    val petit = tete[0] == 'I'.code.toByte()
    fun n(p: Long, k: Int): Long {
        if (p < 0 || p + k > taille) throw IOException("hors du fichier")
        r.seek(p)
        val o = ByteArray(k).also { r.readFully(it) }
        return (0 until k).fold(0L) { a, i -> a shl 8 or (o[if (petit) k - 1 - i else i].toLong() and 255) }
    }
    val l = ArrayList<Pair<Long, Long>>()
    val vus = HashSet<Long>()
    fun repertoire(depart: Long) {
        var o = depart
        while (o > 0 && vus.add(o) && vus.size < 40) {
            val v = HashMap<Int, List<Long>>()
            val k = n(o, 2).toInt()
            for (i in 0 until k) {
                val e = o + 2 + 12 * i
                val tag = n(e, 2).toInt()
                if (tag !in UTILES) continue
                val t = when (n(e + 2, 2).toInt()) { 3 -> 2; 4, 13 -> 4; else -> continue }
                val nb = n(e + 4, 4)
                if (nb !in 1..200_000) continue
                val p = if (nb * t <= 4) e + 8 else n(e + 8, 4)
                v[tag] = List(nb.toInt()) { n(p + it * t, t) }
            }
            for ((a, b) in listOf(0x111 to 0x117, 0x144 to 0x145, 0x201 to 0x202)) {
                val x = v[a] ?: continue
                val y = v[b] ?: continue
                if (x.size == y.size) l += x.zip(y)
            }
            v[0x14A]?.forEach(::repertoire)
            o = n(o + 2 + 12 * k, 4)
        }
    }
    try {
        repertoire(n(4, 4))
    } catch (_: IOException) {
        return COUPE
    }
    morceaux(r, l)
}

private const val COUPE = "Plus court qu’annoncé : fichier peut-être incomplet"
private val UTILES = setOf(0x111, 0x117, 0x144, 0x145, 0x201, 0x202, 0x14A)

private fun morceaux(r: RandomAccessFile, l: List<Pair<Long, Long>>): String? {
    val vrais = l.filter { it.second > 0 && it.first != 0xFFFFFFFFL && it.second != 0xFFFFFFFFL }
    if (vrais.any { it.first + it.second > r.length() + 1 }) return COUPE
    val dernier = vrais.maxByOrNull { it.first + it.second } ?: return null
    if (dernier.second >= VIDE) {
        r.seek(dernier.first + dernier.second - VIDE)
        if (ByteArray(VIDE).also { r.readFully(it) }.all { it == 0.toByte() }) return "La fin du fichier est vide : copie peut-être interrompue"
    }
    for ((p, n) in vrais) {
        if (n !in 1000..40_000_000) continue
        r.seek(p)
        if (r.readUnsignedShort() != 0xFFD8) continue
        r.seek(p)
        if (jpegBrouille(ByteArray(n.toInt()).also { r.readFully(it) }) == true) return "L’aperçu inclus dans la photo est brouillé"
    }
    return null
}

private const val VIDE = 262_144

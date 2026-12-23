package fr.mediasort.moteur

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipFile

/** Repérer les fichiers abîmés. Ne modifie rien. */
enum class Sante { OK, ABIME, DOUTE, INCONNU }
class Controle(val fichier: File, val sante: Sante, val raison: String = "")

private val ARCHIVES = setOf(".zip", ".docx", ".xlsx", ".pptx", ".odt", ".ods", ".odp", ".epub", ".jar", ".cbz", ".apk")
private val AUDIOS = setOf(".mp3", ".m4a", ".flac", ".ogg", ".opus", ".wav", ".wma", ".aac", ".amr")

/** Contrôles faits par le téléphone lui-même. Renvoient null si tout va bien, sinon l'explication. */
interface Decodeur {
    /** Le téléphone sait-il ouvrir ce type d'image ? */
    fun connait(ext: String): Boolean = false
    fun photo(f: File): String?
    fun film(f: File, video: Boolean): String?
}

private fun u32le(t: ByteArray, p: Int) = (0..3).fold(0L) { a, i -> a or ((t[p + i].toLong() and 255) shl 8 * i) }
private fun u32be(t: ByteArray, p: Int) = (0..3).fold(0L) { a, i -> a shl 8 or (t[p + i].toLong() and 255) }

/** Cherche la fin des données après le début de l'image, comme un lecteur JPEG. */
private fun jpegTermine(t: ByteArray): Boolean {
    var i = 2
    while (i + 4 <= t.size && t[i] == 0xFF.toByte()) {
        val m = t[i + 1].toInt() and 255
        if (m == 0xFF) { i++; continue }
        i += 2 + ((t[i + 2].toInt() and 255) shl 8 or (t[i + 3].toInt() and 255))
        if (m == 0xDA) {
            while (i + 1 < t.size) { if (t[i] == 0xFF.toByte() && t[i + 1] == 0xD9.toByte()) return true; i++ }
            return false
        }
    }
    return false
}

private fun pngComplet(t: ByteArray): String? {
    var p = 8
    while (p + 12 <= t.size) {
        val n = u32be(t, p)
        if (n > t.size - p - 12) return "la fin de l’image manque"
        val fin = p + 8 + n.toInt()
        if (CRC32().apply { update(t, p + 4, n.toInt() + 4) }.value != u32be(t, fin)) return "une partie de l’image est abîmée"
        if (String(t, p + 4, 4, Charsets.ISO_8859_1) == "IEND") return null
        p = fin + 4
    }
    return "la fin de l’image manque"
}

/** Suit les blocs d'un GIF jusqu'à sa marque de fin. */
private fun gifComplet(t: ByteArray): Boolean {
    fun u(p: Int) = t[p].toInt() and 255
    fun palette(o: Int) = if (o and 128 != 0) 3 shl (o and 7) + 1 else 0
    if (t.size < 13) return false
    var p = 13 + palette(u(10))
    while (p < t.size) {
        when (u(p)) {
            0x3B -> return true
            0x21 -> p += 2
            0x2C -> { if (p + 10 > t.size) return false; p += 11 + palette(u(p + 9)) }
            else -> return false
        }
        while (p < t.size && u(p) != 0) p += u(p) + 1
        p++
    }
    return false
}

private val BRUTS = listOf("II*\u0000", "MM\u0000*", "IIRO", "IIRS", "MMOR", "IIU\u0000", "FUJIFILM")

private fun photo(f: File, dec: Decodeur): Controle {
    val tete = ByteArray(4096)
    val n = f.inputStream().use { it.read(tete) }
    if (tete.none { it != 0.toByte() }) return Controle(f, Sante.ABIME, "Le fichier est vide à l’intérieur")
    val s = String(tete, 0, maxOf(n, 0), Charsets.ISO_8859_1)
    val e = extension(f.name)
    val boites = s.length > 12 && s.substring(4, 8) == "ftyp"
    if (boites) boitesCompletes(f)?.let { return Controle(f, Sante.ABIME, it) }
    if (boites) return when {
        e == ".cr3" -> Controle(f, Sante.OK)
        dec.photo(f) == null -> Controle(f, Sante.OK)
        // sur un téléphone qui ne connaît pas ce format, un échec ne prouve rien
        dec.connait(e) -> Controle(f, Sante.DOUTE, "Le téléphone n’arrive pas à l’ouvrir")
        else -> Controle(f, Sante.INCONNU)
    }
    if (BRUTS.any { s.startsWith(it) }) return controlerBrut(f)?.let { Controle(f, Sante.DOUTE, it) } ?: Controle(f, Sante.OK)
    val connu = s.startsWith("\u00ff\u00d8\u00ff") || s.startsWith("\u0089PNG") || s.startsWith("GIF8") || s.startsWith("BM") ||
        s.startsWith("RIFF") && s.substring(8, 12) == "WEBP"
    if (!connu) return if (e in setOf(".jpg", ".jpeg", ".png", ".gif", ".bmp", ".webp")) Controle(f, Sante.ABIME, "Ce n’est pas une image")
    else Controle(f, Sante.INCONNU)
    if (f.length() < 150_000_000) {
        val t = f.readBytes()
        val pb = when {
            s.startsWith("\u00ff\u00d8") -> if (jpegTermine(t)) null else "la fin de l’image manque"
            s.startsWith("\u0089PNG") -> pngComplet(t)
            s.startsWith("GIF8") -> if (gifComplet(t)) null else "la fin de l’image manque"
            s.startsWith("RIFF") -> if (u32le(t, 4) + 8 <= t.size + 1) null else "la fin de l’image manque"
            else -> if (u32le(t, 2).let { it == 0L || it <= t.size }) null else "la fin de l’image manque"
        }
        if (pb != null) return Controle(f, Sante.ABIME, "Image incomplète : $pb")
        if (s.startsWith("\u00ff\u00d8") && jpegBrouille(t) == true) return Controle(f, Sante.ABIME, "Une partie de l’image est brouillée")
    }
    return dec.photo(f)?.let { Controle(f, Sante.ABIME, it) } ?: Controle(f, Sante.OK)
}

/** Fichiers à boîtes (MP4, MOV, HEIC) : chaque boîte annonce sa taille, une copie coupée est plus courte. */
private fun boitesCompletes(f: File): String? {
    RandomAccessFile(f, "r").use { r ->
        var p = 0L
        val fin = r.length()
        var index = false
        while (p + 8 <= fin) {
            r.seek(p)
            var t = r.readInt().toLong() and 0xFFFFFFFFL
            val b = ByteArray(4).also { r.readFully(it) }
            val type = String(b, Charsets.ISO_8859_1)
            if (type == "moov" || type == "meta" || type == "moof") index = true
            if (t == 1L) { if (p + 16 > fin) break; t = r.readLong() }
            if (t == 0L) return if (index) null else "Fichier illisible : son index est absent"
            if (t < 8 || b.any { it in 0..31 }) return if (index) null else "Fichier illisible : son en-tête est abîmé"
            if (p + t > fin) return "Fichier incomplet : la fin manque"
            p += t
        }
        return if (index) null else "Fichier illisible : son index est absent"
    }
}

private fun film(f: File, dec: Decodeur, video: Boolean): Controle {
    val t = ByteArray(12)
    val n = f.inputStream().use { it.read(t) }
    if (n < 12) return Controle(f, Sante.ABIME, "Fichier trop court")
    val s = String(t, Charsets.ISO_8859_1)
    if (s.substring(4, 8) in setOf("ftyp", "moov", "mdat", "wide", "free")) boitesCompletes(f)?.let { return Controle(f, Sante.ABIME, it) }
    if (s.startsWith("RIFF") && u32le(t, 4).let { it in 1 until 0xFFFFFFFFL && it + 8 > f.length() + 1 })
        return Controle(f, Sante.DOUTE, "Plus court qu’annoncé : fichier peut-être incomplet")
    val pb = dec.film(f, video) ?: return Controle(f, Sante.OK)
    // certains formats anciens ne sont simplement pas lus par le téléphone
    return if (extension(f.name) in setOf(".mp4", ".mov", ".m4v", ".3gp", ".mp3", ".m4a")) Controle(f, Sante.DOUTE, pb)
    else Controle(f, Sante.INCONNU)
}

private fun archive(f: File): Controle {
    try {
        ZipFile(f).use { z ->
            val b = ByteArray(65536)
            for (e in z.entries()) {
                if (e.isDirectory) continue
                val c = CRC32()
                try {
                    z.getInputStream(e).use { s -> while (true) { val n = s.read(b); if (n < 0) break; c.update(b, 0, n) } }
                } catch (x: IOException) {
                    if (x.message?.contains("encrypted") == true) return Controle(f, Sante.INCONNU)
                    return Controle(f, Sante.ABIME, "Élément abîmé : ${e.name}")
                }
                if (e.crc >= 0 && c.value != e.crc) return Controle(f, Sante.ABIME, "Élément abîmé : ${e.name}")
            }
        }
        return Controle(f, Sante.OK)
    } catch (x: Exception) {
        val t = ByteArray(4)
        f.inputStream().use { it.read(t) }
        if (t.contentEquals(byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())) || x.message?.contains("encrypted") == true)
            return Controle(f, Sante.INCONNU)
        return Controle(f, Sante.ABIME, "Le document ou l’archive ne s’ouvre pas")
    }
}

private fun pdf(f: File): Controle = RandomAccessFile(f, "r").use { r ->
    val a = ByteArray(minOf(1024, r.length()).toInt()).also { r.readFully(it) }
    r.seek(maxOf(0, r.length() - 65536))
    val b = ByteArray((r.length() - r.filePointer).toInt()).also { r.readFully(it) }
    when {
        "%PDF-" !in String(a, Charsets.ISO_8859_1) -> Controle(f, Sante.ABIME, "Ce n’est pas un PDF")
        "%%EOF" !in String(b, Charsets.ISO_8859_1) -> Controle(f, Sante.DOUTE, "La fin du PDF manque")
        else -> Controle(f, Sante.OK)
    }
}

fun verifier(f: File, dec: Decodeur): Controle {
    val e = extension(f.name)
    return try {
        when {
            f.length() == 0L -> Controle(f, Sante.ABIME, "Fichier vide")
            e in PHOTOS -> photo(f, dec)
            e in VIDEOS || e in AUDIOS -> film(f, dec, e in VIDEOS)
            e in ARCHIVES -> archive(f)
            e == ".pdf" -> pdf(f)
            else -> { f.inputStream().use { it.read() }; Controle(f, Sante.INCONNU) }
        }
    } catch (x: IOException) {
        Controle(f, Sante.ABIME, "Lecture impossible")
    }
}

/** Tous les contrôles ; les fichiers abîmés d'abord. */
fun chercherAbimes(racine: File, dec: Decodeur, progression: Progression, stop: Stop): List<Controle> {
    progression("Recherche des fichiers", 0, 0)
    return enParallele(lister(racine, true, stop), "Contrôle des fichiers", progression, stop) { verifier(it, dec) }
        .sortedWith(compareBy({ it.sante != Sante.ABIME }, { it.fichier.path }))
}

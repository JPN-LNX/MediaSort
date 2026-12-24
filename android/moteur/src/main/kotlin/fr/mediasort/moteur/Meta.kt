package fr.mediasort.moteur

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.CRC32

/**
 * Lecture et écriture des dates internes des photos et vidéos, sans bibliothèque externe.
 *
 * Quand la date existe déjà dans le fichier, seuls ses quelques octets sont remplacés : ni l'image ni les autres
 * informations ne bougent, et l'annulation n'a besoin que des anciens octets.
 */
enum class Format { JPEG, PNG, WEBP, TIFF, BRUT, HEIF, FILM, AUTRE }

enum class Champ { ORIGINE, NUMERISATION, XMP_ORIGINE, XMP_NUMERISATION, IPTC_DATE, IPTC_HEURE, FILM_TEMPS, FILM_TEXTE }

/** Emplacement d'une date dans le fichier. */
class Zone(val champ: Champ, val pos: Long, val taille: Int, val texte: String = "")

/** Bloc protégé par une somme de contrôle (PNG) : elle est recalculée après modification. */
class Bloc(val pos: Long, val taille: Int)

class Octets(val pos: Long, val avant: ByteArray, val apres: ByteArray)

class Meta {
    var format = Format.AUTRE
    var origine: LocalDateTime? = null
    var creationApple: LocalDateTime? = null
    var numerisation: LocalDateTime? = null
    var filmCreation: LocalDateTime? = null
    var xmpOrigine: LocalDateTime? = null
    var xmpNumerisation: LocalDateTime? = null
    var marque = ""
    var modele = ""
    var orientation = 1
    var gps: Pair<Double, Double>? = null
    var duree = 0.0
    val zones = ArrayList<Zone>()
    val blocs = ArrayList<Bloc>()
    internal var tiffPos = -1L
    internal var tiffTaille = 0

    val secondaire get() = numerisation ?: xmpNumerisation ?: filmCreation
    val prise get() = origine ?: xmpOrigine ?: creationApple ?: secondaire
    val appareil: String
        get() = if (modele.lowercase().contains(marque.substringBefore(' ').lowercase())) modele
        else "$marque $modele".trim()

    private fun a(c: Champ) = zones.any { it.champ == c }

    /** La date de prise de vue peut-elle être inscrite dans ce fichier ? */
    val ecrivable
        get() = when (format) {
            Format.JPEG, Format.PNG, Format.WEBP, Format.TIFF -> true
            Format.BRUT, Format.HEIF -> a(Champ.ORIGINE)
            Format.FILM -> a(Champ.FILM_TEMPS)
            Format.AUTRE -> false
        }
}

private val RE_EXIF = Regex("^\\s*([0-9]{4})[:\\-]([0-9]{2})[:\\-]([0-9]{2})[ T]([0-9]{2}):([0-9]{2}):?\\s?([0-9]{0,2})")
private val RE_XMP = Regex(
    "(exif:DateTimeOriginal|photoshop:DateCreated|xmp:CreateDate|exif:DateTimeDigitized)\\s*(?:=\\s*[\"']|>)\\s*" +
        "([0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}(?::[0-9]{2})?)"
)
private val RE_ISO6709 = Regex("^([+\\-][0-9.]+)([+\\-][0-9.]+)")
private val F_EXIF = DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss")
private val F_ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")
private const val EPOQUE_1904 = 2082844800L

fun lireDateExif(v: String): LocalDateTime? {
    val g = RE_EXIF.find(v)?.groupValues ?: return null
    val d = try {
        LocalDateTime.of(g[1].toInt(), g[2].toInt(), g[3].toInt(), g[4].toInt(), g[5].toInt(), g[6].ifEmpty { "0" }.toInt())
    } catch (_: DateTimeException) {
        return null
    }
    return d.takeUnless(::dateZero)
}

/** Valeurs « zéro » des formats vidéo et Unix. */
private fun dateZero(d: LocalDateTime) = d.year in 1..1904 && d.year >= 1903 || d.year == 0 ||
    d.toLocalDate() == LocalDate.of(1970, 1, 1) || d.toLocalDate() == LocalDate.of(1969, 12, 31)

/** Lecture par petits morceaux, avec un tampon. */
private class Lecteur(f: File) : Closeable {
    private val r = RandomAccessFile(f, "r")
    val taille = r.length()
    private val tampon = ByteArray(32768)
    private var debut = -1L
    private var n = 0

    fun u8(p: Long): Int {
        if (debut < 0 || p < debut || p >= debut + n) {
            if (p < 0 || p >= taille) throw IOException("fin du fichier")
            r.seek(p)
            debut = p
            n = 0
            while (n < tampon.size) {
                val k = r.read(tampon, n, tampon.size - n)
                if (k <= 0) break
                n += k
            }
            if (n == 0) throw IOException("fin du fichier")
        }
        return tampon[(p - debut).toInt()].toInt() and 255
    }

    fun be(p: Long, k: Int): Long = (0 until k).fold(0L) { a, i -> a shl 8 or u8(p + i).toLong() }
    fun le(p: Long, k: Int): Long = (k - 1 downTo 0).fold(0L) { a, i -> a shl 8 or u8(p + i).toLong() }
    fun octets(p: Long, k: Int) = ByteArray(k) { u8(p + it).toByte() }
    fun texte(p: Long, k: Int): String {
        val m = minOf(k.toLong(), taille - p).toInt().coerceAtLeast(0)
        return String(octets(p, m), Charsets.ISO_8859_1)
    }

    override fun close() = r.close()
}

fun lireMeta(f: File): Meta {
    val m = Meta()
    Lecteur(f).use { l ->
        if (l.taille < 12) return m
        val tete = l.texte(0, 12)
        try {
            when {
                tete.startsWith("\u00ff\u00d8\u00ff") -> { m.format = Format.JPEG; jpeg(l, 0, m) }
                tete.startsWith("\u0089PNG") -> { m.format = Format.PNG; png(l, m) }
                tete.startsWith("RIFF") && tete.endsWith("WEBP") -> { m.format = Format.WEBP; webp(l, m) }
                tete.startsWith("II*\u0000") || tete.startsWith("MM\u0000*") -> {
                    m.format = if (extension(f.name) in setOf(".tif", ".tiff")) Format.TIFF else Format.BRUT
                    m.tiffPos = 0
                    tiff(l, 0, m)
                }
                tete.startsWith("IIRO") || tete.startsWith("IIRS") || tete.startsWith("MMOR") || tete.startsWith("IIU\u0000") -> {
                    m.format = Format.BRUT
                    tiff(l, 0, m)
                }
                tete.startsWith("FUJIFILM") -> { m.format = Format.BRUT; jpeg(l, l.be(84, 4), m) }
                tete.substring(4, 8) == "ftyp" && tete.substring(8, 12) == "crx " -> { m.format = Format.BRUT; cr3(l, m) }
                tete.substring(4, 8) == "ftyp" && tete.substring(8, 12) in HEIF -> { m.format = Format.HEIF; heif(l, m) }
                tete.substring(4, 8) in setOf("ftyp", "moov", "mdat", "wide", "free", "skip") -> {
                    m.format = Format.FILM
                    film(l, m)
                }
            }
        } catch (_: IOException) {
            // fichier coupé : on garde ce qui a pu être lu
        }
    }
    return m
}

private val HEIF = setOf("heic", "heix", "heim", "heis", "hevc", "hevx", "mif1", "msf1", "avif", "avis")

// ------------------------------------------------------------- photos

private fun jpeg(l: Lecteur, debut: Long, m: Meta) {
    var p = debut + 2
    var exif = false
    while (p + 4 <= l.taille && l.u8(p) == 0xFF) {
        val c = l.u8(p + 1)
        if (c == 0xFF) { p++; continue }
        if (c == 0xDA || c == 0xD9) return
        val t = l.be(p + 2, 2).toInt()
        when (c) {
            0xE1 -> {
                val d = l.texte(p + 4, 29)
                if (!exif && d.startsWith("Exif\u0000\u0000")) {
                    exif = true
                    m.tiffPos = p + 10
                    m.tiffTaille = t - 8
                    essayer { tiff(l, p + 10, m) }
                } else if (d.startsWith("http://ns.adobe.com/xap/1.0/")) xmp(l, p + 33, t - 31, m)
            }
            0xED -> if (l.texte(p + 4, 13) == "Photoshop 3.0") iptc(l, p + 4, t - 2, m)
        }
        p += 2 + t
    }
}

/** Un bloc abîmé ne doit pas empêcher de lire les suivants. */
private inline fun essayer(f: () -> Unit) {
    try { f() } catch (_: IOException) { }
}

private fun png(l: Lecteur, m: Meta) {
    var p = 8L
    while (p + 12 <= l.taille) {
        val t = l.be(p, 4).toInt()
        if (t < 0) return
        when (l.texte(p + 4, 4)) {
            "eXIf" -> {
                m.tiffPos = p + 8
                m.tiffTaille = t
                m.blocs += Bloc(p + 4, t + 4)
                essayer { tiff(l, p + 8, m) }
            }
            "iTXt" -> if (t in 23..2_000_000 && l.texte(p + 8, 17) == "XML:com.adobe.xmp" && l.u8(p + 26) == 0) {
                m.blocs += Bloc(p + 4, t + 4)
                xmp(l, p + 8, t, m)
            }
            "IEND" -> return
        }
        p += 12 + t
    }
}

private fun webp(l: Lecteur, m: Meta) {
    var p = 12L
    while (p + 8 <= l.taille) {
        val t = l.le(p + 4, 4)
        when (l.texte(p, 4)) {
            "EXIF" -> {
                val saut = if (l.texte(p + 8, 6) == "Exif\u0000\u0000") 6 else 0
                m.tiffPos = p + 8 + saut
                m.tiffTaille = t.toInt() - saut
                essayer { tiff(l, m.tiffPos, m) }
            }
            "XMP " -> xmp(l, p + 8, t.toInt(), m)
        }
        p += 8 + t + (t and 1)
    }
}

private fun tiff(l: Lecteur, base: Long, m: Meta) {
    val petit = when (l.texte(base, 2)) { "II" -> true; "MM" -> false; else -> return }
    fun n(p: Long, k: Int) = if (petit) l.le(p, k) else l.be(p, k)
    fun ifd(o: Long, voir: (tag: Int, type: Int, nb: Long, val_: Long) -> Unit) {
        if (o <= 0) return
        val k = n(base + o, 2).toInt()
        for (i in 0 until k) {
            val e = base + o + 2 + 12 * i
            val type = n(e + 2, 2).toInt()
            val nb = n(e + 4, 4)
            val t = nb * when (type) { 3, 8 -> 2; 4, 9, 11, 13 -> 4; 5, 10, 12 -> 8; else -> 1 }
            voir(n(e, 2).toInt(), type, nb, if (t <= 4) e + 8 else base + n(e + 8, 4))
        }
    }
    fun chaine(p: Long, nb: Long) = l.texte(p, nb.coerceAtMost(256).toInt()).substringBefore('\u0000').trim()
    fun rat(p: Long): Double { val b = n(p + 4, 4); return if (b == 0L) 0.0 else n(p, 4).toDouble() / b }
    fun date(c: Champ, p: Long, nb: Long): LocalDateTime? {
        if (nb < 19) return null
        m.zones += Zone(c, p, 19)
        return lireDateExif(l.texte(p, 19))
    }
    var exif = 0L
    var gps = 0L
    fun exif(tag: Int, nb: Long, p: Long) {
        when (tag) {
            0x9003 -> m.origine = date(Champ.ORIGINE, p, nb)
            0x9004 -> m.numerisation = date(Champ.NUMERISATION, p, nb)
        }
    }
    ifd(n(base + 4, 4)) { tag, type, nb, p ->
        when (tag) {
            0x010F -> m.marque = chaine(p, nb)
            0x0110 -> m.modele = chaine(p, nb)
            0x0112 -> m.orientation = n(p, 2).toInt()
            0x8769 -> exif = n(p, 4)
            0x8825 -> gps = n(p, 4)
            else -> if (type == 2) exif(tag, nb, p)
        }
    }
    if (exif > 0) ifd(exif) { tag, _, nb, p -> exif(tag, nb, p) }
    if (gps > 0) essayer { lireGps(::rat, ::chaine, m) { v -> ifd(gps) { tag, _, nb, p -> v(tag, nb, p) } } }
}

private fun lireGps(
    rat: (Long) -> Double, chaine: (Long, Long) -> String, m: Meta, ifd: ((Int, Long, Long) -> Unit) -> Unit
) {
    var ns = ""
    var eo = ""
    var la: Double? = null
    var lo: Double? = null
    fun dms(p: Long, nb: Long) = (0 until nb.coerceAtMost(3)).sumOf { rat(p + 8 * it) / (if (it == 0L) 1.0 else if (it == 1L) 60.0 else 3600.0) }
    ifd { tag, nb, p ->
        when (tag) {
            1 -> ns = chaine(p, nb)
            2 -> la = dms(p, nb)
            3 -> eo = chaine(p, nb)
            4 -> lo = dms(p, nb)
        }
    }
    position(m, (la ?: return) * (if (ns.startsWith("S", true)) -1 else 1), (lo ?: return) * (if (eo.startsWith("W", true)) -1 else 1))
}

/** 0,0 : valeur écrite par les appareils qui n'ont pas trouvé leur position. */
private fun position(m: Meta, la: Double, lo: Double) {
    if (Math.abs(la) <= 90 && Math.abs(lo) <= 180 && (Math.abs(la) > 1e-4 || Math.abs(lo) > 1e-4)) m.gps = la to lo
}

private fun xmp(l: Lecteur, p: Long, t: Int, m: Meta) {
    if (t !in 1..2_000_000) return
    for (x in RE_XMP.findAll(l.texte(p, t))) {
        val v = x.groups[2]!!
        val orig = x.groupValues[1] == "exif:DateTimeOriginal" || x.groupValues[1] == "photoshop:DateCreated"
        m.zones += Zone(if (orig) Champ.XMP_ORIGINE else Champ.XMP_NUMERISATION, p + v.range.first, v.value.length, v.value)
        val d = lireDateExif(v.value)
        if (x.groupValues[1] == "exif:DateTimeOriginal") m.xmpOrigine = d
        if (x.groupValues[1] == "xmp:CreateDate") m.xmpNumerisation = d
    }
}

private fun iptc(l: Lecteur, p: Long, t: Int, m: Meta) {
    val s = l.texte(p, t)
    s.indexOf("\u001c\u0002\u0037\u0000\u0008").let { i ->
        if (i >= 0 && i + 13 <= s.length && s.substring(i + 5, i + 13).all { it in '0'..'9' })
            m.zones += Zone(Champ.IPTC_DATE, p + i + 5, 8)
    }
    s.indexOf("\u001c\u0002\u003c\u0000\u000b").let { i ->
        if (i >= 0 && i + 11 <= s.length && s.substring(i + 5, i + 11).all { it in '0'..'9' })
            m.zones += Zone(Champ.IPTC_HEURE, p + i + 5, 6)
    }
}

// ------------------------------------------------------------- formats à boîtes (HEIC, CR3, MP4, MOV)

private class Boite(val type: String, val debut: Long, val fin: Long)

private fun boites(l: Lecteur, a: Long, b: Long): List<Boite> {
    val r = ArrayList<Boite>()
    var p = a
    while (p + 8 <= b && r.size < 5000) {
        var t = l.be(p, 4)
        var e = 8
        if (t == 1L) { t = l.be(p + 8, 8); e = 16 }
        if (t == 0L) t = b - p
        if (t < e) break
        r += Boite(l.texte(p + 4, 4), p + e, minOf(p + t, b))
        p += t
    }
    return r
}

private fun heif(l: Lecteur, m: Meta) {
    val meta = boites(l, 0, l.taille).find { it.type == "meta" } ?: return
    val dans = boites(l, meta.debut + 4, meta.fin)
    val iinf = dans.find { it.type == "iinf" } ?: return
    val iloc = dans.find { it.type == "iloc" } ?: return
    var id = -1L
    val v0 = l.u8(iinf.debut)
    for (x in boites(l, iinf.debut + (if (v0 == 0) 6 else 8), iinf.fin)) {
        if (x.type != "infe") continue
        val v = l.u8(x.debut)
        if (v < 2) continue
        val large = if (v == 2) 2 else 4
        if (l.texte(x.debut + 4 + large + 2, 4) == "Exif") { id = l.be(x.debut + 4, large); break }
    }
    if (id < 0) return
    val v = l.u8(iloc.debut)
    var p = iloc.debut + 4
    val tOff = l.u8(p) shr 4
    val tLon = l.u8(p) and 15
    val tBase = l.u8(p + 1) shr 4
    val tIdx = if (v == 0) 0 else l.u8(p + 1) and 15
    p += 2
    val nb = l.be(p, if (v < 2) 2 else 4)
    p += if (v < 2) 2 else 4
    for (i in 0 until nb) {
        val item = l.be(p, if (v < 2) 2 else 4)
        p += if (v < 2) 2 else 4
        var methode = 0
        if (v > 0) { methode = l.u8(p + 1) and 15; p += 2 }
        p += 2
        val base = l.be(p, tBase)
        p += tBase
        val k = l.be(p, 2)
        p += 2
        if (item == id && k > 0) {
            var o = base + l.be(p + tIdx, tOff)
            if (methode == 1) o += (dans.find { it.type == "idat" } ?: return).debut
            else if (methode != 0) return
            tiff(l, o + 4 + l.be(o, 4), m)
            return
        }
        p += k * (tIdx + tOff + tLon)
    }
}

private fun cr3(l: Lecteur, m: Meta) {
    val moov = boites(l, 0, l.taille).find { it.type == "moov" } ?: return
    for (u in boites(l, moov.debut, moov.fin).filter { it.type == "uuid" })
        for (x in boites(l, u.debut + 16, u.fin)) when (x.type) {
            "CMT1" -> tiff(l, x.debut, m)
            "CMT2" -> {     // le premier répertoire est ici celui des données de prise de vue
                val (ma, mo, o) = Triple(m.marque, m.modele, m.orientation)
                tiff(l, x.debut, m)
                m.marque = ma; m.modele = mo; m.orientation = o
            }
        }
}

private fun film(l: Lecteur, m: Meta) {
    val moov = boites(l, 0, l.taille).find { it.type == "moov" } ?: return
    val zone = ZoneId.systemDefault()
    fun temps(b: Boite): LocalDateTime? {
        val k = if (l.u8(b.debut) == 1) 8 else 4
        m.zones += Zone(Champ.FILM_TEMPS, b.debut + 4, k)
        val s = l.be(b.debut + 4, k)
        if (s <= 0 || s > 1L shl 34) return null
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(s - EPOQUE_1904), zone).takeUnless(::dateZero)
    }
    fun texteDate(p: Long, t: Int) {
        val v = l.texte(p, t)
        val d = lireDateExif(v) ?: return
        if (v.length < 19) return
        m.zones += Zone(Champ.FILM_TEXTE, p, v.length, v)
        // « 2017-07-01T10:00:00Z » : heure universelle ; avec un décalage (+0200) c'est déjà l'heure locale
        val local = if (v.trimEnd('\u0000').endsWith("Z")) d.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDateTime() else d
        if (m.creationApple == null) m.creationApple = local
    }
    fun lieu(t: String) = RE_ISO6709.find(t)?.let { g ->
        position(m, g.groupValues[1].toDoubleOrNull() ?: return@let, g.groupValues[2].toDoubleOrNull() ?: return@let)
    }
    fun cles(b: Boite) {
        // la boîte « meta » a 4 octets d'en-tête en MP4 et aucun en MOV
        val saut = if (l.texte(b.debut + 4, 4) == "hdlr") 0 else 4
        val d = boites(l, b.debut + saut, b.fin)
        val keys = d.find { it.type == "keys" } ?: return
        val noms = boites(l, keys.debut + 8, keys.fin).map { l.texte(it.debut, (it.fin - it.debut).toInt().coerceAtMost(200)) }
        for (x in boites(l, (d.find { it.type == "ilst" } ?: return).debut, d.find { it.type == "ilst" }!!.fin)) {
            val nom = noms.getOrNull(x.type.fold(0) { a, c -> a shl 8 or c.code } - 1) ?: continue
            val v = boites(l, x.debut, x.fin).find { it.type == "data" } ?: continue
            val t = (v.fin - v.debut - 8).toInt().coerceIn(0, 300)
            when (nom) {
                "com.apple.quicktime.creationdate" -> texteDate(v.debut + 8, t)
                "com.apple.quicktime.make" -> m.marque = l.texte(v.debut + 8, t)
                "com.apple.quicktime.model" -> m.modele = l.texte(v.debut + 8, t)
                "com.apple.quicktime.location.ISO6709" -> lieu(l.texte(v.debut + 8, t))
            }
        }
    }
    var media: LocalDateTime? = null
    for (b in boites(l, moov.debut, moov.fin)) when (b.type) {
        "mvhd" -> {
            m.filmCreation = temps(b)
            val v1 = l.u8(b.debut) == 1
            val q = b.debut + 4 + (if (v1) 16 else 8)
            val ech = l.be(q, 4)
            val dur = l.be(q + 4, if (v1) 8 else 4)
            if (ech > 0 && dur in 1 until 0xFFFFFFFFL) m.duree = dur.toDouble() / ech
        }
        "trak" -> for (x in boites(l, b.debut, b.fin)) when (x.type) {
            "tkhd" -> temps(x)
            "mdia" -> boites(l, x.debut, x.fin).filter { it.type == "mdhd" }.forEach { media = media ?: temps(it) ?: media }
        }
        "udta" -> for (x in boites(l, b.debut, b.fin)) when (x.type) {
            "\u00a9day" -> texteDate(x.debut + 4, l.be(x.debut, 2).toInt())
            "\u00a9xyz" -> lieu(l.texte(x.debut + 4, l.be(x.debut, 2).toInt()))
            "\u00a9mak" -> m.marque = l.texte(x.debut + 4, l.be(x.debut, 2).toInt()).trim('\u0000')
            "\u00a9mod" -> m.modele = l.texte(x.debut + 4, l.be(x.debut, 2).toInt()).trim('\u0000')
        }
        "meta" -> essayer { cles(b) }
    }
    if (m.filmCreation == null) m.filmCreation = media
}

// ------------------------------------------------------------- écriture

private fun nouvelleValeur(z: Zone, d: LocalDateTime, scan: Boolean): ByteArray? = when (z.champ) {
    Champ.ORIGINE -> d.format(F_EXIF).toByteArray()
    Champ.NUMERISATION -> if (scan) null else d.format(F_EXIF).toByteArray()
    Champ.XMP_ORIGINE -> d.format(F_ISO).take(z.taille).toByteArray()
    Champ.XMP_NUMERISATION -> if (scan) null else d.format(F_ISO).take(z.taille).toByteArray()
    Champ.IPTC_DATE -> d.format(DateTimeFormatter.BASIC_ISO_DATE).toByteArray()
    Champ.IPTC_HEURE -> d.format(DateTimeFormatter.ofPattern("HHmmss")).toByteArray()
    Champ.FILM_TEMPS -> {
        val s = d.atZone(ZoneId.systemDefault()).toEpochSecond() + EPOQUE_1904
        if (s <= 0 || z.taille == 4 && s > 0xFFFFFFFFL) throw IOException("date hors limites pour une vidéo")
        ByteArray(z.taille) { (s ushr 8 * (z.taille - 1 - it)).toByte() }
    }
    Champ.FILM_TEXTE -> {
        val utc = z.texte.trimEnd('\u0000').endsWith("Z")
        val ici = d.atZone(ZoneId.systemDefault())
        val sep = z.texte.substring(10, 11)
        val t = StringBuilder(z.texte)
        t.replace(0, 19, (if (utc) ici.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime() else d).format(F_ISO).replace("T", sep))
        Regex("[+\\-][0-9]{2}:?[0-9]{2}").find(z.texte, 19)?.let { x ->
            val o = ici.offset.totalSeconds
            val s = (if (o < 0) "-" else "+") + "%02d".format(Math.abs(o) / 3600) + (if (':' in x.value) ":" else "") + "%02d".format(Math.abs(o) / 60 % 60)
            t.replace(x.range.first, x.range.last + 1, s)
        }
        t.toString().toByteArray(Charsets.ISO_8859_1)
    }
}

/**
 * Octets à remplacer pour inscrire [d], ou null si la date doit être ajoutée au fichier.
 * Une photo numérisée garde la date du scan comme date secondaire.
 */
fun preparerOctets(f: File, m: Meta, d: LocalDateTime, scan: Boolean): List<Octets>? {
    if (m.format != Format.FILM) {
        if (m.zones.none { it.champ == Champ.ORIGINE } || scan && m.numerisation == null && m.format in AJOUTABLES) return null
    }
    val r = ArrayList<Octets>()
    RandomAccessFile(f, "r").use { x ->
        fun lire(p: Long, k: Int) = ByteArray(k).also { x.seek(p); x.readFully(it) }
        for (z in m.zones) nouvelleValeur(z, d, scan)?.let { n -> r += Octets(z.pos, lire(z.pos, n.size), n) }
        for (b in m.blocs) {
            val t = lire(b.pos, b.taille)
            var touche = false
            for (o in r) if (o.pos >= b.pos && o.pos < b.pos + b.taille) {
                o.apres.copyInto(t, (o.pos - b.pos).toInt())
                touche = true
            }
            if (touche) r += Octets(b.pos + b.taille, lire(b.pos + b.taille, 4), crc(t))
        }
    }
    return r.filter { !it.avant.contentEquals(it.apres) }
}

val AJOUTABLES = setOf(Format.JPEG, Format.PNG, Format.WEBP, Format.TIFF)

private fun crc(t: ByteArray): ByteArray = be32(CRC32().apply { update(t) }.value.toInt())
private fun be32(v: Int) = ByteArray(4) { (v ushr 24 - 8 * it).toByte() }
private fun le32(v: Int) = ByteArray(4) { (v ushr 8 * it).toByte() }

/** Écrit dans [sortie] une copie de [f] à laquelle la date est ajoutée. [ancienne] : date de numérisation à garder. */
fun ajouterDate(f: File, m: Meta, d: LocalDateTime, scan: Boolean, ancienne: LocalDateTime?, sortie: File) {
    if (f.length() > 200_000_000) throw IOException("fichier trop gros pour être complété")
    // les dates déjà présentes ailleurs dans le fichier (XMP, IPTC) sont d'abord mises à jour
    val t = f.readBytes()
    for (z in m.zones) nouvelleValeur(z, d, scan)?.copyInto(t, z.pos.toInt())
    for (b in m.blocs) crc(t.copyOfRange(b.pos.toInt(), b.pos.toInt() + b.taille)).copyInto(t, b.pos.toInt() + b.taille)
    val champs = sortedMapOf(0x9003 to d.format(F_EXIF))
    if (!scan) champs[0x9004] = d.format(F_EXIF)
    else if (m.numerisation == null && ancienne != null) champs[0x9004] = ancienne.format(F_EXIF)
    ecrireExif(t, m, sortie) { completerTiff(it, champs) }
}

/** Écrit dans [sortie] une copie de [f] à laquelle la position est ajoutée. */
fun ajouterPosition(f: File, m: Meta, la: Double, lo: Double, sortie: File) {
    if (f.length() > 200_000_000) throw IOException("fichier trop gros pour être complété")
    ecrireExif(f.readBytes(), m, sortie) { completerTiff(it, emptyMap(), la to lo) }
}

/** Remplace ou ajoute le bloc Exif du fichier [t]. */
private fun ecrireExif(t: ByteArray, m: Meta, sortie: File, completer: (ByteArray?) -> ByteArray) {
    val ancien = when {
        m.tiffPos < 0 -> null
        m.format == Format.TIFF -> t
        else -> t.copyOfRange(m.tiffPos.toInt(), m.tiffPos.toInt() + m.tiffTaille)
    }
    val neuf = completer(ancien)
    val s = ByteArrayOutputStream(t.size + 1024)
    when (m.format) {
        Format.TIFF -> s.write(neuf)
        Format.JPEG -> {
            if (neuf.size + 8 > 65535) throw IOException("pas de place dans les informations de ce fichier")
            val seg = byteArrayOf(-1, 0xE1.toByte(), ((neuf.size + 8) shr 8).toByte(), (neuf.size + 8).toByte()) +
                "Exif\u0000\u0000".toByteArray() + neuf
            val (a, b) = if (ancien != null) (m.tiffPos.toInt() - 10) to (m.tiffPos.toInt() + m.tiffTaille) else {
                // après l'en-tête JFIF s'il existe
                val p = if (t[3] == 0xE0.toByte()) 4 + ((t[4].toInt() and 255) shl 8 or (t[5].toInt() and 255)) else 2
                p to p
            }
            s.write(t, 0, a); s.write(seg); s.write(t, b, t.size - b)
        }
        Format.PNG -> {
            val corps = "eXIf".toByteArray() + neuf
            val (a, b) = if (ancien != null) (m.tiffPos.toInt() - 8) to (m.tiffPos.toInt() + m.tiffTaille + 4) else 33 to 33
            s.write(t, 0, a); s.write(be32(neuf.size)); s.write(corps); s.write(crc(corps)); s.write(t, b, t.size - b)
        }
        Format.WEBP -> ecrireWebp(t, neuf, s)
        else -> throw IOException("ce format n’accepte pas d’information ajoutée")
    }
    sortie.outputStream().use { s.writeTo(it); it.fd.sync() }
}

private fun ecrireWebp(t: ByteArray, exif: ByteArray, s: ByteArrayOutputStream) {
    fun u(p: Int) = t[p].toInt() and 255
    val corps = ByteArrayOutputStream()
    var p = 12
    var x: ByteArray? = null
    while (p + 8 <= t.size) {
        val n = u(p + 4) or (u(p + 5) shl 8) or (u(p + 6) shl 16) or (u(p + 7) shl 24)
        val fin = minOf(t.size, p + 8 + n + (n and 1))
        when (String(t, p, 4, Charsets.ISO_8859_1)) {
            "VP8X" -> x = t.copyOfRange(p, fin)
            "EXIF" -> {}
            else -> corps.write(t, p, fin - p)
        }
        if (n < 0) throw IOException("fichier WebP abîmé")
        p = fin
    }
    if (x == null) {
        val (l, h, alpha) = when (String(t, 12, 4, Charsets.ISO_8859_1)) {
            "VP8 " -> Triple(u(26) or (u(27) and 63 shl 8), u(28) or (u(29) and 63 shl 8), false)
            "VP8L" -> {
                val b = u(21) or (u(22) shl 8) or (u(23) shl 16) or (u(24) shl 24)
                Triple((b and 0x3FFF) + 1, (b ushr 14 and 0x3FFF) + 1, b ushr 28 and 1 == 1)
            }
            else -> throw IOException("fichier WebP inconnu")
        }
        x = "VP8X".toByteArray() + le32(10) + byteArrayOf(if (alpha) 16 else 0, 0, 0, 0) + le32(l - 1).copyOf(3) + le32(h - 1).copyOf(3)
    }
    x[8] = (x[8].toInt() or 8).toByte()
    val e = "EXIF".toByteArray() + le32(exif.size) + exif + ByteArray(exif.size and 1)
    s.write("RIFF".toByteArray()); s.write(le32(4 + x.size + corps.size() + e.size)); s.write("WEBP".toByteArray())
    s.write(x); corps.writeTo(s); s.write(e)
}

/**
 * Ajoute des dates ou une position à un bloc Exif sans déplacer ce qui existe : les répertoires complétés sont recopiés à la fin,
 * et seuls les renvois vers eux changent.
 */
internal fun completerTiff(ancien: ByteArray?, champs: Map<Int, String>, position: Pair<Double, Double>? = null): ByteArray {
    var t = ancien ?: byteArrayOf(0x4D, 0x4D, 0, 42, 0, 0, 0, 8, 0, 0, 0, 0, 0, 0)
    if (t.size < 8) throw IOException("bloc Exif abîmé")
    val petit = t[0] == 0x49.toByte()
    fun lire(p: Int, k: Int): Int {
        if (p < 0 || p + k > t.size) throw IOException("bloc Exif abîmé")
        return (0 until k).fold(0) { a, i -> a or ((t[p + i].toInt() and 255) shl 8 * (if (petit) i else k - 1 - i)) }
    }
    fun ecrire(v: Int, k: Int) = ByteArray(k) { (v ushr 8 * (if (petit) it else k - 1 - it)).toByte() }
    fun entrees(o: Int): MutableMap<Int, ByteArray> {
        val r = sortedMapOf<Int, ByteArray>()
        if (o > 0) for (i in 0 until lire(o, 2)) (o + 2 + 12 * i).let { lire(it + 8, 4); r[lire(it, 2)] = t.copyOfRange(it, it + 12) }
        return r
    }
    /** Ajoute un répertoire en fin de bloc et renvoie sa position. */
    fun poser(e: Map<Int, ByteArray>, suite: Int): Int {
        if (t.size % 2 == 1) t += 0
        val o = t.size
        val s = ByteArrayOutputStream()
        s.write(ecrire(e.size, 2)); e.values.forEach(s::write); s.write(ecrire(suite, 4))
        t += s.toByteArray()
        return o
    }
    /** Complète le répertoire désigné par l'étiquette [lien] du répertoire principal, ou le crée. */
    fun completer(lien: Int, remplir: (MutableMap<Int, ByteArray>) -> Unit) {
        val o0 = lire(4, 4)
        val place = if (o0 > 0) (0 until lire(o0, 2)).map { o0 + 2 + 12 * it }.find { lire(it, 2) == lien } else null
        val o = place?.let { lire(it + 8, 4) } ?: 0
        val e = entrees(o)
        val suite = if (o > 0) lire(o + 2 + 12 * lire(o, 2), 4) else 0
        remplir(e)
        val neuf = poser(e, suite)
        if (place != null) return ecrire(neuf, 4).copyInto(t, place + 8).let {}
        val ifd0 = entrees(o0)
        ifd0[lien] = ecrire(lien, 2) + ecrire(4, 2) + ecrire(1, 4) + ecrire(neuf, 4)
        val n0 = poser(ifd0, if (o0 > 0) lire(o0 + 2 + 12 * lire(o0, 2), 4) else 0)
        ecrire(n0, 4).copyInto(t, 4)
    }
    /** Ajoute une valeur en fin de bloc et renvoie l'entrée qui la désigne. */
    fun valeur(tag: Int, type: Int, nb: Int, v: ByteArray): ByteArray {
        if (t.size % 2 == 1) t += 0
        val e = ecrire(tag, 2) + ecrire(type, 2) + ecrire(nb, 4) + ecrire(t.size, 4)
        t += v
        return e
    }
    if (champs.isNotEmpty()) completer(0x8769) { e ->
        if (e.isEmpty()) e[0x9000] = ecrire(0x9000, 2) + ecrire(7, 2) + ecrire(4, 4) + "0232".toByteArray()
        for ((tag, v) in champs) e[tag] = valeur(tag, 2, 20, v.toByteArray() + 0)
    }
    if (position != null) completer(0x8825) { e ->
        fun lettre(tag: Int, c: Char) = ecrire(tag, 2) + ecrire(2, 2) + ecrire(2, 4) + byteArrayOf(c.code.toByte(), 0, 0, 0)
        // degrés, minutes, secondes au dix-millième : moins d'un centimètre
        fun dms(tag: Int, x: Double): ByteArray {
            val s = Math.round(Math.abs(x) * 3600 * 10000)
            val v = listOf((s / 36_000_000).toInt() to 1, (s / 600_000 % 60).toInt() to 1, (s % 600_000).toInt() to 10000)
            return valeur(tag, 5, 3, v.fold(ByteArray(0)) { a, (n, d) -> a + ecrire(n, 4) + ecrire(d, 4) })
        }
        val (la, lo) = position
        if (0 !in e) e[0] = ecrire(0, 2) + ecrire(1, 2) + ecrire(4, 4) + byteArrayOf(2, 3, 0, 0)
        e[1] = lettre(1, if (la < 0) 'S' else 'N')
        e[2] = dms(2, la)
        e[3] = lettre(3, if (lo < 0) 'W' else 'E')
        e[4] = dms(4, lo)
    }
    return t
}

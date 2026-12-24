package fr.mediasort.moteur

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.Base64

/**
 * Lecture et écriture des tags de musique, sans bibliothèque externe : MP3 (ID3), FLAC, OGG et OPUS (Vorbis), M4A.
 * Seuls les champs changés sont réécrits. Les autres informations sont recopiées telles quelles, et le son ne bouge jamais.
 */
enum class Tag(val titre: String) {
    TITRE("Titre"), ARTISTE("Artiste"), ALBUM("Album"), ARTISTE_ALBUM("Artiste de l’album"), ANNEE("Année"), PISTE("Numéro de piste"), GENRE("Genre"),
    DISQUE("Numéro de disque"), COMPOSITEUR("Compositeur"), EDITEUR("Éditeur"), TEMPO("Tempo (battements par minute)"), COMPILATION("Compilation"),
    COMMENTAIRE("Commentaire"), PAROLES("Paroles")
}

/** « 3 » dans « 3/12 », et « 12 ». */
fun numeroDe(v: String) = v.substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 }
fun totalDe(v: String) = v.substringAfter('/', "").trim().toIntOrNull()?.takeIf { it > 0 }
fun surTotal(n: Int?, total: Int?) = if (n == null) "" else if (total == null) "$n" else "$n/$total"

typealias Tags = Map<Tag, String>

enum class Son { MP3, FLAC, OGG, M4A, AUTRE }

val MUSIQUES = TYPES.getValue("Musique et sons") - ".mid"
private const val MAX_TAGS = 64_000_000

/** Image d'un album. [type] suit la norme ID3, reprise par tous les formats : 3 est le devant de la pochette. */
class Pochette(val donnees: ByteArray, val type: Int = 3) {
    val png get() = donnees.size > 8 && donnees.u(0) == 0x89 && donnees.lettres(1, 3) == "PNG"
    val jpeg get() = donnees.size > 3 && donnees.u(0) == 0xFF && donnees.u(1) == 0xD8
    val mime get() = if (png) "image/png" else "image/jpeg"
}

/** Change la pochette, ou l'efface si [neuve] est vide. */
class ChoixPochette(val neuve: Pochette?)

private const val DEVANT = 3

/** La pochette à montrer : le devant, sinon la première image. */
private fun List<Pochette>.principale() = find { it.type == DEVANT } ?: firstOrNull()

/** Effacer retire toutes les images. Remplacer garde celles du livret, du dos ou de l'artiste. */
private fun retirer(l: List<Pochette>, x: Pochette, choix: ChoixPochette) = choix.neuve == null || x.type == DEVANT || x.type == 0 || x === l.principale()

class LectureTags(val son: Son, val tags: Tags, val pochette: Pochette? = null) {
    val ecrivable get() = son != Son.AUTRE
}

private class Fait(val pos: Long, val taille: Long, val neuf: ByteArray)

private fun RandomAccessFile.lire(p: Long, n: Int): ByteArray {
    if (p < 0 || n < 0 || p + n > length()) throw IOException("fichier incomplet")
    return ByteArray(n).also { seek(p); readFully(it) }
}
private fun ByteArray.u(p: Int) = this[p].toInt() and 255
private fun ByteArray.be(p: Int, k: Int) = (0 until k).fold(0L) { a, i -> a shl 8 or u(p + i).toLong() }
private fun ByteArray.le(p: Int, k: Int) = (k - 1 downTo 0).fold(0L) { a, i -> a shl 8 or u(p + i).toLong() }
private fun ByteArray.lettres(p: Int, k: Int) = String(this, p, k, Charsets.ISO_8859_1)
private fun be(v: Long, k: Int) = ByteArray(k) { (v ushr 8 * (k - 1 - it)).toByte() }
private fun le(v: Long, k: Int) = ByteArray(k) { (v ushr 8 * it).toByte() }

private fun genreDe(r: RandomAccessFile): Son {
    if (r.length() < 16) return Son.AUTRE
    val t = r.lire(0, 16)
    return when {
        t.lettres(0, 4) == "fLaC" -> Son.FLAC
        t.lettres(0, 4) == "OggS" -> Son.OGG
        t.lettres(4, 4) == "ftyp" -> Son.M4A
        else -> {
            var d = 0L
            // certains fichiers portent deux étiquettes à la suite
            for (i in 0..3) {
                val n = if (d + 16 > r.length()) 0 else tailleId3(r.lire(d, 16))
                if (n == 0L) break
                d += n
            }
            if (d + 4 > r.length()) return Son.AUTRE
            if (d == 0L) return if (trameMp3(t, 0)) Son.MP3 else Son.AUTRE
            // après l'étiquette, quelques encodeurs laissent du vide avant le premier son
            val s = r.lire(d, minOf(8192, r.length() - d).toInt())
            val i = s.indices.firstOrNull { s[it] != 0.toByte() } ?: return Son.AUTRE
            if (i + 4 <= s.size && s.lettres(i, 4) != "fLaC" && trameMp3(s, i)) Son.MP3 else Son.AUTRE
        }
    }
}

/** Début d'une trame MPEG 1, 2 ou 3 : l'AAC brut commence presque pareil, mais avec une couche nulle. */
private fun trameMp3(t: ByteArray, p: Int) = p + 3 <= t.size && t.u(p) == 255 && t.u(p + 1) and 0xE0 == 0xE0 && t.u(p + 1) and 6 != 0 &&
    t.u(p + 1) and 0x18 != 8 && t.u(p + 2) shr 4 != 15 && t.u(p + 2) and 12 != 12

fun lireTags(f: File): LectureTags = RandomAccessFile(f, "r").use { r ->
    val son = genreDe(r)
    val (t, image) = try {
        when (son) {
            Son.MP3 -> id3(r).let { lireId3(r, it) to imagesId3(it) }
            Son.FLAC -> blocsFlac(r).let { b ->
                lireVorbis(b.find { it.type == 4 }?.let { Vorbis(r.lire(it.pos + 4, it.taille)) }) to b.filter { it.type == 6 }.mapNotNull { imageFlac(r.lire(it.pos + 4, it.taille)) }
            }
            Son.OGG -> EnteteOgg(r).vorbis().let { v -> lireVorbis(v) to v.lignes.mapNotNull(v::image) }
            Son.M4A -> moov(r).t.let { lireM4a(it) to imagesM4a(it) }
            Son.AUTRE -> emptyMap<Tag, String>() to emptyList()
        }
    } catch (_: IOException) {
        return LectureTags(Son.AUTRE, emptyMap())
    } catch (_: IndexOutOfBoundsException) {
        return LectureTags(Son.AUTRE, emptyMap())
    }
    LectureTags(son, t.mapValues { (k, v) -> normal(k, v) }.filterValues { it.isNotEmpty() }, image.principale())
}

/** La même valeur s'écrit toujours de la même façon, quel que soit le format. */
fun normal(k: Tag, v: String): String {
    val x = v.replace("\r\n", "\n").replace('\r', '\n').trim { it.isWhitespace() || it == '\u0000' }
    return when (k) {
        Tag.COMPILATION -> if (x.lowercase() in listOf("1", "true", "yes", "oui")) "1" else ""
        Tag.TEMPO -> x.replace(',', '.').toDoubleOrNull()?.let { Math.round(it) }?.takeIf { it in 1..999 }?.toString() ?: ""
        Tag.PAROLES, Tag.COMMENTAIRE -> x
        else -> x.replace('\n', ' ')
    }
}

/** Écrit dans [sortie] une copie de [f] avec les [champs] changés. Un champ vide est effacé. */
fun ecrireTags(f: File, champs: Tags, sortie: File, pochette: ChoixPochette? = null) = RandomAccessFile(f, "r").use { r ->
    val faits = try {
        when (genreDe(r)) {
            Son.MP3 -> ecrireId3(r, champs, pochette)
            Son.FLAC -> ecrireFlac(r, champs, pochette)
            Son.OGG -> return@use ecrireOgg(r, champs, pochette, sortie)
            Son.M4A -> ecrireM4a(r, champs, pochette)
            Son.AUTRE -> throw IOException("ce format n’accepte pas de tags")
        }
    } catch (_: IndexOutOfBoundsException) {
        throw IOException("étiquette abîmée, fichier laissé tel quel")
    }
    sortie.outputStream().use { s ->
        var p = 0L
        for (x in faits.sortedBy { it.pos }) {
            copier(r, p, x.pos - p, s)
            s.write(x.neuf)
            p = x.pos + x.taille
        }
        copier(r, p, r.length() - p, s)
        s.fd.sync()
    }
}

// ------------------------------------------------------------- MP3 : ID3

private fun sept(t: ByteArray, p: Int) = (0..3).fold(0) { a, i -> a shl 7 or (t.u(p + i) and 127) }
private fun sept(v: Int) = ByteArray(4) { (v ushr 7 * (3 - it) and 127).toByte() }

private fun tailleId3(t: ByteArray): Long =
    if (t.lettres(0, 3) != "ID3" || t.u(3) !in 2..4) 0 else 10L + sept(t, 6) + if (t.u(3) == 4 && t.u(5) and 16 != 0) 10 else 0

private fun sansFF00(t: ByteArray): ByteArray {
    val s = ByteArrayOutputStream(t.size)
    var i = 0
    while (i < t.size) { s.write(t.u(i)); if (t.u(i) == 255 && i + 1 < t.size && t.u(i + 1) == 0) i++; i++ }
    return s.toByteArray()
}

/** Une information de l'étiquette, gardée entière. [opaque] : comprimée ou chiffrée, donc jamais lue. */
private class Trame(val id: String, val brut: ByteArray, val corps: ByteArray, val opaque: Boolean = false)

private class Id3(val version: Int, val drapeaux: Int, val taille: Long, val trames: List<Trame>)

private fun id3(r: RandomAccessFile): Id3? {
    val e = r.lire(0, 10)
    val taille = tailleId3(e)
    if (taille == 0L) return null
    if (taille > MAX_TAGS) throw IOException("étiquette trop grosse")
    val v = e.u(3)
    var t = r.lire(10, sept(e, 6))
    if (v < 4 && e.u(5) and 128 != 0) t = sansFF00(t)
    if (v == 2 && e.u(5) and 64 != 0) throw IOException("étiquette comprimée")
    var p = 0
    if (v > 2 && e.u(5) and 64 != 0) p = if (v == 3) 4 + t.be(0, 4).toInt() else sept(t, 0)
    val l = ArrayList<Trame>()
    val n = if (v == 2) 3 else 4
    val tete = if (v == 2) 6 else 10
    fun nom(q: Int) = q + n <= t.size && (0 until n).all { t[q + it].toInt().toChar().let { c -> c in 'A'..'Z' || c in '0'..'9' } }
    while (p + tete <= t.size && nom(p)) {
        val id = t.lettres(p, n)
        var k = when (v) { 2 -> t.be(p + 3, 3).toInt(); 3 -> t.be(p + 4, 4).toInt(); else -> sept(t, p + 4) }
        if (v == 4 && k > 127) {
            // d'anciens logiciels écrivent la taille comme en version 2.3
            val x = t.be(p + 4, 4).toInt()
            fun suite(z: Int) = z >= 0 && (p + 10L + z).let { it == t.size.toLong() || it < t.size && (t[it.toInt()] == 0.toByte() || nom(it.toInt())) }
            if ((4..7).any { t.u(p + it) > 127 } || !suite(k) && suite(x)) k = x
        }
        if (k < 0 || p + tete + k > t.size) throw IOException("étiquette abîmée")
        val fl = if (v == 2) 0 else t.u(p + 9)
        var c = t.copyOfRange(p + tete, p + tete + k)
        var opaque = v == 3 && fl != 0 || v == 4 && fl and 0x4C != 0
        if (v == 4 && !opaque) {
            if (fl and 1 != 0) { if (c.size >= 4) c = c.copyOfRange(4, c.size) else opaque = true }
            if (fl and 2 != 0 || e.u(5) and 128 != 0) c = sansFF00(c)
        }
        // la taille est réécrite à la norme
        val brut = if (v == 4) t.copyOfRange(p, p + 4) + sept(k) + t.copyOfRange(p + 8, p + 10 + k) else t.copyOfRange(p, p + tete + k)
        l += Trame(id, brut, c, opaque)
        p += tete + k
    }
    return Id3(v, e.u(5), taille, l)
}

private val TRAMES = mapOf(
    Tag.TITRE to listOf("TIT2", "TT2"), Tag.ARTISTE to listOf("TPE1", "TP1"), Tag.ALBUM to listOf("TALB", "TAL"),
    Tag.ARTISTE_ALBUM to listOf("TPE2", "TP2"), Tag.ANNEE to listOf("TDRC", "TYER", "TYE", "TDOR"), Tag.PISTE to listOf("TRCK", "TRK"),
    Tag.GENRE to listOf("TCON", "TCO"), Tag.DISQUE to listOf("TPOS", "TPA"), Tag.COMPOSITEUR to listOf("TCOM", "TCM"), Tag.EDITEUR to listOf("TPUB", "TPB"),
    Tag.TEMPO to listOf("TBPM", "TBP"), Tag.COMPILATION to listOf("TCMP", "TCP"),
)
private val TRAMES_LONGUES = mapOf(Tag.COMMENTAIRE to listOf("COMM", "COM"), Tag.PAROLES to listOf("USLT", "ULT"))

/** Commentaire ou paroles : langue, description, puis texte. */
private class Long3(val langue: ByteArray, val description: String, val texte: String)

/** Fin d'un texte à partir de [p] : la position du zéro final, et sa longueur. */
private fun finTexte(c: ByteArray, p: Int, codage: Int): Pair<Int, Int> {
    if (codage == 0 || codage == 3) return (p until c.size).firstOrNull { c[it] == 0.toByte() }.let { if (it == null) c.size to 0 else it to 1 }
    for (i in p until c.size - 1 step 2) if (c[i] == 0.toByte() && c[i + 1] == 0.toByte()) return i to 2
    return c.size to 0
}

private fun texteLong(c: ByteArray): Long3? {
    if (c.size < 5) return null
    val (fin, zero) = finTexte(c, 4, c.u(0))
    val code = c.copyOfRange(0, 1)
    return Long3(c.copyOfRange(1, 4), texteId3(code + c.copyOfRange(4, fin)), texteId3(code + c.copyOfRange(fin + zero, c.size)))
}

/** Le commentaire de l'utilisateur, pas ceux où les logiciels rangent leurs réglages. */
private fun trameLongue(l: List<Trame>, ids: List<String>): Trame? {
    val x = l.filter { it.id in ids && !it.opaque }.mapNotNull { t -> texteLong(t.corps)?.let { t to it } }
    return (x.find { it.second.description.isEmpty() && it.second.texte.isNotEmpty() }
        ?: x.find { it.second.texte.isNotEmpty() && Regex("^(iTun|Songs-DB|MusicMatch|ID3v1)", RegexOption.IGNORE_CASE).find(it.second.description) == null })?.first
}

private fun imageId3(t: Trame): Pochette? {
    if (t.opaque || t.id != "APIC" && t.id != "PIC" || t.corps.size < 8) return null
    val c = t.corps
    val p = if (t.id == "PIC") 4 else finTexte(c, 1, 0).let { it.first + it.second }
    if (p >= c.size) return null
    val (fin, zero) = finTexte(c, p + 1, c.u(0))
    return if (fin + zero >= c.size) null else Pochette(c.copyOfRange(fin + zero, c.size), c.u(p))
}
private fun imagesId3(e: Id3?) = e?.trames.orEmpty().mapNotNull(::imageId3)

private fun texteId3(c: ByteArray): String {
    if (c.isEmpty()) return ""
    val x = c.copyOfRange(1, c.size)
    val t = when (c.u(0)) {
        0 -> String(x, Charsets.ISO_8859_1)
        1 -> if (x.size >= 2 && x.u(0) == 0xFF && x.u(1) == 0xFE) String(x, 2, x.size - 2, Charsets.UTF_16LE)
            else if (x.size >= 2 && x.u(0) == 0xFE && x.u(1) == 0xFF) String(x, 2, x.size - 2, Charsets.UTF_16BE) else String(x, Charsets.UTF_16LE)
        2 -> String(x, Charsets.UTF_16BE)
        3 -> String(x, Charsets.UTF_8)
        else -> return ""
    }
    return t.split('\u0000').map { it.trim('\uFEFF', '\uFFFE', ' ') }.filter { it.isNotEmpty() }.joinToString("; ")
}

private val RE_NUM_GENRE = Regex("^\\(?([0-9]{1,3})\\)?$|^\\([0-9]{1,3}\\)(.+)$")
private fun genreEnClair(t: String): String {
    val g = RE_NUM_GENRE.find(t.trim()) ?: return t
    return g.groupValues[2].ifEmpty { GENRES.getOrNull(g.groupValues[1].toInt()) ?: t }
}

private fun lireId3(r: RandomAccessFile, etiquette: Id3?): Tags {
    val m = HashMap<Tag, String>()
    etiquette?.let { e ->
        for ((tag, ids) in TRAMES_LONGUES) trameLongue(e.trames, ids)?.let { m[tag] = texteLong(it.corps)!!.texte }
        for ((tag, ids) in TRAMES) for (id in ids) {
            val t = e.trames.find { it.id == id && !it.opaque }?.let { texteId3(it.corps) }.orEmpty()
            if (t.isNotEmpty()) { m[tag] = if (tag == Tag.GENRE) genreEnClair(t) else t; break }
        }
    }
    v1(r)?.let { t ->
        fun champ(p: Int, k: Int) = t.lettres(p, k).substringBefore('\u0000').trim()
        for ((tag, x) in listOf(Tag.TITRE to champ(3, 30), Tag.ARTISTE to champ(33, 30), Tag.ALBUM to champ(63, 30), Tag.ANNEE to champ(93, 4),
            Tag.COMMENTAIRE to champ(97, if (t[125] == 0.toByte()) 28 else 30), Tag.PISTE to (if (t.u(125) == 0 && t.u(126) != 0) "${t.u(126)}" else ""), Tag.GENRE to GENRES.getOrNull(t.u(127)).orEmpty()))
            if (x.isNotEmpty() && tag !in m) m[tag] = x
    }
    return m
}

private fun v1(r: RandomAccessFile) = if (r.length() < 128) null else r.lire(r.length() - 128, 128).takeIf { it.lettres(0, 3) == "TAG" }

private fun ecrireId3(r: RandomAccessFile, champs: Tags, pochette: ChoixPochette?): List<Fait> {
    val e = id3(r)
    val v = e?.version ?: 3
    fun simple(t: String) = t.all { it.code in 32..126 || it == '\n' }
    fun trame(id: String, c: ByteArray): ByteArray {
        if (v == 2 && c.size >= 1 shl 24) throw IOException("image trop grosse")
        return id.toByteArray() + when (v) { 2 -> be(c.size.toLong(), 3); 3 -> be(c.size.toLong(), 4) + ByteArray(2); else -> sept(c.size) + ByteArray(2) } + c
    }
    fun texte(t: String) = when {
        simple(t) -> byteArrayOf(0) + t.toByteArray(Charsets.ISO_8859_1)
        v == 4 -> byteArrayOf(3) + t.toByteArray()
        else -> byteArrayOf(1, -1, -2) + t.toByteArray(Charsets.UTF_16LE)
    }
    fun long(langue: ByteArray, t: String) = when {
        simple(t) -> byteArrayOf(0) + langue + 0 + t.toByteArray(Charsets.ISO_8859_1)
        v == 4 -> byteArrayOf(3) + langue + 0 + t.toByteArray()
        else -> byteArrayOf(1) + langue + byteArrayOf(-1, -2, 0, 0, -1, -2) + t.toByteArray(Charsets.UTF_16LE)
    }
    val s = ByteArrayOutputStream()
    val enTrop = ArrayList<Trame>()
    val courts = champs.filterKeys { it in TRAMES }
    val retires = courts.keys.flatMapTo(HashSet()) { k -> TRAMES.getValue(k).filter { it != "TDOR" } + if (k == Tag.ANNEE) listOf("TDAT", "TDA") else emptyList() }
    for ((tag, x) in courts) if (x.isNotEmpty()) {
        val ids = TRAMES.getValue(tag)
        s.write(trame(if (tag == Tag.ANNEE) when (v) { 2 -> "TYE"; 3 -> "TYER"; else -> "TDRC" } else ids[if (v == 2) 1 else 0], texte(x)))
    }
    for ((tag, ids) in TRAMES_LONGUES) champs[tag]?.let { x ->
        val vieille = trameLongue(e?.trames.orEmpty(), ids)
        // sans la suivante, un commentaire effacé laisserait voir celui d'une autre langue
        enTrop += e?.trames.orEmpty().filter { it === vieille || it.id in ids && !it.opaque && texteLong(it.corps)?.description == "" }
        if (x.isNotEmpty()) s.write(trame(ids[if (v == 2) 1 else 0], long(vieille?.let { texteLong(it.corps)!!.langue } ?: "eng".toByteArray(), x)))
    }
    if (pochette != null) {
        val l = e?.trames.orEmpty().mapNotNull { t -> imageId3(t)?.let { t to it } }
        val images = l.map { it.second }
        enTrop += l.filter { retirer(images, it.second, pochette) }.map { it.first }
        pochette.neuve?.let { x ->
            s.write(trame(if (v == 2) "PIC" else "APIC", byteArrayOf(0) + (if (v == 2) (if (x.png) "PNG" else "JPG").toByteArray() else x.mime.toByteArray() + 0) + DEVANT.toByte() + 0 + x.donnees))
        }
    }
    e?.trames?.forEach { t -> if (t.id !in retires && enTrop.none { it === t }) s.write(t.brut) }
    val corps = s.toByteArray()
    // la place libre évite aux prochains changements de déplacer le son
    if (corps.size > MAX_TAGS) throw IOException("étiquette trop grosse")
    val total = if (e != null && corps.size + 10 <= e.taille) (e.taille - 10).toInt() else corps.size + 2048
    val tete = "ID3".toByteArray() + byteArrayOf(v.toByte(), 0, (if (v == 4) (e?.drapeaux ?: 0) and 128 else 0).toByte()) + sept(total)
    val r1 = arrayListOf(Fait(0, e?.taille ?: 0, tete + corps + ByteArray(total - corps.size)))
    v1(r)?.let { t ->
        // l'ancienne étiquette courte, en fin de fichier, dit la même chose
        fun poser(p: Int, k: Int, x: String) = ByteArray(k).also { b -> x.toByteArray(Charsets.ISO_8859_1).let { it.copyInto(b, 0, 0, minOf(k, it.size)) } }.copyInto(t, p)
        for ((tag, x) in champs) when (tag) {
            Tag.TITRE -> poser(3, 30, x); Tag.ARTISTE -> poser(33, 30, x); Tag.ALBUM -> poser(63, 30, x); Tag.ANNEE -> poser(93, 4, x.take(4))
            Tag.PISTE -> { t[125] = 0; t[126] = (x.substringBefore('/').trim().toIntOrNull()?.takeIf { it in 0..255 } ?: 0).toByte() }
            Tag.GENRE -> t[127] = GENRES.indexOfFirst { it.equals(x, true) }.toByte()
            Tag.COMMENTAIRE -> poser(97, if (t[125] == 0.toByte()) 28 else 30, x.replace('\n', ' '))
            else -> {}
        }
        r1 += Fait(r.length() - 128, 128, t)
    }
    return r1
}

// ------------------------------------------------------------- FLAC, OGG, OPUS : commentaires Vorbis

private val CLES = mapOf(
    Tag.TITRE to listOf("TITLE"), Tag.ARTISTE to listOf("ARTIST"), Tag.ALBUM to listOf("ALBUM"),
    Tag.ARTISTE_ALBUM to listOf("ALBUMARTIST", "ALBUM ARTIST"), Tag.ANNEE to listOf("DATE", "YEAR"), Tag.PISTE to listOf("TRACKNUMBER"),
    Tag.GENRE to listOf("GENRE"), Tag.DISQUE to listOf("DISCNUMBER"), Tag.COMPOSITEUR to listOf("COMPOSER"), Tag.EDITEUR to listOf("ORGANIZATION", "LABEL", "PUBLISHER"),
    Tag.TEMPO to listOf("BPM", "TEMPO"), Tag.COMPILATION to listOf("COMPILATION"), Tag.COMMENTAIRE to listOf("COMMENT", "DESCRIPTION"),
    Tag.PAROLES to listOf("LYRICS", "UNSYNCEDLYRICS"),
)
/** Le total est à part : « TRACKNUMBER=3 » et « TRACKTOTAL=12 ». */
private val CLES_TOTAL = mapOf(Tag.PISTE to listOf("TRACKTOTAL", "TOTALTRACKS"), Tag.DISQUE to listOf("DISCTOTAL", "TOTALDISCS"))
private const val CLE_IMAGE = "METADATA_BLOCK_PICTURE"

private fun imageFlac(t: ByteArray): Pochette? {
    if (t.size < 32) return null
    val a = 8 + t.be(4, 4)
    if (a + 4 > t.size) return null
    val b = a + 4 + t.be(a.toInt(), 4) + 16
    if (b + 4 > t.size) return null
    val n = t.be(b.toInt(), 4)
    return if (n == 0L || b + 4 + n > t.size) null else Pochette(t.copyOfRange(b.toInt() + 4, (b + 4 + n).toInt()), t.be(0, 4).toInt())
}

private fun blocImage(x: Pochette): ByteArray {
    val (l, h) = dimensions(x)
    val mime = x.mime.toByteArray()
    return be(DEVANT.toLong(), 4) + be(mime.size.toLong(), 4) + mime + ByteArray(4) + be(l.toLong(), 4) + be(h.toLong(), 4) +
        be(if (l > 0) 24 else 0, 4) + ByteArray(4) + be(x.donnees.size.toLong(), 4) + x.donnees
}

/** Largeur et hauteur, ou zéro. */
fun dimensions(x: Pochette): Pair<Int, Int> {
    val t = x.donnees
    if (x.png && t.size > 24) return t.be(16, 4).toInt() to t.be(20, 4).toInt()
    var p = 2
    while (x.jpeg && p + 9 < t.size && t.u(p) == 255) {
        if (t.u(p + 1) in 0xC0..0xCF && t.u(p + 1) !in listOf(0xC4, 0xC8, 0xCC)) return t.be(p + 7, 2).toInt() to t.be(p + 5, 2).toInt()
        p += 2 + t.be(p + 2, 2).toInt()
    }
    return 0 to 0
}

private class Vorbis(t: ByteArray) {
    val auteur: ByteArray
    val lignes = ArrayList<ByteArray>()
    val reste: ByteArray

    init {
        var p = 0
        fun bloc(): ByteArray {
            val n = t.le(p, 4)
            if (p + 4 + n > t.size) throw IOException("étiquette abîmée")
            return t.copyOfRange(p + 4, p + 4 + n.toInt()).also { p += 4 + n.toInt() }
        }
        auteur = bloc()
        val n = t.le(p, 4)
        p += 4
        for (i in 0 until n) lignes += bloc()
        reste = t.copyOfRange(p, t.size)
    }

    fun cle(l: ByteArray) = l.indexOf('='.code.toByte()).let { if (it < 0) "" else l.lettres(0, it).uppercase() }
    fun valeurs(c: String) = lignes.filter { cle(it) == c }.map { String(it, c.length + 1, it.size - c.length - 1, Charsets.UTF_8) }

    fun image(l: ByteArray): Pochette? {
        val c = cle(l)
        if (c != CLE_IMAGE && c != "COVERART") return null
        val t = try { Base64.getMimeDecoder().decode(l.copyOfRange(c.length + 1, l.size)) } catch (_: IllegalArgumentException) { return null }
        return if (c == CLE_IMAGE) imageFlac(t) else Pochette(t).takeIf { it.jpeg || it.png }
    }

    fun avec(champs: Tags, pochette: ChoixPochette?): ByteArray {
        val retires = champs.keys.flatMapTo(HashSet()) { CLES.getValue(it) + CLES_TOTAL[it].orEmpty() }
        val neuves = champs.filterValues { it.isNotEmpty() }.flatMap { (k, v) ->
            val total = CLES_TOTAL[k]?.let { totalDe(v) }
            if (total == null) listOf("${CLES.getValue(k)[0]}=$v") else listOf("${CLES.getValue(k)[0]}=${v.substringBefore('/').trim()}", "${CLES_TOTAL.getValue(k)[0]}=$total")
        }.map { it.toByteArray() }.toMutableList()
        val images = if (pochette == null) emptyList() else lignes.mapNotNull { l -> image(l)?.let { l to it } }
        val enTrop = images.filter { (_, x) -> retirer(images.map { it.second }, x, pochette!!) }.map { it.first }
        pochette?.neuve?.let { neuves += "$CLE_IMAGE=".toByteArray() + Base64.getEncoder().encode(blocImage(it)) }
        val l = neuves + lignes.filter { x -> cle(x) !in retires && enTrop.none { it === x } && !(pochette != null && cle(x) == "COVERARTMIME") }
        val s = ByteArrayOutputStream()
        s.write(le(auteur.size.toLong(), 4)); s.write(auteur); s.write(le(l.size.toLong(), 4))
        for (x in l) { s.write(le(x.size.toLong(), 4)); s.write(x) }
        s.write(reste)
        return s.toByteArray()
    }
}

private fun lireVorbis(v: Vorbis?): Tags {
    if (v == null) return emptyMap()
    return CLES.mapValues { (tag, c) -> c.firstNotNullOfOrNull { k -> v.valeurs(k).filter { it.isNotBlank() }.joinToString(if (tag == Tag.PAROLES || tag == Tag.COMMENTAIRE) "\n" else "; ").ifEmpty { null } }.orEmpty().let { x ->
        val total = CLES_TOTAL[tag]?.takeIf { x.isNotEmpty() && '/' !in x }?.firstNotNullOfOrNull { k -> v.valeurs(k).firstNotNullOfOrNull { it.trim().toIntOrNull() } }
        if (total == null || total == 0) x else "$x/$total"
    } }
}

private class BlocFlac(val type: Int, val pos: Long, val taille: Int, val dernier: Boolean)

private fun blocsFlac(r: RandomAccessFile): List<BlocFlac> {
    val l = ArrayList<BlocFlac>()
    var p = 4L
    while (true) {
        val t = r.lire(p, 4)
        val b = BlocFlac(t.u(0) and 127, p, t.be(1, 3).toInt(), t.u(0) and 128 != 0)
        if (p + 4 + b.taille > r.length()) throw IOException("étiquette abîmée")
        l += b
        p += 4 + b.taille
        if (b.dernier) return l
    }
}

private fun ecrireFlac(r: RandomAccessFile, champs: Tags, pochette: ChoixPochette?): List<Fait> {
    val l = blocsFlac(r)
    val fin = l.last().let { it.pos + 4 + it.taille }
    if (fin > MAX_TAGS) throw IOException("étiquette trop grosse")
    val v = l.find { it.type == 4 }
    fun corps(b: BlocFlac) = r.lire(b.pos + 4, b.taille)
    val images = if (pochette == null) emptyList() else l.filter { it.type == 6 }.mapNotNull { b -> imageFlac(corps(b))?.let { b to it } }
    val enTrop = images.filter { (_, x) -> retirer(images.map { it.second }, x, pochette!!) }.map { it.first }
    // la pochette a ici ses propres blocs
    val texte = 4 to (v?.let { Vorbis(corps(it)) } ?: Vorbis(ByteArray(8))).avec(champs, null)
    val blocs = l.filter { it !in enTrop }.flatMap { b ->
        when (b) {
            v -> listOf(texte)
            // juste après le premier bloc, qui décrit le son
            l[0] -> listOf(b.type to corps(b)) + if (v == null) listOf(texte) else emptyList()
            else -> listOf(b.type to corps(b))
        }
    }.toMutableList()
    pochette?.neuve?.let { x -> blocs.add(blocs.indexOfFirst { it.first == 4 } + 1, 6 to blocImage(x)) }
    val s = ByteArrayOutputStream()
    blocs.forEachIndexed { i, (type, t) ->
        if (t.size >= 1 shl 24) throw IOException("étiquette trop grosse")
        s.write(type or if (i == blocs.lastIndex) 128 else 0)
        s.write(be(t.size.toLong(), 3))
        s.write(t)
    }
    return listOf(Fait(4, fin - 4, s.toByteArray()))
}

/** Page d'un flux Ogg. */
private class PageOgg(r: RandomAccessFile, val pos: Long) {
    val tete = r.lire(pos, 27).also { if (it.lettres(0, 4) != "OggS") throw IOException("fichier Ogg abîmé") }
    val table = r.lire(pos + 27, tete.u(26))
    val corps = table.sumOf { it.toInt() and 255 }
    val taille = 27 + table.size + corps
    val serie = tete.le(14, 4)
    val numero = tete.le(18, 4)
    fun donnees(r: RandomAccessFile) = r.lire(pos + 27 + table.size, corps)
}

private val CRC_OGG = IntArray(256) { i -> (0..7).fold(i shl 24) { a, _ -> if (a < 0) (a shl 1) xor 0x04C11DB7 else a shl 1 } }
private fun signerPage(t: ByteArray) {
    for (i in 22..25) t[i] = 0
    var c = 0
    for (b in t) c = (c shl 8) xor CRC_OGG[(c ushr 24) xor (b.toInt() and 255)]
    le(c.toLong(), 4).copyInto(t, 22)
}

/** Les premiers paquets du flux : la description du son, puis les tags, puis (Vorbis) les réglages du décodeur. */
private class EnteteOgg(r: RandomAccessFile) {
    val premiere = PageOgg(r, 0)
    val opus: Boolean
    val pages = ArrayList<PageOgg>()
    val paquets = ArrayList<ByteArray>()

    init {
        val d = premiere.donnees(r)
        opus = d.size >= 8 && d.lettres(0, 8) == "OpusHead"
        if (!opus && !(d.size >= 7 && d.lettres(0, 7) == "\u0001vorbis")) throw IOException("ce format Ogg n’est pas pris en charge")
        val voulus = if (opus) 1 else 2
        var p = premiere.taille.toLong()
        var s = ByteArrayOutputStream()
        while (paquets.size < voulus) {
            val g = PageOgg(r, p)
            if (g.serie != premiere.serie) throw IOException("fichier Ogg à plusieurs flux")
            pages += g
            val c = g.donnees(r)
            var q = 0
            for (x in g.table) {
                val n = x.toInt() and 255
                s.write(c, q, n)
                q += n
                if (n < 255) { paquets += s.toByteArray(); s = ByteArrayOutputStream() }
            }
            if (s.size() > MAX_TAGS) throw IOException("étiquette trop grosse")
            p += g.taille
        }
        if (paquets.size != voulus || s.size() > 0) throw IOException("fichier Ogg inhabituel")
        if (paquets[0].size < 8 || paquets[0].lettres(0, if (opus) 8 else 7) != if (opus) "OpusTags" else "\u0003vorbis") throw IOException("fichier Ogg inhabituel")
    }

    private val tete get() = if (opus) 8 else 7
    fun vorbis() = Vorbis(paquets[0].copyOfRange(tete, paquets[0].size))

    /** Les pages d'en-tête refaites avec les nouveaux tags. */
    fun refaire(champs: Tags, pochette: ChoixPochette?): List<ByteArray> {
        val l = listOf(paquets[0].copyOfRange(0, tete) + vorbis().avec(champs, pochette)) + paquets.drop(1)
        class Bout(val donnees: ByteArray, val fin: Boolean, val debut: Boolean)
        val bouts = l.flatMap { x -> (0..x.size / 255).map { i -> Bout(x.copyOfRange(i * 255, minOf(x.size, i * 255 + 255)), i == x.size / 255, i == 0) } }
        return bouts.chunked(255).mapIndexed { i, b ->
            val t = "OggS".toByteArray() + byteArrayOf(0, if (b[0].debut) 0 else 1) + le(if (b.any { it.fin }) 0 else -1, 8) +
                le(premiere.serie, 4) + le(premiere.numero + 1 + i, 4) + ByteArray(4) + b.size.toByte() + ByteArray(b.size) { b[it].donnees.size.toByte() }
            val s = ByteArrayOutputStream()
            s.write(t)
            b.forEach { s.write(it.donnees) }
            s.toByteArray().also(::signerPage)
        }
    }
}

private fun ecrireOgg(r: RandomAccessFile, champs: Tags, pochette: ChoixPochette?, sortie: File) {
    val e = EnteteOgg(r)
    val neuves = e.refaire(champs, pochette)
    val decalage = neuves.size - e.pages.size
    var p = e.pages.last().let { it.pos + it.taille }
    sortie.outputStream().use { f ->
        val s = f.buffered(1 shl 18)
        copier(r, 0, e.premiere.taille.toLong(), s)
        neuves.forEach(s::write)
        if (decalage == 0) copier(r, p, r.length() - p, s)
        else while (p < r.length()) {
            // le nombre de pages change : les suivantes sont renumérotées
            val g = PageOgg(r, p)
            val t = r.lire(p, g.taille)
            if (g.serie == e.premiere.serie) { le(g.numero + decalage, 4).copyInto(t, 18); signerPage(t) }
            s.write(t)
            p += g.taille
        }
        s.flush()
        f.fd.sync()
    }
}

// ------------------------------------------------------------- M4A

private val ATOMES = mapOf(
    Tag.TITRE to listOf("\u00a9nam"), Tag.ARTISTE to listOf("\u00a9ART"), Tag.ALBUM to listOf("\u00a9alb"), Tag.ARTISTE_ALBUM to listOf("aART"),
    Tag.ANNEE to listOf("\u00a9day"), Tag.PISTE to listOf("trkn"), Tag.GENRE to listOf("\u00a9gen", "gnre"),
    Tag.DISQUE to listOf("disk"), Tag.COMPOSITEUR to listOf("\u00a9wrt"), Tag.EDITEUR to listOf("----LABEL", "\u00a9pub"), Tag.TEMPO to listOf("tmpo"),
    Tag.COMPILATION to listOf("cpil"), Tag.COMMENTAIRE to listOf("\u00a9cmt"), Tag.PAROLES to listOf("\u00a9lyr"),
)

/** Boîte dans un tableau d'octets : [a] début, [c] contenu, [b] fin. */
private class Atome(val type: String, val a: Int, val c: Int, val b: Int)

private fun atomes(t: ByteArray, a: Int, b: Int): List<Atome> {
    val l = ArrayList<Atome>()
    var p = a
    while (p + 8 <= b) {
        val n = t.be(p, 4)
        // un zéro final ferme parfois « udta »
        if (n == 0L && b - p < 12) break
        if (n < 8 || p + n > b) throw IOException("étiquette abîmée")
        l += Atome(t.lettres(p + 4, 4), p, p + 8, (p + n).toInt())
        p += n.toInt()
    }
    return l
}

private class Moov(val pos: Long, val t: ByteArray)

private fun moov(r: RandomAccessFile): Moov {
    var p = 0L
    var m: Moov? = null
    while (p + 8 <= r.length()) {
        val e = r.lire(p, 8)
        var n = e.be(0, 4)
        val type = e.lettres(4, 4)
        if (n == 1L) n = r.lire(p + 8, 8).be(0, 8) else if (n == 0L) n = r.length() - p
        if (n < 8 || p + n > r.length()) throw IOException("fichier incomplet")
        if (type == "moof") throw IOException("fichier M4A en fragments, non pris en charge")
        if (type == "moov") {
            if (n > MAX_TAGS || e.be(0, 4) < 8 || m != null) throw IOException("fichier M4A inhabituel")
            m = Moov(p, r.lire(p, n.toInt()))
        }
        p += n
    }
    return m ?: throw IOException("fichier M4A incomplet")
}

/** Le contenu de « meta » commence par quatre octets, sauf dans quelques fichiers QuickTime. */
private fun debutMeta(t: ByteArray, m: Atome) = if (m.b - m.c >= 8 && t.lettres(m.c + 4, 4) == "hdlr") m.c else m.c + 4

private class Chemin(val udta: Atome?, val meta: Atome?, val ilst: Atome?)

private fun chemin(t: ByteArray): Chemin {
    val udta = atomes(t, 8, t.size).find { it.type == "udta" }
    val meta = udta?.let { u -> atomes(t, u.c, u.b).find { it.type == "meta" } }
    return Chemin(udta, meta, meta?.let { m -> atomes(t, debutMeta(t, m), m.b).find { it.type == "ilst" } })
}

/** Les champs libres d'iTunes portent leur nom à l'intérieur. */
private fun nomAtome(t: ByteArray, a: Atome): String {
    if (a.type != "----") return a.type
    val n = atomes(t, a.c, a.b).find { it.type == "name" && it.b - it.c >= 4 } ?: return a.type
    return "----" + String(t, n.c + 4, n.b - n.c - 4, Charsets.UTF_8).uppercase()
}
private fun donnees(t: ByteArray, a: Atome) = atomes(t, a.c, a.b).filter { it.type == "data" && it.b - it.c >= 8 }

private fun imagesM4a(t: ByteArray): List<Pochette> =
    chemin(t).ilst?.let { i -> atomes(t, i.c, i.b).filter { it.type == "covr" }.flatMap { donnees(t, it) }.filter { it.b - it.c > 8 }.map { Pochette(t.copyOfRange(it.c + 8, it.b)) } }.orEmpty()

private fun lireM4a(t: ByteArray): Tags {
    val l = chemin(t).ilst?.let { atomes(t, it.c, it.b) }?.map { nomAtome(t, it) to it } ?: return emptyMap()
    return ATOMES.mapValues { (_, types) ->
        types.firstNotNullOfOrNull { type ->
            val d = donnees(t, l.find { it.first == type }?.second ?: return@firstNotNullOfOrNull null)
            when (type) {
                "trkn", "disk" -> d.firstOrNull()?.takeIf { it.b - it.c >= 12 }?.let { x ->
                    val n = t.be(x.c + 10, 2); val total = if (x.b - x.c >= 14) t.be(x.c + 12, 2) else 0
                    if (n == 0L) null else if (total > 0) "$n/$total" else "$n"
                }
                "tmpo", "cpil" -> d.firstOrNull()?.takeIf { it.b - it.c in 9..12 }?.let { t.be(it.c + 8, it.b - it.c - 8).toString() }
                "gnre" -> d.firstOrNull()?.takeIf { it.b - it.c >= 10 }?.let { GENRES.getOrNull(t.be(it.c + 8, 2).toInt() - 1) }
                else -> d.map { String(t, it.c + 8, it.b - it.c - 8, Charsets.UTF_8) }.filter { it.isNotBlank() }.joinToString("; ").ifEmpty { null }
            }
        }.orEmpty()
    }
}

private fun boite(type: String, corps: ByteArray) = be(corps.size + 8L, 4) + type.toByteArray(Charsets.ISO_8859_1) + corps

private fun ecrireM4a(r: RandomAccessFile, champs: Tags, pochette: ChoixPochette?): List<Fait> {
    val m = moov(r)
    val t = m.t
    val c = chemin(t)
    val s = ByteArrayOutputStream()
    val retires = champs.keys.flatMapTo(HashSet()) { ATOMES.getValue(it) }
    for ((tag, x) in champs) if (x.isNotEmpty()) {
        val type = ATOMES.getValue(tag)[0]
        val data = when (tag) {
            Tag.PISTE, Tag.DISQUE -> {
                val n = numeroDe(x)
                if (n == null || n > 65535) throw IOException("numéro de ${if (tag == Tag.PISTE) "piste" else "disque"} non valide")
                ByteArray(10) + be(n.toLong(), 2) + be((totalDe(x) ?: 0).coerceAtMost(65535).toLong(), 2) + if (tag == Tag.PISTE) ByteArray(2) else ByteArray(0)
            }
            Tag.TEMPO -> be(21, 4) + ByteArray(4) + be(x.toLong(), 2)
            Tag.COMPILATION -> be(21, 4) + ByteArray(4) + 1
            else -> be(1, 4) + ByteArray(4) + x.toByteArray()
        }
        s.write(if (type.startsWith("----")) boite("----", boite("mean", ByteArray(4) + "com.apple.iTunes".toByteArray()) + boite("name", ByteArray(4) + type.drop(4).toByteArray()) + boite("data", data))
            else boite(type, boite("data", data)))
    }
    pochette?.neuve?.let { x ->
        // ce format ne dit pas quelle image est le devant : la première compte, les autres restent
        fun image(y: Pochette) = boite("data", be(if (y.png) 14 else 13, 4) + ByteArray(4) + y.donnees)
        s.write(boite("covr", (listOf(x) + imagesM4a(t).drop(1)).map(::image).reduce { a, b -> a + b }))
    }
    c.ilst?.let { i ->
        for (a in atomes(t, i.c, i.b)) if (nomAtome(t, a) !in retires && !(pochette != null && a.type == "covr")) s.write(t, a.a, a.b - a.a)
    }
    val ilst = boite("ilst", s.toByteArray())
    val (pos, taille, neuf) = when {
        c.ilst != null -> Triple(c.ilst.a, c.ilst.b - c.ilst.a, ilst)
        c.meta != null -> Triple(c.meta.b, 0, ilst)
        else -> {
            val hdlr = boite("hdlr", ByteArray(8) + "mdirappl".toByteArray() + ByteArray(9))
            val meta = boite("meta", ByteArray(4) + hdlr + ilst)
            if (c.udta != null) Triple(c.udta.c, 0, meta) else Triple(t.size, 0, boite("udta", meta))
        }
    }
    val diff = neuf.size - taille
    val n = t.copyOfRange(0, pos) + neuf + t.copyOfRange(pos + taille, t.size)
    // les boîtes qui contiennent la partie changée changent de taille
    be(t.size.toLong() + diff, 4).copyInto(n, 0)
    if (c.udta != null) be((c.udta.b - c.udta.a + diff).toLong(), 4).copyInto(n, c.udta.a)
    if (c.meta != null) be((c.meta.b - c.meta.a + diff).toLong(), 4).copyInto(n, c.meta.a)
    if (diff != 0) decaler(n, 8, n.size, m.pos + t.size, diff)
    return listOf(Fait(m.pos, t.size.toLong(), n))
}

/** Le son placé après [limite] recule de [diff] octets : ses adresses suivent. */
private fun decaler(t: ByteArray, a: Int, b: Int, limite: Long, diff: Int) {
    for (x in atomes(t, a, b)) when (x.type) {
        "trak", "mdia", "minf", "stbl" -> decaler(t, x.c, x.b, limite, diff)
        "stco", "co64" -> {
            val k = if (x.type == "stco") 4 else 8
            for (i in 0 until t.be(x.c + 4, 4).toInt()) {
                val p = x.c + 8 + i * k
                val v = t.be(p, k)
                if (v >= limite) {
                    if (k == 4 && v + diff > 0xFFFFFFFFL) throw IOException("fichier trop gros")
                    be(v + diff, k).copyInto(t, p)
                }
            }
        }
    }
}

private val GENRES = ("Blues|Classic Rock|Country|Dance|Disco|Funk|Grunge|Hip-Hop|Jazz|Metal|New Age|Oldies|Other|Pop|R&B|Rap|Reggae|Rock|Techno|" +
    "Industrial|Alternative|Ska|Death Metal|Pranks|Soundtrack|Euro-Techno|Ambient|Trip-Hop|Vocal|Jazz+Funk|Fusion|Trance|Classical|Instrumental|" +
    "Acid|House|Game|Sound Clip|Gospel|Noise|AlternRock|Bass|Soul|Punk|Space|Meditative|Instrumental Pop|Instrumental Rock|Ethnic|Gothic|Darkwave|" +
    "Techno-Industrial|Electronic|Pop-Folk|Eurodance|Dream|Southern Rock|Comedy|Cult|Gangsta|Top 40|Christian Rap|Pop/Funk|Jungle|Native American|" +
    "Cabaret|New Wave|Psychadelic|Rave|Showtunes|Trailer|Lo-Fi|Tribal|Acid Punk|Acid Jazz|Polka|Retro|Musical|Rock & Roll|Hard Rock|Folk|Folk-Rock|" +
    "National Folk|Swing|Fast Fusion|Bebob|Latin|Revival|Celtic|Bluegrass|Avantgarde|Gothic Rock|Progressive Rock|Psychedelic Rock|Symphonic Rock|" +
    "Slow Rock|Big Band|Chorus|Easy Listening|Acoustic|Humour|Speech|Chanson|Opera|Chamber Music|Sonata|Symphony|Booty Bass|Primus|Porn Groove|" +
    "Satire|Slow Jam|Club|Tango|Samba|Folklore|Ballad|Power Ballad|Rhythmic Soul|Freestyle|Duet|Punk Rock|Drum Solo|A capella|Euro-House|Dance Hall|" +
    "Goa|Drum & Bass|Club-House|Hardcore|Terror|Indie|BritPop|Afro-Punk|Polsk Punk|Beat|Christian Gangsta Rap|Heavy Metal|Black Metal|Crossover|" +
    "Contemporary Christian|Christian Rock|Merengue|Salsa|Thrash Metal|Anime|JPop|Synthpop").split('|')

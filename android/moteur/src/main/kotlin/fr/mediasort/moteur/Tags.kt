package fr.mediasort.moteur

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/**
 * Lecture et écriture des tags de musique, sans bibliothèque externe : MP3 (ID3), FLAC, OGG et OPUS (Vorbis), M4A.
 * Seuls les champs changés sont réécrits. Pochettes, paroles et autres informations sont recopiées telles quelles,
 * et le son ne bouge jamais.
 */
enum class Tag(val titre: String) {
    TITRE("Titre"), ARTISTE("Artiste"), ALBUM("Album"), ARTISTE_ALBUM("Artiste de l’album"), ANNEE("Année"), PISTE("Numéro de piste"), GENRE("Genre")
}
typealias Tags = Map<Tag, String>

enum class Son { MP3, FLAC, OGG, M4A, AUTRE }

val MUSIQUES = TYPES.getValue("Musique et sons") - ".mid"
private const val MAX_TAGS = 64_000_000

class LectureTags(val son: Son, val tags: Tags) {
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
    val t = try {
        when (son) {
            Son.MP3 -> lireId3(r)
            Son.FLAC -> lireVorbis(blocsFlac(r).find { it.type == 4 }?.let { Vorbis(r.lire(it.pos + 4, it.taille)) })
            Son.OGG -> lireVorbis(EnteteOgg(r).vorbis())
            Son.M4A -> lireM4a(r)
            Son.AUTRE -> emptyMap()
        }
    } catch (_: IOException) {
        return LectureTags(Son.AUTRE, emptyMap())
    } catch (_: IndexOutOfBoundsException) {
        return LectureTags(Son.AUTRE, emptyMap())
    }
    LectureTags(son, t.mapValues { it.value.trim { c -> c.isWhitespace() || c == '\u0000' } }.filterValues { it.isNotEmpty() })
}

/** Écrit dans [sortie] une copie de [f] avec les [champs] changés. Un champ vide est effacé. */
fun ecrireTags(f: File, champs: Tags, sortie: File) = RandomAccessFile(f, "r").use { r ->
    val faits = try {
        when (genreDe(r)) {
            Son.MP3 -> ecrireId3(r, champs)
            Son.FLAC -> ecrireFlac(r, champs)
            Son.OGG -> return@use ecrireOgg(r, champs, sortie)
            Son.M4A -> ecrireM4a(r, champs)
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
    Tag.GENRE to listOf("TCON", "TCO"),
)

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

private fun lireId3(r: RandomAccessFile): Tags {
    val m = HashMap<Tag, String>()
    id3(r)?.let { e ->
        for ((tag, ids) in TRAMES) for (id in ids) {
            val t = e.trames.find { it.id == id && !it.opaque }?.let { texteId3(it.corps) }.orEmpty()
            if (t.isNotEmpty()) { m[tag] = if (tag == Tag.GENRE) genreEnClair(t) else t; break }
        }
    }
    v1(r)?.let { t ->
        fun champ(p: Int, k: Int) = t.lettres(p, k).substringBefore('\u0000').trim()
        for ((tag, x) in listOf(Tag.TITRE to champ(3, 30), Tag.ARTISTE to champ(33, 30), Tag.ALBUM to champ(63, 30), Tag.ANNEE to champ(93, 4),
            Tag.PISTE to (if (t.u(125) == 0 && t.u(126) != 0) "${t.u(126)}" else ""), Tag.GENRE to GENRES.getOrNull(t.u(127)).orEmpty()))
            if (x.isNotEmpty() && tag !in m) m[tag] = x
    }
    return m
}

private fun v1(r: RandomAccessFile) = if (r.length() < 128) null else r.lire(r.length() - 128, 128).takeIf { it.lettres(0, 3) == "TAG" }

private fun ecrireId3(r: RandomAccessFile, champs: Tags): List<Fait> {
    val e = id3(r)
    val v = e?.version ?: 3
    fun trame(id: String, texte: String): ByteArray {
        val latin = texte.all { it.code in 32..126 }
        val c = when {
            latin -> byteArrayOf(0) + texte.toByteArray(Charsets.ISO_8859_1)
            v == 4 -> byteArrayOf(3) + texte.toByteArray()
            else -> byteArrayOf(1, -1, -2) + texte.toByteArray(Charsets.UTF_16LE)
        }
        return id.toByteArray() + when (v) { 2 -> be(c.size.toLong(), 3); 3 -> be(c.size.toLong(), 4) + ByteArray(2); else -> sept(c.size) + ByteArray(2) } + c
    }
    val s = ByteArrayOutputStream()
    val retires = champs.keys.flatMapTo(HashSet()) { k -> TRAMES.getValue(k).filter { it != "TDOR" } + if (k == Tag.ANNEE) listOf("TDAT", "TDA") else emptyList() }
    for ((tag, x) in champs) if (x.isNotEmpty()) {
        val ids = TRAMES.getValue(tag)
        s.write(trame(if (tag == Tag.ANNEE) when (v) { 2 -> "TYE"; 3 -> "TYER"; else -> "TDRC" } else ids[if (v == 2) 1 else 0], x))
    }
    e?.trames?.forEach { if (it.id !in retires) s.write(it.brut) }
    val corps = s.toByteArray()
    // la place libre évite aux prochains changements de déplacer le son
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
            Tag.ARTISTE_ALBUM -> {}
        }
        r1 += Fait(r.length() - 128, 128, t)
    }
    return r1
}

// ------------------------------------------------------------- FLAC, OGG, OPUS : commentaires Vorbis

private val CLES = mapOf(
    Tag.TITRE to listOf("TITLE"), Tag.ARTISTE to listOf("ARTIST"), Tag.ALBUM to listOf("ALBUM"),
    Tag.ARTISTE_ALBUM to listOf("ALBUMARTIST", "ALBUM ARTIST"), Tag.ANNEE to listOf("DATE", "YEAR"), Tag.PISTE to listOf("TRACKNUMBER"),
    Tag.GENRE to listOf("GENRE"),
)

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

    fun avec(champs: Tags): ByteArray {
        val retires = champs.keys.flatMapTo(HashSet()) { CLES.getValue(it) }
        val l = champs.filterValues { it.isNotEmpty() }.map { (k, v) -> "${CLES.getValue(k)[0]}=$v".toByteArray() } + lignes.filter { cle(it) !in retires }
        val s = ByteArrayOutputStream()
        s.write(le(auteur.size.toLong(), 4)); s.write(auteur); s.write(le(l.size.toLong(), 4))
        for (x in l) { s.write(le(x.size.toLong(), 4)); s.write(x) }
        s.write(reste)
        return s.toByteArray()
    }
}

private fun lireVorbis(v: Vorbis?): Tags {
    if (v == null) return emptyMap()
    return CLES.mapValues { (_, c) -> c.firstNotNullOfOrNull { k -> v.valeurs(k).filter { it.isNotBlank() }.joinToString("; ").ifEmpty { null } }.orEmpty() }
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

private fun ecrireFlac(r: RandomAccessFile, champs: Tags): List<Fait> {
    val l = blocsFlac(r)
    val v = l.find { it.type == 4 }
    val corps = (v?.let { Vorbis(r.lire(it.pos + 4, it.taille)) } ?: Vorbis(ByteArray(8))).avec(champs)
    if (corps.size >= 1 shl 24) throw IOException("étiquette trop grosse")
    if (v != null) return listOf(Fait(v.pos, 4L + v.taille, byteArrayOf((4 or if (v.dernier) 128 else 0).toByte()) + be(corps.size.toLong(), 3) + corps))
    // juste après le premier bloc, qui décrit le son
    val a = l[0]
    val tete = r.lire(a.pos, 1).also { it[0] = 0 }
    return listOf(Fait(a.pos, 1, tete), Fait(a.pos + 4 + a.taille, 0, byteArrayOf((4 or if (a.dernier) 128 else 0).toByte()) + be(corps.size.toLong(), 3) + corps))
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
    fun refaire(champs: Tags): List<ByteArray> {
        val l = listOf(paquets[0].copyOfRange(0, tete) + vorbis().avec(champs)) + paquets.drop(1)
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

private fun ecrireOgg(r: RandomAccessFile, champs: Tags, sortie: File) {
    val e = EnteteOgg(r)
    val neuves = e.refaire(champs)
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

private fun lireM4a(r: RandomAccessFile): Tags {
    val t = moov(r).t
    val l = chemin(t).ilst?.let { atomes(t, it.c, it.b) } ?: return emptyMap()
    return ATOMES.mapValues { (_, types) ->
        types.firstNotNullOfOrNull { type ->
            val a = l.find { it.type == type } ?: return@firstNotNullOfOrNull null
            val d = atomes(t, a.c, a.b).filter { it.type == "data" && it.b - it.c >= 8 }
            when (type) {
                "trkn" -> d.firstOrNull()?.takeIf { it.b - it.c >= 14 }?.let { x ->
                    val n = t.be(x.c + 10, 2); val total = t.be(x.c + 12, 2)
                    if (n == 0L) null else if (total > 0) "$n/$total" else "$n"
                }
                "gnre" -> d.firstOrNull()?.takeIf { it.b - it.c >= 10 }?.let { GENRES.getOrNull(t.be(it.c + 8, 2).toInt() - 1) }
                else -> d.map { String(t, it.c + 8, it.b - it.c - 8, Charsets.UTF_8) }.filter { it.isNotBlank() }.joinToString("; ").ifEmpty { null }
            }
        }.orEmpty()
    }
}

private fun boite(type: String, corps: ByteArray) = be(corps.size + 8L, 4) + type.toByteArray(Charsets.ISO_8859_1) + corps

private fun ecrireM4a(r: RandomAccessFile, champs: Tags): List<Fait> {
    val m = moov(r)
    val t = m.t
    val c = chemin(t)
    val s = ByteArrayOutputStream()
    val retires = champs.keys.flatMapTo(HashSet()) { ATOMES.getValue(it) }
    for ((tag, x) in champs) if (x.isNotEmpty()) {
        val data = if (tag == Tag.PISTE) {
            val (n, total) = x.split('/').let { it[0].trim().toIntOrNull() to (it.getOrNull(1)?.trim()?.toIntOrNull() ?: 0) }
            if (n == null || n !in 1..65535) throw IOException("numéro de piste non valide")
            ByteArray(8) + ByteArray(2) + be(n.toLong(), 2) + be(total.coerceIn(0, 65535).toLong(), 2) + ByteArray(2)
        } else be(1, 4) + ByteArray(4) + x.toByteArray()
        s.write(boite(ATOMES.getValue(tag)[0], boite("data", data)))
    }
    c.ilst?.let { i -> for (a in atomes(t, i.c, i.b)) if (a.type !in retires) s.write(t, a.a, a.b - a.a) }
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

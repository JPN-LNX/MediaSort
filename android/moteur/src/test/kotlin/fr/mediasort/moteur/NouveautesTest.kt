package fr.mediasort.moteur

import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDateTime
import javax.imageio.ImageIO

/** Place, photos ratées, lieux et musique, contrôlés par Mutagen, FFmpeg, ExifTool et Pillow. */
class NouveautesTest {
    private lateinit var t: File
    private lateinit var r: File
    private val p: Progression = { _, _, _ -> }
    private val s: Stop = { false }

    private fun cmd(vararg a: String): String {
        val x = ProcessBuilder(*a).redirectErrorStream(true).start()
        val o = x.inputStream.bufferedReader().readText()
        assertEquals("${a.toList()} : $o", 0, x.waitFor())
        return o.trim()
    }
    private fun py(code: String, vararg a: String) = cmd("python3", "-c", code, *a)
    private fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).toList()
    private fun etat(d: File) = d.walk().filter { it.isFile && ".MediaSort" !in it.path }.associate { it.relativeTo(d).path to (sha(it) to it.lastModified()) }
    private fun son(f: File) = cmd("ffmpeg", "-nostdin", "-v", "quiet", "-i", f.path, "-map", "0:a", "-f", "md5", "-")
    /** Les tags vus par Mutagen, et l'empreinte de la pochette. */
    private fun mutagen(f: File) = py("""
import sys,mutagen,hashlib
f=mutagen.File(sys.argv[1],easy=True);t=f.tags or {}
def g(k):
    try: return ';'.join(map(str,t.get(k) or []))
    except Exception: return ''
r=mutagen.File(sys.argv[1]);c=b''
n=type(r).__name__
if n=='MP3': c=b''.join(x.data for x in (r.tags or {}).values() if x.FrameID=='APIC')
elif n=='FLAC': c=b''.join(x.data for x in r.pictures)
elif n=='MP4': c=b''.join((r.tags or {}).get('covr',[]))
else: c=''.join(r.get('metadata_block_picture',[])).encode()
print('|'.join([n]+[g(k) for k in ('title','artist','album','albumartist','date','tracknumber','genre')]+[hashlib.md5(c).hexdigest()[:8] if c else '']))
""", f.path)

    private fun morceau(nom: String, vararg options: String): File {
        val f = File(r, nom)
        f.parentFile.mkdirs()
        cmd("ffmpeg", "-nostdin", "-v", "error", "-f", "lavfi", "-i", "sine=f=${300 + nom.length * 10}:d=4", *options, f.path)
        f.setLastModified(1516500000000)
        return f
    }

    @Before fun debut() {
        t = Files.createTempDirectory("ms").toFile().canonicalFile
        r = File(t, "tel").also { it.mkdirs() }
        Lieux.base = File(r, ".MediaSort")
        Lieux.volumes = listOf(r)
        Geo.ouvrir = { File("../app/src/main/assets/$it").inputStream() }
    }
    @After fun fin() { t.deleteRecursively() }

    private val pochette = """
import sys,mutagen,base64,os
from mutagen.id3 import APIC,TXXX,USLT
from mutagen.flac import Picture
from mutagen.mp4 import MP4Cover
n=int(sys.argv[2]);d=(b'\xff\xd8\xff\xe0'+bytes((i*7)%256 for i in range(n)))
f=mutagen.File(sys.argv[1]);k=type(f).__name__
if k=='MP3':
    if f.tags is None: f.add_tags()
    f.tags.add(APIC(encoding=0,mime='image/jpeg',type=3,desc='',data=d));f.tags.add(TXXX(encoding=1,desc='Perso',text='gardé'))
    f.save(v2_version=int(sys.argv[3]))
else:
    p=Picture();p.data=d;p.type=3;p.mime='image/jpeg'
    if k=='FLAC': f.add_picture(p)
    elif k=='MP4': f['covr']=[MP4Cover(d)]
    else: f['metadata_block_picture']=[base64.b64encode(p.write()).decode()]
    f.save()
"""
    private val anciens = arrayOf("-metadata", "title=Vieux titre", "-metadata", "artist=Ancien", "-metadata", "genre=Rock", "-metadata", "comment=à garder")

    @Test fun tagsDansTousLesFormats() {
        val l = listOf(
            morceau("sans.mp3", "-map_metadata", "-1", "-id3v2_version", "0", "-write_xing", "1"),
            morceau("v23.mp3", *anciens, "-id3v2_version", "3").also { py(pochette, it.path, "30000", "3") },
            morceau("v24.mp3", *anciens, "-id3v2_version", "4", "-write_id3v1", "1").also { py(pochette, it.path, "3000", "4") },
            morceau("v1.mp3", "-map_metadata", "-1", "-id3v2_version", "0").also { f ->
                fun c(x: String, n: Int) = x.toByteArray().copyOf(n)
                f.appendBytes("TAG".toByteArray() + c("Vieux titre", 30) + c("Ancien", 30) + c("", 30) + c("", 4) + c("", 30) + 17)
            },
            morceau("a.flac", *anciens).also { py(pochette, it.path, "30000") },
            morceau("nu.flac", "-map_metadata", "-1"),
            morceau("a.ogg", *anciens, "-c:a", "libvorbis"),
            morceau("gros.ogg", *anciens, "-c:a", "libvorbis").also { py(pochette, it.path, "150000") },
            morceau("a.opus", *anciens, "-c:a", "libopus").also { py(pochette, it.path, "48500") },
            morceau("fin.m4a", *anciens).also { py(pochette, it.path, "20000") },
            morceau("debut.m4a", *anciens, "-movflags", "+faststart"),
            morceau("nu.m4a", "-map_metadata", "-1", "-movflags", "+faststart", "-fflags", "+bitexact"),
        )
        l.forEach { it.setLastModified(1516500000000) }
        assertEquals(255, l[0].readBytes()[0].toInt() and 255)
        val avant = etat(r)
        val sons = l.associateWith(::son)
        val vus = l.associateWith(::mutagen)
        for (f in l) assertTrue(f.name, lireMorceau(f).ecrivable)
        assertEquals("Ancien", lireMorceau(l[3]).t(Tag.ARTISTE))
        assertEquals("Rock", lireMorceau(l[3]).t(Tag.GENRE))

        val long = "Été 東京 – " + "x".repeat(3000)
        for ((k, voulu) in listOf(
            mapOf(Tag.TITRE to "L’été à Paris", Tag.ARTISTE to "Björk", Tag.ALBUM to "Œuvres", Tag.ARTISTE_ALBUM to "Divers", Tag.ANNEE to "2004", Tag.PISTE to "7", Tag.GENRE to "Chanson"),
            mapOf(Tag.TITRE to long, Tag.ALBUM to "Plain"),
        ).withIndex()) {
            val m = l.map(::lireMorceau).onEach { it.proposes = voulu }
            val (n, e) = inscrireTags(m, p, s)
            assertEquals(emptyList<String>(), e)
            assertEquals(l.size, n)
            for (f in l) {
                assertEquals(f.name, sons[f], son(f))
                val x = mutagen(f).split('|')
                val v = vus.getValue(f).split('|')
                val tout = mapOf(Tag.TITRE to "L’été à Paris", Tag.ARTISTE to "Björk", Tag.ALBUM to "Œuvres", Tag.ARTISTE_ALBUM to "Divers", Tag.ANNEE to "2004", Tag.PISTE to "7", Tag.GENRE to "Chanson") + if (k == 0) emptyMap() else voulu
                assertEquals(f.name, listOf(v[0]) + Tag.entries.take(7).map { tout[it] } + v[8], x)
                assertEquals(tout, lireMorceau(f).tags - Tag.COMMENTAIRE)
                assertEquals(1516500000000, f.lastModified())
            }
        }
        // les autres informations restent
        assertTrue(py("import sys,mutagen;print(mutagen.File(sys.argv[1]).tags['TXXX:Perso'].text[0])", l[1].path) == "gardé")
        assertTrue(cmd("ffprobe", "-v", "error", "-show_entries", "format_tags=comment", l[4].path).contains("à garder"))
        assertTrue(cmd("ffprobe", "-v", "error", "-show_entries", "stream_tags=comment", l[6].path).contains("à garder"))
        repeat(2) { assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs) }
        assertEquals(avant, etat(r))
        assertEquals(0L, poidsOriginaux())
    }

    @Test fun effacerUnTagEtFormatsRefuses() {
        val a = morceau("x.mp3", *anciens)
        val b = morceau("x.wav")
        val c = File(r, "faux.mp3").also { it.writeText("ceci n'est pas un morceau de musique") }
        val d = morceau("y.aac")
        val m = listOf(a, b, c, d).map(::lireMorceau)
        assertEquals(listOf(true, false, false, false), m.map { it.ecrivable })
        m[0].proposes = mapOf(Tag.ARTISTE to "")
        assertEquals(1, inscrireTags(m.take(1), p, s).first)
        assertEquals("", lireMorceau(a).t(Tag.ARTISTE))
        assertEquals("Vieux titre", lireMorceau(a).t(Tag.TITRE))
        val avant = etat(r)
        m[2].proposes = mapOf(Tag.TITRE to "x")
        assertEquals(1, inscrireTags(m.subList(2, 3), p, s).second.size)
        assertEquals(avant, etat(r))
    }

    @Test fun annulationRefuseeSiModifie() {
        val a = morceau("x.mp3", *anciens)
        val m = lireMorceau(a).also { it.proposes = mapOf(Tag.TITRE to "Neuf") }
        inscrireTags(listOf(m), p, s)
        a.appendBytes(ByteArray(10))
        val x = sha(a)
        assertEquals(1, annuler(dernierJournal()!!).erreurs.size)
        assertEquals(x, sha(a))
    }

    @Test fun vieuxFormatsId3() {
        // ID3v2.2 d'iTunes, genre numéroté, étiquette désynchronisée
        val base = morceau("b.mp3", "-map_metadata", "-1", "-id3v2_version", "0").readBytes()
        fun t2(id: String, x: ByteArray) = id.toByteArray() + byteArrayOf(0, 0, (x.size + 1).toByte(), 0) + x
        val corps = t2("TT2", "Vieux".toByteArray()) + t2("TP1", "Moi".toByteArray()) + t2("TRK", "3/12".toByteArray()) + t2("TCO", "(17)".toByteArray()) + ByteArray(20)
        val f = File(r, "v22.mp3").also { it.writeBytes("ID3".toByteArray() + byteArrayOf(2, 0, 0, 0, 0, (corps.size shr 7).toByte(), (corps.size and 127).toByte()) + corps + base) }
        val m = lireMorceau(f)
        assertEquals(mapOf(Tag.TITRE to "Vieux", Tag.ARTISTE to "Moi", Tag.PISTE to "3/12", Tag.GENRE to "Rock"), m.tags)
        m.proposes = mapOf(Tag.ALBUM to "Été", Tag.ANNEE to "1999")
        assertEquals(1 to emptyList<String>(), inscrireTags(listOf(m), p, s))
        assertEquals("MP3|Vieux|Moi|Été||1999|3/12|Rock|", mutagen(f))
        // utf-16 désynchronisé : FF 00 FE
        val u = byteArrayOf(1, -1, 0, -2, 'A'.code.toByte(), 0, 'b'.code.toByte(), 0)
        val c3 = "TIT2".toByteArray() + byteArrayOf(0, 0, 0, 7, 0, 0) + u + ByteArray(20)
        val g = File(r, "uns.mp3").also { it.writeBytes("ID3".toByteArray() + byteArrayOf(3, 0, -128, 0, 0, 0, c3.size.toByte()) + c3 + base) }
        val n = lireMorceau(g)
        assertEquals("Ab", n.t(Tag.TITRE))
        n.proposes = mapOf(Tag.ARTISTE to "Zoé")
        assertEquals(1 to emptyList<String>(), inscrireTags(listOf(n), p, s))
        assertEquals("MP3|Ab|Zoé||||||", mutagen(g))
    }

    @Test fun tagsDApresLeNom() {
        fun a(nom: String, modele: String = AUTO) = tagsDuNom(nom, modele).let { x -> Tag.entries.mapNotNull { x[it] }.joinToString("/") }
        assertEquals("Hurt/Johnny Cash", a("Johnny Cash - Hurt.mp3"))
        assertEquals("Hurt/Johnny Cash", a("Johnny_Cash_-_Hurt_(Official_Video).mp3"))
        assertEquals("Hurt/2", a("02 - Hurt.mp3"))
        assertEquals("Hurt/2", a("02. Hurt.mp3"))
        assertEquals("Hurt/2", a("02-Hurt.mp3"))
        assertEquals("Hurt/2", a("02 Hurt.mp3"))
        assertEquals("Hurt/2", a("02_Hurt.mp3"))
        assertEquals("Hurt/Johnny Cash/2", a("02 - Johnny Cash - Hurt.flac"))
        assertEquals("Hurt/Johnny Cash/American IV/2", a("Johnny Cash - American IV - 02 - Hurt.flac"))
        assertEquals("Hurt/Johnny Cash/American IV", a("Johnny Cash - American IV - Hurt.flac"))
        assertEquals("In Da Club/50 Cent", a("50 Cent - In Da Club.mp3"))
        assertEquals("99 Luftballons/Nena", a("Nena - 99 Luftballons.mp3"))
        assertEquals("Jean-Michel", a("Jean-Michel.mp3"))
        assertEquals("", a("PTT-20240101-WA0003.opus"))
        assertEquals("", a("12345.mp3"))
        assertEquals("Hurt/Johnny Cash", a("Hurt - Johnny Cash.mp3", "{titre} - {artiste}"))
        assertEquals("Hurt - Live/Johnny Cash", a("Johnny Cash - Hurt - Live.mp3", "{artiste} - {titre}"))
        assertEquals("Hurt/2", a("2 Hurt.mp3", "{piste} - {titre}"))
        assertEquals("", a("Hurt.mp3", "{artiste} - {titre}"))

        val m = lireMorceau(morceau("Cash - Hurt.mp3", *anciens))
        proposerTags(listOf(m), AUTO, false)
        assertEquals(emptyMap<Tag, String>(), m.proposes)
        proposerTags(listOf(m), AUTO, true)
        assertEquals(mapOf(Tag.ARTISTE to "Cash", Tag.TITRE to "Hurt"), m.proposes)
    }

    @Test fun nomsEtRangementMusique() {
        fun mp3(nom: String, vararg x: Pair<String, String>) = morceau(nom, *x.flatMap { listOf("-metadata", "${it.first}=${it.second}") }.toTypedArray())
        mp3("vrac/a.mp3", "title" to "Hells Bells", "artist" to "AC/DC", "album" to "Back in Black", "track" to "1/10")
        File(r, "vrac/a.lrc").writeText("[00:01]x")
        mp3("vrac/b.mp3", "title" to "Hells Bells", "artist" to "ac/dc", "album" to "back in black", "track" to "1")
        mp3("vrac/c.mp3", "artist" to "Seul")
        mp3("vrac/d.mp3", "title" to "Sans artiste")
        for (i in 1..3) mp3("compil/$i.mp3", "title" to "T$i", "artist" to "A$i", "album" to "Été 98", "track" to "$i")
        val avant = etat(r)
        val l = chercherMusique(r, p, s)
        assertEquals(7, l.size)
        planifierNomsMusique(l, "{piste} - {titre}")
        val n = l.associate { it.nom to it.fichier.nouveau }
        assertEquals("01 - Hells Bells.mp3", n["a.mp3"])
        assertEquals("01 - Hells Bells-2.mp3", n["b.mp3"])
        assertEquals("", n["c.mp3"])
        assertEquals("Sans artiste.mp3", n["d.mp3"])
        assertEquals(6 to emptyList<String>(), renommer(l.map { it.fichier }, p, s))
        assertTrue(File(r, "vrac/01 - Hells Bells.lrc").isFile)
        val plan = planifierMusique(l, File(r, "Music"))
        assertEquals(6 to emptyList<String>(), ranger(plan, r, true, p, s))
        val apres = etat(r).keys
        assertTrue(apres.toString(), apres.containsAll(listOf("Music/AC DC/Back in Black/01 - Hells Bells.mp3", "Music/AC DC/Back in Black/01 - Hells Bells.lrc",
            "Music/AC DC/Back in Black/01 - Hells Bells-2.mp3", "Music/Seul/c.mp3", "vrac/Sans artiste.mp3", "Music/Artistes divers/Été 98/02 - T2.mp3")))
        assertFalse(File(r, "compil").exists())
        assertTrue(planifierMusique(chercherMusique(r, p, s), File(r, "Music")).none { it.etat == Etat.DEPLACER })
        repeat(2) { assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs) }
        assertEquals(avant, etat(r))
    }

    // ------------------------------------------------------------- lieux

    private fun photo(nom: String): File {
        val f = File(r, nom)
        val im = BufferedImage(320, 240, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until 240) for (x in 0 until 320) im.setRGB(x, y, (x * 3 % 256 shl 16) or (y shl 8) or (x * y % 256))
        val png = File(t, "tmp.png")
        ImageIO.write(im, "png", png)
        py("import sys;from PIL import Image;Image.open(sys.argv[1]).save(sys.argv[2])", png.path, f.path)
        f.setLastModified(1516500000000)
        return f
    }
    private fun pil(f: File) = py("import sys,hashlib;from PIL import Image;i=Image.open(sys.argv[1]);print(i.size,hashlib.md5(i.convert('RGB').tobytes()).hexdigest())", f.path)
    private fun exif(vararg a: String) = cmd("exiftool", "-q", "-q", "-overwrite_original", *a)

    @Test fun lieuInscrit() {
        val l = listOf("a.jpg", "b.png", "c.webp", "d.tif", "nue.jpg", "mm.jpg").map(::photo)
        for (f in l.take(4) + l[5]) exif("-DateTimeOriginal=2004:08:15 14:30:05", "-Make=Canon", "-Model=EOS", "-Orientation#=6", "-GPSDateStamp=2004:08:15", f.path)
        exif("-ExifByteOrder=MM", "-all=", "-DateTimeOriginal=2004:08:15 14:30:05", "-Orientation#=6", l[5].path)
        val deja = photo("deja.jpg").also { exif("-GPSLatitude=48.85", "-GPSLatitudeRef=N", "-GPSLongitude=2.35", "-GPSLongitudeRef=E", it.path) }
        l.forEach { it.setLastModified(1516500000000) }
        val avant = etat(r)
        val pix = l.associateWith(::pil)
        val rio = chercherVilles("rio de janeiro").first()
        assertEquals("Brésil", rio.pays)
        val lot = (l + deja).map(::lireFichier)
        assertFalse(peutRecevoirLieu(lot.last()))
        val (n, e) = inscrireLieux(lot.map { it to (rio.la to rio.lo) }, p, s)
        assertEquals(l.size, n)
        assertEquals(1, e.size)
        for (f in l) {
            assertEquals(f.name, pix[f], pil(f))
            val x = cmd("exiftool", "-n", "-s3", "-GPSLatitude", "-GPSLongitude", f.path).lines().map { it.toDouble() }
            assertEquals(rio.la, x[0], 1e-5)
            assertEquals(rio.lo, x[1], 1e-5)
            assertEquals("", cmd("exiftool", "-m", "-q", "-q", "-s3", "-Error", "-Warning", f.path))
            if (f != l[4]) assertEquals("2004:08:15 14:30:05\n6", cmd("exiftool", "-n", "-s3", "-DateTimeOriginal", "-Orientation", f.path))
            assertEquals("Rio de Janeiro", lireFichier(f).ville)
        }
        assertEquals("2004:08:15\nCanon", cmd("exiftool", "-s3", "-GPSDateStamp", "-Make", l[0].path))
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
        assertEquals(avant, etat(r))
    }

    @Test fun villesEtPropositions() {
        assertEquals("Paris", chercherVilles("paris")[0].nom)
        assertEquals("France", chercherVilles("PARIS")[0].pays)
        assertTrue(chercherVilles("paris, etats")[0].pays.startsWith("États-Unis"))
        assertEquals("Saint-Étienne", chercherVilles("saint etienne")[0].nom)
        assertTrue(chercherVilles("x").isEmpty())
        assertEquals("", chercherVilles("lyon")[0].repere)
        assertTrue(chercherVilles("lyons").filter { it.nom == "Lyons" }.map { it.repere }.let { it.size > 2 && it.distinct().size == it.size && "" !in it })
        val l = listOf("a.jpg", "b.jpg", "c.jpg", "d.jpg").map(::photo)
        exif("-DateTimeOriginal=2004:08:15 10:00:00", "-GPSLatitude=48.85", "-GPSLatitudeRef=N", "-GPSLongitude=2.35", "-GPSLongitudeRef=E", l[0].path)
        exif("-DateTimeOriginal=2004:08:15 12:59:00", l[1].path)
        exif("-DateTimeOriginal=2004:08:15 13:01:00", l[2].path)
        val x = l.map(::lireFichier)
        assertEquals(mapOf(x[1] to x[0]), lieuxProposes(x))
    }

    // ------------------------------------------------------------- photos ratées et place

    @Test fun ratees() {
        assertTrue(estCapture(File("/a/Screenshot_2024.png")))
        assertTrue(estCapture(File("/a/Capture d’écran du 2024-01-01.png")))
        assertTrue(estCapture(File("/a/Capture_d'ecran.png")))
        assertTrue(estCapture(File("/DCIM/Screenshots/x.jpg")))
        assertFalse(estCapture(File("/a/capture du poisson.jpg")))
        assertFalse(estCapture(File("/a/IMG_1.jpg")))
        val h = java.util.Random(1)
        val net = IntArray(512 * 384) { i -> val x = i % 512; val y = i / 512; if ((x / 13 + y / 11) % 2 == 0) 200 else 60 + h.nextInt(5) }
        fun flou(a: IntArray, dx: Int, dy: Int) = IntArray(a.size) { i ->
            val x = i % 512; val y = i / 512; var s = 0; var n = 0
            for (v in -dy..dy) for (u in -dx..dx) if (x + u in 0..511 && y + v in 0..383) { s += a[(y + v) * 512 + x + u]; n++ }
            s / n
        }
        assertFalse(floue(net, 512, 384))
        assertTrue(floue(flou(flou(net, 4, 4), 3, 3), 512, 384))
        assertTrue("bougé", floue(flou(flou(net, 5, 0), 3, 0), 512, 384))
        // portrait : le centre reste net
        val f = flou(flou(net, 4, 4), 3, 3)
        assertFalse(floue(IntArray(net.size) { i -> if (i % 512 in 150..350 && i / 512 in 100..280) net[i] else f[i] }, 512, 384))
        assertFalse(tropSombre(net))
        assertTrue(tropSombre(IntArray(1000) { it % 40 }))
        assertFalse("ville la nuit", tropSombre(IntArray(1000) { if (it < 30) 250 else 10 }))
        assertFalse(floue(IntArray(512 * 384) { 120 }, 512, 384))
    }

    @Test fun grosFichiers() {
        fun f(n: String, t: Int, an: Int) = File(r, n).also { it.parentFile.mkdirs(); it.writeBytes(ByteArray(t)); it.setLastModified(enMillis(LocalDateTime.of(an, 5, 1, 0, 0))) }
        f("a.mp4", 7_000_000, 2016); f("b.zip", 9_000_000, 2016); f("c.jpg", 100, 2016); f("VID_20150101_120000.mp4", 6_000_000, LocalDateTime.now().year)
        f(".MediaSort/corbeille/1/f-x.mp4", 8_000_000, 2016)
        val l = chercherGros(r, p, s)
        assertEquals(listOf("b.zip", "a.mp4", "VID_20150101_120000.mp4"), l.map { it.fichier.name })
        assertEquals(listOf(false, true, true), l.map { vieilleVideo(it) })
    }
}

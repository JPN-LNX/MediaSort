package fr.mediasort.moteur

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.time.LocalDateTime
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

/** Le moteur, contrôlé par ExifTool, FFmpeg et Pillow (à installer sur la machine de test). */
class MoteurTest {
    private lateinit var t: File
    private lateinit var r: File
    private val p: Progression = { _, _, _ -> }
    private val s: Stop = { false }

    private fun cmd(vararg a: String): String {
        val x = ProcessBuilder(*a).redirectErrorStream(true).apply { environment()["TZ"] = "Europe/Paris" }.start()
        val o = x.inputStream.bufferedReader().readText()
        assertEquals("${a.toList()} : $o", 0, x.waitFor())
        return o.trim()
    }
    private fun exif(vararg a: String) = cmd("exiftool", "-q", "-q", "-overwrite_original", "-api", "QuickTimeUTC=1", *a)
    private fun tag(f: File, x: String) = cmd("exiftool", "-m", "-q", "-q", "-s3", "-api", "QuickTimeUTC=1", "-$x", f.path)
    private fun valide(f: File) = cmd("exiftool", "-m", "-q", "-q", "-s3", "-Error", "-Warning", f.path)
    private fun pil(f: File) = cmd("python3", "-c",
        "import sys,hashlib;from PIL import Image;i=Image.open(sys.argv[1]);print(i.size,hashlib.md5(i.convert('RGBA').tobytes()).hexdigest())", f.path)
    private fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).toList()
    private fun etat(d: File) = d.walk().filter { it.isFile }.associate { it.relativeTo(d).path to (sha(it) to it.lastModified()) }
    private fun dossiers(d: File) = d.walk().filter { it.isDirectory }.map { it.relativeTo(d).path }.toSet()

    private fun img(nom: String, g: Int = 0, l: Int = 320, h: Int = 240): File {
        val f = File(r, nom)
        f.parentFile.mkdirs()
        val hasard = java.util.Random(g.toLong())
        val im = BufferedImage(l, h, BufferedImage.TYPE_INT_RGB)
        val c = IntArray(64) { hasard.nextInt(0xFFFFFF) }
        for (y in 0 until h) for (x in 0 until l) im.setRGB(x, y, c[y * 8 / h * 8 + x * 8 / l] + (x * y % 7))
        val e = extension(nom).drop(1)
        if (e in setOf("webp", "tif", "heic")) {
            val png = File(t, "tmp.png")
            ImageIO.write(im, "png", png)
            if (e == "heic") cmd("heif-enc", "-q", "80", "-o", f.path, png.path)
            else cmd("python3", "-c", "import sys;from PIL import Image;Image.open(sys.argv[1]).save(sys.argv[2],lossless='perte' not in sys.argv[2])", png.path, f.path)
        } else ImageIO.write(im, if (e == "jpg") "jpg" else e, f)
        f.setLastModified(1516500000000)
        return f
    }
    private fun film(nom: String): File {
        val f = File(r, nom)
        f.parentFile.mkdirs()
        cmd("ffmpeg", "-nostdin", "-v", "error", "-f", "lavfi", "-i", "testsrc=s=160x120:d=3", "-f", "lavfi", "-i", "sine=d=3", f.path)
        f.setLastModified(1516500000000)
        return f
    }
    private fun lire() = analyser(r, true, p, s)
    private fun List<Fichier>.f(nom: String) = first { it.nom == nom }
    private fun d(a: Int, m: Int, j: Int, h: Int = 0, mi: Int = 0, se: Int = 0) = LocalDateTime.of(a, m, j, h, mi, se)

    @Before fun debut() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Paris"))
        t = Files.createTempDirectory("ms").toFile().canonicalFile
        r = File(t, "tel").also { it.mkdirs() }
        Lieux.base = File(r, ".MediaSort")
        Lieux.volumes = listOf(r)
        Geo.ouvrir = { File("../app/src/main/assets/$it").inputStream() }
    }
    @After fun fin() { t.deleteRecursively() }

    @Test fun datesDansLesNoms() {
        for ((n, v) in listOf(
            "IMG_20190714_153012.jpg" to "14/07/2019 15:30:12", "IMG-20190714-WA0001.jpg" to "14/07/2019",
            "PXL_20230102_101112345.jpg" to "02/01/2023 10:11:12", "2018-05-06 10.11.12.png" to "06/05/2018 10:11:12",
            "les cousins 1984.jpg" to "1984", "Italie août 2004.jpg" to "08/2004", "1er février 2020.jpg" to "01/02/2020",
            "14-07-2012 plage.jpg" to "14/07/2012", "2004-08 mer.jpg" to "08/2004", "DSC01234.jpg" to null,
            "20191332_000000.jpg" to null, "Screenshot_20200101-235959_Chrome.png" to "01/01/2020 23:59:59",
            "signal-2021-03-04-101112.jpg" to "04/03/2021 10:11:12",
        )) assertEquals(n, v, dateDuNom(n)?.texte())
        assertEquals("plage", texteUtile("14-07-2012 plage.jpg"))
        assertEquals("", texteUtile("IMG_20190714_153012.jpg"))
        assertEquals("", texteUtile("IMG-20190714-WA0001.jpg"))
        assertEquals("les-cousins", texteUtile("les cousins 1984.jpg"))
        assertEquals("été-à-la-mer", texteUtile("DSC_0012 été à la mer.jpg"))
    }

    @Test fun lieux() {
        assertEquals("Milan" to "Italie", Geo.lieu(45.4642, 9.19))
        assertEquals("Sydney" to "Australie", Geo.lieu(-33.86, 151.2))
        assertEquals("", Geo.lieu(-45.0, -120.0).second)
    }

    /** Lecture : mêmes dates qu'ExifTool, pour tous les formats. */
    @Test fun lecture() {
        for (e in listOf("jpg", "png", "webp", "tif", "heic")) {
            val f = img("a.$e")
            exif("-Make=Canon", "-Model=Canon EOS 70D", "-EXIF:DateTimeOriginal=2015:03:04 05:06:07", "-EXIF:CreateDate=2015:03:04 05:06:08",
                "-EXIF:GPSLatitude=33.86", "-EXIF:GPSLatitudeRef=S", "-EXIF:GPSLongitude=151.2", "-EXIF:GPSLongitudeRef=E", f.path)
            val m = lireMeta(f)
            assertEquals(e, d(2015, 3, 4, 5, 6, 7), m.prise)
            assertEquals(e, d(2015, 3, 4, 5, 6, 8), m.secondaire)
            assertEquals(e, "Canon EOS 70D", m.appareil)
            assertEquals(e, -33.86, m.gps!!.first, 1e-4)
            assertEquals(e, 151.2, m.gps!!.second, 1e-4)
        }
        val v = film("v.mp4")
        assertNull(lireMeta(v).prise)
        exif("-CreateDate=2017:07:01 12:00:00", "-Keys:GPSCoordinates=45.4642, 9.19", v.path)
        assertEquals(d(2017, 7, 1, 12), lireMeta(v).prise)
        assertEquals(3.0, lireMeta(v).duree, 0.2)
        assertEquals(45.4642, lireMeta(v).gps!!.first, 1e-3)
        val x = img("xmp.jpg")
        exif("-XMP-exif:DateTimeOriginal=2011:02:03 04:05:06", x.path)
        assertEquals(d(2011, 2, 3, 4, 5, 6), lireMeta(x).prise)
    }

    /** Écriture : ExifTool relit la bonne date, l'image ne change pas, et l'annulation rend le fichier au bit près. */
    @Test fun ecriture() {
        val voulu = d(2004, 8, 15, 14, 30, 5)
        val l = ArrayList<File>()
        for (e in listOf("jpg", "png", "webp", "tif")) {
            l += img("nu.$e")
            l += img("sansdate.$e").also { exif("-Make=Canon", "-Orientation#=6", "-EXIF:GPSLatitude=45", "-EXIF:GPSLatitudeRef=N", "-EXIF:ISO=200", it.path) }
            l += img("complet.$e").also { exif("-EXIF:DateTimeOriginal=2015:03:04 05:06:07", "-EXIF:CreateDate=2015:03:04 05:06:07",
                "-XMP-photoshop:DateCreated=2015:03:04 05:06:07+01:00", "-XMP-xmp:CreateDate=2015:03:04 05:06:07", it.path) }
        }
        l += img("iptc.jpg").also { exif("-EXIF:DateTimeOriginal=2015:03:04 05:06:07", "-IPTC:DateCreated=2015:03:04", "-IPTC:TimeCreated=05:06:07", it.path) }
        l += img("perte.webp")
        l += img("a.heic").also { exif("-EXIF:DateTimeOriginal=2015:03:04 05:06:07", it.path) }
        for (e in listOf("mp4", "mov")) l += film("v.$e")
        l += film("pomme.mov").also { exif("-CreateDate=2017:07:01 12:00:00", "-Keys:CreationDate=2017:07:01 12:00:00+02:00", it.path) }
        l.forEach { it.setLastModified(1516500000000) }
        val avant = etat(r)
        val pixels = l.filter { extension(it.name) !in VIDEOS + ".heic" }.associateWith(::pil)
        val iso = tag(File(r, "sansdate.jpg"), "ISO")
        val fs = lire()
        fs.forEach { it.manuelle = Moment(voulu); evaluer(it) }
        val c = corrigerDates(fs, true, p, s)
        assertEquals(emptyList<String>(), c.erreurs)
        assertEquals(l.size, c.internes)
        for (f in l) {
            val v = extension(f.name) in VIDEOS
            assertEquals(f.name, "2004:08:15 14:30:05", tag(f, if (v) "QuickTime:CreateDate" else "EXIF:DateTimeOriginal").take(19))
            if (!v) assertEquals(f.name, "2004:08:15 14:30:05", tag(f, "EXIF:DateTimeOriginal"))
            assertEquals(f.name, enMillis(voulu), f.lastModified())
            assertEquals(f.name, "", valide(f))
        }
        pixels.forEach { (f, v) -> assertEquals(f.name, v, pil(f)) }
        assertEquals(iso, tag(File(r, "sansdate.jpg"), "ISO"))
        assertEquals("Canon", tag(File(r, "sansdate.webp"), "Make"))
        assertEquals("2004:08:15 14:30:05+01:00", tag(File(r, "complet.png"), "XMP-photoshop:DateCreated"))
        assertEquals("2004:08:15 14:30:05+02:00", tag(File(r, "pomme.mov"), "Keys:CreationDate"))
        assertTrue(tag(File(r, "iptc.jpg"), "IPTC:DateCreated") == "2004:08:15" && tag(File(r, "iptc.jpg"), "IPTC:TimeCreated").startsWith("14:30:05"))
        cmd("ffmpeg", "-nostdin", "-v", "error", "-i", File(r, "v.mp4").path, "-f", "null", "-")
        assertTrue(lire().none(::aCorriger))
        val a = annuler(dernierJournal()!!)
        assertEquals(emptyList<String>(), a.erreurs)
        assertEquals(avant, etat(r).filterKeys { !it.startsWith(".MediaSort") })
        assertEquals(0L, poidsOriginaux())
        assertNull(dernierJournal())
    }

    @Test fun annulationRespecteUneModification() {
        val f = img("IMG-20190714-WA0001.jpg")
        corrigerDates(lire(), true, p, s)
        exif("-Artist=moi", f.path)
        val x = sha(f)
        val a = annuler(dernierJournal()!!)
        assertEquals(x, sha(f))
        assertTrue(a.erreurs.isNotEmpty() && poidsOriginaux() > 0)
    }

    @Test fun incoherencesEtScan() {
        for (i in 0..2) img("Italie août 2004/P1000$i.jpg", i).also { exif("-Make=Panasonic", "-Model=DMC-FZ10",
            "-DateTimeOriginal=2004:01:0${i + 1} 10:00:00", "-CreateDate=2004:01:0${i + 1} 10:00:00", it.path) }
        img("les cousins 1984.jpg", 9).also { exif("-Model=EPSON Scan", "-DateTimeOriginal=2015:03:03 10:00:00", it.path) }
        img("20180506_101112.jpg", 8)
        var l = lire()
        assertTrue(Anomalie.DOSSIER in l.f("P10000.jpg").anomalies && l.f("P10000.jpg").retenue == null)
        val sc = l.f("les cousins 1984.jpg")
        assertTrue(Anomalie.SCAN in sc.anomalies && dateAEcrire(sc) == null && aVerifier(sc))
        assertTrue(aCorriger(l.f("20180506_101112.jpg")))
        sc.manuelle = Moment(d(1984, 7, 1), Precision.JOUR)
        evaluer(sc)
        assertEquals(emptyList<String>(), corrigerDates(listOf(sc), true, p, s).erreurs)
        l = lire()
        assertEquals(d(1984, 7, 1, 12), l.f("les cousins 1984.jpg").prise)
        assertEquals(2015, l.f("les cousins 1984.jpg").secondaire!!.year)
        assertEquals(emptyMap<Anomalie, String>(), l.f("les cousins 1984.jpg").anomalies)
    }

    @Test fun rangementEtRenommage() {
        img("Italie août 2004/P10000.jpg", 1).also { exif("-DateTimeOriginal=2004:08:02 10:00:00", it.path); File(it.path + ".xmp").writeText("<x/>") }
        img("DCIM/Camera/IMG_20200211_090000.jpg", 2)
        img("DCIM/Camera/IMG_20200211_090000(1).jpg", 3)
        img("DCIM/Camera/sans rien.jpg", 4)
        img("Android/media/com.whatsapp/IMG-20190714-WA0001.jpg", 5)
        img("Pictures/2020/2020-02/IMG_20200211_090000.jpg", 6)
        r.walk().filter { it.isFile }.forEach { it.setLastModified(1516500000000) }
        val avant = etat(r)
        val da = dossiers(r)
        val visibles = { analyser(r, false, p, s) }
        val dest = File(r, "Pictures")
        var plan = planifierRangement(visibles(), dest, MODELES_RANGEMENT[0].third, r)
        assertTrue(plan.none { "WA0001" in it.fichier.nom })
        assertEquals("2004/2004-08 Italie/P10000.jpg", plan.first { it.fichier.nom == "P10000.jpg" }.cible.relativeTo(dest).path)
        assertEquals("2020/2020-02/IMG_20200211_090000-2.jpg", plan.first { it.fichier.nom == "IMG_20200211_090000.jpg" && it.etat == Etat.DEPLACER }.cible.relativeTo(dest).path)
        val (n, e) = ranger(plan, r, true, p, s)
        assertEquals(3, n); assertEquals(emptyList<String>(), e)
        assertTrue(File(dest, "2004/2004-08 Italie/P10000.jpg.xmp").isFile)
        assertFalse(File(r, "Italie août 2004").exists())
        assertTrue(File(r, "DCIM/Camera").isDirectory)
        plan = planifierRangement(visibles(), dest, MODELES_RANGEMENT[0].third, r)
        assertEquals(emptyList<String>(), plan.filter { it.etat == Etat.DEPLACER }.map { it.fichier.chemin.path + " -> " + it.cible })
        val x = visibles()
        planifierNoms(x)
        assertEquals("2004-08-02_10-00-00.jpg", x.f("P10000.jpg").nouveau)
        val (k, e2) = renommer(x, p, s)
        assertEquals(4 to emptyList<String>(), k to e2)
        repeat(2) { assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs) }
        assertEquals(avant, etat(r).filterKeys { !it.startsWith(".MediaSort") })
        assertEquals(da, dossiers(r).filter { !it.startsWith(".MediaSort") }.toSet())
    }

    @Test fun nomDejaPris() {
        val a = img("a.jpg", 1); val b = img("b.jpg", 2)
        val h = sha(b)
        assertThrows(IOException::class.java) { deplacer(a, b) }
        assertEquals(h, sha(b)); assertTrue(a.isFile)
    }

    @Test fun doublonsEtCorbeille() {
        fun ecrire(n: String, c: String) = File(r, n).also { it.parentFile.mkdirs(); it.writeText(c) }
        ecrire("Download/a.pdf", "P".repeat(5000)); ecrire("Download/a(1).pdf", "P".repeat(5000)); ecrire("Doc/s/a.pdf", "P".repeat(5000))
        ecrire("Download/x.py", "Y"); ecrire("Doc/x.py", "Y")
        ecrire("Android/media/w/s/t/u/v.mp3", "M".repeat(200000)); ecrire("Music/v.mp3", "M".repeat(200000))
        ecrire("Doc/gros1.bin", "A".repeat(300000) + "x" + "B".repeat(300001)); ecrire("Doc/gros2.bin", "A".repeat(300000) + "xy" + "B".repeat(300000))
        ecrire("Download/vide1.txt", ""); ecrire("Download/vide2.txt", "")
        val avant = etat(r)
        val g = identiques(lister(r, true), p, s)
        assertEquals(3, g.size)
        assertEquals("Music/v.mp3", g[0].chemins[0].relativeTo(r).path)
        assertEquals(emptyList<File>(), g[0].jetables)
        assertEquals("Doc/s/a.pdf", g[1].chemins[0].relativeTo(r).path)
        assertEquals(2, g[1].jetables.size)
        assertEquals(emptyList<File>(), g[2].jetables)
        // la version à garder change au dernier moment : rien n'est jeté
        g[1].chemins[0].writeText("autre")
        assertEquals(0, jeterDoublons(g, g[1].jetables.toSet(), p, s).first.size)
        g[1].chemins[0].writeText("P".repeat(5000)); g[1].chemins[0].setLastModified(avant["Doc/s/a.pdf"]!!.second)
        val (ok, err) = jeterDoublons(g, g[1].jetables.toSet(), p, s)
        assertEquals(2, ok.size); assertTrue(err.isEmpty())
        assertEquals(2, Corbeille.contenu().size)
        assertEquals(2, annuler(dernierJournal()!!).retablis)
        assertEquals(avant, etat(r).filterKeys { !it.startsWith(".MediaSort") })
        assertEquals(0, Corbeille.contenu().size)
        jeterDoublons(g, g[1].jetables.toSet(), p, s)
        Corbeille.contenu().forEach { Corbeille.restaurer(it) }
        assertEquals(avant, etat(r).filterKeys { !it.startsWith(".MediaSort") })
        jeterDoublons(g, g[1].jetables.toSet(), p, s)
        Corbeille.contenu().forEach { Corbeille.supprimer(it) }
        assertEquals(0, Corbeille.contenu().size)
        assertEquals(2, annuler(dernierJournal()!!).erreurs.size)
    }

    @Test fun photosSemblables() {
        val a = img("a.jpg", 1, 1200, 900); img("b.jpg", 2, 1200, 900)
        cmd("python3", "-c", "import sys;from PIL import Image;Image.open(sys.argv[1]).resize((500,375)).save(sys.argv[2],quality=50)", a.path, File(r, "petit.jpg").path)
        val g = semblables(lister(r, true), emptyList(), p, s) { f ->
            val i = ImageIO.read(f)
            signature(reduireGris(i.getRGB(0, 0, i.width, i.height, null, 0, i.width), i.width, i.height), i.width, i.height)
        }
        assertEquals(1, g.size)
        assertEquals(listOf("a.jpg", "petit.jpg"), g[0].chemins.map { it.name })
    }

    @Test fun sauvegarde() {
        val o = File(r, "o"); val c = File(r, "c")
        for (n in listOf("a.txt", "s/b.txt", "s/c.txt", "d.txt", "vide")) File(o, n).also { it.parentFile.mkdirs(); it.writeText(if (n == "vide") "" else "contenu $n") }
        o.copyRecursively(c)
        assertTrue(comparerSauvegarde(o, c, p, s).complete)
        File(c, "a.txt").delete(); File(c, "s/b.txt").renameTo(File(c, "autre.txt")); File(c, "s/c.txt").writeText("contenu s/X.txt")
        val b = comparerSauvegarde(o, c, p, s)
        assertEquals(listOf("a.txt"), b.absents.map { it.name }); assertEquals(listOf("c.txt"), b.differents.map { it.name })
        assertEquals(listOf("autre.txt"), b.ailleurs.map { it.second.name }); assertFalse(b.complete)
        assertThrows(IOException::class.java) { comparerSauvegarde(o, File(o, "s"), p, s) }
    }

    @Test fun abimes() {
        val dec = object : Decodeur { override fun photo(f: File): String? = null; override fun film(f: File, video: Boolean): String? = null }
        val bons = listOf("a.jpg", "a.png", "a.gif", "a.bmp", "a.webp", "a.tif", "a.heic").map { img(it) } + film("v.mp4") + film("v.mov") + film("v.avi")
        val z = File(r, "z.zip")
        ZipOutputStream(z.outputStream()).use { it.putNextEntry(ZipEntry("a")); it.write("salut".repeat(999).toByteArray()) }
        assertEquals(emptyList<String>(), chercherAbimes(r, dec, p, s).filter { it.sante != Sante.OK }.map { it.fichier.name })
        for (f in bons + z) if (extension(f.name) != ".tif") f.writeBytes(f.readBytes().let { it.copyOf(it.size / 2) }) else f.delete()
        File(r, "h.jpg").writeText("<html>".repeat(50)); File(r, "zero.jpg").writeBytes(ByteArray(9999)); File(r, "p.pdf").writeText("%PDF-1.4 abc"); File(r, "vide.txt").writeText("")
        assertEquals(emptyList<String>(), chercherAbimes(r, dec, p, s).filter { it.sante !in setOf(Sante.ABIME, Sante.DOUTE) }.map { it.fichier.name })
    }
    /** Une image détaillée, enregistrée par Pillow avec les réglages [code]. */
    private fun detail(nom: String, code: String, mode: String = "RGB") = File(r, nom).also {
        cmd("python3", "-c", "import sys;from PIL import Image,ImageFilter;" +
            "i=Image.merge('RGB',[Image.effect_noise((1600,1200),90).filter(ImageFilter.GaussianBlur(k)) for k in (1,2,3)]).convert('$mode');i.save(sys.argv[1],$code)", it.path)
    }

    @Test fun jpegBrouilles() {
        val l = listOf("quality=90", "quality=90,subsampling=0", "quality=75,subsampling=1", "quality=90,progressive=True", "quality=60,progressive=True,subsampling=0",
            "quality=85,optimize=True", "quality=85,restart_marker_rows=1").mapIndexed { i, c -> detail("j$i.jpg", c) } +
            detail("gris.jpg", "quality=90", "L") + detail("cmjn.jpg", "quality=90", "CMYK")
        val hasard = java.util.Random(5)
        for (f in l) {
            val o = f.readBytes()
            assertEquals(f.name, false, jpegBrouille(o))
            for (k in 1..5) {
                val p = o.size * k / 6
                val bruit = ByteArray(4096).also(hasard::nextBytes)
                val cas = mapOf("bruit" to o.copyOf().also { bruit.copyInto(it, p) }, "zéros" to o.copyOf().also { it.fill(0, p, p + 4096) },
                    "manque" to o.copyOfRange(0, p) + o.copyOfRange(p + 4096, o.size))
                for ((n, x) in cas) assertEquals("${f.name} $n $k", true, jpegBrouille(x))
            }
        }
    }

    @Test fun brutsAbimes() {
        for (c in listOf("compression='raw'", "compression='tiff_deflate'", "compression='jpeg',quality=90")) {
            val f = detail("a.tif", c)
            assertNull(c, controlerBrut(f))
            val o = f.readBytes()
            f.writeBytes(o.copyOf(o.size / 2))
            assertNotNull(c, controlerBrut(f))
        }
        val f = detail("b.tif", "compression='raw'")
        cmd("python3", "-c", "import sys;from PIL import Image;i=Image.effect_noise((1600,1200),90);i.paste(0,(0,900,1600,1200));i.save(sys.argv[1],strip_size=9999999)", f.path)
        assertEquals("La fin du fichier est vide : copie peut-être interrompue", controlerBrut(f))
        // un aperçu JPEG brouillé dans un RAW
        val j = detail("j.jpg", "quality=90").readBytes()
        fun raf(x: ByteArray) = File(r, "x.raf").also {
            val t = ByteArray(200)
            "FUJIFILMCCD-RAW ".toByteArray().copyInto(t)
            java.nio.ByteBuffer.wrap(t).putInt(84, 200).putInt(88, x.size)
            it.writeBytes(t + x)
        }
        assertNull(controlerBrut(raf(j)))
        assertEquals("L’aperçu inclus dans la photo est brouillé", controlerBrut(raf(j.copyOf().also { it.fill(0, j.size / 2, j.size / 2 + 4096) })))
        assertNotNull(controlerBrut(raf(j).also { it.writeBytes(it.readBytes().copyOf(j.size / 2)) }))
    }

    @Test fun photosVoisines() {
        fun serie(dossier: String, prefixe: String, dates: List<String>) = dates.forEachIndexed { i, x ->
            exif("-DateTimeOriginal=$x 10:00:00", "-Model=D70", img("$dossier/$prefixe%04d.jpg".format(100 + i), i, 64, 48).path)
        }
        fun jours(vararg j: Int) = j.map { "2012:08:%02d".format(it) }
        serie("meme", "A", jours(10, 10, 10) + "2004:01:01" + jours(10, 10, 11))            // toutes du même jour
        serie("mois", "B", jours(10, 11, 12) + "2004:01:01" + jours(14, 15, 16))            // même mois
        serie("debut", "C", listOf("2004:01:01") + jours(10, 11, 12, 13))                   // rien avant : pas de preuve
        serie("voyage", "D", jours(1, 2, 3) + listOf("2012:09:20", "2012:09:21", "2012:09:22")) // deux séries
        serie("2004-01-01", "E", jours(10, 10, 10) + "2004:01:01" + jours(10, 10, 10))      // le dossier confirme
        serie("proche", "F", jours(1, 2, 3) + "2012:08:25" + jours(4, 5, 6))                // moins de 30 jours
        val l = lire()
        assertEquals(listOf("A0103.jpg", "B0103.jpg"), l.filter { Anomalie.VOISINS in it.anomalies }.map { it.nom }.sorted())
        val a = l.f("A0103.jpg")
        assertEquals(d(2012, 8, 10, 12), dateAEcrire(a)); assertEquals("photos voisines", a.source)
        assertFalse(aCocher(a)); assertTrue(dateDouteuse(a)); assertTrue(aCocher(l.f("A0102.jpg")))
        assertNull(dateAEcrire(l.f("B0103.jpg"))); assertTrue(aVerifier(l.f("B0103.jpg")))
        corrigerDates(listOf(a), true, p, s)
        assertEquals("2012:08:10 12:00:00", tag(a.chemin, "DateTimeOriginal"))
        assertEquals(1, lire().count { Anomalie.VOISINS in it.anomalies })
    }

    @Test fun meilleurePhoto() {
        val a = img("a.jpg", 1, 1200, 900)
        fun version(nom: String, code: String) = cmd("python3", "-c", "import sys;from PIL import Image,ImageFilter;i=Image.open(sys.argv[1]);$code.save(sys.argv[2],quality=90)", a.path, File(r, nom).path)
        version("floue.jpg", "i.filter(ImageFilter.GaussianBlur(4))"); version("petite.jpg", "i.resize((600,450))"); version("nette.jpg", "i.filter(ImageFilter.GaussianBlur(0.3))")
        val source = File(t, "source.jpg").also { a.copyTo(it) }
        a.delete()
        fun signer(f: File): Signature? {
            val i = ImageIO.read(f)
            val b = BufferedImage(512, 384, BufferedImage.TYPE_INT_RGB).also { it.createGraphics().drawImage(i, 0, 0, 512, 384, null) }
            val px = b.getRGB(0, 0, 512, 384, null, 0, 512)
            val gris = IntArray(px.size) { px[it] shr 8 and 255 }
            return signature(reduireGris(px, 512, 384), 512, 384)?.let { Signature(it.bits, i.width.toLong() * i.height, it.ratio, nettete(gris, 512, 384), zonesNettes(gris, 512, 384)) }
        }
        val g = semblables(lister(r, true), emptyList(), p, s, signer = ::signer)
        assertEquals(1, g.size)
        assertEquals(3, g[0].chemins.size)
        assertEquals("nette.jpg", g[0].proposee?.name)
        assertEquals("la plus nette", avantage(g[0].infos))
        assertEquals(emptyList<File>(), g[0].jetables)
        // la plus nette est abîmée : elle n'est plus proposée
        val h = semblables(lister(r, true), emptyList(), p, s, { it.name == "nette.jpg" }, ::signer)
        assertEquals("floue.jpg", h[0].proposee?.name)
        assertNull(semblables(lister(r, true), emptyList(), p, s, { true }, ::signer)[0].proposee)
        // une zone brouillée dans un HEIC ne compte pas comme de la netteté, un vrai flou compte toujours
        source.copyTo(a)
        version("brouillee.jpg", "[i.paste(Image.effect_noise((110,110),200),(500,400)),i][1]")
        val x = signer(File(r, "nette.jpg"))!!
        val y = signer(File(r, "brouillee.jpg"))!!
        val z = signer(File(r, "floue.jpg"))!!
        assertTrue(y.nettete > x.nettete * 1.2)
        val bon = img("bonne.heic", 1, 1200, 900).also { it.appendBytes(ByteArray(500000)) }
        val gate = img("gatee.heic", 1, 1200, 900)
        assertEquals(bon, meilleure(mapOf(gate to y, bon to x)))
        assertEquals(gate, meilleure(mapOf(gate to x, bon to z)))
    }
    @Test fun rafales() {
        val base = java.math.BigInteger.ZERO
        fun bits(n: Int, depart: Int = 0) = (depart until depart + n).fold(base) { b, i -> b.setBit(i) }
        val sig = HashMap<File, Signature>()
        fun photo(nom: String, heure: String?, b: java.math.BigInteger, appareil: String = "D70", ratio: Double = 1.5) {
            val f = img(nom, sig.size, 64, 48)
            if (heure != null) exif("-DateTimeOriginal=2015:07:14 $heure", "-Model=$appareil", f.path)
            sig[f] = Signature(b, 1000, ratio)
        }
        photo("a/1.jpg", "10:00:00", bits(0)); photo("a/2.jpg", "10:00:08", bits(60)); photo("a/3.jpg", "10:00:16", bits(60, 60))  // 120 bits entre 2 et 3
        photo("a/4.jpg", "10:00:24", bits(60, 20))                          // 80 bits de la 3
        photo("a/5.jpg", "10:00:35", bits(60, 22))                          // 11 s après, mais presque pareille que la 4
        photo("a/6.jpg", "10:00:40", bits(60, 50))                          // 56 bits de la 5 : la rafale 4-5-6
        photo("a/7.jpg", "10:00:52", bits(60, 80))                          // trop tard
        photo("b/8.jpg", "10:00:01", bits(60, 150)); photo("b/9.jpg", "10:00:02", bits(60, 180), "Autre"); photo("b/10.jpg", null, bits(60, 170))
        photo("c/11.jpg", "11:00:00", bits(60, 196)); photo("c/12.jpg", "11:00:01", bits(40, 210), ratio = 0.66)
        val g = semblables(sig.keys.toList(), emptyList(), p, s) { sig[it] }
        assertEquals(setOf(setOf("1.jpg", "2.jpg"), setOf("4.jpg", "5.jpg", "6.jpg")), g.map { x -> x.chemins.map { it.name }.toSet() }.toSet())
        assertTrue(g.all { it.jetables.isEmpty() })
    }
    @Test fun deuxiemeDate() {
        for (e in listOf("jpg", "png", "webp", "tif")) img("k.$e").also { exif("-Model=KAZAM", "-EXIF:DateTimeOriginal=2014:10:05 16:20:30", "-EXIF:CreateDate=2002:12:08 12:00:00", it.path) }
        img("recente.jpg").also { exif("-Model=D70", "-EXIF:DateTimeOriginal=2004:05:05 16:20:30", "-EXIF:CreateDate=2015:12:08 12:00:00", it.path) }
        img("bonne.jpg").also { exif("-Model=D70", "-EXIF:DateTimeOriginal=2014:10:05 16:20:30", "-EXIF:CreateDate=2014:10:05 16:20:30", it.path) }
        r.listFiles()!!.filter { it.isFile }.forEach { it.setLastModified(enMillis(d(2014, 10, 5, 16, 20, 30))) }
        val avant = etat(r)
        val l = lire().filter(::interneACorriger)
        assertEquals(setOf("k.jpg", "k.png", "k.webp", "k.tif", "recente.jpg"), l.map { it.nom }.toSet())
        assertEquals(listOf("recente.jpg"), l.filter { !aCocher(it) }.map { it.nom })
        assertTrue(l.all(::dateDouteuse))
        val c = corrigerDates(l.filter(::aCocher), true, p, s)
        assertEquals(emptyList<String>(), c.erreurs); assertEquals(4, c.internes)
        for (e in listOf("jpg", "png", "webp", "tif")) {
            assertEquals("2014:10:05 16:20:30", tag(File(r, "k.$e"), "EXIF:CreateDate"))
            assertEquals("2014:10:05 16:20:30", tag(File(r, "k.$e"), "EXIF:DateTimeOriginal"))
        }
        assertEquals(listOf("recente.jpg"), lire().filter(::interneACorriger).map { it.nom })
        annuler(dernierJournal()!!)
        assertEquals(avant, etat(r).filterKeys { !it.startsWith(".MediaSort") })
    }
    @Test fun conflitsDeNom() {
        val x = d(2016, 1, 2, 9, 31, 4)
        for ((a, b) in listOf("IMG_20160103_214446.JPG" to "IMG_20160102_093104.JPG", "2016-01-05 10.11.12 plage.png" to "2016-01-02 09.31.04 plage.png",
            "PXL_20160109_101112345.jpg" to "PXL_20160102_093104345.jpg", "9-1-2016 plage.jpg" to "02-01-2016 plage.jpg", "20160109.jpg" to "20160102.jpg",
            "9 janvier 2016.jpg" to null, "cousins 1984.jpg" to null, "DSC01234.jpg" to null)) assertEquals(a, b, remplacerDate(a, x))
        fun photo(nom: String, prise: String?, modif: LocalDateTime) = img(nom, nom.length).also {
            if (prise != null) exif("-Model=D70", "-EXIF:DateTimeOriginal=$prise", "-EXIF:CreateDate=$prise", it.path)
            it.setLastModified(enMillis(modif))
        }
        photo("IMG_20160103_214446.jpg", "2016:01:02 09:31:04", x); photo("IMG_20160102_093104.jpg", null, x)
        photo("IMG_20180506_101112.jpg", "2002:12:08 12:00:00", d(2018, 5, 6, 10, 11, 12))      // horloge jamais réglée
        photo("IMG_20180507_101112.jpg", "2015:01:01 00:12:00", d(2018, 5, 7, 10, 11, 12))
        photo("IMG_20190714_100000.jpg", "2017:07:14 10:00:00", d(2017, 7, 14, 10))             // plus d'un an d'écart
        photo("IMG_20190810_100000.jpg", "2019:08:03 10:00:00", d(2019, 8, 10, 10))             // la date du fichier confirme le nom
        photo("PXL_20200101_230000123.jpg", "2020:01:02 00:00:00", d(2020, 1, 2))               // heure universelle : pas un conflit
        photo("IMG_20210304_101112.jpg", null, d(2021, 3, 4, 10, 11, 12))                       // pas d'EXIF : date du nom
        val avant = etat(r)
        val l = lire()
        assertEquals(setOf("IMG_20160103_214446.jpg", "IMG_20190714_100000.jpg", "IMG_20190810_100000.jpg"), l.filter(::conflitNom).map { it.nom }.toSet())
        for (n in listOf("IMG_20180506_101112.jpg", "IMG_20180507_101112.jpg", "IMG_20210304_101112.jpg")) l.f(n).let {
            assertEquals(n, it.duNom!!.d, dateAEcrire(it)); assertTrue(n, interneACorriger(it) && aCocher(it))
        }
        img("Alpes février 2020/IMG_20210305_101112.jpg", 3); img("Alpes février 2020/IMG_20200210_101112.jpg", 4)
        lire().let { assertFalse(aCocher(it.f("IMG_20210305_101112.jpg"))); assertTrue(aCocher(it.f("IMG_20200210_101112.jpg"))) }
        File(r, "Alpes février 2020").deleteRecursively()
        assertFalse(aCorriger(l.f("PXL_20200101_230000123.jpg")))
        assertEquals(setOf("IMG_20190714_100000.jpg", "IMG_20190810_100000.jpg"), l.filter { aCorriger(it) && !aCocher(it) }.map { it.nom }.toSet())
        val c = corrigerDates(l.filter { aCorriger(it) && aCocher(it) }, true, p, s)
        assertEquals(emptyList<String>(), c.erreurs); assertEquals(1, c.renommes); assertEquals(4, c.internes)
        // le nom juste était déjà pris : rien n'est écrasé
        assertEquals("2016:01:02 09:31:04", tag(File(r, "IMG_20160102_093104-2.jpg"), "EXIF:DateTimeOriginal"))
        assertEquals("2018:05:06 10:11:12", tag(File(r, "IMG_20180506_101112.jpg"), "EXIF:DateTimeOriginal"))
        assertEquals("2021:03:04 10:11:12", tag(File(r, "IMG_20210304_101112.jpg"), "EXIF:DateTimeOriginal"))
        assertEquals(2, lire().count(::aCorriger))
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
        assertEquals(avant, etat(r).filterKeys { !it.startsWith(".MediaSort") })
    }
    @Test fun dateDuNomSansExif() {
        for ((n, v) in listOf("1388765432123.jpg" to "03/01/2014 17:10:32", "FB_IMG_1465412345678.jpg" to "08/06/2016 20:59:05", "IMG_190714_153012.jpg" to "14/07/2019 15:30:12",
            "14072019.jpg" to "14/07/2019", "2019-7-4.jpg" to "04/07/2019", "14 juil. 2019.jpg" to "14/07/2019", "Jul 14, 2019.jpg" to "14/07/2019", "3 Aug 2012.jpg" to "03/08/2012",
            "IMG-20190714-WA0001.jpg" to "14/07/2019", "cousins 1984.jpg" to "1984", "Snapchat-1234567890.jpg" to null, "received_1234567890123456.jpeg" to null, "DSC01234.jpg" to null,
            "9999999999999.jpg" to null)) assertEquals(n, v, dateDuNomLarge(n)?.texte())
        assertEquals("01/01/1984", dateChoisieDuNom("cousins 1984.jpg")?.texte())
        val w = img("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/IMG-20190714-WA0001.jpg")
        img("FB_IMG_1465412345678.jpg"); img("cousins 1984.jpg")
        img("1388765432123.jpg", 3).also { exif("-EXIF:DateTimeOriginal=2010:01:01 10:00:00", it.path) }
        val l = analyser(r, false, p, s)
        assertEquals(4, l.size)
        // la photo d'une application est proposée, jamais cochée d'office ; un nom moins sûr ne contredit pas l'EXIF
        assertTrue(l.f(w.name).let { interneACorriger(it) && !aCocher(it) })
        assertTrue(l.f("FB_IMG_1465412345678.jpg").let { interneACorriger(it) && aCocher(it) })
        assertFalse(Anomalie.NOM in l.f("1388765432123.jpg").anomalies)
        l.f("cousins 1984.jpg").let { assertTrue(aVerifier(it)); it.manuelle = dateChoisieDuNom(it.nom); evaluer(it) }
        val c = corrigerDates(l.filter(::interneACorriger), true, p, s)
        assertEquals(emptyList<String>(), c.erreurs); assertEquals(3, c.internes)
        assertEquals("2019:07:14 12:00:00", tag(w, "EXIF:DateTimeOriginal"))
        assertEquals("1984:01:01 12:00:00", tag(File(r, "cousins 1984.jpg"), "EXIF:DateTimeOriginal"))
    }
}

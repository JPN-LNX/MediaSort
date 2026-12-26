package fr.mediasort.moteur

import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.awt.Color
import java.awt.Font
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.Random
import java.util.concurrent.atomic.AtomicInteger
import javax.imageio.ImageIO

/** Lecture des scans, avec le même lecteur (Tesseract) que l'application, installé sur l'ordinateur. */
class ScansTest {
    private lateinit var r: File
    private val p: Progression = { _, _, _ -> }
    private val s: Stop = { false }
    private val lectures = AtomicInteger()

    @Before fun debut() {
        r = Files.createTempDirectory("ms").toFile().canonicalFile
        Lieux.base = File(r, ".MediaSort"); Lieux.volumes = listOf(r)
    }
    @After fun fin() { r.deleteRecursively() }

    private inner class Page(val b: BufferedImage) : ImageALire {
        override fun gris(cote: Int): Gris {
            val k = minOf(1.0, cote.toDouble() / maxOf(b.width, b.height)); val l = (b.width * k).toInt(); val h = (b.height * k).toInt()
            val x = BufferedImage(l, h, BufferedImage.TYPE_INT_RGB); x.createGraphics().apply { setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC); drawImage(b.getScaledInstance(l, h, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null) }
            return Gris(IntArray(l * h) { i -> x.getRGB(i % l, i / l).let { ((it shr 16 and 255) * 11 + (it shr 8 and 255) * 16 + (it and 255) * 5) / 32 } }, l, h)
        }
        override fun tourner(degres: Float) = Page(tourne(b, degres.toDouble(), Color.WHITE))
        override fun mots(): List<Pair<String, Float>> {
            lectures.incrementAndGet()
            val f = File.createTempFile("page", ".png"); ImageIO.write(b, "png", f)
            try {
                val x = ProcessBuilder("tesseract", f.path, "-", "-l", "fra", "tsv").redirectError(ProcessBuilder.Redirect.DISCARD).apply { environment()["OMP_THREAD_LIMIT"] = "1" }.start()
                return x.inputStream.bufferedReader().readLines().drop(1).map { it.split('\t') }.filter { it.size > 11 && it[11].isNotBlank() }.map { it[11] to it[10].toFloat() }
            } finally { f.delete() }
        }
    }

    private fun tourne(b: BufferedImage, degres: Double, fond: Color): BufferedImage {
        val a = Math.toRadians(degres); val c = Math.abs(Math.cos(a)); val n = Math.abs(Math.sin(a))
        val l = (b.width * c + b.height * n).toInt(); val h = (b.width * n + b.height * c).toInt()
        return BufferedImage(l, h, BufferedImage.TYPE_INT_RGB).also { it.createGraphics().apply {
            color = fond; fillRect(0, 0, l, h); setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            translate(l / 2.0, h / 2.0); rotate(a); drawImage(b, -b.width / 2, -b.height / 2, null) } }
    }

    private fun page(vararg lignes: String) = BufferedImage(1654, 2339, BufferedImage.TYPE_INT_RGB).also { it.createGraphics().apply {
        color = Color(250, 250, 248); fillRect(0, 0, 1654, 2339); color = Color(28, 28, 32); setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        lignes.forEachIndexed { i, t -> font = Font(Font.SANS_SERIF, Font.PLAIN, if (i == 0) 50 else 34); drawString(t, 170, 260 + i * 70) } } }

    /** Une feuille posée sur une table, un peu de travers, avec une ombre et du grain. */
    private fun photo(b: BufferedImage, degres: Double): BufferedImage {
        val x = BufferedImage(1900, 2500, BufferedImage.TYPE_INT_RGB); val g = x.createGraphics()
        for (i in 0 until 1900) { g.color = Color((120 + 20 * Math.sin(i / 23.0)).toInt(), (82 + 20 * Math.sin(i / 23.0)).toInt(), (52 + 20 * Math.sin(i / 23.0)).toInt()); g.drawLine(i, 0, i, 2500) }
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
        val t = g.transform; g.translate(950, 1250); g.rotate(Math.toRadians(degres)); g.scale(.75, .75); g.drawImage(b, -b.width / 2, -b.height / 2, null); g.transform = t
        g.paint = GradientPaint(0f, 0f, Color(0, 0, 0, 10), 1900f, 0f, Color(0, 0, 0, 120)); g.fillRect(0, 0, 1900, 2500)
        val h = Random(4)
        for (i in 0 until 1900 * 2500) {
            val c = x.getRGB(i % 1900, i / 1900)
            val n = (h.nextGaussian() * 5).toInt()
            fun k(d: Int): Int = ((c shr d and 255) + n).coerceIn(0, 255) shl d
            x.setRGB(i % 1900, i / 1900, k(16) or k(8) or k(0))
        }
        return x
    }

    private val lecteur = object : LecteurScans {
        override fun pages(f: File) = sequence { yield(Page(ImageIO.read(f) ?: throw java.io.IOException("illisible"))) }
        override fun ressembleAUnPapier(f: File): Boolean {
            val b = ImageIO.read(f) ?: return false
            val x = BufferedImage(200, 200, BufferedImage.TYPE_INT_RGB)
            x.createGraphics().drawImage(b.getScaledInstance(200, 200, java.awt.Image.SCALE_AREA_AVERAGING), 0, 0, null)
            return ressembleAUnPapier(IntArray(40000) { x.getRGB(it % 200, it / 200) })
        }
    }

    private val facture = page("EDF - Service client", "Facture n° 12345 du 12 mars 2024", "Référence client : 88 231 77", "Consommation électricité 312 kWh", "Total HT 54,20 €    TVA 10,84 €", "Montant TTC 65,04 €", "Prélèvement automatique le 28 mars 2024")
    private val ordonnance = page("Docteur Anne Dupont", "Médecin généraliste", "12 rue des Lilas, 69003 Lyon", "Ordonnance", "Paracétamol 1 g, un comprimé trois fois par jour", "Traitement pendant 5 jours")

    private fun tesseract() = assumeTrue("tesseract et son français doivent être installés",
        try { ProcessBuilder("tesseract", "--list-langs").redirectErrorStream(true).start().inputStream.bufferedReader().readText().contains("fra") } catch (_: java.io.IOException) { false })

    @Test fun litDansTousLesSens() {
        tesseract()
        for (a in listOf(0.0, 1.5, -5.0, 8.0, -11.0, 90.0, 180.0, 270.0, 94.0)) classer("scan", lireImage(Page(tourne(facture, a, Color.WHITE)), s)).let { assertEquals("scan tourné de $a : ${it.mots}", "Factures" to true, it.categorie to it.sure) }
        for (a in listOf(3.0, -7.0, 10.0)) classer("IMG", lireImage(Page(photo(ordonnance, a)), s)).let { assertEquals("photo penchée de $a : ${it.mots}", "Santé" to true, it.categorie to it.sure) }
    }

    @Test fun imagesOrdinairesSansTexte() {
        tesseract()
        val h = Random(2)
        val mur = BufferedImage(1500, 2000, BufferedImage.TYPE_INT_RGB).also { it.createGraphics().apply { paint = GradientPaint(0f, 0f, Color(230, 228, 220), 1500f, 2000f, Color(180, 178, 170)); fillRect(0, 0, 1500, 2000)
            color = Color(110, 100, 90); repeat(60) { drawOval(h.nextInt(1400), h.nextInt(1900), 20 + h.nextInt(280), 20 + h.nextInt(180)) }; color = Color(30, 110, 50); font = Font(Font.SANS_SERIF, Font.BOLD, 160); drawString("SORTIE", 300, 1000) } }
        assertEquals("", lireImage(Page(mur), s))
        val ciel = IntArray(40000) { if (it < 24000) 0x4A90D9 else 0x3F7D38 }
        assertFalse("paysage", ressembleAUnPapier(ciel)); assertFalse("nuit", ressembleAUnPapier(IntArray(40000) { 0x202020 })); assertTrue(ressembleAUnPapier(IntArray(40000) { if (it % 9 == 0) 0x222222 else 0xF0E4D0 }))
    }

    @Test fun rangeLesScansEtProposeLesPhotos() {
        tesseract()
        fun ecrire(b: BufferedImage, n: String) = File(r, n).also { it.parentFile.mkdirs(); ImageIO.write(b, "png", it); it.setLastModified(1516500000000) }
        ecrire(facture, "Scans/doc001.pdf"); ecrire(photo(ordonnance, 3.0), "DCIM/Camera/IMG_1.png"); ecrire(facture, "Pictures/Screenshots/Screenshot_1.png")
        File(r, "Scans/casse.pdf").writeText("%PDF"); File(r, "Scans/note.txt").writeText("facture")
        fun etat() = r.walk().filter { it.isFile && ".MediaSort" !in it.path && it.name != "memoire" }.associate { it.relativeTo(r).path to empreinte(it) + it.lastModified() }
        val avant = etat(); val dest = File(r, CLASSES); val m = File(r, ".MediaSort/memoire")
        fun chercher(photos: Boolean, stop: Stop = s) = chercherDocuments(r, dest, p, stop, lecteur, MemoireScans(m), photos)
        assertEquals("photos éteintes", mapOf("doc001.pdf" to Lecture.SCAN, "casse.pdf" to Lecture.SCAN, "note.txt" to Lecture.TEXTE), chercher(false).associate { it.fichier.nom to it.lecture })
        val l = chercher(true)
        assertEquals("captures jamais lues", setOf("doc001.pdf", "casse.pdf", "note.txt", "IMG_1.png"), l.map { it.fichier.nom }.toSet())
        l.single { it.lecture == Lecture.PHOTO }.let { assertEquals("Santé", it.classement.categorie); assertFalse("jamais cochée d'office", it.classement.sure) }
        assertTrue(l.single { it.fichier.nom == "doc001.pdf" }.classement.let { it.categorie == "Factures" && it.sure })
        assertEquals("lecture seule", avant, etat())
        val n = lectures.get(); assertEquals(4, chercher(true).size); assertEquals("rien n'est relu", n, lectures.get())
        assertFalse("le texte lu n'est pas gardé", m.readText().contains("Anne") || m.readText().contains("65,04"))
        assertEquals(4 to emptyList<String>(), ranger(planifierDocuments(l.map { it.fichier to it.classement.categorie.ifEmpty { "Banque" } }, dest), r, true, p, s, "Rangement des documents"))
        assertEquals("aucun contenu perdu", avant.values.sorted(), etat().values.sorted())
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs); assertEquals(avant, etat())
    }

    @Test fun memoire() {
        val m = File(r, "memoire"); val f = File(r, "a.pdf").also { it.writeText("x") }
        fun n() = MemoireScans(m)
        repeat(2) { assertTrue(n().commencer(f)) }          // l'application a été arrêtée deux fois pendant la lecture
        assertFalse("un fichier qui bloque est laissé de côté", n().commencer(f))
        val g = File(r, "b.pdf").also { it.writeText("y") }
        repeat(5) { n().let { x -> assertTrue("arrêt voulu", x.commencer(g)); x.abandonner(g) } }
        n().noter(g, Classement("Santé", true, listOf("ordonnance", "docteur")))
        n().connu(g)!!.let { assertEquals("Santé", it.categorie); assertTrue(it.sure); assertEquals(listOf("ordonnance", "docteur"), it.mots) }
        g.writeText("modifié"); assertNull(n().connu(g))
        m.appendText("1\t12 34 /coup"); assertNull(n().connu(g))
    }
}

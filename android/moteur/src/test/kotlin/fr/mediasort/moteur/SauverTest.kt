package fr.mediasort.moteur

import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** « Faire la sauvegarde » et « Dossiers vides ou en double », y compris quand la clé ment, se remplit ou est arrachée. */
class SauverTest {
    private lateinit var t: File
    private lateinit var a: File
    private lateinit var b: File
    private var monte = false
    private val p: Progression = { _, _, _ -> }
    private val s: Stop = { false }

    @Before fun debut() {
        t = Files.createTempDirectory("ms").toFile().canonicalFile
        a = File(t, "tel").also { it.mkdirs() }
        b = Files.createTempDirectory(File("/dev/shm").takeIf { it.isDirectory }?.toPath() ?: t.toPath(), "ms").toFile()
        Lieux.base = File(a, ".MediaSort"); Lieux.volumes = listOf(a, b)
    }
    @After fun fin() {
        if (monte) cmd("umount", "-l", File(t, "cle").path)
        t.deleteRecursively(); b.deleteRecursively()
    }
    private fun cmd(vararg x: String) = try { ProcessBuilder(*x).redirectErrorStream(true).start().let { it.inputStream.readBytes(); it.waitFor() == 0 } } catch (_: IOException) { false }
    private fun f(n: String, c: String, date: Long = 1516500000000) = File(a, n).also { it.parentFile.mkdirs(); it.writeText(c); it.setLastModified(date) }
    private fun etat(d: File) = d.walk().filter { "/.MediaSort" !in it.path }.associate { it.relativeTo(d).path to if (it.isFile) empreinte(it) + it.lastModified() else "" }
    private fun sauve(d: File) = File(d, "$SAUVEGARDE/Tel").walk().filter { it.isFile }.associate { it.relativeTo(File(d, "$SAUVEGARDE/Tel")).path to it.readText() }
    private fun plan(c: Coffre, r: File = a) = preparerSauvegarde(r, c, "Tel", p, s)
    private fun semer(n: Int, g: Random, max: Int = 80_000) = repeat(n) {
        f("d${g.nextInt(6)}/${listOf("é", "a b", "x", "🎄").random(g)}${it}.${listOf("jpg", "pdf", "db").random(g)}", "").let { x -> x.writeBytes(g.nextBytes(g.nextInt(max))); x.setLastModified(1_400_000_000_000 + g.nextLong(300_000_000_000)) }
    }
    private fun complete(d: File) = comparerSauvegarde(a, File(d, "$SAUVEGARDE/Tel"), p, s)

    @Test fun suivre() {
        f("DCIM/a.jpg", "a"); f("DCIM/b.jpg", "b"); f("Docs/c.pdf", "c"); f("vide.txt", ""); f("Docs/quoi ? : non.pdf", "q"); f("Docs/fin.", "p"); f(".cache/x", "x")
        f("Android/media/com.whatsapp/Media/w.jpg", "w"); f("Android/media/com.whatsapp/Databases/msgstore-2026-12-01.1.db.crypt14", "z"); f("Android/data/x/y", "y")
        val c = CoffreFichiers(b)
        val avant = etat(a)
        var l = plan(c)
        assertEquals(7 to 0, l.copies.size to l.aJour)
        assertTrue(File(b, SAUVEGARDE).list().isNullOrEmpty())
        assertEquals(7, sauvegarder(l, c, p, s).copies)
        assertEquals(avant, etat(a))
        assertEquals(setOf("DCIM/a.jpg", "DCIM/b.jpg", "Docs/c.pdf", "vide.txt", "Docs/quoi _ _ non.pdf", "Docs/fin_", "Android/media/com.whatsapp/Media/w.jpg").sorted(), sauve(b).keys.sorted())
        l = plan(c); assertEquals(0 to 7, l.copies.size to l.aJour)
    }

    @Test fun changements() {
        f("DCIM/a.jpg", "a"); f("DCIM/b.jpg", "b"); f("DCIM/c.jpg", "ccc"); f("Docs/d.pdf", "dddd"); f("Docs/e.pdf", "e")
        val c = CoffreFichiers(b)
        sauvegarder(plan(c), c, p, s)
        f("DCIM/a.jpg", "A", 1516600000000)                                 // modifié, même taille
        File(a, "DCIM/c.jpg").let { File(a, "Tri").mkdirs(); it.renameTo(File(a, "Tri/c2.jpg")) }     // rangé ailleurs
        File(a, "Docs/e.pdf").delete()
        f("DCIM/n.jpg", "n")
        val l = plan(c)
        assertEquals(mapOf("DCIM/a.jpg" to EtatCopie.CHANGE, "Tri/c2.jpg" to EtatCopie.BOUGE, "DCIM/n.jpg" to EtatCopie.NOUVEAU), l.copies.associate { it.source.relativeTo(a).path to it.etat })
        assertEquals(2 to 1, l.aJour to l.disparus)
        val r = sauvegarder(l, c, p, s)
        assertEquals(listOf(2, 1, 0), listOf(r.copies, r.bouges, r.erreurs.size))
        assertEquals(mapOf("DCIM/a.jpg" to "A", "DCIM/b.jpg" to "b", "DCIM/n.jpg" to "n", "Tri/c2.jpg" to "ccc", "Docs/d.pdf" to "dddd", "Docs/e.pdf" to "e"), sauve(b))
        assertEquals(listOf("a"), File(b, "$SAUVEGARDE/Anciennes versions").walk().filter { it.isFile }.map { it.readText() }.toList())
        // index perdu : les contenus sont comparés, rien n'est recopié
        File(b, "$SAUVEGARDE/Index").deleteRecursively()
        assertEquals(0, plan(c).copies.size)
        // un seul dossier du téléphone : la même arborescence, et le reste n'est pas « effacé »
        val d = plan(c, File(a, "Docs"))
        assertEquals(listOf(0, 1, 1), listOf(d.copies.size, d.aJour, d.disparus))
        // copie abîmée par la clé, de même taille, sans index : remplacée, l'abîmée est gardée à part
        File(b, "$SAUVEGARDE/Tel/DCIM/b.jpg").writeText("X")
        sauvegarder(plan(c), c, p, s)
        assertEquals("b", sauve(b)["DCIM/b.jpg"])
        assertTrue(complete(b).complete)
    }

    /** Une clé qui écrit mal, refuse ou s'arrache : jamais une mauvaise copie sous un vrai nom, jamais une bonne effacée. */
    @Test fun cleMenteuse() {
        for (k in 1..25) {
            val g = Random(k)
            a.listFiles()!!.forEach { it.deleteRecursively() }; b.listFiles()!!.forEach { it.deleteRecursively() }
            semer(60, g, 20_000)
            val vraie = CoffreFichiers(b)
            sauvegarder(plan(vraie), vraie, p, s)
            val anciens = File(b, SAUVEGARDE).walk().filter { it.isFile && "/Index/" !in it.path }.map(::empreinte).toSet()
            // du changement
            a.walk().filter { it.isFile && "/.MediaSort" !in it.path }.toList().forEach { x ->
                when (g.nextInt(4)) { 0 -> x.writeBytes(g.nextBytes(g.nextInt(20_000))); 1 -> x.renameTo(File(x.parentFile, "r_" + x.name)); 2 -> x.delete() }
            }
            semer(30, g, 20_000)
            val avant = etat(a)
            var mort = false
            val menteuse = object : Coffre by vraie {
                fun panne() { if (mort || g.nextInt(12) == 0) throw IOException("erreur d'entrée-sortie") ; if (k % 3 == 0 && g.nextInt(120) == 0) mort = true }
                override fun disponible() = !mort
                override fun lire(p: String) = run { panne(); vraie.lire(p) }
                override fun effacer(p: String) { panne(); vraie.effacer(p) }
                override fun deplacer(a: String, b: String) { panne(); vraie.deplacer(a, b) }
                override fun ecrire(p: String, date: Long, contenu: (java.io.OutputStream) -> Unit) {
                    panne()
                    vraie.ecrire(p, date, contenu)
                    if (g.nextInt(6) == 0) File(b, p).let { x -> if (x.length() > 0) java.io.RandomAccessFile(x, "rw").use { it.seek(x.length() / 2); val v = it.read(); it.seek(x.length() / 2); it.write(v xor 1) } }
                }
            }
            val r = try { sauvegarder(preparerSauvegarde(a, menteuse, "Tel", p, s), menteuse, p, s) } catch (_: IOException) { null }
            assertEquals("l'original ne bouge pas", avant, etat(a))
            val la = File(b, SAUVEGARDE).walk().filter { it.isFile && "/Index/" !in it.path && !it.name.endsWith(".tmp") }.toList()
            assertTrue("tour $k : ancienne copie perdue", la.map(::empreinte).toSet().containsAll(anciens))
            val originaux = a.walk().filter { it.isFile }.map(::empreinte).toSet() + anciens
            assertTrue("tour $k : mauvaise copie sous un vrai nom", la.all { empreinte(it) in originaux })
            // clé réparée : tout se complète
            val fin = sauvegarder(plan(vraie), vraie, p, s)
            assertEquals("tour $k (${r?.erreurs?.size})", emptyList<String>(), fin.erreurs)
            assertTrue(complete(b).complete)
            assertEquals(0, plan(vraie).copies.size)
            assertTrue(File(b, "$SAUVEGARDE/Tel").walk().none { it.name.endsWith(".tmp") })
        }
    }

    @Test fun clePleine() {
        val cle = File(t, "cle").also { it.mkdirs() }
        assumeTrue(cmd("mount", "-t", "tmpfs", "-o", "size=3m", "tmpfs", cle.path)); monte = true
        semer(200, Random(4))
        val c = CoffreFichiers(cle)
        val r = sauvegarder(plan(c), c, p, s)
        assertTrue("${r.copies} ${r.erreurs.size}", r.copies > 20 && r.erreurs.size > 20)
        assertTrue(r.erreurs[0], "place" in r.erreurs[0])
        assertTrue(cle.walk().none { it.name.endsWith(".tmp") })
        assertTrue(sauve(cle).size == r.copies && complete(cle).let { it.differents.isEmpty() && it.absents.size == r.erreurs.size })
        assertTrue(cmd("mount", "-o", "remount,size=60m", cle.path))
        assertEquals(0, sauvegarder(plan(c), c, p, s).erreurs.size)
        assertTrue(complete(cle).complete)
    }

    @Test fun tuer() {
        val g = Random(8)
        var coupes = 0
        val connus = HashSet<String>()
        for (k in 1..12) {
            semer(250, g, 200_000)
            a.walk().filter { it.isFile && g.nextInt(5) == 0 && "/.MediaSort" !in it.path }.toList().forEach { it.renameTo(File(it.parentFile, "$k" + it.name)) }
            val avant = etat(a)
            connus += a.walk().filter { it.isFile }.map(::empreinte)
            val x = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"), "-Dfile.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8",
                "fr.mediasort.moteur.SauverTestKt", a.path, b.path).redirectError(ProcessBuilder.Redirect.INHERIT).start()
            assertEquals("pret", x.inputStream.bufferedReader().readLine())
            if (!x.waitFor(50 + g.nextLong(900), TimeUnit.MILLISECONDS)) { x.destroyForcibly().waitFor(); coupes++ }
            assertEquals(avant, etat(a))
            assertTrue("copie incomplète sous un vrai nom", File(b, SAUVEGARDE).walk().filter { it.isFile && it.length() > 0 && "/Index/" !in it.path && !it.name.endsWith(".tmp") }.all { empreinte(it) in connus })
            val c = CoffreFichiers(b)
            if (k % 3 == 0) { assertEquals(0, sauvegarder(plan(c), c, p, s).erreurs.size); assertTrue(complete(b).complete) }
        }
        println("sauvegardes coupées : $coupes")
        assertTrue(coupes >= 5)
    }

    @Test fun dossiers() {
        File(a, "Vide/x/y").mkdirs(); f("Vide/x/Thumbs.db", "t"); File(a, "Music").mkdirs(); File(a, "DCIM/Camera").mkdirs(); File(a, "Pas/vide").mkdirs(); f("Pas/.nomedia", "")
        for (d in listOf("Italie", "Sauvegarde/Italie", "Italie (1)")) { f("$d/a.jpg", "aa"); f("$d/s/b.jpg", "bb"); f("$d/s/Thumbs.db", d) }
        f("Presque/a.jpg", "aa"); f("Presque/s/b.jpg", "bX"); f("DCIM/Camera/1.jpg", "1"); f("Copie cam/1.jpg", "1"); f("Seul/2.jpg", "2"); f("Android/media/z/2.jpg", "2")
        val avant = etat(a)
        var r = chercherDossiers(a, p, s)
        fun n(x: File) = x.relativeTo(a).path
        assertEquals(setOf("Vide", "Pas/vide"), r.vides.map(::n).toSet())
        assertEquals(setOf(listOf("Italie", "Italie (1)", "Sauvegarde/Italie"), listOf("DCIM/Camera", "Copie cam")), r.doubles.map { g -> g.chemins.map(::n) }.toSet())
        val g = r.doubles.first { it.chemins.size == 3 }
        // tout coché : il en reste toujours un ; un dossier habituel ne part pas
        val (ok, e) = retirerDossiers(r, (r.vides + g.chemins + File(a, "DCIM/Camera")).toSet(), p, s)
        assertEquals(setOf("Vide", "Pas/vide"), ok.map(::n).toSet()); assertEquals(4, e.size)
        assertFalse(File(a, "Vide").exists())
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs); assertEquals(avant, etat(a))
        // le gardé change au dernier moment
        r = chercherDossiers(a, p, s)
        f("Italie/a.jpg", "a2")
        assertEquals(1, retirerDossiers(r, setOf(File(a, "Italie (1)")), p, s).first.size)       // identique à Sauvegarde/Italie
        assertEquals(0, retirerDossiers(r, setOf(File(a, "Sauvegarde/Italie")), p, s).first.size)
        f("Italie/a.jpg", "aa")
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
        assertEquals(avant, etat(a))
    }
}

fun main(x: Array<String>) {
    val a = File(x[0])
    Lieux.base = File(a, ".MediaSort"); Lieux.volumes = listOf(a, File(x[1]))
    val p: Progression = { _, _, _ -> }
    println("pret")
    val c = CoffreFichiers(File(x[1]))
    sauvegarder(preparerSauvegarde(a, c, "Tel", p) { false }, c, p) { false }
}

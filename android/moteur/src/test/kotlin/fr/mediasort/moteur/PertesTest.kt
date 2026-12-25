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

/**
 * Pannes provoquées pendant « Tout rassembler ». Règle unique : aucun contenu ne disparaît jamais,
 * et l'annulation remet chaque fichier à sa place, avec son contenu et sa date.
 */
class PertesTest {
    private lateinit var t: File
    private lateinit var a: File        // mémoire du téléphone
    private lateinit var b: File        // carte mémoire : un vrai autre système de fichiers
    private val montes = ArrayList<File>()
    private val p: Progression = { _, _, _ -> }
    private val s: Stop = { false }

    @Before fun debut() {
        t = Files.createTempDirectory("ms").toFile().canonicalFile
        a = File(t, "tel").also { it.mkdirs() }
        b = Files.createTempDirectory(File("/dev/shm").takeIf { it.isDirectory }?.toPath() ?: t.toPath(), "ms").toFile()
        regler(a, b)
    }
    @After fun fin() {
        montes.forEach { cmd("umount", "-l", it.path) }
        cmd("chattr", "-R", "-i", t.path)
        t.deleteRecursively(); b.deleteRecursively()
    }

    private fun cmd(vararg x: String) = try { ProcessBuilder(*x).redirectErrorStream(true).start().let { it.inputStream.readBytes(); it.waitFor() == 0 } } catch (_: IOException) { false }
    private fun petit(nom: String, taille: String): File = File(t, nom).also {
        it.mkdirs()
        assumeTrue(cmd("mount", "-t", "tmpfs", "-o", "size=$taille", "tmpfs", it.path))
        montes += it
    }

    private fun contenu(d: File) = d.walk().filter { it.isFile && "/.MediaSort/" !in it.path }
    private fun etat(vararg d: File) = d.flatMap { r -> r.walk().filter { "/.MediaSort" !in it.path }.map { it.path to if (it.isFile) empreinte(it) + it.lastModified() else "" } }.toMap()
    private fun compte(vararg d: File) = d.flatMap { contenu(it).map(::empreinte) }.groupingBy { it }.eachCount()
    private fun rienPerdu(avant: Map<String, Int>, vararg d: File, exact: Boolean = false) {
        val apres = compte(*d)
        for ((h, n) in avant) assertTrue("contenu perdu", (apres[h] ?: 0) >= n)
        if (exact) assertEquals(avant, apres)
    }

    /** Noms difficiles, contenus parfois identiques, fichiers vides, dossiers profonds. */
    private fun semer(d: File, n: Int, g: Random, max: Int = 60_000) {
        val dossiers = listOf("", "DCIM/Camera", "Download", "Vacances d'été", "Vacances d'été/Jour 1/Matin", "Ae\u0301roport", "A\u00e9roport", "a \"b\" \\ c", "日本", "🎄 Noël", "x".repeat(200))
        val noms = listOf("IMG_0001", "img_0001", "\u00e9te\u0301", "e\u0301t\u00e9", "\u00c9T\u00c9", "a (2)", "a", " espace ", "a\nb", "🎄".repeat(61), "l".repeat(250), "é".repeat(125), "100%", "a.b.c", "-rf")
        val ext = listOf(".jpg", ".JPG", ".mp4", ".pdf", ".mp3", ".png", ".txt", ".heic", ".xmp", ".lrc", ".srt", ".aae")
        val commun = g.nextBytes(20_000)
        repeat(n) {
            val f = File(File(d, dossiers.random(g)), noms.random(g) + (if (g.nextInt(3) == 0) "" else "_${g.nextInt(40)}") + ext.random(g))
            if (f.name.toByteArray().size > 255 || f.exists()) return@repeat
            f.parentFile.mkdirs()
            f.writeBytes(when (g.nextInt(12)) { 0 -> ByteArray(0); 1 -> commun; else -> g.nextBytes(g.nextInt(1, max)) })
            f.setLastModified(1_400_000_000_000 + g.nextLong(300_000_000_000))
        }
    }

    private fun plan(r: File, dest: File, garder: Boolean = false) =
        planifierRassemblement(chercherEparpilles(r, dest, p, s).origines, dest, GENRES_RASSEMBLES.keys, false, garder)

    @Test fun nomsDifficiles() {
        for (k in 1..30) {
            val g = Random(k)
            val r = File(a, "t$k").also { it.mkdirs() }
            regler(r, b)
            semer(r, 250, g)
            val dest = File(if (k % 3 == 0) b else r, "$RASSEMBLE")
            // des fichiers sont déjà là, avec les mêmes noms
            if (k % 2 == 0) semer(File(dest, "Images"), 60, g)
            val avant = etat(r, b)
            val n = compte(r, b)
            val l = plan(r, dest, k % 5 == 0)
            assertEquals("deux fichiers vers le même nom", l.size, l.map { it.cible.path }.toSet().size)
            val (ok, e) = ranger(l, r, true, p, s, "Rassemblement")
            assertEquals(emptyList<String>(), e)
            assertEquals(l.size, ok)
            rienPerdu(n, r, b, exact = true)
            assertEquals("relance sans effet", 0, plan(r, dest).size)
            assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
            assertEquals(avant, etat(r, b))
            r.deleteRecursively(); dest.deleteRecursively()
        }
    }

    /** L'application est tuée net (kill -9) à un moment au hasard, puis parfois encore pendant l'annulation. */
    private fun tuer(autre: Boolean) {
        val g = Random(if (autre) 1 else 2)
        var coupes = 0
        var enAnnulant = 0
        var duree = 1500L
        for (k in 1..25) {
            val r = File(a, "t$k").also { it.mkdirs() }
            val dest = File(if (autre) b else r, RASSEMBLE)
            regler(r, b)
            semer(r, 500, g, 150_000)
            val avant = etat(r, b)
            val n = compte(r, b)
            if (!enfant(r, dest, "ranger", g.nextLong(duree))) coupes++ else duree = duree * 2 / 3
            rienPerdu(n, r, b)
            if (k % 2 == 0 && dernierJournal() != null) { if (!enfant(r, dest, "annuler", g.nextLong(300))) enAnnulant++; rienPerdu(n, r, b) }
            dernierJournal()?.let { assertEquals("tour $k", emptyList<String>(), annuler(it).erreurs) }
            assertEquals("tour $k", avant, etat(r, b))
            r.deleteRecursively(); dest.deleteRecursively()
        }
        println("coupures : $coupes pendant le rassemblement, $enAnnulant pendant l'annulation (autre mémoire : $autre)")
        assertTrue("trop peu de vraies coupures : $coupes", coupes >= 10)
    }
    @Test fun tuerMemeMemoire() = tuer(false)
    @Test fun tuerVersUneCarte() = tuer(true)

    private fun enfant(r: File, dest: File, quoi: String, delai: Long): Boolean {
        val x = ProcessBuilder(File(System.getProperty("java.home"), "bin/java").path, "-cp", System.getProperty("java.class.path"), "-Dfile.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8",
            "fr.mediasort.moteur.PertesTestKt", quoi, r.path, b.path, dest.path).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        assertEquals("pret", x.inputStream.bufferedReader().readLine())
        if (x.waitFor(delai, TimeUnit.MILLISECONDS)) { assertEquals(0, x.exitValue()); return true }
        x.destroyForcibly().waitFor()
        return false
    }

    @Test fun carteMemoirePleine() {
        val carte = petit("carte", "3m")
        regler(a, carte)
        semer(a, 300, Random(5))
        val avant = etat(a); val n = compte(a)
        val (ok, e) = ranger(plan(a, File(carte, RASSEMBLE)), a, true, p, s)
        assertTrue("$ok déplacés, ${e.size} refusés", ok > 10 && e.size > 10)
        rienPerdu(n, a, carte, exact = true)
        assertTrue("copie à moitié faite oubliée", carte.walk().none { it.name.endsWith(".tmp") })
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
        assertEquals(avant, etat(a))
    }

    /** Le journal lui-même ne peut plus s'écrire : aucun déplacement ne doit avoir lieu sans trace. */
    @Test fun journalPlein() {
        val base = petit("base", "1m")
        for (reste in listOf(0, 1, 5, 9, 20)) {
            val r = File(a, "j$reste").also { it.mkdirs() }
            regler(r, b)
            Lieux.base = File(base, "ms").also { it.deleteRecursively(); File(it, "journaux").mkdirs() }
            semer(r, 300, Random(reste))
            val avant = etat(r); val n = compte(r)
            val bouchon = File(base, "bouchon")
            try { bouchon.outputStream().use { o -> while (true) o.write(ByteArray(4096)) } } catch (_: IOException) { }
            java.io.RandomAccessFile(bouchon, "rw").use { it.setLength(maxOf(0, it.length() - reste * 4096L)) }
            // de la place se libère puis disparaît de nouveau, au milieu du travail
            var i = 0
            val remous: Progression = { _, _, _ -> if (++i % 40 == 0) java.io.RandomAccessFile(bouchon, "rw").use { it.setLength(it.length() - 4096) } }
            val refuse = try { ranger(plan(r, File(r, RASSEMBLE)), r, true, remous, s).second.size } catch (_: IOException) { -1 }
            if (reste < 9) assertTrue("$reste : $refuse", refuse != 0)
            rienPerdu(n, r, exact = true)
            bouchon.delete()
            dernierJournal()?.let { assertEquals("$reste", emptyList<String>(), annuler(it).erreurs) }
            assertEquals(avant, etat(r))
        }
    }

    @Test fun fichiersProteges() {
        fun f(n: String) = File(a, n).also { it.parentFile.mkdirs(); it.writeBytes(Random(n.hashCode()).nextBytes(20_000)) }
        f("x/bloque.jpg"); f("x/libre.jpg"); f("fige/a.pdf"); f("fige/b.pdf")
        assumeTrue(cmd("chattr", "+i", "$a/x/bloque.jpg") && cmd("chattr", "+i", "$a/fige"))
        val avant = etat(a); val n = compte(a)
        for (dest in listOf(File(a, RASSEMBLE), File(b, RASSEMBLE))) {
            val (ok, e) = ranger(plan(a, dest), a, true, p, s)
            assertEquals(1, ok)
            assertEquals(e.toString(), 3, e.size)
            rienPerdu(n, a, b, exact = true)
            assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
            assertEquals(avant, etat(a))
        }
    }

    /** Entre l'aperçu et l'accord, d'autres applications ont pu changer les fichiers. */
    @Test fun changementsEntreTemps() {
        fun f(n: String, c: String) = File(a, n).also { it.parentFile.mkdirs(); it.writeText(c) }
        f("x/a.pdf", "a"); f("x/b.pdf", "b"); f("x/c.pdf", "c"); f("x/d.pdf", "d")
        for (dest in listOf(File(a, RASSEMBLE), File(b, RASSEMBLE))) {
            val l = plan(a, dest)
            val intrus = File(dest, "Documents/a.pdf").also { it.parentFile.mkdirs(); it.writeText("intrus") }
            f("x/b.pdf", "b modifié"); val c = File(a, "x/c.pdf"); c.delete()
            val (ok, e) = ranger(l, a, true, p, s)
            assertEquals(2, ok); assertEquals(2, e.size)
            assertEquals("intrus", intrus.readText()); assertEquals("a", File(a, "x/a.pdf").readText())
            // après coup : un fichier rassemblé est modifié, un nouveau arrive à l'ancienne place
            File(dest, "Documents/b.pdf").writeText("retouché"); f("x/d.pdf", "nouveau")
            val x = annuler(dernierJournal()!!)
            assertEquals(1, x.erreurs.size)
            assertEquals("retouché", File(a, "x/b.pdf").readText()); assertEquals("nouveau", File(a, "x/d.pdf").readText())
            assertEquals("d", File(dest, "Documents/d.pdf").readText())
            dest.deleteRecursively(); f("x/c.pdf", "c"); f("x/d.pdf", "d"); f("x/b.pdf", "b")
        }
        // un fichier porte déjà le nom du dossier à créer
        val bouche = f(RASSEMBLE, "x"); val n = compte(a)
        assertEquals(0, ranger(plan(a, bouche), a, true, p, s).first)
        rienPerdu(n, a, exact = true)
    }

    @Test fun arretEtCarteRetiree() {
        semer(a, 300, Random(9))
        val avant = etat(a, b); val n = compte(a)
        var i = 0
        val (ok, _) = ranger(plan(a, File(a, RASSEMBLE)), a, true, p, { ++i > 50 })
        assertEquals(50, ok)
        rienPerdu(n, a, exact = true)
        annuler(dernierJournal()!!)
        assertEquals(avant, etat(a, b))
        // la carte est arrachée au milieu
        val carte = petit("carte", "50m")
        regler(a, carte)
        i = 0
        val l = plan(a, File(carte, RASSEMBLE))
        val sauves = HashMap<String, Int>()
        val (ok2, e2) = ranger(l, a, true, { _, _, _ -> if (++i == 40) { compte(carte).forEach { (h, k) -> sauves[h] = k }; cmd("mount", "-o", "remount,ro", carte.path) } }, s)
        assertTrue(ok2 >= 40 && e2.size > 20)
        rienPerdu(n, a, carte, exact = true)
        cmd("mount", "-o", "remount,rw", carte.path)
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
        assertEquals(avant, etat(a, b))
    }
}

private fun regler(r: File, carte: File) {
    Lieux.base = File(r, ".MediaSort")
    Lieux.volumes = listOf(r, carte)
}

/** Lancé à part pour pouvoir être tué. */
fun main(x: Array<String>) {
    val r = File(x[1])
    val dest = File(x[3])
    regler(r, File(x[2]))
    val p: Progression = { _, _, _ -> }
    if (x[0] == "ranger") {
        val l = planifierRassemblement(chercherEparpilles(r, dest, p) { false }.origines, dest, GENRES_RASSEMBLES.keys, false, false)
        println("pret")
        ranger(l, r, true, p, { false }, "Rassemblement")
    } else {
        println("pret")
        dernierJournal()?.let { annuler(it) }
    }
}

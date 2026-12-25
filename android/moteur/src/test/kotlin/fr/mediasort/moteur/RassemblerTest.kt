package fr.mediasort.moteur

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** « Tout rassembler » : ce qui bouge, ce qui reste, et le retour exact après annulation. */
class RassemblerTest {
    private lateinit var r: File
    private val p: Progression = { _, _, _ -> }
    private val s: Stop = { false }
    private val dest get() = File(r, RASSEMBLE)

    @Before fun debut() {
        r = Files.createTempDirectory("ms").toFile().canonicalFile
        Lieux.base = File(r, ".MediaSort")
        Lieux.volumes = listOf(r)
    }
    @After fun fin() { r.deleteRecursively() }

    private fun f(nom: String, taille: Int = 20_000) = File(r, nom).also {
        it.parentFile.mkdirs(); it.writeBytes(ByteArray(taille) { i -> (i * 7 + nom.hashCode()).toByte() }); it.setLastModified(1516500000000)
    }
    private fun etat() = r.walk().filter { ".MediaSort" !in it.path }.associate { it.relativeTo(r).path to if (it.isFile) empreinte(it) + it.lastModified() else "" }
    private fun fichiers() = r.walk().filter { it.isFile && ".MediaSort" !in it.path }.map { it.relativeTo(r).path }.toSortedSet()

    private fun telephone() {
        listOf("DCIM/Camera/a.jpg", "DCIM/Camera/v.mp4", "DCIM/Camera/v.srt", "Download/a.jpg", "Download/A.JPG.txt", "Download/facture.pdf", "Download/prog.exe",
            "Vacances/Italie/a.jpg", "Vacances/Italie/a.jpg.xmp", "Vacances/Italie/a.jpg.json", "Vacances/Italie/a.aae", "Vacances/Thumbs.db", "racine.pdf",
            "Zik/t.mp3", "Zik/t.lrc", "Zik/pack.zip", "Jeu/data.db", "Jeu/images/fond.png", "Caches/.nomedia", "Caches/x.jpg", "Ringtones/s.mp3",
            "WhatsApp/Media/w.jpg", "Android/media/com.whatsapp/w2.jpg", "Android/data/app/z.jpg", ".cache/c.jpg", "Download/site/index.html", "Download/site/i.png").forEach { f(it) }
        f("Pictures/icone.png", 500)
    }
    private val tous = GENRES_RASSEMBLES.keys

    @Test fun rassembleEtAnnule() {
        telephone()
        val avant = etat()
        val e = chercherEparpilles(r, dest, p, s)
        assertEquals(setOf("", "DCIM/Camera", "Download", "Download/site", "Vacances", "Zik", "Jeu", "Caches", "Pictures"), e.origines.map { it.dossier.relativeTo(r).path }.toSet())
        assertEquals(setOf("Jeu", "Caches", "site"), e.origines.filter { it.reserve }.map { it.dossier.name }.toSet())
        assertEquals("WhatsApp et Android/media, sans Android/data", 2, e.dApplications)
        val plan = planifierRassemblement(e.origines.filter { !it.reserve }, dest, tous, true, false)
        assertEquals("rien ne bouge avant l'accord", avant, etat())
        assertEquals(8 to emptyList<String>(), ranger(plan, r, true, p, s, "Rassemblement"))
        assertEquals(sortedSetOf("Images/a.jpg", "Images/a (2).jpg", "Images/a (3).jpg", "Images/a (3).jpg.xmp", "Images/a (3).aae", "Vidéos/v.mp4", "Vidéos/v.srt",
            "Documents/A.JPG.txt", "Documents/facture.pdf", "Documents/racine.pdf", "Musique/t.mp3", "Musique/t.lrc"),
            fichiers().filter { it.startsWith(RASSEMBLE) }.map { it.removePrefix("$RASSEMBLE/") }.toSortedSet())
        assertTrue("dossier habituel gardé", File(r, "DCIM/Camera").isDirectory)
        assertTrue("il reste des fichiers dedans", File(r, "Vacances").isDirectory)
        assertTrue(File(r, "Pictures/icone.png").isFile)
        assertEquals("Rassemblement de 8 fichiers", titreJournal(dernierJournal()!!).first)
        // une seconde fois : plus rien à prendre, le dossier central n'est pas fouillé
        assertEquals(emptyList<Etape>(), planifierRassemblement(chercherEparpilles(r, dest, p, s).origines.filter { !it.reserve }, dest, tous, true, false))
        assertEquals(emptyList<Origine>(), chercherEparpilles(dest, dest, p, s).origines)
        val a = annuler(dernierJournal()!!)
        assertEquals(emptyList<String>(), a.erreurs)
        assertEquals(avant, etat())
    }

    @Test fun options() {
        telephone()
        val o = chercherEparpilles(r, dest, p, s).origines
        fun cibles(g: Set<String>, petites: Boolean, garder: Boolean) = planifierRassemblement(o, dest, g, petites, garder).map { it.cible.relativeTo(dest).path }.toSet()
        assertEquals(setOf("Documents/A.JPG.txt", "Documents/facture.pdf", "Documents/racine.pdf"), cibles(setOf("Documents"), true, false))
        assertTrue("Images/icone.png" in cibles(tous, false, false))
        val g = cibles(tous, true, true)
        assertTrue(g.toString(), g.containsAll(listOf("Images/a.jpg", "Images/a (2).jpg", "Images/Vacances/Italie/a.jpg", "Musique/Zik/t.mp3", "Images/Jeu/images/fond.png", "Images/site/i.png")))
        // un dossier choisi par l'utilisateur : ses sous-dossiers sont montrés séparément
        assertEquals(setOf("Italie"), chercherEparpilles(File(r, "Vacances"), dest, p, s).origines.map { it.dossier.name }.toSet())
        // les fichiers déjà rassemblés ne sont jamais remplacés
        f("$RASSEMBLE/Images/A.jpg")
        assertTrue("Images/a.jpg" !in planifierRassemblement(chercherEparpilles(r, dest, p, s).origines, dest, tous, true, false).map { it.cible.relativeTo(dest).path })
    }
}

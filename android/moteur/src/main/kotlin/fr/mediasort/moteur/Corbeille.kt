package fr.mediasort.moteur

import java.io.File
import java.io.IOException
import java.nio.file.Files

/** Corbeille de MediaSort : un dossier caché dans chaque mémoire, donc un déplacement immédiat et réversible. */
object Corbeille {
    class Element(val fichier: File, val origine: File, val date: Long)

    private fun dans(v: File) = File(v, ".MediaSort/corbeille")

    fun jeter(f: File, j: Journal) {
        if (!f.isFile) throw IOException("introuvable")
        val racine = dans(Lieux.volumeDe(f))
        racine.mkdirs()
        File(racine.parentFile, ".nomedia").createNewFile()     // la galerie ne montre pas ce dossier
        val d = File(racine, "${System.currentTimeMillis()}-${System.nanoTime() % 1_000_000_000}")
        Files.createDirectory(d.toPath())
        try {
            File(d, "origine.txt").writeText(f.path)
            j.bouger(f, File(d, "f-" + f.name))
        } catch (e: IOException) {
            File(d, "origine.txt").delete()
            d.delete()
            throw e
        }
    }

    fun jeterTous(l: List<File>, progression: Progression, stop: Stop): Pair<List<File>, List<String>> {
        val ok = ArrayList<File>()
        val erreurs = ArrayList<String>()
        Journal("Mise à la corbeille de ${fichiers(l.size)}").use { j ->
            for ((i, f) in l.withIndex()) {
                if (stop()) break
                try { jeter(f, j); ok += f } catch (e: IOException) { erreurs += "${f.name} : ${e.raison()}" }
                progression("Mise à la corbeille", i + 1, l.size)
            }
        }
        return ok to erreurs
    }

    fun contenu(): List<Element> = Lieux.volumes.flatMap { v ->
        dans(v).listFiles().orEmpty().mapNotNull { d ->
            val o = File(d, "origine.txt")
            val f = d.listFiles().orEmpty().find { it.name.startsWith("f-") }
            if (f != null && o.isFile) Element(f, File(o.readText()), d.name.substringBefore('-').toLongOrNull() ?: 0)
            else {
                // déjà restauré par « Annuler »
                if (f == null) { o.delete(); d.delete() }
                null
            }
        }
    }.sortedByDescending { it.date }

    private fun nettoyer(e: Element) {
        File(e.fichier.parentFile, "origine.txt").delete()
        e.fichier.parentFile!!.delete()
    }

    fun restaurer(e: Element): File {
        var cible = e.origine
        var k = 1
        while (existe(cible)) cible = File(e.origine.parentFile, "${tige(e.origine.name)}-${++k}${e.origine.name.substring(tige(e.origine.name).length)}")
        cible.parentFile!!.mkdirs()
        deplacer(e.fichier, cible)
        nettoyer(e)
        return cible
    }

    fun supprimer(e: Element) {
        if (!e.fichier.delete()) throw IOException("suppression refusée")
        nettoyer(e)
    }
}

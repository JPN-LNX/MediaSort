package fr.mediasort.moteur

import java.io.File
import java.io.IOException

/** Vérifier qu'une sauvegarde contient bien tous les fichiers. Ne modifie rien. */
class Bilan {
    var total = 0
    var ok = 0
    val absents = ArrayList<File>()
    val differents = ArrayList<File>()
    val ailleurs = ArrayList<Pair<File, File>>()
    val illisibles = LinkedHashSet<File>()
    var interrompu = false
    val complete get() = !interrompu && total > 0 && ok == total && illisibles.isEmpty()
}

fun comparerSauvegarde(original: File, copie: File, progression: Progression, stop: Stop): Bilan {
    val a = original.canonicalFile
    val c = copie.canonicalFile
    if (a == c || a.path.startsWith(c.path + "/") || c.path.startsWith(a.path + "/"))
        throw IOException("Choisissez deux dossiers distincts, dont aucun n’est contenu dans l’autre.")
    val b = Bilan()
    progression("Liste des fichiers", 0, 0)
    val fichiers = lister(a, true, stop) { b.illisibles += it }
    val parTaille = lister(c, true, stop) { b.illisibles += it }.groupBy { it.length() }
    b.total = fichiers.size
    val cache = HashMap<Pair<File, Boolean>, String?>()
    fun h(f: File, entier: Boolean): String? = cache.getOrPut(f to entier) {
        try {
            if (entier) empreinte(f, stop) else debut(f)
        } catch (e: Arret) {
            throw e
        } catch (_: IOException) {
            b.illisibles += f
            null
        }
    }
    try {
        for ((i, f) in fichiers.withIndex()) {
            if (stop()) throw Arret()
            val meme = File(c, f.relativeTo(a).path)
            // la copie à la même place d'abord, pour lire le moins possible
            val candidats = parTaille[f.length()].orEmpty().sortedByDescending { it == meme }
            val trouve = when {
                candidats.isEmpty() -> null
                f.length() == 0L -> candidats.find { it == meme } ?: candidats.find { it.name == f.name }
                else -> {
                    val x = h(f, false)
                    if (x == null) null else candidats.find { q -> h(q, false) == x && h(f, true).let { it != null && it == h(q, true) } }
                }
            }
            when {
                f in b.illisibles -> {}
                trouve == meme -> b.ok++
                trouve != null -> { b.ok++; b.ailleurs += f to trouve }
                existe(meme) -> b.differents += f
                else -> b.absents += f
            }
            progression("Comparaison du contenu", i + 1, b.total)
        }
    } catch (_: Arret) {
        b.interrompu = true
    }
    if (stop()) b.interrompu = true
    return b
}

private fun debut(f: File): String = f.inputStream().use { s ->
    val t = ByteArray(65536)
    val n = s.read(t)
    java.math.BigInteger(1, java.security.MessageDigest.getInstance("SHA-256").apply { update(t, 0, maxOf(0, n)) }.digest()).toString(16)
}

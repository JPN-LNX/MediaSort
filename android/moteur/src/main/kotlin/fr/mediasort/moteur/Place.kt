package fr.mediasort.moteur

import java.io.File
import java.time.LocalDateTime

/** Les fichiers qui prennent le plus de place. */
const val GROS = 5_000_000L

class Gros(val fichier: File, val taille: Long, val date: LocalDateTime)

/** Fichiers d'au moins [GROS] octets, du plus lourd au plus léger. Date : celle du nom si elle est sûre, sinon celle du fichier. */
fun chercherGros(racine: File, progression: Progression, stop: Stop): List<Gros> {
    progression("Recherche des gros fichiers", 0, 0)
    return lister(racine, true, stop).map { it to it.length() }.filter { it.second >= GROS }.sortedByDescending { it.second }.map { (f, t) ->
        val nom = dateDuNom(f.name)?.takeIf { it.p == Precision.SECONDE || it.p == Precision.JOUR }
        Gros(f, t, nom?.d ?: heureLocale(f.lastModified()))
    }
}

fun vieilleVideo(g: Gros, ici: LocalDateTime = LocalDateTime.now()) = extension(g.fichier.name) in VIDEOS && g.date < ici.minusYears(1)

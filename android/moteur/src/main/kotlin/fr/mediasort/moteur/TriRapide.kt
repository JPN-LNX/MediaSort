package fr.mediasort.moteur

import java.io.File
import java.io.IOException

/** « Tri rapide » : les choix sont notés au fur et à mesure, pour reprendre plus tard là où l'on s'était arrêté. */
class CarnetTri(private val f: File = File(Lieux.base, "tri-rapide.txt")) {
    /** Vrai : à garder. Faux : à jeter. */
    private val choix = HashMap<String, Boolean>()

    init {
        try {
            if (f.isFile) f.forEachLine { l -> if (l.length > 1) { val c = l.substring(1); when (l[0]) { '+' -> choix[c] = true; '-' -> choix[c] = false; '?' -> choix.remove(c) } } }
        } catch (_: IOException) { }
    }

    // la taille distingue une nouvelle photo qui aurait repris le même nom
    private fun cle(x: File) = "${x.length()} ${x.path}"

    fun choixDe(x: File): Boolean? = choix[cle(x)]

    fun noter(x: File, garder: Boolean?) {
        val c = cle(x)
        if ('\n' in c) return
        if (garder == null) choix.remove(c) else choix[c] = garder
        try { f.parentFile!!.mkdirs(); f.appendText((when (garder) { true -> "+"; false -> "-"; null -> "?" }) + c + "\n") } catch (_: IOException) { }
    }

    /** Fichiers partis à la corbeille : leur taille ne se lit plus. Restaurés, ils seront de nouveau à voir. */
    fun oublier(l: Collection<File>) {
        val chemins = l.mapTo(HashSet()) { it.path }
        for (c in choix.keys.filter { it.substringAfter(' ') in chemins }) {
            choix.remove(c)
            try { f.appendText("?$c\n") } catch (_: IOException) { }
        }
    }

    fun toutOublier() { choix.clear(); f.delete() }
}

class ATrier(val restantes: List<File>, val aJeter: List<File>, val gardees: Int)

/** Les plus récentes d'abord : ce sont celles dont on se souvient. */
fun chercherATrier(racine: File, carnet: CarnetTri, progression: Progression, stop: Stop): ATrier {
    progression("Recherche des photos", 0, 0)
    val l = lister(racine, true, stop).filter { extension(it.name) in PHOTOS }
        .map { it to (dateDuNom(it.name)?.takeIf { m -> m.p == Precision.SECONDE }?.d?.let(::enMillis) ?: it.lastModified()) }.sortedByDescending { it.second }.map { it.first }
    val (faites, reste) = l.partition { carnet.choixDe(it) != null }
    return ATrier(reste, faites.filter { carnet.choixDe(it) == false }, faites.count { carnet.choixDe(it) == true })
}

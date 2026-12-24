package fr.mediasort.moteur

import java.io.File
import java.io.IOException
import java.time.Duration

/** Inscrire un lieu dans les photos qui n'en ont pas. Une position existante n'est jamais remplacée. */
val AVEC_LIEU = setOf(".jpg", ".jpeg", ".png", ".webp", ".tif", ".tiff")

fun peutRecevoirLieu(f: Fichier) = f.gps == null && f.ext in AVEC_LIEU

class Ville(val nom: String, val pays: String, val la: Double, val lo: Double, val population: Int, val repere: String = "")

private fun simple(t: String): String {
    val s = sansAccent(t).lowercase()
    val r = StringBuilder(s.length)
    for (c in s) if (c != '-' && c != '\'' && c != '’' && c != ' ') r.append(c) else if (r.isNotEmpty() && r.last() != ' ') r.append(' ')
    return r.toString().trimEnd()
}

/** Noms sans accents ni tirets, préparés une seule fois : il y a 130 000 villes. */
private val nomsSimples by lazy { Array(Geo.villes.noms.size) { simple(Geo.villes.noms[it]) } }

/** Villes dont le nom contient [texte], celles qui commencent par lui d'abord, puis les plus peuplées. */
fun chercherVilles(texte: String, max: Int = 30): List<Ville> {
    val q = simple(texte.substringBefore(','))
    val p = simple(texte.substringAfter(',', ""))
    if (q.length < 2) return emptyList()
    val v = Geo.villes
    val exact = ArrayList<Ville>(); val debut = ArrayList<Ville>(); val dedans = ArrayList<Ville>()
    for (i in v.noms.indices) {
        val n = nomsSimples[i]
        val l = if (n == q) exact else if (n.startsWith(q)) debut else if (" $q" in n) dedans else continue
        if (l.size >= max && p.isEmpty()) continue
        val x = Ville(v.noms[i], Geo.nomPays(v.codes[i]), v.la[i].toDouble(), v.lo[i].toDouble(), v.pop[i])
        if (p.isEmpty() || simple(x.pays).startsWith(p)) l += x
    }
    val r = (exact + debut + dedans).take(max)
    // plusieurs villes du même nom dans un pays : la grande ville la plus proche les distingue
    val fois = r.groupingBy { it.nom to it.pays }.eachCount()
    return r.map { if (fois.getValue(it.nom to it.pays) < 2) it else Ville(it.nom, it.pays, it.la, it.lo, it.population, grandeVoisine(it)) }
}

private fun grandeVoisine(x: Ville): String {
    val v = Geo.villes
    val c = Math.cos(Math.toRadians(x.la))
    // de la plus peuplée à la moins peuplée : on s'arrête aux villes de 100 000 habitants
    val i = v.noms.indices.takeWhile { v.pop[it] >= 100_000 }.minByOrNull { Math.hypot(v.la[it] - x.la, (v.lo[it] - x.lo) * c) } ?: return ""
    return if (v.noms[i] == x.nom) "" else v.noms[i]
}

private val PROCHE_LIEU: Duration = Duration.ofHours(3)

/** Pour chaque photo sans lieu, la position de la photo située la plus proche dans le temps, à trois heures au plus. */
fun lieuxProposes(l: List<Fichier>): Map<Fichier, Fichier> {
    val situees = l.filter { it.gps != null && it.prise != null }.sortedBy { it.prise }
    if (situees.isEmpty()) return emptyMap()
    val r = LinkedHashMap<Fichier, Fichier>()
    for (f in l) {
        val d = f.prise ?: continue
        if (!peutRecevoirLieu(f)) continue
        val i = situees.binarySearchBy(d) { it.prise }.let { if (it < 0) -it - 1 else it }
        val x = listOfNotNull(situees.getOrNull(i - 1), situees.getOrNull(i)).minBy { Duration.between(it.prise, d).abs() }
        if (Duration.between(x.prise, d).abs() <= PROCHE_LIEU) r[f] = x
    }
    return r
}

/** Renvoie le nombre de photos complétées et les erreurs. */
fun inscrireLieux(lot: List<Pair<Fichier, Pair<Double, Double>>>, progression: Progression, stop: Stop): Pair<Int, List<String>> {
    var ok = 0
    val erreurs = ArrayList<String>()
    Journal("Lieu ajouté à ${nombre(lot.size, "photo")}").use { j ->
        for ((i, x) in lot.withIndex()) {
            if (stop()) break
            val (f, g) = x
            try {
                inscrireLieu(f, g.first, g.second, j, i)
                ok++
            } catch (e: IOException) {
                erreurs += "${f.nom} : ${e.raison()}"
            }
            progression("Ajout du lieu", i + 1, lot.size)
        }
    }
    return ok to erreurs
}

private fun inscrireLieu(f: Fichier, la: Double, lo: Double, j: Journal, i: Int) {
    val p = f.chemin
    val m = lireMeta(p)
    if (m.gps != null) throw IOException("cette photo a déjà un lieu")
    val neuf = File(p.parentFile, ".mediasort-${System.nanoTime()}.tmp")
    try {
        ajouterPosition(p, m, la, lo, neuf)
        val x = lireMeta(neuf)
        val g = x.gps
        if (g == null || Math.abs(g.first - la) > 1e-5 || Math.abs(g.second - lo) > 1e-5 || x.prise != m.prise || x.orientation != m.orientation)
            throw IOException("le lieu n’a pas pu être inscrit, photo laissée telle quelle")
        j.remplacerPar(p, neuf, i)
        f.gps = g
        Geo.lieu(la, lo).let { f.ville = it.first; f.pays = it.second }
        f.taille = p.length()
    } finally {
        neuf.delete()
    }
}

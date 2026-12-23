package fr.mediasort.moteur

import java.time.Duration
import java.time.LocalDateTime
import java.time.YearMonth

/** Dates incohérentes par voisinage : une photo de 2004 au milieu d'une série numérotée de 2012. */
private val RE_SERIE = Regex("^(.*[^0-9])?([0-9]{2,6})$")
private const val AUTOUR = 3
private val PROCHE: Duration = Duration.ofDays(15)
private val LOIN: Duration = Duration.ofDays(30)

private fun loin(a: LocalDateTime, b: LocalDateTime, max: Duration) = Duration.between(a, b).abs() > max

fun reperer(l: List<Fichier>) {
    val series = HashMap<List<String>, ArrayList<Pair<Int, Fichier>>>()
    for (f in l) {
        if (!f.media || f.prise == null || f.scan || f.duNom != null) continue
        val m = RE_SERIE.find(tige(f.nom)) ?: continue
        series.getOrPut(listOf(f.dossier.path, f.appareil, m.groupValues[1])) { ArrayList() } += m.groupValues[2].toInt() to f
    }
    for (s in series.values) {
        s.sortBy { it.first }
        for ((i, x) in s.withIndex()) {
            val (n, f) = x
            val avant = s.subList(maxOf(0, i - AUTOUR), i).filter { n - it.first <= 100 }.map { it.second.prise!! }
            val apres = s.subList(i + 1, minOf(s.size, i + 1 + AUTOUR)).filter { it.first - n <= 100 }.map { it.second.prise!! }
            if (avant.size < 2 || apres.size < 2) continue
            val milieu = (avant + apres).sorted().let { it[it.size / 2] }
            val a = avant.filter { !loin(it, milieu, PROCHE) }
            val b = apres.filter { !loin(it, milieu, PROCHE) }
            if (a.size < 2 || b.size < 2) continue
            val p = f.prise!!
            val debut = (a + b).min()
            val fin = (a + b).max()
            if (p in debut..fin || !loin(p, debut, LOIN) || !loin(p, fin, LOIN)) continue
            // le dossier confirme la date de cette photo : ce sont les autres qui étonnent
            if (f.duDossier?.ecart(p)?.isZero == true) continue
            val propose = when {
                a.last().toLocalDate() == b.first().toLocalDate() -> Moment(a.last().toLocalDate().atStartOfDay(), Precision.JOUR)
                YearMonth.from(a.last()) == YearMonth.from(b.first()) -> Moment(a.last().toLocalDate().withDayOfMonth(1).atStartOfDay(), Precision.MOIS)
                else -> null
            }
            val quand = if (debut.toLocalDate() == fin.toLocalDate()) "du ${debut.jour()}" else "du ${debut.jour()} au ${fin.jour()}"
            f.voisins = "La photo dit ${p.jour()}, ses voisines sont $quand" to propose
        }
    }
    l.filter { it.voisins != null }.forEach { evaluer(it) }
}

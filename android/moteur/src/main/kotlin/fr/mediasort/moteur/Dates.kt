package fr.mediasort.moteur

import java.text.Normalizer
import java.time.DateTimeException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter

/** Lecture des dates dans les noms de fichiers et de dossiers. */
enum class Precision { SECONDE, JOUR, MOIS, ANNEE }

private fun f(m: String) = DateTimeFormatter.ofPattern(m)
val F_COMPLET: DateTimeFormatter = f("dd/MM/yyyy HH:mm:ss")
val F_JOUR: DateTimeFormatter = f("dd/MM/yyyy")
private val F_MOIS = f("MM/yyyy")
private val F_AN = f("yyyy")

fun LocalDateTime.complet(): String = format(F_COMPLET)
fun LocalDateTime.jour(): String = format(F_JOUR)

data class Moment(val d: LocalDateTime, val p: Precision = Precision.SECONDE) {
    fun bornes(): Pair<LocalDateTime, LocalDateTime> {
        val a = when (p) {
            Precision.SECONDE -> return d to d
            Precision.JOUR -> d.toLocalDate()
            Precision.MOIS -> d.toLocalDate().withDayOfMonth(1)
            Precision.ANNEE -> LocalDate.of(d.year, 1, 1)
        }
        val b = when (p) {
            Precision.MOIS -> YearMonth.from(a).atEndOfMonth()
            Precision.ANNEE -> LocalDate.of(d.year, 12, 31)
            else -> a
        }
        return a.atStartOfDay() to b.atTime(23, 59, 59)
    }

    /** Durée entre [autre] et la période couverte (zéro si dedans). */
    fun ecart(autre: LocalDateTime): Duration {
        val (a, b) = bornes()
        return when {
            autre < a -> Duration.between(autre, a)
            autre > b -> Duration.between(b, autre)
            else -> Duration.ZERO
        }
    }

    fun texte(): String = d.format(
        when (p) {
            Precision.SECONDE -> F_COMPLET
            Precision.JOUR -> F_JOUR
            Precision.MOIS -> F_MOIS
            Precision.ANNEE -> F_AN
        }
    )
}

private val MOIS = listOf(
    "janvier", "fevrier", "mars", "avril", "mai", "juin", "juillet", "aout", "septembre", "octobre", "novembre", "decembre"
)
val RE_CONFLIT = Regex("[.\\-_ ]*sync-conflict-[0-9]{8}-[0-9]{6}(?:-[A-Za-z0-9_]+)?", RegexOption.IGNORE_CASE)
private val RE_NUM = Regex(
    "(?<![0-9])((?:19|20)[0-9][0-9])([-_. ]?)(0[1-9]|1[0-2])\\2(0[1-9]|[12][0-9]|3[01])" +
        "(?:(?:[-_ T]*| (?:à|a|at) )([01][0-9]|2[0-3])[-._h:]?([0-5][0-9])[-._m:]?([0-5][0-9])" +
        "(?=[^0-9]|$|[0-9]{3}(?![0-9])))?(?![0-9]{5})"
)
private val RE_JMA = Regex("(?<![0-9])([0-9]{1,2})[-_. /]([0-9]{1,2})[-_. /]((?:19|20)[0-9][0-9])(?![0-9])")
private val RE_TXT = Regex(
    "(?:(?<![0-9])([0-9]{1,2})(?:er)?[ _.\\-]+)?(?<![\\p{L}\\p{N}_])(" + MOIS.joinToString("|") +
        ")[ _.\\-]+((?:19|20)[0-9][0-9])(?![0-9])", RegexOption.IGNORE_CASE
)
private val RE_AN = Regex("(?:^|(?<=[ (\\-]))((?:19|20)[0-9][0-9])(?=$|[ )_\\-])")
private val RE_AM = Regex("(?:^|(?<=[ (]))((?:19|20)[0-9][0-9])-(0[1-9]|1[0-2])(?=$|[ )_])")

/** Retire les accents en gardant la même longueur (positions conservées). */
fun sansAccent(s: String): String = buildString(s.length) {
    for (c in s) append(if (c < '\u0080' || c.isSurrogate()) c else Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0])
}

private fun moment(a: String, m: Int, j: Int, h: String = "", mi: String = "", s: String = "", p: Precision = Precision.JOUR) =
    try {
        Moment(
            LocalDateTime.of(a.toInt(), m, j, h.ifEmpty { "0" }.toInt(), mi.ifEmpty { "0" }.toInt(), s.ifEmpty { "0" }.toInt()),
            if (h.isNotEmpty()) Precision.SECONDE else p
        )
    } catch (_: DateTimeException) {
        null
    }

/** Cherche une date dans un nom, avec sa position. */
fun dateDansTexte(texte: String): Pair<Moment, IntRange>? {
    val t = sansAccent(texte)
    val anMax = LocalDate.now().year + 1
    for (m in RE_NUM.findAll(t)) {
        val g = m.groupValues
        val r = moment(g[1], g[3].toInt(), g[4].toInt(), g[5], g[6], g[7])
        if (r != null && r.d.year <= anMax) return r to m.range
    }
    RE_JMA.find(t)?.let { m ->
        val g = m.groupValues
        moment(g[3], g[2].toInt(), g[1].toInt())?.let { return it to m.range }
    }
    RE_TXT.find(t)?.let { m ->
        val g = m.groupValues
        val mois = MOIS.indexOf(g[2].lowercase()) + 1
        val r = if (g[1].isNotEmpty()) moment(g[3], mois, g[1].toInt()) else moment(g[3], mois, 1, p = Precision.MOIS)
        r?.let { return it to m.range }
    }
    RE_AM.find(t)?.let { m ->
        moment(m.groupValues[1], m.groupValues[2].toInt(), 1, p = Precision.MOIS)?.let { return it to m.range }
    }
    val ans = RE_AN.findAll(t).filter { it.groupValues[1].toInt() <= anMax }.toList()
    if (ans.size == 1) return moment(ans[0].groupValues[1], 1, 1, p = Precision.ANNEE)!! to ans[0].range
    return null
}

private val RE_MILLIS = Regex("(?<![0-9])(1[0-9]{12})(?![0-9])")
private val RE_COURT = Regex("(?<![0-9])([0-9]{2})(0[1-9]|1[0-2])(0[1-9]|[12][0-9]|3[01])[-_ ]([01][0-9]|2[0-3])([0-5][0-9])([0-5][0-9])(?![0-9])")
private val RE_JMA_COLLE = Regex("(?<![0-9])(0[1-9]|[12][0-9]|3[01])(0[1-9]|1[0-2])((?:19|20)[0-9]{2})(?:[-_ ]([01][0-9]|2[0-3])([0-5][0-9])([0-5][0-9]))?(?![0-9])")
private val RE_AMJ_SIMPLE = Regex("(?<![0-9])((?:19|20)[0-9]{2})[-_. ]([0-9]{1,2})[-_. ]([0-9]{1,2})(?![0-9])")
private const val M_ABREGES = "janv?|fevr?|feb|mar|avr|apr|mai|may|juin|jun|juil|jul|aout|aug|sept?|oct|nov|dec|" +
    "january|february|march|april|june|july|august|september|october|november|december"
private val RE_J_MOIS = Regex("(?<![0-9])([0-9]{1,2})[ _.\\-]*($M_ABREGES)[ _.,\\-]+((?:19|20)[0-9]{2})(?![0-9])", RegexOption.IGNORE_CASE)
private val RE_MOIS_J = Regex("(?<![\\p{L}])($M_ABREGES)[ _.\\-]*([0-9]{1,2})[ _.,\\-]+((?:19|20)[0-9]{2})(?![0-9])", RegexOption.IGNORE_CASE)

private fun numeroMois(m: String): Int = m.lowercase().let { x ->
    when {
        x.startsWith("jan") -> 1; x.startsWith("fe") -> 2; x.startsWith("mar") -> 3; x.startsWith("av") || x.startsWith("ap") -> 4
        x == "mai" || x == "may" -> 5; x.startsWith("juin") || x.startsWith("jun") -> 6; x.startsWith("ju") -> 7; x.startsWith("ao") || x.startsWith("au") -> 8
        x.startsWith("s") -> 9; x.startsWith("o") -> 10; x.startsWith("n") -> 11; else -> 12
    }
}

/**
 * Formes de dates moins sûres (1465412345678, 190714_153012, 14072019, Jul 14 2019) : elles servent quand la photo
 * n'a pas de date, ou quand la personne choisit la date du nom, jamais pour contredire la prise de vue.
 */
fun dateProbable(nom: String): Moment? {
    val t = sansAccent(RE_CONFLIT.replace(tige(nom), ""))
    val demain = LocalDateTime.now().plusDays(1)
    fun ok(m: Moment?) = m?.takeIf { it.d < demain }
    RE_MILLIS.find(t)?.let { m -> ok(Moment(heureLocale(m.groupValues[1].toLong())))?.let { return it } }
    RE_COURT.find(t)?.let { m -> val g = m.groupValues; ok(moment("20" + g[1], g[2].toInt(), g[3].toInt(), g[4], g[5], g[6]))?.let { return it } }
    RE_JMA_COLLE.find(t)?.let { m -> val g = m.groupValues; ok(moment(g[3], g[2].toInt(), g[1].toInt(), g[4], g[5], g[6]))?.let { return it } }
    RE_AMJ_SIMPLE.find(t)?.let { m -> val g = m.groupValues; ok(moment(g[1], g[2].toInt(), g[3].toInt()))?.let { return it } }
    RE_J_MOIS.find(t)?.let { m -> val g = m.groupValues; ok(moment(g[3], numeroMois(g[2]), g[1].toInt()))?.let { return it } }
    RE_MOIS_J.find(t)?.let { m -> val g = m.groupValues; ok(moment(g[3], numeroMois(g[1]), g[2].toInt()))?.let { return it } }
    return null
}

private fun precis(m: Moment?) = m != null && (m.p == Precision.SECONDE || m.p == Precision.JOUR)

/** La meilleure date à tirer du nom, sous toutes les formes connues. */
fun dateDuNomLarge(nom: String): Moment? = dateDuNom(nom).let { if (precis(it)) it else dateProbable(nom) ?: it }

/** La date du nom, choisie par la personne : le premier jour si le nom ne donne que le mois ou l'année. */
fun dateChoisieDuNom(nom: String): Moment? = dateDuNomLarge(nom)?.let { if (precis(it)) it else Moment(it.d, Precision.JOUR) }

/** Le même nom avec la date [d] : seuls les chiffres de la date changent. Null si la date du nom n'est pas en chiffres. */
fun remplacerDate(nom: String, d: LocalDateTime): String? {
    val t = tige(nom)
    if (RE_CONFLIT.containsMatchIn(t)) return null
    val (m, r) = dateDansTexte(t) ?: return null
    if (m.p != Precision.SECONDE && m.p != Precision.JOUR) return null
    val avant = t.substring(r)
    val g = Regex("([0-9]{1,2})([^0-9])([0-9]{1,2})([^0-9])([0-9]{4})").matchEntire(avant)?.groupValues
    val apres = if (g != null) d.format(f("dd")) + g[2] + d.format(f("MM")) + g[4] + d.format(f("yyyy")) else {
        val chiffres = d.format(f("yyyyMMddHHmmss"))
        val n = avant.count { it in '0'..'9' }
        if (n != 8 && n != 14) return null
        var k = 0
        avant.map { if (it in '0'..'9') chiffres[k++] else it }.joinToString("")
    }
    return t.replaceRange(r, apres) + nom.substring(t.length)
}

fun tige(nom: String): String = nom.lastIndexOf('.').let { if (it > 0) nom.substring(0, it) else nom }
fun extension(nom: String): String = nom.lastIndexOf('.').let { if (it > 0) nom.substring(it).lowercase() else "" }

fun dateDuNom(nom: String): Moment? = dateDansTexte(RE_CONFLIT.replace(tige(nom), ""))?.first

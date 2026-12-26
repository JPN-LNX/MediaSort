package fr.mediasort.moteur

import java.text.Normalizer

/** Cherche ce qui cloche dans les tags et propose une correction quand elle est sûre. */
enum class Defaut(val titre: String) {
    MANQUE("Tags manquants"), GENRE("Genre donné par le reste de l’album"), ARTISTE("Artiste écrit de plusieurs façons"), ALBUM("Album écrit de plusieurs façons"),
    ARTISTE_ALBUM("Artiste de l’album manquant"), ANNEE("Années différentes dans un album"), DOUBLE("Pistes en double"),
    ABSENTE("Pistes absentes"), POCHETTE("Pochette absente")
}

class Souci(val defaut: Defaut, val titre: String, val detail: String, val morceaux: List<Morceau>,
            val tags: Map<Morceau, Tags> = emptyMap(), val source: Morceau? = null, val manquant: Tag? = null) {
    /** [source] : le morceau dont la pochette servira aux autres. [manquant] : le tag qui manque à tous ces morceaux. */
    val corrigeable get() = tags.isNotEmpty() || source != null
}

private val RE_ACCENT = Regex("\\p{Mn}+")
private val RE_ARTICLE = Regex("^(?:the|les?|la) +|^l['’]")

/** « The Beatles », « beatles » et « Beatles » donnent la même clé. */
fun cle(t: String): String {
    val x = Normalizer.normalize(t.lowercase(), Normalizer.Form.NFD).replace(RE_ACCENT, "").replace("&", " and ").replace(Regex("\\bet\\b"), "and").trim()
    fun net(y: String) = y.filter { it.isLetterOrDigit() }
    return net(x.replace(RE_ARTICLE, "")).ifEmpty { net(x) }.ifEmpty { t.trim().lowercase() }
}

/** La valeur la plus fréquente. À égalité, la plus petite dans l'ordre alphabétique. */
private fun frequente(l: List<String>) = l.groupingBy { it }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).first().key

private fun variantes(l: List<String>) = l.distinct().joinToString(" · ") { v -> "« $v » (${l.count { it == v }})" }

fun controler(l: List<Morceau>): List<Souci> {
    val bons = l.filter { it.ecrivable }
    val r = ArrayList<Souci>()

    for (k in A_COMPLETER) bons.filter { manque(it, k) }.takeIf { it.isNotEmpty() }?.let {
        r += Souci(Defaut.MANQUE, "${k.titre} : ${nombre(it.size, "morceau n’en a pas", "morceaux n’en ont pas")}", it.take(3).joinToString("\n") { m -> m.nom } + if (it.size > 3) "\n… et ${it.size - 3} de plus" else "", it, manquant = k)
    }

    // le même nom, écrit autrement
    fun unifier(d: Defaut, champs: List<Tag>, groupe: (Morceau) -> Any) {
        val ecrits = bons.flatMap { m -> champs.filter { m.t(it).isNotEmpty() }.map { Triple(m, it, m.t(it)) } }
        for (g in ecrits.groupBy { groupe(it.first) to cle(it.third) }.values) {
            val v = g.map { it.third }
            if (v.distinct().size < 2) continue
            val bonne = frequente(v)
            val changes = g.filter { it.third != bonne }.groupBy({ it.first }, { it.second to bonne }).mapValues { it.value.toMap() }
            r += Souci(d, bonne, variantes(v), changes.keys.toList(), changes)
        }
    }
    unifier(Defaut.ARTISTE, listOf(Tag.ARTISTE, Tag.ARTISTE_ALBUM)) { "" }
    unifier(Defaut.ALBUM, listOf(Tag.ALBUM)) { it.fichier.dossier }

    val albums = bons.filter { it.t(Tag.ALBUM).isNotEmpty() }.groupBy { it.fichier.dossier to cle(it.t(Tag.ALBUM)) }.values
    for (g in albums) {
        val sans = g.filter { it.t(Tag.ARTISTE_ALBUM).isEmpty() }
        val artistes = g.map { it.t(Tag.ARTISTE) }.filter { it.isNotEmpty() }.distinctBy(::cle)
        if (sans.isEmpty() || artistes.size < 3) continue
        val deja = g.map { it.t(Tag.ARTISTE_ALBUM) }.filter { it.isNotEmpty() }.distinct()
        val bon = if (deja.isEmpty()) DIVERS else deja.singleOrNull() ?: continue
        r += Souci(Defaut.ARTISTE_ALBUM, g[0].t(Tag.ALBUM), "${artistes.size} artistes. Proposé : « $bon », pour que l’album reste entier.", sans, sans.associateWith { mapOf(Tag.ARTISTE_ALBUM to bon) })
    }
    for (g in albums) {
        val (sans, avec) = g.partition { manque(it, Tag.GENRE) }
        val bon = avec.map { it.t(Tag.GENRE) }.distinct().singleOrNull() ?: continue
        if (sans.isNotEmpty()) r += Souci(Defaut.GENRE, g[0].t(Tag.ALBUM), "${nombre(sans.size, "morceau", "morceaux")} sur ${g.size} sans genre. Proposé : « $bon », comme les autres.", sans, sans.associateWith { mapOf(Tag.GENRE to bon) })
    }
    // deux disques « Greatest Hits » du même dossier restent séparés si leur artiste d'album le dit
    for (g in albums.flatMap { a -> a.groupBy { cle(it.t(Tag.ARTISTE_ALBUM)) }.values }) {
        val nom = g[0].t(Tag.ALBUM)
        val annees = g.map { it.t(Tag.ANNEE) }.filter { it.isNotEmpty() }
        if (annees.map { it.take(4) }.distinct().size > 1) {
            val bonne = frequente(annees.map { it.take(4) })
            val x = g.filter { it.t(Tag.ANNEE).isNotEmpty() && it.t(Tag.ANNEE).take(4) != bonne }
            r += Souci(Defaut.ANNEE, nom, "${variantes(annees.map { it.take(4) })}. Proposé : $bonne.", x, x.associateWith { mapOf(Tag.ANNEE to bonne) })
        }
        for ((disque, d) in g.groupBy { numeroDe(it.t(Tag.DISQUE)) ?: 1 }.toSortedMap()) {
            val pistes = d.filter { numeroDe(it.t(Tag.PISTE)) != null }.groupBy { numeroDe(it.t(Tag.PISTE))!! }
            val ou = if (g.any { (numeroDe(it.t(Tag.DISQUE)) ?: 1) != disque }) "$nom, disque $disque" else nom
            pistes.filterValues { it.size > 1 }.toSortedMap().takeIf { it.isNotEmpty() }?.let { x ->
                r += Souci(Defaut.DOUBLE, ou, x.entries.joinToString("\n") { (n, z) -> "Piste $n : " + z.joinToString(", ") { it.nom } }, x.values.flatten())
            }
            val dernier = maxOf(pistes.keys.maxOrNull() ?: 0, d.mapNotNull { totalDe(it.t(Tag.PISTE)) }.maxOrNull() ?: 0)
            val absentes = (1..minOf(dernier, 999)).filter { it !in pistes }
            // quelques morceaux isolés d'un album ne sont pas un album incomplet
            if (absentes.isNotEmpty() && pistes.size * 2 >= dernier)
                r += Souci(Defaut.ABSENTE, ou, "Il manque ${if (absentes.size > 1) "les pistes" else "la piste"} ${absentes.joinToString(", ")} sur $dernier.", d)
        }
        val nus = g.filter { !it.illustre }
        if (nus.isNotEmpty()) {
            val source = g.find { it.illustre }
            r += Souci(Defaut.POCHETTE, nom, if (source == null) "Aucun morceau n’a d’image." else "${nombre(nus.size, "morceau", "morceaux")} sur ${g.size} sans image. Proposé : celle des autres.", nus, source = source)
        }
    }
    return r.sortedBy { it.defaut }
}

/** Prépare les corrections choisies. Un morceau peut en recevoir plusieurs. */
fun proposerCorrections(l: List<Souci>): List<Morceau> {
    val lot = l.flatMap { it.morceaux }.distinct()
    oublier(lot)
    for (s in l) {
        for ((m, t) in s.tags) m.proposes = m.proposes + t
        val image = s.source?.let { pochetteDe(it.chemin) } ?: continue
        for (m in s.morceaux) m.pochette = ChoixPochette(image)
    }
    return lot.filter { it.proposes.isNotEmpty() || it.pochette != null }
}

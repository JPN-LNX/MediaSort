package fr.mediasort.moteur

import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** Dossiers vides, et dossiers qui ont exactement le même contenu. */
private val SANS_VALEUR = setOf("thumbs.db", "desktop.ini", ".ds_store")

/** [chemins] : le premier est celui qu'il est proposé de garder. */
class DossiersEgaux(val chemins: List<File>, val nombre: Int, val taille: Long)
class Dossiers(val vides: List<File>, val doubles: List<DossiersEgaux>)

private fun File.lien() = java.nio.file.Files.isSymbolicLink(toPath())

/** Tous les fichiers, cachés compris : un dossier avec un fichier caché n'est pas vide. Rien si un sous-dossier est illisible. */
private fun toutDans(d: File): List<File>? {
    val r = ArrayList<File>()
    for (f in d.listFiles() ?: return null) {
        if (f.isDirectory && !f.lien()) r += toutDans(f) ?: return null
        else if (f.name.lowercase() !in SANS_VALEUR) r += f
    }
    return r
}

/** Noms, sous-dossiers et contenus : deux dossiers de même signature sont interchangeables. */
private fun signatureDossier(d: File, fichiers: List<File>, stop: Stop, cache: HashMap<File, String>? = null): String {
    val h = MessageDigest.getInstance("SHA-256")
    for (f in fichiers.sortedBy { it.path })
        h.update((f.relativeTo(d).path + "\u0000" + (if (cache == null) empreinte(f, stop) else cache.getOrPut(f) { empreinte(f, stop) }) + "\n").toByteArray())
    return h.digest().joinToString("") { "%02x".format(it) }
}

private val RE_COPIE_DOSSIER = Regex("sauvegarde|backup|archive|copie|copy|\\([0-9]+\\)|- ?[0-9]$", RegexOption.IGNORE_CASE)
private val GARDER = compareBy<File>({ !Lieux.protege(it) }, { RE_COPIE_DOSSIER.containsMatchIn(it.path) }, { it.path.length }, { it.path })

fun chercherDossiers(racine: File, progression: Progression, stop: Stop): Dossiers {
    progression("Lecture des dossiers", 0, 0)
    val tous = LinkedHashMap<File, List<File>>()
    val vides = ArrayList<File>()
    fun voir(d: File) {
        if (stop()) throw Arret()
        for (x in d.listFiles().orEmpty().sortedBy { it.name.lowercase() }) {
            if (!x.isDirectory || x.name.startsWith(".") || x.lien() || Lieux.interdit(x) || Lieux.dApplication(x)) continue
            val l = toutDans(x)
            if (l != null && l.isEmpty() && !Lieux.protege(x)) { vides += x; continue }
            if (!l.isNullOrEmpty()) tous[x] = l
            voir(x)
        }
    }
    voir(racine)
    // d'abord les noms et les tailles, qui ne coûtent rien
    val candidats = tous.entries.filter { e -> e.value.none { it.lien() } }.groupBy { (d, l) -> l.map { it.relativeTo(d).path + "\u0000" + it.length() }.sorted() }.values.filter { it.size > 1 }
    val cache = HashMap<File, String>()
    val total = candidats.sumOf { it.size }
    var n = 0
    val groupes = candidats.flatMap { g ->
        g.mapNotNull { (d, l) ->
            if (stop()) throw Arret()
            progression("Comparaison des dossiers", ++n, total)
            try { signatureDossier(d, l, stop, cache) to d } catch (e: Arret) { throw e } catch (_: IOException) { null }
        }.groupBy({ it.first }, { it.second }).values.filter { it.size > 1 }
    }
    // « A » et « B » identiques : inutile de signaler aussi « A/x » et « B/x »
    val rang = HashMap<File, Int>()
    groupes.forEachIndexed { i, g -> g.forEach { rang[it] = i } }
    val doubles = groupes.filter { g ->
        val p = g.map { it.parentFile!! }
        !(p.toSet().size == p.size && p.all { rang[it] != null && rang[it] == rang[p[0]] })
    }.map { g -> tous.getValue(g[0]).let { l -> DossiersEgaux(g.sortedWith(GARDER), l.size, l.sumOf { it.length() }) } }
    return Dossiers(vides, doubles.sortedByDescending { it.taille * (it.chemins.size - 1) })
}

private fun retirer(d: File, j: Journal) {
    for (f in d.listFiles() ?: throw IOException("dossier illisible")) if (f.isDirectory && !f.lien()) retirer(f, j) else Corbeille.jeter(f, j)
    j.retirerDossier(d)
}

/** Retire les dossiers choisis. Leurs fichiers vont à la corbeille, après une dernière comparaison avec le dossier gardé. */
fun retirerDossiers(r: Dossiers, choisis: Set<File>, progression: Progression, stop: Stop): Pair<List<File>, List<String>> {
    val ok = ArrayList<File>()
    val erreurs = ArrayList<String>()
    val total = r.vides.count { it in choisis } + r.doubles.sumOf { g -> g.chemins.count { it in choisis } }
    fun essayer(d: File, travail: () -> Unit) {
        try { travail(); ok += d } catch (e: Arret) { throw e } catch (e: IOException) { erreurs += "${d.name} : ${e.raison()}" }
        progression("Retrait des dossiers", ok.size + erreurs.size, total)
    }
    Journal("Retrait de ${nombre(total, "dossier")}").use { j ->
        for (d in r.vides.filter { it in choisis }) {
            if (stop()) return ok to erreurs
            essayer(d) {
                if (toutDans(d)?.isEmpty() != true) throw IOException("n’est plus vide, laissé en place")
                retirer(d, j)
            }
        }
        for (g in r.doubles) for (d in g.chemins.filter { it in choisis }) {
            if (stop()) return ok to erreurs
            try {
                essayer(d) {
                    if (Lieux.protege(d)) throw IOException("dossier habituel du téléphone, laissé en place")
                    fun signe(x: File) = toutDans(x)?.takeIf { it.isNotEmpty() }?.let { signatureDossier(x, it, stop) }
                    val s = signe(d) ?: throw IOException("dossier illisible ou déjà vide")
                    // un dossier gardé ne doit pas être lui-même dans un dossier qui part
                    val garde = g.chemins.any { x -> x !in choisis && choisis.none { x.path.startsWith(it.path + "/") } && signe(x) == s }
                    if (!garde) throw IOException("laissé en place, aucun dossier gardé n’a le même contenu")
                    retirer(d, j)
                }
            } catch (_: Arret) { return ok to erreurs }
        }
    }
    return ok to erreurs
}

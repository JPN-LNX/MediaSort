package fr.mediasort.moteur

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Les étapes du « Grand ménage », dans l'ordre : d'abord mettre à l'abri, ensuite réunir, puis trier. */
enum class EtapeMenage { COPIE, RASSEMBLER, DOUBLONS, RATEES, DATES, RANGER }

const val PASSEE = "passée"

/** Avancement du « Grand ménage », gardé d'une fois sur l'autre pour chaque dossier. Il ne touche à aucun fichier. */
class SuiviMenage(defaut: File, private val f: File = File(Lieux.base, "menage.json")) {
    private val tous = LinkedHashMap<String, JSONObject>()
    var dossier: File = defaut
        private set

    init {
        try {
            val o = JSONObject(f.readText())
            val d = o.getJSONObject("dossiers")
            for (k in d.keys()) d.optJSONObject(k)?.takeIf { it.optJSONObject("faits") != null }?.let { tous[k] = it }
            // un ménage en cours reprend de lui-même
            val x = File(o.getString("dernier"))
            if (x.isDirectory && enCours(x)) dossier = x
        } catch (_: IOException) { } catch (_: JSONException) { }
    }

    private fun etat() = tous.getOrPut(dossier.path) { JSONObject().put("faits", JSONObject()) }
    private fun faits(d: File = dossier) = tous[d.path]?.optJSONObject("faits") ?: JSONObject()

    fun choisir(d: File) { dossier = d; garder() }
    /** « le 25/12/2026 », [PASSEE], ou rien. */
    fun fait(e: EtapeMenage): String = faits().optString(e.name)
    fun reussie(e: EtapeMenage) = fait(e).let { it.isNotEmpty() && it != PASSEE }
    fun enCours(d: File = dossier) = faits(d).length() in 1 until EtapeMenage.entries.size
    fun suivante(): EtapeMenage? = EtapeMenage.entries.find { fait(it).isEmpty() }

    /** Le dossier où travailler : celui du rassemblement s'il a eu lieu et existe encore, sinon le dossier choisi. */
    fun cible(): File = tous[dossier.path]?.optString("cible").orEmpty().let { if (it.isNotEmpty() && File(it).isDirectory) File(it) else dossier }

    /** [journal] : l'action qui a terminé l'étape, pour la rouvrir si on l'annule. */
    fun noter(e: EtapeMenage, journal: String = "", cible: File? = null) {
        faits().let { x -> x.put(e.name, "le " + LocalDate.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))); etat().put("faits", x) }
        etat().put("j" + e.name, journal)
        if (cible != null) etat().put("cible", cible.path)
        garder()
    }

    fun passer(e: EtapeMenage) { faits().let { x -> x.put(e.name, PASSEE); etat().put("faits", x) }; garder() }

    /** L'action a été annulée : l'étape est à refaire. */
    fun annuler(journal: String) {
        if (journal.isEmpty()) return
        for (o in tous.values) for (e in EtapeMenage.entries) if (o.optString("j" + e.name) == journal) {
            o.getJSONObject("faits").remove(e.name)
            o.remove("j" + e.name)
            if (e == EtapeMenage.RASSEMBLER) o.remove("cible")
        }
        garder()
    }

    /** L'avertissement sans sauvegarde ne vient qu'une fois par ménage. */
    fun aAvertir() = !reussie(EtapeMenage.COPIE) && !etat().optBoolean("averti")
    fun averti() { etat().put("averti", true); garder() }

    fun recommencer() { tous.remove(dossier.path); garder() }

    private fun garder() {
        // une simple commodité : en cas d'échec, les outils marchent quand même
        try {
            f.parentFile!!.mkdirs()
            val t = File(f.path + ".tmp")
            t.writeText(JSONObject().put("dernier", dossier.path).put("dossiers", JSONObject().also { o -> tous.forEach { (k, v) -> o.put(k, v) } }).toString())
            if (!t.renameTo(f)) t.delete()
        } catch (_: IOException) { }
    }
}

package fr.mediasort.moteur

import org.json.JSONObject
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sqrt

/** Lieux et contours des pays, sans Internet. Villes : GeoNames (CC BY 4.0). Contours : Natural Earth (domaine public). */
object Geo {
    var ouvrir: (String) -> InputStream = { throw IllegalStateException() }
    private const val KM = 111.2        // un degré de latitude

    /** De la plus peuplée à la moins peuplée. */
    class Villes(val noms: Array<String>, val codes: Array<String>, val la: FloatArray, val lo: FloatArray, val pop: IntArray, val grille: Map<Int, IntArray>)
    class Pays(val code: String, val nom: String, val anneaux: List<FloatArray>)

    val villes: Villes by lazy {
        val n = ArrayList<String>(); val c = ArrayList<String>(); val p = ArrayList<Int>()
        val la = ArrayList<Float>(); val lo = ArrayList<Float>()
        val g = HashMap<Int, ArrayList<Int>>()
        GZIPInputStream(ouvrir("villes.tsv.bin")).bufferedReader().useLines { l ->
            for (x in l) {
                val t = x.split('\t')
                n += t[0]; c += t[1].intern(); la += t[2].toFloat(); lo += t[3].toFloat(); p += t[4].toInt()
                g.getOrPut(cle(floor(la.last()).toInt(), floor(lo.last()).toInt())) { ArrayList() } += n.size - 1
            }
        }
        Villes(n.toTypedArray(), c.toTypedArray(), la.toFloatArray(), lo.toFloatArray(), p.toIntArray(), g.mapValues { it.value.toIntArray() })
    }
    private val donnees by lazy { JSONObject(GZIPInputStream(ouvrir("pays.json.bin")).bufferedReader().readText()) }
    val pays: List<Pays> by lazy {
        val c = donnees.getJSONArray("contours")
        (0 until c.length()).map { i ->
            val x = c.getJSONArray(i)
            val a = x.getJSONArray(2)
            Pays(x.getString(0), x.getString(1), (0 until a.length()).map { k ->
                a.getJSONArray(k).let { r -> FloatArray(r.length()) { r.getDouble(it).toFloat() } }
            })
        }
    }
    private val noms by lazy { donnees.getJSONObject("noms") }
    fun nomPays(code: String): String = noms.optString(code, code)

    private fun cle(i: Int, j: Int) = (i + 90) * 1000 + j + 180

    private fun dedans(la: Double, lo: Double, a: FloatArray): Boolean {
        var r = false
        var x1 = a[a.size - 2]; var y1 = a[a.size - 1]
        for (i in a.indices step 2) {
            val x2 = a[i]; val y2 = a[i + 1]
            if ((y1 > la) != (y2 > la) && lo < (x2 - x1) * (la - y1) / (y2 - y1) + x1) r = !r
            x1 = x2; y1 = y2
        }
        return r
    }

    /** (ville la plus proche, pays). La ville est vide si aucune n'est à moins de 30 km. */
    fun lieu(la: Double, lo: Double): Pair<String, String> {
        val v = villes
        val c = maxOf(0.05, cos(Math.toRadians(la)))
        val di = ceil(30 / KM).toInt()
        val dj = min(180, ceil(30 / KM / c).toInt())
        var mieux = -1
        var dmin = 30.0
        for (i in floor(la).toInt() - di..floor(la).toInt() + di) for (j in floor(lo).toInt() - dj..floor(lo).toInt() + dj)
            for (k in v.grille[cle(i, Math.floorMod(j + 180, 360) - 180)] ?: continue) {
                val dlo = abs(v.lo[k] - lo)
                // le centre d'une grande ville est loin de ses quartiers : on lui donne de l'avance
                val d = KM * hypot(v.la[k] - la, min(dlo, 360 - dlo) * c) - min(6.0, sqrt(v.pop[k].toDouble()) / 250)
                if (d < dmin) { mieux = k; dmin = d }
            }
        if (mieux >= 0) return v.noms[mieux] to noms.optString(v.codes[mieux], v.codes[mieux])
        return "" to (pays.find { p -> p.anneaux.count { dedans(la, lo, it) } % 2 == 1 }?.nom ?: "")
    }
}

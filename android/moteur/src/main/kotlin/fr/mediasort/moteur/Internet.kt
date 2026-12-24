package fr.mediasort.moteur

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Recherche dans MusicBrainz et Cover Art Archive. Seuls l'artiste, l'album et le titre sont envoyés, jamais un fichier
 * ni un nom de fichier.
 */
class Piste(val disque: Int, val numero: Int, val titre: String, val artiste: String)

class Edition(
    val id: String, val titre: String, val artiste: String, val annee: String, val pays: String, val nbPistes: Int, val support: String,
    val divers: Boolean = false, val groupe: String = "", val editeur: String = "", val genre: String = "", val disques: Int = 1, val pistes: List<Piste> = emptyList(),
    val rang: Int = 0, val note: Int = 100,
)

object Internet {
    /** MusicBrainz demande à chaque logiciel de dire son nom, sa version et où joindre son auteur. */
    var version = ""
    private val client get() = "MediaSort/$version ( https://github.com/JPN-LNX/MediaSort )"
    private const val API = "https://musicbrainz.org/ws/2"
    private const val IMAGES = "https://coverartarchive.org"
    private const val MAX = 12_000_000
    private var dernier = 0L

    /** Contenu d'une adresse, ou rien si elle n'existe pas. Remplacé pendant les tests. */
    var ouvrir: (String) -> ByteArray? = ::telecharger

    private fun telecharger(adresse: String): ByteArray? {
        var u = adresse
        var essais = 0
        var sauts = 0
        while (true) {
            val c = URL(u).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 25_000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", client)
                val code = try { c.responseCode } catch (e: IOException) {
                    // une coupure passagère mérite un second essai, une panne d'Internet se dit tout de suite
                    if (e is java.net.UnknownHostException || essais++ >= 3) throw IOException("pas de connexion à Internet, ou site injoignable", e)
                    Thread.sleep(1500)
                    continue
                }
                when {
                    code in 300..399 && sauts++ < 6 ->
                        // toujours chiffré, même si l'archive renvoie vers une adresse http
                        u = URL(URL(u), c.getHeaderField("Location") ?: throw IOException("réponse inattendue")).toString().replaceFirst("http://", "https://")
                    code == 404 -> return null
                    (code == 503 || code == 429) ->
                        // le site refuse des demandes quand il est chargé : il faut insister doucement
                        if (essais++ < 6) Thread.sleep(1500L * essais) else throw IOException("le site est trop occupé, réessayez dans quelques minutes")
                    code != 200 -> throw IOException("le site a répondu par une erreur ($code), réessayez plus tard")
                    else -> {
                        val s = ByteArrayOutputStream()
                        val t = ByteArray(1 shl 16)
                        c.inputStream.use { e ->
                            while (true) {
                                val n = e.read(t)
                                if (n < 0) break
                                s.write(t, 0, n)
                                if (s.size() > MAX) throw IOException("réponse trop grosse")
                            }
                        }
                        return s.toByteArray()
                    }
                }
            } finally {
                c.disconnect()
            }
        }
    }

    @Synchronized private fun json(chemin: String): JSONObject? {
        // le site demande une requête par seconde au plus
        val attente = dernier + 1100 - System.currentTimeMillis()
        if (attente in 1..1100) Thread.sleep(attente)
        try {
            return ouvrir("$API/$chemin")?.let { JSONObject(String(it, Charsets.UTF_8)) }
        } catch (e: JSONException) {
            throw IOException("réponse illisible", e)
        } finally {
            dernier = System.currentTimeMillis()
        }
    }

    private fun code(t: String) = URLEncoder.encode(t, "UTF-8")
    /** Les signes que le moteur de recherche prendrait pour des ordres. */
    private fun mots(t: String) = t.replace(Regex("[+\\-!(){}\\[\\]^\"~*?:\\\\/&|]"), " ").replace(Regex("\\s+"), " ").trim()

    private fun JSONArray?.liste(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
    private fun JSONObject.texte(k: String) = if (isNull(k)) "" else optString(k)
    /** Tirets et apostrophes ordinaires, plus commodes dans un nom de fichier. */
    private fun simple(t: String) = t.replace('\u2010', '-').replace('\u2019', '\'').trim()
    private fun credit(o: JSONObject) = simple(o.optJSONArray("artist-credit").liste().joinToString("") {
        it.texte("name").ifEmpty { it.optJSONObject("artist")?.texte("name").orEmpty() } + it.texte("joinphrase")
    })

    private const val ID_DIVERS = "89ad4ac3-39f7-470e-963a-56509c546377"

    /** Les disques officiels d'abord, puis les albums avant les compilations, les concerts et les enregistrements pirates. */
    private fun rang(o: JSONObject, groupe: JSONObject?): Int =
        (if (o.texte("status").let { it == "Official" || it.isEmpty() }) 0 else 4) + (if (groupe?.optJSONArray("secondary-types")?.let { t -> (0 until t.length()).any { t.optString(it) !in listOf("Soundtrack", "Spokenword", "Audiobook") } } == true) 2 else 0) +
            if (groupe?.texte("primary-type").let { it == "Album" || it.isNullOrEmpty() }) 0 else 1

    private fun edition(o: JSONObject): Edition {
        val media = o.optJSONArray("media").liste()
        val groupe = o.optJSONObject("release-group")
        val divers = o.optJSONArray("artist-credit").liste().any { it.optJSONObject("artist")?.texte("id") == ID_DIVERS }
        val pistes = media.flatMapIndexed { i, d ->
            val disque = d.optInt("position", i + 1)
            d.optJSONArray("tracks").liste().map { p ->
                Piste(disque, p.optInt("position"), simple(p.texte("title")), credit(p).ifEmpty { p.optJSONObject("recording")?.let(::credit).orEmpty() })
            }
        }
        val genre = listOfNotNull(o.optJSONArray("genres"), groupe?.optJSONArray("genres")).map { it.liste() }.firstOrNull { it.isNotEmpty() }
            ?.maxByOrNull { it.optInt("count") }?.texte("name").orEmpty().replaceFirstChar { it.uppercase() }
        return Edition(
            o.texte("id"), simple(o.texte("title")), if (divers) DIVERS else credit(o),
            groupe?.texte("first-release-date").orEmpty().ifEmpty { o.texte("date") }.take(4), o.texte("country"),
            o.optInt("track-count", media.sumOf { it.optInt("track-count") }), media.map { it.texte("format") }.filter { it.isNotEmpty() }.distinct().joinToString(" + "),
            divers, groupe?.texte("id").orEmpty(),
            simple(o.optJSONArray("label-info").liste().firstNotNullOfOrNull { it.optJSONObject("label")?.texte("name")?.ifEmpty { null } }.orEmpty()),
            genre, media.size.coerceAtLeast(1), pistes, rang(o, groupe), o.optInt("score", 100),
        )
    }

    /** Éditions d'un album. Sans réponse exacte, la recherche s'élargit aux mots séparés. */
    fun chercherAlbums(artiste: String, album: String): List<Edition> {
        val a = mots(artiste)
        val t = mots(album)
        if (t.isEmpty() && a.isEmpty()) return emptyList()
        fun demande(exact: Boolean): List<Edition> {
            fun v(x: String) = if (exact) "\"$x\"" else "($x)"
            val q = listOfNotNull(t.takeIf { it.isNotEmpty() }?.let { "release:${v(it)}" }, a.takeIf { it.isNotEmpty() && it != DIVERS }?.let { "artist:${v(it)}" }).joinToString(" AND ")
            return json("release?query=${code(q)}&fmt=json&limit=20")?.optJSONArray("releases").liste().map(::edition).let { l ->
                // une réponse nettement moins ressemblante passe derrière, même si le disque est officiel
                val meilleure = l.maxOfOrNull { it.note } ?: 0
                l.sortedBy { it.rang + if (it.note < meilleure - 10) 10 else 0 }
            }
        }
        return demande(true).ifEmpty { demande(false) }
    }

    /** Albums où figure un morceau : une seule édition de chacun. */
    fun chercherTitre(artiste: String, titre: String): List<Edition> {
        val t = mots(titre)
        val a = mots(artiste)
        if (t.isEmpty()) return emptyList()
        // sans ce filtre, les enregistrements pirates de concerts passent devant les disques
        fun demande(filtre: String): List<Edition> {
            val q = "recording:\"$t\"" + (if (a.isEmpty()) "" else " AND artist:\"$a\"") + filtre
            return json("recording?query=${code(q)}&fmt=json&limit=50")?.optJSONArray("recordings").liste().flatMap { r ->
                r.optJSONArray("releases").liste().map { x ->
                    val e = edition(x)
                    if (e.artiste.isNotEmpty()) e else Edition(e.id, e.titre, credit(r), e.annee, e.pays, e.nbPistes, e.support, e.divers, e.groupe, rang = e.rang)
                }
            }
        }
        return demande(" AND status:official").ifEmpty { demande("") }
            .sortedWith(compareBy({ it.rang }, { it.annee.ifEmpty { "9999" } })).distinctBy { it.groupe.ifEmpty { it.id } }.take(25)
    }

    /** L'édition complète, avec ses pistes. */
    fun charger(id: String): Edition =
        edition(json("release/${code(id)}?inc=recordings+artist-credits+labels+genres+release-groups&fmt=json") ?: throw IOException("cet album n’existe plus dans la base"))

    fun pochette(e: Edition): Pochette? {
        for (u in listOfNotNull("release/${e.id}", e.groupe.takeIf { it.isNotEmpty() }?.let { "release-group/$it" })) {
            val x = ouvrir("$IMAGES/$u/front-500")?.let { Pochette(it) } ?: continue
            if (x.jpeg || x.png) return x
        }
        return null
    }
}

private val RE_AJOUT = Regex("\\s*[(\\[].*$")

/** Ressemblance de deux titres, de 0 à 1. */
internal fun ressemblance(a: String, b: String): Double {
    val x = cle(a); val y = cle(b)
    if (x == y) return 1.0
    val p = cle(a.replace(RE_AJOUT, "")); val q = cle(b.replace(RE_AJOUT, ""))
    if (p.isNotEmpty() && p == q) return 0.9
    var ligne = IntArray(y.length + 1) { it }
    for (i in 1..x.length) {
        val n = IntArray(y.length + 1)
        n[0] = i
        for (j in 1..y.length) n[j] = minOf(n[j - 1] + 1, ligne[j] + 1, ligne[j - 1] + if (x[i - 1] == y[j - 1]) 0 else 1)
        ligne = n
    }
    return 1.0 - ligne[y.length].toDouble() / maxOf(x.length, y.length, 1)
}

/** Quel fichier est quelle piste ? Par le titre d'abord, puis par le numéro si le fichier n'a pas de titre reconnu. */
fun associer(l: List<Morceau>, e: Edition): Map<Morceau, Piste> {
    val r = LinkedHashMap<Morceau, Piste>()
    val libres = e.pistes.toMutableList()
    val lus = l.associateWith { m -> tagsDuNom(m.nom) + m.tags }
    fun numero(m: Morceau) = numeroDe(lus.getValue(m)[Tag.PISTE].orEmpty())
    fun disque(m: Morceau) = numeroDe(m.t(Tag.DISQUE)) ?: 1
    val paires = l.flatMap { m ->
        val t = lus.getValue(m)[Tag.TITRE].orEmpty()
        if (t.isEmpty()) emptyList() else e.pistes.map { p -> Triple(m, p, ressemblance(t, p.titre) + if (numero(m) == p.numero && disque(m) == p.disque) 0.05 else 0.0) }
    }.filter { it.third >= 0.75 }.sortedByDescending { it.third }
    for ((m, p, _) in paires) if (m !in r && p in libres) { r[m] = p; libres -= p }
    for (m in l) if (m !in r && lus.getValue(m)[Tag.TITRE].isNullOrEmpty()) libres.find { it.numero == numero(m) && it.disque == disque(m) }?.let { r[m] = it; libres -= it }
    return r
}

/** Prépare les tags trouvés. Un tag déjà rempli n'est changé que si [remplacer]. */
fun proposerEdition(choix: Map<Morceau, Piste>, e: Edition, image: Pochette?, remplacer: Boolean) {
    oublier(choix.keys.toList())
    for ((m, p) in choix) {
        val t = mapOf(
            Tag.TITRE to p.titre, Tag.ARTISTE to p.artiste.ifEmpty { e.artiste }, Tag.ALBUM to e.titre, Tag.ARTISTE_ALBUM to e.artiste, Tag.ANNEE to e.annee,
            Tag.PISTE to surTotal(p.numero, e.pistes.count { it.disque == p.disque }), Tag.DISQUE to if (e.disques > 1) "${p.disque}/${e.disques}" else "",
            Tag.GENRE to e.genre, Tag.EDITEUR to e.editeur, Tag.COMPILATION to if (e.divers) "1" else "",
        )
        m.proposes = t.filter { (k, v) -> v.isNotEmpty() && v != m.t(k) && (remplacer || m.t(k).isEmpty()) }
        if (image != null && (remplacer || !m.illustre)) m.pochette = ChoixPochette(image)
    }
}

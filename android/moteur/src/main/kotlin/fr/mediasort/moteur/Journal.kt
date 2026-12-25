package fr.mediasort.moteur

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** Déplacements sûrs, journal des opérations et annulation. */
fun IOException.raison(): String = when (this) {
    is FileAlreadyExistsException -> "ce nom est déjà pris"
    is NoSuchFileException, is java.io.FileNotFoundException -> "fichier introuvable ou protégé"
    is java.nio.file.AccessDeniedException -> "accès refusé par le téléphone"
    is java.io.SyncFailedException -> "mémoire pleine ou retirée"
    is FileSystemException -> reason ?: "refusé par le téléphone"
    else -> if (message?.contains("ENOSPC") == true) "plus de place sur le téléphone" else message ?: "erreur de lecture"
}

fun existe(f: File) = Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)

/** Renomme sans jamais écraser ; échoue si [b] existe. */
fun renommerSansEcraser(a: File, b: File) {
    if (existe(b)) {
        // la mémoire du téléphone ne distingue pas « a.JPG » de « a.jpg »
        if (!a.path.equals(b.path, true) || !Files.isSameFile(a.toPath(), b.toPath())) throw FileAlreadyExistsException(b.path)
        val tmp = File(a.parentFile, ".mediasort-${System.nanoTime()}")
        Files.move(a.toPath(), tmp.toPath())
        try {
            Files.move(tmp.toPath(), b.toPath())
        } catch (e: IOException) {
            Files.move(tmp.toPath(), a.toPath())
            throw e
        }
        return
    }
    Files.move(a.toPath(), b.toPath(), StandardCopyOption.ATOMIC_MOVE)
}

fun empreinte(f: File, stop: Stop = { false }): String {
    val h = MessageDigest.getInstance("SHA-256")
    val t = ByteArray(1 shl 18)
    f.inputStream().use { s ->
        while (true) {
            if (stop()) throw Arret()
            val n = s.read(t)
            if (n < 0) break
            h.update(t, 0, n)
        }
    }
    return h.digest().joinToString("") { "%02x".format(it) }
}

private val RE_COPIE_EN_COURS = Regex("\\.mediasort-[0-9]+\\.tmp")

/** Une coupure de courant ne doit pas effacer l'original avant que la copie porte vraiment son nom sur le disque. */
internal fun fixerSurDisque(f: File) {
    RandomAccessFile(f, "rw").use { it.fd.sync() }
    try {
        FileChannel.open(f.parentFile!!.toPath(), StandardOpenOption.READ).use { it.force(true) }
    } catch (_: IOException) {
        // certaines cartes mémoire ne le permettent pas pour un dossier
    }
}

/** Copie vérifiée, visible sous son nom définitif seulement une fois complète. */
fun copierSur(a: File, b: File) {
    val d = b.parentFile!!
    if (d.totalSpace > 0 && d.usableSpace < a.length()) throw IOException("plus assez de place à cet endroit")
    val tmp = File(d, ".mediasort-${System.nanoTime()}.tmp")
    try {
        a.inputStream().use { e -> FileOutputStream(tmp).use { s -> e.copyTo(s, 1 shl 18); s.fd.sync() } }
        tmp.setLastModified(a.lastModified())
        if (empreinte(a) != empreinte(tmp)) throw IOException("la copie ne correspond pas à l’original")
        renommerSansEcraser(tmp, b)
        fixerSurDisque(b)
        b.setLastModified(a.lastModified())
    } finally {
        tmp.delete()
    }
}

/** Déplace sans écraser. Entre deux mémoires : copie vérifiée, puis retrait de la source. */
fun deplacer(a: File, b: File) {
    if (Lieux.volumeDe(a) == Lieux.volumeDe(b)) {
        try {
            return renommerSansEcraser(a, b)
        } catch (_: AtomicMoveNotSupportedException) {
            // deux systèmes de fichiers malgré tout
        }
    }
    val avant = a.length() to a.lastModified()
    copierSur(a, b)
    if (avant != a.length() to a.lastModified() || !a.delete()) {
        if (existe(a)) b.delete()       // jamais si l'original a disparu entre-temps
        throw IOException("l’original ne peut pas être retiré")
    }
}

/** Remplace quelques octets d'un fichier et rétablit sa date de modification. */
fun ecrireOctets(f: File, l: List<Pair<Long, ByteArray>>) {
    val m = f.lastModified()
    RandomAccessFile(f, "rw").use { r ->
        for ((p, o) in l) { r.seek(p); r.write(o) }
        r.fd.sync()
    }
    f.setLastModified(m)
}

private fun hexa(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
private fun octets(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

/** Chaque opération est écrite AVANT d'agir : après une coupure, l'annulation reste possible. */
class Journal(titre: String) : Closeable {
    val nom: String = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSSSSS"))
    private val chemin = File(dossierJournaux().also { it.mkdirs() }, "$nom.jsonl")
    private val s = FileOutputStream(chemin)
    private var vide = true

    init {
        try {
            ligne(JSONObject().put("op", "titre").put("texte", titre))
        } catch (e: IOException) {
            s.close()
            chemin.delete()     // sinon ce journal vide cacherait la vraie dernière action
            throw e
        }
    }

    private fun ligne(o: JSONObject) {
        val debut = s.channel.position()
        try {
            s.write((o.toString() + "\n").toByteArray())
            s.fd.sync()
        } catch (e: IOException) {
            // mémoire pleine : une ligne à moitié écrite rendrait la suivante illisible
            s.channel.truncate(debut)
            throw e
        }
    }

    private fun noter(op: String, vararg v: Pair<String, Any>) {
        vide = false
        ligne(JSONObject().put("op", op).apply { v.forEach { put(it.first, it.second) } })
    }

    fun bouger(a: File, b: File) {
        noter("nom", "de" to a.path, "vers" to b.path, "modif" to a.lastModified())
        try {
            deplacer(a, b)
        } catch (e: IOException) {
            // refusé : l'annulation ne doit pas toucher au fichier qui portait déjà ce nom
            try { noter("echec") } catch (_: IOException) { }
            throw e
        }
    }

    fun creerDossiers(d: File) {
        val manque = generateSequence(d) { it.parentFile }.takeWhile { !it.isDirectory }.toList()
        for (x in manque.reversed()) {
            noter("mkdir", "dossier" to x.path)
            Files.createDirectory(x.toPath())
        }
    }

    fun retirerDossier(d: File) {
        noter("rmdir", "dossier" to d.path)
        Files.delete(d.toPath())
    }

    fun remplacerOctets(f: File, l: List<Octets>) {
        noter("octets", "fichier" to f.path, "zones" to JSONArray(l.map { JSONArray(listOf(it.pos, hexa(it.avant), hexa(it.apres))) }))
        ecrireOctets(f, l.map { it.pos to it.apres })
    }

    fun noterOriginal(f: File, original: File?) = noter("date", "fichier" to f.path, "original" to (original?.path ?: ""))
    fun noterEmpreinte(f: File) = noter("date_ok", "fichier" to f.path, "empreinte" to empreinte(f))

    /**
     * [neuf] prend la place de [f]. Seule la partie changée de l'ancien fichier est gardée : une étiquette de quelques
     * kilo-octets, pas le morceau entier.
     */
    fun remplacerPar(f: File, neuf: File, n: Int) {
        val (debut, fin) = partiesCommunes(f, neuf)
        val garde = File(File(dossierOriginaux(), nom), "%06d.morceau".format(n))
        garde.parentFile!!.mkdirs()
        RandomAccessFile(f, "r").use { r ->
            FileOutputStream(garde).use { s -> copier(r, debut, r.length() - fin - debut, s); s.fd.sync() }
        }
        noter("morceau", "fichier" to f.path, "ancien" to garde.path, "pos" to debut, "taille" to neuf.length() - fin - debut,
            "avant" to empreinte(f), "apres" to empreinte(neuf))
        neuf.setLastModified(f.lastModified())
        Files.move(neuf.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    fun dater(f: File, ms: Long) {
        noter("mtime", "fichier" to f.path, "avant" to f.lastModified(), "apres" to ms)
        if (!f.setLastModified(ms)) throw IOException("le téléphone refuse de changer la date du fichier")
    }

    override fun close() {
        s.close()
        if (vide) chemin.delete()
    }
}

/** Nombre d'octets identiques au début et à la fin des deux fichiers. */
private fun partiesCommunes(a: File, b: File): Pair<Long, Long> = RandomAccessFile(a, "r").use { x ->
    RandomAccessFile(b, "r").use { y ->
        val max = minOf(x.length(), y.length())
        val ta = ByteArray(1 shl 18)
        val tb = ByteArray(1 shl 18)
        var debut = 0L
        while (debut < max) {
            val n = minOf(max - debut, ta.size.toLong()).toInt()
            x.seek(debut); x.readFully(ta, 0, n)
            y.seek(debut); y.readFully(tb, 0, n)
            val i = (0 until n).firstOrNull { ta[it] != tb[it] }
            debut += i ?: n
            if (i != null) break
        }
        var fin = 0L
        while (fin < max - debut) {
            val n = minOf(max - debut - fin, ta.size.toLong()).toInt()
            x.seek(x.length() - fin - n); x.readFully(ta, 0, n)
            y.seek(y.length() - fin - n); y.readFully(tb, 0, n)
            val i = (0 until n).firstOrNull { ta[n - 1 - it] != tb[n - 1 - it] }
            fin += i ?: n
            if (i != null) break
        }
        debut to fin
    }
}

internal fun copier(r: RandomAccessFile, pos: Long, taille: Long, s: java.io.OutputStream) {
    val t = ByteArray(1 shl 18)
    r.seek(pos)
    var reste = taille
    while (reste > 0) {
        val n = r.read(t, 0, minOf(reste, t.size.toLong()).toInt())
        if (n < 0) throw IOException("fichier incomplet")
        s.write(t, 0, n)
        reste -= n
    }
}

/** Remet l'ancienne partie d'un fichier modifié par [Journal.remplacerPar]. */
private fun remettreMorceau(f: File, o: JSONObject) {
    val garde = File(o.getString("ancien"))
    val actuel = empreinte(f)
    if (actuel != o.getString("avant")) {
        if (actuel != o.getString("apres")) throw IOException("modifié depuis, laissé tel quel")
        if (!garde.isFile) throw IOException("la copie de l’original a été effacée")
        val tmp = File(f.parentFile, ".mediasort-${System.nanoTime()}.tmp")
        try {
            RandomAccessFile(f, "r").use { r ->
                FileOutputStream(tmp).use { s ->
                    val pos = o.getLong("pos")
                    val suite = pos + o.getLong("taille")
                    copier(r, 0, pos, s)
                    garde.inputStream().use { it.copyTo(s) }
                    copier(r, suite, r.length() - suite, s)
                    s.fd.sync()
                }
            }
            if (empreinte(tmp) != o.getString("avant")) throw IOException("l’original n’a pas pu être reconstitué")
            tmp.setLastModified(f.lastModified())
            Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
    }
    garde.delete()
}

fun dossierJournaux() = File(Lieux.base, "journaux")
fun dossierOriginaux() = File(Lieux.base, "originaux")
fun poidsOriginaux() = dossierOriginaux().walk().filter { it.isFile }.sumOf { it.length() }

fun dernierJournal(): File? = dossierJournaux().listFiles()?.filter { it.name.endsWith(".jsonl") }?.maxByOrNull { it.name }

private fun lireJournal(j: File): List<JSONObject> {
    val l = j.readLines().mapNotNull {
        try { JSONObject(it) } catch (_: JSONException) { null }     // ligne coupée par un arrêt brutal
    }
    return l.filterIndexed { i, o -> !(o.optString("op") == "nom" && l.getOrNull(i + 1)?.optString("op") == "echec") }
}

/** « Renommage de 3 fichier(s) » et sa date. */
fun titreJournal(j: File): Pair<String, String> {
    val premiere = j.useLines { it.firstOrNull() }.orEmpty()
    val t = try { JSONObject(premiere).optString("texte") } catch (_: JSONException) { "" }
    val n = j.name
    return t.ifEmpty { "Dernière action" } to "${n.substring(8, 10)}/${n.substring(5, 7)}/${n.substring(0, 4)} à ${n.substring(11, 13)}h${n.substring(14, 16)}"
}

/** Chaque fichier du journal est quelque part : les copies interrompues ne servent plus à rien. */
private fun intacts(ops: List<JSONObject>) = ops.filter { it.optString("op") == "nom" }.all { existe(File(it.getString("vers"))) || existe(File(it.getString("de"))) }

class Annulation(val retablis: Int, val erreurs: List<String>, val touches: List<File>)

/** Défait un journal, en commençant par la fin. */
fun annuler(journal: File, progression: Progression = { _, _, _ -> }): Annulation {
    val ops = lireJournal(journal)
    val faits = HashSet<String>()
    val touches = LinkedHashSet<File>()
    val erreurs = ArrayList<String>()
    val apres = ops.filter { it.optString("op") == "date_ok" }.associate { it.getString("fichier") to it.getString("empreinte") }
    val restes = ops.filter { it.optString("op") == "nom" }.flatMap { listOfNotNull(File(it.getString("vers")).parentFile, File(it.getString("de")).parentFile) }.toSet()
    for (d in restes) d.listFiles { _, n -> RE_COPIE_EN_COURS.matches(n) }?.takeIf { l -> l.isNotEmpty() && intacts(ops) }?.forEach { it.delete() }
    for ((i, o) in ops.asReversed().withIndex()) {
        val f = File(o.optString("vers").ifEmpty { o.optString("fichier").ifEmpty { o.optString("dossier") } })
        try {
            when (o.optString("op")) {
                "nom" -> {
                    val de = File(o.getString("de"))
                    if (!existe(f)) {
                        if (!existe(de)) throw IOException("introuvable")
                    } else if (Lieux.volumeDe(f) != Lieux.volumeDe(de) && f.isFile && de.isFile && memeContenu(f, de)) {
                        // coupure entre la copie et le retrait de l'original
                        Files.delete(f.toPath())
                        touches += f
                    } else {
                        if (existe(de) && !(de.path.equals(f.path, true) && Files.isSameFile(de.toPath(), f.toPath())))
                            throw IOException("l’ancien nom est déjà pris")
                        de.parentFile?.mkdirs()
                        deplacer(f, de)
                        // une carte mémoire arrondit les dates à deux secondes
                        o.optLong("modif").let { if (it > 0 && Math.abs(de.lastModified() - it) in 1..2000) de.setLastModified(it) }
                        faits += de.path
                        touches += f
                        touches += de
                    }
                }
                "octets" -> {
                    val z = o.getJSONArray("zones")
                    val l = (0 until z.length()).map { k -> z.getJSONArray(k).let { Triple(it.getLong(0), octets(it.getString(1)), octets(it.getString(2))) } }
                    if (!f.isFile) throw IOException("introuvable")
                    RandomAccessFile(f, "r").use { r ->
                        for ((p, av, ap) in l) {
                            val t = ByteArray(av.size)
                            r.seek(p)
                            if (p + t.size > r.length()) throw IOException("modifié depuis, laissé tel quel")
                            r.readFully(t)
                            // après une coupure, certaines zones peuvent encore avoir leur ancienne valeur
                            if (!t.contentEquals(av) && !t.contentEquals(ap)) throw IOException("modifié depuis, laissé tel quel")
                        }
                    }
                    ecrireOctets(f, l.map { it.first to it.second })
                    faits += f.path
                    touches += f
                }
                "date" -> {
                    val orig = o.getString("original")
                    if (orig.isEmpty()) throw IOException("date non rétablie, aucune copie de l’original n’avait été gardée")
                    val src = File(orig)
                    val actuel = empreinte(f)
                    if (actuel != empreinte(src)) {
                        if (apres[f.path] != null && apres[f.path] != actuel) throw IOException("modifié depuis, laissé tel quel")
                        remplacer(f, src)
                    }
                    src.delete()
                    faits += f.path
                    touches += f
                }
                "morceau" -> {
                    if (!f.isFile) throw IOException("introuvable")
                    remettreMorceau(f, o)
                    faits += f.path
                    touches += f
                }
                "mtime" -> {
                    val m = f.lastModified()
                    if (!f.isFile) throw IOException("introuvable")
                    if (Math.abs(m - o.getLong("apres")) > 2000 && m != o.getLong("avant")) throw IOException("modifié depuis, date laissée telle quelle")
                    f.setLastModified(o.getLong("avant"))
                    faits += f.path
                    touches += f
                }
                "rmdir" -> f.mkdirs()
                "mkdir" -> f.delete()       // sans effet si d'autres fichiers y sont arrivés
            }
        } catch (e: IOException) {
            erreurs += "${f.name} : ${e.raison()}"
        }
        progression("Annulation", i + 1, ops.size)
    }
    journal.renameTo(File(journal.path + if (erreurs.isEmpty()) ".annule" else ".partiel"))
    File(dossierOriginaux(), journal.name.removeSuffix(".jsonl")).delete()
    return Annulation(faits.size, erreurs, touches.toList())
}

/** Remplace le contenu de [f] par une copie vérifiée de [src]. */
fun remplacer(f: File, src: File) {
    val tmp = File(f.parentFile, ".mediasort-${System.nanoTime()}.tmp")
    try {
        copierSur(src, tmp)
        Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } finally {
        tmp.delete()
    }
}

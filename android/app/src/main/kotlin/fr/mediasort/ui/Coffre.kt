package fr.mediasort.ui

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.system.ErrnoException
import android.system.Os
import fr.mediasort.moteur.Coffre
import fr.mediasort.moteur.SAUVEGARDE
import fr.mediasort.moteur.Stop
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Une clé USB : Android n'y donne accès que par son sélecteur de dossiers, pas par des chemins. */
class CoffreDocuments(private val ctx: Context, private val arbre: Uri) : Coffre {
    private class Noeud(val id: String, val dossier: Boolean, var taille: Long) { var enfants: HashMap<String, Noeud>? = null }

    private val cr = ctx.contentResolver
    private val racine = Noeud(DocumentsContract.getTreeDocumentId(arbre), true, 0)
    /** L'utilisateur a pu choisir le dossier de sauvegarde lui-même, au lieu de celui qui le contient. */
    private val dedans = racine.id.substringAfterLast('/').substringAfterLast(':') == SAUVEGARDE

    private fun uri(n: Noeud) = DocumentsContract.buildDocumentUriUsingTree(arbre, n.id)

    /** Le sélecteur signale une clé retirée par toutes sortes d'exceptions. */
    private fun <T> sur(f: () -> T): T = try { f() } catch (e: IOException) { throw e } catch (e: RuntimeException) {
        throw IOException("la clé ne répond pas ou refuse l’accès", e)
    } catch (e: ErrnoException) { throw IOException(e.message, e) }

    private fun enfants(n: Noeud): HashMap<String, Noeud> = n.enfants ?: sur {
        val r = HashMap<String, Noeud>()
        val c = cr.query(DocumentsContract.buildChildDocumentsUriUsingTree(arbre, n.id),
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE), null, null, null)
            ?: throw IOException("la clé ne répond pas")
        c.use { while (it.moveToNext()) r[it.getString(1) ?: continue] = Noeud(it.getString(0), it.getString(2) == Document.MIME_TYPE_DIR, if (it.isNull(3)) 0 else it.getLong(3)) }
        n.enfants = r
        r
    }

    private fun morceaux(p: String) = p.split("/").let { if (dedans && it[0] == SAUVEGARDE) it.drop(1) else it }.filter { it.isNotEmpty() }

    private fun suivant(n: Noeud, nom: String) = enfants(n).let { e -> e[nom] ?: e.entries.find { it.key.equals(nom, true) }?.value }

    private fun trouver(l: List<String>): Noeud? = l.fold(racine as Noeud?) { n, x -> n?.let { suivant(it, x) } }

    private fun creer(n: Noeud, nom: String, type: String): Noeud = sur {
        val u = DocumentsContract.createDocument(cr, uri(n), type, nom) ?: throw IOException("création refusée par la clé")
        Noeud(DocumentsContract.getDocumentId(u), type == Document.MIME_TYPE_DIR, 0).also { x ->
            if (x.dossier) x.enfants = HashMap()
            enfants(n)[nom] = x
        }
    }

    private fun dossier(l: List<String>) = l.fold(racine) { n, x ->
        suivant(n, x)?.also { if (!it.dossier) throw IOException("un fichier porte déjà le nom du dossier « $x »") } ?: creer(n, x, Document.MIME_TYPE_DIR)
    }

    private fun retirerDe(parent: Noeud, n: Noeud) { enfants(parent).values.removeAll { it === n } }

    private fun renommer(parent: Noeud, n: Noeud, nom: String): Noeud = sur {
        val u = DocumentsContract.renameDocument(cr, uri(n), nom) ?: uri(n)
        val x = Noeud(DocumentsContract.getDocumentId(u), n.dossier, n.taille)
        retirerDe(parent, n)
        enfants(parent)[nom] = x
        // en cas de nom déjà pris, le système en choisit un autre sans le dire
        val reel = cr.query(u, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
        if (reel != nom) { parent.enfants = null; throw IOException("la clé a refusé ce nom") }
        x
    }

    override fun disponible() = try { racine.enfants.let { garde -> racine.enfants = null; enfants(racine); if (garde != null) racine.enfants = garde }; true } catch (_: IOException) { false }

    override fun libre(): Long? {
        val essai = try { creer(racine, "mediasort-${System.nanoTime()}.tmp", TYPE) } catch (_: IOException) { return null }
        return try {
            sur { cr.openFileDescriptor(uri(essai), "r")?.use { Os.fstatvfs(it.fileDescriptor).let { s -> s.f_bavail * s.f_frsize } }?.takeIf { it > 0 } }
        } catch (_: IOException) { null } finally {
            try { sur { DocumentsContract.deleteDocument(cr, uri(essai)) } } catch (_: IOException) { }
            retirerDe(racine, essai)
        }
    }

    override fun lister(base: String, stop: Stop): Map<String, Long> {
        val r = HashMap<String, Long>()
        fun voir(n: Noeud, p: String) {
            if (stop()) return
            for ((nom, x) in enfants(n).toList()) if (!nom.startsWith(".")) { if (x.dossier) voir(x, "$p/$nom") else r["$p/$nom"] = x.taille }
        }
        trouver(morceaux(base))?.let { voir(it, base) }
        return r
    }

    override fun existe(p: String) = trouver(morceaux(p)) != null

    override fun lire(p: String): InputStream = sur {
        val n = trouver(morceaux(p)) ?: throw IOException("copie introuvable")
        cr.openInputStream(uri(n)) ?: throw IOException("copie illisible")
    }

    override fun ecrire(p: String, date: Long, contenu: (OutputStream) -> Unit) {
        val l = morceaux(p)
        val n = creer(dossier(l.dropLast(1)), l.last(), TYPE)
        sur {
            val d: ParcelFileDescriptor = cr.openFileDescriptor(uri(n), "w") ?: throw IOException("écriture refusée par la clé")
            d.use { x -> FileOutputStream(x.fileDescriptor).let { s -> contenu(s); s.flush(); x.fileDescriptor.sync(); n.taille = x.statSize } }
        }
    }

    override fun deplacer(a: String, b: String) {
        val la = morceaux(a); val lb = morceaux(b)
        val pa = trouver(la.dropLast(1)) ?: throw IOException("copie introuvable")
        var n = suivant(pa, la.last()) ?: throw IOException("copie introuvable")
        val pb = dossier(lb.dropLast(1))
        if (suivant(pb, lb.last()).let { it != null && it !== n }) throw IOException("ce nom est déjà pris")
        if (pa === pb) { if (la.last() != lb.last()) renommer(pa, n, lb.last()); return }
        val nom = if (la.last() == lb.last()) la.last() else "mediasort-${System.nanoTime()}.tmp".also { n = renommer(pa, n, it) }
        val u = sur { DocumentsContract.moveDocument(cr, uri(n), uri(pa), uri(pb)) } ?: throw IOException("la clé refuse ce déplacement")
        val x = Noeud(DocumentsContract.getDocumentId(u), false, n.taille)
        retirerDe(pa, n)
        enfants(pb)[nom] = x
        if (nom != lb.last()) renommer(pb, x, lb.last())
    }

    override fun effacer(p: String) {
        val l = morceaux(p)
        val parent = trouver(l.dropLast(1)) ?: return
        val n = suivant(parent, l.last()) ?: return
        sur { DocumentsContract.deleteDocument(cr, uri(n)) }
        retirerDe(parent, n)
    }

    companion object {
        private const val TYPE = "application/octet-stream"
        private const val SYSTEME = "com.android.externalstorage.documents"
        /** « E9CA-0F20 » et « Photos » pour un dossier d'une clé ou d'une carte ; « primary » pour la mémoire du téléphone. */
        fun place(u: Uri): Pair<String, String>? = if (u.authority != SYSTEME) null else DocumentsContract.getTreeDocumentId(u).let { it.substringBefore(':') to it.substringAfter(':', "") }
    }
}

package fr.mediasort.moteur

import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalDateTime

/** Inscrire la bonne date dans les photos et vidéos. */

/** Date complète, ou midi si seul le jour est connu. Rien pour un mois ou une année seuls. */
fun dateAEcrire(f: Fichier): LocalDateTime? {
    val r = f.retenue ?: return null
    return when {
        !f.media -> null
        r.p == Precision.SECONDE -> r.d.withNano(0)
        r.p == Precision.JOUR -> r.d.toLocalDate().atTime(12, 0)
        else -> null
    }
}

/** La prise de vue est juste, mais une deuxième date inscrite dans la photo dit autre chose. */
fun secondaireSeule(f: Fichier) = Anomalie.SECONDAIRE in f.anomalies && dateAEcrire(f).let { it != null && it == f.prise }

/** Une date inscrite dans la photo doit-elle changer ? */
fun interneACorriger(f: Fichier): Boolean = dateAEcrire(f).let { it != null && f.ecrivable && (it != f.prise || secondaireSeule(f)) }

/** Un écart d'un jour au moins : les appareils datent le fichier quelques secondes après la prise de vue. */
fun fichierARedater(f: Fichier): Boolean = dateAEcrire(f).let { it != null && Duration.between(it, f.modif).abs() > Duration.ofDays(1) }

/**
 * Le nom contredit la prise de vue, qui est retenue : la date peut être corrigée dans le nom.
 * En dessous d'un jour, ce n'est pas un conflit : certains téléphones écrivent l'heure universelle dans le nom.
 */
fun conflitNom(f: Fichier): Boolean = Anomalie.NOM in f.anomalies && dateAEcrire(f).let { it != null && it == f.prise } &&
    f.duNom!!.ecart(f.prise!!) > Duration.ofDays(1) && !Lieux.dApplication(f.chemin) && remplacerDate(f.nom, f.prise!!) != null

/** Dans un conflit, la prise de vue est peut-être fausse : plus d'un an d'écart, ou date du fichier d'accord avec le nom. */
private fun priseContestee(f: Fichier): Boolean {
    val nom = f.duNom ?: return false
    return conflitNom(f) && (nom.ecart(f.prise!!) > Duration.ofDays(365) || nom.ecart(f.modif) <= Duration.ofDays(1))
}

/** La date vient du nom du fichier, mais le nom du dossier en dit une autre. */
private fun nomConteste(f: Fichier): Boolean {
    val dos = f.duDossier ?: return false
    val nom = f.duNom ?: return false
    return f.source == "nom du fichier" && dos.ecart(nom.d) > marge(dos.p)
}

/**
 * Une date déduite des photos voisines est proposée, jamais cochée d'avance. Une deuxième date plus récente non plus :
 * c'est peut-être celle de la numérisation.
 */
fun aCocher(f: Fichier) = f.manuelle != null || !Lieux.dApplication(f.chemin) && Anomalie.VOISINS !in f.anomalies && !priseContestee(f) && !nomConteste(f) && !(secondaireSeule(f) && f.secondaire!! > f.prise)

fun aCorriger(f: Fichier) = interneACorriger(f) || fichierARedater(f) || conflitNom(f)
fun aVerifier(f: Fichier) = f.media && dateAEcrire(f) == null

/** Pour le bilan : la date de la photo manque, est fausse ou étonne. Une simple date de copie décalée ne compte pas. */
fun dateDouteuse(f: Fichier) = f.media && (interneACorriger(f) || conflitNom(f) || aVerifier(f))

class Corrections(val internes: Int, val redates: Int, val renommes: Int, val erreurs: List<String>)

fun corrigerDates(lot: List<Fichier>, redater: Boolean, progression: Progression, stop: Stop): Corrections {
    var internes = 0
    var redates = 0
    var renommes = 0
    val erreurs = ArrayList<String>()
    Journal("Correction de la date de ${fichiers(lot.size)}").use { j ->
        val coffre = File(dossierOriginaux(), j.nom)
        for ((i, f) in lot.withIndex()) {
            if (stop()) break
            val d = dateAEcrire(f) ?: continue
            val conflit = conflitNom(f)
            try {
                if (interneACorriger(f)) {
                    inscrire(f, d, j, File(coffre, "%06d%s".format(i, f.ext)))
                    internes++
                }
                if (redater && fichierARedater(f)) {
                    j.dater(f.chemin, enMillis(d))
                    redates++
                }
                f.modif = heureLocale(f.chemin.lastModified())
                if (conflit) {
                    renommerAvecDate(f, d, j)
                    renommes++
                }
            } catch (e: IOException) {
                erreurs += "${f.nom} : ${e.raison()}"
            }
            evaluer(f)
            progression("Correction des dates", i + 1, lot.size)
        }
    }
    return Corrections(internes, redates, renommes, erreurs)
}

private fun renommerAvecDate(f: Fichier, d: LocalDateTime, j: Journal) {
    val voulu = remplacerDate(f.nom, d) ?: return
    val a = f.chemin
    var b = File(f.dossier, voulu)
    var k = 1
    while (existe(b)) b = File(f.dossier, "${tige(voulu)}-${++k}${voulu.substring(tige(voulu).length)}")
    j.bouger(a, b)
    f.chemin = b
    File(a.path + ".xmp").let { if (it.isFile) j.bouger(it, File(b.path + ".xmp")) }
}

private fun inscrire(f: Fichier, d: LocalDateTime, j: Journal, original: File) {
    val p = f.chemin
    val m = lireMeta(p)
    val octets = preparerOctets(p, m, d, f.scan)
    if (octets != null) {
        if (octets.isEmpty() && d == f.prise) throw IOException("la deuxième date n’a pas pu être corrigée")
        j.remplacerOctets(p, octets)
        if (lireMeta(p).prise != d) {
            ecrireOctets(p, octets.map { it.pos to it.avant })
            throw IOException("la date n’a pas pu être inscrite, photo laissée telle quelle")
        }
    } else {
        // la date manque : on prépare une copie complétée, on la contrôle, puis elle prend la place du fichier
        original.parentFile!!.mkdirs()
        val neuf = File(p.parentFile, ".mediasort-${System.nanoTime()}.tmp")
        try {
            ajouterDate(p, m, d, f.scan, f.prise, neuf)
            neuf.setLastModified(p.lastModified())
            if (lireMeta(neuf).prise != d) throw IOException("la date n’a pas pu être inscrite, photo laissée telle quelle")
            copierSur(p, original)
            j.noterOriginal(p, original)
            java.nio.file.Files.move(neuf.toPath(), p.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            j.noterEmpreinte(p)
        } finally {
            neuf.delete()
            original.parentFile!!.delete()      // seulement s'il est vide
        }
    }
    val x = lireMeta(p)
    f.prise = x.prise
    f.secondaire = x.secondaire
    f.ecrivable = x.ecrivable
    f.taille = p.length()
    f.manuelle = null
    f.voisins = null
}

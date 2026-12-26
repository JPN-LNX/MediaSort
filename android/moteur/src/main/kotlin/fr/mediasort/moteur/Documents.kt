package fr.mediasort.moteur

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipFile

/**
 * « Ranger les documents » : trouve la catégorie d'après le nom et le texte. Tout reste sur le téléphone.
 * Mêmes catégories, mêmes mots et même calcul que la version Debian (debian/mediasort/documents.py).
 */
const val CLASSES = "Documents classés"

/** Mots sans accent ni majuscule. Poids : 6 suffit à lui seul, 3 = fort, 1 = simple indice. Un « * » final accepte toutes les fins. */
private val MOTS: Map<String, Map<Int, String>> = linkedMapOf(
    "Factures" to mapOf(
        6 to "facture|factures|invoice|ticket de caisse",
        3 to "bon de commande|bon de livraison|montant ttc|total ttc|net a payer ttc|numero de facture|devis|garantie commerciale" +
            "|confirmation de commande|recu de paiement|preuve d achat",
        1 to "tva|total ht|siret|reference client|numero de client|commande|livraison|edf|engie|orange|sfr|free mobile|bouygues telecom" +
            "|amazon",
    ),
    "Banque" to mapOf(
        6 to "releve de compte*|releves de compte*|extrait de compte|rib|releve d identite bancaire|tableau d amortissement|releve bancaire" +
            "|offre de pret|releve de carte",
        3 to "solde crediteur|solde debiteur|nouveau solde|ancien solde|livret a|compte courant|compte cheques|convention de compte" +
            "|credit immobilier|pret immobilier|assurance vie|bank|compte de depot|plan d epargne|pea|ldds",
        1 to "banque|bancaire|iban|bic|virement|prelevement sepa|agios|credit agricole|bnp paribas|societe generale|caisse d epargne" +
            "|banque postale|boursorama|boursobank|credit mutuel|cic|lcl",
    ),
    "Impôts" to mapOf(
        6 to "avis d impot*|avis d imposition|impots|taxe fonciere|taxes foncieres|taxe d habitation|declaration de revenus" +
            "|declaration des revenus|declaration d impot*|avis de situation declarative|declaration automatique",
        3 to "direction generale des finances publiques|impots gouv fr|revenu fiscal de reference|numero fiscal" +
            "|centre des finances publiques|tresor public|recu fiscal|avis d echeancier|cerfa 2042|dgfip|credit d impot|reduction d impot",
        1 to "fiscal|fiscale|impot|nombre de parts|foyer fiscal|prelevement a la source",
    ),
    "Santé" to mapOf(
        6 to "ordonnance*|feuille de soins|compte rendu operatoire|compte rendu medical|certificat medical|carte vitale|carnet de sante" +
            "|carnet de vaccination|analyses medicales|analyses de sang|arret de travail|bilan sanguin|biologie medicale" +
            "|attestation de droits|ameli",
        3 to "assurance maladie|cpam|mutuelle|laboratoire d analyses|radiographie|echographie|irm|scanner|vaccin*|hopital|clinique" +
            "|compte rendu d hospitalisation|releve de remboursement*|medecin traitant|tiers payant|cardiolog*|dentiste|ophtalmolog*" +
            "|pharmacie|consultation medicale|posologie",
        1 to "docteur|dr|medecin|patient|patiente|medical|medicale|traitement|examen|sante|comprime*|securite sociale",
    ),
    "Assurances" to mapOf(
        6 to "attestation d assurance|attestation assurance|contrat d assurance|carte verte|certificat d assurance|constat amiable" +
            "|declaration de sinistre|assurance habitation|assurance auto|releve d information*",
        3 to "assurance scolaire|responsabilite civile|multirisque|numero de societaire|cotisation annuelle|avis d echeance|sinistre" +
            "|conditions generales d assurance|garanties souscrites|societaire|numero de contrat d assurance",
        1 to "assurance|assurances|assureur|assure|maif|macif|maaf|matmut|gmf|axa|allianz|groupama|franchise|police|souscripteur",
    ),
    "Travail" to mapOf(
        6 to "bulletin de paie|bulletin de paye|bulletin de salaire|bulletins de salaire|fiche de paie|fiche de paye|fiches de paie" +
            "|contrat de travail|curriculum vitae|lettre de motivation|certificat de travail|solde de tout compte|attestation employeur" +
            "|releve de carriere|titre de pension|attestation pole emploi|attestation france travail",
        3 to "cv|salaire brut|net a payer avant impot*|net imposable|conges payes|convention collective|pole emploi|france travail" +
            "|caisse de retraite|agirc arrco|carsat|assurance retraite|cotisations salariales|entretien annuel|note de frais",
        1 to "employeur|salarie|salaire|emploi|urssaf|retraite|experience professionnelle|embauche",
    ),
    "Logement" to mapOf(
        6 to "quittance de loyer|quittances de loyer|quittance loyer|contrat de location|bail|etat des lieux|acte de vente" +
            "|titre de propriete|assemblee generale des coproprietaires|permis de construire|diagnostic de performance energetique" +
            "|compromis de vente|charges de copropriete|taxe de sejour",
        3 to "loyer|locataire|bailleur|depot de garantie|syndic|copropriete|dpe|reglement de copropriete|appel de fonds|agence immobiliere" +
            "|declaration prealable de travaux",
        1 to "logement|appartement|proprietaire|location|immobilier|caf|surface habitable",
    ),
    "Voiture" to mapOf(
        6 to "carte grise|certificat d immatriculation|controle technique|certificat de cession|permis de conduire|avis de contravention" +
            "|carnet d entretien|certificat de non gage",
        3 to "immatriculation|vidange|contravention|kilometrage|plaquettes de frein|crit air|garage automobile",
        1 to "vehicule|voiture|moteur|pneu*|garage|renault|peugeot|citroen|dacia",
    ),
    "École et études" to mapOf(
        6 to "bulletin scolaire|certificat de scolarite|releve de notes|bulletin trimestriel|diplome*|baccalaureat|livret scolaire" +
            "|convention de stage|dossier d inscription scolaire|attestation de reussite",
        3 to "scolarite|conseil de classe|annee scolaire|cantine|parcoursup|universite|periscolaire|professeur principal" +
            "|liste de fournitures|rapport de stage",
        1 to "ecole|college|lycee|eleve|etudiant|etudiante|classe|trimestre|examen|cours|moyenne generale",
    ),
    "Famille et identité" to mapOf(
        6 to "acte de naissance|acte de mariage|acte de deces|livret de famille|carte d identite|carte identite|passeport" +
            "|carte nationale d identite|extrait de naissance|jugement de divorce|titre de sejour|testament|carte electorale" +
            "|carte d electeur|pacte civil de solidarite",
        3 to "etat civil|extrait d acte|nationalite francaise|officier de l etat civil|cni|succession|autorisation parentale" +
            "|autorisation de sortie du territoire",
        1 to "naissance|mariage|mairie|notaire|prefecture",
    ),
    "Voyages" to mapOf(
        6 to "carte d embarquement|boarding pass|billet electronique|billet d avion|billet de train|e ticket|confirmation de reservation" +
            "|reservation hotel|carnet de voyage",
        3 to "numero de vol|sncf connect|air france|booking com|airbnb|itineraire|e billet|embarquement|numero de reservation|ryanair" +
            "|easyjet|tgv inoui",
        1 to "voyage|vol|hotel|reservation|aeroport|gare|passager|sejour|train|sncf",
    ),
    "Modes d’emploi" to mapOf(
        6 to "mode d emploi|manuel d utilisation|manuel utilisateur|guide d utilisation|notice d utilisation|user manual|owner s manual" +
            "|notice de montage|guide de l utilisateur|user guide|manuel d instructions|quick start guide|guide de demarrage rapide",
        3 to "consignes de securite|notice|instructions de montage|depannage|manuel|caracteristiques techniques",
        1 to "appareil|installation|entretien|avertissement|piles",
    ),
)
val CATEGORIES = MOTS.keys.toList()

private const val MOT_SUR = 6.0
private const val SEUIL_SUR = 10.0
private const val SEUIL_DOUTE = 3.0
private const val AVANCE = 1.5
private const val DEBUT = 400
private const val TEXTE_MAX = 60_000

/** [categorie] vide : non reconnu. [sure] : assez d'indices, et une nette avance sur la catégorie suivante. */
class Classement(val categorie: String, val sure: Boolean, val mots: List<String>)

private val RE_AUTRE = Regex("[^a-z0-9]+")
private val RE_COLLE = Regex("(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|(?<=[A-Za-z])(?=[0-9])|(?<=[0-9])(?=[A-Za-z])")
private fun normaliserTexte(t: String) = RE_AUTRE.replace(sansAccent(t.replace("œ", "oe").replace("Œ", "OE")).lowercase(), " ").trim()

/** « FactureEDF_2024.pdf » donne « facture edf 2024 ». */
private fun normaliserNom(n: String) = normaliserTexte(RE_COLLE.replace(sansAccent(tige(n)), " "))

/** Souvent omis dans un nom : « avis_imposition ». */
private val PETITS = setOf("d", "de", "du", "des", "l", "la", "le")

private fun souple(mot: String): String {
    val l = normaliserTexte(mot).split(" ")
    return l.dropLast(1).joinToString("") { if (it in PETITS) "(?:$it )?" else "$it " } + l.last() + if (mot.endsWith("*")) "[a-z]*" else ""
}

// le plus long d'abord : « carte d identite » l'emporte sur « identite »
private val MOTIFS by lazy {
    MOTS.mapValues { (_, p) -> p.map { (poids, l) -> poids to Regex("(?<![a-z0-9])(?:" + l.split("|").sortedByDescending { it.length }.joinToString("|", transform = ::souple) + ")(?![a-z0-9])") } }
}

/** Un mot du nom compte double, un mot du début du texte une fois et demie. Chaque mot ne compte qu'une fois, à sa meilleure place. */
fun classer(nom: String, texte: String = ""): Classement {
    val n = normaliserNom(nom)
    val t = normaliserTexte(texte.take(TEXTE_MAX))
    class Note(val categorie: String, val vus: Map<String, Double>) { val total = vus.values.sum() }
    val notes = MOTIFS.map { (c, motifs) ->
        val vus = HashMap<String, Double>()
        for ((p, m) in motifs) {
            for (x in m.findAll(t)) vus.merge(x.value, p * if (x.range.first < DEBUT) 1.5 else 1.0, ::maxOf)
            for (x in m.findAll(n)) vus.merge(x.value, p * 2.0, ::maxOf)
        }
        Note(c, vus)
    }.sortedByDescending { it.total }
    val a = notes[0]
    if (a.total < SEUIL_DOUTE) return AUCUN
    return Classement(a.categorie, (a.vus.values.max() >= MOT_SUR || a.total >= SEUIL_SUR) && a.total >= notes[1].total * AVANCE,
        a.vus.entries.sortedWith(compareBy({ -it.value }, { it.key })).take(4).map { it.key })
}

/** Le texte d'un PDF demande une bibliothèque Android, fournie par l'application. */
var lirePdf: (File) -> String = { "" }

private val ZIPS = mapOf(".docx" to "word/document\\.xml", ".xlsx" to "xl/sharedStrings\\.xml", ".pptx" to "ppt/slides/slide[0-9]\\.xml",
    ".odt" to "content\\.xml", ".ods" to "content\\.xml", ".odp" to "content\\.xml").mapValues { Regex(it.value) }
private val TEXTES = setOf(".txt", ".md", ".csv", ".eml", ".rtf")
private val RE_BALISE = Regex("<[^>]*>")
private val RE_ENTITE = Regex("&(?:#([0-9]{1,7})|#x([0-9a-fA-F]{1,6})|(amp|lt|gt|quot|apos));")
private val CP1252: Charset = Charset.forName("windows-1252")

private fun java.io.InputStream.lireAuPlus(n: Int): ByteArray {
    val s = java.io.ByteArrayOutputStream()
    val t = ByteArray(1 shl 16)
    while (s.size() < n) { val k = read(t, 0, minOf(t.size, n - s.size())); if (k < 0) break; s.write(t, 0, k) }
    return s.toByteArray()
}

private fun sansBalises(x: String) = RE_ENTITE.replace(RE_BALISE.replace(x, " ")) { m ->
    val (d, h, nom) = m.destructured
    val c = if (d.isNotEmpty()) d.toInt() else if (h.isNotEmpty()) h.toInt(16) else when (nom) { "amp" -> 38; "lt" -> 60; "gt" -> 62; "quot" -> 34; else -> 39 }
    if (Character.isValidCodePoint(c)) String(Character.toChars(c)) else " "
}

private fun decoderTexte(b: ByteArray): String {
    if (b.size >= 2 && (b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte() || b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte())) return String(b, Charsets.UTF_16)
    // la lecture a pu couper le dernier caractère en deux
    for (n in b.size downTo maxOf(0, b.size - 3)) try {
        return Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b, 0, n)).toString()
    } catch (_: CharacterCodingException) { }
    return String(b, CP1252)
}

/** Début du texte d'un document. Vide s'il est numérisé, abîmé ou d'un format inconnu. */
fun texteDe(f: File): String = try {
    when (val e = extension(f.name)) {
        ".pdf" -> lirePdf(f)
        in ZIPS -> ZipFile(f).use { z ->
            // lecture limitée : un fichier piégé peut se déplier sans fin
            z.entries().asSequence().filter { ZIPS.getValue(e).matches(it.name) }.take(5).joinToString(" ") { x -> sansBalises(String(z.getInputStream(x).use { it.lireAuPlus(2 shl 20) }, Charsets.UTF_8)) }
        }
        in TEXTES -> {
            var t = decoderTexte(f.inputStream().use { it.lireAuPlus(TEXTE_MAX * 2) })
            if (e == ".rtf") {
                t = Regex("\\\\'([0-9a-fA-F]{2})").replace(t) { m -> String(byteArrayOf(m.groupValues[1].toInt(16).toByte()), CP1252) }
                t = Regex("\\\\[a-z]+-?[0-9]* ?|[{}]").replace(t, " ")
            }
            t
        }
        else -> ""
    }
} catch (_: IOException) { "" } catch (_: IllegalArgumentException) { "" } catch (_: IllegalStateException) { "" }

enum class Lecture { TEXTE, SCAN, PHOTO }

class DocumentLu(val fichier: Fichier, val classement: Classement, val lecture: Lecture = Lecture.TEXTE)

/**
 * Les documents de [racine], hors applications, projets et dossiers réservés. Ne déplace rien.
 * Avec un [lecteur], les PDF scannés sont lus aussi, et les photos de papiers si [photos] est vrai.
 */
fun chercherDocuments(racine: File, dest: File, progression: Progression, stop: Stop, lecteur: LecteurScans? = null, memoire: MemoireScans? = null, photos: Boolean = false): List<DocumentLu> {
    val l = chercherEparpilles(racine, dest, progression, stop).origines.filter { !it.reserve }.flatMap { it.fichiers }
        .filter { x -> typeDe(x.chemin).let { it == "Documents" || it == "Photos" && photos && lecteur != null && !estCapture(x.chemin) } }
    val faits = java.util.concurrent.atomic.AtomicInteger()

    /** Rien si la lecture a été arrêtée. */
    fun scan(f: File, lire: () -> Classement): Classement? {
        memoire?.connu(f)?.let { return it }
        if (memoire?.commencer(f) == false) return Classement("", false, emptyList())
        val c = lire()
        if (stop()) { memoire?.abandonner(f); return null }
        memoire?.noter(f, c)
        return c
    }

    fun lire(f: File) = try { lecteur!!.pages(f).map { lireImage(it, stop) }.filter { it.isNotEmpty() }.joinToString(" ") } catch (_: IOException) { "" }

    return enParallele(l, "Lecture des documents", { _, _, _ -> }, stop) { x ->
        val f = x.chemin
        val r = if (stop()) null else if (typeDe(f) == "Photos")
            // jamais sûre : une photo ne quitte pas l'album sans un choix de l'utilisateur
            scan(f) { if (lecteur!!.ressembleAUnPapier(f)) lire(f).let { if (it.isEmpty()) null else classer(x.nom, it) }?.let { Classement(it.categorie, false, it.mots) } ?: AUCUN else AUCUN }
                ?.takeIf { it.categorie.isNotEmpty() }?.let { DocumentLu(x, it, Lecture.PHOTO) }
        else {
            val t = texteDe(f)
            if (lecteur != null && extension(f.name) == ".pdf" && t.count { it.isLetter() } < LETTRES_MIN)
                scan(f) { classer(x.nom, t + " " + lire(f)) }?.let { DocumentLu(x, it, Lecture.SCAN) }
            else DocumentLu(x, classer(x.nom, t))
        }
        progression("Lecture des documents", faits.incrementAndGet(), l.size)
        r
    }.filterNotNull()
}

private val AUCUN = Classement("", false, emptyList())

fun planifierDocuments(choix: List<Pair<Fichier, String>>, dest: File): List<Etape> = planifierSansEcraser(choix.map { (f, c) -> f to File(dest, c) })

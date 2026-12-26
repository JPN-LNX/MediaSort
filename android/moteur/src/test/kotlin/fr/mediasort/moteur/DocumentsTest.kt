package fr.mediasort.moteur

import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.charset.Charset
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** « Ranger les documents », « Tri rapide » et « Grand ménage ». Mêmes exemples que la version Debian (test_29.py). */
class DocumentsTest {
    private lateinit var r: File
    private val p: Progression = { _, _, _ -> }
    private val s: Stop = { false }

    @Before fun debut() {
        r = Files.createTempDirectory("ms").toFile().canonicalFile
        Lieux.base = File(r, ".MediaSort")
        Lieux.volumes = listOf(r)
    }
    @After fun fin() { r.deleteRecursively(); lirePdf = { "" } }

    private fun f(nom: String, b: ByteArray = nom.toByteArray()) = File(r, nom).also { it.parentFile.mkdirs(); it.writeBytes(b); it.setLastModified(1516500000000) }
    private fun zip(nom: String, dedans: String, t: String) = f(nom).also { ZipOutputStream(it.outputStream()).use { z -> z.putNextEntry(ZipEntry(dedans)); z.write(t.toByteArray()) }; it.setLastModified(1516500000000) }
    private fun etat() = r.walk().filter { ".MediaSort" !in it.path }.associate { it.relativeTo(r).path to if (it.isFile) empreinte(it) + it.lastModified() else "" }

    private val noms = mapOf(
        "FactureEDF_2024-03.pdf" to "Factures", "releve_de_compte_0324.pdf" to "Banque", "RIB.pdf" to "Banque", "avis_imposition_2023.pdf" to "Impôts", "Avis d'impôt 2024 sur les revenus.pdf" to "Impôts",
        "TaxeFonciere2023.pdf" to "Impôts", "ordonnance dr Martin.pdf" to "Santé", "attestation_assurance_habitation.pdf" to "Assurances", "BulletinDePaie_Janvier.pdf" to "Travail", "CV_2024.docx" to "Travail",
        "quittance loyer mars.pdf" to "Logement", "controle technique clio.pdf" to "Voiture", "certificat_de_scolarite.pdf" to "École et études", "carte_identite_recto.pdf" to "Famille et identité",
        "boarding-pass.pdf" to "Voyages", "Notice d’utilisation four.pdf" to "Modes d’emploi", "scan0012.pdf" to "", "roman chapitre 3.odt" to "", "liste courses.txt" to "", "ribambelle.pdf" to "", "bailleul photos.txt" to "")

    private val textes = mapOf(
        "Factures" to "EDF - Service client. Facture n° 12345 du 12 mars 2024. Référence client 88. Total HT 54,20 TVA 10,84 Montant TTC 65,04 €. Prélèvement sur votre compte bancaire IBAN FR76 le 28 mars.",
        "Banque" to "CRÉDIT AGRICOLE. RELEVÉ DE COMPTE. Compte courant n° 000. Ancien solde créditeur 1 200,00. Virement salaire 1 900. Prélèvement SEPA EDF facture. Prélèvement impôts gouv. Nouveau solde créditeur 2 400,00",
        "Impôts" to "DIRECTION GÉNÉRALE DES FINANCES PUBLIQUES. Avis d'impôt 2023 sur les revenus 2022. Numéro fiscal. Revenu fiscal de référence 24 000. Nombre de parts 2,5. Salaires 22 000. Prélèvement à la source",
        "Santé" to "Docteur Anne Dupont, médecin généraliste. Ordonnance. Paracétamol 1 g, un comprimé trois fois par jour, traitement 5 jours. ",
        "Assurances" to "MAIF. Attestation d'assurance responsabilité civile. Le sociétaire est assuré pour son logement et son véhicule. Contrat multirisque.",
        "Travail" to "BULLETIN DE PAIE. Période mars 2024. Employeur SARL X. SIRET. Salaire brut 2 300. Assurance maladie. Assurance vieillesse. Mutuelle. Net à payer avant impôt 1 800. Prélèvement à la source. Virement sur compte. Congés payés 12",
        "Logement" to "QUITTANCE DE LOYER. Le bailleur déclare avoir reçu du locataire la somme de 650 euros, loyer et charges de l'appartement, mars 2024.",
        "Voiture" to "Procès-verbal de CONTRÔLE TECHNIQUE. Véhicule Renault Clio. Immatriculation AB-123-CD. Kilométrage 123 000. Défaillances mineures. Facture jointe",
        "École et études" to "Collège Jean Moulin. Bulletin trimestriel, classe de 4e, élève. Moyenne générale 13,2. Conseil de classe du 12 mars. Professeur principal",
        "Famille et identité" to "Mairie de Lyon. EXTRAIT D'ACTE de naissance. L'officier de l'état civil. Acte de naissance n° 45",
        "Voyages" to "SNCF Connect. Confirmation de réservation. Votre voyage Lyon Paris. TGV INOUI 6612. Passager adulte. Montant TTC 45 €",
        "Modes d’emploi" to "Lave-linge X200. Manuel d'utilisation. Consignes de sécurité. Installation de l'appareil. Entretien. Dépannage. Garantie commerciale")

    @Test fun memesReponsesQueDebian() {
        assertEquals(textes.keys, CATEGORIES.toSet())
        for ((n, c) in noms) classer(n).let { assertEquals(n, c to c.isNotEmpty(), it.categorie to it.sure) }
        for ((c, t) in textes) classer("scan01.pdf", t).let { assertEquals("$c ${it.mots}", c to true, it.categorie to it.sure) }
        assertFalse(classer("doc.pdf", "Chère Marie, nous étions en voyage la semaine dernière, le train était en retard et l'hôtel charmant.").sure)
        classer("doc3.txt", "Bonjour docteur, voici mon examen. Le patient a repris son traitement.").let { assertEquals("Santé" to false, it.categorie to it.sure) }
        classer("devis toiture.pdf").let { assertEquals("Factures" to true, it.categorie to it.sure) }
        assertEquals("", classer("recette.txt", "Tarte aux pommes : 4 oeufs, farine, sucre, cuire 30 minutes").categorie)
        assertEquals("un mot répété ne compte qu'une fois", "", classer("x", "banque ".repeat(500)).categorie)
    }

    @Test fun rangeEtAnnule() {
        f("vrac/scan1.pdf"); lirePdf = { if (it.name == "scan1.pdf") textes.getValue("Banque") else throw java.io.IOException("abîmé") }
        zip("vrac/a.docx", "word/document.xml", "<w:p><w:t>" + textes.getValue("Travail").replace(" ", "</w:t> <w:t>") + "</w:t></w:p>")
        zip("vrac/b.odt", "content.xml", "<t>" + textes.getValue("Logement").replace("'", "&apos;") + "</t>")
        zip("c.xlsx", "xl/sharedStrings.xml", "<t>" + textes.getValue("Impôts") + "</t>")
        f("d.txt", textes.getValue("École et études").toByteArray(Charset.forName("windows-1252")))
        f("e.txt", textes.getValue("Voyages").toByteArray(Charsets.UTF_16))
        f("f.rtf", "{\\rtf1\\ansi {\\b Relev\\'e9 de compte}\\par Solde cr\\'e9diteur}".toByteArray())
        f("casse.pdf"); f("casse.docx", "PK\u0003\u0004xx".toByteArray()); zip("bombe.odt", "content.xml", "a".repeat(60 shl 20)); f("vide.txt", ByteArray(0))
        f("facture.txt", "un".toByteArray()); f("vrac/Facture.txt", "deux".toByteArray()); f("vrac/anciens/facture 3.txt", "trois".toByteArray())
        f("photo facture.jpg"); f("proj/.git/x"); f("proj/facture.txt"); f("WhatsApp/facture.pdf"); f("Android/media/com.whatsapp/facture.pdf")
        val dest = File(r, CLASSES)
        f("$CLASSES/Factures/facture.txt", "déjà là".toByteArray())
        val avant = etat()
        val l = chercherDocuments(r, dest, p, s)
        assertEquals(mapOf("vrac/scan1.pdf" to "Banque", "vrac/a.docx" to "Travail", "vrac/b.odt" to "Logement", "c.xlsx" to "Impôts", "d.txt" to "École et études", "e.txt" to "Voyages", "f.rtf" to "Banque",
            "casse.pdf" to "", "casse.docx" to "", "bombe.odt" to "", "vide.txt" to "", "facture.txt" to "Factures", "vrac/Facture.txt" to "Factures", "vrac/anciens/facture 3.txt" to "Factures"),
            l.associate { it.fichier.chemin.relativeTo(r).path to it.classement.categorie })
        val plan = planifierDocuments(l.filter { it.classement.categorie.isNotEmpty() }.map { it.fichier to it.classement.categorie }, dest)
        assertEquals("rien ne bouge avant l'accord", avant, etat())
        assertEquals(10 to emptyList<String>(), ranger(plan, r, true, p, s, "Rangement des documents"))
        val apres = etat()
        assertEquals("aucun contenu perdu ni changé", avant.values.filter { it.isNotEmpty() }.sorted(), apres.values.filter { it.isNotEmpty() }.sorted())
        assertEquals(avant["$CLASSES/Factures/facture.txt"], apres["$CLASSES/Factures/facture.txt"])
        assertEquals(setOf("un", "deux"), listOf("facture (2).txt", "Facture (3).txt", "Facture (2).txt", "facture (3).txt").map { File(dest, "Factures/$it") }.filter { it.isFile }.map { it.readText() }.toSet())
        assertTrue(File(r, "proj/facture.txt").isFile)
        assertEquals("déjà classés : plus rien à prendre", 0, chercherDocuments(r, dest, p, s).count { it.classement.categorie.isNotEmpty() })
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
        assertEquals(avant, etat())
    }

    @Test fun triRapideReprend() {
        val l = (1..5).map { f("Photos/IMG_2020010${it}_120000.jpg") }.reversed()
        f("Photos/note.txt")
        fun chercher() = chercherATrier(r, CarnetTri(), p, s)
        val c = CarnetTri()
        assertEquals("les plus récentes d'abord", l, chercher().restantes)
        c.noter(l[0], true); c.noter(l[1], false); c.noter(l[2], false); c.noter(l[2], null)
        chercher().let { assertEquals(l.drop(2), it.restantes); assertEquals(listOf(l[1]), it.aJeter); assertEquals(1, it.gardees) }
        assertTrue("rien n'est jeté par le tri lui-même", l.all { it.isFile })
        l[1].writeText("une autre photo, plus longue, sous le même nom")
        chercher().let { assertTrue("un fichier remplacé redevient à voir", l[1] in it.restantes && it.aJeter.isEmpty()) }
        // jetée puis récupérée : elle est de nouveau à voir, jamais « à jeter » d'office
        c.noter(l[3], false)
        assertEquals(listOf(l[3]), Corbeille.jeterTous(listOf(l[3]), p, s).first)
        c.oublier(listOf(l[3]))
        assertEquals(emptyList<String>(), annuler(dernierJournal()!!).erreurs)
        chercher().let { assertTrue(l[3] in it.restantes && it.aJeter.isEmpty()) }
        // carnet coupé par un arrêt brutal
        File(Lieux.base, "tri-rapide.txt").appendText("-12 /coup")
        assertEquals(1, chercher().gardees)
        CarnetTri().toutOublier()
        assertEquals(5, chercher().restantes.size)
    }

    @Test fun suiviDuMenage() {
        val a = File(r, "A").also { it.mkdirs() }
        val reuni = File(r, "Réuni").also { it.mkdirs() }
        fun lire() = SuiviMenage(r)
        lire().let { assertEquals(r, it.dossier); assertFalse(it.enCours()); assertEquals(EtapeMenage.COPIE, it.suivante()); assertTrue(it.aAvertir()) }
        lire().let { it.choisir(a); it.passer(EtapeMenage.COPIE); it.averti() }
        lire().let {
            assertEquals(a, it.dossier); assertTrue(it.enCours()); assertFalse(it.reussie(EtapeMenage.COPIE)); assertFalse(it.aAvertir()); assertEquals(EtapeMenage.RASSEMBLER, it.suivante())
            it.noter(EtapeMenage.RASSEMBLER, "j1", reuni)
        }
        lire().let {
            assertEquals(reuni, it.cible()); assertTrue(it.reussie(EtapeMenage.RASSEMBLER)); assertEquals(EtapeMenage.DOUBLONS, it.suivante())
            it.annuler("autre"); assertTrue(it.reussie(EtapeMenage.RASSEMBLER))
            it.annuler("j1"); assertEquals(EtapeMenage.RASSEMBLER, it.suivante()); assertEquals(a, it.cible())
            it.noter(EtapeMenage.RASSEMBLER, "", reuni); reuni.delete(); assertEquals("dossier disparu", a, it.cible())
            for (e in EtapeMenage.entries) it.noter(e)
            assertNull(it.suivante()); it.choisir(r); assertEquals(EtapeMenage.COPIE, it.suivante())
        }
        assertEquals("terminé : le dossier proposé est de nouveau celui de l'accueil", r, lire().dossier)
        File(Lieux.base, "menage.json").writeText("{cassé")
        assertEquals(r, lire().dossier)
    }
}

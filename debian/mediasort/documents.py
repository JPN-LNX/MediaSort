"""MediaSort - « Ranger les documents » : trouve la catégorie d'après le nom et le texte. Tout reste sur l'ordinateur.

La version Android reprend les mêmes catégories, les mêmes mots et le même calcul."""
import html
import os
import re
import subprocess
import zipfile
from collections import namedtuple
from concurrent.futures import ThreadPoolExecutor

from . import core, lecture, rassembler, ratees

NOM = 'Documents classés'
# Mots sans accent ni majuscule. Poids : 6 = suffit à lui seul, 3 = fort, 1 = simple indice.
# Un « * » final accepte toutes les fins de mot.
CATEGORIES = {
    'Factures': {
        6: ['facture', 'factures', 'invoice', 'ticket de caisse'],
        3: ['bon de commande', 'bon de livraison', 'montant ttc', 'total ttc', 'net a payer ttc', 'numero de facture',
            'devis', 'garantie commerciale', 'confirmation de commande', 'recu de paiement', 'preuve d achat'],
        1: ['tva', 'total ht', 'siret', 'reference client', 'numero de client', 'commande', 'livraison', 'edf', 'engie',
            'orange', 'sfr', 'free mobile', 'bouygues telecom', 'amazon'],
    },
    'Banque': {
        6: ['releve de compte*', 'releves de compte*', 'extrait de compte', 'rib', 'releve d identite bancaire',
            'tableau d amortissement', 'releve bancaire', 'offre de pret', 'releve de carte'],
        3: ['solde crediteur', 'solde debiteur', 'nouveau solde', 'ancien solde', 'livret a', 'compte courant',
            'compte cheques', 'convention de compte', 'credit immobilier', 'pret immobilier', 'assurance vie', 'bank',
            'compte de depot', 'plan d epargne', 'pea', 'ldds'],
        1: ['banque', 'bancaire', 'iban', 'bic', 'virement', 'prelevement sepa', 'agios', 'credit agricole', 'bnp paribas',
            'societe generale', 'caisse d epargne', 'banque postale', 'boursorama', 'boursobank', 'credit mutuel', 'cic',
            'lcl'],
    },
    'Impôts': {
        6: ['avis d impot*', 'avis d imposition', 'impots', 'taxe fonciere', 'taxes foncieres', 'taxe d habitation',
            'declaration de revenus', 'declaration des revenus', 'declaration d impot*', 'avis de situation declarative',
            'declaration automatique'],
        3: ['direction generale des finances publiques', 'impots gouv fr', 'revenu fiscal de reference', 'numero fiscal',
            'centre des finances publiques', 'tresor public', 'recu fiscal', 'avis d echeancier', 'cerfa 2042', 'dgfip',
            'credit d impot', 'reduction d impot'],
        1: ['fiscal', 'fiscale', 'impot', 'nombre de parts', 'foyer fiscal', 'prelevement a la source'],
    },
    'Santé': {
        6: ['ordonnance*', 'feuille de soins', 'compte rendu operatoire', 'compte rendu medical', 'certificat medical',
            'carte vitale', 'carnet de sante', 'carnet de vaccination', 'analyses medicales', 'analyses de sang',
            'arret de travail', 'bilan sanguin', 'biologie medicale', 'attestation de droits', 'ameli'],
        3: ['assurance maladie', 'cpam', 'mutuelle', 'laboratoire d analyses', 'radiographie', 'echographie', 'irm', 'scanner',
            'vaccin*', 'hopital', 'clinique', 'compte rendu d hospitalisation', 'releve de remboursement*', 'medecin traitant',
            'tiers payant', 'cardiolog*', 'dentiste', 'ophtalmolog*', 'pharmacie', 'consultation medicale', 'posologie'],
        1: ['docteur', 'dr', 'medecin', 'patient', 'patiente', 'medical', 'medicale', 'traitement', 'examen', 'sante',
            'comprime*', 'securite sociale'],
    },
    'Assurances': {
        6: ['attestation d assurance', 'attestation assurance', 'contrat d assurance', 'carte verte',
            'certificat d assurance', 'constat amiable', 'declaration de sinistre', 'assurance habitation', 'assurance auto',
            'releve d information*'],
        3: ['assurance scolaire', 'responsabilite civile', 'multirisque', 'numero de societaire', 'cotisation annuelle',
            'avis d echeance', 'sinistre', 'conditions generales d assurance', 'garanties souscrites', 'societaire',
            'numero de contrat d assurance'],
        1: ['assurance', 'assurances', 'assureur', 'assure', 'maif', 'macif', 'maaf', 'matmut', 'gmf', 'axa', 'allianz',
            'groupama', 'franchise', 'police', 'souscripteur'],
    },
    'Travail': {
        6: ['bulletin de paie', 'bulletin de paye', 'bulletin de salaire', 'bulletins de salaire', 'fiche de paie',
            'fiche de paye', 'fiches de paie', 'contrat de travail', 'curriculum vitae', 'lettre de motivation',
            'certificat de travail', 'solde de tout compte', 'attestation employeur', 'releve de carriere',
            'titre de pension', 'attestation pole emploi', 'attestation france travail'],
        3: ['cv', 'salaire brut', 'net a payer avant impot*', 'net imposable', 'conges payes', 'convention collective',
            'pole emploi', 'france travail', 'caisse de retraite', 'agirc arrco', 'carsat', 'assurance retraite',
            'cotisations salariales', 'entretien annuel', 'note de frais'],
        1: ['employeur', 'salarie', 'salaire', 'emploi', 'urssaf', 'retraite', 'experience professionnelle', 'embauche'],
    },
    'Logement': {
        6: ['quittance de loyer', 'quittances de loyer', 'quittance loyer', 'contrat de location', 'bail', 'etat des lieux',
            'acte de vente', 'titre de propriete', 'assemblee generale des coproprietaires', 'permis de construire',
            'diagnostic de performance energetique', 'compromis de vente', 'charges de copropriete', 'taxe de sejour'],
        3: ['loyer', 'locataire', 'bailleur', 'depot de garantie', 'syndic', 'copropriete', 'dpe', 'reglement de copropriete',
            'appel de fonds', 'agence immobiliere', 'declaration prealable de travaux'],
        1: ['logement', 'appartement', 'proprietaire', 'location', 'immobilier', 'caf', 'surface habitable'],
    },
    'Voiture': {
        6: ['carte grise', 'certificat d immatriculation', 'controle technique', 'certificat de cession',
            'permis de conduire', 'avis de contravention', 'carnet d entretien', 'certificat de non gage'],
        3: ['immatriculation', 'vidange', 'contravention', 'kilometrage', 'plaquettes de frein', 'crit air', 'garage automobile'],
        1: ['vehicule', 'voiture', 'moteur', 'pneu*', 'garage', 'renault', 'peugeot', 'citroen', 'dacia'],
    },
    'École et études': {
        6: ['bulletin scolaire', 'certificat de scolarite', 'releve de notes', 'bulletin trimestriel', 'diplome*',
            'baccalaureat', 'livret scolaire', 'convention de stage', 'dossier d inscription scolaire',
            'attestation de reussite'],
        3: ['scolarite', 'conseil de classe', 'annee scolaire', 'cantine', 'parcoursup', 'universite', 'periscolaire',
            'professeur principal', 'liste de fournitures', 'rapport de stage'],
        1: ['ecole', 'college', 'lycee', 'eleve', 'etudiant', 'etudiante', 'classe', 'trimestre', 'examen', 'cours',
            'moyenne generale'],
    },
    'Famille et identité': {
        6: ['acte de naissance', 'acte de mariage', 'acte de deces', 'livret de famille', 'carte d identite',
            'carte identite', 'passeport', 'carte nationale d identite', 'extrait de naissance', 'jugement de divorce',
            'titre de sejour', 'testament', 'carte electorale', 'carte d electeur', 'pacte civil de solidarite'],
        3: ['etat civil', 'extrait d acte', 'nationalite francaise', 'officier de l etat civil', 'cni', 'succession',
            'autorisation parentale', 'autorisation de sortie du territoire'],
        1: ['naissance', 'mariage', 'mairie', 'notaire', 'prefecture'],
    },
    'Voyages': {
        6: ['carte d embarquement', 'boarding pass', 'billet electronique', 'billet d avion', 'billet de train',
            'e ticket', 'confirmation de reservation', 'reservation hotel', 'carnet de voyage'],
        3: ['numero de vol', 'sncf connect', 'air france', 'booking com', 'airbnb', 'itineraire', 'e billet', 'embarquement',
            'numero de reservation', 'ryanair', 'easyjet', 'tgv inoui'],
        1: ['voyage', 'vol', 'hotel', 'reservation', 'aeroport', 'gare', 'passager', 'sejour', 'train', 'sncf'],
    },
    'Modes d’emploi': {
        6: ['mode d emploi', 'manuel d utilisation', 'manuel utilisateur', 'guide d utilisation', 'notice d utilisation',
            'user manual', 'owner s manual', 'notice de montage', 'guide de l utilisateur', 'user guide',
            'manuel d instructions', 'quick start guide', 'guide de demarrage rapide'],
        3: ['consignes de securite', 'notice', 'instructions de montage', 'depannage', 'manuel', 'caracteristiques techniques'],
        1: ['appareil', 'installation', 'entretien', 'avertissement', 'piles'],
    },
}
SUR, DOUTE = 'sur', 'doute'
# sûr : un mot qui suffit, ou assez d'indices réunis ; et une nette avance sur la catégorie suivante
MOT_SUR, SEUIL_SUR, SEUIL_DOUTE, AVANCE = 6, 10, 3, 1.5
NOM_COMPTE, TITRE_COMPTE, DEBUT = 2, 1.5, 400      # un mot du nom compte double, un mot du début une fois et demie
TEXTE_MAX = 60000
ZIPS = {'.docx': r'word/document\.xml', '.xlsx': r'xl/sharedStrings\.xml', '.pptx': r'ppt/slides/slide\d\.xml',
        '.odt': r'content\.xml', '.ods': r'content\.xml', '.odp': r'content\.xml'}
TEXTES = {'.txt', '.md', '.csv', '.eml'}

LETTRES_MIN = 40        # en dessous, un PDF est considéré comme scanné

# categorie vide : non reconnu ; lu : le texte vient d'un scan ou d'une photo
Classe = namedtuple('Classe', 'fichier categorie certitude mots lu', defaults=(False,))


def normaliser(t):
    return ' '.join(re.sub(r'[^a-z0-9]+', ' ', core.sans_accent(t.replace('œ', 'oe')).lower()).split())


def normaliser_nom(n):
    """« FactureEDF_2024.pdf » -> « facture edf 2024 »"""
    n = core.sans_accent(os.path.splitext(n)[0])
    n = re.sub(r'(?<=[a-z])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])|(?<=[A-Za-z])(?=\d)|(?<=\d)(?=[A-Za-z])', ' ', n)
    return normaliser(n)


PETITS = {'d', 'de', 'du', 'des', 'l', 'la', 'le'}       # souvent omis dans un nom : « avis_imposition »


def _souple(mot):
    *l, fin = normaliser(mot).split()
    return ''.join(f'(?:{m} )?' if m in PETITS else m + ' ' for m in l) + fin + ('[a-z]*' if mot.endswith('*') else '')


def _motif(mots):
    # le plus long d'abord : « carte d identite » l'emporte sur « identite »
    return re.compile(r'(?<![a-z0-9])(?:' + '|'.join(_souple(m) for m in sorted(mots, key=len, reverse=True))
                      + r')(?![a-z0-9])')


MOTIFS = {c: [(p, _motif(l)) for p, l in d.items()] for c, d in CATEGORIES.items()}


def classer(nom, texte=''):
    """(catégorie, certitude, mots trouvés). Chaque mot ne compte qu'une fois, à sa meilleure place."""
    n, t, notes = normaliser_nom(nom), normaliser(texte[:TEXTE_MAX]), []
    for c, motifs in MOTIFS.items():
        vus = {}
        for p, m in motifs:
            for x in m.finditer(t):
                v = p * (TITRE_COMPTE if x.start() < DEBUT else 1)
                vus[x[0]] = max(vus.get(x[0], 0), v)
            for x in m.finditer(n):
                vus[x[0]] = max(vus.get(x[0], 0), p * NOM_COMPTE)
        if vus:
            notes.append((sum(vus.values()), c, sorted(vus, key=lambda k: (-vus[k], k))[:4], max(vus.values())))
    if not notes:
        return '', '', []
    notes.sort(key=lambda x: -x[0])
    note, c, mots, fort = notes[0]
    second = notes[1][0] if len(notes) > 1 else 0
    if note < SEUIL_DOUTE:
        return '', '', []
    return c, SUR if (fort >= MOT_SUR or note >= SEUIL_SUR) and note >= second * AVANCE else DOUTE, mots


def _sans_balises(b):
    return html.unescape(re.sub(r'<[^>]*>', ' ', b.decode('utf-8', 'ignore')))


def texte_de(p):
    """Début du texte d'un document, ou '' (document scanné, voir lecture.py ; format inconnu ; fichier abîmé)."""
    e = os.path.splitext(p)[1].lower()
    try:
        if e == '.pdf':
            r = subprocess.run(['pdftotext', '-q', '-l', '3', '-enc', 'UTF-8', os.path.abspath(p), '-'],
                               stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, stdin=subprocess.DEVNULL, timeout=20)
            return r.stdout[:TEXTE_MAX * 2].decode('utf-8', 'ignore')
        if e in ZIPS:
            with zipfile.ZipFile(p) as z:
                l, t = [n for n in z.namelist() if re.fullmatch(ZIPS[e], n)], ''
                for n in l[:5]:
                    with z.open(n) as f:            # lecture limitée : un fichier piégé peut se déplier sans fin
                        t += ' ' + _sans_balises(f.read(2 << 20))
                return t
        if e in TEXTES or e == '.rtf':
            with open(p, 'rb') as f:
                b = f.read(TEXTE_MAX * 2)
            t = b.decode('utf-16' if b[:2] in (b'\xff\xfe', b'\xfe\xff') else 'utf-8', 'ignore') \
                if b[:2] in (b'\xff\xfe', b'\xfe\xff') or _utf8(b) else b.decode('cp1252', 'ignore')
            if e == '.rtf':
                t = re.sub(r"\\'([0-9a-fA-F]{2})", lambda m: bytes([int(m[1], 16)]).decode('cp1252', 'ignore'), t)
                t = re.sub(r'\\[a-z]+-?\d* ?|[{}]', ' ', t)
            return t
    except (OSError, subprocess.SubprocessError, zipfile.BadZipFile, RuntimeError, ValueError, NotImplementedError,
            EOFError, zipfile.zlib.error):
        pass
    return ''


def _utf8(b):
    try:
        b[:-4].decode('utf-8')
        return True
    except UnicodeDecodeError as e:
        return e.start >= len(b) - 8


def est_scanne(p, texte):
    return p.lower().endswith('.pdf') and sum(x.isalpha() for x in texte) < LETTRES_MIN


def chercher(racine, dest, recursif=True, progression=None, stop=None, photos=False):
    """([Classe], éléments laissés de côté). Ne déplace rien.

    photos : lire aussi les images qui ressemblent à un papier. Elles sont proposées, jamais cochées d'office."""
    r = rassembler.chercher([racine], dest, progression, stop)
    haut = os.path.realpath(racine)
    lire = not lecture.disponible()
    genres = {rassembler.DOCUMENTS, rassembler.IMAGES} if photos and lire else {rassembler.DOCUMENTS}
    l = [f for f in r.fichiers if f.genre in genres and os.path.dirname(f.chemin) not in r.doutes
         and (recursif or os.path.dirname(f.chemin) == haut)
         and (f.genre == rassembler.DOCUMENTS or os.path.splitext(f.chemin)[1].lower() in ratees.LISIBLES
              and not rassembler.est_petite(f) and not ratees.est_capture(f.chemin))]
    memoire = lecture.Memoire(repr(CATEGORIES))

    def un(f):
        if stop and stop():
            return None
        p, image = f.chemin, f.genre == rassembler.IMAGES
        t = '' if image else texte_de(p)
        if not image and not (lire and est_scanne(p, t)):
            return Classe(f, *classer(os.path.basename(p), t))
        c = memoire.lire(p)
        if not c:
            if not image or lecture.ressemble_a_un_papier(p):
                t = lecture.lire(p, stop) or t
            if stop and stop():                 # lecture coupée : ne pas retenir un résultat incomplet
                return None
            # le nom d'une photo ne suffit pas : « facture.jpg » sans texte lisible reste avec les photos
            c = ('', '', []) if image and not t else classer(os.path.basename(p), t)
            memoire.noter(p, c)
        if image:
            return Classe(f, c[0], DOUTE, c[2], True) if c[0] else None
        return Classe(f, *c, True)
    res = []
    with ThreadPoolExecutor(min(4, os.cpu_count() or 1)) as ex:
        for i, c in enumerate(ex.map(un, l)):
            if c:
                res.append(c)
            if progression and i % 5 == 0:
                progression('Lecture des documents', i, len(l))
    memoire.garder()
    return res, r.ecartes


def planifier(choix, dest):
    """choix : [(fichier, catégorie)]. Renvoie [(de, vers)], sans jamais prendre deux fois le même nom."""
    return rassembler.planifier([f._replace(genre=c) for f, c in choix], dest)

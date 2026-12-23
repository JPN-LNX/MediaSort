"""ChronoTri - lecture des dates, détection des incohérences, renommage sûr.

Ce module ne dépend pas de l'interface graphique.
"""
import calendar
import ctypes
import datetime as dt
import errno
import json
import os
import re
import subprocess
import tempfile
import unicodedata
from dataclasses import dataclass, field

PHOTOS = {'.jpg', '.jpeg', '.png', '.heic', '.heif', '.tif', '.tiff', '.bmp', '.gif', '.webp',
          '.dng', '.cr2', '.cr3', '.nef', '.arw', '.orf', '.rw2', '.raf', '.pef'}
VIDEOS = {'.mp4', '.mov', '.mts', '.m2ts', '.3gp', '.avi', '.mkv', '.m4v', '.mpg', '.mpeg', '.wmv', '.webm'}

# code -> (gravité 3..1, libellé)
ANOMALIES = {
    'NOM': (3, 'Nom ≠ prise de vue'),
    'DOSSIER': (3, 'Dossier ≠ date'),
    'IMPOSSIBLE': (3, 'Date impossible'),
    'SCAN': (2, 'Photo numérisée'),
    'SECONDAIRE': (2, 'Dates internes différentes'),
    'AVANT': (2, 'Modifié avant la prise de vue'),
    'SANS_DATE': (2, 'Sans date interne'),
    'COPIE': (1, 'Date de modification décalée'),
}

# ---------------------------------------------------------------- dates


@dataclass(frozen=True)
class Moment:
    """Une date et sa précision : 'seconde', 'jour', 'mois' ou 'annee'."""
    d: dt.datetime
    p: str = 'seconde'

    def bornes(self):
        d = self.d
        if self.p == 'seconde':
            return d, d
        if self.p == 'jour':
            a = d.replace(hour=0, minute=0, second=0)
            return a, a + dt.timedelta(days=1, seconds=-1)
        if self.p == 'mois':
            a = dt.datetime(d.year, d.month, 1)
            return a, a + dt.timedelta(days=calendar.monthrange(d.year, d.month)[1], seconds=-1)
        return dt.datetime(d.year, 1, 1), dt.datetime(d.year, 12, 31, 23, 59, 59)

    def ecart(self, autre):
        """Durée entre `autre` et la période couverte (0 si dedans)."""
        a, b = self.bornes()
        if autre < a:
            return a - autre
        if autre > b:
            return autre - b
        return dt.timedelta(0)

    def texte(self):
        f = {'seconde': '%d/%m/%Y %H:%M:%S', 'jour': '%d/%m/%Y', 'mois': '%m/%Y', 'annee': '%Y'}
        return self.d.strftime(f[self.p])


MOIS = {'janvier': 1, 'fevrier': 2, 'mars': 3, 'avril': 4, 'mai': 5, 'juin': 6, 'juillet': 7, 'aout': 8,
        'septembre': 9, 'octobre': 10, 'novembre': 11, 'decembre': 12}
_M = '|'.join(MOIS)
RE_CONFLIT = re.compile(r'[.\-_ ]*sync-conflict-\d{8}-\d{6}(?:-\w+)?', re.I)
RE_NUM = re.compile(
    r'(?<!\d)((?:19|20)\d\d)([-_. ]?)(0[1-9]|1[0-2])\2(0[1-9]|[12]\d|3[01])'
    r'(?:(?:[-_ T]*| (?:à|a|at) )([01]\d|2[0-3])[-._h:]?([0-5]\d)[-._m:]?([0-5]\d)(?=\D|$|\d{3}(?!\d)))?'
    r'(?!\d{5})')
RE_JMA = re.compile(r'(?<!\d)(\d{1,2})[-_. /](\d{1,2})[-_. /]((?:19|20)\d\d)(?!\d)')
RE_TXT = re.compile(r'(?:(?<![\d])(\d{1,2})(?:er)?[ _.\-]+)?\b(' + _M + r')[ _.\-]+((?:19|20)\d\d)(?!\d)', re.I)
RE_AN = re.compile(r'(?:^|(?<=[ (\-]))((?:19|20)\d\d)(?=$|[ )_\-])')
RE_AM = re.compile(r'(?:^|(?<=[ (]))((?:19|20)\d\d)-(0[1-9]|1[0-2])(?=$|[ )_])')


def sans_accent(s):
    """Retire les accents en gardant la même longueur (positions conservées)."""
    return ''.join(unicodedata.normalize('NFD', c)[0] for c in s)


def _moment(y, m=1, d=1, h=None, mi=0, s=0, p='jour'):
    try:
        return Moment(dt.datetime(int(y), int(m), int(d), int(h or 0), int(mi or 0), int(s or 0)),
                      'seconde' if h is not None else p)
    except ValueError:
        return None


def date_dans_texte(texte):
    """Cherche une date dans un nom. Renvoie (Moment|None, (début, fin)|None)."""
    t = sans_accent(texte)
    an_max = dt.date.today().year + 1
    for m in RE_NUM.finditer(t):
        r = _moment(m[1], m[3], m[4], m[5], m[6], m[7])
        if r and r.d.year <= an_max:
            return r, m.span()
    m = RE_JMA.search(t)
    if m:
        r = _moment(m[3], m[2], m[1])
        if r:
            return r, m.span()
    m = RE_TXT.search(t)
    if m:
        mois = MOIS[m[2].lower()]
        r = _moment(m[3], mois, m[1]) if m[1] else _moment(m[3], mois, p='mois')
        if r:
            return r, m.span()
    m = RE_AM.search(t)
    if m:
        return _moment(m[1], m[2], p='mois'), m.span()
    ans = [m for m in RE_AN.finditer(t) if int(m[1]) <= an_max]
    if len(ans) == 1:
        return _moment(ans[0][1], p='annee'), ans[0].span()
    return None, None


def date_du_nom(nom):
    tige = RE_CONFLIT.sub('', os.path.splitext(nom)[0])
    return date_dans_texte(tige)[0]


RE_COPIE = re.compile(r'sauvegarde|backup|archive|copie', re.I)


def limite(chemin):
    """Jusqu'où remonter pour chercher un dossier daté : le dossier personnel, sinon la racine."""
    perso = os.path.expanduser('~')
    return perso if chemin.startswith(perso + os.sep) else os.sep


def date_du_dossier(chemin, racine):
    """Date écrite dans le nom du dossier daté le plus proche (racine comprise)."""
    d = os.path.dirname(chemin)
    racine = os.path.normpath(racine)
    while True:
        n = os.path.basename(d)
        # « Sauvegarde 2018 » donne la date de la copie, pas celle des photos
        r = None if RE_COPIE.search(n) else date_dans_texte(n)[0]
        if r:
            return r
        if d == racine or len(d) <= len(racine):
            return None
        d = os.path.dirname(d)


RE_EXIF = re.compile(r'^\s*(\d{4})[:\-](\d\d)[:\-](\d\d)[ T](\d\d):(\d\d):\s?(\d{1,2})')


def lire_date_exif(v):
    m = RE_EXIF.match(str(v or ''))
    if not m:
        return None
    try:
        d = dt.datetime(*map(int, m.groups()))
    except ValueError:
        return None
    # valeurs « zéro » des formats vidéo et Unix
    return None if d.year in (1903, 1904) or d.date() in (dt.date(1970, 1, 1), dt.date(1969, 12, 31)) else d


# ---------------------------------------------------------------- fichiers


@dataclass
class Fichier:
    chemin: str
    racine: str
    taille: int = 0
    prise: dt.datetime = None        # date de prise de vue (métadonnées)
    secondaire: dt.datetime = None
    modif: dt.datetime = None
    creation: dt.datetime = None
    appareil: str = ''
    duree: float = 0.0
    lu: bool = True                  # métadonnées lues sans problème
    du_nom: Moment = None
    du_dossier: Moment = None
    anomalies: dict = field(default_factory=dict)
    retenue: Moment = None
    source: str = ''
    manuelle: Moment = None          # date fixée par l'utilisateur
    nom_manuel: str = ''
    nouveau: str = ''
    coche: bool = False

    @property
    def nom(self):
        return os.path.basename(self.chemin)

    @property
    def dossier(self):
        return os.path.dirname(self.chemin)

    @property
    def ext(self):
        return os.path.splitext(self.chemin)[1].lower()

    @property
    def video(self):
        return self.ext in VIDEOS

    @property
    def media(self):
        return self.ext in PHOTOS or self.ext in VIDEOS

    @property
    def gravite(self):
        return max((ANOMALIES[c][0] for c in self.anomalies), default=0)


def lister(racine, recursif=True, stop=None):
    res = []
    for d, sous, noms in os.walk(racine):
        if stop and stop():
            break
        sous[:] = sorted(s for s in sous if not s.startswith('.')) if recursif else []
        for n in sorted(noms):
            p = os.path.join(d, n)
            if not n.startswith('.') and '\n' not in n and os.path.isfile(p) and not os.path.islink(p):
                res.append(p)
    return res


def _creations(chemins):
    """Date de création (« Birth ») donnée par le système de fichiers, si elle existe."""
    r = subprocess.run(['stat', '--printf', r'%W\t%n\0', '--', *chemins], stdout=subprocess.PIPE,
                       stderr=subprocess.DEVNULL)
    out = {}
    for bloc in r.stdout.split(b'\0'):
        if b'\t' in bloc:
            w, n = bloc.split(b'\t', 1)
            if w.strip().isdigit() and int(w) > 0:
                out[os.fsdecode(n)] = dt.datetime.fromtimestamp(int(w))
    return out


TAGS = ['DateTimeOriginal', 'CreationDate', 'CreateDate', 'MediaCreateDate', 'Make', 'Model', 'Duration#']


def _exif(chemins):
    with tempfile.NamedTemporaryFile('wb', suffix='.args') as f:
        f.write(b'\n'.join(os.fsencode(c) for c in chemins) + b'\n')
        f.flush()
        # QuickTimeUTC : les vidéos stockent l'heure UTC, on la veut en heure locale
        r = subprocess.run(['exiftool', '-j', '-m', '-q', '-q', '-api', 'QuickTimeUTC=1', '-charset',
                            'filename=UTF8', *['-' + t for t in TAGS], '-@', f.name],
                           stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    try:
        return {x['SourceFile']: x for x in json.loads(r.stdout.decode('utf-8', 'replace') or '[]')}
    except ValueError:
        return {}


def analyser(racine, recursif=True, progression=None, stop=None, recu=None, lot=40):
    """Lit un dossier par lots ; `recu` est appelé avec chaque lot dès qu'il est prêt."""
    chemins, res, haut = lister(racine, recursif, stop), [], limite(racine)
    for i in range(0, len(chemins), lot):
        if stop and stop():
            break
        groupe = chemins[i:i + lot]
        lus = lire(groupe, haut)
        res += lus
        if recu:
            recu(lus)
        if progression:
            progression(min(i + lot, len(chemins)), len(chemins))
    return res


def lire(chemins, racine):
    meta, nes, res = _exif(chemins), _creations(chemins), []
    for c in chemins:
        try:
            st = os.stat(c)
        except OSError:
            continue
        x = meta.get(c)
        f = Fichier(c, racine, st.st_size, modif=dt.datetime.fromtimestamp(int(st.st_mtime)), creation=nes.get(c),
                    lu=x is not None)
        x = x or {}
        dates = [d for d in (lire_date_exif(x.get(t)) for t in TAGS[:4]) if d]
        if f.media:
            f.prise = dates[0] if dates else None
            f.secondaire = lire_date_exif(x.get('CreateDate'))
        marque, modele = str(x.get('Make', '')).strip(), str(x.get('Model', '')).strip()
        f.appareil = modele if marque.split(' ')[0].lower() in modele.lower() else (marque + ' ' + modele).strip()
        try:
            f.duree = float(x.get('Duration', 0) or 0)
        except (TypeError, ValueError):
            pass
        evaluer(f)
        res.append(f)
    return res


# ---------------------------------------------------------------- incohérences

JOUR = dt.timedelta(days=1)


def evaluer(f, utiliser_modif=False):
    """Remplit anomalies, date retenue et source."""
    f.du_nom, f.du_dossier = date_du_nom(f.nom), date_du_dossier(f.chemin, f.racine)
    a = f.anomalies = {}
    p, demain = f.prise, dt.datetime.now() + JOUR
    fiable = p is not None
    nom_ok = False
    if f.media:
        if p is None:
            a['SANS_DATE'] = ('Aucune date de prise de vue dans le fichier' if f.lu
                              else "Métadonnées illisibles")
        else:
            if p.year < 1990 or p > demain:
                a['IMPOSSIBLE'] = f"Prise de vue annoncée le {p:%d/%m/%Y}"
                fiable = False
            if 'scan' in f.appareil.lower():
                a['SCAN'] = f"{p:%d/%m/%Y} est la date de numérisation ({f.appareil})"
                fiable = False
            if f.du_nom:
                e = f.du_nom.ecart(p)
                tol = dt.timedelta(minutes=2, seconds=f.duree if f.video else 0)
                # vidéos : certains appareils écrivent l'heure locale au lieu de l'heure UTC
                fuseau = f.video and any(abs(e - dt.timedelta(hours=h)) <= tol for h in (1, 2))
                nom_ok = e <= tol or fuseau
                if not nom_ok:
                    a['NOM'] = f"Nom : {f.du_nom.texte()} ; prise de vue : {p:%d/%m/%Y %H:%M:%S}"
                    if f.du_nom.p in ('annee', 'mois'):
                        fiable = False      # « cousins 1984 » : le nom écrit à la main l'emporte
            if f.secondaire and abs(f.secondaire - p) > JOUR:
                a['SECONDAIRE'] = f"Date secondaire : {f.secondaire:%d/%m/%Y %H:%M}"
            if f.modif and p - f.modif > JOUR * 1.1:
                a['AVANT'] = f"Modifié le {f.modif:%d/%m/%Y}, avant la prise de vue ({p:%d/%m/%Y})"
    # comparaison avec le dossier
    marge = {'jour': JOUR, 'mois': 5 * JOUR, 'annee': 10 * JOUR, 'seconde': JOUR}
    dos = f.du_dossier
    ref = p or (f.du_nom.d if f.du_nom and f.du_nom.p in ('seconde', 'jour') else None)
    if f.media and dos and ref and dos.ecart(ref) > marge[dos.p]:
        a['DOSSIER'] = f"Dossier : {dos.texte()} ; fichier : {ref:%d/%m/%Y}"
        if p and not (f.du_nom and nom_ok):
            fiable = False                  # horloge d'appareil probablement déréglée
    base = Moment(p) if fiable else f.du_nom
    if f.media and base and f.modif and 'AVANT' not in a:
        if f.modif - base.bornes()[1] > 2 * JOUR:
            a['COPIE'] = f"Modifié le {f.modif:%d/%m/%Y} ; date retenue : {base.texte()}"
    # date retenue pour le renommage
    if f.manuelle:
        f.retenue, f.source = f.manuelle, 'fixée à la main'
    elif fiable:
        f.retenue, f.source = Moment(p), 'prise de vue'
    elif f.du_nom:
        f.retenue, f.source = f.du_nom, 'nom du fichier'
    elif (utiliser_modif and f.media and f.modif
          and not (dos and dos.ecart(f.modif) > marge[dos.p]) and p is None):
        f.retenue, f.source = Moment(f.modif), 'modification'
    else:
        f.retenue, f.source = None, ''


# ---------------------------------------------------------------- noms

RE_PREFIXE = re.compile(
    r'^_?(?:(?:DSC[NF]?|IMGP?|PICT|MOV|MVIMG|MVI|VID|PXL|signal|Screenshot|Attach\w{0,2}|GOPR|mms_img)'
    r'[-_ ]*(?=\d|$|[-_ ])\d*|(?:Photo|PA|P|WP|SAM)[-_ ]?\d+)(?![a-zà-ÿ])', re.I)
MODELE_DEFAUT = '{date}_{heure}_{texte}'
CHAMPS = ('date', 'heure', 'texte', 'dossier', 'appareil', 'original')


def texte_utile(nom):
    """Mots porteurs de sens dans l'ancien nom, sans dates ni codes d'appareil."""
    t = RE_CONFLIT.sub('', os.path.splitext(nom)[0])
    _, pos = date_dans_texte(t)
    if pos:
        t = t[:pos[0]] + ' ' + t[pos[1]:]
    t = RE_PREFIXE.sub(' ', t.strip(), count=1)
    t = re.sub(r'\bWA\d+\b|\(\d+\)', ' ', t)
    t = nettoyer(t)
    return t if len(re.findall(r'[^\W\d_]', t)) >= 2 else ''


def nettoyer(t):
    t = unicodedata.normalize('NFC', t)
    t = re.sub(r'[<>:"/\\|?*\x00-\x1f]', '', t)
    t = re.sub(r"\s+", '-', t.strip())
    return re.sub(r'-{2,}', '-', t).strip(' .-_')


def composer(f, modele=MODELE_DEFAUT):
    if not f.media or not f.retenue:
        return ''
    r = f.retenue
    v = {
        'date': r.d.strftime({'annee': '%Y', 'mois': '%Y-%m'}.get(r.p, '%Y-%m-%d')),
        'heure': r.d.strftime('%H-%M-%S') if r.p == 'seconde' else '',
        'texte': texte_utile(f.nom),
        'dossier': nettoyer(os.path.basename(f.dossier)),
        'appareil': nettoyer(f.appareil),
        'original': nettoyer(os.path.splitext(f.nom)[0]),
    }
    s = re.sub(r'\{(\w+)\}', lambda m: v.get(m[1], ''), modele)
    s = nettoyer(re.sub(r'([_\- ])[_\- ]+', r'\1', s))
    ext = '.jpg' if f.ext == '.jpeg' else f.ext
    while len(os.fsencode(s)) > 240 - len(ext):
        s = s[:-1]
    return s + ext if s else ''


def nom_valide(n):
    return bool(n) and '/' not in n and '\0' not in n and not n.startswith('.') and len(os.fsencode(n)) <= 250


def planifier(fichiers, modele=MODELE_DEFAUT):
    """Calcule f.nouveau pour chaque fichier, sans jamais viser un nom déjà pris."""
    pris = {}
    for f in sorted(fichiers, key=lambda f: (f.dossier, f.nom)):
        d = f.dossier
        if d not in pris:
            try:
                pris[d] = {n.lower() for n in os.listdir(d)}
            except OSError:
                pris[d] = set()
        voulu = f.nom_manuel or composer(f, modele)
        if not voulu or voulu == f.nom:
            f.nouveau = ''
            continue
        tige, ext = os.path.splitext(voulu)
        essai, k = voulu, 1
        while essai.lower() in pris[d] and essai.lower() != f.nom.lower():
            k += 1
            essai = f'{tige}-{k}{ext}'
        f.nouveau = '' if essai == f.nom else essai
        pris[d].add(essai.lower())


# ---------------------------------------------------------------- renommage et annulation

DOSSIER_JOURNAUX = os.path.join(os.environ.get('XDG_DATA_HOME') or os.path.expanduser('~/.local/share'),
                                'chronotri', 'journaux')
_libc = ctypes.CDLL(None, use_errno=True)


def renommer_sans_ecraser(src, dst):
    """Renomme de façon atomique ; échoue si `dst` existe déjà."""
    if hasattr(_libc, 'renameat2'):
        if _libc.renameat2(-100, os.fsencode(src), -100, os.fsencode(dst), 1) == 0:
            return
        e = ctypes.get_errno()
        if e not in (errno.EINVAL, errno.ENOSYS, errno.ENOTSUP):
            raise OSError(e, os.strerror(e), dst)
    # système de fichiers sans RENAME_NOREPLACE (certains disques réseau ou NTFS)
    if os.path.lexists(dst) and not (os.path.exists(src) and os.path.samefile(src, dst)):
        raise FileExistsError(errno.EEXIST, os.strerror(errno.EEXIST), dst)
    os.rename(src, dst)


def appliquer(fichiers):
    """Renomme les fichiers cochés. Renvoie (nombre réussi, erreurs, journal)."""
    lot = [f for f in fichiers if f.coche and f.nouveau]
    if not lot:
        return 0, [], None
    os.makedirs(DOSSIER_JOURNAUX, exist_ok=True)
    journal = os.path.join(DOSSIER_JOURNAUX, dt.datetime.now().strftime('%Y-%m-%d_%H-%M-%S-%f.jsonl'))
    ok, erreurs = 0, []
    with open(journal, 'x', encoding='utf-8') as j:
        def bouger(a, b):
            # écrit AVANT d'agir : après une coupure, l'annulation reste possible
            j.write(json.dumps({'de': a, 'vers': b}) + '\n')
            j.flush()
            os.fsync(j.fileno())
            renommer_sans_ecraser(a, b)
        for f in lot:
            a, b = f.chemin, os.path.join(f.dossier, f.nouveau)
            try:
                if not nom_valide(f.nouveau):
                    raise ValueError('nom non valide')
                bouger(a, b)
            except (OSError, ValueError) as e:
                erreurs.append(f'{f.nom} : {getattr(e, "strerror", None) or e}')
                continue
            f.chemin, f.nom_manuel, f.coche, f.nouveau = b, '', False, ''
            ok += 1
            if os.path.isfile(a + '.xmp'):      # fichier d'accompagnement (Darktable, digiKam…)
                try:
                    bouger(a + '.xmp', b + '.xmp')
                except OSError as e:
                    erreurs.append(f'{os.path.basename(a)}.xmp : {e.strerror}')
    return ok, erreurs, journal


def dernier_journal():
    try:
        l = sorted(n for n in os.listdir(DOSSIER_JOURNAUX) if n.endswith('.jsonl'))
    except OSError:
        return None
    return os.path.join(DOSSIER_JOURNAUX, l[-1]) if l else None


def lire_journal(journal):
    ops = []
    with open(journal, encoding='utf-8') as j:
        for ligne in j:
            try:
                ops.append(json.loads(ligne))
            except ValueError:
                pass
    return ops


def annuler(journal):
    """Rend leurs anciens noms aux fichiers. Renvoie (nombre, erreurs)."""
    ok, erreurs = 0, []
    for op in reversed(lire_journal(journal)):
        if not os.path.lexists(op['vers']) or os.path.lexists(op['de']):
            if not os.path.lexists(op['de']):
                erreurs.append(f"{os.path.basename(op['vers'])} : introuvable")
            elif os.path.lexists(op['vers']):
                erreurs.append(f"{os.path.basename(op['de'])} : l'ancien nom est déjà pris")
            continue
        try:
            renommer_sans_ecraser(op['vers'], op['de'])
            ok += 1
        except OSError as e:
            erreurs.append(f"{os.path.basename(op['vers'])} : {e.strerror}")
    os.rename(journal, journal + ('.partiel' if erreurs else '.annule'))
    return ok, erreurs

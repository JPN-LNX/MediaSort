"""MediaSort - « Tout rassembler » : réunit dans un seul dossier les fichiers éparpillés dans l'ordinateur."""
import os
import shutil
import time
import unicodedata
from collections import namedtuple
from dataclasses import dataclass, field

from . import abimes, core, doublons, rangement

NOM = 'Tout rassemblé'
IMAGES, VIDEOS, DOCUMENTS, MUSIQUE = 'Images', 'Vidéos', 'Documents', 'Musique'
TYPES = {IMAGES: core.PHOTOS, VIDEOS: core.VIDEOS, DOCUMENTS: doublons.TYPES['Documents'],
         MUSIQUE: abimes.AUDIOS | doublons.TYPES['Musique et sons']}
_PAR_EXT = {e: t for t, l in TYPES.items() for e in l}
PETITE = 10 * 1000              # en dessous, une image est presque toujours une icône ou une vignette
LOT = 100                       # déplacements inscrits au journal en une fois

PROJET, SYNCHRO, LOGICIEL, WEB, DISQUE, ILLISIBLE, OUVERT, EN_COURS = (
    'projet de programmation', 'dossier synchronisé avec Internet', 'géré par un logiciel', 'page web enregistrée',
    'autre disque', 'accès refusé', 'ouvert dans LibreOffice',
    'en cours de téléchargement ou d’écriture')
_PROJETS = {'.git', '.hg', '.svn', 'package.json', 'pyproject.toml', 'setup.py', 'cargo.toml', 'go.mod', 'pom.xml',
            'build.gradle', 'build.gradle.kts', 'cmakelists.txt', 'configure.ac', 'composer.json', 'gemfile',
            'pyvenv.cfg', 'node_modules', 'platformio.ini', 'project.godot', '.project', '.idea', '.vscode'}
_SYNCHROS = {'.dropbox', '.dropbox.cache', '.nextcloudsync.log', '.owncloudsync.log', '.stfolder', '.sync',
             '.megaignore', '.pcloud'}
_LOGICIELS = {'digikam4.db', 'metadata_db_prefs_backup.json', 'steamapps', 'steam.sh'}
_LOGICIELS_EXT = ('.photoslibrary', '.lrcat', '.lrdata', '.app', '.vbox', '.rpp', '.aup', '.kdenlive', '.ardour',
                  '.blend', '.prproj', '.desktop.d')
_SYSTEME = ('/bin', '/boot', '/dev', '/etc', '/lib', '/lib32', '/lib64', '/opt', '/proc', '/sbin', '/srv', '/sys', '/usr',
            '/var', '/snap')
# un dossier qui en contient appartient peut-être à un programme : montré, mais pas coché
_PROGRAMMES = {'.exe', '.dll', '.so', '.jar', '.class', '.py', '.js', '.ts', '.css', '.php', '.c', '.cpp', '.h', '.java',
               '.kt', '.rs', '.go', '.rb', '.sh', '.bat', '.appimage', '.db', '.sqlite', '.sqlite3', '.dat', '.pak',
               '.unity3d', '.vdi', '.vmdk', '.qcow2'}
ACCOMPAGNE = ('.xmp', '.aae', '.lrc', '.srt')    # réglages, paroles et sous-titres : même nom que le fichier

Trouve = namedtuple('Trouve', 'chemin genre taille racine')


@dataclass
class Recolte:
    fichiers: list = field(default_factory=list)
    ecartes: list = field(default_factory=list)     # [(chemin, raison)]
    doutes: set = field(default_factory=set)        # dossiers qui semblent appartenir à un programme


def bureau():
    """Dossier « Bureau », ou le dossier personnel s'il n'existe pas."""
    from PyQt5.QtCore import QStandardPaths
    d = QStandardPaths.writableLocation(QStandardPaths.DesktopLocation)
    return d if os.path.isdir(d) else os.path.expanduser('~')


def dossiers_de_base():
    """Dossiers créés par le système (Images, Documents…), à ne jamais retirer même vides."""
    from PyQt5.QtCore import QStandardPaths as Q
    l = [Q.writableLocation(x) for x in (Q.DesktopLocation, Q.DocumentsLocation, Q.DownloadLocation, Q.MusicLocation,
                                         Q.PicturesLocation, Q.MoviesLocation, Q.HomeLocation)]
    maison = os.path.expanduser('~')
    l += [os.path.join(maison, x) for x in ('Public', 'Modèles', 'Templates')]
    return {os.path.realpath(x) for x in l if x}


def dedans(p, d):
    return p == d or p.startswith(d.rstrip(os.sep) + os.sep)


def refus(racine):
    """Pourquoi ce dossier ne peut pas être fouillé, ou ''."""
    r = os.path.realpath(racine)
    if not os.path.isdir(r):
        return 'Ce dossier n’existe pas.'
    if r in ('/', '/home', '/media', '/mnt', '/run') or any(dedans(r, d) for d in _SYSTEME):
        return 'Ce dossier appartient au système. Choisissez votre dossier personnel, ou un dossier à vous.'
    return ''


def raison(d, sous, noms):
    """Pourquoi laisser ce dossier entier tranquille, ou ''."""
    tout = {x.lower() for x in (*sous, *noms)}
    if tout & _SYNCHROS or any(x.startswith(('.sync_', '._sync_')) and '.db' in x for x in tout):
        return SYNCHRO
    if tout & _PROJETS or any(x.endswith(('.sln', '.csproj', '.xcodeproj', '.ino')) for x in tout):
        return PROJET
    if tout & _LOGICIELS or d.lower().endswith(_LOGICIELS_EXT) or any(x.endswith(_LOGICIELS_EXT) for x in tout):
        return LOGICIEL
    return ''


def en_ecriture():
    """Fichiers qu'un programme de l'utilisateur est en train d'écrire, d'après /proc."""
    r = set()
    for pid in os.listdir('/proc'):
        if not pid.isdigit() or int(pid) == os.getpid():
            continue
        try:
            for fd in os.listdir(f'/proc/{pid}/fd'):
                p = os.readlink(f'/proc/{pid}/fd/{fd}')
                if p.startswith('/') and not p.startswith(('/dev/', '/proc/')):
                    with open(f'/proc/{pid}/fdinfo/{fd}') as f:
                        acces = next((int(x.split()[1], 8) for x in f if x.startswith('flags:')), 0)
                    if acces & os.O_ACCMODE:
                        r.add(p)
        except OSError:                 # programme terminé, ou d'un autre utilisateur
            continue
    return r


def chercher(racines, dest, progression=None, stop=None):
    """Fichiers des quatre types dans ces dossiers. Le dossier d'arrivée n'est jamais fouillé.

    Un dossier donné en racine est toujours fouillé, même s'il aurait été écarté ailleurs."""
    r, vus, n = Recolte(), set(), 0
    dest = os.path.realpath(dest)
    maison, bases = os.path.realpath(os.path.expanduser('~')), dossiers_de_base()
    exclus = {dest, os.path.realpath(core.DONNEES),
              *(os.path.join(maison, x) for x in ('snap', 'Applications', 'Modèles', 'Templates'))}
    racines, occupes = list(dict.fromkeys(os.path.realpath(x) for x in racines)), en_ecriture()
    for racine in racines:
        def erreur(e):
            r.ecartes.append((e.filename, ILLISIBLE))
        for d, sous, noms in os.walk(racine, onerror=erreur):
            if stop and stop():
                return r
            if d in vus or dedans(d, dest):
                sous[:] = []
                continue
            vus.add(d)
            if d != racine:
                if d in racines:                    # fouillé à son tour, en tant que racine
                    sous[:] = []
                    vus.discard(d)
                    continue
                pourquoi = DISQUE if os.path.ismount(d) else raison(d, sous, noms)
                if pourquoi:
                    r.ecartes.append((d, pourquoi))
                    sous[:] = []
                    continue
            if d != racine and d not in bases and (os.path.dirname(d) in r.doutes or any(
                    os.path.splitext(x)[1].lower() in _PROGRAMMES and x.lower() != 'thumbs.db' for x in noms)):
                r.doutes.add(d)
            pages = {os.path.splitext(x)[0] for x in noms if x.lower().endswith(('.html', '.htm'))}
            garde = []
            for s in sorted(sous):
                p = os.path.join(d, s)
                if s.startswith('.') or p in exclus or os.path.islink(p):
                    continue
                m = s[:-6] if s.endswith('_files') else s[:-9] if s.endswith('_fichiers') else ''
                if m and m in pages:
                    r.ecartes.append((p, WEB))
                    continue
                garde.append(s)
            sous[:] = garde
            ouverts = {x[7:-1] for x in noms if x.startswith('.~lock.') and x.endswith('#')}
            for x in sorted(noms):
                genre = _PAR_EXT.get(os.path.splitext(x)[1].lower())
                p = os.path.join(d, x)
                if not genre or x.startswith('.') or os.path.islink(p) or not os.path.isfile(p):
                    continue
                if x in ouverts:
                    r.ecartes.append((p, OUVERT))
                    continue
                if p in occupes or x + '.part' in noms or x + '.crdownload' in noms:
                    r.ecartes.append((p, EN_COURS))
                    continue
                try:
                    r.fichiers.append(Trouve(p, genre, os.stat(p).st_size, racine))
                except OSError:
                    continue
            n += 1
            if progression and n % 20 == 0:
                progression(f'{len(r.fichiers)} fichiers trouvés', 0, 0)
    return r


def est_petite(f):
    return f.genre == IMAGES and f.taille < PETITE


def cle(nom):
    """Forme sous laquelle certains disques confondent deux noms : majuscules, et « é » en un ou deux signes."""
    return unicodedata.normalize('NFC', nom).lower()


def _raccourcir(debut, fin):
    """Un nom de fichier ne peut pas dépasser 255 octets, numéro compris."""
    while debut and len(os.fsencode(debut + fin)) > 255:
        debut = debut[:-1]
    return debut + fin


def planifier(fichiers, dest, garder_dossiers=False):
    """[(de, vers)], fichiers d'accompagnement compris. Aucun nom n'est pris deux fois."""
    pris, plan, groupes, faits = {}, [], {}, set()

    def noms(d):
        if d not in pris:
            try:
                pris[d] = {cle(x) for x in os.listdir(d)}
            except OSError:
                pris[d] = set()
        return pris[d]
    for f in fichiers:
        d, x = os.path.split(f.chemin)
        tige, ext = os.path.splitext(x)
        # « a.jpg » et « a.JPG » se gêneraient à l'arrivée : ils sont numérotés séparément
        rang = 0
        while any(e.lower() == ext.lower() for _, _, e in groupes.get((d, tige, f.genre, rang), ())):
            rang += 1
        groupes.setdefault((d, tige, f.genre, rang), []).append((f, tige, ext))
    lus = {}
    for (d, _, genre, _), l in groupes.items():
        cible = os.path.join(dest, genre)
        if garder_dossiers:
            rel = os.path.relpath(d, l[0][0].racine)
            # un dossier déjà nommé « Images » ne donne pas « Images/Images »
            if rel != '.':
                morceaux = rel.split(os.sep)
                cible = os.path.join(cible, *(morceaux[1:] if morceaux[0].lower() == genre.lower() else morceaux))
        if d not in lus:
            try:
                lus[d] = set(os.listdir(d))
            except OSError:
                lus[d] = set()
        suite = []                  # (chemin, début du nom, fin du nom) ; le numéro se place entre les deux
        for f, tige, ext in l:
            suite.append((f.chemin, tige, ext))
            for a in ACCOMPAGNE:
                for e in (a, a.upper()):
                    for debut, fin in ((tige, ext + e), (tige, e)):
                        p = os.path.join(d, debut + fin)
                        if (debut + fin in lus[d] and p not in faits and os.path.isfile(p) and not os.path.islink(p)
                                and all((t + z).lower() != (debut + fin).lower() for _, t, z in suite)):
                            faits.add(p)
                            suite.append((p, debut, fin))
        k, occupes = 1, noms(cible)
        while True:                 # une photo et son RAW gardent le même numéro
            n = '' if k == 1 else f' ({k})'
            nouveaux = [_raccourcir(t, n + e) for _, t, e in suite]
            if not any(cle(x) in occupes for x in nouveaux):
                break
            k += 1
        occupes.update(cle(x) for x in nouveaux)
        plan += [(p, os.path.join(cible, x)) for (p, _, _), x in zip(suite, nouveaux)]
    return plan


def _existant(d):
    while not os.path.isdir(d):
        d = os.path.dirname(d)
    return d


def manque_de_place(fichiers, dest):
    """Octets qui manquent pour les fichiers venant d'un autre disque, ou 0."""
    d = _existant(dest)
    ici, besoin = os.stat(d).st_dev, 0
    for f in fichiers:
        try:
            besoin += f.taille if os.stat(f.chemin).st_dev != ici else 0
        except OSError:
            pass
    return max(0, besoin - int(shutil.disk_usage(d).free * .95)) if besoin else 0


def appliquer(plan, racines, vider=False, progression=None, stop=None, titre='Tout rassembler'):
    """Déplace selon le plan, sans rien écraser. Une seule annulation. Renvoie (nombre déplacé, erreurs)."""
    ok, erreurs, sources, vu = 0, [], set(), time.monotonic()
    with core.Journal(f'{titre} : {len(plan)} fichier(s)') as j:
        for i in range(0, len(plan), LOT):
            if stop and stop():
                break
            lot, prets = plan[i:i + LOT], []
            for a, b in lot:
                try:
                    rangement._creer(os.path.dirname(b), j)
                    if os.path.lexists(b):
                        raise FileExistsError(17, 'ce nom vient d’être pris à l’arrivée')
                    prets.append((a, b, os.stat(a).st_mtime_ns))
                except OSError as e:
                    erreurs.append(f'{a} : {e.strerror}')
            try:
                j.noter_lot([{'de': a, 'vers': b, 'mtime': t} for a, b, t in prets])
            except OSError as e:        # sans journal, pas d'annulation : on s'arrête avant de déplacer
                erreurs.append(f'Arrêt, l’historique ne peut plus être écrit : {e.strerror}')
                break
            for k, (a, b, _) in enumerate(prets):
                if stop and stop():
                    j.echec(*(x[:2] for x in prets[k:]))
                    break
                try:
                    core.deplacer(a, b)
                    sources.add(os.path.dirname(a))
                    ok += 1
                except OSError as e:
                    j.echec((a, b))
                    erreurs.append(f'{a} : {e.strerror}')
                if progression and time.monotonic() - vu > .1:
                    vu = time.monotonic()
                    progression('Déplacement', i + k + 1, len(plan))
        if vider:
            bases = dossiers_de_base() | {os.path.realpath(x) for x in racines}
            for d in sorted(sources, key=len, reverse=True):
                while d not in bases and any(dedans(d, x) for x in bases) and os.path.isdir(d) and not os.listdir(d):
                    try:
                        j.noter(op='rmdir', dossier=d, mode=os.stat(d).st_mode & 0o7777)
                        os.rmdir(d)
                    except OSError:
                        break
                    d = os.path.dirname(d)
    return ok, erreurs

"""MediaSort - écrire la bonne date dans les fichiers, et remettre la date de modification."""
import datetime as dt
import json
import os
import re
import shutil
import subprocess
import tempfile

from . import core

# formats dans lesquels ExifTool sait écrire une date
ECRIVABLES = (core.PHOTOS - {'.bmp'}) | {'.mp4', '.mov', '.m4v', '.3gp'}
_LUS = ['DateTimeOriginal', 'CreateDate', 'DateTimeDigitized', 'DateCreated', 'TimeCreated', 'CreationDate']


def date_a_ecrire(f):
    """Date complète, ou midi si seul le jour est connu. Rien pour un mois ou une année seuls."""
    r = f.retenue
    if not f.media or not r or r.p not in ('seconde', 'jour'):
        return None
    d = r.d.replace(microsecond=0)
    return d.replace(hour=12, minute=0, second=0) if r.p == 'jour' else d


def interne_a_changer(f, d):
    """Vrai si la date interne est à écrire, ou si une seconde date interne la contredit."""
    return d != f.prise or 'SECONDAIRE' in f.anomalies


def _args_fichier(liste):
    f = tempfile.NamedTemporaryFile('wb', suffix='.args')
    f.write(b'\n'.join(os.fsencode(x) for x in liste) + b'\n')
    f.flush()
    return f


def _existants(chemins):
    with _args_fichier(chemins) as a:
        r = subprocess.run(['exiftool', '-j', '-a', '-G1', '-m', '-q', '-q', '-charset', 'filename=UTF8',
                            *['-' + t for t in _LUS], '-@', a.name],
                           stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    try:
        return {x['SourceFile']: x for x in json.loads(r.stdout.decode('utf-8', 'replace') or '[]')}
    except ValueError:
        return {}


def _balises(f, d, deja):
    v = d.strftime('%Y:%m:%d %H:%M:%S')
    scan = 'scan' in f.appareil.lower()
    if f.video:
        b = {'QuickTime:' + t: v for t in ('CreateDate', 'TrackCreateDate', 'MediaCreateDate')}
        if 'Keys:CreationDate' in deja:
            z = d.astimezone().strftime('%z')
            b['Keys:CreationDate'] = f'{v}{z[:3]}:{z[3:]}'
        if 'UserData:DateTimeOriginal' in deja:
            b['UserData:DateTimeOriginal'] = v
    elif f.ext == '.gif':
        b = {'XMP-exif:DateTimeOriginal': v}
    else:
        b = {'EXIF:DateTimeOriginal': v}
        if not scan:
            b['EXIF:CreateDate'] = v
        elif 'ExifIFD:CreateDate' not in deja and f.prise:      # la date du scan reste consultable
            b['EXIF:CreateDate'] = f.prise.strftime('%Y:%m:%d %H:%M:%S')
    # les autres copies de la date ne sont mises à jour que si elles existent déjà
    for t in ('XMP-exif:DateTimeOriginal', 'XMP-photoshop:DateCreated', 'XMP-xmp:CreateDate',
              'XMP-exif:DateTimeDigitized'):
        if t in deja and not (scan and t.endswith(('CreateDate', 'Digitized'))):
            b[t] = v
    if 'IPTC:DateCreated' in deja:
        b['IPTC:DateCreated'] = d.strftime('%Y:%m:%d')
        if 'IPTC:TimeCreated' in deja:
            b['IPTC:TimeCreated'] = d.strftime('%H:%M:%S')
    return b


def _ecrire(lot):
    """Écrit les dates d'un lot [(fichier, date)]. Renvoie {chemin: message d'erreur d'ExifTool}."""
    deja, args = _existants([f.chemin for f, _ in lot]), []
    for f, d in lot:
        args += [f'-{t}={v}' for t, v in _balises(f, d, deja.get(f.chemin, {})).items()] + [f.chemin, '-execute']
    with _args_fichier(args) as a:
        r = subprocess.run(['exiftool', '-@', a.name, '-common_args', '-q', '-P', '-overwrite_original',
                            '-api', 'QuickTimeUTC=1', '-api', 'LargeFileSupport=1', '-charset', 'filename=UTF8'],
                           stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
    err = {}
    for m in re.finditer(r'^Error: (.*) - (/.*)$', r.stderr.decode('utf-8', 'replace'), re.M):
        err[m[2]] = m[1]
    return err


def place_requise(fichiers):
    return sum(f.taille for f in fichiers
               if f.ext in ECRIVABLES and date_a_ecrire(f) and interne_a_changer(f, date_a_ecrire(f)))


def place_libre():
    d = core.DONNEES
    while not os.path.isdir(d):
        d = os.path.dirname(d)
    return shutil.disk_usage(d).free


def poids_originaux():
    return sum(os.path.getsize(os.path.join(d, n)) for d, _, noms in os.walk(core.DOSSIER_ORIGINAUX) for n in noms)


def appliquer(fichiers, interne=True, modification=True, garder=True, progression=None, stop=None, taille_lot=20,
              journal=None):
    """Renvoie (nombre de dates internes écrites, nombre de dates de modification remises, erreurs)."""
    lots = [(f, date_a_ecrire(f)) for f in fichiers]
    lots = [(f, d) for f, d in lots if d]
    n_int, n_mod, erreurs = 0, 0, []
    with core.ouvrir_journal(f'Correction des dates de {len(lots)} fichier(s)', journal) as j:
        coffre = os.path.join(core.DOSSIER_ORIGINAUX, j.nom)
        for i in range(0, len(lots), taille_lot):
            if stop and stop():
                break
            lot, rates = lots[i:i + taille_lot], set()
            if interne:
                a_ecrire, originaux = [], {}
                for k, (f, d) in enumerate(lot):
                    if not interne_a_changer(f, d):
                        continue
                    if f.ext not in ECRIVABLES:
                        erreurs.append(f"{f.nom} : le format {f.ext[1:].upper()} ne permet pas d'écrire la date")
                        continue
                    try:
                        o = ''
                        if garder:
                            os.makedirs(coffre, exist_ok=True)
                            o = os.path.join(coffre, f'{i + k:06d}{f.ext}')
                            core.copier_sur(f.chemin, o)
                        j.noter(op='date', fichier=f.chemin, original=o)
                        originaux[f.chemin] = o
                        a_ecrire.append((f, d))
                    except OSError as e:
                        rates.add(f.chemin)
                        erreurs.append(f"{f.nom} : laissé tel quel, copie de l'original impossible ({e.strerror})")
                messages = _ecrire(a_ecrire) if a_ecrire else {}
                relus = {f.chemin: f for f in core.lire([f.chemin for f, _ in a_ecrire], '/')} if a_ecrire else {}
                for f, d in a_ecrire:
                    x = relus.get(f.chemin)
                    try:
                        if x and x.prise == d:
                            j.noter(op='date_ok', fichier=f.chemin, empreinte=core.empreinte(f.chemin))
                            f.prise, f.secondaire, f.taille, f.manuelle = x.prise, x.secondaire, x.taille, None
                            n_int += 1
                            continue
                        rates.add(f.chemin)
                        o, suite = originaux[f.chemin], 'fichier laissé tel quel'
                        if o and core.empreinte(o) != core.empreinte(f.chemin):
                            shutil.copy2(o, f.chemin + '.mediasort-tmp')
                            os.replace(f.chemin + '.mediasort-tmp', f.chemin)
                            suite = 'original remis en place'
                        erreurs.append(f"{f.nom} : date non écrite, {suite}"
                                       + (f' ({messages[f.chemin]})' if f.chemin in messages else ''))
                    except OSError as e:
                        erreurs.append(f'{f.nom} : {e.strerror}')
            if modification:
                for f, d in lot:
                    if f.chemin in rates:
                        continue
                    try:
                        st, ns = os.stat(f.chemin), int(d.timestamp()) * 10**9
                        if st.st_mtime_ns // 10**9 == ns // 10**9:
                            continue
                        j.noter(op='mtime', fichier=f.chemin, avant=st.st_mtime_ns, apres=ns)
                        os.utime(f.chemin, ns=(st.st_atime_ns, ns))
                        f.modif = dt.datetime.fromtimestamp(int(os.stat(f.chemin).st_mtime))
                        n_mod += 1
                    except (OSError, OverflowError, ValueError) as e:
                        erreurs.append(f'{f.nom} : {getattr(e, "strerror", None) or e}')
            if progression:
                progression('Écriture des dates', min(i + taille_lot, len(lots)), len(lots))
    return n_int, n_mod, erreurs

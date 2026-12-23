"""MediaSort - repérer les fichiers abîmés. Ne modifie rien."""
import os
import re
import shutil
import subprocess
import warnings
import zipfile
from concurrent.futures import ThreadPoolExecutor

from . import core, heic

try:
    from PIL import Image
    Image.MAX_IMAGE_PIXELS = None       # panoramas et grands scans
except ImportError:
    Image = None

OK, ABIME, DOUTE, INCONNU = 'ok', 'abime', 'doute', 'inconnu'
ARCHIVES = {'.zip', '.docx', '.xlsx', '.pptx', '.odt', '.ods', '.odp', '.epub', '.jar', '.cbz'}
AUDIOS = {'.mp3', '.m4a', '.flac', '.ogg', '.opus', '.wav', '.wma', '.aac'}
VERIFIABLES = core.PHOTOS | core.VIDEOS | ARCHIVES | AUDIOS | {'.pdf'}
OUVERTES_ICI = {'.jpg', '.jpeg', '.png', '.gif', '.bmp', '.webp', '.tif', '.tiff'}
BRUTS = core.PHOTOS - OUVERTES_ICI - {'.heic', '.heif'}
BROUILLEE = 'Une partie de l’image est brouillée'
SIGNATURES = (b'\xff\xd8\xff', b'\x89PNG', b'GIF8', b'BM', b'II*\0', b'MM\0*')


def _jpeg_termine(p):
    """Un JPEG complet contient un marqueur de fin après le début de l'image."""
    with open(p, 'rb') as f:
        t = f.read()
    i = 2
    while i + 4 <= len(t) and t[i] == 0xFF:
        m = t[i + 1]
        if m == 0xFF:
            i += 1
            continue
        i += 2 + int.from_bytes(t[i + 2:i + 4], 'big')
        if m == 0xDA:
            return t.find(b'\xff\xd9', i) >= 0
    return False


def _zone_vide(t):
    """Un secteur effacé (rempli de zéros) au milieu d'un JPEG peut se décoder sans aucune erreur.

    Dans un JPEG ordinaire, chaque bloc de luminance se termine par un code « fin de bloc ». Si ce code
    contient un bit à 1, une longue suite de zéros ne peut pas venir de l'appareil.
    """
    i, tables = 2, {}
    while i + 4 <= len(t) and t[i] == 0xFF:
        m = t[i + 1]
        if m == 0xFF:
            i += 1
            continue
        a, i = i + 4, i + 2 + int.from_bytes(t[i + 2:i + 4], 'big')
        if m in (0xC2, 0xC6, 0xC9, 0xCA):       # progressif ou arithmétique : règle non valable
            return False
        if m == 0xC4:
            while a + 17 <= i:
                code, k, fin = 0, a + 17, 0
                for n in t[a + 1:a + 17]:
                    code <<= 1
                    for _ in range(n):
                        if t[k] == 0:
                            fin = code
                        code += 1
                        k += 1
                tables[t[a]] = fin
                a = k
        elif m == 0xDA:
            return tables.get(0x10 | t[a + 2] & 15, 0) != 0 and t.find(bytes(128), i, t.rfind(b'\xff\xd9')) >= 0
    return False


def _programme(nom):
    """Debian range parfois les outils de LibRaw hors du chemin habituel."""
    return shutil.which(nom) or shutil.which(nom, path='/usr/lib/libraw')


def _jpeg_brouille(p):
    """Décode tout le JPEG et écoute les avertissements de la bibliothèque."""
    with open(p, 'rb') as f:
        try:
            if _zone_vide(f.read()):
                return ABIME, BROUILLEE
        except IndexError:
            pass                        # tables inhabituelles : le décodeur tranchera
    prog = _programme('djpeg')
    if not prog:
        return OK, ''
    r = subprocess.run([prog, '-fast', '-scale', '1/8', '-outfile', os.devnull, p], stdout=subprocess.DEVNULL,
                       stderr=subprocess.PIPE, timeout=600)
    t = r.stderr.decode('utf-8', 'replace')
    if 'bad Huffman code' in t or 'premature end' in t:
        return ABIME, BROUILLEE
    # certains appareils laissent quelques octets inutiles juste avant la fin
    trop = [int(n) for n, m in re.findall(r'(\d+) extraneous bytes before marker 0x(\w\w)', t)
            if m != 'd9' or int(n) > 16]
    return (DOUTE, 'Une partie de l’image est peut-être brouillée') if trop else (OK, '')


def _heic(p):
    if not shutil.which('ffmpeg'):
        return INCONNU, 'Le programme ffmpeg est absent'
    try:
        return (DOUTE, 'Une partie de l’image est peut-être brouillée') if heic.verifier(p) else (OK, '')
    except heic.Incomplet:
        return ABIME, 'Image incomplète : la fin du fichier manque'
    except heic.NonGere:
        return INCONNU, 'Variante non prise en charge'


def _brut(p):
    prog = _programme('dcraw_emu')
    if not prog:
        return INCONNU, 'Le programme libraw-bin est absent'
    # « -Z - » : le résultat part vers la sortie, ignorée ; rien n'est écrit à côté de la photo
    r = subprocess.run([prog, '-h', '-disinterp', '-Z', '-', p], stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
                       timeout=600)
    t = r.stderr.decode('utf-8', 'replace')
    if 'Unexpected end of file' in t:
        return ABIME, 'Image incomplète : la fin du fichier manque'
    if 'data corrupted' in t:
        return ABIME, BROUILLEE
    if r.returncode or 'Cannot' in t or 'Unsupported' in t:
        return INCONNU, 'Modèle d’appareil non pris en charge'
    return OK, ''


def _photo(p):
    with open(p, 'rb') as f:
        debut = f.read(4096)
    if not any(debut):
        return ABIME, 'Le début du fichier est vide (rempli de zéros)'
    ext = os.path.splitext(p)[1].lower()
    if ext in BRUTS:
        return _brut(p)
    if debut[4:8] == b'ftyp':           # y compris un HEIC enregistré sous un nom en .jpg
        return _heic(p)
    if Image is None:
        return INCONNU, 'Le module python3-pil est absent'
    if not (debut.startswith(SIGNATURES) or debut[8:12] == b'WEBP'):
        return ABIME, "Le contenu n'est pas celui d'une image"
    try:
        with warnings.catch_warnings():
            warnings.simplefilter('ignore')
            with Image.open(p) as im:
                im.load()
                genre = im.format
    except NotImplementedError:
        return INCONNU, 'Variante non prise en charge'
    except Exception as e:              # Pillow lève des erreurs très variées sur un fichier abîmé
        t = str(e)
        if 'truncated' in t:
            return ABIME, 'Image incomplète : la fin du fichier manque'
        if debut.startswith((b'II*\0', b'MM\0*')):
            return DOUTE, 'Ce TIFF ne peut pas être ouvert ici'
        return ABIME, 'Image illisible'
    if genre in ('JPEG', 'MPO') and not _jpeg_termine(p):
        return ABIME, 'Image incomplète : la fin des données manque'
    if genre in ('JPEG', 'MPO'):
        return _jpeg_brouille(p)
    return OK, ''


def _ffmpeg(*args):
    r = subprocess.run(['ffmpeg', '-nostdin', '-v', 'error', *args], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                       timeout=7200)
    return r.returncode, r.stdout, r.stderr.decode('utf-8', 'replace')


def _duree_et_flux(p):
    r = subprocess.run(['ffprobe', '-v', 'error', '-show_entries', 'format=duration:stream=codec_type', '-of',
                        'default=nw=1', '--', p], stdout=subprocess.PIPE, stderr=subprocess.PIPE, timeout=120)
    t = r.stdout.decode('utf-8', 'replace')
    d = 0.0
    for l in t.splitlines():
        if l.startswith('duration='):
            try:
                d = float(l[9:])
            except ValueError:
                pass
    return r.returncode, d, 'codec_type=video' in t, 'codec_type=audio' in t


def _film(p, complet):
    if not shutil.which('ffmpeg') or not shutil.which('ffprobe'):
        return INCONNU, 'Le programme ffmpeg est absent'
    try:
        rc, duree, video, audio = _duree_et_flux(p)
        if rc or not (video or audio):
            return ABIME, 'Fichier illisible : son en-tête est absent ou abîmé'
        # AVI et WAV annoncent leur propre taille : une copie interrompue est plus courte
        with open(p, 'rb') as f:
            t = f.read(8)
        annonce = int.from_bytes(t[4:8], 'little')
        if t[:4] == b'RIFF' and 0 < annonce < 0xFFFFFFFF and annonce + 8 > os.path.getsize(p) + 1:
            return DOUTE, 'Plus court qu’annoncé : fichier peut-être incomplet'
        flux = ['-map', '0:v:0'] if video else ['-map', '0:a:0']
        if complet:
            rc, _, err = _ffmpeg('-i', p, '-map', '0:v?', '-map', '0:a?', '-f', 'null', '-')
            if rc:
                return ABIME, 'La lecture s’arrête avant la fin'
            if err.strip():
                return DOUTE, f'{len(err.strip().splitlines())} erreur(s) pendant la lecture complète'
        essais = [('début', ['-t', '2'])] + ([('fin', ['-sseof', '-3'])] if duree > 6 else [])
        for nom, opt in essais:
            rc, out, err = _ffmpeg(*opt, '-i', p, *flux, '-f', 'framecrc', '-')
            images = sum(not l.startswith(b'#') for l in out.splitlines())
            if rc or not images:
                if nom == 'fin':
                    return DOUTE, 'La fin ne peut pas être lue : fichier peut-être incomplet'
                return ABIME, 'Aucune image ni aucun son lisible au début'
            if err.strip():
                return DOUTE, f'Erreurs de lecture ({nom})'
    except subprocess.TimeoutExpired:
        return DOUTE, 'Contrôle trop long, abandonné'
    return OK, ''


def _archive(p):
    try:
        with zipfile.ZipFile(p) as z:
            if any(i.flag_bits & 1 for i in z.infolist()):
                return INCONNU, 'Protégé par un mot de passe'
            x = z.testzip()
        return (ABIME, f'Élément abîmé : {x}') if x else (OK, '')
    except NotImplementedError:
        return INCONNU, 'Compression non prise en charge'
    except Exception:
        with open(p, 'rb') as f:
            if f.read(4) == b'\xd0\xcf\x11\xe0':
                return INCONNU, 'Document protégé ou ancien format'
        return ABIME, "L'archive ou le document ne s'ouvre pas"


def _pdf(p):
    with open(p, 'rb') as f:
        debut = f.read(1024)
        f.seek(max(0, os.path.getsize(p) - 65536))
        fin = f.read()
    if b'%PDF-' not in debut:
        return ABIME, "Le contenu n'est pas celui d'un PDF"
    return (OK, '') if b'%%EOF' in fin else (DOUTE, 'La fin du PDF manque')


def verifier(p, complet=False):
    """Renvoie (état, explication)."""
    e = os.path.splitext(p)[1].lower()
    try:
        if os.path.getsize(p) == 0:
            return ABIME, 'Fichier vide (0 octet)'
        if e in core.PHOTOS:
            try:
                return _photo(p)
            except subprocess.TimeoutExpired:
                return DOUTE, 'Contrôle trop long, abandonné'
        if e in core.VIDEOS or e in AUDIOS:
            return _film(p, complet)
        if e in ARCHIVES:
            return _archive(p)
        if e == '.pdf':
            return _pdf(p)
        with open(p, 'rb') as f:
            f.read(1)
    except OSError as x:
        return ABIME, f'Lecture impossible : {x.strerror}'
    return INCONNU, 'Type de fichier non contrôlé'


def chercher(racine, complet=False, progression=None, stop=None, recursif=True):
    """Renvoie ([(chemin, état, explication)] sans les fichiers sains, nombre par état)."""
    chemins, res = core.lister(racine, recursif, stop), []
    compte = dict.fromkeys((OK, ABIME, DOUTE, INCONNU), 0)

    def un(p):
        return None if stop and stop() else (p, *verifier(p, complet))
    with ThreadPoolExecutor(min(4, os.cpu_count() or 1)) as ex:
        for i, r in enumerate(ex.map(un, chemins)):
            if r:
                compte[r[1]] += 1
                if r[1] in (ABIME, DOUTE):
                    res.append(r)
            if progression:
                progression('Contrôle des fichiers', i + 1, len(chemins))
    res.sort(key=lambda r: (r[1] != ABIME, r[0]))
    return res, compte

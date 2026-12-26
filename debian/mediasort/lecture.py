"""MediaSort - lit le texte des documents scannés et des photos de papiers, avec Tesseract. Sans Internet.

Mêmes règles que la version Android : deux pages au plus, quatre sens essayés si la lecture est mauvaise."""
import hashlib
import json
import os
import shutil
import subprocess
import tempfile
import threading

from . import core

try:
    from PIL import Image, ImageChops, ImageFilter, ImageOps
except ImportError:
    Image = None

PAGES, COTE = 2, 2400               # 2400 points sur la hauteur d'une page A4 : environ 200 par pouce
MOTS_MIN, SUR, LISIBLE = 8, 60, 40  # au moins 8 mots lus avec une confiance de 60 %
ASSEZ = 25                          # à partir de là, inutile d'essayer les autres sens
CLAIR = 0.45                        # part de l’image claire et peu colorée
PENCHE = 12                         # degrés de chaque côté
VERSION = 1                         # à augmenter si la lecture change, pour relire


def disponible():
    """'' si tout est prêt, sinon ce qui manque."""
    if Image is None or not shutil.which('tesseract') or not shutil.which('pdftoppm'):
        return 'Il manque le logiciel de lecture. Installez-le avec : sudo apt install tesseract-ocr tesseract-ocr-fra'
    try:
        r = subprocess.run(['tesseract', '--list-langs'], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, timeout=20)
    except (OSError, subprocess.SubprocessError):
        return 'Le logiciel de lecture Tesseract ne répond pas.'
    return '' if b'fra' in r.stdout.split() else 'Il manque le français : sudo apt install tesseract-ocr-fra'


def ressemble_a_un_papier(p):
    """Tri rapide, pour ne pas lire toutes les photos : image surtout claire et peu colorée."""
    try:
        with Image.open(p) as im:
            im.draft('RGB', (512, 512))
            im = im.convert('RGB').resize((256, 256))
    except Exception:                   # Pillow lève des erreurs très variées sur une image abîmée
        return False
    _, s, v = im.convert('HSV').split()
    # la clarté est jugée par rapport au voisinage : une ombre sur la feuille ne gêne pas
    fond = v.resize((32, 32), Image.BOX).filter(ImageFilter.MaxFilter(9)).filter(ImageFilter.GaussianBlur(2))
    ecart = ImageChops.subtract(fond.resize(v.size, Image.BILINEAR), v).point(lambda x: 255 if x < 45 else 0)
    masque = ImageChops.multiply(ecart, v.point(lambda x: 255 if x > 70 else 0))
    masque = ImageChops.multiply(masque, s.point(lambda x: 255 if x < 75 else 0))
    return masque.histogram()[255] / 65536 >= CLAIR


def _preparer(im):
    """Gris, sans ombre : le fond de la page, estimé en petit, est retiré."""
    im = ImageOps.exif_transpose(im).convert('L')
    im.thumbnail((COTE, COTE))
    if max(im.size) < 1500:             # petite image : les lettres seraient trop petites
        k = 1500 / max(im.size)
        im = im.resize((round(im.width * k), round(im.height * k)), Image.LANCZOS)
    fond = im.resize((max(1, im.width // 16), max(1, im.height // 16)), Image.BOX)
    fond = fond.filter(ImageFilter.MaxFilter(5)).filter(ImageFilter.GaussianBlur(3)).resize(im.size, Image.BILINEAR)
    return ImageOps.autocontrast(ImageChops.invert(ImageChops.subtract(fond, im)), cutoff=1)


def _redresser(im):
    """Tesseract ne lit plus rien au-delà de quelques degrés : cherche l'angle où les lignes sont les plus nettes."""
    p = ImageChops.invert(im)
    p.thumbnail((600, 600))

    def nettete(angle):
        l = list(p.rotate(angle, Image.BILINEAR).resize((1, p.height), Image.BOX).getdata())
        return sum((a - b) ** 2 for a, b in zip(l, l[1:]))
    droit = nettete(0)
    note, angle = max((nettete(a), a) for a in range(-PENCHE, PENCHE + 1))
    if abs(angle) < 2 or note < droit * 1.3:
        return im
    return im.rotate(angle, Image.BICUBIC, expand=True, fillcolor=255)


def _reconnaitre(im, dossier, mode):
    """[(mot, confiance)]"""
    p = os.path.join(dossier, 'page.png')
    im.save(p, compress_level=1)
    r = subprocess.run(['tesseract', p, 'stdout', '-l', 'fra', '--psm', mode, '--dpi', '200', 'tsv'], timeout=90,
                       stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                       env={**os.environ, 'OMP_THREAD_LIMIT': '1'})      # plusieurs pages sont déjà lues à la fois
    mots = []
    for l in r.stdout.decode('utf-8', 'ignore').splitlines()[1:]:
        c = l.split('\t')
        if len(c) == 12 and c[11].strip():
            try:
                mots.append((c[11].strip(), float(c[10])))
            except ValueError:
                pass
    return mots


def _bons(mots):
    return sum(c >= SUR and sum(x.isalpha() for x in m) >= 3 for m, c in mots)


def _lire(im, dossier, stop):
    im = _preparer(im)
    # le mode 1 redresse lui-même la page, mais il se trompe s'il y a peu de texte
    mieux = _reconnaitre(_redresser(im), dossier, '1')
    for angle in (Image.ROTATE_90, Image.ROTATE_270, Image.ROTATE_180):
        if _bons(mieux) >= ASSEZ or stop and stop():
            break
        x = _reconnaitre(_redresser(im.transpose(angle)), dossier, '3')
        mieux = max(mieux, x, key=_bons)
    return mieux


def lire(p, stop=None):
    """Texte d'un PDF scanné ou d'une image, ou '' s'il n'est pas lisible."""
    mots = []
    try:
        with tempfile.TemporaryDirectory(prefix='mediasort-') as d:
            if p.lower().endswith('.pdf'):
                subprocess.run(['pdftoppm', '-q', '-gray', '-l', str(PAGES), '-scale-to', str(COTE), os.path.abspath(p),
                                os.path.join(d, 'p')], timeout=60, stdin=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                pages = sorted(os.path.join(d, n) for n in os.listdir(d))
            else:
                pages = [p]
            for x in pages:
                if stop and stop():
                    return ''
                with Image.open(x) as im:
                    im.draft('L', (COTE, COTE))
                    mots += _lire(im, d, stop)
    except Exception:                   # image piégée, trop grande ou abîmée : simplement pas reconnue
        return ''
    return ' '.join(m for m, c in mots if c >= LISIBLE) if _bons(mots) >= MOTS_MIN else ''


class Memoire:
    """Classements déjà trouvés, pour ne pas relire. Le texte lu, lui, n'est jamais gardé."""

    def __init__(self, regles):
        self.p, self.verrou = os.path.join(core.DONNEES, 'lecture.json'), threading.Lock()
        self.cle = hashlib.sha256(f'{VERSION}{regles}'.encode()).hexdigest()[:16]
        try:
            with open(self.p, encoding='utf-8') as f:
                d = json.load(f)
            self.d = d['l'] if d['cle'] == self.cle and isinstance(d['l'], dict) else {}
        except (OSError, ValueError, KeyError, TypeError):
            self.d = {}

    @staticmethod
    def _nom(p):
        st = os.stat(p)
        return f'{p}|{st.st_size}|{st.st_mtime_ns}'

    def lire(self, p):
        """(catégorie, certitude, mots), ou None."""
        try:
            c, s, m = self.d[self._nom(p)]
            return c, s, list(m)
        except (OSError, KeyError, ValueError, TypeError):
            return None

    def noter(self, p, r):
        try:
            with self.verrou:
                self.d[self._nom(p)] = list(r)
        except OSError:
            pass

    def garder(self):
        try:
            os.makedirs(core.DONNEES, exist_ok=True)
            with open(self.p + '.tmp', 'w', encoding='utf-8') as f:
                json.dump({'cle': self.cle, 'l': dict(list(self.d.items())[-50000:])}, f)
            os.replace(self.p + '.tmp', self.p)
        except OSError:
            pass

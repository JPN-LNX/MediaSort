"""MediaSort - repérage des photos ratées : floues, trop sombres, captures d'écran. Rien n'est modifié."""
import os
import re
from concurrent.futures import ThreadPoolExecutor

from . import core

try:
    from PIL import Image, ImageFilter, ImageStat
except ImportError:
    Image = None

FLOUE, SOMBRE, CAPTURE = 'floue', 'sombre', 'capture'
LISIBLES = {'.jpg', '.jpeg', '.png', '.webp', '.tif', '.tiff', '.bmp'}
# mêmes règles que la version Android. Sur 117 photos de famille : 3 alertes sur les originaux,
# toutes trouvées avec un flou de mise au point de 1,5 px, 85 % ou plus avec un bougé de 5 à 9 px
SEUIL_NET, SEUIL_BOUGE = 0.12, 0.05
SEUIL_CLAIR, SEUIL_BLANC = 45, 90       # 95e et 99e centiles de luminosité, de 0 à 255
RE_CAPTURE = re.compile(r'screen[-_ ]?shots?|captures?[-_ ]?(?:d.?)?[-_ ]?[eé]cran|copie[-_ ]d.?[eé]cran|'
                        r'^capture[-_ ]?\d|bildschirmfoto', re.I)


def est_capture(p):
    d, n = os.path.split(p)
    return bool(RE_CAPTURE.search(core.sans_accent(n)) or RE_CAPTURE.search(core.sans_accent(os.path.basename(d))))


def _noyau(*k):
    return ImageFilter.Kernel((3, 3), k, 1, 128) if Image else None


LAPLACIEN = _noyau(0, 1, 0, 1, -4, 1, 0, 1, 0)
DIRECTIONS = [_noyau(0, 0, 0, 1, -2, 1, 0, 0, 0), _noyau(0, 1, 0, 0, -2, 0, 0, 1, 0),
              _noyau(1, 0, 0, 0, -2, 0, 0, 0, 1), _noyau(0, 0, 1, 0, -2, 0, 1, 0, 0)]


def _variances(im):
    """Variance de chacune des 8 × 8 cases."""
    l, k = im.size[0] - 2, im.size[1] - 2
    return [ImageStat.Stat(im.crop((1 + l * x // 8, 1 + k * y // 8, 1 + l * (x + 1) // 8,
                                    1 + k * (y + 1) // 8))).var[0] for x in range(8) for y in range(8)]


def _centile(h, part):
    total, vise = 0, part * sum(h)
    for i, n in enumerate(h):
        total += n
        if total >= vise:
            return i
    return 255


def mesurer(p):
    """((netteté, netteté dans la direction la plus floue) ou None, 95e centile, 99e centile de luminosité)."""
    with Image.open(p) as im:
        im.draft('L', (1024, 1024))
        if im.mode in ('RGBA', 'LA', 'P'):      # un logo transparent n'est pas une photo sombre
            im = im.convert('RGBA')
            fond = Image.new('RGBA', im.size, 'white')
            fond.alpha_composite(im)
            im = fond
        im = im.convert('L')
        im.thumbnail((512, 512), Image.LANCZOS)
    h = im.histogram()
    clairs = _centile(h, 0.95), _centile(h, 0.99)
    if min(im.size) < 64:
        return None, *clairs                    # vignette : netteté non mesurable
    v = _variances(im)
    utiles = [i for i in range(64) if v[i] > 100]
    if len(utiles) < 4:
        return None, *clairs                    # image presque unie : rien à juger
    lap, dirs = _variances(im.filter(LAPLACIEN)), [_variances(im.filter(d)) for d in DIRECTIONS]
    # les zones les plus nettes décident : un portrait à fond flou n'est pas une photo floue
    a = sorted((lap[i] / (v[i] + 20) for i in utiles), reverse=True)[3]
    b = sorted((min(d[i] for d in dirs) / (v[i] + 20) for i in utiles), reverse=True)[3]
    return (a, b), *clairs


def juger(p):
    """Renvoie (genre, explication), None si la photo est réussie, False si elle n'a pas pu être contrôlée."""
    if est_capture(p):
        return CAPTURE, 'Capture d’écran, d’après le nom du fichier ou du dossier'
    if Image is None or os.path.splitext(p)[1].lower() not in LISIBLES:
        return False
    try:
        net, clair, blanc = mesurer(p)
    except Exception:                   # Pillow lève des erreurs très variées sur un fichier abîmé
        return False
    if clair < SEUIL_CLAIR and blanc < SEUIL_BLANC:
        return SOMBRE, 'Presque noire, même dans ses zones les plus claires'
    if net and net[0] < SEUIL_NET:
        return FLOUE, 'Aucune zone nette'
    if net and net[1] < SEUIL_BOUGE:
        return FLOUE, 'Semble bougée ou un peu floue'
    return None


def chercher(racine, recursif=True, progression=None, stop=None):
    """Renvoie ([(chemin, genre, explication)], nombre contrôlé, nombre non contrôlé)."""
    l = [p for p in core.lister(racine, recursif, stop) if os.path.splitext(p)[1].lower() in core.PHOTOS]
    res, bons, non = [], 0, 0
    with ThreadPoolExecutor(min(4, os.cpu_count() or 1)) as ex:
        for i, (p, r) in enumerate(zip(l, ex.map(lambda p: None if stop and stop() else juger(p), l))):
            if stop and stop():
                break
            if r is False:
                non += 1
            else:
                bons += 1
                if r:
                    res.append((p, *r))
            if progression:
                progression('Examen des photos', i + 1, len(l))
    return res, bons, non

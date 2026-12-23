"""MediaSort - lieux et contours des pays, sans Internet.

Villes : GeoNames (CC BY 4.0). Contours : Natural Earth (domaine public).
"""
import gzip
import json
import math
import os
import threading
from collections import defaultdict

DONNEES = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'donnees')
_verrou = threading.Lock()
_villes, _grille, _pays = None, None, None
KM = 111.2          # un degré de latitude


def villes():
    """Liste de (nom, code pays, latitude, longitude, population), de la plus peuplée à la moins peuplée."""
    global _villes, _grille
    with _verrou:
        if _villes is None:
            l, g = [], defaultdict(list)
            with gzip.open(os.path.join(DONNEES, 'villes.tsv.gz'), 'rt', encoding='utf-8') as f:
                for ligne in f:
                    n, c, la, lo, p = ligne.rstrip('\n').split('\t')
                    v = (n, c, float(la), float(lo), int(p))
                    g[math.floor(v[2]), math.floor(v[3])].append(v)
                    l.append(v)
            _villes, _grille = l, g
    return _villes


def _charger_pays():
    global _pays
    with _verrou:
        if _pays is None:
            with gzip.open(os.path.join(DONNEES, 'pays.json.gz'), 'rt', encoding='utf-8') as f:
                _pays = json.load(f)
    return _pays


def contours():
    """[code, nom, [[lon, lat, lon, lat…], …]] pour chaque pays."""
    return _charger_pays()['contours']


def nom_pays(code):
    return _charger_pays()['noms'].get(code, code)


def _dedans(la, lo, anneau):
    r, n = False, len(anneau)
    x1, y1 = anneau[n - 2], anneau[n - 1]
    for i in range(0, n, 2):
        x2, y2 = anneau[i], anneau[i + 1]
        if (y1 > la) != (y2 > la) and lo < (x2 - x1) * (la - y1) / (y2 - y1) + x1:
            r = not r
        x1, y1 = x2, y2
    return r


def lieu(la, lo, rayon=30):
    """(ville la plus proche, pays). La ville est vide si aucune n'est à moins de `rayon` km."""
    villes()
    cos = max(0.05, math.cos(math.radians(la)))
    di, dj = math.ceil(rayon / KM), min(180, math.ceil(rayon / KM / cos))
    mieux, dmin = None, rayon
    for i in range(math.floor(la) - di, math.floor(la) + di + 1):
        for j in range(math.floor(lo) - dj, math.floor(lo) + dj + 1):
            for v in _grille.get((i, (j + 180) % 360 - 180), ()):
                dlo = abs(v[3] - lo)
                d = KM * math.hypot(v[2] - la, min(dlo, 360 - dlo) * cos)
                # le centre d'une grande ville est loin de ses quartiers : on lui donne de l'avance
                d -= min(6, math.sqrt(v[4]) / 250)
                if d < dmin:
                    mieux, dmin = v, d
    if mieux:
        return mieux[0], nom_pays(mieux[1])
    for _, nom, anneaux in contours():
        if sum(_dedans(la, lo, a) for a in anneaux) % 2:
            return '', nom
    return '', ''

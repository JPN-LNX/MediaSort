"""MediaSort - dossiers vides et dossiers au contenu identique. Cherche seulement, ne retire rien."""
import hashlib
import os
import stat
from dataclasses import dataclass

from . import core
from .doublons import ordre_garder
from .rassembler import LOGICIEL, PROJET, dossiers_de_base, raison

# fichiers créés tout seuls par les systèmes : un dossier qui ne contient qu'eux est vide
INUTILES = {'thumbs.db', 'desktop.ini', '.ds_store', '.directory'}


@dataclass
class Double:
    chemins: list       # le premier est celui qu'il est proposé de garder
    fichiers: int
    taille: int


class _Noeud:
    __slots__ = ('chemin', 'fichiers', 'sous', 'n', 'taille', 'sur', 'forme', 'cache')

    def __init__(self, chemin):
        self.chemin, self.fichiers, self.sous = chemin, [], {}
        self.n = self.taille = 0
        self.sur, self.forme, self.cache = True, '', False      # sur : entièrement lu


def _h(l):
    return hashlib.sha256('\0'.join(l).encode('utf-8', 'surrogateescape')).hexdigest()


def _lire(d, cache=False, stop=None, racine=False):
    """Arbre d'un dossier : tailles et noms, sans ouvrir les fichiers."""
    if stop and stop():
        raise InterruptedError
    x = _Noeud(d)
    x.cache = cache
    try:
        l = sorted(os.scandir(d), key=lambda e: e.name)
    except OSError:
        x.sur = False
        return x
    noms = [e.name for e in l]
    x.cache = cache or not racine and raison(d, [], noms) in (PROJET, LOGICIEL)        # l'intérieur d'un projet ou d'un logiciel n'est pas proposé
    for e in l:
        try:
            st = e.stat(follow_symlinks=False)
        except OSError:
            x.sur = False
            continue
        if stat.S_ISDIR(st.st_mode):
            if os.path.ismount(e.path):
                x.sur = False
                continue
            y = x.sous[e.name] = _lire(e.path, x.cache or e.name.startswith('.'), stop)
            x.n, x.taille, x.sur = x.n + y.n, x.taille + y.taille, x.sur and y.sur
        elif stat.S_ISREG(st.st_mode):
            if e.name.lower() not in INUTILES:
                x.fichiers.append((e.name, st.st_size))
                x.n += 1
                x.taille += st.st_size
        else:
            x.n += 1
            x.fichiers.append((e.name, -1))
            if not stat.S_ISLNK(st.st_mode):
                x.sur = False                               # tube, périphérique : jamais comparé
    x.forme = _h([f'f{n}\0{t}' for n, t in x.fichiers] + [f'd{n}\0{y.forme}' for n, y in x.sous.items() if y.n])
    return x


def _parcourir(x):
    yield x
    for y in x.sous.values():
        yield from _parcourir(y)


def vides(x, bases):
    """Dossiers vides les plus hauts : un vide dans un vide n'est pas répété."""
    res = []
    for y in x.sous.values():
        if y.cache or os.path.basename(y.chemin) == 'lost+found':
            continue
        if not y.n and y.sur and y.chemin not in bases and not any(
                z.chemin in bases or z.chemin.rsplit(os.sep, 1)[1].startswith('.') for z in _parcourir(y)):
            res.append(y.chemin)
        else:
            res += vides(y, bases)
    return res


def contenu(d, cache=None, stop=None):
    """Empreinte de tout le contenu, lu en entier. None si un élément n'est pas lisible."""
    x = _lire(d, stop=stop)
    return _contenu(x, {} if cache is None else cache, stop) if x.sur else None


def _contenu(x, cache, stop):
    l = []
    for n, t in x.fichiers:
        p = os.path.join(x.chemin, n)
        try:
            if p not in cache:
                cache[p] = 'lien ' + os.readlink(p) if t < 0 else core.empreinte(p, stop)
        except InterruptedError:
            raise
        except OSError:
            return None
        l.append(f'f{n}\0{cache[p]}')
    for n, y in x.sous.items():
        if y.n:
            h = _contenu(y, cache, stop)
            if h is None:
                return None
            l.append(f'd{n}\0{h}')
    return _h(l)


def doubles(x, bases, progression=None, stop=None):
    formes = {}
    for y in _parcourir(x):
        if y is not x and y.taille and y.sur and not y.cache and y.chemin not in bases:
            formes.setdefault(y.forme, []).append(y)
    lots, groupes, cache = [l for l in formes.values() if len(l) > 1], [], {}
    total = sum(map(len, lots))
    n = 0
    # les plus gros d'abord : leurs sous-dossiers sont alors déjà lus
    for l in sorted(lots, key=lambda l: -l[0].taille):
        d = {}
        for y in l:
            h = _contenu(y, cache, stop)
            if h:
                d.setdefault(h, []).append(y)
            n += 1
            if progression:
                progression('Comparaison des dossiers', n, total)
        groupes += [g for g in d.values() if len(g) > 1]
    # inutile de redire les sous-dossiers de deux dossiers déjà signalés
    de = {y.chemin: i for i, g in enumerate(groupes) for y in g}
    res = []
    for g in groupes:
        parents = {os.path.dirname(y.chemin) for y in g}
        if len(parents) == len(g) and None not in {de.get(p) for p in parents} and len({de[p] for p in parents}) == 1:
            continue
        res.append(Double(sorted((y.chemin for y in g), key=ordre_garder), g[0].n, g[0].taille))
    return sorted(res, key=lambda g: (-g.taille * (len(g.chemins) - 1), g.chemins[0]))


def chercher(racine, progression=None, stop=None):
    """(dossiers vides, dossiers en double, interrompu ?)"""
    racine, bases = os.path.realpath(racine), dossiers_de_base()
    if progression:
        progression('Lecture des dossiers', 0, 0)
    try:
        x = _lire(racine, stop=stop, racine=True)
    except InterruptedError:
        return [], [], True
    v = vides(x, bases)
    try:
        return v, doubles(x, bases, progression, stop), False
    except InterruptedError:
        return v, [], True


def est_vide(d):
    x = _lire(d)
    return x.sur and not x.n

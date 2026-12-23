"""MediaSort - vérifier qu'une sauvegarde contient bien tous les fichiers. Ne modifie rien."""
import os
import stat
from collections import defaultdict
from dataclasses import dataclass, field

from .doublons import _empreinte


@dataclass
class Bilan:
    total: int = 0
    ok: int = 0
    absents: list = field(default_factory=list)         # contenu introuvable dans la sauvegarde
    differents: list = field(default_factory=list)      # même nom et même place, contenu différent
    ailleurs: list = field(default_factory=list)        # (chemin, copie) : présent sous un autre nom ou ailleurs
    illisibles: list = field(default_factory=list)      # (chemin, raison), des deux côtés
    ignores: list = field(default_factory=list)         # liens et fichiers spéciaux
    interrompu: bool = False


def inventaire(racine, b, stop):
    """Tous les fichiers, même cachés. Un dossier illisible est signalé, jamais passé sous silence."""
    res = []
    for d, sous, noms in os.walk(racine, onerror=lambda e: b.illisibles.append((e.filename, e.strerror))):
        if stop and stop():
            b.interrompu = True
            break
        b.ignores += [os.path.join(d, s) for s in sous if os.path.islink(os.path.join(d, s))]
        sous.sort()
        for n in sorted(noms):
            p = os.path.join(d, n)
            try:
                s = os.lstat(p)
            except OSError as e:
                b.illisibles.append((p, e.strerror))
                continue
            if stat.S_ISREG(s.st_mode):
                res.append((p, s.st_size))
            else:
                b.ignores.append(p)
    return res


def comparer(original, copie, progression=None, stop=None):
    a, c = os.path.realpath(original), os.path.realpath(copie)
    if a == c or a.startswith(c.rstrip(os.sep) + os.sep) or c.startswith(a.rstrip(os.sep) + os.sep):
        raise ValueError("Choisissez deux dossiers distincts, dont aucun n'est contenu dans l'autre.")
    b, par_taille, cache = Bilan(), defaultdict(list), {}
    if progression:
        progression('Liste des fichiers', 0, 0)
    fichiers = inventaire(a, b, stop)
    for p, t in inventaire(c, b, stop):
        par_taille[t].append(p)
    b.total = len(fichiers)

    def h(p, partiel):
        if (p, partiel) not in cache:
            try:
                cache[p, partiel] = _empreinte(p, partiel, stop)
            except InterruptedError:
                raise
            except OSError as e:
                cache[p, partiel] = None
                b.illisibles.append((p, e.strerror))
        return cache[p, partiel]

    try:
        for i, (p, t) in enumerate(fichiers):
            if stop and stop():
                raise InterruptedError
            meme = os.path.join(c, os.path.relpath(p, a))
            # la copie à la même place d'abord, pour lire le moins possible
            candidats = sorted(par_taille.get(t, ()), key=lambda q: q != meme)
            trouve = None
            if t == 0:
                trouve = next((q for q in candidats if q == meme), None) or \
                    next((q for q in candidats if os.path.basename(q) == os.path.basename(p)), None)
            elif candidats:
                x = h(p, True)
                if x is None:
                    continue
                for q in candidats:
                    if h(q, True) == x:
                        y = h(p, False)
                        if y is not None and h(q, False) == y:
                            trouve = q
                            break
                if h(p, True) is None or cache.get((p, False), 1) is None:
                    continue
            if trouve == meme:
                b.ok += 1
            elif trouve:
                b.ok += 1
                b.ailleurs.append((p, trouve))
            elif os.path.lexists(meme):
                b.differents.append(p)
            else:
                b.absents.append(p)
            if progression and (i % 20 == 0 or i + 1 == b.total or t > 5e7):
                progression('Comparaison du contenu', i + 1, b.total)
    except InterruptedError:
        b.interrompu = True
    return b

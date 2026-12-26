"""MediaSort - incohérences dans les tags de musique. Propose des corrections, n'écrit rien."""
import os
import re
import unicodedata
from collections import Counter
from dataclasses import dataclass, field

from . import musique
from .nettoyage import _FEAT

ECRITURES, ANNEES, ALBUMS, PISTES, MANQUANTS, GENRE, POCHETTES = (
    'ecritures', 'annees', 'albums', 'pistes', 'manquants', 'genre', 'pochettes')
TITRES = {ECRITURES: 'Même nom écrit de plusieurs façons', ANNEES: 'Années différentes dans un même album',
          ALBUMS: 'Artiste de l’album à compléter', PISTES: 'Pistes en double ou absentes',
          MANQUANTS: 'Tags manquants', GENRE: 'Genres manquants', POCHETTES: 'Pochettes manquantes'}
# mêmes genres, dans le même ordre, que la version Android
GENRES = ['Ambient', 'Blues', 'Chanson française', 'Classique', 'Country', 'Dance', 'Disco', 'Drum & Bass', 'Électro',
          'Enfants', 'Folk', 'Funk', 'Gospel', 'Hard rock', 'Hip-hop', 'House', 'Jazz', 'Jeu vidéo', 'Livre audio',
          'Metal', 'Musique de film', 'Musique du monde', 'Musique latine', 'New wave', 'Noël', 'Opéra', 'Podcast',
          'Pop', 'Punk', 'R&B', 'Raï', 'Rap', 'Reggae', 'Rock', 'Rock alternatif', 'Salsa', 'Soul', 'Techno', 'Trance',
          'Variété française', 'Zouk']
# écrits par des logiciels quand le genre n'est pas connu
_SANS_GENRE = {'inconnu', 'genre inconnu', 'unknown', 'unknown genre', 'other', 'autre', 'genre', 'none', 'undefined',
               'divers', 'misc', 'non defini'}
IMAGE_DE = 'image_de'           # clé spéciale : copier la pochette de ce fichier


@dataclass
class Constat:
    groupe: str
    sujet: str
    texte: str
    morceaux: list
    choix: list = field(default_factory=list)       # [(libellé, {chemin: {champ: valeur}})]
    cochee: bool = False


def cle(t, articles=False):
    """Forme qui ignore majuscules, accents et ponctuation. Les signes des autres écritures sont gardés."""
    s = re.sub('[\u0300-\u036f]', '', unicodedata.normalize('NFKD', t)).casefold().replace('œ', 'oe').replace('æ', 'ae')
    s = re.sub(r"['’.]", '', unicodedata.normalize('NFC', s)).replace('&', ' et ').replace('+', ' et ')
    l = ['et' if x == 'and' else x for x in re.split(r'[\W_]+', s) if x]
    if articles and len(l) > 1 and l[0] in ('the', 'le', 'la', 'les'):
        l = l[1:]
    return ' '.join(l) or t.casefold().strip()


def principal(artiste):
    m = _FEAT.search(artiste)
    return artiste[:m.start()].strip() or artiste if m else artiste


def albums(morceaux):
    """{(dossier, clé de l'album): morceaux}, sans ceux dont l'album est inconnu."""
    r = {}
    for m in morceaux:
        if m.tags.get('album'):
            r.setdefault((os.path.dirname(m.chemin), cle(m.tags['album'])), []).append(m)
    return r


def _plus_belle(v, n):
    """La forme la plus fréquente, sauf si elle crie ; à égalité, celle qui a ses majuscules et ses accents."""
    return v.isupper() and ' ' in v, -n, v.isupper() or v.islower(), -sum(ord(x) > 127 for x in v), v


def _ecritures(morceaux):
    for champs, nom in ((('artiste', 'artiste_album'), 'Artiste'), (('album',), 'Album'), (('genre',), 'Genre'),
                        (('compositeur',), 'Compositeur')):
        personne, groupes = nom in ('Artiste', 'Compositeur'), {}
        for m in morceaux:
            for c in champs:
                v = m.tags.get(c)
                if v:
                    # deux albums homonymes d'artistes différents ne sont pas comparés
                    a = cle(principal(m.tags.get('artiste_album') or m.tags.get('artiste', ''))) if nom == 'Album' else ''
                    groupes.setdefault((a, cle(v, personne)), []).append((m, c, v))
        for l in groupes.values():
            formes = Counter(v for _, _, v in l)
            if len(formes) < 2:
                continue
            ordre = sorted(formes, key=lambda v: _plus_belle(v, formes[v]))
            choix = []
            for v in ordre:
                r = {}
                for m, c, x in l:
                    if x != v:
                        r.setdefault(m.chemin, {})[c] = v
                choix.append((v, r))
            yield Constat(ECRITURES, f'{nom} : {ordre[0]}',
                          ' / '.join(f'{v} ({formes[v]})' for v in ordre), list({id(m): m for m, _, _ in l}.values()), choix,
                          len({cle(v) for v in ordre}) == 1)     # « The Band » et « Band » : à vérifier


def _titre_album(l):
    m = l[0]
    a = m.tags.get('artiste_album') or (musique.DIVERS if len({cle(principal(x.tags.get('artiste', ''))) for x in l}) > 2
                                        else principal(m.tags.get('artiste', '')))
    return f'{a} : {m.tags["album"]}' if a else m.tags['album']


def _annees(l, sujet):
    n = Counter(m.tags.get('annee', '') for m in l)
    vides = n.pop('', 0)
    if not n or len(n) == 1 and not vides:
        return
    ordre = sorted(n, key=lambda a: (-n[a], a))
    melange = len({cle(principal(m.tags.get('artiste', ''))) for m in l}) > 2 or any(m.tags.get('compilation') for m in l)
    t = ', '.join(f'{a} ({n[a]})' for a in ordre) + (f', sans année ({vides})' if vides else '')
    yield Constat(ANNEES, sujet, t + (' ; possible pour une compilation' if melange and len(n) > 1 else ''), l,
                  [(a, {m.chemin: {'annee': a} for m in l if m.tags.get('annee', '') != a}) for a in ordre],
                  not melange and n[ordre[0]] * 2 > sum(n.values()))


def _artiste_album(l, sujet):
    vides = [m for m in l if not m.tags.get('artiste_album')]
    connus = Counter(m.tags['artiste_album'] for m in l if m.tags.get('artiste_album'))
    if not vides:
        return
    if connus:
        a = connus.most_common(1)[0][0]
        yield Constat(ALBUMS, sujet, f'Absent de {len(vides)} morceau(x) sur {len(l)}', vides,
                      [(a, {m.chemin: {'artiste_album': a} for m in vides})], len(connus) == 1)
        return
    n, formes = Counter(), {}
    for m in l:
        a = principal(m.tags.get('artiste', ''))
        if a:
            n[cle(a)] += 1
            formes.setdefault(cle(a), a)
    if len(n) < 3:
        return
    k, combien = n.most_common(1)[0]
    divers = (musique.DIVERS, {m.chemin: {'artiste_album': musique.DIVERS, 'compilation': '1'} for m in l})
    un = (formes[k], {m.chemin: {'artiste_album': formes[k]} for m in l})
    yield Constat(ALBUMS, sujet, f'{len(n)} artistes différents, et aucun artiste pour l’album entier', l,
                  [un, divers] if combien * 2 > len(l) else [divers], True)


def _suite(l):
    """[1,2,3,7] -> « 1 à 3, 7 »"""
    r = []
    for x in l:
        if r and r[-1][1] == x - 1:
            r[-1][1] = x
        else:
            r.append([x, x])
    t = [str(a) if a == b else f'{a} à {b}' if b > a + 1 else f'{a}, {b}' for a, b in r]
    return ', '.join(t[:12]) + ('…' if len(t) > 12 else '')


def _pistes(l, sujet):
    disques = {}
    for m in l:
        disques.setdefault(m.tags.get('disque', ''), []).append(m)
    for d, x in sorted(disques.items()):
        s = sujet + (f' (disque {d})' if d and len(disques) > 1 else '')
        n = {}
        for m in x:
            if m.tags.get('piste', '').isdigit():
                n.setdefault(int(m.tags['piste']), []).append(m)
        doubles = {k: v for k, v in n.items() if len(v) > 1}
        if doubles:
            noms = {m.chemin: musique.depuis_nom(m.chemin).get('piste', '') for m in x}
            choix = []
            if all(noms.values()) and len(set(noms.values())) == len(x):
                choix = [('D’après les noms de fichiers', {m.chemin: {'piste': noms[m.chemin]} for m in x
                                                          if m.tags.get('piste') != noms[m.chemin]})]
            for k, v in sorted(doubles.items())[:50] if not choix else [(None, [m for y in doubles.values() for m in y])]:
                t = f'Piste {k} en {len(v)} exemplaires' if k else 'En double : piste ' + _suite(sorted(doubles))
                yield Constat(PISTES, s, t, v, choix, bool(choix))
        fin = max([*n, *(int(m.tags['total']) for m in x if m.tags.get('total', '').isdigit())], default=0)
        absentes = [k for k in range(1, fin + 1) if k not in n]
        if absentes and len(n) >= 3:
            yield Constat(PISTES, s, f'{len(absentes)} piste(s) absente(s) sur {fin} : {_suite(absentes)}', x)


def _manquants(morceaux):
    dossiers = {}
    for m in morceaux:
        dossiers.setdefault(os.path.dirname(m.chemin), []).append(m)
    for l in dossiers.values():
        noms = {m.tags['album'] for m in l if m.tags.get('album')}
        for m in l:
            vides = [c for c in ('titre', 'artiste', 'album') if not m.tags.get(c)]
            if m.tags.get('album') and not m.tags.get('piste') and len(l) > 1:
                vides.append('piste')
            if not vides:
                continue
            r = {c: v for c, v in musique.depuis_nom(m.chemin).items() if c in vides}
            if 'album' in vides and 'album' not in r and len(noms) == 1 and len(l) > 2:
                r['album'] = next(iter(noms))
            yield Constat(MANQUANTS, m.nom, 'Il manque : ' + ', '.join(musique.CHAMPS[c].lower() for c in vides), [m],
                          [(' ; '.join(f'{musique.CHAMPS[c]} : {v}' for c, v in r.items()), {m.chemin: r})] if r else [],
                          'titre' in r or 'piste' in r)


def sans_genre(v):
    return not v or cle(v) in _SANS_GENRE


def manque(c, v):
    return sans_genre(v) if c == 'genre' else not v


def deja_utilises(morceaux, c):
    """Valeurs de ce tag dans cette musique, les plus fréquentes d'abord, chacune sous sa forme la plus courante."""
    n, formes = Counter(), {}
    for m in morceaux:
        v = m.tags.get(c, '')
        if not manque(c, v):
            n[cle(v)] += 1
            formes.setdefault(cle(v), Counter())[v] += 1
    return [formes[k].most_common(1)[0][0] for k, _ in n.most_common()]


def genre_probable(m, album, morceaux, genre=lambda m: m.tags.get('genre', '')):
    """(genre, sûr ?) d'après l'album, sinon d'après l'artiste ; ('', False) si rien ne l'indique."""
    n = Counter(genre(x) for x in album if x is not m and not sans_genre(genre(x)))
    if n:
        return n.most_common(1)[0][0], len(n) == 1
    a = cle(principal(m.tags.get('artiste', '')), True)
    if a:
        n = Counter(genre(x) for x in morceaux if x is not m and not sans_genre(genre(x))
                    and cle(principal(x.tags.get('artiste', '')), True) == a)
    return (n.most_common(1)[0][0], False) if n else ('', False)


def _genres(morceaux):
    """Une ligne par album ; les morceaux sans album ont chacun la leur."""
    de, groupes = {id(m): k for k, l in albums(morceaux).items() for m in l}, {}
    tous = albums(morceaux)
    for m in morceaux:
        if sans_genre(m.tags.get('genre')):
            groupes.setdefault(de.get(id(m), m.chemin), []).append(m)
    par_artiste = {}
    for m in morceaux:
        par_artiste.setdefault(cle(principal(m.tags.get('artiste', '')), True), []).append(m)
    for k, l in groupes.items():
        album = tous.get(k, [])
        v, sur = genre_probable(l[0], album, par_artiste[cle(principal(l[0].tags.get('artiste', '')), True)])
        t = f'Absent de {len(l)} morceau(x) sur {len(album)}' if album else 'Genre absent'
        yield Constat(GENRE, _titre_album(album) if album else l[0].nom, t + (
            '' if v else ' : « Compléter un par un » permet de le choisir'), l,
                      [(v, {m.chemin: {'genre': v} for m in l})] if v else [], sur)


def a_pochette(m):
    return m.pochette if m.image is None else bool(m.image)


def _pochettes(l, sujet):
    sans, avec = [m for m in l if not a_pochette(m)], [m for m in l if a_pochette(m)]
    if sans and avec:
        yield Constat(POCHETTES, sujet, f'Absente de {len(sans)} morceau(x) sur {len(l)}', sans,
                      [('Celle des autres morceaux de l’album', {m.chemin: {IMAGE_DE: avec[0].chemin} for m in sans})], True)
    elif sans:
        yield Constat(POCHETTES, sujet, 'Aucune pochette : « Chercher sur Internet » peut la trouver', l)


def controler(morceaux):
    """Constats sur les morceaux lisibles, d'après les tags affichés."""
    morceaux = [m for m in morceaux if m.lisible]
    r = list(_ecritures(morceaux))
    for l in albums(morceaux).values():
        s = _titre_album(l)
        for f in (_annees, _artiste_album, _pistes, _pochettes):
            r += f(l, s)
    r += _manquants(morceaux)
    r += _genres(morceaux)
    ordre = list(TITRES)
    return sorted(r, key=lambda c: (ordre.index(c.groupe), not c.choix, c.sujet.casefold()))

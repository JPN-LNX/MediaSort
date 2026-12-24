"""MediaSort - recherche de tags et de pochettes dans MusicBrainz et Cover Art Archive.

Seuls l'artiste, l'album et le titre tapés dans la recherche sont envoyés, jamais un fichier ni son nom."""
import difflib
import json
import re
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from dataclasses import dataclass, field

from . import controle, musique

API, POCHETTES = 'https://musicbrainz.org/ws/2', 'https://coverartarchive.org'
# MusicBrainz demande un moyen de joindre l'auteur du logiciel
AGENT = 'MediaSort/2.6.1 ( https://github.com/JPN-LNX/MediaSort )'
ECART = 1.05                    # MusicBrainz demande une requête par seconde au plus
_DIVERS = '89ad4ac3-39f7-470e-963a-56509c546377'
_verrou, _dernier = threading.Lock(), [0.0]


class Injoignable(Exception):
    """Message prêt à être montré."""


@dataclass
class Piste:
    disque: int
    numero: int
    total: int
    titre: str
    artiste: str
    duree: float


@dataclass
class Edition:
    id: str
    album: str
    artiste: str
    date: str = ''
    pays: str = ''
    support: str = ''
    nb_pistes: int = 0
    editeur: str = ''
    officiel: bool = True
    score: int = 0
    # remplis par detail()
    groupe: str = ''
    annee: str = ''
    genre: str = ''
    compilation: bool = False
    nb_disques: int = 1
    pistes: list = field(default_factory=list)


def _lire(url, limite=20 << 20):
    q = urllib.request.Request(url, headers={'User-Agent': AGENT, 'Accept': 'application/json, image/*'})
    for essai in range(4):
        try:
            with urllib.request.urlopen(q, timeout=15) as r:
                return r.read(limite)
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return b''
            if e.code not in (429, 503):
                raise Injoignable(f'Le site a répondu par une erreur ({e.code}).') from e
            time.sleep(ECART * (essai + 1))
        except (OSError, ValueError) as e:
            raise Injoignable('Le site ne répond pas. Vérifiez votre connexion à Internet, puis réessayez.') from e
    raise Injoignable('Le site est surchargé. Réessayez dans quelques minutes.')


def _demander(chemin, **q):
    with _verrou:
        time.sleep(max(0, _dernier[0] + ECART - time.monotonic()))
        try:
            b = _lire(f'{API}/{chemin}?' + urllib.parse.urlencode({**q, 'fmt': 'json'}))
        finally:
            _dernier[0] = time.monotonic()
    try:
        return json.loads(b) if b else {}
    except ValueError as e:
        raise Injoignable('La réponse du site est illisible.') from e


def _guillemets(t):
    return '"' + re.sub(r'(["\\])', r'\\\1', t) + '"'


def _mots(t):
    """Mots seuls, sans les signes qui ont un sens pour le moteur de recherche."""
    l = [x for x in re.split(r'[\W_]+', t) if x]
    return '(' + ' '.join(x.lower() if x in ('AND', 'OR', 'NOT') else x for x in l) + ')' if l else ''


def _credit(l):
    if len(l or []) == 1 and (l[0].get('artist') or {}).get('id') == _DIVERS:
        return musique.DIVERS
    return ''.join(x.get('name', '') + x.get('joinphrase', '') for x in l or [])


def _edition(r, score=0):
    supports = [m.get('format') or '' for m in r.get('media') or []]
    e = next((x['label']['name'] for x in r.get('label-info') or [] if (x.get('label') or {}).get('name')), '')
    n = r.get('track-count') or sum(m.get('track-count') or 0 for m in r.get('media') or [])
    s = (f'{len(supports)} × ' if len(supports) > 1 else '') + supports[0] if supports and supports[0] else ''
    return Edition(r['id'], r.get('title', ''), _credit(r.get('artist-credit')), r.get('date') or '', r.get('country') or '',
                   s, n, '' if e == '[no label]' else e, r.get('status') in (None, 'Official'), score)


def _requetes(champs):
    """La recherche exacte, puis une plus souple si elle ne donne rien."""
    for f in (_guillemets, _mots):
        l = [f'{c}:{f(v)}' for c, v in champs if v.strip() and f(v)]
        if l:
            yield ' AND '.join(l)


def chercher(artiste='', album='', titre='', nombre=0):
    """Éditions trouvées, les plus probables d'abord. `nombre` : morceaux de l'album, utilisé ici sans être envoyé."""
    trouves = {}
    if album.strip():
        for q in _requetes((('artist', artiste), ('release', album))):
            for r in _demander('release', query=q, limit=25).get('releases') or []:
                trouves[r['id']] = _edition(r, int(r.get('score') or 0))
            if trouves:
                break
    elif titre.strip():
        for q in _requetes((('artist', artiste), ('recording', titre))):
            for x in _demander('recording', query=q, limit=25).get('recordings') or []:
                for r in x.get('releases') or []:
                    r.setdefault('artist-credit', x.get('artist-credit'))
                    trouves.setdefault(r['id'], _edition(r, int(x.get('score') or 0)))
            if trouves:
                break
    ecart = lambda e: abs(e.nb_pistes - nombre) if nombre and e.nb_pistes else 0
    return sorted(trouves.values(), key=lambda e: (-(e.score // 10), not e.officiel, ecart(e), e.date or '9999'))


def detail(e):
    """Complète l'édition avec ses pistes, son année d'origine, son genre et son éditeur."""
    r = _demander(f'release/{e.id}', inc='recordings+artist-credits+labels+release-groups+genres')
    if not r.get('id'):
        raise Injoignable('Cette édition n’existe plus dans MusicBrainz.')
    d, g = _edition(r, e.score), r.get('release-group') or {}
    d.groupe = g.get('id') or ''
    m = re.match(r'\d{4}', g.get('first-release-date') or '') or re.match(r'\d{4}', d.date)
    d.annee = m[0] if m else ''
    genres = sorted((g.get('genres') or []) + (r.get('genres') or []), key=lambda x: (-(x.get('count') or 0), x.get('name', '')))
    d.genre = genres[0]['name'][:1].upper() + genres[0]['name'][1:] if genres else ''
    d.compilation = d.artiste == musique.DIVERS
    media = r.get('media') or []
    d.nb_disques = len(media) or 1
    for k, x in enumerate(media, 1):
        l = x.get('tracks') or []
        for i, t in enumerate(l, 1):
            y = t.get('recording') or {}
            d.pistes.append(Piste(x.get('position') or k, t.get('position') or i, x.get('track-count') or len(l),
                                  t.get('title') or y.get('title') or '', _credit(t.get('artist-credit')) or d.artiste,
                                  (t.get('length') or y.get('length') or 0) / 1000))
    return d


def pochette(e):
    """Image de face, prête à être enregistrée, ou b'' si le site n'en a pas."""
    for x in (f'release/{e.id}', f'release-group/{e.groupe}' if e.groupe else ''):
        b = _lire(f'{POCHETTES}/{x}/front-500') if x else b''
        if b:
            try:
                return musique.preparer_image(b)
            except ValueError:
                pass
    return b''


def _ressemble(a, b):
    a, b = controle.cle(re.sub(r'\s*[(\[].*', '', a) or a), controle.cle(re.sub(r'\s*[(\[].*', '', b) or b)
    return difflib.SequenceMatcher(None, a, b).ratio() if a and b else 0


def associer(morceaux, pistes):
    """{chemin: rang de la piste} d'après le titre, la durée et le numéro."""
    notes = []
    for m in morceaux:
        nom = musique.depuis_nom(m.chemin)
        titre = m.tags.get('titre') or nom.get('titre', '')
        numero = m.tags.get('piste') or nom.get('piste', '')
        for i, p in enumerate(pistes):
            r = _ressemble(titre, p.titre)
            n = 3 * r if r > .6 else 0
            if m.duree and p.duree:
                ecart = abs(m.duree - p.duree)
                n += 1.5 if ecart < 4 else .5 if ecart < 10 else -1
            if numero == str(p.numero) and m.tags.get('disque') in ('', None, str(p.disque)):
                n += 1
            notes.append((n, r, -i, m.chemin))
    res, pris = {}, set()
    for n, r, i, c in sorted(notes, reverse=True):
        # un titre proche suffit ; sans lui, il faut à la fois la durée et le numéro
        if c not in res and -i not in pris and (r > .75 or n >= 2.5):
            res[c] = -i
            pris.add(-i)
    return res


def tags(e, p):
    """Tags d'une piste de l'édition."""
    r = {'titre': p.titre, 'artiste': p.artiste, 'album': e.album, 'artiste_album': e.artiste, 'annee': e.annee,
         'piste': str(p.numero), 'total': str(p.total), 'disque': str(p.disque) if e.nb_disques > 1 else '',
         'genre': e.genre, 'editeur': e.editeur, 'compilation': '1' if e.compilation else ''}
    res = {}
    for c, v in r.items():
        try:
            v = musique.verifier(c, v)
        except ValueError:
            continue
        if v:
            res[c] = v
    return res

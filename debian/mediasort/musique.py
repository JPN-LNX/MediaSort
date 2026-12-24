"""MediaSort - musique : lire et écrire les tags, en déduire les noms de fichiers, et l'inverse."""
import os
import re
from dataclasses import dataclass, field

from . import abimes, core, rangement

try:
    import mutagen
    from mutagen import asf, flac, id3, mp3, mp4, oggopus, oggvorbis, wave
except ImportError:
    mutagen = None

CHAMPS = {'titre': 'Titre', 'artiste': 'Artiste', 'album': 'Album', 'artiste_album': 'Artiste de l’album',
          'annee': 'Année', 'piste': 'Piste', 'genre': 'Genre'}
_ID3 = {'titre': 'TIT2', 'artiste': 'TPE1', 'album': 'TALB', 'artiste_album': 'TPE2', 'annee': 'TDRC',
        'piste': 'TRCK', 'genre': 'TCON'}
_MP4 = {'titre': '\xa9nam', 'artiste': '\xa9ART', 'album': '\xa9alb', 'artiste_album': 'aART', 'annee': '\xa9day',
        'piste': 'trkn', 'genre': '\xa9gen'}
_VORBIS = {'titre': 'title', 'artiste': 'artist', 'album': 'album', 'artiste_album': 'albumartist', 'annee': 'date',
           'piste': 'tracknumber', 'genre': 'genre'}
_ASF = {'titre': 'Title', 'artiste': 'Author', 'album': 'WM/AlbumTitle', 'artiste_album': 'WM/AlbumArtist',
        'annee': 'WM/Year', 'piste': 'WM/TrackNumber', 'genre': 'WM/Genre'}

DIVERS = 'Artistes divers'
MODELES_NOM = ['{piste} - {titre}', '{artiste} - {titre}', '{piste} - {artiste} - {titre}',
               '{artiste} - {album} - {piste} - {titre}', '{titre}']
AUTO = 'auto'


@dataclass
class Morceau:
    chemin: str
    lisible: bool = True
    probleme: str = ''
    duree: float = 0
    origine: dict = field(default_factory=dict)     # tags présents dans le fichier
    tags: dict = field(default_factory=dict)        # tags voulus

    @property
    def nom(self):
        return os.path.basename(self.chemin)

    def changes(self):
        return {c: v for c, v in self.tags.items() if v != self.origine.get(c, '')}


# ---------------------------------------------------------------- lecture et écriture


def _table(a):
    if isinstance(a, (mp3.MP3, wave.WAVE)):
        return _ID3
    if isinstance(a, mp4.MP4):
        return _MP4
    if isinstance(a, asf.ASF):
        return _ASF
    if isinstance(a, (flac.FLAC, oggvorbis.OggVorbis, oggopus.OggOpus)):
        return _VORBIS
    return None


def _brut(a, table, c):
    """Valeur d'un tag telle qu'écrite dans le fichier, en texte."""
    if a.tags is None:
        return ''
    v = a.tags.get(table[c])
    if not v:
        return ''
    if table is _MP4 and c == 'piste':
        n, t = v[0]
        return (f'{n}/{t}' if t else str(n)) if n else ''
    if table is _ID3:
        v = v.genres if c == 'genre' else v.text
    return ' ; '.join(str(x).strip() for x in v if str(x).strip())


def _montre(c, v):
    if c == 'piste':
        return v.split('/')[0].strip().lstrip('0') or ('0' if v.startswith('0') else '')
    if c == 'annee':
        m = re.match(r'\d{4}', v)
        return m[0] if m else v
    return v


def lire(p):
    m = Morceau(p)
    try:
        a = mutagen.File(p)
        t = _table(a) if a is not None else None
        if t is None:
            m.lisible, m.probleme = False, 'Ce format ne permet pas d’écrire des tags'
        else:
            m.duree = getattr(a.info, 'length', 0) or 0
            m.origine = {c: _montre(c, _brut(a, t, c)) for c in CHAMPS}
    except Exception as e:              # mutagen lève des erreurs variées sur un fichier abîmé
        m.lisible, m.probleme = False, f'Fichier illisible, peut-être abîmé ({e})'
    if not m.lisible:
        m.origine = dict.fromkeys(CHAMPS, '')
    m.tags = dict(m.origine)
    return m


def chercher(racine, recursif=True, progression=None, stop=None):
    l = [p for p in core.lister(racine, recursif, stop) if os.path.splitext(p)[1].lower() in abimes.AUDIOS]
    res = []
    for i, p in enumerate(l):
        if stop and stop():
            break
        res.append(lire(p))
        if progression and (i % 20 == 0 or i + 1 == len(l)):
            progression('Lecture des tags', i + 1, len(l))
    return res


def verifier(c, v):
    """Renvoie la valeur propre, ou lève ValueError si elle ne convient pas à ce champ."""
    v = re.sub(r'\s+', ' ', v).strip()
    if v and c == 'annee' and not re.fullmatch(r'[12]\d{3}', v):
        raise ValueError('L’année s’écrit avec quatre chiffres, par exemple 1998.')
    if c == 'piste':
        if v and not re.fullmatch(r'\d{1,3}', v):
            raise ValueError('Le numéro de piste est un nombre, par exemple 7.')
        v = v.lstrip('0')
    return v


def _ecrire(p, voulus):
    a = mutagen.File(p)
    t = _table(a)
    v23 = t is _ID3 and (a.tags is None or a.tags.version[:2] == (2, 3))
    if a.tags is None:
        a.add_tags()
    for c, v in voulus.items():
        k = t[c]
        if c == 'piste' and v:
            total = _brut(a, t, c).partition('/')[2].strip()     # « 3/12 » : le total est gardé
            if t is _MP4:
                a.tags[k] = [(int(v), int(total) if total.isdigit() else 0)]
                continue
            v = f'{v}/{total}' if total else v
        if not v:
            if t is _ID3:
                a.tags.delall(k)
            elif k in a.tags:
                del a.tags[k]
        elif t is _ID3:
            a.tags.setall(k, [getattr(id3, k)(encoding=1 if v23 else 3, text=[v])])
        else:
            a.tags[k] = [v]
    if t is _ID3:
        if v23:                         # version la mieux lue par les autoradios et les anciens lecteurs
            a.tags.update_to_v23()
        a.save(v2_version=3 if v23 else 4)
    else:
        a.save()


# ---------------------------------------------------------------- noms -> tags


def _propre(t):
    t = t.replace('_', ' ')
    return re.sub(r'\s+', ' ', t).strip(' -.')


def _decouper(tige):
    t = tige.replace('_', ' ') if ' ' not in tige else tige
    return [x for x in (_propre(x) for x in re.split(r'\s+[-–—]\s*|\s*[–—]\s+', t)) if x]


def depuis_nom(p, modele=AUTO, dossiers=False, racine=''):
    """Tags déduits du nom de fichier, et au besoin des dossiers « Artiste/Album »."""
    tige, r = os.path.splitext(os.path.basename(p))[0], {}
    if modele == AUTO:
        l = _decouper(tige)
        # numéro collé au premier morceau : « 01. Titre », « 1-01 Titre », « 07 Titre »
        m = re.match(r'(?:\d{1,2}[-.])?(\d{1,3})(?:\s*[.)-]\s*|\s+)(?=\S)(.+)$', l[0]) if l else None
        if m and (len(m[1]) == 2 or re.match(r'\d+\s*[.)-]', l[0])):
            r['piste'] = m[1]
            l[0] = _propre(m[2])
        elif len(l) > 1 and re.fullmatch(r'\d{1,3}', l[0]):
            r['piste'] = l.pop(0)
        if len(l) >= 3:
            for i in range(1, len(l) - 1):
                if re.fullmatch(r'\d{1,3}', l[i]):
                    r['piste'] = l.pop(i)
                    break
        if len(l) == 1:
            r['titre'] = l[0]
        elif len(l) == 2:
            r['artiste'], r['titre'] = l
        elif len(l) >= 3:
            r['artiste'], r['album'], r['titre'] = l[0], l[1], ' - '.join(l[2:])
    else:
        champs = re.findall(r'\{(\w+)\}', modele)
        motif, i = '', 0
        for m in re.finditer(r'\{(\w+)\}', modele):
            sep = modele[i:m.start()]
            motif += re.sub(r'(?:\\ | )+', r'\\s*', re.escape(sep)) if sep.strip() else ('[\\s_]+' if sep else '')
            motif += {'piste': r'(\d{1,3})', 'annee': r'([12]\d{3})'}.get(m[1], r'(.+?)')
            i = m.end()
        reste = modele[i:]
        m = re.fullmatch(motif + re.escape(reste), tige.replace('_', ' ') if ' ' not in tige else tige)
        if not m:
            return {}
        r = {c: _propre(v) for c, v in zip(champs, m.groups())}
    if dossiers:
        rel = os.path.relpath(os.path.dirname(p), racine).split(os.sep) if racine else []
        rel = [x for x in rel if x not in ('.', '..')]
        if len(rel) >= 2:
            r.setdefault('artiste', _propre(rel[-2]))
        if rel:
            m = re.match(r'[\[(]?((?:19|20)\d\d)[\])]?\s*[-_ ]\s*(.+)$', rel[-1])
            if m:
                r.setdefault('annee', m[1])
            if len(rel) >= 2:
                r.setdefault('album', _propre(m[2] if m else rel[-1]))
    res = {}
    for c, v in r.items():
        try:
            v = verifier(c, v)
        except ValueError:
            continue
        if v and c in CHAMPS:
            res[c] = v
    return res


# ---------------------------------------------------------------- tags -> noms et dossiers


def nom_propre(t):
    t = re.sub(r'(?<=\S)[/\\](?=\S)', '-', t)     # « AC/DC » -> « AC-DC »
    t = re.sub(r'\s*[/\\|]\s*', ' - ', t.replace(':', ' -').replace('"', '’').replace('?', '').replace('*', ''))
    return re.sub(r'\s+', ' ', re.sub(r'[<>\x00-\x1f]', '', t)).strip(' .-')


def composer(m, modele):
    """Nouveau nom d'après les tags. Vide s'il n'y a pas de titre."""
    if '{titre}' in modele and not m.tags.get('titre'):
        return ''
    v = {c: nom_propre(x) for c, x in m.tags.items()}
    if v.get('piste'):
        v['piste'] = v['piste'].zfill(2)
    # un tag vide disparaît avec le séparateur qui le suit
    s = re.sub(r'\{(\w+)\}([^{]*)', lambda x: v[x[1]] + x[2] if v.get(x[1]) else '', modele)
    s = re.sub(r'^[\s\-_.]+|[\s\-_.]+$', '', s)
    ext = os.path.splitext(m.chemin)[1].lower()
    while len(os.fsencode(s)) > 240 - len(ext):
        s = s[:-1]
    return s.strip() + ext if s.strip() else ''


def dossier_cible(m, dest, divers=False):
    a = nom_propre(m.tags.get('artiste_album') or (DIVERS if divers else '') or m.tags.get('artiste') or '')
    if not a:
        return ''
    b = nom_propre(m.tags.get('album') or '')
    return os.path.join(dest, a[:100].strip(' .'), b[:100].strip(' .')) if b else os.path.join(dest, a[:100].strip(' .'))


def planifier(morceaux, modele='', dest=''):
    """{chemin actuel: nouveau chemin} pour les morceaux à renommer (modele) ou à ranger (dest)."""
    pris, plan, artistes = {}, {}, {}
    cle = lambda m: (os.path.dirname(m.chemin), m.tags.get('album', '').lower())
    for m in morceaux:
        if m.tags.get('album') and m.tags.get('artiste') and not m.tags.get('artiste_album'):
            artistes.setdefault(cle(m), set()).add(m.tags['artiste'].lower())
    for m in sorted(morceaux, key=lambda m: m.chemin):
        d = dossier_cible(m, dest, len(artistes.get(cle(m), ())) >= 3) if dest else os.path.dirname(m.chemin)
        n = composer(m, modele) if modele else m.nom
        if not d or not n:
            continue
        if d not in pris:
            try:
                pris[d] = {x.lower() for x in os.listdir(d)}
            except OSError:
                pris[d] = set()
        if os.path.join(d, n) == m.chemin:
            continue
        ici = d == os.path.dirname(m.chemin)
        tige, ext = os.path.splitext(n)
        essai, k = n, 1
        while essai.lower() in pris[d] and not (ici and essai.lower() == m.nom.lower()):
            k += 1
            essai = f'{tige} ({k}){ext}'
        c = os.path.join(d, essai)
        if c != m.chemin:
            plan[m.chemin] = c
            pris[d].add(essai.lower())
    return plan


# ---------------------------------------------------------------- application


def appliquer(morceaux, plan=None, garder=True, vider='', progression=None, stop=None):
    """Écrit les tags modifiés, puis renomme ou déplace selon `plan`. Une seule annulation.

    `vider` : dossier de départ, dont les sous-dossiers devenus vides sont retirés.
    Renvoie (tags écrits, fichiers renommés ou déplacés, erreurs)."""
    from .lieux import restaurer
    plan = plan or {}
    ecrire = [m for m in morceaux if m.lisible and m.changes()]
    n, k, erreurs, sources = 0, 0, [], set()
    titre = f'Musique : {len(ecrire)} fichier(s) tagué(s), {len(plan)} renommé(s) ou rangé(s)'
    total = len(ecrire) + len(plan)
    with core.Journal(titre) as j:
        coffre = os.path.join(core.DOSSIER_ORIGINAUX, j.nom)
        for i, m in enumerate(ecrire):
            if stop and stop():
                return n, k, erreurs
            o, voulus = '', m.changes()
            try:
                st = os.stat(m.chemin)
                if garder:
                    os.makedirs(coffre, exist_ok=True)
                    o = os.path.join(coffre, f'{i:06d}{os.path.splitext(m.chemin)[1]}')
                    core.copier_sur(m.chemin, o)
                j.noter(op='date', fichier=m.chemin, original=o)
            except OSError as e:
                erreurs.append(f'{m.nom} : laissé tel quel, copie de l’original impossible ({e.strerror})')
                continue
            try:
                _ecrire(m.chemin, voulus)
                relu = lire(m.chemin)
                if not relu.lisible or any(relu.origine.get(c) != v for c, v in voulus.items()):
                    raise ValueError('la relecture ne donne pas les tags voulus')
                os.utime(m.chemin, ns=(st.st_atime_ns, st.st_mtime_ns))
                j.noter(op='date_ok', fichier=m.chemin, empreinte=core.empreinte(m.chemin))
                m.origine, m.tags = relu.origine, dict(relu.origine)
                n += 1
            except Exception as e:      # mutagen lève des erreurs variées ; le fichier est remis en état
                try:
                    restaurer(o, m.chemin)
                    suite = 'original remis en place' if o else 'fichier à vérifier, aucune copie n’avait été gardée'
                except OSError as x:
                    suite = f'original gardé dans {o} ({x.strerror})'
                erreurs.append(f'{m.nom} : tags non écrits, {suite} ({e})')
            if progression:
                progression('Écriture des tags', i + 1, total)
        for i, m in enumerate([m for m in morceaux if m.chemin in plan]):
            if stop and stop():
                break
            a, b = m.chemin, plan[m.chemin]
            try:
                rangement._creer(os.path.dirname(b), j)
                j.noter(de=a, vers=b)
                core.deplacer(a, b)
                m.chemin = b
                k += 1
                if os.path.dirname(a) != os.path.dirname(b):
                    sources.add(os.path.dirname(a))
                paroles, cible = os.path.splitext(a)[0] + '.lrc', os.path.splitext(b)[0] + '.lrc'
                if os.path.isfile(paroles):     # paroles synchronisées : même nom que le morceau
                    j.noter(de=paroles, vers=cible)
                    core.deplacer(paroles, cible)
            except OSError as e:
                erreurs.append(f'{os.path.basename(a)} : {e.strerror}')
            if progression:
                progression('Renommage', len(ecrire) + i + 1, total)
        if vider:
            racine = os.path.normpath(vider)
            for d in sorted(sources, key=len, reverse=True):
                while d.startswith(racine + os.sep) and os.path.isdir(d) and not os.listdir(d):
                    j.noter(op='rmdir', dossier=d)
                    os.rmdir(d)
                    d = os.path.dirname(d)
    return n, k, erreurs

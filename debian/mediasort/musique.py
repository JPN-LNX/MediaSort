"""MediaSort - musique : lire et écrire les tags, en déduire les noms de fichiers, et l'inverse."""
import base64
import io
import os
import re
import struct
from dataclasses import dataclass, field

from . import abimes, core, rangement

try:
    import mutagen
    from mutagen import asf, flac, id3, mp3, mp4, oggopus, oggvorbis, wave
except ImportError:
    mutagen = None

CHAMPS = {'titre': 'Titre', 'artiste': 'Artiste', 'album': 'Album', 'artiste_album': 'Artiste de l’album',
          'annee': 'Année', 'piste': 'Piste', 'total': 'Nombre de pistes', 'disque': 'Disque', 'genre': 'Genre',
          'compositeur': 'Compositeur', 'editeur': 'Éditeur', 'tempo': 'Tempo', 'compilation': 'Compilation',
          'commentaire': 'Commentaire', 'paroles': 'Paroles'}
NOMBRES = {'piste': 999, 'total': 999, 'disque': 99, 'tempo': 999}
_ID3 = {'titre': 'TIT2', 'artiste': 'TPE1', 'album': 'TALB', 'artiste_album': 'TPE2', 'annee': 'TDRC',
        'piste': 'TRCK', 'disque': 'TPOS', 'genre': 'TCON', 'compositeur': 'TCOM', 'editeur': 'TPUB', 'tempo': 'TBPM',
        'compilation': 'TCMP', 'commentaire': 'COMM', 'paroles': 'USLT'}
_MP4 = {'titre': '\xa9nam', 'artiste': '\xa9ART', 'album': '\xa9alb', 'artiste_album': 'aART', 'annee': '\xa9day',
        'piste': 'trkn', 'disque': 'disk', 'genre': '\xa9gen', 'compositeur': '\xa9wrt',
        'editeur': '----:com.apple.iTunes:LABEL', 'tempo': 'tmpo', 'compilation': 'cpil', 'commentaire': '\xa9cmt',
        'paroles': '\xa9lyr'}
_VORBIS = {'titre': 'title', 'artiste': 'artist', 'album': 'album', 'artiste_album': 'albumartist', 'annee': 'date',
           'piste': 'tracknumber', 'disque': 'discnumber', 'genre': 'genre', 'compositeur': 'composer',
           'editeur': 'organization', 'tempo': 'bpm', 'compilation': 'compilation', 'commentaire': 'comment',
           'paroles': 'lyrics'}
_ASF = {'titre': 'Title', 'artiste': 'Author', 'album': 'WM/AlbumTitle', 'artiste_album': 'WM/AlbumArtist',
        'annee': 'WM/Year', 'piste': 'WM/TrackNumber', 'disque': 'WM/PartOfSet', 'genre': 'WM/Genre',
        'compositeur': 'WM/Composer', 'editeur': 'WM/Publisher', 'tempo': 'WM/BeatsPerMinute',
        'compilation': 'WM/IsCompilation', 'commentaire': 'Description', 'paroles': 'WM/Lyrics'}
# autres noms du même tag, lus s'ils sont seuls et remplacés à l'écriture
_AUTRES = {'editeur': ('label', 'publisher'), 'commentaire': ('description',), 'paroles': ('unsyncedlyrics',),
           'artiste_album': ('album artist',), 'annee': ('year',)}
_TOTAUX = ('tracktotal', 'totaltracks')

DIVERS = 'Artistes divers'
MODELES_NOM = ['{piste} - {titre}', '{artiste} - {titre}', '{piste} - {artiste} - {titre}',
               '{disque}-{piste} - {titre}', '{artiste} - {album} - {piste} - {titre}', '{titre}']
AUTO = 'auto'


@dataclass
class Morceau:
    chemin: str
    lisible: bool = True
    probleme: str = ''
    duree: float = 0
    origine: dict = field(default_factory=dict)     # tags présents dans le fichier
    tags: dict = field(default_factory=dict)        # tags voulus
    pochette: bool = False      # le fichier contient une image
    image: bytes = None         # nouvelle pochette ; b'' pour la retirer, None pour ne rien changer

    @property
    def nom(self):
        return os.path.basename(self.chemin)

    def changes(self):
        return {c: v for c, v in self.tags.items() if v != self.origine.get(c, '')}

    def modifie(self):
        return self.image is not None or bool(self.changes())

    def oublier(self):
        self.tags, self.image = dict(self.origine), None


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


def _valeurs(a, table, c):
    """Valeurs d'un tag telles qu'écrites dans le fichier, en texte."""
    if a.tags is None:
        return []
    k = table[c]
    if table is _ID3:
        if c == 'commentaire':          # iTunes range ses réglages dans des commentaires nommés
            return [x for f in a.tags.getall(k) if not f.desc for x in f.text]
        if c == 'paroles':
            return [f.text for f in a.tags.getall(k)][:1]
        f = a.tags.get(k)
        return [] if f is None else f.genres if c == 'genre' else [str(x) for x in f.text]
    if table is _VORBIS:
        for n in (k, *_AUTRES.get(c, ())):
            if a.tags.get(n):
                return list(a.tags[n])
        return []
    v = a.tags.get(k)
    if v is None:
        return []
    if table is _MP4:
        if c == 'compilation':
            return ['1' if v else '']
        if c in ('piste', 'disque'):
            return [f'{n}/{t}' if t else str(n or '') for n, t in v[:1]]
        if c == 'editeur':
            return [bytes(x).decode('utf-8', 'replace') for x in v]
    return [str(x) for x in (v if isinstance(v, list) else [v])]


def _brut(a, table, c):
    return ' ; '.join(x.strip() for x in _valeurs(a, table, c) if x and x.strip())


def _nombre(v):
    v = v.split('/')[0].strip()
    m = re.match(r'\d+', v)
    return str(int(m[0])) if m and int(m[0]) else ''


def _total(a, table):
    """Nombre de pistes, écrit après la barre ou dans un tag à part."""
    t = _nombre(_brut(a, table, 'piste').partition('/')[2])
    if not t and table is _VORBIS and a.tags is not None:
        t = next((_nombre(a.tags[k][0]) for k in _TOTAUX if a.tags.get(k)), '')
    if not t and table is _ASF and a.tags is not None and a.tags.get('TotalTracks'):
        t = _nombre(str(a.tags['TotalTracks'][0]))
    return t


def _lire_tags(a, table):
    r = {}
    for c in CHAMPS:
        v = _total(a, table) if c == 'total' else _brut(a, table, c)
        if c in ('piste', 'disque', 'tempo'):
            v = _nombre(v)
        elif c == 'annee':
            m = re.match(r'\d{4}', v)
            v = m[0] if m else v
        elif c == 'compilation':
            v = '1' if v.lower() in ('1', 'true', 'yes') else ''
        elif c == 'paroles':
            v = v.replace('\r\n', '\n').replace('\r', '\n')
        r[c] = v
    return r


# ---------------------------------------------------------------- pochettes


def _asf_image(b):
    """Contenu d'un tag WM/Picture : type, taille, format et description, puis l'image."""
    try:
        i = b.index(b'\0\0', 5)
        while (i - 5) % 2:
            i = b.index(b'\0\0', i + 1)
        j = b.index(b'\0\0', i + 2)
        while (j - i) % 2:
            j = b.index(b'\0\0', j + 1)
        return b[-struct.unpack('<I', b[1:5])[0]:]
    except (ValueError, struct.error):
        return b''


def _images(a):
    """[(est la face avant, octets)]"""
    if a.tags is None and not isinstance(a, flac.FLAC):
        return []
    if isinstance(a, flac.FLAC):
        return [(p.type == 3, p.data) for p in a.pictures]
    t = _table(a)
    if t is _ID3:
        return [(f.type == 3, f.data) for f in a.tags.getall('APIC')]
    if t is _MP4:
        return [(True, bytes(x)) for x in a.tags.get('covr') or []]
    if t is _ASF:
        return [(x.value[:1] == b'\3', _asf_image(x.value)) for x in a.tags.get('WM/Picture') or []]
    res = []
    for x in a.tags.get('metadata_block_picture') or []:
        try:
            p = flac.Picture(base64.b64decode(x))
            res.append((p.type == 3, p.data))
        except Exception:
            pass
    return res


def pochette(p):
    """Image contenue dans le fichier, la face avant de préférence. b'' s'il n'y en a pas."""
    try:
        l = _images(mutagen.File(p))
    except Exception:
        return b''
    return next((d for avant, d in l if avant), l[0][1] if l else b'')


def preparer_image(b, cote=1200):
    """JPEG d'au plus `cote` pixels, lisible par tous les lecteurs. Lève ValueError si ce n'est pas une image."""
    from PIL import Image, ImageOps
    try:
        with Image.open(io.BytesIO(b)) as im:
            if im.format == 'JPEG' and max(im.size) <= cote and im.mode in ('RGB', 'L') and len(b) < 1 << 20 \
                    and im.getexif().get(274, 1) == 1:
                im.load()
                return b
            im = ImageOps.exif_transpose(im)
            if im.mode in ('RGBA', 'LA', 'P'):
                im = im.convert('RGBA')
                fond = Image.new('RGBA', im.size, 'white')
                fond.alpha_composite(im)
                im = fond
            im = im.convert('RGB')
            im.thumbnail((cote, cote), Image.LANCZOS)
            s = io.BytesIO()
            im.save(s, 'JPEG', quality=90)
            return s.getvalue()
    except Exception as e:
        raise ValueError('Cette image ne peut pas être lue.') from e


def _poser_image(a, b):
    """Remplace toutes les images par `b` (JPEG), ou les retire si `b` est vide."""
    t = _table(a)
    if t is _ID3:
        a.tags.delall('APIC')
        if b:
            a.tags.add(id3.APIC(encoding=0, mime='image/jpeg', type=3, desc='', data=b))
    elif t is _MP4:
        a.tags.pop('covr', None)
        if b:
            a.tags['covr'] = [mp4.MP4Cover(b, mp4.MP4Cover.FORMAT_JPEG)]
    elif t is _ASF:
        if 'WM/Picture' in a.tags:
            del a.tags['WM/Picture']
        if b:
            a.tags['WM/Picture'] = [asf.ASFByteArrayAttribute(
                b'\3' + struct.pack('<I', len(b)) + 'image/jpeg\0'.encode('utf-16-le') + b'\0\0' + b)]
    else:
        from PIL import Image
        p = flac.Picture()
        if b:
            with Image.open(io.BytesIO(b)) as im:
                p.width, p.height = im.size
            p.type, p.mime, p.depth, p.data = 3, 'image/jpeg', 24, b
        if isinstance(a, flac.FLAC):
            a.clear_pictures()
            if b:
                a.add_picture(p)
        else:
            if 'metadata_block_picture' in a.tags:
                del a.tags['metadata_block_picture']
            if b:
                a.tags['metadata_block_picture'] = [base64.b64encode(p.write()).decode('ascii')]


def lire(p):
    m = Morceau(p)
    try:
        a = mutagen.File(p)
        t = _table(a) if a is not None else None
        if t is None:
            m.lisible, m.probleme = False, 'Ce format ne permet pas d’écrire des tags'
        else:
            m.duree = getattr(a.info, 'length', 0) or 0
            m.origine, m.pochette = _lire_tags(a, t), bool(_images(a))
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
    if c == 'paroles':
        return v.replace('\r\n', '\n').strip()
    v = re.sub(r'\s+', ' ', v).strip()
    if v and c == 'annee' and not re.fullmatch(r'[12]\d{3}', v):
        raise ValueError('L’année s’écrit avec quatre chiffres, par exemple 1998.')
    if c in NOMBRES:
        if v and (not v.isdigit() or int(v) > NOMBRES[c]):
            raise ValueError(f'« {CHAMPS[c]} » est un nombre, au plus {NOMBRES[c]}.')
        v = v.lstrip('0')
    if c == 'compilation':
        v = '1' if v.lower() in ('1', 'oui', 'true', 'x') else ''
    return v


def _poser(a, t, c, v, v23):
    """Écrit une valeur simple ; vide, elle retire le tag."""
    k = t[c]
    if t is _ID3:
        enc = 1 if v23 else 3
        if c == 'commentaire':
            for f in [f for f in a.tags.getall(k) if not f.desc]:
                a.tags.delall(f.HashKey)
            if v:
                a.tags.add(id3.COMM(encoding=enc, lang='fra', desc='', text=[v]))
        elif c == 'paroles':
            a.tags.delall(k)
            if v:
                a.tags.add(id3.USLT(encoding=enc, lang='und', desc='', text=v))
        else:
            a.tags.delall(k)
            if v:
                a.tags.add(getattr(id3, k)(encoding=enc, text=[v]))
        return
    for n in (k, *(_AUTRES.get(c, ()) if t is _VORBIS else ())):
        if n in a.tags:
            del a.tags[n]
    if not v:
        return
    if t is _MP4:
        a.tags[k] = (True if c == 'compilation' else [int(v)] if c == 'tempo' else
                     [mp4.MP4FreeForm(v.encode('utf-8'))] if c == 'editeur' else [v])
    elif t is _ASF and c == 'compilation':
        a.tags[k] = [asf.ASFBoolAttribute(True)]
    else:
        a.tags[k] = [v]


def _ecrire(p, voulus, image=None):
    a = mutagen.File(p)
    t = _table(a)
    v23 = t is _ID3 and (a.tags is None or a.tags.version[:2] == (2, 3))
    if a.tags is None:
        a.add_tags()
    voulus = dict(voulus)
    if 'piste' in voulus or 'total' in voulus:      # les deux vont ensemble : « 3/12 »
        n, total = voulus.pop('piste', _nombre(_brut(a, t, 'piste'))), voulus.pop('total', _total(a, t))
        if t is _MP4:
            a.tags.pop('trkn', None)
            if n or total:
                a.tags['trkn'] = [(int(n or 0), int(total or 0))]
        elif t is _ID3:
            _poser(a, t, 'piste', (n or '0') + '/' + total if total else n, v23)
        else:
            _poser(a, t, 'piste', n, v23)
            noms = _TOTAUX if t is _VORBIS else ('TotalTracks',)
            for k in noms:
                if k in a.tags:
                    del a.tags[k]
            if total:
                a.tags[noms[0]] = [total]
    if 'disque' in voulus:
        n, total = voulus.pop('disque'), _nombre(_brut(a, t, 'disque').partition('/')[2])
        if t is _MP4:
            a.tags.pop('disk', None)
            if n:
                a.tags['disk'] = [(int(n), int(total or 0))]
        else:
            _poser(a, t, 'disque', f'{n}/{total}' if n and total else n, v23)
    for c, v in voulus.items():
        _poser(a, t, c, v, v23)
    if image is not None:
        _poser_image(a, image)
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
            motif += {'piste': r'(\d{1,3})', 'disque': r'(\d{1,2})', 'annee': r'([12]\d{3})'}.get(m[1], r'(.+?)')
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
    a = nom_propre(m.tags.get('artiste_album') or (DIVERS if divers or m.tags.get('compilation') else '') or m.tags.get('artiste') or '')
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
    ecrire = [m for m in morceaux if m.lisible and m.modifie()]
    n, k, erreurs, sources = 0, 0, [], set()
    titre = f'Musique : {len(ecrire)} fichier(s) tagué(s), {len(plan)} renommé(s) ou rangé(s)'
    total = len(ecrire) + len(plan)
    with core.Journal(titre) as j:
        coffre = os.path.join(core.DOSSIER_ORIGINAUX, j.nom)
        for i, m in enumerate(ecrire):
            if stop and stop():
                return n, k, erreurs
            o, voulus, image = '', m.changes(), m.image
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
                _ecrire(m.chemin, voulus, image)
                relu = lire(m.chemin)
                if (not relu.lisible or any(relu.origine.get(c) != v for c, v in voulus.items())
                        or image is not None and pochette(m.chemin) != image):
                    raise ValueError('la relecture ne donne pas les tags voulus')
                os.utime(m.chemin, ns=(st.st_atime_ns, st.st_mtime_ns))
                j.noter(op='date_ok', fichier=m.chemin, empreinte=core.empreinte(m.chemin))
                m.origine, m.tags, m.pochette, m.image = relu.origine, dict(relu.origine), relu.pochette, None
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

"""MediaSort - nettoyage en lot des tags de musique. Calcule des propositions, n'écrit rien."""
import os
import re
from dataclasses import dataclass

from . import musique

TEXTES = ('titre', 'artiste', 'album', 'artiste_album', 'genre', 'compositeur', 'editeur')
MOTS, PHRASE = 'mots', 'phrase'
_ROMAIN = re.compile(r'(?=[IVXLC])(?:XC|XL|L?X{0,3})(?:IX|IV|V?I{0,3})$')
_PETITS = {'de', 'du', 'des', 'la', 'le', 'les', 'et', 'à', 'au', 'aux', 'en', 'un', 'une', 'sur', 'dans', 'par', 'pour',
           'd', 'l', 'of', 'the', 'and', 'a', 'an', 'to', 'in', 'on', 'for', 'at', 'by', 'or', 'feat', 'vs'}
_INVITE = r'(?:featuring|feat\.?|ft\.?)'
_FEAT = re.compile(rf'\s*[(\[]\s*{_INVITE}\s+([^)\]]+)[)\]]|(?<!\d)\s+{_INVITE}\s+([^(\[]+)', re.I)
_MENTION = re.compile(
    r'\s*[(\[]\s*(?:(?:official|officiel|officielle|original|music|musique|lyrics?|paroles|video|vidéo|clip|audio|visuali[sz]er|'
    r'hd|hq|4k|full|with|avec|\d{3,4}p|\d{2,3}\s?kbps)\b[\s\-/,.]*)+[)\]]', re.I)


@dataclass
class Options:
    champs: tuple = TEXTES
    espaces: bool = True
    feat: bool = True
    mentions: bool = True
    majuscules: str = ''        # '', MOTS ou PHRASE
    chercher: str = ''
    remplacer: str = ''
    casse: bool = False         # respecter les majuscules dans « chercher »
    numeroter: bool = False


def espaces(v):
    v = v.replace('_', ' ')
    v = re.sub(r'([(\[])\s+', r'\1', re.sub(r'\s+([)\]])', r'\1', v))
    return re.sub(r'\s+', ' ', v).strip()


def mentions(v):
    """Retire « (Official Video) », « [HD] »… mais jamais « (Live) » ni « (Remix) »."""
    r = re.sub(r'\s+', ' ', _MENTION.sub('', v)).strip()
    return r or v


def _capitale(m):
    """Met en capitale la première lettre, sans toucher à ce qui la précède."""
    for i, x in enumerate(m):
        if x.isalpha():
            return m[:i] + x.upper() + m[i + 1:]
    return m


def _mot(m, crie, premier, mode):
    """Un mot sans espace ; `crie` : tout le champ est en capitales, la casse n'apprend donc rien."""
    lettres = re.sub(r'\W|\d|_', '', m)
    if not lettres:
        return m
    if re.fullmatch(r'\W*(?:\w\.){2,}\w?\W*', m):           # T.N.T.
        return m.upper()
    if lettres.isupper() and len(lettres) > 1 and _ROMAIN.match(lettres):
        return m
    if not crie:
        if lettres.isupper() and len(lettres) > 1:          # sigle : ABBA, USA
            return m
        if re.search(r'[a-zà-ÿ][A-ZÀ-Þ]', m):               # McCartney, iPhone
            return m
    b = m.lower()
    if mode == PHRASE:
        return _capitale(b) if premier else b
    if not premier and b.strip('()[],;:!?.«»"') in _PETITS:
        return b
    # Jean-Jacques, L'Été, O'Brien, mais don't et rock'n'roll
    l = re.split(r"([-/]|(?<=\b[dloDLO])['’])", b)
    return ''.join(_capitale(x) for x in l)


def majuscules(v, mode):
    lettres = re.sub(r'\W|\d|_', '', v)
    crie = lettres.isupper() and (len(lettres) > 4 or ' ' in v.strip())
    res, premier = [], True
    for m in re.split(r'(\s+)', v):
        if m.strip():
            res.append(_mot(m, crie, premier or m[0] in '([', mode))
            # après « : », « - » ou « / », une nouvelle phrase commence
            premier = m[-1] in ':-–—/.!?' if mode == MOTS else m[-1] in ':–—' or m == '-'
        else:
            res.append(m)
    return ''.join(res)


def invites(titre, artiste):
    """« feat. » écrit partout pareil, et placé dans le titre : ('Titre (feat. X)', 'Artiste')."""
    m = _FEAT.search(titre)
    if m:
        nom = (m[1] or m[2]).strip()
        suite = titre[m.end():].strip()
        titre = f'{titre[:m.start()].strip()} (feat. {nom})' + (f' {suite}' if suite else '')
    a = _FEAT.search(artiste)
    if a and artiste[:a.start()].strip():
        nom = (a[1] or a[2]).strip()
        if not titre:
            return titre, artiste
        if not m:
            return f'{titre} (feat. {nom})', (artiste[:a.start()] + ' ' + artiste[a.end():]).strip()
        if nom.casefold() in titre.casefold():
            return titre, (artiste[:a.start()] + ' ' + artiste[a.end():]).strip()
        artiste = f'{artiste[:a.start()].strip()} feat. {nom}'
    return titre, artiste


def naturel(t):
    """Clé de tri qui place « 2 » avant « 10 »."""
    return [(0, int(x), '') if x.isdigit() else (1, 0, x.casefold()) for x in re.findall(r'[0-9]+|[^0-9]+', t)]


def nettoyer(morceaux, o):
    """{chemin: {champ: valeur proposée}}, seulement pour ce qui change."""
    res = {}
    motif = re.compile(re.escape(o.chercher), 0 if o.casse else re.I) if o.chercher else None
    for m in morceaux:
        t = {c: m.tags.get(c, '') for c in TEXTES}
        if o.espaces:
            t.update({c: espaces(t[c]) for c in o.champs})
        if o.mentions and 'titre' in o.champs:
            t['titre'] = mentions(t['titre'])
        if o.feat and 'titre' in o.champs and 'artiste' in o.champs:
            t['titre'], t['artiste'] = invites(t['titre'], t['artiste'])
        if o.majuscules:
            for c in o.champs:
                # les noms de personnes gardent une majuscule à chaque mot
                t[c] = majuscules(t[c], o.majuscules if c in ('titre', 'album', 'genre') else MOTS)
        if motif:
            for c in o.champs:
                t[c] = re.sub(r'\s+', ' ', motif.sub(lambda _: o.remplacer, t[c])).strip()
        r = {c: t[c] for c in o.champs if t[c] != m.tags.get(c, '')}
        if r:
            res[m.chemin] = r
    if o.numeroter:
        dossiers = {}
        for m in morceaux:
            dossiers.setdefault(os.path.dirname(m.chemin), []).append(m)
        for l in dossiers.values():
            l.sort(key=lambda m: naturel(m.nom))
            for i, m in enumerate(l, 1):
                r = {c: v for c, v in (('piste', str(i)), ('total', str(len(l)))) if v != m.tags.get(c, '')}
                if r and len(l) <= musique.NOMBRES['piste']:
                    res.setdefault(m.chemin, {}).update(r)
    return res

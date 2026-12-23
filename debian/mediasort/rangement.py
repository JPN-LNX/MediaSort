"""MediaSort - ranger les photos et vidéos par année et par mois."""
import os
import re
from collections import namedtuple

from . import core

MODELES = [('2004 / 2004-08 Italie   (garde le nom des dossiers actuels)', '{annee}/{annee}-{mois} {evenement}'),
           ('2004 / 2004-08', '{annee}/{annee}-{mois}'),
           ('2004 / 2004-08 Milan   (ville, si la photo a une position GPS)', '{annee}/{annee}-{mois} {ville}'),
           ('2004 / 2004-08-15', '{annee}/{annee}-{mois}-{jour}'),
           ('2004', '{annee}')]
RE_TECHNIQUE = re.compile(r'^(dcim|camera|\d{3}[\w-]{0,5}|images?|photos?|vid[ée]os?|pictures|t[ée]l[ée]chargements'
                          r'|downloads?|nouveau dossier.*|sans titre.*)$', re.I)
Etape = namedtuple('Etape', 'fichier cible etat')      # etat : deplacer, en_place, sans_date, deja


def propre(t):
    t = re.sub(r'[<>:"/\\|?*\x00-\x1f]', ' ', t)
    return re.sub(r'\s+', ' ', t).strip(' .-_')


def evenement(dossier, racine, dest):
    """« Alpes février 2020 » -> « Alpes ». Vide si le nom du dossier ne dit rien d'utile."""
    n = os.path.basename(dossier)
    _, pos = core.date_dans_texte(n)
    if not pos and dossier in (racine, dest):
        return ''
    if pos:
        n = n[:pos[0]] + ' ' + n[pos[1]:]
    n = propre(re.sub(r'\(\s*\)', ' ', n))
    return '' if RE_TECHNIQUE.match(n) or not re.search(r'[^\W\d_]{2}', n) else n


def dossier_cible(f, modele, racine, dest):
    r = f.retenue
    v = {'annee': f'{r.d:%Y}', 'mois': f'{r.d:%m}' if r.p != 'annee' else '',
         'jour': f'{r.d:%d}' if r.p in ('seconde', 'jour') else '',
         'evenement': evenement(f.dossier, racine, dest), 'ville': propre(f.ville), 'pays': propre(f.pays)}
    morceaux = []
    for m in modele.split('/'):
        # une année seule : « 1984 », pas « 1984/1984- »
        t = propre(re.sub(r'\{(\w+)\}', lambda x: v.get(x[1], ''), m))
        if t and not (morceaux and t == morceaux[-1]):
            morceaux.append(t)
    return os.path.join(dest, *morceaux)


def _identiques(a, b):
    try:
        return os.path.getsize(a) == os.path.getsize(b) and core.empreinte(a) == core.empreinte(b)
    except OSError:
        return False


def planifier(fichiers, dest, modele, racine):
    dest, racine, pris, plan = os.path.normpath(dest), os.path.normpath(racine), {}, []
    for f in sorted(fichiers, key=lambda f: f.chemin):
        if not f.media:
            continue
        if not f.retenue:
            plan.append(Etape(f, '', 'sans_date'))
            continue
        d = dossier_cible(f, modele, racine, dest)
        if d == f.dossier:
            plan.append(Etape(f, f.chemin, 'en_place'))
            continue
        if d not in pris:
            try:
                pris[d] = {n.lower(): os.path.join(d, n) for n in os.listdir(d)}
            except OSError:
                pris[d] = {}
        tige, ext = os.path.splitext(f.nom)
        n, k, etat = f.nom, 1, 'deplacer'
        while n.lower() in pris[d]:
            if _identiques(pris[d][n.lower()], f.chemin):
                etat = 'deja'
                break
            k += 1
            n = f'{tige}-{k}{ext}'
        if etat == 'deplacer':
            pris[d][n.lower()] = f.chemin
        plan.append(Etape(f, os.path.join(d, n), etat))
    return plan


def _creer(d, j):
    manque = []
    while not os.path.isdir(d):
        manque.append(d)
        d = os.path.dirname(d)
    for x in reversed(manque):
        j.noter(op='mkdir', dossier=x)
        os.mkdir(x)


def appliquer(plan, racine, vider=False, progression=None, stop=None):
    """Renvoie (nombre de fichiers déplacés, erreurs)."""
    lot, ok, erreurs, sources = [e for e in plan if e.etat == 'deplacer'], 0, [], set()
    with core.Journal(f'Rangement de {len(lot)} fichier(s)') as j:
        def bouger(a, b):
            j.noter(de=a, vers=b)
            core.deplacer(a, b)
        for i, (f, cible, _) in enumerate(lot):
            if stop and stop():
                break
            a = f.chemin
            try:
                _creer(os.path.dirname(cible), j)
                bouger(a, cible)
                sources.add(f.dossier)
                f.chemin = cible
                ok += 1
                if os.path.isfile(a + '.xmp'):
                    bouger(a + '.xmp', cible + '.xmp')
            except OSError as e:
                erreurs.append(f'{os.path.basename(a)} : {e.strerror}')
            if progression and (i % 10 == 0 or i + 1 == len(lot)):
                progression('Rangement', i + 1, len(lot))
        if vider:
            racine = os.path.normpath(racine)
            for d in sorted(sources, key=len, reverse=True):
                while d.startswith(racine + os.sep) and os.path.isdir(d) and not os.listdir(d):
                    j.noter(op='rmdir', dossier=d)
                    os.rmdir(d)
                    d = os.path.dirname(d)
    return ok, erreurs

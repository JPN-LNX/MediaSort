"""MediaSort - corrections de dates proposées automatiquement, et leur application en une seule action."""
from dataclasses import dataclass

from . import core, dates

PRISE, NOM, VOISINES = 'prise', 'nom', 'voisines'
UN_AN = 365 * core.JOUR
# groupes de l'aperçu, dans l'ordre
SANS, CONFLIT, FAUSSE, DOUTE, SECONDE, FICHIER, COPIE, CHOISIE = range(8)
TITRES = {
    CHOISIE: 'Utiliser la date du nom',
    SANS: 'Aucune date dans la photo : utiliser celle du nom',
    CONFLIT: 'Le nom contredit la prise de vue : corriger d’après la prise de vue',
    FAUSSE: 'La prise de vue semble fausse : utiliser une autre date',
    DOUTE: 'Impossible de trancher : à vous de choisir',
    SECONDE: 'Seconde date interne fausse : la réparer d’après la prise de vue',
    FICHIER: 'Fichier daté d’avant la prise de vue : remettre sa date',
    COPIE: 'Fichier copié ou retouché plus tard : remettre sa date',
}


@dataclass
class Proposition:
    fichier: core.Fichier
    groupe: int
    choix: list             # clés possibles, la meilleure d'abord
    cochee: bool = True

    def moment(self, cle):
        f = self.fichier
        if cle == NOM:
            m = f.du_nom if self.groupe != CHOISIE else core.date_large(f.nom)
            # mois ou année seuls, à la demande de l'utilisateur : premier jour
            return core.Moment(m.d, 'jour') if m.p in ('mois', 'annee') else m
        return core.Moment(f.prise) if cle == PRISE else f.estimee

    def renomme(self, cle):
        """Le nom n'est corrigé que s'il contredit la prise de vue que l'on garde."""
        return cle == PRISE and nom_en_conflit(self.fichier)

    def nouveau_nom(self, cle):
        f = self.fichier
        return core.remplacer_date(f.nom, f.prise) if self.renomme(cle) else ''


def horloge_remise_a_zero(d):
    """Dates écrites par un appareil dont l'horloge n'a jamais été réglée."""
    return (d.month, d.day, d.hour) == (1, 1, 0) or (d.year, d.month, d.day) == (2002, 12, 8)


def nom_en_conflit(f):
    """Plus d'un jour d'écart : certains téléphones nomment leurs photos en heure universelle."""
    return bool(f.prise and f.du_nom and f.du_nom.p in ('seconde', 'jour') and f.du_nom.ecart(f.prise) > core.JOUR)


def proposer(f):
    """Renvoie une Proposition, ou None s'il n'y a rien à proposer."""
    if not f.media or f.manuelle or not f.lu:
        return None
    a = f.anomalies
    nom = f.du_nom if f.du_nom and f.du_nom.p in ('seconde', 'jour') else None
    if not f.prise:
        return Proposition(f, SANS, [NOM], 'DOSSIER' not in a) if nom else None
    conflit = nom_en_conflit(f)
    if {'IMPOSSIBLE', 'SCAN', 'DOSSIER', 'VOISINS'} & set(a) or (conflit and horloge_remise_a_zero(f.prise)):
        # la prise de vue n'est pas sûre : elle reste au choix, sans être proposée en premier
        if conflit:
            # si le nom contredit lui aussi le dossier, rien ne permet de trancher
            sur = not f.du_dossier or f.du_dossier.ecart(nom.d) <= 10 * core.JOUR
            return Proposition(f, FAUSSE, [NOM] if 'IMPOSSIBLE' in a else [NOM, PRISE], sur)
        if f.estimee and f.estimee.p == 'jour':
            return Proposition(f, FAUSSE, [VOISINES], False)
        return None
    if 'NOM' in a and not nom:
        return None                     # « cousins 1984 » : une année écrite à la main, la photo est un scan
    if conflit:
        # la date du fichier donne raison au nom : c'est peut-être la prise de vue qui est fausse
        if nom.ecart(f.prise) > UN_AN or (f.modif and nom.ecart(f.modif) <= core.JOUR):
            return Proposition(f, DOUTE, [PRISE, NOM], False)
        return Proposition(f, CONFLIT, [PRISE, NOM])
    if 'SECONDAIRE' in a:
        return Proposition(f, SECONDE, [PRISE])
    if 'AVANT' in a:
        return Proposition(f, FICHIER, [PRISE])
    if 'COPIE' in a:
        return Proposition(f, COPIE, [PRISE], False)
    return None


def depuis_nom(fichiers):
    """Date du nom demandée par l'utilisateur. Renvoie (propositions, déjà à cette date, sans date dans le nom)."""
    l, deja, sans = [], 0, 0
    for f in fichiers:
        m = core.date_large(f.nom)
        if not m:
            sans += 1
        elif f.prise and not m.ecart(f.prise) and 'SECONDAIRE' not in f.anomalies:
            deja += 1
        elif f.prise and not m.ecart(f.prise):
            l.append(Proposition(f, CHOISIE, [PRISE]))      # même date : seule la seconde date est à réparer
        else:
            l.append(Proposition(f, CHOISIE, [NOM]))
    return l, deja, sans


def appliquer(retenues, garder=True, progression=None, stop=None):
    """`retenues` : [(Proposition, clé choisie)]. Renvoie (dates écrites, dates de fichier, renommés, erreurs)."""
    renommer, l = [], []
    for p, cle in retenues:
        f = p.fichier
        nom = p.nouveau_nom(cle)
        if nom:
            renommer.append((f, nom))
        f.manuelle = p.moment(cle)
        core.evaluer(f)
        l.append(f)
    internes = [f for f in l if f.ext in dates.ECRIVABLES]
    autres = [f for f in l if f.ext not in dates.ECRIVABLES]
    with core.Journal(f'Corrections de dates proposées pour {len(l)} fichier(s)') as j:
        a, b, erreurs = dates.appliquer(internes, True, True, garder, progression, stop, journal=j)
        # AVI, MKV, BMP… : seule la date du fichier peut être remise
        _, c, e = dates.appliquer(autres, False, True, garder, progression, stop, journal=j)
        erreurs += e
        n = 0
        if renommer and not (stop and stop()):
            for f, nom in renommer:
                f.nom_manuel = nom
            core.planifier([f for f, _ in renommer])
            for f, _ in renommer:
                f.nom_manuel, f.coche = '', bool(f.nouveau)
            n, e, _ = core.appliquer([f for f, _ in renommer], journal=j)
            erreurs += e
    for f in l:
        f.manuelle, f.coche = None, False
    return a, b + c, n, erreurs

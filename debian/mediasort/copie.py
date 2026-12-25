"""MediaSort - « Faire la sauvegarde » : copie les fichiers nouveaux ou modifiés vers un autre disque.

L'original n'est jamais modifié. Rien n'est effacé dans la sauvegarde : une version remplacée est mise de côté."""
import ctypes
import datetime as dt
import errno
import hashlib
import json
import os
import re
import shutil
import stat
from collections import namedtuple
from dataclasses import dataclass, field

from . import core
from .rassembler import cle, dedans

DOSSIER, ANCIENNES, MARQUE = 'Sauvegarde MediaSort', 'Anciennes versions', '.mediasort-sauvegarde.json'
PROVISOIRE = '.mediasort-copie-'
NOUVEAU, MODIFIE, DEPLACE = 'nouveau', 'modifie', 'deplace'
LOT_FICHIERS, LOT_OCTETS = 64, 256 << 20
BLOC = 1 << 20
_libc = ctypes.CDLL(None, use_errno=True)

# rel : place dans l'original ; vers : place dans la sauvegarde ; ancien : sa place actuelle, pour DEPLACE
Tache = namedtuple('Tache', 'genre rel vers taille ancien')


@dataclass
class Plan:
    source: str
    cible: str                                          # dossier de cette sauvegarde
    taches: list = field(default_factory=list)
    a_jour: int = 0
    disparus: list = field(default_factory=list)        # encore dans la sauvegarde, plus dans l'original
    ignores: list = field(default_factory=list)         # [(chemin, raison)] : non copiés
    disque: int = 0                                     # numéro du disque d'arrivée, pour voir s'il a été débranché
    adaptes: int = 0                                    # noms que le disque n'accepte pas tels quels
    interrompu: bool = False

    def poids(self):
        return sum(t.taille for t in self.taches if t.genre != DEPLACE)


def disques():
    """[(nom, chemin, octets libres)] des clés, cartes et disques externes branchés."""
    r = []
    with open('/proc/self/mounts', encoding='utf-8', errors='surrogateescape') as f:
        for ligne in f:
            _, p, _, options = ligne.split()[:4]
            p = re.sub(r'\\(\d{3})', lambda m: chr(int(m[1], 8)), p)     # l'espace y est écrit « \040 »
            if not p.startswith(('/media/', '/run/media/', '/mnt/')) or 'ro' in options.split(','):
                continue
            try:
                r.append((os.path.basename(p), p, shutil.disk_usage(p).free))
            except OSError:
                continue
    return r


def _marque(d):
    try:
        with open(os.path.join(d, MARQUE), encoding='utf-8') as f:
            m = json.load(f)
        return m if isinstance(m, dict) else {}
    except (OSError, ValueError):
        return {}


def cible(source, dest):
    """Dossier de la sauvegarde de `source` sur `dest`. Deux dossiers de même nom ne se mélangent pas."""
    source = os.path.realpath(source)
    base, k = os.path.basename(source) or 'Ordinateur', 1
    if os.path.basename(os.path.normpath(dest)) != DOSSIER:
        dest = os.path.join(dest, DOSSIER)
    while True:
        d = os.path.join(dest, base if k == 1 else f'{base} ({k})')
        if not os.path.lexists(d) or _marque(d).get('source') == source:
            return d
        k += 1


def derniere(d):
    """Date de la dernière sauvegarde complète, ou None."""
    try:
        return dt.datetime.fromisoformat(_marque(d)['date'])
    except (KeyError, ValueError, TypeError):
        return None


def refus(source, dest):
    s, d = os.path.realpath(source), os.path.realpath(dest)
    if not os.path.isdir(d):
        return 'Choisissez une clé, un disque ou un dossier existant.'
    if dedans(d, s) or dedans(s, os.path.join(d, DOSSIER)):
        return 'La sauvegarde ne peut pas être dans le dossier à sauvegarder. Choisissez un autre disque.'
    if not os.access(d, os.W_OK | os.X_OK):
        return 'Ce disque ne peut pas être modifié : il est protégé en écriture, ou il n’est pas à vous.'
    return ''


def meme_disque(source, dest):
    return os.stat(source).st_dev == os.stat(dest).st_dev


def _inventaire(racine, caches, ignores, stop, copie=False):
    """{chemin relatif: (taille, mtime_ns)}"""
    r, corbeille = {}, os.path.realpath(os.path.join(os.path.expanduser('~'), '.local/share/Trash'))
    inutiles = {os.path.realpath(os.path.join(os.path.expanduser('~'), '.cache')), corbeille, os.path.realpath(core.DONNEES)}
    for d, sous, noms in os.walk(racine, onerror=lambda e: ignores.append((e.filename, e.strerror))):
        if stop and stop():
            return r
        garde = []
        for s in sorted(sous):
            p = os.path.join(d, s)
            if os.path.islink(p):
                if not copie:
                    ignores.append((p, 'lien vers un autre dossier'))
            elif copie and d == racine and s == ANCIENNES:
                continue
            elif copie or (caches or not s.startswith('.')) and p not in inutiles and not s.startswith('.Trash-'):
                garde.append(s)
        sous[:] = garde
        for n in noms:
            p = os.path.join(d, n)
            if n.startswith(PROVISOIRE) or n.startswith(MARQUE) and d == racine:
                continue
            if not copie and n.startswith('.') and not caches:
                continue
            try:
                st = os.lstat(p)
            except OSError as e:
                ignores.append((p, e.strerror))
                continue
            if stat.S_ISREG(st.st_mode):
                r[os.path.relpath(p, racine)] = (st.st_size, st.st_mtime_ns)
            elif not copie:
                ignores.append((p, 'lien ou fichier spécial'))
    return r


def _meme_date(a, b):
    return abs(a - b) <= 2 * 10**9          # les cartes et clés FAT arrondissent à deux secondes


def _refuse_signes(d):
    """Vrai si ce disque (FAT, exFAT, NTFS) n'accepte pas « : » ou « ? » dans un nom."""
    p = os.path.join(d, PROVISOIRE + 'a:b?')
    try:
        with open(p, 'w'):
            pass
        os.remove(p)
        return False
    except OSError:
        return True


def nom_accepte(rel):
    """Même chemin, avec « _ » à la place de ce que FAT, exFAT et NTFS refusent."""
    return os.sep.join(re.sub(r'[ .]$', '_', re.sub(r'[<>:"\\|?*\x00-\x1f]', '_', x)) for x in rel.split(os.sep))


def _confond_majuscules(d):
    """Vrai si ce disque prend « a » et « A » pour le même fichier."""
    p = os.path.join(d, f'{PROVISOIRE}casse')
    try:
        with open(p, 'w'):
            pass
        return os.path.lexists(os.path.join(d, PROVISOIRE + 'CASSE'))
    except OSError:
        return False
    finally:
        if os.path.lexists(p):
            os.remove(p)


def analyser(source, dest, caches=True, tout_relire=False, progression=None, stop=None):
    """Compare l'original et la sauvegarde. Ne modifie rien (sauf un essai de nom, aussitôt retiré)."""
    source = os.path.realpath(source)
    plan = Plan(source, cible(source, dest), disque=os.stat(dest).st_dev)
    if progression:
        progression('Liste des fichiers', 0, 0)
    a = _inventaire(source, caches, plan.ignores, stop)
    b = _inventaire(plan.cible, True, plan.ignores, stop, copie=True) if os.path.isdir(plan.cible) else {}
    casse, adapter = _confond_majuscules(dest), _refuse_signes(dest)
    vers = {rel: nom_accepte(rel) if adapter else rel for rel in a}
    for rel, v in vers.items():
        tete, *suite = v.split(os.sep)
        if suite and cle(tete) == cle(ANCIENNES):       # nom réservé dans la sauvegarde
            vers[rel] = os.sep.join([f'{tete} (original)', *suite])
    plan.adaptes = sum(x != y for x, y in vers.items())
    if casse:
        deja = {cle(rel): rel for rel in b}             # seule la casse a changé : c'est le même fichier
        vers = {rel: deja.get(cle(v), v) for rel, v in vers.items()}
    if casse or plan.adaptes:
        vus = {}
        for rel in sorted(a, key=lambda r: (vers[r] != r, r)):
            k = cle(vers[rel]) if casse else vers[rel]
            if k in vus:
                plan.ignores.append((os.path.join(source, rel), f'ce disque le confond avec « {os.path.basename(vus[k])} » : '
                                                                'renommez l’un des deux'))
                del a[rel]
            else:
                vus[k] = rel
    presents = {vers[rel] for rel in a}
    absents = {rel: v for rel, v in b.items() if rel not in presents}
    par_taille = {}
    for rel, (t, m) in absents.items():
        par_taille.setdefault(t, []).append((rel, m))
    try:
        for i, (rel, (t, m)) in enumerate(sorted(a.items())):
            if stop and stop():
                raise InterruptedError
            if progression and i % 50 == 0:
                progression('Comparaison avec la sauvegarde', i, len(a))
            v = b.get(vers[rel])
            p, q = os.path.join(source, rel), os.path.join(plan.cible, vers[rel])
            try:
                if v and v[0] == t:
                    if _meme_date(v[1], m) and not tout_relire:
                        plan.a_jour += 1
                        continue
                    if tout_relire:
                        core.oublier_cache(q)
                    if core.empreinte(p, stop) == core.empreinte(q, stop):
                        plan.a_jour += 1
                        continue
                elif not v and t:
                    # rangé ou renommé depuis : la copie change de place au lieu d'être refaite
                    ancien = next((x for x in par_taille.get(t, ()) if _meme_date(x[1], m)
                                   and core.empreinte(p, stop) == core.empreinte(os.path.join(plan.cible, x[0]), stop)), None)
                    if ancien:
                        par_taille[t].remove(ancien)
                        del absents[ancien[0]]
                        plan.taches.append(Tache(DEPLACE, rel, vers[rel], t, ancien[0]))
                        continue
            except InterruptedError:
                raise
            except OSError:
                pass                        # illisible d'un côté : la copie dira pourquoi
            plan.taches.append(Tache(MODIFIE if v else NOUVEAU, rel, vers[rel], t, ''))
    except InterruptedError:
        plan.interrompu = True
    plan.disparus = sorted(absents)
    return plan


def _en_clair(e):
    return {errno.EFBIG: 'trop gros pour ce format de clé ou de carte (4 Go au plus)',
            errno.EINVAL: 'nom refusé par ce disque, à cause d’un signe comme « : » ou « ? »',
            errno.ENAMETOOLONG: 'nom trop long pour ce disque'}.get(e.errno) or e.strerror or str(e)


def _vider_vers_disque(d):
    fd = os.open(d, os.O_RDONLY)
    try:
        if not hasattr(_libc, 'syncfs') or _libc.syncfs(fd):
            os.sync()
    finally:
        os.close(fd)


def _oter(tmp):
    try:
        os.remove(tmp)
    except OSError:                 # déjà renommé, ou disque débranché : repris par nettoyer()
        pass


class _Copieur:
    def __init__(self, plan, progression, stop):
        self.p, self.progression, self.stop = plan, progression, stop
        self.jour = dt.datetime.now().strftime('%Y-%m-%d %Hh%M')
        self.ok, self.versions, self.erreurs, self.fait, self.n = 0, 0, [], 0, 0
        self.total = max(1, plan.poids())
        self.cree = set()

    def avancer(self, octets=0):
        self.fait += octets
        if self.progression:
            self.progression('Sauvegarde (Mo)', min(self.fait, self.total) // 1000000, max(1, self.total // 1000000))

    def archiver(self, rel):
        """Met de côté ce qui occupe cette place dans la sauvegarde."""
        q, k = os.path.join(self.p.cible, rel), 1
        base = os.path.join(self.p.cible, ANCIENNES, self.jour)
        while os.path.lexists(os.path.join(base, rel)):
            k += 1
            base = os.path.join(self.p.cible, ANCIENNES, f'{self.jour} ({k})')
        os.makedirs(os.path.dirname(os.path.join(base, rel)), exist_ok=True)
        core.renommer_sans_ecraser(q, os.path.join(base, rel))
        self.versions += 1

    def dossier(self, rel):
        """Crée les dossiers d'arrivée. Un ancien fichier qui porte le nom d'un dossier est mis de côté."""
        d = os.path.dirname(rel)
        if d in self.cree:
            return
        x = ''
        for m in d.split(os.sep) if d else ():
            x = os.path.join(x, m)
            q = os.path.join(self.p.cible, x)
            if os.path.lexists(q) and (os.path.islink(q) or not os.path.isdir(q)):
                self.archiver(x)
            os.makedirs(q, exist_ok=True)
        self.cree.add(d)

    def copier(self, t):
        """Écrit la copie sous un nom provisoire. Renvoie (provisoire, empreinte de l'original, état)."""
        src = os.path.join(self.p.source, t.rel)
        self.dossier(t.vers)
        self.n += 1
        tmp = os.path.join(os.path.dirname(os.path.join(self.p.cible, t.vers)), f'{PROVISOIRE}{os.getpid()}-{self.n}')
        h = hashlib.sha256()
        try:
            with open(src, 'rb') as a, open(tmp, 'xb') as b:
                st = os.fstat(a.fileno())
                for bloc in iter(lambda: a.read(BLOC), b''):
                    if self.stop and self.stop():
                        raise InterruptedError
                    h.update(bloc)
                    b.write(bloc)
                    self.avancer(len(bloc))
            core.copier_attributs(src, tmp)
        except BaseException:
            _oter(tmp)
            raise
        return tmp, h.hexdigest(), (st.st_size, st.st_mtime_ns)

    def finir(self, lot):
        """Relit chaque copie sur le disque, puis lui donne son vrai nom."""
        if not lot:
            return
        try:
            _vider_vers_disque(self.p.cible)
            for t, tmp, h, etat in lot:
                src, q = os.path.join(self.p.source, t.rel), os.path.join(self.p.cible, t.vers)
                try:
                    core.oublier_cache(tmp)
                    if core.empreinte(tmp) != h:
                        raise OSError(errno.EIO, 'la copie relue est différente de l’original : disque peut-être abîmé')
                    st = os.stat(src)
                    if (st.st_size, st.st_mtime_ns) != etat:
                        raise OSError(errno.EBUSY, 'modifié pendant la copie, à refaire')
                    if os.path.lexists(q):
                        self.archiver(t.vers)
                    core.renommer_sans_ecraser(tmp, q)
                    self.ok += 1
                except OSError as e:
                    self.erreurs.append(f'{t.rel} : {_en_clair(e)}')
        except OSError as e:
            self.erreurs.append(f'Écriture sur le disque : {_en_clair(e)}')
        finally:
            for _, tmp, _, _ in lot:
                _oter(tmp)

    def deplacer(self, t):
        self.dossier(t.vers)
        if os.path.lexists(os.path.join(self.p.cible, t.vers)):
            self.archiver(t.vers)
        core.renommer_sans_ecraser(os.path.join(self.p.cible, t.ancien), os.path.join(self.p.cible, t.vers))
        self.ok += 1

    def tout(self):
        lot, octets = [], 0
        for t in sorted(self.p.taches, key=lambda t: t.genre != DEPLACE):
            if self.stop and self.stop():
                break
            if not os.path.isdir(self.p.cible):
                self.erreurs.append('Arrêt : le disque de sauvegarde a disparu. Rebranchez-le, puis recommencez.')
                return False
            try:
                if t.genre == DEPLACE:
                    try:
                        self.deplacer(t)
                        continue
                    except FileNotFoundError:           # la copie n'y est plus : elle est refaite
                        pass
                lot.append((t, *self.copier(t)))
                octets += t.taille
            except InterruptedError:
                break
            except OSError as e:
                self.erreurs.append(f'{t.rel} : {_en_clair(e)}')
                if e.errno in (errno.ENOSPC, errno.EDQUOT, errno.EROFS):
                    self.erreurs.append('Arrêt : le disque de sauvegarde est plein ou protégé.')
                    self.finir(lot)
                    return False
            if len(lot) >= LOT_FICHIERS or octets >= LOT_OCTETS:
                self.finir(lot)
                lot, octets = [], 0
        else:
            self.finir(lot)
            return not self.erreurs
        self.finir(lot)
        return False


def nettoyer(d):
    """Retire les copies restées inachevées après une coupure."""
    for x, _, noms in os.walk(d):
        for n in noms:
            if n.startswith(PROVISOIRE):
                try:
                    os.remove(os.path.join(x, n))
                except OSError:
                    pass


def _marquer(plan, complete):
    m = _marque(plan.cible)
    m['source'] = plan.source
    if complete:
        m['date'] = dt.datetime.now().isoformat(timespec='seconds')
    p = os.path.join(plan.cible, MARQUE)
    with open(p + '.tmp', 'w', encoding='utf-8') as f:
        json.dump(m, f, ensure_ascii=True)
        f.flush()
        os.fsync(f.fileno())
    os.replace(p + '.tmp', p)


def sauvegarder(plan, progression=None, stop=None):
    """Renvoie (copies faites, anciennes versions gardées, erreurs, sauvegarde complète ?)."""
    dest = os.path.dirname(plan.cible)
    if os.path.basename(dest) == DOSSIER and not os.path.isdir(dest):
        dest = os.path.dirname(dest)
    if not os.path.isdir(dest) or os.stat(dest).st_dev != plan.disque:
        raise OSError(errno.ENODEV, 'le disque de sauvegarde a été débranché. Rebranchez-le, puis recommencez')
    os.makedirs(plan.cible, exist_ok=True)
    _marquer(plan, False)
    nettoyer(plan.cible)
    c = _Copieur(plan, progression, stop)
    complete = c.tout() and not plan.interrompu
    if complete:
        try:
            _vider_vers_disque(plan.cible)
            _marquer(plan, True)
        except OSError as e:
            c.erreurs.append(f'Fin de la sauvegarde : {_en_clair(e)}')
            complete = False
    return c.ok, c.versions, c.erreurs, complete

"""MediaSort - recherche de doublons, corbeille et suppression.

Identiques : contenu vérifié en entier (SHA-256), quels que soient le nom et le type de fichier.
Semblables : photos visuellement très proches (réduites, recompressées, rafales). À vérifier à l'œil.
"""
import hashlib
import os
import re
from collections import defaultdict
from dataclasses import dataclass, field

from PyQt5.QtCore import QFile, QSize, Qt, QThread, QUrl, pyqtSignal
from PyQt5.QtGui import QBrush, QColor, QDesktopServices, QImage, QImageReader
from PyQt5.QtWidgets import (QCheckBox, QComboBox, QDialog, QHBoxLayout, QLabel, QMessageBox, QProgressBar, QPushButton,
                             QSplitter, QTreeWidget, QTreeWidgetItem, QVBoxLayout, QWidget)

from . import abimes, core

try:
    from PIL import Image, ImageFilter, ImageStat
    Image.MAX_IMAGE_PIXELS = None
except ImportError:
    Image = None

SEUIL = 12          # bits différents sur 256
SEUIL_RAFALE = 72   # même scène, mais le sujet bouge (deux photos sans rapport : environ 128)
ECART_RAFALE = 10   # secondes entre deux photos d'une rafale

TYPES = {
    'Photos': core.PHOTOS,
    'Vidéos': core.VIDEOS,
    'Musique et sons': {'.mp3', '.m4a', '.flac', '.ogg', '.opus', '.wav', '.wma', '.aac', '.aiff', '.mid', '.amr'},
    'Documents': {'.pdf', '.doc', '.docx', '.odt', '.rtf', '.txt', '.md', '.xls', '.xlsx', '.ods', '.csv', '.ppt',
                  '.pptx', '.odp', '.epub', '.mobi', '.djvu', '.pages', '.numbers', '.eml'},
    'Archives': {'.zip', '.rar', '.7z', '.tar', '.gz', '.tgz', '.bz2', '.xz', '.zst', '.iso', '.img', '.deb', '.rpm',
                 '.dmg', '.apk'},
}
AUTRES = 'Autres fichiers'
_PAR_EXT = {e: t for t, l in TYPES.items() for e in l}


def type_de(p):
    return _PAR_EXT.get(os.path.splitext(p)[1].lower(), AUTRES)


@dataclass
class Groupe:
    genre: str      # 'identiques' ou 'semblables'
    chemins: list   # le premier est celui qu'il est proposé de garder
    raison: str = ''
    details: dict = field(default_factory=dict)     # chemin -> (pixels, netteté)
    abimes: set = field(default_factory=set)        # photos à ne jamais proposer


def _empreinte(p, partiel, stop=None):
    h, t = hashlib.sha256(), os.path.getsize(p)
    with open(p, 'rb') as f:
        if partiel:
            for pos in (0, t // 2, max(0, t - 65536)):
                f.seek(pos)
                h.update(f.read(65536))
        else:
            for bloc in iter(lambda: f.read(1 << 20), b''):
                if stop and stop():
                    raise InterruptedError
                h.update(bloc)
    return h.digest()


RE_MARQUE = re.compile(r'\(\d+\)|copie|copy|sync-conflict|-\d$', re.I)


def ordre_garder(p):
    """Garder de préférence un nom sans marque de copie, puis un fichier rangé dans un sous-dossier."""
    try:
        m = os.stat(p).st_mtime
    except OSError:
        m = 0
    return bool(RE_MARQUE.search(os.path.splitext(os.path.basename(p))[0])), -p.count(os.sep), m, p


def identiques(chemins, progression=None, stop=None):
    par_taille, vus = defaultdict(list), set()
    for p in chemins:
        try:
            s = os.stat(p)
        except OSError:
            continue
        if s.st_size and (s.st_dev, s.st_ino) not in vus:   # deux liens vers le même fichier : pas un doublon
            vus.add((s.st_dev, s.st_ino))
            par_taille[s.st_size].append(p)
    lots = [l for l in par_taille.values() if len(l) > 1]
    for partiel in (True, False):
        suite, total, n = [], sum(map(len, lots)), 0
        for l in lots:
            d = defaultdict(list)
            for p in l:
                if stop and stop():
                    return []
                try:
                    d[_empreinte(p, partiel, stop)].append(p)
                except InterruptedError:
                    return []
                except OSError:
                    pass
                n += 1
                if progression:
                    progression('Comparaison du contenu', n, total)
            suite += [x for x in d.values() if len(x) > 1]
        lots = suite
    # les groupes qui libèrent le plus de place d'abord
    g = [Groupe('identiques', sorted(l, key=ordre_garder)) for l in lots]
    return sorted(g, key=lambda g: (-gain(g), g.chemins[0]))


def gain(g):
    try:
        return os.path.getsize(g.chemins[0]) * (len(g.chemins) - 1)
    except OSError:
        return 0


def signature(p):
    """(empreinte visuelle de 256 bits, nombre de pixels, proportions) ou None."""
    r = QImageReader(p)
    r.setAutoTransform(True)
    t = r.size()
    if t.isValid() and max(t.width(), t.height()) > 400:
        r.setScaledSize(t.scaled(QSize(256, 256), Qt.KeepAspectRatio))
    im = r.read()
    if im.isNull():
        return None
    ratio = im.width() / im.height()
    im = im.convertToFormat(QImage.Format_Grayscale8).scaled(17, 16, Qt.IgnoreAspectRatio, Qt.SmoothTransformation)
    im = im.convertToFormat(QImage.Format_RGB32)
    g = [[im.pixel(x, y) & 255 for x in range(17)] for y in range(16)]
    plat = [v for l in g for v in l]
    if max(plat) - min(plat) < 24:
        return None                 # image presque unie : comparaison sans valeur
    bits = 0
    for l in g:
        for a, b in zip(l, l[1:]):
            bits = bits << 1 | (a > b)
    return bits, (t.width() * t.height() if t.isValid() else 0), ratio


def nettete(p):
    """Variance du laplacien sur l'image ramenée à une même taille. 0 si inconnue."""
    if Image is None:
        return 0.0
    try:
        with Image.open(p) as im:
            im.draft('L', (1024, 1024))
            im = im.convert('L')
            im.thumbnail((1024, 1024), Image.BILINEAR)
            im = im.filter(ImageFilter.Kernel((3, 3), (0, 1, 0, 1, -4, 1, 0, 1, 0), 1, 128))
            l, h = im.size
            return ImageStat.Stat(im.crop((1, 1, l - 1, h - 1))).var[0]
    except Exception:                   # Pillow lève des erreurs très variées sur un fichier abîmé
        return 0.0


def proposer(chemins, pixels=None):
    """Classe des photos semblables : la meilleure d'abord. Renvoie un Groupe."""
    d = {}
    for p in chemins:
        t = QImageReader(p).size()
        d[p] = (pixels or {}).get(p) or (t.width() * t.height() if t.isValid() else 0), nettete(p)
    # le brouillage crée de faux contours : une photo abîmée paraîtrait la plus nette
    abimees = {p for p in chemins if abimes.verifier(p)[0] in (abimes.ABIME, abimes.DOUTE)}
    saines = [p for p in chemins if p not in abimees] or chemins
    grandes = [p for p in saines if d[p][0] >= 0.9 * max(d[x][0] for x in saines)]
    nette = max(d[p][1] for p in grandes)
    finales = [p for p in grandes if d[p][1] >= 0.9 * nette]
    choix = max(finales, key=lambda p: (os.path.getsize(p) if os.path.exists(p) else 0, p))
    if len(abimees) == len(chemins):
        raison = 'mais toutes sont abîmées'
    elif len(saines) == 1:
        raison = 'la seule en bon état'
    elif len(grandes) < len(saines) and len(grandes) == 1:
        raison = 'la plus grande'
    elif len(finales) < len(grandes):
        raison = 'la plus nette' if len(finales) == 1 else 'nette et peu compressée'
    else:
        raison = 'la moins compressée'
    reste = sorted((p for p in chemins if p != choix), key=lambda p: (p in abimees, -d[p][0], -d[p][1], p))
    return Groupe('semblables', [choix] + reste, raison, d, abimees)


def rafales(sig, progression=None, stop=None):
    """Paires de photos prises par le même appareil à quelques secondes d'écart, et montrant la même scène."""
    par_appareil, chemins, vues = defaultdict(list), [s[2] for s in sig], {s[2]: s for s in sig}
    for i in range(0, len(chemins), 100):
        if stop and stop():
            return []
        lot = chemins[i:i + 100]
        meta = core.lire_exif(lot)
        for p in lot:
            x = meta.get(p, {})
            d = core.lire_date_exif(x.get('DateTimeOriginal') or x.get('CreateDate'))
            if d:
                par_appareil[os.path.dirname(p), x.get('Make'), x.get('Model')].append((d, p))
        if progression:
            progression('Recherche des rafales', min(i + 100, len(chemins)), len(chemins))
    paires = []
    for l in par_appareil.values():
        l.sort()
        for (d1, p), (d2, q) in zip(l, l[1:]):
            a, b = vues[p], vues[q]
            if ((d2 - d1).total_seconds() <= ECART_RAFALE and abs(a[4] - b[4]) < 0.04
                    and bin(a[3] ^ b[3]).count('1') <= SEUIL_RAFALE):
                paires.append((p, q))
    return paires


def reunir(groupes, paires):
    """Fusionne les groupes reliés par une paire."""
    chef = {p: p for g in groupes for p in g}

    def tete(p):
        while chef[p] != p:
            chef[p] = chef[chef[p]]
            p = chef[p]
        return p
    for a, b in [(g[0], p) for g in groupes for p in g[1:]] + paires:
        chef[tete(b)] = tete(a)
    res = defaultdict(list)
    for g in groupes:
        for p in g:
            res[tete(p)].append(p)
    return list(res.values())


def semblables(chemins, deja=(), progression=None, stop=None):
    """Regroupe les photos proches. Chaque photo est comparée à la meilleure version du groupe."""
    exclus = {p for g in deja for p in g.chemins[1:]}
    photos = [p for p in chemins if os.path.splitext(p)[1].lower() in core.PHOTOS and p not in exclus]
    sig = []
    for i, p in enumerate(photos):
        if stop and stop():
            return []
        s = signature(p)
        if s:
            try:
                sig.append((s[1], os.path.getsize(p), p, s[0], s[2]))
            except OSError:
                pass
        if progression:
            progression('Comparaison des images', i + 1, len(photos))
    sig.sort(key=lambda s: (-s[0], -s[1], s[2]))
    groupes = []
    for i, (_, _, p, bits, ratio) in enumerate(sig):
        if stop and i % 50 == 0 and stop():
            return []
        for ref, r, l in groupes:
            if abs(r - ratio) < 0.04 and bin(ref ^ bits).count('1') <= SEUIL:
                l.append(p)
                break
        else:
            groupes.append((bits, ratio, [p]))
    pixels = {s[2]: s[0] for s in sig}
    tous = reunir([l for _, _, l in groupes], rafales(sig, progression, stop))
    l = [l for l in tous if len(l) > 1]
    res = []
    for i, x in enumerate(l):
        if stop and stop():
            return []
        res.append(proposer(x, pixels))
        if progression:
            progression('Choix de la meilleure photo', i + 1, len(l))
    return res


# ---------------------------------------------------------------- retirer des fichiers


def corbeille(p):
    """Déplace dans la corbeille. Ne supprime jamais à la place."""
    r = QFile.moveToTrash(p)
    if not (r[0] if isinstance(r, tuple) else r) or os.path.lexists(p):
        raise OSError(0, 'corbeille indisponible sur ce disque, fichier laissé en place')


def retirer(p, definitif):
    if os.path.isdir(p) and not os.path.islink(p):
        raise OSError(0, "c'est un dossier, laissé en place")
    os.remove(p) if definitif else corbeille(p)


def taille(n):
    for u in ('o', 'Ko', 'Mo'):
        if n < 1000:
            return f'{n:.0f} {u}'
        n /= 1000
    return f'{n:.1f} Go'.replace('.', ',')


def poids(chemins):
    return sum(os.path.getsize(p) for p in chemins if os.path.exists(p))


class ConfirmerSuppression(QMessageBox):
    """Le bouton de suppression reste inactif tant que la case n'est pas cochée."""

    def __init__(self, chemins, parent=None):
        super().__init__(QMessageBox.Warning, 'Supprimer définitivement',
                         f'<b>Supprimer définitivement {len(chemins)} fichier(s) ({taille(poids(chemins))}) ?</b>',
                         parent=parent)
        self.setInformativeText('Ces fichiers ne passeront pas par la corbeille. Ni Ctrl+Z ni la corbeille '
                                'ne pourront les récupérer.')
        self.setDetailedText('\n'.join(chemins))
        self.case = QCheckBox('Je comprends que ces fichiers seront perdus')
        self.setCheckBox(self.case)
        self.oui = self.addButton('Supprimer définitivement', QMessageBox.DestructiveRole)
        self.non = self.addButton('Ne rien faire', QMessageBox.RejectRole)
        self.setDefaultButton(self.non)
        self.setEscapeButton(self.non)
        self.oui.setEnabled(False)
        self.case.toggled.connect(self.oui.setEnabled)

    def demander(self):
        self.exec_()
        return self.clickedButton() is self.oui and self.case.isChecked()


def demander_retrait(parent, chemins, definitif, confirmer):
    if definitif:
        return ConfirmerSuppression(chemins, parent).demander()
    return confirmer(parent, 'Corbeille', f'Mettre {len(chemins)} fichier(s) à la corbeille '
                     f'({taille(poids(chemins))}) ?\n\nVous pourrez les restaurer tant que la corbeille '
                     "n'est pas vidée.", 'Mettre à la corbeille')


def signaler(parent, err):
    if err:
        m = QMessageBox(QMessageBox.Warning, 'Certains fichiers sont restés en place',
                        f"{len(err)} fichier(s) n'ont pas été retirés.", parent=parent)
        m.setDetailedText('\n'.join(err))
        m.exec_()


# ---------------------------------------------------------------- fenêtre


class Recherche(QThread):
    avance = pyqtSignal(str, int, int)
    fini = pyqtSignal(list, str)

    def __init__(self, racine, images, genre, parent):
        super().__init__(parent)
        self.racine, self.images, self.genre = racine, images, genre

    def run(self):
        try:
            stop = self.isInterruptionRequested
            c = core.lister(self.racine, True, stop)
            if self.genre:
                c = [p for p in c if type_de(p) == self.genre]
            g = identiques(c, self.avance.emit, stop)
            if self.images:
                g += semblables(c, g, self.avance.emit, stop)
            self.fini.emit(g, '')
        except Exception as e:      # montré à l'utilisateur
            self.fini.emit([], str(e))


class Doublons(QDialog):
    def __init__(self, racine, apercu, confirmer, parent=None, groupes=None):
        super().__init__(parent)
        self.setWindowTitle('Doublons')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1150, 720)
        self.racine, self.confirmer, self.fil, self.modifie, self.arrete = racine, confirmer, None, False, False
        self.prets = groupes            # résultat déjà connu, venu du bilan
        t = QLabel(f'Recherche dans {racine} et tous ses sous-dossiers, sauf les fichiers cachés et les fichiers vides.')
        t.setTextFormat(Qt.PlainText)
        t.setWordWrap(True)
        self.images = QCheckBox('Chercher aussi les photos semblables (réduites, recompressées, rafales) : plus long')
        self.genre = QComboBox()
        self.genre.addItem('Tous les types de fichiers', '')
        for g in (*TYPES, AUTRES):
            self.genre.addItem(g, g)
        self.genre.currentIndexChanged.connect(
            lambda *_: self.images.setEnabled(self.genre.currentData() in ('', 'Photos')))
        self.b_go = QPushButton('Chercher')
        self.b_go.clicked.connect(self.chercher)
        self.arbre = QTreeWidget()
        self.arbre.setHeaderLabels(['Fichier', 'Dossier', 'Type', 'Taille', 'Image', 'Modifié le'])
        for c, w in enumerate((320, 200, 110, 80, 100, 130)):
            self.arbre.setColumnWidth(c, w)
        self.arbre.itemChanged.connect(self.coche)
        self.arbre.currentItemChanged.connect(self.montrer)
        self.arbre.setExpandsOnDoubleClick(False)
        self.arbre.itemDoubleClicked.connect(lambda x, _: x.parent() and QDesktopServices.openUrl(
            QUrl.fromLocalFile(x.data(0, Qt.UserRole))))
        self.a1, self.a2 = apercu(), apercu()
        self.l1, self.l2 = QLabel(), QLabel()
        for l in (self.l1, self.l2):
            l.setWordWrap(True)
        d = QWidget()
        ld = QVBoxLayout(d)
        for w, s in ((self.l1, 0), (self.a1, 1), (self.l2, 0), (self.a2, 1)):
            ld.addWidget(w, s)
        sp = QSplitter()
        sp.addWidget(self.arbre)
        sp.addWidget(d)
        sp.setSizes([830, 320])
        sp.setStretchFactor(0, 1)
        self.b_tout = QPushButton('Cocher les copies identiques')
        self.b_tout.setToolTip('Coche les copies de photos, vidéos, sons, documents et archives.\n'
                               'Les « autres fichiers » (programmes, réglages…) ne sont jamais cochés d’office :\n'
                               'un logiciel peut avoir besoin de chacune de ses copies.')
        self.b_tout.clicked.connect(lambda: self.tout(True))
        self.b_comparer = QPushButton('Comparer côte à côte…')
        self.b_comparer.setToolTip('Voir en grand les photos du groupe et choisir celle à garder')
        self.b_comparer.setAutoDefault(False)
        self.b_comparer.clicked.connect(self.comparer)
        b0 = QPushButton('Tout décocher')
        b0.clicked.connect(lambda: self.tout(False))
        self.b_suppr = QPushButton('Supprimer définitivement…')
        self.b_suppr.clicked.connect(lambda: self.retirer(True))
        self.b_jeter = QPushButton()
        self.b_jeter.setObjectName('principal')
        self.b_jeter.clicked.connect(lambda: self.retirer(False))
        for b in (self.b_go, self.b_tout, b0, self.b_suppr, self.b_jeter):
            b.setAutoDefault(False)
        self.etat = QLabel('Cliquez sur Chercher. Une version de chaque groupe est toujours conservée.')
        self.etat.setWordWrap(True)
        self.barre = QProgressBar()
        self.barre.hide()
        h, b = QHBoxLayout(), QHBoxLayout()
        h.addWidget(self.genre)
        h.addWidget(self.images, 1)
        h.addWidget(self.b_go)
        b.addWidget(self.b_tout)
        b.addWidget(b0)
        b.addWidget(self.b_comparer)
        b.addStretch(1)
        b.addWidget(self.b_suppr)
        b.addWidget(self.b_jeter)
        l = QVBoxLayout(self)
        l.addWidget(t)
        l.addLayout(h)
        l.addWidget(sp, 1)
        l.addWidget(self.etat)
        l.addWidget(self.barre)
        l.addLayout(b)
        self.compter()
        if groupes is not None:
            self.presenter(groupes)

    def chercher(self):
        if self.fil:
            self.fil.requestInterruption()
            self.arrete = True              # Qt oublie la demande dès que le fil est terminé
            self.b_go.setEnabled(False)
            return
        self.arrete = False
        self.arbre.clear()
        self.compter()
        self.b_go.setText('Arrêter')
        self.barre.setRange(0, 0)
        self.barre.show()
        self.etat.setText('Recherche en cours…')
        self.fil = Recherche(self.racine, self.images.isChecked() and self.images.isEnabled(),
                             self.genre.currentData(), self)
        self.fil.avance.connect(self.avancer)
        self.fil.fini.connect(self.fini)
        self.fil.start()

    def avancer(self, t, n, total):
        self.barre.setRange(0, total)
        self.barre.setValue(n)
        self.etat.setText(f'{t} : {n} / {total}')

    def fini(self, groupes, erreur):
        arret = self.arrete
        self.fil.wait()
        self.fil = None
        self.barre.hide()
        self.b_go.setText('Chercher')
        self.b_go.setEnabled(True)
        if erreur:
            QMessageBox.critical(self, 'La recherche a échoué', erreur)
        self.presenter(groupes, arret)

    def presenter(self, groupes, arret=False):
        self.remplir(groupes)
        gi = [g for g in groupes if g.genre == 'identiques']
        n = sum(len(g.chemins) - 1 for g in gi)
        t = (f'{n} copie(s) identique(s), soit {taille(sum(poids(g.chemins[1:]) for g in gi))} à libérer.'
             if n else 'Aucune copie identique.')
        if len(groupes) > len(gi):
            t += f" {len(groupes) - len(gi)} groupe(s) de photos semblables : cliquez sur « Comparer côte à côte »."
        if any(type_de(g.chemins[0]) == AUTRES for g in gi):
            t += ' Les « autres fichiers » sont à cocher un par un : un logiciel peut en avoir besoin.'
        self.etat.setText('Recherche interrompue.' if arret else t)

    def remplir(self, groupes):
        self.arbre.blockSignals(True)
        self.arbre.clear()
        for g in groupes:
            ident = g.genre == 'identiques'
            haut = QTreeWidgetItem([f'{"Identiques" if ident else "Semblables, à vérifier"} : '
                                    f'{len(g.chemins)} fichiers'
                                    + (f', {taille(gain(g))} à libérer' if ident else '')])
            haut.setData(0, Qt.UserRole, g)
            for c in range(6):
                haut.setBackground(c, QBrush(QColor(70, 140, 90, 45) if ident else QColor(230, 160, 40, 45)))
            self.arbre.addTopLevelItem(haut)
            for i, p in enumerate(g.chemins):
                try:
                    s = os.stat(p)
                except OSError:
                    continue
                d = QImageReader(p).size() if os.path.splitext(p)[1].lower() in core.PHOTOS else QSize()
                rel = os.path.relpath(os.path.dirname(p), self.racine)
                x = QTreeWidgetItem([os.path.basename(p) + ('' if i else f'   (proposée : {g.raison})' if g.raison else '   (proposé à garder)')
                                     + ('   Fichier abîmé' if p in g.abimes else ''),
                                     '' if rel == '.' else rel, type_de(p), taille(s.st_size),
                                     f'{d.width()} × {d.height()}' if d.isValid() else '',
                                     core.dt.datetime.fromtimestamp(s.st_mtime).strftime('%d/%m/%Y %H:%M')])
                x.setData(0, Qt.UserRole, p)
                x.setToolTip(0, p)
                x.setFlags(x.flags() | Qt.ItemIsUserCheckable)
                x.setCheckState(0, Qt.Unchecked)
                haut.addChild(x)
        self.arbre.expandAll()
        self.arbre.blockSignals(False)
        self.compter()

    def groupes(self):
        return [self.arbre.topLevelItem(i) for i in range(self.arbre.topLevelItemCount())]

    @staticmethod
    def enfants(h):
        return [h.child(i) for i in range(h.childCount())]

    def coches(self):
        return [x for h in self.groupes() for x in self.enfants(h) if x.checkState(0) == Qt.Checked]

    def coche(self, x, col):
        h = x.parent()
        if h and x.checkState(0) == Qt.Checked and all(e.checkState(0) == Qt.Checked for e in self.enfants(h)):
            x.setCheckState(0, Qt.Unchecked)
            self.etat.setText('Impossible de tout cocher : une version de chaque groupe est toujours conservée. '
                              "Décochez d'abord celle que vous voulez garder.")
        self.compter()

    def tout(self, v):
        self.arbre.blockSignals(True)
        for h in self.groupes():
            g = h.data(0, Qt.UserRole)
            ident = g.genre == 'identiques' and not any(type_de(p) == AUTRES for p in g.chemins)
            for i, x in enumerate(self.enfants(h)):
                if ident or not v:
                    x.setCheckState(0, Qt.Checked if v and i else Qt.Unchecked)
        self.arbre.blockSignals(False)
        self.compter()

    def compter(self):
        n = len(self.coches())
        self.b_jeter.setText(f'Mettre à la corbeille ({n})' if n else 'Mettre à la corbeille')
        self.b_jeter.setEnabled(n > 0)
        self.b_suppr.setEnabled(n > 0)
        self.b_comparer.setEnabled(any(h.data(0, Qt.UserRole).genre == 'semblables' for h in self.groupes()))

    def montrer(self, x, *_):
        e = self.enfants(x.parent() or x) if x else []
        if not e:
            return
        s = x if x.parent() else e[-1]
        autre = e[0] if s is not e[0] else e[-1]
        for i, a, l, t in ((s, self.a1, self.l1, 'Sélectionné'), (autre, self.a2, self.l2, 'À comparer avec')):
            p = i.data(0, Qt.UserRole)
            a.montrer(p)
            l.setText(f'{t} : {os.path.basename(p)}')

    def comparer(self):
        """Passe en revue les groupes de photos semblables, à partir de celui qui est sélectionné."""
        from .comparer import Comparer
        l = [h for h in self.groupes() if h.data(0, Qt.UserRole).genre == 'semblables']
        x = self.arbre.currentItem()
        x = x and (x.parent() or x)
        d = Comparer([h.data(0, Qt.UserRole) for h in l], next((i for i, h in enumerate(l) if h is x), 0), self)
        d.exec_()
        for h, jeter in zip(l, d.a_jeter):
            if jeter is None:
                continue                # groupe non examiné : on n'y touche pas
            self.arbre.blockSignals(True)
            for e in self.enfants(h):
                e.setCheckState(0, Qt.Checked if e.data(0, Qt.UserRole) in jeter else Qt.Unchecked)
            self.arbre.blockSignals(False)
        self.compter()
        if any(d.a_jeter):
            self.etat.setText('Vos choix sont cochés. Rien n’est encore supprimé : cliquez sur « Mettre à la '
                              'corbeille » pour terminer.')

    def retirer(self, definitif):
        l = [x.data(0, Qt.UserRole) for x in self.coches()]
        if not l or not demander_retrait(self, l, definitif, self.confirmer):
            return
        ok, err = 0, []
        for h in self.groupes():
            g, e = h.data(0, Qt.UserRole), self.enfants(h)
            gardes = [x.data(0, Qt.UserRole) for x in e if x.checkState(0) != Qt.Checked]
            for x in [x for x in e if x.checkState(0) == Qt.Checked]:
                p = x.data(0, Qt.UserRole)
                try:
                    # dernière vérification : la version gardée existe et n'a pas changé depuis la recherche
                    if g.genre == 'identiques':
                        sur = any(os.path.isfile(k) and os.path.getsize(k) == os.path.getsize(p)
                                  and _empreinte(k, False) == _empreinte(p, False) for k in gardes)
                    else:
                        sur = any(os.path.isfile(k) for k in gardes)
                    if not sur:
                        err.append(f'{p} : laissé en place, la version à garder a changé ou disparu')
                        continue
                    retirer(p, definitif)
                    ok += 1
                    h.removeChild(x)
                except OSError as ex:
                    err.append(f'{p} : {ex.strerror}')
        for h in self.groupes():
            if h.childCount() < 2:
                self.arbre.takeTopLevelItem(self.arbre.indexOfTopLevelItem(h))
        self.modifie = self.modifie or ok > 0
        self.compter()
        self.etat.setText(f'{ok} fichier(s) ' + ('supprimé(s) définitivement.' if definitif else
                                                  'mis à la corbeille.'))
        signaler(self, err)

    def done(self, r):
        if self.fil:
            self.fil.requestInterruption()
            self.fil.wait()
        super().done(r)

"""MediaSort - fenêtres « Faire de la place » et « Trier les photos ratées »."""
import datetime as dt
import os

from PyQt5.QtCore import Qt
from PyQt5.QtWidgets import (QCheckBox, QComboBox, QDialog, QHBoxLayout, QLabel, QMessageBox, QPushButton, QSplitter,
                             QTreeWidget, QTreeWidgetItem, QVBoxLayout)

from . import abimes, core, doublons, ratees
from .outils import arbre, boutons, executer, ouvrir, texte_simple

AFFICHES = 2000


class Ligne(QTreeWidgetItem):
    """Trie les poids et les dates par valeur, pas par ordre alphabétique."""

    def __lt__(self, autre):
        c = self.treeWidget().sortColumn()
        a, b = self.data(c, Qt.UserRole + 1), autre.data(c, Qt.UserRole + 1)
        return a < b if a is not None and b is not None else self.text(c).lower() < autre.text(c).lower()


class Menage(QDialog):
    """Liste à cocher avec aperçu ; les fichiers cochés vont à la corbeille ou sont supprimés."""

    def __init__(self, titre, racine, recursif, apercu, confirmer, colonnes, largeurs, parent):
        super().__init__(parent)
        self.setWindowTitle(titre)
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1100, 660)
        self.racine, self.recursif, self.confirmer, self.modifie = racine, recursif, confirmer, False
        self.arbre = arbre(colonnes, largeurs)
        self.arbre.setSelectionMode(QTreeWidget.ExtendedSelection)
        self.arbre.itemDoubleClicked.connect(ouvrir)
        self.arbre.itemChanged.connect(self.compter)
        self.apercu = apercu()
        self.apercu.setWordWrap(True)
        self.arbre.currentItemChanged.connect(
            lambda x, _: x and x.data(0, Qt.UserRole) and self.apercu.montrer(x.data(0, Qt.UserRole)))
        s = QSplitter()
        s.addWidget(self.arbre)
        s.addWidget(self.apercu)
        s.setSizes([820, 280])
        self.info, self.total = texte_simple(''), QLabel()
        self.haut = QHBoxLayout()
        self.b_sel, self.b_rien = QPushButton('Cocher la sélection'), QPushButton('Tout décocher')
        self.b_sel.clicked.connect(lambda: self.cocher(self.arbre.selectedItems(), True))
        self.b_rien.clicked.connect(lambda: self.cocher(list(self.lignes()), False))
        self.b_suppr = QPushButton('Supprimer définitivement…')
        self.b_suppr.clicked.connect(lambda: self.retirer(True))
        for b in (self.b_sel, self.b_rien, self.b_suppr):
            b.setAutoDefault(False)
        l = QVBoxLayout(self)
        l.addWidget(self.info)
        l.addLayout(self.haut)
        l.addWidget(s, 1)
        l.addWidget(self.total)
        h, self.b_jeter = boutons(self, 'Mettre à la corbeille…', lambda: self.retirer(False))
        h.insertWidget(0, self.b_sel)
        h.insertWidget(1, self.b_rien)
        h.insertWidget(4, self.b_suppr)
        l.addLayout(h)

    def lignes(self):
        for i in range(self.arbre.topLevelItemCount()):
            x = self.arbre.topLevelItem(i)
            if x.data(0, Qt.UserRole):
                yield x
            for j in range(x.childCount()):
                yield x.child(j)

    def nouvelle(self, p, textes, coche=False):
        x = Ligne(textes)
        x.setData(0, Qt.UserRole, p)
        x.setToolTip(0, p)
        x.setFlags(x.flags() | Qt.ItemIsUserCheckable)
        x.setCheckState(0, Qt.Checked if coche else Qt.Unchecked)
        return x

    def dossier(self, p):
        r = os.path.relpath(os.path.dirname(p), self.racine)
        return '' if r == '.' else r

    def cocher(self, l, v):
        self.arbre.blockSignals(True)
        for x in l:
            if x.data(0, Qt.UserRole):
                x.setCheckState(0, Qt.Checked if v else Qt.Unchecked)
        self.arbre.blockSignals(False)
        self.compter()

    def coches(self):
        return [x.data(0, Qt.UserRole) for x in self.lignes() if x.checkState(0) == Qt.Checked]

    def compter(self, *_):
        l = self.coches()
        self.total.setText(f'<b>{len(l)} fichier(s) coché(s), {doublons.taille(doublons.poids(l))}</b>. '
                           'La place n’est libérée qu’une fois la corbeille vidée.' if l else
                           'Cochez les fichiers à retirer. Rien n’est coché d’avance.')
        for b in (self.b_jeter, self.b_suppr, self.b_rien):
            b.setEnabled(bool(l))

    def retirer(self, definitif):
        l = self.coches()
        if not l or not doublons.demander_retrait(self, l, definitif, self.confirmer):
            return
        faits, err = set(), []
        for p in l:
            try:
                doublons.retirer(p, definitif)
                faits.add(p)
            except OSError as e:
                err.append(f'{p} : {e.strerror}')
        self.modifie = self.modifie or bool(faits)
        self.oublier(faits)
        doublons.signaler(self, err)

    def oublier(self, faits):
        raise NotImplementedError


# ---------------------------------------------------------------- les fichiers les plus lourds


class Place(Menage):
    MO = 1 << 20

    def __init__(self, racine, recursif, apercu, confirmer, parent=None):
        super().__init__('Faire de la place', racine, recursif, apercu, confirmer,
                         ['Fichier', 'Poids', 'Date', 'Dossier'], (330, 100, 110, 240), parent)
        self.l = []             # (poids, chemin, date, genre)
        self.genre, self.age, self.mini = QComboBox(), QComboBox(), QComboBox()
        for t, c in (('Tous les types', ''), ('Vidéos', 'video'), ('Photos', 'photo'), ('Musique', 'son'),
                     ('Autres fichiers', 'autre')):
            self.genre.addItem(t, c)
        for t, c in (('De toutes les dates', 0), ('De plus d’un an', 1), ('De plus de 2 ans', 2),
                     ('De plus de 5 ans', 5), ('De plus de 10 ans', 10)):
            self.age.addItem(t, c)
        for t, c in (('5 Mo ou plus', 5), ('20 Mo ou plus', 20), ('100 Mo ou plus', 100), ('1 Go ou plus', 1024),
                     ('Tous les poids', 0)):
            self.mini.addItem(t, c)
        self.vieilles = QPushButton('Vieilles vidéos')
        self.vieilles.setToolTip('Les vidéos de plus d’un an')
        self.vieilles.setAutoDefault(False)
        self.vieilles.clicked.connect(self.montrer_vieilles)
        self.haut.addWidget(QLabel('Afficher :'))
        for c in (self.genre, self.age, self.mini):
            self.haut.addWidget(c)
            c.currentIndexChanged.connect(self.remplir)
        self.haut.addWidget(self.vieilles)
        self.haut.addStretch(1)
        self.arbre.setRootIsDecorated(False)
        self.arbre.setSortingEnabled(True)
        self.arbre.sortByColumn(1, Qt.DescendingOrder)
        self.compter()

    def montrer_vieilles(self):
        for c, v in ((self.genre, 'video'), (self.age, 1)):
            c.setCurrentIndex(c.findData(v))

    @staticmethod
    def genre_de(p):
        e = os.path.splitext(p)[1].lower()
        return ('photo' if e in core.PHOTOS else 'video' if e in core.VIDEOS else
                'son' if e in abimes.AUDIOS else 'autre')

    def lister(self, progression, stop):
        l = []
        for p in core.lister(self.racine, self.recursif, stop):
            try:
                st = os.stat(p)
            except OSError:
                continue
            m = core.date_du_nom(p.rsplit(os.sep, 1)[1])
            d = m.d if m and m.p in ('seconde', 'jour') else dt.datetime.fromtimestamp(int(st.st_mtime))
            l.append((st.st_size, p, d, self.genre_de(p)))
        return sorted(l, key=lambda x: (-x[0], x[1]))

    def chercher(self):
        r, e = executer(self, 'Liste des fichiers', self.lister)
        if e:
            QMessageBox.critical(self, 'La recherche a échoué', e)
            return False
        self.l = r
        self.remplir()
        return True

    def remplir(self, *_):
        gardes = set(self.coches())
        g, mini = self.genre.currentData(), self.mini.currentData() * self.MO
        n = self.age.currentData()
        avant = dt.datetime.now() - dt.timedelta(days=365.25 * n) if n else None
        l = [x for x in self.l if x[0] >= mini and (not g or x[3] == g) and (not avant or x[2] < avant)]
        self.arbre.blockSignals(True)
        self.arbre.setSortingEnabled(False)
        self.arbre.clear()
        for t, p, d, _ in l[:AFFICHES]:
            x = self.nouvelle(p, [os.path.basename(p), doublons.taille(t), f'{d:%d/%m/%Y}', self.dossier(p)],
                              p in gardes)
            x.setData(1, Qt.UserRole + 1, t)
            x.setData(2, Qt.UserRole + 1, d.timestamp())
            x.setTextAlignment(1, Qt.AlignRight | Qt.AlignVCenter)
            self.arbre.addTopLevelItem(x)
        self.arbre.setSortingEnabled(True)
        self.arbre.blockSignals(False)
        t = (f'{len(l)} fichier(s), {doublons.taille(sum(x[0] for x in l))} sur '
             f'{doublons.taille(sum(x[0] for x in self.l))} dans ce dossier.')
        if len(l) > AFFICHES:
            t += f' Seuls les {AFFICHES} plus lourds sont affichés.'
        self.info.setText(t + ' La date est celle du nom du fichier, sinon sa date de modification.')
        self.compter()

    def oublier(self, faits):
        self.l = [x for x in self.l if x[1] not in faits]
        self.remplir()


# ---------------------------------------------------------------- photos ratées


class Ratees(Menage):
    GROUPES = ((ratees.FLOUE, 'Photos floues'), (ratees.SOMBRE, 'Photos trop sombres'),
               (ratees.CAPTURE, 'Captures d’écran'))

    def __init__(self, racine, recursif, apercu, confirmer, parent=None):
        super().__init__('Trier les photos ratées', racine, recursif, apercu, confirmer,
                         ['Photo', 'Raison', 'Dossier'], (300, 330, 170), parent)
        self.l, self.bons, self.non = [], 0, 0
        self.tous = QCheckBox('Voir l’aperçu en grand')
        self.tous.toggled.connect(lambda v: self.findChild(QSplitter).setSizes([420, 680] if v else [820, 280]))
        self.haut.addWidget(self.tous)
        self.haut.addStretch(1)
        self.compter()

    def chercher(self):
        r, e = executer(self, 'Examen des photos',
                        lambda p, s: (ratees.chercher(self.racine, self.recursif, p, s), s()))
        if e:
            QMessageBox.critical(self, 'La recherche a échoué', e)
            return False
        (self.l, self.bons, self.non), arret = r
        self.remplir()
        if arret:
            self.info.setText('Recherche interrompue. ' + self.info.text())
        return True

    def remplir(self):
        self.arbre.blockSignals(True)
        self.arbre.clear()
        for g, titre in self.GROUPES:
            l = [x for x in self.l if x[1] == g]
            if not l:
                continue
            h = QTreeWidgetItem([f'{titre} ({len(l)})'])
            f = h.font(0)
            f.setBold(True)
            h.setFont(0, f)
            self.arbre.addTopLevelItem(h)
            h.setFirstColumnSpanned(True)
            for p, _, t in l:
                h.addChild(self.nouvelle(p, [os.path.basename(p), t, self.dossier(p)]))
            h.setExpanded(True)
        self.arbre.blockSignals(False)
        t = f'{self.bons} photo(s) examinée(s), {len(self.l)} à vérifier.'
        if self.non:
            t += f' {self.non} non examinée(s) : photos abîmées ou aux formats HEIC et RAW.'
        self.info.setText(t + ' Regardez chaque photo avant de la cocher : un flou peut être voulu.')
        self.compter()

    def oublier(self, faits):
        self.l = [x for x in self.l if x[0] not in faits]
        self.remplir()

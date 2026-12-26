"""MediaSort - fenêtre « Ranger les documents »."""
import os

from PyQt5.QtCore import Qt
from PyQt5.QtGui import QColor
from PyQt5.QtWidgets import (QCheckBox, QDialog, QFileDialog, QHBoxLayout, QLabel, QLineEdit, QMenu, QMessageBox,
                             QPushButton, QSplitter, QTreeWidget, QTreeWidgetItem, QVBoxLayout)

from . import documents as moteur
from . import lecture, rassembler
from .fcopie import lisible
from .outils import ORANGE, VERT, arbre, boutons, executer, ouvrir, texte_simple

INCONNU = 'Non reconnus, laissés en place'


class Documents(QDialog):
    def __init__(self, racine, recursif, apercu, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Ranger les documents')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1080, 680)
        self.racine, self.recursif, self.confirmer = os.path.realpath(racine), recursif, confirmer
        self.modifie, self.resume, self.erreurs, self.l = False, '', [], []
        self.dest = QLineEdit(os.path.join(self.racine, moteur.NOM))
        self.dest.setReadOnly(True)
        b = QPushButton('Changer…')
        b.clicked.connect(self.changer)
        h1 = QHBoxLayout()
        h1.addWidget(QLabel('Ranger dans :'))
        h1.addWidget(self.dest, 1)
        h1.addWidget(b)
        self.arbre = arbre(['Document', 'Mots trouvés', 'Dossier'], (380, 230, 180))
        self.arbre.setSelectionMode(QTreeWidget.ExtendedSelection)
        self.arbre.itemDoubleClicked.connect(ouvrir)
        self.arbre.itemChanged.connect(self.compter)
        self.arbre.itemSelectionChanged.connect(lambda: self.b_cat.setEnabled(bool(self.choisis())))
        self.apercu = apercu()
        self.apercu.setWordWrap(True)
        self.arbre.currentItemChanged.connect(lambda x, _: x and x.data(0, Qt.UserRole) and
                                              self.apercu.montrer(self.l[x.data(0, Qt.UserRole + 1)].fichier.chemin))
        s = QSplitter()
        s.addWidget(self.arbre)
        s.addWidget(self.apercu)
        s.setSizes([830, 230])
        self.photos = QCheckBox('Lire aussi les photos de papiers (long : MediaSort examine toutes les images)')
        manque = lecture.disponible()
        self.photos.setEnabled(not manque)
        self.photos.toggled.connect(self.chercher)
        self.vider = QCheckBox('Retirer les dossiers devenus vides')
        self.info = texte_simple('')
        self.b_cat = QPushButton('Mettre la sélection dans')
        self.b_cat.setEnabled(False)
        m = QMenu(self.b_cat)
        for c in moteur.CATEGORIES:
            m.addAction(c, lambda c=c: self.reclasser(c))
        self.b_cat.setMenu(m)
        l = QVBoxLayout(self)
        l.addWidget(texte_simple('Les documents sont classés d’après leur nom et leur texte, sans Internet. Vérifiez ceux '
                                 'qui ne sont pas cochés : MediaSort n’en est pas sûr. Le texte des documents scannés est '
                                 'lu aussi, ce qui prend une à trois secondes par document.'))
        l.addLayout(h1)
        l.addWidget(self.photos)
        if manque:
            l.addWidget(texte_simple('Les documents scannés ne seront pas lus. ' + manque))
        l.addWidget(s, 1)
        l.addWidget(self.info)
        l.addWidget(self.vider)
        h, self.go = boutons(self, 'Ranger', self.lancer)
        h.insertWidget(0, self.b_cat)
        l.addLayout(h)
        for x in (b, self.b_cat):
            x.setAutoDefault(False)

    def changer(self):
        d = QFileDialog.getExistingDirectory(self, f'Créer « {moteur.NOM} » dans', os.path.dirname(self.dest.text()))
        if not d:
            return
        t = rassembler.refus(d)
        if t:
            QMessageBox.warning(self, 'Dossier refusé', t)
            return
        self.dest.setText(d if os.path.basename(d) == moteur.NOM else os.path.join(d, moteur.NOM))
        self.chercher()

    def chercher(self):
        t = rassembler.refus(self.racine)
        if t:
            QMessageBox.warning(self, 'Dossier refusé', t)
            return False
        d, photos = self.dest.text(), self.photos.isChecked()
        r, e = executer(self, 'Lecture des documents',
                        lambda p, s: (*moteur.chercher(self.racine, d, self.recursif, p, s, photos), s()))
        if e:
            QMessageBox.critical(self, 'La recherche a échoué', e)
            return False
        self.l, _, self.partiel = r
        self.coche = {i for i, c in enumerate(self.l) if c.certitude == moteur.SUR}
        self.remplir()
        return True

    def lignes(self):
        for i in range(self.arbre.topLevelItemCount()):
            h = self.arbre.topLevelItem(i)
            for j in range(h.childCount()):
                yield h.child(j)

    def remplir(self):
        self.arbre.blockSignals(True)
        self.arbre.clear()
        for cat in (*moteur.CATEGORIES, ''):
            l = [(i, c) for i, c in enumerate(self.l) if c.categorie == cat]
            if not l:
                continue
            h = QTreeWidgetItem([f'{cat or INCONNU} ({len(l)})'])
            for k in range(3):
                h.setBackground(k, VERT if cat else QColor(128, 128, 128, 45))
            self.arbre.addTopLevelItem(h)
            for i, c in sorted(l, key=lambda x: (x[1].certitude == moteur.DOUTE, x[1].fichier.chemin)):
                p = c.fichier.chemin
                doute = c.certitude == moteur.DOUTE
                d = os.path.relpath(os.path.dirname(p), self.racine)
                x = QTreeWidgetItem([lisible(os.path.basename(p)), ('à vérifier : ' if doute else '') + ', '.join(c.mots) + (' (lu)' if c.lu else ''),
                                     '' if d == '.' else lisible(d)])
                x.setData(0, Qt.UserRole, lisible(p))
                x.setData(0, Qt.UserRole + 1, i)
                x.setToolTip(0, lisible(p))
                if cat:
                    x.setFlags(x.flags() | Qt.ItemIsUserCheckable)
                    x.setCheckState(0, Qt.Checked if i in self.coche else Qt.Unchecked)
                if doute:
                    x.setBackground(1, ORANGE)
                h.addChild(x)
            h.setExpanded(bool(cat))
        self.arbre.blockSignals(False)
        self.compter()

    def choisis(self):
        return [x.data(0, Qt.UserRole + 1) for x in self.arbre.selectedItems() if x.data(0, Qt.UserRole)]

    def reclasser(self, cat):
        """Le choix de l'utilisateur l'emporte : le document est coché."""
        for i in self.choisis():
            self.l[i] = self.l[i]._replace(categorie=cat, certitude=moteur.SUR, mots=['votre choix'])
            self.coche.add(i)
        self.remplir()

    def compter(self, *_):
        self.coche = {x.data(0, Qt.UserRole + 1) for x in self.lignes() if x.checkState(0) == Qt.Checked
                      and x.flags() & Qt.ItemIsUserCheckable}
        n, d = len(self.coche), sum(c.certitude == moteur.DOUTE for c in self.l)
        self.info.setText(('Recherche interrompue, liste incomplète. ' if self.partiel else '') +
                          f'{len(self.l)} document(s) examiné(s) : {n} coché(s), {d} à vérifier, '
                          f'{sum(not c.categorie for c in self.l)} non reconnu(s).')
        self.go.setText(f'Ranger {n} document(s)' if n else 'Ranger')
        self.go.setEnabled(bool(n))

    def lancer(self):
        choix = [(self.l[i].fichier, self.l[i].categorie) for i in sorted(self.coche)]
        dest, v = self.dest.text(), self.vider.isChecked()
        manque = rassembler.manque_de_place([f for f, _ in choix], dest)
        if manque:
            QMessageBox.warning(self, 'Pas assez de place', 'Il n’y a pas assez de place sur le disque d’arrivée.')
            return
        if not self.confirmer(self, 'Ranger les documents', f'Déplacer {len(choix)} document(s) dans « {lisible(dest)} » ?\n\n'
                              'Aucun fichier ne sera remplacé. Vous pourrez annuler avec Ctrl+Z.', 'Ranger'):
            return

        def f(p, s):
            return rassembler.appliquer(moteur.planifier(choix, dest), [self.racine], v, p, s, 'Rangement des documents')
        r, e = executer(self, 'Rangement', f)
        n, self.erreurs = r or (0, [e])
        self.modifie = True
        self.resume = f'{n} document(s) rangé(s) dans « {lisible(dest)} ».'
        self.accept()

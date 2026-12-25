"""MediaSort - fenêtre « Tout rassembler »."""
import os

from PyQt5.QtCore import Qt
from PyQt5.QtGui import QBrush, QColor
from PyQt5.QtWidgets import (QCheckBox, QComboBox, QDialog, QFileDialog, QGridLayout, QHBoxLayout, QLabel, QLineEdit,
                             QListWidget, QMessageBox, QPushButton, QTreeWidgetItem, QVBoxLayout)

from . import rassembler as moteur
from .doublons import taille
from .outils import arbre, boutons, executer, texte_simple

ECARTES, MONTRES = QBrush(QColor(230, 160, 40, 55)), 500


def lisible(p):
    """Un vieux nom mal encodé ne peut pas être affiché tel quel."""
    return os.fsencode(p).decode('utf-8', 'replace')


class Rassembler(QDialog):
    def __init__(self, confirmer, parent=None, racines=None, dest=None):
        super().__init__(parent)
        self.setWindowTitle('Tout rassembler')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1080, 700)
        self.confirmer, self.modifie, self.arrivee, self.resume, self.erreurs = confirmer, False, '', '', []
        self.r, self.etats, self.partiel, self.ordre = moteur.Recolte(), {}, False, []
        self.racines = racines or [os.path.expanduser('~')]
        self.dest = QLineEdit(dest or os.path.join(moteur.bureau(), moteur.NOM))
        self.dest.setReadOnly(True)
        self.liste = QListWidget()
        self.liste.setFixedHeight(64)
        self.liste.setAccessibleName('Dossiers à fouiller')
        self.b_ajouter, self.b_retirer = QPushButton('Ajouter un dossier…'), QPushButton('Retirer')
        self.b_dest = QPushButton('Changer…')
        for b, f in ((self.b_ajouter, self.ajouter), (self.b_retirer, self.retirer), (self.b_dest, self.changer)):
            b.setAutoDefault(False)
            b.clicked.connect(f)
        v = QVBoxLayout()
        v.addWidget(self.b_ajouter)
        v.addWidget(self.b_retirer)
        g = QGridLayout()
        g.addWidget(QLabel('Chercher dans :'), 0, 0, Qt.AlignTop)
        g.addWidget(self.liste, 0, 1)
        g.addLayout(v, 0, 2)
        g.addWidget(QLabel('Rassembler dans :'), 1, 0)
        g.addWidget(self.dest, 1, 1)
        g.addWidget(self.b_dest, 1, 2)
        g.setColumnStretch(1, 1)

        h1, self.types = QHBoxLayout(), {}
        h1.addWidget(QLabel('Prendre :'))
        for t in moteur.TYPES:
            c = self.types[t] = QCheckBox(t)
            c.setChecked(True)
            c.toggled.connect(self.remplir)
            h1.addWidget(c)
        h1.addStretch(1)
        self.forme = QComboBox()
        self.forme.addItem('Tout ensemble, un dossier par type', False)
        self.forme.addItem('Garder les dossiers d’origine dans chaque type', True)
        h2 = QHBoxLayout()
        h2.addWidget(QLabel('Rangement :'))
        h2.addWidget(self.forme)
        h2.addStretch(1)
        self.petites = QCheckBox('Laisser les toutes petites images (icônes, vignettes)')
        self.petites.setChecked(True)
        self.petites.toggled.connect(self.remplir)
        self.vider = QCheckBox('Retirer les dossiers devenus vides')

        self.arbre = arbre(['Dossier d’origine', 'Fichiers', 'Poids', 'Contenu'], (500, 80, 90, 330))
        self.arbre.itemChanged.connect(self.compter)
        self.arbre.itemExpanded.connect(self.deplier)
        self.info = texte_simple('')
        l = QVBoxLayout(self)
        l.addWidget(texte_simple('Pour les cas désespérés : tous vos fichiers éparpillés sont déplacés dans un seul '
                                 'dossier. Le système, les applications, les fichiers cachés et les projets ne sont pas '
                                 'touchés. Décochez les dossiers à laisser en place.'))
        l.addLayout(g)
        l.addLayout(h1)
        l.addWidget(self.arbre, 1)
        l.addWidget(self.info)
        l.addLayout(h2)
        l.addWidget(self.petites)
        l.addWidget(self.vider)
        h, self.go = boutons(self, 'Tout rassembler', self.lancer)
        l.addLayout(h)
        self.montrer_racines()

    # -------------------------------------------- réglages

    def montrer_racines(self):
        self.liste.clear()
        maison = os.path.expanduser('~')
        self.liste.addItems([f'Tout le dossier personnel ({r})' if r == maison else r for r in self.racines])
        self.liste.setCurrentRow(0)
        self.b_retirer.setEnabled(len(self.racines) > 1)

    def ajouter(self):
        d = QFileDialog.getExistingDirectory(self, 'Chercher aussi dans', os.path.expanduser('~'))
        if not d or d in self.racines:
            return
        t = moteur.refus(d)
        if t:
            QMessageBox.warning(self, 'Dossier refusé', t)
            return
        self.racines.append(d)
        self.montrer_racines()
        self.chercher()

    def retirer(self):
        i = self.liste.currentRow()
        if i >= 0 and len(self.racines) > 1:
            del self.racines[i]
            self.montrer_racines()
            self.chercher()

    def changer(self):
        d = QFileDialog.getExistingDirectory(self, f'Créer « {moteur.NOM} » dans', os.path.dirname(self.dest.text()))
        if not d:
            return
        t = moteur.refus(d)
        if t:
            QMessageBox.warning(self, 'Dossier refusé', t)
            return
        self.dest.setText(d if os.path.basename(d) == moteur.NOM else os.path.join(d, moteur.NOM))
        self.chercher()

    # -------------------------------------------- recherche et aperçu

    def chercher(self):
        racines, dest = list(self.racines), self.dest.text()
        r, e = executer(self, 'Recherche des fichiers', lambda p, s: (moteur.chercher(racines, dest, p, s), s()))
        if e:
            QMessageBox.critical(self, 'La recherche a échoué', e)
            return False
        self.r, self.partiel = r
        self.remplir()
        return True

    def voulus(self):
        return [f for f in self.r.fichiers if self.types[f.genre].isChecked()
                and not (self.petites.isChecked() and moteur.est_petite(f))]

    def nom(self, d):
        for r in self.racines:
            r = os.path.realpath(r)
            if moteur.dedans(d, r):
                n = os.path.relpath(d, r)
                b = os.path.basename(r) or r
                return b if n == '.' else n if len(self.racines) == 1 else os.path.join(b, n)
        return d

    def remplir(self, *_):
        self.etats.update({self.dossier(x): x.checkState(0) for x in self.lignes()})
        self.groupes, self.ordre = {}, []
        for f in self.voulus():
            self.groupes.setdefault(os.path.dirname(f.chemin), []).append(f)
        self.arbre.blockSignals(True)
        self.arbre.clear()
        l = []
        for d, fs in sorted(self.groupes.items(), key=lambda x: self.nom(x[0]).casefold()):
            n = {}
            for f in fs:
                n[f.genre] = n.get(f.genre, 0) + 1
            x = QTreeWidgetItem([lisible(self.nom(d)), str(len(fs)), taille(sum(f.taille for f in fs)),
                                 ', '.join(f'{k.lower()} : {v}' for k, v in n.items())
                                 + (' ; semble appartenir à un programme' if d in self.r.doutes else '')])
            x.setData(0, Qt.UserRole, len(self.ordre))
            self.ordre.append(d)
            x.setToolTip(0, lisible(d))
            x.setFlags(x.flags() | Qt.ItemIsUserCheckable)
            x.setCheckState(0, self.etats.get(d, Qt.Unchecked if d in self.r.doutes else Qt.Checked))
            if d in self.r.doutes:
                x.setBackground(3, ECARTES)
            x.setChildIndicatorPolicy(QTreeWidgetItem.ShowIndicator)
            for c in (1, 2):
                x.setTextAlignment(c, Qt.AlignRight | Qt.AlignVCenter)
            l.append(x)
        if self.r.ecartes:
            h = QTreeWidgetItem([f'Laissés de côté ({len(self.r.ecartes)})', '', '',
                                 'pour en prendre un, ajoutez-le en haut'])
            h.addChildren([QTreeWidgetItem([lisible(self.nom(p)), '', '', t]) for p, t in self.r.ecartes[:MONTRES]])
            for c in range(4):
                h.setBackground(c, ECARTES)
            l.append(h)
        self.arbre.addTopLevelItems(l)
        self.arbre.blockSignals(False)
        self.compter()

    def deplier(self, x):
        """Les fichiers d'un dossier ne sont listés qu'à la demande : il peut y en avoir des milliers."""
        if x.data(0, Qt.UserRole) is None or x.childCount():
            return
        fs = self.groupes[self.dossier(x)]
        x.addChildren([QTreeWidgetItem([lisible(os.path.basename(f.chemin)), '', taille(f.taille), f.genre.lower()])
                       for f in fs[:MONTRES]])
        if len(fs) > MONTRES:
            x.addChild(QTreeWidgetItem([f'… et {len(fs) - MONTRES} autres']))

    def dossier(self, x):
        return self.ordre[x.data(0, Qt.UserRole)]

    def lignes(self):
        l = (self.arbre.topLevelItem(i) for i in range(self.arbre.topLevelItemCount()))
        return [x for x in l if x.data(0, Qt.UserRole) is not None]

    def retenus(self):
        return [f for x in self.lignes() if x.checkState(0) == Qt.Checked for f in self.groupes[self.dossier(x)]]

    def compter(self, *_):
        l, n = self.retenus(), dict.fromkeys(moteur.TYPES, 0)
        for f in self.r.fichiers:
            if not (self.petites.isChecked() and moteur.est_petite(f)):
                n[f.genre] += 1
        for t, c in self.types.items():
            c.setText(f'{t} ({n[t]})')
        t = f'{len(l)} fichier(s) à rassembler, {taille(sum(f.taille for f in l))}.'
        petites = sum(moteur.est_petite(f) for f in self.r.fichiers)
        if petites and self.petites.isChecked():
            t += f' {petites} toute(s) petite(s) image(s) laissée(s) en place.'
        if self.partiel:
            t = 'Recherche interrompue, liste incomplète. ' + t
        self.info.setText(t)
        self.go.setEnabled(bool(l))
        self.go.setText(f'Rassembler {len(l)} fichier(s)' if l else 'Tout rassembler')

    # -------------------------------------------- action

    def lancer(self):
        l, dest = self.retenus(), self.dest.text()
        manque = moteur.manque_de_place(l, dest)
        if manque:
            QMessageBox.warning(self, 'Place insuffisante', f'Il manque {taille(manque)} sur le disque d’arrivée. '
                                'Décochez des dossiers, ou changez d’endroit.')
            return
        if not self.confirmer(self, 'Tout rassembler', f'{len(l)} fichier(s) vont être déplacés dans :\n{dest}\n\n'
                              'Ils ne seront plus dans leur dossier d’origine. Les logiciels qui les utilisaient (lecteur de '
                              'musique, fond d’écran, documents récents…) devront les retrouver à leur nouvelle place.\n\n'
                              'Aucun fichier ne sera remplacé ni effacé. Vous pourrez tout remettre en place avec Ctrl+Z.',
                              'Tout rassembler'):
            return
        garder, vider, racines = self.forme.currentData(), self.vider.isChecked(), list(self.racines)
        plan = moteur.planifier(l, dest, garder)
        r, e = executer(self, 'Rassemblement', lambda p, s: moteur.appliquer(plan, racines, vider, p, s))
        n, self.erreurs = r or (0, [e])
        self.modifie = True
        self.arrivee = dest if os.path.isdir(dest) else ''
        self.resume = f'{n} fichier(s) rassemblé(s) dans « {os.path.basename(dest)} »'
        if n < len(plan):
            self.resume += f', sur {len(plan)} prévus. Les autres sont restés à leur place.'
        elif n > len(l):
            self.resume += f', dont {n - len(l)} fichier(s) d’accompagnement (sous-titres, réglages…).'
        else:
            self.resume += '.'
        self.accept()

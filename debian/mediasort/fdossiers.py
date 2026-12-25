"""MediaSort - fenêtre « Dossiers vides ou en double »."""
import os

from PyQt5.QtCore import Qt
from PyQt5.QtWidgets import (QDialog, QMessageBox, QPushButton, QTreeWidgetItem, QVBoxLayout)

from . import dossiers as moteur
from . import doublons
from .fcopie import lisible
from .outils import ORANGE, VERT, arbre, boutons, executer, ouvrir, texte_simple


class Dossiers(QDialog):
    def __init__(self, racine, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Dossiers vides ou en double')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(980, 640)
        self.racine, self.confirmer, self.modifie = os.path.realpath(racine), confirmer, False
        self.chemins, self.lots = [], []       # lots : [(groupe Double, lignes)]
        self.arbre = arbre(['Dossier', 'Fichiers', 'Poids', 'Remarque'], (560, 80, 90, 200))
        self.arbre.itemDoubleClicked.connect(ouvrir)
        self.arbre.itemChanged.connect(self.compter)
        self.haut, self.info = texte_simple(''), texte_simple('')
        self.b_copies, self.b_rien = QPushButton('Cocher les copies'), QPushButton('Tout décocher')
        self.b_copies.setToolTip('Garde le premier dossier de chaque groupe')
        self.b_copies.clicked.connect(self.cocher_copies)
        self.b_rien.clicked.connect(self.tout_decocher)
        l = QVBoxLayout(self)
        l.addWidget(self.haut)
        l.addWidget(self.arbre, 1)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Mettre à la corbeille…', self.retirer)
        for i, b in enumerate((self.b_copies, self.b_rien)):
            b.setAutoDefault(False)
            h.insertWidget(i, b)
        l.addLayout(h)

    def chercher(self):
        r, e = executer(self, 'Recherche des dossiers', lambda p, s: moteur.chercher(self.racine, p, s))
        if e:
            QMessageBox.critical(self, 'La recherche a échoué', e)
            return False
        self.vides, self.doubles, arret = r
        self.remplir()
        self.haut.setText(('Recherche interrompue, liste incomplète. ' if arret else '') + self.haut.text())
        return True

    def ligne(self, h, p, textes, coche):
        x = QTreeWidgetItem([lisible(os.path.relpath(p, self.racine)), *textes])
        x.setData(0, Qt.UserRole, lisible(p))
        x.setData(0, Qt.UserRole + 1, len(self.chemins))
        self.chemins.append(p)
        x.setToolTip(0, lisible(p))
        x.setFlags(x.flags() | Qt.ItemIsUserCheckable)
        x.setCheckState(0, Qt.Checked if coche else Qt.Unchecked)
        for c in (1, 2):
            x.setTextAlignment(c, Qt.AlignRight | Qt.AlignVCenter)
        h.addChild(x)
        return x

    def remplir(self):
        self.arbre.blockSignals(True)
        self.arbre.clear()
        self.chemins, self.lots, self.l_vides = [], [], []
        if self.vides:
            h = QTreeWidgetItem([f'Dossiers vides ({len(self.vides)})'])
            self.arbre.addTopLevelItem(h)
            for c in range(4):
                h.setBackground(c, VERT)
            self.l_vides = [self.ligne(h, p, ['0', '', ''], True) for p in self.vides]
            h.setExpanded(True)
        for g in self.doubles:
            h = QTreeWidgetItem([f'{len(g.chemins)} dossiers au contenu identique', str(g.fichiers), doublons.taille(g.taille)])
            self.arbre.addTopLevelItem(h)
            for c in range(4):
                h.setBackground(c, ORANGE)
                if c in (1, 2):
                    h.setTextAlignment(c, Qt.AlignRight | Qt.AlignVCenter)
            self.lots.append((g, [self.ligne(h, p, ['', '', 'à garder de préférence' if not i else ''], False)
                                  for i, p in enumerate(g.chemins)]))
            h.setExpanded(True)
        self.arbre.blockSignals(False)
        n = len(self.vides)
        self.haut.setText(f'{n} dossier(s) vide(s), {len(self.doubles)} groupe(s) de dossiers au contenu identique. '
                          'Double-cliquez sur un dossier pour l’ouvrir.' if n or self.doubles else
                          'Aucun dossier vide ni en double.')
        self.compter()

    def chemin(self, x):
        return self.chemins[x.data(0, Qt.UserRole + 1)]

    def cocher_copies(self):
        self.arbre.blockSignals(True)
        for _, l in self.lots:
            for i, x in enumerate(l):
                x.setCheckState(0, Qt.Checked if i else Qt.Unchecked)
        self.arbre.blockSignals(False)
        self.compter()

    def tout_decocher(self):
        self.arbre.blockSignals(True)
        for x in (*self.l_vides, *(x for _, l in self.lots for x in l)):
            x.setCheckState(0, Qt.Unchecked)
        self.arbre.blockSignals(False)
        self.compter()

    def coches(self):
        """(dossiers vides, [(dossier en double, dossiers gardés du même groupe)])"""
        def oui(l, v=True):
            return [self.chemin(x) for x in l if (x.checkState(0) == Qt.Checked) == v]
        return oui(self.l_vides), [(p, oui(l, False)) for _, l in self.lots for p in oui(l)]

    def compter(self, *_):
        v, d = self.coches()
        tout = [g for g, l in self.lots if all(x.checkState(0) == Qt.Checked for x in l)]
        poids = sum(g.taille for g, l in self.lots for x in l if x.checkState(0) == Qt.Checked)
        t = f'{len(v)} dossier(s) vide(s) et {len(d)} dossier(s) en double cochés, {doublons.taille(poids)}.'
        if tout:
            t += ' Gardez au moins un dossier de chaque groupe : décochez-en un.'
        self.info.setText(t)
        self.go.setEnabled(bool(v or d) and not tout)

    def retirer(self):
        v, d = self.coches()
        if not self.confirmer(self, 'Corbeille', f'Mettre à la corbeille {len(v)} dossier(s) vide(s) et {len(d)} dossier(s) en '
                              'double ?\n\nChaque dossier est comparé une dernière fois avant d’être retiré. Vous pourrez les '
                              'restaurer tant que la corbeille n’est pas vidée.', 'Mettre à la corbeille'):
            return
        r, e = executer(self, 'Vérification et mise à la corbeille', lambda p, s: retirer(v, d, p, s))
        faits, err = r or (set(), [e])
        self.modifie = self.modifie or bool(faits)
        self.vides = [p for p in self.vides if p not in faits]
        for g in self.doubles:
            g.chemins = [p for p in g.chemins if p not in faits]
        self.doubles = [g for g in self.doubles if len(g.chemins) > 1]
        self.remplir()
        self.info.setText(f'{len(faits)} dossier(s) mis à la corbeille. ' + self.info.text())
        doublons.signaler(self, err)


def retirer(vides, doubles, progression=None, stop=None):
    """Met à la corbeille, après une dernière comparaison complète. Renvoie (dossiers retirés, erreurs)."""
    faits, err, n, total = set(), [], 0, len(vides) + len(doubles)

    def dedans(p):
        return any(p.startswith(x + os.sep) for x in faits)
    for p, gardes in [(p, None) for p in vides] + doubles:
        if stop and stop():
            break
        n += 1
        if progression:
            progression('Vérification', n, total)
        if dedans(p):               # parti avec un dossier qui le contenait
            continue
        try:
            if gardes is None:
                sur = moteur.est_vide(p)
            else:
                # une copie à garder qui contient ce dossier, ou l'inverse, ne compte pas
                h = moteur.contenu(p, stop=stop)
                sur = h is not None and any(os.path.isdir(k) and not os.path.samefile(k, p) and not dedans(k) and not (k + os.sep).startswith(p + os.sep)
                                            and moteur.contenu(k, stop=stop) == h for k in gardes)
            if not sur:
                err.append(f'{lisible(p)} : laissé en place, son contenu ou celui du dossier gardé a changé')
                continue
            doublons.corbeille(p)
            faits.add(p)
        except InterruptedError:
            break
        except OSError as e:
            err.append(f'{lisible(p)} : {e.strerror}')
    return faits, err

"""MediaSort - bilan d'un dossier en un clic."""
import datetime as dt
import os
from dataclasses import dataclass, field

from PyQt5.QtCore import Qt
from PyQt5.QtWidgets import QDialog, QFrame, QGridLayout, QHBoxLayout, QLabel, QProgressBar, QPushButton, QVBoxLayout

from . import abimes, core, doublons
from .outils import Tache


@dataclass
class Resultat:
    groupes: list = field(default_factory=list)
    abimes: list = field(default_factory=list)
    compte: dict = field(default_factory=dict)
    quand: str = ''

    def sans_les_retires(self):
        """Après une mise à la corbeille : oublie les fichiers qui ne sont plus là."""
        g = []
        for x in self.groupes:
            l = [p for p in x.chemins if os.path.exists(p)]
            if len(l) > 1:
                g.append(doublons.Groupe(x.genre, l, x.raison if l[0] == x.chemins[0] else '', x.details, x.abimes))
        a, c = [r for r in self.abimes if os.path.exists(r[0])], dict(self.compte)
        for etat in (abimes.ABIME, abimes.DOUTE):
            c[etat] = sum(r[1] == etat for r in a)
        return Resultat(g, a, c, self.quand)


class Bilan(QDialog):
    def __init__(self, racine, recursif, douteuses, fausses, total, resultat=None, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Bilan du dossier')
        self.setMinimumWidth(720)
        self.racine, self.recursif, self.choix, self.resultat, self.fil = racine, recursif, '', None, None
        self.arrete = False
        t = QLabel(os.path.basename(racine) or racine)
        t.setTextFormat(Qt.PlainText)
        t.setStyleSheet('font-size: 15pt; font-weight: bold')
        self.quand = QLabel()
        self.quand.setWordWrap(True)
        g = QGridLayout()
        g.setHorizontalSpacing(16)
        g.setVerticalSpacing(14)
        g.setColumnStretch(1, 1)
        self.lignes = {}
        for i, (cle, bouton) in enumerate((('dates', 'Corriger…'), ('doublons', 'Voir…'), ('abimes', 'Voir…'))):
            point, texte, b = QLabel('●'), QLabel(), QPushButton(bouton)
            texte.setWordWrap(True)
            texte.setMinimumHeight(44)
            b.setAutoDefault(False)
            b.clicked.connect(lambda _, c=cle: self.choisir(c))
            for c, w in enumerate((point, texte, b)):
                g.addWidget(w, i, c)
            self.lignes[cle] = point, texte, b
        self.barre = QProgressBar()
        trait = QFrame()
        trait.setFrameShape(QFrame.HLine)
        self.b_refaire = QPushButton('Refaire le bilan')
        self.b_refaire.clicked.connect(self.refaire)
        fermer = QPushButton('Fermer')
        fermer.clicked.connect(self.reject)
        h = QHBoxLayout()
        h.addWidget(self.b_refaire)
        h.addStretch(1)
        h.addWidget(fermer)
        for b in (self.b_refaire, fermer):
            b.setAutoDefault(False)
        l = QVBoxLayout(self)
        l.setContentsMargins(22, 18, 22, 16)
        l.setSpacing(12)
        l.addWidget(t)
        l.addWidget(self.quand)
        l.addLayout(g)
        l.addWidget(self.barre)
        l.addWidget(trait)
        l.addLayout(h)
        if douteuses:
            self.ligne('dates', 'rouge' if fausses else 'orange', f'<b>{douteuses} date(s) douteuse(s)</b> sur {total} fichiers<br>'
                       f'dont {fausses} probablement fausse(s)',
                       True)
        else:
            self.ligne('dates', 'vert', f'<b>Aucune date douteuse</b><br>sur {total} fichiers')
        if resultat:
            self.montrer(resultat)
        else:
            self.refaire()

    def ligne(self, cle, couleur, texte, actif=False):
        point, t, b = self.lignes[cle]
        point.setStyleSheet('font-size: 20pt; color: ' + {'rouge': '#d64541', 'orange': '#e0982a', 'vert': '#3f8d58',
                                                          'gris': '#9a9a9a'}[couleur])
        t.setText(texte)
        b.setVisible(actif)

    def refaire(self):
        if self.fil:                    # le bouton sert alors à arrêter
            self.arrete = True
            self.fil.requestInterruption()
            self.b_refaire.setEnabled(False)
            return
        self.arrete, self.resultat = False, None
        self.quand.setText('Contrôle en cours. Rien n’est modifié. Un gros dossier peut prendre du temps.')
        self.ligne('doublons', 'gris', '<b>Doublons</b><br>en attente')
        self.ligne('abimes', 'gris', '<b>Fichiers abîmés</b><br>en attente')
        self.b_refaire.setText('Arrêter')
        self.barre.setRange(0, 0)
        self.barre.show()

        def travail(progression, stop):
            c = core.lister(self.racine, self.recursif, stop)
            g = doublons.identiques(c, lambda t, n, k: progression('doublons', n, k), stop)
            if stop():
                return None
            progression('abimes', 0, len(c))
            a, n = abimes.chercher(self.racine, False, lambda t, n, k: progression('abimes', n, k), stop, self.recursif)
            return None if stop() else Resultat(g, a, n, dt.datetime.now().strftime('%d/%m/%Y à %H:%M'))
        self.fil = Tache(travail, self)
        self.fil.avance.connect(self.avancer)
        self.fil.fini.connect(self.fini)
        self.fil.start()

    def avancer(self, cle, n, total):
        self.barre.setRange(0, total)
        self.barre.setValue(n)
        nom = 'Doublons' if cle == 'doublons' else 'Fichiers abîmés'
        self.ligne(cle, 'gris', f'<b>{nom}</b><br>contrôle en cours : {n} / {total}')
        if cle == 'abimes':
            self.ligne('doublons', 'gris', '<b>Doublons</b><br>terminé, résultat dans un instant')

    def fini(self, r, erreur):
        self.fil.wait()
        self.fil = None
        self.barre.hide()
        self.b_refaire.setEnabled(True)
        self.b_refaire.setText('Refaire le bilan')
        if r:
            self.montrer(r)
            return
        self.quand.setText(f'Le contrôle a échoué : {erreur}' if erreur else 'Contrôle arrêté avant la fin.')
        for cle, nom in (('doublons', 'Doublons'), ('abimes', 'Fichiers abîmés')):
            self.ligne(cle, 'gris', f'<b>{nom}</b><br>non contrôlés')

    def montrer(self, r):
        self.resultat = r
        self.barre.hide()
        self.quand.setText(f'Contrôle du {r.quand}' + ('' if self.recursif else ', sans les sous-dossiers')
                           + '. Les photos semblables se cherchent à part, dans « Trouver les doublons ».')
        n = sum(len(g.chemins) - 1 for g in r.groupes)
        if n:
            self.ligne('doublons', 'orange', f'<b>{n} copie(s) identique(s)</b><br>'
                       f'{doublons.taille(sum(map(doublons.gain, r.groupes)))} à libérer', True)
        else:
            self.ligne('doublons', 'vert', '<b>Aucune copie identique</b>')
        a, d, i = (r.compte.get(k, 0) for k in (abimes.ABIME, abimes.DOUTE, abimes.INCONNU))
        reste = f'<br>{i} fichier(s) d’un type non contrôlé' if i else ''
        if a or d:
            t = ', '.join(x for x in (f'{a} fichier(s) abîmé(s)' if a else '', f'{d} à vérifier' if d else '') if x)
            self.ligne('abimes', 'rouge' if a else 'orange', f'<b>{t}</b>{reste}', True)
        else:
            self.ligne('abimes', 'vert', f'<b>Aucun fichier abîmé</b>{reste}')

    def choisir(self, cle):
        self.choix = cle
        self.accept()

    def done(self, r):
        if self.fil:
            self.fil.fini.disconnect()
            self.fil.requestInterruption()
            self.fil.wait()
            self.fil = None
        super().done(r)

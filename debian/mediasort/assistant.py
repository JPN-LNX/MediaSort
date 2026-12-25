"""MediaSort - assistant « Grand ménage » : enchaîne les outils existants, étape par étape.

Il ne fait rien lui-même : chaque étape ouvre l'outil habituel, avec son aperçu et sa confirmation."""
import datetime as dt
import json
import os

from PyQt5.QtCore import Qt
from PyQt5.QtWidgets import (QComboBox, QDialog, QFileDialog, QFrame, QHBoxLayout, QLabel, QMessageBox, QPushButton,
                             QVBoxLayout)

from . import core, rassembler
from .fcopie import lisible
from .outils import texte_simple

ETAPES = [
    ('copie', 'Faire la sauvegarde', 'Copie tout sur une clé ou un disque, avant de toucher à quoi que ce soit'),
    ('rassembler', 'Tout rassembler', 'Réunit les fichiers éparpillés dans un seul dossier'),
    ('doublons', 'Trouver les doublons', 'Retire les fichiers présents plusieurs fois'),
    ('ratees', 'Trier les photos ratées', 'Montre les photos floues, trop sombres et les captures d’écran'),
    ('dates', 'Corriger les dates', 'Propose une date juste pour les photos mal datées'),
    ('ranger', 'Ranger par date', 'Classe les photos par année et par mois'),
]
PASSEE = 'passée'


def _fichier():
    return os.path.join(core.DONNEES, 'menage.json')


class Suivi:
    """Avancement, gardé d'une fois sur l'autre pour chaque dossier."""

    def __init__(self, defaut):
        try:
            with open(_fichier(), encoding='utf-8') as f:
                d = json.load(f)
            self.tous = {k: v for k, v in d['dossiers'].items() if isinstance(v, dict) and isinstance(v.get('faits'), dict)}
            self.dossier = d['dernier']
        except (OSError, ValueError, KeyError, TypeError, AttributeError):
            self.tous, self.dossier = {}, ''
        if not (isinstance(self.dossier, str) and os.path.isdir(self.dossier)) or not self.commence():
            self.dossier = defaut

    @property
    def etat(self):
        return self.tous.setdefault(self.dossier, {'faits': {}, 'cible': '', 'averti': False})

    @property
    def faits(self):
        return self.etat['faits']

    def commence(self):
        """Un ménage est en cours : au moins une étape faite, mais pas toutes."""
        return 0 < len(self.tous.get(self.dossier, {'faits': ()})['faits']) < len(ETAPES)

    def cible(self):
        """Dossier de travail : celui du rassemblement s'il a eu lieu, sinon le dossier choisi."""
        c = self.etat.get('cible')
        return c if c and os.path.isdir(c) else self.dossier

    def noter(self, cle, resultat=''):
        self.faits[cle] = resultat or dt.date.today().strftime('le %d/%m/%Y')
        self.garder()

    def recommencer(self):
        self.tous.pop(self.dossier, None)
        self.garder()

    def suivante(self):
        return next((c for c, _, _ in ETAPES if c not in self.faits), '')

    def garder(self):
        try:
            os.makedirs(core.DONNEES, exist_ok=True)
            with open(_fichier(), 'w', encoding='utf-8') as f:
                json.dump({'dernier': self.dossier, 'dossiers': self.tous}, f)
        except OSError:             # l'avancement est une commodité, les outils n'en dépendent pas
            pass


class Assistant(QDialog):
    def __init__(self, suivi, courant, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Grand ménage')
        self.resize(760, 600)
        self.suivi, self.confirmer, self.choix = suivi, confirmer, ''
        maison = os.path.expanduser('~')
        self.liste = QComboBox()
        self.liste.addItem(f'Tout le dossier personnel ({maison})', maison)
        for d in dict.fromkeys((suivi.dossier, courant)):
            self.ajouter(d)
        self.liste.setCurrentIndex(max(0, self.liste.findData(suivi.dossier)))
        self.liste.currentIndexChanged.connect(self.changer)
        b = QPushButton('Autre dossier…')
        b.setAutoDefault(False)
        b.clicked.connect(self.autre)
        h = QHBoxLayout()
        h.addWidget(QLabel('À nettoyer :'))
        h.addWidget(self.liste, 1)
        h.addWidget(b)
        v = QVBoxLayout(self)
        v.addWidget(texte_simple('Six étapes, dans le bon ordre. Rien ne change sans votre accord : chaque étape montre '
                                 'd’abord ce qu’elle va faire. Vous pouvez en passer, vous arrêter et reprendre plus tard.'))
        v.addLayout(h)
        self.lignes = {}
        for i, (cle, titre, texte) in enumerate(ETAPES):
            c = QFrame()
            c.setObjectName('etape')
            rond, t, e = QLabel(str(i + 1)), QLabel(titre), QLabel(texte)
            rond.setFixedSize(34, 34)
            rond.setAlignment(Qt.AlignCenter)
            t.setStyleSheet('font-size: 12pt; font-weight: bold')
            passer, faire = QPushButton('Passer'), QPushButton('Commencer')
            passer.clicked.connect(lambda _, c=cle: self.passer(c))
            faire.clicked.connect(lambda _, c=cle: self.faire(c))
            for x in (passer, faire):
                x.setAutoDefault(False)
            l, m = QHBoxLayout(c), QVBoxLayout()
            l.setContentsMargins(12, 7, 12, 7)
            l.setSpacing(12)
            m.setSpacing(1)
            m.addWidget(t)
            m.addWidget(e)
            l.addWidget(rond)
            l.addLayout(m, 1)
            l.addWidget(passer)
            l.addWidget(faire)
            v.addWidget(c)
            self.lignes[cle] = (c, rond, e, passer, faire, texte, i + 1)
        self.fin = texte_simple('')
        v.addWidget(self.fin)
        v.addStretch(1)
        self.b_zero, fermer = QPushButton('Tout recommencer'), QPushButton('Fermer')
        self.b_zero.clicked.connect(self.zero)
        fermer.clicked.connect(self.reject)
        h = QHBoxLayout()
        for x in (self.b_zero, fermer):
            x.setAutoDefault(False)
        h.addWidget(self.b_zero)
        h.addStretch(1)
        h.addWidget(fermer)
        v.addLayout(h)
        self.montrer()

    def ajouter(self, d):
        if d and self.liste.findData(d) < 0:
            self.liste.addItem(lisible(d), d)

    def montrer(self):
        s = self.suivi.suivante()
        for cle, (c, rond, e, passer, faire, texte, n) in self.lignes.items():
            r = self.suivi.faits.get(cle)
            ici = cle == s
            coul = '#24566b' if ici else '#3f7d58' if r and r != PASSEE else '#8a8a8a'
            rond.setText('✓' if r and r != PASSEE else str(n))
            rond.setStyleSheet(f'background: {coul}; color: white; border-radius: 17px; font-size: 13pt; font-weight: bold')
            c.setStyleSheet('QFrame#etape { background: white; border-radius: 9px; border: %s }' % (
                '2px solid #24566b' if ici else '1px solid #ccc'))
            e.setText({None: texte, PASSEE: 'Étape passée'}.get(r, f'Fait {r}'))
            passer.setVisible(ici)
            faire.setText('Commencer' if ici else 'Refaire' if r and r != PASSEE else 'Ouvrir')
            faire.setStyleSheet('background: #24566b; color: white; font-weight: bold; padding: 6px 14px; '
                                'border-radius: 6px' if ici else '')
        c = self.suivi.cible()
        t = f'Les étapes suivantes travaillent dans « {lisible(c)} ».' if c != self.suivi.dossier else ''
        if not s:
            t = ('Le grand ménage est terminé. Refaites une sauvegarde : elle suivra les fichiers déplacés sans tout '
                 'recopier. « Ranger les documents » et « Dossiers vides ou en double », sur l’accueil, peuvent finir '
                 'le travail.')
        self.fin.setText(t)
        self.b_zero.setEnabled(bool(self.suivi.faits))

    # -------------------------------------------- actions

    def changer(self, *_):
        self.suivi.dossier = self.liste.currentData()
        self.montrer()

    def autre(self):
        d = QFileDialog.getExistingDirectory(self, 'Dossier à nettoyer', self.suivi.dossier)
        if not d:
            return
        t = rassembler.refus(d)
        if t:
            QMessageBox.warning(self, 'Dossier refusé', t)
            return
        self.ajouter(d)
        self.liste.setCurrentIndex(self.liste.findData(d))

    def zero(self):
        if self.confirmer(self, 'Tout recommencer', 'Oublier l’avancement du ménage pour ce dossier ?\n\nVos fichiers ne '
                          'changent pas.', 'Tout recommencer'):
            self.suivi.recommencer()
            self.montrer()

    def sans_sauvegarde(self, cle):
        """Vrai si l'on peut continuer. L'avertissement ne vient qu'une fois par ménage."""
        if cle == 'copie' or self.suivi.faits.get('copie', PASSEE) != PASSEE or self.suivi.etat.get('averti'):
            return True
        if not self.confirmer(self, 'Pas de sauvegarde', 'La sauvegarde de ce dossier n’est pas faite. Sans elle, une erreur '
                              'ou une panne pendant le ménage pourrait vous coûter des fichiers.\n\nContinuer sans '
                              'sauvegarde ?', 'Continuer sans sauvegarde'):
            return False
        self.suivi.etat['averti'] = True
        self.suivi.garder()
        return True

    def passer(self, cle):
        if cle != 'copie' or self.sans_sauvegarde(''):
            self.suivi.noter(cle, PASSEE)
            self.montrer()

    def faire(self, cle):
        if self.sans_sauvegarde(cle):
            self.choix = cle
            self.accept()

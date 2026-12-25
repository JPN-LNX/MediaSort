"""MediaSort - fenêtre « Faire la sauvegarde »."""
import json
import os

from PyQt5.QtCore import Qt
from PyQt5.QtWidgets import (QCheckBox, QComboBox, QDialog, QFileDialog, QGridLayout, QLabel, QLineEdit, QMessageBox,
                             QPushButton, QTreeWidgetItem, QVBoxLayout)

from . import copie as moteur
from . import core
from .doublons import taille
from .outils import ORANGE, ROUGE, VERT, arbre, boutons, executer, texte_simple

MONTRES = 500


def _fichier():
    return os.path.join(core.DONNEES, 'sauvegardes.json')


def destinations():
    """{dossier sauvegardé: dernière destination}"""
    try:
        with open(_fichier(), encoding='utf-8') as f:
            d = json.load(f)
        return d if isinstance(d, dict) else {}
    except (OSError, ValueError):
        return {}


def retenir(source, dest):
    try:
        os.makedirs(core.DONNEES, exist_ok=True)
        d = {**destinations(), source: dest}
        with open(_fichier(), 'w', encoding='utf-8') as f:
            json.dump(d, f)
    except OSError:                 # simple commodité : la sauvegarde, elle, est faite
        pass


def lisible(p):
    return os.fsencode(p).decode('utf-8', 'replace')


class FaireSauvegarde(QDialog):
    def __init__(self, source, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Faire la sauvegarde')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(960, 640)
        self.confirmer, self.plan, self.complete = confirmer, None, False
        self.source = QLineEdit(source)
        self.source.setReadOnly(True)
        self.b_source = QPushButton('Changer…')
        self.dest = QComboBox()
        self.b_dest, self.b_relire = QPushButton('Autre dossier…'), QPushButton('Actualiser')
        self.b_relire.setToolTip('Si vous venez de brancher une clé ou un disque')
        self.b_source.clicked.connect(self.changer)
        self.b_dest.clicked.connect(self.autre)
        self.b_relire.clicked.connect(lambda: self.lister())
        self.caches = QCheckBox('Avec les fichiers cachés (réglages des logiciels)')
        # dans le dossier personnel, ils changent sans arrêt et pèsent lourd
        self.caches.setChecked(os.path.realpath(source) != os.path.realpath(os.path.expanduser('~')))
        self.relire = QCheckBox('Relire aussi les anciennes copies : plus long, mais détecte un disque qui s’abîme')
        for c in (self.caches, self.relire):
            c.toggled.connect(self.oublier)
        g = QGridLayout()
        g.addWidget(QLabel('Sauvegarder :'), 0, 0)
        g.addWidget(self.source, 0, 1)
        g.addWidget(self.b_source, 0, 2)
        g.addWidget(QLabel('Sur :'), 1, 0)
        g.addWidget(self.dest, 1, 1)
        g.addWidget(self.b_dest, 1, 2)
        g.addWidget(self.b_relire, 1, 3)
        g.setColumnStretch(1, 1)
        self.etat, self.info = texte_simple(''), texte_simple('')
        self.arbre = arbre(['Fichier', 'Poids', 'Remarque'], (560, 100, 260))
        l = QVBoxLayout(self)
        l.addWidget(texte_simple('Copie les fichiers nouveaux ou modifiés sur une clé, une carte ou un disque, puis relit '
                                 'chaque copie. Vos fichiers ne changent pas, et rien n’est effacé dans la sauvegarde : une '
                                 'version remplacée est gardée dans « Anciennes versions ».'))
        l.addLayout(g)
        l.addWidget(self.etat)
        l.addWidget(self.caches)
        l.addWidget(self.relire)
        l.addWidget(self.arbre, 1)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Voir ce qui sera copié', self.avancer)
        l.addLayout(h)
        for b in (self.b_source, self.b_dest, self.b_relire):
            b.setAutoDefault(False)
        self.dest.currentIndexChanged.connect(self.oublier)
        self.lister()

    # -------------------------------------------- choix

    def lister(self, choisi=''):
        """Disques branchés, et la destination habituelle si elle est là."""
        habituel = choisi or self.destination() or destinations().get(self.source.text(), '')
        self.dest.blockSignals(True)
        self.dest.clear()
        for nom, p, libre in moteur.disques():
            self.dest.addItem(f'{lisible(nom)}   ({taille(libre)} libres)', p)
        if habituel and os.path.isdir(habituel):
            i = self.dest.findData(habituel)
            if i < 0:
                self.dest.insertItem(0, lisible(habituel), habituel)
                i = 0
            self.dest.setCurrentIndex(i)
        self.dest.blockSignals(False)
        self.oublier()

    def destination(self):
        return self.dest.currentData() or ''

    def meme_disque(self):
        try:
            return moteur.meme_disque(self.source.text(), self.destination())
        except OSError:                 # débranché entre-temps : la copie le dira
            return False

    def changer(self):
        d = QFileDialog.getExistingDirectory(self, 'Dossier à sauvegarder', self.source.text())
        if d:
            self.source.setText(d)
            self.lister()

    def autre(self):
        d = QFileDialog.getExistingDirectory(self, 'Sauvegarder dans', self.destination() or '/media')
        if d:
            self.lister(d)

    def oublier(self, *_):
        """Un réglage a changé : l'aperçu n'est plus valable."""
        self.plan = None
        self.arbre.clear()
        d = self.destination()
        if not d:
            t = 'Branchez une clé ou un disque, puis cliquez sur « Actualiser ».'
        else:
            q = moteur.cible(self.source.text(), d)
            j = moteur.derniere(q)
            t = (f'Dernière sauvegarde complète : le {j:%d/%m/%Y à %H:%M}.' if j else
                 'Pas encore de sauvegarde complète de ce dossier à cet endroit.')
            if self.meme_disque():
                t += ' Attention : c’est le même disque que l’original. S’il tombe en panne, vous perdrez les deux.'
        self.etat.setText(t)
        self.info.setText('')
        self.go.setText('Voir ce qui sera copié')
        self.go.setEnabled(bool(d))

    # -------------------------------------------- action

    def avancer(self):
        if self.plan:
            self.copier()
        else:
            self.analyser()

    def analyser(self):
        s, d = self.source.text(), self.destination()
        t = moteur.refus(s, d)
        if t:
            QMessageBox.warning(self, 'Sauvegarde impossible', t)
            return
        c, tout = self.caches.isChecked(), self.relire.isChecked()
        r, e = executer(self, 'Comparaison', lambda p, x: (moteur.analyser(s, d, c, tout, p, x),
                                                              moteur.shutil.disk_usage(d).free))
        if e:
            QMessageBox.critical(self, 'La comparaison a échoué', e)
            return
        self.montrer(*r)

    def montrer(self, plan, libre):
        self.arbre.clear()
        n = {}
        for t in plan.taches:
            n.setdefault(t.genre, []).append(t)
        titres = ((moteur.NOUVEAU, 'Nouveaux', VERT, ''),
                  (moteur.MODIFIE, 'Modifiés', VERT, 'l’ancienne version sera gardée'),
                  (moteur.DEPLACE, 'Déplacés ou renommés', VERT, 'la copie suivra, sans être refaite'))
        for g, titre, coul, note in titres:
            self.groupe(titre, coul, [(t.rel, taille(t.taille), '' if t.vers == t.rel else f'copié sous le nom {t.vers}')
                                      for t in n.get(g, ())], note)
        self.groupe('Non copiés', ROUGE, [(p, '', t) for p, t in plan.ignores], '')
        self.groupe('Absents de l’original, gardés dans la sauvegarde', ORANGE, [(p, '', '') for p in plan.disparus], '')
        place = plan.poids()
        t = (f'{len(plan.taches)} fichier(s) à copier ou à déplacer, {taille(place)}. {plan.a_jour} déjà à jour.')
        if plan.interrompu:
            t = 'Comparaison interrompue, liste incomplète. ' + t
        manque = place > libre * .98
        if manque:
            t += f' Il manque {taille(place - libre * .98)} sur ce disque.'
        elif not plan.taches:
            t += ' La sauvegarde est à jour.'
        self.info.setText(t)
        self.plan = plan
        self.go.setText(f'Sauvegarder {len(plan.taches)} fichier(s)' if plan.taches else 'Noter la sauvegarde comme à jour')
        self.go.setEnabled(not manque and not plan.interrompu)

    def groupe(self, titre, couleur, l, note):
        if not l:
            return
        h = QTreeWidgetItem([f'{titre} ({len(l)})', '', note])
        for c in range(3):
            h.setBackground(c, couleur)
        h.addChildren([QTreeWidgetItem([lisible(a), b, lisible(c or '')]) for a, b, c in l[:MONTRES]])
        if len(l) > MONTRES:
            h.addChild(QTreeWidgetItem([f'… et {len(l) - MONTRES} autres']))
        self.arbre.addTopLevelItem(h)
        h.setExpanded(len(l) <= 20)

    def copier(self):
        s, d = self.source.text(), self.destination()
        if self.meme_disque() and not self.confirmer(
                self, 'Même disque', 'La sauvegarde sera sur le même disque que l’original. Elle vous protège d’une fausse '
                'manœuvre, mais pas d’une panne ni d’un vol.\n\nContinuer quand même ?', 'Sauvegarder quand même'):
            return
        plan = self.plan
        r, e = executer(self, 'Sauvegarde', lambda p, x: moteur.sauvegarder(plan, p, x))
        n, v, err, complete = r or (0, 0, [e], False)
        retenir(s, d)
        self.complete = complete
        self.oublier()
        t = f'{n} fichier(s) sauvegardé(s), relu(s) et identique(s) à l’original.' if n else ''
        if v:
            t += f' {v} ancienne(s) version(s) gardée(s).'
        if complete:
            t += (f' Tout est sauvegardé, sauf {len(plan.ignores)} élément(s) indiqués dans la liste.' if plan.ignores else
                  ' La sauvegarde est complète.')
            t += ' Éjectez le disque avant de le débrancher.'
        else:
            t += ' La sauvegarde n’est pas complète : relancez-la, elle reprendra où elle s’est arrêtée.'
        self.info.setText(t.strip())
        self.groupe('Non copiés', ROUGE, [(p, '', x) for p, x in plan.ignores], '')
        self.groupe('Problèmes', ROUGE, [(x, '', '') for x in err], '')

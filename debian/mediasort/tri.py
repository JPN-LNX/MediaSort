"""MediaSort - « Tri rapide » : les photos défilent une par une, à droite on garde, à gauche on jette.

Rien n'est jeté pendant le tri : les photos écartées partent ensemble à la corbeille, à la fin, après accord."""
import json
import os
from collections import OrderedDict
from concurrent.futures import ThreadPoolExecutor

from PyQt5.QtCore import QPoint, Qt
from PyQt5.QtGui import QImage, QImageReader, QPixmap
from PyQt5.QtWidgets import QDialog, QHBoxLayout, QLabel, QMessageBox, QPushButton, QSizePolicy, QVBoxLayout

from . import core, doublons
from .fcopie import lisible
from .outils import executer, texte_simple

COTE, GESTE = 1800, 90          # taille maximale à l'écran ; glissement qui vaut une réponse, en pixels


def _fichier():
    return os.path.join(core.DONNEES, 'tri.json')


def _reprises():
    try:
        with open(_fichier(), encoding='utf-8') as f:
            d = json.load(f)
        return d if isinstance(d, dict) else {}
    except (OSError, ValueError):
        return {}


def reprise(racine):
    """Dernière photo déjà triée de ce dossier, ou ''."""
    p = _reprises().get(racine)
    return p if isinstance(p, str) else ''


def noter_reprise(racine, p):
    d = _reprises()
    d.pop(racine, None)
    if p:
        d[racine] = p
    try:
        os.makedirs(core.DONNEES, exist_ok=True)
        with open(_fichier(), 'w', encoding='utf-8') as f:
            json.dump(dict(list(d.items())[-50:]), f)
    except OSError:             # sans elle, on repart simplement du début
        pass


def lire_image(p):
    r = QImageReader(p)
    r.setAutoTransform(True)
    t = r.size()
    if t.isValid() and max(t.width(), t.height()) > COTE:
        r.setScaledSize(t.scaled(COTE, COTE, Qt.KeepAspectRatio))
    return r.read()


class Photo(QLabel):
    """La photo. Elle suit la souris ou le doigt ; lâchée assez loin, elle donne la réponse."""

    def __init__(self, geste):
        super().__init__()
        self.setAlignment(Qt.AlignCenter)
        self.setTextFormat(Qt.PlainText)
        self.setWordWrap(True)
        self.setMinimumSize(300, 200)
        self.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Ignored)
        self.setStyleSheet('background: #1c1c1c; color: white; font-size: 13pt')
        self.image, self.geste, self.depart = QImage(), geste, None

    def montrer(self, im, texte=''):
        self.image = im
        self.setText(texte)
        self.ajuster()

    def ajuster(self):
        if not self.image.isNull():
            self.setPixmap(QPixmap.fromImage(self.image.scaled(self.size(), Qt.KeepAspectRatio, Qt.SmoothTransformation)))

    def resizeEvent(self, e):
        self.ajuster()

    def mousePressEvent(self, e):
        self.depart = e.pos() if e.button() == Qt.LeftButton else None

    def mouseMoveEvent(self, e):
        if self.depart is not None:
            d = e.pos().x() - self.depart.x()
            self.setContentsMargins(max(0, 2 * d), 0, max(0, -2 * d), 0)

    def mouseReleaseEvent(self, e):
        a, self.depart = self.depart, None
        self.setContentsMargins(0, 0, 0, 0)
        if a is not None:
            d: QPoint = e.pos() - a
            if abs(d.x()) > GESTE and abs(d.x()) > 2 * abs(d.y()):
                self.geste(d.x() > 0)


class Tri(QDialog):
    def __init__(self, racine, recursif, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Tri rapide')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1000, 680)
        self.racine, self.recursif, self.confirmer, self.modifie = racine, recursif, confirmer, False
        self.l, self.i, self.debut, self.choix = [], 0, 0, {}      # choix : {indice: gardée ?}
        self.fil, self.images = ThreadPoolExecutor(2), OrderedDict()
        self.haut, self.photo, self.bas = texte_simple(''), Photo(self.repondre), texte_simple('')
        self.haut.setStyleSheet('font-weight: bold')
        self.b_jeter = self.bouton('←  Jeter', '#a23b2a', lambda: self.repondre(False))
        self.b_garder = self.bouton('Garder  →', '#3f7d58', lambda: self.repondre(True))
        self.b_retour = self.bouton('Revenir en arrière  ↑', '', self.revenir)
        self.b_debut = self.bouton('Recommencer au début', '', self.recommencer)
        self.b_fin = self.bouton('Terminer', '', self.reject)
        h, g = QHBoxLayout(), QHBoxLayout()
        for b in (self.b_jeter, self.b_garder):
            h.addWidget(b, 1)
        g.addWidget(self.b_retour)
        g.addWidget(self.b_debut)
        g.addStretch(1)
        g.addWidget(self.b_fin)
        v = QVBoxLayout(self)
        v.addWidget(self.haut)
        v.addWidget(self.photo, 1)
        v.addLayout(h)
        v.addWidget(self.bas)
        v.addLayout(g)

    def bouton(self, t, couleur, f):
        b = QPushButton(t)
        b.setAutoDefault(False)
        b.setFocusPolicy(Qt.NoFocus)            # les flèches du clavier restent à la fenêtre
        if couleur:
            b.setStyleSheet('QPushButton { background: %s; color: white; font-size: 14pt; font-weight: bold; padding: 10px; '
                            'border-radius: 8px } QPushButton:disabled { background: #999 }' % couleur)
        b.clicked.connect(f)
        return b

    def chercher(self):
        r, e = executer(self, 'Liste des photos', lambda p, s: sorted(
            x for x in core.lister(self.racine, self.recursif, s) if os.path.splitext(x)[1].lower() in core.PHOTOS))
        if e or not r:
            QMessageBox.information(self, 'Tri rapide', e or 'Aucune photo dans ce dossier.')
            return False
        self.l = r
        p = reprise(self.racine)
        self.i = sum(x <= p for x in r) if p else 0
        if self.i >= len(r):
            self.i = 0
        self.debut = self.i
        self.montrer()
        return True

    # -------------------------------------------- défilement

    def image(self, i):
        if i not in self.images:
            self.images[i] = self.fil.submit(lire_image, self.l[i])
            while len(self.images) > 8:
                self.images.popitem(last=False)
        return self.images[i]

    def jetees(self):
        return [self.l[i] for i, garde in sorted(self.choix.items()) if not garde]

    def montrer(self):
        n, fini = len(self.l), self.i >= len(self.l)
        j = len(self.jetees())
        self.visible = False
        if fini:
            self.haut.setText('Toutes les photos sont triées.')
            self.photo.montrer(QImage(), f'C’est fini !\n\n{len(self.choix) - j} photo(s) gardée(s), {j} à jeter.')
        else:
            p = self.l[self.i]
            im = self.image(self.i).result()
            self.visible = not im.isNull()
            self.photo.montrer(im, '' if self.visible else 'Cette photo ne peut pas être affichée ici.\n'
                                                           'Par prudence, elle ne peut être que gardée.')
            for k in range(self.i + 1, min(self.i + 4, n)):
                self.image(k)
            self.haut.setText(f'{self.i + 1} / {n}     {lisible(os.path.relpath(p, self.racine))}')
        self.b_jeter.setEnabled(self.visible)
        self.b_garder.setEnabled(not fini)
        self.b_retour.setEnabled(self.i > self.debut)
        self.b_debut.setVisible(self.debut > 0 and not self.choix)
        t = 'Flèche droite : garder. Flèche gauche : jeter. Flèche haut : revenir. '
        if self.debut and not self.choix:
            t = 'Le tri reprend où vous l’aviez laissé. ' + t
        self.bas.setText(t + (f'{j} photo(s) à jeter : rien ne part avant la fin.' if j else
                              'Vous pouvez arrêter quand vous voulez.'))
        self.b_fin.setText(f'Terminer et jeter {j} photo(s)…' if j else 'Terminer')

    def repondre(self, garder):
        if self.i >= len(self.l) or not garder and not self.visible:
            return
        self.choix[self.i] = garder
        self.i += 1
        self.montrer()

    def revenir(self):
        if self.i > self.debut:
            self.i -= 1
            self.choix.pop(self.i, None)
            self.montrer()

    def recommencer(self):
        self.i = self.debut = 0
        self.montrer()

    def keyPressEvent(self, e):
        # une touche restée enfoncée ne doit pas jeter dix photos
        if e.isAutoRepeat():
            return
        k = e.key()
        if k == Qt.Key_Right:
            self.repondre(True)
        elif k == Qt.Key_Left:
            self.repondre(False)
        elif k in (Qt.Key_Up, Qt.Key_Backspace):
            self.revenir()
        else:
            super().keyPressEvent(e)

    # -------------------------------------------- fin

    def reject(self):                           # bouton Terminer, touche Échap ou croix de la fenêtre
        if self.terminer():
            self.fil.shutdown(wait=False)
            super().reject()

    def terminer(self):
        """Propose la corbeille. Faux : l'utilisateur veut continuer le tri."""
        if not self.choix:
            return True
        l, reste = self.jetees(), set()
        if l:
            m = QMessageBox(QMessageBox.Question, 'Fin du tri', f'Mettre {len(l)} photo(s) à la corbeille '
                            f'({doublons.taille(doublons.poids(l))}) ?', parent=self)
            m.setInformativeText('Vous pourrez les restaurer tant que la corbeille n’est pas vidée.')
            oui = m.addButton('Mettre à la corbeille', QMessageBox.AcceptRole)
            non = m.addButton('Tout garder', QMessageBox.DestructiveRole)
            suite = m.addButton('Continuer le tri', QMessageBox.RejectRole)
            m.setDefaultButton(suite)
            m.setEscapeButton(suite)
            m.exec_()
            if m.clickedButton() not in (oui, non):
                return False
            if m.clickedButton() is oui:
                err = []
                for p in l:
                    try:
                        doublons.corbeille(p)
                        self.modifie = True
                    except OSError as e:
                        err.append(f'{lisible(p)} : {e.strerror}')
                        reste.add(p)
                doublons.signaler(self, err)
            else:
                reste = set(l)
        # le prochain tri reprend juste avant la première photo écartée mais restée en place
        k = min((self.l.index(p) for p in reste), default=self.i)
        noter_reprise(self.racine, self.l[k - 1] if 0 < k < len(self.l) else '')
        return True

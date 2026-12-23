"""MediaSort - comparer des photos semblables côte à côte."""
import os

from PyQt5.QtCore import QPointF, QRectF, Qt, pyqtSignal
from PyQt5.QtGui import QImageReader, QPainter
from PyQt5.QtWidgets import QDialog, QHBoxLayout, QLabel, QPushButton, QVBoxLayout, QWidget

from . import core
from .doublons import taille

ZOOM = 5


class Vue(QWidget):
    """Photo entière, ou agrandie autour d'un point exprimé en proportion de l'image."""
    clic = pyqtSignal(QPointF)

    def __init__(self):
        super().__init__()
        self.setMinimumSize(300, 260)
        self.setCursor(Qt.CrossCursor)
        self.im, self.point = None, None

    def montrer(self, p):
        r = QImageReader(p)
        r.setAutoTransform(True)
        im = r.read()
        self.im = None if im.isNull() else im
        self.update()

    def cadre(self):
        """(partie visible de l'image, place à l'écran)."""
        w, h = self.im.width(), self.im.height()
        e = min(self.width() / w, self.height() / h)
        if self.point is None:
            return QRectF(0, 0, w, h), QRectF((self.width() - w * e) / 2, (self.height() - h * e) / 2, w * e, h * e)
        e *= ZOOM
        lw, lh = min(w, self.width() / e), min(h, self.height() / e)
        x = max(0, min(w - lw, self.point.x() * w - lw / 2))
        y = max(0, min(h - lh, self.point.y() * h - lh / 2))
        return QRectF(x, y, lw, lh), QRectF((self.width() - lw * e) / 2, (self.height() - lh * e) / 2, lw * e, lh * e)

    def paintEvent(self, _):
        q = QPainter(self)
        if not self.im:
            q.drawText(self.rect(), Qt.AlignCenter, "Pas d'aperçu")
            return
        q.setRenderHint(QPainter.SmoothPixmapTransform)
        src, dst = self.cadre()
        if src.width() > 2 * dst.width():       # grande photo réduite : lissage propre
            q.drawImage(dst.topLeft(), self.im.copy(src.toRect()).scaled(
                dst.size().toSize(), Qt.IgnoreAspectRatio, Qt.SmoothTransformation))
        else:
            q.drawImage(dst, self.im, src)

    def mousePressEvent(self, e):
        if self.im:
            src, dst = self.cadre()
            x = src.x() + (e.x() - dst.x()) / dst.width() * src.width()
            y = src.y() + (e.y() - dst.y()) / dst.height() * src.height()
            self.clic.emit(QPointF(x / self.im.width(), y / self.im.height()))


class Comparer(QDialog):
    """`a_jeter[i]` : ensemble des photos à cocher dans le groupe i, ou None s'il n'a pas été examiné en entier."""

    def __init__(self, groupes, depart=0, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Comparer côte à côte')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1180, 760)
        self.groupes, self.a_jeter, self.i = groupes, [None] * len(groupes), depart
        self.titre = QLabel()
        self.titre.setStyleSheet('font-size: 13pt; font-weight: bold')
        aide = QLabel('Cliquez sur un détail, un visage par exemple, pour l’agrandir dans les deux photos. '
                      'Cliquez encore pour revenir. Rien n’est supprimé ici.')
        aide.setWordWrap(True)
        milieu, self.vues, self.textes, choix = QHBoxLayout(), [], [], []
        for cote in ('gauche', 'droite'):
            v, t, b = Vue(), QLabel(), QPushButton(f'Garder seulement celle de {cote}')
            v.clic.connect(self.agrandir)
            t.setWordWrap(True)
            t.setTextFormat(Qt.PlainText)
            c = QVBoxLayout()
            c.addWidget(v, 1)
            c.addWidget(t)
            c.addWidget(b)
            milieu.addLayout(c, 1)
            self.vues.append(v)
            self.textes.append(t)
            choix.append(b)
        choix[0].clicked.connect(lambda: self.choisir(0))
        choix[1].clicked.connect(lambda: self.choisir(1))
        self.b_gauche, self.b_droite = choix
        self.b_deux = QPushButton('Garder les deux')
        self.b_deux.clicked.connect(lambda: self.choisir(2))
        self.b_passer = QPushButton('Passer ce groupe')
        self.b_passer.clicked.connect(self.suivant)
        fin = QPushButton('Terminer')
        fin.clicked.connect(self.accept)
        bas = QHBoxLayout()
        bas.addWidget(self.b_passer)
        bas.addStretch(1)
        bas.addWidget(self.b_deux)
        bas.addStretch(1)
        bas.addWidget(fin)
        for b in (*choix, self.b_deux, self.b_passer, fin):
            b.setAutoDefault(False)
        l = QVBoxLayout(self)
        l.addWidget(self.titre)
        l.addWidget(aide)
        l.addLayout(milieu, 1)
        l.addLayout(bas)
        self.ouvrir()

    def ouvrir(self):
        """Commence un groupe : la photo proposée à gauche, la suivante à droite."""
        self.g = self.groupes[self.i]
        self.paire, self.reste = [self.g.chemins[0], self.g.chemins[1]], list(self.g.chemins[2:])
        self.jetees = set()
        self.montrer()

    def montrer(self):
        n = len(self.g.chemins)
        self.titre.setText(f'Groupe {self.i + 1} sur {len(self.groupes)} · {n} photos'
                           + (f', encore {len(self.reste)} à voir ensuite' if self.reste else ''))
        for p, v, t, b in zip(self.paire, self.vues, self.textes, (self.b_gauche, self.b_droite)):
            v.point = None
            v.montrer(p)
            t.setText(self.decrire(p))
            b.setObjectName('principal' if p == self.g.chemins[0] else '')
            b.style().unpolish(b)
            b.style().polish(b)

    def decrire(self, p):
        l = [os.path.basename(p) + (f'   ★ Proposée : {self.g.raison}' if p == self.g.chemins[0] else '')
             + ('   Fichier abîmé' if p in self.g.abimes else '')]
        pixels, net = self.g.details.get(p, (0, 0))
        mieux = max((x[1] for q, x in self.g.details.items() if q not in self.g.abimes), default=0)
        try:
            s = os.stat(p)
            l.append(' · '.join(x for x in (
                f'{pixels / 1e6:.1f} Mpx'.replace('.', ',') if pixels else '', taille(s.st_size),
                f'netteté {100 * net / mieux:.0f} %' if mieux and p not in self.g.abimes else '',
                f'modifiée le {core.dt.datetime.fromtimestamp(s.st_mtime):%d/%m/%Y}') if x))
        except OSError:
            l.append('introuvable')
        l.append(os.path.dirname(p))
        return '\n'.join(l)

    def agrandir(self, point):
        neuf = point if self.vues[0].point is None else None
        for v in self.vues:
            v.point = neuf
            v.update()

    def choisir(self, c):
        a, b = self.paire
        if c == 0:
            self.jetees.add(b)
        elif c == 1:
            self.jetees.add(a)
        if self.reste:
            # la photo gardée reste à gauche et affronte la suivante
            self.paire = [b if c == 1 else a, self.reste.pop(0)]
            self.montrer()
        else:
            self.a_jeter[self.i] = self.jetees
            self.suivant()

    def suivant(self):
        if self.i + 1 < len(self.groupes):
            self.i += 1
            self.ouvrir()
        else:
            self.accept()

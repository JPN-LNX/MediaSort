"""MediaSort - carte du monde sans Internet, avec les photos regroupées par endroit."""
import math
from collections import Counter

from PyQt5.QtCore import QPointF, QRectF, Qt, QUrl, pyqtSignal
from PyQt5.QtGui import QBrush, QColor, QDesktopServices, QFont, QPainter, QPen, QPolygonF
from PyQt5.QtWidgets import (QDialog, QHBoxLayout, QLabel, QListWidget, QListWidgetItem, QMessageBox, QPushButton,
                             QSplitter, QVBoxLayout, QWidget)

from . import geo

MER, TERRE, BORD, TEXTE, POINT = (QColor(c) for c in ('#cfe0ea', '#f4efe4', '#a9a290', '#4a4a45', '#d2603a'))


def projeter(la, lo):
    """Mercator, monde ramené à un carré de côté 1."""
    la = max(-84.0, min(84.0, la))
    return (lo + 180) / 360, 0.5 - math.log(math.tan(math.pi / 4 + math.radians(la) / 2)) / (2 * math.pi)


class Fond:
    """Contours et villes projetés, calculés une seule fois."""
    _f = None

    def __new__(cls):
        if cls._f is None:
            cls._f = f = super().__new__(cls)
            f.pays, f.villes = [], []
            for _, _, anneaux in geo.contours():
                for a in anneaux:
                    p = QPolygonF([QPointF(*projeter(a[i + 1], a[i])) for i in range(0, len(a), 2)])
                    f.pays.append((p, p.boundingRect()))
            f.villes = [(n, *projeter(la, lo), p) for n, _, la, lo, p in geo.villes()]
        return cls._f


class VueCarte(QWidget):
    choisi = pyqtSignal(list)

    def __init__(self, fichiers):
        super().__init__()
        self.setMinimumSize(420, 320)
        self.fond, self.pts = Fond(), [(*projeter(*f.gps), f) for f in fichiers]
        self.cx, self.cy, self.ech, self.actif, self.appui, self.bouge = .5, .4, 900.0, None, None, False
        self.groupes, self.ajuste = [], False

    def tout_voir(self):
        xs, ys = [p[0] for p in self.pts], [p[1] for p in self.pts]
        self.cx, self.cy = (min(xs) + max(xs)) / 2, (min(ys) + max(ys)) / 2
        self.ech = min(self.width() * .75 / max(max(xs) - min(xs), .002),
                       self.height() * .75 / max(max(ys) - min(ys), .002))
        self.borner()

    def borner(self):
        self.ech = max(self.width(), 300, min(self.ech, 3e6))
        self.cx, self.cy = min(1, max(0, self.cx)), min(1, max(0, self.cy))
        self.regrouper()
        self.update()

    def ecran(self, x, y):
        return (x - self.cx) * self.ech + self.width() / 2, (y - self.cy) * self.ech + self.height() / 2

    def regrouper(self):
        """Réunit les photos distantes de moins de 36 pixels."""
        g = {}
        for x, y, f in self.pts:
            k = int(x * self.ech / 36), int(y * self.ech / 36)
            for v in [(k[0] + i, k[1] + j) for i in (0, -1, 1) for j in (0, -1, 1)]:
                if v in g and math.hypot(g[v][0] - x, g[v][1] - y) * self.ech < 36:
                    g[v][2].append(f)
                    break
            else:
                while k in g:
                    k = k[0], k[1] + 0.5
                g[k] = [x, y, [f]]
        self.groupes = list(g.values())

    def zoomer(self, z, pos=None):
        px, py = (pos.x(), pos.y()) if pos else (self.width() / 2, self.height() / 2)
        x, y = self.cx + (px - self.width() / 2) / self.ech, self.cy + (py - self.height() / 2) / self.ech
        self.ech = max(self.width(), 300, min(self.ech * z, 3e6))
        self.cx, self.cy = x - (px - self.width() / 2) / self.ech, y - (py - self.height() / 2) / self.ech
        self.borner()

    def resizeEvent(self, e):
        if not self.ajuste:             # premier affichage
            self.ajuste = True
            self.tout_voir()
        else:
            self.borner()

    def rayon(self, n):
        return min(24, 9 + 3 * math.log2(n))

    def paintEvent(self, e):
        q, w, h = QPainter(self), self.width(), self.height()
        q.setRenderHint(QPainter.Antialiasing)
        q.fillRect(self.rect(), MER)
        vue = QRectF(self.cx - w / 2 / self.ech, self.cy - h / 2 / self.ech, w / self.ech, h / self.ech)
        q.save()
        q.translate(w / 2, h / 2)
        q.scale(self.ech, self.ech)
        q.translate(-self.cx, -self.cy)
        t = QPen(BORD, 1)
        t.setCosmetic(True)
        q.setPen(t)
        q.setBrush(TERRE)
        for p, b in self.fond.pays:
            if b.intersects(vue) and max(b.width(), b.height()) * self.ech > 1.5:
                q.drawPolygon(p)
        q.restore()
        # villes, de la plus grande à la plus petite, sans superposer les noms
        police = QFont(self.font())
        police.setPointSizeF(8.5)
        q.setFont(police)
        fm, pris, n = q.fontMetrics(), [], 0
        for x, y, l in self.groupes:
            sx, sy = self.ecran(x, y)
            r = self.rayon(len(l))
            pris.append(QRectF(sx - r, sy - r, 2 * r, 2 * r))
        seuil = 2e10 / self.ech ** 1.6
        for nom, x, y, pop in self.fond.villes:
            if pop < seuil or n >= 70:
                break
            if not vue.contains(x, y):
                continue
            sx, sy = self.ecran(x, y)
            r = QRectF(sx + 4, sy - fm.height() / 2, fm.horizontalAdvance(nom) + 4, fm.height())
            if any(r.intersects(o) for o in pris):
                continue
            pris.append(r)
            n += 1
            q.setPen(Qt.NoPen)
            q.setBrush(TEXTE)
            q.drawEllipse(QPointF(sx, sy), 2, 2)
            q.setPen(TEXTE)
            q.drawText(r, Qt.AlignVCenter | Qt.AlignLeft, nom)
        police.setBold(True)
        q.setFont(police)
        for g in self.groupes:
            sx, sy = self.ecran(g[0], g[1])
            r = self.rayon(len(g[2]))
            if not (-r < sx < w + r and -r < sy < h + r):
                continue
            q.setPen(QPen(QColor('#24566b') if g[2] is self.actif else Qt.white, 3 if g[2] is self.actif else 2))
            q.setBrush(QBrush(POINT))
            q.drawEllipse(QPointF(sx, sy), r, r)
            q.setPen(Qt.white)
            q.drawText(QRectF(sx - r, sy - r, 2 * r, 2 * r), Qt.AlignCenter, str(len(g[2])))

    def wheelEvent(self, e):
        self.zoomer(1.25 ** (e.angleDelta().y() / 120), e.pos())

    def mousePressEvent(self, e):
        self.appui, self.bouge = e.pos(), False

    def mouseMoveEvent(self, e):
        if self.appui is None:
            return
        d = e.pos() - self.appui
        if self.bouge or d.manhattanLength() > 5:
            self.bouge, self.appui = True, e.pos()
            self.cx -= d.x() / self.ech
            self.cy -= d.y() / self.ech
            self.borner()

    def mouseReleaseEvent(self, e):
        clic, self.appui = self.appui is not None and not self.bouge, None
        if clic:
            for g in reversed(self.groupes):
                sx, sy = self.ecran(g[0], g[1])
                if math.hypot(sx - e.x(), sy - e.y()) <= self.rayon(len(g[2])) + 3:
                    self.actif = g[2]
                    self.choisi.emit(g[2])
                    self.update()
                    break

    def mouseDoubleClickEvent(self, e):
        self.zoomer(2, e.pos())


class Carte(QDialog):
    def __init__(self, fichiers, apercu, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Carte des photos')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1150, 720)
        self.fichiers, self.choisies = fichiers, []
        self.vue = VueCarte(fichiers)
        self.vue.choisi.connect(self.montrer)
        self.titre = QLabel()
        self.titre.setTextFormat(Qt.PlainText)
        self.titre.setWordWrap(True)
        self.liste = QListWidget()
        self.apercu = apercu()
        self.liste.currentItemChanged.connect(lambda x, _: x and self.apercu.montrer(x.data(Qt.UserRole).chemin))
        self.b_liste = QPushButton('Afficher ces photos dans la liste')
        self.b_liste.clicked.connect(self.accept)
        self.b_osm = QPushButton('Voir l’endroit sur OpenStreetMap…')
        self.b_osm.setToolTip('Ouvre votre navigateur Internet')
        self.b_osm.clicked.connect(self.osm)
        d = QWidget()
        l = QVBoxLayout(d)
        for w, s in ((self.titre, 0), (self.liste, 1), (self.apercu, 2), (self.b_liste, 0), (self.b_osm, 0)):
            l.addWidget(w, s)
        s = QSplitter()
        s.addWidget(self.vue)
        s.addWidget(d)
        s.setSizes([830, 320])
        s.setStretchFactor(0, 1)
        h = QHBoxLayout()
        for t, f in (('Zoom +', lambda: self.vue.zoomer(1.6)), ('Zoom −', lambda: self.vue.zoomer(1 / 1.6)),
                     ('Tout voir', self.vue.tout_voir)):
            b = QPushButton(t)
            b.clicked.connect(lambda _, f=f: f())
            h.addWidget(b)
        h.addWidget(QLabel(f'{len(fichiers)} photos avec une position GPS. Molette : zoom. Glisser : déplacer.'), 1)
        a = QLabel('Villes : GeoNames, CC BY 4.0 · Contours : Natural Earth')
        a.setStyleSheet('color: gray; font-size: 8pt')
        h.addWidget(a)
        for b in self.findChildren(QPushButton):
            b.setAutoDefault(False)
        g = QVBoxLayout(self)
        g.addWidget(s, 1)
        g.addLayout(h)
        self.montrer(fichiers)

    def montrer(self, l):
        self.choisies = l
        lieux = Counter(f.lieu or 'Lieu inconnu' for f in l).most_common(4)
        self.titre.setText(f'{len(l)} photo(s)\n' + '\n'.join(f'{n} · {t}' for t, n in lieux))
        self.liste.clear()
        for f in sorted(l, key=lambda f: (str(f.prise or '9'), f.nom)):
            x = QListWidgetItem(f.nom)
            x.setData(Qt.UserRole, f)
            self.liste.addItem(x)
        self.liste.setCurrentRow(0)

    def osm(self):
        x = self.liste.currentItem()
        if not x:
            return
        la, lo = x.data(Qt.UserRole).gps
        m = QMessageBox(QMessageBox.Question, 'OpenStreetMap', 'Ouvrir cet endroit dans votre navigateur ?', parent=self)
        m.setInformativeText('La position de cette photo sera envoyée au site openstreetmap.org. La photo ne l’est pas.')
        o = m.addButton('Ouvrir le site', QMessageBox.AcceptRole)
        m.addButton('Ne rien faire', QMessageBox.RejectRole)
        m.exec_()
        if m.clickedButton() is o:
            QDesktopServices.openUrl(QUrl(f'https://www.openstreetmap.org/?mlat={la:.6f}&mlon={lo:.6f}#map=16/{la:.6f}/{lo:.6f}'))

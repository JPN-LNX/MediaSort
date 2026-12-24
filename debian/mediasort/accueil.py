"""MediaSort - écran d'accueil : un gros bouton par tâche."""
import os

from PyQt5.QtCore import QPointF, QRectF, Qt, pyqtSignal
from PyQt5.QtGui import QColor, QPainter, QPainterPath, QPen, QPixmap
from PyQt5.QtWidgets import (QCheckBox, QFrame, QGridLayout, QHBoxLayout, QLabel, QPushButton, QScrollArea,
                             QSizePolicy, QVBoxLayout, QWidget)

TOUS, MEDIAS = 'Tous les fichiers', 'Photos et vidéos'
# clé, titre, fichiers concernés, explication, couleur
TACHES = [
    ('doublons', 'Trouver les doublons', 'Tous les fichiers : photos, vidéos, musique, documents…',
     'Repère les fichiers en double pour libérer de la place', '#24566b'),
    ('dates', 'Corriger les dates', MEDIAS, 'Trouve les photos dont la date est fausse et la corrige', '#24566b'),
    ('renommer', 'Renommer', MEDIAS, 'Donne aux photos un nom clair, avec leur date', '#24566b'),
    ('ranger', 'Ranger par date', MEDIAS, 'Classe les photos dans des dossiers par année et par mois', '#24566b'),
    ('carte', 'Voir sur une carte', MEDIAS, 'Montre où les photos ont été prises', '#3f7d58'),
    ('sauvegarde', 'Vérifier une sauvegarde', TOUS, 'Dit si une copie contient bien tous vos fichiers', '#3f7d58'),
    ('abimes', 'Fichiers abîmés', 'Photos, vidéos, musique, documents, archives',
     'Repère les fichiers qui ne s’ouvrent plus', '#3f7d58'),
    ('place', 'Faire de la place', TOUS, 'Montre les fichiers les plus lourds et les vieilles vidéos', '#8a4b2a'),
    ('ratees', 'Trier les photos ratées', 'Photos', 'Regroupe les floues, les trop sombres et les captures d’écran',
     '#8a4b2a'),
    ('lieu', 'Ajouter un lieu', MEDIAS, 'Place sur la carte les photos qui n’ont pas de lieu', '#3f7d58'),
    ('musique', 'Trier la musique', 'Musique', 'Remplit les tags, renomme et range par artiste et album', '#6a4c93'),
    ('parcourir', 'Voir tous les fichiers', TOUS, 'Liste détaillée, avec toutes les options', '#6b6558'),
]


def icone(cle, couleur, cote=44):
    """Pictogramme blanc sur fond de couleur, dessiné sur une grille de 48."""
    pix = QPixmap(cote * 2, cote * 2)
    pix.fill(Qt.transparent)
    q = QPainter(pix)
    q.setRenderHint(QPainter.Antialiasing)
    q.scale(cote / 24, cote / 24)
    q.setPen(Qt.NoPen)
    q.setBrush(QColor(couleur))
    q.drawRoundedRect(QRectF(0, 0, 48, 48), 11, 11)
    q.setBrush(Qt.NoBrush)
    q.setPen(QPen(Qt.white, 3, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin))

    def trait(*p):
        c = QPainterPath(QPointF(*p[0]))
        for x in p[1:]:
            c.lineTo(*x)
        q.drawPath(c)
    if cle == 'dates':
        q.drawEllipse(QPointF(24, 24), 13, 13)
        trait((24, 16), (24, 24), (30, 28))
    elif cle == 'renommer':
        trait((13, 35), (15, 28), (30, 13), (35, 18), (20, 33), (13, 35))
        trait((26, 36), (36, 36))
    elif cle == 'ranger':
        trait((11, 35), (11, 14), (20, 14), (23, 18), (37, 18), (37, 35), (11, 35))
        trait((24, 22), (24, 31))
        trait((20, 27.5), (24, 31), (28, 27.5))
    elif cle == 'place':
        trait((11, 14), (37, 14))
        trait((11, 24), (29, 24))
        trait((11, 34), (20, 34))
    elif cle == 'ratees':
        q.drawRoundedRect(QRectF(11, 14, 26, 21), 3, 3)
        trait((19, 20), (29, 29))
        trait((29, 20), (19, 29))
    elif cle == 'lieu':
        c = QPainterPath(QPointF(20, 38))
        c.cubicTo(14, 30, 11, 26, 11, 21)
        c.cubicTo(11, 9, 29, 9, 29, 21)
        c.cubicTo(29, 26, 26, 30, 20, 38)
        q.drawPath(c)
        trait((36, 27), (36, 37))
        trait((31, 32), (41, 32))
    elif cle == 'musique':
        q.drawEllipse(QPointF(16, 33), 4.5, 4)
        q.drawEllipse(QPointF(32, 30), 4.5, 4)
        trait((20.5, 33), (20.5, 14), (36.5, 11), (36.5, 30))
    elif cle == 'dossier':
        trait((11, 35), (11, 14), (20, 14), (23, 18), (37, 18), (37, 35), (11, 35))
        trait((11, 24), (37, 24))
    elif cle == 'bilan':
        q.drawRoundedRect(QRectF(13, 12, 22, 26), 3, 3)
        trait((20, 10.5), (28, 10.5))
        trait((18.5, 25.5), (22.5, 29.5), (30, 21))
    elif cle == 'doublons':
        q.drawRoundedRect(QRectF(11, 11, 18, 20), 3, 3)
        trait((34, 18), (37, 18), (37, 38), (19, 38), (19, 36))
    elif cle == 'carte':
        c = QPainterPath(QPointF(24, 38))
        c.cubicTo(18, 30, 14, 26, 14, 20)
        c.cubicTo(14, 7, 34, 7, 34, 20)
        c.cubicTo(34, 26, 30, 30, 24, 38)
        q.drawPath(c)
        q.drawEllipse(QPointF(24, 20), 3.2, 3.2)
    elif cle == 'sauvegarde':
        trait((24, 10), (36, 14), (36, 24), (32, 32), (24, 38), (16, 32), (12, 24), (12, 14), (24, 10))
        trait((18.5, 23.5), (22.5, 27.5), (30, 19))
    elif cle == 'abimes':
        trait((24, 11), (38, 36), (10, 36), (24, 11))
        trait((24, 20), (24, 27))
        trait((24, 31.4), (24, 31.6))
    else:
        for y in (15, 24, 33):
            trait((12, y), (12.2, y))
            trait((19, y), (36, y))
    q.end()
    pix.setDevicePixelRatio(2)
    return pix


class BoutonTache(QPushButton):
    def __init__(self, cle, titre, concerne, texte, couleur):
        super().__init__()
        self.setObjectName('tache')
        self.setAccessibleName(titre)
        self.setAccessibleDescription(f'{concerne}. {texte}')
        self.setCursor(Qt.PointingHandCursor)
        self.setMinimumSize(210, 118)
        self.setSizePolicy(QSizePolicy.Expanding, QSizePolicy.Expanding)
        i, t, c, d = QLabel(), QLabel(titre), QLabel(concerne), QLabel(texte)
        i.setPixmap(icone(cle, couleur))
        t.setStyleSheet('font-size: 13pt; font-weight: bold')
        c.setStyleSheet(f'color: {couleur}; font-weight: bold')
        l, h = QVBoxLayout(self), QHBoxLayout()
        l.setContentsMargins(14, 12, 14, 8)
        l.setSpacing(6)
        h.setSpacing(12)
        h.addWidget(i)
        h.addWidget(t, 1)
        l.addLayout(h)
        l.addWidget(c)
        l.addWidget(d)
        for w in (i, t, c, d):
            w.setAttribute(Qt.WA_TransparentForMouseEvents)
        for w in (t, c, d):
            w.setWordWrap(True)
        l.addStretch(1)


class CheminCourt(QLabel):
    """Chemin sur une seule ligne, raccourci en son milieu s'il est trop long."""

    def __init__(self):
        super().__init__()
        self.complet = ''
        self.setTextFormat(Qt.PlainText)
        self.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Preferred)

    def regler(self, t):
        self.complet = t
        self.resizeEvent()

    def resizeEvent(self, _=None):
        self.setText(self.fontMetrics().elidedText(self.complet, Qt.ElideMiddle, self.width()))


class BoutonLarge(QPushButton):
    """Grande tuile du haut de l'écran : icône à gauche, textes à droite."""

    def __init__(self, cle, titre, couleur, *textes):
        super().__init__()
        self.setObjectName('tache')
        self.setAccessibleName(titre)
        self.setCursor(Qt.PointingHandCursor)
        self.setMinimumSize(300, 88)
        self.setSizePolicy(QSizePolicy.Expanding, QSizePolicy.Preferred)
        i, t = QLabel(), QLabel(titre)
        i.setPixmap(icone(cle, couleur))
        t.setStyleSheet('font-size: 13pt; font-weight: bold')
        l, v = QHBoxLayout(self), QVBoxLayout()
        l.setContentsMargins(16, 12, 16, 10)
        l.setSpacing(16)
        v.setSpacing(4)
        l.addWidget(i, 0, Qt.AlignTop)
        l.addLayout(v, 1)
        for w in (t, *textes):
            v.addWidget(w)
            w.setWordWrap(not isinstance(w, CheminCourt))
        v.addStretch(1)
        for w in (i, t, *textes):
            w.setAttribute(Qt.WA_TransparentForMouseEvents)


class Accueil(QScrollArea):
    tache = pyqtSignal(str)

    def __init__(self):
        super().__init__()
        self.setWidgetResizable(True)
        self.setFrameShape(QFrame.NoFrame)
        self.dossier = QLabel()
        self.dossier.setTextFormat(Qt.PlainText)
        self.dossier.setStyleSheet('color: #24566b; font-weight: bold')
        self.chemin = CheminCourt()
        self.changer = BoutonLarge('dossier', 'Dossier à traiter', '#24566b', self.dossier, self.chemin)
        concerne = QLabel('Doublons, dates, fichiers abîmés')
        concerne.setStyleSheet('color: #24566b; font-weight: bold')
        texte = 'Dit en un clic ce qui est à corriger dans ce dossier'
        self.bilan = BoutonLarge('bilan', 'Faire le bilan', '#24566b', concerne, QLabel(texte))
        self.bilan.setAccessibleDescription(texte)
        self.bilan.clicked.connect(lambda: self.tache.emit('bilan'))
        self.sous = QCheckBox('Avec tous ses sous-dossiers')
        self.message = QLabel()
        self.message.setTextFormat(Qt.PlainText)
        self.message.setStyleSheet('font-size: 13pt')
        haut = QHBoxLayout()
        haut.setSpacing(14)
        haut.addWidget(self.changer, 1)
        haut.addWidget(self.bilan, 1)
        grille = QGridLayout()
        grille.setSpacing(12)
        self.boutons = {}
        for i, (cle, titre, concerne, texte, couleur) in enumerate(TACHES):
            b = self.boutons[cle] = BoutonTache(cle, titre, concerne, texte, couleur)
            b.clicked.connect(lambda _, c=cle: self.tache.emit(c))
            grille.addWidget(b, i // 4, i % 4)
        w = QWidget()
        l = QVBoxLayout(w)
        l.setContentsMargins(26, 12, 26, 6)
        l.setSpacing(10)
        l.addLayout(haut)
        m = QHBoxLayout()
        m.addWidget(self.message, 1)
        m.addWidget(self.sous)
        l.addLayout(m)
        l.addLayout(grille, 1)
        self.setWidget(w)

    def montrer(self, chemin):
        self.dossier.setText((os.path.basename(chemin) or chemin) + ' (cliquez pour changer)')
        self.chemin.regler(chemin)
        self.changer.setToolTip(chemin)
        self.changer.setAccessibleDescription(chemin)

    def occupe(self, oui):
        for b in (*self.boutons.values(), self.bilan, self.changer, self.sous):
            b.setEnabled(not oui)

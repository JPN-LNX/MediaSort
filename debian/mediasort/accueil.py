"""MediaSort - écran d'accueil : un gros bouton par tâche, en quatre sections."""
import os

from PyQt5.QtCore import QPointF, QRectF, Qt, pyqtSignal
from PyQt5.QtGui import QColor, QPainter, QPainterPath, QPen, QPixmap
from PyQt5.QtWidgets import (QCheckBox, QFrame, QGridLayout, QHBoxLayout, QLabel, QPushButton, QScrollArea,
                             QSizePolicy, QVBoxLayout, QWidget)

BLEU, VERT, ORANGE, VIOLET = '#24566b', '#3f7d58', '#b3561c', '#6a4c93'
# titre de la section, couleur, [(clé, titre, explication)]
SECTIONS = [
    ('Tous les fichiers', VERT, [
        ('doublons', 'Trouver les doublons', 'Photos, vidéos, musique, documents…'),
        ('rassembler', 'Tout rassembler', 'Réunit au même endroit les fichiers éparpillés'),
        ('copie', 'Faire la sauvegarde', 'Copie vos fichiers sur une clé ou un disque'),
        ('sauvegarde', 'Vérifier une sauvegarde', 'Dit si une copie contient bien tout'),
        ('abimes', 'Fichiers abîmés', 'Fichiers qui ne s’ouvrent plus'),
        ('place', 'Faire de la place', 'Fichiers les plus lourds, vieilles vidéos'),
        ('dossiers', 'Dossiers vides ou en double', 'Trouve les dossiers inutiles'),
        ('documents', 'Ranger les documents', 'Factures, banque, santé, impôts…'),
    ]),
    ('Images et vidéos', ORANGE, [
        ('dates', 'Corriger les dates', 'Trouve les dates fausses et les corrige'),
        ('renommer', 'Renommer', 'Donne aux photos un nom clair, avec leur date'),
        ('ranger', 'Ranger par date', 'Un dossier par année et par mois'),
        ('carte', 'Voir sur une carte', 'Montre où les photos ont été prises'),
        ('lieu', 'Ajouter un lieu', 'Place sur la carte les photos sans lieu'),
        ('tri', 'Tri rapide', 'Une par une : à droite garder, à gauche jeter'),
        ('ratees', 'Trier les photos ratées', 'Floues, trop sombres, captures d’écran'),
    ]),
    ('Musique', VIOLET, [
        ('musique', 'Modifier les tags', 'Tags, pochettes, contrôle, Internet'),
        ('musique_genres', 'Compléter les genres', 'Un morceau à la fois, avec une liste'),
        ('musique_noms', 'Renommer les morceaux', 'Donne un nom clair, d’après les tags'),
        ('musique_ranger', 'Ranger par artiste et album', 'Classe les morceaux dans des dossiers'),
    ]),
]
EN_HAUT = [('menage', 'Grand ménage', 'Pas à pas : sauver, trier, ranger'),
           ('parcourir', 'Voir tous les fichiers', 'Liste détaillée, avec toutes les options')]
COLONNES = 4


def icone(cle, couleur, cote=34):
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
    elif cle == 'musique_genres':
        trait((12, 13), (24, 13), (36, 25), (25, 36), (12, 23), (12, 13))
        trait((18.4, 19), (18.6, 19))
    elif cle in ('renommer', 'musique_noms'):
        trait((13, 35), (15, 28), (30, 13), (35, 18), (20, 33), (13, 35))
        trait((26, 36), (36, 36))
    elif cle in ('ranger', 'musique_ranger'):
        trait((11, 35), (11, 14), (20, 14), (23, 18), (37, 18), (37, 35), (11, 35))
        trait((24, 22), (24, 31))
        trait((20, 27.5), (24, 31), (28, 27.5))
    elif cle == 'rassembler':
        q.drawEllipse(QPointF(24, 24), 4, 4)
        for a, b in (((11, 11), (18, 18)), ((37, 11), (30, 18)), ((11, 37), (18, 30)), ((37, 37), (30, 30))):
            trait(a, b)
            trait((b[0], a[1] + (b[1] - a[1]) * .4), b, (a[0] + (b[0] - a[0]) * .4, b[1]))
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
    elif cle == 'copie':
        trait((13, 27), (13, 37), (35, 37), (35, 27))
        trait((24, 11), (24, 29))
        trait((17.5, 22.5), (24, 29), (30.5, 22.5))
    elif cle == 'menage':
        trait((34, 11), (24, 24))
        trait((17, 22), (28, 30), (22, 38), (10, 31), (17, 22))
        trait((17, 34.5), (20, 30))
    elif cle == 'tri':
        q.drawRoundedRect(QRectF(17, 12, 14, 24), 2, 2)
        trait((12, 19), (8, 24), (12, 29))
        trait((36, 19), (40, 24), (36, 29))
    elif cle == 'documents':
        trait((14, 11), (28, 11), (34, 17), (34, 37), (14, 37), (14, 11))
        trait((20, 21), (28, 21))
        trait((20, 26), (28, 26))
        trait((20, 31), (25, 31))
    elif cle == 'dossiers':
        trait((10, 31), (10, 13), (17, 13), (20, 17), (31, 17), (31, 31), (10, 31))
        trait((36, 22), (38, 22), (38, 37), (17, 37), (17, 36))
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


class BoutonTache(QPushButton):
    """Tuile : icône à gauche, titre et explications à droite."""

    def __init__(self, cle, titre, couleur, *textes):
        super().__init__()
        self.setObjectName('tache')
        self.setAccessibleName(titre)
        self.setAccessibleDescription(' '.join(w.text() for w in textes))
        self.setCursor(Qt.PointingHandCursor)
        self.setMinimumSize(200, 62)
        self.setSizePolicy(QSizePolicy.Expanding, QSizePolicy.Expanding)
        i, t = QLabel(), QLabel(titre)
        i.setPixmap(icone(cle, couleur))
        t.setStyleSheet('font-size: 11pt; font-weight: bold')
        l, v = QHBoxLayout(self), QVBoxLayout()
        l.setContentsMargins(9, 5, 5, 5)
        l.setSpacing(9)
        v.setSpacing(2)
        l.addWidget(i)
        l.addLayout(v, 1)
        v.addStretch(1)
        for w in (t, *textes):
            v.addWidget(w)
            w.setWordWrap(not isinstance(w, CheminCourt))
        v.addStretch(1)
        for w in (i, t, *textes):
            w.setAttribute(Qt.WA_TransparentForMouseEvents)


class Section(QFrame):
    """Bandeau de couleur portant le titre, puis les tuiles sur quatre colonnes."""

    def __init__(self, titre, couleur, tuiles, bas=None):
        super().__init__()
        self.setObjectName('section')
        c = QColor(couleur)
        self.setStyleSheet(f'QFrame#section {{ border: 1px solid {couleur}; border-radius: 12px; '
                           f'background: rgba({c.red()}, {c.green()}, {c.blue()}, 38); }}')
        t = QLabel(titre)
        t.setWordWrap(True)
        t.setAlignment(Qt.AlignCenter)
        t.setFixedWidth(100)
        t.setStyleSheet(f'background: {couleur}; color: white; font-size: 12pt; font-weight: bold; padding: 6px; '
                        'border-top-left-radius: 11px; border-bottom-left-radius: 11px')
        l, g = QHBoxLayout(self), QGridLayout()
        l.setContentsMargins(0, 0, 0, 0)
        l.setSpacing(0)
        l.addWidget(t)
        l.addLayout(g, 1)
        g.setContentsMargins(8, 7, 8, 7)
        g.setSpacing(7)
        for i, w in enumerate(tuiles):
            g.addWidget(w, i // COLONNES, i % COLONNES)
        for i in range(COLONNES):
            g.setColumnStretch(i, 1)
        if bas:
            g.addWidget(bas, 1, 0, 1, COLONNES)


class Accueil(QScrollArea):
    tache = pyqtSignal(str)

    def __init__(self):
        super().__init__()
        self.setWidgetResizable(True)
        self.setFrameShape(QFrame.NoFrame)
        self.dossier = QLabel()
        self.dossier.setTextFormat(Qt.PlainText)
        self.dossier.setStyleSheet('font-weight: bold')
        self.chemin = CheminCourt()
        self.changer = BoutonTache('dossier', 'Dossier à traiter', BLEU, self.dossier, self.chemin)
        self.bilan = BoutonTache('bilan', 'Faire le bilan', BLEU,
                                 QLabel('Doublons, dates douteuses, fichiers abîmés'))
        self.bilan.clicked.connect(lambda: self.tache.emit('bilan'))
        self.sous = QCheckBox('Avec tous ses sous-dossiers')
        self.message = QLabel()
        self.message.setTextFormat(Qt.PlainText)
        self.message.setWordWrap(True)
        cote = QWidget()
        c = QHBoxLayout(cote)
        c.setContentsMargins(4, 0, 4, 0)
        c.addWidget(self.sous)
        c.addWidget(self.message, 1)
        w = QWidget()
        l = QVBoxLayout(w)
        l.setContentsMargins(20, 10, 20, 4)
        l.setSpacing(8)
        self.boutons = {}
        for _, couleur, taches in (('', BLEU, EN_HAUT), *SECTIONS):
            for cle, nom, texte in taches:
                b = self.boutons[cle] = BoutonTache(cle, nom, couleur, QLabel(texte))
                b.clicked.connect(lambda _, c=cle: self.tache.emit(c))
        l.addWidget(Section('Dossier et bilan', BLEU, [self.changer, self.bilan, *(self.boutons[t[0]] for t in EN_HAUT)],
                            cote), 1)
        for titre, couleur, taches in SECTIONS:
            n = (len(taches) + COLONNES - 1) // COLONNES
            l.addWidget(Section(titre, couleur, [self.boutons[t[0]] for t in taches]), n)
        self.setWidget(w)

    def montrer(self, chemin):
        self.dossier.setText((os.path.basename(chemin) or chemin) + ' (changer)')
        self.chemin.regler(chemin)
        self.changer.setToolTip(chemin)
        self.changer.setAccessibleDescription(chemin)

    def occupe(self, oui):
        for b in (*self.boutons.values(), self.bilan, self.changer, self.sous):
            b.setEnabled(not oui)

"""Dessine l'icône « Néon » en PNG, avec les coordonnées de neon.svg."""
import os
import sys
from PyQt5.QtCore import QRectF, Qt
from PyQt5.QtGui import QColor, QGuiApplication, QImage, QPainter, QPainterPath, QPen
app = QGuiApplication([])
for n in (16, 22, 24, 32, 48, 64, 128, 256, 512):
    im = QImage(n, n, QImage.Format_ARGB32_Premultiplied)
    im.fill(Qt.transparent)
    q = QPainter(im)
    q.setRenderHint(QPainter.Antialiasing)
    q.scale(n / 72, n / 72)
    q.translate(-18, -18)
    q.setPen(Qt.NoPen)
    q.setBrush(QColor('#12101F'))
    q.drawRoundedRect(QRectF(18, 18, 72, 72), 20, 20)
    q.setBrush(Qt.NoBrush)
    plume = lambda c, l: q.setPen(QPen(QColor(c), l, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin))
    a = QPainterPath()
    a.moveTo(37, 64); a.quadTo(31, 64, 31, 58); a.lineTo(31, 37); a.quadTo(31, 31, 37, 31)
    a.lineTo(58, 31); a.quadTo(64, 31, 64, 37)
    plume('#FF2BD6', 4.8); q.drawPath(a)
    plume('#39FF14', 4.8); q.drawRoundedRect(QRectF(43, 43, 33, 33), 7, 7)
    b = QPainterPath()
    b.moveTo(50.5, 59.5); b.lineTo(57, 66); b.lineTo(68.5, 53.5)
    plume('#39FF14', 6.2); q.drawPath(b)
    q.end()
    d = os.path.join(sys.argv[1], f'{n}x{n}', 'apps')
    os.makedirs(d, exist_ok=True)
    im.save(os.path.join(d, 'mediasort.png'))

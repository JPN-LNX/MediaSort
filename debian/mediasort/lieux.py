"""MediaSort - inscrire une position GPS dans les photos et vidéos qui n'en ont pas."""
import bisect
import datetime as dt
import os
import re
import shutil
import subprocess

from PyQt5.QtCore import Qt, QTimer
from PyQt5.QtWidgets import (QCheckBox, QDialog, QHBoxLayout, QLabel, QLineEdit, QListWidget, QListWidgetItem,
                             QMessageBox, QPushButton, QSplitter, QTreeWidget, QTreeWidgetItem, QVBoxLayout, QWidget)

from . import core, dates, doublons, geo
from .outils import arbre, boutons, executer, ouvrir, texte_simple

ECART = dt.timedelta(hours=3)
ECRIVABLES = dates.ECRIVABLES - {'.gif'}


def suggestions(sans, avec):
    """{chemin: (fichier localisé, écart)} : la photo localisée la plus proche dans le temps, à 3 h au plus."""
    l = sorted((f.prise, f.chemin, f) for f in avec if f.gps and f.prise)
    heures, res = [x[0] for x in l], {}
    for f in sans:
        if not f.prise:
            continue
        i = bisect.bisect_left(heures, f.prise)
        proches = [(abs(x[0] - f.prise), x[2]) for x in l[max(0, i - 1):i + 1]]
        if proches:
            e, g = min(proches, key=lambda x: x[0])
            if e <= ECART:
                res[f.chemin] = g, e
    return res


def _balises(f, la, lo):
    if f.video:
        return [f'-Keys:GPSCoordinates={la:.6f}, {lo:.6f}']
    return [f'-GPS:GPSLatitude={abs(la):.6f}', f'-GPS:GPSLatitudeRef={"S" if la < 0 else "N"}',
            f'-GPS:GPSLongitude={abs(lo):.6f}', f'-GPS:GPSLongitudeRef={"W" if lo < 0 else "E"}']


def _ecrire(lot):
    args = []
    for f, la, lo in lot:
        args += _balises(f, la, lo) + [f.chemin, '-execute']
    with dates._args_fichier(args) as a:
        r = subprocess.run(['exiftool', '-@', a.name, '-common_args', '-q', '-P', '-overwrite_original',
                            '-api', 'LargeFileSupport=1', '-charset', 'filename=UTF8'],
                           stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
    return {m[2]: m[1] for m in re.finditer(r'^Error: (.*) - (/.*)$', r.stderr.decode('utf-8', 'replace'), re.M)}


def restaurer(o, p):
    """Remet l'original si l'écriture a changé le fichier sans aboutir."""
    if o and core.empreinte(o) != core.empreinte(p):
        shutil.copy2(o, p + '.mediasort-tmp')
        os.replace(p + '.mediasort-tmp', p)


def appliquer(lot, garder=True, progression=None, stop=None, taille_lot=20):
    """`lot` : [(Fichier, latitude, longitude)]. Une position existante n'est jamais remplacée."""
    n, erreurs = 0, []
    with core.Journal(f'Lieu ajouté à {len(lot)} fichier(s)') as j:
        coffre = os.path.join(core.DOSSIER_ORIGINAUX, j.nom)
        for i in range(0, len(lot), taille_lot):
            if stop and stop():
                break
            groupe, originaux, heures = [], {}, {}
            actuels = {x.chemin: x for x in core.lire([f.chemin for f, _, _ in lot[i:i + taille_lot]], '/')}
            for k, (f, la, lo) in enumerate(lot[i:i + taille_lot]):
                x = actuels.get(f.chemin)
                if not x or x.gps:
                    erreurs.append(f'{f.nom} : ' + ('a déjà une position, laissé tel quel' if x else 'introuvable'))
                    continue
                if f.ext not in ECRIVABLES:
                    erreurs.append(f'{f.nom} : le format {f.ext[1:].upper()} ne permet pas d’écrire un lieu')
                    continue
                try:
                    o = ''
                    if garder:
                        os.makedirs(coffre, exist_ok=True)
                        o = os.path.join(coffre, f'{i + k:06d}{f.ext}')
                        core.copier_sur(f.chemin, o)
                    j.noter(op='date', fichier=f.chemin, original=o)
                    originaux[f.chemin] = o
                    st = os.stat(f.chemin)
                    heures[f.chemin] = st.st_atime_ns, st.st_mtime_ns
                    groupe.append((f, la, lo))
                except OSError as e:
                    erreurs.append(f'{f.nom} : laissé tel quel, copie de l’original impossible ({e.strerror})')
            messages = _ecrire(groupe) if groupe else {}
            relus = {x.chemin: x for x in core.lire([f.chemin for f, _, _ in groupe], '/')} if groupe else {}
            for f, la, lo in groupe:
                x = relus.get(f.chemin)
                try:
                    if x and x.gps and abs(x.gps[0] - la) < 1e-3 and abs(x.gps[1] - lo) < 1e-3:
                        os.utime(f.chemin, ns=heures[f.chemin])     # ExifTool arrondit à la seconde
                        j.noter(op='date_ok', fichier=f.chemin, empreinte=core.empreinte(f.chemin))
                        f.gps, f.ville, f.pays, f.taille = x.gps, x.ville, x.pays, x.taille
                        n += 1
                        continue
                    restaurer(originaux[f.chemin], f.chemin)
                    erreurs.append(f'{f.nom} : lieu non écrit, original remis en place'
                                   + (f' ({messages[f.chemin]})' if f.chemin in messages else ''))
                except OSError as e:
                    erreurs.append(f'{f.nom} : {e.strerror}')
            if progression:
                progression('Écriture des lieux', min(i + taille_lot, len(lot)), len(lot))
    return n, erreurs


class Lieux(QDialog):
    def __init__(self, fichiers, apercu, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Ajouter un lieu')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1120, 680)
        self.confirmer, self.resume, self.erreurs, self.choix = confirmer, '', [], {}
        self.f = [f for f in fichiers if f.media and not f.gps and f.ext in ECRIVABLES]
        self.f.sort(key=lambda f: (f.dossier, f.prise or f.modif, f.nom))
        self.idees = suggestions(self.f, fichiers)

        self.arbre = arbre(['Photo sans lieu', 'Prise de vue', 'Lieu à inscrire', 'Proposition'], (230, 130, 170, 250))
        self.arbre.setRootIsDecorated(False)
        self.arbre.setSelectionMode(QTreeWidget.ExtendedSelection)
        self.arbre.itemDoubleClicked.connect(ouvrir)
        for f in self.f:
            g = self.idees.get(f.chemin)
            t = ''
            if g:
                m = int(g[1].total_seconds() // 60)
                t = f'{g[0].lieu or "même endroit"}, photo prise à {m} min d’écart'
            x = QTreeWidgetItem([f.nom, f'{f.prise:%d/%m/%Y %H:%M}' if f.prise else 'inconnue', '', t])
            x.setData(0, Qt.UserRole, f.chemin)
            x.setToolTip(0, f.chemin)
            x.setToolTip(3, t)
            self.arbre.addTopLevelItem(x)
        self.apercu = apercu()
        self.arbre.currentItemChanged.connect(lambda x, _: x and self.apercu.montrer(x.data(0, Qt.UserRole)))
        self.arbre.itemSelectionChanged.connect(self.maj)

        self.saisie = QLineEdit()
        self.saisie.setPlaceholderText('Ville, par exemple « Annecy » ou « Vienne, France »')
        self.saisie.setClearButtonEnabled(True)
        self.villes = QListWidget()
        self.attente = QTimer(self)
        self.attente.setSingleShot(True)
        self.attente.setInterval(200)
        self.attente.timeout.connect(self.chercher)
        self.saisie.textChanged.connect(lambda: self.attente.start())
        self.villes.currentRowChanged.connect(self.maj)
        self.villes.itemDoubleClicked.connect(self.attribuer)
        self.b_donner = QPushButton('Donner ce lieu à la sélection')
        self.b_donner.clicked.connect(self.attribuer)
        self.b_oter = QPushButton('Retirer le lieu choisi')
        self.b_oter.clicked.connect(self.oter)
        self.b_tout = QPushButton('Tout sélectionner')
        self.b_tout.clicked.connect(self.arbre.selectAll)
        self.b_idees = QPushButton(f'Utiliser les propositions ({len(self.idees)})')
        self.b_idees.setToolTip('Donne à chaque photo le lieu de la photo localisée la plus proche dans le temps')
        self.b_idees.clicked.connect(self.proposer)
        self.b_idees.setEnabled(bool(self.idees))
        for b in (self.b_donner, self.b_oter, self.b_tout, self.b_idees):
            b.setAutoDefault(False)
        droite = QWidget()
        d = QVBoxLayout(droite)
        d.setContentsMargins(0, 0, 0, 0)
        d.addWidget(QLabel('<b>2.</b> Cherchez une ville :'))
        d.addWidget(self.saisie)
        d.addWidget(self.villes, 1)
        d.addWidget(self.b_donner)
        d.addWidget(self.apercu, 1)
        gauche = QWidget()
        g = QVBoxLayout(gauche)
        g.setContentsMargins(0, 0, 0, 0)
        g.addWidget(QLabel('<b>1.</b> Sélectionnez les photos (Ctrl ou Maj pour en choisir plusieurs) :'))
        g.addWidget(self.arbre, 1)
        h = QHBoxLayout()
        for b in (self.b_tout, self.b_idees, self.b_oter):
            h.addWidget(b)
        h.addStretch(1)
        g.addLayout(h)
        s = QSplitter()
        s.addWidget(gauche)
        s.addWidget(droite)
        s.setSizes([780, 340])
        self.garder = QCheckBox('Garder une copie des originaux, pour pouvoir tout annuler avec Ctrl+Z')
        self.garder.setChecked(True)
        self.info = texte_simple('')
        l = QVBoxLayout(self)
        l.addWidget(texte_simple('Inscrit un lieu dans les photos et vidéos qui n’en ont pas, pour les retrouver sur la '
                                 'carte. Une ville donne la position de son centre. Vous pouvez aussi saisir des '
                                 'coordonnées, par exemple « 45.8992, 6.1294 ».'))
        l.addWidget(s, 1)
        l.addWidget(self.garder)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Inscrire les lieux', self.lancer)
        l.addLayout(h)
        self.maj()

    def chercher(self):
        self.villes.clear()
        t = self.saisie.text()
        c = geo.coordonnees(t)
        if c:
            ville, pays = geo.lieu(*c)
            x = QListWidgetItem(f'{c[0]:.5f}, {c[1]:.5f}' + (f'\nprès de {ville}, {pays}' if ville else ''))
            x.setData(Qt.UserRole, (*c, ville or f'{c[0]:.4f}, {c[1]:.4f}'))
            self.villes.addItem(x)
        else:
            l = geo.chercher(t)
            for v in l:
                r = geo.repere(v) if sum(x[0] == v[0] and x[1] == v[1] for x in l) > 1 else ''
                x = QListWidgetItem(f'{v[0]}, {geo.nom_pays(v[1])}' + (f' ({r})' if r else ''))
                x.setData(Qt.UserRole, (v[2], v[3], f'{v[0]}, {geo.nom_pays(v[1])}'))
                self.villes.addItem(x)
            if not l and len(t.strip()) > 1:
                x = QListWidgetItem('Aucune ville trouvée : essayez une ville voisine, ou des coordonnées')
                x.setFlags(Qt.NoItemFlags)
                self.villes.addItem(x)
                return self.maj()
        if self.villes.count():
            self.villes.setCurrentRow(0)
        self.maj()

    def attribuer(self, *_):
        x = self.villes.currentItem()
        v = x and x.data(Qt.UserRole)
        if v:
            for i in self.arbre.selectedItems():
                self.choix[i.data(0, Qt.UserRole)] = (v[0], v[1])
                i.setText(2, v[2])
            self.maj()

    def proposer(self):
        for i in range(self.arbre.topLevelItemCount()):
            x = self.arbre.topLevelItem(i)
            p = x.data(0, Qt.UserRole)
            if p in self.idees and p not in self.choix:
                g = self.idees[p][0]
                self.choix[p] = g.gps
                x.setText(2, g.lieu or f'{g.gps[0]:.4f}, {g.gps[1]:.4f}')
        self.maj()

    def oter(self):
        for i in self.arbre.selectedItems():
            self.choix.pop(i.data(0, Qt.UserRole), None)
            i.setText(2, '')
        self.maj()

    def maj(self, *_):
        s, v = self.arbre.selectedItems(), self.villes.currentItem()
        self.b_donner.setEnabled(bool(s and v and v.data(Qt.UserRole)))
        self.b_oter.setEnabled(any(i.data(0, Qt.UserRole) in self.choix for i in s))
        n = len(self.choix)
        self.info.setText(f'{len(self.f)} photo(s) et vidéo(s) sans lieu, {n} avec un lieu choisi. L’image et la date ne '
                          'changent pas.')
        self.go.setEnabled(n > 0)
        self.go.setText(f'Inscrire {n} lieu(x)' if n else 'Inscrire les lieux')

    def lancer(self):
        lot, g = [(f, *self.choix[f.chemin]) for f in self.f if f.chemin in self.choix], self.garder.isChecked()
        place = sum(f.taille for f, _, _ in lot)
        if g and place > dates.place_libre() * 0.95:
            QMessageBox.warning(self, 'Place insuffisante', 'Il n’y a pas assez de place dans votre dossier personnel '
                                f'pour garder les originaux ({doublons.taille(place)}). Choisissez moins de photos.')
            return
        t = f'Un lieu va être inscrit dans {len(lot)} fichier(s).\n\n'
        t += ('Vous pourrez annuler avec Ctrl+Z.' if g else
              'ATTENTION : sans copie des originaux, ce ne sera pas annulable.')
        if not self.confirmer(self, 'Ajouter un lieu', t, 'Inscrire'):
            return
        r, e = executer(self, 'Écriture des lieux', lambda p, s: appliquer(lot, g, p, s))
        n, self.erreurs = r or (0, [e])
        self.resume = f'Lieu inscrit dans {n} fichier(s).'
        self.accept()

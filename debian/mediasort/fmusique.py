"""MediaSort - fenêtre « Trier la musique »."""
import os

from PyQt5.QtCore import Qt, QTimer, QUrl, pyqtSignal
from PyQt5.QtGui import QBrush, QColor, QDesktopServices
from PyQt5.QtWidgets import (QAbstractItemView, QCheckBox, QComboBox, QDialog, QFileDialog, QFrame, QGridLayout,
                             QHBoxLayout, QLabel, QLineEdit, QMessageBox, QPlainTextEdit, QPushButton, QScrollArea,
                             QSplitter, QStyle, QTableWidget, QTableWidgetItem, QTreeWidgetItem, QVBoxLayout, QWidget)

from . import controle, dates, doublons, musique
from .fgenres import Completer, completer
from .fmusique_outils import IMAGE, MODIFIE, Controler, Internet, Nettoyer, image
from .outils import arbre, boutons, executer, texte_simple

CLES = ['titre', 'artiste', 'album', 'disque', 'piste', 'annee', 'genre']       # colonnes ; le reste est dans la fiche
DANS_LES_NOMS = ['titre', 'artiste', 'album', 'artiste_album', 'annee', 'disque', 'piste']
COURTS = (*musique.NOMBRES, 'annee')      # cases étroites : l'icône d'effacement cacherait la valeur
PLUSIEURS = '(plusieurs valeurs)'
LISIBLES = {'{piste}': 'Piste', '{titre}': 'Titre', '{artiste}': 'Artiste', '{album}': 'Album', '{annee}': 'Année',
            '{artiste_album}': 'Artiste de l’album', '{genre}': 'Genre', '{disque}': 'Disque'}


def en_clair(modele):
    for k, v in LISIBLES.items():
        modele = modele.replace(k, v)
    return modele


class DepuisNoms(QDialog):
    """Remplit les tags d'après les noms de fichiers. Rien n'est écrit ici."""

    def __init__(self, morceaux, racine, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Remplir les tags d’après les noms')
        self.resize(980, 560)
        self.m, self.racine, self.valeurs = morceaux, racine, {}
        self.modele = QComboBox()
        self.modele.setEditable(True)
        self.modele.addItem('Détection automatique', musique.AUTO)
        for x in ('{artiste} - {titre}', '{titre} - {artiste}', '{piste} - {titre}', '{piste} - {artiste} - {titre}',
                  '{artiste} - {album} - {piste} - {titre}', '{artiste} - {album} - {titre}'):
            self.modele.addItem(en_clair(x), x)
        self.modele.setToolTip('Vous pouvez écrire votre propre modèle avec les mots Piste, Disque, Titre, Artiste, Album, Année')
        self.dossiers = QCheckBox('Compléter avec les dossiers « Artiste / Album »')
        self.ecraser = QCheckBox('Remplacer aussi les tags déjà remplis')
        self.arbre = arbre(['Fichier', *(musique.CHAMPS[c] for c in DANS_LES_NOMS)],
                           (280, 160, 140, 140, 130, 60, 60, 50))
        self.info = texte_simple('')
        l, g = QVBoxLayout(self), QGridLayout()
        g.addWidget(QLabel('Forme des noms :'), 0, 0)
        g.addWidget(self.modele, 0, 1)
        g.setColumnStretch(1, 1)
        l.addLayout(g)
        l.addWidget(self.dossiers)
        l.addWidget(self.ecraser)
        l.addWidget(self.arbre, 1)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Remplir', self.accept)
        l.addLayout(h)
        self.modele.editTextChanged.connect(self.remplir)
        self.dossiers.toggled.connect(self.remplir)
        self.ecraser.toggled.connect(self.remplir)
        self.remplir()

    def choisi(self):
        i = self.modele.findText(self.modele.currentText())
        return self.modele.itemData(i) if i >= 0 else code(self.modele.currentText())

    def remplir(self, *_):
        self.valeurs, modele = {}, self.choisi()
        self.arbre.clear()
        for m in self.m:
            r = musique.depuis_nom(m.chemin, modele, self.dossiers.isChecked(), self.racine)
            r = {c: v for c, v in r.items() if (self.ecraser.isChecked() or not m.tags.get(c)) and v != m.tags.get(c)}
            x = QTreeWidgetItem([m.nom] + [r.get(c) or m.tags.get(c, '') for c in DANS_LES_NOMS])
            x.setToolTip(0, m.chemin)
            for i, c in enumerate(DANS_LES_NOMS, 1):
                if c in r:
                    x.setBackground(i, MODIFIE)
            self.arbre.addTopLevelItem(x)
            if r:
                self.valeurs[m.chemin] = r
        self.info.setText(f'{len(self.valeurs)} morceau(x) sur {len(self.m)} à compléter. Les cases orange sont '
                          'nouvelles. Rien n’est écrit avant « Enregistrer les tags ».')
        self.go.setEnabled(bool(self.valeurs))


def code(t):
    """« Artiste - Titre » écrit à la main -> « {artiste} - {titre} »."""
    if '{' in t:
        return t
    for k, v in sorted(LISIBLES.items(), key=lambda x: -len(x[1])):
        t = t.replace(v, k)
    return t


class Deplacer(QDialog):
    """Aperçu du renommage d'après les tags, ou du rangement par artiste et album."""

    def __init__(self, morceaux, racine, ranger, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Ranger par artiste et album' if ranger else 'Renommer d’après les tags')
        self.resize(960, 600)
        self.m, self.racine, self.ranger, self.plan = morceaux, racine, ranger, {}
        self.modele = QComboBox()
        self.modele.setEditable(True)
        self.modele.setToolTip('Vous pouvez écrire votre propre modèle avec les mots Piste, Disque, Titre, Artiste, Album, Année')
        if ranger:
            self.modele.addItem('Garder les noms actuels', '')
        for x in musique.MODELES_NOM:
            self.modele.addItem(en_clair(x), x)
        self.dest = QLineEdit(racine)
        self.dest.setReadOnly(True)
        self.b_dest = QPushButton('Changer…')
        self.b_dest.setAutoDefault(False)
        self.b_dest.clicked.connect(self.changer)
        self.vider = QCheckBox('Retirer les dossiers devenus vides')
        self.arbre = arbre(['Nouveau nom', 'Nom actuel'], (520, 380))
        self.info = texte_simple('')
        l, g = QVBoxLayout(self), QGridLayout()
        g.addWidget(QLabel('Forme des noms :'), 0, 0)
        g.addWidget(self.modele, 0, 1)
        g.setColumnStretch(1, 1)
        if ranger:
            g.addWidget(QLabel('Ranger dans :'), 1, 0)
            g.addWidget(self.dest, 1, 1)
            g.addWidget(self.b_dest, 1, 2)
        l.addLayout(g)
        l.addWidget(self.arbre, 1)
        l.addWidget(self.info)
        if ranger:
            l.addWidget(self.vider)
        h, self.go = boutons(self, 'Ranger' if ranger else 'Renommer', self.accept)
        l.addLayout(h)
        self.modele.editTextChanged.connect(self.remplir)
        self.remplir()

    def changer(self):
        d = QFileDialog.getExistingDirectory(self, 'Ranger dans', self.dest.text())
        if d:
            self.dest.setText(d)
            self.remplir()

    def remplir(self, *_):
        t = self.modele.currentText()
        i = self.modele.findText(t)
        modele = self.modele.itemData(i) if i >= 0 else code(t)
        dest = self.dest.text() if self.ranger else ''
        valable = '{' in modele or (self.ranger and i == 0)
        self.plan = musique.planifier(self.m, modele, dest) if valable else {}
        self.arbre.clear()
        for m in self.m:
            if m.chemin in self.plan:
                c = self.plan[m.chemin]
                x = QTreeWidgetItem([os.path.relpath(c, dest) if dest else os.path.basename(c),
                                     os.path.relpath(m.chemin, self.racine)])
                x.setToolTip(0, c)
                x.setToolTip(1, m.chemin)
                self.arbre.addTopLevelItem(x)
        l = [f'{len(self.plan)} fichier(s) à {"ranger" if self.ranger else "renommer"} sur {len(self.m)}.']
        if not valable:
            l = ['Écrivez un modèle avec au moins un des mots Piste, Titre, Artiste, Album ou Année.']
        sans = sum(not musique.dossier_cible(m, dest) if self.ranger else not m.tags.get('titre') for m in self.m)
        if sans and valable:
            l.append(f'{sans} sans ' + ('artiste : ils ne bougent pas.' if self.ranger else
                                        'titre : ils gardent leur nom.'))
        self.info.setText(' '.join(l))
        self.go.setEnabled(bool(self.plan))


class Fiche(QScrollArea):
    """Tous les tags et la pochette des morceaux sélectionnés. Chaque saisie vaut pour toute la sélection."""
    change = pyqtSignal(list)

    def __init__(self, lire_pochette):
        super().__init__()
        self.m, self.lire_pochette, self.remplit, self.champs = [], lire_pochette, False, {}
        self.setWidgetResizable(True)
        self.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.setFrameShape(QFrame.NoFrame)
        w = QWidget()
        self.setWidget(w)
        g = QGridLayout(w)
        g.setContentsMargins(6, 0, 6, 0)
        g.setVerticalSpacing(5)
        self.titre = texte_simple('')
        self.vue = QLabel(alignment=Qt.AlignCenter)
        self.vue.setFixedSize(130, 130)
        self.vue.setWordWrap(True)
        self.vue.setFrameShape(QFrame.StyledPanel)
        self.b_image, self.b_retirer = QPushButton('Choisir une image…'), QPushButton('Retirer la pochette')
        self.b_copier = QPushButton('Enregistrer l’image…')
        self.l_image = texte_simple('')
        v = QVBoxLayout()
        for b, f in ((self.b_image, self.choisir), (self.b_retirer, lambda: self.poser_image(b'')),
                     (self.b_copier, self.copier)):
            b.setAutoDefault(False)
            b.clicked.connect(f)
            v.addWidget(b)
        v.addWidget(self.l_image)
        v.addStretch(1)
        h = QHBoxLayout()
        h.addWidget(self.vue, 0, Qt.AlignTop)
        h.addLayout(v, 1)
        g.addWidget(self.titre, 0, 0, 1, 4)
        g.addLayout(h, 1, 0, 1, 4)
        i = 2
        for ligne in (('titre',), ('artiste',), ('album',), ('artiste_album',), ('piste', 'total'), ('disque', 'annee'),
                      ('genre',), ('compositeur',), ('editeur',), ('tempo', 'compilation'), ('commentaire',),
                      ('paroles',)):
            for k, c in enumerate(ligne):
                nom = {'artiste_album': 'Artiste album', 'total': 'sur', 'annee': 'Année'}.get(c, musique.CHAMPS[c])
                e = QLabel(nom)
                e.setToolTip(musique.CHAMPS[c])
                x = self.creer(c)
                g.addWidget(e, i, 2 * k, Qt.AlignTop if c == 'paroles' else Qt.AlignVCenter)
                g.addWidget(x, i, 2 * k + 1, 1, 1 if len(ligne) > 1 else 3)
            i += 1
        g.setColumnStretch(1, 1)
        g.setColumnStretch(3, 1)
        g.setRowStretch(i, 1)
        self.montrer([])

    def creer(self, c):
        if c == 'compilation':
            x = QCheckBox()
            x.setToolTip('Album réunissant plusieurs artistes')
            x.clicked.connect(lambda *_: self.poser(c, '1' if self.champs[c].checkState() else ''))
        elif c == 'paroles':
            x = QPlainTextEdit()
            x.setFixedHeight(96)
            x.setTabChangesFocus(True)
            x.textChanged.connect(lambda: self.remplit or self.poser(c, self.champs[c].toPlainText()))
        else:
            x = QLineEdit()
            a = x.addAction(self.style().standardIcon(QStyle.SP_LineEditClearButton), QLineEdit.TrailingPosition)
            a.setToolTip('Vider ce tag')
            a.triggered.connect(lambda *_: self.poser(c, ''))
            x.vider = a
            if c == 'genre':
                completer(x, controle.GENRES)
            x.editingFinished.connect(lambda: self.saisi(c))
        self.champs[c] = x
        return x

    def montrer(self, morceaux):
        """Affiche les tags communs à ces morceaux."""
        self.m, self.remplit = morceaux, True
        n = len(morceaux)
        self.titre.setText('Sélectionnez un ou plusieurs morceaux pour voir et changer tous leurs tags.' if not n else
                           morceaux[0].nom if n == 1 else f'{n} morceaux : une saisie vaut pour tous.')
        for c, x in self.champs.items():
            l = {m.tags.get(c, '') for m in morceaux}
            v, divers = next(iter(l)) if len(l) == 1 else '', len(l) > 1
            x.setEnabled(n > 0)
            if c == 'compilation':
                x.setTristate(divers)
                x.setCheckState(Qt.PartiallyChecked if divers else Qt.Checked if v else Qt.Unchecked)
                continue
            x.setPlaceholderText(PLUSIEURS if divers else '')
            if c == 'paroles':
                if x.toPlainText() != v:
                    x.setPlainText(v)
            else:
                x.setText(v)
                x.setCursorPosition(0)
                x.setModified(False)
                x.vider.setVisible(divers or bool(v) and c not in COURTS)
        self.remplit = False
        self.montrer_image()

    def montrer_image(self):
        n = len(self.m)
        avec = [m for m in self.m if (m.image if m.image is not None else m.pochette)]
        self.octets = (avec[0].image or self.lire_pochette(avec[0].chemin)) if avec else b''
        p = image(self.octets, 126)
        self.vue.setPixmap(p)
        if p.isNull():
            self.vue.setText('Image illisible' if avec else 'Pas de pochette' if n else '')
        attente = any(m.image is not None for m in self.m)
        self.l_image.setText((f'{len(avec)} sur {n} avec une pochette' if n > 1 else '') +
                             (' (à enregistrer)' if attente else ''))
        self.b_image.setEnabled(n > 0)
        self.b_retirer.setEnabled(bool(avec))
        self.b_copier.setEnabled(bool(self.octets))

    def saisi(self, c):
        x = self.champs[c]
        # une case vide sur « plusieurs valeurs » n'est pas une demande d'effacement
        if x.isModified() and (x.text().strip() or not x.placeholderText()):
            self.poser(c, x.text())
        elif x.isModified():
            x.setModified(False)

    def poser(self, c, v):
        x = self.champs[c]
        if c not in ('paroles', 'compilation'):
            x.setModified(False)            # avant tout message, qui ferait repasser ici
        try:
            v = musique.verifier(c, v)
        except ValueError as e:
            QMessageBox.warning(self, musique.CHAMPS[c], str(e))
            self.montrer(self.m)
            return
        for m in self.m:
            m.tags[c] = v
        if c == 'compilation':
            x.setTristate(False)
        elif c != 'paroles':
            x.setPlaceholderText('')
            x.setText(v)
            x.vider.setVisible(bool(v) and c not in COURTS)
        self.change.emit(self.m)

    def poser_image(self, b):
        for m in self.m:
            m.image = None if not b and not m.pochette else b
        self.montrer_image()
        self.change.emit(self.m)

    def choisir(self):
        d = os.path.dirname(self.m[0].chemin)
        p, _ = QFileDialog.getOpenFileName(self, 'Choisir une image', d,
                                           'Images (*.jpg *.jpeg *.png *.webp *.bmp *.gif *.tif *.tiff)')
        if p:
            try:
                with open(p, 'rb') as f:
                    b = musique.preparer_image(f.read())
            except (OSError, ValueError) as e:
                QMessageBox.warning(self, 'Image refusée', getattr(e, 'strerror', None) or str(e))
                return
            self.poser_image(b)

    def copier(self):
        ext = {b'\x89P': 'png', b'GI': 'gif', b'BM': 'bmp', b'RI': 'webp'}.get(self.octets[:2], 'jpg')
        p, _ = QFileDialog.getSaveFileName(self, 'Enregistrer l’image', os.path.join(
            os.path.dirname(self.m[0].chemin), f'cover.{ext}'), f'Image (*.{ext})')
        if p:
            try:
                with open(p, 'wb') as f:
                    f.write(self.octets)
            except OSError as e:
                QMessageBox.critical(self, 'Enregistrement impossible', e.strerror)


class Musique(QDialog):
    def __init__(self, racine, recursif, confirmer, parent=None, ranger=None):
        super().__init__(parent)
        self.direct = ranger            # étape à ouvrir tout de suite, s'il y en a une
        self.setWindowTitle('Trier la musique')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1280, 700)
        self.racine, self.recursif, self.confirmer, self.modifie, self.m = racine, recursif, confirmer, False, []
        self.table = QTableWidget(0, len(CLES) + 2)
        self.table.setHorizontalHeaderLabels(['Fichier', *(musique.CHAMPS[c] for c in CLES), 'Pochette'])
        for i, w in enumerate((210, 145, 120, 120, 60, 50, 60, 70, 74)):
            self.table.setColumnWidth(i, w)
        self.table.verticalHeader().hide()
        self.table.setAlternatingRowColors(True)
        self.table.setSelectionBehavior(QAbstractItemView.SelectRows)
        self.table.setSortingEnabled(True)
        self.table.sortByColumn(0, Qt.AscendingOrder)
        self.table.itemChanged.connect(self.saisi)
        self.table.itemDoubleClicked.connect(self.ecouter)
        self.table.itemSelectionChanged.connect(self.selectionner)

        self.fiche = Fiche(self.pochette)
        self.fiche.change.connect(self.fiche_changee)
        self.b_noms = QPushButton('Remplir d’après les noms…')
        self.b_nettoyer = QPushButton('Nettoyer…')
        self.b_controler = QPushButton('Contrôler…')
        self.b_genres = QPushButton('Compléter un par un…')
        self.b_internet = QPushButton('Chercher sur Internet…')
        self.b_renommer = QPushButton('Renommer d’après les tags…')
        self.b_ranger = QPushButton('Ranger par artiste et album…')
        self.b_oublier = QPushButton('Oublier les modifications')
        for b, f in ((self.b_noms, self.depuis_noms), (self.b_nettoyer, self.nettoyer), (self.b_controler, self.controler),
                     (self.b_genres, self.genres), (self.b_internet, self.internet), (self.b_renommer, lambda: self.deplacer(False)),
                     (self.b_ranger, lambda: self.deplacer(True)), (self.b_oublier, self.oublier)):
            b.clicked.connect(f)
        self.actions = (self.b_noms, self.b_nettoyer, self.b_controler, self.b_genres, self.b_internet, self.b_renommer,
                        self.b_ranger)
        h1, h2 = QHBoxLayout(), QHBoxLayout()
        for h, t, l in ((h1, 'Tags :', self.actions[:5]), (h2, 'Fichiers :', self.actions[5:])):
            e = QLabel(t)
            e.setMinimumWidth(62)
            h.addWidget(e)
            for b in l:
                h.addWidget(b)
            h.addStretch(1)
        h2.addWidget(self.b_oublier)
        for b in (*self.actions, self.b_oublier):
            b.setAutoDefault(False)
        self.garder = QCheckBox('Garder une copie des originaux, pour pouvoir tout annuler avec Ctrl+Z')
        self.garder.setChecked(True)
        self.info = texte_simple('')
        l = QVBoxLayout(self)
        l.addWidget(texte_simple('Cliquez deux fois sur une case pour changer un tag, ou sur un nom de fichier pour '
                                 'écouter. La fiche de droite montre tous les tags de la sélection. Les boutons agissent sur les lignes sélectionnées, ou sur toute la liste si '
                                 'une seule ligne ou aucune n’est sélectionnée.'))
        c = QSplitter()
        c.addWidget(self.table)
        c.addWidget(self.fiche)
        c.setSizes([920, 340])
        c.setStretchFactor(0, 1)
        c.setChildrenCollapsible(False)
        self.fiche.setMinimumWidth(320)
        l.addWidget(c, 1)
        l.addLayout(h1)
        l.addLayout(h2)
        l.addWidget(self.garder)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Enregistrer les tags', lambda: self.appliquer({}))
        l.addLayout(h)

    def chercher(self):
        if musique.mutagen is None:
            QMessageBox.warning(self, 'Module manquant', 'Installez d’abord le module de lecture des tags :\n\n'
                                'sudo apt install python3-mutagen')
            return False
        r, e = executer(self, 'Lecture des tags', lambda p, s: musique.chercher(self.racine, self.recursif, p, s))
        if e:
            QMessageBox.critical(self, 'La lecture a échoué', e)
            return False
        self.m = r
        self.remplir()
        return True

    def showEvent(self, e):
        super().showEvent(e)
        if self.direct is not None and self.b_ranger.isEnabled():
            QTimer.singleShot(0, self.genres if self.direct == 'genres' else lambda d=self.direct: self.deplacer(d))
        self.direct = None

    def remplir(self):
        self.table.blockSignals(True)
        self.table.setSortingEnabled(False)
        self.table.setRowCount(len(self.m))
        for i, m in enumerate(self.m):
            x = QTableWidgetItem(m.nom)
            x.setFlags(x.flags() & ~Qt.ItemIsEditable)
            x.setToolTip(m.chemin + (f'\n{m.probleme}' if m.probleme else ''))
            x.setData(Qt.UserRole, i)
            if not m.lisible:
                x.setForeground(QBrush(QColor(140, 140, 140)))
            self.table.setItem(i, 0, x)
            for k, c in enumerate(CLES, 1):
                x = QTableWidgetItem()
                self.poser(x, m, c)
                self.table.setItem(i, k, x)
            x = QTableWidgetItem()
            x.setFlags(x.flags() & ~Qt.ItemIsEditable)
            x.setTextAlignment(Qt.AlignCenter)
            self.poser_pochette(x, m)
            self.table.setItem(i, len(CLES) + 1, x)
        self.table.setSortingEnabled(True)
        self.table.blockSignals(False)
        self.selectionner()

    @staticmethod
    def poser(x, m, c):
        v = m.tags.get(c, '')
        # nombre : trie 2 avant 10
        x.setData(Qt.EditRole, int(v) if c in ('piste', 'disque') and v.isdigit() else v)
        x.setToolTip(v)
        x.setBackground(MODIFIE if c in m.changes() else QBrush())
        if not m.lisible:
            x.setFlags(x.flags() & ~Qt.ItemIsEditable & ~Qt.ItemIsEnabled)

    @staticmethod
    def poser_pochette(x, m):
        x.setText('oui' if (m.image if m.image is not None else m.pochette) else '')
        x.setBackground(MODIFIE if m.image is not None else QBrush())

    @staticmethod
    def pochette(p):
        return musique.pochette(p)

    def morceau(self, ligne):
        return self.m[self.table.item(ligne, 0).data(Qt.UserRole)]

    def actualiser(self, seulement=None):
        """Affiche les tags voulus, sans changer l'ordre ni la sélection."""
        vus = None if seulement is None else {id(m) for m in seulement}
        self.table.blockSignals(True)
        self.table.setSortingEnabled(False)
        for i in range(self.table.rowCount()):
            m = self.morceau(i)
            if vus is not None and id(m) not in vus:
                continue
            for k, c in enumerate(CLES, 1):
                self.poser(self.table.item(i, k), m, c)
            self.poser_pochette(self.table.item(i, len(CLES) + 1), m)
        self.table.blockSignals(False)
        if seulement is None:
            self.selectionner()
        else:
            self.maj()

    def fiche_changee(self, morceaux):
        self.actualiser(morceaux)

    def selectionner(self):
        self.fiche.montrer([m for m in self.selection() if m.lisible])
        self.maj()

    def saisi(self, x):
        if not 0 < x.column() <= len(CLES):
            return
        m, c = self.morceau(x.row()), CLES[x.column() - 1]
        try:
            m.tags[c] = musique.verifier(c, x.text())
        except ValueError as e:
            QMessageBox.warning(self, musique.CHAMPS[c], str(e))
        self.table.blockSignals(True)
        self.poser(x, m, c)
        self.table.blockSignals(False)
        self.selectionner()

    def ecouter(self, x):
        if not x.column():
            QDesktopServices.openUrl(QUrl.fromLocalFile(self.morceau(x.row()).chemin))

    def selection(self):
        return [self.morceau(i.row()) for i in self.table.selectionModel().selectedRows()]

    def portee(self):
        s = self.selection()
        return [m for m in (s if len(s) > 1 else [self.morceau(i) for i in range(self.table.rowCount())]) if m.lisible]

    def oublier(self):
        for m in self.m:
            m.oublier()
        self.actualiser()

    def maj(self):
        n = sum(m.modifie() for m in self.m)
        muets = sum(not m.lisible for m in self.m)
        t = f'{len(self.m)} morceau(x), {n} avec des tags modifiés à enregistrer.' if self.m else \
            'Aucun fichier de musique dans ce dossier.'
        if muets:
            t += f' {muets} en gris : abîmé(s), ou au format AAC brut, sans tags.'
        self.info.setText(t)
        self.go.setEnabled(n > 0)
        self.go.setText(f'Enregistrer les tags ({n})' if n else 'Enregistrer les tags')
        self.b_oublier.setEnabled(n > 0)
        for b in self.actions:
            b.setEnabled(len(self.m) > muets)

    def depuis_noms(self):
        d = DepuisNoms(self.portee(), self.racine, self)
        if d.exec_():
            self.retenir(d.valeurs)

    def retenir(self, valeurs):
        """Reprend les valeurs proposées par une fenêtre ; elles attendent « Enregistrer les tags »."""
        for m in self.m:
            r = dict(valeurs.get(m.chemin, {}))
            if IMAGE in r:
                m.image = r.pop(IMAGE)
            m.tags.update(r)
        self.actualiser()

    def nettoyer(self):
        d = Nettoyer(self.portee(), self)
        if d.exec_():
            self.retenir(d.valeurs)

    def controler(self):
        d = Controler(self.portee(), self)
        if d.exec_():
            self.retenir(d.valeurs)

    def genres(self):
        d = Completer(self.portee(), self.confirmer, self)
        if d.exec_():
            self.retenir(d.valeurs)

    def pochette_voulue(self, chemin):
        m = next((m for m in self.m if m.chemin == chemin), None)
        return m.image if m and m.image else musique.pochette(chemin)

    def internet(self):
        d = Internet(self.portee(), self.racine, self.confirmer, self)
        d.exec_()
        self.retenir(d.valeurs)

    def deplacer(self, ranger):
        d = Deplacer(self.portee(), self.racine, ranger, self)
        if d.exec_():
            self.appliquer(d.plan, self.racine if ranger and d.vider.isChecked() else '')

    def appliquer(self, plan, vider=''):
        # un renommage s'appuie sur les tags affichés : ceux qui changent sont écrits en même temps
        ecrire = [m for m in self.m if m.modifie() and (not plan or m.chemin in plan)]
        concernes, g = [m for m in self.m if m.chemin in plan] if plan else ecrire, self.garder.isChecked()
        place = sum(os.path.getsize(m.chemin) for m in ecrire if os.path.exists(m.chemin))
        if g and place > dates.place_libre() * 0.95:
            QMessageBox.warning(self, 'Place insuffisante', 'Il n’y a pas assez de place dans votre dossier personnel '
                                f'pour garder les originaux ({doublons.taille(place)}). Sélectionnez moins de morceaux.')
            return
        l = []
        if ecrire:
            l.append(f'Tags à écrire dans {len(ecrire)} fichier(s).')
        if plan:
            l.append(f'{len(plan)} fichier(s) à renommer ou à déplacer. Aucun fichier ne sera remplacé.')
        l.append('Vous pourrez tout annuler avec Ctrl+Z depuis l’accueil.' if g or not ecrire else
                 'ATTENTION : sans copie des originaux, les anciens tags ne pourront pas être rétablis.')
        if not self.confirmer(self, 'Trier la musique', '\n\n'.join(l), 'Continuer'):
            return
        r, e = executer(self, 'Musique', lambda p, s: musique.appliquer(concernes, plan, g, vider, p, s))
        n, k, err = r or (0, 0, [e])
        self.modifie = self.modifie or bool(n or k)
        self.remplir()
        t = [f'{n} fichier(s) tagué(s).'] if ecrire else []
        if plan:
            t.append(f'{k} fichier(s) renommé(s) ou rangé(s).')
        self.info.setText(' '.join(t) + ' ' + self.info.text())
        if err:
            b = QMessageBox(QMessageBox.Warning, 'Terminé avec des problèmes', f'{len(err)} problème(s) : voir les '
                            'détails.', parent=self)
            b.setDetailedText('\n'.join(err))
            b.exec_()

    def reject(self):
        n = sum(m.modifie() for m in self.m)
        if n and not self.confirmer(self, 'Tags non enregistrés', f'Les tags modifiés de {n} morceau(x) ne sont pas '
                                    'enregistrés.\n\nFermer quand même ?', 'Fermer sans enregistrer'):
            return
        super().reject()

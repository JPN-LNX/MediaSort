"""MediaSort - interface graphique (PyQt5)."""
import csv
import os
import shutil
import sys

from PyQt5.QtCore import (QAbstractTableModel, QDateTime, QDir, QModelIndex, QSettings, QSize, QSortFilterProxyModel,
                          Qt, QThread, QUrl, pyqtSignal)
from PyQt5.QtGui import QColor, QDesktopServices, QIcon, QImageReader, QPixmap
from PyQt5.QtWidgets import (QAbstractItemView, QAction, QApplication, QCheckBox, QComboBox, QDateTimeEdit, QDialog,
                             QDialogButtonBox, QFileDialog, QFileSystemModel, QFormLayout, QHBoxLayout, QHeaderView,
                             QLabel, QLineEdit, QMainWindow, QMenu, QMessageBox, QProgressBar, QPushButton,
                             QSplitter, QTableView, QToolBar, QTreeView, QVBoxLayout, QWidget)

from . import core, doublons, outils

VERSION = '2.0'
COLS = ['', 'Nom actuel', 'Prise de vue', 'Date du nom', 'Modification', 'Création', 'Incohérences', 'Nouveau nom',
        'Date retenue', 'Dossier', 'Lieu']
C_COCHE, C_NOM, C_PRISE, C_DNOM, C_MODIF, C_CREA, C_ANO, C_NOUV, C_RET, C_DOS, C_LIEU = range(11)
COULEURS = {3: QColor(214, 69, 65, 60), 2: QColor(230, 160, 40, 55), 1: QColor(120, 130, 145, 40)}
AIDES = {
    C_PRISE: "Date enregistrée par l'appareil dans la photo ou la vidéo",
    C_DNOM: 'Date lue dans le nom du fichier',
    C_MODIF: 'Change à chaque retouche et parfois à chaque copie',
    C_CREA: "Sous Linux : date d'arrivée du fichier sur ce disque. Elle change à chaque copie ;\n"
            "elle est affichée pour information et ne sert pas à détecter les incohérences.",
    C_NOUV: 'Double-cliquez pour modifier un nom à la main',
    C_LIEU: 'Ville la plus proche de la position GPS enregistrée dans la photo (approximatif)',
    C_RET: 'Date utilisée pour le nouveau nom, et sa provenance',
}


def fdate(d):
    return d.strftime('%d/%m/%Y %H:%M:%S') if d else ''


def confirmer(parent, titre, texte, bouton):
    m = QMessageBox(QMessageBox.Question, titre, texte, parent=parent)
    oui = m.addButton(bouton, QMessageBox.AcceptRole)
    m.setDefaultButton(m.addButton('Ne rien faire', QMessageBox.RejectRole))
    m.exec_()
    return m.clickedButton() is oui


class Analyse(QThread):
    avance = pyqtSignal(int, int)
    recu = pyqtSignal(list)
    fini = pyqtSignal(str)

    def __init__(self, racine, recursif, parent=None):
        super().__init__(parent)
        self.racine, self.recursif = racine, recursif

    def run(self):
        try:
            core.analyser(self.racine, self.recursif, self.avance.emit, self.isInterruptionRequested,
                          self.recu.emit)
            self.fini.emit('')
        except Exception as e:      # l'erreur est montrée à l'utilisateur
            self.fini.emit(str(e))


class Modele(QAbstractTableModel):
    change = pyqtSignal()

    def __init__(self):
        super().__init__()
        self.l, self.racine = [], ''

    def charger(self, l, racine):
        self.beginResetModel()
        self.l, self.racine = l, racine
        self.endResetModel()

    def ajouter(self, l):
        if l:
            self.beginInsertRows(QModelIndex(), len(self.l), len(self.l) + len(l) - 1)
            self.l += l
            self.endInsertRows()

    def rowCount(self, p=QModelIndex()):
        return 0 if p.isValid() else len(self.l)

    def columnCount(self, p=QModelIndex()):
        return 0 if p.isValid() else len(COLS)

    def headerData(self, s, o, role=Qt.DisplayRole):
        if o == Qt.Horizontal and role == Qt.DisplayRole:
            return COLS[s]
        if o == Qt.Horizontal and role == Qt.ToolTipRole:
            return AIDES.get(s)

    def flags(self, i):
        f = Qt.ItemIsSelectable | Qt.ItemIsEnabled
        x = self.l[i.row()]
        if i.column() == C_COCHE and x.nouveau:
            f |= Qt.ItemIsUserCheckable
        if i.column() == C_NOUV and x.media:
            f |= Qt.ItemIsEditable
        return f

    def data(self, i, role=Qt.DisplayRole):
        if not i.isValid():
            return None
        f, c = self.l[i.row()], i.column()
        if role == Qt.CheckStateRole and c == C_COCHE and f.nouveau:
            return Qt.Checked if f.coche else Qt.Unchecked
        if role == Qt.UserRole:         # clé de tri
            return {C_COCHE: str(int(f.coche)), C_NOM: f.nom.lower(), C_PRISE: str(f.prise or '9'),
                    C_DNOM: str(f.du_nom.d if f.du_nom else '9'), C_MODIF: str(f.modif or '9'),
                    C_CREA: str(f.creation or '9'), C_ANO: str(9 - f.gravite) + ','.join(f.anomalies),
                    C_NOUV: (f.nouveau or '\uffff').lower(), C_RET: str(f.retenue.d if f.retenue else '9'),
                    C_DOS: f.dossier.lower(),
                    C_LIEU: (f.pays + f.ville or '\uffff').lower()}[c]
        if role in (Qt.DisplayRole, Qt.EditRole):
            if c == C_NOM:
                return f.nom
            if c == C_PRISE:
                return fdate(f.prise)
            if c == C_DNOM:
                return f.du_nom.texte() if f.du_nom else ''
            if c == C_MODIF:
                return fdate(f.modif)
            if c == C_CREA:
                return fdate(f.creation)
            if c == C_ANO:
                return ' · '.join(core.ANOMALIES[a][1] for a in f.anomalies)
            if c == C_NOUV:
                return f.nouveau or (f.nom if role == Qt.EditRole else '')
            if c == C_RET:
                return f'{f.retenue.texte()} ({f.source})' if f.retenue else ''
            if c == C_DOS:
                r = os.path.relpath(f.dossier, self.racine)
                return '' if r == '.' else r
            if c == C_LIEU:
                return f.lieu or ('Position GPS' if f.gps else '')
        if role == Qt.BackgroundRole and c == C_ANO and f.gravite:
            return COULEURS[f.gravite]
        if role == Qt.ToolTipRole:
            if c == C_ANO and f.anomalies:
                return '\n'.join(f.anomalies.values())
            if c in (C_NOM, C_NOUV, C_DOS):
                return self.data(i, Qt.DisplayRole)
        return None

    def setData(self, i, v, role=Qt.EditRole):
        f = self.l[i.row()]
        if role == Qt.CheckStateRole and i.column() == C_COCHE:
            f.coche = v == Qt.Checked
        elif role == Qt.EditRole and i.column() == C_NOUV:
            v = v.strip()
            if v and not core.nom_valide(v):
                return False
            if v and os.path.splitext(v)[1].lower() != f.ext:
                v += f.ext              # l'extension d'origine est toujours conservée
            f.nom_manuel = v
            self.change.emit()
        else:
            return False
        self.rafraichir()
        return True

    def rafraichir(self):
        if self.l:
            self.dataChanged.emit(self.index(0, 0), self.index(len(self.l) - 1, len(COLS) - 1))


class Filtre(QSortFilterProxyModel):
    def __init__(self):
        super().__init__()
        self.code, self.texte, self.carte = '', '', set()
        self.setSortRole(Qt.UserRole)

    def regler(self, code, texte):
        self.code, self.texte = code, texte.lower()
        self.invalidateFilter()

    def filterAcceptsRow(self, r, p):
        f = self.sourceModel().l[r]
        if self.texte and self.texte not in (f.chemin + ' ' + f.lieu).lower():
            return False
        return {'': True, '*': bool(f.anomalies), '!': f.gravite >= 2, 'R': bool(f.nouveau),
                'C': f.coche, 'P': bool(f.gps), 'G': f.chemin in self.carte}.get(self.code, self.code in f.anomalies)


class DialogueDate(QDialog):
    """Fixe la date retenue de plusieurs fichiers (sans toucher aux fichiers)."""

    def __init__(self, fichiers, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Corriger la date retenue')
        self.f = sorted(fichiers, key=lambda f: (f.prise or f.modif, f.nom))
        d = self.f[0].retenue.d if self.f[0].retenue else self.f[0].prise or self.f[0].modif
        self.edit = QDateTimeEdit(QDateTime(d.year, d.month, d.day, d.hour, d.minute, d.second))
        self.edit.setDisplayFormat('dd/MM/yyyy HH:mm:ss')
        self.edit.setCalendarPopup(True)
        self.decaler = QCheckBox("Garder les écarts de temps entre les photos")
        self.decaler.setChecked(all(f.prise for f in self.f))
        self.decaler.setEnabled(all(f.prise for f in self.f))
        self.jour = QCheckBox("L'heure est inconnue : n'utiliser que le jour")
        self.jour.toggled.connect(lambda b: self.decaler.setEnabled(not b and all(f.prise for f in self.f)))
        t = QLabel(f"{len(self.f)} fichier(s). Première photo : <b>{self.f[0].nom}</b><br>"
                   "Indiquez sa vraie date. Elle servira au nouveau nom et au rangement. Pour l'inscrire aussi dans "
                   "les photos, cliquez ensuite sur « Écrire les dates… ».")
        t.setWordWrap(True)
        b = QDialogButtonBox(QDialogButtonBox.Cancel)
        b.addButton('Utiliser cette date', QDialogButtonBox.AcceptRole)
        b.button(QDialogButtonBox.Cancel).setText('Annuler')
        b.accepted.connect(self.accept)
        b.rejected.connect(self.reject)
        l = QFormLayout(self)
        l.addRow(t)
        l.addRow('Vraie date :', self.edit)
        l.addRow(self.decaler)
        l.addRow(self.jour)
        l.addRow(b)

    def appliquer(self):
        d = self.edit.dateTime().toPyDateTime().replace(microsecond=0)
        ecart = self.decaler.isChecked() and self.decaler.isEnabled()
        for f in self.f:
            x = d + (f.prise - self.f[0].prise) if ecart else d
            f.manuelle = core.Moment(x, 'jour' if self.jour.isChecked() else 'seconde')


class Apercu(QLabel):
    def __init__(self):
        super().__init__()
        self.setAlignment(Qt.AlignCenter)
        self.setMinimumSize(QSize(240, 200))
        self.setTextFormat(Qt.PlainText)
        self.pix = None

    def montrer(self, chemin):
        r = QImageReader(chemin)
        r.setAutoTransform(True)
        t = r.size()
        if t.isValid():
            r.setScaledSize(t.scaled(900, 900, Qt.KeepAspectRatio) if max(t.width(), t.height()) > 900 else t)
        im = r.read()
        self.pix = None if im.isNull() else QPixmap.fromImage(im)
        texte = '' if self.pix else self.debut_texte(chemin)
        self.setAlignment(Qt.AlignLeft | Qt.AlignTop if texte else Qt.AlignCenter)
        self.setText('' if self.pix else texte or "Pas d'aperçu.\nDouble-cliquez sur le nom pour ouvrir le fichier.")
        self.ajuster()

    @staticmethod
    def debut_texte(chemin):
        """Premières lignes d'un fichier texte, sinon rien."""
        try:
            with open(chemin, 'rb') as f:
                b = f.read(1500)
        except OSError:
            return ''
        if not b or b'\0' in b:
            return ''
        try:
            t = b.decode('utf-8', 'strict' if len(b) < 1500 else 'ignore')
        except UnicodeDecodeError:
            return ''
        return '\n'.join(l[:60] for l in t.splitlines()[:18])

    def ajuster(self):
        if self.pix:
            self.setPixmap(self.pix.scaled(self.size(), Qt.KeepAspectRatio, Qt.SmoothTransformation))

    def resizeEvent(self, e):
        self.ajuster()


class Fenetre(QMainWindow):
    def __init__(self, depart=None):
        super().__init__()
        self.setWindowTitle('MediaSort')
        self.resize(1400, 800)
        self.reglages = QSettings('mediasort', 'mediasort')
        self.racine, self.fil, self.suite = '', None, ''

        # explorateur
        self.fs = QFileSystemModel()
        self.fs.setFilter(QDir.AllDirs | QDir.NoDotAndDotDot)
        self.fs.setRootPath('/')
        self.arbre = QTreeView()
        self.arbre.setModel(self.fs)
        self.arbre.setHeaderHidden(True)
        for c in (1, 2, 3):
            self.arbre.hideColumn(c)
        self.arbre.clicked.connect(lambda i: self.choisir(self.fs.filePath(i)))
        self.arbre.activated.connect(lambda i: self.choisir(self.fs.filePath(i)))

        # barre d'adresse
        self.adresse = QLineEdit()
        self.adresse.setPlaceholderText('Choisissez un dossier à gauche, ou saisissez son chemin')
        self.adresse.returnPressed.connect(lambda: self.choisir(os.path.expanduser(self.adresse.text())))
        self.sous = QCheckBox('Inclure les sous-dossiers')
        self.sous.setToolTip('Affiche aussi le contenu de tous les sous-dossiers')
        self.sous.toggled.connect(lambda *_: self.analyser())
        self.b_analyse = QPushButton('Actualiser')
        self.b_analyse.clicked.connect(self.analyser_ou_stop)
        haut = QHBoxLayout()
        b = QPushButton('Dossier parent')
        b.clicked.connect(lambda: self.choisir(os.path.dirname(self.adresse.text())))
        for w in (b, self.adresse, self.sous, self.b_analyse):
            haut.addWidget(w)

        # filtres
        self.choix = QComboBox()
        for t, c in [('Tous les fichiers', ''), ('Incohérences importantes', '!'), ('Toutes les incohérences', '*'),
                     ('À renommer', 'R'), ('Cochés', 'C'), ('Avec une position GPS', 'P'),
                     ('Choisies sur la carte', 'G')]:
            self.choix.addItem(t, c)
        self.choix.insertSeparator(7)
        for c, (_, t) in core.ANOMALIES.items():
            self.choix.addItem(t, c)
        self.cherche = QLineEdit()
        self.cherche.setPlaceholderText('Rechercher un nom, un dossier ou un lieu')
        self.cherche.setClearButtonEnabled(True)
        self.choix.currentIndexChanged.connect(self.filtrer)
        self.cherche.textChanged.connect(self.filtrer)
        filtres = QHBoxLayout()
        filtres.addWidget(QLabel('Afficher :'))
        filtres.addWidget(self.choix)
        filtres.addWidget(self.cherche, 1)

        # table
        self.modele = Modele()
        self.modele.change.connect(self.planifier)
        self.modele.dataChanged.connect(lambda *_: self.compter())
        self.filtre = Filtre()
        self.filtre.setSourceModel(self.modele)
        self.table = QTableView()
        self.table.setModel(self.filtre)
        self.table.setSortingEnabled(True)
        self.table.sortByColumn(C_NOM, Qt.AscendingOrder)
        self.table.setSelectionBehavior(QAbstractItemView.SelectRows)
        self.table.setEditTriggers(QAbstractItemView.DoubleClicked | QAbstractItemView.EditKeyPressed)
        self.table.verticalHeader().hide()
        self.table.setWordWrap(False)
        self.table.setAlternatingRowColors(True)
        h = self.table.horizontalHeader()
        h.setSectionResizeMode(QHeaderView.Interactive)
        for c, w in enumerate((30, 230, 145, 145, 145, 145, 210, 260, 230, 200, 170)):
            self.table.setColumnWidth(c, w)
        # l'essentiel d'abord : incohérences et nouveau nom juste après le nom actuel
        h.moveSection(C_ANO, 2)
        h.moveSection(C_NOUV, 3)
        self.table.setContextMenuPolicy(Qt.CustomContextMenu)
        self.table.customContextMenuRequested.connect(self.menu_ligne)
        self.table.doubleClicked.connect(lambda i: i.column() != C_NOUV and self.ouvrir(self.ligne(i)))
        self.table.selectionModel().currentChanged.connect(self.montrer)

        self.vide = QLabel()
        self.vide.setAlignment(Qt.AlignCenter)
        self.vide.setWordWrap(True)
        self.vide.setStyleSheet('font-size: 13pt; padding: 24px')

        # renommage
        self.motif = QComboBox()
        self.motif.setEditable(True)
        self.motif.addItems([core.MODELE_DEFAUT, '{date}_{heure}', '{date}_{heure}_{dossier}',
                             '{date}_{heure}_{original}', '{date}_{heure}_{appareil}', '{date}_{heure}_{ville}'])
        self.motif.setToolTip('Champs disponibles : ' + ', '.join('{%s}' % c for c in core.CHAMPS))
        self.motif.editTextChanged.connect(self.planifier)
        self.repli = QCheckBox('À défaut, utiliser la date de modification')
        self.repli.setToolTip('Pour les fichiers sans date interne ni date dans le nom. Moins fiable.')
        self.repli.toggled.connect(self.reevaluer)
        self.b_cocher = QPushButton('Cocher les lignes affichées')
        self.b_cocher.clicked.connect(lambda: self.cocher(True))
        b_deco = QPushButton('Tout décocher')
        b_deco.clicked.connect(lambda: self.cocher(False))
        self.b_date = QPushButton('Corriger la date…')
        self.b_date.setToolTip('Pour les lignes sélectionnées dont la date retenue est fausse ou absente')
        self.b_date.clicked.connect(self.corriger_date)
        self.b_renommer = QPushButton('Renommer')
        self.b_renommer.setStyleSheet('font-weight: bold')
        self.b_renommer.clicked.connect(self.renommer)
        l1, l2 = QHBoxLayout(), QHBoxLayout()
        l1.addWidget(QLabel('Modèle de nom :'))
        l1.addWidget(self.motif, 1)
        l1.addWidget(self.repli)
        for w in (self.b_cocher, b_deco, self.b_date):
            l2.addWidget(w)
        l2.addStretch(1)
        l2.addWidget(self.b_renommer)

        # aperçu
        self.apercu = Apercu()
        self.details = QLabel()
        self.details.setWordWrap(True)
        self.details.setTextFormat(Qt.PlainText)
        self.details.setTextInteractionFlags(Qt.TextSelectableByMouse)
        droite = QWidget()
        ld = QVBoxLayout(droite)
        ld.addWidget(self.apercu, 1)
        ld.addWidget(self.details)

        centre = QWidget()
        lc = QVBoxLayout(centre)
        lc.setContentsMargins(0, 0, 0, 0)
        lc.addLayout(filtres)
        lc.addWidget(self.vide, 1)
        lc.addWidget(self.table, 1)
        lc.addLayout(l1)
        lc.addLayout(l2)
        sp = QSplitter()
        for w in (self.arbre, centre, droite):
            sp.addWidget(w)
        sp.setSizes([230, 880, 290])
        sp.setStretchFactor(1, 1)
        tout = QWidget()
        lt = QVBoxLayout(tout)
        lt.addLayout(haut)
        lt.addWidget(sp, 1)
        self.setCentralWidget(tout)

        self.barre = QProgressBar()
        self.barre.setMaximumWidth(260)
        self.barre.hide()
        self.etat = QLabel()
        self.statusBar().addWidget(self.etat, 1)
        self.statusBar().addPermanentWidget(self.barre)

        m = self.menuBar().addMenu('Fichier')
        self.action(m, 'Ouvrir un dossier…', self.parcourir, 'Ctrl+O')
        self.action(m, 'Exporter la liste affichée (CSV)…', self.exporter, 'Ctrl+E')
        m.addSeparator()
        self.action(m, 'Quitter', self.close, 'Ctrl+Q')
        m = self.menuBar().addMenu('Édition')
        self.action(m, 'Annuler la dernière action…', self.annuler, 'Ctrl+Z')
        m.addSeparator()
        self.action(m, 'Mettre la sélection à la corbeille…', lambda: self.retirer(False), 'Del')
        self.action(m, 'Supprimer définitivement la sélection…', lambda: self.retirer(True), 'Shift+Del')
        m = self.menuBar().addMenu('Outils')
        b = QToolBar('Outils')
        b.setMovable(False)
        b.setToolButtonStyle(Qt.ToolButtonTextOnly)
        self.addToolBar(b)
        for titre, f, r, bulle in (
                ('Doublons…', self.chercher_doublons, 'Ctrl+D',
                 'Chercher les fichiers en double, de tous les types, dans ce dossier et ses sous-dossiers'),
                ('Écrire les dates…', self.ecrire_dates, 'Ctrl+I',
                 'Inscrire la date retenue dans les photos, et remettre la date de modification'),
                ('Ranger…', self.ranger, 'Ctrl+R', 'Ranger les photos et vidéos par année et par mois'),
                ('Carte…', self.carte, 'Ctrl+M', 'Voir sur une carte où les photos ont été prises'),
                ('Vérifier une sauvegarde…', self.sauvegarde, None,
                 'Comparer deux dossiers et lister ce qui manque dans la sauvegarde'),
                ('Fichiers abîmés…', self.abimes, None, 'Repérer les fichiers illisibles ou incomplets')):
            a = self.action(m, titre, f, r)
            a.setToolTip(bulle)
            b.addAction(a)
        m.addSeparator()
        self.action(m, 'Effacer les originaux conservés…', self.vider_originaux)
        m = self.menuBar().addMenu('Aide')
        self.action(m, 'Que signifient les incohérences ?', self.aide, 'F1')
        self.action(m, 'À propos', self.a_propos)

        self.compter()
        depart = depart or self.reglages.value('dossier', '') or os.path.expanduser('~')
        if os.path.isdir(depart):
            self.choisir(depart)

    def action(self, menu, titre, f, raccourci=None):
        a = QAction(titre, self)
        a.triggered.connect(lambda *_: f())
        if raccourci:
            a.setShortcut(raccourci)
        menu.addAction(a)
        return a

    # ------------------------------------------------ navigation et analyse

    def situer(self, d):
        self.adresse.setText(d)
        i = self.fs.index(d)
        self.arbre.setCurrentIndex(i)
        self.arbre.expand(i)
        self.arbre.scrollTo(i)

    def choisir(self, d):
        if not os.path.isdir(d):
            QMessageBox.warning(self, 'Dossier introuvable', f'Ce dossier n’existe pas :\n{d}')
            return
        d = os.path.abspath(d)
        self.situer(d)
        if d != self.racine:
            self.analyser()

    def parcourir(self):
        d = QFileDialog.getExistingDirectory(self, 'Choisir un dossier', self.adresse.text())
        if d:
            self.choisir(d)

    def analyser_ou_stop(self):
        if self.fil:
            self.fil.requestInterruption()
            self.suite = ''
            self.b_analyse.setEnabled(False)
        else:
            self.analyser()

    def analyser(self):
        d = os.path.abspath(os.path.expanduser(self.adresse.text()))
        if not os.path.isdir(d):
            return self.choisir(d)
        if self.fil:                    # on change de dossier pendant une lecture
            self.suite = d
            self.fil.requestInterruption()
            return
        if not shutil.which('exiftool'):
            QMessageBox.critical(self, 'ExifTool manquant',
                                 'Installez-le avec :\nsudo apt install libimage-exiftool-perl')
            return
        self.racine = d
        self.reglages.setValue('dossier', d)
        self.modele.charger([], d)
        self.b_analyse.setText('Arrêter')
        self.b_renommer.setEnabled(False)
        self.barre.setRange(0, 0)
        self.barre.show()
        self.etat.setText('Lecture des dates…')
        self.fil = Analyse(d, self.sous.isChecked(), self)
        self.compter()
        self.fil.recu.connect(self.recevoir)
        self.fil.avance.connect(self.avancer)
        self.fil.fini.connect(self.analyse_finie)
        self.fil.start()

    def recevoir(self, l):
        if self.suite:
            return
        for f in l:
            core.evaluer(f, self.repli.isChecked())
        self.modele.ajouter(l)
        self.compter()

    def avancer(self, n, total):
        self.barre.setRange(0, total)
        self.barre.setValue(n)
        self.etat.setText(f'Lecture des dates : {n} / {total}')

    def analyse_finie(self, erreur):
        arret = self.fil.isInterruptionRequested()
        self.fil.wait()
        self.fil = None
        self.barre.hide()
        self.b_analyse.setText('Actualiser')
        self.b_analyse.setEnabled(True)
        if self.suite:
            self.suite = ''
            self.analyser()
            return
        self.planifier()
        self.compter('Analyse interrompue, liste partielle.' if arret else '')
        if erreur:
            QMessageBox.critical(self, "L'analyse a échoué", erreur)

    # ------------------------------------------------ table

    def ligne(self, i):
        return self.modele.l[self.filtre.mapToSource(i).row()]

    def affichees(self):
        return [self.ligne(self.filtre.index(r, 0)) for r in range(self.filtre.rowCount())]

    def selection(self):
        return [self.ligne(i) for i in self.table.selectionModel().selectedRows()]

    def filtrer(self, *_):
        self.filtre.regler(self.choix.currentData() or '', self.cherche.text())
        self.compter()

    def compter(self, avant=''):
        l = self.modele.l
        n = sum(f.coche and bool(f.nouveau) for f in l)
        self.b_renommer.setText(f'Renommer {n} fichier{"s" if n > 1 else ""}' if n else 'Renommer')
        self.b_renommer.setEnabled(n > 0 and not self.fil)
        if l:
            g = sum(f.gravite >= 2 for f in l)
            self.etat.setText(f'{avant} {len(l)} fichiers, {self.filtre.rowCount()} affichés · '
                              f'{g} avec une incohérence importante · {n} cochés'.strip())
        elif self.racine and not self.fil:
            self.etat.setText('Aucun fichier dans ce dossier.')
        # jamais de liste blanche sans explication
        rien = self.filtre.rowCount() == 0
        self.table.setVisible(not rien)
        self.vide.setVisible(rien)
        if rien:
            self.vide.setText(self.message_vide())

    def message_vide(self):
        if self.fil:
            return 'Lecture du dossier…'
        if self.modele.l:
            return 'Aucun fichier ne correspond au filtre ou à la recherche.\n' \
                   'Choisissez « Tous les fichiers » pour tout revoir.'
        if not self.racine:
            return 'Choisissez un dossier à gauche.'
        try:
            n = sum(e.is_dir() and not e.name.startswith('.') for e in os.scandir(self.racine))
        except OSError:
            return "Vous n'avez pas le droit de lire ce dossier."
        if n and not self.sous.isChecked():
            return f'Pas de fichier directement dans ce dossier, mais {n} sous-dossier(s).\n' \
                   'Ouvrez-en un à gauche, ou cochez « Inclure les sous-dossiers ».'
        return 'Ce dossier ne contient aucun fichier.'

    def cocher(self, v):
        for f in (self.affichees() if v else self.modele.l):
            f.coche = v and bool(f.nouveau)
        self.modele.rafraichir()

    def planifier(self, *_):
        core.planifier(self.modele.l, self.motif.currentText())
        for f in self.modele.l:
            f.coche = f.coche and bool(f.nouveau)
        self.modele.rafraichir()

    def reevaluer(self, *_):
        for f in self.modele.l:
            core.evaluer(f, self.repli.isChecked())
        self.planifier()

    def montrer(self, i, *_):
        if not i.isValid():
            return
        f = self.ligne(i)
        self.apercu.montrer(f.chemin)
        t = [f.nom, '', f'Prise de vue : {fdate(f.prise) or "absente"}', f'Modification : {fdate(f.modif)}',
             f'Création sur ce disque : {fdate(f.creation) or "inconnue"}']
        if f.appareil:
            t.append(f'Appareil : {f.appareil}')
        if f.gps:
            t.append(f'Lieu : {f.lieu or "inconnu"} ({f.gps[0]:.4f}, {f.gps[1]:.4f})')
        if f.anomalies:
            t += ['', 'Incohérences :'] + ['• ' + v for v in f.anomalies.values()]
        self.details.setText('\n'.join(t))

    def ouvrir(self, f):
        QDesktopServices.openUrl(QUrl.fromLocalFile(f.chemin))

    def menu_ligne(self, pos):
        i = self.table.indexAt(pos)
        if not i.isValid():
            return
        f, m = self.ligne(i), QMenu(self)
        m.addAction('Ouvrir', lambda: self.ouvrir(f))
        m.addAction('Ouvrir le dossier', lambda: QDesktopServices.openUrl(QUrl.fromLocalFile(f.dossier)))
        m.addSeparator()
        m.addAction('Cocher la sélection', lambda: self.cocher_selection(True))
        m.addAction('Décocher la sélection', lambda: self.cocher_selection(False))
        m.addAction('Corriger la date…', self.corriger_date)
        m.addAction('Écrire les dates…', self.ecrire_dates)
        m.addAction('Oublier les corrections manuelles', self.oublier)
        m.addSeparator()
        m.addAction('Mettre à la corbeille…', lambda: self.retirer(False))
        m.addAction('Supprimer définitivement…', lambda: self.retirer(True))
        m.exec_(self.table.viewport().mapToGlobal(pos))

    def cocher_selection(self, v):
        for f in self.selection():
            f.coche = v and bool(f.nouveau)
        self.modele.rafraichir()

    def corriger_date(self):
        l = [f for f in self.selection() if f.media]
        if not l:
            QMessageBox.information(self, 'Corriger la date',
                                    'Sélectionnez d’abord une ou plusieurs photos ou vidéos dans la liste.')
            return
        d = DialogueDate(l, self)
        if d.exec_():
            d.appliquer()
            self.reevaluer()

    def oublier(self):
        for f in self.selection():
            f.manuelle, f.nom_manuel = None, ''
        self.reevaluer()

    # ------------------------------------------------ actions sur les fichiers

    def renommer(self):
        l = [f for f in self.modele.l if f.coche and f.nouveau]
        if not l:
            return
        caches = len(l) - sum(f.coche and bool(f.nouveau) for f in self.affichees())
        ex = '\n'.join(f'{f.nom}  →  {f.nouveau}' for f in l[:8])
        t = f'{len(l)} fichier(s) vont changer de nom :\n\n{ex}' + ('\n…' if len(l) > 8 else '')
        if caches:
            t += f'\n\nAttention : {caches} fichier(s) coché(s) ne sont pas visibles avec le filtre actuel.'
        t += '\n\nAucun fichier existant ne sera remplacé. Vous pourrez annuler avec Ctrl+Z.'
        if not confirmer(self, 'Renommer', t, 'Renommer'):
            return
        QApplication.setOverrideCursor(Qt.WaitCursor)
        try:
            n, err, _ = core.appliquer(l)
        except OSError as e:
            n, err = 0, [f'Journal impossible à écrire, rien n’a été renommé : {e}']
        finally:
            QApplication.restoreOverrideCursor()
        self.reevaluer()
        self.bilan(f'{n} fichier(s) renommé(s).', err)

    def retirer(self, definitif):
        """Retire les lignes sélectionnées (en bleu), pas les lignes cochées pour le renommage."""
        l = self.selection()
        if self.fil or not l:
            QMessageBox.information(self, 'Retirer des fichiers', 'Attendez la fin de la lecture du dossier.'
                                    if self.fil else 'Sélectionnez d’abord un ou plusieurs fichiers dans la liste.')
            return
        if not doublons.demander_retrait(self, [f.chemin for f in l], definitif, confirmer):
            return
        faits, err = set(), []
        for f in l:
            try:
                doublons.retirer(f.chemin, definitif)
                faits.add(id(f))
            except OSError as e:
                err.append(f'{f.chemin} : {e.strerror}')
        self.modele.charger([f for f in self.modele.l if id(f) not in faits], self.racine)
        self.planifier()
        self.compter(f'{len(faits)} fichier(s) ' + ('supprimé(s) définitivement.' if definitif
                                                    else 'mis à la corbeille.'))
        doublons.signaler(self, err)

    def chercher_doublons(self):
        if not self.racine:
            return
        d = doublons.Doublons(self.racine, Apercu, confirmer, self)
        d.exec_()
        if d.modifie:
            self.analyser()

    def pret(self):
        if self.fil or not self.modele.l:
            QMessageBox.information(self, 'MediaSort', 'Attendez la fin de la lecture du dossier.' if self.fil
                                    else 'Ouvrez d’abord un dossier qui contient des photos ou des vidéos.')
            return False
        return True

    def ecrire_dates(self):
        if self.pret():
            d = outils.EcrireDates(self.selection(), self.affichees(), confirmer, self)
            if d.exec_():
                self.reevaluer()
                self.bilan(d.resume, d.erreurs)

    def ranger(self):
        if self.pret():
            d = outils.Ranger(self.selection(), self.affichees(), self.racine, confirmer, self)
            if d.exec_():
                self.bilan(d.resume, d.erreurs)
                self.sous.blockSignals(True)
                self.sous.setChecked(True)      # les fichiers sont maintenant dans des sous-dossiers
                self.sous.blockSignals(False)
                self.adresse.setText(self.racine)
                self.analyser()

    def carte(self):
        if not self.pret():
            return
        l = [f for f in self.affichees() if f.gps]
        if not l:
            QMessageBox.information(self, 'Carte', 'Aucune des photos affichées ne contient de position GPS.\n\n'
                                    'Les téléphones l’enregistrent si la localisation est activée ; les messageries '
                                    'l’effacent souvent. Pensez à cocher « Inclure les sous-dossiers ».')
            return
        from .carte import Carte
        d = Carte(l, Apercu, self)
        if d.exec_():
            self.filtre.carte = {f.chemin for f in d.choisies}
            self.cherche.clear()
            self.choix.setCurrentIndex(self.choix.findData('G'))
            self.filtrer()

    def sauvegarde(self):
        outils.Sauvegarde(self.racine, self).exec_()

    def abimes(self):
        if self.racine:
            d = outils.Abimes(self.racine, Apercu, confirmer, self)
            d.exec_()
            if d.modifie:
                self.analyser()

    def vider_originaux(self):
        outils.vider_originaux(self, confirmer)

    def bilan(self, t, err):
        m = QMessageBox(QMessageBox.Warning if err else QMessageBox.Information, 'Terminé', t, parent=self)
        if err:
            m.setInformativeText(f'{len(err)} problème(s) : voir les détails.')
            m.setDetailedText('\n'.join(err))
        m.exec_()

    def annuler(self):
        if self.fil:
            QMessageBox.information(self, 'Annuler', 'Attendez la fin de la lecture du dossier.')
            return
        j = core.dernier_journal()
        if not j:
            QMessageBox.information(self, 'Annuler', 'Aucune action à annuler.')
            return
        ops = core.lire_journal(j)
        t = core.titre_journal(ops)
        if not confirmer(self, 'Annuler', f'Annuler cette action ?\n\n{t}, le {core.date_journal(j)}', 'Annuler cette action'):
            return
        QApplication.setOverrideCursor(Qt.WaitCursor)
        try:
            n, err = core.annuler(j)
        finally:
            QApplication.restoreOverrideCursor()
        self.bilan(f'{n} fichier(s) sont revenus à leur état précédent.', err)
        if self.racine:
            self.adresse.setText(self.racine)
            self.analyser()

    def exporter(self):
        if not self.modele.l:
            QMessageBox.information(self, 'Exporter', 'Ouvrez d’abord un dossier.')
            return
        p, _ = QFileDialog.getSaveFileName(self, 'Exporter', os.path.expanduser('~/dates.csv'), 'CSV (*.csv)')
        if not p:
            return
        try:
            self.ecrire_csv(p)
        except OSError as e:
            QMessageBox.critical(self, 'Export impossible', str(e))

    def ecrire_csv(self, p):
        # point-virgule et BOM : s'ouvre directement dans LibreOffice ou Excel en français
        with open(p, 'w', newline='', encoding='utf-8-sig', errors='replace') as s:
            w = csv.writer(s, delimiter=';')
            w.writerow(['Chemin', 'Prise de vue', 'Date du nom', 'Modification', 'Création', 'Appareil',
                        'Incohérences', 'Détail', 'Date retenue', 'Source', 'Nouveau nom', 'Ville', 'Pays', 'Latitude',
                        'Longitude'])
            for f in self.affichees():
                w.writerow([f.chemin, fdate(f.prise), f.du_nom.texte() if f.du_nom else '', fdate(f.modif),
                            fdate(f.creation), f.appareil, ' · '.join(core.ANOMALIES[a][1] for a in f.anomalies),
                            ' | '.join(f.anomalies.values()), f.retenue.texte() if f.retenue else '', f.source,
                            f.nouveau, f.ville, f.pays, *(str(x).replace('.', ',') for x in f.gps or ('', ''))])

    def aide(self):
        QMessageBox.information(self, 'Incohérences', (
            '<p><b>Rouge : la date est probablement fausse</b><br>'
            '<i>Nom ≠ prise de vue</i> : le nom donne une autre date que l’appareil, souvent après une retouche.<br>'
            '<i>Dossier ≠ date</i> : le dossier s’appelle « août 2004 » mais la photo dit janvier. '
            'L’horloge de l’appareil était sans doute déréglée. Sélectionnez les photos puis « Corriger la date… ».<br>'
            '<i>Date impossible</i> : date future ou antérieure à 1990.</p>'
            '<p><b>Orange : à vérifier</b><br>'
            '<i>Photo numérisée</i> : la date est celle du scan.<br>'
            '<i>Sans date interne</i> : photo reçue par messagerie, capture d’écran…<br>'
            '<i>Dates internes différentes</i>, <i>Modifié avant la prise de vue</i>.</p>'
            '<p><b>Gris : normal le plus souvent</b><br>'
            '<i>Date de modification décalée</i> : le fichier a été copié ou retouché plus tard.</p>'))

    def a_propos(self):
        QMessageBox.about(self, 'MediaSort', (
            f'<b>MediaSort {VERSION}</b><p>Trie, date, range et vérifie vos fichiers. Fonctionne sans Internet.</p>'
            '<p>Métadonnées : ExifTool. Villes : GeoNames (CC BY 4.0). Contours des pays : Natural Earth.</p>'))

    def closeEvent(self, e):
        if self.fil:
            self.fil.requestInterruption()
            self.fil.wait()
        e.accept()


def main():
    try:
        core.migrer()
    except OSError as e:
        print('Anciens journaux non repris :', e, file=sys.stderr)
    app = QApplication(sys.argv)
    app.setApplicationName('MediaSort')
    app.setDesktopFileName('mediasort')
    app.setWindowIcon(QIcon.fromTheme('mediasort'))
    f = Fenetre(sys.argv[1] if len(sys.argv) > 1 and os.path.isdir(sys.argv[1]) else None)
    f.show()
    sys.exit(app.exec_())

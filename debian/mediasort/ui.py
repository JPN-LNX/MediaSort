"""MediaSort - interface graphique (PyQt5)."""
import csv
import os
import shutil
import sys

from PyQt5.QtCore import (QAbstractTableModel, QDateTime, QDir, QModelIndex, QSettings, QSize, QSortFilterProxyModel, QStandardPaths,
                          Qt, QThread, QUrl, pyqtSignal)
from PyQt5.QtGui import QColor, QDesktopServices, QIcon, QImageReader, QPixmap
from PyQt5.QtWidgets import (QAbstractItemView, QAction, QApplication, QCheckBox, QComboBox, QDateTimeEdit, QDialog,
                             QDialogButtonBox, QFileDialog, QFileSystemModel, QFormLayout, QHBoxLayout, QHeaderView,
                             QLabel, QLineEdit, QMainWindow, QMenu, QMessageBox, QProgressBar, QPushButton,
                             QSizePolicy, QSplitter, QStackedWidget, QTableView, QToolButton, QTreeView, QVBoxLayout, QWidget)

from . import core, doublons, outils, propositions
from .accueil import Accueil

VERSION = '3.2'
COLS = ['', 'Nom actuel', 'Prise de vue', 'Date du nom', 'Modification', 'Création', 'Problème de date', 'Nouveau nom',
        'Date retenue', 'Dossier', 'Lieu', 'Correction proposée']
C_COCHE, C_NOM, C_PRISE, C_DNOM, C_MODIF, C_CREA, C_ANO, C_NOUV, C_RET, C_DOS, C_LIEU, C_PROP = range(12)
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


STYLE = '''
QPushButton, QToolButton { padding: 7px 14px; }
QToolButton::menu-indicator { image: none; }
QComboBox, QLineEdit { padding: 4px; }
QPushButton#tache { text-align: left; border: 1px solid palette(mid); border-radius: 12px; background: palette(base); }
QPushButton#tache:hover, QPushButton#tache:focus { border: 2px solid #d2603a; }
QPushButton#tache:pressed { background: palette(midlight); }
QPushButton#principal { background: #24566b; color: white; font-weight: bold; border: none; border-radius: 6px;
                        padding: 10px 20px; }
QPushButton#principal:hover { background: #2f6c86; }
QPushButton#principal:disabled { background: palette(midlight); color: palette(mid); }
'''
# mode -> (titre, consigne, filtre de départ, colonnes montrées ou None pour toutes)
MODES = {
    'dates': ('Corriger les dates',
              'Cliquez sur « Corrections proposées » pour vérifier ce que MediaSort peut corriger seul. '
              'Pour les autres : <b>1.</b> sélectionnez les fichiers, <b>2.</b> indiquez leur vraie date, '
              '<b>3.</b> inscrivez-la.',
              '!', {C_NOM, C_ANO, C_PROP, C_PRISE, C_RET, C_DOS}),
    'renommer': ('Renommer',
                 'Vérifiez les nouveaux noms, décochez ce que vous ne voulez pas changer, puis cliquez sur Renommer. '
                 'Les fichiers dont la date est douteuse ne sont pas cochés.',
                 'R', {C_COCHE, C_NOM, C_NOUV, C_ANO, C_DOS}),
    'parcourir': ('Voir tous les fichiers', '', '', None),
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
                    C_PROP: self.proposition(f) or '\uffff',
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
            if c == C_PROP:
                return self.proposition(f)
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

    @staticmethod
    def proposition(f):
        p = propositions.proposer(f)
        if not p or p.groupe == propositions.COPIE:
            return ''
        if p.groupe == propositions.DOUTE:
            return 'À vous de choisir'
        origine = {'prise': 'prise de vue', 'nom': 'nom du fichier', 'voisines': 'photos voisines'}[p.choix[0]]
        return f'{p.moment(p.choix[0]).texte()} ({origine})'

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
        x = self.f[0]
        d = x.retenue.d if x.retenue else x.estimee.d if x.estimee else x.prise or x.modif
        self.edit = QDateTimeEdit(QDateTime(d.year, d.month, d.day, d.hour, d.minute, d.second))
        self.edit.setDisplayFormat('dd/MM/yyyy HH:mm:ss')
        self.edit.setCalendarPopup(True)
        self.decaler = QCheckBox("Garder les écarts de temps entre les photos")
        self.decaler.setChecked(all(f.prise for f in self.f))
        self.decaler.setEnabled(all(f.prise for f in self.f))
        self.jour = QCheckBox("L'heure est inconnue : n'utiliser que le jour")
        self.jour.setChecked(bool(x.estimee and not x.retenue))
        self.decaler.setEnabled(self.decaler.isEnabled() and not self.jour.isChecked())
        self.jour.toggled.connect(lambda b: self.decaler.setEnabled(not b and all(f.prise for f in self.f)))
        t = QLabel(f"{len(self.f)} fichier(s). Première photo : <b>{self.f[0].nom}</b><br>"
                   "Indiquez sa vraie date. Elle servira au nouveau nom et au rangement. Pour l'inscrire aussi dans "
                   "les photos, cliquez ensuite sur « Inscrire les dates dans les fichiers… ».")
        if x.estimee and not x.retenue:
            t.setText(t.text() + f"<br>Suggestion d’après les photos voisines : <b>{x.estimee.texte()}</b>.")
        t.setWordWrap(True)
        self.modif = QCheckBox('Ou prendre la date de modification de chaque fichier')
        self.modif.setToolTip('Moins sûr : c’est parfois la date de réception ou de copie')
        self.modif.toggled.connect(self.edit.setDisabled)
        self.modif.toggled.connect(self.jour.setDisabled)
        self.modif.toggled.connect(lambda v: self.decaler.setEnabled(
            not v and not self.jour.isChecked() and all(f.prise for f in self.f)))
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
        l.addRow(self.modif)
        l.addRow(b)

    def appliquer(self):
        if self.modif.isChecked():
            for f in self.f:
                f.manuelle = core.Moment(f.modif)
            return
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
        self.resize(1200, 780)
        self.setStyleSheet(STYLE)
        self.reglages = QSettings('mediasort', 'mediasort')
        self.racine, self.fil, self.suite = '', None, ''
        self.mode, self.frais, self.apres = 'accueil', False, None     # frais : la liste correspond au dossier
        self.dernier_bilan = None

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
        self.sous.toggled.connect(self.regler_sous)
        self.b_analyse = QPushButton('Actualiser')
        self.b_analyse.clicked.connect(self.analyser_ou_stop)
        haut = QHBoxLayout()
        b = QPushButton('Dossier parent')
        b.clicked.connect(lambda: self.choisir(os.path.dirname(self.adresse.text())))
        for w in (b, self.adresse, self.sous, self.b_analyse):
            haut.addWidget(w)

        # filtres
        self.choix = QComboBox()
        for t, c in [('Tous les fichiers', ''), ('Dates douteuses', '!'), ('Tous les problèmes de date', '*'),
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
        h.setStretchLastSection(True)
        for c, w in enumerate((30, 230, 165, 165, 165, 165, 230, 260, 230, 200, 170, 270)):
            self.table.setColumnWidth(c, w)
        # l'essentiel d'abord : incohérences et nouveau nom juste après le nom actuel
        h.moveSection(C_ANO, 2)
        h.moveSection(C_NOUV, 3)
        h.moveSection(h.visualIndex(C_PROP), 3)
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
        self.b_cocher = QPushButton('Tout cocher')
        self.b_cocher.setToolTip('Coche toutes les lignes affichées')
        self.b_cocher.clicked.connect(lambda: self.cocher(True))
        b_deco = QPushButton('Tout décocher')
        b_deco.clicked.connect(lambda: self.cocher(False))
        self.b_date = QPushButton('Indiquer la vraie date…')
        self.b_date.setToolTip('Pour les lignes sélectionnées dont la date retenue est fausse ou absente')
        self.b_date.clicked.connect(self.corriger_date)
        self.b_nom = QPushButton('Prendre la date du nom…')
        self.b_nom.setToolTip('Inscrit dans les photos sélectionnées la date écrite dans leur nom de fichier')
        self.b_nom.clicked.connect(self.date_du_nom)
        self.b_renommer = QPushButton('Renommer')
        self.b_renommer.setObjectName('principal')
        self.b_renommer.clicked.connect(self.renommer)
        self.b_modele = QPushButton('Changer le modèle de nom')
        self.b_modele.setCheckable(True)
        self.b_modele.toggled.connect(lambda v: self.boite_modele.setVisible(v or self.mode == 'parcourir'))
        self.b_selection = QPushButton('Tout sélectionner')
        self.b_selection.clicked.connect(self.table.selectAll)
        self.b_ecrire = QPushButton('Inscrire les dates dans les fichiers…')
        self.b_ecrire.clicked.connect(self.ecrire_dates)
        self.b_prop = QPushButton('Corrections proposées…')
        self.b_prop.setObjectName('principal')
        self.b_prop.setToolTip('Dates tirées du nom, conflits entre le nom et la prise de vue…')
        self.b_prop.clicked.connect(self.corrections)
        l1, l2, l3 = QHBoxLayout(), QHBoxLayout(), QHBoxLayout()
        l1.setContentsMargins(0, 0, 0, 0)
        l1.addWidget(QLabel('Modèle de nom :'))
        l1.addWidget(self.motif, 1)
        l1.addWidget(self.repli)
        self.boite_modele = QWidget()
        self.boite_modele.setLayout(l1)
        for w in (self.b_cocher, b_deco, self.b_modele, self.b_selection, self.b_date, self.b_nom):
            l2.addWidget(w)
        l2.addStretch(1)
        # deux rangées : la fenêtre doit tenir sur l'écran d'un petit portable
        l3.addStretch(1)
        l3.addWidget(self.b_ecrire)
        l3.addWidget(self.b_prop)
        l3.addWidget(self.b_renommer)
        self.par_mode = {self.b_cocher: ('renommer', 'parcourir'), b_deco: ('renommer', 'parcourir'),
                         self.b_modele: ('renommer',), self.b_selection: ('dates',),
                         self.b_date: ('dates', 'parcourir'), self.b_ecrire: ('dates', 'parcourir'),
                         self.b_nom: ('dates', 'parcourir'), self.b_prop: ('dates',),
                         self.b_renommer: ('renommer', 'parcourir'), self.arbre: ('parcourir',)}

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
        lc.addWidget(self.boite_modele)
        lc.addLayout(l2)
        lc.addLayout(l3)
        for w, modes in self.par_mode.items():
            w.setVisible('dates' in modes)
        sp = QSplitter()
        for w in (self.arbre, centre, droite):
            sp.addWidget(w)
        sp.setSizes([230, 880, 290])
        sp.setStretchFactor(1, 1)
        # bandeau commun aux écrans de travail
        self.b_retour = QPushButton('←  Accueil')
        self.b_retour.clicked.connect(lambda: self.aller('accueil'))
        self.titre = QLabel()
        self.titre.setStyleSheet('font-size: 15pt; font-weight: bold')
        self.ou = QLabel()
        self.ou.setTextFormat(Qt.PlainText)
        self.ou.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Preferred)
        self.consigne = QLabel()
        self.consigne.setWordWrap(True)
        self.consigne.setStyleSheet('font-size: 11pt')
        bandeau = QHBoxLayout()
        bandeau.addWidget(self.b_retour)
        bandeau.addSpacing(8)
        bandeau.addWidget(self.titre)
        bandeau.addSpacing(8)
        bandeau.addWidget(self.ou, 1)
        self.boite_adresse = QWidget()
        haut.setContentsMargins(0, 0, 0, 0)
        self.boite_adresse.setLayout(haut)
        travail = QWidget()
        lt = QVBoxLayout(travail)
        lt.addLayout(bandeau)
        lt.addWidget(self.consigne)
        lt.addWidget(self.boite_adresse)
        lt.addWidget(sp, 1)

        self.accueil = Accueil()
        self.accueil.sous.setChecked(self.reglages.value('sous', 'oui') == 'oui')
        self.sous.blockSignals(True)
        self.sous.setChecked(self.accueil.sous.isChecked())
        self.sous.blockSignals(False)
        self.accueil.sous.toggled.connect(self.regler_sous)
        self.accueil.changer.clicked.connect(self.parcourir)
        self.accueil.tache.connect(self.lancer)

        self.pages = QStackedWidget()
        self.pages.addWidget(self.accueil)
        self.pages.addWidget(travail)
        self.b_annuler = QPushButton('Annuler la dernière action…')
        self.b_annuler.clicked.connect(self.annuler)
        self.b_plus = QToolButton()
        self.b_plus.setText('Autres options  ▾')
        self.b_plus.setPopupMode(QToolButton.InstantPopup)
        pied = QHBoxLayout()
        pied.setContentsMargins(12, 0, 12, 0)
        pied.addWidget(self.b_annuler)
        pied.addStretch(1)
        pied.addWidget(self.b_plus)
        tout = QWidget()
        l = QVBoxLayout(tout)
        l.setContentsMargins(0, 0, 0, 4)
        l.addWidget(self.pages, 1)
        l.addLayout(pied)
        self.setCentralWidget(tout)

        self.barre = QProgressBar()
        self.barre.setMaximumWidth(260)
        self.barre.hide()
        self.b_stop = QPushButton('Arrêter')
        self.b_stop.clicked.connect(self.analyser_ou_stop)
        self.b_stop.hide()
        self.etat = QLabel()
        self.statusBar().addWidget(self.etat, 1)
        self.statusBar().addPermanentWidget(self.barre)
        self.statusBar().addPermanentWidget(self.b_stop)

        # tout reste accessible ici et par les raccourcis clavier
        m = QMenu(self)
        self.b_plus.setMenu(m)
        self.action(m, 'Ouvrir un dossier…', self.parcourir, 'Ctrl+O')
        self.liste_seule = [
            self.action(m, 'Exporter la liste affichée (CSV)…', self.exporter, 'Ctrl+E'),
            self.action(m, 'Mettre la sélection à la corbeille…', lambda: self.retirer(False), 'Del'),
            self.action(m, 'Supprimer définitivement la sélection…', lambda: self.retirer(True), 'Shift+Del')]
        m.addSeparator()
        for titre, c, touche in (
                ('Grand ménage…', 'menage', None), ('Faire le bilan du dossier…', 'bilan', 'Ctrl+B'),
                ('Trouver les doublons…', 'doublons', 'Ctrl+D'),
                ('Tout rassembler…', 'rassembler', None), ('Ranger par date…', 'ranger', 'Ctrl+R'),
                ('Voir sur une carte…', 'carte', 'Ctrl+M'), ('Faire la sauvegarde…', 'copie', 'Ctrl+S'),
                ('Vérifier une sauvegarde…', 'sauvegarde', None), ('Dossiers vides ou en double…', 'dossiers', None),
                ('Ranger les documents…', 'documents', None), ('Tri rapide…', 'tri', None),
                ('Fichiers abîmés…', 'abimes', None), ('Faire de la place…', 'place', None),
                ('Trier les photos ratées…', 'ratees', None), ('Ajouter un lieu…', 'lieu', None),
                ('Trier la musique…', 'musique', None), ('Compléter les genres…', 'musique_genres', None)):
            self.action(m, titre, lambda c=c: self.lancer(c), touche)
        self.liste_seule.append(self.action(m, 'Corrections de dates proposées…', self.corrections, 'Ctrl+P'))
        self.liste_seule.append(self.action(m, 'Inscrire les dates dans les fichiers…', self.ecrire_dates, 'Ctrl+I'))
        m.addSeparator()
        self.a_annuler = self.action(m, 'Annuler la dernière action…', self.annuler, 'Ctrl+Z')
        self.action(m, 'Effacer les originaux conservés…', self.vider_originaux)
        m.addSeparator()
        self.action(m, 'Que signifient les problèmes de date ?', self.aide, 'F1')
        self.action(m, 'À propos', self.a_propos)
        self.action(m, 'Quitter', self.close, 'Ctrl+Q')

        self.aller('accueil')
        self.compter()
        images = QStandardPaths.writableLocation(QStandardPaths.PicturesLocation)
        depart = depart or self.reglages.value('dossier', '')
        if not os.path.isdir(depart):       # premier lancement, ou disque débranché
            depart = images if os.path.isdir(images) else os.path.expanduser('~')
        if os.path.isdir(depart):
            self.choisir(depart)

    def action(self, menu, titre, f, raccourci=None):
        a = QAction(titre, self)
        a.triggered.connect(lambda *_: f())
        if raccourci:
            a.setShortcut(raccourci)
        menu.addAction(a)
        self.addAction(a)               # le raccourci marche même menu fermé
        return a

    # ------------------------------------------------ écrans

    def aller(self, mode):
        self.mode = mode
        for f in self.modele.l:
            # sécurité : on ne garde pas de cases cochées d'un écran à l'autre
            f.coche = mode == 'renommer' and bool(f.nouveau) and (f.gravite < 3 or f.manuelle is not None)
        for a in self.liste_seule:
            a.setEnabled(mode != 'accueil')
        self.table.clearSelection()
        self.cherche.clear()
        titre, consigne, filtre, colonnes = MODES.get(mode, ('', '', '', None))
        self.choix.setCurrentIndex(self.choix.findData(filtre))
        self.filtrer()
        if mode != 'accueil':
            self.titre.setText(titre)
            self.consigne.setText(consigne)
            self.consigne.setVisible(bool(consigne))
            self.boite_adresse.setVisible(mode == 'parcourir')
            self.boite_modele.setVisible(mode == 'parcourir' or mode == 'renommer' and self.b_modele.isChecked())
            for w, modes in self.par_mode.items():
                w.setVisible(mode in modes)
            for c in range(len(COLS)):
                self.table.setColumnHidden(c, colonnes is not None and c not in colonnes)
        self.modele.rafraichir()
        self.pages.setCurrentIndex(mode != 'accueil')
        self.maj()

    def maj(self):
        """Met à jour ce qui dépend du dossier, de la lecture en cours et de l'historique."""
        self.accueil.montrer(self.racine)
        self.ou.setText('' if self.mode == 'parcourir' else self.racine)
        self.ou.setToolTip(self.racine)
        self.accueil.occupe(bool(self.fil))
        self.b_stop.setVisible(bool(self.fil))
        self.accueil.message.setText('Lecture des fichiers en cours…' if self.fil
                                     else '')
        j = None if self.fil else core.dernier_journal()
        self.b_annuler.setEnabled(bool(j))
        self.a_annuler.setEnabled(bool(j))
        self.b_annuler.setToolTip(core.titre_journal(core.lire_journal(j)) if j else 'Rien à annuler')

    def lancer(self, tache):
        if self.fil:
            return
        if tache == 'bilan':
            return self.avec_liste(self.faire_bilan)
        direct = {'doublons': self.chercher_doublons, 'sauvegarde': self.sauvegarde, 'copie': self.copie,
                  'menage': self.grand_menage, 'dossiers': self.dossiers, 'documents': self.documents, 'tri': self.tri, 'abimes': self.abimes,
                  'place': self.place, 'rassembler': self.rassembler, 'ratees': self.ratees, 'musique': self.musique,
                  'musique_genres': lambda: self.musique('genres'), 'musique_noms': lambda: self.musique(False),
                  'musique_ranger': lambda: self.musique(True)}
        if tache in direct:
            direct[tache]()
        else:
            self.avec_liste({'ranger': self.ranger, 'carte': self.carte, 'lieu': self.lieu}.get(tache, lambda: self.aller(tache)))

    def avec_liste(self, suite):
        """Lance `suite` une fois le dossier lu."""
        if self.frais:
            suite()
        else:
            self.apres = suite
            self.analyser()

    def perimer(self):
        """Le contenu du dossier a changé : relire maintenant si la liste est à l'écran, sinon plus tard."""
        self.frais, self.dernier_bilan = False, None
        if self.mode != 'accueil':
            self.analyser()
        else:
            self.modele.charger([], self.racine)
            self.compter()
            self.maj()

    def regler_sous(self, v):
        for c in (self.sous, self.accueil.sous):
            c.blockSignals(True)
            c.setChecked(v)
            c.blockSignals(False)
        self.reglages.setValue('sous', 'oui' if v else 'non')
        self.perimer()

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
            if self.mode == 'accueil':
                self.racine = d
                self.reglages.setValue('dossier', d)
            self.perimer()

    def parcourir(self):
        d = QFileDialog.getExistingDirectory(self, 'Choisir un dossier', self.adresse.text())
        if d:
            self.choisir(d)

    def analyser_ou_stop(self):
        if self.fil:
            self.fil.requestInterruption()
            self.arrete = True              # Qt oublie la demande dès que le fil est terminé
            self.suite, self.apres = '', None
            self.b_stop.setEnabled(False)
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
        self.fil, self.frais, self.arrete = Analyse(d, self.sous.isChecked(), self), False, False
        self.maj()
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
        self.accueil.message.setText(f'Lecture des fichiers : {n} / {total}')

    def analyse_finie(self, erreur):
        arret = self.arrete
        self.fil.wait()
        self.fil = None
        self.barre.hide()
        self.b_analyse.setText('Actualiser')
        self.b_analyse.setEnabled(True)
        if self.suite:
            self.suite = ''
            self.analyser()
            return
        self.b_stop.setEnabled(True)
        self.frais, suite, self.apres = not arret and not erreur, self.apres, None
        self.planifier()
        self.compter('Lecture interrompue, liste partielle.' if arret else '')
        self.maj()
        if erreur:
            QMessageBox.critical(self, "La lecture a échoué", erreur)
        elif suite and not arret:
            suite()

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
                              f'{g} avec une date douteuse{f" · {n} cochés" if n else ""}'.strip())
        elif not self.fil:
            self.etat.setText('Aucun fichier dans ce dossier.' if self.frais else '')
        n = sum(1 for f in l if (p := propositions.proposer(f)) and p.groupe != propositions.COPIE) \
            if self.mode == 'dates' and not self.fil else 0
        self.b_prop.setText(f'Corrections proposées ({n})…' if n else 'Corrections proposées…')
        self.b_prop.setEnabled(bool(l) and not self.fil)
        # jamais de liste blanche sans explication
        rien = self.filtre.rowCount() == 0
        self.table.setVisible(not rien)
        self.vide.setVisible(rien)
        if rien:
            self.vide.setText(self.message_vide())

    def message_vide(self):
        if self.fil:
            return 'Lecture du dossier…'
        if self.modele.l and not self.cherche.text() and self.choix.currentData() == {'dates': '!', 'renommer': 'R'}.get(
                self.mode):
            return ('Aucune date douteuse dans ce dossier.' if self.mode == 'dates'
                    else 'Tous les fichiers datés portent déjà un nom clair.')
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
        if not self.fil:
            core.voisinage(self.modele.l)
        core.planifier(self.modele.l, self.motif.currentText())
        for f in self.modele.l:
            f.coche = f.coche and bool(f.nouveau)
        self.modele.rafraichir()
        self.compter()                  # après le filtre, qui suit les changements de date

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
        m.addAction('Indiquer la vraie date…', self.corriger_date)
        m.addAction('Prendre la date du nom…', self.date_du_nom)
        m.addAction('Inscrire les dates dans les fichiers…', self.ecrire_dates)
        m.addAction('Oublier les corrections manuelles', self.oublier)
        m.addSeparator()
        m.addAction('Mettre à la corbeille…', lambda: self.retirer(False))
        m.addAction('Supprimer définitivement…', lambda: self.retirer(True))
        m.exec_(self.table.viewport().mapToGlobal(pos))

    def cocher_selection(self, v):
        for f in self.selection():
            f.coche = v and bool(f.nouveau)
        self.modele.rafraichir()

    def date_du_nom(self):
        if not self.pret():
            return
        titre, l = 'Prendre la date du nom', [f for f in self.selection() if f.media]
        if not l:
            QMessageBox.information(self, titre,
                                    'Sélectionnez d’abord une ou plusieurs photos ou vidéos dans la liste.\n\n'
                                    'Pour en choisir plusieurs, cliquez en maintenant la touche Ctrl ou Maj.')
            return
        props, deja, sans = propositions.depuis_nom(l)
        if props:
            self.montrer_corrections(props)
            return
        t = []
        if deja:
            t.append(f'{deja} fichier(s) ont déjà la date de leur nom.')
        if sans:
            t.append(f'{sans} fichier(s) n’ont pas de date reconnue dans leur nom : utilisez « Indiquer la vraie date… ».')
        QMessageBox.information(self, titre, '\n\n'.join(t))

    def corriger_date(self):
        l = [f for f in self.selection() if f.media]
        if not l:
            QMessageBox.information(self, 'Indiquer la vraie date',
                                    'Sélectionnez d’abord une ou plusieurs photos ou vidéos dans la liste.\n\n'
                                    'Pour en choisir plusieurs, cliquez en maintenant la touche Ctrl ou Maj.')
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
        self.dernier_bilan = None
        self.reevaluer()
        self.maj()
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

    def chercher_doublons(self, groupes=None):
        if not self.racine:
            return False
        d = doublons.Doublons(self.racine, Apercu, confirmer, self, groupes)
        if groupes is None:
            d.chercher()                # la recherche part toute seule
        d.exec_()
        if d.modifie:
            self.perimer()
        return d.modifie

    def faire_bilan(self):
        """Montre le bilan, ouvre l'outil choisi, puis revient au bilan."""
        from .bilan import Bilan
        while True:
            douteuses, fausses = (sum(f.gravite >= g for f in self.modele.l) for g in (2, 3))
            d = Bilan(self.racine, self.sous.isChecked(), douteuses, fausses, len(self.modele.l), self.dernier_bilan, self)
            d.exec_()
            self.dernier_bilan = garde = d.resultat
            if d.choix == 'dates':
                return self.aller('dates')
            if d.choix == 'doublons':
                self.chercher_doublons(garde.groupes)
            elif d.choix == 'abimes':
                self.abimes((garde.abimes, garde.compte))
            else:
                return
            if self.frais:
                self.dernier_bilan = garde
            else:                       # des fichiers ont été retirés : relire, puis revenir au bilan
                self.dernier_bilan = garde.sans_les_retires()
                return self.revenir_au_bilan()

    def revenir_au_bilan(self):
        garde = self.dernier_bilan

        def suite():
            self.dernier_bilan = garde
            self.faire_bilan()
        self.avec_liste(suite)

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
                self.dernier_bilan = None       # le contenu des fichiers a changé
                self.reevaluer()
                self.maj()
                self.bilan(d.resume, d.erreurs)

    def corrections(self):
        if not self.pret():
            return
        l = [p for p in map(propositions.proposer, self.modele.l) if p]
        if not l:
            QMessageBox.information(self, 'Corrections proposées', 'Aucune correction à proposer dans ce dossier.\n\n'
                                    'Si une date reste fausse, sélectionnez la photo et indiquez sa vraie date.')
            return
        self.montrer_corrections(l)

    def montrer_corrections(self, l):
        d = outils.Corrections(l, confirmer, self)
        if d.exec_():
            self.dernier_bilan = None
            self.reevaluer()
            self.maj()
            self.bilan(d.resume, d.erreurs)

    def ranger(self):
        if self.pret():
            d = outils.Ranger(self.selection(), self.affichees(), self.racine, confirmer, self)
            if d.exec_():
                self.bilan(d.resume, d.erreurs)
                self.adresse.setText(self.racine)
                self.regler_sous(True)          # les fichiers sont maintenant dans des sous-dossiers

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
            self.aller('parcourir')
            self.choix.setCurrentIndex(self.choix.findData('G'))
            self.filtrer()

    def sauvegarde(self):
        outils.Sauvegarde(self.racine, self).exec_()

    def abimes(self, resultat=None):
        if self.racine:
            d = outils.Abimes(self.racine, Apercu, confirmer, self, resultat)
            d.exec_()
            if d.modifie:
                self.perimer()

    def outil(self, d):
        """Ouvre une fenêtre qui fait d'abord sa propre recherche."""
        if d.chercher():
            d.exec_()
        if d.modifie:
            self.perimer()

    def place(self):
        if self.racine:
            from .menage import Place
            self.outil(Place(self.racine, self.sous.isChecked(), Apercu, confirmer, self))

    def copie(self, dossier=''):
        """Vrai si la sauvegarde de ce dossier est complète."""
        if not (dossier or self.racine):
            return False
        from .fcopie import FaireSauvegarde
        d = FaireSauvegarde(dossier or self.racine, confirmer, self)
        d.exec_()
        return d.complete and d.source.text() == (dossier or self.racine)

    def dossiers(self):
        if self.racine:
            from .fdossiers import Dossiers
            self.outil(Dossiers(self.racine, confirmer, self))

    def tri(self):
        if self.racine:
            from .tri import Tri
            self.outil(Tri(self.racine, self.sous.isChecked(), confirmer, self))

    def documents(self):
        if self.racine:
            from .fdocuments import Documents
            d = Documents(self.racine, self.sous.isChecked(), Apercu, confirmer, self)
            self.outil(d)
            if d.resume:
                self.bilan(d.resume, d.erreurs)

    def grand_menage(self, suivi=None):
        """Montre les étapes, ouvre celle qui est choisie, puis revient aux étapes."""
        from .assistant import Assistant, Suivi
        suivi = suivi or Suivi(self.racine or os.path.expanduser('~'))
        self.aller('accueil')
        while True:
            d = Assistant(suivi, self.racine, confirmer, self)
            d.exec_()
            suivi.garder()
            if not d.choix:
                return
            if d.choix == 'copie':
                if self.copie(suivi.dossier):
                    suivi.noter('copie')
                continue
            if d.choix == 'rassembler':
                arrivee = self.rassembler(suivi.dossier)
                if arrivee:
                    suivi.etat['cible'] = arrivee
                    suivi.noter('rassembler')
                continue
            self.choisir(suivi.cible())
            if not self.sous.isChecked():
                self.regler_sous(True)
            if d.choix in ('dates', 'ranger'):          # il faut d'abord lire les dates : la suite viendra après
                return self.avec_liste(lambda c=d.choix: self.etape_photos(c, suivi))
            {'doublons': self.chercher_doublons, 'ratees': self.ratees}[d.choix]()
            suivi.noter(d.choix)

    def etape_photos(self, cle, suivi):
        if self.modele.l:
            {'dates': self.corrections, 'ranger': self.ranger}[cle]()
        else:
            self.bilan('Aucune photo ni vidéo dans ce dossier.', [])
        suivi.noter(cle)
        self.grand_menage(suivi)

    def rassembler(self, racine=''):
        """Renvoie le dossier d'arrivée, ou '' si rien n'a été rassemblé."""
        from .frassembler import Rassembler
        from .rassembler import NOM
        ailleurs = racine and os.path.realpath(racine) != os.path.realpath(os.path.expanduser('~'))
        d = Rassembler(confirmer, self, [racine], os.path.join(racine, NOM)) if ailleurs else Rassembler(confirmer, self)
        self.outil(d)
        if d.resume:
            t = d.resume
            if d.arrivee:
                self.choisir(d.arrivee)     # les autres boutons travaillent maintenant sur ce dossier
                t += ('\n\nC’est maintenant le dossier à traiter : vous pouvez y chercher les doublons, corriger les '
                      'dates ou ranger par date.')
            self.bilan(t, d.erreurs)
        return d.arrivee

    def ratees(self):
        if self.racine:
            from .menage import Ratees
            self.outil(Ratees(self.racine, self.sous.isChecked(), Apercu, confirmer, self))

    def musique(self, ranger=None):
        """Ouvre la liste des morceaux, et directement le renommage (False), le rangement (True) ou les genres."""
        if self.racine:
            from .fmusique import Musique
            self.outil(Musique(self.racine, self.sous.isChecked(), confirmer, self, ranger))

    def lieu(self):
        if not self.pret():
            return
        from .lieux import Lieux
        d = Lieux(self.modele.l, Apercu, confirmer, self)
        if not d.f:
            QMessageBox.information(self, 'Ajouter un lieu', 'Toutes les photos et vidéos de ce dossier ont déjà un '
                                    'lieu, ou leur format ne permet pas d’en inscrire un.')
            return
        if d.exec_():
            self.dernier_bilan = None
            self.reevaluer()
            self.maj()
            self.bilan(d.resume, d.erreurs)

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
        r, e = outils.executer(self, 'Annulation', lambda *_: core.annuler(j), arretable=False)
        n, err = r or (0, [e])
        self.bilan(f'{n} fichier(s) sont revenus à leur état précédent.', err)
        if self.racine:
            self.adresse.setText(self.racine)
            self.perimer()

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
        QMessageBox.information(self, 'Problèmes de date', (
            '<p><b>Rouge : la date est probablement fausse</b><br>'
            '<i>Nom ≠ prise de vue</i> : le nom donne une autre date que l’appareil, souvent après une retouche.<br>'
            '<i>Dossier ≠ date</i> : le dossier s’appelle « août 2004 » mais la photo dit janvier. '
            'L’horloge de l’appareil était sans doute déréglée. Sélectionnez les photos puis « Indiquer la vraie date… ».<br>'
            '<i>Date loin des photos voisines</i> : dans une série numérotée, cette photo a une date très différente '
            'de celles qui la précèdent et la suivent.<br>'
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
    p = app.font()
    p.setPointSizeF(max(10.5, p.pointSizeF()))
    app.setFont(p)
    app.setDesktopFileName('mediasort')
    # les PNG directement : ni le thème de base ni le module SVG de Qt ne sont toujours installés
    icone = QIcon()
    for n in (16, 24, 32, 48, 64, 128, 256):
        icone.addFile(f'/usr/share/icons/hicolor/{n}x{n}/apps/mediasort.png')
    app.setWindowIcon(icone)
    f = Fenetre(sys.argv[1] if len(sys.argv) > 1 and os.path.isdir(sys.argv[1]) else None)
    f.show()
    sys.exit(app.exec_())

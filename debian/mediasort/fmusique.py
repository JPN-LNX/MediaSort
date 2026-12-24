"""MediaSort - fenêtre « Trier la musique »."""
import os

from PyQt5.QtCore import Qt, QTimer, QUrl
from PyQt5.QtGui import QBrush, QColor, QDesktopServices
from PyQt5.QtWidgets import (QAbstractItemView, QCheckBox, QComboBox, QDialog, QFileDialog, QGridLayout, QHBoxLayout,
                             QLabel, QLineEdit, QMessageBox, QPushButton, QTableWidget, QTableWidgetItem,
                             QTreeWidgetItem, QVBoxLayout)

from . import dates, doublons, musique
from .outils import arbre, boutons, executer, texte_simple

CLES = list(musique.CHAMPS)
MODIFIE = QBrush(QColor(230, 160, 40, 70))
LISIBLES = {'{piste}': 'Piste', '{titre}': 'Titre', '{artiste}': 'Artiste', '{album}': 'Album', '{annee}': 'Année',
            '{artiste_album}': 'Artiste de l’album', '{genre}': 'Genre'}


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
        self.modele.setToolTip('Vous pouvez écrire votre propre modèle avec les mots Piste, Titre, Artiste, Album, Année')
        self.dossiers = QCheckBox('Compléter avec les dossiers « Artiste / Album »')
        self.ecraser = QCheckBox('Remplacer aussi les tags déjà remplis')
        self.arbre = arbre(['Fichier', *musique.CHAMPS.values()], (300, 160, 140, 140, 120, 60, 50, 80))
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
            x = QTreeWidgetItem([m.nom] + [r.get(c) or m.tags.get(c, '') for c in CLES])
            x.setToolTip(0, m.chemin)
            for i, c in enumerate(CLES, 1):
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
        self.modele.setToolTip('Vous pouvez écrire votre propre modèle avec les mots Piste, Titre, Artiste, Album, Année')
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


class Musique(QDialog):
    def __init__(self, racine, recursif, confirmer, parent=None, ranger=None):
        super().__init__(parent)
        self.direct = ranger            # étape à ouvrir tout de suite, s'il y en a une
        self.setWindowTitle('Trier la musique')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1180, 680)
        self.racine, self.recursif, self.confirmer, self.modifie, self.m = racine, recursif, confirmer, False, []
        self.table = QTableWidget(0, len(CLES) + 1)
        self.table.setHorizontalHeaderLabels(['Fichier', *musique.CHAMPS.values()])
        for i, w in enumerate((290, 185, 155, 160, 140, 65, 55, 85)):
            self.table.setColumnWidth(i, w)
        self.table.verticalHeader().hide()
        self.table.setAlternatingRowColors(True)
        self.table.setSelectionBehavior(QAbstractItemView.SelectRows)
        self.table.setSortingEnabled(True)
        self.table.sortByColumn(0, Qt.AscendingOrder)
        self.table.itemChanged.connect(self.saisi)
        self.table.itemDoubleClicked.connect(self.ecouter)
        self.table.itemSelectionChanged.connect(self.maj)

        self.champ, self.valeur = QComboBox(), QLineEdit()
        for c, t in musique.CHAMPS.items():
            self.champ.addItem(t, c)
        self.champ.setCurrentIndex(CLES.index('artiste'))
        self.valeur.setPlaceholderText('Même valeur pour tous les morceaux sélectionnés')
        self.b_meme = QPushButton('Donner à la sélection')
        self.b_meme.clicked.connect(self.meme)
        self.valeur.returnPressed.connect(self.meme)
        h1 = QHBoxLayout()
        h1.addWidget(QLabel('Pour la sélection :'))
        h1.addWidget(self.champ)
        h1.addWidget(self.valeur, 1)
        h1.addWidget(self.b_meme)
        self.b_noms = QPushButton('Remplir les tags d’après les noms…')
        self.b_renommer = QPushButton('Renommer d’après les tags…')
        self.b_ranger = QPushButton('Ranger par artiste et album…')
        self.b_oublier = QPushButton('Oublier les modifications')
        for b, f in ((self.b_noms, self.depuis_noms), (self.b_renommer, lambda: self.deplacer(False)),
                     (self.b_ranger, lambda: self.deplacer(True)), (self.b_oublier, self.oublier)):
            b.clicked.connect(f)
        h2 = QHBoxLayout()
        for b in (self.b_noms, self.b_renommer, self.b_ranger):
            h2.addWidget(b)
        h2.addStretch(1)
        h2.addWidget(self.b_oublier)
        for b in (self.b_meme, self.b_noms, self.b_renommer, self.b_ranger, self.b_oublier):
            b.setAutoDefault(False)
        self.garder = QCheckBox('Garder une copie des originaux, pour pouvoir tout annuler avec Ctrl+Z')
        self.garder.setChecked(True)
        self.info = texte_simple('')
        l = QVBoxLayout(self)
        l.addWidget(texte_simple('Cliquez deux fois sur une case pour changer un tag, ou sur un nom de fichier pour '
                                 'écouter. Les boutons agissent sur les lignes sélectionnées, ou sur toute la liste si '
                                 'une seule ligne ou aucune n’est sélectionnée.'))
        l.addWidget(self.table, 1)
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
            QTimer.singleShot(0, lambda d=self.direct: self.deplacer(d))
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
        self.table.setSortingEnabled(True)
        self.table.blockSignals(False)
        self.maj()

    @staticmethod
    def poser(x, m, c):
        v = m.tags.get(c, '')
        # nombre : trie 2 avant 10
        x.setData(Qt.EditRole, int(v) if c == 'piste' and v.isdigit() else v)
        x.setToolTip(v)
        x.setBackground(MODIFIE if c in m.changes() else QBrush())
        if not m.lisible:
            x.setFlags(x.flags() & ~Qt.ItemIsEditable & ~Qt.ItemIsEnabled)

    def morceau(self, ligne):
        return self.m[self.table.item(ligne, 0).data(Qt.UserRole)]

    def actualiser(self):
        """Affiche les tags voulus, sans changer l'ordre ni la sélection."""
        self.table.blockSignals(True)
        self.table.setSortingEnabled(False)
        for i in range(self.table.rowCount()):
            m = self.morceau(i)
            for k, c in enumerate(CLES, 1):
                self.poser(self.table.item(i, k), m, c)
        self.table.blockSignals(False)
        self.maj()

    def saisi(self, x):
        if not x.column():
            return
        m, c = self.morceau(x.row()), CLES[x.column() - 1]
        try:
            m.tags[c] = musique.verifier(c, x.text())
        except ValueError as e:
            QMessageBox.warning(self, musique.CHAMPS[c], str(e))
        self.table.blockSignals(True)
        self.poser(x, m, c)
        self.table.blockSignals(False)
        self.maj()

    def ecouter(self, x):
        if not x.column():
            QDesktopServices.openUrl(QUrl.fromLocalFile(self.morceau(x.row()).chemin))

    def selection(self):
        return [self.morceau(i.row()) for i in self.table.selectionModel().selectedRows()]

    def portee(self):
        s = self.selection()
        return [m for m in (s if len(s) > 1 else [self.morceau(i) for i in range(self.table.rowCount())]) if m.lisible]

    def meme(self):
        c = self.champ.currentData()
        try:
            v = musique.verifier(c, self.valeur.text())
        except ValueError as e:
            QMessageBox.warning(self, musique.CHAMPS[c], str(e))
            return
        for m in self.selection():
            if m.lisible:
                m.tags[c] = v
        self.actualiser()

    def oublier(self):
        for m in self.m:
            m.tags = dict(m.origine)
        self.actualiser()

    def maj(self):
        n, s = sum(bool(m.changes()) for m in self.m), len(self.selection())
        muets = sum(not m.lisible for m in self.m)
        t = f'{len(self.m)} morceau(x), {n} avec des tags modifiés à enregistrer.' if self.m else \
            'Aucun fichier de musique dans ce dossier.'
        if muets:
            t += f' {muets} en gris : abîmé(s), ou au format AAC brut, sans tags.'
        self.info.setText(t)
        self.go.setEnabled(n > 0)
        self.go.setText(f'Enregistrer les tags ({n})' if n else 'Enregistrer les tags')
        self.b_oublier.setEnabled(n > 0)
        self.b_meme.setEnabled(s > 0)
        for b in (self.b_noms, self.b_renommer, self.b_ranger):
            b.setEnabled(len(self.m) > muets)

    def depuis_noms(self):
        d = DepuisNoms(self.portee(), self.racine, self)
        if d.exec_():
            for m in self.m:
                m.tags.update(d.valeurs.get(m.chemin, {}))
            self.actualiser()

    def deplacer(self, ranger):
        d = Deplacer(self.portee(), self.racine, ranger, self)
        if d.exec_():
            self.appliquer(d.plan, self.racine if ranger and d.vider.isChecked() else '')

    def appliquer(self, plan, vider=''):
        # un renommage s'appuie sur les tags affichés : ceux qui changent sont écrits en même temps
        ecrire = [m for m in self.m if m.changes() and (not plan or m.chemin in plan)]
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
        n = sum(bool(m.changes()) for m in self.m)
        if n and not self.confirmer(self, 'Tags non enregistrés', f'Les tags modifiés de {n} morceau(x) ne sont pas '
                                    'enregistrés.\n\nFermer quand même ?', 'Fermer sans enregistrer'):
            return
        super().reject()

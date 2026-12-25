"""MediaSort - fenêtres des outils : dates, rangement, sauvegarde, fichiers abîmés."""
import csv
import os
import shutil
from collections import defaultdict

from PyQt5.QtCore import QEventLoop, Qt, QThread, QUrl, pyqtSignal
from PyQt5.QtGui import QBrush, QColor, QDesktopServices
from PyQt5.QtWidgets import (QCheckBox, QComboBox, QDialog, QFileDialog, QGridLayout, QHBoxLayout, QLabel, QLineEdit,
                             QMessageBox, QProgressDialog, QPushButton, QSplitter, QTreeWidget,
                             QTreeWidgetItem, QVBoxLayout)

from . import abimes, core, dates, doublons, propositions, rangement, sauvegarde

ROUGE, ORANGE, VERT = QColor(214, 69, 65, 60), QColor(230, 160, 40, 55), QColor(70, 140, 90, 45)


class Tache(QThread):
    avance = pyqtSignal(str, int, int)
    fini = pyqtSignal(object, str)

    def __init__(self, f, parent):
        super().__init__(parent)
        self.f = f

    def run(self):
        try:
            self.fini.emit(self.f(self.avance.emit, self.isInterruptionRequested), '')
        except Exception as e:      # montré à l'utilisateur
            self.fini.emit(None, str(e) or type(e).__name__)


def executer(parent, titre, f, arretable=True):
    """Lance f(progression, stop) hors de l'interface. Renvoie (résultat, erreur)."""
    d = QProgressDialog(titre, 'Arrêter', 0, 0, parent)
    if not arretable:
        d.setCancelButton(None)
    d.setWindowTitle(titre)
    d.setWindowModality(Qt.WindowModal)
    d.setMinimumDuration(400)
    d.setAutoClose(False)
    d.setAutoReset(False)
    d.setMinimumWidth(420)
    t, b, res = Tache(f, parent), QEventLoop(), []

    def avancer(texte, n, total):
        d.setMaximum(total)
        d.setValue(n)
        d.setLabelText(f'{texte} : {n} / {total}' if total else texte)

    def fini(r, e):
        res[:] = [r, e]
        b.quit()

    def arreter():
        t.requestInterruption()
        d.setLabelText('Arrêt en cours, fin du groupe de fichiers…')
        d.show()
    t.avance.connect(avancer)
    t.fini.connect(fini)
    d.canceled.connect(arreter)
    t.start()
    b.exec_()
    t.wait()
    d.canceled.disconnect()
    d.close()
    d.deleteLater()
    return res[0], res[1]


def texte_simple(t):
    l = QLabel(t)
    l.setTextFormat(Qt.PlainText)
    l.setWordWrap(True)
    return l


def boutons(d, titre, f):
    h = QHBoxLayout()
    n, o = QPushButton('Fermer'), QPushButton(titre)
    n.clicked.connect(d.reject)
    o.clicked.connect(f)
    o.setObjectName('principal')
    for b in (n, o):
        b.setAutoDefault(False)
    h.addStretch(1)
    h.addWidget(n)
    h.addWidget(o)
    return h, o


def arbre(colonnes, largeurs):
    a = QTreeWidget()
    a.setHeaderLabels(colonnes)
    a.setUniformRowHeights(True)
    for i, w in enumerate(largeurs):
        a.setColumnWidth(i, w)
    return a


class Portee(QComboBox):
    """Fichiers concernés : la sélection s'il y en a une vraie, sinon la liste affichée."""

    def __init__(self, selection, affichees):
        super().__init__()
        self.l = [selection, affichees]
        self.addItem(f'Les {len(selection)} fichiers sélectionnés' if len(selection) != 1
                     else 'Le fichier sélectionné', 0)
        self.addItem(f'Tous les fichiers affichés ({len(affichees)})', 1)
        if not selection:
            self.removeItem(0)
        elif len(selection) == 1:
            self.setCurrentIndex(1)

    def fichiers(self):
        return self.l[self.currentData()]


# ---------------------------------------------------------------- écrire les dates


class EcrireDates(QDialog):
    def __init__(self, selection, affichees, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Inscrire les dates')
        self.resize(900, 600)
        self.confirmer, self.resume, self.erreurs = confirmer, '', []
        self.portee = Portee(selection, affichees)
        self.interne = QCheckBox('Inscrire la date retenue dans les photos et vidéos (lue par Google Photos, digiKam…)')
        self.modif = QCheckBox('Mettre aussi cette date comme date de modification du fichier')
        self.garder = QCheckBox()
        for c in (self.interne, self.modif, self.garder):
            c.setChecked(True)
        self.arbre = arbre(['Fichier', 'Date interne actuelle', 'Date à écrire', 'Provenance', 'Modifié le'],
                           (250, 220, 150, 130, 150))
        self.info = texte_simple('')
        l = QVBoxLayout(self)
        l.addWidget(texte_simple('La date écrite est celle de la colonne « Date retenue ». Si elle est fausse, fermez '
                                 'cette fenêtre et utilisez d’abord « Indiquer la vraie date… ».'))
        for w in (self.portee, self.interne, self.modif, self.garder):
            l.addWidget(w)
        l.addWidget(self.arbre, 1)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Inscrire', self.lancer)
        l.addLayout(h)
        self.portee.currentIndexChanged.connect(self.remplir)
        self.interne.toggled.connect(self.remplir)
        self.modif.toggled.connect(self.remplir)
        self.remplir()

    def remplir(self, *_):
        self.lot, self.arbre_lignes, exclus, midi, formats = [], [], 0, 0, 0
        for f in self.portee.fichiers():
            d = dates.date_a_ecrire(f)
            if not d:
                exclus += f.media
                continue
            change = self.interne.isChecked() and dates.interne_a_changer(f, d)
            impossible = change and f.ext not in dates.ECRIVABLES
            change = change and not impossible
            if not (change or self.modif.isChecked() and f.modif != d):
                formats += impossible
                continue
            formats += impossible
            midi += f.retenue.p == 'jour'
            self.lot.append(f)
            actuelle = f'{f.prise:%d/%m/%Y %H:%M:%S}' if f.prise else 'absente'
            if d == f.prise and 'SECONDAIRE' in f.anomalies:
                actuelle += f' et {f.secondaire:%d/%m/%Y}'
            x = QTreeWidgetItem([f.nom, actuelle,
                                 f'{d:%d/%m/%Y %H:%M:%S}', f.source, f'{f.modif:%d/%m/%Y %H:%M:%S}'])
            if change:
                x.setBackground(2, QBrush(VERT))
            self.arbre_lignes.append(x)
        self.arbre.clear()
        self.arbre.addTopLevelItems(self.arbre_lignes)
        place = dates.place_requise(self.lot)
        self.garder.setText("Garder une copie des originaux, pour pouvoir annuler avec Ctrl+Z "
                            f'({doublons.taille(place)})')
        self.garder.setEnabled(self.interne.isChecked())
        t = [f'{len(self.lot)} fichier(s) à modifier.']
        if midi:
            t.append(f'{midi} fichier(s) dont seul le jour est connu : l’heure écrite sera midi.')
        if exclus:
            t.append(f'{exclus} fichier(s) laissés de côté : pas de date retenue, ou seulement un mois ou une année.')
        if formats and self.interne.isChecked():
            t.append(f'{formats} fichier(s) dont le format n’accepte pas de date interne (AVI, MKV, MTS, BMP…).')
        self.info.setText('\n'.join(t))
        self.go.setEnabled(bool(self.lot))
        self.go.setText(f'Inscrire dans {len(self.lot)} fichier(s)')

    def lancer(self):
        i, m, g = self.interne.isChecked(), self.modif.isChecked(), self.garder.isChecked()
        place = dates.place_requise(self.lot) if i else 0
        if i and g and place > dates.place_libre() * 0.95:
            QMessageBox.warning(self, 'Place insuffisante', 'Il n’y a pas assez de place dans votre dossier personnel '
                                f'pour garder les originaux ({doublons.taille(place)}). Traitez moins de fichiers à la '
                                'fois.')
            return
        t = f'{len(self.lot)} fichier(s) vont être modifiés. L’image elle-même ne change pas.\n\n'
        t += ('Vous pourrez annuler avec Ctrl+Z.' if g or not place else
              'ATTENTION : sans copie des originaux, la date interne ne pourra pas être rétablie.')
        if not self.confirmer(self, 'Inscrire les dates', t, 'Inscrire les dates'):
            return
        lot = self.lot
        r, e = executer(self, 'Écriture des dates', lambda p, s: dates.appliquer(lot, i, m, g, p, s))
        n, k, self.erreurs = r or (0, 0, [e])
        self.resume = f'{n} date(s) interne(s) écrite(s) et vérifiée(s), {k} date(s) de modification remise(s).'
        self.accept()


class Corrections(QDialog):
    """Aperçu des corrections proposées : une case par fichier, et un choix en cas de conflit."""

    def __init__(self, props, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Corrections proposées')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1260, 700)
        self.confirmer, self.resume, self.erreurs = confirmer, '', []
        self.arbre = arbre(['Fichier', 'Problème', 'Date à utiliser', 'Ce qui va changer'], (270, 200, 300, 440))
        self.arbre.setUniformRowHeights(False)
        self.lignes = []                # (proposition, ligne, liste de choix ou None)
        for g, titre in propositions.TITRES.items():
            l = [p for p in props if p.groupe == g]
            if not l:
                continue
            h = QTreeWidgetItem([f'{titre} ({len(l)})'])
            h.setFlags(h.flags() | Qt.ItemIsUserCheckable | Qt.ItemIsAutoTristate)
            for c in range(4):
                h.setBackground(c, QBrush(ORANGE if g in (propositions.FAUSSE, propositions.DOUTE) else VERT))
            self.arbre.addTopLevelItem(h)
            h.setFirstColumnSpanned(True)
            for p in l:
                self.ajouter(h, p)
            h.setExpanded(g != propositions.COPIE)
        self.garder = QCheckBox('Garder une copie des originaux, pour pouvoir tout annuler avec Ctrl+Z')
        self.garder.setChecked(True)
        self.info = texte_simple('')
        l = QVBoxLayout(self)
        l.addWidget(texte_simple('Vérifiez les propositions, puis décochez celles dont vous ne voulez pas. '
                                 'Double-cliquez sur une ligne pour ouvrir la photo.'))
        l.addWidget(self.arbre, 1)
        l.addWidget(self.garder)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Corriger', self.lancer)
        l.addLayout(h)
        self.arbre.itemChanged.connect(self.compter)
        self.arbre.itemDoubleClicked.connect(ouvrir)
        self.compter()

    @staticmethod
    def libelle(p, cle):
        m = p.moment(cle)
        t = m.texte() + (' (heure inconnue : midi)' if m.p == 'jour' else '')
        if cle == 'nom' and core.date_large(p.fichier.nom).p in ('mois', 'annee'):
            t = m.texte() + ' (jour inconnu : le 1er)'
        return {'prise': 'Prise de vue', 'nom': 'Nom', 'voisines': 'Photos voisines'}[cle] + ' : ' + t

    def ajouter(self, h, p):
        f = p.fichier
        x = QTreeWidgetItem([f.nom, ' · '.join(core.ANOMALIES[a][1] for a in f.anomalies)])
        x.setData(0, Qt.UserRole, f.chemin)
        x.setToolTip(0, f.chemin)
        x.setToolTip(1, '\n'.join(f.anomalies.values()))
        x.setFlags(x.flags() | Qt.ItemIsUserCheckable)
        x.setCheckState(0, Qt.Checked if p.cochee else Qt.Unchecked)
        h.addChild(x)
        combo = None
        if len(p.choix) > 1:
            combo = QComboBox()
            for c in p.choix:
                combo.addItem(self.libelle(p, c), c)
            combo.currentIndexChanged.connect(lambda _, p=p, x=x, k=combo: self.decrire(p, x, k.currentData()))
            self.arbre.setItemWidget(x, 2, combo)
        else:
            x.setText(2, self.libelle(p, p.choix[0]))
        self.lignes.append((p, x, combo))
        self.decrire(p, x, p.choix[0])

    @staticmethod
    def decrire(p, x, cle):
        f, l = p.fichier, []
        if f.ext in dates.ECRIVABLES and (cle != 'prise' or 'SECONDAIRE' in f.anomalies):
            l.append('date dans la photo' if not f.video else 'date dans la vidéo')
        if p.renomme(cle):
            l.append(f'nom : {p.nouveau_nom(cle)}')
        l.append('date du fichier')
        t = ', '.join(l)
        x.setText(3, t[0].upper() + t[1:])
        x.setToolTip(3, x.text(3))

    def retenues(self):
        return [(p, k.currentData() if k else p.choix[0]) for p, x, k in self.lignes if x.checkState(0) == Qt.Checked]

    def compter(self, *_):
        n = len(self.retenues())
        self.info.setText(f'{n} fichier(s) à corriger sur {len(self.lignes)} proposition(s). L’image elle-même ne '
                          'change jamais.')
        self.go.setEnabled(n > 0)
        self.go.setText(f'Corriger {n} fichier(s)')

    def lancer(self):
        l, g = self.retenues(), self.garder.isChecked()
        place = sum(p.fichier.taille for p, c in l
                    if p.fichier.ext in dates.ECRIVABLES and (c != 'prise' or 'SECONDAIRE' in p.fichier.anomalies))
        if g and place > dates.place_libre() * 0.95:
            QMessageBox.warning(self, 'Place insuffisante', 'Il n’y a pas assez de place dans votre dossier personnel '
                                f'pour garder les originaux ({doublons.taille(place)}). Cochez moins de fichiers.')
            return
        t = f'{len(l)} fichier(s) vont être corrigés.\n\n'
        t += ('Vous pourrez tout annuler avec Ctrl+Z.' if g or not place else
              'ATTENTION : sans copie des originaux, les dates internes ne pourront pas être rétablies.')
        if not self.confirmer(self, 'Corrections proposées', t, 'Corriger'):
            return
        r, e = executer(self, 'Correction des dates', lambda p, s: propositions.appliquer(l, g, p, s))
        a, b, c, self.erreurs = r or (0, 0, 0, [e])
        self.resume = (f'{a} date(s) interne(s) écrite(s), {b} date(s) de fichier remise(s), '
                       f'{c} fichier(s) renommé(s).')
        self.accept()


def vider_originaux(parent, confirmer):
    p = dates.poids_originaux()
    if not p:
        QMessageBox.information(parent, 'Originaux conservés', 'Aucun original n’est conservé.')
    elif confirmer(parent, 'Originaux conservés',
                   f'Effacer définitivement les copies des originaux ({doublons.taille(p)}) ?\n\nVos photos ne sont pas '
                   'touchées, mais les dates, les lieux et les tags déjà écrits ne pourront plus être annulés.', 'Effacer'):
        shutil.rmtree(core.DOSSIER_ORIGINAUX)


# ---------------------------------------------------------------- ranger


class Ranger(QDialog):
    def __init__(self, selection, affichees, racine, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Ranger par année et par mois')
        self.resize(900, 640)
        self.racine, self.confirmer, self.resume, self.erreurs, self.plan = racine, confirmer, '', [], []
        self.portee = Portee(selection, affichees)
        self.modele = QComboBox()
        for t, m in rangement.MODELES:
            self.modele.addItem(t, m)
        self.dest = QLineEdit(racine)
        self.dest.setReadOnly(True)
        b = QPushButton('Changer…')
        b.setAutoDefault(False)
        b.clicked.connect(self.changer)
        self.vider = QCheckBox('Retirer les dossiers devenus vides')
        g = QGridLayout()
        for i, (t, w) in enumerate((('Fichiers :', self.portee), ('Rangement :', self.modele),
                                    ('Ranger dans :', self.dest))):
            g.addWidget(QLabel(t), i, 0)
            g.addWidget(w, i, 1)
        g.addWidget(b, 2, 2)
        g.setColumnStretch(1, 1)
        self.arbre = arbre(['Dossier d’arrivée', 'Vient de'], (470, 330))
        self.info = texte_simple('')
        l = QVBoxLayout(self)
        l.addLayout(g)
        l.addWidget(self.arbre, 1)
        l.addWidget(self.info)
        l.addWidget(self.vider)
        h, self.go = boutons(self, 'Ranger', self.lancer)
        l.addLayout(h)
        self.portee.currentIndexChanged.connect(self.remplir)
        self.modele.currentIndexChanged.connect(self.remplir)
        self.remplir()

    def changer(self):
        d = QFileDialog.getExistingDirectory(self, 'Ranger dans', self.dest.text())
        if d:
            self.dest.setText(d)
            self.remplir()

    def calculer(self):
        return rangement.planifier(self.portee.fichiers(), self.dest.text(), self.modele.currentData(), self.racine)

    def remplir(self, *_):
        self.plan, par_dossier = self.calculer(), defaultdict(list)
        n = defaultdict(int)
        for e in self.plan:
            n[e.etat] += 1
            if e.etat == 'deplacer':
                par_dossier[os.path.dirname(e.cible)].append(e)
        self.arbre.clear()
        for d in sorted(par_dossier):
            h = QTreeWidgetItem([f'{os.path.relpath(d, self.dest.text())}   ({len(par_dossier[d])})'])
            h.setToolTip(0, d)
            h.addChildren([QTreeWidgetItem([os.path.basename(e.cible), os.path.relpath(e.fichier.chemin, self.racine)])
                           for e in par_dossier[d]])
            self.arbre.addTopLevelItem(h)
        t = [f'{n["deplacer"]} fichier(s) à déplacer dans {len(par_dossier)} dossier(s).']
        if n['en_place']:
            t.append(f'{n["en_place"]} déjà à leur place.')
        if n['sans_date']:
            t.append(f'{n["sans_date"]} sans date retenue : ils ne bougent pas.')
        if n['deja']:
            t.append(f'{n["deja"]} dont une copie identique est déjà à l’arrivée : ils ne bougent pas.')
        self.info.setText(' '.join(t))
        self.go.setEnabled(n['deplacer'] > 0)
        self.go.setText(f'Ranger {n["deplacer"]} fichier(s)')

    def lancer(self):
        if not self.confirmer(self, 'Ranger', self.info.text() + '\n\nAucun fichier ne sera remplacé. Vous pourrez '
                              'annuler avec Ctrl+Z.', 'Ranger'):
            return
        plan, v = self.calculer(), self.vider.isChecked()
        r, e = executer(self, 'Rangement', lambda p, s: rangement.appliquer(plan, self.racine, v, p, s))
        n, self.erreurs = r or (0, [e])
        self.resume = f'{n} fichier(s) rangé(s).'
        self.accept()


# ---------------------------------------------------------------- vérifier une sauvegarde


class Sauvegarde(QDialog):
    def __init__(self, racine, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Vérifier une sauvegarde')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(950, 640)
        self.a, self.b, self.lignes = QLineEdit(racine), QLineEdit(), []
        self.b.setPlaceholderText('Dossier de la sauvegarde, par exemple sur un disque externe')
        g = QGridLayout()
        for i, (t, w) in enumerate((('Originaux :', self.a), ('Sauvegarde :', self.b))):
            b = QPushButton('Choisir…')
            b.setAutoDefault(False)
            b.clicked.connect(lambda _, w=w: self.choisir(w))
            g.addWidget(QLabel(t), i, 0)
            g.addWidget(w, i, 1)
            g.addWidget(b, i, 2)
        self.arbre = arbre(['Fichier', 'Remarque'], (560, 330))
        self.arbre.itemDoubleClicked.connect(ouvrir)
        self.info = texte_simple('Compare le contenu complet de chaque fichier, même caché, et même s’il a changé de nom '
                                 'ou de dossier. Rien n’est modifié. Un gros dossier peut prendre des heures.')
        self.csv = QPushButton('Exporter la liste (CSV)…')
        self.csv.setAutoDefault(False)
        self.csv.setEnabled(False)
        self.csv.clicked.connect(self.exporter)
        l = QVBoxLayout(self)
        l.addLayout(g)
        l.addWidget(self.info)
        l.addWidget(self.arbre, 1)
        h, self.go = boutons(self, 'Vérifier', self.lancer)
        h.insertWidget(0, self.csv)
        l.addLayout(h)

    def choisir(self, w):
        d = QFileDialog.getExistingDirectory(self, 'Choisir un dossier', w.text() or '/media')
        if d:
            w.setText(d)

    def lancer(self):
        a, b = (os.path.expanduser(w.text().strip()) for w in (self.a, self.b))
        for d in (a, b):
            if not os.path.isdir(d):
                QMessageBox.warning(self, 'Dossier introuvable', d or 'Choisissez le dossier de la sauvegarde.')
                return
        r, e = executer(self, 'Vérification', lambda p, s: sauvegarde.comparer(a, b, p, s))
        if e:
            QMessageBox.warning(self, 'Vérification impossible', e)
        else:
            self.montrer(r, a)

    def montrer(self, r, a):
        self.arbre.clear()
        self.lignes = []
        for titre, l, coul in (('Absents de la sauvegarde', [(p, '') for p in r.absents], ROUGE),
                               ('Contenu différent dans la sauvegarde',
                                [(p, 'ancienne version, ou copie abîmée') for p in r.differents], ROUGE),
                               ('Illisibles : non vérifiés', r.illisibles, ROUGE),
                               ('Liens et fichiers spéciaux : non vérifiés', [(p, '') for p in r.ignores], ORANGE),
                               ('Bien sauvegardés, sous un autre nom ou ailleurs', r.ailleurs, VERT)):
            if not l:
                continue
            h = QTreeWidgetItem([f'{titre} : {len(l)}'])
            for c in (0, 1):
                h.setBackground(c, QBrush(coul))
            for p, t in l:
                self.lignes.append((titre, p, t))
                x = QTreeWidgetItem([os.path.relpath(p, a) if p.startswith(a) else p, t or ''])
                x.setData(0, Qt.UserRole, p)
                x.setToolTip(0, p)
                h.addChild(x)
            self.arbre.addTopLevelItem(h)
            h.setExpanded(coul is ROUGE)
        manque = len(r.absents) + len(r.differents) + len(r.illisibles)
        if r.interrompu:
            t = f'Vérification interrompue : résultat partiel, {r.ok} fichier(s) sur {r.total} confirmés.'
        elif manque or r.ignores:
            t = (f'{r.ok} fichier(s) sur {r.total} sont bien dans la sauvegarde. {len(r.absents)} absent(s), '
                 f'{len(r.differents)} différent(s), {len(r.illisibles)} illisible(s).')
        elif not r.total:
            t = 'Le dossier des originaux est vide.'
        else:
            t = f'La sauvegarde est complète : les {r.total} fichiers y sont, avec un contenu identique.'
        self.info.setText(t)
        self.csv.setEnabled(bool(self.lignes))

    def exporter(self):
        p, _ = QFileDialog.getSaveFileName(self, 'Exporter', os.path.expanduser('~/sauvegarde.csv'), 'CSV (*.csv)')
        if p:
            try:
                with open(p, 'w', newline='', encoding='utf-8-sig', errors='replace') as s:
                    csv.writer(s, delimiter=';').writerows([('État', 'Fichier', 'Remarque'), *self.lignes])
            except OSError as e:
                QMessageBox.critical(self, 'Export impossible', str(e))


def ouvrir(x, *_):
    p = x.data(0, Qt.UserRole)
    if p:
        QDesktopServices.openUrl(QUrl.fromLocalFile(p))


# ---------------------------------------------------------------- fichiers abîmés


class Abimes(QDialog):
    def __init__(self, racine, apercu, confirmer, parent=None, resultat=None):
        super().__init__(parent)
        self.setWindowTitle('Fichiers abîmés')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1050, 640)
        self.racine, self.confirmer, self.modifie = racine, confirmer, False
        self.complet = QCheckBox('Lire les vidéos en entier : beaucoup plus long, mais trouve les défauts du milieu')
        self.arbre = arbre(['Fichier', 'Dossier', 'Problème'], (260, 190, 330))
        self.arbre.setSelectionMode(QTreeWidget.ExtendedSelection)
        self.arbre.itemDoubleClicked.connect(ouvrir)
        self.apercu = apercu()
        self.arbre.currentItemChanged.connect(lambda x, _: x and self.apercu.montrer(x.data(0, Qt.UserRole)))
        self.arbre.itemSelectionChanged.connect(lambda: self.jeter.setEnabled(bool(self.arbre.selectedItems())))
        s = QSplitter()
        s.addWidget(self.arbre)
        s.addWidget(self.apercu)
        s.setSizes([790, 260])
        self.info = texte_simple('Ouvre chaque photo, vidéo, son, PDF, document et archive pour vérifier qu’il se lit. '
                                 'Rien n’est modifié.')
        self.jeter = QPushButton('Mettre la sélection à la corbeille…')
        self.jeter.setAutoDefault(False)
        self.jeter.setEnabled(False)
        self.jeter.clicked.connect(self.retirer)
        l = QVBoxLayout(self)
        l.addWidget(texte_simple(f'Contrôle de {racine} et de tous ses sous-dossiers.'))
        l.addWidget(self.complet)
        l.addWidget(s, 1)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Contrôler', self.lancer)
        h.insertWidget(0, self.jeter)
        l.addLayout(h)
        if resultat:
            self.montrer(*resultat, False)

    def lancer(self):
        arret, c = [False], self.complet.isChecked()

        def f(p, s):
            r = abimes.chercher(self.racine, c, p, s)
            arret[0] = s()
            return r
        r, e = executer(self, 'Contrôle des fichiers', f)
        if e:
            QMessageBox.critical(self, 'Le contrôle a échoué', e)
            return
        self.montrer(*r, arret[0])

    def montrer(self, l, n, arret):
        self.arbre.clear()
        for p, etat, t in l:
            rel = os.path.relpath(os.path.dirname(p), self.racine)
            x = QTreeWidgetItem([os.path.basename(p), '' if rel == '.' else rel,
                                 ('Abîmé : ' if etat == abimes.ABIME else 'À vérifier : ') + t])
            x.setBackground(2, QBrush(ROUGE if etat == abimes.ABIME else ORANGE))
            x.setData(0, Qt.UserRole, p)
            self.arbre.addTopLevelItem(x)
        t = 'Contrôle interrompu. ' if arret else ''
        t += (f'{n["ok"]} fichier(s) en bon état, {n["abime"]} abîmé(s), {n["doute"]} à vérifier, '
              f'{n["inconnu"]} non contrôlé(s) car leur format ne le permet pas.')
        if l:
            t += ' Avant de jeter un fichier abîmé, cherchez-en une copie saine dans vos sauvegardes.'
        self.info.setText(t)

    def retirer(self):
        l = self.arbre.selectedItems()
        if not l or not doublons.demander_retrait(self, [x.data(0, Qt.UserRole) for x in l], False, self.confirmer):
            return
        err = []
        for x in l:
            p = x.data(0, Qt.UserRole)
            try:
                doublons.retirer(p, False)
                self.modifie = True
                self.arbre.takeTopLevelItem(self.arbre.indexOfTopLevelItem(x))
            except OSError as e:
                err.append(f'{p} : {e.strerror}')
        doublons.signaler(self, err)

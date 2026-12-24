"""MediaSort - musique : fenêtres de nettoyage, de contrôle et de recherche sur Internet.

Aucune n'écrit dans les fichiers : `valeurs` contient {chemin: {champ: valeur}}, à enregistrer ensuite."""
import os

from PyQt5.QtCore import Qt, QTimer
from PyQt5.QtGui import QBrush, QColor, QPixmap
from PyQt5.QtWidgets import (QCheckBox, QComboBox, QDialog, QGridLayout, QHBoxLayout, QLabel, QLineEdit,
                             QPushButton, QSplitter, QTreeWidget, QTreeWidgetItem, QVBoxLayout, QWidget)

from . import controle, musicbrainz, musique, nettoyage
from .outils import arbre, boutons, executer, texte_simple

MODIFIE, TITRE = QBrush(QColor(230, 160, 40, 70)), QBrush(QColor(106, 76, 147, 45))
IMAGE = 'image'                 # clé spéciale de `valeurs` : octets de la nouvelle pochette


def image(octets, cote):
    p = QPixmap()
    p.loadFromData(octets)
    return p if p.isNull() else p.scaled(cote, cote, Qt.KeepAspectRatio, Qt.SmoothTransformation)


# ---------------------------------------------------------------- nettoyer


class Nettoyer(QDialog):
    def __init__(self, morceaux, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Nettoyer les tags')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1080, 680)
        self.m, self.valeurs = morceaux, {}
        self.espaces = QCheckBox('Retirer les espaces en trop et remplacer les « _ »')
        self.feat = QCheckBox('Écrire les invités pareil partout : « Titre (feat. Untel) »')
        self.mentions = QCheckBox('Retirer « (Official Video) », « (Lyrics) », « [HD] »…')
        self.numeroter = QCheckBox('Numéroter les pistes de chaque dossier, dans l’ordre des noms de fichiers')
        for c in (self.espaces, self.feat, self.mentions):
            c.setChecked(True)
        self.casse = QComboBox()
        for t, v in (('Ne rien changer', ''), ('Une à Chaque Mot', nettoyage.MOTS),
                     ('Première lettre seulement', nettoyage.PHRASE)):
            self.casse.addItem(t, v)
        self.casse.setToolTip('« Première lettre seulement » vaut pour les titres, albums et genres. Les noms propres '
                              'y perdent leur majuscule : vérifiez la liste.')
        self.avant, self.apres, self.exact = QLineEdit(), QLineEdit(), QCheckBox('Majuscules exactes')
        self.avant.setPlaceholderText('Texte à chercher')
        self.apres.setPlaceholderText('Le remplacer par (vide : le retirer)')
        self.champ = QComboBox()
        self.champ.addItem('Tous les textes', nettoyage.TEXTES)
        for c in nettoyage.TEXTES:
            self.champ.addItem(musique.CHAMPS[c], (c,))
        self.arbre = arbre(['Fichier', 'Tag', 'Avant', 'Après'], (260, 130, 310, 310))
        self.info = texte_simple('')
        g = QGridLayout()
        for i, c in enumerate((self.espaces, self.feat, self.mentions, self.numeroter)):
            g.addWidget(c, i // 2, i % 2)
        h1, h2 = QHBoxLayout(), QHBoxLayout()
        for w in (QLabel('Majuscules :'), self.casse, QLabel('   Tags concernés :'), self.champ):
            h1.addWidget(w)
        h1.addStretch(1)
        for w, k in ((QLabel('Chercher et remplacer :'), 0), (self.avant, 1), (self.apres, 1), (self.exact, 0)):
            h2.addWidget(w, k)
        l = QVBoxLayout(self)
        for x in (g, h1, h2):
            l.addLayout(x)
        l.addWidget(self.arbre, 1)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Reprendre', self.accept)
        l.addLayout(h)
        self.minuterie = QTimer(self, singleShot=True, interval=250, timeout=self.remplir)
        for c in (self.espaces, self.feat, self.mentions, self.numeroter, self.exact):
            c.toggled.connect(self.remplir)
        for c in (self.casse, self.champ):
            c.currentIndexChanged.connect(self.remplir)
        for w in (self.avant, self.apres):
            w.textChanged.connect(lambda *_: self.minuterie.start())
        self.arbre.itemChanged.connect(self.compter)
        self.remplir()

    def options(self):
        return nettoyage.Options(self.champ.currentData(), self.espaces.isChecked(), self.feat.isChecked(),
                                 self.mentions.isChecked(), self.casse.currentData(), self.avant.text(),
                                 self.apres.text(), self.exact.isChecked(), self.numeroter.isChecked())

    def remplir(self, *_):
        self.minuterie.stop()
        r, lignes = nettoyage.nettoyer(self.m, self.options()), []
        for m in self.m:
            for c, v in r.get(m.chemin, {}).items():
                x = QTreeWidgetItem([m.nom, musique.CHAMPS[c], m.tags.get(c, ''), v])
                x.setFlags(x.flags() | Qt.ItemIsUserCheckable)
                x.setCheckState(0, Qt.Checked)
                x.setData(0, Qt.UserRole, (m.chemin, c, v))
                x.setBackground(3, MODIFIE)
                for i in range(4):
                    x.setToolTip(i, x.text(i) if i else m.chemin)
                lignes.append(x)
        self.arbre.blockSignals(True)
        self.arbre.clear()
        self.arbre.addTopLevelItems(lignes)
        self.arbre.blockSignals(False)
        self.compter()

    def compter(self, *_):
        self.valeurs, n, total = {}, 0, self.arbre.topLevelItemCount()
        for i in range(total):
            x = self.arbre.topLevelItem(i)
            if x.checkState(0) == Qt.Checked:
                p, c, v = x.data(0, Qt.UserRole)
                self.valeurs.setdefault(p, {})[c] = v
                n += 1
        self.info.setText(f'{n} changement(s) retenu(s) sur {total}. Décochez ceux dont vous ne voulez pas. Rien n’est '
                          'écrit avant « Enregistrer les tags ».' if total else 'Rien à nettoyer avec ces réglages.')
        self.go.setEnabled(n > 0)
        self.go.setText(f'Reprendre {n} changement(s)' if n else 'Reprendre')

    def accept(self):
        if self.minuterie.isActive():       # réglage tapé à l'instant : l'aperçu doit être à jour
            self.remplir()
            return
        super().accept()


# ---------------------------------------------------------------- contrôler


class Controler(QDialog):
    def __init__(self, morceaux, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Contrôler les tags')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1120, 680)
        self.valeurs, self.lignes, constats = {}, [], controle.controler(morceaux)
        self.arbre = arbre(['Album, nom ou fichier', 'Remarque', 'Correction proposée'], (330, 390, 340))
        self.arbre.setUniformRowHeights(False)
        for g, titre in controle.TITRES.items():
            l = [c for c in constats if c.groupe == g]
            if not l:
                continue
            h = QTreeWidgetItem([f'{titre} ({len(l)})'])
            for i in range(3):
                h.setBackground(i, TITRE)
            self.arbre.addTopLevelItem(h)
            h.setFirstColumnSpanned(True)
            for c in l:
                self.ajouter(h, c)
            h.setExpanded(True)
        self.info = texte_simple('')
        l = QVBoxLayout(self)
        l.addWidget(texte_simple(
            'Cochez les corrections voulues, et choisissez la bonne valeur dans la liste. Les lignes sans case sont là '
            'pour information. Dépliez une ligne pour voir les fichiers.' if constats else
            'Aucune incohérence : les tags sont complets et écrits partout de la même façon.'))
        l.addWidget(self.arbre, 1)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Reprendre', self.accept)
        l.addLayout(h)
        self.arbre.itemChanged.connect(self.compter)
        self.compter()

    def ajouter(self, h, c):
        x = QTreeWidgetItem([c.sujet, c.texte])
        for i in (0, 1):
            x.setToolTip(i, x.text(i))
        h.addChild(x)
        combo = None
        if c.choix:
            x.setFlags(x.flags() | Qt.ItemIsUserCheckable)
            x.setCheckState(0, Qt.Checked if c.cochee else Qt.Unchecked)
            if len(c.choix) > 1:
                combo = QComboBox()
                combo.addItems([t for t, _ in c.choix])
                combo.currentIndexChanged.connect(self.compter)
                self.arbre.setItemWidget(x, 2, combo)
            else:
                x.setText(2, c.choix[0][0])
                x.setToolTip(2, c.choix[0][0])
            self.lignes.append((c, x, combo))
        if len(c.morceaux) > 1:
            x.addChildren([QTreeWidgetItem([m.nom, ' · '.join(filter(None, (
                m.tags.get('artiste'), m.tags.get('titre'), m.tags.get('annee'))))]) for m in c.morceaux])

    def compter(self, *_):
        self.valeurs, n = {}, 0
        for c, x, combo in self.lignes:
            if x.checkState(0) == Qt.Checked:
                n += 1
                for p, r in c.choix[combo.currentIndex() if combo else 0][1].items():
                    self.valeurs.setdefault(p, {}).update(r)
        self.info.setText(f'{n} correction(s) retenue(s), pour {len(self.valeurs)} morceau(x). Rien n’est écrit avant '
                          '« Enregistrer les tags ».')
        self.go.setEnabled(n > 0)
        self.go.setText(f'Reprendre {n} correction(s)' if n else 'Reprendre')

    def accept(self):
        images = {}
        for r in self.valeurs.values():
            p = r.pop(controle.IMAGE_DE, None)
            if p:
                if p not in images:
                    try:
                        images[p] = musique.preparer_image(self.parent().pochette_voulue(p))
                    except ValueError:
                        images[p] = None
                if images[p]:
                    r[IMAGE] = images[p]
        super().accept()


# ---------------------------------------------------------------- Internet


class Internet(QDialog):
    accord = False              # demandé une fois par lancement du logiciel

    def __init__(self, morceaux, racine, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Chercher sur Internet')
        self.setWindowFlag(Qt.WindowMaximizeButtonHint)
        self.resize(1180, 710)
        self.confirmer, self.valeurs, self.edition, self.image = confirmer, {}, None, b''
        self.groupes = self.grouper(morceaux, racine)
        self.album = QComboBox()
        self.album.setSizeAdjustPolicy(QComboBox.AdjustToMinimumContentsLengthWithIcon)
        for g in self.groupes:
            self.album.addItem(self.nom_groupe(g))
        self.artiste, self.titre, self.l_titre = QLineEdit(), QLineEdit(), QLabel('Album :')
        self.b_chercher = QPushButton('Chercher')
        self.b_chercher.setAutoDefault(False)
        self.b_chercher.clicked.connect(self.chercher)
        for w in (self.artiste, self.titre):
            w.returnPressed.connect(self.chercher)
        g = QGridLayout()
        g.addWidget(QLabel('Morceaux :'), 0, 0)
        g.addWidget(self.album, 0, 1, 1, 4)
        for i, w in enumerate((QLabel('Artiste :'), self.artiste, self.l_titre, self.titre, self.b_chercher)):
            g.addWidget(w, 1, i)
        g.setColumnStretch(1, 1)
        g.setColumnStretch(3, 1)

        self.trouves = arbre(['Album trouvé', 'Artiste', 'Date', 'Pays', 'Support', 'Pistes', 'Éditeur'],
                             (300, 230, 95, 60, 120, 60, 200))
        self.trouves.itemSelectionChanged.connect(self.choisir)
        self.pistes = QTreeWidget()
        self.pistes.setHeaderLabels(['Fichier', 'Piste correspondante', 'Tags qui vont changer'])
        for i, x in enumerate((230, 300, 300)):
            self.pistes.setColumnWidth(i, x)
        self.vue = QLabel(alignment=Qt.AlignCenter)
        self.vue.setFixedSize(190, 190)
        self.vue.setObjectName('pochette')
        self.vue.setWordWrap(True)
        self.prendre = QCheckBox('Prendre la pochette')
        self.ecraser = QCheckBox('Remplacer aussi les\ntags déjà remplis')
        self.ecraser.toggled.connect(self.decrire)
        self.prendre.toggled.connect(self.decrire)
        d = QVBoxLayout()
        for w in (self.vue, self.prendre, self.ecraser):
            d.addWidget(w)
        d.addStretch(1)
        bas = QWidget()
        h = QHBoxLayout(bas)
        h.setContentsMargins(0, 0, 0, 0)
        h.addWidget(self.pistes, 1)
        h.addLayout(d)
        s = QSplitter(Qt.Vertical)
        s.addWidget(self.trouves)
        s.addWidget(bas)
        s.setSizes([190, 320])
        s.setChildrenCollapsible(False)
        self.info = texte_simple('')
        l = QVBoxLayout(self)
        l.addWidget(texte_simple('La recherche se fait dans MusicBrainz, une encyclopédie libre de la musique. Seuls '
                                 'l’artiste et l’album (ou le titre) écrits ci-dessous sont envoyés, jamais vos '
                                 'fichiers.'))
        l.addLayout(g)
        l.addWidget(s, 1)
        l.addWidget(self.info)
        h, self.go = boutons(self, 'Reprendre ces tags', self.reprendre)
        h.itemAt(1).widget().setText('Terminer')
        l.addLayout(h)
        self.lignes = []
        self.album.currentIndexChanged.connect(self.changer)
        self.changer()

    @staticmethod
    def grouper(morceaux, racine):
        """[(morceaux, artiste, album, titre)] : un album, ou un morceau seul dont l'album est inconnu."""
        res, albums = [], controle.albums(morceaux)
        for l in albums.values():
            n = {controle.cle(controle.principal(m.tags.get('artiste', ''))) for m in l}
            a = l[0].tags.get('artiste_album') or (controle.principal(l[0].tags.get('artiste', '')) if len(n) == 1 else '')
            res.append((l, '' if a == musique.DIVERS else a, l[0].tags['album'], ''))
        dossiers = {}
        for m in morceaux:
            if not m.tags.get('album'):
                dossiers.setdefault(os.path.dirname(m.chemin), []).append(m)
        for d, l in dossiers.items():
            noms = [musique.depuis_nom(m.chemin, dossiers=True, racine=racine) for m in l]
            if len(l) > 2 and noms[0].get('album') and len({n.get('album') for n in noms}) == 1:
                res.append((l, l[0].tags.get('artiste') or noms[0].get('artiste', ''), noms[0]['album'], ''))
                continue
            for m, n in zip(l, noms):
                res.append(([m], controle.principal(m.tags.get('artiste') or n.get('artiste', '')), '',
                            m.tags.get('titre') or n.get('titre', '')))
        return res

    @staticmethod
    def nom_groupe(g):
        l, a, b, t = g
        n = f'{len(l)} morceaux' if len(l) > 1 else l[0].nom
        return ' : '.join(filter(None, (a, b or t))) + f'   ({n})'

    def changer(self, *_):
        l, a, b, t = self.groupes[self.album.currentIndex()]
        self.l_titre.setText('Album :' if b else 'Titre :')
        self.artiste.setText(a)
        self.titre.setText(b or t)
        self.trouves.clear()
        self.vider()
        self.info.setText('Vérifiez l’artiste et l’album, puis cliquez sur « Chercher ».')

    def vider(self):
        self.edition, self.image, self.lignes = None, b'', []
        self.pistes.clear()
        self.vue.setPixmap(QPixmap())
        self.vue.setText('')
        self.prendre.setChecked(False)
        self.prendre.setEnabled(False)
        self.go.setEnabled(False)

    def chercher(self):
        a, t = self.artiste.text().strip(), self.titre.text().strip()
        if not t:
            self.info.setText('Écrivez au moins l’album ou le titre.')
            return
        if not Internet.accord:
            if not self.confirmer(self, 'Chercher sur Internet', 'MediaSort va interroger les sites musicbrainz.org et '
                                  'coverartarchive.org.\n\nSeuls l’artiste et l’album (ou le titre) affichés dans la '
                                  'recherche leur sont envoyés. Comme pour toute visite d’un site, ils voient aussi '
                                  'votre adresse Internet, et le logiciel s’y présente avec l’adresse de sa page GitHub. Vos fichiers ne quittent pas l’ordinateur.', 'Chercher'):
                return
            Internet.accord = True
        l, _, b, _ = self.groupes[self.album.currentIndex()]
        cle = {'album' if b else 'titre': t}
        r, e = executer(self, 'Recherche dans MusicBrainz',
                        lambda p, s: musicbrainz.chercher(a, nombre=len(l) if b else 0, stop=s, **cle))
        self.trouves.blockSignals(True)
        self.trouves.clear()
        self.trouves.blockSignals(False)
        self.vider()
        if e:
            self.info.setText(f'Recherche impossible. {e}')
            return
        for x in r:
            y = QTreeWidgetItem([x.album, x.artiste, x.date, x.pays, x.support, str(x.nb_pistes or ''), x.editeur])
            y.setData(0, Qt.UserRole, x)
            for i in range(7):
                y.setToolTip(i, y.text(i))
            self.trouves.addTopLevelItem(y)
        if r:
            self.info.setText(f'{len(r)} édition(s) trouvée(s). Choisissez celle qui a le même nombre de pistes.')
            self.trouves.setCurrentItem(self.trouves.topLevelItem(0))
        else:
            self.info.setText('Rien trouvé. Essayez avec moins de mots, ou sans l’artiste.')

    def choisir(self):
        l = self.trouves.selectedItems()
        if not l:
            return
        x = l[0].data(0, Qt.UserRole)

        def f(p, s):
            e = musicbrainz.detail(x, s)
            try:
                return e, b'' if s() else musicbrainz.pochette(e, s), ''
            except musicbrainz.Injoignable as err:      # les tags restent utilisables sans l'image
                return e, b'', str(err)
        r, e = executer(self, 'Lecture de l’album', f)
        self.vider()
        if e:
            self.info.setText(f'Lecture impossible. {e}')
            return
        self.edition, self.image, souci = r
        g = self.groupes[self.album.currentIndex()][0]
        self.vue.setText('Pas de pochette' if not souci else 'Pochette non reçue')
        if self.image:
            self.vue.setPixmap(image(self.image, 186))
            self.prendre.setEnabled(True)
            self.prendre.setChecked(not all(controle.a_pochette(m) for m in g))
        liens = musicbrainz.associer(g, self.edition.pistes)
        for m in g:
            y, c = QTreeWidgetItem([m.nom]), QComboBox()
            y.setToolTip(0, m.chemin)
            c.setSizeAdjustPolicy(QComboBox.AdjustToMinimumContentsLengthWithIcon)
            c.addItem('Ne pas toucher', -1)
            for i, p in enumerate(self.edition.pistes):
                d = f'{p.disque}-' if self.edition.nb_disques > 1 else ''
                t = f' ({int(p.duree) // 60}:{int(p.duree) % 60:02})' if p.duree else ''
                c.addItem(f'{d}{p.numero:02}. {p.titre}{t}', i)
            c.setCurrentIndex(liens.get(m.chemin, -1) + 1)
            c.currentIndexChanged.connect(self.decrire)
            self.pistes.addTopLevelItem(y)
            self.pistes.setItemWidget(y, 1, c)
            self.lignes.append((m, y, c))
        self.decrire()

    def proposes(self, m, i):
        r = musicbrainz.tags(self.edition, self.edition.pistes[i])
        r = {c: v for c, v in r.items() if v != m.tags.get(c, '') and (self.ecraser.isChecked() or not m.tags.get(c))}
        if self.prendre.isChecked() and self.image:
            r[IMAGE] = self.image
        return r

    def decrire(self, *_):
        n = sans = 0
        for m, y, c in self.lignes:
            i = c.currentData()
            r = self.proposes(m, i) if i >= 0 else {}
            t = ', '.join('Pochette' if k == IMAGE else f'{musique.CHAMPS[k]} : {v}' for k, v in r.items())
            y.setText(2, t or ('Aucune piste ne correspond' if i < 0 else 'Rien à changer'))
            y.setToolTip(2, t.replace(', ', '\n'))
            y.setBackground(2, MODIFIE if r else QBrush())
            n += bool(r)
            sans += i < 0
        if self.edition:
            self.info.setText(f'{n} morceau(x) à compléter.' + (f' {sans} sans piste correspondante : choisissez-la dans '
                              'la liste si elle existe.' if sans else '') +
                              ' Rien n’est écrit avant « Enregistrer les tags ».')
        self.go.setEnabled(n > 0)

    def reprendre(self):
        n = 0
        for m, _, c in self.lignes:
            r = self.proposes(m, c.currentData()) if c.currentData() >= 0 else {}
            if r:
                self.valeurs.setdefault(m.chemin, {}).update(r)
                n += 1
        i = self.album.currentIndex()
        self.album.setItemText(i, '✓ ' + self.album.itemText(i).replace('✓ ', ''))
        if i + 1 < self.album.count():
            self.album.setCurrentIndex(i + 1)
            self.info.setText(f'{n} morceau(x) complété(s). Au suivant : cliquez sur « Chercher ».')
        else:
            self.go.setEnabled(False)
            self.info.setText(f'{n} morceau(x) complété(s). Cliquez sur « Terminer » pour revoir le résultat.')

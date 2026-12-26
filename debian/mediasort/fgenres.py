"""MediaSort - « Compléter un par un » : un morceau à la fois, un clic sur une valeur passe au suivant.

N'écrit rien : `valeurs` contient {chemin: {champ: valeur}}, à enregistrer ensuite."""
import os
from collections import Counter

from PyQt5.QtCore import Qt, QUrl
from PyQt5.QtGui import QDesktopServices
from PyQt5.QtWidgets import (QCheckBox, QComboBox, QCompleter, QDialog, QGridLayout, QHBoxLayout, QLabel, QLineEdit,
                             QPushButton, QVBoxLayout, QWidget)

from . import controle, musique
from .fmusique_outils import image
from .outils import boutons, texte_simple

COLONNES = 7
CHAMPS = (('genre', 'Genres manquants'), ('titre', 'Titres manquants'), ('artiste', 'Artistes manquants'),
          ('album', 'Albums manquants'))


def completer(champ, valeurs):
    """Propose ces valeurs pendant la saisie ; toute autre reste possible."""
    c = QCompleter(list(dict.fromkeys(valeurs)), champ)
    c.setCaseSensitivity(Qt.CaseInsensitive)
    c.setFilterMode(Qt.MatchContains)
    champ.setCompleter(c)


class Completer(QDialog):
    def __init__(self, morceaux, confirmer, parent=None):
        super().__init__(parent)
        self.setWindowTitle('Compléter un par un')
        self.resize(980, 660)
        self.morceaux, self.confirmer, self.valeurs, self.idee = morceaux, confirmer, {}, ''
        self.l, self.i, self.faits = [], 0, []      # faits : [(indice, {chemin: valeur précédente})]
        self.album = {id(m): l for l in controle.albums(morceaux).values() for m in l}
        self.portee = QComboBox()
        for c, nom in CHAMPS:
            n = sum(controle.manque(c, m.tags.get(c)) for m in morceaux)
            self.portee.addItem(f'{nom} ({n})', (c, False))
        self.portee.addItem('Revoir tous les genres', ('genre', True))
        self.portee.currentIndexChanged.connect(self.charger)
        self.ou = QLabel()
        self.vue = QLabel(alignment=Qt.AlignCenter)
        self.vue.setFixedSize(150, 150)
        self.vue.setWordWrap(True)
        self.vue.setStyleSheet('background: white; border: 1px solid #ccc')
        self.titre, self.texte = texte_simple(''), texte_simple('')
        self.titre.setStyleSheet('font-size: 15pt; font-weight: bold')
        self.b_ecouter, self.b_idee = QPushButton('Écouter'), QPushButton()
        self.b_ecouter.clicked.connect(
            lambda: QDesktopServices.openUrl(QUrl.fromLocalFile(self.l[self.i].chemin)))
        self.b_idee.setStyleSheet('background: #6a4c93; color: white; font-weight: bold; padding: 7px 14px; '
                                  'border-radius: 6px')
        self.b_idee.setToolTip('D’après les autres morceaux de l’album ou de l’artiste, ou le nom du fichier')
        self.b_idee.clicked.connect(lambda: self.choisir(self.idee))
        self.tout = QCheckBox()
        self.l_libre, self.libre = QLabel(), QLineEdit()
        self.libre.returnPressed.connect(self.valider)
        self.b_libre = QPushButton('Choisir')
        self.b_libre.clicked.connect(self.valider)
        self.b_retour, self.b_passer = QPushButton('Précédent'), QPushButton('Passer')
        self.b_retour.clicked.connect(self.revenir)
        self.b_passer.clicked.connect(self.passer)
        h = QHBoxLayout()
        h.addWidget(self.portee)
        h.addStretch(1)
        h.addWidget(self.ou)
        f, t, x, y = QHBoxLayout(), QVBoxLayout(), QHBoxLayout(), QHBoxLayout()
        f.addWidget(self.vue)
        f.addSpacing(8)
        f.addLayout(t, 1)
        t.addWidget(self.titre)
        t.addWidget(self.texte)
        for w in (self.b_ecouter, self.b_idee, self.tout):
            x.addWidget(w)
        x.addStretch(1)
        t.addLayout(x)
        t.addStretch(1)
        y.addWidget(self.l_libre)
        y.addWidget(self.libre, 1)
        for w in (self.b_libre, self.b_retour, self.b_passer):
            y.addWidget(w)
        self.info, self.grille, self.place = texte_simple(''), QWidget(), QVBoxLayout()
        self.place.setContentsMargins(0, 0, 0, 0)
        self.place.addWidget(self.grille)
        v = QVBoxLayout(self)
        for z in (h, f, self.place, y):
            v.addLayout(z)
        v.addStretch(1)
        v.addWidget(self.info)
        h, self.go = boutons(self, 'Reprendre', self.accept)
        v.addLayout(h)
        # Entrée ne sert qu'au champ libre : aucun bouton ne doit la prendre
        for b in self.findChildren(QPushButton):
            b.setAutoDefault(False)
            b.setDefault(False)
        self.charger()

    # -------------------------------------------- liste

    def valeur(self, m, c=None):
        c = c or self.champ
        return self.valeurs.get(m.chemin, {}).get(c, m.tags.get(c, ''))

    def manque(self, m):
        return controle.manque(self.champ, self.valeur(m))

    def charger(self, *_):
        self.champ, tous = self.portee.currentData()
        self.l = [m for m in self.morceaux if tous or self.manque(m)]
        self.i, self.faits = 0, []
        self.connus = controle.deja_utilises(self.morceaux, self.champ)
        self.l_libre.setText('Autre genre :' if self.champ == 'genre' else musique.CHAMPS[self.champ] + ' :')
        self.libre.setPlaceholderText('À écrire, puis Entrée')
        completer(self.libre, [*self.connus, *(controle.GENRES if self.champ == 'genre' else ())])
        self.montrer_choix()
        self.montrer()

    def montrer_choix(self):
        """Les valeurs à portée de clic : celles de cette musique, puis la liste des genres."""
        self.place.removeWidget(self.grille)
        self.grille.deleteLater()
        self.grille, self.choix, k = QWidget(), {}, 0
        g = QGridLayout(self.grille)
        g.setContentsMargins(0, 0, 0, 0)
        g.setSpacing(6)
        deja = [] if self.champ == 'titre' else self.connus[:COLONNES * 2]
        vus = {controle.cle(v) for v in deja}
        autres = [v for v in controle.GENRES if controle.cle(v) not in vus] if self.champ == 'genre' else []
        for nom, l in (('Déjà dans votre musique :', deja), ('Autres genres :', autres)):
            if not l:
                continue
            g.addWidget(QLabel(nom), k, 0, 1, COLONNES)
            for j, v in enumerate(l):
                b = QPushButton((v if len(v) < 19 else v[:17] + '…').replace('&', '&&'))
                b.setToolTip(v)
                b.setAutoDefault(False)
                b.clicked.connect(lambda _, v=v: self.choisir(v))
                g.addWidget(b, k + 1 + j // COLONNES, j % COLONNES)
                self.choix[v] = b
            k += 2 + (len(l) - 1) // COLONNES
        for j in range(COLONNES):
            g.setColumnStretch(j, 1)
        self.place.addWidget(self.grille)

    def proposer(self, m):
        if self.champ == 'genre':
            # les choix faits ici comptent aussi : le deuxième morceau d'un artiste est déjà proposé
            return controle.genre_probable(m, self.album.get(id(m), []), self.morceaux, self.valeur)[0]
        v = musique.depuis_nom(m.chemin).get(self.champ, '')
        if v or self.champ == 'titre':
            return v
        d = os.path.dirname(m.chemin)
        voisins = self.album.get(id(m), []) if self.champ == 'artiste' else \
            [x for x in self.morceaux if os.path.dirname(x.chemin) == d]
        n = Counter(self.valeur(x) for x in voisins if self.valeur(x))
        return next(iter(n)) if len(n) == 1 else ''

    def freres(self, m):
        """(autres morceaux à remplir avec lui, « cet album » ou « cet artiste »). Rien de rempli n'est remplacé."""
        if self.champ in ('titre', 'album'):
            return [], ''
        l = [x for x in self.album.get(id(m), []) if x is not m and self.manque(x)]
        if l or self.champ == 'artiste':
            return l, 'cet album'
        a = controle.cle(controle.principal(self.valeur(m, 'artiste')), True)
        return [x for x in self.morceaux if a and x is not m and self.manque(x)
                and controle.cle(controle.principal(self.valeur(x, 'artiste')), True) == a], 'cet artiste'

    def montrer(self):
        fini = self.i >= len(self.l)
        for w in (self.b_ecouter, self.b_passer, self.libre, self.b_libre, self.grille):
            w.setEnabled(not fini)
        self.b_retour.setEnabled(bool(self.faits))
        self.libre.clear()
        self.tout.setChecked(False)
        self.idee, autres, qui = '', [], ''
        if fini:
            self.ou.setText('')
            self.titre.setText('C’est fini.' if self.l else 'Il ne manque rien ici.')
            self.texte.setText('')
            self.vue.clear()
        else:
            m = self.l[self.i]
            actuel, titre = self.valeur(m), self.valeur(m, 'titre')
            self.ou.setText(f'{self.i + 1} / {len(self.l)}')
            self.titre.setText(titre or m.nom)
            self.texte.setText('\n'.join(filter(None, (
                self.valeur(m, 'artiste'), ' · '.join(filter(None, (self.valeur(m, 'album'), m.tags.get('annee')))),
                f'Fichier : {m.nom}', f'{musique.CHAMPS[self.champ]} actuel : {actuel}' if actuel else ''))))
            b = m.image if m.image is not None else musique.pochette(m.chemin) if m.pochette else b''
            p = image(b, 146)
            self.vue.setPixmap(p)
            if p.isNull():
                self.vue.setText('Pas de pochette')
            self.idee = self.proposer(m)
            if self.idee == actuel:
                self.idee = ''
            autres, qui = self.freres(m)
            self.libre.setFocus()
        self.b_idee.setVisible(bool(self.idee))
        self.b_idee.setText(f'Proposé : {self.idee}'.replace('&', '&&'))
        self.tout.setVisible(bool(autres))
        self.tout.setText(f'Aussi pour les {len(autres)} autres de {qui}' if len(autres) > 1 else
                          f'Aussi pour l’autre de {qui}')
        n = sum(map(len, self.valeurs.values()))
        self.info.setText(f'{n} tag(s) choisi(s). Rien n’est écrit avant « Enregistrer les tags ».')
        self.go.setText(f'Reprendre {n} tag(s)' if n else 'Reprendre')
        self.go.setEnabled(n > 0)

    # -------------------------------------------- réponses

    def choisir(self, v):
        if self.i >= len(self.l) or not v:
            return
        m, c = self.l[self.i], self.champ
        l = [m] + (self.freres(m)[0] if self.tout.isChecked() else [])
        self.faits.append((self.i, {x.chemin: self.valeurs.get(x.chemin, {}).get(c) for x in l}))
        for x in l:
            self.poser(x.chemin, None if x.tags.get(c) == v else v)
        self.suivant()

    def poser(self, p, v):
        d = self.valeurs.setdefault(p, {})
        d.pop(self.champ, None)
        if v is not None:
            d[self.champ] = v
        if not d:
            del self.valeurs[p]

    def suivant(self):
        self.i += 1
        # les morceaux remplis d'un coup avec un autre ne sont pas redemandés
        deja = {p for _, l in self.faits for p in l}
        while self.i < len(self.l) and self.l[self.i].chemin in deja:
            self.i += 1
        self.montrer()

    def valider(self):
        v = musique.verifier(self.champ, self.libre.text())
        # « rock » écrit à la main devient « Rock » s'il existe déjà sous cette forme
        if self.champ != 'titre':
            v = next((x for x in [*self.connus, *(controle.GENRES if self.champ == 'genre' else ())]
                      if x.casefold() == v.casefold()), v)
        self.choisir(v)

    def passer(self):
        self.faits.append((self.i, {}))
        self.suivant()

    def revenir(self):
        if self.faits:
            self.i, l = self.faits.pop()
            for p, v in l.items():
                self.poser(p, v)
            self.montrer()

    def reject(self):
        n = sum(map(len, self.valeurs.values()))
        if n and not self.confirmer(self, 'Tags non repris', f'Les {n} tag(s) choisi(s) seront oubliés.\n\nFermer quand '
                                    'même ?', 'Fermer sans reprendre'):
            return
        super().reject()

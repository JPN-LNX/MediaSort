# MediaSort

MediaSort trie, date, range et vérifie les photos, les vidéos et les autres fichiers. Il fonctionne sans Internet, sous Debian et sous Android. Seule la recherche de tags de musique, facultative, utilise Internet.

- **Grand ménage** : un assistant enchaîne sauvegarde, rassemblement, doublons, photos ratées, dates et rangement
- **Trouver les doublons**, pour tous les types de fichiers
- **Tout rassembler** : réunir dans un seul dossier les images, vidéos, documents et musiques éparpillés
- **Corriger les dates** incohérentes et **renommer** en masse
- **Ranger** par année et par mois
- **Voir les photos sur une carte**
- **Faire la sauvegarde** sur une clé, un disque ou une carte SD, avec contrôle de chaque copie
- Trouver les **dossiers vides ou en double**
- **Ranger les documents** : factures, banque, santé, impôts…, d'après leur nom et leur texte, même scannés, sans Internet
- **Tri rapide** : les photos défilent une par une, à droite on garde, à gauche on jette
- **Vérifier une sauvegarde** et repérer les **fichiers abîmés**
- **Faire de la place**, **trier les photos ratées** et **ajouter un lieu** aux photos
- **Trier la musique** : tags, noms de fichiers, rangement par artiste et album
- **Soigner les tags de musique** : pochettes, paroles, nettoyage en lot, contrôle des incohérences, recherche dans MusicBrainz
- **Compléter les genres manquants**, un morceau à la fois, avec une liste ou un genre libre
- **Annuler** la dernière action

![Accueil sous Debian](captures/debian/accueil.png)

![Grand ménage sous Debian](captures/debian/grand_menage.png)

![Tags de musique sous Debian](captures/debian/musique.png)

![Accueil sous Android](captures/android/apercu-1.12.png)

![Grand ménage, tri rapide et documents sous Android](captures/android/apercu-1.14.png)

![Documents scannés sous Android](captures/android/apercu-1.15.png)

![Sauvegarde et dossiers en double sous Android](captures/android/apercu-1.13.png)

![Genres manquants sous Android](captures/android/apercu-1.16.png)

![Tags de musique sous Android](captures/android/apercu-1.11.png)

## Installer

- **Debian :** télécharger [mediasort_3.2_all.deb](telechargements/debian/mediasort_3.2_all.deb), puis `sudo apt install ./mediasort_3.2_all.deb`
- **Android 8 ou plus :** télécharger [MediaSort-1.16.apk](telechargements/android/MediaSort-1.16.apk) sur le téléphone et l'ouvrir

Les anciennes versions sont dans [telechargements/](telechargements/).

## Contenu du dépôt

| Dossier | Contenu |
| --- | --- |
| `debian/` | Version Debian (Python, PyQt5) : sources, tests, `construire.sh` pour fabriquer le paquet |
| `android/` | Version Android (Kotlin, Jetpack Compose), voir [android/LISEZMOI.md](android/LISEZMOI.md) |
| `telechargements/` | Paquets `.deb` et `.apk` de toutes les versions, y compris ChronoTri, l'ancêtre de MediaSort |
| `captures/` | Captures d'écran |

Pour lancer un test Debian : `mkdir -p ~/w && MS=debian python3 debian/tests/test_moteur.py`. `test_22.py` et `test_reel.py` ont aussi besoin de photos d'exemple qui ne sont pas dans ce dépôt.

La clé de signature Android n'est pas dans ce dépôt et ne doit jamais y être ajoutée.

## Données et composants

Villes : [GeoNames](https://www.geonames.org) (CC BY 4.0). Contours des pays : Natural Earth. Lecture des PDF sous Android : [PdfBox-Android](https://github.com/TomRoush/PdfBox-Android) (Apache 2.0). Lecture des scans sous Android : [Tesseract](https://github.com/tesseract-ocr/tesseract) et [Tesseract4Android](https://github.com/adaptech-cz/Tesseract4Android) (Apache 2.0). Recherche de tags : [MusicBrainz](https://musicbrainz.org) et [Cover Art Archive](https://coverartarchive.org). Détails et licences dans [le fichier copyright](debian/paquet/usr/share/doc/mediasort/copyright).

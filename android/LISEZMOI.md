# MediaSort pour Android

- `moteur/` : dates, tags de musique et recherche MusicBrainz, doublons, renommage, rangement, sauvegarde, fichiers abîmés, corbeille, journal d'annulation. Kotlin pur, sans Android.
- `app/` : l'interface (Jetpack Compose).
- Clé de signature : volontairement absente de ce dépôt, elle reste dans les fichiers du projet. **À conserver et à ne pas diffuser** : sans elle, une mise à jour ne pourra pas s'installer par-dessus la version existante.

Compiler (JDK 17 ou plus, SDK Android 36, Gradle 8.14) : `gradle :app:assembleRelease`

La clé est cherchée dans `../signature/` (à la racine du dépôt, ignoré par git), ou à l'endroit donné par la variable `MEDIASORT_CLE` (chemin de `cle.properties`).

Tester : `LC_ALL=C.UTF-8 gradle :moteur:test`, avec exiftool, ffmpeg, python3-pil, python3-mutagen et heif-enc (libheif-examples, libheif-plugin-x265).

`PertesTest` tue l'application, remplit et retire des mémoires pendant « Tout rassembler » (en root pour les montages, sinon ces cas sont passés). `SauverTest` fait de même pour la sauvegarde, avec en plus une clé qui écrit mal.

À chaque nouvelle version, augmenter `versionCode` et `versionName` dans `app/build.gradle.kts`.

`ScansTest` lit de vraies images : il demande `tesseract-ocr` et `tesseract-ocr-fra`, sinon il est passé. Pour essayer sur un téléphone virtuel x86_64, ajouter `-PtelephoneVirtuel` à la commande de fabrication.

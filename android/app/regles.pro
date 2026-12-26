# PdfBox : lecture d'images JPEG 2000, jamais utilisée ici
-dontwarn com.gemalto.jp2.**
# Tesseract appelle ces classes depuis son code natif
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }

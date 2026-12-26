package fr.mediasort.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.MediaCodecList
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import android.os.Build
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.InsertDriveFile
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import fr.mediasort.moteur.COTE_ANALYSE
import fr.mediasort.moteur.Decodeur
import fr.mediasort.moteur.Gris
import fr.mediasort.moteur.MUSIQUES
import fr.mediasort.moteur.Pochette
import fr.mediasort.moteur.pochetteDe
import fr.mediasort.moteur.PHOTOS
import fr.mediasort.moteur.Signature
import fr.mediasort.moteur.VIDEOS
import fr.mediasort.moteur.extension
import fr.mediasort.moteur.lireMeta
import fr.mediasort.moteur.nettete
import fr.mediasort.moteur.reduireGris
import fr.mediasort.moteur.signature
import fr.mediasort.moteur.typeDe
import fr.mediasort.moteur.zonesNettes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt

private val cache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8 / 1024).toInt()) {
    override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
}
private val places = Semaphore(3)
private val BOITES = setOf(".heic", ".heif", ".avif")

/** Image contenue dans un morceau de musique. */
fun imageDe(t: ByteArray, cote: Int): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(t, 0, t.size, o)
    if (o.outWidth <= 0) return null
    o.inSampleSize = 1
    while (maxOf(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= cote) o.inSampleSize *= 2
    o.inJustDecodeBounds = false
    return BitmapFactory.decodeByteArray(t, 0, t.size, o)
}

private const val COTE_POCHETTE = 1200

/** Une image choisie sur le téléphone, réduite et enregistrée en JPEG : une pochette n'a pas besoin de plus. */
fun preparerPochette(c: android.content.Context, u: android.net.Uri): Pochette? {
    val tmp = File.createTempFile("pochette", ".img", c.cacheDir)
    return try {
        (c.contentResolver.openInputStream(u) ?: return null).use { e -> tmp.outputStream().use { e.copyTo(it) } }
        var b = decoder(tmp, COTE_POCHETTE) ?: return null
        val k = COTE_POCHETTE.toFloat() / maxOf(b.width, b.height)
        if (k < 1) b = Bitmap.createScaledBitmap(b, (b.width * k).roundToInt().coerceAtLeast(1), (b.height * k).roundToInt().coerceAtLeast(1), true)
        // le JPEG n'a pas de transparence : fond blanc
        val fond = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(fond).apply { drawColor(android.graphics.Color.WHITE); drawBitmap(b, 0f, 0f, null) }
        val s = java.io.ByteArrayOutputStream()
        fond.compress(Bitmap.CompressFormat.JPEG, 90, s)
        Pochette(s.toByteArray())
    } catch (_: IOException) { null } catch (_: SecurityException) { null } catch (_: OutOfMemoryError) { null } finally { tmp.delete() }
}

/** Photo réduite, remise dans le bon sens. */
internal fun decoder(f: File, cote: Int): Bitmap? {
    if (extension(f.name) in VIDEOS) return imageDeFilm(f)?.let { reduire(it, cote) }
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    if (o.outWidth <= 0) return null
    o.inSampleSize = 1
    while (maxOf(o.outWidth, o.outHeight) / (o.inSampleSize * 2) >= cote) o.inSampleSize *= 2
    o.inJustDecodeBounds = false
    val b = BitmapFactory.decodeFile(f.path, o) ?: return null
    val sens = if (extension(f.name) in BOITES) 1 else try { lireMeta(f).orientation } catch (_: IOException) { 1 }
    val m = Matrix()
    when (sens) {
        2 -> m.postScale(-1f, 1f)
        3 -> m.postRotate(180f)
        4 -> m.postScale(1f, -1f)
        5 -> { m.postRotate(90f); m.postScale(-1f, 1f) }
        6 -> m.postRotate(90f)
        7 -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        8 -> m.postRotate(270f)
        else -> return b
    }
    return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
}

private fun reduire(b: Bitmap, cote: Int): Bitmap {
    val e = cote.toFloat() / maxOf(b.width, b.height)
    return if (e >= 1) b else Bitmap.createScaledBitmap(b, maxOf(1, (b.width * e).toInt()), maxOf(1, (b.height * e).toInt()), true)
}

private fun imageDeFilm(f: File): Bitmap? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(f.path)
        r.getFrameAtTime(0)
    } catch (_: RuntimeException) {
        null
    } finally {
        try { r.release() } catch (_: Exception) { }
    }
}

private const val COTE_SIGNATURE = 512

fun signer(f: File): Signature? = try {
    decoder(f, COTE_SIGNATURE)?.let { grande ->
        // la netteté ne se compare qu'entre images de même taille
        val e = COTE_SIGNATURE.toFloat() / maxOf(grande.width, grande.height)
        val b = Bitmap.createScaledBitmap(grande, maxOf(1, (grande.width * e).roundToInt()), maxOf(1, (grande.height * e).roundToInt()), true)
        val px = IntArray(b.width * b.height)
        b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        val s = signature(reduireGris(px, b.width, b.height), b.width, b.height)
        val gris = IntArray(px.size) { i -> px[i].let { ((it shr 16 and 255) * 11 + (it shr 8 and 255) * 16 + (it and 255) * 5) / 32 } }
        s?.let { Signature(it.bits, o.outWidth.toLong() * o.outHeight, it.ratio, nettete(gris, b.width, b.height), zonesNettes(gris, b.width, b.height)) }
    }
} catch (_: OutOfMemoryError) {
    null
}

/** Photo réduite en gris, pour juger si elle est floue ou trop sombre. */
fun grisDe(f: File): Gris? = try {
    decoder(f, COTE_ANALYSE)?.let { griser(it, COTE_ANALYSE) }
} catch (_: OutOfMemoryError) {
    null
}

internal fun griser(b: Bitmap, cote: Int): Gris {
    val e = minOf(1f, cote.toFloat() / maxOf(b.width, b.height))
    val x = Bitmap.createScaledBitmap(b, maxOf(1, (b.width * e).roundToInt()), maxOf(1, (b.height * e).roundToInt()), true)
    val px = IntArray(x.width * x.height)
    x.getPixels(px, 0, x.width, 0, 0, x.width, x.height)
    return Gris(IntArray(px.size) { i -> px[i].let { ((it shr 16 and 255) * 11 + (it shr 8 and 255) * 16 + (it and 255) * 5) / 32 } }, x.width, x.height)
}

object DecodeurAndroid : Decodeur {
    private val codecs by lazy {
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter { !it.isEncoder }.flatMapTo(HashSet()) { c -> c.supportedTypes.map { it.lowercase() } }
    }

    override fun connait(ext: String) = when (ext) {
        ".heic", ".heif" -> Build.VERSION.SDK_INT >= 28 && "video/hevc" in codecs
        ".avif" -> Build.VERSION.SDK_INT >= 31 && "video/av01" in codecs
        else -> true
    }

    override fun photo(f: File): String? {
        if (Build.VERSION.SDK_INT < 28) {
            val o = BitmapFactory.Options().apply { inSampleSize = 8 }
            return if (BitmapFactory.decodeFile(f.path, o) != null) null else "Image illisible"
        }
        var pb: String? = null
        try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, _, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetSampleSize(8)
                d.setOnPartialImageListener { e ->
                    pb = if (e.error == ImageDecoder.DecodeException.SOURCE_INCOMPLETE) "Image incomplète" else "Une partie de l’image est abîmée"
                    true
                }
            }.recycle()
        } catch (_: IOException) {
            return "Image illisible"
        }
        return pb
    }

    // un seul film à la fois : les téléphones n'ont que quelques décodeurs
    @Synchronized
    override fun film(f: File, video: Boolean): String? {
        val x = MediaExtractor()
        try {
            x.setDataSource(f.path)
            if (x.trackCount == 0) return "Le téléphone ne peut pas le lire"
        } catch (_: IOException) {
            return "Le téléphone ne peut pas le lire"
        } finally {
            x.release()
        }
        return if (video && imageDeFilm(f) == null) "Aucune image lisible" else null
    }
}

@Composable
fun Vignette(f: File, modifier: Modifier = Modifier, cote: Int = 160, entiere: Boolean = false, variante: Long = 0, fini: (Boolean) -> Unit = {}) {
    val e = extension(f.name)
    val image by produceState<Bitmap?>(cache.get("$cote $variante ${f.path}"), f.path, variante) {
        val cle = "$cote $variante ${f.path}"
        value = cache.get(cle) ?: if (e !in PHOTOS && e !in VIDEOS && e !in MUSIQUES) null else withContext(Dispatchers.IO) {
            places.withPermit {
                try { if (e in MUSIQUES) pochetteDe(f)?.let { imageDe(it.donnees, cote) } else decoder(f, cote) } catch (_: OutOfMemoryError) { null }
            }
        }?.also { cache.put(cle, it) }
        fini(value != null)
    }
    Box(modifier.background(if (entiere) Color.Transparent else Couleurs.voile), contentAlignment = Alignment.Center) {
        val i = image
        if (i != null) Image(i.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = if (entiere) ContentScale.Fit else ContentScale.Crop)
        if (i == null || e in VIDEOS) Icon(
            when {
                e in VIDEOS -> Icons.Outlined.PlayCircle
                e in PHOTOS -> Icons.Outlined.Image
                typeDe(f) == "Musique et sons" -> Icons.Outlined.AudioFile
                typeDe(f) == "Documents" -> Icons.Outlined.Description
                else -> Icons.AutoMirrored.Outlined.InsertDriveFile
            }, null, tint = if (i != null) Color.White else Couleurs.bleu
        )
    }
}

package fr.mediasort.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.googlecode.tesseract.android.TessBaseAPI
import com.googlecode.tesseract.android.TessBaseAPI.PageIteratorLevel.RIL_WORD
import fr.mediasort.moteur.*
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.roundToInt

private const val COTE_MAX = 2600
private const val POINTS_PAR_POUCE = 200f

/** Reconnaissance du texte avec Tesseract, sur le téléphone. À fermer après usage : chaque lecteur occupe des dizaines de Mo. */
class LecteurAndroid(private val ctx: Context) : LecteurScans, AutoCloseable {
    private val nombre = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 3)
    private val libres = LinkedBlockingQueue<TessBaseAPI>()
    private val tous = ArrayList<TessBaseAPI>()

    /** Tesseract lit son modèle dans un vrai fichier, pas dans l'APK. */
    private val dossier: File by lazy {
        val d = File(ctx.noBackupFilesDir, "lecture")
        val f = File(d, "tessdata/fra.traineddata")
        val attendu = ctx.assets.openFd("fra.traineddata").use { it.length }
        if (f.length() != attendu) {
            f.parentFile!!.mkdirs()
            val t = File(f.path + ".tmp")
            ctx.assets.open("fra.traineddata").use { e -> t.outputStream().use { e.copyTo(it) } }
            if (!t.renameTo(f)) throw IOException("Impossible de préparer la lecture des scans.")
        }
        d
    }

    private fun <T> avec(f: (TessBaseAPI) -> T): T {
        val t = libres.poll() ?: synchronized(tous) {
            if (tous.size < nombre) TessBaseAPI().also { if (!it.init(dossier.path, "fra")) { it.recycle(); throw IOException("Impossible de préparer la lecture des scans.") }; tous += it } else null
        } ?: libres.take()
        try { return f(t) } finally { t.clear(); libres.put(t) }
    }

    override fun close() = synchronized(tous) { tous.forEach { it.recycle() }; tous.clear(); libres.clear() }

    private inner class Page(val b: Bitmap) : ImageALire {
        override fun gris(cote: Int) = griser(b, cote)
        override fun tourner(degres: Float): ImageALire {
            val m = Matrix().apply { setRotate(degres) }
            if (degres % 90 == 0f) return Page(Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, false))
            // les coins découverts deviennent blancs, pas noirs
            val r = android.graphics.RectF(0f, 0f, b.width.toFloat(), b.height.toFloat()).also { m.mapRect(it) }
            m.postTranslate(-r.left, -r.top)
            return Page(Bitmap.createBitmap(r.width().roundToInt(), r.height().roundToInt(), Bitmap.Config.ARGB_8888).also { x ->
                Canvas(x).apply { drawColor(Color.WHITE); drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG)) }
            })
        }
        override fun mots(): List<Pair<String, Float>> = avec { t ->
            t.setImage(b)
            t.getUTF8Text() ?: return@avec emptyList()
            val i = t.resultIterator ?: return@avec emptyList()
            try {
                val l = ArrayList<Pair<String, Float>>()
                i.begin()
                do { i.getUTF8Text(RIL_WORD)?.takeIf { it.isNotBlank() }?.let { l += it to i.confidence(RIL_WORD) } } while (i.next(RIL_WORD))
                l
            } finally { i.delete() }
        }
    }

    override fun pages(f: File): Sequence<ImageALire> = if (extension(f.name) == ".pdf") pagesDePdf(f) else sequence {
        val b = memoire { decoder(f, COTE_MAX * 2 / 3) } ?: return@sequence
        yield(Page(simple(b)))
    }

    private fun pagesDePdf(f: File) = sequence<ImageALire> {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { d ->
            // un mot de passe donne une SecurityException, un fichier abîmé une IOException
            val r = try { PdfRenderer(d) } catch (_: SecurityException) { return@sequence }
            r.use {
                for (n in 0 until minOf(PAGES_LUES, r.pageCount)) {
                    val b = memoire {
                        r.openPage(n).use { p ->
                            val e = minOf(POINTS_PAR_POUCE / 72, COTE_MAX.toFloat() / maxOf(p.width, p.height))
                            Bitmap.createBitmap((p.width * e).roundToInt().coerceAtLeast(1), (p.height * e).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                                .also { x -> x.eraseColor(Color.WHITE); p.render(x, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                        }
                    } ?: continue
                    yield(Page(b))
                }
            }
        }
    }

    override fun ressembleAUnPapier(f: File): Boolean = memoire {
        decoder(f, 256)?.let { b ->
            val x = Bitmap.createScaledBitmap(simple(b), 200, 200, true)
            ressembleAUnPapier(IntArray(40_000).also { x.getPixels(it, 0, 200, 0, 0, 200, 200) })
        }
    } ?: false

    private fun <T> memoire(f: () -> T): T? = try { f() } catch (_: OutOfMemoryError) { null }
    /** Les images HDR ou en noir et blanc ne conviennent pas à Tesseract. */
    private fun simple(b: Bitmap) = if (b.config == Bitmap.Config.ARGB_8888) b else b.copy(Bitmap.Config.ARGB_8888, false) ?: b
}

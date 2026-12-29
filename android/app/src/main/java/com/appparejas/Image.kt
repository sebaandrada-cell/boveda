package com.appparejas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Image.kt — normaliza una foto (de cámara o galería) antes de cifrarla y subirla.
 *
 * Hace tres cosas: 1) reescala con inSampleSize para no agotar memoria con fotos enormes,
 * 2) aplica la rotación que indica el EXIF (galería y algunas cámaras dejan la imagen "de costado"),
 * 3) recomprime a JPEG. Al recomprimir se descarta el EXIF, por eso la rotación se aplica a los píxeles.
 *
 * No depende de androidx.exifinterface: usa android.media.ExifInterface, disponible desde API 24
 * (minSdk del proyecto = 26).
 */
object ImageUtil {

    /** Devuelve un JPEG normalizado. Si algo falla, devuelve los bytes originales. */
    fun normalizeJpeg(raw: ByteArray, maxDim: Int = 2048, quality: Int = 90): ByteArray {
        return try {
            // 1) Medir sin cargar todo el bitmap en memoria.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return raw

            // 2) Elegir factor de submuestreo (potencia de 2) hasta entrar en maxDim.
            var sample = 1
            while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) sample *= 2

            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            var bmp = BitmapFactory.decodeByteArray(raw, 0, raw.size, opts) ?: return raw

            // 3) Corregir orientación según EXIF.
            bmp = applyExifRotation(raw, bmp)

            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            bmp.recycle()
            out.toByteArray()
        } catch (_: Throwable) {
            raw
        }
    }

    /** Miniatura JPEG de una foto ya normalizada, o null si no se puede hacer (la foto se sube igual, sin ella). */
    fun thumbnail(jpeg: ByteArray): ByteArray? = try {
        decode(jpeg, Thumb.SIDE)?.let { src ->
            val (w, h) = Thumb.size(src.width, src.height)
            val small = Bitmap.createScaledBitmap(src, w, h, true)
            listOf(80, 55).firstNotNullOfOrNull { q ->
                ByteArrayOutputStream().also { small.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray().takeIf { it.size <= Thumb.MAX_BYTES }
            }
        }
    } catch (_: Throwable) { null }

    /** Abre una imagen reducida: el lado corto queda en [side] píxeles o algo más, nunca al tamaño entero sin necesidad. */
    fun decode(bytes: ByteArray, side: Int): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) null
        else BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = Thumb.sample(o.outWidth, o.outHeight, side) })
    } catch (_: Throwable) { null }

    private fun applyExifRotation(raw: ByteArray, bmp: Bitmap): Bitmap {
        val orientation = try {
            ExifInterface(ByteArrayInputStream(raw))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
            else -> return bmp
        }
        val rotated = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        if (rotated != bmp) bmp.recycle()
        return rotated
    }
}

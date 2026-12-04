package com.cse489.smartlandmarks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.UUID

internal data class PreparedPhoto(val file: File, val mime: String)

/** Copy only selected/captured content into private storage. No broad media access. */
internal object PhotoFiles {
    private const val CAPTURE_LIMIT = 32_000_000
    private const val MAX_DIMENSION = 1600
    private const val MAX_SOURCE_PIXELS = 64_000_000L
    private fun captureDir(context: Context) = File(context.cacheDir, "landmark-captures").apply { mkdirs() }
    private fun draftDir(context: Context) = File(context.noBackupFilesDir, "landmark-drafts").apply { mkdirs() }
    private fun safeFile(dir: File, name: String): File? = name.takeIf { it.matches(Regex("[a-f0-9-]{36}\\.jpg")) }?.let { File(dir,it) }
    fun captureFile(context: Context, name: String) = safeFile(captureDir(context), name)
    fun draftFile(context: Context, name: String) = safeFile(draftDir(context), name)
    fun cleanAbandoned(context: Context) {
        val cutoff = System.currentTimeMillis() - 48L*60*60*1000
        listOf(captureDir(context),draftDir(context)).forEach { dir -> dir.listFiles()?.filter { it.isFile && it.lastModified() < cutoff }?.forEach { it.delete() } }
    }
    fun newCapture(context: Context): File = File(captureDir(context), "${UUID.randomUUID()}.jpg").apply { check(createNewFile()) }
    fun readBounded(stream: InputStream, limit: Int): ByteArray = readPhotoBytes(stream, limit)
    fun prepare(context: Context, uri: Uri?, capture: File?): PreparedPhoto {
        val bytes = if (capture != null) readBounded(capture.inputStream(), CAPTURE_LIMIT)
            else {
                if (uri == null || uri.scheme != "content") throw PhotoProblem("Choose a photo from the device.")
                val stream = context.contentResolver.openInputStream(uri) ?: throw PhotoProblem("The selected photo is unavailable.")
                readBounded(stream, CAPTURE_LIMIT)
            }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        if (bounds.outMimeType !in setOf("image/jpeg","image/png","image/webp")) throw PhotoProblem("Choose a JPEG, PNG or WebP photo.")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong()*bounds.outHeight > MAX_SOURCE_PIXELS) throw PhotoProblem("Photo dimensions are invalid or too large.")
        var sample = 1
        while (maxOf(bounds.outWidth,bounds.outHeight) / sample > MAX_DIMENSION) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply { inSampleSize=sample })
            ?: throw PhotoProblem("The selected photo could not be decoded.")
        var oriented = bitmap
        try {
            // Re-encode all images, stripping metadata such as embedded EXIF GPS.
            val orientation = runCatching { ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL) }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
            val matrix = Matrix()
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f,1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f,-1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f,1f) }
                ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(-90f); matrix.postScale(-1f,1f) }
                ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            }
            if (!matrix.isIdentity) oriented = Bitmap.createBitmap(bitmap,0,0,bitmap.width,bitmap.height,matrix,true)
            val output = ByteArrayOutputStream()
            var encoded: ByteArray? = null
            for (quality in listOf(90,80,70,60,50,40)) {
                output.reset()
                if (!oriented.compress(Bitmap.CompressFormat.JPEG,quality,output)) throw PhotoProblem("Unable to prepare this photo.")
                if (output.size() in 1..LandmarkApi.IMAGE_LIMIT) { encoded=output.toByteArray(); break }
            }
            val data = encoded ?: throw PhotoProblem("Unable to prepare a photo under 2 MB. Choose a smaller one.")
            val file = File(draftDir(context),"${UUID.randomUUID()}.jpg")
            try { file.writeBytes(data); return PreparedPhoto(file,"image/jpeg") }
            catch (e: Exception) { file.delete(); throw e }
        } finally {
            if (oriented !== bitmap) oriented.recycle()
            bitmap.recycle()
        }
    }
}

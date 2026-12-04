package com.cse489.smartlandmarks

import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.abs

internal class PhotoProblem(message: String) : Exception(message)
internal fun readPhotoBytes(stream: InputStream, limit: Int): ByteArray = stream.use { input ->
    require(limit > 0)
    val out = ByteArrayOutputStream(); val buffer = ByteArray(8192)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        if (n == 0) {
            val next = input.read(); if (next < 0) break
            if (out.size() == limit) throw PhotoProblem("Photo exceeds the supported size. Choose a smaller photo.")
            out.write(next)
        } else {
            if (n > limit - out.size()) throw PhotoProblem("Photo exceeds the supported size. Choose a smaller photo.")
            out.write(buffer,0,n)
        }
    }
    out.toByteArray().also { if (it.isEmpty()) throw PhotoProblem("The photo is empty.") }
}

internal enum class ScoreBand { LOW, MEDIUM, HIGH }
internal fun relativeScoreBand(score: Double, minimum: Double, maximum: Double): ScoreBand {
    require(score.isFinite() && minimum.isFinite() && maximum.isFinite() && minimum <= score && score <= maximum)
    if (minimum == maximum) return ScoreBand.MEDIUM
    val span = maximum - minimum
    val ratio = if (span.isFinite()) (score - minimum) / span else {
        val scale = maxOf(abs(minimum),abs(maximum))
        (score/scale - minimum/scale) / (maximum/scale - minimum/scale)
    }
    return when { ratio <= 1.0/3.0 -> ScoreBand.LOW; ratio <= 2.0/3.0 -> ScoreBand.MEDIUM; else -> ScoreBand.HIGH }
}

/** Conservative classification of failures of the initial, non-idempotent visit POST. */
internal fun initialVisitFailureState(requestDefinitelyNotSent: Boolean = false, responseCode: Int? = null): String = when {
    requestDefinitelyNotSent || responseCode == 403 -> "queued"
    responseCode == 400 || responseCode == 404 -> "failed"
    else -> "uncertain"
}

/** A valid snapshot may contain inactive records and malformed active records. */
internal data class LandmarkSnapshot<T>(val items: List<T>, val skipped: Int)
internal class InvalidLandmarkRow : Exception()

/** null means inactive; InvalidLandmarkRow means unusable. Never invent values. */
internal fun <T> collectLandmarkSnapshot(count: Int, idOf: (T) -> Long, read: (Int) -> T?): LandmarkSnapshot<T> {
    require(count >= 0)
    val items = mutableListOf<T>()
    val ids = mutableSetOf<Long>()
    var skipped = 0
    for (index in 0 until count) {
        val item = try { read(index) } catch (_: InvalidLandmarkRow) { skipped++; continue }
        if (item != null) {
            // Ambiguous duplicate identities invalidate the snapshot; do not choose arbitrarily.
            require(ids.add(idOf(item)))
            items.add(item)
        }
    }
    // A real empty or all-inactive snapshot is valid; an unusable snapshot is not.
    require(items.isNotEmpty() || skipped == 0)
    return LandmarkSnapshot(items.toList(), skipped)
}

/** Preserve the precision of the returned Double rather than rounding every score to two decimals. */
internal fun formatServerScore(score: Double): String {
    require(score.isFinite())
    val decimal = java.math.BigDecimal.valueOf(score).stripTrailingZeros()
    val plain = decimal.toPlainString()
    return if (plain.length <= 24) plain else decimal.toString()
}

/** The documented image part is optional; a supplied photo must still be valid. */
internal fun validateOptionalPhoto(image: ByteArray?, mime: String?, limit: Int) {
    require(limit > 0 && (image == null) == (mime == null))
    if (image != null) require(image.isNotEmpty() && image.size <= limit && mime in listOf("image/jpeg", "image/png", "image/webp"))
}

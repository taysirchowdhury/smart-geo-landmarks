package com.cse489.smartlandmarks

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "landmarks")
data class Landmark(@PrimaryKey val id: Long, val title: String, val lat: Double, val lon: Double,
    val image: String?, val score: Double, val visitCount: Int, val avgDistance: Double?)

@Entity(tableName = "visits")
data class Visit(@PrimaryKey val localId: String, val landmarkId: Long, val landmarkTitle: String,
    val lat: Double, val lon: Double, val visitedAt: Long, val state: String = "queued",
    val jobId: Long? = null, val distance: Double? = null, val message: String? = null,
    val needsRefresh: Boolean = false)

@Entity(tableName = "deleted_landmarks")
data class DeletedLandmark(@PrimaryKey val id: Long, val title: String)

data class VisitJob(val id: Long, val status: String, val distance: Double?, val error: String?)

fun validCoordinates(lat: Double, lon: Double) = lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0

fun filterLandmarks(items: List<Landmark>, minimum: Double?, descending: Boolean): List<Landmark> {
    val filtered = items.filter { minimum == null || it.score >= minimum }
    return if (descending) filtered.sortedByDescending { it.score } else filtered.sortedBy { it.score }
}

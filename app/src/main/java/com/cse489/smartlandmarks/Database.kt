package com.cse489.smartlandmarks

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Dao
interface LandmarkDao {
    @Query("SELECT * FROM landmarks ORDER BY title") fun observe(): Flow<List<Landmark>>
    @Query("SELECT * FROM landmarks ORDER BY title") suspend fun all(): List<Landmark>
    @Query("DELETE FROM landmarks") suspend fun clear()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(items: List<Landmark>)
    @Query("DELETE FROM landmarks WHERE id = :id") suspend fun remove(id: Long)
    @Transaction suspend fun replace(items: List<Landmark>) { clear(); insert(items) }
}
@Dao
interface VisitDao {
    @Query("SELECT * FROM visits ORDER BY visitedAt DESC") fun observe(): Flow<List<Visit>>
    @Query("SELECT * FROM visits WHERE localId = :id") suspend fun get(id: String): Visit?
    @Query("SELECT * FROM visits WHERE state IN ('queued','submitting','pending') OR needsRefresh = 1") suspend fun unfinished(): List<Visit>
    @Query("SELECT EXISTS(SELECT 1 FROM visits WHERE landmarkId = :landmarkId AND state IN ('queued','submitting','pending'))") suspend fun hasActive(landmarkId: Long): Boolean
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insert(visit: Visit)
    @Update suspend fun update(visit: Visit)
}
@Dao
interface DeletedDao {
    @Query("SELECT * FROM deleted_landmarks ORDER BY title") fun observe(): Flow<List<DeletedLandmark>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(item: DeletedLandmark)
    @Query("DELETE FROM deleted_landmarks WHERE id = :id") suspend fun remove(id: Long)
}
@Database(entities = [Landmark::class, Visit::class, DeletedLandmark::class], version = 1, exportSchema = false)
abstract class LandmarkDatabase : RoomDatabase() {
    abstract fun landmarks(): LandmarkDao
    abstract fun visits(): VisitDao
    abstract fun deleted(): DeletedDao
    companion object {
        fun create(context: Context) = Room.databaseBuilder(context, LandmarkDatabase::class.java, "landmarks.db").build()
    }
}

package com.cse489.smartlandmarks

import android.app.Application
import android.content.Context
import androidx.room.withTransaction
import androidx.work.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.osmdroid.config.Configuration
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

class LandmarksApp : Application() {
    lateinit var repository: Repository
        private set
    override fun onCreate() {
        super.onCreate()
        val config = Configuration.getInstance()
        config.load(this, getSharedPreferences("map", MODE_PRIVATE))
        config.userAgentValue = "SmartLandmarks-CSE489/1.0 (https://github.com/taysirchowdhury)"
        config.osmdroidBasePath = File(filesDir, "osm").apply { mkdirs() }
        config.osmdroidTileCache = File(config.osmdroidBasePath, "tiles").apply { mkdirs() }
        PhotoFiles.cleanAbandoned(this)
        repository = Repository(this)
    }
}
internal sealed class LandmarkSyncState {
    object Idle : LandmarkSyncState()
    data class Fresh(val count: Int, val skipped: Int, val updatedAt: Long) : LandmarkSyncState()
    data class Failed(val message: String) : LandmarkSyncState()
}
class Repository(private val context: Context) {
    private val mutableSyncState = MutableStateFlow<LandmarkSyncState>(LandmarkSyncState.Idle)
    internal val syncState = mutableSyncState.asStateFlow()
    private val credentials = CredentialStore(context)
    val key: String get() = credentials.key
    val credentialUnavailable: Boolean get() = credentials.unavailable
    val authRejected: Boolean get() = credentials.rejected
    val hasIdentity: Boolean get() = key.isNotBlank() && !credentialUnavailable
    val canUseApi: Boolean get() = hasIdentity && !authRejected
    val db = LandmarkDatabase.create(context)
    val api = LandmarkApi({ key }) { credentials.markRejected(true) }
    private val lock = Mutex()
    /** Developer deployment only: consume an app-private, one-time provisioning file.
     * No credential entry UI, APK-embedded key or public Android component is required. */
    internal suspend fun provisionForDebugDeployment() = lock.withLock {
        if (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0) return@withLock
        val supplied = withContext(Dispatchers.IO) {
            val staged = File(context.noBackupFilesDir, "access.pending")
            if (!staged.isFile) return@withContext null
            try {
                check(staged.length() in 1L..1024L) { "Invalid deployment configuration" }
                staged.readText(Charsets.UTF_8).trim().also { value ->
                    check(value.isNotEmpty() && value.all { it.code in 33..126 }) { "Invalid deployment configuration" }
                }
            } finally {
                check(staged.delete()) { "Unable to consume deployment configuration" }
            }
        } ?: return@withLock
        // Do not replace an existing identity or silently reuse another student's records.
        check(!credentialUnavailable && (key.isBlank() || key == supplied)) { "Existing connection identity cannot be replaced" }
        if (key.isNotBlank()) return@withLock
        LandmarkApi({ supplied }).landmarks()
        withContext(Dispatchers.IO) { credentials.save(supplied) }
    }
    private fun requireConnectedIdentity() {
        if (!canUseApi) throw ApiFailure(403, "credential_required")
    }
    private val imageLock = Mutex()
    private val visitLock = Mutex()
    private val mutableImageRevision = MutableStateFlow(0L)
    val imageRevision = mutableImageRevision.asStateFlow()
    private val cacheBudget = 128_000_000L
    private val images = File(context.filesDir, "landmark-images").apply { mkdirs() }
    fun imageFile(item: Landmark): File? = item.image?.let { path ->
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
        File(images, "${item.id}-$digest").takeIf { it.isFile }
    }
    private fun destination(item: Landmark): File {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(item.image.orEmpty().toByteArray()).joinToString("") { "%02x".format(it) }
        return File(images, "${item.id}-$digest")
    }
    // Coalesce cache requests; photo downloads never delay or invalidate a metadata refresh.
    private val imageRequests = Channel<Unit>(Channel.CONFLATED)
    private val imageScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    init {
        imageScope.launch {
            for (request in imageRequests) {
                try { withTimeoutOrNull(60_000L) { cacheImages() } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { android.util.Log.w("LandmarkSync", "Image caching incomplete") }
            }
        }
    }
    private fun syncFailed(e: Exception) {
        mutableSyncState.value = LandmarkSyncState.Failed(friendlyError(e))
        // Never log the exception, request URL, key, or response contents.
        android.util.Log.w("LandmarkSync", "Metadata refresh failed: " + when (e) {
            is ApiFailure -> "HTTP ${e.code}"
            is ProtocolProblem -> "invalid response"
            is IOException -> "connection or I/O failure"
            else -> "local processing failure"
        })
    }
    private suspend fun refreshLocked(): LandmarkSnapshot<Landmark> {
        try {
            val snapshot = api.landmarks()
            credentials.markRejected(false)
            db.withTransaction {
                // A usable partial response replaces the active cache with verified rows only.
                db.landmarks().replace(snapshot.items)
                snapshot.items.forEach { db.deleted().remove(it.id) }
            }
            mutableSyncState.value = LandmarkSyncState.Fresh(snapshot.items.size, snapshot.skipped, System.currentTimeMillis())
            android.util.Log.i("LandmarkSync", "Metadata committed: ${snapshot.items.size} valid active, ${snapshot.skipped} unavailable")
            imageRequests.trySend(Unit)
            return snapshot
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { syncFailed(e); throw e }
    }
    private suspend fun cacheImages() = imageLock.withLock {
        withContext(Dispatchers.IO) {
            val current = db.landmarks().all()
            // Preserve cached images for active landmarks; remove obsolete paths and interrupted downloads.
            val keep = current.map { destination(it).name }.toSet()
            images.listFiles()?.filter { it.isFile && it.name !in keep }?.forEach { it.delete() }
            var total = images.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
            if (total > cacheBudget) {
                for (file in images.listFiles()?.filter { it.isFile }?.sortedBy { it.lastModified() }.orEmpty()) {
                    if (total <= cacheBudget) break
                    val bytes = file.length(); if (file.delete()) total -= bytes
                }
            }
            for (batch in current.filter { it.image != null && imageFile(it) == null }.chunked(3)) {
                if (total >= cacheBudget) break
                // Each response is separately bounded. Limit concurrency and total cache size.
                coroutineScope { batch.map { item -> async {
                    val url = LandmarkApi.imageUrl(item.image) ?: return@async
                    try { api.downloadImage(url, destination(item)) } catch (e: CancellationException) { throw e } catch (_: IOException) { }
                } }.awaitAll() }
                for (item in batch) {
                    val file = imageFile(item) ?: continue
                    if (total + file.length() > cacheBudget) file.delete() else total += file.length()
                }
                mutableImageRevision.value += 1
            }
        }
    }
    suspend fun refresh(): Int {
        try { provisionForDebugDeployment() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { syncFailed(e); throw e }
        return lock.withLock { refreshLocked().skipped }
    }
    /** Refresh real server values, and report whether the visited landmark is in the usable snapshot. */
    suspend fun refreshScores(landmarkId: Long): Boolean = lock.withLock {
        refreshLocked().items.any { it.id == landmarkId }
    }
    suspend fun revalidateIdentity(): Boolean = lock.withLock {
        if (!hasIdentity) return@withLock false
        if (authRejected) refreshLocked()
        canUseApi
    }
    suspend fun create(title: String, lat: Double, lon: Double, bytes: ByteArray?, mime: String?) = lock.withLock { requireConnectedIdentity(); api.create(title, lat, lon, bytes, mime) }
    suspend fun delete(item: Landmark) = lock.withLock {
        requireConnectedIdentity()
        api.changeActive(item.id, false)
        db.withTransaction { db.deleted().insert(DeletedLandmark(item.id, item.title)); db.landmarks().remove(item.id) }
    }
    suspend fun restore(item: DeletedLandmark) = lock.withLock {
        requireConnectedIdentity()
        api.changeActive(item.id, true)
        db.deleted().remove(item.id)
    }
    suspend fun queueVisit(item: Landmark, lat: Double, lon: Double) = visitLock.withLock {
        check(hasIdentity) { "Connection unavailable" }
        require(validCoordinates(lat, lon))
        val visit = Visit(UUID.randomUUID().toString(), item.id, item.title, lat, lon, System.currentTimeMillis())
        db.withTransaction {
            if (db.visits().hasActive(item.id)) throw VisitAlreadyQueued()
            db.visits().insert(visit)
        }
        // Scheduling is short, but still recover from a process kill between commit and enqueue.
        withContext(NonCancellable) { schedule(visit.localId) }
    }
    fun schedule(id: String) {
        val request = OneTimeWorkRequestBuilder<VisitWorker>()
            .setInputData(workDataOf("visit" to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS).build()
        WorkManager.getInstance(context).enqueueUniqueWork("visit-$id", ExistingWorkPolicy.KEEP, request)
    }
    suspend fun recover() { if (hasIdentity) db.visits().unfinished().forEach { schedule(it.localId) } }
}
class VisitAlreadyQueued : IllegalStateException("Visit already in progress")

class VisitWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = (applicationContext as LandmarksApp).repository
        val id = inputData.getString("visit") ?: return Result.failure()
        val dao = repo.db.visits()
        var visit = dao.get(id) ?: return Result.success()
        suspend fun persist(value: Visit) { withContext(NonCancellable) { dao.update(value); visit = value } }
        // A process interruption during the initial POST means its outcome is unknown.
        // Never submit it again automatically unless the server explicitly rejected it.
        if (visit.state == "submitting") {
            persist(visit.copy(state = initialVisitFailureState(), message = "Visit could not be confirmed. Check your activity before recording another."))
            return Result.success()
        }
        if (visit.state in listOf("failed", "uncertain")) return Result.success()
        try {
            if (!repo.revalidateIdentity()) return Result.retry()
            if (visit.state == "queued") {
                persist(visit.copy(state = "submitting"))
                val job = repo.api.visit(visit)
                if (job.status != "pending" || job.id <= 0) throw IOException("Unexpected visit response")
                persist(visit.copy(state = "pending", jobId = job.id, message = null))
            }
            if (visit.state == "pending") {
                val jobId = visit.jobId ?: throw IOException("Missing job identifier")
                repeat(5) {
                    if (visit.state == "pending") {
                        val job = repo.api.job(jobId)
                        if (job.id != jobId) throw IOException("Unexpected job identifier")
                        when (job.status) {
                            "pending" -> delay(2000)
                            "done" -> {
                                val distance = job.distance?.takeIf { it >= 0 } ?: throw IOException("Missing distance")
                                persist(visit.copy(state = "done", distance = distance, needsRefresh = true, message = null))
                            }
                            "failed" -> persist(visit.copy(state = "failed", message = "Unable to record this visit."))
                            else -> throw IOException("Unknown job status")
                        }
                    }
                }
                if (visit.state == "pending") return Result.retry()
            }
            if (visit.needsRefresh) {
                val landmarkAvailable = repo.refreshScores(visit.landmarkId)
                // A valid response can omit a deleted or incomplete landmark. Do not claim its score was retrieved.
                // A network or protocol failure above leaves needsRefresh true for WorkManager retry.
                persist(visit.copy(needsRefresh = false, message = if (landmarkAvailable) null else "Landmark score unavailable in latest data."))
            }
            return Result.success()
        } catch (e: CancellationException) { throw e }
        catch (e: ApiFailure) {
            if (e.code == 403) {
                if (visit.state == "submitting") persist(visit.copy(state = initialVisitFailureState(responseCode = 403)))
                return Result.retry()
            }
            if (e.code in listOf(400,404) && visit.state in listOf("submitting","pending")) {
                persist(visit.copy(state = if (visit.state == "submitting") initialVisitFailureState(responseCode = e.code) else "failed", message = friendlyError(e)))
                return Result.success()
            }
            if (visit.state == "submitting") {
                persist(visit.copy(state = initialVisitFailureState(), message = "Visit could not be confirmed. Check your activity before recording another."))
                return Result.success()
            }
            return Result.retry()
        } catch (_: RequestNotSent) {
            if (visit.state == "submitting") persist(visit.copy(state = initialVisitFailureState(requestDefinitelyNotSent = true)))
            return Result.retry()
        } catch (_: Exception) {
            if (visit.state == "submitting") {
                persist(visit.copy(state = initialVisitFailureState(), message = "Visit could not be confirmed. Check your activity before recording another."))
                return Result.success()
            }
            if (visit.state == "pending" && runAttemptCount >= 4) persist(visit.copy(message = "Still waiting for visit confirmation. Retrying automatically."))
            return Result.retry()
        }
    }
}
fun friendlyError(e: Throwable): String = when (e) {
    is ApiFailure -> when (e.code) {
        403 -> "Access could not be verified. Please contact support."
        404 -> "This landmark or visit is no longer available."
        400 -> "Unable to complete the request. Check the entered information."
        else -> "Service temporarily unavailable. Please try again."
    }
    is ProtocolProblem -> "Received an unexpected response. Please refresh and try again."
    is VisitAlreadyQueued -> "A visit to this landmark is already in progress."
    is IOException -> "Could not connect. Check your internet connection and try again."
    else -> "Unable to complete the operation. Please try again."
}

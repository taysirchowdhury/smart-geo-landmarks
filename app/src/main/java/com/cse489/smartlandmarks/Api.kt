package com.cse489.smartlandmarks

import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class ApiFailure(val code: Int, val detail: String) : IOException("HTTP $code: $detail")
class RequestNotSent : IOException("Connection failed before request headers")
class ProtocolProblem : IOException("Invalid service response")
private class RequestProgress { @Volatile var headersStarted = false }
class LandmarkApi(private val key: () -> String, private val onRejected: () -> Unit = {}) {
    companion object {
        const val BASE = "https://labs.anontech.info/cse489/exm3/"
        const val IMAGE_LIMIT = 2_000_000
        fun imageUrl(path: String?): HttpUrl? = path?.takeIf { it.isNotBlank() }?.let {
            BASE.toHttpUrl().resolve(it)?.takeIf { url ->
                val base = BASE.toHttpUrl()
                url.isHttps && url.host == base.host && url.port == base.port &&
                    url.username.isEmpty() && url.password.isEmpty() &&
                    url.encodedPath.startsWith(base.encodedPath + "uploads/") && url.query == null
            }
        }
    }
    private val client = OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS).writeTimeout(20, TimeUnit.SECONDS)
        .callTimeout(40, TimeUnit.SECONDS).retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false)
        .eventListenerFactory { call ->
            val progress = call.request().tag(RequestProgress::class.java)
            object : EventListener() {
                override fun requestHeadersStart(call: Call) { progress?.headersStarted = true }
            }
        }.build()
    private fun endpoint(action: String, job: Long? = null): HttpUrl = (BASE + "api.php").toHttpUrl().newBuilder()
        .addQueryParameter("action", action).addQueryParameter("key", key()).apply {
            job?.let { addQueryParameter("job_id", it.toString()) }
        }.build()
    private suspend fun request(action: String, body: RequestBody? = null, job: Long? = null): String = withContext(Dispatchers.IO) {
        if (key().isBlank()) throw ApiFailure(403, "credential_required")
        val progress = RequestProgress()
        val builder = Request.Builder().url(endpoint(action, job)).tag(RequestProgress::class.java,progress).header("Accept", "application/json")
            .header("Cache-Control", "no-cache, no-store")
        // Do not let OkHttp replay a state-changing request during follow-up handling.
        if (body != null) builder.post(object : RequestBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun isOneShot() = true
            override fun writeTo(sink: okio.BufferedSink) = body.writeTo(sink)
        })
        try { client.newCall(builder.build()).execute().use { response ->
            if (response.code == 403) onRejected()
            if (!response.isSuccessful) throw ApiFailure(response.code, "request_failed")
            val responseBody = response.body ?: throw IOException("Empty API response")
            if (responseBody.contentType()?.subtype != "json") throw ProtocolProblem()
            // Bound the response size; do not print raw server responses or credential-bearing URLs.
            val limit = 8_000_000L
            val source = responseBody.source()
            if (source.request(limit + 1)) throw IOException("API response too large")
            source.readUtf8()
        } } catch (e: IOException) {
            // Only a failure before request headers start is definitely not sent.
            if (action == "visit_landmark" && e !is ApiFailure && !progress.headersStarted) throw RequestNotSent()
            throw e
        }
    }
    internal suspend fun landmarks(): LandmarkSnapshot<Landmark> {
        val raw = request("get_landmarks")
        try {
            val array = JSONArray(raw)
            return collectLandmarkSnapshot(array.length(), { it: Landmark -> it.id }) { index ->
                try {
                    val o = array.getJSONObject(index)
                    if (o.optInt("is_active", 1) == 0) null else {
                        // Android JSONObject.getString may coerce JSON null to the text "null".
                        val title = o.opt("title") as? String ?: throw InvalidLandmarkRow()
                        val lat = o.getDouble("lat"); val lon = o.getDouble("lon"); val score = o.getDouble("score")
                        val id = o.getLong("id"); val visits = o.getInt("visit_count")
                        require(validCoordinates(lat, lon) && score.isFinite() && id > 0 && title.isNotBlank() && visits >= 0)
                        Landmark(id, title, lat, lon, o.optionalText("image"), score, visits, o.optionalNumber("avg_distance"))
                    }
                } catch (_: org.json.JSONException) { throw InvalidLandmarkRow() }
                  catch (_: IllegalArgumentException) { throw InvalidLandmarkRow() }
            }
        } catch (_: org.json.JSONException) { throw ProtocolProblem() }
          catch (_: IllegalArgumentException) { throw ProtocolProblem() }
    }
    suspend fun visit(v: Visit): VisitJob {
        val json = JSONObject().put("landmark_id", v.landmarkId).put("user_lat", v.lat).put("user_lon", v.lon)
        return parseJob(JSONObject(request("visit_landmark", json.toString().toRequestBody("application/json".toMediaType()))))
    }
    suspend fun job(id: Long): VisitJob = parseJob(JSONObject(request("get_job_status", job = id)))
    suspend fun create(title: String, lat: Double, lon: Double, image: ByteArray?, mime: String?): Long {
        require(title.isNotBlank() && validCoordinates(lat, lon))
        validateOptionalPhoto(image, mime, IMAGE_LIMIT)
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("title", title)
            .addFormDataPart("lat", lat.toString()).addFormDataPart("lon", lon.toString())
        if (image != null && mime != null) {
            val extension = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
            body.addFormDataPart("image", "landmark.$extension", image.toRequestBody(mime.toMediaType()))
        }
        return JSONObject(request("create_landmark", body.build())).getLong("id").also { require(it > 0) }
    }
    suspend fun changeActive(id: Long, restore: Boolean) {
        val action = if (restore) "restore_landmark" else "delete_landmark"
        val expected = if (restore) "restored" else "deleted"
        val result = JSONObject(request(action, FormBody.Builder().add("id", id.toString()).build()))
        require(result.getString("status") == expected) { "Unexpected server response" }
    }
    private fun parseJob(o: JSONObject): VisitJob = VisitJob(o.getLong("job_id"), o.getString("status"), o.optionalNumber("distance"), o.optionalText("error"))
    private fun JSONObject.optionalText(name: String) = if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() }
    private fun JSONObject.optionalNumber(name: String) = if (isNull(name)) null else getDouble(name).takeIf { it.isFinite() }
    suspend fun downloadImage(url: HttpUrl, target: java.io.File) = withContext(Dispatchers.IO) {
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Image unavailable")
            val body = response.body ?: throw IOException("Empty image")
            if (body.contentType()?.type != "image") throw IOException("Unexpected image type")
            val tmp = java.io.File(target.parentFile, target.name + ".tmp")
            try {
                body.byteStream().use { input -> tmp.outputStream().use { out ->
                    val buf = ByteArray(8192); var total = 0
                    while (true) { val n = input.read(buf); if (n < 0) break; total += n; if (total > 10_000_000) throw IOException("Image too large"); out.write(buf, 0, n) }
                } }
                val options = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds=true }
                android.graphics.BitmapFactory.decodeFile(tmp.absolutePath, options)
                if (options.outMimeType !in setOf("image/jpeg","image/png","image/webp") || options.outWidth <= 0 || options.outHeight <= 0 || options.outWidth.toLong()*options.outHeight > 64_000_000L) throw IOException("Invalid image")
                if (!tmp.renameTo(target)) throw IOException("Cannot cache image")
            } finally { tmp.delete() }
        }
    }
}

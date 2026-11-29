package com.dd3boh.outertune.utils

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * One track returned by a YouTube search. Kept in memory only — online results
 * are never inserted into the local Room library.
 */
data class OnlineTrack(
    val id: String,
    val title: String,
    val artist: String,
    val duration: Int,
    val thumbnailUrl: String?,
)

data class ResolvedStream(
    val url: String,
    val headers: Map<String, String>,
    val expiresAt: Long,
)

/**
 * Talks to YouTube directly from the user's device.
 *
 * Every request (search and stream resolution) leaves the phone on the user's
 * own connection, so YouTube never sees a datacenter IP. Stream URLs are
 * short-lived; they are cached briefly and discarded on HTTP 403.
 */
object AudioResolver {
    private const val WEB_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
    private const val ANDROID_KEY = "AIzaSyC9XL3ZjWddXya6X74dJoCTL-WEYDFNXK"
    private const val CACHE_SAFETY_MS = 60_000L
    private const val JSON_MEDIA_TYPE = "application/json; charset=utf-8"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    private val streamCache = ConcurrentHashMap<String, ResolvedStream>()

    private data class Client(
        val name: String,
        val version: String,
        val id: Int,
        val key: String,
        val userAgent: String,
        val extra: JSONObject.() -> Unit,
    )

    // VISIONOS first: its streams need no cipher, no n-transform and no PO token,
    // and it is exempt from the GVS token requirement that breaks ANDROID_VR/IOS.
    private val clients = listOf(
        Client(
            name = "VISIONOS",
            version = "1.02",
            id = 101,
            key = WEB_KEY,
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            extra = {
                put("deviceMake", "Apple")
                put("deviceModel", "RealityDevice17,1")
                put("osName", "visionOS")
                put("osVersion", "26.5.23O471")
                put("userAgent", "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15")
            },
        ),
        Client(
            name = "ANDROID",
            version = "20.10.38",
            id = 3,
            key = ANDROID_KEY,
            userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 15; en_US) gzip",
            extra = {
                put("androidSdkVersion", 35)
                put("osName", "Android")
                put("osVersion", "15")
            },
        ),
        Client(
            name = "TVHTML5",
            version = "7.20250316.18.00",
            id = 7,
            key = WEB_KEY,
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            extra = {},
        ),
        Client(
            name = "WEB",
            version = "2.20250312.01.00",
            id = 1,
            key = WEB_KEY,
            userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Safari/537.36",
            extra = {},
        ),
    )

    suspend fun search(query: String): List<OnlineTrack> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()

        // Search works best with the regular WEB client context.
        val client = clients.last()
        val body = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", clientContext(client))
            })
            put("query", query)
            put("searchType", "VIDEO")
        }

        val root = post("https://www.youtube.com/youtubei/v1/search?key=${client.key}&prettyPrint=false", body.toString(), client)
        val renderers = ArrayList<JSONObject>()
        collectVideoRenderers(root, renderers)

        renderers.mapNotNull { renderer ->
            val id = renderer.optString("videoId").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val title = renderer.optJSONObject("title")
                ?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
                .ifBlank { id }
            val channel = renderer.optJSONObject("ownerText")
                ?.optJSONArray("runs")?.optJSONObject(0)?.optString("text").orEmpty()
            val duration = parseDuration(
                renderer.optJSONObject("lengthText")?.optString("simpleText").orEmpty()
            )
            val thumbnails = renderer.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            val thumb = if (thumbnails != null && thumbnails.length() > 0) {
                thumbnails.optJSONObject(thumbnails.length() - 1)?.optString("url")
            } else null

            OnlineTrack(
                id = id,
                title = title,
                artist = channel.ifBlank { "YouTube" },
                duration = duration,
                thumbnailUrl = thumb?.takeIf { it.isNotBlank() },
            )
        }.distinctBy { it.id }
    }

    /**
     * Tries each client until one returns a playable, direct audio URL.
     * Returns a fresh result or throws if all clients fail.
     */
    suspend fun resolve(videoId: String): ResolvedStream = withContext(Dispatchers.IO) {
        getCached(videoId)?.let { return@withContext it }

        var lastError: Exception? = null
        for (client in clients) {
            try {
                val body = JSONObject().apply {
                    put("context", JSONObject().apply {
                        put("client", clientContext(client))
                    })
                    put("videoId", videoId)
                    put("contentCheckOk", true)
                    put("racyCheckOk", true)
                }
                val root = post(
                    "https://www.youtube.com/youtubei/v1/player?key=${client.key}&prettyPrint=false",
                    body.toString(),
                    client,
                )

                val status = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
                if (status.isNotEmpty() && status != "OK") {
                    lastError = IllegalStateException("Playability: $status")
                    continue
                }

                val streaming = root.optJSONObject("streamingData") ?: run {
                    lastError = IllegalStateException("No streamingData")
                    continue
                }

                val formats = ArrayList<JSONObject>()
                streaming.optJSONArray("formats")?.let { formats.addAll(it.asObjects()) }
                streaming.optJSONArray("adaptiveFormats")?.let { formats.addAll(it.asObjects()) }

                val audio = formats
                    .filter { it.optString("mimeType").startsWith("audio/") }
                    .filter { it.optString("url").isNotBlank() }
                    .maxByOrNull { it.optLong("bitrate", 0L) }
                    ?: formats.firstOrNull { it.optString("url").isNotBlank() }
                    ?: run {
                        lastError = IllegalStateException("No direct stream URL (cipher required)")
                        continue
                    }

                val resolved = ResolvedStream(
                    url = audio.getString("url"),
                    headers = mapOf(
                        "User-Agent" to client.userAgent,
                        "Referer" to "https://www.youtube.com/",
                        "Origin" to "https://www.youtube.com",
                    ),
                    // Signed URLs expire quickly; keep this short and re-resolve on 403.
                    expiresAt = System.currentTimeMillis() + 10 * 60 * 1000L,
                )
                streamCache[videoId] = resolved
                return@withContext resolved
            } catch (e: Exception) {
                lastError = e
            }
        }

        throw IllegalStateException(
            "Could not resolve stream: ${lastError?.message ?: "unknown error"}",
            lastError,
        )
    }

    fun getCached(videoId: String): ResolvedStream? {
        val stream = streamCache[videoId] ?: return null
        return if (System.currentTimeMillis() < stream.expiresAt - CACHE_SAFETY_MS) {
            stream
        } else {
            streamCache.remove(videoId)
            null
        }
    }

    /** Called on HTTP 403 so the next attempt re-resolves instead of reusing a dead URL. */
    fun invalidate(videoId: String) {
        streamCache.remove(videoId)
    }

    private fun clientContext(client: Client) = JSONObject().apply {
        put("clientName", client.name)
        put("clientVersion", client.version)
        put("hl", "en")
        put("gl", "US")
        client.extra(this)
    }

    private fun post(url: String, body: String, client: Client): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header("Content-Type", JSON_MEDIA_TYPE)
            .header("User-Agent", client.userAgent)
            .header("Referer", "https://www.youtube.com/")
            .header("Origin", "https://www.youtube.com")
            .header("X-YouTube-Client-Name", client.id.toString())
            .header("X-YouTube-Client-Version", client.version)
            .post(body.toRequestBody(JSON_MEDIA_TYPE.toMediaType()))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val responseBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}: ${responseBody.take(200)}")
            }
            return JSONObject(responseBody)
        }
    }

    private fun JSONArray.asObjects(): List<JSONObject> =
        (0 until length()).mapNotNull { optJSONObject(it) }

    private fun collectVideoRenderers(node: Any, out: MutableList<JSONObject>) {
        when (node) {
            is JSONObject -> {
                if (node.has("videoRenderer")) {
                    node.optJSONObject("videoRenderer")?.let { out.add(it) }
                    return
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectVideoRenderers(node.opt(keys.next()), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until length()) {
                    collectVideoRenderers(opt(i), out)
                }
            }
        }
    }

    private fun parseDuration(text: String): Int {
        if (text.isBlank()) return -1
        val parts = text.split(":").mapNotNull { it.toIntOrNull() }
        return when (parts.size) {
            2 -> parts[0] * 60 + parts[1]
            3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
            else -> -1
        }
    }
}

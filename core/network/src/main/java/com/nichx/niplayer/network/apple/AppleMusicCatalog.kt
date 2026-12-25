package com.nichx.niplayer.network.apple

import android.content.Context
import android.content.SharedPreferences
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URLEncoder
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.min

/**
 * Apple Music 动态封面候选。
 *
 * @property id 稳定唯一 ID（`apple:{storefront}:{albumId}`）
 * @property albumId Apple Music 专辑 ID
 * @property storefront 地区代码（us / jp / cn 等）
 * @property title 专辑名
 * @property artist 艺人
 * @property artworkUrl 方形静态封面（可作加载中与失败兜底）
 * @property motionUrl 方形动态封面 HLS 地址（已校验为 Apple CDN 的 .m3u8）
 */
data class AppleMotionCandidate(
    val id: String,
    val albumId: String,
    val storefront: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
    val motionUrl: String,
)

internal data class AppleAlbumCandidate(
    val albumId: String,
    val storefront: String,
    val title: String,
    val artist: String,
    val artworkUrl: String,
)

/**
 * Apple Music 公开目录客户端：发现公开 Web developerToken、按专辑搜索并解析 `editorialVideo` 方形 HLS。
 *
 * 实现参考 `asukua/salt-motion`（Apache-2.0）的 token 发现、目录匹配与 HLS 校验思路，
 * 适配 Android/OkHttp + Moshi；仅读取公开接口，不使用/不存储用户账号凭据。
 */
@Singleton
class AppleMusicCatalog @Inject constructor(
    okHttpClient: OkHttpClient,
    @ApplicationContext context: Context,
) {

    private val moshi: Moshi = Moshi.Builder().build()
    private val client: OkHttpClient = okHttpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val token = WebToken(
        context.applicationContext.getSharedPreferences(TOKEN_PREFS_NAME, Context.MODE_PRIVATE),
    )
    private val searchCache = ConcurrentHashMap<String, CachedSearch>()

    /**
     * 按关键词搜索带动态封面的 Apple Music 专辑。
     *
     * 按 [regions] 顺序尝试地区；一旦某地区返回候选就停止跨区（交互式搜索响应优先）。
     */
    suspend fun searchMotionCovers(
        keyword: String,
        regions: List<String> = DEFAULT_REGIONS,
    ): List<AppleMotionCandidate> = withContext(Dispatchers.IO) {
        val query = keyword.trim()
        if (query.isEmpty()) return@withContext emptyList()
        val validRegions = regions.map { it.lowercase(Locale.ROOT).trim() }
            .filter { it.matches(REGION_REGEX) }
            .distinct()
            .take(3)
        if (validRegions.isEmpty()) return@withContext emptyList()
        val cacheKey = "${query.lowercase(Locale.ROOT)}|${validRegions.joinToString(",")}"
        synchronized(searchCache) {
            searchCache[cacheKey]?.takeIf { System.currentTimeMillis() - it.timestampMs < SEARCH_CACHE_TTL_MS }
                ?.let { return@withContext it.candidates }
        }
        val albums = LinkedHashMap<String, AppleAlbumCandidate>()
        for (region in validRegions) {
            val term = URLEncoder.encode(query, Charsets.UTF_8.name())
            val url = "https://amp-api.music.apple.com/v1/catalog/$region/search" +
                "?term=$term&types=albums&limit=8&platform=web"
            val response = authorizedGet(url, region) ?: continue
            if (response.status != 200) continue
            val parsed = AppleMusicParser.parseSearchAlbums(moshi, response.body, region)
            parsed.forEach { albums.putIfAbsent(it.albumId, it) }
            if (albums.isNotEmpty()) break
        }
        if (albums.isEmpty()) {
            cacheSearch(cacheKey, emptyList())
            return@withContext emptyList()
        }
        val resolved = coroutineScope {
            albums.values.take(MAX_MOTION_CANDIDATES).map { album ->
                async {
                    try {
                        fetchMotionCandidate(album)
                    } catch (_: Throwable) {
                        null
                    }
                }
            }.awaitAll().filterNotNull()
        }
        cacheSearch(cacheKey, resolved)
        resolved
    }

    private fun cacheSearch(key: String, candidates: List<AppleMotionCandidate>) {
        synchronized(searchCache) {
            if (searchCache.size >= MAX_SEARCH_CACHE) {
                searchCache.entries.minByOrNull { it.value.timestampMs }?.let { searchCache.remove(it.key) }
            }
            searchCache[key] = CachedSearch(candidates, System.currentTimeMillis())
        }
    }

    private fun fetchMotionCandidate(album: AppleAlbumCandidate): AppleMotionCandidate? {
        val url = "https://amp-api.music.apple.com/v1/catalog/${album.storefront}/albums/${album.albumId}" +
            "?extend=editorialVideo&platform=web"
        val response = authorizedGet(url, album.storefront) ?: return null
        if (response.status != 200) return null
        val motionUrl = AppleMusicParser.parseAlbumMotion(moshi, response.body, album.albumId) ?: return null
        return AppleMotionCandidate(
            id = "apple:${album.storefront}:${album.albumId}",
            albumId = album.albumId,
            storefront = album.storefront,
            title = album.title,
            artist = album.artist,
            artworkUrl = album.artworkUrl,
            motionUrl = motionUrl,
        )
    }

    private fun authorizedGet(url: String, region: String): AppleResponse? {
        if (!AppleMusicParser.allowedAppleUrl(url)) return null
        var bearer = token.get(region) ?: return null
        var response = executeGet(url, bearer) ?: return null
        if (response.status == 401 || response.status == 403) {
            token.invalidate(bearer)
            bearer = token.get(region) ?: return null
            response = executeGet(url, bearer) ?: return null
        }
        return response
    }

    private fun executeGet(url: String, bearer: String?): AppleResponse? {
        var target = url
        repeat(4) {
            if (!AppleMusicParser.allowedAppleUrl(target)) return null
            val builder = Request.Builder()
                .url(target)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", "https://music.apple.com")
                .header("Referer", "https://music.apple.com/")
            if (bearer != null) {
                builder.header("Authorization", "Bearer $bearer")
            }
            val call = client.newCall(builder.build())
            try {
                call.execute().use { response ->
                    if (bearer == null && response.code in REDIRECT_CODES) {
                        val location = response.header("Location") ?: return null
                        target = URI(target).resolve(location).toString()
                        return@use
                    }
                    val limit = if (bearer != null) MAX_API_BODY_BYTES else MAX_WEB_BODY_BYTES
                    val body = if (response.isSuccessful) {
                        response.body?.let { readLimited(it, limit) }?.toString(Charsets.UTF_8).orEmpty()
                    } else {
                        ""
                    }
                    return AppleResponse(response.code, body)
                }
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    private fun readLimited(body: okhttp3.ResponseBody, limit: Int): ByteArray? {
        val declared = body.contentLength()
        if (declared > limit) return null
        val input = body.byteStream()
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16_384)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private inner class WebToken(private val prefs: SharedPreferences) {
        private var value: String? = null
        private var expiresAt: Long = 0L
        private var forceRefresh = false
        private var failureCount = 0
        private val retryAfter = mutableMapOf<String, Long>()

        @Synchronized
        fun get(region: String): String? {
            val now = System.currentTimeMillis()
            // 内存有效：直接复用
            value?.takeIf { expiresAt > now }?.let { return it }
            // 进程重启后从磁盘恢复未过期 token，避免每次启动重新抓网页
            if (!forceRefresh) {
                val saved = prefs.getString(KEY_TOKEN, null)
                val savedExp = prefs.getLong(KEY_EXPIRES_AT, 0L)
                if (!saved.isNullOrBlank() && savedExp > now) {
                    value = saved
                    expiresAt = savedExp
                    return saved
                }
            }
            value = null
            if (now < (retryAfter[region] ?: 0L)) return null
            val discoveryUrl = if (forceRefresh) {
                "https://music.apple.com/$region/new?l=en-US&refresh=$now"
            } else {
                "https://music.apple.com/$region/new?l=en-US"
            }
            val html = executeGet(discoveryUrl, null)?.takeIf { it.status == 200 }?.body
            if (html == null) {
                scheduleRetry(region, now)
                return null
            }
            val bundleUrl = AppleMusicParser.findIndexBundleUrl(html)
            if (bundleUrl == null) {
                // 网页结构变化：不立即狂刷，按指数退避稍后重试，本次静默降级
                scheduleRetry(region, now)
                return null
            }
            val bundle = executeGet(bundleUrl, null)?.takeIf { it.status == 200 }?.body
            val discovered = bundle?.let { AppleMusicParser.findDeveloperToken(it, now) }
            if (discovered == null) {
                scheduleRetry(region, now)
                return null
            }
            val exp = AppleMusicParser.jwtExpiryMillis(discovered) ?: run {
                scheduleRetry(region, now)
                return null
            }
            val until = exp - 60_000L
            if (until <= now) {
                scheduleRetry(region, now)
                return null
            }
            value = discovered
            expiresAt = until
            forceRefresh = false
            failureCount = 0
            retryAfter.clear()
            prefs.edit()
                .putString(KEY_TOKEN, discovered)
                .putLong(KEY_EXPIRES_AT, until)
                .apply()
            return discovered
        }

        private fun scheduleRetry(region: String, now: Long) {
            failureCount++
            val shift = (failureCount - 1).coerceAtMost(5)
            val delayMs = (60_000L shl shift).coerceAtMost(MAX_TOKEN_RETRY_DELAY_MS)
            retryAfter[region] = now + delayMs
        }

        @Synchronized
        fun invalidate(tokenValue: String) {
            if (value == tokenValue) {
                value = null
                expiresAt = 0L
                forceRefresh = true
                retryAfter.clear()
                prefs.edit().remove(KEY_TOKEN).remove(KEY_EXPIRES_AT).apply()
            }
        }
    }

    internal data class AppleResponse(val status: Int, val body: String)

    private data class CachedSearch(val candidates: List<AppleMotionCandidate>, val timestampMs: Long)

    companion object {
        private const val TOKEN_PREFS_NAME = "apple_music_token"
        private const val KEY_TOKEN = "developer_token"
        private const val KEY_EXPIRES_AT = "expires_at"
        private const val MAX_TOKEN_RETRY_DELAY_MS = 30 * 60_000L

        val DEFAULT_REGIONS: List<String> = listOf("us", "jp", "cn")
        private const val MAX_API_BODY_BYTES = 4_000_000
        private const val MAX_WEB_BODY_BYTES = 8_000_000
        private const val MAX_MOTION_CANDIDATES = 6
        private const val MAX_SEARCH_CACHE = 32
        private const val SEARCH_CACHE_TTL_MS = 10 * 60 * 1000L
        private val REGION_REGEX = Regex("^[a-z]{2}$")
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}

/** 纯解析函数（与网络分离，便于单测）。 */
internal object AppleMusicParser {

    fun allowedAppleUrl(value: String): Boolean = runCatching {
        val uri = URI(value)
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        uri.scheme == "https" && uri.userInfo == null && uri.fragment == null &&
            (uri.port == -1 || uri.port == 443) &&
            (host in setOf(
                "music.apple.com",
                "amp-api.music.apple.com",
                "itunes.apple.com",
            ) || host.endsWith(".itunes.apple.com") || host.endsWith(".mzstatic.com"))
    }.getOrDefault(false)

    fun validMotionUrl(value: String?): Boolean = runCatching {
        val text = value?.trim().orEmpty()
        if (text.isEmpty()) return false
        val uri = URI(text)
        val host = uri.host?.lowercase(Locale.ROOT) ?: return false
        uri.scheme == "https" && uri.userInfo == null && uri.fragment == null &&
            (uri.port == -1 || uri.port == 443) &&
            (host.endsWith(".itunes.apple.com") || host.endsWith(".mzstatic.com")) &&
            uri.path.lowercase(Locale.ROOT).endsWith(".m3u8")
    }.getOrDefault(false)

    fun parseAlbumRef(value: String?): Pair<String, String>? = runCatching {
        val trimmed = value?.trim().orEmpty()
        if (trimmed.matches(Regex("[1-9][0-9]{0,19}"))) return trimmed to ""
        val uri = URI(trimmed)
        if (uri.scheme != "https" || uri.host != "music.apple.com" || uri.userInfo != null) return null
        if (uri.port != -1 && uri.port != 443) return null
        val match = Regex("/([a-zA-Z]{2})/album/(?:[^/]+/)?([1-9][0-9]{0,19})/?")
            .matchEntire(uri.path.orEmpty()) ?: return null
        match.groupValues[2] to match.groupValues[1].lowercase(Locale.ROOT)
    }.getOrNull()

    fun findIndexBundleUrl(html: String): String? {
        val regex = Regex("""<script\b[^>]*\bsrc\s*=\s*["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        return regex.findAll(html).firstNotNullOfOrNull { match ->
            runCatching {
                val uri = URI("https://music.apple.com").resolve(match.groupValues[1])
                uri.toString().takeIf {
                    allowedAppleUrl(it) && uri.host == "music.apple.com" && uri.query == null &&
                        uri.path.orEmpty().matches(Regex("/assets/index(?:[~.-][A-Za-z0-9_.-]+)?\\.js"))
                }
            }.getOrNull()
        }
    }

    fun findDeveloperToken(bundle: String, now: Long): String? {
        val refs = Regex("""["']?developerToken["']?\s*:\s*([A-Za-z_$][A-Za-z0-9_$]*)""")
        for (ref in refs.findAll(bundle)) {
            val variable = Regex.escape(ref.groupValues[1])
            val assign = Regex(
                "(?<![A-Za-z0-9_$])$variable\\s*=\\s*[\"'](eyJ[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+\\.[A-Za-z0-9_-]+)[\"']",
            )
            for (match in assign.findAll(bundle)) {
                val value = match.groupValues[1]
                val exp = jwtExpiryMillis(value) ?: continue
                if (exp > now + 60_000L) return value
            }
        }
        return null
    }

    fun jwtExpiryMillis(jwt: String): Long? = runCatching {
        val payload = jwt.split('.').getOrNull(1) ?: return null
        val decoded = String(Base64.getUrlDecoder().decode(payload), Charsets.UTF_8)
        val expSeconds = Regex("\"exp\"\\s*:\\s*(\\d+)").find(decoded)?.groupValues?.getOrNull(1)?.toLongOrNull()
            ?: return null
        Math.multiplyExact(expSeconds, 1000L)
    }.getOrNull()

    fun parseSearchAlbums(moshi: Moshi, body: String, region: String): List<AppleAlbumCandidate> = runCatching {
        val dto = moshi.adapter(AppleSearchResponseDto::class.java).fromJson(body) ?: return emptyList()
        dto.results?.albums?.data.orEmpty().mapNotNull { item ->
            if (item.type != "albums") return@mapNotNull null
            val id = item.id?.trim().orEmpty()
            if (!id.matches(Regex("[1-9][0-9]{0,19}"))) return@mapNotNull null
            val attrs = item.attributes ?: return@mapNotNull null
            val ref = parseAlbumRef(attrs.url) ?: return@mapNotNull null
            if (ref.first != id) return@mapNotNull null
            val title = attrs.name?.trim().orEmpty()
            val artist = attrs.artistName?.trim().orEmpty()
            if (title.isEmpty()) return@mapNotNull null
            val artwork = artworkUrl(attrs.artwork) ?: return@mapNotNull null
            AppleAlbumCandidate(
                albumId = id,
                storefront = region,
                title = title,
                artist = artist,
                artworkUrl = artwork,
            )
        }
    }.getOrDefault(emptyList())

    fun parseAlbumMotion(moshi: Moshi, body: String, expectedId: String): String? = runCatching {
        val dto = moshi.adapter(AppleAlbumDetailResponseDto::class.java).fromJson(body) ?: return null
        val entry = dto.data.orEmpty().singleOrNull {
            it.type == "albums" && it.id == expectedId
        } ?: return null
        val attrs = entry.attributes ?: return null
        val ref = parseAlbumRef(attrs.url) ?: return null
        if (ref.first != expectedId) return null
        val video = attrs.editorialVideo ?: return null
        val url = video.motionDetailSquare?.video ?: video.motionSquareVideo1x1?.video
        url?.trim()?.takeIf { validMotionUrl(it) }
    }.getOrNull()

    fun artworkUrl(artwork: AppleArtworkDto?): String? {
        val raw = artwork?.url?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val url = raw
            .replace("{w}", "600")
            .replace("{h}", "600")
            .replace("{c}", "bb")
            .replace("{f}", "jpg")
        return url.takeIf { runCatching { URI(it).host?.endsWith(".mzstatic.com") == true && allowedAppleUrl(it) }.getOrDefault(false) }
    }
}

// ---------------------------------------------------------------------------
// DTO
// ---------------------------------------------------------------------------

@JsonClass(generateAdapter = true)
internal data class AppleSearchResponseDto(
    val results: AppleSearchResultsDto? = null,
)

@JsonClass(generateAdapter = true)
internal data class AppleSearchResultsDto(
    val albums: AppleDataDto? = null,
)

@JsonClass(generateAdapter = true)
internal data class AppleDataDto(
    val data: List<AppleAlbumDto>? = null,
)

@JsonClass(generateAdapter = true)
internal data class AppleAlbumDto(
    val id: String? = null,
    val type: String? = null,
    val attributes: AppleAlbumAttributesDto? = null,
)

@JsonClass(generateAdapter = true)
internal data class AppleAlbumAttributesDto(
    val name: String? = null,
    val artistName: String? = null,
    val url: String? = null,
    val artwork: AppleArtworkDto? = null,
    val editorialVideo: AppleEditorialVideoDto? = null,
)

@JsonClass(generateAdapter = true)
internal data class AppleArtworkDto(
    val url: String? = null,
)

@JsonClass(generateAdapter = true)
internal data class AppleEditorialVideoDto(
    val motionDetailSquare: AppleVideoDto? = null,
    val motionSquareVideo1x1: AppleVideoDto? = null,
)

@JsonClass(generateAdapter = true)
internal data class AppleVideoDto(
    val video: String? = null,
)

@JsonClass(generateAdapter = true)
internal data class AppleAlbumDetailResponseDto(
    val data: List<AppleAlbumDto>? = null,
)

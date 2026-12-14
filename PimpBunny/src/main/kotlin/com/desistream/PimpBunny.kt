package com.desistream

import com.lagradost.cloudstream3.HomePageList
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.fixUrl
import com.lagradost.cloudstream3.mainPageOf
import com.lagradost.cloudstream3.newHomePageResponse
import com.lagradost.cloudstream3.newMovieLoadResponse
import com.lagradost.cloudstream3.newMovieSearchResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities
import com.lagradost.cloudstream3.utils.newExtractorLink
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PimpBunny : MainAPI() {
    override var mainUrl = "https://pimpbunny.com"
    override var name = "PimpBunny"
    override val hasMainPage = true
    override val supportedTypes = setOf(TvType.NSFW)
    override var lang = "en"

    private val ua =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

    private val headers = mapOf(
        "User-Agent" to ua,
        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Accept-Language" to "en-US,en;q=0.9",
        "Referer" to "$mainUrl/"
    )
    private val cookies = mapOf("is_age_ok" to "1")
    @Volatile private var shieldCookies: Map<String, String> = emptyMap()

    override val mainPage = mainPageOf(
        "$mainUrl/videos/?sort_by=video_viewed" to "Most Viewed",
        "$mainUrl/videos/" to "Latest",
        "$mainUrl/videos/?sort_by=rating" to "Best Rated",
        "$mainUrl/onlyfans-creators/yasmina-khan-new-leaks/" to "Yasmina Khan",
        "$mainUrl/onlyfans-creators/bonnie-blue-exclusive-new-leaks/" to "Bonnie Blue",
        "$mainUrl/onlyfans-creators/mia-z-exclusive-leaks/" to "Mia Z",
        "$mainUrl/onlyfans-creators/aaliyah-yasin-exclusive-new-leaks/" to "Aaliyah Yasin",
        "$mainUrl/onlyfans-creators/violet-myers-exclusive-new-leaks/" to "Violet Myers",
        "$mainUrl/models/sweetiefox/" to "Sweetie Fox",
    )

    private fun pageUrl(base: String, page: Int): String {
        if (page <= 1) return base
        return if (base.contains("?")) {
            val parts = base.split("?", limit = 2)
            val path = parts[0].trimEnd('/')
            val query = parts.getOrNull(1).orEmpty()
            "$path/$page/?$query"
        } else {
            "${base.trimEnd('/')}/$page/"
        }
    }

    private fun cleanText(text: String?): String = text?.replace(Regex("\\s+"), " ")?.trim().orEmpty()

    private fun decodeEntities(text: String): String = text
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#039;", "'")
        .replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")

    private fun fixUrlNullSafe(url: String?): String? = if (url.isNullOrBlank()) null else fixUrl(url)

    private fun mergedCookies(extra: Map<String, String> = emptyMap()): Map<String, String> {
        val m = cookies.toMutableMap()
        m.putAll(shieldCookies)
        m.putAll(extra)
        return m
    }

    private fun isShieldPage(code: Int, body: String): Boolean {
        if (code == 403) return true
        return body.length < 20000 && Regex("bunny[\\s_-]*shield|Establishing a secure connection|shield-challenge", RegexOption.IGNORE_CASE).containsMatchIn(body)
    }

    private suspend fun solveBunnyShieldPow(pow: String): String? = withContext(Dispatchers.Default) {
        val parts = pow.split("#")
        if (parts.size < 2) return@withContext null
        val userkey = parts[0]
        val challenge = parts[1]
        val diff = 13
        val diffString = "0".repeat(diff / 8) // "0"
        val salt = userkey.toByteArray(Charsets.UTF_8)
        val params = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
            .withVersion(Argon2Parameters.ARGON2_VERSION_13)
            .withIterations(2)
            .withMemoryAsKB(512)
            .withParallelism(1)
            .withSalt(salt)
            .build()

        val hashLen = 32
        val out = ByteArray(hashLen)
        for (i in 0..5_000_000) {
            val gen = Argon2BytesGenerator()
            gen.init(params)
            val pass = (challenge + i.toString()).toByteArray(Charsets.UTF_8)
            gen.generateBytes(pass, out)
            // hex
            val sb = StringBuilder(hashLen * 2)
            for (b in out) sb.append(((b.toInt() shr 4) and 0xF).toString(16)).append((b.toInt() and 0xF).toString(16))
            val hashHex = sb.toString()
            if (hashHex.startsWith(diffString)) {
                val nibble = Character.digit(hashHex[diffString.length], 16)
                val mask = 0xff shr (((diffString.length + 1) * 8) - diff)
                if ((nibble and mask) == 0) return@withContext i.toString()
            }
        }
        null
    }

    private suspend fun solveShieldIfNeeded(url: String, responseCode: Int, body: String, respCookies: Map<String, String>): Boolean {
        if (!isShieldPage(responseCode, body)) return false
        val pow = Regex("""data-pow="([^"]+)"""").find(body)?.groupValues?.getOrNull(1) ?: return false
        val answer = try { solveBunnyShieldPow(pow) } catch (_: Throwable) { null } ?: return false
        val verifyHeaders = mapOf(
            "User-Agent" to ua,
            "Content-Type" to "application/json",
            "BunnyShield-Challenge-Response" to "$pow#$answer",
            "Referer" to "$mainUrl/",
            "Origin" to mainUrl,
            "Accept" to "*/*"
        )
        val ck = mergedCookies(respCookies)
        val verify = app.post("$mainUrl/.bunny-shield/verify-pow", headers = verifyHeaders, cookies = ck, allowRedirects = false)
        val newCookies = verify.cookies.toMutableMap()
        // keep any existing ones
        val merged = shieldCookies.toMutableMap()
        merged.putAll(respCookies)
        merged.putAll(newCookies)
        shieldCookies = merged
        return verify.code in 200..399
    }

    private suspend fun getDocument(url: String): Document {
        val res = app.get(url, headers = headers, cookies = mergedCookies())
        val body = res.text
        if (isShieldPage(res.code, body)) {
            val solved = solveShieldIfNeeded(url, res.code, body, res.cookies)
            if (solved) {
                val res2 = app.get(url, headers = headers, cookies = mergedCookies())
                return res2.document
            }
            return Jsoup.parse(body, url)
        }
        return res.document
    }

    private suspend fun getText(url: String): Pair<String, Map<String, String>> {
        val res = app.get(url, headers = headers, cookies = mergedCookies())
        val body = res.text
        val allCookies = mergedCookies(res.cookies)
        if (isShieldPage(res.code, body)) {
            val solved = solveShieldIfNeeded(url, res.code, body, res.cookies)
            if (solved) {
                val res2 = app.get(url, headers = headers, cookies = mergedCookies())
                val merged = mergedCookies(res2.cookies)
                return res2.text to merged
            }
        }
        return body to allCookies
    }

    private fun Element.toSearchResult(): SearchResponse? {
        val href = this.attr("href").ifBlank { return null }
        if (!href.contains("/videos/")) return null
        val url = fixUrl(href)
        val title = cleanText(
            this.selectFirst("._title_f5do2_14, [class*=_title_]")?.attr("title")
                ?.ifBlank { null }
                ?: this.selectFirst("img")?.attr("alt")
        ).ifBlank { return null }
        val poster = fixUrlNullSafe(
            this.selectFirst("img")?.attr("src")?.ifBlank { null }
                ?: this.selectFirst("img")?.attr("data-src")
        )
        return newMovieSearchResponse(title, url, TvType.NSFW) {
            this.posterUrl = poster
        }
    }

    private fun parseSearchPage(doc: Document): List<SearchResponse> {
        val anchors = doc.select("a.b6m-video[href*=/videos/]")
        if (anchors.isNotEmpty()) return anchors.mapNotNull { it.toSearchResult() }
        return doc.select("a[href*=/videos/]").mapNotNull { el ->
            val href = el.attr("href")
            if (!Regex("/videos/[^/]+/?$").containsMatchIn(href)) return@mapNotNull null
            val img = el.selectFirst("img") ?: return@mapNotNull null
            val title = cleanText(img.attr("alt")).ifBlank { return@mapNotNull null }
            val poster = fixUrlNullSafe(img.attr("src").ifBlank { img.attr("data-src") })
            newMovieSearchResponse(title, fixUrl(href), TvType.NSFW) { this.posterUrl = poster }
        }.distinctBy { it.url }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = pageUrl(request.data, page)
        val doc = getDocument(url)
        val home = parseSearchPage(doc)
        return newHomePageResponse(
            HomePageList(request.name, home, isHorizontalImages = true),
            hasNext = home.isNotEmpty()
        )
    }

    override suspend fun search(query: String): List<SearchResponse> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val url = "$mainUrl/search/?q=${java.net.URLEncoder.encode(q, "UTF-8")}"
        val doc = getDocument(url)
        return parseSearchPage(doc)
    }

    private fun extractTitleFromHtml(doc: Document): String {
        val og = doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty()
        val raw = og.ifBlank { doc.title() }
        return cleanText(decodeEntities(raw))
            .replace(Regex("\\s*[|–-]\\s*PimpBunny.*$", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun extractModelsFromHtml(html: String): List<String> {
        val block = Regex("""class="[^"]*_models_krabo_[^"]*"[\s\S]*?</astro-slot>""", RegexOption.IGNORE_CASE)
            .find(html)?.value.orEmpty()
        val nameRegex = Regex("""class="[^"]*_name_[^"]*"[^>]*>([^<]+)</a>""", RegexOption.IGNORE_CASE)
        val names = LinkedHashSet<String>()
        for (m in nameRegex.findAll(block)) {
            val n = cleanText(decodeEntities(m.groupValues[1]))
            if (n.isNotBlank() && !n.equals("AD", true)) names.add(n)
        }
        if (names.isEmpty() && block.isNotBlank()) {
            val spanRegex = Regex(
                """href="[^"]*/(?:onlyfans-creators|models)/[^"]+"[^>]*>\s*<span[^>]*title="([^"]+)"[^>]*>""",
                RegexOption.IGNORE_CASE
            )
            for (m in spanRegex.findAll(block)) {
                val n = cleanText(decodeEntities(m.groupValues[1]))
                if (n.isNotBlank() && !n.equals("AD", true)) names.add(n)
            }
        }
        return names.toList()
    }

    private fun qualityFromLabel(label: String, url: String): Int {
        val s = "$label $url"
        val m = Regex("""\b(2160|1440|1080|720|480|360|240)p?\b""", RegexOption.IGNORE_CASE).find(s)
        if (m != null) {
            return when (m.groupValues[1]) {
                "2160" -> Qualities.P2160.value
                "1440" -> Qualities.P1440.value
                "1080" -> Qualities.P1080.value
                "720" -> Qualities.P720.value
                "480" -> Qualities.P480.value
                "360" -> Qualities.P360.value
                "240" -> Qualities.P240.value
                else -> Qualities.Unknown.value
            }
        }
        return if (s.contains("4k", true)) Qualities.P2160.value else Qualities.Unknown.value
    }

    override suspend fun load(url: String): LoadResponse {
        val (raw, _) = getText(url)
        val doc = Jsoup.parse(raw, url)
        val title = extractTitleFromHtml(doc).ifBlank { "PimpBunny Video" }
        val poster = fixUrlNullSafe(
            doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null }
                ?: doc.selectFirst("meta[name=twitter:image]")?.attr("content")
        )
        val description = cleanText(decodeEntities(doc.selectFirst("meta[name=description]")?.attr("content").orEmpty())).ifBlank { null }
        val models = extractModelsFromHtml(raw)
        return newMovieLoadResponse(title, url, TvType.NSFW, url) {
            this.posterUrl = poster
            this.plot = listOfNotNull(
                if (models.isNotEmpty()) "Models: ${models.joinToString(", ")}" else null,
                description
            ).joinToString(" • ").ifBlank { null }
            if (models.isNotEmpty()) this.tags = models
        }
    }

    override suspend fun loadLinks(
        data: String,
        isCasting: Boolean,
        subtitleCallback: (SubtitleFile) -> Unit,
        callback: (ExtractorLink) -> Unit
    ): Boolean {
        val pageUrl = data
        val (raw, pageCookies) = getText(pageUrl)
        val doc = Jsoup.parse(raw, pageUrl)
        val cookieHeader = pageCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        var videoHeaders = mapOf("User-Agent" to ua, "Referer" to pageUrl, "Cookie" to cookieHeader)

        val html = raw.replace("&quot;", "\"").replace("&#34;", "\"").replace("&amp;", "&")
        val title = extractTitleFromHtml(doc).ifBlank { "Video" }
        val models = extractModelsFromHtml(raw)
        val actress = if (models.isNotEmpty()) models.joinToString(", ") else "Unknown Actress"

        val sourceRegex = Regex(
            """"name"\s*:\s*\[\s*0\s*,\s*"([^"]+)"\s*\][\s\S]*?"src"\s*:\s*\[\s*0\s*,\s*"([^"]+)"""",
            RegexOption.IGNORE_CASE
        )

        val seen = HashSet<String>()
        val candidates = ArrayList<Pair<String, String>>() // label, src
        for (m in sourceRegex.findAll(html)) {
            val label = m.groupValues[1]
            val src = m.groupValues[2].replace("\\/", "/").trim()
            if (!src.startsWith("http")) continue
            if (!Regex("""\.(mp4|m3u8|mpd)(/|\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(src)) continue
            if (src.contains("_preview.mp4", true)) continue
            if (!seen.add(src)) continue
            candidates.add(label to src)
        }

        // Warm up: solve Bunny Shield for the CDN/video URL if needed, so ExoPlayer gets valid cookies
        if (candidates.isNotEmpty()) {
            try {
                val testUrl = candidates[0].second
                val testRes = app.get(
                    testUrl,
                    headers = mapOf("User-Agent" to ua, "Referer" to pageUrl, "Range" to "bytes=0-0", "Cookie" to cookieHeader),
                    cookies = pageCookies,
                    allowRedirects = true
                )
                val testBody = testRes.text
                if (isShieldPage(testRes.code, testBody)) {
                    solveShieldIfNeeded(testUrl, testRes.code, testBody, testRes.cookies)
                }
                val warmCookies = pageCookies.toMutableMap()
                warmCookies.putAll(testRes.cookies)
                warmCookies.putAll(shieldCookies)
                val warmCookieHeader = warmCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                videoHeaders = mapOf("User-Agent" to ua, "Referer" to pageUrl, "Cookie" to warmCookieHeader)
            } catch (_: Throwable) {
            }
        }

        var found = false
        for ((label, src) in candidates) {
            val quality = qualityFromLabel(label, src)
            val qualityLabel = when (quality) {
                Qualities.P2160.value -> "2160p"
                Qualities.P1440.value -> "1440p"
                Qualities.P1080.value -> "1080p"
                Qualities.P720.value -> "720p"
                Qualities.P480.value -> "480p"
                Qualities.P360.value -> "360p"
                Qualities.P240.value -> "240p"
                else -> "Direct"
            }

            val proxied = "http://127.0.0.1:7010/proxy/stream?url=${java.net.URLEncoder.encode(src, "UTF-8")}" +
                "&referer=${java.net.URLEncoder.encode(pageUrl, "UTF-8")}" +
                "&ua=${java.net.URLEncoder.encode(ua, "UTF-8")}"

            callback.invoke(
                newExtractorLink(
                    this.name,
                    "$title - $actress - ($qualityLabel)",
                    proxied
                ).apply {
                    this.referer = pageUrl
                    this.quality = quality
                    this.headers = videoHeaders
                }
            )

            // Also provide direct link as fallback
            callback.invoke(
                newExtractorLink(
                    this.name,
                    "$title - $actress - ($qualityLabel) [Direct]",
                    src
                ).apply {
                    this.referer = pageUrl
                    this.quality = quality
                    this.headers = videoHeaders
                }
            )
            found = true
        }
        return found
    }
}

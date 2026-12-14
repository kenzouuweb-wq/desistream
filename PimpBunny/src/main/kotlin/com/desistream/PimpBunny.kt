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
import org.jsoup.nodes.Element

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

    private fun cleanText(text: String?): String {
        return text?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
    }

    private fun fixUrlNullSafe(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return fixUrl(url)
    }

    private fun decodeEntities(text: String): String {
        return text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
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

    private fun parseSearchPage(doc: org.jsoup.nodes.Document): List<SearchResponse> {
        // New Astro layout
        val anchors = doc.select("a.b6m-video[href*=/videos/]")
        if (anchors.isNotEmpty()) {
            return anchors.mapNotNull { it.toSearchResult() }
        }
        // Fallback: any video links
        return doc.select("a[href*=/videos/]").mapNotNull { el ->
            val href = el.attr("href")
            if (!Regex("/videos/[^/]+/?$").containsMatchIn(href)) return@mapNotNull null
            val img = el.selectFirst("img") ?: return@mapNotNull null
            val title = cleanText(img.attr("alt")).ifBlank { return@mapNotNull null }
            val poster = fixUrlNullSafe(img.attr("src").ifBlank { img.attr("data-src") })
            newMovieSearchResponse(title, fixUrl(href), TvType.NSFW) {
                this.posterUrl = poster
            }
        }.distinctBy { it.url }
    }

    override suspend fun getMainPage(page: Int, request: MainPageRequest): HomePageResponse {
        val url = pageUrl(request.data, page)
        val doc = app.get(url, headers = headers, cookies = cookies).document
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
        val doc = app.get(url, headers = headers, cookies = cookies).document
        return parseSearchPage(doc)
    }

    private fun extractTitleFromHtml(html: String, doc: org.jsoup.nodes.Document): String {
        val og = doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty()
        val raw = og.ifBlank { doc.title() }
        return cleanText(decodeEntities(raw))
            .replace(Regex("\\s*[|–-]\\s*PimpBunny.*$", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    private fun extractModelsFromHtml(html: String): List<String> {
        val block = Regex(
            """class="[^"]*_models_krabo_[^"]*"[\s\S]*?</astro-slot>""",
            RegexOption.IGNORE_CASE
        ).find(html)?.value.orEmpty()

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
        val res = app.get(url, headers = headers, cookies = cookies)
        val html = res.text
        val doc = res.document

        val title = extractTitleFromHtml(html, doc).ifBlank { "PimpBunny Video" }
        val poster = fixUrlNullSafe(
            doc.selectFirst("meta[property=og:image]")?.attr("content")?.ifBlank { null }
                ?: doc.selectFirst("meta[name=twitter:image]")?.attr("content")
        )
        val description = cleanText(
            decodeEntities(doc.selectFirst("meta[name=description]")?.attr("content").orEmpty())
        ).ifBlank { null }
        val models = extractModelsFromHtml(html)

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
        val res = app.get(pageUrl, headers = headers, cookies = cookies)
        val raw = res.text
        val pageCookies = cookies.toMutableMap()
        pageCookies.putAll(res.cookies)
        val cookieHeader = pageCookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        val videoHeaders = mapOf("User-Agent" to ua, "Referer" to pageUrl, "Cookie" to cookieHeader)
        val html = raw
            .replace("&quot;", "\"")
            .replace("&#34;", "\"")
            .replace("&amp;", "&")

        val title = extractTitleFromHtml(raw, res.document).ifBlank { "Video" }
        val models = extractModelsFromHtml(raw)
        val actress = if (models.isNotEmpty()) models.joinToString(", ") else "Unknown Actress"

        val sourceRegex = Regex(
            """"name"\s*:\s*\[\s*0\s*,\s*"([^"]+)"\s*\][\s\S]*?"src"\s*:\s*\[\s*0\s*,\s*"([^"]+)"""",
            RegexOption.IGNORE_CASE
        )

        val seen = HashSet<String>()
        var found = false
        for (m in sourceRegex.findAll(html)) {
            val label = m.groupValues[1]
            val src = m.groupValues[2].replace("\\/", "/").trim()
            if (!src.startsWith("http")) continue
            if (!Regex("""\.(mp4|m3u8|mpd)(/|\?|$)""", RegexOption.IGNORE_CASE).containsMatchIn(src)) continue
            if (src.contains("_preview.mp4", true)) continue
            if (!seen.add(src)) continue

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

            callback.invoke(
                newExtractorLink(
                    this.name,
                    "$title - $actress - ($qualityLabel)",
                    src
                ).apply {
                    this.referer = pageUrl
                    this.quality = quality
                    this.headers = videoHeaders
                }
            )
            found = true
        }

        // Fallback: old flashvars style
        if (!found) {
            val keys = listOf("video_url", "video_alt_url", "video_alt_url2", "video_alt_url3", "video_alt_url4", "video_alt_url5")
            for (key in keys) {
                val re = Regex("""(?:^|[,{\\s])["']?$key["']?\s*:\s*['"]([^'"]+)['"]""")
                val u = re.find(raw)?.groupValues?.getOrNull(1)?.replace("\\/", "/") ?: continue
                if (!u.startsWith("http")) continue
                if (!seen.add(u)) continue
                val q = qualityFromLabel("", u)
                callback.invoke(
                    newExtractorLink(
                        this.name,
                        "$title - $actress - (Direct)",
                        u
                    ).apply {
                        this.referer = pageUrl
                        this.quality = q
                        this.headers = videoHeaders
                    }
                )
                found = true
            }
        }

        return found
    }
}

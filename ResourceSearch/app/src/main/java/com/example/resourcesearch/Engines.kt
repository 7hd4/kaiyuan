package com.example.resourcesearch

import android.content.Context
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import android.util.Base64
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    fun get(url: String, headers: Map<String, String> = emptyMap()): String? {
        return try {
            val b = Request.Builder().url(url)
            if (headers.isEmpty()) {
                b.header("User-Agent", "Mozilla/5.0 (Linux; Android 13) ResourceSearch/1.2")
            } else {
                headers.forEach { (k, v) -> b.header(k, v) }
            }
            client.newCall(b.build()).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        } catch (_: Exception) {
            null
        }
    }
}

object RuleEngine {
    fun search(rule: SearchRule, query: String): List<ResourceItem> {
        if (!rule.enabled) return emptyList()
        val url = rule.searchUrl.replace("{key}", URLEncoder.encode(query, "UTF-8"))
        val body = Http.get(url, rule.headers) ?: return emptyList()
        return if (rule.mode == "json") parseJson(rule, body) else parseHtml(rule, body)
    }

    fun detail(rule: SearchRule, detailUrl: String): List<ChapterItem> {
        if (rule.chapterListSelector.isBlank()) return emptyList()
        val body = Http.get(detailUrl, rule.headers) ?: return emptyList()
        val out = mutableListOf<ChapterItem>()
        try {
            val doc = Jsoup.parse(body, rule.baseUrl)
            doc.select(rule.chapterListSelector).forEach { el ->
                val title = if (rule.chapterTitleSelector.isBlank()) {
                    el.text().take(60)
                } else {
                    el.selectFirst(rule.chapterTitleSelector)?.text() ?: el.text().take(60)
                }
                val sel = rule.chapterUrlSelector
                val rawUrl = when {
                    sel.isBlank() -> el.attr("href")
                    sel.contains("::attr(") -> {
                        val css = sel.substringBefore("::attr(").trim()
                        val attr = sel.substringAfter("::attr(").substringBefore(")").trim()
                        val node = el.selectFirst(css) ?: if (el.tagName().equals(css, true)) el else null
                        node?.attr(attr).orEmpty()
                    }
                    else -> {
                        val node = el.selectFirst(sel) ?: el
                        node.attr("href").ifBlank { node.selectFirst("a")?.attr("href").orEmpty() }
                    }
                }
                val full = when {
                    rawUrl.startsWith("http") -> rawUrl
                    rawUrl.startsWith("/") -> rule.baseUrl.trimEnd('/') + rawUrl
                    rawUrl.isNotBlank() -> rule.baseUrl.trimEnd('/') + "/" + rawUrl
                    else -> ""
                }
                if (title.isNotBlank() && full.isNotBlank()) {
                    out.add(ChapterItem(title, full))
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun resolvePlayUrl(rule: SearchRule, episodeUrl: String): String {
        val body = Http.get(episodeUrl, rule.headers) ?: return episodeUrl
        try {
            if (rule.playUrlRegex.isNotBlank()) {
                val m = Regex(rule.playUrlRegex).find(body)
                if (m != null) {
                    val raw = m.groupValues.getOrNull(1).orEmpty().ifBlank { m.value }
                    val u = decodeMaybe(raw)
                    if (u.startsWith("http")) return u
                }
            }
            if (rule.playUrlSelector.isNotBlank()) {
                val doc = Jsoup.parse(body, rule.baseUrl)
                val el = doc.selectFirst(rule.playUrlSelector)
                val raw = el?.attr("src").orEmpty()
                    .ifBlank { el?.attr("data-src").orEmpty() }
                    .ifBlank { el?.attr("href").orEmpty() }
                if (raw.isNotBlank()) {
                    val u = decodeMaybe(raw)
                    return when {
                        u.startsWith("http") -> u
                        u.startsWith("//") -> "https:$u"
                        u.startsWith("/") -> rule.baseUrl.trimEnd('/') + u
                        else -> rule.baseUrl.trimEnd('/') + "/" + u
                    }
                }
            }
            val direct = Regex("https?://[^\"\\s<>]+?\\.(?:m3u8|mp4)(?:\\?[^\"\\s<>]*)?").find(body)
            if (direct != null) return direct.value
        } catch (_: Exception) {}
        return episodeUrl
    }

    private fun decodeMaybe(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("http")) return trimmed
        try {
            val decoded = URLDecoder.decode(trimmed, "UTF-8")
            if (decoded.startsWith("http") || decoded.startsWith("/")) return decoded
        } catch (_: Exception) {}
        if (trimmed.length >= 16 && trimmed.matches(Regex("[A-Za-z0-9+/=_-]+"))) {
            for (flags in intArrayOf(Base64.DEFAULT, Base64.URL_SAFE)) {
                try {
                    val text = String(Base64.decode(trimmed, flags), Charsets.UTF_8)
                    if (text.startsWith("http")) return text
                } catch (_: Exception) {}
            }
        }
        return trimmed
    }

    private fun parseJson(rule: SearchRule, body: String): List<ResourceItem> {
        val out = mutableListOf<ResourceItem>()
        try {
            val root = JSONObject(body)
            val arr = getByPath(root, rule.listSelector) as? JSONArray ?: return emptyList()
            for (i in 0 until arr.length()) {
                val item = arr.opt(i) ?: continue
                val title = getByPath(item, rule.titleSelector)?.toString().orEmpty()
                var link = getByPath(item, rule.urlSelector)?.toString().orEmpty()
                val cover = if (rule.coverSelector.isBlank()) "" else
                    getByPath(item, rule.coverSelector)?.toString().orEmpty()
                val latest = if (rule.latestSelector.isBlank()) "" else
                    getByPath(item, rule.latestSelector)?.toString().orEmpty()
                if (title.isNotBlank() && link.isNotBlank()) {
                    if (link.startsWith("/")) link = rule.baseUrl.trimEnd('/') + link
                    out.add(
                        ResourceItem(
                            title = title,
                            type = rule.type,
                            sources = mutableListOf(SourceLink(rule.name, link, latest)),
                            cover = cover,
                            latest = latest
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return out
    }

    private fun parseHtml(rule: SearchRule, body: String): List<ResourceItem> {
        val out = mutableListOf<ResourceItem>()
        try {
            val doc = Jsoup.parse(body, rule.baseUrl)
            doc.select(rule.listSelector).forEach { el ->
                val title = el.selectFirst(rule.titleSelector)?.text()
                    ?: if (el.tagName().equals(rule.titleSelector, true)) el.text() else ""
                val sel = rule.urlSelector
                val link = when {
                    sel.contains("::attr(") -> {
                        val css = sel.substringBefore("::attr(").trim()
                        val attr = sel.substringAfter("::attr(").substringBefore(")").trim()
                        val node = el.selectFirst(css) ?: if (el.tagName().equals(css, true)) el else null
                        node?.attr(attr).orEmpty()
                    }
                    else -> {
                        val node = el.selectFirst(sel) ?: el
                        node.attr("href").ifBlank { node.selectFirst("a")?.attr("href").orEmpty() }
                    }
                }
                val full = when {
                    link.startsWith("http") -> link
                    link.startsWith("/") -> rule.baseUrl.trimEnd('/') + link
                    link.isNotBlank() -> rule.baseUrl.trimEnd('/') + "/" + link
                    else -> ""
                }
                val cover = if (rule.coverSelector.isBlank()) "" else
                    el.selectFirst(rule.coverSelector)?.let {
                        it.attr("src").ifBlank { it.attr("data-src") }
                    }.orEmpty()
                val latest = if (rule.latestSelector.isBlank()) "" else
                    el.selectFirst(rule.latestSelector)?.text().orEmpty()
                if (title.isNotBlank() && full.isNotBlank()) {
                    out.add(
                        ResourceItem(
                            title = title,
                            type = rule.type,
                            sources = mutableListOf(SourceLink(rule.name, full, latest)),
                            cover = cover,
                            latest = latest
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return out
    }

    private fun getByPath(node: Any?, path: String): Any? {
        if (node == null || path.isBlank()) return node
        var cur: Any? = node
        for (part in path.split(".")) {
            val current = cur
            cur = when (current) {
                is JSONObject -> current.opt(part)
                is JSONArray -> {
                    val idx = part.toIntOrNull()
                    if (idx != null && idx in 0 until current.length()) {
                        current.opt(idx)
                    } else {
                        null
                    }
                }
                else -> null
            }
            if (cur == null) return null
        }
        return cur
    }
}

object FallbackEngines {
    fun ddgs(query: String, type: String): List<ResourceItem> {
        val suffix = when (type) {
            "小说" -> " 小说 在线阅读"
            "动漫" -> " 动漫 视频"
            else -> ""
        }
        val q = URLEncoder.encode("$query$suffix", "UTF-8")
        val html = Http.get("https://html.duckduckgo.com/html/?q=$q") ?: return emptyList()
        val out = mutableListOf<ResourceItem>()
        try {
            Jsoup.parse(html).select(".result__a").take(8).forEach { el ->
                val title = el.text()
                var href = el.attr("href")
                if (href.startsWith("//duckduckgo.com/l/?uddg=")) {
                    val enc = href.substringAfter("uddg=").substringBefore("&")
                    href = URLDecoder.decode(enc, "UTF-8")
                }
                if (title.isNotBlank() && href.startsWith("http")) {
                    out.add(
                        ResourceItem(
                            title = title,
                            type = if (type == "全部") "视频/网页" else type,
                            sources = mutableListOf(SourceLink("DuckDuckGo", href))
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun bing(query: String, type: String): List<ResourceItem> {
        val suffix = when (type) {
            "小说" -> " 小说"
            "动漫" -> " 动漫 在线观看"
            else -> ""
        }
        val q = URLEncoder.encode("$query$suffix", "UTF-8")
        val html = Http.get("https://www.bing.com/search?q=$q") ?: return emptyList()
        val out = mutableListOf<ResourceItem>()
        try {
            Jsoup.parse(html).select("li.b_algo h2 a").take(8).forEach { el ->
                val title = el.text()
                val href = el.absUrl("href").ifBlank { el.attr("href") }
                if (title.isNotBlank() && href.startsWith("http")) {
                    out.add(
                        ResourceItem(
                            title = title,
                            type = if (type == "全部") "视频/网页" else type,
                            sources = mutableListOf(SourceLink("Bing", href))
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun googleFree(query: String, type: String): List<ResourceItem> {
        val suffix = when (type) {
            "小说" -> " 小说 在线阅读"
            "动漫" -> " 动漫 在线观看"
            else -> ""
        }
        val q = URLEncoder.encode("$query$suffix", "UTF-8")
        val url = "https://www.google.com/search?q=$q&num=10&hl=zh-CN&gbv=1"
        val html = Http.get(
            url,
            mapOf(
                "User-Agent" to "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36",
                "Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8",
                "Cookie" to "CONSENT=YES+cb.20240101-00-p0.en+FX+000"
            )
        ) ?: return emptyList()

        if (html.contains("consent.google.com") || html.contains("sorry/index")) {
            return emptyList()
        }

        val out = mutableListOf<ResourceItem>()
        try {
            val doc = Jsoup.parse(html, "https://www.google.com")
            doc.select("a:has(h3)").take(10).forEach { a ->
                val title = a.selectFirst("h3")?.text().orEmpty()
                var href = a.attr("href")
                if (href.startsWith("/url?q=")) {
                    href = URLDecoder.decode(
                        href.substringAfter("/url?q=").substringBefore("&"),
                        "UTF-8"
                    )
                } else if (href.startsWith("/url?url=")) {
                    href = URLDecoder.decode(
                        href.substringAfter("/url?url=").substringBefore("&"),
                        "UTF-8"
                    )
                }
                if (title.isNotBlank() && href.startsWith("http")) {
                    out.add(
                        ResourceItem(
                            title = title,
                            type = if (type == "全部") "视频/网页" else type,
                            sources = mutableListOf(SourceLink("Google(免费)", href))
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun searxFree(query: String, type: String): List<ResourceItem> {
        val suffix = when (type) {
            "小说" -> " 小说 在线阅读"
            "动漫" -> " 动漫 在线观看"
            else -> ""
        }
        val q = URLEncoder.encode("$query$suffix", "UTF-8")
        val url = "https://searx.be/search?q=$q&language=zh-CN&safesearch=0"
        val html = Http.get(url) ?: return emptyList()
        val out = mutableListOf<ResourceItem>()
        try {
            val doc = Jsoup.parse(html)
            doc.select("article.result h3 a").take(8).forEach { a ->
                val title = a.text()
                val href = a.absUrl("href").ifBlank { a.attr("href") }
                if (title.isNotBlank() && href.startsWith("http")) {
                    out.add(
                        ResourceItem(
                            title = title,
                            type = if (type == "全部") "视频/网页" else type,
                            sources = mutableListOf(SourceLink("SearXNG", href))
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return out
    }

    fun consumet(baseUrl: String, provider: String, query: String, type: String): List<ResourceItem> {
        if (baseUrl.isBlank()) return emptyList()
        val base = baseUrl.trimEnd('/')
        val q = URLEncoder.encode(query, "UTF-8")
        val url = when (type) {
            "动漫" -> {
                val p = provider.ifBlank { "gogoanime" }
                "$base/anime/$p/$q"
            }
            "小说" -> "$base/books/$q"
            else -> {
                val p = provider.ifBlank { "gogoanime" }
                "$base/anime/$p/$q"
            }
        }
        val body = Http.get(url) ?: return emptyList()
        val out = mutableListOf<ResourceItem>()
        try {
            val root = JSONObject(body)
            val arr = root.optJSONArray("results") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title")
                val link = o.optString("url").ifBlank { o.optString("id") }
                val cover = o.optString("image")
                val latest = o.opt("latestEpisode")?.toString()
                    ?: o.opt("releaseDate")?.toString().orEmpty()
                if (title.isNotBlank() && link.isNotBlank()) {
                    out.add(
                        ResourceItem(
                            title = title,
                            type = if (type == "全部") "动漫" else type,
                            sources = mutableListOf(SourceLink("Consumet", link, latest)),
                            cover = cover,
                            latest = latest
                        )
                    )
                }
            }
        } catch (_: Exception) {}
        return out
    }
}

object Aggregator {
    suspend fun search(
        context: Context,
        query: String,
        type: String,
        timeoutMs: Long = 6000L
    ): List<ResourceItem> = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext emptyList()
        val rules = Store.getRules(context).filter { it.enabled && (type == "全部" || it.type == type) }
        val consumetBase = Store.getConsumetBase(context)
        val animeProvider = Store.getAnimeProvider(context)

        coroutineScope {
            val jobs = mutableListOf<Deferred<List<ResourceItem>>>()

            rules.forEach { rule ->
                if (!Store.isSourceCoolingDown(context, rule.name)) {
                    jobs.add(async {
                        val res = withTimeoutOrNull(timeoutMs) {
                            RuleEngine.search(rule, query)
                        } ?: emptyList()
                        Store.reportSource(context, rule.name, res.isNotEmpty())
                        res
                    })
                }
            }

            if (consumetBase.isNotBlank() && !Store.isSourceCoolingDown(context, "Consumet")) {
                jobs.add(async {
                    val res = withTimeoutOrNull(timeoutMs) {
                        FallbackEngines.consumet(
                            consumetBase,
                            animeProvider,
                            query,
                            if (type == "全部") "动漫" else type
                        )
                    } ?: emptyList()
                    Store.reportSource(context, "Consumet", res.isNotEmpty())
                    res
                })
            }

            if (!Store.isSourceCoolingDown(context, "Google(免费)")) {
                jobs.add(async {
                    val res = withTimeoutOrNull(timeoutMs) {
                        FallbackEngines.googleFree(query, type)
                    } ?: emptyList()
                    Store.reportSource(context, "Google(免费)", res.isNotEmpty())
                    res
                })
            }

            if (!Store.isSourceCoolingDown(context, "Bing")) {
                jobs.add(async {
                    val res = withTimeoutOrNull(timeoutMs) {
                        FallbackEngines.bing(query, type)
                    } ?: emptyList()
                    Store.reportSource(context, "Bing", res.isNotEmpty())
                    res
                })
            }

            if (!Store.isSourceCoolingDown(context, "DuckDuckGo")) {
                jobs.add(async {
                    val res = withTimeoutOrNull(timeoutMs) {
                        FallbackEngines.ddgs(query, type)
                    } ?: emptyList()
                    Store.reportSource(context, "DuckDuckGo", res.isNotEmpty())
                    res
                })
            }

            if (!Store.isSourceCoolingDown(context, "SearXNG")) {
                jobs.add(async {
                    val res = withTimeoutOrNull(timeoutMs) {
                        FallbackEngines.searxFree(query, type)
                    } ?: emptyList()
                    Store.reportSource(context, "SearXNG", res.isNotEmpty())
                    res
                })
            }

            mergeItems(jobs.awaitAll().flatten())
        }
    }

    private fun mergeItems(items: List<ResourceItem>): List<ResourceItem> {
        val map = linkedMapOf<String, ResourceItem>()
        items.forEach { item ->
            val key = "${item.type}|${Store.normalizeTitle(item.title)}"
            val existing = map[key]
            if (existing == null) {
                map[key] = item.copy(sources = item.sources.toMutableList())
            } else {
                val seen = existing.sources.map { Store.normalizeUrl(it.url) }.toMutableSet()
                item.sources.forEach { s ->
                    if (s.url.isNotBlank() && seen.add(Store.normalizeUrl(s.url))) {
                        existing.sources.add(s)
                    }
                }
                if (existing.cover.isBlank() && item.cover.isNotBlank()) existing.cover = item.cover
                if (existing.latest.isBlank() && item.latest.isNotBlank()) existing.latest = item.latest
            }
        }
        return map.values.toList()
    }
}

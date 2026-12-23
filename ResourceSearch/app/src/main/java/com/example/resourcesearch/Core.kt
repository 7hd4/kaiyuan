package com.example.resourcesearch

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class SourceLink(
    val source: String,
    val url: String,
    val extra: String = ""
)

data class ResourceItem(
    val title: String,
    val type: String,
    val sources: MutableList<SourceLink> = mutableListOf(),
    var cover: String = "",
    var latest: String = "",
    var updated: Boolean = false
)

data class ChapterItem(
    val title: String,
    val url: String
)

data class SearchRule(
    val name: String,
    val type: String,
    val baseUrl: String,
    val searchUrl: String,
    val mode: String = "html",
    val listSelector: String,
    val titleSelector: String,
    val urlSelector: String,
    val coverSelector: String = "",
    val latestSelector: String = "",
    val detailTitleSelector: String = "",
    val chapterListSelector: String = "",
    val chapterTitleSelector: String = "",
    val chapterUrlSelector: String = "",
    val contentSelector: String = "",
    val headers: Map<String, String> = emptyMap(),
    val enabled: Boolean = true,
    val playUrlSelector: String = "",
    val playUrlRegex: String = "",
    val playJs: String = ""
)

data class SyncResult(
    val added: Int,
    val updated: Int,
    val total: Int
)

object Store {
    private const val PREFS = "app_prefs"
    private const val KEY_FAV = "favorites"
    private const val KEY_KEYWORDS = "keywords"
    private const val KEY_TYPE = "auto_type"
    private const val KEY_CONSUMET = "consumet_base"
    private const val KEY_ANIME_PROVIDER = "anime_provider"
    private const val KEY_RULES_URL = "rules_url"
    private const val KEY_REMOTE_RULES = "remote_rules"
    private const val KEY_HEALTH = "source_health"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun builtInRules(): List<SearchRule> = listOf(
        SearchRule(
            name = "OpenLibrary",
            type = "小说",
            baseUrl = "https://openlibrary.org",
            searchUrl = "https://openlibrary.org/search.json?q={key}&limit=10",
            mode = "json",
            listSelector = "docs",
            titleSelector = "title",
            urlSelector = "key",
            latestSelector = "first_publish_year"
        ),
        SearchRule(
            name = "Jikan动漫",
            type = "动漫",
            baseUrl = "https://api.jikan.moe",
            searchUrl = "https://api.jikan.moe/v4/anime?q={key}&limit=10",
            mode = "json",
            listSelector = "data",
            titleSelector = "title",
            urlSelector = "url",
            coverSelector = "images.jpg.image_url",
            latestSelector = "episodes"
        )
    )

    fun parseRulesJson(raw: String): List<SearchRule> {
        val out = mutableListOf<SearchRule>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val headers = mutableMapOf<String, String>()
                o.optJSONObject("headers")?.let { h ->
                    val keys = h.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        headers[k] = h.optString(k)
                    }
                }
                out.add(
                    SearchRule(
                        name = o.optString("name"),
                        type = o.optString("type", "小说"),
                        baseUrl = o.optString("baseUrl"),
                        searchUrl = o.optString("searchUrl"),
                        mode = o.optString("mode", "html"),
                        listSelector = o.optString("listSelector"),
                        titleSelector = o.optString("titleSelector"),
                        urlSelector = o.optString("urlSelector"),
                        coverSelector = o.optString("coverSelector"),
                        latestSelector = o.optString("latestSelector"),
                        detailTitleSelector = o.optString("detailTitleSelector"),
                        chapterListSelector = o.optString("chapterListSelector"),
                        chapterTitleSelector = o.optString("chapterTitleSelector"),
                        chapterUrlSelector = o.optString("chapterUrlSelector"),
                        contentSelector = o.optString("contentSelector"),
                        headers = headers,
                        enabled = o.optBoolean("enabled", true),
                        playUrlSelector = o.optString("playUrlSelector"),
                        playUrlRegex = o.optString("playUrlRegex"),
                        playJs = o.optString("playJs")
                    )
                )
            }
        } catch (_: Exception) {}
        return out.filter { it.name.isNotBlank() && it.searchUrl.isNotBlank() }
    }

    fun getRules(ctx: Context): List<SearchRule> {
        val list = builtInRules().toMutableList()
        val remoteRaw = prefs(ctx).getString(KEY_REMOTE_RULES, "") ?: ""
        if (remoteRaw.isNotBlank()) {
            list.addAll(parseRulesJson(remoteRaw))
        }
        return list
    }

    fun setRemoteRules(ctx: Context, raw: String) {
        prefs(ctx).edit().putString(KEY_REMOTE_RULES, raw).apply()
    }

    fun getRemoteRulesUrl(ctx: Context): String =
        prefs(ctx).getString(KEY_RULES_URL, "") ?: ""

    fun setRemoteRulesUrl(ctx: Context, v: String) {
        prefs(ctx).edit().putString(KEY_RULES_URL, v).apply()
    }

    fun normalizeTitle(s: String): String =
        s.trim().lowercase().replace(Regex("[\\s\\p{Punct}《》【】（）()·:：\\-]+"), "")

    fun normalizeUrl(u: String): String =
        u.trim().trimEnd('/').lowercase()

    fun getFavorites(ctx: Context): MutableList<ResourceItem> {
        val raw = prefs(ctx).getString(KEY_FAV, "[]") ?: "[]"
        val list = mutableListOf<ResourceItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val srcs = mutableListOf<SourceLink>()
                o.optJSONArray("sources")?.let { sa ->
                    for (j in 0 until sa.length()) {
                        val so = sa.optJSONObject(j) ?: continue
                        srcs.add(
                            SourceLink(
                                so.optString("source"),
                                so.optString("url"),
                                so.optString("extra")
                            )
                        )
                    }
                }
                list.add(
                    ResourceItem(
                        title = o.optString("title"),
                        type = o.optString("type"),
                        sources = srcs,
                        cover = o.optString("cover"),
                        latest = o.optString("latest"),
                        updated = o.optBoolean("updated", false)
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    fun saveFavorites(ctx: Context, list: List<ResourceItem>) {
        val arr = JSONArray()
        list.forEach { item ->
            val srcArr = JSONArray()
            item.sources.forEach { s ->
                srcArr.put(
                    JSONObject()
                        .put("source", s.source)
                        .put("url", s.url)
                        .put("extra", s.extra)
                )
            }
            arr.put(
                JSONObject()
                    .put("title", item.title)
                    .put("type", item.type)
                    .put("sources", srcArr)
                    .put("cover", item.cover)
                    .put("latest", item.latest)
                    .put("updated", item.updated)
            )
        }
        prefs(ctx).edit().putString(KEY_FAV, arr.toString()).apply()
    }

    fun addOrUpdateFavorites(ctx: Context, incoming: List<ResourceItem>): SyncResult {
        val current = getFavorites(ctx)
        val index = current.associateBy { "${it.type}|${normalizeTitle(it.title)}" }.toMutableMap()
        var added = 0
        var updated = 0

        incoming.forEach { item ->
            val key = "${item.type}|${normalizeTitle(item.title)}"
            val existing = index[key]
            if (existing == null) {
                val copy = item.copy(
                    sources = item.sources.toMutableList(),
                    updated = false
                )
                current.add(copy)
                index[key] = copy
                added++
            } else {
                val seenUrls = existing.sources.map { normalizeUrl(it.url) }.toMutableSet()
                item.sources.forEach { s ->
                    if (s.url.isNotBlank() && seenUrls.add(normalizeUrl(s.url))) {
                        existing.sources.add(s)
                    }
                }
                if (existing.cover.isBlank() && item.cover.isNotBlank()) {
                    existing.cover = item.cover
                }
                if (item.latest.isNotBlank() && item.latest != existing.latest) {
                    existing.latest = item.latest
                    existing.updated = true
                    updated++
                }
            }
        }
        saveFavorites(ctx, current)
        return SyncResult(added, updated, current.size)
    }

    fun clearUpdatedFlags(ctx: Context) {
        val list = getFavorites(ctx)
        list.forEach { it.updated = false }
        saveFavorites(ctx, list)
    }

    fun getKeywords(ctx: Context): String = prefs(ctx).getString(KEY_KEYWORDS, "") ?: ""
    fun setKeywords(ctx: Context, v: String) = prefs(ctx).edit().putString(KEY_KEYWORDS, v).apply()

    fun getAutoType(ctx: Context): String = prefs(ctx).getString(KEY_TYPE, "全部") ?: "全部"
    fun setAutoType(ctx: Context, v: String) = prefs(ctx).edit().putString(KEY_TYPE, v).apply()

    fun getConsumetBase(ctx: Context): String = prefs(ctx).getString(KEY_CONSUMET, "") ?: ""
    fun setConsumetBase(ctx: Context, v: String) = prefs(ctx).edit().putString(KEY_CONSUMET, v).apply()

    fun getAnimeProvider(ctx: Context): String = prefs(ctx).getString(KEY_ANIME_PROVIDER, "gogoanime") ?: "gogoanime"
    fun setAnimeProvider(ctx: Context, v: String) = prefs(ctx).edit().putString(KEY_ANIME_PROVIDER, v).apply()

    fun isSourceCoolingDown(ctx: Context, source: String): Boolean {
        val raw = prefs(ctx).getString(KEY_HEALTH, "{}") ?: "{}"
        return try {
            val o = JSONObject(raw).optJSONObject(source) ?: return false
            val fail = o.optInt("fail", 0)
            val until = o.optLong("until", 0L)
            fail >= 3 && System.currentTimeMillis() < until
        } catch (_: Exception) {
            false
        }
    }

    fun reportSource(ctx: Context, source: String, success: Boolean) {
        val p = prefs(ctx)
        val raw = p.getString(KEY_HEALTH, "{}") ?: "{}"
        try {
            val root = JSONObject(raw)
            val obj = root.optJSONObject(source) ?: JSONObject()
            if (success) {
                obj.put("fail", 0)
                obj.put("until", 0L)
            } else {
                val f = obj.optInt("fail", 0) + 1
                obj.put("fail", f)
                if (f >= 3) obj.put("until", System.currentTimeMillis() + 10 * 60 * 1000L)
            }
            root.put(source, obj)
            p.edit().putString(KEY_HEALTH, root.toString()).apply()
        } catch (_: Exception) {}
    }
}

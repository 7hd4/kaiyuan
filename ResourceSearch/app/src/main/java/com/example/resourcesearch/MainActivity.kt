package com.example.resourcesearch

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                val ctx = this@MainActivity
                var page by remember { mutableStateOf(0) } // 0搜索 1书架 2设置

                var query by remember { mutableStateOf("") }
                var type by remember { mutableStateOf(Store.getAutoType(ctx).ifBlank { "全部" }) }
                var results by remember { mutableStateOf<List<ResourceItem>>(emptyList()) }
                var favorites by remember { mutableStateOf(Store.getFavorites(ctx)) }
                var detailTitle by remember { mutableStateOf("") }
                var chapters by remember { mutableStateOf<List<ChapterItem>>(emptyList()) }
                var currentRule by remember { mutableStateOf<SearchRule?>(null) }

                var keywords by remember { mutableStateOf(Store.getKeywords(ctx)) }
                var consumetBase by remember { mutableStateOf(Store.getConsumetBase(ctx)) }
                var animeProvider by remember { mutableStateOf(Store.getAnimeProvider(ctx)) }
                var rulesUrl by remember { mutableStateOf(Store.getRemoteRulesUrl(ctx)) }

                var status by remember { mutableStateOf("就绪") }
                var autoSyncOn by remember { mutableStateOf(AutoSyncService.enabled) }
                val scope = rememberCoroutineScope()

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) {}

                LaunchedEffect(Unit) {
                    if (Build.VERSION.SDK_INT >= 33 &&
                        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED
                    ) {
                        permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }

                Column(Modifier.fillMaxSize().padding(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("搜索", "书架", "设置").forEachIndexed { idx, label ->
                            if (page == idx) {
                                Button(onClick = { page = idx }) { Text(label) }
                            } else {
                                OutlinedButton(onClick = { page = idx }) { Text(label) }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    Text("状态：$status", style = MaterialTheme.typography.bodySmall)
                    HorizontalDivider(Modifier.padding(vertical = 6.dp))

                    when (page) {
                        0 -> SearchPage(
                            ctx = ctx,
                            query = query,
                            onQueryChange = { query = it },
                            type = type,
                            onTypeChange = { type = it },
                            results = results,
                            onSearch = {
                                if (query.isBlank()) {
                                    status = "请输入关键词"
                                } else {
                                    scope.launch {
                                        status = "规则+Google+Bing+DDG+SearXNG 并发搜索中..."
                                        results = Aggregator.search(ctx, query, type)
                                        status = "找到 ${results.size} 个作品（已合并多源）"
                                    }
                                }
                            },
                            onAdd = { item ->
                                val r = Store.addOrUpdateFavorites(ctx, listOf(item))
                                favorites = Store.getFavorites(ctx)
                                status = "已加入书架：新增 ${r.added}，更新 ${r.updated}"
                            },
                            onDetail = { item ->
                                val rule = Store.getRules(ctx).firstOrNull {
                                    it.enabled && it.type == item.type && it.chapterListSelector.isNotBlank()
                                }
                                val firstUrl = item.sources.firstOrNull()?.url.orEmpty()
                                if (rule != null && firstUrl.isNotBlank()) {
                                    scope.launch {
                                        detailTitle = item.title
                                        currentRule = rule
                                        chapters = emptyList()
                                        status = "解析章节中..."
                                        chapters = withContext(Dispatchers.IO) {
                                            RuleEngine.detail(rule, firstUrl)
                                        }
                                        status = if (chapters.isEmpty()) "未解析到章节（可能站点改版或需配规则）"
                                        else "解析到 ${chapters.size} 章/集"
                                    }
                                } else {
                                    if (firstUrl.startsWith("http")) {
                                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(firstUrl)))
                                    } else {
                                        status = "该源无详情规则，无法解析章节"
                                    }
                                }
                            },
                            detailTitle = detailTitle,
                            chapters = chapters,
                            onPlayChapter = { ch ->
                                val rule = currentRule
                                scope.launch {
                                    status = "解析播放地址..."
                                    val playUrl = withContext(Dispatchers.IO) {
                                        if (rule != null) RuleEngine.resolvePlayUrl(rule, ch.url) else ch.url
                                    }
                                    PlayerActivity.start(ctx, playUrl, ch.title, rule?.headers ?: emptyMap())
                                    status = "已打开播放器：${ch.title}"
                                }
                            }
                        )

                        1 -> ShelfPage(
                            ctx = ctx,
                            favorites = favorites,
                            onRefresh = {
                                Store.clearUpdatedFlags(ctx)
                                favorites = Store.getFavorites(ctx)
                                status = "书架共 ${favorites.size} 条，已清除更新标记"
                            },
                            onOpen = { url ->
                                if (url.startsWith("http")) {
                                    PlayerActivity.start(ctx, url)
                                }
                            }
                        )

                        2 -> SettingsPage(
                            ctx = ctx,
                            keywords = keywords,
                            onKeywordsChange = { keywords = it },
                            consumetBase = consumetBase,
                            onConsumetBaseChange = { consumetBase = it },
                            animeProvider = animeProvider,
                            onAnimeProviderChange = { animeProvider = it },
                            rulesUrl = rulesUrl,
                            onRulesUrlChange = { rulesUrl = it },
                            autoSyncOn = autoSyncOn,
                            onToggleAutoSync = {
                                autoSyncOn = !autoSyncOn
                                AutoSyncService.enabled = autoSyncOn
                                status = if (autoSyncOn) "无障碍半自动已开启：跳到目标页找“加入书架/收藏”点一次"
                                else "无障碍半自动已关闭"
                            },
                            onSave = {
                                Store.setKeywords(ctx, keywords)
                                Store.setAutoType(ctx, type)
                                Store.setConsumetBase(ctx, consumetBase)
                                Store.setAnimeProvider(ctx, animeProvider)
                                Store.setRemoteRulesUrl(ctx, rulesUrl)
                                status = "配置已保存"
                            },
                            onUpdateRules = {
                                scope.launch {
                                    if (rulesUrl.isBlank()) {
                                        status = "请先填 rules.json URL"
                                    } else {
                                        status = "拉取远程规则..."
                                        val body = withContext(Dispatchers.IO) { Http.get(rulesUrl) }
                                        if (body.isNullOrBlank()) {
                                            status = "拉取失败"
                                        } else {
                                            Store.setRemoteRules(ctx, body)
                                            val n = Store.parseRulesJson(body).size
                                            status = "远程规则已更新：$n 条"
                                        }
                                    }
                                }
                            },
                            onEnableDaily = {
                                Store.setKeywords(ctx, keywords)
                                Store.setAutoType(ctx, type)
                                Store.setConsumetBase(ctx, consumetBase)
                                Store.setAnimeProvider(ctx, animeProvider)
                                Store.setRemoteRulesUrl(ctx, rulesUrl)
                                AlarmHelper.scheduleDaily(ctx)
                                status = "已开启每日自动（WorkManager+Alarm保底）"
                            },
                            onRunOnce = {
                                scope.launch {
                                    Store.setKeywords(ctx, keywords)
                                    Store.setAutoType(ctx, type)
                                    Store.setConsumetBase(ctx, consumetBase)
                                    Store.setAnimeProvider(ctx, animeProvider)
                                    status = "立即执行自动任务..."
                                    val all = mutableListOf<ResourceItem>()
                                    keywords.split(",", "，", "\n")
                                        .map { it.trim() }
                                        .filter { it.isNotBlank() }
                                        .forEach { kw ->
                                            all.addAll(Aggregator.search(ctx, kw, type))
                                        }
                                    val r = Store.addOrUpdateFavorites(ctx, all)
                                    favorites = Store.getFavorites(ctx)
                                    status = "本次新增 ${r.added}，更新 ${r.updated}，共 ${r.total}"
                                }
                            },
                            onBatteryWhiteList = {
                                try {
                                    val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                        data = Uri.parse("package:${ctx.packageName}")
                                    }
                                    ctx.startActivity(i)
                                } catch (_: Exception) {
                                    ctx.startActivity(Intent(Settings.ACTION_SETTINGS))
                                }
                            },
                            onAccessibilitySettings = {
                                ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchPage(
    ctx: Context,
    query: String,
    onQueryChange: (String) -> Unit,
    type: String,
    onTypeChange: (String) -> Unit,
    results: List<ResourceItem>,
    onSearch: () -> Unit,
    onAdd: (ResourceItem) -> Unit,
    onDetail: (ResourceItem) -> Unit,
    detailTitle: String,
    chapters: List<ChapterItem>,
    onPlayChapter: (ChapterItem) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text("搜索关键词（小说/动漫）") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("全部", "小说", "动漫").forEach { t ->
                if (type == t) Button(onClick = { onTypeChange(t) }) { Text("✓$t") }
                else OutlinedButton(onClick = { onTypeChange(t) }) { Text(t) }
            }
        }
        Spacer(Modifier.height(6.dp))
        Button(onClick = onSearch) { Text("搜索") }

        if (chapters.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(8.dp)) {
                    Text("《$detailTitle》解析结果：${chapters.size} 项")
                    chapters.take(8).forEach { ch ->
                        OutlinedButton(
                            onClick = { onPlayChapter(ch) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(ch.title, maxLines = 1)
                        }
                    }
                    if (chapters.size > 8) Text("...仅展示前 8 项")
                }
            }
        }

        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(results) { item ->
                Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Column(Modifier.padding(8.dp)) {
                        Text("${item.title} [${item.type}]", style = MaterialTheme.typography.titleSmall)
                        if (item.latest.isNotBlank()) {
                            Text("最新：${item.latest}", style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            "来源：${item.sources.joinToString(" / ") { it.source }}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Button(onClick = { onAdd(item) }) { Text("加入书架") }
                            OutlinedButton(onClick = { onDetail(item) }) { Text("章节/详情") }
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = {
                                val u = item.sources.firstOrNull()?.url.orEmpty()
                                if (u.isNotBlank()) {
                                    PlayerActivity.start(ctx, u, item.title)
                                }
                            }) { Text("播放") }
                            OutlinedButton(onClick = {
                                val u = item.sources.firstOrNull()?.url.orEmpty()
                                if (u.startsWith("http")) {
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
                                }
                            }) { Text("打开源") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfPage(
    ctx: Context,
    favorites: List<ResourceItem>,
    onRefresh: () -> Unit,
    onOpen: (String) -> Unit
) {
    Column(Modifier.fillMaxSize()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = onRefresh) { Text("刷新并清更新标") }
            OutlinedButton(onClick = {
                Store.saveFavorites(ctx, emptyList())
                onRefresh()
            }) { Text("清空") }
        }
        Spacer(Modifier.height(6.dp))
        LazyColumn(Modifier.weight(1f)) {
            items(favorites) { item ->
                Card(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Column(Modifier.padding(8.dp)) {
                        val mark = if (item.updated) "【有更新】" else ""
                        Text("$mark${item.title} [${item.type}]", style = MaterialTheme.typography.titleSmall)
                        Text("最新：${item.latest.ifBlank { "未知" }}", style = MaterialTheme.typography.bodySmall)
                        Text(
                            "来源：${item.sources.joinToString(" / ") { it.source }}",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            item.sources.take(3).forEach { s ->
                                OutlinedButton(onClick = { onOpen(s.url) }) {
                                    Text(s.source.ifBlank { "打开" })
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsPage(
    ctx: Context,
    keywords: String,
    onKeywordsChange: (String) -> Unit,
    consumetBase: String,
    onConsumetBaseChange: (String) -> Unit,
    animeProvider: String,
    onAnimeProviderChange: (String) -> Unit,
    rulesUrl: String,
    onRulesUrlChange: (String) -> Unit,
    autoSyncOn: Boolean,
    onToggleAutoSync: () -> Unit,
    onSave: () -> Unit,
    onUpdateRules: () -> Unit,
    onEnableDaily: () -> Unit,
    onRunOnce: () -> Unit,
    onBatteryWhiteList: () -> Unit,
    onAccessibilitySettings: () -> Unit
) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        TextField(
            value = keywords,
            onValueChange = onKeywordsChange,
            label = { Text("每日自动关键词（逗号/换行分隔）") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        TextField(
            value = consumetBase,
            onValueChange = onConsumetBaseChange,
            label = { Text("Consumet Base URL（可选，如 http://192.168.1.2:3000）") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        TextField(
            value = animeProvider,
            onValueChange = onAnimeProviderChange,
            label = { Text("Anime Provider（默认 gogoanime）") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(6.dp))
        TextField(
            value = rulesUrl,
            onValueChange = onRulesUrlChange,
            label = { Text("远程 rules.json URL（热更新源规则）") },
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = onSave) { Text("保存配置") }
            Button(onClick = onUpdateRules) { Text("更新远程规则") }
        }
        Spacer(Modifier.height(6.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = onEnableDaily) { Text("开启每日自动") }
            OutlinedButton(onClick = onRunOnce) { Text("立即跑一次") }
        }
        Spacer(Modifier.height(6.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = onBatteryWhiteList) { Text("电池白名单") }
            OutlinedButton(onClick = onAccessibilitySettings) { Text("无障碍设置") }
        }
        Spacer(Modifier.height(6.dp))

        Button(onClick = onToggleAutoSync) {
            Text(if (autoSyncOn) "关闭无障碍半自动点击" else "开启无障碍半自动点击")
        }

        Spacer(Modifier.height(10.dp))
        Text(
            "说明：\n" +
                "1. 自动加默认写入本 App 书架，最稳定。\n" +
                "2. 远程 rules.json 可放 GitHub Raw/Gist，格式为 SearchRule 数组。\n" +
                "3. 免费 Google 直抓失败时自动走 Bing/DDG/SearXNG 兜底。\n" +
                "4. 无障碍仅半自动：触发一次点击后自动关闭。\n" +
                "5. 请点“电池白名单”并允许自启动，保证每日任务。",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

package com.example.ui.screens

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.remote.MangaSource
import com.example.data.remote.ParsedSourceTarget
import com.example.data.remote.UrlParser
import com.example.ui.browser.BrowserSessionManager
import com.example.ui.components.DebugLogSheet
import com.example.ui.viewmodel.BrowserViewModel
import com.example.util.AppDebugLogger
import com.example.util.DebugLogLevel

private data class BrowserSourceSite(
    val source: String,
    val label: String,
    val homeUrl: String,
    val hostHint: String
)

private val BROWSER_SITES = listOf(
    BrowserSourceSite(
        source = MangaSource.SHINIGAMI,
        label = "Shinigami",
        homeUrl = "https://s2.shinigami.mx/",
        hostHint = "shinigami"
    ),
    BrowserSourceSite(
        source = MangaSource.NHENTAI,
        label = "nhentai",
        homeUrl = "https://nhentai.net/",
        hostHint = "nhentai"
    ),
    BrowserSourceSite(
        source = MangaSource.DOUJINDESU,
        label = "DoujinDesu",
        homeUrl = "https://doujin.desu.xxx/",
        hostHint = "doujin"
    ),
    BrowserSourceSite(
        source = MangaSource.KOMIKU,
        label = "Komiku",
        homeUrl = "https://komiku.org/",
        hostHint = "komiku"
    ),
    BrowserSourceSite(
        source = MangaSource.VORATOON,
        label = "Voratoon",
        homeUrl = "https://voratoon.co/",
        hostHint = "voratoon"
    )
)

@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    sessionManager: BrowserSessionManager,
    initialUrl: String? = null,
    onOpenSeries: (String) -> Unit,
    onEnsureNotificationPermission: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snap by sessionManager.snapshot.collectAsStateWithLifecycle()
    val shieldPrefEnabled by viewModel.adShieldEnabled.collectAsStateWithLifecycle(initialValue = true)
    val hibernateMinutesPref by viewModel.browserHibernateMinutes.collectAsStateWithLifecycle(initialValue = 5)
    val latestHibernateMinutes by rememberUpdatedState(hibernateMinutesPref)
    val context = LocalContext.current

    var urlInput by remember { mutableStateOf(snap.currentUrl) }
    var isEditingUrl by remember { mutableStateOf(false) }
    var showDebugLog by remember { mutableStateOf(false) }
    val debugEntries by AppDebugLogger.entries.collectAsStateWithLifecycle()
    val errorLogCount = remember(debugEntries) { debugEntries.count { it.level == DebugLogLevel.ERROR } }

    if (showDebugLog) {
        DebugLogSheet(onDismiss = { showDebugLog = false })
    }

    LaunchedEffect(shieldPrefEnabled) {
        sessionManager.setAdShieldEnabled(shieldPrefEnabled)
    }

    // Auto-dismiss subtle blocked notification pill after 2.2s
    LaunchedEffect(snap.lastBlockedNonce) {
        if (snap.lastBlockedMessage != null) {
            kotlinx.coroutines.delay(2200L)
            sessionManager.clearBlockedToast()
        }
    }

    // Keep URL bar synced with navigation/SPA updates unless user is actively typing
    LaunchedEffect(snap.currentUrl, isEditingUrl) {
        if (!isEditingUrl && snap.currentUrl.isNotBlank()) {
            urlInput = snap.currentUrl
        }
    }

    LaunchedEffect(initialUrl) {
        if (!initialUrl.isNullOrBlank()) {
            sessionManager.loadUrl(initialUrl)
        }
    }

    LaunchedEffect(state.openMangaIdEvent) {
        val targetId = state.openMangaIdEvent
        if (targetId != null) {
            viewModel.consumeOpenMangaEvent()
            onOpenSeries(targetId)
        }
    }

    BackHandler(enabled = snap.canGoBack) {
        sessionManager.goBack()
    }

    // Detach cleanly so cookies/history survive tab switches, and hibernate after idle timeout to free RAM/battery
    DisposableEffect(sessionManager) {
        onDispose {
            sessionManager.detachFromHost(latestHibernateMinutes)
        }
    }

    fun navigateInput(raw: String) {
        val trimmed = UrlParser.clean(raw)
        if (trimmed.isEmpty()) return
        val targetUrl = when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.all { it.isDigit() } -> "https://nhentai.net/g/$trimmed/"
            else -> {
                val detected = UrlParser.detectTarget(trimmed)
                when (detected) {
                    is ParsedSourceTarget.NhentaiGallery -> "https://nhentai.net/g/${detected.galleryId}/"
                    is ParsedSourceTarget.DoujinDesuManga -> "https://doujin.desu.xxx/manga/${detected.slug}/"
                    is ParsedSourceTarget.DoujinDesuChapter -> "https://doujin.desu.xxx/reader/${detected.chapterUuid}"
                    is ParsedSourceTarget.KomikuManga -> "https://komiku.org/manga/${detected.slug}/"
                    is ParsedSourceTarget.KomikuChapter -> "https://komiku.org/${detected.chapterSlug}/"
                    is ParsedSourceTarget.VoratoonSeries -> "https://voratoon.co/series/${detected.idOrSlug}"
                    is ParsedSourceTarget.VoratoonChapter -> "https://voratoon.co/series/${detected.seriesIdOrSlug}/chapters/${detected.chapterIndex}"
                    is ParsedSourceTarget.ShinigamiSeries -> "https://s2.shinigami.mx/series/${detected.uuid}"
                    is ParsedSourceTarget.ShinigamiChapter -> "https://s2.shinigami.mx/chapter/${detected.uuid}"
                    null -> if (trimmed.contains('.')) "https://$trimmed" else "https://doujin.desu.xxx/manga/$trimmed/"
                }
            }
        }
        isEditingUrl = false
        urlInput = targetUrl
        // Approve host ONLY when user explicitly typed it in the address bar
        sessionManager.loadUrl(targetUrl, approveHost = true)
    }

    val detectedTarget = snap.detectedTarget
    val actionUrl = snap.detectedUrl.ifBlank { snap.currentUrl }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        // Header: source quick-switch chips + compact browser controls
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.Public,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    items(BROWSER_SITES, key = { it.source }) { site ->
                        val isActive = snap.currentUrl.lowercase().contains(site.hostHint)
                        FilterChip(
                            selected = isActive,
                            onClick = {
                                isEditingUrl = false
                                sessionManager.openSourceSite(site.source, site.homeUrl)
                            },
                            label = {
                                Text(
                                    text = site.label,
                                    maxLines = 1,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary
                            ),
                            modifier = Modifier.testTag("browser_site_${site.source}")
                        )
                    }
                }
                IconButton(
                    onClick = { viewModel.setBrowserAdShieldEnabled(!snap.adShieldEnabled) },
                    modifier = Modifier.testTag("browser_shield_toggle")
                ) {
                    BadgedBox(
                        badge = {
                            if (snap.adShieldEnabled && snap.blockedPopupCount > 0) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.secondary,
                                    contentColor = MaterialTheme.colorScheme.onSecondary
                                ) {
                                    Text(
                                        text = if (snap.blockedPopupCount > 99) "99+" else "${snap.blockedPopupCount}"
                                    )
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (snap.adShieldEnabled) Icons.Rounded.Shield else Icons.Outlined.Shield,
                            contentDescription = if (snap.adShieldEnabled) {
                                "Proteksi popup & redirect aktif"
                            } else {
                                "Proteksi popup & redirect nonaktif"
                            },
                            tint = if (snap.adShieldEnabled) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                IconButton(
                    onClick = { showDebugLog = true },
                    modifier = Modifier.testTag("browser_debug_log_button")
                ) {
                    BadgedBox(
                        badge = {
                            if (errorLogCount > 0) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError
                                ) {
                                    Text(if (errorLogCount > 9) "9+" else "$errorLogCount")
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BugReport,
                            contentDescription = "Buka log diagnostik",
                            tint = if (errorLogCount > 0) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            // URL & Navigation Bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                IconButton(
                    onClick = { sessionManager.goBack() },
                    enabled = snap.canGoBack,
                    modifier = Modifier.testTag("browser_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Mundur",
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(
                    onClick = { sessionManager.goForward() },
                    enabled = snap.canGoForward,
                    modifier = Modifier.testTag("browser_forward_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = "Maju",
                        modifier = Modifier.size(20.dp)
                    )
                }
                OutlinedTextField(
                    value = urlInput,
                    onValueChange = {
                        isEditingUrl = true
                        urlInput = it
                    },
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = "URL, ID nhentai, atau slug…",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Language,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    trailingIcon = {
                        if (urlInput.isNotBlank()) {
                            IconButton(
                                onClick = {
                                    isEditingUrl = true
                                    urlInput = ""
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = "Kosongkan URL",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    },
                    textStyle = MaterialTheme.typography.bodySmall,
                    shape = RoundedCornerShape(12.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { navigateInput(urlInput) }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = MaterialTheme.colorScheme.primary,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(50.dp)
                        .testTag("browser_url_input")
                )
                IconButton(
                    onClick = {
                        isEditingUrl = false
                        sessionManager.reloadOrStop()
                    },
                    modifier = Modifier.testTag("browser_reload_button")
                ) {
                    Icon(
                        imageVector = if (snap.progress in 1..99) Icons.Rounded.Close else Icons.Rounded.Refresh,
                        contentDescription = if (snap.progress in 1..99) "Berhenti" else "Muat ulang",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        if (snap.progress in 1..99) {
            LinearProgressIndicator(
                progress = { (snap.progress / 100f).coerceIn(0f, 1f) },
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
            )
        }

        // Inline status feedback (loading / success / error)
        AnimatedVisibility(visible = state.statusMessage != null) {
            state.statusMessage?.let { msg ->
                Surface(
                    color = if (state.isError) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.primaryContainer
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (state.isError) {
                                MaterialTheme.colorScheme.onErrorContainer
                            } else {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            },
                            modifier = Modifier.weight(1f)
                        )
                        if (state.isError) {
                            TextButton(
                                onClick = { showDebugLog = true },
                                modifier = Modifier.testTag("browser_error_log_button")
                            ) {
                                Text("Log")
                            }
                        }
                        TextButton(onClick = viewModel::clearStatus) {
                            Text("OK")
                        }
                    }
                }
            }
        }

        // Persistent WebView + Smart Floating Action Bar
        Box(modifier = Modifier.weight(1f)) {
            AndroidView(
                factory = {
                    sessionManager.obtainWebView(
                        hostContext = context,
                        onShinigamiCookiesCaptured = { cookie, ua ->
                            viewModel.syncShinigamiCookies(cookie, ua)
                        }
                    ).also { wv ->
                        (wv.parent as? ViewGroup)?.removeView(wv)
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("browser_webview")
            )

            // Subtle auto-dismissing pill when popup / external redirect / floating ad is blocked
            androidx.compose.animation.AnimatedVisibility(
                visible = snap.lastBlockedMessage != null,
                enter = fadeIn() + slideInVertically(initialOffsetY = { -it }),
                exit = fadeOut() + slideOutVertically(targetOffsetY = { -it }),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp, start = 16.dp, end = 16.dp)
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
                    shape = RoundedCornerShape(999.dp),
                    shadowElevation = 4.dp,
                    modifier = Modifier.border(
                        1.dp,
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f),
                        RoundedCornerShape(999.dp)
                    )
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = snap.lastBlockedMessage.orEmpty(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Smart floating bottom navigation bar when on a supported comic/gallery/chapter page
            androidx.compose.animation.AnimatedVisibility(
                visible = detectedTarget != null || state.isBusy,
                enter = slideInVertically(initialOffsetY = { it }),
                exit = slideOutVertically(targetOffsetY = { it }),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            ) {
                val target = detectedTarget
                val cleanTitle = remember(snap.pageTitle, target) {
                    cleanSiteTitle(snap.pageTitle, target)
                }
                val kindBadge = remember(target) {
                    when (target) {
                        is ParsedSourceTarget.NhentaiGallery -> "GALERI #${target.galleryId}"
                        is ParsedSourceTarget.ShinigamiSeries -> "SERIES"
                        is ParsedSourceTarget.ShinigamiChapter -> "CHAPTER"
                        is ParsedSourceTarget.DoujinDesuManga -> "SERIES"
                        is ParsedSourceTarget.DoujinDesuChapter -> "CHAPTER"
                        is ParsedSourceTarget.KomikuManga -> "SERIES"
                        is ParsedSourceTarget.KomikuChapter -> "CHAPTER"
                        is ParsedSourceTarget.VoratoonSeries -> "SERIES"
                        is ParsedSourceTarget.VoratoonChapter -> "CHAPTER"
                        null -> ""
                    }
                }

                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    shape = RoundedCornerShape(18.dp),
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(
                            1.dp,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                            RoundedCornerShape(18.dp)
                        )
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = MangaSource.label(target?.source.orEmpty()).uppercase(),
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                            if (kindBadge.isNotBlank()) {
                                Surface(
                                    color = MaterialTheme.colorScheme.secondaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = kindBadge,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = cleanTitle,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    sessionManager.flushCookies()
                                    viewModel.addCurrentUrlToCatalog(actionUrl, openAfter = true)
                                },
                                enabled = !state.isBusy && target != null,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("browser_add_catalog_button")
                            ) {
                                if (state.isBusy) {
                                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                                } else {
                                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Katalog", maxLines = 1)
                                }
                            }
                            Button(
                                onClick = {
                                    sessionManager.flushCookies()
                                    onEnsureNotificationPermission()
                                    viewModel.addAndDownloadFromUrl(actionUrl)
                                },
                                enabled = !state.isBusy && target != null,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1.15f)
                                    .height(48.dp)
                                    .testTag("browser_download_now_button")
                            ) {
                                if (state.isBusy) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                } else {
                                    Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Unduh", maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun cleanSiteTitle(rawTitle: String, target: ParsedSourceTarget?): String {
    val cleaned = rawTitle
        .replace(Regex("\\s*[»|–—-]\\s*nhentai.*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s*[»|–—-]\\s*Shinigami.*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s*[»|–—-]\\s*Doujin\\s*Desu.*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s*[»|–—-]\\s*Komiku.*$", RegexOption.IGNORE_CASE), "")
        .replace(Regex("\\s*[»|–—-]\\s*Voratoon.*$", RegexOption.IGNORE_CASE), "")
        .trim()
    return cleaned.takeIf { it.isNotBlank() && it.length < 64 }
        ?: target?.shortLabel.orEmpty()
}

package com.example.data.remote

import com.example.data.local.PreferencesStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class CloudflareChallenge(
    val id: Long = System.currentTimeMillis(),
    val host: String,
    val targetUrl: String,
    val mangaId: String?,
    val reason: String
)

class CloudflareChallengeException(
    val host: String,
    val targetUrl: String,
    val mangaId: String?,
    message: String
) : IOException(message)

/**
 * Manages Cloudflare clearance cookies & User-Agent with:
 * - Immediate RAM synchronization + live DataStore observation (no stale init-only cookie)
 * - Per-host challenge coalescing (`pendingDeferreds` keyed by host, never globally)
 * - Non-blocking challenge queue (`activeChallenges`) so background challenges never hijack active reading
 */
class CloudflareSessionManager(
    private val preferencesStore: PreferencesStore
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var cookieHeader: String = ""
        private set

    @Volatile
    var userAgent: String = DEFAULT_MOBILE_UA
        private set

    private val _hasSession = MutableStateFlow(false)
    val hasSession: StateFlow<Boolean> = _hasSession.asStateFlow()

    private val _activeChallenges = MutableStateFlow<List<CloudflareChallenge>>(emptyList())
    val activeChallenges: StateFlow<List<CloudflareChallenge>> = _activeChallenges.asStateFlow()

    private val solveMutex = Mutex()
    private val pendingDeferreds = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    init {
        // Live collector keeps RAM cookieHeader & userAgent synchronized whenever DataStore changes
        // (e.g. from Browser tab, Solver sheet, or Settings).
        scope.launch {
            preferencesStore.preferences.collectLatest { prefs ->
                cookieHeader = prefs.cfCookie.trim()
                userAgent = prefs.cfUserAgent.trim().ifBlank { DEFAULT_MOBILE_UA }
                _hasSession.value = cookieHeader.isNotBlank()
            }
        }
    }

    suspend fun saveSession(cookie: String, ua: String) {
        val cleanCookie = cookie.trim()
        val cleanUa = ua.trim()
        if (cleanCookie.isNotBlank()) {
            cookieHeader = cleanCookie
        }
        if (cleanUa.isNotBlank()) {
            userAgent = cleanUa
        }
        _hasSession.value = cookieHeader.isNotBlank()
        preferencesStore.saveCloudflareSession(cookieHeader, userAgent)
    }

    suspend fun clearSession() {
        cookieHeader = ""
        userAgent = DEFAULT_MOBILE_UA
        _hasSession.value = false
        preferencesStore.clearCloudflareSession()
    }

    fun openManualSolver(
        mangaId: String? = null,
        host: String = DEFAULT_SITE_HOST,
        explicitUrl: String? = null
    ) {
        val cleanHost = normalizeHost(host)
        val rawUuid = mangaId?.let { MangaSource.parseShinigamiUuid(it) }.orEmpty()
        val url = when {
            !explicitUrl.isNullOrBlank() -> explicitUrl.trim()
            isShinigamiHost(cleanHost) && rawUuid.isNotBlank() -> "$SITE_BASE/series/$rawUuid"
            isShinigamiHost(cleanHost) -> "$SITE_BASE/"
            else -> "https://$cleanHost/"
        }
        com.example.util.AppDebugLogger.info(
            tag = "Cloudflare",
            message = "Membuka solver untuk $cleanHost",
            details = "url=$url\nmangaId=${mangaId ?: "-"}"
        )
        scope.launch {
            solveMutex.withLock {
                pendingDeferreds.computeIfAbsent(cleanHost) { CompletableDeferred() }
                upsertChallengeLocked(
                    CloudflareChallenge(
                        host = cleanHost,
                        targetUrl = url,
                        mangaId = mangaId,
                        reason = "Verifikasi manual Cloudflare ($cleanHost)"
                    )
                )
            }
        }
    }

    /**
     * Suspends calling API/download coroutines for a SPECIFIC host until the user solves
     * that host's WebView challenge. Coalesces concurrent triggers per host only.
     */
    suspend fun requestSolveAndAwait(
        host: String,
        mangaId: String?,
        targetUrl: String,
        reason: String
    ): Boolean {
        val cleanHost = normalizeHost(host.ifBlank { extractHost(targetUrl) })
        val deferred = solveMutex.withLock {
            val existing = pendingDeferreds[cleanHost]
            if (existing != null && !existing.isCompleted) {
                existing
            } else {
                val created = CompletableDeferred<Boolean>()
                pendingDeferreds[cleanHost] = created
                val rawUuid = mangaId?.let { MangaSource.parseShinigamiUuid(it) }.orEmpty()
                val solverUrl = when {
                    rawUuid.isNotBlank() && isShinigamiHost(cleanHost) -> "$SITE_BASE/series/$rawUuid"
                    isShinigamiHost(cleanHost) -> "$SITE_BASE/"
                    else -> targetUrl
                }
                com.example.util.AppDebugLogger.warn(
                    tag = "Cloudflare",
                    message = "Challenge diminta untuk $cleanHost",
                    details = "solverUrl=$solverUrl\nreason=$reason"
                )
                upsertChallengeLocked(
                    CloudflareChallenge(
                        host = cleanHost,
                        targetUrl = solverUrl,
                        mangaId = mangaId,
                        reason = reason
                    )
                )
                created
            }
        }
        return withTimeoutOrNull(CHALLENGE_TIMEOUT_MS) { deferred.await() } ?: run {
            dismissChallenge(cleanHost)
            false
        }
    }

    suspend fun completeChallenge(host: String, cookie: String, ua: String) {
        val cleanHost = normalizeHost(host)
        com.example.util.AppDebugLogger.info(
            tag = "Cloudflare",
            message = "Solver selesai untuk $cleanHost",
            details = "cookies=${com.example.util.AppDebugLogger.cookieNamesSummary(cookie)}"
        )
        // Save into global DataStore ONLY for Shinigami hosts so other sites never overwrite it
        if (isShinigamiHost(cleanHost) && (cookie.isNotBlank() || ua.isNotBlank())) {
            saveSession(cookie, ua)
        }
        solveMutex.withLock {
            removeChallengeLocked(cleanHost)
            pendingDeferreds.remove(cleanHost)?.complete(true)
        }
    }

    fun dismissChallenge(host: String) {
        val cleanHost = normalizeHost(host)
        com.example.util.AppDebugLogger.info("Cloudflare", "Solver ditutup untuk $cleanHost")
        scope.launch {
            solveMutex.withLock {
                removeChallengeLocked(cleanHost)
                pendingDeferreds.remove(cleanHost)?.complete(false)
            }
        }
    }

    private fun upsertChallengeLocked(challenge: CloudflareChallenge) {
        val current = _activeChallenges.value.filterNot { it.host == challenge.host }
        _activeChallenges.value = current + challenge
    }

    private fun removeChallengeLocked(host: String) {
        _activeChallenges.value = _activeChallenges.value.filterNot { it.host == host }
    }

    companion object {
        const val SITE_BASE = "https://s2.shinigami.mx"
        const val DEFAULT_SITE_HOST = "s2.shinigami.mx"
        private const val CHALLENGE_TIMEOUT_MS = 180_000L
        const val DEFAULT_MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        val SHINIGAMI_ALLOWED_SUFFIXES = setOf(
            "shinigami.mx",
            "shinigami.io",
            "shinigami.gg",
            "shinigami.to",
            "shinigami.asia",
            "shngm.id"
        )

        fun isShinigamiHost(host: String): Boolean {
            val h = normalizeHost(host)
            return SHINIGAMI_ALLOWED_SUFFIXES.any { suffix ->
                h == suffix || h.endsWith(".$suffix")
            }
        }

        fun normalizeHost(raw: String): String =
            raw.trim().lowercase(Locale.US).ifBlank { DEFAULT_SITE_HOST }

        fun extractHost(url: String): String =
            runCatching { URI(url).host.orEmpty() }.getOrDefault("")
                .trim().lowercase(Locale.US)
                .ifBlank { DEFAULT_SITE_HOST }
    }
}

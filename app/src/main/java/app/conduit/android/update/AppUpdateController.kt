package app.conduit.android.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import app.conduit.android.data.tr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Application-scoped coordinator for checking GitHub Releases, managing cached APK downloads,
 * respecting Data Saver & Wi-Fi-only constraints, and prompting installation.
 */
class AppUpdateController(
    private val context: Context,
    private val scope: CoroutineScope,
    val currentVersionName: String,
    val repo: String = UpdatePolicy.DEFAULT_REPO,
    private val notifier: UpdateNotificationSink = UpdateNotifier(context),
    private val isAppInForeground: () -> Boolean = { false },
    private val client: GitHubReleaseClient = GitHubReleaseClient(
        http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build(),
        repo = repo,
        userAgent = "Conduit-Android/${currentVersionName.ifBlank { "dev" }}",
    ),
) {
    private val appContext = context.applicationContext
    private val installedVersion: SemanticVersion? = SemanticVersion.parse(currentVersionName)
    private val store = UpdateSettingsStore(appContext)

    val settings: StateFlow<UpdateSettingsValues> = store.values

    private val _networkState = MutableStateFlow(readNetworkState())
    val networkState: StateFlow<UpdateNetworkState> = _networkState.asStateFlow()

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _lastCheckedAtMillis = MutableStateFlow(store.lastCheckedAtMillis())
    val lastCheckedAtMillis: StateFlow<Long> = _lastCheckedAtMillis.asStateFlow()

    /** True when a newer version is available, downloading, or ready to install (drives nav badge). */
    val hasAvailableUpdate: StateFlow<Boolean> = state
        .map { it.hasPendingUpdate() }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    /** Guards against re-prompting installation repeatedly in the same process for one release. */
    @Volatile
    private var autoPromptedTag: String? = null

    init {
        // Delete any stale/installed APK files on startup and restore any previously
        // discovered newer release so the badge and banner survive app restarts.
        scope.launch {
            withContext(Dispatchers.IO) {
                UpdateCache.sweepStaleFiles(appContext.cacheDir, installedVersion)
            }
            restoreCachedReleaseIfNewer()
        }
    }

    /**
     * Called when the main app opens and is unlocked.
     * Cleans stale cached APKs, refreshes connectivity/Data Saver status, and performs a
     * throttled periodic update check against GitHub Releases.
     */
    fun onAppOpened() {
        refreshNetworkState()
        scope.launch(Dispatchers.IO) {
            UpdateCache.sweepStaleFiles(appContext.cacheDir, installedVersion)
        }
        val now = System.currentTimeMillis()
        if (UpdatePolicy.shouldRunPeriodicCheck(store.lastCheckedAtMillis(), now) && _networkState.value.isOnline) {
            checkForUpdates(manual = false)
        } else {
            // Re-evaluate a previously discovered update if network conditions improved (e.g., Wi-Fi joined).
            maybeAutoDownloadCurrentAvailable()
        }
    }

    /**
     * Called on Activity resume: refreshes Data Saver / Wi-Fi state, and if the user just
     * returned from granting "Install unknown apps", immediately continues the install.
     */
    fun onAppResumed() {
        refreshNetworkState()
        val current = _state.value
        if (current is UpdateState.NeedsInstallPermission && ApkInstaller.canRequestPackageInstalls(appContext)) {
            val file = File(current.apkPath)
            if (file.isFile && file.length() > 0L) {
                _state.value = UpdateState.ReadyToInstall(current.release, current.apkPath)
                launchInstaller(current.release, file)
            } else {
                _state.value = UpdateState.Available(current.release, deferredReason = currentDeferredReason())
            }
        }
    }

    /** Refreshes online/Wi-Fi/Data Saver state from Android's [ConnectivityManager]. */
    fun refreshNetworkState() {
        val next = readNetworkState()
        _networkState.value = next
        val current = _state.value
        if (current is UpdateState.Available) {
            val decision = UpdatePolicy.autoDownloadDecision(settings.value, next)
            when (decision) {
                AutoDownloadDecision.Allow -> downloadUpdate(current.release)
                AutoDownloadDecision.Disabled -> {
                    if (current.deferredReason != null) {
                        _state.value = current.copy(deferredReason = null)
                    }
                }

                is AutoDownloadDecision.Deferred -> {
                    if (current.deferredReason != decision.reason) {
                        _state.value = current.copy(deferredReason = decision.reason)
                    }
                }
            }
        }
    }

    /** Checks GitHub Releases for the currently selected channel. */
    fun checkForUpdates(manual: Boolean = true) {
        if (downloadJob?.isActive == true) return
        if (checkJob?.isActive == true) return

        refreshNetworkState()
        val channel = settings.value.channel
        val previousState = _state.value
        if (manual) {
            _state.value = UpdateState.Checking
        }

        checkJob = scope.launch {
            val etag = if (manual) null else store.cachedEtag(channel)
            val result = client.fetchLatestRelease(channel = channel, etag = etag)
            val now = System.currentTimeMillis()

            when (result) {
                ReleaseFetchResult.NotModified -> {
                    store.setLastCheckedAtMillis(now)
                    _lastCheckedAtMillis.value = now
                    val cached = store.cachedRelease(channel)
                    applyReleaseResult(cached, now, manual)
                }

                is ReleaseFetchResult.Fetched -> {
                    store.setLastCheckedAtMillis(now)
                    _lastCheckedAtMillis.value = now
                    store.saveChannelCache(channel, result.etag, result.release)
                    applyReleaseResult(result.release, now, manual)
                }

                is ReleaseFetchResult.Failed -> {
                    if (manual) {
                        val existingRelease = when (previousState) {
                            is UpdateState.Available -> previousState.release
                            is UpdateState.ReadyToInstall -> previousState.release
                            is UpdateState.NeedsInstallPermission -> previousState.release
                            is UpdateState.Error -> previousState.release
                            else -> null
                        }
                        _state.value = UpdateState.Error(result.message, release = existingRelease)
                    } else if (previousState is UpdateState.Idle) {
                        // Background checks stay quiet when offline or temporarily unreachable.
                        _state.value = UpdateState.Idle
                    }
                }
            }
        }
    }

    /** Downloads [release] into the app cache, verifies SHA-256 + package info, and prompts install. */
    fun downloadUpdate(release: AppRelease) {
        startDownload(release, cancelRunningCheck = true)
    }

    private fun startDownload(release: AppRelease, cancelRunningCheck: Boolean) {
        if (downloadJob?.isActive == true) return
        if (cancelRunningCheck) {
            checkJob?.cancel()
            checkJob = null
        }

        downloadJob = scope.launch {
            _state.value = UpdateState.Downloading(
                release = release,
                bytesDownloaded = 0L,
                totalBytes = release.apkAsset.sizeBytes,
            )
            notifier.showProgress(release, 0L, release.apkAsset.sizeBytes)
            try {
                val expectedSha256 = client.resolveExpectedSha256(release)
                val apkFile = client.downloadApk(
                    release = release,
                    cacheDir = appContext.cacheDir,
                    expectedSha256 = expectedSha256,
                ) { downloaded, total ->
                    _state.value = UpdateState.Downloading(
                        release = release,
                        bytesDownloaded = downloaded,
                        totalBytes = total,
                    )
                    notifier.showProgress(release, downloaded, total)
                }

                val validation = withContext(Dispatchers.IO) {
                    ApkInstaller.verifyApkArchive(appContext, apkFile)
                }
                if (validation is ApkValidationResult.Invalid) {
                    apkFile.delete()
                    notifier.cancel()
                    _state.value = UpdateState.Error(validation.reason, release = release)
                    return@launch
                }

                _state.value = UpdateState.ReadyToInstall(release = release, apkPath = apkFile.absolutePath)
                if (isAppInForeground()) {
                    notifier.cancel()
                    autoPromptedTag = release.tagName
                    promptInstall(release, apkFile)
                } else {
                    notifier.showReadyToInstall(release, apkFile)
                }
            } catch (e: CancellationException) {
                notifier.cancel()
                val current = _state.value
                if (current is UpdateState.Downloading) {
                    _state.value = UpdateState.Available(release, deferredReason = currentDeferredReason())
                }
                throw e
            } catch (e: Exception) {
                notifier.cancel()
                val reason = e.message?.takeIf { it.isNotBlank() } ?: tr("Update download failed.")
                _state.value = UpdateState.Error(reason, release = release)
            }
        }
    }

    /** Cancels an active download and returns to the available state. */
    fun cancelDownload() {
        val current = _state.value
        downloadJob?.cancel()
        downloadJob = null
        notifier.cancel()
        if (current is UpdateState.Downloading) {
            _state.value = UpdateState.Available(current.release, deferredReason = currentDeferredReason())
        }
    }

    /** Triggers installation of the downloaded APK (or asks for unknown-apps permission first). */
    fun installReadyUpdate() {
        val (release, path) = when (val current = _state.value) {
            is UpdateState.ReadyToInstall -> current.release to current.apkPath
            is UpdateState.NeedsInstallPermission -> current.release to current.apkPath
            else -> return
        }
        val file = File(path)
        if (!file.isFile || file.length() <= 0L) {
            _state.value = UpdateState.Available(release, deferredReason = currentDeferredReason())
            return
        }
        promptInstall(release, file)
    }

    /** Opens Android's "Install unknown apps" settings page for Conduit. */
    fun openInstallPermissionSettings() {
        ApkInstaller.openInstallPermissionSettings(appContext)
    }

    /** Dismisses the in-app install-permission prompt while keeping the downloaded APK ready. */
    fun dismissInstallPermissionPrompt() {
        val current = _state.value
        if (current is UpdateState.NeedsInstallPermission) {
            _state.value = UpdateState.ReadyToInstall(current.release, current.apkPath)
        }
    }

    fun setAutoUpdateEnabled(enabled: Boolean) {
        store.setAutoUpdateEnabled(enabled)
        refreshNetworkState()
        maybeAutoDownloadCurrentAvailable()
    }

    fun setWifiOnly(wifiOnly: Boolean) {
        store.setWifiOnly(wifiOnly)
        refreshNetworkState()
        maybeAutoDownloadCurrentAvailable()
    }

    fun setChannel(channel: UpdateChannel) {
        if (settings.value.channel == channel) return
        store.setChannel(channel)
        downloadJob?.cancel()
        downloadJob = null
        checkJob?.cancel()
        checkJob = null
        autoPromptedTag = null
        notifier.cancel()
        scope.launch(Dispatchers.IO) {
            UpdateCache.clearAll(appContext.cacheDir)
        }
        _state.value = UpdateState.Idle
        checkForUpdates(manual = true)
    }

    private suspend fun applyReleaseResult(release: AppRelease?, checkedAtMillis: Long, manual: Boolean) {
        val installed = installedVersion
        if (release == null || installed == null || !UpdatePolicy.isNewer(installed, release.version)) {
            withContext(Dispatchers.IO) { UpdateCache.clearAll(appContext.cacheDir) }
            notifier.cancel()
            _state.value = UpdateState.UpToDate(checkedAtMillis)
            return
        }

        // Reuse an already-downloaded, valid APK for this exact release instead of downloading again.
        val cachedApk = withContext(Dispatchers.IO) {
            val existing = UpdateCache.findCachedApk(appContext.cacheDir, release.version) ?: return@withContext null
            when (ApkInstaller.verifyApkArchive(appContext, existing)) {
                ApkValidationResult.Valid -> existing
                is ApkValidationResult.Invalid -> {
                    existing.delete()
                    null
                }
            }
        }

        if (cachedApk != null) {
            _state.value = UpdateState.ReadyToInstall(release = release, apkPath = cachedApk.absolutePath)
            val decision = UpdatePolicy.autoDownloadDecision(settings.value, _networkState.value)
            if (decision == AutoDownloadDecision.Allow && (manual || autoPromptedTag != release.tagName)) {
                if (isAppInForeground()) {
                    notifier.cancel()
                    autoPromptedTag = release.tagName
                    promptInstall(release, cachedApk)
                } else {
                    notifier.showReadyToInstall(release, cachedApk)
                }
            }
            return
        }

        when (val decision = UpdatePolicy.autoDownloadDecision(settings.value, _networkState.value)) {
            AutoDownloadDecision.Allow -> startDownload(release, cancelRunningCheck = false)
            AutoDownloadDecision.Disabled -> {
                _state.value = UpdateState.Available(release = release, deferredReason = null)
            }

            is AutoDownloadDecision.Deferred -> {
                _state.value = UpdateState.Available(release = release, deferredReason = decision.reason)
            }
        }
    }

    private suspend fun restoreCachedReleaseIfNewer() {
        if (_state.value != UpdateState.Idle) return
        val installed = installedVersion ?: return
        val cached = store.cachedRelease(settings.value.channel) ?: return
        if (!UpdatePolicy.isNewer(installed, cached.version)) return

        val cachedApk = withContext(Dispatchers.IO) {
            val existing = UpdateCache.findCachedApk(appContext.cacheDir, cached.version) ?: return@withContext null
            when (ApkInstaller.verifyApkArchive(appContext, existing)) {
                ApkValidationResult.Valid -> existing
                is ApkValidationResult.Invalid -> {
                    existing.delete()
                    null
                }
            }
        }
        if (_state.value != UpdateState.Idle) return
        if (cachedApk != null) {
            _state.value = UpdateState.ReadyToInstall(release = cached, apkPath = cachedApk.absolutePath)
        } else {
            _state.value = UpdateState.Available(release = cached, deferredReason = currentDeferredReason())
        }
    }

    private fun maybeAutoDownloadCurrentAvailable() {
        val current = _state.value as? UpdateState.Available ?: return
        val decision = UpdatePolicy.autoDownloadDecision(settings.value, _networkState.value)
        when (decision) {
            AutoDownloadDecision.Allow -> downloadUpdate(current.release)
            AutoDownloadDecision.Disabled -> {
                if (current.deferredReason != null) {
                    _state.value = current.copy(deferredReason = null)
                }
            }

            is AutoDownloadDecision.Deferred -> {
                if (current.deferredReason != decision.reason) {
                    _state.value = current.copy(deferredReason = decision.reason)
                }
            }
        }
    }

    private fun promptInstall(release: AppRelease, apkFile: File) {
        if (!ApkInstaller.canRequestPackageInstalls(appContext)) {
            _state.value = UpdateState.NeedsInstallPermission(release = release, apkPath = apkFile.absolutePath)
            return
        }
        launchInstaller(release, apkFile)
    }

    private fun launchInstaller(release: AppRelease, apkFile: File) {
        notifier.cancel()
        val launched = ApkInstaller.launchInstall(appContext, apkFile)
        if (!launched) {
            _state.value = UpdateState.Error(tr("Could not open Android's package installer."), release = release)
        }
    }

    private fun currentDeferredReason(): AutoDownloadDeferredReason? =
        (UpdatePolicy.autoDownloadDecision(settings.value, _networkState.value) as? AutoDownloadDecision.Deferred)?.reason

    private fun readNetworkState(): UpdateNetworkState {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return UpdateNetworkState()
        val active = cm.activeNetwork
        val caps = active?.let { cm.getNetworkCapabilities(it) }
        val online = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        val wifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val unmetered = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val dataSaver = cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        return UpdateNetworkState(
            isOnline = online,
            isWifi = wifi,
            isUnmetered = unmetered,
            isDataSaverEnabled = dataSaver,
        )
    }
}

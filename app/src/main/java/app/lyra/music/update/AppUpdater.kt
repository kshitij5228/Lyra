package app.lyra.music.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import app.lyra.music.BuildConfig
import app.lyra.music.data.LyraHttpPool
import app.lyra.music.data.NetworkMonitor
import app.lyra.music.data.diagnostics.DiagnosticLog
import app.lyra.music.data.storage.commitSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.LocalDate
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

internal sealed interface UpdateState {
    data object Unconfigured : UpdateState
    data object Idle : UpdateState
    data class Checking(val required: Boolean = false) : UpdateState
    data object Current : UpdateState
    data class Available(val release: GitHubRelease) : UpdateState
    data class Downloading(val release: GitHubRelease, val done: Long, val total: Long) : UpdateState
    data class Ready(val release: GitHubRelease, val file: File) : UpdateState
    data class Failed(
        val release: GitHubRelease? = null,
        val reason: FailureReason = FailureReason.GENERAL,
        val required: Boolean = release?.required == true,
    ) : UpdateState
    enum class FailureReason { GENERAL, INSUFFICIENT_STORAGE }
    data class Notes(val release: GitHubRelease) : UpdateState
    data class PlayChecking(val required: Boolean = false) : UpdateState
    data class PlayAvailable(val versionCode: Int, val required: Boolean) : UpdateState
    data class PlayDownloading(val downloaded: Long, val total: Long, val required: Boolean = false) : UpdateState
    data class PlayReady(val required: Boolean = false) : UpdateState
    data class PlayFailed(val required: Boolean = false) : UpdateState
}

internal val UpdateState.required: Boolean
    get() = when (this) {
        is UpdateState.Checking -> required
        is UpdateState.Failed -> required || release?.required == true
        is UpdateState.PlayChecking -> required
        is UpdateState.PlayAvailable -> required
        is UpdateState.PlayDownloading -> required
        is UpdateState.PlayReady -> required
        is UpdateState.PlayFailed -> required
        is UpdateState.Available -> release.required
        is UpdateState.Downloading -> release.required
        is UpdateState.Ready -> release.required
        else -> false
    }

internal val UpdateState.canDismiss: Boolean get() = !required
internal val UpdateState.canCancelDownload: Boolean get() = this is UpdateState.Downloading && canDismiss
internal val UpdateState.canClosePlayDownload: Boolean get() = this is UpdateState.PlayDownloading && canDismiss

internal class PlayUpdateRequirement {
    var required: Boolean = false
        private set

    fun retain(candidate: Boolean): Boolean {
        required = required || candidate
        return required
    }

    fun apply(next: UpdateState): UpdateState {
        if (next == UpdateState.Idle || next == UpdateState.Current || next == UpdateState.Unconfigured) {
            clear()
            return next
        }
        val isRequired = retain(next.required)
        return when (next) {
            is UpdateState.PlayChecking -> next.copy(required = isRequired)
            is UpdateState.PlayAvailable -> next.copy(required = isRequired)
            is UpdateState.PlayDownloading -> next.copy(required = isRequired)
            is UpdateState.PlayReady -> next.copy(required = isRequired)
            is UpdateState.PlayFailed -> next.copy(required = isRequired)
            else -> next
        }
    }

    fun clear() { required = false }
}

/** Independent of the player and Spotify credentials; one operation per application process. */
internal class AppUpdater private constructor(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val client = LyraHttpPool.baseClient.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.MILLISECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private val playManager: AppUpdateManager? by lazy {
        if (BuildConfig.UPDATE_CHANNEL == "play") {
            AppUpdateManagerFactory.create(app).also { it.registerListener(playInstallListener) }
        } else null
    }
    private val mutable = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state = mutable.asStateFlow()
    private val newer = MutableStateFlow<GitHubRelease?>(null)

    /** A newer release than this one, once a check has found it, whether or not its prompt was put off. */
    val pendingRelease = newer.asStateFlow()
    private var job: Job? = null
    private val activeCall = AtomicReference<Call?>()
    private val playRequirement = PlayUpdateRequirement()
    private var pendingPlayInfo: AppUpdateInfo? = null
    private val directory get() = File(app.cacheDir, "updates").apply { mkdirs() }
    private val preferences = app.getSharedPreferences("app_updates", Context.MODE_PRIVATE)
    private val trustedMetadataKeys by lazy { runCatching { parseTrustedUpdateKeys(BuildConfig.UPDATE_METADATA_KEYS) }.getOrDefault(emptyMap()) }
    private val redirectPolicy = TrustedUpdateRedirectPolicy(TRUSTED_UPDATE_HOSTS, MAX_REDIRECTS)
    private val rollbackStore: UpdateRollbackStore = SharedPrefsUpdateRollbackStore(preferences)
    private val releaseLoader by lazy {
        AuthenticatedReleaseLoader(
            repository = GitHubRelease.REPOSITORY,
            expectedPackage = app.packageName,
            expectedChannel = BuildConfig.UPDATE_CHANNEL,
            installedVersionCode = BuildConfig.VERSION_CODE.toLong(),
            installedVersionName = BuildConfig.VERSION_NAME,
            verifier = trustedMetadataKeys.takeIf { it.isNotEmpty() }?.let { SignedUpdateManifestVerifier(it) },
            rollbackStore = rollbackStore,
            fetchApiJson = { targetUrl ->
                fetchBytes(targetUrl, "application/vnd.github+json", 2 * 1024 * 1024, allowNotFound = true)
                    ?.toString(Charsets.UTF_8)
            },
            fetchManifestJson = { manifestUrl ->
                fetchBytes(manifestUrl, "application/json", 64 * 1024)
                    ?.toString(Charsets.UTF_8)
            },
        )
    }
    private val source: UpdateSource = GitHubUpdateSource(
        repository = GitHubRelease.REPOSITORY,
        loadLatest = { url -> releaseLoader.loadLatestCandidate(url) },
        loadNotes = { url -> releaseLoader.loadInstalledReleaseNotes(url) },
    )

    val isConfigured: Boolean
        get() = BuildConfig.UPDATE_CHANNEL == "play" || (BuildConfig.UPDATE_CHANNEL == "direct" && source.configured)

    fun check(manual: Boolean = false) {
        if (!isConfigured) {
            newer.value = null
            preferences.edit()
                .remove("hidden_version")
                .remove("hidden_date")
                .apply()
            playRequirement.clear()
            mutable.value = if (manual) UpdateState.Unconfigured else UpdateState.Idle
            return
        }
        if (BuildConfig.UPDATE_CHANNEL == "play") {
            checkPlay(manual)
            return
        }
        if (job?.isActive == true || (!manual && mutable.value != UpdateState.Idle)) return
        if (!NetworkMonitor.online.value) {
            if (manual) mutable.value = UpdateState.Failed(required = mutable.value.required)
            return
        }
        val wasRequired = mutable.value.required
        if (manual) mutable.value = UpdateState.Checking(required = wasRequired)
        job = scope.launch {
            try {
                val release = withContext(Dispatchers.IO) { source.latest() }
                val installed = Version.parse(BuildConfig.VERSION_NAME)
                if (release != null && installed != null && Version.parse(release.tag)!! > installed) {
                    newer.value = release
                    val due = UpdateReminder.isDue(release.tag, preferences.getString("hidden_version", null),
                        preferences.getString("hidden_date", null))
                    if (manual || release.required || due) mutable.value = UpdateState.Available(release)
                    else showNotesAfterUpgrade()
                } else if (manual) {
                    mutable.value = UpdateState.Current
                } else {
                    showNotesAfterUpgrade()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (manual) mutable.value = UpdateState.Failed(required = wasRequired) }
        }
    }

    private fun checkPlay(manual: Boolean) {
        val manager = playManager ?: return
        val wasRequired = playRequirement.required || mutable.value.required
        if (manual) publishPlay(UpdateState.PlayChecking(wasRequired))
        manager.appUpdateInfo
            .addOnSuccessListener { info ->
                val available = info.updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE &&
                    info.availableVersionCode() > BuildConfig.VERSION_CODE
                when {
                    available -> {
                        pendingPlayInfo = info
                        publishPlay(UpdateState.PlayAvailable(
                            versionCode = info.availableVersionCode(),
                            required = playRequirement.retain(info.updatePriority() >= 4),
                        ))
                    }
                    info.updateAvailability() == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS -> {
                        pendingPlayInfo = info
                        publishPlay(UpdateState.PlayAvailable(info.availableVersionCode(), required = playRequirement.retain(true)))
                    }
                    info.installStatus() == InstallStatus.DOWNLOADED -> publishPlay(
                        UpdateState.PlayReady(playRequirement.retain(info.updatePriority() >= 4)),
                    )
                    info.installStatus() == InstallStatus.DOWNLOADING -> publishPlay(UpdateState.PlayDownloading(
                        info.bytesDownloaded(), info.totalBytesToDownload(), playRequirement.retain(info.updatePriority() >= 4),
                    ))
                    manual -> publishPlay(UpdateState.Current)
                    else -> publishPlay(UpdateState.Idle)
                }
            }
            .addOnFailureListener { error ->
                DiagnosticLog.record("update-play", "availability check failed (${error.javaClass.simpleName})", DiagnosticLog.Level.WARNING)
                if (manual) publishPlay(UpdateState.PlayFailed(playRequirement.retain(wasRequired)))
            }
    }

    private fun publishPlay(next: UpdateState) {
        if (next == UpdateState.Idle || next == UpdateState.Current || next == UpdateState.Unconfigured) pendingPlayInfo = null
        mutable.value = playRequirement.apply(next)
    }

    fun startPlayUpdate(
        update: UpdateState.PlayAvailable,
        launcher: ActivityResultLauncher<IntentSenderRequest>,
    ) {
        val manager = playManager ?: return
        val info = pendingPlayInfo
        if (info == null) {
            publishPlay(UpdateState.PlayFailed(update.required))
            return
        }
        val type = if (update.required) AppUpdateType.IMMEDIATE else AppUpdateType.FLEXIBLE
        val options = AppUpdateOptions.newBuilder(type).build()
        if (!info.isUpdateTypeAllowed(options)) {
            publishPlay(UpdateState.PlayFailed(update.required))
            return
        }
        val started = runCatching { manager.startUpdateFlowForResult(info, launcher, options) }
            .onFailure { error ->
                DiagnosticLog.record("update-play", "update flow failed (${error.javaClass.simpleName})", DiagnosticLog.Level.WARNING)
            }
            .getOrDefault(false)
        if (!started) publishPlay(UpdateState.PlayFailed(update.required))
    }

    fun completePlayUpdate() {
        playManager?.completeUpdate()?.addOnFailureListener { error ->
            DiagnosticLog.record("update-play", "install completion failed (${error.javaClass.simpleName})", DiagnosticLog.Level.WARNING)
            publishPlay(UpdateState.PlayFailed(playRequirement.required))
        }
    }

    private val playInstallListener = InstallStateUpdatedListener { install ->
        when (install.installStatus()) {
            InstallStatus.DOWNLOADING -> publishPlay(UpdateState.PlayDownloading(
                install.bytesDownloaded(), install.totalBytesToDownload(), playRequirement.required,
            ))
            InstallStatus.DOWNLOADED -> publishPlay(UpdateState.PlayReady(playRequirement.required))
            InstallStatus.INSTALLED -> publishPlay(UpdateState.Idle)
            InstallStatus.FAILED -> publishPlay(UpdateState.PlayFailed(playRequirement.required))
            InstallStatus.CANCELED -> checkPlay(manual = true)
        }
    }

    private suspend fun showNotesAfterUpgrade() {
        val installedVersion = BuildConfig.VERSION_NAME
        val previous = preferences.getString("seen_version", null)
        if (previous == null) {
            preferences.edit().putString("seen_version", installedVersion).apply()
            return
        }
        if (previous == installedVersion) return
        val release = withContext(Dispatchers.IO) { source.installedVersion(installedVersion) }
        if (release != null && release.notes.isNotBlank()) {
            mutable.value = UpdateState.Notes(release)
        } else {
            preferences.edit().putString("seen_version", installedVersion).apply()
        }
    }

    /** Reads only HTTPS URLs on the allowlist, revalidating each redirect and stripping credentials. */
    private fun fetchBytes(url: String, accept: String, maximumBytes: Int, allowNotFound: Boolean = false): ByteArray? {
        var next = redirectPolicy.initial(url)
        val visited = mutableSetOf<String>()
        repeat(MAX_REDIRECTS + 1) { redirectIndex ->
            if (!visited.add(next.toString())) throw IOException("Update redirect loop")
            val currentUrl = next
            val call = client.newCall(request(currentUrl.toString()).header("Accept", accept).build())
            activeCall.set(call)
            try {
                call.execute().use { response ->
                    if (response.code == 404 && allowNotFound) return null
                    if (response.code in REDIRECT_CODES) {
                        next = redirectPolicy.resolve(currentUrl, response.header("Location"), redirectIndex, visited)
                        return@repeat
                    }
                    if (!response.isSuccessful) throw IOException("Update request failed with HTTP ${response.code}")
                    val body = response.body
                    if (body.contentLength() > maximumBytes) throw IOException("Update response too large")
                    val contentType = body.contentType()?.toString()?.substringBefore(';')?.lowercase()
                    if (contentType != null && contentType !in ALLOWED_UPDATE_CONTENT_TYPES) throw IOException("Unexpected update content type")
                    val bytes = body.byteStream().use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (output.size() <= maximumBytes) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    if (bytes.size > maximumBytes) throw IOException("Update response too large")
                    return bytes
                }
            } finally { activeCall.compareAndSet(call, null) }
        }
        throw IOException("Unable to follow update redirect")
    }

    fun download(release: GitHubRelease) {
        if (!isConfigured) return
        val asset = release.apk ?: return
        if (job?.isActive == true) return
        if (app.cacheDir.usableSpace < asset.bytes.coerceAtLeast(1L)) {
            DiagnosticLog.record("update", "insufficient cache space for download", DiagnosticLog.Level.WARNING)
            mutable.value = UpdateState.Failed(release, UpdateState.FailureReason.INSUFFICIENT_STORAGE)
            return
        }
        mutable.value = UpdateState.Downloading(release, 0, asset.bytes)
        job = scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    directory.listFiles()?.forEach { it.delete() }
                    val target = File.createTempFile("lyra-", ".apk", directory)
                    try {
                        downloadApk(asset, target, release)
                        coroutineContext.ensureActive()
                        verifyArchive(target, release)
                        target
                    } catch (failure: Throwable) {
                        target.delete()
                        throw failure
                    }
                }
                mutable.value = UpdateState.Ready(release, file)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                coroutineContext.ensureActive()
                DiagnosticLog.record(
                    "update", "download failed (${failure.javaClass.simpleName})", DiagnosticLog.Level.WARNING,
                )
                val reason = if (failure is IOException && app.cacheDir.usableSpace < asset.bytes.coerceAtLeast(1L)) {
                    UpdateState.FailureReason.INSUFFICIENT_STORAGE
                } else UpdateState.FailureReason.GENERAL
                mutable.value = UpdateState.Failed(release, reason)
            }
        }
    }

    private suspend fun downloadApk(asset: ReleaseApk, target: File, release: GitHubRelease) {
        var next = redirectPolicy.initial(asset.url)
        val visited = mutableSetOf<String>()
        repeat(MAX_REDIRECTS + 1) { redirectIndex ->
            if (!visited.add(next.toString())) throw IOException("APK redirect loop")
            val currentUrl = next
            val call = client.newCall(request(currentUrl.toString()).header("Accept", "application/vnd.android.package-archive").build())
            activeCall.set(call)
            try {
                call.execute().use { response ->
                    if (response.code in REDIRECT_CODES) {
                        next = redirectPolicy.resolve(currentUrl, response.header("Location"), redirectIndex, visited)
                        return@repeat
                    }
                    if (!response.isSuccessful) throw IOException("APK request failed with HTTP ${response.code}")
                    val body = response.body
                    if (body.contentLength() > MAX_APK_BYTES || (body.contentLength() >= 0 && body.contentLength() != asset.bytes)) {
                        throw IOException("APK content length differs")
                    }
                    val contentType = body.contentType()?.toString()?.substringBefore(';')?.lowercase()
                    if (contentType != null && contentType !in setOf("application/octet-stream", "application/vnd.android.package-archive")) {
                        throw IOException("Unexpected APK content type")
                    }
                    var done = 0L
                    var lastProgress = 0L
                    val digest = MessageDigest.getInstance("SHA-256")
                    body.byteStream().use { input -> target.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            coroutineContext.ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            done += count
                            if (done > MAX_APK_BYTES || done > asset.bytes) throw IOException("APK exceeds authenticated size")
                            output.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - lastProgress >= 150) {
                                mutable.value = UpdateState.Downloading(release, done, asset.bytes)
                                lastProgress = now
                            }
                        }
                    } }
                    if (done != asset.bytes) throw IOException("Incomplete APK")
                    val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                    if (asset.sha256 == null || actual != asset.sha256) throw IOException("APK digest differs")
                    return
                }
            } finally { activeCall.compareAndSet(call, null) }
        }
        throw IOException("Unable to follow APK redirect")
    }

    @Suppress("DEPRECATION")
    private fun verifyArchive(file: File, release: GitHubRelease) {
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val archive = app.packageManager.getPackageArchiveInfo(file.path, flags) ?: throw IOException("Invalid APK")
        val installed = app.packageManager.getPackageInfo(app.packageName, flags)
        val archiveVersionCode = PackageInfoCompat.getLongVersionCode(archive)
        if (archive.packageName != app.packageName || archiveVersionCode <= PackageInfoCompat.getLongVersionCode(installed) ||
            (release.versionCode > 0 && archiveVersionCode != release.versionCode) ||
            Version.parse(archive.versionName.orEmpty())?.compareTo(Version.parse(release.tag)!!) != 0)
            throw IOException("APK does not match this update")
        fun signatures(info: PackageInfo): Set<String> {
            val certificates = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
            return certificates.orEmpty().map { signature ->
                MessageDigest.getInstance("SHA-256").digest(signature.toByteArray()).joinToString("") { "%02x".format(it.toInt() and 255) }
            }.toSet()
        }
        val current = signatures(installed)
        if (current.isEmpty() || current != signatures(archive)) throw IOException("APK signing certificate differs")
    }

    /** Brings back the prompt for the newer release found earlier, after it was put off. */
    fun reopen() {
        if (!isConfigured) return
        val release = newer.value ?: return
        when (mutable.value) {
            UpdateState.Idle, UpdateState.Current, UpdateState.Unconfigured, is UpdateState.Failed ->
                mutable.value = UpdateState.Available(release)
            else -> Unit
        }
    }

    fun installerFailed() {
        val current = mutable.value as? UpdateState.Ready ?: return
        mutable.value = UpdateState.Failed(current.release)
    }

    fun dismiss() {
        if (!mutable.value.canDismiss) return
        when (val current = mutable.value) {
            is UpdateState.Notes -> {
                preferences.edit()
                    .putString("seen_version", BuildConfig.VERSION_NAME)
                    .apply()
            }
            else -> Unit
        }
        job?.cancel()
        activeCall.getAndSet(null)?.cancel()
        mutable.value = UpdateState.Idle
        playRequirement.clear()
    }

    fun dontRemindToday() {
        if (!mutable.value.canDismiss) return
        val release = when (val current = mutable.value) {
            is UpdateState.Available -> current.release
            is UpdateState.Downloading -> current.release
            is UpdateState.Ready -> current.release
            is UpdateState.Failed -> current.release
            is UpdateState.Notes -> current.release
            else -> null
        }
        if (release != null) preferences.edit()
            .putString("hidden_version", release.tag)
            .putString("hidden_date", LocalDate.now().toString())
            .apply()
        dismiss()
    }

    private fun request(url: String) = Request.Builder().url(url)
        .header("User-Agent", "LYRA/${BuildConfig.VERSION_NAME}")

    companion object {
        private const val MAX_APK_BYTES = 512L * 1024 * 1024
        private const val MAX_REDIRECTS = 5
        private val TRUSTED_UPDATE_HOSTS = setOf(
            "api.github.com", "github.com", "release-assets.githubusercontent.com",
            "objects.githubusercontent.com", "github-releases.githubusercontent.com",
        )
        private val REDIRECT_CODES = setOf(301, 302, 303, 307, 308)
        private val ALLOWED_UPDATE_CONTENT_TYPES = setOf(
            "application/json", "application/octet-stream", "application/vnd.android.package-archive",
        )
        @Volatile private var instance: AppUpdater? = null
        fun get(context: Context): AppUpdater = instance ?: synchronized(this) {
            instance ?: AppUpdater(context).also { instance = it }
        }
    }
}

internal interface UpdateRollbackStore {
    var highestVerifiedVersionCode: Long
}

internal class SharedPrefsUpdateRollbackStore(
    private val preferences: android.content.SharedPreferences,
) : UpdateRollbackStore {
    var lastCommitSucceeded: Boolean = true
        private set

    override var highestVerifiedVersionCode: Long
        get() = preferences.getLong(KEY_HIGHEST_VERIFIED, 0L)
        set(value) {
            val committed = preferences.commitSync { putLong(KEY_HIGHEST_VERIFIED, value) }
            lastCommitSucceeded = committed
            if (!committed) {
                runCatching {
                    DiagnosticLog.record(
                        "update",
                        "failed to commit highest verified version code",
                        DiagnosticLog.Level.WARNING,
                    )
                }
            }
        }

    private companion object {
        const val KEY_HIGHEST_VERIFIED = "highest_verified_version_code"
    }
}

internal class AuthenticatedReleaseLoader(
    private val repository: String,
    private val expectedPackage: String,
    private val expectedChannel: String,
    private val installedVersionCode: Long,
    private val installedVersionName: String,
    private val verifier: SignedUpdateManifestVerifier?,
    private val rollbackStore: UpdateRollbackStore,
    private val fetchApiJson: (String) -> String?,
    private val fetchManifestJson: (String) -> String?,
) {
    fun loadLatestCandidate(url: String): GitHubRelease? =
        loadVerifiedRelease(url = url, isReleaseNotesOnly = false)

    fun loadInstalledReleaseNotes(url: String): GitHubRelease? =
        loadVerifiedRelease(url = url, isReleaseNotesOnly = true)

    private fun loadVerifiedRelease(url: String, isReleaseNotesOnly: Boolean): GitHubRelease? {
        val activeVerifier = verifier ?: throw IOException("Signed update metadata keys are not configured")
        val apiJson = fetchApiJson(url) ?: return null
        val candidate = GitHubRelease.candidate(apiJson, repository)
            ?: throw IOException("Release is missing an unambiguous signed LYRA update manifest")

        if (isReleaseNotesOnly) {
            val expectedVersion = Version.parse(installedVersionName)
                ?: throw IOException("Invalid installed version")
            val candidateVersion = Version.parse(candidate.versionName)
                ?: throw IOException("Invalid release notes version")
            if (candidateVersion.compareTo(expectedVersion) != 0) {
                throw IOException("Release notes version mismatch")
            }
        }

        val manifestJson = fetchManifestJson(candidate.manifestUrl)
            ?: throw IOException("Signed update manifest is missing")
        val highestVerified = rollbackStore.highestVerifiedVersionCode
        val minimumAcceptedVersionCode = if (isReleaseNotesOnly) {
            1L
        } else {
            maxOf(highestVerified, installedVersionCode)
        }

        val metadata = try {
            activeVerifier.verify(
                raw = manifestJson,
                expectedPackage = expectedPackage,
                expectedChannel = expectedChannel,
                expectedVersionName = candidate.versionName,
                expectedAssetName = candidate.apkName,
                expectedAssetUrl = candidate.apkUrl,
                minimumAcceptedVersionCode = minimumAcceptedVersionCode,
            )
        } catch (failure: Exception) {
            throw IOException("Signed update metadata rejected (${failure.javaClass.simpleName})")
        }

        if (metadata.apkSize != candidate.apiApkSize) {
            throw IOException("Signed update asset size differs from release index")
        }

        if (isReleaseNotesOnly) {
            // Release-notes eligibility never advances the rollback floor and never exposes an installable APK.
            return GitHubRelease(
                tag = "v${metadata.versionName}",
                notes = metadata.releaseNotes,
                page = candidate.page,
                apk = null,
                required = false,
                versionCode = metadata.versionCode,
            )
        }

        rollbackStore.highestVerifiedVersionCode = maxOf(highestVerified, metadata.versionCode)
        val apk = ReleaseApk(metadata.apkAssetName, metadata.apkDownloadUrl, metadata.apkSize, metadata.apkSha256)
        return GitHubRelease(
            tag = "v${metadata.versionName}",
            notes = metadata.releaseNotes,
            page = candidate.page,
            apk = apk,
            required = metadata.mandatory || installedVersionCode < metadata.minimumVersionCode,
            versionCode = metadata.versionCode,
        )
    }
}

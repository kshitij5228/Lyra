package app.lyra.music.ui.state

import androidx.compose.runtime.Immutable
import app.lyra.music.AccountUi
import app.lyra.music.Discovery
import app.lyra.music.LyraModel
import app.lyra.music.config.BrandConfig
import app.lyra.music.data.HistoryEntry
import app.lyra.music.data.Music
import app.lyra.music.data.addons.AddonConfig
import app.lyra.music.data.addons.AddonManifest
import app.lyra.music.data.addons.AddonStore
import app.lyra.music.data.secrets.EasterEggId
import app.lyra.music.data.secrets.EasterEggState
import app.lyra.music.data.secrets.EasterEggStore
import app.lyra.music.data.spotify.SpotifyAccount
import app.lyra.music.data.spotify.SpotifyUserProfile
import app.lyra.music.data.equalizer.EqualizerPreset
import app.lyra.music.data.preferences.AppSettings
import app.lyra.music.data.youtube.YouTubeAccountInfo
import app.lyra.music.playback.CachedAudio
import app.lyra.music.ui.viewmodel.EqualizerUiState
import app.lyra.music.ui.viewmodel.EqualizerViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Immutable account, connectivity, and build-environment snapshot for headers, onboarding,
 * and Settings without tying UI components to `LyraModel` or `BrandConfig` directly.
 */
@Immutable
data class LyraAccountStatusSnapshot(
    val spotifyConnected: Boolean = false,
    val spotifyDisplayName: String? = null,
    val spotifyAvatarUrl: String? = null,
    val youtubeConnected: Boolean = false,
    val youtubeDisplayName: String? = null,
    val youtubeAvatarUrl: String? = null,
    val guestMode: Boolean = false,
    val isOnline: Boolean = true,
    val jamConfigured: Boolean = false,
    val environmentKey: String = "dev",
    val analyticsEnabled: Boolean = false,
)

fun buildLyraAccountStatus(
    spotifyConnected: Boolean,
    spotifyProfile: SpotifyUserProfile?,
    youtubeAccount: YouTubeAccountInfo?,
    guestMode: Boolean,
    isOnline: Boolean,
    endpoints: BrandConfig.BackendEndpoints = BrandConfig.current,
): LyraAccountStatusSnapshot = LyraAccountStatusSnapshot(
    spotifyConnected = spotifyConnected,
    spotifyDisplayName = spotifyProfile?.displayName,
    spotifyAvatarUrl = spotifyProfile?.imageUrl,
    youtubeConnected = youtubeAccount != null,
    youtubeDisplayName = youtubeAccount?.name,
    youtubeAvatarUrl = youtubeAccount?.photoUrl,
    guestMode = guestMode,
    isOnline = isOnline,
    jamConfigured = true,
    environmentKey = endpoints.environment.key,
    analyticsEnabled = BrandConfig.analyticsEnabled,
)

/** Action contract for Account auth, Settings persistence, Storage/Cache, Diagnostics, and Backup v2. */
interface LyraAccountAndSettingsActions {
    fun updateSettings(transform: (AppSettings) -> AppSettings)
    fun continueWithoutAccount()
    fun showSignIn()
    fun connectSpotify(username: String, password: String)
    fun connectSpotifyEmail(email: String)
    fun connectSpotifyGoogle(authCode: String?, idToken: String?, redirectUri: String)
    fun submitSpotifyCode(code: String)
    fun disconnectSpotify()
    suspend fun connectYouTubeGoogle(cookie: String, visitorData: String?, dataSyncId: String?): YouTubeAccountInfo
    fun disconnectYouTubeGoogle()

    fun setAudioCacheLimitMb(megabytes: Int)
    fun audioCacheEntries(): List<CachedAudio>
    fun audioCacheUsedBytes(): Long
    fun removeFromAudioCache(ids: Collection<String>)
    fun clearAudioCache()
    fun downloadsUsedBytes(): Long
    fun catalogUsedBytes(): Long
    fun clearCatalogCache()
    fun freeStorageBytes(): Long

    suspend fun exportBackupJson(): String
    suspend fun restoreBackupJson(content: String)
    suspend fun buildDiagnosticReport(): String
    fun clearDiagnostics()

    fun showMessage(text: String)
    fun consumeMessage()
    fun refreshLibrary()
    fun scheduleNavigationWarmup(
        includeLastArtist: Boolean = true,
        includeExploreArtwork: Boolean = true,
    )
    fun cancelNavigationWarmup()
    suspend fun spotifyUsername(): String?

    fun addonsFlow(): StateFlow<List<AddonConfig>>
    fun hasAddonUrl(url: String): Boolean
    suspend fun identifyAddon(url: String): Result<AddonManifest>
    fun addAddon(url: String, manifest: AddonManifest): AddonConfig
    fun refreshAddon(id: String, manifest: AddonManifest)
    fun setAddonEnabled(id: String, enabled: Boolean)
    fun setAddonQuality(id: String, value: String?)
    fun removeAddon(id: String)
    fun moveAddon(id: String, delta: Int)
    fun anyAddonEnabled(): Boolean
    fun recordEasterEggDiscovery(id: EasterEggId): Boolean

    suspend fun loadListeningHistory()
    fun clearSearchHistory()
    fun clearListeningHistoryAndTaste()
    fun clearSavedLyrics()
    fun removeAllDownloads()
    fun downloadsSizeBytes(): Long
    fun requestDownloadFolderSelection()
    fun historyBackupFolderLabel(): String
    suspend fun configureHistoryBackupFolder(uri: android.net.Uri): Boolean
    suspend fun restoreHistoryFromBackupFolder(): Boolean?
    fun syncAutoBackupInBackground()
    fun clearHistoryBackupFolder()
    fun resetSettingsToDefaults()
    fun refreshYouTubeLibrary()
    fun refreshLocalTracks()
}

class LyraModelAccountAndSettingsFacade(
    private val model: LyraModel,
) : LyraAccountAndSettingsActions {
    private val addonStore: AddonStore by lazy { AddonStore.get(model.getApplication()) }
    private val easterEggStore: EasterEggStore by lazy { EasterEggStore.get(model.getApplication()) }

    val discovery: StateFlow<Discovery> = model.discovery
    val accountUi: StateFlow<AccountUi> = model.account
    val guestMode: StateFlow<Boolean> = model.guest
    val online: StateFlow<Boolean> = model.online
    val message: StateFlow<String?> = model.message
    val spotifyProfile: StateFlow<SpotifyUserProfile?> = model.spotifyAccountProfile
    val youtubeAccount: StateFlow<YouTubeAccountInfo?> = model.youTubeAccount
    val settings: StateFlow<AppSettings> by lazy { model.ui.settings }
    val downloadsStoredBytes: StateFlow<Long> by lazy { model.ui.downloadsStoredBytes }
    val downloadFolderUri: StateFlow<android.net.Uri?> by lazy { model.ui.downloadFolderUri }
    val historyBackupFolderUri: StateFlow<android.net.Uri?> = model.historyExternalBackup.folderUri
    val localTracks: StateFlow<List<Music>> = model.localTracks
    val searchHistory: StateFlow<List<Music>> by lazy { model.ui.searchHistory }
    val listeningHistory: StateFlow<List<HistoryEntry>> = model.listeningHistory.entries
    val easterEggState: StateFlow<EasterEggState> = easterEggStore.state

    override fun updateSettings(transform: (AppSettings) -> AppSettings) = model.ui.updateSettings(transform)
    override fun continueWithoutAccount() = model.continueWithoutAccount()
    override fun showSignIn() = model.showSignIn()
    override fun connectSpotify(username: String, password: String) = model.connectSpotify(username, password)
    override fun connectSpotifyEmail(email: String) = model.connectSpotifyEmail(email)
    override fun connectSpotifyGoogle(authCode: String?, idToken: String?, redirectUri: String) =
        model.connectSpotifyGoogle(authCode, idToken, redirectUri)

    override fun submitSpotifyCode(code: String) = model.submitCode(code)
    override fun disconnectSpotify() = model.disconnectSpotify()
    override suspend fun connectYouTubeGoogle(cookie: String, visitorData: String?, dataSyncId: String?): YouTubeAccountInfo =
        model.connectGoogle(cookie, visitorData, dataSyncId)

    override fun disconnectYouTubeGoogle() = model.disconnectGoogle()

    override fun setAudioCacheLimitMb(megabytes: Int) = model.ui.setAudioCacheLimit(megabytes)
    override fun audioCacheEntries(): List<CachedAudio> = model.ui.audioCacheEntries()
    override fun audioCacheUsedBytes(): Long = model.ui.audioCacheBytes()
    override fun removeFromAudioCache(ids: Collection<String>) = model.ui.removeFromAudioCache(ids)
    override fun clearAudioCache() = model.ui.clearAudioCache()
    override fun downloadsUsedBytes(): Long = model.ui.downloadsSizeBytes()
    override fun catalogUsedBytes(): Long = model.ui.catalogBytes()
    override fun clearCatalogCache() = model.ui.clearCatalog()
    override fun freeStorageBytes(): Long = model.ui.freeStorageBytes()

    override suspend fun exportBackupJson(): String = model.ui.exportBackup()
    override suspend fun restoreBackupJson(content: String) = model.ui.restoreBackup(content)
    override suspend fun buildDiagnosticReport(): String = model.diagnosticReport()
    override fun clearDiagnostics() = model.clearDiagnostics()

    override fun showMessage(text: String) = model.showMessage(text)
    override fun consumeMessage() = model.consumeMessage()
    override fun refreshLibrary() = model.refreshLibrary()
    override fun scheduleNavigationWarmup(
        includeLastArtist: Boolean,
        includeExploreArtwork: Boolean,
    ) = model.scheduleNavigationWarmup(includeLastArtist, includeExploreArtwork)

    override fun cancelNavigationWarmup() = model.cancelNavigationWarmup()

    override suspend fun spotifyUsername(): String? =
        runCatching { SpotifyAccount.require(model.getApplication()).username() }.getOrNull()

    override fun addonsFlow(): StateFlow<List<AddonConfig>> = addonStore.addons
    override fun hasAddonUrl(url: String): Boolean = addonStore.hasUrl(url)
    override suspend fun identifyAddon(url: String): Result<AddonManifest> = addonStore.identify(url)
    override fun addAddon(url: String, manifest: AddonManifest): AddonConfig = addonStore.add(url, manifest)
    override fun refreshAddon(id: String, manifest: AddonManifest) = addonStore.refresh(id, manifest)
    override fun setAddonEnabled(id: String, enabled: Boolean) = addonStore.setEnabled(id, enabled)
    override fun setAddonQuality(id: String, value: String?) = addonStore.setQuality(id, value)
    override fun removeAddon(id: String) = addonStore.remove(id)
    override fun moveAddon(id: String, delta: Int) = addonStore.move(id, delta)
    override fun anyAddonEnabled(): Boolean = addonStore.enabled().isNotEmpty()
    override fun recordEasterEggDiscovery(id: EasterEggId): Boolean =
        easterEggStore.recordDiscoveryOrRevisit(id)

    override suspend fun loadListeningHistory() {
        withContext(Dispatchers.IO) { model.listeningHistory.load() }
    }

    override fun clearSearchHistory() = model.ui.clearSearchHistory()

    override fun clearListeningHistoryAndTaste() {
        model.listeningHistory.clear()
        model.tasteFeedback.clear()
    }

    override fun clearSavedLyrics() = model.ui.clearSavedLyrics()
    override fun removeAllDownloads() = model.ui.removeAllDownloads()
    override fun downloadsSizeBytes(): Long = model.ui.downloadsSizeBytes()
    override fun requestDownloadFolderSelection() = model.ui.requestDownloadFolderSelection()
    override fun historyBackupFolderLabel(): String = model.historyExternalBackup.displayFolderName()
    override suspend fun configureHistoryBackupFolder(uri: android.net.Uri): Boolean {
        val existingFullJson = withContext(Dispatchers.IO) {
            model.historyExternalBackup.readBackupJson(uri)
        }
        val restored = if (!existingFullJson.isNullOrBlank()) {
            model.ui.restoreBackupWithReport(existingFullJson)
            model.historyExternalBackup.setFolder(uri)
            true
        } else {
            model.historyExternalBackup.setFolder(uri)
            val legacyLines = withContext(Dispatchers.IO) {
                model.historyExternalBackup.readLines(uri)
            }
            val migratedLegacy = if (!legacyLines.isNullOrEmpty()) {
                withContext(Dispatchers.IO) { model.listeningHistory.mergeJsonLines(legacyLines) > 0 }
            } else {
                false
            }
            model.syncFullAutoBackupNow()
            migratedLegacy
        }
        return restored
    }

    override suspend fun restoreHistoryFromBackupFolder(): Boolean? {
        val fullJson = withContext(Dispatchers.IO) {
            model.historyExternalBackup.readBackupJson()
        }
        if (!fullJson.isNullOrBlank()) {
            model.ui.restoreBackupWithReport(fullJson)
            return true
        }
        val legacyLines = withContext(Dispatchers.IO) {
            model.historyExternalBackup.readLines()
        } ?: return null
        val added = withContext(Dispatchers.IO) {
            model.listeningHistory.mergeJsonLines(legacyLines)
        }
        return added > 0
    }

    override fun syncAutoBackupInBackground() = model.scheduleHistoryExternalBackupSync()

    override fun clearHistoryBackupFolder() = model.historyExternalBackup.clearFolder()
    override fun resetSettingsToDefaults() = model.ui.settingsStore.resetToDefaults()
    override fun refreshYouTubeLibrary() = model.refreshYouTubeLibrary()
    override fun refreshLocalTracks() = model.refreshLocalTracks()
}

/** Pure action contract for LYRA Audio Studio Equalizer UI. */
interface LyraEqualizerActions {
    fun setEnabled(enabled: Boolean)
    fun toggleEqualizer()
    fun cycleViewMode()
    fun selectPreset(preset: EqualizerPreset)
    fun setBandLevel(bandIndex: Int, level: Int)
    fun setHardwareBandLevel(hardwareBandIndex: Int, hardwareBandCount: Int, level: Int)
    fun hardwareBandFrequenciesHz(): List<Int>
    fun saveCustomPreset(name: String)
    fun deleteCustomPreset(preset: EqualizerPreset)
    fun renameCustomPreset(oldName: String, newName: String)
    fun updateCustomPresetBands(presetName: String)
    fun setBassBoostEnabled(enabled: Boolean)
    fun setBassBoostStrength(strength: Int)
    fun setVirtualizerEnabled(enabled: Boolean)
    fun setVirtualizerStrength(strength: Int)
    fun setLoudnessEnhancerEnabled(enabled: Boolean)
    fun setLoudnessEnhancerStrength(strength: Int)
    fun setBassBoostDismissed(dismissed: Boolean)
    fun setVirtualizerDismissed(dismissed: Boolean)
    fun setLoudnessDismissed(dismissed: Boolean)
    fun updatePinnedPresetsOrder(newOrder: List<String>)
    fun togglePinPreset(presetName: String)
    fun resetPinnedPresetsToDefault()
    fun setSystemVolume(percent: Float)
}

class EqualizerViewModelFacade(
    private val viewModel: EqualizerViewModel,
) : LyraEqualizerActions {
    val uiState: StateFlow<EqualizerUiState> = viewModel.uiState
    val systemVolume: StateFlow<Float> = viewModel.systemVolume
    val activeAudioSessionId: StateFlow<Int> = viewModel.activeAudioSessionId

    override fun setEnabled(enabled: Boolean) = viewModel.setEnabled(enabled)
    override fun toggleEqualizer() = viewModel.toggleEqualizer()
    override fun cycleViewMode() = viewModel.cycleViewMode()
    override fun selectPreset(preset: EqualizerPreset) = viewModel.selectPreset(preset)
    override fun setBandLevel(bandIndex: Int, level: Int) = viewModel.setBandLevel(bandIndex, level)
    override fun setHardwareBandLevel(hardwareBandIndex: Int, hardwareBandCount: Int, level: Int) =
        viewModel.setHardwareBandLevel(hardwareBandIndex, hardwareBandCount, level)
    override fun hardwareBandFrequenciesHz(): List<Int> = viewModel.hardwareBandFrequenciesHz()
    override fun saveCustomPreset(name: String) = viewModel.saveCurrentAsCustomPreset(name)
    override fun deleteCustomPreset(preset: EqualizerPreset) = viewModel.deleteCustomPreset(preset)
    override fun renameCustomPreset(oldName: String, newName: String) = viewModel.renameCustomPreset(oldName, newName)
    override fun updateCustomPresetBands(presetName: String) = viewModel.updateCustomPresetBands(presetName)
    override fun setBassBoostEnabled(enabled: Boolean) = viewModel.setBassBoostEnabled(enabled)
    override fun setBassBoostStrength(strength: Int) = viewModel.setBassBoostStrength(strength)
    override fun setVirtualizerEnabled(enabled: Boolean) = viewModel.setVirtualizerEnabled(enabled)
    override fun setVirtualizerStrength(strength: Int) = viewModel.setVirtualizerStrength(strength)
    override fun setLoudnessEnhancerEnabled(enabled: Boolean) = viewModel.setLoudnessEnhancerEnabled(enabled)
    override fun setLoudnessEnhancerStrength(strength: Int) = viewModel.setLoudnessEnhancerStrength(strength)
    override fun setBassBoostDismissed(dismissed: Boolean) = viewModel.setBassBoostDismissed(dismissed)
    override fun setVirtualizerDismissed(dismissed: Boolean) = viewModel.setVirtualizerDismissed(dismissed)
    override fun setLoudnessDismissed(dismissed: Boolean) = viewModel.setLoudnessDismissed(dismissed)
    override fun updatePinnedPresetsOrder(newOrder: List<String>) = viewModel.updatePinnedPresetsOrder(newOrder)
    override fun togglePinPreset(presetName: String) = viewModel.togglePinPreset(presetName)
    override fun resetPinnedPresetsToDefault() = viewModel.resetPinnedPresetsToDefault()
    override fun setSystemVolume(percent: Float) = viewModel.setSystemVolume(percent)
    fun release() = viewModel.release()
}

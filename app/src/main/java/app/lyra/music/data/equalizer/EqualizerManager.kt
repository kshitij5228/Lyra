@file:Suppress("DEPRECATION")
package app.lyra.music.data.equalizer

import android.media.audiofx.AudioEffect
import android.media.audiofx.Equalizer
import android.media.audiofx.BassBoost
import android.media.audiofx.Virtualizer
import android.os.Build
import android.os.SystemClock
import app.lyra.music.data.diagnostics.AdvancedPerformanceDiagnostics
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

internal interface EqualizerHandle {
    val numberOfBands: Short
    val bandLevelRange: ShortArray
    var enabled: Boolean
    fun setBandLevel(band: Short, level: Short)
    fun getCenterFreq(band: Short): Int
    fun release()
}

internal interface BassBoostHandle {
    var enabled: Boolean
    val strengthSupported: Boolean
    fun setStrength(strength: Short)
    fun release()
}

internal interface VirtualizerHandle {
    var enabled: Boolean
    val strengthSupported: Boolean
    fun setStrength(strength: Short)
    fun release()
}

internal interface LoudnessEnhancerHandle {
    var enabled: Boolean
    fun setTargetGain(gainmB: Int)
    fun release()
}

internal interface EqualizerEffectBackend {
    val retryDelayMs: Long get() = 300L
    fun queryGlobalCapabilities(): Pair<Boolean, Boolean>
    fun createEqualizer(audioSessionId: Int): EqualizerHandle
    fun createBassBoost(audioSessionId: Int): BassBoostHandle
    fun createVirtualizer(audioSessionId: Int): VirtualizerHandle
    fun createLoudnessEnhancer(audioSessionId: Int): LoudnessEnhancerHandle
    fun isLoudnessEnhancerSupported(hasActiveInstance: Boolean): Boolean
}

@Suppress("DEPRECATION")
private object AndroidEqualizerEffectBackend : EqualizerEffectBackend {
    override fun queryGlobalCapabilities(): Pair<Boolean, Boolean> {
        val effects = AudioEffect.queryEffects()
        val bassBoostSupported = effects.any { it.type == AudioEffect.EFFECT_TYPE_BASS_BOOST }
        val virtualizerSupported = effects.any { it.type == AudioEffect.EFFECT_TYPE_VIRTUALIZER }
        return bassBoostSupported to virtualizerSupported
    }

    override fun createEqualizer(audioSessionId: Int): EqualizerHandle {
        val eq = Equalizer(0, audioSessionId)
        return object : EqualizerHandle {
            override val numberOfBands: Short get() = eq.numberOfBands
            override val bandLevelRange: ShortArray get() = eq.bandLevelRange
            override var enabled: Boolean
                get() = eq.enabled
                set(value) { eq.enabled = value }
            override fun setBandLevel(band: Short, level: Short) = eq.setBandLevel(band, level)
            override fun getCenterFreq(band: Short): Int = eq.getCenterFreq(band)
            override fun release() = eq.release()
        }
    }

    override fun createBassBoost(audioSessionId: Int): BassBoostHandle {
        val boost = BassBoost(0, audioSessionId)
        return object : BassBoostHandle {
            override var enabled: Boolean
                get() = boost.enabled
                set(value) { boost.enabled = value }
            override val strengthSupported: Boolean get() = boost.strengthSupported
            override fun setStrength(strength: Short) = boost.setStrength(strength)
            override fun release() = boost.release()
        }
    }

    override fun createVirtualizer(audioSessionId: Int): VirtualizerHandle {
        val virt = Virtualizer(0, audioSessionId)
        return object : VirtualizerHandle {
            override var enabled: Boolean
                get() = virt.enabled
                set(value) { virt.enabled = value }
            override val strengthSupported: Boolean get() = virt.strengthSupported
            override fun setStrength(strength: Short) = virt.setStrength(strength)
            override fun release() = virt.release()
        }
    }

    override fun createLoudnessEnhancer(audioSessionId: Int): LoudnessEnhancerHandle {
        val enhancer = android.media.audiofx.LoudnessEnhancer(audioSessionId)
        return object : LoudnessEnhancerHandle {
            override var enabled: Boolean
                get() = enhancer.enabled
                set(value) { enhancer.enabled = value }
            override fun setTargetGain(gainmB: Int) = enhancer.setTargetGain(gainmB)
            override fun release() = enhancer.release()
        }
    }

    override fun isLoudnessEnhancerSupported(hasActiveInstance: Boolean): Boolean =
        hasActiveInstance || Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT
}

/**
 * Manages Android's built-in audio effects (Equalizer, BassBoost, Virtualizer).
 * Attaches to ExoPlayer's audio session ID for real-time audio processing.
 * 
 * Thread-safe: All effect operations run on the main thread.
 * Crossfade compatible: Effects are attached to the audio session, not the player instance.
 */
@Suppress("DEPRECATION")
class EqualizerManager internal constructor(
    private val backend: EqualizerEffectBackend,
) {

    constructor() : this(AndroidEqualizerEffectBackend)
    
    companion object {
        private const val TAG = "EqualizerManager"
        private const val NUM_BANDS = 10
        private const val MIN_LEVEL = -15
        private const val MAX_LEVEL = 15
        private const val MAX_LOUDNESS_GAIN_MB = 1000
    }
    
    private var equalizer: EqualizerHandle? = null
    private var bassBoost: BassBoostHandle? = null
    private var virtualizer: VirtualizerHandle? = null
    private var currentAudioSessionId: Int = 0

    val isAttached: Boolean
        get() = equalizer != null && currentAudioSessionId != 0

    val hasAnyEnabledEffects: Boolean
        get() = _isEnabled.value ||
            _bassBoostEnabled.value ||
            _virtualizerEnabled.value ||
            _loudnessEnhancerEnabled.value
    
    // Normalized band levels (-15 to +15 for UI)
    private val _bandLevels = MutableStateFlow(List(NUM_BANDS) { 0 })
    val bandLevels: StateFlow<List<Int>> = _bandLevels.asStateFlow()
    
    private val _isEnabled = MutableStateFlow(false)
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()
    
    private val _currentPresetName = MutableStateFlow("flat")
    val currentPresetName: StateFlow<String> = _currentPresetName.asStateFlow()
    
    private val _bassBoostEnabled = MutableStateFlow(false)
    val bassBoostEnabled: StateFlow<Boolean> = _bassBoostEnabled.asStateFlow()

    private val _bassBoostStrength = MutableStateFlow(0)
    val bassBoostStrength: StateFlow<Int> = _bassBoostStrength.asStateFlow()

    private val _virtualizerEnabled = MutableStateFlow(false)
    val virtualizerEnabled: StateFlow<Boolean> = _virtualizerEnabled.asStateFlow()

    private val _virtualizerStrength = MutableStateFlow(0)
    val virtualizerStrength: StateFlow<Int> = _virtualizerStrength.asStateFlow()

    private val _loudnessEnhancerEnabled = MutableStateFlow(false)
    val loudnessEnhancerEnabled: StateFlow<Boolean> = _loudnessEnhancerEnabled.asStateFlow()

    private val _loudnessEnhancerStrength = MutableStateFlow(0)
    val loudnessEnhancerStrength: StateFlow<Int> = _loudnessEnhancerStrength.asStateFlow()
    
    // Actual millibel range from the device's equalizer
    private var minEqLevel: Short = -1500
    private var maxEqLevel: Short = 1500

    private var loudnessEnhancer: LoudnessEnhancerHandle? = null

    // Global device capabilities (Checking existence of effect UUIDs)
    private var isBassBoostSupportedGlobal = false
    private var isVirtualizerSupportedGlobal = false
    // Track only the exact session ID whose attach failed so a transient error never permanently disables the stack.
    private var failedAudioSessionId: Int = 0
    private var lastAttachFailureReason: String? = null
    
    init {
        checkDeviceSupport()
    }
    
    private fun checkDeviceSupport() {
        try {
            val (bassBoostSupported, virtualizerSupported) = backend.queryGlobalCapabilities()
            isBassBoostSupportedGlobal = bassBoostSupported
            isVirtualizerSupportedGlobal = virtualizerSupported
            Timber.tag(TAG).d("Global Support Check - BassBoost: $isBassBoostSupportedGlobal, Virtualizer: $isVirtualizerSupportedGlobal")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to query global audio effects")
        }
    }

    private fun clearAttachFailureLatch() {
        failedAudioSessionId = 0
        lastAttachFailureReason = null
    }

    /**
     * Attaches the equalizer to an audio session ID.
     * Call this when the player is created or swapped during crossfade.
     */
    /**
     * Attaches the equalizer to an audio session ID.
     * Call this when the player is created or swapped during crossfade.
     */
    suspend fun attachToAudioSession(audioSessionId: Int) {
        if (AdvancedPerformanceDiagnostics.isEnabled) {
            AdvancedPerformanceDiagnostics.traceSuspend("Equalizer.attachToAudioSession") {
                attachToAudioSessionInternal(audioSessionId)
            }
        } else {
            attachToAudioSessionInternal(audioSessionId)
        }
    }

    private suspend fun attachToAudioSessionInternal(audioSessionId: Int) {
        val attachStartedMs = if (AdvancedPerformanceDiagnostics.isEnabled) {
            SystemClock.elapsedRealtime()
        } else {
            0L
        }
        AdvancedPerformanceDiagnostics.recordEventIfEnabled(
            type = AdvancedPerformanceDiagnostics.EventTypes.AUDIO_EFFECT,
            name = "equalizer_attach_start",
            elapsedRealtimeMs = attachStartedMs
        ) {
            mapOf("audioSessionId" to audioSessionId.toString())
        }
        if (audioSessionId == 0) {
            Timber.tag(TAG).w("Invalid audio session ID: 0")
            AdvancedPerformanceDiagnostics.recordEventIfEnabled(
                type = AdvancedPerformanceDiagnostics.EventTypes.AUDIO_EFFECT,
                name = "equalizer_attach_skipped"
            ) {
                mapOf("reason" to "invalid_audio_session")
            }
            return
        }

        if (failedAudioSessionId != 0 && failedAudioSessionId != audioSessionId) {
            // A new audio session gives us a clean chance to recover after an earlier route/session failure.
            clearAttachFailureLatch()
        }

        if (failedAudioSessionId == audioSessionId) {
            Timber.tag(TAG).d(
                "Skipping repeat attachToAudioSession($audioSessionId) after prior failure (%s)",
                lastAttachFailureReason ?: "unknown reason"
            )
            AdvancedPerformanceDiagnostics.recordEventIfEnabled(
                type = AdvancedPerformanceDiagnostics.EventTypes.AUDIO_EFFECT,
                name = "equalizer_attach_skipped"
            ) {
                mapOf(
                    "audioSessionId" to audioSessionId.toString(),
                    "reason" to (lastAttachFailureReason ?: "session_attach_failed")
                )
            }
            return
        }
        
        if (currentAudioSessionId == audioSessionId && equalizer != null) {
            Timber.tag(TAG).d("Already attached to session $audioSessionId")
            AdvancedPerformanceDiagnostics.recordEventIfEnabled(
                type = AdvancedPerformanceDiagnostics.EventTypes.AUDIO_EFFECT,
                name = "equalizer_attach_skipped"
            ) {
                mapOf(
                    "audioSessionId" to audioSessionId.toString(),
                    "reason" to "already_attached"
                )
            }
            return
        }
        
        Timber.tag(TAG).d("Attaching to audio session: $audioSessionId")
        releaseInternal(clearFailureLatch = false)
        
        try {
            // Initialize Equalizer
            equalizer = try {
                backend.createEqualizer(audioSessionId).apply {
                    minEqLevel = bandLevelRange[0]
                    maxEqLevel = bandLevelRange[1]
                    enabled = _isEnabled.value
                }
            } catch (e: Exception) {
                // Record failure for this session only; keep user toggles & global capabilities intact
                // so a subsequent audio session or explicit user re-enable can recover cleanly.
                failedAudioSessionId = audioSessionId
                lastAttachFailureReason = "${e.javaClass.simpleName}: ${e.message ?: "unknown"}"
                Timber.tag(TAG).w(
                    e,
                    "Audio effects unavailable for audio session $audioSessionId; waiting for new session or explicit retry."
                )
                AdvancedPerformanceDiagnostics.recordEventIfEnabled(
                    type = AdvancedPerformanceDiagnostics.EventTypes.AUDIO_EFFECT,
                    name = "equalizer_init_failed"
                ) {
                    mapOf(
                        "audioSessionId" to audioSessionId.toString(),
                        "error" to (lastAttachFailureReason ?: e.javaClass.simpleName)
                    )
                }
                releaseInternal(clearFailureLatch = false)
                return
            }
            
            // Retry loop for optional auxiliary effects that might attach slightly later on a new session
            val maxRetries = 3
            var retryCount = 0
            
            while (bassBoost == null && retryCount < maxRetries) {
                try {
                    bassBoost = backend.createBassBoost(audioSessionId).apply {
                        enabled = _bassBoostEnabled.value
                        if (strengthSupported) {
                            setStrength(_bassBoostStrength.value.toShort())
                        }
                    }
                    if (bassBoost != null) Timber.tag(TAG).d("BassBoost initialized on attempt ${retryCount + 1}")
                } catch (e: Exception) {
                    Timber.tag(TAG).w("BassBoost init failed (attempt ${retryCount + 1}): ${e.javaClass.simpleName}")
                    AdvancedPerformanceDiagnostics.recordEventIfEnabled(
                        type = AdvancedPerformanceDiagnostics.EventTypes.AUDIO_EFFECT,
                        name = "bass_boost_init_failed"
                    ) {
                        mapOf(
                            "audioSessionId" to audioSessionId.toString(),
                            "attempt" to (retryCount + 1).toString(),
                            "error" to e.javaClass.simpleName
                        )
                    }
                    if (retryCount < maxRetries - 1 && backend.retryDelayMs > 0L) {
                        delay(backend.retryDelayMs)
                    }
                }
                retryCount++
            }
            if (bassBoost == null) {
                Timber.tag(TAG).w("BassBoost unavailable for audio session $audioSessionId after $maxRetries attempts")
            }
            
            retryCount = 0
            while (virtualizer == null && retryCount < maxRetries) {
                try {
                    virtualizer = backend.createVirtualizer(audioSessionId).apply {
                        enabled = _virtualizerEnabled.value
                        if (strengthSupported) {
                            setStrength(_virtualizerStrength.value.toShort())
                        }
                    }
                    if (virtualizer != null) Timber.tag(TAG).d("Virtualizer initialized on attempt ${retryCount + 1}")
                } catch (e: Exception) {
                    Timber.tag(TAG).w("Virtualizer init failed (attempt ${retryCount + 1}): ${e.javaClass.simpleName}")
                    AdvancedPerformanceDiagnostics.recordEventIfEnabled(
                        type = AdvancedPerformanceDiagnostics.EventTypes.AUDIO_EFFECT,
                        name = "virtualizer_init_failed"
                    ) {
                        mapOf(
                            "audioSessionId" to audioSessionId.toString(),
                            "attempt" to (retryCount + 1).toString(),
                            "error" to e.javaClass.simpleName
                        )
                    }
                    if (retryCount < maxRetries - 1 && backend.retryDelayMs > 0L) {
                        delay(backend.retryDelayMs)
                    }
                }
                retryCount++
            }
            if (virtualizer == null) {
                Timber.tag(TAG).w("Virtualizer unavailable for audio session $audioSessionId after $maxRetries attempts")
            }

            // Initialize Loudness Enhancer
            loudnessEnhancer = try {
                backend.createLoudnessEnhancer(audioSessionId).apply {
                    setTargetGain(_loudnessEnhancerStrength.value.coerceIn(0, MAX_LOUDNESS_GAIN_MB))
                    enabled = _loudnessEnhancerEnabled.value
                }
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "LoudnessEnhancer not supported on this device")
                AdvancedPerformanceDiagnostics.recordEventIfEnabled(
                    type = AdvancedPerformanceDiagnostics.EventTypes.AUDIO_EFFECT,
                    name = "loudness_enhancer_init_failed"
                ) {
                    mapOf(
                        "audioSessionId" to audioSessionId.toString(),
                        "error" to e.javaClass.simpleName
                    )
                }
                null
            }
            
            currentAudioSessionId = audioSessionId
            clearAttachFailureLatch()
            
            // Apply current band levels with proper mapping
            val deviceBandCount = equalizer?.numberOfBands?.toInt() ?: 0
            Timber.tag(TAG).d("Device supports $deviceBandCount bands, UI has ${_bandLevels.value.size} bands")
            applyBandLevels(_bandLevels.value)
            applyCurrentEffectStateToAttachedEffects()
            
            Timber.tag(TAG).d("Effects attached successfully. EQ bands: ${equalizer?.numberOfBands}, Range: $minEqLevel to $maxEqLevel")
            AdvancedPerformanceDiagnostics.recordEventIfEnabled(
                type = AdvancedPerformanceDiagnostics.EventTypes.AUDIO_EFFECT,
                name = "equalizer_attach_success"
            ) {
                mapOf(
                    "audioSessionId" to audioSessionId.toString(),
                    "durationMs" to (SystemClock.elapsedRealtime() - attachStartedMs).toString(),
                    "eqBands" to (equalizer?.numberOfBands?.toString() ?: "unknown"),
                    "bassBoostAvailable" to (bassBoost != null).toString(),
                    "virtualizerAvailable" to (virtualizer != null).toString(),
                    "loudnessAvailable" to (loudnessEnhancer != null).toString()
                )
            }
            
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to initialize audio effects")
            AdvancedPerformanceDiagnostics.recordEventIfEnabled(
                type = AdvancedPerformanceDiagnostics.EventTypes.AUDIO_EFFECT,
                name = "equalizer_attach_failed"
            ) {
                mapOf(
                    "audioSessionId" to audioSessionId.toString(),
                    "durationMs" to (SystemClock.elapsedRealtime() - attachStartedMs).toString(),
                        "error" to e.javaClass.simpleName
                )
            }
            releaseInternal(clearFailureLatch = false)
        }
    }

    suspend fun attachToAudioSessionIfNeeded(audioSessionId: Int) {
        if (!hasAnyEnabledEffects) {
            Timber.tag(TAG).d(
                "Skipping attachToAudioSession($audioSessionId): all audio effects are disabled"
            )
            releaseIfUnused()
            return
        }

        attachToAudioSession(audioSessionId)
    }
    
    /**
     * Enables or disables the equalizer.
     */
    fun setEnabled(enabled: Boolean) {
        if (enabled) clearAttachFailureLatch()
        _isEnabled.value = enabled
        try {
            equalizer?.enabled = enabled
            Timber.tag(TAG).d("Equalizer enabled: $enabled")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set equalizer enabled state")
        }
        releaseIfUnused()
    }
    
    /**
     * Sets the level for a specific band.
     * @param bandIndex 0-4 for the 5 bands
     * @param level -15 to +15 normalized level
     */
    fun setBandLevel(bandIndex: Int, level: Int) {
        if (bandIndex !in 0 until NUM_BANDS) return
        
        val clampedLevel = level.coerceIn(MIN_LEVEL, MAX_LEVEL)
        val newLevels = _bandLevels.value.toMutableList()
        newLevels[bandIndex] = clampedLevel
        _bandLevels.value = newLevels
        
        applyBandLevel(bandIndex, clampedLevel)
        
        // Switch to custom preset when manually adjusting
        _currentPresetName.value = "custom"
    }
    
    /**
     * Applies a preset to the equalizer.
     */
    fun applyPreset(preset: EqualizerPreset) {
        _currentPresetName.value = preset.name
        _bandLevels.value = preset.bandLevels
        applyBandLevels(preset.bandLevels)
        Timber.tag(TAG).d("Applied preset: ${preset.displayName}")
    }

    /**
     * Sets bass boost enabled state.
     */
    fun setBassBoostEnabled(enabled: Boolean) {
        if (!isBassBoostSupportedGlobal) {
            _bassBoostEnabled.value = false
            releaseIfUnused()
            return
        }
        if (enabled) clearAttachFailureLatch()
        _bassBoostEnabled.value = enabled
        try {
            bassBoost?.enabled = enabled
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set bass boost enabled")
        }
        releaseIfUnused()
    }
    
    /**
     * Sets bass boost strength (0-1000).
     */
    fun setBassBoostStrength(strength: Int) {
        if (!isBassBoostSupportedGlobal) return

        val clampedStrength = strength.coerceIn(0, 1000)
        _bassBoostStrength.value = clampedStrength
        
        try {
            bassBoost?.apply {
                if (strengthSupported) {
                    setStrength(clampedStrength.toShort())
                }
            }
            Timber.tag(TAG).d("Bass boost strength: $clampedStrength")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set bass boost")
        }
    }

    /**
     * Sets virtualizer enabled state.
     */
    fun setVirtualizerEnabled(enabled: Boolean) {
        if (!isVirtualizerSupportedGlobal) {
            _virtualizerEnabled.value = false
            releaseIfUnused()
            return
        }
        if (enabled) clearAttachFailureLatch()
        _virtualizerEnabled.value = enabled
        try {
            virtualizer?.enabled = enabled
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set virtualizer enabled")
        }
        releaseIfUnused()
    }
    
    /**
     * Sets virtualizer (surround) strength (0-1000).
     */
    fun setVirtualizerStrength(strength: Int) {
        if (!isVirtualizerSupportedGlobal) return

        val clampedStrength = strength.coerceIn(0, 1000)
        _virtualizerStrength.value = clampedStrength
        
        try {
            virtualizer?.apply {
                if (strengthSupported) {
                    setStrength(clampedStrength.toShort())
                }
            }
            Timber.tag(TAG).d("Virtualizer strength: $clampedStrength")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set virtualizer")
        }
    }

    /**
     * Sets loudness enhancer enabled state.
     */
    fun setLoudnessEnhancerEnabled(enabled: Boolean) {
        if (enabled) clearAttachFailureLatch()
        _loudnessEnhancerEnabled.value = enabled
        try {
            loudnessEnhancer?.enabled = enabled
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set loudness enhancer enabled")
        }
        releaseIfUnused()
    }

    /**
     * Sets loudness enhancer strength (gain in mB).
     * 0 to 1000mB (10dB) is used as a stable cross-device range.
     */
    fun setLoudnessEnhancerStrength(strength: Int) {
        val clampedStrength = strength.coerceIn(0, MAX_LOUDNESS_GAIN_MB)
        _loudnessEnhancerStrength.value = clampedStrength

        try {
            loudnessEnhancer?.setTargetGain(clampedStrength)
            Timber.tag(TAG).d("Loudness enhancer strength: $clampedStrength")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set loudness enhancer")
        }
    }
    
    /**
     * Restores equalizer state from saved preferences.
     */
    fun restoreState(
        enabled: Boolean,
        presetName: String,
        customBands: List<Int>,
        bassBoostEnabled: Boolean,
        bassBoostStrength: Int,
        virtualizerEnabled: Boolean,
        virtualizerStrength: Int,
        loudnessEnabled: Boolean,
        loudnessStrength: Int
    ) {
        if (enabled || bassBoostEnabled || virtualizerEnabled || loudnessEnabled) {
            clearAttachFailureLatch()
        }
        _isEnabled.value = enabled
        _bassBoostEnabled.value = bassBoostEnabled
        _bassBoostStrength.value = bassBoostStrength
        _virtualizerEnabled.value = virtualizerEnabled
        _virtualizerStrength.value = virtualizerStrength
        _loudnessEnhancerEnabled.value = loudnessEnabled
        _loudnessEnhancerStrength.value = loudnessStrength.coerceIn(0, MAX_LOUDNESS_GAIN_MB)
        
        val preset = if (presetName == "custom") {
            EqualizerPreset.custom(customBands)
        } else {
            EqualizerPreset.fromName(presetName)
        }
        
        _currentPresetName.value = preset.name
        _bandLevels.value = preset.bandLevels
        
        // Apply if already attached
        if (equalizer != null) {
            if (!hasAnyEnabledEffects) {
                releaseIfUnused()
                return
            }
            equalizer?.enabled = enabled
            applyBandLevels(preset.bandLevels)
            applyCurrentEffectStateToAttachedEffects()
        }
    }

    private fun releaseIfUnused() {
        if (!hasAnyEnabledEffects && isAttached) {
            Timber.tag(TAG).d("Releasing audio effects because all effect toggles are disabled")
            release()
        }
    }

    private fun applyCurrentEffectStateToAttachedEffects() {
        try {
            bassBoost?.apply {
                enabled = _bassBoostEnabled.value
                if (strengthSupported) {
                    setStrength(_bassBoostStrength.value.coerceIn(0, 1000).toShort())
                }
            }
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed applying bass boost state")
        }

        try {
            virtualizer?.apply {
                enabled = _virtualizerEnabled.value
                if (strengthSupported) {
                    setStrength(_virtualizerStrength.value.coerceIn(0, 1000).toShort())
                }
            }
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed applying virtualizer state")
        }

        try {
            loudnessEnhancer?.apply {
                setTargetGain(_loudnessEnhancerStrength.value.coerceIn(0, MAX_LOUDNESS_GAIN_MB))
                enabled = _loudnessEnhancerEnabled.value
            }
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed applying loudness state")
        }
    }
    
    private fun applyBandLevels(levels: List<Int>) {
        val eq = equalizer ?: return
        val deviceBandCount = eq.numberOfBands.toInt()
        
        if (deviceBandCount <= 0) return
        
        // Map UI bands (10) to device bands (typically 5)
        // If device has fewer bands than UI, we need to average/map appropriately
        val uiBandCount = levels.size
        
        if (deviceBandCount >= uiBandCount) {
            // Device has same or more bands than UI - apply directly
            levels.forEachIndexed { index, level ->
                applyBandLevelDirect(index, level)
            }
        } else {
            // Device has fewer bands than UI - map UI bands to device bands
            // Calculate how many UI bands map to each device band
            val ratio = uiBandCount.toFloat() / deviceBandCount.toFloat()
            
            for (deviceBand in 0 until deviceBandCount) {
                // Calculate which UI bands this device band covers
                val startUiBand = (deviceBand * ratio).toInt()
                val endUiBand = ((deviceBand + 1) * ratio).toInt().coerceAtMost(uiBandCount)
                
                // Average the UI band levels for this device band
                var sum = 0
                var count = 0
                for (uiBand in startUiBand until endUiBand) {
                    if (uiBand < levels.size) {
                        sum += levels[uiBand]
                        count++
                    }
                }
                
                val averageLevel = if (count > 0) sum / count else 0
                applyBandLevelDirect(deviceBand, averageLevel)
            }
        }
    }
    
    private fun applyBandLevelDirect(bandIndex: Int, normalizedLevel: Int) {
        val eq = equalizer ?: return
        if (bandIndex >= eq.numberOfBands) return
        
        // Convert normalized level (-15 to +15) to device millibel range
        val range = maxEqLevel - minEqLevel
        val millibelLevel = (minEqLevel + (normalizedLevel + 15) * range / 30).toShort()
        
        try {
            eq.setBandLevel(bandIndex.toShort(), millibelLevel)
            Timber.tag(TAG).v("Set band $bandIndex to $millibelLevel mB (normalized: $normalizedLevel)")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to set band $bandIndex level")
        }
    }
    
    private fun applyBandLevel(bandIndex: Int, normalizedLevel: Int) {
        // This now triggers a full reapply to ensure proper mapping
        val currentLevels = _bandLevels.value.toMutableList()
        if (bandIndex < currentLevels.size) {
            currentLevels[bandIndex] = normalizedLevel.coerceIn(MIN_LEVEL, MAX_LEVEL)
            applyBandLevels(currentLevels)
        }
    }
    
    /**
     * Gets the center frequencies for all bands.
     */
    fun getBandFrequencies(): List<Int> {
        val eq = equalizer ?: return listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
        return (0 until eq.numberOfBands).map { band ->
            eq.getCenterFreq(band.toShort()) / 1000 // Convert milliHz to Hz
        }
    }
    
    /**
     * Checks if bass boost is supported on this device.
     */
    fun isBassBoostSupported(): Boolean = isBassBoostSupportedGlobal
    
    /**
     * Checks if virtualizer is supported on this device.
     */
    fun isVirtualizerSupported(): Boolean = isVirtualizerSupportedGlobal

    /**
     * Checks if loudness enhancer is supported on this device.
     */
    fun isLoudnessEnhancerSupported(): Boolean =
        backend.isLoudnessEnhancerSupported(loudnessEnhancer != null)
    
    /**
     * Releases all audio effect resources.
     */
    fun release() {
        releaseInternal(clearFailureLatch = true)
    }

    private fun releaseInternal(clearFailureLatch: Boolean) {
        runCatching { equalizer?.release() }
            .onFailure { Timber.tag(TAG).e(it, "Error releasing equalizer") }
        runCatching { bassBoost?.release() }
            .onFailure { Timber.tag(TAG).e(it, "Error releasing bass boost") }
        runCatching { virtualizer?.release() }
            .onFailure { Timber.tag(TAG).e(it, "Error releasing virtualizer") }
        runCatching { loudnessEnhancer?.release() }
            .onFailure { Timber.tag(TAG).e(it, "Error releasing loudness enhancer") }
        equalizer = null
        bassBoost = null
        virtualizer = null
        loudnessEnhancer = null
        currentAudioSessionId = 0
        if (clearFailureLatch) {
            clearAttachFailureLatch()
        }
        Timber.tag(TAG).d("Audio effects released")
    }
}

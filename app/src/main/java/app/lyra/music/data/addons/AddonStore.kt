package app.lyra.music.data.addons

import android.content.Context
import android.content.SharedPreferences
import android.os.Looper
import app.lyra.music.data.diagnostics.DiagnosticLog
import app.lyra.music.data.storage.AndroidKeystoreCredentialCipher
import app.lyra.music.data.storage.CredentialCipher
import app.lyra.music.data.storage.commitSync
import java.security.GeneralSecurityException
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * One add-on the listener has added. [url] can carry a personal token, so it is
 * kept on the device only and never logged in full.
 */
@Serializable
data class AddonConfig(
    val id: String,
    val url: String,
    val name: String,
    val version: String = "",
    val enabled: Boolean = true,
    /** The `quality` value picked for this add-on, or null for its first option. */
    val pickedQuality: String? = null,
    val qualityOptions: List<AddonQualityOption> = emptyList(),
    val allowDownloads: Boolean = true,
    /** Only to be used while a lossless-capable output is connected. */
    val needsLosslessOutput: Boolean = false,
)

/** The listener's add-ons, in their order of preference, and a client for each. */
class AddonStore internal constructor(
    private val preferences: SharedPreferences,
    private val credentialCipher: CredentialCipher,
) {
    private constructor(context: Context) : this(
        preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        credentialCipher = AndroidKeystoreCredentialCipher(KEY_ALIAS, ENCRYPTED_PREFIX),
    )

    private val ioLock = Any()
    private val _addons = MutableStateFlow(load())
    val addons: StateFlow<List<AddonConfig>> = _addons.asStateFlow()

    private val clients = HashMap<String, AddonClient>()

    /** The enabled add-ons, best first. */
    fun enabled(): List<AddonConfig> = addons.value.filter { it.enabled }

    fun find(id: String): AddonConfig? = addons.value.firstOrNull { it.id == id }

    /** A client for [config], rebuilt when its address or quality pick changes. */
    fun client(config: AddonConfig): AddonClient {
        var stale: AddonClient? = null
        val active = synchronized(clients) {
            val existing = clients[config.id]
            if (existing != null && existing.baseUrl == AddonClient.normalizeBase(config.url) && existing.picked == config.pickedQuality) {
                existing
            } else {
                stale = existing
                AddonClient(config.url, config.pickedQuality).also { clients[config.id] = it }
            }
        }
        stale?.close()
        return active
    }

    /** Whether an add-on with this address is already in the list. */
    fun hasUrl(url: String): Boolean {
        val wanted = AddonClient.normalizeBase(url)
        return addons.value.any { AddonClient.normalizeBase(it.url).equals(wanted, ignoreCase = true) }
    }

    /**
     * What the add-on at [url] says it is. One that never published a manifest is
     * still taken when its search answers, named after its host.
     */
    suspend fun identify(url: String): Result<AddonManifest> {
        val base = AddonClient.normalizeBase(url)
        val host = base.toHttpUrlOrNull()?.takeIf { it.isHttps }?.host
            ?: return Result.failure(AddonException(AddonProblem.BadAddress))
        val client = AddonClient(base)
        return try {
            client.manifest().recoverCatching { failure ->
                if ((failure as? AddonException)?.problem != AddonProblem.NoManifest) throw failure
                client.probeSearch().getOrElse { throw failure }
                AddonManifest(id = host, name = host, resources = listOf("search", "stream"))
            }.mapCatching { manifest ->
                if (manifest.requiresAttestation) throw AddonException(AddonProblem.NeedsAttestation)
                manifest
            }
        } finally {
            client.close()
        }
    }

    fun add(url: String, manifest: AddonManifest): AddonConfig {
        val config = AddonConfig(
            id = UUID.randomUUID().toString().replace("-", "").take(12),
            url = AddonClient.normalizeBase(url),
            name = manifest.displayName,
            version = manifest.version,
            qualityOptions = manifest.qualityOptions,
            allowDownloads = manifest.downloadsAllowed,
            needsLosslessOutput = manifest.requiresLosslessOutput,
        )
        save { it + config }
        return config
    }

    /** Takes in what a fresh manifest says, keeping the listener's own choices. */
    fun refresh(id: String, manifest: AddonManifest) = change(id) { config ->
        val options = manifest.qualityOptions
        config.copy(
            name = manifest.displayName,
            version = manifest.version,
            qualityOptions = options,
            pickedQuality = config.pickedQuality?.takeIf { picked -> options.any { it.value == picked } },
            allowDownloads = manifest.downloadsAllowed,
            needsLosslessOutput = manifest.requiresLosslessOutput,
        )
    }

    fun setEnabled(id: String, enabled: Boolean) = change(id) { it.copy(enabled = enabled) }

    fun setQuality(id: String, value: String?) = change(id) { it.copy(pickedQuality = value) }

    fun remove(id: String) {
        save { list -> list.filterNot { it.id == id } }
        synchronized(clients) { clients.remove(id) }?.close()
    }

    /** Moves an add-on one place up ([by] -1) or down (+1) in the order of preference. */
    fun move(id: String, by: Int) = save { list ->
        val from = list.indexOfFirst { it.id == id }
        val to = from + by
        if (from < 0 || to !in list.indices) list
        else list.toMutableList().apply { add(to, removeAt(from)) }
    }

    private fun change(id: String, transform: (AddonConfig) -> AddonConfig) =
        save { list -> list.map { if (it.id == id) transform(it) else it } }

    private fun save(transform: (List<AddonConfig>) -> List<AddonConfig>) {
        if (isMainThread()) {
            synchronized(ioLock) {
                _addons.update(transform)
            }
            persistenceExecutor.execute {
                persistSnapshotLocked()
            }
            return
        }
        synchronized(ioLock) {
            val previous = _addons.value
            val next = transform(previous)
            if (persistSnapshotUnlocked(next)) {
                _addons.value = next
            }
        }
    }

    private fun persistSnapshotLocked(): Boolean = synchronized(ioLock) {
        persistSnapshotUnlocked(_addons.value)
    }

    private fun persistSnapshotUnlocked(target: List<AddonConfig>): Boolean {
        val encoded = AddonClient.JSON.encodeToString(SERIALIZER, target).toByteArray(Charsets.UTF_8)
        return try {
            val encrypted = credentialCipher.encrypt(encoded)
            preferences.commitSync { putString(KEY, encrypted) }.also { committed ->
                if (!committed) {
                    runCatching {
                        DiagnosticLog.record("addons", "failed to commit add-on configuration", DiagnosticLog.Level.WARNING)
                    }
                }
            }
        } finally {
            encoded.fill(0)
        }
    }

    private fun isMainThread(): Boolean = runCatching {
        Looper.getMainLooper()?.isCurrentThread == true
    }.getOrDefault(false)

    private fun load(): List<AddonConfig> = synchronized(ioLock) {
        val raw = preferences.getString(KEY, null)?.takeIf { it.isNotBlank() } ?: return@synchronized emptyList()
        if (raw.startsWith(ENCRYPTED_PREFIX)) {
            return@synchronized try {
                val clear = credentialCipher.decrypt(raw)
                val decoded = try {
                    clear.decodeToString()
                } finally {
                    clear.fill(0)
                }
                AddonClient.JSON.decodeFromString(SERIALIZER, decoded)
            } catch (_: GeneralSecurityException) {
                clearCorruptedStore()
                emptyList()
            } catch (_: IllegalArgumentException) {
                clearCorruptedStore()
                emptyList()
            } catch (_: SerializationException) {
                clearCorruptedStore()
                emptyList()
            }
        }

        // Legacy plaintext `lyra_addons`: parse first, then encrypt & persist without erasing source on failure.
        val legacy = try {
            AddonClient.JSON.decodeFromString(SERIALIZER, raw)
        } catch (_: SerializationException) {
            preferences.commitSync { remove(KEY) }
            return@synchronized emptyList()
        } catch (_: IllegalArgumentException) {
            preferences.commitSync { remove(KEY) }
            return@synchronized emptyList()
        }

        val plainBytes = raw.toByteArray(Charsets.UTF_8)
        try {
            val encrypted = credentialCipher.encrypt(plainBytes)
            preferences.commitSync { putString(KEY, encrypted) }
        } catch (_: GeneralSecurityException) {
            // Preserve existing plaintext entry so migration can retry safely next launch.
        } catch (_: IllegalArgumentException) {
            // Preserve existing plaintext entry so migration can retry safely next launch.
        } catch (_: IllegalStateException) {
            // Preserve existing plaintext entry if keystore/provider fails transiently.
        } finally {
            plainBytes.fill(0)
        }
        legacy
    }

    private fun clearCorruptedStore() {
        preferences.commitSync { remove(KEY) }
        credentialCipher.deleteKey()
    }

    companion object {
        private const val PREFS_NAME = "lyra_addons"
        private const val KEY = "addons"
        private const val KEY_ALIAS = "lyra_addons_aes_gcm_v1"
        private const val ENCRYPTED_PREFIX = "v1:"
        private val SERIALIZER = ListSerializer(AddonConfig.serializer())
        private val persistenceExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "lyra-addons-writer").apply { isDaemon = true }
        }

        @Volatile private var instance: AddonStore? = null

        fun get(context: Context): AddonStore =
            instance ?: synchronized(this) { instance ?: AddonStore(context).also { instance = it } }

        /** Warms the add-on registry off the main thread during startup. */
        fun preload(context: Context) {
            get(context)
        }
    }
}

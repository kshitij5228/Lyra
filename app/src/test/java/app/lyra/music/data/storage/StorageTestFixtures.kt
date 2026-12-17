package app.lyra.music.data.storage

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Pure-JVM Android Context stub backed by a temporary directory and in-memory SharedPreferences.
 * Enables deterministic testing of real file persistence, `.tmp`/`.bak` recovery, and migrations.
 */
internal class TestAppContext(root: File) : ContextWrapper(null) {
    private val files = File(root, "files").apply { mkdirs() }
    private val noBackup = File(root, "no_backup").apply { mkdirs() }
    private val prefsMap = ConcurrentHashMap<String, InMemorySharedPreferences>()

    override fun getApplicationContext(): Context = this
    override fun getFilesDir(): File = files
    override fun getNoBackupFilesDir(): File = noBackup
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        prefsMap.computeIfAbsent(name) { InMemorySharedPreferences() }
}

internal class InMemorySharedPreferences : SharedPreferences {
    private val data = ConcurrentHashMap<String, Any?>()
    private val listeners = ConcurrentHashMap.newKeySet<SharedPreferences.OnSharedPreferenceChangeListener>()

    override fun getAll(): MutableMap<String, *> = HashMap(data)
    override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (data[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
    override fun contains(key: String?): Boolean = key != null && data.containsKey(key)
    override fun edit(): SharedPreferences.Editor = EditorImpl()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        listener?.let(listeners::add)
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {
        listener?.let(listeners::remove)
    }

    private inner class EditorImpl : SharedPreferences.Editor {
        private val pending = LinkedHashMap<String, Any?>()
        private var clearRequested = false

        override fun putString(key: String?, value: String?) = applyKey(key, value)
        override fun putStringSet(key: String?, values: MutableSet<String>?) = applyKey(key, values?.toSet())
        override fun putInt(key: String?, value: Int) = applyKey(key, value)
        override fun putLong(key: String?, value: Long) = applyKey(key, value)
        override fun putFloat(key: String?, value: Float) = applyKey(key, value)
        override fun putBoolean(key: String?, value: Boolean) = applyKey(key, value)
        override fun remove(key: String?) = applyKey(key, REMOVE_SENTINEL)
        override fun clear(): SharedPreferences.Editor = apply { clearRequested = true }

        override fun commit(): Boolean {
            flush()
            return true
        }

        override fun apply() {
            flush()
        }

        private fun applyKey(key: String?, value: Any?): SharedPreferences.Editor = apply {
            if (key != null) pending[key] = value
        }

        private fun flush() {
            val changedKeys = ArrayList<String>()
            if (clearRequested) {
                changedKeys.addAll(data.keys)
                data.clear()
            }
            pending.forEach { (k, v) ->
                if (v === REMOVE_SENTINEL || v == null) {
                    data.remove(k)
                } else {
                    data[k] = v
                }
                changedKeys.add(k)
            }
            changedKeys.distinct().forEach { k ->
                listeners.forEach { it.onSharedPreferenceChanged(this@InMemorySharedPreferences, k) }
            }
        }
    }

    private companion object {
        val REMOVE_SENTINEL = Any()
    }
}

package tr.eroldizdar.agpaylas.data

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import org.json.JSONArray
import java.io.File
import java.util.UUID

class SettingsStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("agpaylas_prefs", Context.MODE_PRIVATE)

    companion object {
        const val APP_VERSION = "1.0.3"
        const val PROTO_VERSION = 1
        const val DEFAULT_HTTP_PORT = 45455
        const val DISCOVERY_PORT = 45454
        const val MODE_FULL = "full"
        const val MODE_READ_UPLOAD = "read_upload"
        const val MODE_READ_ONLY = "read_only"
    }

    val isTelevision: Boolean by lazy {
        val um = context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        um?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION
    }

    val platform: String get() = if (isTelevision) "android_tv" else "android"

    var deviceId: String
        get() {
            var id = prefs.getString("device_id", null)
            if (id.isNullOrBlank()) {
                id = UUID.randomUUID().toString()
                prefs.edit().putString("device_id", id).apply()
            }
            return id
        }
        set(v) = prefs.edit().putString("device_id", v).apply()

    var deviceName: String
        get() = prefs.getString("device_name", null)
            ?: "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank {
                if (isTelevision) "Android-TV" else "Android-Device"
            }
        set(v) = prefs.edit().putString("device_name", v.trim()).apply()

    var language: String
        get() = prefs.getString("language", "tr") ?: "tr"
        set(v) = prefs.edit().putString("language", if (v == "en") "en" else "tr").apply()

    var accessMode: String
        get() = prefs.getString("access_mode", MODE_FULL) ?: MODE_FULL
        set(v) = prefs.edit().putString("access_mode", v).apply()

    var sharedPath: String
        get() {
            val saved = prefs.getString("shared_path", null)
            if (!saved.isNullOrBlank()) return saved
            val dir = defaultSharedDir()
            return dir.absolutePath
        }
        set(v) = prefs.edit().putString("shared_path", v).apply()

    var sharedLabel: String
        get() = prefs.getString("shared_label", null) ?: File(sharedPath).name.ifBlank { "AgPaylas" }
        set(v) = prefs.edit().putString("shared_label", v).apply()

    var httpPort: Int
        get() = prefs.getInt("http_port", DEFAULT_HTTP_PORT)
        set(v) = prefs.edit().putInt("http_port", v).apply()

    fun defaultSharedDir(): File {
        val base = context.getExternalFilesDir("Shared") ?: File(context.filesDir, "Shared")
        if (!base.exists()) base.mkdirs()
        return base
    }

    fun loadKnownPeers(): List<PeerInfo> {
        val raw = prefs.getString("known_peers", "[]") ?: "[]"
        val out = mutableListOf<PeerInfo>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val p = PeerInfo.fromJson(arr.getJSONObject(i))
                if (p.id.isNotBlank() && p.id != deviceId) out.add(p)
            }
        } catch (_: Exception) {}
        return out
    }

    fun saveKnownPeers(list: List<PeerInfo>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs.edit().putString("known_peers", arr.toString()).apply()
    }
}

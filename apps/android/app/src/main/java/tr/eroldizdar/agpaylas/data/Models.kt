package tr.eroldizdar.agpaylas.data

import org.json.JSONObject

data class PeerInfo(
    val id: String,
    val name: String,
    val platform: String,
    val host: String,
    val httpPort: Int,
    val shareLabel: String,
    val accessMode: String,
    val version: String,
    val lastSeenMs: Long,
    val online: Boolean = true
) {
    val baseUrl: String get() = "http://$host:$httpPort"

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("platform", platform)
        .put("host", host)
        .put("httpPort", httpPort)
        .put("shareLabel", shareLabel)
        .put("accessMode", accessMode)
        .put("version", version)
        .put("lastSeenMs", lastSeenMs)

    companion object {
        fun fromJson(o: JSONObject): PeerInfo = PeerInfo(
            id = o.optString("id"),
            name = o.optString("name", "Device"),
            platform = o.optString("platform", "other"),
            host = o.optString("host"),
            httpPort = o.optInt("httpPort", 45455),
            shareLabel = o.optString("shareLabel", "Shared"),
            accessMode = o.optString("accessMode", "full"),
            version = o.optString("version", "1.0.0"),
            lastSeenMs = o.optLong("lastSeenMs", 0L),
            online = false
        )
    }
}

data class FileItem(
    val name: String,
    val relativePath: String,
    val isDir: Boolean,
    val size: Long,
    val modifiedAt: String,
    val mimeType: String,
    val editable: Boolean
)

package tr.eroldizdar.agpaylas.server

import fi.iki.elonen.NanoHTTPD
import org.json.JSONArray
import org.json.JSONObject
import tr.eroldizdar.agpaylas.data.PeerInfo
import tr.eroldizdar.agpaylas.data.SettingsStore
import tr.eroldizdar.agpaylas.discovery.DiscoveryManager
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LanHttpServer(
    port: Int,
    private val store: SettingsStore,
    private val discovery: DiscoveryManager,
    private val onPeerHello: (PeerInfo) -> Unit
) : NanoHTTPD("0.0.0.0", port) {

    private val isoFmt: SimpleDateFormat
        get() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }

    private fun jsonResp(status: Response.Status, obj: JSONObject): Response {
        val r = newFixedLengthResponse(status, "application/json; charset=utf-8", obj.toString())
        return addCors(r)
    }

    private fun errResp(status: Response.Status, code: String, msg: String): Response =
        jsonResp(status, JSONObject().put("code", code).put("error", msg))

    private fun addCors(r: Response): Response {
        r.addHeader("Access-Control-Allow-Origin", "*")
        r.addHeader("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
        r.addHeader("Access-Control-Allow-Headers", "Content-Type, Range")
        r.addHeader("Access-Control-Expose-Headers", "Content-Length, Content-Range, Accept-Ranges")
        return r
    }

    private fun rootDir(): File {
        val dir = File(store.sharedPath)
        if (!dir.exists()) dir.mkdirs()
        return dir.canonicalFile
    }

    private fun resolveSafe(relRaw: String?): Pair<File, String>? {
        val root = rootDir()
        val rel = (relRaw ?: "").replace("\\", "/").trim().trimStart('/')
        if (rel.startsWith("..") || "/$rel/".contains("/../") || rel.startsWith("/") || (rel.length >= 2 && rel[1] == ':')) {
            return null
        }
        val target = if (rel.isEmpty()) root else File(root, rel)
        val canon = try { target.canonicalFile } catch (_: Exception) { return null }
        if (canon != root && !canon.path.startsWith(root.path + File.separator)) {
            return null
        }
        val cleanRel = if (canon == root) "" else canon.path.removePrefix(root.path + File.separator).replace(File.separatorChar, '/')
        return canon to cleanRel
    }

    private fun validateName(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty() || n == "." || n == "..") return false
        return n.none { it in "/\\:*?\"<>|" }
    }

    private fun canUpload(): Boolean =
        store.accessMode == SettingsStore.MODE_FULL || store.accessMode == SettingsStore.MODE_READ_UPLOAD

    private fun canFullEdit(): Boolean = store.accessMode == SettingsStore.MODE_FULL

    private fun detectMime(name: String): String {
        return when (name.substringAfterLast('.', "").lowercase(Locale.US)) {
            "txt", "md", "log", "ini", "cfg", "conf", "json", "xml", "csv", "yaml", "yml", "kt", "java", "js", "css", "html" -> "text/plain; charset=utf-8"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "pdf" -> "application/pdf"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    private fun isEditable(f: File): Boolean {
        if (f.isDirectory || f.length() > 5 * 1024 * 1024) return false
        return f.extension.lowercase(Locale.US) in setOf(
            "txt", "md", "json", "xml", "csv", "ini", "cfg", "conf", "log",
            "yaml", "yml", "html", "css", "js", "ts", "kt", "java", "py", "go", "sql", "sh"
        )
    }

    private fun readBodyString(session: IHTTPSession): String {
        val map = HashMap<String, String>()
        session.parseBody(map)
        return map["postData"] ?: ""
    }

    override fun serve(session: IHTTPSession): Response {
        if (session.method == Method.OPTIONS) {
            return addCors(newFixedLengthResponse(Response.Status.NO_CONTENT, "text/plain", ""))
        }

        val uri = session.uri ?: "/"
        val params = session.parameters

        return try {
            when (uri) {
                "/api/info" -> handleInfo()
                "/api/peers/hello" -> handleHello(session)
                "/api/files" -> if (session.method == Method.DELETE) handleDelete(params) else handleList(params)
                "/api/files/download" -> handleDownload(session, params)
                "/api/files/preview" -> handlePreview(params)
                "/api/files/content" -> handleSaveContent(session, params)
                "/api/files/upload" -> handleUpload(session, params)
                "/api/files/mkdir" -> handleMkdir(session)
                "/api/files/rename" -> handleRename(session)
                "/api/download-zip" -> handleZip(params)
                "/api/events" -> addCors(newFixedLengthResponse(Response.Status.OK, "text/event-stream", ": connected\n\n"))
                "/" -> addCors(newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", simpleLandingHtml()))
                else -> errResp(Response.Status.NOT_FOUND, "NOT_FOUND", "Endpoint not found")
            }
        } catch (e: Exception) {
            errResp(Response.Status.INTERNAL_ERROR, "ERROR", e.message ?: "Internal error")
        }
    }

    private fun escapeHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")

    private fun simpleLandingHtml(): String {
        val name = escapeHtml(store.deviceName)
        val ver = escapeHtml(SettingsStore.APP_VERSION)
        return """
            <!doctype html><html lang="tr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
            <title>AğPaylaş — $name</title>
            <style>body{font-family:system-ui,sans-serif;background:#0b1220;color:#f1f5f9;padding:24px;line-height:1.5}
            a{color:#38bdf8}.card{max-width:640px;margin:auto;background:#15223b;border:1px solid #334155;border-radius:14px;padding:20px}</style>
            </head><body><div class="card"><h1>AğPaylaş · $name</h1>
            <p>Bu Android cihaz yerel ağda dosya paylaşımına açık (v$ver). Dosyaları görmek, indirmek ve düzenlemek için aynı ağdaki Windows veya Android/TV <strong>AğPaylaş</strong> uygulamasını açın — otomatik eşleşir.</p>
            <p><a href="/api/files?path=">JSON Dizin Listesi (/api/files)</a></p>
            <small>Erol Dizdar · <a href="https://www.eroldizdar.tr">https://www.eroldizdar.tr</a> · MIT License</small></div></body></html>
        """.trimIndent()
    }

    private fun handleInfo(): Response {
        val obj = JSONObject()
            .put("app", "agpaylas")
            .put("proto", SettingsStore.PROTO_VERSION)
            .put("id", store.deviceId)
            .put("name", store.deviceName)
            .put("platform", store.platform)
            .put("httpPort", listeningPort)
            .put("shareLabel", store.sharedLabel)
            .put("accessMode", store.accessMode)
            .put("version", SettingsStore.APP_VERSION)
            .put("shareReady", true)
        return jsonResp(Response.Status.OK, obj)
    }

    private fun handleHello(session: IHTTPSession): Response {
        val body = readBodyString(session)
        if (body.isNotBlank()) {
            try {
                val o = JSONObject(body)
                val id = o.optString("id")
                if (id.isNotBlank() && id != store.deviceId) {
                    val host = session.remoteIpAddress ?: ""
                    val peer = PeerInfo(
                        id = id,
                        name = o.optString("name", "Device"),
                        platform = o.optString("platform", "other"),
                        host = host,
                        httpPort = o.optInt("httpPort", SettingsStore.DEFAULT_HTTP_PORT),
                        shareLabel = o.optString("shareLabel", "Shared"),
                        accessMode = o.optString("accessMode", SettingsStore.MODE_FULL),
                        version = o.optString("version", "1.0.0"),
                        lastSeenMs = System.currentTimeMillis(),
                        online = true
                    )
                    discovery.registerPeer(peer)
                    onPeerHello(peer)
                }
            } catch (_: Exception) {}
        }
        return handleInfo()
    }

    private fun handleList(params: Map<String, List<String>>): Response {
        val resolved = resolveSafe(params["path"]?.firstOrNull())
            ?: return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Invalid path")
        val (dir, cleanRel) = resolved
        if (!dir.exists() || !dir.isDirectory) {
            return errResp(Response.Status.NOT_FOUND, "NOT_FOUND", "Directory not found")
        }
        val items = JSONArray()
        dir.listFiles()?.forEach { f ->
            val rel = if (cleanRel.isEmpty()) f.name else "$cleanRel/${f.name}"
            items.put(
                JSONObject()
                    .put("name", f.name)
                    .put("relativePath", rel)
                    .put("isDir", f.isDirectory)
                    .put("size", if (f.isDirectory) 0L else f.length())
                    .put("modifiedAt", isoFmt.format(Date(f.lastModified())))
                    .put("mimeType", if (f.isDirectory) "" else detectMime(f.name))
                    .put("editable", isEditable(f))
            )
        }
        return jsonResp(Response.Status.OK, JSONObject().put("path", cleanRel).put("items", items))
    }

    private fun handleDownload(session: IHTTPSession, params: Map<String, List<String>>): Response {
        val resolved = resolveSafe(params["path"]?.firstOrNull())
            ?: return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Invalid path")
        val file = resolved.first
        if (!file.exists() || !file.isFile) {
            return errResp(Response.Status.NOT_FOUND, "NOT_FOUND", "File not found")
        }
        val fileLen = file.length()
        val mime = detectMime(file.name)
        val range = session.headers["range"]
        if (range != null && range.startsWith("bytes=")) {
            val parts = range.removePrefix("bytes=").split("-")
            val start = parts.getOrNull(0)?.toLongOrNull() ?: 0L
            val end = parts.getOrNull(1)?.toLongOrNull()?.coerceAtMost(fileLen - 1) ?: (fileLen - 1)
            if (start < 0 || start >= fileLen || end < start) {
                val r416 = newFixedLengthResponse(Response.Status.RANGE_NOT_SATISFIABLE, "text/plain", "")
                r416.addHeader("Content-Range", "bytes */$fileLen")
                return addCors(r416)
            }
            val contentLen = end - start + 1
            val fis = FileInputStream(file)
            var remaining = start
            while (remaining > 0) {
                val skipped = fis.skip(remaining)
                if (skipped <= 0) break
                remaining -= skipped
            }
            val resp = newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime, fis, contentLen)
            resp.addHeader("Content-Range", "bytes $start-$end/$fileLen")
            resp.addHeader("Accept-Ranges", "bytes")
            resp.addHeader("Content-Disposition", "attachment; filename=\"${file.name.replace("\"", "")}\"")
            return addCors(resp)
        }
        val resp = newFixedLengthResponse(Response.Status.OK, mime, FileInputStream(file), fileLen)
        resp.addHeader("Accept-Ranges", "bytes")
        resp.addHeader("Content-Disposition", "attachment; filename=\"${file.name.replace("\"", "")}\"")
        return addCors(resp)
    }

    private fun handlePreview(params: Map<String, List<String>>): Response {
        val resolved = resolveSafe(params["path"]?.firstOrNull())
            ?: return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Invalid path")
        val file = resolved.first
        if (!file.exists() || !file.isFile) {
            return errResp(Response.Status.NOT_FOUND, "NOT_FOUND", "File not found")
        }
        if (file.length() > 5 * 1024 * 1024) {
            return errResp(Response.Status.BAD_REQUEST, "TOO_LARGE", "File too large")
        }
        val content = file.readText(Charsets.UTF_8)
        return jsonResp(
            Response.Status.OK,
            JSONObject()
                .put("name", file.name)
                .put("size", file.length())
                .put("modifiedAt", isoFmt.format(Date(file.lastModified())))
                .put("mimeType", detectMime(file.name))
                .put("content", content)
        )
    }

    private fun handleSaveContent(session: IHTTPSession, params: Map<String, List<String>>): Response {
        if (!canFullEdit()) return errResp(Response.Status.FORBIDDEN, "READ_ONLY", "Read-only mode")
        val resolved = resolveSafe(params["path"]?.firstOrNull())
            ?: return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Invalid path")
        val file = resolved.first
        val req = JSONObject(readBodyString(session))
        val expected = req.optString("expectedMtime", "")
        if (file.exists() && expected.isNotEmpty()) {
            val actual = isoFmt.format(Date(file.lastModified()))
            if (actual != expected) {
                return errResp(Response.Status.CONFLICT, "CONFLICT", "File modified on another device")
            }
        }
        val tmp = File(file.parentFile, file.name + ".agpaylas.tmp")
        tmp.writeText(req.optString("content", ""), Charsets.UTF_8)
        if (file.exists()) file.delete()
        tmp.renameTo(file)
        return jsonResp(
            Response.Status.OK,
            JSONObject()
                .put("ok", true)
                .put("modifiedAt", isoFmt.format(Date(file.lastModified())))
        )
    }

    private fun handleUpload(session: IHTTPSession, params: Map<String, List<String>>): Response {
        if (!canUpload()) return errResp(Response.Status.FORBIDDEN, "READ_ONLY", "Upload disabled")
        val resolved = resolveSafe(params["path"]?.firstOrNull())
            ?: return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Invalid path")
        val dir = resolved.first
        if (!dir.exists() || !dir.isDirectory) {
            return errResp(Response.Status.NOT_FOUND, "NOT_FOUND", "Folder not found")
        }
        val filesMap = HashMap<String, String>()
        session.parseBody(filesMap)
        val saved = JSONArray()
        for ((key, tmpPath) in filesMap) {
            if (!key.startsWith("file")) continue
            val origName = session.parameters[key]?.firstOrNull()?.substringAfterLast('/')?.substringAfterLast('\\')
                ?: "upload_${System.currentTimeMillis()}"
            if (!validateName(origName)) continue
            var dst = File(dir, origName)
            if (dst.exists()) {
                val dot = origName.lastIndexOf('.')
                val stem = if (dot > 0) origName.substring(0, dot) else origName
                val ext = if (dot > 0) origName.substring(dot) else ""
                var i = 1
                while (dst.exists()) {
                    dst = File(dir, "$stem ($i)$ext")
                    i++
                }
            }
            FileInputStream(File(tmpPath)).use { input ->
                FileOutputStream(dst).use { output -> input.copyTo(output) }
            }
            saved.put(dst.name)
        }
        return jsonResp(Response.Status.OK, JSONObject().put("ok", true).put("files", saved))
    }

    private fun handleMkdir(session: IHTTPSession): Response {
        if (!canUpload()) return errResp(Response.Status.FORBIDDEN, "READ_ONLY", "Upload disabled")
        val req = JSONObject(readBodyString(session))
        val name = req.optString("name").trim()
        if (!validateName(name)) return errResp(Response.Status.BAD_REQUEST, "INVALID_NAME", "Invalid folder name")
        val resolved = resolveSafe(req.optString("path"))
            ?: return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Invalid path")
        val dst = File(resolved.first, name)
        dst.mkdirs()
        return jsonResp(Response.Status.OK, JSONObject().put("ok", true))
    }

    private fun handleRename(session: IHTTPSession): Response {
        if (!canFullEdit()) return errResp(Response.Status.FORBIDDEN, "READ_ONLY", "Read-only mode")
        val req = JSONObject(readBodyString(session))
        val newName = req.optString("newName").trim()
        if (!validateName(newName)) return errResp(Response.Status.BAD_REQUEST, "INVALID_NAME", "Invalid name")
        val resolved = resolveSafe(req.optString("path"))
            ?: return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Invalid path")
        if (resolved.second.isEmpty()) return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Cannot rename root")
        val dst = File(resolved.first.parentFile, newName)
        resolved.first.renameTo(dst)
        return jsonResp(Response.Status.OK, JSONObject().put("ok", true))
    }

    private fun handleDelete(params: Map<String, List<String>>): Response {
        if (!canFullEdit()) return errResp(Response.Status.FORBIDDEN, "READ_ONLY", "Read-only mode")
        val resolved = resolveSafe(params["path"]?.firstOrNull())
            ?: return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Invalid path")
        if (resolved.second.isEmpty()) return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Cannot delete root")
        resolved.first.deleteRecursively()
        return jsonResp(Response.Status.OK, JSONObject().put("ok", true))
    }

    private fun handleZip(params: Map<String, List<String>>): Response {
        val resolved = resolveSafe(params["path"]?.firstOrNull())
            ?: return errResp(Response.Status.FORBIDDEN, "FORBIDDEN", "Invalid path")
        val target = resolved.first
        if (!target.exists()) return errResp(Response.Status.NOT_FOUND, "NOT_FOUND", "Not found")
        val pis = PipedInputStream()
        val pos = PipedOutputStream(pis)
        Thread {
            try {
                ZipOutputStream(pos).use { zos ->
                    target.walkTopDown().filter { it.isFile }.forEach { f ->
                        val entryName = f.relativeTo(target).path.replace(File.separatorChar, '/')
                        zos.putNextEntry(ZipEntry(entryName))
                        FileInputStream(f).use { it.copyTo(zos) }
                        zos.closeEntry()
                    }
                }
            } catch (_: Exception) {
                try { pos.close() } catch (_: Exception) {}
            }
        }.start()
        val resp = newChunkedResponse(Response.Status.OK, "application/zip", pis)
        resp.addHeader("Content-Disposition", "attachment; filename=\"${target.name.ifBlank { "shared" }}.zip\"")
        return addCors(resp)
    }
}

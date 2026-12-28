package tr.eroldizdar.agpaylas.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.provider.OpenableColumns
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tr.eroldizdar.agpaylas.R
import tr.eroldizdar.agpaylas.client.PeerClient
import tr.eroldizdar.agpaylas.data.FileItem
import tr.eroldizdar.agpaylas.data.SettingsStore
import java.io.File
import java.net.URLEncoder

class FileBrowserActivity : AppCompatActivity() {
    private lateinit var store: SettingsStore
    private lateinit var baseUrl: String
    private lateinit var peerName: String
    private lateinit var accessMode: String
    private var currentPath = ""
    private lateinit var listContainer: LinearLayout
    private lateinit var pathLabel: TextView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val uploadLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) uploadUri(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SettingsStore(this)
        baseUrl = intent.getStringExtra("baseUrl") ?: ""
        peerName = intent.getStringExtra("name") ?: "Device"
        accessMode = intent.getStringExtra("accessMode") ?: SettingsStore.MODE_FULL
        buildUi()
        loadDir("")
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun tr(t: String, e: String): String = if (store.language == "en") e else t
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_SHORT).show()

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@FileBrowserActivity, R.color.bg_dark))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }
        scroll.addView(root, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(scroll)

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        head.addView(makeBtn("<") {
            if (currentPath.isEmpty()) finish()
            else loadDir(currentPath.substringBeforeLast('/', ""))
        })
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        titleBox.addView(TextView(this).apply {
            text = peerName
            textSize = 18f
            setTypeface(typeface, Typeface.BOLD)
        })
        pathLabel = TextView(this).apply {
            text = "/"
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@FileBrowserActivity, R.color.text_muted))
        }
        titleBox.addView(pathLabel)
        head.addView(titleBox)
        head.addView(makeBtn(tr("Yenile", "Refresh")) { loadDir(currentPath) })
        root.addView(head)

        if (accessMode == SettingsStore.MODE_FULL || accessMode == SettingsStore.MODE_READ_UPLOAD) {
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 0, 0, dp(12))
            }
            actions.addView(makeBtn(tr("+ Klasör", "+ Folder")) { promptNewFolder() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            actions.addView(makeBtn(tr("Dosya Yükle", "Upload File")) {
                try {
                    uploadLauncher.launch(arrayOf("*/*"))
                } catch (_: Exception) {
                    toast(tr("Dosya seçici açılamadı.", "File picker unavailable."))
                }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
            root.addView(actions)
        }

        listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listContainer)
    }

    private fun loadDir(path: String) {
        scope.launch {
            try {
                val items = withContext(Dispatchers.IO) { PeerClient.listFiles(baseUrl, path) }
                currentPath = path
                pathLabel.text = if (path.isEmpty()) "/" else "/$path"
                renderItems(items)
            } catch (e: Exception) {
                toast(tr("Yüklenemedi: ${e.message}", "Failed: ${e.message}"))
            }
        }
    }

    private fun renderItems(items: List<FileItem>) {
        listContainer.removeAllViews()
        if (items.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = tr("Bu klasör boş.", "This folder is empty.")
                setPadding(dp(8), dp(24), dp(8), dp(24))
                setTextColor(ContextCompat.getColor(this@FileBrowserActivity, R.color.text_muted))
            })
            return
        }
        for (item in items) {
            val card = LinearLayout(this).apply {
                setBackgroundResource(R.drawable.focus_card_bg)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                isClickable = true
                setOnClickListener {
                    if (item.isDir) loadDir(item.relativePath)
                    else showFileActions(item)
                }
                setOnLongClickListener {
                    showFileActions(item)
                    true
                }
            }
            val badge = TextView(this).apply {
                text = if (item.isDir) "DIR" else if (item.editable) "TXT" else "FILE"
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@FileBrowserActivity, if (item.isDir) R.color.teal else R.color.primary))
                setPadding(0, 0, dp(10), 0)
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = item.name
                textSize = if (store.isTelevision) 17f else 15f
                setTypeface(typeface, Typeface.BOLD)
            })
            info.addView(TextView(this).apply {
                text = if (item.isDir) tr("Klasör", "Folder") else formatSize(item.size)
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@FileBrowserActivity, R.color.text_muted))
            })
            card.addView(badge)
            card.addView(info)
            listContainer.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
    }

    private fun showFileActions(item: FileItem) {
        val opts = mutableListOf<String>()
        val actions = mutableListOf<() -> Unit>()

        if (!item.isDir && item.editable && accessMode == SettingsStore.MODE_FULL) {
            opts.add(tr("Düzenle", "Edit"))
            actions.add {
                startActivity(Intent(this, TextEditorActivity::class.java).apply {
                    putExtra("baseUrl", baseUrl)
                    putExtra("path", item.relativePath)
                    putExtra("name", item.name)
                })
            }
        }
        if (!item.isDir && (item.mimeType.startsWith("video/") || item.mimeType.startsWith("audio/"))) {
            opts.add(tr("Oynat (Yayın)", "Play (Stream)"))
            actions.add {
                val enc = URLEncoder.encode(item.relativePath, "UTF-8")
                val url = "$baseUrl/api/files/download?path=$enc"
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(Uri.parse(url), item.mimeType)
                }
                try { startActivity(intent) } catch (_: Exception) { toast(tr("Oynatıcı bulunamadı.", "No player found.")) }
            }
        }
        if (!item.isDir) {
            opts.add(tr("İndir", "Download"))
            actions.add { downloadItem(item) }
        }
        if (accessMode == SettingsStore.MODE_FULL) {
            opts.add(tr("Yeniden Adlandır", "Rename"))
            actions.add { promptRename(item) }
            opts.add(tr("Sil", "Delete"))
            actions.add { confirmDelete(item) }
        }
        AlertDialog.Builder(this)
            .setTitle(item.name)
            .setItems(opts.toTypedArray()) { _, idx -> actions[idx]() }
            .setNegativeButton(tr("Kapat", "Close"), null)
            .show()
    }

    private fun downloadItem(item: FileItem) {
        scope.launch {
            try {
                val dlDir = getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: filesDir
                val dest = File(dlDir, item.name)
                withContext(Dispatchers.IO) {
                    PeerClient.downloadFile(baseUrl, item.relativePath, dest)
                }
                toast(tr("İndirildi: ${dest.name}", "Downloaded: ${dest.name}"))
            } catch (e: Exception) {
                toast(tr("İndirme hatası: ${e.message}", "Download failed: ${e.message}"))
            }
        }
    }

    private fun uploadUri(uri: Uri) {
        scope.launch {
            try {
                val name = queryDisplayName(uri) ?: "upload_${System.currentTimeMillis()}"
                val code = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { inp ->
                        PeerClient.uploadStream(baseUrl, currentPath, name, inp)
                    } ?: 500
                }
                if (code in 200..299) {
                    toast(tr("Yüklendi: $name", "Uploaded: $name"))
                    loadDir(currentPath)
                } else {
                    toast(tr("Yükleme hatası ($code)", "Upload failed ($code)"))
                }
            } catch (e: Exception) {
                toast(e.message ?: "Error")
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) return c.getString(idx)
        }
        return null
    }

    private fun promptNewFolder() {
        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_TEXT }
        AlertDialog.Builder(this)
            .setTitle(tr("Yeni Klasör", "New Folder"))
            .setView(input)
            .setPositiveButton(tr("Oluştur", "Create")) { _, _ ->
                val n = input.text.toString().trim()
                if (n.isEmpty()) return@setPositiveButton
                scope.launch {
                    withContext(Dispatchers.IO) { PeerClient.mkdir(baseUrl, currentPath, n) }
                    loadDir(currentPath)
                }
            }
            .setNegativeButton(tr("İptal", "Cancel"), null)
            .show()
    }

    private fun promptRename(item: FileItem) {
        val input = EditText(this).apply { setText(item.name) }
        AlertDialog.Builder(this)
            .setTitle(tr("Yeniden Adlandır", "Rename"))
            .setView(input)
            .setPositiveButton(tr("Kaydet", "Save")) { _, _ ->
                val n = input.text.toString().trim()
                if (n.isEmpty() || n == item.name) return@setPositiveButton
                scope.launch {
                    withContext(Dispatchers.IO) { PeerClient.rename(baseUrl, item.relativePath, n) }
                    loadDir(currentPath)
                }
            }
            .setNegativeButton(tr("İptal", "Cancel"), null)
            .show()
    }

    private fun confirmDelete(item: FileItem) {
        AlertDialog.Builder(this)
            .setTitle(item.name)
            .setMessage(tr("Silinsin mi? Bu işlem geri alınamaz.", "Delete? This cannot be undone."))
            .setPositiveButton(tr("Sil", "Delete")) { _, _ ->
                scope.launch {
                    withContext(Dispatchers.IO) { PeerClient.delete(baseUrl, item.relativePath) }
                    loadDir(currentPath)
                }
            }
            .setNegativeButton(tr("İptal", "Cancel"), null)
            .show()
    }

    private fun formatSize(b: Long): String {
        if (b < 1024) return "$b B"
        val kb = b / 1024.0
        if (kb < 1024) return String.format("%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format("%.1f MB", mb)
        return String.format("%.2f GB", mb / 1024.0)
    }

    private fun makeBtn(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setBackgroundResource(R.drawable.focus_btn_bg)
        setTextColor(ContextCompat.getColor(this@FileBrowserActivity, android.R.color.white))
        setPadding(dp(12), dp(8), dp(12), dp(8))
        isFocusable = true
        setOnClickListener { onClick() }
    }
}

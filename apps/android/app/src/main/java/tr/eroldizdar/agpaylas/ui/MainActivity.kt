package tr.eroldizdar.agpaylas.ui

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tr.eroldizdar.agpaylas.R
import tr.eroldizdar.agpaylas.client.PeerClient
import tr.eroldizdar.agpaylas.data.PeerInfo
import tr.eroldizdar.agpaylas.data.SettingsStore
import tr.eroldizdar.agpaylas.discovery.DiscoveryManager
import tr.eroldizdar.agpaylas.server.ShareForegroundService
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var store: SettingsStore
    private lateinit var discovery: DiscoveryManager
    private lateinit var root: LinearLayout
    private lateinit var peersContainer: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var folderText: TextView
    private lateinit var shareToggleBtn: Button
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var lastPeers: List<PeerInfo> = emptyList()

    private val pickDirLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {}
            val resolved = tryResolveLocalPath(uri)
            if (resolved != null && resolved.exists() && resolved.isDirectory) {
                store.sharedPath = resolved.absolutePath
                store.sharedLabel = resolved.name
                toast(tr("Klasör güncellendi.", "Folder updated."))
            } else {
                // Reliable fallback for scoped/TV ROMs
                val def = store.defaultSharedDir()
                store.sharedPath = def.absolutePath
                store.sharedLabel = def.name
                toast(
                    tr(
                        "Bu cihazda doğrudan erişim sınırlı; uygulama paylaşım klasörü kullanıldı: ${def.name}",
                        "Direct access limited on this device; using app shared folder: ${def.name}"
                    )
                )
            }
            refreshLocalCard()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SettingsStore(this)
        discovery = DiscoveryManager(this, store) { list ->
            runOnUiThread {
                lastPeers = list
                renderPeers(list)
            }
        }
        buildUi()
        startSharingService()
        discovery.start()
        checkUpdates(silent = true)
    }

    override fun onDestroy() {
        discovery.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun tr(t: String, e: String): String = if (store.language == "en") e else t

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun tryResolveLocalPath(uri: Uri): File? {
        return try {
            val docId = DocumentsContract.getTreeDocumentId(uri)
            if (docId.startsWith("primary:")) {
                val rel = docId.removePrefix("primary:")
                File("/storage/emulated/0", rel)
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.bg_dark))
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(24))
        }
        scroll.addView(root, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        setContentView(scroll)

        renderScreen()
    }

    private fun renderScreen() {
        root.removeAllViews()
        val isTv = store.isTelevision

        // Header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(14))
        }
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            layoutParams = LinearLayout.LayoutParams(dp(if (isTv) 48 else 40), dp(if (isTv) 48 else 40))
        }
        val titleBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        titleBox.addView(TextView(this).apply {
            text = "AğPaylaş"
            textSize = if (isTv) 24f else 20f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        })
        titleBox.addView(TextView(this).apply {
            text = "v${SettingsStore.APP_VERSION} · ${if (isTv) "Android TV" else "Android"}"
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
        })

        val langBtn = makeBtn(if (store.language == "tr") "TR" else "EN") {
            store.language = if (store.language == "tr") "en" else "tr"
            renderScreen()
        }
        val aboutBtn = makeBtn(tr("Hakkında", "About")) { showAboutDialog() }

        header.addView(logo)
        header.addView(titleBox)
        header.addView(langBtn, marginLP(dp(8)))
        header.addView(aboutBtn, marginLP(dp(8)))
        root.addView(header)

        // Local Device Card
        val localCard = makeCard().apply { orientation = LinearLayout.VERTICAL }
        localCard.addView(TextView(this).apply {
            text = tr("Bu Cihaz (${store.deviceName})", "This Device (${store.deviceName})")
            textSize = if (isTv) 18f else 16f
            setTypeface(typeface, Typeface.BOLD)
        })
        statusText = TextView(this).apply {
            textSize = 13f
            setPadding(0, dp(4), 0, dp(4))
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.teal))
        }
        folderText = TextView(this).apply {
            textSize = 12f
            setPadding(0, 0, 0, dp(10))
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
        }
        localCard.addView(statusText)
        localCard.addView(folderText)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pickBtn = makeBtn(tr("Klasör Seç", "Choose Folder")) {
            try {
                pickDirLauncher.launch(null)
            } catch (_: Exception) {
                val def = store.defaultSharedDir()
                store.sharedPath = def.absolutePath
                store.sharedLabel = def.name
                refreshLocalCard()
                toast(tr("Uygulama klasörü paylaşıldı: ${def.name}", "Sharing app folder: ${def.name}"))
            }
        }
        shareToggleBtn = makeBtn(tr("Durdur", "Stop")) {
            if (ShareForegroundService.isRunning) {
                stopService(Intent(this, ShareForegroundService::class.java))
                ShareForegroundService.isRunning = false
            } else {
                startSharingService()
            }
            refreshLocalCard()
        }
        val modeBtn = makeBtn(modeShortLabel(store.accessMode)) {
            store.accessMode = when (store.accessMode) {
                SettingsStore.MODE_FULL -> SettingsStore.MODE_READ_UPLOAD
                SettingsStore.MODE_READ_UPLOAD -> SettingsStore.MODE_READ_ONLY
                else -> SettingsStore.MODE_FULL
            }
            renderScreen()
        }

        btnRow.addView(pickBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        btnRow.addView(shareToggleBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        btnRow.addView(modeBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = dp(8) })
        localCard.addView(btnRow)
        root.addView(localCard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(14) })

        // Peers Section Header
        val peerHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(8))
        }
        peerHead.addView(TextView(this).apply {
            text = tr("Ağdaki Cihazlar (Otomatik Eşleşme)", "Network Devices (Auto-Paired)")
            textSize = if (isTv) 18f else 15f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        peerHead.addView(makeBtn(tr("IP ile Bağlan", "Connect IP")) { showManualConnectDialog() })
        root.addView(peerHead)

        peersContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(peersContainer)

        // Footer
        val footer = TextView(this).apply {
            text = "AğPaylaş v${SettingsStore.APP_VERSION} · MIT · Erol Dizdar (https://www.eroldizdar.tr)"
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, 0)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
            isFocusable = true
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.eroldizdar.tr")))
            }
        }
        root.addView(footer)

        refreshLocalCard()
        renderPeers(if (lastPeers.isEmpty()) discovery.listPeers() else lastPeers)
    }

    private fun refreshLocalCard() {
        val ip = DiscoveryManager.localIpv4()
        val running = ShareForegroundService.isRunning
        statusText.text = if (running) {
            "${tr("Paylaşımda", "Sharing")} · http://$ip:${store.httpPort}"
        } else {
            tr("Paylaşım durduruldu", "Sharing stopped")
        }
        folderText.text = "${tr("Klasör", "Folder")}: ${store.sharedPath}"
        shareToggleBtn.text = if (running) tr("Durdur", "Stop") else tr("Başlat", "Start")
    }

    private fun modeShortLabel(m: String): String = when (m) {
        SettingsStore.MODE_READ_ONLY -> tr("Salt Okunur", "Read Only")
        SettingsStore.MODE_READ_UPLOAD -> tr("Okuma+Yükle", "Read+Up")
        else -> tr("Tam Erişim", "Full")
    }

    private fun renderPeers(list: List<PeerInfo>) {
        peersContainer.removeAllViews()
        if (list.isEmpty()) {
            peersContainer.addView(TextView(this).apply {
                text = tr(
                    "PIN gerekmez; aynı ağdaki Windows veya Android/TV cihazlar otomatik burada görünecektir.",
                    "No PIN required; Windows or Android/TV devices on this LAN will appear here automatically."
                )
                textSize = 13f
                setPadding(dp(8), dp(12), dp(8), dp(12))
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_muted))
            })
            return
        }
        for (p in list) {
            val card = makeCard().apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                isClickable = true
                setOnClickListener {
                    val i = Intent(this@MainActivity, FileBrowserActivity::class.java).apply {
                        putExtra("baseUrl", p.baseUrl)
                        putExtra("name", p.name)
                        putExtra("accessMode", p.accessMode)
                    }
                    startActivity(i)
                }
            }
            val iconTxt = TextView(this).apply {
                text = when (p.platform) {
                    "android_tv" -> "TV"
                    "android" -> "MOB"
                    "windows" -> "PC"
                    else -> "LAN"
                }
                textSize = 11f
                setTypeface(typeface, Typeface.BOLD)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.primary))
            }
            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                setPadding(dp(10), 0, dp(10), 0)
            }
            info.addView(TextView(this).apply {
                text = p.name
                textSize = if (store.isTelevision) 18f else 15f
                setTypeface(typeface, Typeface.BOLD)
            })
            val status = if (p.online) tr("Çevrimiçi", "Online") else tr("Çevrimdışı", "Offline")
            info.addView(TextView(this).apply {
                text = "${p.host}:${p.httpPort} · ${p.shareLabel} · $status"
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@MainActivity, if (p.online) R.color.online else R.color.text_muted))
            })
            val openTxt = TextView(this).apply {
                text = tr("Aç >", "Open >")
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.teal))
            }
            card.addView(iconTxt)
            card.addView(info)
            card.addView(openTxt)
            peersContainer.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(10) })
        }
    }

    private fun startSharingService() {
        val intent = Intent(this, ShareForegroundService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        ShareForegroundService.isRunning = true
    }

    private fun showManualConnectDialog() {
        val input = EditText(this).apply {
            hint = "192.168.1.25:45455"
            inputType = InputType.TYPE_CLASS_TEXT
        }
        AlertDialog.Builder(this)
            .setTitle(tr("IP ile Bağlan", "Connect by IP"))
            .setView(input)
            .setPositiveButton(tr("Bağlan", "Connect")) { _, _ ->
                val addr = input.text.toString().trim()
                if (addr.isBlank()) return@setPositiveButton
                scope.launch {
                    try {
                        val peer = withContext(Dispatchers.IO) {
                            PeerClient.hello(addr, discovery.localBeaconJson())
                        }
                        discovery.registerPeer(peer)
                        toast(tr("Eşleştirildi: ${peer.name}", "Paired: ${peer.name}"))
                    } catch (e: Exception) {
                        toast(tr("Bağlanılamadı: ${e.message}", "Failed: ${e.message}"))
                    }
                }
            }
            .setNegativeButton(tr("İptal", "Cancel"), null)
            .show()
    }

    private fun showAboutDialog() {
        AlertDialog.Builder(this)
            .setTitle("AğPaylaş v${SettingsStore.APP_VERSION}")
            .setMessage(
                tr(
                    "Geliştirici: Erol Dizdar\nWeb: https://www.eroldizdar.tr\nLisans: MIT\n\nAynı ağdaki Windows, Android ve Android TV cihazlar PIN olmadan otomatik tanınır ve eşleştirilir.",
                    "Developer: Erol Dizdar\nWeb: https://www.eroldizdar.tr\nLicense: MIT\n\nWindows, Android, and Android TV devices on the same LAN discover and pair automatically without a PIN."
                )
            )
            .setPositiveButton(tr("Güncellemeleri Kontrol Et", "Check Updates")) { _, _ -> checkUpdates(silent = false) }
            .setNegativeButton(tr("Kapat", "Close"), null)
            .show()
    }

    private fun checkUpdates(silent: Boolean) {
        scope.launch {
            val info = withContext(Dispatchers.IO) {
                PeerClient.checkLatestAndroidUpdate(SettingsStore.APP_VERSION)
            }
            if (info == null) {
                if (!silent) toast(tr("Güncel Android sürümünü kullanıyorsunuz.", "You are on the latest Android version."))
                return@launch
            }
            AlertDialog.Builder(this@MainActivity)
                .setTitle(tr("Güncelleme Mevcut (${info.tagName})", "Update Available (${info.tagName})"))
                .setMessage(
                    tr(
                        "Yeni Android sürümü bulundu: ${info.apkName}\nUygulama içinden indirip kurmak ister misiniz?",
                        "A new Android version is ready: ${info.apkName}\nDownload and install inside the app?"
                    )
                )
                .setPositiveButton(tr("İndir ve Kur", "Download & Install")) { _, _ ->
                    downloadAndInstallUpdate(info)
                }
                .setNegativeButton(tr("Daha Sonra", "Later"), null)
                .show()
        }
    }

    private fun downloadAndInstallUpdate(info: PeerClient.AndroidUpdateInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !packageManager.canRequestPackageInstalls()) {
            toast(tr("Lütfen bu uygulamadan kurulum izni verin.", "Please allow app installs from this source."))
            startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
            )
            return
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }
        val label = TextView(this).apply {
            text = tr("İndiriliyor... 0%", "Downloading... 0%")
            setPadding(0, 0, 0, dp(10))
        }
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
        }
        box.addView(label)
        box.addView(bar)

        val dialog = AlertDialog.Builder(this)
            .setTitle(tr("Güncelleme İndiriliyor", "Downloading Update"))
            .setView(box)
            .setCancelable(false)
            .show()

        scope.launch {
            try {
                val apkFile = File(File(cacheDir, "updates"), info.apkName)
                withContext(Dispatchers.IO) {
                    PeerClient.downloadApk(info.apkDownloadUrl, apkFile) { pct ->
                        runOnUiThread {
                            bar.progress = pct
                            label.text = tr("İndiriliyor... $pct%", "Downloading... $pct%")
                        }
                    }
                }
                dialog.dismiss()
                val apkUri = FileProvider.getUriForFile(
                    this@MainActivity,
                    "$packageName.fileprovider",
                    apkFile
                )
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(apkUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(installIntent)
            } catch (e: Exception) {
                dialog.dismiss()
                toast(tr("İndirme başarısız: ${e.message}", "Download failed: ${e.message}"))
            }
        }
    }

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        setBackgroundResource(R.drawable.focus_card_bg)
        setPadding(dp(14), dp(14), dp(14), dp(14))
    }

    private fun makeBtn(label: String, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 13f
        setBackgroundResource(R.drawable.focus_btn_bg)
        setTextColor(ContextCompat.getColor(this@MainActivity, android.R.color.white))
        setPadding(dp(12), dp(8), dp(12), dp(8))
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun marginLP(left: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = left }
}

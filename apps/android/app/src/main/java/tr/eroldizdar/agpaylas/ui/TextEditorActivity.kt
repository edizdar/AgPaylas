package tr.eroldizdar.agpaylas.ui

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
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
import tr.eroldizdar.agpaylas.data.SettingsStore

class TextEditorActivity : AppCompatActivity() {
    private lateinit var store: SettingsStore
    private lateinit var baseUrl: String
    private lateinit var relPath: String
    private lateinit var editor: EditText
    private var expectedMtime = ""
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SettingsStore(this)
        baseUrl = intent.getStringExtra("baseUrl") ?: ""
        relPath = intent.getStringExtra("path") ?: ""
        val name = intent.getStringExtra("name") ?: relPath

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ContextCompat.getColor(this@TextEditorActivity, R.color.bg_dark))
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }

        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        head.addView(TextView(this).apply {
            text = name
            textSize = 16f
            setTypeface(typeface, Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        })
        head.addView(Button(this).apply {
            text = if (store.language == "en") "Save" else "Kaydet"
            isAllCaps = false
            setBackgroundResource(R.drawable.focus_btn_bg)
            setTextColor(ContextCompat.getColor(this@TextEditorActivity, android.R.color.white))
            setOnClickListener { saveFile() }
        })
        root.addView(head)

        editor = EditText(this).apply {
            gravity = Gravity.TOP or Gravity.START
            typeface = Typeface.MONOSPACE
            textSize = 14f
            setTextColor(ContextCompat.getColor(this@TextEditorActivity, R.color.text_primary))
            setBackgroundColor(ContextCompat.getColor(this@TextEditorActivity, R.color.bg_card))
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        root.addView(editor, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)

        scope.launch {
            try {
                val (content, mtime) = withContext(Dispatchers.IO) { PeerClient.readText(baseUrl, relPath) }
                editor.setText(content)
                expectedMtime = mtime
            } catch (e: Exception) {
                Toast.makeText(this@TextEditorActivity, e.message ?: "Error", Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun saveFile() {
        scope.launch {
            try {
                val code = withContext(Dispatchers.IO) {
                    PeerClient.saveText(baseUrl, relPath, editor.text.toString(), expectedMtime)
                }
                when (code) {
                    in 200..299 -> {
                        Toast.makeText(
                            this@TextEditorActivity,
                            if (store.language == "en") "Saved." else "Kaydedildi.",
                            Toast.LENGTH_SHORT
                        ).show()
                        finish()
                    }
                    409 -> Toast.makeText(
                        this@TextEditorActivity,
                        if (store.language == "en") "File changed on another device!" else "Dosya başka cihazda değiştirilmiş!",
                        Toast.LENGTH_LONG
                    ).show()
                    else -> Toast.makeText(this@TextEditorActivity, "HTTP $code", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Toast.makeText(this@TextEditorActivity, e.message ?: "Error", Toast.LENGTH_SHORT).show()
            }
        }
    }
}

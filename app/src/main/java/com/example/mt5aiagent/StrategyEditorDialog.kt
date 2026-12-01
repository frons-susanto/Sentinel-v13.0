package com.example.mt5aiagent

import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * V12.0 FINAL — Editor Strategi Baru.
 *
 * Perbaikan terhadap versi lama:
 *  ✅ object StrategyEditorState DIPINDAH ke file terpisah (StrategyEditorState.kt)
 *  ✅ activeEditor dibersihkan saat dialog dismiss (fix memory leak Activity)
 *  ✅ Teks prompt ditangkap di Main thread sebelum masuk coroutine IO
 *  ✅ Tombol lampirkan gambar kini benar-benar meluncurkan image picker
 *  ✅ Error handling saat insert ke database
 *
 * Catatan: gambar lampiran bersifat informasional untuk sesi ini —
 * entity StrategyConfig tidak memiliki kolom gambar, sehingga tidak
 * ada perubahan skema Room (tanpa migrasi).
 */
class StrategyEditorDialog(
    private val activity: AppCompatActivity,
    private val db: AppDatabase,
    private val imageLauncher: ActivityResultLauncher<String>,
    private val onSaved: () -> Unit
) {

    private var attachedImageUri: Uri? = null
    private var tvImageStatus: TextView? = null

    fun show() {
        StrategyEditorState.activeEditor = this

        val layout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 20, 40, 20)
        }

        val etName = EditText(activity).apply {
            hint = "Nama Strategi"
            textSize = 13f
        }
        val etPrompt = EditText(activity).apply {
            hint = "Logika (Prompt)"
            textSize = 12f
            setLines(3)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        layout.addView(etName)
        layout.addView(etPrompt)

        // ✅ Tombol ini mengaktifkan rantai: imageLauncher → MainActivity → handlePickedImage
        val btnAttach = Button(activity).apply {
            text = "📎 Lampirkan Gambar Chart"
            textSize = 11f
            setOnClickListener {
                try {
                    imageLauncher.launch("image/*")
                } catch (e: Exception) {
                    Toast.makeText(activity, "❌ Picker: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        layout.addView(btnAttach)

        tvImageStatus = TextView(activity).apply {
            text = "Belum ada gambar terlampir"
            textSize = 10f
            setTextColor(Color.GRAY)
            setPadding(0, 6, 0, 0)
        }
        layout.addView(tvImageStatus)

        val scroll = ScrollView(activity).apply { addView(layout) }

        val dialog = AlertDialog.Builder(activity)
            .setTitle("New Strategy")
            .setView(scroll)
            .setPositiveButton("Simpan") { _, _ ->
                val name = etName.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(activity, "Nama strategi wajib diisi", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }

                // ✅ Tangkap di Main thread — aman dari akses UI lintas thread
                val promptText = etPrompt.text.toString()

                activity.lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        db.masterDao().insertStrategy(
                            StrategyConfig(
                                0,
                                name,
                                promptText,
                                timeframesToAnalyze = "M5,M15,H1"
                            )
                        )
                        activity.runOnUiThread { onSaved() }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        activity.runOnUiThread {
                            Toast.makeText(activity, "❌ Simpan: ${e.message}", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton("Batal", null)
            .setOnDismissListener {
                // ✅ Fix leak: lepas referensi Activity saat dialog ditutup
                if (StrategyEditorState.activeEditor === this@StrategyEditorDialog) {
                    StrategyEditorState.clear()
                }
                attachedImageUri = null
                tvImageStatus = null
            }
            .create()

        dialog.show()
    }

    /**
     * Dipanggil dari MainActivity melalui StrategyEditorState.activeEditor
     * setelah pengguna memilih gambar.
     */
    fun handlePickedImage(uri: Uri) {
        attachedImageUri = uri
        tvImageStatus?.text = "📎 Gambar terlampir (sesi ini)"
        Toast.makeText(activity, "Image attached", Toast.LENGTH_SHORT).show()
    }
}

package com.example.mt5aiagent

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.widget.*
import androidx.activity.result.ActivityResultLauncher
import kotlinx.coroutines.*
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

object TrainingDataDialog {
    private val activeDialogs = CopyOnWriteArrayList<AlertDialog>()
    @Volatile private var isShowing = false

    fun dismissAll() {
        val copy = activeDialogs.toList(); activeDialogs.clear()
        copy.forEach { try { it.dismiss() } catch (_: Exception) {} }
        isShowing = false
    }

    fun handlePickedImage(context: Context, uri: Uri) {
        // Placeholder untuk fitur image picker di masa depan
        Toast.makeText(context, "Image picker belum diaktifkan.", Toast.LENGTH_SHORT).show()
    }

    fun show(context: Context, db: AppDatabase, imageLauncher: ActivityResultLauncher<String>, onClose: () -> Unit) {
        if (isShowing) return
        isShowing = true

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val examples = db.masterDao().getAllTrainingExamples()
                withContext(Dispatchers.Main) {
                    if (!isSafe(context)) { isShowing = false; return@withContext }
                    buildUI(context, db, examples, onClose)
                }
            } catch (e: Exception) { isShowing = false }
        }
    }

    private fun buildUI(context: Context, db: AppDatabase, examples: List<TrainingExample>, onClose: () -> Unit) {
        val layout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 20) }

        layout.addView(TextView(context).apply {
            text = "🧠 TRAINING DATA (${examples.size})"; textSize = 14f; setTextColor(Color.parseColor("#673AB7")); setTypeface(null, Typeface.BOLD)
        })

        if (examples.isEmpty()) {
            layout.addView(TextView(context).apply { text = "Belum ada training data.\nTekan ➕ TAMBAH."; textSize = 11f; setTextColor(Color.GRAY); setPadding(0, 10, 0, 10) })
        } else {
            examples.forEach { ex ->
                val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 8, 8, 8); setBackgroundColor(Color.parseColor("#2C2C2C")); layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = 6 } }
                row.addView(TextView(context).apply { text = "[${ex.exampleType}] ${ex.title}"; textSize = 12f; setTextColor(Color.WHITE); setTypeface(null, Typeface.BOLD) })
                row.addView(TextView(context).apply { text = ex.description.take(150); textSize = 10f; setTextColor(Color.parseColor("#B0BEC5")) })
                layout.addView(row)
            }
        }

        layout.addView(Button(context).apply {
            text = "➕ TAMBAH TRAINING DATA"
            setBackgroundColor(Color.parseColor("#4CAF50"))
            setOnClickListener { showAddForm(context, db, onClose) }
        })

        val scroll = ScrollView(context).apply { addView(layout) }
        val dialog = AlertDialog.Builder(context).setTitle("🧠 Training Manager").setView(scroll)
            .setPositiveButton("Tutup", { _, _ -> onClose() })
            .setOnDismissListener { activeDialogs.remove(it); if (activeDialogs.isEmpty()) isShowing = false }
            .create()
        dialog.show(); activeDialogs.add(dialog)
    }

    private fun showAddForm(context: Context, db: AppDatabase, onClose: () -> Unit) {
        val layout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(40, 20, 40, 20) }

        val etTitle = EditText(context).apply { hint = "Judul (Contoh: Buy di RSI<30)"; textSize = 12f }
        val etDesc = EditText(context).apply { hint = "Deskripsi aturan"; textSize = 11f; maxLines = 3 }
        
        layout.addView(TextView(context).apply { text = "Judul:"; textSize = 11f; setTextColor(Color.WHITE) })
        layout.addView(etTitle)
        layout.addView(TextView(context).apply { text = "Deskripsi:"; textSize = 11f; setTextColor(Color.WHITE); setPadding(0,10,0,0) })
        layout.addView(etDesc)

        AlertDialog.Builder(context).setTitle("Tambah Data").setView(layout)
            .setPositiveButton("Simpan") { _, _ ->
                val title = etTitle.text.toString().trim()
                val desc = etDesc.text.toString().trim()
                if (title.isNotEmpty()) {
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            db.masterDao().insertTrainingExample(TrainingExample(title = title, description = desc))
                            withContext(Dispatchers.Main) { Toast.makeText(context, "✅ Tersimpan", Toast.LENGTH_SHORT).show() }
                        } catch (_: Exception) {}
                    }
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun isSafe(context: Context): Boolean {
        val activity = context as? Activity ?: return true
        return !activity.isFinishing && !activity.isDestroyed
    }
}

package com.example.mt5aiagent

/**
 * V12.0 FINAL — Registry editor strategi yang sedang aktif.
 *
 * Dipakai oleh MainActivity untuk meneruskan hasil image picker
 * ke instance dialog yang benar:
 *   StrategyEditorState.activeEditor?.handlePickedImage(uri)
 *
 * PENTING: object ini HANYA boleh dideklarasikan di file ini.
 * Deklarasi lama di dalam StrategyEditorDialog.kt sudah dihapus.
 */
object StrategyEditorState {

    @Volatile
    var activeEditor: StrategyEditorDialog? = null

    /** Bersihkan referensi agar Activity tidak bocor memori. */
    fun clear() {
        activeEditor = null
    }
}

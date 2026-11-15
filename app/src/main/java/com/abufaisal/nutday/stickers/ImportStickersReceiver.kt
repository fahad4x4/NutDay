package com.abufaisal.nutday.stickers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * `adb push` and the tools/push_stickers.sh helper use this exported receiver to import the
 * personal sticker pack from the app's external files inbox. The receiver only reads the app's
 * own external directory, so no third-party file access is exposed.
 */
@AndroidEntryPoint
class ImportStickersReceiver : BroadcastReceiver() {
    @Inject
    lateinit var repository: ImportedStickerRepository

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION) return
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val imported = repository.importFromInbox()
                Log.i(TAG, if (imported) "Sticker pack imported" else "No sticker pack found in inbox")
            } catch (throwable: Throwable) {
                Log.e(TAG, "Sticker import failed", throwable)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION = "com.abufaisal.nutday.IMPORT_STICKERS"
        private const val TAG = "StickerImportReceiver"
    }
}

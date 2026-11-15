package com.abufaisal.nutday.stickers

import android.annotation.SuppressLint
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Small local MRU list for the sticker picker. */
@SuppressLint("UseKtx")
@Singleton
class StickerUsageRepository @Inject constructor(@ApplicationContext context: Context) {
    private val prefs = context.getSharedPreferences("sticker_usage", Context.MODE_PRIVATE)

    fun recent(limit: Int = 12): List<String> =
        prefs.getString(KEY_RECENT, "")
            ?.split('\n')
            ?.filter { it.isNotBlank() }
            ?.take(limit)
            .orEmpty()

    fun markUsed(key: String) {
        val current = recent(limit = Int.MAX_VALUE).toMutableList()
        current.remove(key)
        current.add(0, key)
        prefs.edit().putString(KEY_RECENT, current.take(MAX_RECENT).joinToString("\n")).apply()
    }

    private companion object {
        const val KEY_RECENT = "recent"
        const val MAX_RECENT = 24
    }
}

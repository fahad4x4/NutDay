package com.abufaisal.nutday.overlay

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.abufaisal.nutday.R

class FontProvider(context: Context) {
    /**
     * League Gothic: condensed, tall, uppercase-only. Chosen as the default caption face so every
     * exported label has the same tight, printed look.
     */
    val latin: Typeface = ResourcesCompat.getFont(context, R.font.league_gothic) ?: Typeface.DEFAULT_BOLD
    val arabic: Typeface = ResourcesCompat.getFont(context, R.font.tajawal_bold) ?: Typeface.DEFAULT_BOLD
    val script: Typeface = ResourcesCompat.getFont(context, R.font.caveat) ?: Typeface.DEFAULT_BOLD
}

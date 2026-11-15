package com.abufaisal.nutday.overlay

import android.content.Context
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import com.abufaisal.nutday.R

class FontProvider(context: Context) {
    val latin: Typeface = ResourcesCompat.getFont(context, R.font.anton) ?: Typeface.DEFAULT_BOLD
    val arabic: Typeface = ResourcesCompat.getFont(context, R.font.tajawal_bold) ?: Typeface.DEFAULT_BOLD
    val script: Typeface = ResourcesCompat.getFont(context, R.font.caveat) ?: Typeface.DEFAULT_BOLD
}

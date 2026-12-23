package com.github.libretube.ui.extensions

import android.view.LayoutInflater
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import com.github.libretube.R
import com.github.libretube.api.TrendingCategory
import com.google.android.material.tabs.TabLayout

/** LUMEN TUBIO: category tabs drawn as pills with an icon (white when chosen), like protótipo 2 */
fun TabLayout.Tab.tubioChip(text: CharSequence, icon: Int): TabLayout.Tab {
    val parent = this.parent ?: return this
    val tv = LayoutInflater.from(parent.context).inflate(R.layout.tubio_chip_tab, null) as TextView
    tv.text = text
    tv.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
    TextViewCompat.setCompoundDrawableTintList(tv, ContextCompat.getColorStateList(tv.context, R.color.tubio_chip_text_sel))
    customView = tv
    // TabLayout copies tab.text into the custom view's text1 (and hides it when empty)
    setText(text)
    return this
}

fun TrendingCategory?.tubioIcon(): Int = when (this) {
    null -> R.drawable.tubio_cat_all
    TrendingCategory.GAMING -> R.drawable.tubio_cat_gaming
    TrendingCategory.TRAILERS -> R.drawable.tubio_cat_trailers
    TrendingCategory.PODCASTS -> R.drawable.tubio_cat_podcasts
    TrendingCategory.MUSIC -> R.drawable.tubio_cat_music
    TrendingCategory.LIVE -> R.drawable.tubio_cat_live
}

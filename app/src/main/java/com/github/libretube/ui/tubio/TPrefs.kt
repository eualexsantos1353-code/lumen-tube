package com.github.libretube.ui.tubio

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.RecyclerView

/** LUMEN TUBIO: "Avançado" and all the screens inside it with the same font, icons and colors as the rest of the app */
object TPrefs {
    fun style(list: RecyclerView) {
        list.setBackgroundColor(T.BG)
        list.overScrollMode = View.OVER_SCROLL_NEVER
        list.itemAnimator = null
        list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) = row(list, view)
            override fun onChildViewDetachedFromWindow(view: View) = Unit
        })
    }

    @SuppressLint("RestrictedApi")
    private fun row(list: RecyclerView, v: View) {
        val pos = list.getChildViewHolder(v)?.bindingAdapterPosition ?: return
        val pref = (list.adapter as? PreferenceGroupAdapter)?.takeIf { pos in 0 until it.itemCount }?.getItem(pos)
        val c = v.context
        val on = pref?.isEnabled != false
        v.findViewById<TextView>(android.R.id.title)?.apply {
            if (pref is PreferenceCategory) { typeface = T.font(c, 900); sizePx(18f); setTextColor(T.TXT); isAllCaps = false; letterSpacing = 0f }
            else { typeface = T.font(c, 700); sizePx(16f); setTextColor(if (on) T.TXT else T.MUT2) }
        }
        v.findViewById<TextView>(android.R.id.summary)?.apply { typeface = T.font(c, 500); sizePx(13.5f); setTextColor(if (on) T.MUT else T.MUT2) }
        v.findViewById<ImageView>(android.R.id.icon)?.apply {
            if (drawable == null || pref is PreferenceCategory) return@apply
            background = oval(0x12FFFFFF); imageTintList = ColorStateList.valueOf(0xFFE8E8EC.toInt())
            maxWidth = Int.MAX_VALUE; maxHeight = Int.MAX_VALUE
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            padDp(10, 10, 10, 10)
            layoutParams = (layoutParams as ViewGroup.LayoutParams).apply { width = dp(42); height = dp(42) }
        }
    }
}

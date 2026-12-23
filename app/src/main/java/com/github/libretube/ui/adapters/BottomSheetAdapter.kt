package com.github.libretube.ui.adapters

import android.content.res.ColorStateList
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.obj.bottomsheetitem.BottomSheetItem
import com.github.libretube.ui.adapters.callbacks.DiffUtilItemCallback
import com.github.libretube.ui.tubio.*

/** LUMEN TUBIO: every simple list of options (quality, captions, repeat, player options…) with the app's rows */
class BottomSheetAdapter(
    private val listener: (index: Int) -> Unit
) : ListAdapter<BottomSheetItem, BottomSheetAdapter.Row>(DiffUtilItemCallback()) {
    class Row(val box: LinearLayout) : RecyclerView.ViewHolder(box)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Row(parent.context.row {
        layoutParams = RecyclerView.LayoutParams(MATCH, WRAP)
        minimumHeight = dp(58); padDp(20, 8, 20, 8)
    })

    override fun onBindViewHolder(holder: Row, position: Int) {
        val item = getItem(position)!!
        val c = holder.box.context
        holder.box.apply {
            removeAllViews()
            item.drawable?.let { id ->
                put(ImageView(c).apply {
                    setImageResource(id); imageTintList = ColorStateList.valueOf(0xFFE8E8EC.toInt())
                    background = oval(0x12FFFFFF); padDp(10, 10, 10, 10)
                }, 42, 42, r = 14)
            }
            put(c.tText(item.title.getText(c), 15.5f, if (item.isSelected) 800 else 600, lines = 2), weight = 1f)
            item.getCurrent()?.getText(c)?.let { put(c.tText(it, 14f, 700, T.MUT, 1).apply { maxWidth = dp(150) }, l = 12) }
            if (item.isSelected) put(c.tIcon("check", 15f, 0xFF000000.toInt(), 2.6f).apply { background = oval(0xFFFFFFFF.toInt()) }, 26, 26, l = 12)
            isSelected = item.isSelected
            tap { item.onClick.invoke(); listener.invoke(holder.bindingAdapterPosition.coerceAtLeast(0)) }
        }
    }
}

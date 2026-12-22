package com.github.libretube.ui.adapters

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.api.obj.Subscription
import com.github.libretube.databinding.TubioChannelBubbleBinding
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.ImageHelper
import com.github.libretube.helpers.NavigationHelper

/** LUMEN TUBIO: row of subscribed channels on the home screen (live ones first, with a red ring) */
class TubioChannelBubbleAdapter : RecyclerView.Adapter<TubioChannelBubbleAdapter.Holder>() {
    class Holder(val binding: TubioChannelBubbleBinding) : RecyclerView.ViewHolder(binding.root)

    private var items: List<Subscription> = emptyList()
    private var liveIds: Set<String> = emptySet()

    fun submit(subscriptions: List<Subscription>, live: Set<String>) {
        liveIds = live
        items = subscriptions.sortedByDescending { it.url.toID() in live }
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        TubioChannelBubbleBinding.inflate(LayoutInflater.from(parent.context), parent, false)
    )

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val sub = items[position]
        val live = sub.url.toID() in liveIds
        with(holder.binding) {
            bubbleName.text = sub.name
            bubbleLive.isVisible = live
            bubbleImage.strokeColor = ColorStateList.valueOf(if (live) Color.parseColor("#FF2B2B") else Color.TRANSPARENT)
            ImageHelper.loadImage(sub.avatar, bubbleImage)
            root.setOnClickListener { NavigationHelper.navigateChannel(root.context, sub.url) }
        }
    }
}

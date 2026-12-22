package com.github.libretube.ui.adapters

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.github.libretube.api.obj.StreamItem
import com.github.libretube.databinding.TubioHeroItemBinding
import com.github.libretube.extensions.toID
import com.github.libretube.helpers.ImageHelper

/** LUMEN TUBIO: "Destaque de hoje" carousel on the home screen */
class TubioHeroAdapter(
    private val onPlay: (String) -> Unit,
    private val onDownload: (String) -> Unit,
    private val metaOf: (StreamItem) -> String
) : RecyclerView.Adapter<TubioHeroAdapter.Holder>() {
    class Holder(val binding: TubioHeroItemBinding) : RecyclerView.ViewHolder(binding.root)

    var items: List<StreamItem> = emptyList()
        private set

    fun submit(list: List<StreamItem>) {
        items = list
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        TubioHeroItemBinding.inflate(LayoutInflater.from(parent.context), parent, false)
    )

    override fun getItemCount() = items.size

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val item = items[position]
        val id = item.url?.toID() ?: return
        with(holder.binding) {
            heroTitle.text = item.title
            heroMeta.text = metaOf(item)
            ImageHelper.loadImage("https://i.ytimg.com/vi/$id/hq720.jpg", heroImage)
            heroPlay.setOnClickListener { onPlay(id) }
            heroImage.setOnClickListener { onPlay(id) }
            heroDownload.setOnClickListener { onDownload(id) }
        }
    }
}

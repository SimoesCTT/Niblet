package com.niblet.app.ui

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.RecyclerView
import com.niblet.app.data.CoverCache
import com.niblet.app.data.model.Series
import com.niblet.app.data.source.LocalFolderSource
import com.niblet.app.databinding.ItemSeriesBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class SeriesAdapter(
    private val localForSource: (String) -> LocalFolderSource?,
    private val onClick: (Series) -> Unit
) : RecyclerView.Adapter<SeriesAdapter.VH>() {

    private val items = ArrayList<Series>()

    fun submit(list: List<Series>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemSeriesBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(items[position])
    override fun getItemCount() = items.size

    inner class VH(private val b: ItemSeriesBinding) : RecyclerView.ViewHolder(b.root) {
        private var coverLoadJob: Job? = null
        private var boundCoverKey: String? = null

        fun bind(series: Series) {
            coverLoadJob?.cancel()
            coverLoadJob = null
            b.title.text = series.title
            b.subtitle.text = "${series.chapterCount} chapters"
            b.root.setOnClickListener { onClick(series) }

            val context = b.root.context
            val key = "${series.sourceId}:${series.id}"
            boundCoverKey = key
            b.root.tag = key
            b.cover.setImageDrawable(null)
            b.cover.setBackgroundColor(0xFF1E1E1E.toInt())

            CoverCache.get(context, key)?.let {
                b.cover.setImageBitmap(it)
                return
            }
            if (!series.sourceId.startsWith("local:")) return
            val source = localForSource(series.sourceId) ?: return
            val owner = context as? LifecycleOwner ?: return
            coverLoadJob = owner.lifecycleScope.launch {
                val bitmap: Bitmap? = CoverCache.extract(context, source, series)
                if (bitmap != null) {
                    CoverCache.put(context, key, bitmap)
                    if (itemView.isAttachedToWindow && boundCoverKey == key &&
                        b.root.tag == key && bindingAdapterPosition != RecyclerView.NO_POSITION) {
                        b.cover.setImageBitmap(bitmap)
                    }
                }
            }
        }

        fun recycle() {
            coverLoadJob?.cancel()
            coverLoadJob = null
            boundCoverKey = null
            b.root.tag = null
            b.cover.setImageDrawable(null)
        }
    }

    override fun onViewRecycled(holder: VH) {
        holder.recycle()
        super.onViewRecycled(holder)
    }
}

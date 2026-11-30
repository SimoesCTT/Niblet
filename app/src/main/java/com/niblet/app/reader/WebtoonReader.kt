package com.niblet.app.reader

import android.graphics.Bitmap
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.niblet.app.databinding.ItemWebtoonPageBinding

class WebtoonReader(
    private val onNearEnd: () -> Unit,
    private val onNearStart: () -> Unit
) : RecyclerView.Adapter<WebtoonReader.VH>() {

    private val pages = mutableListOf<Bitmap>()

    /** Append a page at the end; return true when the oldest page was dropped. */
    fun append(bmp: Bitmap): Boolean {
        pages.add(bmp)
        notifyItemInserted(pages.size - 1)
        if (pages.size <= MAX_RETAINED_PAGES) return false
        pages.removeAt(0)
        notifyItemRemoved(0)
        return true
    }

    /** Prepend a page at the top; return true when the newest page was dropped. */
    fun prepend(bmp: Bitmap): Boolean {
        pages.add(0, bmp)
        notifyItemInserted(0)
        if (pages.size <= MAX_RETAINED_PAGES) return false
        val last = pages.lastIndex
        pages.removeAt(last)
        notifyItemRemoved(last)
        return true
    }

    fun clear() {
        pages.clear()
        notifyDataSetChanged()
    }

    fun size(): Int = pages.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemWebtoonPageBinding.inflate(
            LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(pages[position])
        // forward trigger
        if (position >= pages.size - 2) onNearEnd()
        // backward trigger
        if (position <= 1) onNearStart()
    }

    override fun getItemCount() = pages.size

    companion object { private const val MAX_RETAINED_PAGES = 10 }

    inner class VH(private val b: ItemWebtoonPageBinding) :
        RecyclerView.ViewHolder(b.root) {
        fun bind(bmp: Bitmap) {
            b.image.setImageBitmap(bmp)
        }
    }
}

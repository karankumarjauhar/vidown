package `in`.karan.vdl.ui

import android.text.format.DateFormat
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import `in`.karan.vdl.R
import `in`.karan.vdl.core.UrlUtils
import `in`.karan.vdl.databinding.ItemSavedFileBinding
import `in`.karan.vdl.model.SavedFile
import java.util.Date

class SavedFilesAdapter(
    private val onOpen: (SavedFile) -> Unit,
    private val onShare: (SavedFile) -> Unit,
    private val onDelete: (SavedFile) -> Unit,
    private val onConvertMp3: (SavedFile) -> Unit
) : ListAdapter<SavedFile, SavedFilesAdapter.FileVH>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): FileVH {
        val binding = ItemSavedFileBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return FileVH(binding)
    }

    override fun onBindViewHolder(holder: FileVH, position: Int) {
        holder.bind(getItem(position))
    }

    inner class FileVH(private val b: ItemSavedFileBinding) : RecyclerView.ViewHolder(b.root) {
        fun bind(file: SavedFile) {
            val ctx = b.root.context
            b.tvFileName.text = file.displayName
            val dateStr = DateFormat.format("dd MMM", Date(file.dateAddedSec * 1000L))
            val typeTag = if (file.isAudio) "MP3/Audio" else "Video"
            val sizeStr = UrlUtils.formatSize(file.sizeBytes)
            b.tvFileMeta.text = "$typeTag • $sizeStr • $dateStr"

            if (file.isAudio) {
                b.ivFileIcon.setImageResource(R.drawable.ic_music)
                b.ivFileIcon.setColorFilter(ContextCompat.getColor(ctx, R.color.accent_blue))
                b.btnFileConvert.visibility = View.GONE
            } else {
                b.ivFileIcon.setImageResource(R.drawable.ic_video)
                b.ivFileIcon.setColorFilter(ContextCompat.getColor(ctx, R.color.accent_primary_dark))
                b.btnFileConvert.visibility = View.VISIBLE
            }

            b.root.setOnClickListener { onOpen(file) }
            b.btnFileShare.setOnClickListener { onShare(file) }
            b.btnFileDelete.setOnClickListener { onDelete(file) }
            b.btnFileConvert.setOnClickListener { onConvertMp3(file) }
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<SavedFile>() {
            override fun areItemsTheSame(oldItem: SavedFile, newItem: SavedFile): Boolean =
                oldItem.uri == newItem.uri

            override fun areContentsTheSame(oldItem: SavedFile, newItem: SavedFile): Boolean =
                oldItem == newItem
        }
    }
}

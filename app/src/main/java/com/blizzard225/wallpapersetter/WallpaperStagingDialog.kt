package com.blizzard225.wallpapersetter

import android.graphics.Bitmap
import android.os.Bundle
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

class WallpaperStagingDialog : BottomSheetDialogFragment(R.layout.dialog_wallpaper_staging) {
    private val staging by lazy { ViewModelProvider(requireActivity())[WallpaperStagingViewModel::class.java] }
    private var confirmation: AlertDialog? = null

    override fun onStart() {
        super.onStart()
        requireView().updateLayoutParams {
            height = (resources.configuration.screenHeightDp * resources.displayMetrics.density * 0.82f).toInt()
        }
        (dialog as BottomSheetDialog).behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        val title = view.findViewById<TextView>(R.id.stagingTitle)
        val empty = view.findViewById<View>(R.id.stagingEmpty)
        val hint = view.findViewById<TextView>(R.id.stagingHint)
        val clear = view.findViewById<View>(R.id.clearStaging)
        val grid = view.findViewById<RecyclerView>(R.id.stagingGrid)
        val adapter = ThumbnailAdapter()
        val columns = (resources.configuration.screenWidthDp / 120).coerceIn(2, 6)
        grid.layoutManager = GridLayoutManager(requireContext(), columns)
        grid.adapter = adapter
        view.findViewById<View>(R.id.closeStaging).setOnClickListener { dismiss() }
        clear.setOnClickListener {
            val snapshot = staging.images.value
            if (snapshot.isNotEmpty()) confirmRemoval(snapshot, clearAll = true)
        }
        viewLifecycleOwner.lifecycleScope.launch {
            staging.images.collect { images ->
                title.text = getString(R.string.staging_count, images.size)
                empty.isVisible = images.isEmpty()
                hint.isVisible = images.isNotEmpty()
                clear.isVisible = images.isNotEmpty()
                grid.isVisible = images.isNotEmpty()
                if (images.isEmpty()) adapter.releaseThumbnails()
                adapter.submitList(images)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            staging.progress.collect { progress ->
                hint.text = progress ?: getString(R.string.staging_hint)
                clear.isEnabled = progress == null
            }
        }
    }

    private fun confirmRemoval(snapshot: List<File>, clearAll: Boolean = false) {
        if (staging.progress.value != null || confirmation?.isShowing == true) return
        val title = if (clearAll) R.string.staging_clear_title else R.string.staging_confirm_title
        val message = if (clearAll) {
            getString(R.string.staging_clear_message, snapshot.size)
        } else {
            getString(R.string.staging_confirm_message)
        }
        val action = if (clearAll) R.string.staging_clear_action else R.string.staging_remove_action
        confirmation = MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(action) { _, _ -> staging.remove(snapshot) }
            .setOnDismissListener { confirmation = null }
            .show()
    }

    override fun onDestroyView() {
        confirmation?.dismiss()
        confirmation = null
        super.onDestroyView()
    }

    private class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val thumbnail: ImageView = view.findViewById(R.id.stagedThumbnail)
        val remove: ImageButton = view.findViewById(R.id.removeStagedImage)
        var job: Job? = null
    }

    private object FileDiff : DiffUtil.ItemCallback<File>() {
        override fun areItemsTheSame(oldItem: File, newItem: File) = oldItem == newItem
        override fun areContentsTheSame(oldItem: File, newItem: File) = oldItem == newItem
    }

    private inner class ThumbnailAdapter : ListAdapter<File, Holder>(FileDiff) {
        private val decoders = Semaphore(2)
        private val cache = object : LruCache<File, Bitmap>(12 * 1024 * 1024) {
            override fun sizeOf(key: File, value: Bitmap) = value.allocationByteCount
        }

        fun releaseThumbnails() = cache.evictAll()

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
            Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_staged_wallpaper, parent, false))

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val image = getItem(position)
            holder.thumbnail.contentDescription = getString(R.string.staging_select, position + 1)
            holder.remove.contentDescription = getString(R.string.staging_remove, position + 1)
            holder.thumbnail.setOnClickListener {
                if (staging.progress.value != null || holder.bindingAdapterPosition == RecyclerView.NO_POSITION) {
                    return@setOnClickListener
                }
                staging.select(image)
                dismiss()
            }
            holder.remove.setOnClickListener {
                if (holder.bindingAdapterPosition != RecyclerView.NO_POSITION) confirmRemoval(listOf(image))
            }
            holder.job?.cancel()
            val cached = cache.get(image)
            holder.thumbnail.setImageBitmap(cached)
            if (cached != null) return
            holder.job = viewLifecycleOwner.lifecycleScope.launch {
                try {
                    val bitmap = decoders.withPermit {
                        withContext(Dispatchers.IO) { WallpaperBitmap.decodeImage(image, thumbnail = true) }
                    }
                    if (holder.bindingAdapterPosition == RecyclerView.NO_POSITION) return@launch
                    cache.put(image, bitmap)
                    holder.thumbnail.setImageBitmap(bitmap)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    holder.thumbnail.setImageResource(android.R.drawable.ic_menu_report_image)
                } catch (_: OutOfMemoryError) {
                    cache.evictAll()
                    holder.thumbnail.setImageResource(android.R.drawable.ic_menu_report_image)
                }
            }
        }

        override fun onViewRecycled(holder: Holder) {
            holder.job?.cancel()
            holder.thumbnail.setImageDrawable(null)
        }
    }
}

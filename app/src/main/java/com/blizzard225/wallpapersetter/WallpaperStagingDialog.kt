package com.blizzard225.wallpapersetter

import android.graphics.Bitmap
import android.os.Bundle
import android.app.Dialog
import android.content.DialogInterface
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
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

class WallpaperStagingDialog : BottomSheetDialogFragment() {
    private val staging by lazy { ViewModelProvider(requireActivity())[WallpaperStagingViewModel::class.java] }
    private var confirmation: AlertDialog? = null
    private var privacy: StagingPrivacyController? = null
    private var thumbnails: ThumbnailAdapter? = null
    private var activityWasSecure = false

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        activityWasSecure = requireActivity().window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0
        requireActivity().window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        return super.onCreateDialog(savedInstanceState).apply {
            window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        FrameLayout(requireContext())

    override fun onStart() {
        super.onStart()
        requireView().updateLayoutParams {
            height = (resources.configuration.screenHeightDp * resources.displayMetrics.density * 0.82f).toInt()
        }
        (dialog as BottomSheetDialog).behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // Restored fragments pass the same gate. No grid or decoder exists before success.
        privacy = StagingPrivacyController(this) { dismissAllowingStateLoss() }.also { controller ->
            controller.open {
                if (this.view !== view) return@open
                val content = layoutInflater.inflate(R.layout.dialog_wallpaper_staging, view as ViewGroup, false)
                view.addView(content)
                bindContent(content)
            }
        }
    }

    private fun bindContent(view: View) {
        val title = view.findViewById<TextView>(R.id.stagingTitle)
        val empty = view.findViewById<View>(R.id.stagingEmpty)
        val hint = view.findViewById<TextView>(R.id.stagingHint)
        val clear = view.findViewById<View>(R.id.clearStaging)
        val grid = view.findViewById<RecyclerView>(R.id.stagingGrid)
        val adapter = ThumbnailAdapter()
        thumbnails = adapter
        val columns = (resources.configuration.screenWidthDp / 120).coerceIn(2, 6)
        grid.layoutManager = GridLayoutManager(requireContext(), columns)
        grid.adapter = adapter
        view.findViewById<View>(R.id.closeStaging).setOnClickListener { dismiss() }
        view.findViewById<View>(R.id.stagingPrivacy).setOnClickListener { privacy?.settings() }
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
            .create().apply {
                window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                show()
            }
    }

    override fun onStop() {
        // Hide immediately, including before any restored instance can render on resume.
        view?.visibility = View.INVISIBLE
        privacy?.close()
        confirmation?.dismiss()
        view?.findViewById<RecyclerView>(R.id.stagingGrid)?.adapter = null
        thumbnails?.releaseThumbnails()
        super.onStop()
        dismissAllowingStateLoss()
    }

    override fun onDismiss(dialog: DialogInterface) {
        privacy?.close()
        super.onDismiss(dialog)
    }

    override fun onDestroyView() {
        confirmation?.dismiss()
        confirmation = null
        privacy?.close()
        privacy = null
        thumbnails?.releaseThumbnails()
        thumbnails = null
        if (!activityWasSecure) requireActivity().window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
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

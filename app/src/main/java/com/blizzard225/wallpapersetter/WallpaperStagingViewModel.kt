package com.blizzard225.wallpapersetter

import android.app.Application
import android.content.ContentResolver
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 导入不依赖当前 Activity，旋转屏幕后由新的界面接收结果。 */
internal class WallpaperStagingViewModel(app: Application) : AndroidViewModel(app) {
    private val store = WallpaperStagingStore(File(app.noBackupFilesDir, "wallpaper_staging"), app.cacheDir)
    private val resolver = app.contentResolver
    private val refreshLock = Mutex()
    private val _images = MutableStateFlow<List<File>>(emptyList())
    val images = _images.asStateFlow()
    private val _progress = MutableStateFlow<String?>(null)
    val progress = _progress.asStateFlow()

    sealed interface Result {
        data class Image(val bitmap: Bitmap) : Result
        data class Video(val uri: Uri) : Result
        data class Message(val text: String) : Result
        data object ShowStaging : Result
    }

    private val events = Channel<Result>(Channel.BUFFERED)
    val results = events.receiveAsFlow()

    init {
        viewModelScope.launch { refresh() }
    }

    // 连续移除时按顺序刷新，避免较早的一次扫描覆盖新的结果。
    private suspend fun refresh() = refreshLock.withLock {
        _images.value = withContext(Dispatchers.IO) { store.images() }
    }

    fun importSelection(uris: List<Uri>, imagesOnly: Boolean = false) {
        if (uris.isEmpty() || progress.value != null) return
        viewModelScope.launch {
            var first: File? = null
            var skipped = 0
            var videos = 0
            try {
                for ((index, uri) in uris.withIndex()) {
                    _progress.value = "正在暂存… ${index + 1} / ${uris.size}"
                    try {
                        val file = withContext(Dispatchers.IO) {
                            if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw IOException("无效的文件来源")
                            if (resolver.getType(uri)?.startsWith("video/") == true) return@withContext null
                            resolver.openInputStream(uri)?.use { input ->
                                store.add(input) { WallpaperBitmap.decodeImage(it, thumbnail = true).recycle() }
                            } ?: throw IOException("无法读取文件")
                        }
                        if (file == null) {
                            if (!imagesOnly && uris.size == 1) {
                                events.send(Result.Video(uri))
                                return@launch
                            }
                            videos++
                        } else if (first == null) first = file
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("WallpaperSetter", "Failed to stage image", e)
                        skipped++
                    } catch (_: OutOfMemoryError) {
                        skipped++
                    }
                }
                refresh()
                val warnings = buildList {
                    if (skipped > 0) add("$skipped 张图片导入失败，请检查文件和剩余空间")
                    if (videos > 0) {
                        if (imagesOnly) add("图库仅支持图片，已跳过 $videos 个视频")
                        else add("已跳过 $videos 个视频，视频请单独选择")
                    }
                }
                if (warnings.isNotEmpty()) events.send(Result.Message(warnings.joinToString("\n")))
                if (first != null) {
                    if (uris.size == 1) decode(first) else events.send(Result.ShowStaging)
                }
            } finally {
                _progress.value = null
            }
        }
    }

    fun select(image: File) {
        if (progress.value != null) return
        viewModelScope.launch {
            try {
                decode(image)
            } finally {
                _progress.value = null
            }
        }
    }

    private suspend fun decode(image: File) {
        _progress.value = "正在载入图片…"
        try {
            val bitmap = withContext(Dispatchers.IO) { WallpaperBitmap.decodeImage(image) }
            events.send(Result.Image(bitmap))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("WallpaperSetter", "Failed to decode staged image", e)
            events.send(Result.Message("图片无法读取，请移除后重新导入"))
        } catch (_: OutOfMemoryError) {
            events.send(Result.Message("图片过大，内存不足"))
        }
    }

    fun remove(snapshot: List<File>) {
        if (snapshot.isEmpty() || progress.value != null) return
        viewModelScope.launch {
            val app = getApplication<Application>()
            _progress.value = app.getString(R.string.staging_removing)
            try {
                val failed = withContext(Dispatchers.IO) { store.removeAll(snapshot) }
                refresh()
                if (failed > 0) {
                    events.send(Result.Message(app.getString(R.string.staging_remove_failed, failed)))
                }
            } finally {
                _progress.value = null
            }
        }
    }
}

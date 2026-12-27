package com.blizzard225.wallpapersetter

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.graphics.scale
import java.io.File

/** 壁纸位图处理：解码、设置到桌面/锁屏、HyperOS4 引擎规则扩展 */
object WallpaperBitmap {

    /** 系统解码器会按 EXIF 方向旋转。缩略图限制长边，裁剪图沿用原来的 P3 软件位图。 */
    fun decodeImage(file: File, thumbnail: Boolean = false): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            val size = info.size
            val side = maxOf(size.width, size.height)
            // 超大原图可能超出 Canvas 的单张位图限制。只缩小编辑用的位图，暂存副本保留原始字节。
            val scale = if (thumbnail) 384.0 / side else minOf(
                8192.0 / side, kotlin.math.sqrt(20_000_000.0 / size.width / size.height)
            )
            if (scale < 1.0) {
                decoder.setTargetSize(maxOf(1, (size.width * scale).toInt()),
                    maxOf(1, (size.height * scale).toInt()))
            }
            if (!thumbnail) {
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.DISPLAY_P3))
            }
        }

    /** @return true=写入成功（清缓存由调用方处理） */
    fun setBoth(context: Context, bitmap: Bitmap): Boolean =
        setBitmap(context, bitmap, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK,
            "桌面 + 锁屏壁纸已设置")

    /** @return true=写入成功（清缓存由调用方处理） */
    fun setStandard(context: Context, bitmap: Bitmap): Boolean =
        setBitmap(context, bitmap, WallpaperManager.FLAG_SYSTEM, "桌面壁纸已设置")

    /** @return true=写入成功（清缓存由调用方处理） */
    fun setLock(context: Context, bitmap: Bitmap): Boolean =
        setBitmap(context, bitmap, WallpaperManager.FLAG_LOCK, "锁屏壁纸已设置")

    /** 桌面/锁屏/双端写入的公共实现（API82 沿用具体目标成功文案） */
    private fun setBitmap(context: Context, bitmap: Bitmap, flags: Int, successToast: String): Boolean {
        return try {
            WallpaperManager.getInstance(context).setBitmap(bitmap, null, true, flags)

            AppToasts.show(context, successToast)
            true
        } catch (e: Exception) {
            AppToasts.show(context, "设置失败: ${e.message}")
            false
        }
    }

    /**
     * HyperOS4 + Shizuku：按引擎规则扩展位图。
     * OS4 壁纸引擎计算 surface 时把位图缩放钳制在 ≤1（不放大覆盖屏幕），
     * 随屏滚动下 surface 宽高比会偏离位图比例，导致壁纸被纵向居中裁切。
     * 按用户提供的屏幕分辨率把位图均匀放大到恰好覆盖屏幕，使钳制失效，
     * 引擎计算结果与 HyperOS3 一致，选定区域即可完整显示。
     */
    fun expandForOs4(context: Context, src: Bitmap, screenW: Int, screenH: Int): Bitmap {
        val scale = maxOf(
            screenW / src.width.toFloat(),
            screenH / src.height.toFloat()
        )
        if (scale <= 1f) return src
        var nw = (src.width * scale + 0.5f).toInt()
        var nh = (src.height * scale + 0.5f).toInt()
        // GL 纹理尺寸上限保护
        val maxDim = 4096
        if (nw > maxDim || nh > maxDim) {
            val k = maxDim / maxOf(nw, nh).toFloat()
            nw = (nw * k).toInt()
            nh = (nh * k).toInt()
        }
        if (nw <= src.width || nh <= src.height) return src
        val out = src.scale(nw, nh, filter = true)
        AppToasts.show(context, "已按 HyperOS4 引擎规则扩展壁纸至 ${nw}x${nh}")
        return out
    }

    /**
     * 抽视频首帧存 JPEG（thememanager toq(videoPath,-1,2) 同款语义：
     * 首个同步帧）；官方应用链由调用方提供缩略图（服务端只解码取色不抽帧）。
     */
    fun extractVideoThumb(context: Context, uri: Uri, outFile: File): Boolean {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            val frame = retriever.getFrameAtTime(
                -1, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: return false
            outFile.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            true
        } catch (e: Exception) {
            android.util.Log.e("WallpaperSetter", "extract video thumb failed", e)
            false
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }
}

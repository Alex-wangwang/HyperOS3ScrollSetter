package com.blizzard225.wallpapersetter

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest

/** 只管理应用私有副本。原文件仅以输入流传入，暂存区不记录它的路径或 URI。 */
internal class WallpaperStagingStore(private val directory: File, private val cache: File) {
    private val imageName = Regex("[0-9a-f]{64}[.]img")

    fun images(): List<File> = directory.listFiles().orEmpty()
        .filter { imageName.matches(it.name) && it.isFile }
        .map { it to it.lastModified() }
        .sortedByDescending { it.second }
        .map { it.first }

    // 先写缓存，校验后再移入暂存区。相同内容只保存一份，重新导入时排到前面。
    fun add(input: InputStream, validate: (File) -> Unit): File {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法创建暂存区")
        val pending = File.createTempFile("wallpaper-", ".part", cache)
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            pending.outputStream().use { DigestInputStream(input, digest).copyTo(it) }
            val name = digest.digest().joinToString("") { "%02x".format(it) }
            val target = File(directory, "$name.img")
            if (target.isFile) {
                target.setLastModified(System.currentTimeMillis())
            } else {
                validate(pending)
                if (!pending.renameTo(target)) throw IOException("无法保存暂存图片")
            }
            return target
        } finally {
            pending.delete()
        }
    }

    fun remove(image: File): Boolean =
        image.parentFile == directory && imageName.matches(image.name) && image.isFile && image.delete()

    // 只删除确认时的那批副本。某张移除失败时继续处理其余图片，返回失败数。
    fun removeAll(snapshot: List<File>): Int = snapshot.count { image ->
        try {
            !remove(image)
        } catch (_: SecurityException) {
            true
        }
    }
}

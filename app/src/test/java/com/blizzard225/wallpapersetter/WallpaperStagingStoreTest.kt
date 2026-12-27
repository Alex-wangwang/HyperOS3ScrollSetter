package com.blizzard225.wallpapersetter

import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WallpaperStagingStoreTest {
    @get:Rule val temp = TemporaryFolder()
    private val directory by lazy { File(temp.root, "staging") }
    private val cache by lazy { temp.newFolder("cache") }
    private val store by lazy { WallpaperStagingStore(directory, cache) }

    private fun add(content: String) = content.byteInputStream().use { store.add(it) {} }

    @Test fun removingCopyDoesNotAffectOriginalOrOtherImages() {
        val source = temp.newFile("original.jpg").apply { writeText("original bytes") }
        val copy = source.inputStream().use { store.add(it) {} }
        val other = add("another wallpaper")
        assertArrayEquals(source.readBytes(), copy.readBytes())
        assertTrue(store.remove(copy))
        assertEquals("original bytes", source.readText())
        assertFalse(copy.exists())
        assertEquals(listOf(other), store.images())
    }

    @Test fun refusesPathsOutsideStagingAndUnrelatedFilesInsideIt() {
        val copy = add("abc")
        val outside = temp.newFile(copy.name)
        val unrelated = File(directory, "other.jpg").apply { writeText("test") }
        assertFalse(store.remove(outside))
        assertFalse(store.remove(File(directory, "../" + copy.name)))
        assertFalse(store.remove(unrelated))
        assertTrue(outside.exists() && unrelated.exists())
        assertEquals(listOf(copy), store.images())
    }

    @Test fun removesOnlyTheConfirmedCopiesAndLeavesNewImportsAndOtherFilesAlone() {
        val source = temp.newFile("original.jpg").apply { writeText("original") }
        source.inputStream().use { store.add(it) {} }
        repeat(25) { add("photo-$it") }
        val confirmed = store.images()
        assertEquals(26, confirmed.size)
        val newer = add("imported later")
        val unrelated = File(directory, "keep.jpg").apply { writeText("keep") }
        val nested = File(directory, "folder").apply { mkdir() }
        val inside = File(nested, confirmed.first().name).apply { writeText("nested") }

        assertEquals(0, store.removeAll(confirmed))
        assertTrue(confirmed.none { it.exists() })
        assertEquals(listOf(newer), WallpaperStagingStore(directory, cache).images())
        assertEquals("original", source.readText())
        assertEquals("keep", unrelated.readText())
        assertEquals("nested", inside.readText())
        assertEquals(0, store.removeAll(emptyList()))
        assertTrue(newer.exists())
    }

    @Test fun batchRemovalCountsRejectedPathsAndContinuesWithTheNextCopy() {
        val first = add("first")
        val second = add("second")
        val outside = temp.newFile(first.name)
        val unrelated = File(directory, "keep.jpg").apply { writeText("keep") }
        assertEquals(2, store.removeAll(listOf(first, outside, unrelated, second)))
        assertTrue(store.images().isEmpty())
        assertTrue(outside.exists() && unrelated.exists())
    }

    @Test fun reopeningDoesNotNeedTheSourceAndDuplicatesMoveToFront() {
        val first = add("first")
        val second = add("second")
        assertTrue(first.setLastModified(1000))
        assertTrue(second.setLastModified(2000))
        assertEquals(listOf(second, first), WallpaperStagingStore(directory, cache).images())
        assertEquals(first, add("first"))
        assertEquals(listOf(first, second), store.images())
        assertEquals("first", first.readText())
        assertEquals(0, cache.listFiles()!!.size)
    }

    @Test fun interruptedOrInvalidImportLeavesNoPartialCopy() {
        val good = add("existing")
        assertThrows(IOException::class.java) {
            store.add("broken".byteInputStream()) { throw IOException("invalid image") }
        }
        val interrupted = object : InputStream() {
            override fun read(): Int = throw IOException("provider unavailable")
        }
        assertThrows(IOException::class.java) { store.add(interrupted) {} }
        assertEquals(listOf(good), store.images())
        assertEquals(0, cache.listFiles()!!.size)
    }
}

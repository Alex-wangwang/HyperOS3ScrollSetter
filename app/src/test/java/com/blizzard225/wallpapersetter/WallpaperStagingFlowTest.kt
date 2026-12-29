package com.blizzard225.wallpapersetter

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckedTextView
import android.widget.ImageView
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.core.graphics.ColorUtils
import androidx.core.view.children
import androidx.core.view.descendants
import androidx.lifecycle.ViewModelProvider
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

// Robolectric 的 API 35/36 运行库在 Windows 上不支持从文件描述符解码。
// 只替换测试输入源，仍从暂存文件读取实际内容，交给系统解码器处理。
@Implements(ImageDecoder::class, callNativeMethodsByDefault = true)
class StagedFileDecoderShadow {
    companion object {
        @JvmStatic @Implementation
        fun createSource(file: File): ImageDecoder.Source = ImageDecoder.createSource(file.readBytes())
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35, 36], shadows = [StagedFileDecoderShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WallpaperStagingFlowTest {
    private val application = RuntimeEnvironment.getApplication()
    private val fossify = "org.fossify.gallery"
    private val alternate = "test.alternate.gallery"

    init {
        // Existing wallpaper flow tests exercise the explicitly unprotected preference.
        StagingPrivacyStore(File(application.noBackupFilesDir, "staging_privacy")).skipSetup()
        application.getSharedPreferences("wallpaper_gallery", Context.MODE_PRIVATE).edit().clear().apply()
        installGallery(fossify, "Fossify Gallery")
    }

    private val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    private val activity = controller.get()
    private val gallery = activity.findViewById<MaterialButton>(R.id.btnGallery)
    private val clearPreview = activity.findViewById<Button>(R.id.btnClearImage)
    private val open = activity.findViewById<MaterialButton>(R.id.btnStaging)
    private val preview = activity.findViewById<CropImageView>(R.id.cropImageView)

    private fun assertNoPreview(screen: MainActivity = activity) {
        for (id in listOf(R.id.previewCard, R.id.cropImageView, R.id.videoPreview, R.id.cropOptionsCard)) {
            assertEquals(screen.resources.getResourceEntryName(id), View.GONE, screen.findViewById<View>(id).visibility)
        }
        assertNull(screen.findViewById<ImageView>(R.id.cropImageView).drawable)
    }

    private fun assertImagePreview(screen: MainActivity = activity) {
        assertTrue(screen.findViewById<View>(R.id.previewCard).isShown)
        assertTrue(screen.findViewById<View>(R.id.cropImageView).isShown)
        assertTrue(screen.findViewById<View>(R.id.cropOptionsCard).isShown)
        assertEquals(View.GONE, screen.findViewById<View>(R.id.videoPreview).visibility)
        assertNotNull(screen.findViewById<ImageView>(R.id.cropImageView).drawable)
    }

    @After fun close() {
        File(activity.noBackupFilesDir, "staging_privacy").listFiles()?.forEach { it.delete() }
        val vm = ViewModelProvider(activity)[WallpaperStagingViewModel::class.java]
        // Robolectric 的多个用例可能复用 AndroidViewModelFactory 持有的 Application。
        val application = vm.getApplication<Application>()
        val store = WallpaperStagingStore(File(application.noBackupFilesDir, "wallpaper_staging"), application.cacheDir)
        controller.pause().stop().destroy()
        store.images().forEach { assertTrue(store.remove(it)) }
    }

    private fun image(name: String, color: Int): Uri {
        val file = File(activity.cacheDir, "$name.png")
        val bitmap = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(color)
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = Uri.parse("content://test.documents/$name.png")
        shadowOf(activity.contentResolver).registerInputStreamSupplier(uri) { file.inputStream() }
        return uri
    }

    private fun pick(result: Intent?) {
        gallery.performClick()
        val code = if (result == null) Activity.RESULT_CANCELED else Activity.RESULT_OK
        shadowOf(activity).receiveResult(galleryRequest(), code, result)
    }

    private fun pickFromSystem(dialog: AlertDialog, result: Intent?, allowVideo: Boolean = false) {
        val system = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        assertEquals(activity.getString(R.string.gallery_system_picker), system.text.toString())
        system.performClick()
        awaitResult { !dialog.isShowing && shadowOf(activity).peekNextStartedActivityForResult() != null }
        val request = shadowOf(activity).nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.action)
        assertNull(request.`package`)
        assertTrue(request.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        val types = request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)!!
        assertTrue(types.contains("image/*"))
        assertEquals(allowVideo, types.contains("video/*"))
        val code = if (result == null) Activity.RESULT_CANCELED else Activity.RESULT_OK
        shadowOf(activity).receiveResult(request, code, result)
    }

    private fun awaitResult(condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        do {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        } while (System.nanoTime() < end)
        val failure = ShadowLog.getLogsForTag("WallpaperSetter").lastOrNull { it.throwable != null }
        throw IllegalStateException(
            "Timed out waiting for UI. Gallery = ${gallery.text}, staging = ${open.text}, last error = ${failure?.msg}",
            failure?.throwable
        )
    }

    private fun installGallery(
        pkg: String, label: String, action: String = Intent.ACTION_GET_CONTENT,
        name: String = "PickImage", openable: Boolean = true, exported: Boolean = true,
        type: String = "image/*"
    ) {
        val pm = shadowOf(application.packageManager)
        val component = ComponentName(pkg, "$pkg.$name")
        val info = pm.addActivityIfNotPresent(component)
        info.exported = exported
        info.enabled = true
        info.applicationInfo.enabled = true
        info.applicationInfo.nonLocalizedLabel = label
        pm.addOrUpdateActivity(info)
        pm.addIntentFilterForActivity(component, IntentFilter(action).apply {
            addCategory(Intent.CATEGORY_DEFAULT)
            if (openable) addCategory(Intent.CATEGORY_OPENABLE)
            addDataType(type)
        })
    }

    private fun uninstallGallery(pkg: String) {
        // Robolectric 的 removePackage 会留下单独注册的 intent filter，需先移除其 Activity。
        val pm = shadowOf(application.packageManager)
        pm.removeActivity(ComponentName(pkg, "$pkg.PickImage"))
        pm.removePackage(pkg)
    }

    private fun galleryRequest(
        pkg: String = fossify, action: String = Intent.ACTION_GET_CONTENT,
        openable: Boolean = true, screen: MainActivity = activity
    ): Intent {
        val shadow = shadowOf(screen)
        awaitResult { shadow.peekNextStartedActivityForResult() != null }
        val request = shadow.nextStartedActivityForResult.intent
        assertEquals(action, request.action)
        assertEquals(pkg, request.`package`)
        if (pkg == fossify) assertNull(request.component)
        else assertEquals(pkg, request.component?.packageName)
        assertEquals(openable, request.hasCategory(Intent.CATEGORY_OPENABLE))
        assertEquals("image/*", request.type)
        assertTrue(request.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        return request
    }

    private fun defaultsDialog(): AlertDialog {
        awaitResult { ShadowDialog.getLatestDialog()?.isShowing == true }
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        assertNull(shadowOf(activity).nextStartedActivityForResult)
        return dialog
    }

    private fun chooseDefault(pkg: String) {
        val dialog = defaultsDialog()
        val list = dialog.listView
        awaitResult { list.childCount > 0 }
        val index = (0 until list.childCount).first {
            (list.getChildAt(it) as CheckedTextView).text.toString().endsWith("\n$pkg")
        }
        assertTrue(list.performItemClick(list.getChildAt(index), index, list.adapter.getItemId(index)))
        awaitResult { !dialog.isShowing }
        assertNull(shadowOf(activity).nextStartedActivityForResult)
    }

    private fun simulateActiveModule() {
        // 只模拟模块检测结果，选图和预览仍走主界面的真实回调。
        val module = ReflectionHelpers.getField<ShizukuModuleController>(activity, "shizukuController")
        ReflectionHelpers.setField(module, "activation", ModuleActivation.ACTIVE)
        ReflectionHelpers.getField<ModeWallpaperController>(activity, "modeController").updateModeUiVisibility()
    }

    @Test @Config(qualifiers = "notnight")
    fun lightThemeHighlightsStagingAndSelectedEffect() = checkPickerColors()

    @Test @Config(qualifiers = "night")
    fun darkThemeHighlightsStagingAndSelectedEffect() = checkPickerColors()

    private fun checkPickerColors() {
        awaitResult { gallery.isEnabled && open.isEnabled }
        fun MaterialButton.fill() = backgroundTintList!!.getColorForState(drawableState, 0)
        fun Chip.fill() = chipBackgroundColor!!.getColorForState(drawableState, 0)
        val primary = gallery.fill()
        val card = activity.findViewById<MaterialCardView>(R.id.effectCard)
        assertEquals(primary, open.fill())
        assertEquals(gallery.currentTextColor, open.currentTextColor)
        assertTrue(ColorUtils.calculateContrast(primary, card.cardBackgroundColor.defaultColor) >= 3.0)
        assertTrue(ColorUtils.calculateContrast(open.currentTextColor, primary) >= 4.5)
        val group = activity.findViewById<ChipGroup>(R.id.chipGroupEffect)
        val effects = group.children.filterIsInstance<Chip>().toList()
        assertEquals(R.id.chipEffect0, group.checkedChipId)
        for (choice in effects) {
            choice.performClick()
            assertEquals(choice.id, group.checkedChipId)
            assertEquals(primary, choice.fill())
            assertEquals(gallery.currentTextColor, choice.currentTextColor)
            assertTrue(effects.filter { it !== choice }.all { !it.isChecked && it.fill() != primary })
        }
    }

    @Test fun galleryRowSplitsForPreviewAndExpandsAfterClear() {
        val row = gallery.parent as ViewGroup
        val card = open.parent as ViewGroup
        fun visibleButtons() = card.descendants.filterIsInstance<Button>().filter { it.isShown }.toList()
        awaitResult { gallery.text == "Fossify Gallery" && gallery.width > 0 }
        assertNoPreview()
        pick(null)
        assertNoPreview()
        assertEquals(listOf(gallery, open), visibleButtons())
        assertEquals(open.width, gallery.width)
        assertTrue(row.bottom <= open.top)
        assertNotNull(gallery.icon)

        pick(Intent().setData(image("split", Color.GREEN)))
        awaitResult { preview.drawable != null && clearPreview.width > 0 && gallery.isEnabled }
        assertImagePreview()
        assertEquals(listOf(gallery, clearPreview, open), visibleButtons())
        assertEquals(activity.getString(R.string.wallpaper_reselect), gallery.text.toString())
        assertNull(gallery.icon)
        assertSame(row, clearPreview.parent)
        assertTrue(gallery.right <= clearPreview.left && row.bottom <= open.top)
        assertTrue(kotlin.math.abs(gallery.width - clearPreview.width) <= 1)
        clearPreview.performClick()
        awaitResult { gallery.width == open.width }
        assertNoPreview()
        assertEquals(listOf(gallery, open), visibleButtons())
        assertEquals("Fossify Gallery", gallery.text.toString())
        assertNotNull(gallery.icon)
        assertEquals(activity.getString(R.string.staging_count, 1), open.text.toString())
    }

    @Test fun reselectFollowsDefaultAcrossResumeChangeAndClear() {
        installGallery(alternate, "自选相册")
        gallery.performLongClick()
        chooseDefault(alternate)
        gallery.performClick()
        shadowOf(activity).receiveResult(galleryRequest(alternate), Activity.RESULT_OK,
            Intent().setData(image("custom", Color.BLUE)))
        awaitResult { preview.drawable != null && gallery.isEnabled }
        val before = preview.drawable
        controller.pause().resume()
        gallery.performClick()
        shadowOf(activity).receiveResult(galleryRequest(alternate), Activity.RESULT_CANCELED, null)
        assertEquals(activity.getString(R.string.wallpaper_reselect), gallery.text.toString())
        assertSame(before, preview.drawable)
        assertTrue(gallery.performLongClick())
        chooseDefault(fossify)
        assertEquals(activity.getString(R.string.wallpaper_reselect), gallery.text.toString())
        assertSame(before, preview.drawable)
        pick(Intent().setData(image("new", Color.RED)))
        awaitResult { preview.drawable !== before && gallery.isEnabled }
        assertEquals(activity.getString(R.string.staging_count, 2), open.text.toString())
        clearPreview.performClick()
        assertEquals("Fossify Gallery", gallery.text.toString())
        assertFalse(clearPreview.isShown)
    }

    @Test fun emptyDualSlotUsesGalleryAndClearingPreservesOtherSlot() {
        simulateActiveModule()
        pick(Intent().setData(image("light", Color.WHITE)))
        awaitResult { preview.drawable != null && gallery.isEnabled }
        activity.findViewById<View>(R.id.rbWallpaperDual).performClick()
        awaitResult { preview.width > 0 && preview.height > 0 }
        val canvas = Canvas(Bitmap.createBitmap(preview.width, preview.height, Bitmap.Config.ARGB_8888))
        preview.draw(canvas)
        activity.findViewById<View>(R.id.chip16_9).performClick()
        val crop = requireNotNull(preview.getCropRectFractions())
        assertTrue(crop.height() < 1f)
        activity.findViewById<View>(R.id.rbModeDark).performClick()
        assertNoPreview()
        assertTrue(activity.findViewById<View>(R.id.modeSelectRow).isShown)
        assertEquals("Fossify Gallery", gallery.text.toString())
        assertFalse(clearPreview.isShown)
        pick(Intent().setData(image("dark", Color.BLACK)))
        awaitResult { preview.drawable != null && clearPreview.isShown && gallery.isEnabled }
        assertImagePreview()
        assertEquals(activity.getString(R.string.wallpaper_reselect), gallery.text.toString())
        clearPreview.performClick()
        assertNoPreview()
        assertEquals("Fossify Gallery", gallery.text.toString())
        assertFalse(clearPreview.isShown)
        activity.findViewById<View>(R.id.rbModeLight).performClick()
        assertImagePreview()
        preview.draw(canvas)
        assertEquals(crop, preview.getCropRectFractions())
        assertTrue(clearPreview.isShown)
        assertEquals(activity.getString(R.string.wallpaper_reselect), gallery.text.toString())
        assertEquals(activity.getString(R.string.staging_count, 2), open.text.toString())
        pick(null)
    }

    @Test fun pickingAfterClearingLastDarkImageRestoresSinglePreview() {
        simulateActiveModule()
        pick(Intent().setData(image("first-light", Color.WHITE)))
        awaitResult { preview.drawable != null && gallery.isEnabled }
        activity.findViewById<View>(R.id.rbWallpaperDual).performClick()
        activity.findViewById<View>(R.id.rbModeDark).performClick()
        pick(Intent().setData(image("last-dark", Color.BLACK)))
        awaitResult { preview.drawable != null && gallery.isEnabled }
        activity.findViewById<View>(R.id.rbModeLight).performClick()
        clearPreview.performClick()
        assertNoPreview()
        activity.findViewById<View>(R.id.rbModeDark).performClick()
        assertImagePreview()
        clearPreview.performClick()
        assertNoPreview()
        assertFalse(activity.findViewById<View>(R.id.applyCard).isShown)
        pick(Intent().setData(image("new-single", Color.BLUE)))
        awaitResult { preview.drawable != null && gallery.isEnabled }
        assertImagePreview()
        assertFalse(activity.findViewById<View>(R.id.modeSelectRow).isShown)
        activity.findViewById<View>(R.id.rbWallpaperDual).performClick()
        activity.findViewById<View>(R.id.rbModeDark).performClick()
        assertNoPreview()
    }

    @Test fun systemPickerSupportsVideoWhenActiveAndKeepsGalleryForReselect() {
        simulateActiveModule()
        val uri = Uri.parse("content://test.video/movie.mp4")
        ShadowContentResolver.registerProviderInternal("test.video", object : FileProvider() {
            override fun getType(uri: Uri) = "video/mp4"
        })
        gallery.performLongClick()
        pickFromSystem(defaultsDialog(), Intent().setData(uri), allowVideo = true)
        val video = activity.findViewById<View>(R.id.videoPreview)
        awaitResult { video.isShown && gallery.isEnabled }
        assertTrue(activity.findViewById<View>(R.id.previewCard).isShown)
        assertFalse(activity.findViewById<View>(R.id.cropOptionsCard).isShown)
        assertFalse(preview.isShown)
        assertEquals(activity.getString(R.string.wallpaper_reselect), gallery.text.toString())
        assertEquals(activity.getString(R.string.staging_count, 0), open.text.toString())
        pick(null)
        assertTrue(video.isShown)
        clearPreview.performClick()
        assertNoPreview()
        assertEquals("Fossify Gallery", gallery.text.toString())

        gallery.performLongClick()
        pickFromSystem(defaultsDialog(), Intent().setData(uri), allowVideo = true)
        awaitResult { video.isShown && gallery.isEnabled }
        pick(Intent().setData(image("after-video", Color.YELLOW)))
        awaitResult { preview.drawable != null && gallery.isEnabled }
        assertImagePreview()
    }

    @Test fun oneTimeSystemSelectionKeepsCustomGalleryForReselect() {
        installGallery(alternate, "图片库")
        gallery.performLongClick()
        chooseDefault(alternate)
        gallery.performLongClick()
        pickFromSystem(defaultsDialog(), Intent().setData(image("from-files", Color.MAGENTA)))
        awaitResult { preview.drawable != null && gallery.isEnabled }
        assertEquals(activity.getString(R.string.wallpaper_reselect), gallery.text.toString())
        gallery.performClick()
        shadowOf(activity).receiveResult(galleryRequest(alternate), Activity.RESULT_CANCELED, null)
        clearPreview.performClick()
        assertEquals("图片库", gallery.text.toString())
    }

    @Test fun fossifySingleOpensPreviewAndCancelDoesNotLaunchFallback() {
        gallery.performClick()
        val first = image("from-gallery", Color.CYAN)
        shadowOf(activity).receiveResult(galleryRequest(), Activity.RESULT_OK, Intent().setData(first))
        awaitResult { preview.drawable != null && gallery.isEnabled }
        val before = preview.drawable
        assertEquals(activity.getString(R.string.staging_count, 1), open.text.toString())

        gallery.performClick()
        val canceled = Intent().setData(image("ignored", Color.BLACK))
        shadowOf(activity).receiveResult(galleryRequest(), Activity.RESULT_CANCELED, canceled)
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(shadowOf(activity).nextStartedActivityForResult)
        assertSame(before, preview.drawable)
        assertEquals(activity.getString(R.string.staging_count, 1), open.text.toString())
        assertTrue(gallery.isEnabled)
    }

    @Test fun fossifyMultipleOpensGridWithClipDataOnly() {
        gallery.performClick()
        val first = image("multi-a", Color.MAGENTA)
        // Fossify 多选只回传 ClipData，描述中可能同时声明两种媒体类型。
        val clip = ClipData("Attachment", arrayOf("image/*", "video/*"), ClipData.Item(first))
        clip.addItem(ClipData.Item(image("multi-b", Color.YELLOW)))
        val result = Intent().apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = clip
        }
        shadowOf(activity).receiveResult(galleryRequest(), Activity.RESULT_OK, result)
        awaitResult { activity.supportFragmentManager.findFragmentByTag("staging")?.view?.findViewById<View>(R.id.stagingGrid) != null }
        val sheet = activity.supportFragmentManager.findFragmentByTag("staging")!!.requireView()
        assertEquals(2, sheet.findViewById<RecyclerView>(R.id.stagingGrid).adapter!!.itemCount)
        assertNull(preview.drawable)
    }

    @Test fun protectedMultipleImportCannotExposeGridBeforeVerification() {
        val privacy = StagingPrivacyStore(File(activity.noBackupFilesDir, "staging_privacy"))
        privacy.setPin("135790".toCharArray())
        val clip = ClipData.newRawUri("first", image("protected-a", Color.RED))
        clip.addItem(ClipData.Item(image("protected-b", Color.GREEN)))
        pick(Intent().apply { clipData = clip })
        awaitResult { (ShadowDialog.getLatestDialog() as? AlertDialog)?.findViewById<android.widget.EditText>(R.id.stagingPin) != null }
        val sheet = activity.supportFragmentManager.findFragmentByTag("staging")!!.requireView()
        assertNull(sheet.findViewById<View>(R.id.stagingGrid))
        assertNull(preview.drawable)
        val unlock = ShadowDialog.getLatestDialog() as AlertDialog
        unlock.findViewById<android.widget.EditText>(R.id.stagingPin)!!.setText("135790")
        unlock.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        awaitResult { sheet.findViewById<RecyclerView>(R.id.stagingGrid)?.adapter?.itemCount == 2 }
        assertNull(preview.drawable)
    }

    @Test fun repeatedUriInDataAndClipDataStillOpensOneImage() {
        val photo = image("repeated", Color.WHITE)
        val result = Intent().setData(photo).apply { clipData = ClipData.newRawUri("photo", photo) }
        gallery.performClick()
        shadowOf(activity).receiveResult(galleryRequest(), Activity.RESULT_OK, result)
        awaitResult { preview.drawable != null }
        assertNull(activity.supportFragmentManager.findFragmentByTag("staging"))
        assertEquals(activity.getString(R.string.staging_count, 1), open.text.toString())
    }

    @Test @Config(qualifiers = "land")
    fun longPressChoosesLocalDefaultAndShortPressImportsFromIt() {
        installGallery(alternate, "我的相册")
        awaitResult { gallery.text == "Fossify Gallery" }
        assertTrue(gallery.performLongClick())
        chooseDefault(alternate)
        assertEquals("我的相册", gallery.text.toString())
        gallery.performClick()
        val result = Intent().apply { clipData = ClipData.newRawUri("photo", image("other", Color.GREEN)) }
        shadowOf(activity).receiveResult(galleryRequest(alternate), Activity.RESULT_OK, result)
        awaitResult { preview.drawable != null }
        assertEquals(activity.getString(R.string.staging_count, 1), open.text.toString())
    }

    @Test fun choiceSurvivesReopeningAndCancelPreservesIt() {
        installGallery(alternate, "图册")
        gallery.performLongClick()
        chooseDefault(alternate)
        gallery.performLongClick()
        val dialog = defaultsDialog()
        val list = dialog.listView
        awaitResult { list.childCount == 2 }
        val row = list.getChildAt(list.checkedItemPosition) as CheckedTextView
        assertTrue(row.text.toString().endsWith(alternate))
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        awaitResult { !dialog.isShowing }
        assertEquals("图册", gallery.text.toString())
        val reopened = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val screen = reopened.get()
            val button = screen.findViewById<Button>(R.id.btnGallery)
            awaitResult { button.text == "图册" }
            button.performClick()
            galleryRequest(alternate, screen = screen)
        } finally {
            reopened.pause().stop().destroy()
        }
    }

    @Test fun sameLabelAppsAreDistinctAndUnavailableEntriesAreFiltered() {
        installGallery(alternate, "Fossify Gallery")
        installGallery(alternate, "Fossify Gallery", Intent.ACTION_PICK, name = "OtherPicker")
        installGallery("test.private", "私有入口", exported = false)
        installGallery("test.video", "视频", type = "video/*")
        gallery.performLongClick()
        assertEquals(2, defaultsDialog().listView.adapter.count)
        chooseDefault(alternate)
        gallery.performClick()
        assertEquals("$alternate.PickImage", galleryRequest(alternate).component?.className)
    }

    @Test fun installedFossifyCanBeReselectedWhenPickerQueriesMissIt() {
        installGallery(alternate, "媒体选择工具")
        gallery.performLongClick()
        chooseDefault(alternate)
        // 保留已安装应用的信息，模拟系统没有在选图查询中返回 Fossify。
        shadowOf(application.packageManager).clearIntentFilterForActivity(ComponentName(fossify, "$fossify.PickImage"))
        val request = Intent(Intent.ACTION_GET_CONTENT).setType("image/*").setPackage(fossify)
        assertTrue(application.packageManager.queryIntentActivities(request, PackageManager.MATCH_DEFAULT_ONLY).isEmpty())
        assertTrue(application.packageManager.getApplicationInfo(fossify, 0).enabled)

        gallery.performLongClick()
        assertEquals(2, defaultsDialog().listView.adapter.count)
        chooseDefault(fossify)
        assertEquals("Fossify Gallery", gallery.text.toString())
        gallery.performClick()
        galleryRequest()
    }

    @Test fun localizedFossifyAppearsOnceAlongsideTheFiveSystemPickers() {
        uninstallGallery(fossify)
        installGallery(fossify, "图库")
        installGallery(fossify, "图库", Intent.ACTION_PICK, name = "OtherPicker")
        val systemApps = mapOf(
            "com.android.providers.media.module" to "媒体选择工具",
            "com.google.android.documentsui" to "文件",
            "com.android.fileexplorer" to "文件管理",
            "com.miui.gallery" to "相册",
            "com.android.photopicker" to "照片和视频"
        )
        systemApps.forEach { (pkg, label) -> installGallery(pkg, label) }
        gallery.performLongClick()
        val dialog = defaultsDialog()
        val list = dialog.listView
        val rows = (0 until list.adapter.count).map {
            (list.adapter.getView(it, null, list) as CheckedTextView).text.toString()
        }
        assertEquals(6, rows.size)
        assertEquals(systemApps.keys + fossify, rows.map { it.substringAfter('\n') }.toSet())
        assertEquals("Fossify 图库\n$fossify", rows[list.checkedItemPosition])
        assertEquals("Fossify 图库", gallery.text.toString())
        assertFalse(dialog.getButton(AlertDialog.BUTTON_NEUTRAL).isShown)
    }

    @Test fun unlistedFossifyCanBeOpenedAndRememberedAcrossRestarts() {
        // 两种查询都无结果。由测试启动器模拟按包名仍能启动，验证重开后继续直达。
        uninstallGallery(fossify)
        installGallery(alternate, "文件")
        gallery.performLongClick()
        chooseDefault(alternate)
        gallery.performLongClick()
        val dialog = defaultsDialog()
        val direct = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        assertEquals(activity.getString(R.string.gallery_try_fossify), direct.text.toString())
        direct.performClick()
        val request = galleryRequest()
        shadowOf(activity).receiveResult(request, Activity.RESULT_CANCELED, null)
        awaitResult { !dialog.isShowing && gallery.text == "Fossify 图库" }
        val reopened = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val screen = reopened.get()
            val button = screen.findViewById<Button>(R.id.btnGallery)
            awaitResult { button.text == "Fossify 图库" }
            button.performClick()
            galleryRequest(screen = screen)
        } finally {
            reopened.pause().stop().destroy()
        }
    }

    @Test fun failedFossifyAttemptKeepsTheChooserAndPriorDefault() {
        uninstallGallery(fossify)
        installGallery(alternate, "相册")
        val button = MaterialButton(activity)
        GalleryPickerController(activity, button, { error("Unexpected system picker") }) {
            throw ActivityNotFoundException()
        }.bind()
        button.performLongClick()
        chooseDefault(alternate)
        button.performLongClick()
        val dialog = defaultsDialog()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(dialog.isShowing)
        assertEquals(activity.getString(R.string.gallery_fossify_unavailable), ShadowToast.getTextOfLatestToast())
        assertEquals("相册", button.text.toString())
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        awaitResult { !dialog.isShowing }
        gallery.performClick()
        galleryRequest(alternate)
    }

    @Test fun verifiedFossifyStaysAvailableAfterSwitchingDefaultAndReopening() {
        uninstallGallery(fossify)
        installGallery(alternate, "相册")
        gallery.performLongClick()
        defaultsDialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        shadowOf(activity).receiveResult(galleryRequest(), Activity.RESULT_CANCELED, null)
        awaitResult { gallery.text == "Fossify 图库" }
        gallery.performLongClick()
        chooseDefault(alternate)
        val reopened = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val screen = reopened.get()
            val button = screen.findViewById<Button>(R.id.btnGallery)
            awaitResult { button.text == "相册" }
            button.performLongClick()
            val list = defaultsDialog().listView
            awaitResult { list.childCount == 2 }
            val selected = list.getChildAt(list.checkedItemPosition) as CheckedTextView
            assertTrue(selected.text.toString().endsWith(alternate))
            chooseDefault(fossify)
            assertEquals("Fossify 图库", button.text.toString())
            button.performClick()
            galleryRequest(screen = screen)
        } finally {
            reopened.pause().stop().destroy()
        }
    }

    @Test fun removedListedFossifyIsNoLongerShownAsInstalled() {
        installGallery(alternate, "相册")
        gallery.performLongClick()
        chooseDefault(fossify)
        uninstallGallery(fossify)
        controller.pause().resume()
        awaitResult { gallery.text == activity.getString(R.string.gallery_select) }
        gallery.performClick()
        assertEquals(1, defaultsDialog().listView.adapter.count)
        chooseDefault(alternate)
    }

    @Test fun previouslyWorkingDirectEntryIsClearedAfterLaunchFailure() {
        uninstallGallery(fossify)
        val button = MaterialButton(activity)
        var attempts = 0
        GalleryPickerController(activity, button, { error("Unexpected system picker") }) { request ->
            assertEquals(fossify, request.`package`)
            assertNull(request.component)
            if (++attempts > 1) throw ActivityNotFoundException()
        }.bind()
        button.performLongClick()
        val dialog = defaultsDialog()
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        awaitResult { !dialog.isShowing && button.text == "Fossify 图库" }
        button.performClick()
        val fallback = defaultsDialog()
        assertEquals(2, attempts)
        assertEquals(activity.getString(R.string.gallery_select), button.text.toString())
        assertEquals(activity.getString(R.string.gallery_unavailable), ShadowToast.getTextOfLatestToast())
        fallback.cancel()
        awaitResult { !fallback.isShowing }
        button.performClick()
        defaultsDialog()
        assertEquals(2, attempts)
    }

    @Test fun disabledFossifyIsNotOfferedAsAnInstalledPicker() {
        application.packageManager.setApplicationEnabledSetting(
            fossify, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP
        )
        installGallery(alternate, "相册")
        controller.pause().resume()
        awaitResult { gallery.text == activity.getString(R.string.gallery_select) }
        gallery.performLongClick()
        assertEquals(1, defaultsDialog().listView.adapter.count)
        chooseDefault(alternate)
    }

    @Test fun pickOnlyGalleryIsOfferedWithoutFossify() {
        uninstallGallery(fossify)
        installGallery(alternate, "旧版图库", Intent.ACTION_PICK, openable = false)
        controller.pause().resume()
        awaitResult { gallery.text == activity.getString(R.string.gallery_select) }
        gallery.performClick()
        chooseDefault(alternate)
        gallery.performClick()
        val result = Intent().setData(image("fallback", Color.BLUE))
        val request = galleryRequest(alternate, Intent.ACTION_PICK, openable = false)
        shadowOf(activity).receiveResult(request, Activity.RESULT_OK, result)
        awaitResult { preview.drawable != null }
        assertEquals(activity.getString(R.string.staging_count, 1), open.text.toString())
    }

    @Test fun removedDefaultOffersReselectionWithoutChangingPreview() {
        installGallery(alternate, "可卸载图库", openable = false)
        pick(Intent().setData(image("keep", Color.BLUE)))
        awaitResult { preview.drawable != null && gallery.isEnabled }
        val before = preview.drawable
        gallery.performLongClick()
        chooseDefault(alternate)
        gallery.performClick()
        val request = galleryRequest(alternate, openable = false)
        shadowOf(activity).receiveResult(request, Activity.RESULT_CANCELED, null)
        uninstallGallery(alternate)
        controller.pause().resume()
        awaitResult { gallery.stateDescription == null }
        assertEquals(activity.getString(R.string.wallpaper_reselect), gallery.text.toString())
        gallery.performClick()
        chooseDefault(fossify)
        assertEquals(activity.getString(R.string.wallpaper_reselect), gallery.text.toString())
        assertEquals("Fossify Gallery", gallery.stateDescription)
        assertSame(before, preview.drawable)
        assertEquals(activity.getString(R.string.staging_count, 1), open.text.toString())
    }

    @Test fun noGalleryLeavesSystemFilePickerUsable() {
        uninstallGallery(fossify)
        gallery.performLongClick()
        val dialog = defaultsDialog()
        assertEquals(activity.getString(R.string.gallery_empty), dialog.findViewById<android.widget.TextView>(android.R.id.message)!!.text)
        pickFromSystem(dialog, Intent().setData(image("via-files", Color.RED)))
        awaitResult { preview.drawable != null }
    }

    @Test fun disabledAfterOpeningListDoesNotLaunchStaleEntry() {
        installGallery(alternate, "自选图库")
        gallery.performLongClick()
        defaultsDialog()
        activity.packageManager.setComponentEnabledSetting(
            ComponentName(alternate, "$alternate.PickImage"),
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP
        )
        chooseDefault(alternate)
        gallery.performClick()
        assertEquals(1, defaultsDialog().listView.adapter.count)
        assertEquals(activity.getString(R.string.gallery_select), gallery.text.toString())
        chooseDefault(fossify)
        gallery.performClick()
        galleryRequest()
    }

    @Test fun galleryLaunchDeniedAllowsChoosingAnotherApp() {
        installGallery(alternate, "其他图库")
        val button = MaterialButton(activity)
        GalleryPickerController(activity, button, { error("Unexpected system picker") }) {
            throw SecurityException("Unavailable picker")
        }.bind()
        button.performClick()
        defaultsDialog()
        assertEquals(activity.getString(R.string.gallery_unavailable), ShadowToast.getTextOfLatestToast())
        chooseDefault(alternate)
        assertEquals("其他图库", button.text.toString())
    }

    @Test fun closingActivityCancelsPendingGalleryLaunch() {
        gallery.performClick()
        controller.pause()
        shadowOf(Looper.getMainLooper()).idle()
        controller.resume()
        awaitResult { gallery.text == "Fossify Gallery" }
        assertNull(shadowOf(activity).nextStartedActivityForResult)
    }

    @Test fun importDisablesGalleryClearAndStagingUntilFinished() {
        pick(Intent().setData(image("initial", Color.BLUE)))
        awaitResult { preview.drawable != null && clearPreview.isShown && gallery.isEnabled }
        val original = preview.drawable
        val uri = image("slow", Color.CYAN)
        val release = CountDownLatch(1)
        shadowOf(activity.contentResolver).registerInputStreamSupplier(uri) {
            check(release.await(15, TimeUnit.SECONDS))
            File(activity.cacheDir, "slow.png").inputStream()
        }
        try {
            gallery.performClick()
            shadowOf(activity).receiveResult(galleryRequest(), Activity.RESULT_OK, Intent().setData(uri))
            awaitResult { !gallery.isEnabled }
            assertFalse(clearPreview.isEnabled)
            assertFalse(open.isEnabled)
        } finally {
            release.countDown()
        }
        awaitResult { gallery.isEnabled && preview.drawable !== original }
        assertTrue(clearPreview.isEnabled && open.isEnabled)
    }

    @Test fun galleryCannotSwitchToVideoEvenIfProviderReturnsOne() {
        val uri = Uri.parse("content://test.gallery/ignored.mp4")
        ShadowContentResolver.registerProviderInternal("test.gallery", object : FileProvider() {
            override fun getType(uri: Uri) = "video/mp4"
        })
        assertEquals("video/mp4", activity.contentResolver.getType(uri))
        gallery.performClick()
        shadowOf(activity).receiveResult(galleryRequest(), Activity.RESULT_OK, Intent().setData(uri))
        awaitResult { ShadowToast.getTextOfLatestToast()?.contains("图库仅支持图片") == true }
        assertEquals(View.GONE, activity.findViewById<View>(R.id.videoPreview).visibility)
        assertEquals(activity.getString(R.string.staging_count, 0), open.text.toString())
    }

    @Test fun singleOpensPreviewAndClearDoesNotRemoveCopy() {
        pick(Intent().setData(image("first", Color.BLUE)))
        awaitResult { preview.drawable != null }
        assertEquals(activity.getString(R.string.staging_count, 1), open.text.toString())
        activity.findViewById<View>(R.id.btnClearImage).performClick()
        assertNoPreview()
        pick(null)
        assertEquals(activity.getString(R.string.staging_count, 1), open.text.toString())
    }

    @Test @Config(qualifiers = "land")
    fun reopeningInLandscapeCanUseCopyWithoutSource() {
        pick(Intent().setData(image("moved", Color.YELLOW)))
        awaitResult { preview.drawable != null }
        val original = File(activity.cacheDir, "moved.png")
        assertTrue(original.renameTo(File(activity.cacheDir, "moved-away.png")))
        val reopened = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val screen = reopened.get()
            val button = screen.findViewById<Button>(R.id.btnStaging)
            awaitResult { button.text.toString() == screen.getString(R.string.staging_count, 1) }
            assertNoPreview(screen)
            button.performClick()
            awaitResult { screen.supportFragmentManager.findFragmentByTag("staging")?.view?.findViewById<View>(R.id.stagingGrid) != null }
            val sheet = screen.supportFragmentManager.findFragmentByTag("staging")!!.requireView()
            val grid = sheet.findViewById<RecyclerView>(R.id.stagingGrid)
            awaitResult { grid.childCount == 1 }
            grid.getChildAt(0).findViewById<View>(R.id.stagedThumbnail).performClick()
            awaitResult { screen.findViewById<ImageView>(R.id.cropImageView).drawable != null }
            assertImagePreview(screen)
            val reselect = screen.findViewById<Button>(R.id.btnGallery)
            assertEquals(screen.getString(R.string.wallpaper_reselect), reselect.text.toString())
            assertTrue(screen.findViewById<Button>(R.id.btnClearImage).isShown)
            assertTrue(button.isShown)
            reselect.performClick()
            shadowOf(screen).receiveResult(galleryRequest(screen = screen), Activity.RESULT_CANCELED, null)
        } finally {
            reopened.pause().stop().destroy()
        }
    }

    @Test fun multipleOpensGridAndTappingOneLoadsPreview() {
        val clip = ClipData.newRawUri("first", image("first", Color.RED))
        clip.addItem(ClipData.Item(image("second", Color.GREEN)))
        pick(Intent().apply { clipData = clip })
        awaitResult { activity.supportFragmentManager.findFragmentByTag("staging")?.view?.findViewById<View>(R.id.stagingGrid) != null }
        val sheet = activity.supportFragmentManager.findFragmentByTag("staging")!!.requireView()
        val grid = sheet.findViewById<RecyclerView>(R.id.stagingGrid)
        assertEquals(2, grid.adapter!!.itemCount)
        assertNoPreview()
        awaitResult { grid.getChildAt(0)?.findViewById<ImageView>(R.id.stagedThumbnail)?.drawable != null }
        assertEquals(activity.getString(R.string.staging_select, 1),
            grid.getChildAt(0).findViewById<View>(R.id.stagedThumbnail).contentDescription)
        assertEquals(activity.getString(R.string.staging_remove, 1),
            grid.getChildAt(0).findViewById<View>(R.id.removeStagedImage).contentDescription)
        grid.getChildAt(0).findViewById<ImageView>(R.id.stagedThumbnail).performClick()
        awaitResult { preview.drawable != null }
        assertImagePreview()
    }

    @Test fun mixedBatchSkipsUnreadableFilesAndDeduplicatesByContent() {
        val good = image("usable", Color.RED)
        val clip = ClipData.newRawUri("first", good)
        clip.addItem(ClipData.Item(image("same", Color.RED)))
        val broken = Uri.parse("content://test.documents/broken.png")
        shadowOf(activity.contentResolver).registerInputStreamSupplier(broken) { "invalid".byteInputStream() }
        clip.addItem(ClipData.Item(broken))
        gallery.performLongClick()
        pickFromSystem(defaultsDialog(), Intent().setData(good).apply { clipData = clip })
        awaitResult { activity.supportFragmentManager.findFragmentByTag("staging")?.view?.findViewById<View>(R.id.stagingGrid) != null }
        assertEquals(activity.getString(R.string.staging_count, 1), open.text.toString())
        assertNull(preview.drawable)
    }

    @Test fun clearAllConfirmsCountAndPreservesSourcesAndPreviewAcrossRemoval() {
        val first = image("clear-first", Color.BLUE)
        pick(Intent().setData(first))
        awaitResult { preview.drawable != null && open.isEnabled }
        val second = image("clear-second", Color.GREEN)
        val firstFile = File(activity.cacheDir, "clear-first.png")
        val secondFile = File(activity.cacheDir, "clear-second.png")
        val original = firstFile.readBytes()
        val other = secondFile.readBytes()
        val before = preview.drawable
        val clip = ClipData.newRawUri("first", first).apply { addItem(ClipData.Item(second)) }
        pick(Intent().apply { clipData = clip })
        awaitResult { activity.supportFragmentManager.findFragmentByTag("staging")?.view?.findViewById<View>(R.id.stagingGrid) != null }
        val sheet = activity.supportFragmentManager.findFragmentByTag("staging")!!.requireView()
        val grid = sheet.findViewById<RecyclerView>(R.id.stagingGrid)
        val clear = sheet.findViewById<Button>(R.id.clearStaging)
        val vm = ViewModelProvider(activity)[WallpaperStagingViewModel::class.java]
        awaitResult { grid.adapter!!.itemCount == 2 && clear.isShown && clear.isEnabled }
        val copies = vm.images.value
        assertEquals(2, copies.size)
        clear.performClick()
        val confirmation = ShadowDialog.getLatestDialog() as AlertDialog
        assertEquals(activity.getString(R.string.staging_clear_message, 2),
            confirmation.findViewById<android.widget.TextView>(android.R.id.message)!!.text)
        confirmation.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        awaitResult { !confirmation.isShowing }
        assertTrue(copies.all { it.exists() })
        assertEquals(2, grid.adapter!!.itemCount)
        clear.performClick()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        awaitResult { grid.adapter!!.itemCount == 0 && open.isEnabled && clear.visibility == View.GONE }
        assertEquals(View.VISIBLE, sheet.findViewById<View>(R.id.stagingEmpty).visibility)
        assertEquals(activity.getString(R.string.staging_count, 0), open.text.toString())
        assertTrue(copies.none { it.exists() })
        assertTrue(original.contentEquals(firstFile.readBytes()))
        assertTrue(other.contentEquals(secondFile.readBytes()))
        assertSame(before, preview.drawable)
        sheet.findViewById<View>(R.id.closeStaging).performClick()
        awaitResult { activity.supportFragmentManager.findFragmentByTag("staging") == null }
        pick(Intent().setData(first))
        awaitResult { open.isEnabled && open.text == activity.getString(R.string.staging_count, 1) }
        assertTrue(vm.images.value.single().isFile)
    }

    @Test @Config(qualifiers = "land")
    fun emptyStagingAreaHidesClearAllAndClosingKeepsPickersUsable() {
        open.performClick()
        awaitResult { activity.supportFragmentManager.findFragmentByTag("staging")?.view?.findViewById<View>(R.id.stagingGrid) != null }
        val sheet = activity.supportFragmentManager.findFragmentByTag("staging")!!.requireView()
        assertEquals(View.GONE, sheet.findViewById<View>(R.id.clearStaging).visibility)
        sheet.findViewById<View>(R.id.closeStaging).performClick()
        awaitResult { activity.supportFragmentManager.findFragmentByTag("staging") == null }
        assertTrue(open.isEnabled && gallery.isEnabled)
    }

    @Test fun removalRequiresConfirmationAndKeepsOriginalAndPreview() {
        pick(Intent().setData(image("original", Color.BLUE)))
        awaitResult { preview.drawable != null }
        val source = File(activity.cacheDir, "original.png")
        val before = source.readBytes()
        open.performClick()
        awaitResult { activity.supportFragmentManager.findFragmentByTag("staging")?.view?.findViewById<View>(R.id.stagingGrid) != null }
        val sheet = activity.supportFragmentManager.findFragmentByTag("staging")!!.requireView()
        val grid = sheet.findViewById<RecyclerView>(R.id.stagingGrid)
        awaitResult { grid.childCount > 0 }
        val remove = grid.getChildAt(0).findViewById<View>(R.id.removeStagedImage)
        remove.performClick()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, grid.adapter!!.itemCount)
        remove.performClick()
        (ShadowDialog.getLatestDialog() as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        awaitResult { grid.adapter!!.itemCount == 0 }
        assertTrue(before.contentEquals(source.readBytes()))
        assertNotNull(preview.drawable)
    }
}

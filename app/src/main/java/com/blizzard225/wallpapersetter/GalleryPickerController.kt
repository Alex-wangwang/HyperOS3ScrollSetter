package com.blizzard225.wallpapersetter

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.drawable.Drawable
import android.text.SpannableStringBuilder
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.CheckedTextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.core.text.scale
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.text.Collator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val FOSSIFY = "org.fossify.gallery"

/** 默认图库仅对本应用生效。保存包名和手动直达标记，应用升级或切换语言后重新获取入口和名称。 */
internal class GalleryPickerController(
    private val activity: AppCompatActivity,
    private val button: MaterialButton,
    private val launchSystemPicker: () -> Unit,
    private val launchGallery: (Intent) -> Unit
) : DefaultLifecycleObserver {
    private val preferences = activity.getSharedPreferences("wallpaper_gallery", Context.MODE_PRIVATE)
    private val savedPackage: String?
        get() = preferences.getString("package", null)
    private var lookup: Job? = null
    private var dialog: AlertDialog? = null
    private val galleryIcon = button.icon
    private var galleryName: String? = null
    private var hasPreview = false

    fun bind() {
        button.setOnClickListener { refreshDefault(open = true) }
        button.setOnLongClickListener {
            query { chooseGallery() }
            true
        }
        ViewCompat.replaceAccessibilityAction(button, AccessibilityActionCompat.ACTION_LONG_CLICK,
            activity.getString(R.string.gallery_chooser)) { view, _ -> view.performLongClick() }
        activity.lifecycle.addObserver(this)
    }

    override fun onResume(owner: LifecycleOwner) = refreshDefault(open = false)

    override fun onPause(owner: LifecycleOwner) {
        lookup?.cancel()
        dialog?.dismiss()
    }

    // 只处理最后一次操作，避免快速点击或切到后台后仍弹出选择框。
    private fun query(action: suspend () -> Unit) {
        if (dialog != null) return
        lookup?.cancel()
        lookup = activity.lifecycleScope.launch { action() }
    }

    private fun refreshDefault(open: Boolean) = query {
        val app = withContext(Dispatchers.IO) { findApps(savedPackage ?: FOSSIFY).firstOrNull() }
        display(app)
        if (!open || !button.isEnabled) return@query
        if (app != null) {
            if (tryOpen(app)) return@query
            // 上次手动选用的应用可能已经卸载，不再把无法确认的入口列为可用。
            if (app.unlisted) preferences.edit {
                remove("package")
                remove("direct_fossify")
            }
        }
        chooseGallery()
    }

    // 从图库返回时，异步查询名称和预览解码可能以任意顺序完成。
    fun setPreviewVisible(present: Boolean) {
        hasPreview = present
        button.icon = if (present) null else galleryIcon
        updateLabel()
    }

    private fun display(app: GalleryApp?) {
        galleryName = app?.name
        updateLabel()
    }

    private fun updateLabel() {
        button.text = if (hasPreview) {
            activity.getString(R.string.wallpaper_reselect)
        } else {
            galleryName ?: activity.getString(R.string.gallery_select)
        }
        button.stateDescription = if (hasPreview) galleryName else null
    }

    private fun remember(app: GalleryApp) {
        // 手动直达成功与当前的默认选择分开保存。换到其他图库时保留已验证的入口。
        preferences.edit {
            putString("package", app.packageName)
            if (app.unlisted) putBoolean("direct_fossify", true)
        }
        display(app)
    }

    private fun tryOpen(app: GalleryApp, error: Int = R.string.gallery_unavailable): Boolean {
        try {
            launchGallery(app.request)
            return true
        } catch (_: ActivityNotFoundException) {
            // 图库可能刚被停用或卸载。
        } catch (_: SecurityException) {
            // 系统或目标应用不允许启动此入口。
        }
        AppToasts.show(activity, activity.getString(error))
        return false
    }

    private suspend fun chooseGallery() {
        val apps = withContext(Dispatchers.IO) { findApps() }
        if (!button.isEnabled) return
        val preferred = savedPackage ?: FOSSIFY
        val selected = apps.indexOfFirst { it.packageName == preferred }
        display(apps.getOrNull(selected))
        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.gallery_chooser)
            .setPositiveButton(R.string.gallery_system_picker) { _, _ ->
                // 仅本次使用系统选择器，保留已选的默认图库。
                if (button.isEnabled) launchSystemPicker()
            }
        if (apps.isEmpty()) {
            builder.setMessage(R.string.gallery_empty)
        } else {
            builder.setSingleChoiceItems(GalleryAdapter(activity, apps), selected) { picker, index ->
                remember(apps[index])
                picker.dismiss()
            }.setNegativeButton(android.R.string.cancel, null)
        }
        // 系统可能连应用信息也不返回。仅在用户主动尝试且启动成功后才替换原选择。
        val offerDirect = apps.none { it.packageName == FOSSIFY }
        if (offerDirect) builder.setNeutralButton(R.string.gallery_try_fossify, null)
        val picker = builder.setOnDismissListener { dialog = null }.show()
        dialog = picker
        if (offerDirect) {
            picker.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                val app = directFossify()
                if (button.isEnabled && tryOpen(app, R.string.gallery_fossify_unavailable)) {
                    remember(app)
                    picker.dismiss()
                }
            }
        }
    }

    private data class GalleryApp(
        val packageName: String,
        val name: String,
        val request: Intent,
        val icon: Drawable?,
        val unlisted: Boolean = false
    )

    private fun imageRequest() = ActivityResultContracts.GetMultipleContents().createIntent(activity, "image/*")

    // 第二版真机通过的按包名请求。即使系统不返回选图 Activity，也可以直接尝试启动。
    private fun directFossify(info: ApplicationInfo? = null, withIcon: Boolean = false): GalleryApp {
        val name = info?.label()?.takeIf { it.contains("Fossify", ignoreCase = true) && it != FOSSIFY }
            ?: activity.getString(R.string.gallery_fossify)
        return GalleryApp(FOSSIFY, name, imageRequest().setPackage(FOSSIFY),
            if (withIcon) info?.iconOrNull() else null, unlisted = info == null)
    }

    // 图标或名称缺失时仍然保留可用的选图入口。
    private fun ApplicationInfo.label(): String = readResource {
        loadLabel(activity.packageManager).toString().lineSequence().first().trim().ifEmpty { packageName }
    } ?: packageName

    private fun ApplicationInfo.iconOrNull() = readResource { loadIcon(activity.packageManager) }

    private inline fun <T> readResource(load: () -> T): T? = try {
        load()
    } catch (_: Resources.NotFoundException) {
        null
    } catch (_: SecurityException) {
        null
    }

    private fun fossifyInfo() = try {
        activity.packageManager.getApplicationInfo(FOSSIFY, 0)
    } catch (_: PackageManager.NameNotFoundException) {
        null
    } catch (_: SecurityException) {
        null
    }

    // 同一个应用可能声明多个入口。优先采用支持 OPENABLE 的 GET_CONTENT，再尝试其他选图入口。
    private fun findApps(onlyPackage: String? = null): List<GalleryApp> {
        val pm = activity.packageManager
        val apps = mutableMapOf<String, GalleryApp>()
        val listing = onlyPackage == null
        val includeFossify = listing || onlyPackage == FOSSIFY
        val fossify = if (includeFossify) fossifyInfo() else null
        if (fossify != null) {
            if (fossify.enabled) apps[FOSSIFY] = directFossify(fossify, listing)
            if (onlyPackage == FOSSIFY) return apps.values.toList()
        }
        val content = imageRequest()
        val requests = listOf(
            content,
            Intent(content).apply { removeCategory(Intent.CATEGORY_OPENABLE) },
            Intent(Intent.ACTION_PICK).setType("image/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        )
        for (request in requests) {
            request.setPackage(onlyPackage)
            val matches = try {
                pm.queryIntentActivities(request, PackageManager.MATCH_DEFAULT_ONLY)
            } catch (_: SecurityException) {
                continue
            }
            for (match in matches) {
                val info = match.activityInfo ?: continue
                val pkg = info.packageName
                if (pkg == activity.packageName || pkg in apps || (onlyPackage != null && pkg != onlyPackage)) continue
                if (!info.exported || !info.enabled || !info.applicationInfo.enabled) continue
                if (info.permission != null &&
                    activity.checkSelfPermission(info.permission) != PackageManager.PERMISSION_GRANTED) continue
                val application = info.applicationInfo
                val entry = if (pkg == FOSSIFY) {
                    if (fossify != null) continue
                    directFossify(application, listing)
                } else {
                    val direct = Intent(request).setPackage(pkg).setClassName(pkg, info.name)
                    GalleryApp(pkg, application.label(), direct, if (listing) application.iconOrNull() else null)
                }
                if (!listing) return listOf(entry)
                apps[pkg] = entry
            }
        }
        if (includeFossify && fossify == null && FOSSIFY !in apps &&
            preferences.getBoolean("direct_fossify", false)) {
            apps[FOSSIFY] = directFossify()
        }
        val collator = Collator.getInstance()
        return apps.values.sortedWith(compareBy<GalleryApp, String>(collator) { it.name }.thenBy { it.packageName })
    }

    private class GalleryAdapter(context: Context, apps: List<GalleryApp>) :
        ArrayAdapter<GalleryApp>(context, R.layout.item_gallery_app, apps) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? CheckedTextView ?: LayoutInflater.from(context)
                .inflate(R.layout.item_gallery_app, parent, false) as CheckedTextView
            val app = requireNotNull(getItem(position))
            row.text = SpannableStringBuilder(app.name).apply {
                append('\n')
                scale(0.8f) { append(app.packageName) }
            }
            val side = (36 * context.resources.displayMetrics.density).toInt()
            app.icon?.setBounds(0, 0, side, side)
            row.setCompoundDrawablesRelative(app.icon, null, null, null)
            return row
        }
    }
}

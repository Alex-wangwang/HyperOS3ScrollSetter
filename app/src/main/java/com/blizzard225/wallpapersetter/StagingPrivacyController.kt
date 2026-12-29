package com.blizzard225.wallpapersetter

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.text.InputFilter
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** An unlock belongs only to this visible sheet; it is never saved in a Bundle or ViewModel. */
internal class StagingPrivacyController(
    private val fragment: Fragment,
    private val exit: () -> Unit
) {
    private val activity get() = fragment.requireActivity()
    private val store = StagingPrivacyStore(File(activity.noBackupFilesDir, "staging_privacy"))
    private var current: AlertDialog? = null
    private var cancellation: CancellationSignal? = null
    private var operation: Job? = null
    private var active = true
    private var busy = false
    private val strong = BiometricManager.Authenticators.BIOMETRIC_STRONG

    fun open(onUnlocked: () -> Unit) = io({ store.state() }) { state ->
        when {
            !state.configured -> firstUse(onUnlocked)
            state.protected -> authenticate(state.biometricEnabled, state.biometricFirst, onUnlocked)
            else -> onUnlocked()
        }
    }

    private fun firstUse(done: () -> Unit) {
        show(MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.staging_privacy_title)
            .setMessage(R.string.staging_privacy_intro)
            .setPositiveButton(R.string.staging_privacy_set_pin) { _, _ -> setupPin(done) }
            .setNegativeButton(R.string.staging_privacy_skip) { _, _ -> io({ store.skipSetup() }) { done() } }, ::leave)
    }

    private fun setupPin(done: () -> Unit) {
        pinDialog(R.string.staging_privacy_set_pin, confirm = true) { pin, dialog ->
            io({ store.setPin(pin) }, { pin.fill('\u0000') }) {
                dialog.dismiss()
                offerBiometric(done)
            }
        }
    }

    private fun offerBiometric(done: () -> Unit) {
        if (!biometricAvailable()) { done(); return }
        show(MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.staging_privacy_biometric_enable)
            .setMessage(R.string.staging_privacy_biometric_intro)
            .setPositiveButton(R.string.staging_privacy_enable) { _, _ ->
                biometric(onSuccess = { io({ store.setBiometricEnabled(true) }) { done() } }, onCancel = done)
            }
            .setNegativeButton(R.string.staging_privacy_later) { _, _ -> done() }, done)
    }

    private fun authenticate(allowBiometric: Boolean, biometricFirst: Boolean = false, done: () -> Unit) {
        if (allowBiometric && biometricFirst && biometricAvailable()) {
            biometric(onSuccess = done, onCancel = { authenticate(allowBiometric, done = done) },
                showUnavailable = false)
            return
        }
        pinDialog(R.string.staging_privacy_unlock, confirm = false, biometric = allowBiometric, onBiometric = {
            biometric(onSuccess = done, onCancel = { authenticate(allowBiometric, done = done) },
                showUnavailable = false)
        }) { pin, dialog ->
            io({
                val accepted = store.verifyPin(pin)
                accepted to store.retryAfterSeconds()
            }, { pin.fill('\u0000') }) { (accepted, delay) ->
                if (accepted) { dialog.dismiss(); done() }
                else {
                    val input = dialog.findViewById<EditText>(R.id.stagingPin)!!
                    input.text.clear()
                    input.error = if (delay > 0) activity.getString(R.string.staging_privacy_retry, delay)
                        else activity.getString(R.string.staging_privacy_wrong_pin)
                }
            }
        }
    }

    fun settings() = io({ store.state() }) { state ->
        if (!state.protected) { setupPin {} }
        else {
            val biometricLabel = if (state.biometricEnabled) R.string.staging_privacy_biometric_disable
                else R.string.staging_privacy_biometric_enable
            val actions = buildList {
                add(R.string.staging_privacy_change_pin)
                add(biometricLabel)
                if (state.biometricEnabled) add(R.string.staging_privacy_default_method)
                add(R.string.staging_privacy_disable)
            }
            val labels = actions.map(activity::getString).toTypedArray()
            show(MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.staging_privacy_title)
                .setItems(labels) { _, index ->
                    authenticate(state.biometricEnabled, state.biometricFirst) {
                        when (actions[index]) {
                            R.string.staging_privacy_change_pin -> setupPin {}
                            biometricLabel -> if (state.biometricEnabled) io({ store.setBiometricEnabled(false) }) {}
                                else if (biometricAvailable()) biometric(
                                    onSuccess = { io({ store.setBiometricEnabled(true) }) {} },
                                    onCancel = {}
                                ) else unavailable()
                            R.string.staging_privacy_default_method -> chooseDefaultMethod(state.biometricFirst)
                            R.string.staging_privacy_disable -> show(MaterialAlertDialogBuilder(activity)
                                .setTitle(R.string.staging_privacy_disable)
                                .setMessage(R.string.staging_privacy_disable_message)
                                .setNegativeButton(android.R.string.cancel, null)
                                .setPositiveButton(R.string.staging_privacy_disable) { _, _ ->
                                    io({ store.disableProtection() }) {}
                                })
                        }
                    }
                }
                .setNegativeButton(android.R.string.cancel, null))
        }
    }

    private fun chooseDefaultMethod(biometricFirst: Boolean) {
        var selected = if (biometricFirst) 0 else 1
        val options = arrayOf(
            activity.getString(R.string.staging_privacy_biometric_first),
            activity.getString(R.string.staging_privacy_password_first)
        )
        show(MaterialAlertDialogBuilder(activity)
            .setTitle(R.string.staging_privacy_default_method)
            .setSingleChoiceItems(options, selected) { _, index -> selected = index }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.effect_save) { _, _ -> io({ store.setBiometricFirst(selected == 0) }) {} })
    }

    private fun pinDialog(
        title: Int, confirm: Boolean, biometric: Boolean = false, onBiometric: () -> Unit = {},
        submit: (CharArray, AlertDialog) -> Unit
    ) {
        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, 0, padding, 0)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        fun field(id: Int, hint: Int) = EditText(activity).apply {
            this.id = id
            setHint(hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(6), InputFilter { source, start, end, _, _, _ ->
                if ((start until end).all { source[it] in '0'..'9' }) null else ""
            })
            isSaveEnabled = false
            setSingleLine(true)
            container.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
        val input = field(R.id.stagingPin, R.string.staging_privacy_pin_hint)
        val second = if (confirm) field(R.id.stagingPinConfirm, R.string.staging_privacy_confirm_hint) else null
        val builder = MaterialAlertDialogBuilder(activity)
            .setTitle(title)
            .setMessage(if (confirm) R.string.staging_privacy_pin_notice else R.string.staging_privacy_unlock_notice)
            .setView(container)
            .setNegativeButton(android.R.string.cancel) { _, _ -> leave() }
            .setPositiveButton(if (confirm) R.string.effect_save else R.string.staging_privacy_unlock, null)
        if (biometric) builder.setNeutralButton(R.string.staging_privacy_biometric) { _, _ -> onBiometric() }
        val dialog = show(builder, ::leave)
        dialog.setOnDismissListener { input.text.clear(); second?.text?.clear() }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (busy) return@setOnClickListener
            val pin = CharArray(input.length()) { input.text[it] }
            if (!StagingPrivacyStore.validPin(pin)) {
                input.error = activity.getString(R.string.staging_privacy_pin_hint)
                pin.fill('\u0000')
            } else if (second != null && (second.length() != pin.size || pin.indices.any { second.text[it] != pin[it] })) {
                second.error = activity.getString(R.string.staging_privacy_mismatch)
                pin.fill('\u0000')
            } else submit(pin, dialog)
        }
    }

    private fun biometricAvailable(): Boolean = try {
        activity.getSystemService(BiometricManager::class.java).canAuthenticate(strong) == BiometricManager.BIOMETRIC_SUCCESS
    } catch (_: RuntimeException) { false }

    private fun biometric(onSuccess: () -> Unit, onCancel: () -> Unit, showUnavailable: Boolean = true) {
        if (!biometricAvailable()) {
            if (showUnavailable) unavailable(onCancel) else onCancel()
            return
        }
        var completed = false
        val signal = CancellationSignal()
        cancellation?.cancel()
        cancellation = signal
        try {
            BiometricPrompt.Builder(activity)
                .setTitle(activity.getString(R.string.staging_privacy_unlock))
                .setSubtitle(activity.getString(R.string.staging_privacy_biometric_subtitle))
                .setAllowedAuthenticators(strong)
                .setNegativeButton(activity.getString(R.string.staging_privacy_use_pin), activity.mainExecutor) { _, _ ->
                    if (active && !completed && !signal.isCanceled) { completed = true; onCancel() }
                }
                .build().authenticate(signal, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                        if (active && !completed && !signal.isCanceled) { completed = true; onSuccess() }
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        if (active && !completed && !signal.isCanceled) { completed = true; onCancel() }
                    }
                })
        } catch (_: RuntimeException) {
            if (active && !completed && !signal.isCanceled) {
                completed = true
                if (showUnavailable) unavailable(onCancel) else onCancel()
            }
        }
    }

    private fun unavailable(done: () -> Unit = {}) {
        show(MaterialAlertDialogBuilder(activity).setTitle(R.string.staging_privacy_biometric)
            .setMessage(R.string.staging_privacy_biometric_unavailable)
            .setPositiveButton(android.R.string.ok) { _, _ -> done() }, done)
    }

    private fun show(builder: MaterialAlertDialogBuilder, onCancel: () -> Unit = {}): AlertDialog {
        current?.dismiss()
        return builder.create().also { dialog ->
            current = dialog
            dialog.setCanceledOnTouchOutside(false)
            dialog.setOnCancelListener { onCancel() }
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.show()
        }
    }

    private fun <T> io(work: () -> T, cleanup: () -> Unit = {}, done: (T) -> Unit) {
        if (!active || busy) { cleanup(); return }
        busy = true
        current?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
        current?.getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = false
        operation = fragment.viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { try { work() } finally { cleanup() } }
                busy = false
                if (active) {
                    current?.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = true
                    current?.getButton(AlertDialog.BUTTON_NEUTRAL)?.isEnabled = true
                    done(result)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                fragment.view?.visibility = View.INVISIBLE
                if (active) show(MaterialAlertDialogBuilder(activity)
                    .setTitle(R.string.staging_privacy_title)
                    .setMessage(R.string.staging_privacy_error)
                    .setPositiveButton(R.string.staging_close) { _, _ -> leave() }, ::leave)
            } finally { busy = false; cleanup() }
        }
    }

    private fun leave() {
        close()
        exit()
    }

    fun close() {
        active = false
        cancellation?.cancel()
        cancellation = null
        current?.dismiss()
        current = null
        operation?.cancel()
    }
}

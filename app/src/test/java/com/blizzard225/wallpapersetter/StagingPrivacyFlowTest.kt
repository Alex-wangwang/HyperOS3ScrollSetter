package com.blizzard225.wallpapersetter

import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.Looper
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.concurrent.Executor
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBiometricManager
import org.robolectric.shadows.ShadowDialog

@Implements(BiometricPrompt::class)
class StagingBiometricPromptShadow {
    @Implementation fun authenticate(
        signal: CancellationSignal, executor: Executor, callback: BiometricPrompt.AuthenticationCallback
    ) {
        cancellation = signal
        complete = { success -> executor.execute {
            if (success) callback.onAuthenticationSucceeded(Shadow.newInstanceOf(BiometricPrompt.AuthenticationResult::class.java))
            else callback.onAuthenticationError(BiometricPrompt.BIOMETRIC_ERROR_CANCELED, "Cancelled")
        } }
    }
    companion object {
        var complete: ((Boolean) -> Unit)? = null
        var cancellation: CancellationSignal? = null
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35, 36], shadows = [StagingBiometricPromptShadow::class])
class StagingPrivacyFlowTest {
    private val app = RuntimeEnvironment.getApplication()
    private val directory get() = File(app.noBackupFilesDir, "staging_privacy")
    private val store get() = StagingPrivacyStore(directory)
    private lateinit var controller: ActivityController<MainActivity>
    private val activity get() = controller.get()
    private val sheet get() = activity.supportFragmentManager.findFragmentByTag("staging") as? WallpaperStagingDialog
    private val grid get() = sheet?.view?.findViewById<RecyclerView>(R.id.stagingGrid)

    @Before fun prepare() {
        directory.listFiles()?.forEach { it.delete() }
        StagingBiometricPromptShadow.complete = null
        StagingBiometricPromptShadow.cancellation = null
        biometricAvailable(false)
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    }

    @After fun finish() {
        controller.pause().stop().destroy()
        directory.listFiles()?.forEach { it.delete() }
    }

    private fun biometricAvailable(available: Boolean) {
        val manager = app.getSystemService(BiometricManager::class.java)
        val shadow = Shadow.extract<ShadowBiometricManager>(manager)
        shadow.setCanAuthenticate(available)
        shadow.setAuthenticatorType(BiometricManager.Authenticators.BIOMETRIC_STRONG)
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 10_000_000_000
        do {
            shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(10)
        } while (System.nanoTime() < deadline)
        fail("Timed out waiting for privacy UI")
    }

    private fun dialog(): AlertDialog {
        await { ShadowDialog.getLatestDialog()?.isShowing == true && ShadowDialog.getLatestDialog() is AlertDialog }
        return ShadowDialog.getLatestDialog() as AlertDialog
    }

    private fun open() { activity.findViewById<View>(R.id.btnStaging).performClick() }
    private fun positive(dialog: AlertDialog = dialog()) = dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
    private fun pin(value: String, confirmation: String? = null, dialog: AlertDialog = dialog()) {
        dialog.findViewById<EditText>(R.id.stagingPin)!!.setText(value)
        confirmation?.let { dialog.findViewById<EditText>(R.id.stagingPinConfirm)!!.setText(it) }
        positive(dialog)
    }
    private fun unlocked() = await { grid != null }
    private fun locked() {
        assertNull(grid)
        val dialog = dialog()
        assertNotNull(dialog.findViewById<EditText>(R.id.stagingPin))
        assertTrue(dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        assertTrue(sheet!!.dialog!!.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
        assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
    }

    @Test fun firstUseDoesNotCreateGridAndSkipIsRemembered() {
        open()
        val first = dialog()
        assertNull(grid)
        first.getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        unlocked()
        assertEquals(StagingPrivacyStore.State(true, false, false), store.state())
        sheet!!.dismiss()
        await { sheet == null }
        open()
        unlocked()
    }

    @Test fun cancellingFirstUseDoesNotPersistAnUnprotectedChoice() {
        open()
        dialog().cancel()
        await { sheet == null }
        assertFalse(store.state().configured)
        assertEquals(0, activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE)
    }

    @Test fun pinSetupRequiresMatchingConfirmationAndPersistsBeforeShowingGrid() {
        open()
        positive()
        val setup = dialog()
        pin("135790", "135791", setup)
        assertNotNull(setup.findViewById<EditText>(R.id.stagingPinConfirm)!!.error)
        assertNull(grid)
        assertFalse(store.state().configured)
        pin("135790", "135790", setup)
        unlocked()
        assertTrue(store.state().protected)
        assertTrue(store.verifyPin("135790".toCharArray()))
    }

    @Test fun wrongPinCannotDisplayGridAndEachReopeningRequiresVerification() {
        store.setPin("135790".toCharArray())
        open()
        locked()
        val unlock = dialog()
        pin("000000", dialog = unlock)
        await { unlock.findViewById<EditText>(R.id.stagingPin)!!.error != null }
        assertNull(grid)
        pin("135790", dialog = unlock)
        unlocked()
        sheet!!.dismiss()
        await { sheet == null }
        open()
        locked()
    }

    @Test fun backgroundClosesAndCancelsVerificationAndReturnRequiresPin() {
        store.setPin("135790".toCharArray())
        open()
        pin("135790")
        unlocked()
        controller.pause().stop()
        controller.start().resume().visible()
        await { sheet == null }
        open()
        locked()
    }

    @Test fun recreationNeverRestoresAnUnlockedGrid() {
        store.setPin("135790".toCharArray())
        open()
        pin("135790")
        unlocked()
        controller.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        assertNull(grid)
        if (sheet == null) open()
        locked()
    }

    @Test fun disableRequiresFreshVerificationAndConfirmationAndKeepsConfiguredChoice() {
        store.setPin("135790".toCharArray())
        open()
        pin("135790")
        unlocked()
        sheet!!.requireView().findViewById<View>(R.id.stagingPrivacy).performClick()
        val settings = dialog()
        settings.listView.performItemClick(settings.listView.getChildAt(2), 2, 2)
        val auth = dialog()
        assertTrue(store.state().protected)
        pin("135790", dialog = auth)
        await { ShadowDialog.getLatestDialog() !== auth && ShadowDialog.getLatestDialog().isShowing }
        assertTrue(store.state().protected)
        positive()
        await { !store.state().protected }
        assertTrue(store.state().configured)
        assertNotNull(grid)
    }

    @Test fun corruptSettingsNeverShowGridOrOfferSkippingProtection() {
        directory.mkdirs()
        File(directory, "settings").writeText("broken")
        open()
        val error = dialog()
        assertNull(grid)
        assertNull(error.findViewById<EditText>(R.id.stagingPin))
        assertEquals(View.GONE, error.getButton(AlertDialog.BUTTON_NEGATIVE).visibility)
        positive(error)
        await { sheet == null }
        assertEquals("broken", File(directory, "settings").readText())
    }

    @Test fun enablingBiometricRequiresSystemSuccessAndCancellationKeepsItOff() {
        biometricAvailable(true)
        open()
        positive()
        pin("135790", "135790")
        await { store.state().protected && ShadowDialog.getLatestDialog()?.isShowing == true &&
            (ShadowDialog.getLatestDialog() as? AlertDialog)?.findViewById<EditText>(R.id.stagingPin) == null }
        positive()
        await { StagingBiometricPromptShadow.complete != null }
        assertFalse(store.state().biometricEnabled)
        StagingBiometricPromptShadow.complete!!(true)
        unlocked()
        assertTrue(store.state().biometricEnabled)
    }

    @Test fun biometricFailureReturnsToPinAndSuccessUnlocks() {
        biometricAvailable(true)
        store.setPin("135790".toCharArray())
        store.setBiometricEnabled(true)
        open()
        await { StagingBiometricPromptShadow.complete != null }
        assertNull(grid)
        assertFalse(ShadowDialog.getLatestDialog() is AlertDialog)
        StagingBiometricPromptShadow.complete!!(false)
        locked()
        val previous = StagingBiometricPromptShadow.complete
        dialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        await { StagingBiometricPromptShadow.complete !== previous }
        StagingBiometricPromptShadow.complete!!(true)
        unlocked()
    }

    @Test fun staleBiometricSuccessAfterBackgroundCannotUnlockRestoredSheet() {
        biometricAvailable(true)
        store.setPin("135790".toCharArray())
        store.setBiometricEnabled(true)
        open()
        await { StagingBiometricPromptShadow.complete != null }
        val stale = StagingBiometricPromptShadow.complete!!
        controller.pause().stop()
        assertTrue(StagingBiometricPromptShadow.cancellation!!.isCanceled)
        controller.start().resume().visible()
        stale(true)
        await { sheet == null }
        open()
        await { StagingBiometricPromptShadow.complete !== stale }
        assertNull(grid)
        StagingBiometricPromptShadow.complete!!(false)
        locked()
    }

    @Test fun preferredBiometricSuccessOpensWithoutShowingPasswordFirst() {
        biometricAvailable(true)
        store.setPin("135790".toCharArray())
        store.setBiometricEnabled(true)
        open()
        await { StagingBiometricPromptShadow.complete != null }
        assertNull(grid)
        assertFalse(ShadowDialog.getLatestDialog() is AlertDialog)
        StagingBiometricPromptShadow.complete!!(true)
        unlocked()
    }

    @Test fun passwordFirstPreferenceStillAllowsManualBiometric() {
        biometricAvailable(true)
        store.setPin("135790".toCharArray())
        store.setBiometricEnabled(true)
        store.setBiometricFirst(false)
        open()
        locked()
        assertNull(StagingBiometricPromptShadow.complete)
        dialog().getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        await { StagingBiometricPromptShadow.complete != null }
        StagingBiometricPromptShadow.complete!!(true)
        unlocked()
    }

    @Test fun unavailablePreferredBiometricFallsBackDirectlyToPin() {
        store.setPin("135790".toCharArray())
        store.setBiometricEnabled(true)
        open()
        locked()
        assertNull(StagingBiometricPromptShadow.complete)
        pin("135790")
        unlocked()
    }

    @Test fun defaultMethodSelectionIsSavedAndUsedOnNextEntry() {
        biometricAvailable(true)
        store.setPin("135790".toCharArray())
        store.setBiometricEnabled(true)
        store.setBiometricFirst(false)
        open()
        pin("135790")
        unlocked()
        sheet!!.requireView().findViewById<View>(R.id.stagingPrivacy).performClick()
        val settings = dialog()
        assertEquals(activity.getString(R.string.staging_privacy_default_method), settings.listView.adapter.getItem(2))
        settings.listView.performItemClick(settings.listView.getChildAt(2), 2, 2)
        val authentication = dialog()
        pin("135790", dialog = authentication)
        await { ShadowDialog.getLatestDialog() !== authentication && ShadowDialog.getLatestDialog().isShowing }
        val choice = dialog()
        assertEquals(1, choice.listView.checkedItemPosition)
        choice.listView.performItemClick(choice.listView.getChildAt(0), 0, 0)
        positive(choice)
        await { store.state().biometricFirst }
        sheet!!.dismiss()
        await { sheet == null }
        open()
        await { StagingBiometricPromptShadow.complete != null }
        StagingBiometricPromptShadow.complete!!(true)
        unlocked()

        sheet!!.requireView().findViewById<View>(R.id.stagingPrivacy).performClick()
        val secondSettings = dialog()
        val previous = StagingBiometricPromptShadow.complete
        secondSettings.listView.performItemClick(secondSettings.listView.getChildAt(2), 2, 2)
        await { StagingBiometricPromptShadow.complete !== previous }
        StagingBiometricPromptShadow.complete!!(true)
        await { ShadowDialog.getLatestDialog() !== secondSettings && ShadowDialog.getLatestDialog().isShowing }
        val secondChoice = dialog()
        assertEquals(0, secondChoice.listView.checkedItemPosition)
        secondChoice.listView.performItemClick(secondChoice.listView.getChildAt(1), 1, 1)
        positive(secondChoice)
        await { !store.state().biometricFirst }
        sheet!!.dismiss()
        await { sheet == null }
        open()
        locked()
    }
}

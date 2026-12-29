package com.blizzard225.wallpapersetter

import java.io.File
import java.io.IOException
import java.util.Properties
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StagingPrivacyStoreTest {
    @get:Rule val temporary = TemporaryFolder()
    private val directory get() = File(temporary.root, "privacy")
    private fun store(clock: () -> Long = { 100_000 }) = StagingPrivacyStore(directory, clock)
    private fun properties() = Properties().apply { File(directory, "settings").inputStream().use { load(it) } }

    @Test fun firstUseAndExplicitSkipPersist() {
        assertFalse(store().state().configured)
        store().skipSetup()
        assertEquals(StagingPrivacyStore.State(true, false, false), store().state())
    }

    @Test fun pinAndBiometricPreferencesPersistWithoutPlaintext() {
        store().setPin("135790".toCharArray())
        store().setBiometricEnabled(true)
        assertEquals(StagingPrivacyStore.State(true, true, true), store().state())
        assertFalse(File(directory, "settings").readText().contains("135790"))
        assertTrue(store().verifyPin("135790".toCharArray()))
        assertFalse(store().verifyPin("135791".toCharArray()))
    }

    @Test fun replacingPinUsesNewSaltAndKeepsBiometricPreference() {
        store().setPin("246801".toCharArray())
        val previous = properties()
        store().setBiometricEnabled(true)
        store().setPin("246801".toCharArray())
        assertNotEquals(previous.getProperty("salt"), properties().getProperty("salt"))
        assertNotEquals(previous.getProperty("verifier"), properties().getProperty("verifier"))
        store().setPin("123456".toCharArray())
        assertFalse(store().verifyPin("246801".toCharArray()))
        assertTrue(store().verifyPin("123456".toCharArray()))
        assertTrue(store().state().biometricEnabled)
    }

    @Test fun fiveErrorsImposePersistentDelayAndThenAllowCorrectPin() {
        var time = 100_000L
        fun fresh() = store { time }
        fresh().setPin("135790".toCharArray())
        repeat(4) { assertFalse(fresh().verifyPin("000000".toCharArray())) }
        assertEquals(0, fresh().retryAfterSeconds())
        assertFalse(fresh().verifyPin("000000".toCharArray()))
        assertEquals(30, fresh().retryAfterSeconds())
        assertFalse(fresh().verifyPin("135790".toCharArray()))
        time += 29_001
        assertEquals(1, fresh().retryAfterSeconds())
        time += 999
        assertTrue(fresh().verifyPin("135790".toCharArray()))
        assertEquals(0, fresh().retryAfterSeconds())
    }

    @Test fun successClearsAccumulatedErrors() {
        store().setPin("135790".toCharArray())
        repeat(4) { store().verifyPin("000000".toCharArray()) }
        assertTrue(store().verifyPin("135790".toCharArray()))
        assertFalse(store().verifyPin("000000".toCharArray()))
        assertEquals(0, store().retryAfterSeconds())
    }

    @Test fun disablingRemovesVerifierButPreservesConfiguredChoiceAndImages() {
        val images = File(temporary.root, "wallpaper_staging").apply { mkdirs() }
        val image = File(images, "original.img").apply { writeText("copy") }
        store().setPin("135790".toCharArray())
        store().setBiometricEnabled(true)
        store().disableProtection()
        assertEquals(StagingPrivacyStore.State(true, false, false), store().state())
        assertEquals("", properties().getProperty("verifier"))
        assertEquals("copy", image.readText())
    }

    @Test fun invalidPinsAreRejectedBeforeSaving() {
        for (pin in listOf("", "12345", "1234567", "１２３４５６", "12345a")) {
            assertThrows(IllegalArgumentException::class.java) { store().setPin(pin.toCharArray()) }
        }
        assertFalse(store().state().configured)
    }

    @Test fun cannotSkipOrEnableBiometricOverExistingProtection() {
        assertThrows(IllegalStateException::class.java) { store().setBiometricEnabled(true) }
        store().setPin("135790".toCharArray())
        assertThrows(IllegalStateException::class.java) { store().skipSetup() }
        assertTrue(store().state().protected)
    }

    @Test fun unreadableSettingsFailClosedForEveryMutation() {
        directory.mkdirs()
        File(directory, "settings").writeText("broken")
        assertThrows(IOException::class.java) { store().state() }
        assertThrows(IOException::class.java) { store().verifyPin("135790".toCharArray()) }
        assertThrows(IOException::class.java) { store().skipSetup() }
        assertThrows(IOException::class.java) { store().setPin("135790".toCharArray()) }
        assertThrows(IOException::class.java) { store().disableProtection() }
        assertEquals("broken", File(directory, "settings").readText())
    }

    @Test fun invalidVersionAndMissingVerifierFailClosed() {
        store().setPin("135790".toCharArray())
        val p = properties()
        p.setProperty("version", "2")
        File(directory, "settings").outputStream().use { p.store(it, null) }
        assertThrows(IOException::class.java) { store().state() }
        p.setProperty("version", "1")
        p.remove("verifier")
        File(directory, "settings").outputStream().use { p.store(it, null) }
        assertThrows(IOException::class.java) { store().state() }
    }

    @Test fun interruptedTemporaryWriteDoesNotReplaceSavedPreference() {
        store().skipSetup()
        File(directory, "settings-interrupted.tmp").writeText("incomplete")
        assertEquals(StagingPrivacyStore.State(true, false, false), store().state())
        store().setPin("135790".toCharArray())
        assertTrue(store().verifyPin("135790".toCharArray()))
    }

    @Test fun writeFailureIsReported() {
        directory.writeText("not a directory")
        assertThrows(IOException::class.java) { store().skipSetup() }
        assertEquals("not a directory", directory.readText())
    }

    @Test fun previousVersionWithBiometricEnabledDefaultsToBiometricFirst() {
        store().setPin("135790".toCharArray())
        store().setBiometricEnabled(true)
        val p = properties()
        p.remove("biometricFirst")
        File(directory, "settings").outputStream().use { p.store(it, null) }
        assertTrue(store().state().biometricFirst)
        assertTrue(store().verifyPin("135790".toCharArray()))
        store().setBiometricFirst(false)
        assertFalse(store().state().biometricFirst)
    }

    @Test fun explicitPreferenceSurvivesPinChangeAndRepeatedBiometricEnable() {
        store().setPin("135790".toCharArray())
        store().setBiometricEnabled(true)
        assertTrue(store().state().biometricFirst)
        store().setBiometricFirst(false)
        store().setPin("246801".toCharArray())
        store().setBiometricEnabled(true)
        assertEquals(StagingPrivacyStore.State(true, true, true, false), store().state())
        assertTrue(store().verifyPin("246801".toCharArray()))
    }

    @Test fun disablingBiometricResetsDefaultAndReenablingStartsWithBiometric() {
        store().setPin("135790".toCharArray())
        store().setBiometricEnabled(true)
        store().setBiometricEnabled(false)
        assertEquals(StagingPrivacyStore.State(true, true, false, false), store().state())
        assertThrows(IllegalStateException::class.java) { store().setBiometricFirst(true) }
        store().setBiometricEnabled(true)
        assertTrue(store().state().biometricFirst)
        store().disableProtection()
        assertFalse(store().state().biometricFirst)
    }

    @Test fun invalidPreferenceFailsClosed() {
        store().setPin("135790".toCharArray())
        val p = properties()
        p.setProperty("biometricFirst", "true")
        File(directory, "settings").outputStream().use { p.store(it, null) }
        assertThrows(IOException::class.java) { store().state() }
        p.setProperty("biometricFirst", "unknown")
        File(directory, "settings").outputStream().use { p.store(it, null) }
        assertThrows(IOException::class.java) { store().state() }
    }
}

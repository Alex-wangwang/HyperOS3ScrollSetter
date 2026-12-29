package com.blizzard225.wallpapersetter

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.Properties
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** Only the verifier and preferences live here. Staged images are never changed by this store. */
internal class StagingPrivacyStore(
    private val directory: File,
    private val now: () -> Long = System::currentTimeMillis
) {
    data class State(
        val configured: Boolean, val protected: Boolean, val biometricEnabled: Boolean,
        val biometricFirst: Boolean = biometricEnabled
    )
    private data class Record(
        val enabled: Boolean = false, val biometric: Boolean = false,
        val salt: ByteArray = byteArrayOf(), val verifier: ByteArray = byteArrayOf(),
        val failures: Int = 0, val blockedUntil: Long = 0, val biometricFirst: Boolean = false
    )
    private val settings = File(directory, "settings")

    fun state(): State = synchronized(access) {
        val record = read() ?: return State(false, false, false)
        return State(true, record.enabled, record.biometric, record.biometricFirst)
    }

    fun skipSetup() = synchronized(access) {
        check(read()?.enabled != true)
        write(Record())
    }

    fun setPin(pin: CharArray) = synchronized(access) {
        require(validPin(pin))
        val previous = read()
        val salt = ByteArray(32).also { SecureRandom().nextBytes(it) }
        write(Record(true, previous?.biometric == true, salt, derive(pin, salt),
            biometricFirst = previous?.biometricFirst == true))
    }

    fun verifyPin(pin: CharArray): Boolean = synchronized(access) {
        val record = read() ?: return false
        if (!record.enabled || retryAfterSeconds() > 0) return false
        val actual = if (validPin(pin)) derive(pin, record.salt) else byteArrayOf()
        val matches = MessageDigest.isEqual(record.verifier, actual)
        actual.fill(0)
        if (matches) write(record.copy(failures = 0, blockedUntil = 0))
        else {
            val failures = record.failures + 1
            write(record.copy(
                failures = if (failures >= 5) 0 else failures,
                blockedUntil = if (failures >= 5) now() + 30_000 else 0
            ))
        }
        return matches
    }

    fun retryAfterSeconds(): Int = synchronized(access) {
        val record = read() ?: return 0
        val remaining = record.blockedUntil - now()
        // A clock adjustment cannot remove a pending delay or cause an unbounded one.
        if (remaining > 30_000) {
            write(record.copy(blockedUntil = now() + 30_000))
            return 30
        }
        return ((remaining.coerceAtLeast(0) + 999) / 1000).toInt()
    }

    fun setBiometricEnabled(enabled: Boolean) = synchronized(access) {
        val record = read() ?: throw IllegalStateException("PIN required")
        check(record.enabled)
        write(record.copy(biometric = enabled, biometricFirst = enabled && (!record.biometric || record.biometricFirst)))
    }

    fun setBiometricFirst(first: Boolean) = synchronized(access) {
        val record = read() ?: throw IllegalStateException("PIN required")
        check(record.enabled && (!first || record.biometric))
        write(record.copy(biometricFirst = first))
    }

    fun disableProtection() = synchronized(access) {
        check(read()?.enabled == true)
        write(Record())
    }

    private fun read(): Record? {
        if (!settings.exists()) return null
        try {
            if (!settings.isFile || settings.length() !in 1..4096) throw IOException("Invalid privacy settings")
            val p = Properties().apply { settings.inputStream().use { load(it) } }
            check(p.getProperty("version") == "1")
            val enabled = p.getProperty("enabled").toBooleanStrict()
            val biometric = p.getProperty("biometric").toBooleanStrict()
            // local.1 did not store a preference. Existing biometric users now start there.
            val biometricFirst = p.getProperty("biometricFirst")?.toBooleanStrict() ?: biometric
            check(biometric || !biometricFirst)
            val salt = Base64.getDecoder().decode(p.getProperty("salt"))
            val verifier = Base64.getDecoder().decode(p.getProperty("verifier"))
            val failures = p.getProperty("failures").toInt()
            val blocked = p.getProperty("blockedUntil").toLong()
            check(failures in 0..4 && blocked >= 0)
            if (enabled) check(salt.size == 32 && verifier.size == 32)
            else check(!biometric && salt.isEmpty() && verifier.isEmpty() && failures == 0 && blocked == 0L)
            return Record(enabled, biometric, salt, verifier, failures, blocked, biometricFirst)
        } catch (e: Exception) {
            throw IOException("Cannot read privacy settings", e)
        }
    }

    private fun write(record: Record) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create privacy directory")
        val p = Properties().apply {
            setProperty("version", "1")
            setProperty("enabled", record.enabled.toString())
            setProperty("biometric", record.biometric.toString())
            setProperty("biometricFirst", record.biometricFirst.toString())
            setProperty("salt", Base64.getEncoder().encodeToString(record.salt))
            setProperty("verifier", Base64.getEncoder().encodeToString(record.verifier))
            setProperty("failures", record.failures.toString())
            setProperty("blockedUntil", record.blockedUntil.toString())
        }
        val pending = File.createTempFile("settings-", ".tmp", directory)
        try {
            pending.outputStream().use { p.store(it, null); it.fd.sync() }
            Files.move(pending.toPath(), settings.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            pending.delete()
        }
    }

    private fun derive(pin: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin, salt, 210_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
    }

    companion object {
        private val access = Any()
        fun validPin(pin: CharArray) = pin.size == 6 && pin.all { it in '0'..'9' }
    }
}

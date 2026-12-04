/*
 * Copyright (C) 2024-2026 Focus by Rj. All rights reserved.
 *
 * This software is proprietary and confidential. Unauthorized copying,
 * distribution, or modification is strictly prohibited.
 */

package com.focusbyrj.app.data.note

import kotlinx.coroutines.flow.asStateFlow
import android.content.Context
import androidx.room.withTransaction
import android.util.Base64
import android.util.Log
import com.focusbyrj.app.util.backup.SnapshotCryptoEngine
import com.focusbyrj.app.util.crypto.Argon2idKdf
import com.focusbyrj.app.util.crypto.VaultPayloadEncryptor
import com.focusbyrj.app.util.sync.VaultCryptoEngine
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Arrays
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/** PIN-derived KEK wraps a stable VDK. Only a domain-separated one-way verifier is retained.
 * Recovery and separately authorized unattended backups can also recover the VDK.
 * A locked UI cannot defend against a fully compromised OS or running app process.
 */
object ArchiveVaultSecurity {

    private const val TAG = "ArchiveVaultSecurity"
    const val PREFS_NAME = "focus_notes_archive_vault_security"
    const val KEY_STATUS = "vault_status" // "not_configured", "enabled", "disabled"
    private const val KEY_SALT = "enc_salt"
    private const val KEY_HASH = "pin_verifier_v2"
    private const val KEY_IV = "enc_iv"
    private const val KEY_KDF_TYPE = "kdf_type"
    private const val CURRENT_KDF = "argon2id-verifier-v2"
    private const val KEY_FAILED_ATTEMPTS = "failed_attempts_count"
    private const val KEY_LOCKOUT_UNTIL = "lockout_until_epoch_ms"
    private const val KEY_LOCKOUT_ELAPSED = "lockout_until_elapsed_ms"
    private const val KEY_LOCKOUT_BOOT = "lockout_boot_count"
    private const val KEY_RECOVERY_CIPHERTEXT = "rec_ciphertext"
    private const val KEY_RECOVERY_IV = "rec_iv"
    private const val KEY_RECOVERY_SALT = "rec_salt"
    private const val KEY_RECOVERY_ENABLED = "rec_enabled"
    private const val KEY_RECOVERY_PHRASE_CIPHERTEXT = "rec_phrase_ciphertext"
    private const val KEY_RECOVERY_PHRASE_IV = "rec_phrase_iv"
    const val KEY_RECOVERY_BACKED_UP = "rec_phrase_backed_up"

    // Stable Vault Data Key (VDK) envelope constants (Work Package 4)
    const val KEY_WRAPPED_VAULT_DATA_KEY = "vdk_wrapped"
    const val KEY_WRAPPED_VAULT_DATA_KEY_IV = "vdk_iv"
    const val KEY_VAULT_DATA_KEY_VERSION = "vdk_version"

    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH = 128
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTE_LENGTH = 16

    /**
     * Wraps a 256-bit Vault Data Key (VDK) using a Key Encryption Key (KEK) via AES-256-GCM.
     */
    fun wrapVaultDataKey(vdk: ByteArray, kek: ByteArray): Pair<ByteArray, ByteArray> {
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(kek, "AES"), GCMParameterSpec(GCM_TAG_LENGTH, iv))
        val wrapped = cipher.doFinal(vdk)
        return Pair(wrapped, iv)
    }

    /**
     * Unwraps a 256-bit Vault Data Key (VDK) using a Key Encryption Key (KEK) via AES-256-GCM.
     */
    fun unwrapVaultDataKey(wrappedVdk: ByteArray, iv: ByteArray, kek: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(kek, "AES"), GCMParameterSpec(GCM_TAG_LENGTH, iv))
        return cipher.doFinal(wrappedVdk)
    }

    /** Seal new archives and recover legacy metadata before publishing the authenticated key. */
    private fun sealArchivedNotes(
        context: Context, vdk: ByteArray, expectedGeneration: Long? = null, stillActive: () -> Boolean = { true }
    ) {
        fun checkCurrent() {
            check((expectedGeneration == null || authenticationGeneration.get() == expectedGeneration) && stillActive()) {
                "Vault verification was invalidated before sealing finished."
            }
        }
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO + com.focusbyrj.app.util.backup.MaintenanceGate.inheritedContext()) {
            val db = NoteDatabase.getInstance(context)
            db.withTransaction {
                checkCurrent()
                db.noteDao().getArchivedNotesSync().forEach { note ->
                    if (!VaultPayloadEncryptor.isVaultEncrypted(note)) {
                        db.noteDao().updateNote(VaultPayloadEncryptor.encryptNotePayload(note, vdk))
                    } else if (note.legacyArticleMetadata != null) {
                        val decoded = VaultPayloadEncryptor.tryDecryptNotePayload(note, vdk)
                        check(decoded is VaultPayloadEncryptor.DecryptionResult.Success) { "Could not recover legacy article metadata." }
                        db.noteDao().updateNote(VaultPayloadEncryptor.encryptNotePayload(decoded.note, vdk))
                    }
                }
                checkCurrent()
            }
        }
    }

    /** A verifier can authenticate a derived KEK but cannot unwrap the VDK. */
    internal fun pinVerifier(kek: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run {
        update("Ayva PIN verifier v2\u0000".toByteArray(Charsets.UTF_8)); digest(kek)
    }

    // Ephemeral in-memory Vault Sub-Key cache while vault is unlocked
    @Volatile
    private var ephemeralVaultSubKey: ByteArray? = null
    private val authenticationGeneration = java.util.concurrent.atomic.AtomicLong()
    private val credentialOperations = Any()
    private val keyAvailableState = kotlinx.coroutines.flow.MutableStateFlow(false)
    val keyAvailable = keyAvailableState.asStateFlow()

    internal const val MEDIA_RETURN_TIMEOUT_MS = 120_000L
    private class MediaReturn(val context: Context, val nonce: String, val noteId: Long, val epoch: Long,
                              val binding: String, val started: Long, val key: ByteArray) {
        var rowHash: String? = null
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var receiver: android.content.BroadcastReceiver? = null
        var expiry: Runnable? = null
    }
    private var mediaReturn: MediaReturn? = null

    /** One process-local operation, never saved. Normal locks revoke it; background locks keep its deadline. */
    @Synchronized
    internal fun beginMediaReturn(context: Context, nonce: String, noteId: Long, epoch: Long) {
        clearMediaReturn()
        val key = checkNotNull(ephemeralVaultSubKey).copyOf()
        try {
            val app = context.applicationContext
            val lease = MediaReturn(app, nonce, noteId, epoch, archiveWriteBinding(app), android.os.SystemClock.elapsedRealtime(), key)
            mediaReturn = lease
            val receiver = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context, intent: android.content.Intent) { lockVault() }
            }
            val filter = android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF)
            if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            // SCREEN_OFF is a protected system broadcast; other apps cannot send it on older Android versions.
            else app.registerReceiver(receiver, filter)
            lease.receiver = receiver
            lease.expiry = Runnable { synchronized(this) { if (mediaReturn === lease) clearMediaReturn() } }
            check(lease.handler.postDelayed(checkNotNull(lease.expiry), MEDIA_RETURN_TIMEOUT_MS)) { "Media return timer unavailable" }
        } catch (error: Exception) { clearMediaReturn(); key.fill(0); throw error }
    }

    @Synchronized
    internal fun bindMediaReturn(nonce: String, rowHash: String) {
        mediaReturn?.takeIf { it.nonce == nonce }?.rowHash = rowHash
    }

    @Synchronized
    internal fun cancelMediaReturn(nonce: String? = null) {
        if (nonce == null || mediaReturn?.nonce == nonce) clearMediaReturn()
    }

    private fun clearMediaReturn() {
        val lease = mediaReturn ?: return
        mediaReturn = null
        lease.key.fill(0)
        lease.expiry?.let(lease.handler::removeCallbacks)
        lease.receiver?.let { runCatching { lease.context.unregisterReceiver(it) } }
    }

    private fun screenAllowsMediaReturn(context: Context): Boolean {
        val power = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager ?: return false
        val keyguard = context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager ?: return false
        return power.isInteractive && !keyguard.isDeviceLocked && !keyguard.isKeyguardLocked
    }

    @Synchronized
    internal fun consumeMediaReturn(context: Context, nonce: String, noteId: Long, epoch: Long, rowHash: String): Boolean {
        val lease = mediaReturn ?: return false
        try {
            if (lease.nonce != nonce || lease.noteId != noteId || lease.epoch != epoch || lease.rowHash != rowHash ||
                NotesStorageVersion.current() != epoch ||
                android.os.SystemClock.elapsedRealtime() - lease.started !in 0 until MEDIA_RETURN_TIMEOUT_MS ||
                !screenAllowsMediaReturn(context) || archiveWriteBinding(context) != lease.binding) return false
            ephemeralVaultSubKey?.fill(0)
            ephemeralVaultSubKey = lease.key.copyOf()
            keyAvailableState.value = true
            return true
        } catch (_: Exception) { return false }
        finally { clearMediaReturn() }
    }

    @Synchronized
    fun lockForBackground() {
        authenticationGeneration.incrementAndGet()
        ephemeralVaultSubKey?.fill(0)
        ephemeralVaultSubKey = null
        keyAvailableState.value = false
        val lease = mediaReturn
        if (lease != null && (android.os.SystemClock.elapsedRealtime() - lease.started !in 0 until MEDIA_RETURN_TIMEOUT_MS ||
                    !screenAllowsMediaReturn(lease.context))) clearMediaReturn()
    }

    // Monotonic clock lockout timestamp (immune to device clock manipulation)
    @Volatile
    private var inMemoryLockoutElapsed: Long = 0L

    /** Public write capabilities must be invalidated by any change to authentication metadata.
     * SharedPreferences.all is one atomic snapshot; no vault/file lock inversion is introduced. */
    internal fun archiveWriteBinding(context: Context): String {
        val values = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).all
        check(values[KEY_STATUS] == "enabled" && values[KEY_KDF_TYPE] == CURRENT_KDF && values[KEY_VAULT_DATA_KEY_VERSION] == 1) {
            "Vault credentials need attention. Unlock the vault before enabling PIN-free archiving."
        }
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("RUN/archive-write-binding/v1\u0000".toByteArray(Charsets.UTF_8))
        for (name in listOf(KEY_SALT, KEY_HASH, KEY_KDF_TYPE, KEY_WRAPPED_VAULT_DATA_KEY, KEY_WRAPPED_VAULT_DATA_KEY_IV)) {
            val value = values[name] as? String ?: error("Vault credentials are incomplete; existing data was kept.")
            require(value.isNotEmpty() && value.length <= 8192)
            val bytes = value.toByteArray(Charsets.UTF_8)
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        return Base64.encodeToString(digest.digest(), Base64.NO_WRAP)
    }

    /**
     * Retrieves the active in-memory Vault Sub-Key if vault is unlocked, or null if locked.
     * Returns a defensive copy to prevent external callers zeroing the master subkey in-place.
     */
    @Synchronized
    fun getActiveVaultSubKey(): ByteArray? = ephemeralVaultSubKey?.copyOf()

    private fun publishKey(key: ByteArray) {
        ephemeralVaultSubKey?.fill(0)
        ephemeralVaultSubKey = key.copyOf()
        keyAvailableState.value = true
    }

    /**
     * Locks the vault and completely wipes the in-memory sub-key bytes.
     */
    @Synchronized
    fun lockVault() {
        authenticationGeneration.incrementAndGet()
        clearMediaReturn()
        ephemeralVaultSubKey?.let { Arrays.fill(it, 0.toByte()) }
        ephemeralVaultSubKey = null
        keyAvailableState.value = false
    }

    enum class VaultStatus {
        NOT_CONFIGURED,
        ENABLED,
        DISABLED
    }

    sealed class VerifyResult {
        object Success : VerifyResult()
        data class Incorrect(val remainingAttempts: Int) : VerifyResult()
        data class LockedOut(val remainingSeconds: Long) : VerifyResult()
        data class Error(val message: String) : VerifyResult()
    }

    /**
     * Checks current vault configuration status.
     */
    fun getVaultStatus(context: Context): VaultStatus {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return when (prefs.getString(KEY_STATUS, "not_configured")) {
            "enabled" -> VaultStatus.ENABLED
            "disabled" -> VaultStatus.DISABLED
            else -> VaultStatus.NOT_CONFIGURED
        }
    }

    internal fun isEnabledForSnapshot(context: Context, recordedStatus: String): Boolean =
        getVaultStatus(context) == VaultStatus.ENABLED || recordedStatus == VaultStatus.ENABLED.name

    fun isVaultLocked(context: Context): Boolean {
        return getVaultStatus(context) == VaultStatus.ENABLED && ephemeralVaultSubKey == null
    }

    /**
     * Returns the current version of the Vault Data Key (VDK), or 0 if legacy/unconfigured.
     */
    fun getVaultDataKeyVersion(context: Context): Int {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(KEY_VAULT_DATA_KEY_VERSION, 0)
    }

    /**
     * Checks whether BIP-39 mnemonic phrase emergency recovery is configured for this vault.
     */
    fun isRecoveryConfigured(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_RECOVERY_ENABLED, false) &&
                prefs.getString(KEY_RECOVERY_CIPHERTEXT, null) != null &&
                prefs.getString(KEY_RECOVERY_SALT, null) != null &&
                prefs.getString(KEY_RECOVERY_IV, null) != null
    }

    /**
     * Configures a new 6-digit passcode for the Archive Secret Vault using Argon2id.
     * Optionally creates an encrypted recovery envelope derived from a 12-word BIP-39 emergency phrase.
     */
    /**
     * Configures a new 6-digit passcode for the Archive Secret Vault using Argon2id.
     * Optionally creates an encrypted recovery envelope derived from a 12-word BIP-39 emergency phrase.
     * Persists the recovery phrase encrypted with AES-256-GCM under the vault subkey for Zero-Knowledge recovery & export.
     */
    fun setPasscode(
        context: Context,
        pin: String,
        mnemonicWords: List<String>? = null,
        isPhraseBackedUp: Boolean = true
    ): Boolean {
        if (pin.length != 6 || !pin.all { it.isDigit() }) return false
        return changeVaultProtection(context) { setPasscodeDuringMaintenance(context, pin, mnemonicWords, isPhraseBackedUp) }
    }

    internal fun setPasscodeDuringMaintenance(
        context: Context, pin: String, mnemonicWords: List<String>? = null, isPhraseBackedUp: Boolean = true
    ): Boolean = synchronized(credentialOperations) {
        val operationGeneration = synchronized(this) {
            clearMediaReturn()
            authenticationGeneration.incrementAndGet()
        }
        if (pin.length != 6 || !pin.all { it.isDigit() }) {
            Log.e(TAG, "Invalid PIN format: must be exactly 6 digits")
            return false
        }

        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val secureRandom = SecureRandom()
        val salt = ByteArray(SALT_BYTE_LENGTH)
        secureRandom.nextBytes(salt)

        val status = getVaultStatus(context)
        val oldSubKey = getActiveVaultSubKey()
        if (status == VaultStatus.ENABLED && oldSubKey == null) {
            Log.e(TAG, "Cannot change passcode: vault is currently locked. Old subkey required to re-encrypt data.")
            return false
        }
        val isChangingPasscode = (status == VaultStatus.ENABLED && oldSubKey != null)

        val pinChars = pin.toCharArray()
        var derivedHash: ByteArray? = null
        var vaultDataKey: ByteArray? = null
        try {
            // Use real Argon2id as primary KDF for the Key Encryption Key (KEK)
            derivedHash = deriveArgon2idHash(pinChars, salt)

            if (isChangingPasscode && (prefs.getString(KEY_KDF_TYPE, null) != CURRENT_KDF || !prefs.contains(KEY_WRAPPED_VAULT_DATA_KEY))) {
                throw SecurityException("Unsupported development vault format; credentials and data retained")
            }
            val hasExistingVdk = isChangingPasscode
            vaultDataKey = if (hasExistingVdk) {
                // WP4: Stable VDK already in place! ZERO note rewrites required!
                // oldSubKey IS the stable VDK.
                oldSubKey!!.copyOf()
            } else {
                // Brand-new vault: generate a fresh 256-bit VDK
                ByteArray(32).also { SecureRandom().nextBytes(it) }
            }

            val finalVdk = vaultDataKey ?: return false

            // Wrap stable VDK with new PIN KEK (derivedHash)
            val (wrappedVdk, vdkIv) = wrapVaultDataKey(finalVdk, derivedHash)

            val verifier = pinVerifier(derivedHash)

            // Check if there is an existing recovery phrase when changing passcode
            val existingWords = if (isChangingPasscode) {
                getStoredRecoveryPhraseInternal(prefs, oldSubKey)
            } else null

            val effectiveWords = mnemonicWords ?: existingWords

            check(!isChangingPasscode || !prefs.getBoolean(KEY_RECOVERY_ENABLED, false) || effectiveWords != null) {
                "Recovery credentials could not be authenticated; PIN was not changed"
            }
            require(effectiveWords == null || effectiveWords.size == 12) { "Invalid recovery phrase" }
            val recoveryEnvelope = effectiveWords?.let { VaultCryptoEngine.createRecoveryEnvelope(finalVdk, it) }
            val encryptedPhrase = effectiveWords?.let { encryptRecoveryPhrase(it, finalVdk) }

            val editor = prefs.edit()
                .putString(KEY_STATUS, "enabled")
                .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString(KEY_HASH, Base64.encodeToString(SnapshotCryptoEngine.encryptSnapshot(verifier), Base64.NO_WRAP))
                .remove(KEY_IV)
                .remove("enc_hash")
                .putString(KEY_KDF_TYPE, CURRENT_KDF)
                .putString(KEY_WRAPPED_VAULT_DATA_KEY, Base64.encodeToString(SnapshotCryptoEngine.encryptSnapshot(wrappedVdk), Base64.NO_WRAP))
                .putString(KEY_WRAPPED_VAULT_DATA_KEY_IV, Base64.encodeToString(vdkIv, Base64.NO_WRAP))
                .putInt(KEY_VAULT_DATA_KEY_VERSION, 1)
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL, 0L)

            if (recoveryEnvelope != null && encryptedPhrase != null) {
                val backedUpStatus = if (mnemonicWords != null) isPhraseBackedUp else prefs.getBoolean(KEY_RECOVERY_BACKED_UP, false)
                editor.putBoolean(KEY_RECOVERY_ENABLED, true)
                    .putString(KEY_RECOVERY_CIPHERTEXT, Base64.encodeToString(recoveryEnvelope.first, Base64.NO_WRAP))
                    .putString(KEY_RECOVERY_IV, Base64.encodeToString(recoveryEnvelope.second, Base64.NO_WRAP))
                    .putString(KEY_RECOVERY_SALT, Base64.encodeToString(recoveryEnvelope.third, Base64.NO_WRAP))
                    .putString(KEY_RECOVERY_PHRASE_CIPHERTEXT, Base64.encodeToString(encryptedPhrase.first, Base64.NO_WRAP))
                    .putString(KEY_RECOVERY_PHRASE_IV, Base64.encodeToString(encryptedPhrase.second, Base64.NO_WRAP))
                    .putBoolean(KEY_RECOVERY_BACKED_UP, backedUpStatus)
            } else if (isChangingPasscode) {
                // Changing passcode without any mnemonic invalidates previous recovery envelope to prevent desync
                editor.putBoolean(KEY_RECOVERY_ENABLED, false)
                    .remove(KEY_RECOVERY_CIPHERTEXT)
                    .remove(KEY_RECOVERY_IV)
                    .remove(KEY_RECOVERY_SALT)
                    .remove(KEY_RECOVERY_PHRASE_CIPHERTEXT)
                    .remove(KEY_RECOVERY_PHRASE_IV)
                    .remove(KEY_RECOVERY_BACKED_UP)
            }

            check(com.focusbyrj.app.util.backup.MaintenanceGate.requiresDurableCommit)
            if (!hasExistingVdk) sealArchivedNotes(appContext, finalVdk, operationGeneration)
            return synchronized(this) {
                if (authenticationGeneration.get() != operationGeneration) return false
                editor.commit().also { saved -> if (saved) publishKey(finalVdk) }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to set vault passcode", e)
            if (status != VaultStatus.ENABLED) lockVault()
            return false
        } finally {
            Arrays.fill(pinChars, '0')
            derivedHash?.let { Arrays.fill(it, 0.toByte()) }
            oldSubKey?.let { Arrays.fill(it, 0.toByte()) }
            vaultDataKey?.let { Arrays.fill(it, 0.toByte()) }
        }
    }

    /**
     * Verifies the 6-digit PIN using the current Argon2id verifier and authenticated VDK envelope.
     * Protected by progressive brute-force rate-limiting and timing-attack-resistant comparison.
     */
    fun verifyPasscode(context: Context, inputPin: String): VerifyResult =
        verifyPasscode(context, inputPin, authenticationGeneration.get())

    suspend fun verifyPasscodeAsync(context: Context, inputPin: String): VerifyResult {
        val expected = authenticationGeneration.get()
        val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        return try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                verifyPasscode(context, inputPin, expected) { job?.isActive != false }
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            synchronized(this) {
                if (authenticationGeneration.get() == expected) lockVault()
            }
            throw error
        }
    }

    private fun verifyPasscode(
        context: Context,
        inputPin: String,
        expected: Long,
        stillActive: () -> Boolean = { true }
    ): VerifyResult = synchronized(credentialOperations) {
        fun checkCurrent() {
            check(authenticationGeneration.get() == expected && stillActive()) { "Vault verification was canceled." }
        }
        synchronized(this) {
            if (authenticationGeneration.get() != expected || !stillActive())
                return VerifyResult.Error("Vault verification was canceled.")
            clearMediaReturn()
        }
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val remainingLockout = getRemainingLockoutSeconds(appContext)
        if (remainingLockout > 0L) return VerifyResult.LockedOut(remainingLockout)

        // 2. Validate input format
        if (inputPin.length != 6 || !inputPin.all { it.isDigit() }) {
            // Accurately report remaining attempts based on actual failed attempts, not hardcoded 5
            val currentAttempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0)
            return VerifyResult.Incorrect(remainingAttempts = maxOf(0, 5 - currentAttempts))
        }

        if (prefs.getString(KEY_KDF_TYPE, null) != CURRENT_KDF) {
            return VerifyResult.Error("Unsupported development vault format. Existing data has been retained.")
        }
        val pinChars = inputPin.toCharArray()
        var computedHash: ByteArray? = null
        var expectedHash: ByteArray? = null
        var activeVdk: ByteArray? = null
        try {
            val salt = Base64.decode(requireNotNull(prefs.getString(KEY_SALT, null)), Base64.NO_WRAP)
            expectedHash = SnapshotCryptoEngine.decryptSnapshot(Base64.decode(requireNotNull(prefs.getString(KEY_HASH, null)), Base64.NO_WRAP))
            require(salt.size == SALT_BYTE_LENGTH && expectedHash.size == 32)
            computedHash = deriveArgon2idHash(pinChars, salt)
            val actualVerifier = pinVerifier(computedHash)
            val matches = try { MessageDigest.isEqual(actualVerifier, expectedHash) } finally { actualVerifier.fill(0) }
            if (matches) {
                val wrapped = SnapshotCryptoEngine.decryptSnapshot(Base64.decode(requireNotNull(prefs.getString(KEY_WRAPPED_VAULT_DATA_KEY, null)), Base64.NO_WRAP))
                val iv = Base64.decode(requireNotNull(prefs.getString(KEY_WRAPPED_VAULT_DATA_KEY_IV, null)), Base64.NO_WRAP)
                require(iv.size == 12 && wrapped.size == 48)
                activeVdk = unwrapVaultDataKey(wrapped, iv, computedHash)
                require(activeVdk.size == 32)
                checkCurrent()
                sealArchivedNotes(appContext, activeVdk, expected, stillActive)
                synchronized(this) {
                    checkCurrent()
                    check(prefs.edit().putInt(KEY_FAILED_ATTEMPTS, 0).putLong(KEY_LOCKOUT_UNTIL, 0L).commit())
                    publishKey(activeVdk)
                    inMemoryLockoutElapsed = 0L
                }
                return VerifyResult.Success
            } else {
                // Failure: update attempt counters and escalate lockout
                val currentAttempts = prefs.getInt(KEY_FAILED_ATTEMPTS, 0) + 1
                val editor = prefs.edit().putInt(KEY_FAILED_ATTEMPTS, currentAttempts)

                val lockoutDurationSec = when {
                    currentAttempts >= 10 -> 300L
                    currentAttempts in 6..9 -> 60L
                    currentAttempts == 5 -> 30L
                    else -> 0L
                }

                return if (lockoutDurationSec > 0L) {
                    val durationMs = lockoutDurationSec * 1000L
                    inMemoryLockoutElapsed = android.os.SystemClock.elapsedRealtime() + durationMs
                    check(editor.putLong(KEY_LOCKOUT_UNTIL, System.currentTimeMillis() + durationMs)
                        .putLong(KEY_LOCKOUT_ELAPSED, inMemoryLockoutElapsed)
                        .putInt(KEY_LOCKOUT_BOOT, lockoutBootCount(appContext)).commit())
                    VerifyResult.LockedOut(lockoutDurationSec)
                } else {
                    check(editor.commit())
                    // clamp to 0 to prevent negative "remaining attempts" display
                    VerifyResult.Incorrect(remainingAttempts = maxOf(0, 5 - currentAttempts))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error verifying passcode", e)
            return VerifyResult.Error("Verification error occurred. Please try again.")
        } finally {
            Arrays.fill(pinChars, '0')
            computedHash?.let { Arrays.fill(it, 0.toByte()) }
            expectedHash?.let { Arrays.fill(it, 0.toByte()) }
            activeVdk?.fill(0)
        }
    }

    /**
     * Gets the remaining lockout time in seconds, or 0 if not locked out.
     */
    fun getRemainingLockoutSeconds(context: Context): Long {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val elapsed = android.os.SystemClock.elapsedRealtime()
        val wallDeadline = prefs.getLong(KEY_LOCKOUT_UNTIL, 0L)
        val durableRemaining = when {
            wallDeadline <= 0L -> 0L
            prefs.getInt(KEY_LOCKOUT_BOOT, -1) == lockoutBootCount(app) ->
                prefs.getLong(KEY_LOCKOUT_ELAPSED, 0L) - elapsed
            // Legacy and previous-boot deadlines have only a wall-clock reference.
            else -> wallDeadline - System.currentTimeMillis()
        }
        val remainingMs = maxOf(inMemoryLockoutElapsed - elapsed, durableRemaining).coerceIn(0L, 300_000L)
        return (remainingMs + 999L) / 1000L
    }

    private fun lockoutBootCount(context: Context): Int = android.provider.Settings.Global.getInt(
        context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, 0
    )

    private fun changeVaultProtection(context: Context, change: () -> Boolean): Boolean =
        kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO) {
            com.focusbyrj.app.util.backup.RestoreJournal.mutate(context, vaultChange = true) {
                com.focusbyrj.app.util.backup.DataSafetyManager.duringSnapshotPinChange {
                    if (change()) Result.success(true)
                    else Result.failure(IllegalStateException("Vault protection change did not finish"))
                }
            }.getOrDefault(false)
        }

    /**
     * Disables the passcode protection for the Archive Secret Vault.
     * Restores all encrypted archived notes back to plaintext so user notes remain accessible.
     */
    fun disablePasscode(context: Context): Boolean {
        if (getVaultStatus(context) == VaultStatus.ENABLED && !keyAvailable.value) return false
        return changeVaultProtection(context) { disableDuringMaintenance(context) }
    }

    private fun disableDuringMaintenance(context: Context): Boolean = synchronized(credentialOperations) {
        synchronized(this) {
            clearMediaReturn()
            authenticationGeneration.incrementAndGet()
        }
        val activeSubKey = getActiveVaultSubKey()
        val appContext = context.applicationContext
        val status = getVaultStatus(context)
        if (status == VaultStatus.ENABLED && activeSubKey == null) {
            Log.e(TAG, "Cannot disable vault passcode: vault is currently locked. Unlocking is required to restore notes to plaintext.")
            return false
        }

        if (activeSubKey != null) {
            try {
                kotlinx.coroutines.runBlocking(kotlinx.coroutines.Dispatchers.IO + com.focusbyrj.app.util.backup.MaintenanceGate.inheritedContext()) {
                    val noteDb = NoteDatabase.getInstance(appContext)
                    noteDb.withTransaction {
                        val targetNotes = noteDb.noteDao().getAllNotesList().filter {
                            it.isArchived || com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.isVaultEncrypted(it)
                        }
                        for (note in targetNotes) {
                            if (com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.isVaultEncrypted(note)) {
                                when (val result = com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.tryDecryptNotePayload(note, activeSubKey)) {
                                    is com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.DecryptionResult.Success -> {
                                        noteDb.noteDao().updateNote(result.note)
                                    }
                                    is com.focusbyrj.app.util.crypto.VaultPayloadEncryptor.DecryptionResult.NotEncrypted -> {
                                        // Already plaintext
                                    }
                                    else -> {
                                        throw IllegalStateException("Cannot disable passcode: note ${note.id} failed decryption ($result). Preserving vault credentials to prevent permanent data loss.")
                                    }
                                }
                            }
                        }
                        com.focusbyrj.app.util.backup.DataSafetyManager.removeSnapshotPinProtection(context, activeSubKey)
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Failed to decrypt archived notes when disabling vault passcode", e)
                return false
            } finally {
                Arrays.fill(activeSubKey, 0.toByte())
            }
        }
        lockVault()
        inMemoryLockoutElapsed = 0L
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_STATUS, "disabled")
            .remove(KEY_SALT)
            .remove(KEY_HASH)
            .remove(KEY_IV)
            .remove(KEY_KDF_TYPE)
            .remove(KEY_WRAPPED_VAULT_DATA_KEY)
            .remove(KEY_WRAPPED_VAULT_DATA_KEY_IV)
            .remove(KEY_VAULT_DATA_KEY_VERSION)
            .remove(KEY_RECOVERY_CIPHERTEXT)
            .remove(KEY_RECOVERY_IV)
            .remove(KEY_RECOVERY_SALT)
            .remove(KEY_RECOVERY_ENABLED)
            .remove(KEY_RECOVERY_PHRASE_CIPHERTEXT)
            .remove(KEY_RECOVERY_PHRASE_IV)
            .remove(KEY_RECOVERY_BACKED_UP)
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .commit()
    }

    /**
     * Recovers vault access using a 12-word BIP-39 mnemonic phrase and sets a new 6-digit PIN.
     * Recovers and rewraps the existing vault data key with the new PIN.
     *
     * @param context Application context.
     * @param words The 12 BIP-39 mnemonic words.
     * @param newPin The new 6-digit passcode.
     * @return True if recovery succeeded and the vault is unlocked; false otherwise.
     */
    fun recoverVaultWithMnemonic(context: Context, words: List<String>, newPin: String): Boolean {
        val operationGeneration = synchronized(this) {
            clearMediaReturn()
            authenticationGeneration.incrementAndGet()
        }
        if (newPin.length != 6 || !newPin.all { it.isDigit() }) {
            Log.e(TAG, "Invalid new PIN format: must be exactly 6 digits")
            return false
        }
        if (words.size != 12) {
            Log.e(TAG, "Invalid mnemonic phrase: must be exactly 12 words")
            return false
        }

        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val originalCredentials = prefs.all

        val recCiphertextStr = originalCredentials[KEY_RECOVERY_CIPHERTEXT] as? String
        val recIvStr = originalCredentials[KEY_RECOVERY_IV] as? String
        val recSaltStr = originalCredentials[KEY_RECOVERY_SALT] as? String

        if (recCiphertextStr == null || recIvStr == null || recSaltStr == null) {
            Log.e(TAG, "No recovery envelope found for vault")
            return false
        }

        var recoveredSubKey: ByteArray? = null
        var newDerivedHash: ByteArray? = null
        val pinChars = newPin.toCharArray()

        try {
            val recCiphertext = Base64.decode(recCiphertextStr, Base64.NO_WRAP)
            val recIv = Base64.decode(recIvStr, Base64.NO_WRAP)
            val recSalt = Base64.decode(recSaltStr, Base64.NO_WRAP)

            // 1. Decrypt vault subkey from envelope using the 12-word mnemonic
            try {
                recoveredSubKey = VaultCryptoEngine.decryptRecoveryEnvelopeWithMnemonic(
                    recCiphertext, words, recSalt, recIv
                )
            } catch (e: Exception) {
                Log.e(TAG, "Mnemonic decryption failed — incorrect phrase or corrupted envelope", e)
                return false
            }

            // 2. Derive new KEK from new PIN using Argon2id
            val newSalt = ByteArray(SALT_BYTE_LENGTH).also { SecureRandom().nextBytes(it) }
            newDerivedHash = deriveArgon2idHash(pinChars, newSalt)

            require(originalCredentials[KEY_KDF_TYPE] == CURRENT_KDF && originalCredentials.containsKey(KEY_WRAPPED_VAULT_DATA_KEY)) {
                "Unsupported development vault format; data retained"
            }
            val finalVdk = recoveredSubKey

            // Wrap finalVdk under new PIN KEK
            val (wrappedVdk, vdkIv) = wrapVaultDataKey(finalVdk, newDerivedHash)

            // Update recovery envelope with finalVdk
            val newEnvelope = VaultCryptoEngine.createRecoveryEnvelope(finalVdk, words)

            // Encrypt recovery phrase with finalVdk
            val encryptedPhrase = encryptRecoveryPhrase(words, finalVdk)

            val verifier = pinVerifier(newDerivedHash)

            // Commit new credentials and reset lockouts
            val credentialEditor = prefs.edit()
                .putString(KEY_STATUS, "enabled")
                .putString(KEY_SALT, Base64.encodeToString(newSalt, Base64.NO_WRAP))
                .putString(KEY_HASH, Base64.encodeToString(SnapshotCryptoEngine.encryptSnapshot(verifier), Base64.NO_WRAP))
                .remove(KEY_IV)
                .remove("enc_hash")
                .putString(KEY_KDF_TYPE, CURRENT_KDF)
                .putString(KEY_WRAPPED_VAULT_DATA_KEY, Base64.encodeToString(SnapshotCryptoEngine.encryptSnapshot(wrappedVdk), Base64.NO_WRAP))
                .putString(KEY_WRAPPED_VAULT_DATA_KEY_IV, Base64.encodeToString(vdkIv, Base64.NO_WRAP))
                .putInt(KEY_VAULT_DATA_KEY_VERSION, 1)
                .putInt(KEY_FAILED_ATTEMPTS, 0)
                .putLong(KEY_LOCKOUT_UNTIL, 0L)
                .putBoolean(KEY_RECOVERY_ENABLED, true)
                .putString(KEY_RECOVERY_CIPHERTEXT, Base64.encodeToString(newEnvelope.first, Base64.NO_WRAP))
                .putString(KEY_RECOVERY_IV, Base64.encodeToString(newEnvelope.second, Base64.NO_WRAP))
                .putString(KEY_RECOVERY_SALT, Base64.encodeToString(newEnvelope.third, Base64.NO_WRAP))
                .putString(KEY_RECOVERY_PHRASE_CIPHERTEXT, Base64.encodeToString(encryptedPhrase.first, Base64.NO_WRAP))
                .putString(KEY_RECOVERY_PHRASE_IV, Base64.encodeToString(encryptedPhrase.second, Base64.NO_WRAP))
                .putBoolean(KEY_RECOVERY_BACKED_UP, true)

            val committed = changeVaultProtection(appContext) {
                synchronized(credentialOperations) {
                    synchronized(this) {
                        if (authenticationGeneration.get() != operationGeneration || prefs.all != originalCredentials) {
                            false
                        } else {
                            credentialEditor.commit().also { saved ->
                                if (saved) publishKey(finalVdk)
                            }
                        }
                    }
                }
            }

            if (committed) {
                inMemoryLockoutElapsed = 0L
                Log.i(TAG, "Vault successfully recovered and re-keyed with new PIN")
                return true
            } else {
                Log.e(TAG, "Failed to commit updated credentials to SharedPreferences")
                return false
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception during vault mnemonic recovery", e)
            return false
        } finally {
            Arrays.fill(pinChars, '0')
            recoveredSubKey?.let { Arrays.fill(it, 0.toByte()) }
            newDerivedHash?.let { Arrays.fill(it, 0.toByte()) }
        }
    }

    /**
     * Checks whether the user has confirmed backing up their 12-word recovery phrase.
     */
    fun isRecoveryPhraseBackedUp(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_RECOVERY_BACKED_UP, false)
    }

    /**
     * Marks the recovery phrase as backed up.
     */
    fun markRecoveryPhraseBackedUp(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_RECOVERY_BACKED_UP, true).apply()
    }

    /**
     * Retrieves the decrypted 12-word recovery phrase for an unlocked vault.
     * Returns null if vault is locked or recovery phrase not configured.
     */
    fun getStoredRecoveryPhrase(context: Context): List<String>? = synchronized(credentialOperations) {
        val generation = authenticationGeneration.get()
        val activeSubKey = getActiveVaultSubKey() ?: return null
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return getStoredRecoveryPhraseInternal(prefs, activeSubKey)
                .takeIf { authenticationGeneration.get() == generation }
        } finally {
            activeSubKey.fill(0)
        }
    }

    private fun getStoredRecoveryPhraseInternal(prefs: android.content.SharedPreferences, subKey: ByteArray): List<String>? {
        val cipherBase64 = prefs.getString(KEY_RECOVERY_PHRASE_CIPHERTEXT, null) ?: return null
        val ivBase64 = prefs.getString(KEY_RECOVERY_PHRASE_IV, null) ?: return null
        return try {
            val ciphertext = Base64.decode(cipherBase64, Base64.NO_WRAP)
            val iv = Base64.decode(ivBase64, Base64.NO_WRAP)
            decryptRecoveryPhrase(ciphertext, iv, subKey)
        } catch (e: Exception) {
            Log.e(TAG, "Error decrypting stored recovery phrase", e)
            null
        }
    }

    /**
     * Gets the stored recovery phrase, or if not configured, generates a new 12-word mnemonic,
     * wraps the active vault subkey in a recovery envelope, encrypts the phrase under the subkey,
     * commits it, and returns the 12 words.
     *
     * Requires the vault to be unlocked (active vault subkey in memory).
     */
    fun getOrConfigureRecoveryPhrase(context: Context): List<String>? = synchronized(credentialOperations) {
        val generation = authenticationGeneration.get()
        val activeSubKey = getActiveVaultSubKey() ?: return null
        try {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val existing = getStoredRecoveryPhraseInternal(prefs, activeSubKey)
            if (existing?.size == 12) return existing.takeIf { authenticationGeneration.get() == generation }
            if (prefs.getBoolean(KEY_RECOVERY_ENABLED, false) || prefs.contains(KEY_RECOVERY_CIPHERTEXT) ||
                prefs.contains(KEY_RECOVERY_PHRASE_CIPHERTEXT)) return null

            val words = VaultCryptoEngine.generate12WordMnemonic()
            val envelope = VaultCryptoEngine.createRecoveryEnvelope(activeSubKey, words)
            val encryptedPhrase = encryptRecoveryPhrase(words, activeSubKey)
            val editor = prefs.edit()
                .putBoolean(KEY_RECOVERY_ENABLED, true)
                .putString(KEY_RECOVERY_CIPHERTEXT, Base64.encodeToString(envelope.first, Base64.NO_WRAP))
                .putString(KEY_RECOVERY_IV, Base64.encodeToString(envelope.second, Base64.NO_WRAP))
                .putString(KEY_RECOVERY_SALT, Base64.encodeToString(envelope.third, Base64.NO_WRAP))
                .putString(KEY_RECOVERY_PHRASE_CIPHERTEXT, Base64.encodeToString(encryptedPhrase.first, Base64.NO_WRAP))
                .putString(KEY_RECOVERY_PHRASE_IV, Base64.encodeToString(encryptedPhrase.second, Base64.NO_WRAP))
                .putBoolean(KEY_RECOVERY_BACKED_UP, false)
            return synchronized(this) {
                if (authenticationGeneration.get() == generation && editor.commit()) words else null
            }
        } finally {
            activeSubKey.fill(0)
        }
    }

    private fun derivePhraseEncryptionKey(vaultSubKey: ByteArray): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("focus_vault_recovery_phrase_v1".toByteArray(Charsets.UTF_8))
        digest.update(vaultSubKey)
        return digest.digest()
    }

    fun encryptRecoveryPhrase(phraseWords: List<String>, vaultSubKey: ByteArray): Pair<ByteArray, ByteArray> {
        val phraseText = phraseWords.joinToString(" ")
        val phraseBytes = phraseText.toByteArray(Charsets.UTF_8)
        val phraseKey = derivePhraseEncryptionKey(vaultSubKey)
        val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
        return try {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, javax.crypto.spec.SecretKeySpec(phraseKey, "AES"), GCMParameterSpec(GCM_TAG_LENGTH, iv))
            val ciphertext = cipher.doFinal(phraseBytes)
            Pair(ciphertext, iv)
        } finally {
            Arrays.fill(phraseBytes, 0.toByte())
            Arrays.fill(phraseKey, 0.toByte())
        }
    }

    fun decryptRecoveryPhrase(ciphertext: ByteArray, iv: ByteArray, vaultSubKey: ByteArray): List<String>? {
        val phraseKey = derivePhraseEncryptionKey(vaultSubKey)
        return try {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, javax.crypto.spec.SecretKeySpec(phraseKey, "AES"), GCMParameterSpec(GCM_TAG_LENGTH, iv))
            val decryptedBytes = cipher.doFinal(ciphertext)
            val phraseText = String(decryptedBytes, Charsets.UTF_8)
            Arrays.fill(decryptedBytes, 0.toByte())
            phraseText.trim().split("\\s+".toRegex()).filter { it.isNotEmpty() }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt recovery phrase", e)
            null
        } finally {
            Arrays.fill(phraseKey, 0.toByte())
        }
    }

    /**
     * Verifies whether a 12-word mnemonic phrase correctly unlocks the recovery envelope
     * without modifying the stored credentials or changing the PIN.
     */
    fun verifyMnemonicOnly(context: Context, words: List<String>): Boolean {
        if (words.size != 12) return false
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val recCiphertextStr = prefs.getString(KEY_RECOVERY_CIPHERTEXT, null) ?: return false
        val recIvStr = prefs.getString(KEY_RECOVERY_IV, null) ?: return false
        val recSaltStr = prefs.getString(KEY_RECOVERY_SALT, null) ?: return false

        return try {
            val recCiphertext = Base64.decode(recCiphertextStr, Base64.NO_WRAP)
            val recIv = Base64.decode(recIvStr, Base64.NO_WRAP)
            val recSalt = Base64.decode(recSaltStr, Base64.NO_WRAP)
            val key = VaultCryptoEngine.decryptRecoveryEnvelopeWithMnemonic(
                recCiphertext, words, recSalt, recIv
            )
            Arrays.fill(key, 0.toByte())
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Marks initial passcode setup as skipped.
     */
    fun skipPasscodeSetup(context: Context): Boolean = synchronized(credentialOperations) {
        synchronized(this) {
            clearMediaReturn()
            authenticationGeneration.incrementAndGet()
        }
        // Refuse to skip if vault is already enabled; must call disablePasscode() to decrypt notes
        if (getVaultStatus(context) == VaultStatus.ENABLED) {
            Log.w(TAG, "Cannot skip passcode setup: vault is already ENABLED. Use disablePasscode() to safely restore notes.")
            return false
        }
        lockVault()
        inMemoryLockoutElapsed = 0L
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.edit()
            .putString(KEY_STATUS, "disabled")
            .putInt(KEY_FAILED_ATTEMPTS, 0)
            .putLong(KEY_LOCKOUT_UNTIL, 0L)
            .commit()
    }

    // =========================================================================
    // CRYPTOGRAPHIC INTERNALS
    // =========================================================================

    /**
     * Derives a vault sub-key from a PIN using real Argon2id (m=32MB, t=3, p=1).
     * This is the Pattern 1 primary KDF for local vault PIN protection.
     * Replaces the fake Argon2id that was actually calling PBKDF2 under the hood.
     */
    private fun deriveArgon2idHash(pinChars: CharArray, salt: ByteArray): ByteArray {
        return Argon2idKdf.deriveKey(
            password = pinChars,
            salt = salt,
            params = Argon2idKdf.Parameters.LOGIN  // m=32MB, t=3, p=1
        )
    }

}

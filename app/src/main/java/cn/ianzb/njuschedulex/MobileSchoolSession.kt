// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import androidx.core.content.edit
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/** Only used for the official mobile timetable endpoints. This file is excluded from backups. */
internal class MobileSchoolSession(context: Context) {
    private val file = AtomicFile(File(context.noBackupFilesDir, "nju-mobile-session"))
    private val status = context.getSharedPreferences(CAMPUS_PROFILE_PREFS, Context.MODE_PRIVATE)
    private val revision = synchronized(lock) { status.getLong(REVISION, 0) }

    fun requireCurrent(allowNewSignIn: Boolean = false) = synchronized(lock) {
        if (revision != status.getLong(REVISION, 0) ||
            (!allowNewSignIn && status.getBoolean(REQUIRE_SIGN_IN, false))) throw SchoolSessionExpired()
    }

    fun load(): Map<String, String> = synchronized(lock) {
        runCatching {
            val bytes = file.readFully()
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            val json = JSONObject(cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8))
            json.keys().asSequence().associateWith(json::getString)
        }.getOrDefault(emptyMap())
    }

    fun save(headers: Map<String, String>, allowNewSignIn: Boolean) = synchronized(lock) {
        requireCurrent(allowNewSignIn)
        if (headers.isEmpty()) return@synchronized
        runCatching {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val encrypted = cipher.iv + cipher.doFinal(JSONObject(headers).toString().toByteArray(Charsets.UTF_8))
            val output = file.startWrite()
            try {
                output.write(encrypted)
                file.finishWrite(output)
                status.edit {
                    putBoolean(CAMPUS_SIGNED_IN, true)
                    remove(REQUIRE_SIGN_IN)
                }
            } catch (failure: Exception) {
                file.failWrite(output)
                throw failure
            }
        }
        Unit
    }

    fun invalidate() = synchronized(lock) {
        if (revision != status.getLong(REVISION, 0)) return@synchronized
        file.delete()
        status.edit { putBoolean(CAMPUS_SIGNED_IN, false); putBoolean(REQUIRE_SIGN_IN, true) }
    }

    fun signOut() = synchronized(lock) {
        file.delete()
        status.edit {
            putLong(REVISION, status.getLong(REVISION, 0) + 1)
            putBoolean(CAMPUS_SIGNED_IN, false)
            putBoolean(REQUIRE_SIGN_IN, true)
        }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }

    companion object {
        private const val KEY = "nju_mobile_timetable"
        private const val CIPHER = "AES/GCM/NoPadding"
        private const val REVISION = "session_revision"
        private const val REQUIRE_SIGN_IN = "require_sign_in"
        private val lock = Any()
    }
}

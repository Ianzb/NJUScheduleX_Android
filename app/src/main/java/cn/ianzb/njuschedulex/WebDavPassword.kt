// SPDX-License-Identifier: Apache-2.0
package cn.ianzb.njuschedulex

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal val WebDavPassword = LocalSecret("webdav_password")

internal class LocalSecret(private val alias: String) {

    private val transformation = "AES/GCM/NoPadding"
    private val ivSize = 12

    fun encrypt(password: String, address: String, username: String): String {
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.ENCRYPT_MODE, checkNotNull(key(create = true)))
        check(cipher.iv.size == ivSize)
        cipher.updateAAD(binding(address, username))
        return Base64.getEncoder().encodeToString(cipher.iv + cipher.doFinal(password.toByteArray(Charsets.UTF_8)))
    }

    fun decrypt(value: String, address: String, username: String): String {
        val bytes = Base64.getDecoder().decode(value)
        require(bytes.size >= ivSize + 16)
        val cipher = Cipher.getInstance(transformation)
        cipher.init(Cipher.DECRYPT_MODE, checkNotNull(key(create = false)), GCMParameterSpec(128, bytes, 0, ivSize))
        cipher.updateAAD(binding(address, username))
        return cipher.doFinal(bytes, ivSize, bytes.size - ivSize).toString(Charsets.UTF_8)
    }

    private fun binding(address: String, username: String) = "$address\n$username".toByteArray(Charsets.UTF_8)

    @Synchronized
    private fun key(create: Boolean): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        if (!create) return null
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
    }
}

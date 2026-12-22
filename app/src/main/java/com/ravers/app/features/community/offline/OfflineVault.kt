package com.ravers.app.features.community.offline

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Small encrypted files for offline groups: this phone's signing key, each group's keys and members, and the
 * offline messages. Encrypted with an AES key that lives in the Android Keystore, so the files are useless if
 * copied off the phone. The keys never leave the phone. Nearby Partner keeps its own [folder].
 */
internal class OfflineVault(context: Context, folder: String = "offline_groups") : OfflineFiles {
    private val dir = File(context.filesDir, folder).apply { mkdirs() }

    override fun read(name: String): ByteArray? = runCatching {
        val f = File(dir, name)
        if (!f.exists()) return null
        val all = f.readBytes()
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, all, 0, 12))
        c.doFinal(all, 12, all.size - 12)
    }.getOrNull()

    override fun write(name: String, data: ByteArray) {
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.ENCRYPT_MODE, key())
        val tmp = File(dir, "$name.tmp")
        tmp.writeBytes(c.iv + c.doFinal(data))
        tmp.renameTo(File(dir, name))
    }

    override fun delete(name: String) { File(dir, name).delete() }

    override fun exists(name: String): Boolean = File(dir, name).exists()

    override fun keepNewest(prefix: String, count: Int) {
        dir.listFiles { _, n -> n.startsWith(prefix) }?.sortedByDescending { it.lastModified() }?.drop(count)?.forEach { it.delete() }
    }

    /** Removes every offline group file, for sign out. */
    override fun wipe() { dir.listFiles()?.forEach { it.delete() } }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private companion object {
        const val ALIAS = "ravers_offline_groups_v1"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}

package dev.echo.data.remote

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONObject

/** The only persistent copy of the account. Never enter Settings or backup JSON. */
internal interface AccountStore {
    fun read(): Login?

    fun write(login: Login)

    fun wipe()
}

internal class ServerVault(context: Context) : AccountStore {
    private val file by lazy { AtomicFile(File(context.noBackupFilesDir, "navidrome.v1")) }
    private val alias = "dev.echo.navidrome.v1"

    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun key(): SecretKey =
        (store().getKey(alias, null) as? SecretKey)
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                                alias,
                                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                            )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build()
                    )
                }
                .generateKey()

    override fun write(login: Login) {
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val bytes =
            JSONObject()
                .put("server", login.base.toString())
                .put("user", login.user)
                .put("password", login.password)
                .toString()
                .toByteArray()
        val encrypted =
            try {
                cipher.iv + cipher.doFinal(bytes)
            } finally {
                bytes.fill(0)
            }
        val stream = file.startWrite()
        try {
            stream.write(encrypted)
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    override fun read(): Login? {
        if (!file.baseFile.exists()) return null
        val data = file.readFully()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data, 0, 12))
        val bytes = cipher.doFinal(data, 12, data.size - 12)
        val json =
            try {
                JSONObject(String(bytes, Charsets.UTF_8))
            } finally {
                bytes.fill(0)
            }
        return Login(
            serverUrl(json.getString("server")),
            json.getString("user"),
            json.getString("password"),
        )
    }

    override fun wipe() {
        file.delete()
        store().deleteEntry(alias)
    }
}

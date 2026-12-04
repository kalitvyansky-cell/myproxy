package dev.school.warpproxy

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.io.File

data class Settings(
    val endpoint: String = "162.159.198.2",
    val port: Int = 443,
    val sni: String = "speed.cloudflare.com",
    val socksPort: Int = 1080,
    val user: String = "",
    val pass: String = "",
    val httpEnabled: Boolean = false,
    val httpPort: Int = 8080,
)

/**
 * Всё секретное (настройки, пароль прокси, приватный ключ из config.json)
 * лежит зашифрованным ключом из Android Keystore.
 */
class SecureStore(private val ctx: Context) {
    private val masterKey = MasterKey.Builder(ctx)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        ctx, "secure_prefs", masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    private val vault = File(ctx.filesDir, "account.enc")

    fun settings(): Settings {
        val d = Settings()
        return Settings(
            endpoint = prefs.getString("endpoint", d.endpoint)!!,
            port = prefs.getInt("port", d.port),
            sni = prefs.getString("sni", d.sni)!!,
            socksPort = prefs.getInt("socksPort", d.socksPort),
            user = prefs.getString("user", "")!!,
            pass = prefs.getString("pass", "")!!,
            httpEnabled = prefs.getBoolean("httpEnabled", false),
            httpPort = prefs.getInt("httpPort", d.httpPort),
        )
    }

    fun save(s: Settings) {
        prefs.edit()
            .putString("endpoint", s.endpoint).putInt("port", s.port)
            .putString("sni", s.sni).putInt("socksPort", s.socksPort)
            .putString("user", s.user).putString("pass", s.pass)
            .putBoolean("httpEnabled", s.httpEnabled).putInt("httpPort", s.httpPort)
            .apply()
    }

    fun hasAccount() = vault.exists()

    fun saveAccount(plain: ByteArray) {
        vault.delete() // EncryptedFile не перезаписывает существующий файл
        EncryptedFile.Builder(ctx, vault, masterKey, EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB)
            .build().openFileOutput().use { it.write(plain) }
    }

    fun loadAccount(): ByteArray? {
        if (!vault.exists()) return null
        return EncryptedFile.Builder(ctx, vault, masterKey, EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB)
            .build().openFileInput().use { it.readBytes() }
    }
}

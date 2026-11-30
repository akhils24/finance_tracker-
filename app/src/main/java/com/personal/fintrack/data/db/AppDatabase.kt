package com.personal.fintrack.data.db

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.MerchantRule
import com.personal.fintrack.data.model.RawMessage
import com.personal.fintrack.data.model.Txn
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Database(
    entities = [Account::class, Category::class, Txn::class, RawMessage::class, MerchantRule::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accounts(): AccountDao
    abstract fun categories(): CategoryDao
    abstract fun txns(): TxnDao
    abstract fun rawMessages(): RawMessageDao
    abstract fun merchantRules(): MerchantRuleDao

    companion object {
        fun build(context: Context): AppDatabase {
            System.loadLibrary("sqlcipher")
            val passphrase = DbKeyManager(context).getOrCreatePassphrase()
            return Room.databaseBuilder(context, AppDatabase::class.java, "fintrack.db")
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .build()
        }
    }
}

/**
 * The database is encrypted with SQLCipher using a random passphrase.
 * That passphrase is itself encrypted by an AES key that lives in the Android Keystore
 * (hardware-backed where available) and never leaves it.
 */
class DbKeyManager(context: Context) {
    private val prefs = context.getSharedPreferences("db_key", Context.MODE_PRIVATE)

    fun getOrCreatePassphrase(): ByteArray {
        prefs.getString(PREF_KEY, null)?.let { return decrypt(it) }
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val hex = raw.joinToString("") { "%02x".format(it) }.toByteArray(Charsets.US_ASCII)
        prefs.edit().putString(PREF_KEY, encrypt(hex)).commit()
        return hex
    }

    private fun keystoreKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, keystoreKey()) }
        val out = cipher.iv + cipher.doFinal(plain)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): ByteArray {
        val data = Base64.decode(stored, Base64.NO_WRAP)
        val iv = data.copyOfRange(0, 12)
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.DECRYPT_MODE, keystoreKey(), GCMParameterSpec(128, iv))
        }
        return cipher.doFinal(data, 12, data.size - 12)
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "fintrack_db_kek"
        const val PREF_KEY = "wrapped_passphrase"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}

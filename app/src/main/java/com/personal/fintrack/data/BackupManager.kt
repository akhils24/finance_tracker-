package com.personal.fintrack.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.personal.fintrack.data.db.AppDatabase
import com.personal.fintrack.data.model.Account
import com.personal.fintrack.data.model.Category
import com.personal.fintrack.data.model.MerchantRule
import com.personal.fintrack.data.model.Person
import com.personal.fintrack.data.model.Pot
import com.personal.fintrack.data.model.PotAllocation
import com.personal.fintrack.data.model.SplitShare
import com.personal.fintrack.data.model.RawMessage
import com.personal.fintrack.data.model.Txn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
private data class BackupPayload(
    val formatVersion: Int,
    val exportedAt: Long,
    val accounts: List<Account>,
    val categories: List<Category>,
    val transactions: List<Txn>,
    val rawMessages: List<RawMessage>,
    val merchantRules: List<MerchantRule>,
    // Added in app 0.2 — default to empty so older backups still restore.
    val people: List<Person> = emptyList(),
    val splitShares: List<SplitShare> = emptyList(),
    val pots: List<Pot> = emptyList(),
    val potAllocations: List<PotAllocation> = emptyList(),
)

data class BackupSummary(val accounts: Int, val transactions: Int)

class WrongPasswordException : Exception("Wrong password or damaged backup file")

/**
 * Encrypted backup file format:
 *   "FTBK" | version(1 byte) | salt(16) | iv(12) | AES-256-GCM(JSON payload)
 * The key is derived from the user's password with PBKDF2-HMAC-SHA256.
 * The file is written only to a location the user picks — nothing is uploaded.
 */
class BackupManager(private val context: Context, private val db: AppDatabase) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun export(uri: Uri, password: CharArray): BackupSummary {
        val payload = BackupPayload(
            formatVersion = 1,
            exportedAt = System.currentTimeMillis(),
            accounts = db.accounts().all(),
            categories = db.categories().all(),
            transactions = db.txns().all(),
            rawMessages = db.rawMessages().all(),
            merchantRules = db.merchantRules().all(),
            people = db.people().all(),
            splitShares = db.splits().all(),
            pots = db.pots().all(),
            potAllocations = db.pots().allAllocations(),
        )
        val plain = json.encodeToString(BackupPayload.serializer(), payload).toByteArray()
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, deriveKey(password, salt)) }
        val body = cipher.doFinal(plain)
        context.contentResolver.openOutputStream(uri, "wt")!!.use { out ->
            out.write(MAGIC)
            out.write(VERSION)
            out.write(salt)
            out.write(cipher.iv)
            out.write(body)
        }
        return BackupSummary(payload.accounts.size, payload.transactions.size)
    }

    /** Replaces ALL current data with the backup's contents. */
    suspend fun restore(uri: Uri, password: CharArray): BackupSummary {
        val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        val header = MAGIC.size + 1
        require(bytes.size > header + 28 && bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            "This is not a FinTrack backup file"
        }
        val salt = bytes.copyOfRange(header, header + 16)
        val iv = bytes.copyOfRange(header + 16, header + 28)
        val plain = try {
            Cipher.getInstance(TRANSFORM).run {
                init(Cipher.DECRYPT_MODE, deriveKey(password, salt), GCMParameterSpec(128, iv))
                doFinal(bytes, header + 28, bytes.size - header - 28)
            }
        } catch (e: AEADBadTagException) {
            throw WrongPasswordException()
        }
        val payload = json.decodeFromString(BackupPayload.serializer(), plain.decodeToString())
        db.withTransaction {
            db.splits().clear(); db.pots().clearAllocations(); db.pots().clear(); db.people().clear()
            db.txns().clear(); db.rawMessages().clear(); db.merchantRules().clear()
            db.accounts().clear(); db.categories().clear()
            db.accounts().insertAll(payload.accounts)
            db.categories().insertAll(payload.categories)
            db.txns().insertAll(payload.transactions)
            db.rawMessages().insertAll(payload.rawMessages)
            db.merchantRules().insertAll(payload.merchantRules)
            db.people().insertAll(payload.people)
            db.splits().insertAll(payload.splitShares)
            db.pots().insertAll(payload.pots)
            db.pots().insertAllocations(payload.potAllocations)
        }
        return BackupSummary(payload.accounts.size, payload.transactions.size)
    }

    private fun deriveKey(password: CharArray, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, 256)
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(key, "AES")
    }

    private companion object {
        val MAGIC = "FTBK".toByteArray()
        const val VERSION = 1
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val PBKDF2_ITERATIONS = 210_000
    }
}

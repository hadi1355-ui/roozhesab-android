package ir.roozhesab.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Small local-only store. Expense descriptions and amounts are encrypted before SQLite persistence. */
class ExpenseStore(context: Context) : SQLiteOpenHelper(context, "roozhesab.db", null, 1) {
    private val crypto = LocalCrypto()
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE expenses(id INTEGER PRIMARY KEY AUTOINCREMENT, amount BLOB NOT NULL, category BLOB NOT NULL, note BLOB NOT NULL, occurred_at INTEGER NOT NULL, fingerprint TEXT UNIQUE)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    data class Expense(val id: Long, val amount: Long, val category: String, val note: String, val occurredAt: Long)

    @Synchronized fun insert(amount: Long, category: String, note: String, at: Long, fingerprint: String? = null): Boolean {
        require(amount > 0)
        val values = android.content.ContentValues().apply {
            put("amount", crypto.encrypt(amount.toString()))
            put("category", crypto.encrypt(category))
            put("note", crypto.encrypt(note))
            put("occurred_at", at)
            if (fingerprint != null) put("fingerprint", fingerprint)
        }
        return writableDatabase.insertWithOnConflict("expenses", null, values, SQLiteDatabase.CONFLICT_IGNORE) != -1L
    }

    @Synchronized fun all(): List<Expense> {
        val result = mutableListOf<Expense>()
        readableDatabase.rawQuery("SELECT id,amount,category,note,occurred_at FROM expenses ORDER BY occurred_at DESC", null).use { c ->
            while (c.moveToNext()) result += Expense(c.getLong(0), crypto.decrypt(c.getBlob(1)).toLong(), crypto.decrypt(c.getBlob(2)), crypto.decrypt(c.getBlob(3)), c.getLong(4))
        }
        return result
    }
    @Synchronized fun delete(id: Long) { writableDatabase.delete("expenses", "id=?", arrayOf(id.toString())) }
    @Synchronized fun update(id: Long, amount: Long, category: String, note: String) {
        require(amount > 0)
        val v = android.content.ContentValues().apply { put("amount", crypto.encrypt(amount.toString())); put("category", crypto.encrypt(category)); put("note", crypto.encrypt(note)) }
        writableDatabase.update("expenses", v, "id=?", arrayOf(id.toString()))
    }
}

private class LocalCrypto {
    private val alias = "roozhesab.local.expenses.v1"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }
    fun encrypt(value: String): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv; val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return ByteBuffer.allocate(4 + iv.size + encrypted.size).putInt(iv.size).put(iv).put(encrypted).array()
    }
    fun decrypt(value: ByteArray): String {
        val buffer = ByteBuffer.wrap(value); val ivSize = buffer.int
        require(ivSize in 12..16 && buffer.remaining() > ivSize)
        val iv = ByteArray(ivSize).also(buffer::get); val encrypted = ByteArray(buffer.remaining()).also(buffer::get)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(encrypted), Charsets.UTF_8)
    }
}

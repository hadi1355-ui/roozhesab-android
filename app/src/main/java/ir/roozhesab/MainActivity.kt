package ir.roozhesab

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Bundle
import android.provider.Telephony
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.*
import android.graphics.Typeface
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyStore
import java.security.MessageDigest
import java.text.NumberFormat
import java.util.Calendar
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private data class Expense(val id: Long, val amount: Long, val category: String, val note: String, val day: Long)

class MainActivity : Activity() {
    private lateinit var db: ExpenseDb
    private lateinit var root: LinearLayout
    private val green = Color.rgb(25, 125, 88)
    private val ink = Color.rgb(35, 45, 43)
    private val muted = Color.rgb(115, 125, 121)
    private val categories = arrayOf("خوراک و رستوران", "حمل‌ونقل", "خرید خانه", "قبوض و خدمات", "درمان", "تفریح", "پوشاک", "آموزش", "کارمزد بانکی", "سایر")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        db = ExpenseDb(this)
        render()
    }

    override fun onDestroy() { if (::db.isInitialized) db.close(); super.onDestroy() }

    private fun render() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(22), dp(18), dp(18))
            setBackgroundColor(Color.rgb(247, 249, 247))
        }
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        label(root, "روزحساب", 27, ink, true)
        label(root, "دفتر ساده هزینه‌های روزانه", 13, muted, false)
        space(root, 18)
        val today = todayStart()
        val todayItems = db.list(today)
        val total = todayItems.sumOf { it.amount }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(18), dp(18), dp(18))
            background = rounded(Color.WHITE, 20)
        }
        root.addView(card, match())
        label(card, "هزینه امروز", 14, muted, false)
        label(card, "${money(total)} تومان", 29, green, true)
        label(card, "${todayItems.size} هزینه ثبت‌شده", 12, muted, false)
        space(root, 16)
        action(root, "＋ ثبت هزینه دستی", green) { manualEntry() }
        space(root, 8)
        action(root, "↻ بررسی پیامک‌های امروز", Color.rgb(54, 91, 126)) { scanSms() }
        space(root, 18)
        label(root, "هزینه‌های امروز", 18, ink, true)
        if (todayItems.isEmpty()) label(root, "هنوز هزینه‌ای ثبت نشده است.", 14, muted, false)
        todayItems.forEach { item ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(12), dp(14), dp(12)); background = rounded(Color.WHITE, 14) }
            val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            top.addView(TextView(this).apply { text = item.category; textSize = 14f; setTextColor(ink) }, LinearLayout.LayoutParams(0, -2, 1f))
            top.addView(TextView(this).apply { text = "${money(item.amount)} تومان"; textSize = 15f; setTextColor(green); typeface = Typeface.DEFAULT_BOLD })
            row.addView(top)
            if (item.note.isNotBlank()) label(row, item.note, 12, muted, false)
            row.setOnClickListener { editEntry(item) }
            root.addView(row, match())
            space(root, 7)
        }
        space(root, 10)
        label(root, "اطلاعات فقط روی همین دستگاه نگهداری می‌شود. اسکن پیامک فقط با فشردن دکمه انجام می‌شود.", 11, muted, false)
    }

    private fun manualEntry(existing: Expense? = null) {
        val amount = EditText(this).apply { hint = "مبلغ به تومان"; inputType = InputType.TYPE_CLASS_NUMBER; setText(existing?.amount?.toString() ?: "") }
        val category = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, categories); existing?.let { setSelection(categories.indexOf(it.category).coerceAtLeast(0)) } }
        val note = EditText(this).apply { hint = "شرح (اختیاری)"; setText(existing?.note ?: "") }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), 0); addView(amount); addView(category); addView(note) }
        val dialog = AlertDialog.Builder(this).setTitle(if (existing == null) "ثبت هزینه" else "ویرایش هزینه").setView(box)
            .setPositiveButton("ذخیره", null).setNegativeButton("انصراف", null)
        if (existing != null) dialog.setNeutralButton("حذف", null)
        val d = dialog.create(); d.setOnShowListener {
            d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val parsed = amount.text.toString().trim().replace(",", "").replace("٬", "").toLongOrNull()
                if (parsed == null || parsed <= 0 || parsed > Long.MAX_VALUE / 10) { amount.error = "مبلغ معتبر وارد کن"; return@setOnClickListener }
                val item = Expense(existing?.id ?: 0, parsed, categories[category.selectedItemPosition], note.text.toString().take(120), existing?.day ?: todayStart())
                if (existing == null) db.insert(item) else db.update(item)
                d.dismiss(); render()
            }
            if (existing != null) d.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { db.delete(existing.id); d.dismiss(); render() }
        }; d.show()
    }

    private fun editEntry(item: Expense) = manualEntry(item)

    private fun scanSms() {
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.READ_SMS), 41); return
        }
        val start = todayStart()
        val uri = Telephony.Sms.Inbox.CONTENT_URI
        val projection = arrayOf("_id", "address", "body", "date")
        val selection = "date >= ?"
        val args = arrayOf(start.toString())
        var added = 0; var skipped = 0
        try {
            contentResolver.query(uri, projection, selection, args, "date ASC")?.use { c ->
                val idCol = c.getColumnIndexOrThrow("_id"); val addrCol = c.getColumnIndexOrThrow("address")
                val bodyCol = c.getColumnIndexOrThrow("body"); val dateCol = c.getColumnIndexOrThrow("date")
                while (c.moveToNext()) {
                    val id = c.getLong(idCol); val address = c.getString(addrCol) ?: ""; val body = c.getString(bodyCol) ?: ""; val date = c.getLong(dateCol)
                    if (body.length > 4096 || address.length > 80 || !isLikelyBankSms(address, body)) { skipped++; continue }
                    val amount = parseDebit(body)
                    if (amount == null) { skipped++; continue }
                    val fingerprint = sha256("$id|$address|$date|$amount")
                    if (db.hasSms(fingerprint)) { skipped++; continue }
                    db.insertSmsExpense(Expense(0, amount / 10, "نیازمند دسته‌بندی", "برداشت بانکی", start), fingerprint)
                    added++
                }
            }
            AlertDialog.Builder(this).setTitle("بررسی پیامک‌ها تمام شد")
                .setMessage("$added برداشت جدید ثبت شد.\n$skipped پیامک تکراری، نامرتبط یا غیرقابل تشخیص کنار گذاشته شد.\n\nهشدار: مبلغ پیامک بانکی باید از نظر ریال/تومان با نمونه بانک شما تأیید شود.")
                .setPositiveButton("متوجه شدم") { _, _ -> render() }.show()
        } catch (_: SecurityException) {
            AlertDialog.Builder(this).setMessage("دسترسی خواندن پیامک داده نشد.").setPositiveButton("باشه", null).show()
        } catch (_: Exception) {
            AlertDialog.Builder(this).setMessage("خواندن پیامک‌ها با خطا روبه‌رو شد.").setPositiveButton("باشه", null).show()
        }
    }

    private fun isLikelyBankSms(address: String, body: String): Boolean {
        val normalized = normalizeDigits(body)
        return address.isNotBlank() && normalized.contains("10.6461472.1") && !normalized.contains("رمز") && !normalized.contains("رمز پویا")
    }

    // Only a separated negative debit amount is considered. Balance lines are always ignored.
    private fun parseDebit(body: String): Long? {
        val lines = normalizeDigits(body).lines()
        for (i in lines.indices) {
            val line = lines[i].trim()
            if (line.contains("مانده") || !line.startsWith("-")) continue
            val value = line.removePrefix("-").trim().replace(" ", "")
            if (!Regex("^[0-9]{1,3}(?:,[0-9]{3})+$").matches(value)) continue
            return value.replace(",", "").toLongOrNull()
        }
        return null
    }

    private fun normalizeDigits(s: String): String = buildString { s.forEach { ch -> append(when (ch) { in '۰'..'۹' -> ('0'.code + ch.code - '۰'.code).toChar(); in '٠'..'٩' -> ('0'.code + ch.code - '٠'.code).toChar(); else -> ch }) } }
    private fun sha256(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
    private fun todayStart(): Long = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    private fun money(n: Long) = NumberFormat.getIntegerInstance(Locale("fa", "IR")).format(n)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun match() = LinearLayout.LayoutParams(-1, -2)
    private fun space(parent: LinearLayout, h: Int) { parent.addView(View(this), LinearLayout.LayoutParams(1, dp(h))) }
    private fun label(parent: LinearLayout, value: String, size: Int, color: Int, bold: Boolean) { parent.addView(TextView(this).apply { text = value; textSize = size.toFloat(); setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.RIGHT; textDirection = View.TEXT_DIRECTION_RTL; setPadding(0, dp(3), 0, dp(3)) }, match()) }
    private fun action(parent: LinearLayout, value: String, color: Int, run: () -> Unit) { parent.addView(Button(this).apply { text = value; setTextColor(Color.WHITE); textSize = 15f; background = rounded(color, 14); setOnClickListener { run() } }, match()) }
    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) { super.onRequestPermissionsResult(requestCode, permissions, grantResults); if (requestCode == 41 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) scanSms() }
}

private class ExpenseDb(context: android.content.Context) : SQLiteOpenHelper(context, "expenses.db", null, 1) {
    private val crypto = LocalCrypto()
    override fun onCreate(db: SQLiteDatabase) { db.execSQL("CREATE TABLE expenses(id INTEGER PRIMARY KEY AUTOINCREMENT, payload BLOB NOT NULL)"); db.execSQL("CREATE TABLE sms_seen(fingerprint TEXT PRIMARY KEY)") }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
    fun insert(e: Expense) { val v = ContentValues().apply { put("payload", crypto.encrypt(encode(e))) }; writableDatabase.insert("expenses", null, v) }
    fun insertSmsExpense(e: Expense, fingerprint: String) { val d = writableDatabase; d.beginTransaction(); try { val seen = ContentValues().apply { put("fingerprint", fingerprint) }; if (d.insertWithOnConflict("sms_seen", null, seen, SQLiteDatabase.CONFLICT_IGNORE) != -1L) { val v = ContentValues().apply { put("payload", crypto.encrypt(encode(e))) }; d.insert("expenses", null, v) }; d.setTransactionSuccessful() } finally { d.endTransaction() } }
    fun hasSms(f: String) = readableDatabase.rawQuery("SELECT 1 FROM sms_seen WHERE fingerprint=?", arrayOf(f)).use { it.moveToFirst() }
    fun list(day: Long): List<Expense> = readableDatabase.rawQuery("SELECT id,payload FROM expenses", null).use { c -> buildList { while (c.moveToNext()) { val e = decode(crypto.decrypt(c.getBlob(1))); if (e.day == day) add(e.copy(id = c.getLong(0))) } } }.sortedByDescending { it.id }
    fun update(e: Expense) { val v = ContentValues().apply { put("payload", crypto.encrypt(encode(e))) }; writableDatabase.update("expenses", v, "id=?", arrayOf(e.id.toString())) }
    fun delete(id: Long) { writableDatabase.delete("expenses", "id=?", arrayOf(id.toString())) }
    private fun encode(e: Expense) = "${e.amount}\n${e.category}\n${e.note}\n${e.day}".toByteArray(Charsets.UTF_8)
    private fun decode(b: ByteArray): Expense { val p = String(b, Charsets.UTF_8).split('\n'); return Expense(0, p[0].toLong(), p[1], p[2], p[3].toLong()) }
}

private class LocalCrypto {
    private val alias = "roozhesab-local-data-v1"
    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(alias, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setRandomizedEncryptionRequired(true).build())
        return gen.generateKey()
    }
    fun encrypt(data: ByteArray): ByteArray { val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.ENCRYPT_MODE, key()); val iv = c.iv; val enc = c.doFinal(data); return ByteBuffer.allocate(4 + iv.size + enc.size).putInt(iv.size).put(iv).put(enc).array() }
    fun decrypt(data: ByteArray): ByteArray { val b = ByteBuffer.wrap(data); val n = b.int; require(n in 12..16); val iv = ByteArray(n); b.get(iv); val enc = ByteArray(b.remaining()); b.get(enc); val c = Cipher.getInstance("AES/GCM/NoPadding"); c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv)); return c.doFinal(enc) }
}

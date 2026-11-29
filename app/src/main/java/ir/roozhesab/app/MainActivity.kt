package ir.roozhesab.app

import android.Manifest
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.Bundle
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var store: ExpenseStore
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ExpenseStore(this)
        setContent { MaterialTheme { ExpenseScreen(store, ::scanTodaySms) } }
    }

    private fun scanTodaySms(): ScanResult {
        val start = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }.timeInMillis
        val rows = mutableListOf<Triple<String?, String, Long>>()
        contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf("address", "body", "date"), "date >= ?", arrayOf(start.toString()), "date ASC")?.use { c ->
            while (c.moveToNext()) rows += Triple(c.getString(0), c.getString(1) ?: "", c.getLong(2))
        }
        val transferNotices = rows.mapNotNull { (_, body, time) -> SmsExpenseParser.isTransferNotice(body)?.let { it to time } }
        var added = 0; var ignored = 0
        rows.forEach { (sender, body, time) ->
            val candidate = SmsExpenseParser.parseDebit(sender, body, time) ?: run { ignored++; return@forEach }
            val isTransfer = transferNotices.any { (amount, transferTime) -> amount == candidate.amount && kotlin.math.abs(transferTime - time) <= 3 * 60_000L }
            if (isTransfer) { ignored++; return@forEach }
            if (store.insert(candidate.amount, "نیازمند دسته‌بندی", "برداشت بانکی", candidate.timestamp, candidate.fingerprint)) added++ else ignored++
        }
        return ScanResult(added, ignored)
    }
}

data class ScanResult(val added: Int, val ignored: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ExpenseScreen(store: ExpenseStore, scan: () -> ScanResult) {
    var expenses by remember { mutableStateOf(store.all()) }
    var showAdd by remember { mutableStateOf(false) }
    var scanResult by remember { mutableStateOf<String?>(null) }
    var showMonthly by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ExpenseStore.Expense?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { val r = scan(); expenses = store.all(); scanResult = "${r.added} هزینه جدید ثبت شد؛ ${r.ignored} پیامک نادیده گرفته شد." }
        else scanResult = "مجوز پیامک داده نشد؛ هیچ پیامی خوانده نشد."
    }
    val context = LocalContext.current
    val today = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY,0); set(java.util.Calendar.MINUTE,0); set(java.util.Calendar.SECOND,0); set(java.util.Calendar.MILLISECOND,0) }.timeInMillis
    val todayExpenses = expenses.filter { it.occurredAt >= today }
    val total = todayExpenses.sumOf { it.amount }
    Scaffold(topBar = { TopAppBar(title = { Text("روزحساب", fontWeight = FontWeight.Bold) }) }, floatingActionButton = { FloatingActionButton(onClick = { showAdd = true }) { Text("+") } }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp)) { Text("هزینه امروز", style = MaterialTheme.typography.titleMedium); Text(money(total), fontSize = 28.sp, fontWeight = FontWeight.Bold); Text("واحد مبلغ مطابق پیامک بانک", style = MaterialTheme.typography.bodySmall) }
            }
            Button(onClick = { if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) { val r=scan(); expenses=store.all(); scanResult="${r.added} هزینه جدید ثبت شد؛ ${r.ignored} پیامک نادیده گرفته شد." } else permission.launch(Manifest.permission.READ_SMS) }, modifier = Modifier.fillMaxWidth()) { Text("بررسی پیامک‌های امروز") }
            OutlinedButton(onClick = { showMonthly = true }, modifier = Modifier.fillMaxWidth()) { Text("گزارش ماه جاری") }
            Text("هزینه‌ها", fontWeight = FontWeight.Bold)
            if (expenses.isEmpty()) Text("هنوز هزینه‌ای ثبت نشده است.", modifier = Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(expenses, key = { it.id }) { e ->
                    Card(Modifier.fillMaxWidth()) { Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) { Text(e.note, fontWeight = FontWeight.SemiBold); Text("${e.category} • ${SimpleDateFormat("yyyy/MM/dd HH:mm", Locale("fa")).format(Date(e.occurredAt))}", style = MaterialTheme.typography.bodySmall); Text(money(e.amount), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold) }
                        TextButton(onClick = { pendingDelete = e }) { Text("حذف") }
                    } }
                }
            }
        }
    }
    if (showAdd) AddExpenseDialog(onDismiss = { showAdd = false }) { amount, category, note -> store.insert(amount, category, note, System.currentTimeMillis()); expenses=store.all(); showAdd=false }
    pendingDelete?.let { e -> AlertDialog(onDismissRequest={pendingDelete=null}, title={Text("حذف هزینه؟")}, confirmButton={TextButton(onClick={store.delete(e.id); expenses=store.all(); pendingDelete=null}){Text("حذف")}}, dismissButton={TextButton(onClick={pendingDelete=null}){Text("انصراف")}}) }
    if (showMonthly) {
        val monthStart = java.util.Calendar.getInstance().apply { set(java.util.Calendar.DAY_OF_MONTH, 1); set(java.util.Calendar.HOUR_OF_DAY,0); set(java.util.Calendar.MINUTE,0); set(java.util.Calendar.SECOND,0); set(java.util.Calendar.MILLISECOND,0) }.timeInMillis
        val monthItems = expenses.filter { it.occurredAt >= monthStart }
        val categorySummary = monthItems.groupBy { it.category }.entries.sortedByDescending { it.value.sumOf(ExpenseStore.Expense::amount) }
            .joinToString("\n") { (category, list) -> "$category: ${money(list.sumOf { it.amount })}" }
        AlertDialog(onDismissRequest={showMonthly=false}, title={Text("گزارش ماه جاری")}, text={Text("مجموع هزینه: ${money(monthItems.sumOf { it.amount })}\nتعداد: ${monthItems.size}\n\n${categorySummary.ifBlank { "هزینه‌ای ثبت نشده است." }}\n\nواحد مبلغ مطابق پیامک/ورودی کاربر است.")}, confirmButton={TextButton(onClick={showMonthly=false}){Text("بستن")}})
    }
    scanResult?.let { msg -> AlertDialog(onDismissRequest={scanResult=null}, confirmButton={TextButton(onClick={scanResult=null}){Text("باشه")}}, text={Text(msg)}) }
}


@Composable private fun AddExpenseDialog(onDismiss: () -> Unit, onSave: (Long,String,String)->Unit) {
    var amount by remember { mutableStateOf("") }; var category by remember { mutableStateOf("سایر") }; var note by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest=onDismiss, title={Text("ثبت هزینه")}, text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(amount, { amount=it.filter { ch -> ch.isDigit() }.map { ch -> when (ch) { in '۰'..'۹' -> (ch.code - '۰'.code + '0'.code).toChar(); in '٠'..'٩' -> (ch.code - '٠'.code + '0'.code).toChar(); else -> ch } }.joinToString("") }, label={Text("مبلغ")}, keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number), singleLine=true)
        OutlinedTextField(category, { category=it }, label={Text("دسته‌بندی")}, singleLine=true)
        OutlinedTextField(note, { note=it }, label={Text("شرح")}, singleLine=true)
    }}, confirmButton={TextButton(enabled=(amount.toLongOrNull() ?: 0)>0, onClick={onSave(amount.toLong(),category.ifBlank{"سایر"},note.ifBlank{"هزینه دستی"})}){Text("ثبت")}}, dismissButton={TextButton(onClick=onDismiss){Text("انصراف")}})
}
private fun money(v: Long) = String.format(Locale("fa"), "%,d", v)

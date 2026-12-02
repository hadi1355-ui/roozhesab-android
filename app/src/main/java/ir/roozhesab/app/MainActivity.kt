package ir.roozhesab.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Telephony
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ibm.icu.util.PersianCalendar
import java.util.Calendar
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var store: ExpenseStore
    private lateinit var settings: SettingsStore
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = ExpenseStore(this)
        settings = SettingsStore(this)
        setContent {
            var darkMode by remember { mutableStateOf(settings.isDarkTheme()) }
            val colors = if (darkMode) darkColorScheme(
                primary = Color(0xFF55D6CC),
                onPrimary = Color(0xFF003733),
                primaryContainer = Color(0xFF075B56),
                onPrimaryContainer = Color(0xFFB7F2EC),
                secondary = Color(0xFF9FCBC6),
                onSecondary = Color(0xFF073734),
                background = Color(0xFF101A22),
                onBackground = Color(0xFFE4EEF2),
                surface = Color(0xFF182630),
                onSurface = Color(0xFFE4EEF2),
                surfaceVariant = Color(0xFF263943),
                onSurfaceVariant = Color(0xFFB7C9CF),
                outline = Color(0xFF526B73)
            ) else lightColorScheme(
                primary = Color(0xFF183B63),
                onPrimary = Color.White,
                primaryContainer = Color(0xFFDCEAF5),
                onPrimaryContainer = Color(0xFF102B45),
                secondary = Color(0xFF087F80),
                onSecondary = Color.White,
                secondaryContainer = Color(0xFFC9F1EC),
                onSecondaryContainer = Color(0xFF073B3B),
                background = Color(0xFFF4F8FA),
                onBackground = Color(0xFF172B38),
                surface = Color(0xFFFFFFFF),
                onSurface = Color(0xFF172B38),
                surfaceVariant = Color(0xFFE8F0F3),
                onSurfaceVariant = Color(0xFF526873),
                outline = Color(0xFFB8C9D0)
            )
            MaterialTheme(colorScheme = colors) {
                ExpenseScreen(
                    store, settings,
                    { mappings -> scanTodaySms(mappings, settings.excludedSenders()) },
                    ::discoverSmsSenders,
                    darkMode,
                    { enabled -> settings.setDarkTheme(enabled); darkMode = enabled }
                )
            }
        }
    }

    private fun scanTodaySms(bankMappings: Map<String, String>, excludedSenders: Set<String>): ScanResult {
        val start = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        val rows = mutableListOf<Triple<String?, String, Long>>()
        contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf("address", "body", "date"), "date >= ?", arrayOf(start.toString()), "date ASC")?.use { c ->
            while (c.moveToNext()) rows += Triple(c.getString(0), c.getString(1) ?: "", c.getLong(2))
        }
        var added = 0
        var ignored = 0
        rows.forEach { (sender, body, time) ->
            // Transfer detection is deliberately local to this SMS. Never discard a debit
            // because a different message happened to contain the same amount nearby in time.
            val candidate = SmsExpenseParser.parseDebit(sender, body, time, bankMappings.keys, bankMappings, excludedSenders) ?: run { ignored++; return@forEach }
            val occurredAt = candidate.persianDate?.toTimestamp(candidate.timestamp) ?: candidate.timestamp
            if (store.upsertSms(candidate.amount, occurredAt, candidate.fingerprint, sender.orEmpty(), candidate.bankName)) added++ else ignored++
        }
        return ScanResult(added, ignored)
    }

    private fun discoverSmsSenders(): List<String> {
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val result = linkedSetOf<String>()
        contentResolver.query(Telephony.Sms.Inbox.CONTENT_URI, arrayOf("address"), null, null, "date DESC")?.use { c ->
            while (c.moveToNext() && result.size < 300) c.getString(0)?.trim()?.takeIf { it.isNotBlank() }?.let(result::add)
        }
        return result.toList()
    }
}

data class ScanResult(val added: Int, val ignored: Int)

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun ExpenseScreen(
    store: ExpenseStore, settings: SettingsStore,
    scan: (Map<String, String>) -> ScanResult,
    discoverSenders: () -> List<String>,
    darkMode: Boolean,
    onToggleTheme: (Boolean) -> Unit
) {
    var expenses by remember { mutableStateOf(store.all()) }
    var categories by remember { mutableStateOf(settings.categories()) }
    var banks by remember { mutableStateOf(settings.bankMappings()) }
    var excludedSenders by remember { mutableStateOf(settings.excludedSenders()) }
    var showAdd by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    var scanResult by remember { mutableStateOf<String?>(null) }
    var showMonthly by remember { mutableStateOf(false) }
    var selectedTab by remember { mutableIntStateOf(0) }
    var historyDate by remember {
        mutableLongStateOf(PersianCalendar().apply {
            timeInMillis = System.currentTimeMillis()
            add(PersianCalendar.DAY_OF_MONTH, -1)
        }.timeInMillis)
    }
    val initialHistoryCalendar = remember { PersianCalendar().apply { timeInMillis = historyDate } }
    var historyYear by remember { mutableStateOf(initialHistoryCalendar.get(PersianCalendar.YEAR).toString()) }
    var historyMonth by remember { mutableStateOf((initialHistoryCalendar.get(PersianCalendar.MONTH) + 1).toString()) }
    var historyDay by remember { mutableStateOf(initialHistoryCalendar.get(PersianCalendar.DAY_OF_MONTH).toString()) }
    var historyDateError by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<ExpenseStore.Expense?>(null) }
    var pendingEdit by remember { mutableStateOf<ExpenseStore.Expense?>(null) }
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) { val r = scan(banks); expenses = store.all(); scanResult = "${r.added} هزینه جدید ثبت شد؛ ${r.ignored} پیامک نادیده گرفته شد." }
        else scanResult = "مجوز پیامک داده نشد؛ هیچ پیامی خوانده نشد."
    }
    val today = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY,0); set(Calendar.MINUTE,0); set(Calendar.SECOND,0); set(Calendar.MILLISECOND,0) }.timeInMillis
    val tomorrow = Calendar.getInstance().apply { timeInMillis = today; add(Calendar.DAY_OF_MONTH, 1) }.timeInMillis
    val historyStart = PersianCalendar().apply {
        timeInMillis = historyDate
        set(PersianCalendar.HOUR_OF_DAY, 0); set(PersianCalendar.MINUTE, 0)
        set(PersianCalendar.SECOND, 0); set(PersianCalendar.MILLISECOND, 0)
    }.timeInMillis
    val historyEnd = PersianCalendar().apply { timeInMillis = historyStart; add(PersianCalendar.DAY_OF_MONTH, 1) }.timeInMillis
    fun setHistoryDate(value: Long) {
        historyDate = value
        val c = PersianCalendar().apply { timeInMillis = value }
        historyYear = c.get(PersianCalendar.YEAR).toString()
        historyMonth = (c.get(PersianCalendar.MONTH) + 1).toString()
        historyDay = c.get(PersianCalendar.DAY_OF_MONTH).toString()
        historyDateError = false
    }
    val visibleExpenses = if (selectedTab == 0) expenses.filter { it.occurredAt in today until tomorrow } else expenses.filter { it.occurredAt in historyStart until historyEnd }
    val total = visibleExpenses.sumOf { it.amount }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { TopAppBar(
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
            title = { Column { Text("روزحساب", fontWeight = FontWeight.Bold); Text("مدیریت هزینه‌ها", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) } },
            actions = {
                TextButton(onClick = { onToggleTheme(!darkMode) }) { Text(if (darkMode) "روشن" else "تیره") }
                TextButton(onClick = { showSettings = true }) { Text("تنظیمات") }
            }
        ) },
        floatingActionButton = { FloatingActionButton(onClick = { showAdd = true }) { Text("+") } }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("امروز") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("تاریخچه") })
            }
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                shape = RoundedCornerShape(26.dp),
                shadowElevation = 3.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(if (selectedTab == 0) "مجموع هزینه‌های امروز" else "مجموع هزینه‌های ${formatPersianDate(historyStart).substringBefore(' ')}", style = MaterialTheme.typography.titleSmall)
                    Text(money(total), fontSize = 25.sp, fontWeight = FontWeight.ExtraBold)
                    Text("ریال  •  ${visibleExpenses.size} تراکنش", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = .75f))
                }
            }
            if (selectedTab == 0) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
                        val r = scan(banks); expenses = store.all(); scanResult = "${r.added} هزینه جدید ثبت شد؛ ${r.ignored} پیامک نادیده گرفته شد."
                    } else permission.launch(Manifest.permission.READ_SMS)
                }, modifier = Modifier.weight(1f)) { Text("بررسی پیامک‌ها") }
                OutlinedButton(onClick = { showMonthly = true }, modifier = Modifier.weight(1f)) { Text("گزارش ماهانه") }
                }
            } else {
                Text("مرور و ویرایش هزینه‌های روزهای گذشته", style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(historyYear, { historyYear = it.filter(Char::isDigit) }, Modifier.weight(1.2f), label = { Text("سال") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    OutlinedTextField(historyMonth, { historyMonth = it.filter(Char::isDigit) }, Modifier.weight(0.8f), label = { Text("ماه") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    OutlinedTextField(historyDay, { historyDay = it.filter(Char::isDigit) }, Modifier.weight(0.8f), label = { Text("روز") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                }
                Button(onClick = {
                    val selected = persianDateTimestamp(historyYear, historyMonth, historyDay)
                    if (selected == null) historyDateError = true else setHistoryDate(selected)
                }, modifier = Modifier.fillMaxWidth()) { Text("نمایش هزینه‌های این تاریخ") }
                if (historyDateError) Text("تاریخ شمسی معتبر نیست.", color = MaterialTheme.colorScheme.error)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = {
                        val c = PersianCalendar().apply { timeInMillis = historyStart; add(PersianCalendar.DAY_OF_MONTH, -1) }
                        setHistoryDate(c.timeInMillis)
                    }) { Text("روز قبل") }
                    TextButton(onClick = {
                        val c = PersianCalendar().apply { timeInMillis = historyStart; add(PersianCalendar.DAY_OF_MONTH, 1) }
                        setHistoryDate(c.timeInMillis)
                    }) { Text("روز بعد") }
                }
            }
            Text(if (selectedTab == 0) "هزینه‌های امروز" else "هزینه‌های ${formatPersianDate(historyStart).substringBefore(' ')}", fontWeight = FontWeight.Bold)
            if (visibleExpenses.isEmpty()) Text("هزینه‌ای برای این بخش ثبت نشده است.", modifier = Modifier.fillMaxWidth().padding(24.dp), textAlign = TextAlign.Center)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visibleExpenses, key = { it.id }) { e ->
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
                    ) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(e.bankName.ifBlank { e.sender.ifBlank { e.note } }, fontWeight = FontWeight.SemiBold)
                                if (e.note.isNotBlank() && (e.bankName.isNotBlank() || e.sender.isNotBlank())) Text(e.note, style = MaterialTheme.typography.bodySmall)
                                Text("${e.category} • ${formatPersianDate(e.occurredAt)}", style = MaterialTheme.typography.bodySmall)
                                Text(money(e.amount), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                TextButton(onClick = { pendingEdit = e }) { Text(if (e.category == "نیازمند دسته‌بندی") "انتخاب دسته" else "ویرایش") }
                                TextButton(onClick = { pendingDelete = e }) { Text("حذف") }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showAdd) AddExpenseDialog(categories = categories, allowDate = selectedTab == 1, initialDate = historyDate, onDismiss = { showAdd = false }) { amount, category, note, at ->
        store.insert(amount, category, note, at); expenses = store.all(); showAdd = false
    }
    pendingEdit?.let { e -> EditExpenseDialog(expense = e, categories = categories, onDismiss = { pendingEdit = null }) { amount, category, note ->
        store.update(e.id, amount, category, note); expenses = store.all(); pendingEdit = null
    } }
    pendingDelete?.let { e -> AlertDialog(onDismissRequest = { pendingDelete = null }, title = { Text("حذف هزینه؟") }, confirmButton = { TextButton(onClick = { store.delete(e.id); expenses = store.all(); pendingDelete = null }) { Text("حذف") } }, dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("انصراف") } }) }
    if (showMonthly) {
        val monthStart = persianMonthStartMillis()
        val monthItems = expenses.filter { it.occurredAt >= monthStart }
        val categorySummary = monthItems.groupBy { it.category }.entries.sortedByDescending { it.value.sumOf(ExpenseStore.Expense::amount) }
            .joinToString("\n") { (category, list) -> "$category: ${money(list.sumOf { it.amount })}" }
        AlertDialog(onDismissRequest = { showMonthly = false }, title = { Text("گزارش ماه جاری") }, text = { Text("مجموع هزینه: ${money(monthItems.sumOf { it.amount })}\nتعداد: ${monthItems.size}\n\n${categorySummary.ifBlank { "هزینه‌ای ثبت نشده است." }}\n\nتمام مبالغ به ریال است.") }, confirmButton = { TextButton(onClick = { showMonthly = false }) { Text("بستن") } })
    }
    if (showSettings) SettingsDialog(
        categories = categories,
        banks = banks,
        excludedSenders = excludedSenders,
        discoverSenders = discoverSenders,
        onAddCategory = { settings.addCategory(it); categories = settings.categories() },
        onRemoveCategory = { settings.removeCategory(it); categories = settings.categories() },
        onSaveBank = { sender, name -> settings.saveBank(sender, name); banks = settings.bankMappings() },
        onRemoveBank = { settings.removeBank(it); banks = settings.bankMappings() },
        onSetExcluded = { sender, excluded -> settings.setSenderExcluded(sender, excluded); excludedSenders = settings.excludedSenders() },
        onDismiss = { showSettings = false }
    )
    scanResult?.let { msg -> AlertDialog(onDismissRequest = { scanResult = null }, confirmButton = { TextButton(onClick = { scanResult = null }) { Text("باشه") } }, text = { Text(msg) }) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun AddExpenseDialog(categories: List<String>, allowDate: Boolean, initialDate: Long, onDismiss: () -> Unit, onSave: (Long, String, String, Long) -> Unit) {
    var amount by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(categories.firstOrNull() ?: "سایر") }
    var categoryExpanded by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    val nowPersian = remember(initialDate) { PersianCalendar().apply { timeInMillis = initialDate } }
    var year by remember { mutableStateOf(nowPersian.get(PersianCalendar.YEAR).toString()) }
    var month by remember { mutableStateOf((nowPersian.get(PersianCalendar.MONTH) + 1).toString()) }
    var day by remember { mutableStateOf(nowPersian.get(PersianCalendar.DAY_OF_MONTH).toString()) }
    var dateError by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (allowDate) "ثبت هزینه در روز دیگر" else "ثبت هزینه") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(amount, { amount = groupedInput(it) }, label = { Text("مبلغ (ریال)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            ExposedDropdownMenuBox(expanded = categoryExpanded, onExpandedChange = { categoryExpanded = !categoryExpanded }) {
                OutlinedTextField(value = category, onValueChange = {}, readOnly = true, label = { Text("دسته‌بندی") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = categoryExpanded) }, modifier = Modifier.menuAnchor().fillMaxWidth())
                ExposedDropdownMenu(expanded = categoryExpanded, onDismissRequest = { categoryExpanded = false }) { categories.forEach { item -> DropdownMenuItem(text = { Text(item) }, onClick = { category = item; categoryExpanded = false }) } }
            }
            OutlinedTextField(note, { note = it }, label = { Text("شرح") }, singleLine = true)
            if (allowDate) {
                Text("تاریخ شمسی")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(year, { year = it.filter(Char::isDigit) }, Modifier.weight(1.3f), label = { Text("سال") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    OutlinedTextField(month, { month = it.filter(Char::isDigit) }, Modifier.weight(1f), label = { Text("ماه") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    OutlinedTextField(day, { day = it.filter(Char::isDigit) }, Modifier.weight(1f), label = { Text("روز") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                }
                if (dateError) Text("تاریخ شمسی معتبر نیست.", color = MaterialTheme.colorScheme.error)
            }
        }
    }, confirmButton = {
        TextButton(enabled = amountDigits(amount).toLongOrNull()?.let { it > 0 } == true, onClick = {
            val at = if (allowDate) persianDateTimestamp(year, month, day) else System.currentTimeMillis()
            if (at == null) dateError = true else onSave(amountDigits(amount).toLong(), category, note.ifBlank { "هزینه دستی" }, at)
        }) { Text("ثبت") }
    }, dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun EditExpenseDialog(expense: ExpenseStore.Expense, categories: List<String>, onDismiss: () -> Unit, onSave: (Long, String, String) -> Unit) {
    var amount by remember(expense.id) { mutableStateOf(groupedInput(expense.amount.toString())) }
    var category by remember(expense.id) { mutableStateOf(if (expense.category == "نیازمند دسته‌بندی") "" else expense.category) }
    var expanded by remember(expense.id) { mutableStateOf(false) }
    var note by remember(expense.id) { mutableStateOf(expense.note) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(if (expense.category == "نیازمند دسته‌بندی") "انتخاب دسته‌بندی هزینه" else "ویرایش هزینه") }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(amount, { amount = groupedInput(it) }, label = { Text("مبلغ (ریال)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = !expanded }) {
                OutlinedTextField(value = category.ifBlank { "انتخاب دسته‌بندی" }, onValueChange = {}, readOnly = true, label = { Text("دسته‌بندی") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) }, modifier = Modifier.menuAnchor().fillMaxWidth())
                ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) { categories.forEach { item -> DropdownMenuItem(text = { Text(item) }, onClick = { category = item; expanded = false }) } }
            }
            OutlinedTextField(note, { note = it }, label = { Text("شرح") }, singleLine = true)
        }
    }, confirmButton = { TextButton(enabled = amountDigits(amount).toLongOrNull()?.let { it > 0 } == true && category.isNotBlank(), onClick = { onSave(amountDigits(amount).toLong(), category, note.ifBlank { "هزینه بانکی" }) }) { Text("ذخیره") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("انصراف") } })
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun SettingsDialog(
    categories: List<String>, banks: Map<String, String>, excludedSenders: Set<String>, discoverSenders: () -> List<String>,
    onAddCategory: (String) -> Unit, onRemoveCategory: (String) -> Unit,
    onSaveBank: (String, String) -> Unit, onRemoveBank: (String) -> Unit, onSetExcluded: (String, Boolean) -> Unit, onDismiss: () -> Unit
) {
    var newCategory by remember { mutableStateOf("") }
    var senders by remember { mutableStateOf(emptyList<String>()) }
    var selectedSender by remember { mutableStateOf("") }
    var bankName by remember { mutableStateOf("") }
    var senderExpanded by remember { mutableStateOf(false) }
    var manualExcludedSender by remember { mutableStateOf("") }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("تنظیمات روزحساب") }, text = {
        Column(
            modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("دسته‌بندی هزینه‌ها", fontWeight = FontWeight.Bold)
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(newCategory, { newCategory = it }, Modifier.weight(1f), label = { Text("دسته جدید") }, singleLine = true)
                TextButton(onClick = { onAddCategory(newCategory); newCategory = "" }) { Text("افزودن") }
            }
            categories.forEach { cat -> Row(verticalAlignment = Alignment.CenterVertically) { Text(cat, Modifier.weight(1f)); TextButton(onClick = { onRemoveCategory(cat) }) { Text("حذف") } } }
            Divider()
            Text("سرشماره‌های پیامک", fontWeight = FontWeight.Bold)
            Text("ابتدا فهرست فرستنده‌های پیامک را بارگذاری کنید؛ همین فهرست برای تعیین سرشماره‌های بانکی و غیربانکی استفاده می‌شود.", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = {
                senders = discoverSenders().distinct().sorted()
                if (selectedSender.isBlank()) selectedSender = senders.firstOrNull().orEmpty()
            }, modifier = Modifier.fillMaxWidth()) { Text("بارگذاری / به‌روزرسانی سرشماره‌ها") }
            Text(
                if (senders.isEmpty()) "فهرست خالی است؛ اگر هنوز مجوز پیامک نداده‌اید، ابتدا از صفحه اصلی «بررسی پیامک‌ها» را بزنید و مجوز را تأیید کنید."
                else "${senders.size} سرشماره از پیامک‌ها پیدا شد.",
                style = MaterialTheme.typography.bodySmall
            )
            Divider()
            Text("سرشماره بانک‌ها", fontWeight = FontWeight.Bold)
            Text("برای فرستنده‌های بانکی، نام بانک را تعیین کنید.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(selectedSender, { selectedSender = it }, label = { Text("سرشماره پیامک (قابل ورود دستی)") }, singleLine = true)
            if (senders.isNotEmpty()) {
                ExposedDropdownMenuBox(expanded = senderExpanded, onExpandedChange = { senderExpanded = !senderExpanded }) {
                    OutlinedTextField(value = "انتخاب از فهرست سرشماره‌ها", onValueChange = {}, readOnly = true, label = { Text("فهرست پیامک‌های دریافتی") }, trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(senderExpanded) }, modifier = Modifier.menuAnchor().fillMaxWidth())
                    ExposedDropdownMenu(expanded = senderExpanded, onDismissRequest = { senderExpanded = false }) { senders.forEach { s -> DropdownMenuItem(text = { Text(s) }, onClick = { selectedSender = s; senderExpanded = false }) } }
                }
            }
            OutlinedTextField(bankName, { bankName = it }, label = { Text("نام بانک") }, singleLine = true)
            Button(onClick = { onSaveBank(selectedSender, bankName); bankName = "" }, enabled = selectedSender.isNotBlank() && bankName.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("ذخیره سرشماره بانک") }
            banks.forEach { (sender, name) -> Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(name); Text(sender, style = MaterialTheme.typography.bodySmall) }; TextButton(onClick = { onRemoveBank(sender) }) { Text("حذف") } } }
            Divider()
            Text("سرشماره‌های غیر بانکی", fontWeight = FontWeight.Bold)
            Text("مانند میلی و سایر کیف‌پول‌ها؛ پیامک‌های این سرشماره‌ها در بررسی هزینه‌ها نادیده گرفته می‌شوند.", style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = manualExcludedSender,
                onValueChange = { manualExcludedSender = it },
                label = { Text("افزودن دستی سرشماره، مثلاً میلی") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    onSetExcluded(manualExcludedSender.trim(), true)
                    manualExcludedSender = ""
                },
                enabled = manualExcludedSender.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text("افزودن به فهرست غیربانکی‌ها") }
            val knownSenders = (senders + banks.keys + excludedSenders).distinct().sorted()
            if (knownSenders.isEmpty()) {
                Text("برای دیدن سرشماره‌ها، دکمه بارگذاری بالاتر را بزنید یا یک سرشماره را دستی اضافه کنید.", style = MaterialTheme.typography.bodySmall)
            }
            knownSenders.forEach { sender ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(sender, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Checkbox(checked = excludedSenders.any { it == sender }, onCheckedChange = { onSetExcluded(sender, it) })
                    Text("غیربانکی", style = MaterialTheme.typography.labelSmall)
                }
            }
            Text("علامت‌گذاری فقط روی اسکن‌های بعدی اثر می‌گذارد؛ هزینه‌های ثبت‌شده قبلی حذف نمی‌شوند.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }, confirmButton = { TextButton(onClick = onDismiss) { Text("بستن") } })
}

private fun amountDigits(value: String): String = SmsExpenseParser.normalizeDigits(value).filter { it in '0'..'9' }
private fun groupedInput(value: String): String {
    val digits = amountDigits(value).trimStart('0').ifEmpty { if (amountDigits(value).isNotEmpty()) "0" else "" }
    return digits.reversed().chunked(3).joinToString(",").reversed()
}
private fun money(v: Long) = String.format(Locale("fa"), "%,d", v)

private fun persianDateTimestamp(yearText: String, monthText: String, dayText: String): Long? {
    val y = SmsExpenseParser.normalizeDigits(yearText).toIntOrNull() ?: return null
    val m = SmsExpenseParser.normalizeDigits(monthText).toIntOrNull() ?: return null
    val d = SmsExpenseParser.normalizeDigits(dayText).toIntOrNull() ?: return null
    if (m !in 1..12 || d !in 1..31 || y !in 1300..1500) return null
    val cal = PersianCalendar().apply { clear(); set(PersianCalendar.YEAR, y); set(PersianCalendar.MONTH, m - 1); set(PersianCalendar.DAY_OF_MONTH, d); set(PersianCalendar.HOUR_OF_DAY, 12) }
    if (cal.get(PersianCalendar.YEAR) != y || cal.get(PersianCalendar.MONTH) != m - 1 || cal.get(PersianCalendar.DAY_OF_MONTH) != d) return null
    return cal.timeInMillis
}

private fun SmsExpenseParser.PersianDateParts.toTimestamp(fallbackTimestamp: Long): Long {
    val current = PersianCalendar().apply { timeInMillis = fallbackTimestamp }
    val resolvedYear = year ?: current.get(PersianCalendar.YEAR)
    return PersianCalendar().apply { clear(); set(PersianCalendar.YEAR, resolvedYear); set(PersianCalendar.MONTH, month - 1); set(PersianCalendar.DAY_OF_MONTH, day); set(PersianCalendar.HOUR_OF_DAY, hour); set(PersianCalendar.MINUTE, minute); set(PersianCalendar.SECOND, second); set(PersianCalendar.MILLISECOND, 0) }.timeInMillis
}

private fun formatPersianDate(timestamp: Long): String {
    val c = PersianCalendar().apply { timeInMillis = timestamp }
    return String.format(Locale("fa"), "%04d/%02d/%02d %02d:%02d", c.get(PersianCalendar.YEAR), c.get(PersianCalendar.MONTH) + 1, c.get(PersianCalendar.DAY_OF_MONTH), c.get(PersianCalendar.HOUR_OF_DAY), c.get(PersianCalendar.MINUTE))
}

private fun persianMonthStartMillis(): Long = PersianCalendar().apply { set(PersianCalendar.DAY_OF_MONTH, 1); set(PersianCalendar.HOUR_OF_DAY, 0); set(PersianCalendar.MINUTE, 0); set(PersianCalendar.SECOND, 0); set(PersianCalendar.MILLISECOND, 0) }.timeInMillis

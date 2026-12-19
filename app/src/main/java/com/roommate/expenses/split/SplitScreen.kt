package com.roommate.expenses.split

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.DatePicker
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val SplitPurple = Color(0xFF6C4AB0)
private val SplitPale = Color(0xFFF1EBFA)

fun fmtMinor(minor: Long, code: String) = Money.format(minor, code)
private fun dateText(at: Long): String = SimpleDateFormat("dd MMM yyyy", Locale("en", "IN")).format(Date(at))
private fun moneyTextInput(minor: Long, code: String): String = Money.minorToText(minor, Currencies.byCode(code))

internal fun openDatePicker(context: Context, initial: Long, onPicked: (Long) -> Unit) {
    val c = Calendar.getInstance().apply { timeInMillis = initial }
    DatePickerDialog(context, { _: DatePicker, y: Int, m: Int, d: Int ->
        val picked = Calendar.getInstance().apply { set(y, m, d, 12, 0, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        onPicked(picked)
    }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).show()
}

private fun shareText(context: Context, text: String, chooser: String) {
    val intent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, text) }
    context.startActivity(Intent.createChooser(intent, chooser))
}

private fun shareCsv(context: Context, groupName: String, fileLabel: String, csv: String, onMessage: (String) -> Unit) {
    try {
        val safe = groupName.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "group" }
        val file = File(context.cacheDir, "${safe}_$fileLabel.csv")
        FileOutputStream(file).use { it.write(csv.toByteArray(Charsets.UTF_8)) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "$groupName $fileLabel")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share CSV"))
    } catch (e: Exception) {
        onMessage(e.message ?: "Could not share CSV")
    }
}

@Composable
internal fun ReceiptThumb(url: String, localUri: Uri?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bitmap by remember(url, localUri) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url, localUri) {
        bitmap = withContext(Dispatchers.IO) {
            try {
                val stream = when {
                    localUri != null -> context.contentResolver.openInputStream(localUri)
                    url.isNotBlank() -> java.net.URL(url).openStream()
                    else -> null
                }
                stream?.use { BitmapFactory.decodeStream(it) }
            } catch (_: Exception) { null }
        }
    }
    val bmp = bitmap
    if (bmp != null) {
        Image(bmp.asImageBitmap(), contentDescription = "Receipt", modifier = modifier.clip(RoundedCornerShape(10.dp)), contentScale = ContentScale.Crop)
    } else {
        Box(modifier.background(SplitPale, RoundedCornerShape(10.dp)), contentAlignment = Alignment.Center) {
            Text("Receipt", style = MaterialTheme.typography.labelSmall, color = SplitPurple)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitScreen(uid: String, displayName: String, modifier: Modifier = Modifier, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    var groupIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var groups by remember { mutableStateOf<Map<String, SplitGroupData>>(emptyMap()) }
    var selectedGroupId by remember { mutableStateOf<String?>(null) }
    var section by remember { mutableStateOf("Balances") }
    var showCreate by remember { mutableStateOf(false) }
    var showJoin by remember { mutableStateOf(false) }
    var showExpenseEditor by remember { mutableStateOf(false) }
    var editingExpense by remember { mutableStateOf<SplitExpense?>(null) }
    var showRecurringEditor by remember { mutableStateOf(false) }
    var editingRule by remember { mutableStateOf<RecurringRule?>(null) }
    var settlePrefill by remember { mutableStateOf<DebtTransfer?>(null) }
    var showSettleDialog by remember { mutableStateOf(false) }
    val generatedFor = remember { mutableStateListOf<String>() }

    DisposableEffect(uid) {
        if (uid.isBlank()) {
            onDispose { }
        } else {
            val idsListener = object : ValueEventListener {
                override fun onDataChange(s: DataSnapshot) {
                    groupIds = s.children.mapNotNull { it.key }
                }
                override fun onCancelled(e: DatabaseError) { onMessage(e.message) }
            }
            val idsRef = SplitRepository.userGroupsRef(uid)
            idsRef.keepSynced(true)
            idsRef.addValueEventListener(idsListener)
            onDispose {
                idsRef.removeEventListener(idsListener)
            }
        }
    }

    LaunchedEffect(groupIds) {
        // Manage per-group listeners here via a registry kept in composition.
        // (DisposableEffect above handles cleanup through `listeners` captured per effect run.)
        // We attach in a nested effect keyed by groupIds using remember maps below.
    }

    // Per-group listeners
    val groupListeners = remember { mutableMapOf<String, Pair<com.google.firebase.database.DatabaseReference, ValueEventListener>>() }
    DisposableEffect(groupIds) {
        groupListeners.keys.filter { it !in groupIds }.forEach { gid ->
            groupListeners.remove(gid)?.let { (ref, l) -> ref.removeEventListener(l) }
            groups = groups - gid
        }
        groupIds.filter { it !in groupListeners }.forEach { gid ->
            val ref = SplitRepository.groupRef(gid)
            ref.keepSynced(true)
            val listener = object : ValueEventListener {
                override fun onDataChange(s: DataSnapshot) {
                    if (!s.exists()) {
                        groups = groups - gid
                        return
                    }
                    val parsed = SplitRepository.parseGroup(gid, s)
                    groups = groups + (gid to parsed)
                }
                override fun onCancelled(e: DatabaseError) { onMessage(e.message) }
            }
            groupListeners[gid] = ref to listener
            ref.addValueEventListener(listener)
        }
        onDispose {
            groupListeners.values.forEach { (ref, l) -> ref.removeEventListener(l) }
            groupListeners.clear()
        }
    }

    LaunchedEffect(Unit) { SplitReminderWorker.schedule(context) }

    val groupList = groupIds.mapNotNull { groups[it] }
        .sortedWith(compareBy({ it.info.archived }, { it.info.name.lowercase(Locale.getDefault()) }))

    // Generate due recurring bills once per group when first seen.
    LaunchedEffect(groupList.map { it.id }) {
        groupList.filter { it.id !in generatedFor }.forEach { g ->
            generatedFor += g.id
            withContext(Dispatchers.IO) {
                try { SplitRepository.generateDueRecurringBlocking(g.id, g, "RoomMate Expenses") } catch (_: Exception) { }
            }
        }
    }

    val selected = selectedGroupId?.let { groups[it] }

    if (selected == null) {
        SplitGroupsList(
            modifier = modifier, uid = uid, groups = groupList,
            onCreate = { showCreate = true }, onJoin = { showJoin = true },
            onOpen = { gid -> selectedGroupId = gid; section = "Balances" },
            onMessage = onMessage
        )
    } else {
        SplitGroupDetail(
            modifier = modifier, uid = uid, displayName = displayName, group = selected,
            section = section, onSection = { section = it },
            onBack = { selectedGroupId = null },
            onAddExpense = { editingExpense = null; showExpenseEditor = true },
            onEditExpense = { editingExpense = it; showExpenseEditor = true },
            onAddRecurring = { editingRule = null; showRecurringEditor = true },
            onEditRecurring = { editingRule = it; showRecurringEditor = true },
            onSettle = { settlePrefill = it; showSettleDialog = true },
            onMessage = onMessage
        )
    }

    if (showCreate) {
        CreateGroupDialog(uid, displayName, onDismiss = { showCreate = false }, onDone = { err ->
            showCreate = false
            if (err == null) onMessage("Group created") else onMessage(err)
        })
    }
    if (showJoin) {
        JoinGroupDialog(uid, displayName, onDismiss = { showJoin = false }, onDone = { err ->
            showJoin = false
            if (err == null) onMessage("Welcome to the group!") else onMessage(err)
        })
    }
    val sel = selected
    if (showExpenseEditor && sel != null) {
        ExpenseEditorDialog(
            group = sel, uid = uid, displayName = displayName, existing = editingExpense,
            onDismiss = { showExpenseEditor = false; editingExpense = null },
            onSaved = { msg -> showExpenseEditor = false; editingExpense = null; onMessage(msg) }
        )
    }
    if (showRecurringEditor && sel != null) {
        RecurringEditorDialog(
            group = sel, uid = uid, displayName = displayName, existing = editingRule,
            onDismiss = { showRecurringEditor = false; editingRule = null },
            onSaved = { msg -> showRecurringEditor = false; editingRule = null; onMessage(msg) }
        )
    }
    if (showSettleDialog && sel != null) {
        SettleDialog(
            group = sel, uid = uid, displayName = displayName, prefill = settlePrefill,
            onDismiss = { showSettleDialog = false; settlePrefill = null },
            onSaved = { msg -> showSettleDialog = false; settlePrefill = null; onMessage(msg) }
        )
    }
}

@Composable
private fun SplitGroupsList(
    modifier: Modifier, uid: String, groups: List<SplitGroupData>,
    onCreate: () -> Unit, onJoin: () -> Unit, onOpen: (String) -> Unit, onMessage: (String) -> Unit
) {
    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SplitPale), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("SPLITWISE-STYLE GROUPS", color = SplitPurple, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text("Split expenses, settle up fairly", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = SplitPurple)
                    Text("Create a group for a trip, flat, or event. Add expenses, see who owes whom, and settle over UPI.", color = Color.DarkGray)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCreate, modifier = Modifier.weight(1f).height(50.dp)) { Text("Create group") }
                OutlinedButton(onClick = onJoin, modifier = Modifier.weight(1f).height(50.dp)) { Text("Join group") }
            }
        }
        if (groups.isEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("No split groups yet", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                        Text("Create your first group or join one with an invite code.", color = Color.Gray)
                    }
                }
            }
        }
        items(groups, key = { it.id }) { g ->
            val balances = remember(g.id, g.expenses, g.settlements) { BalanceCalculator.balances(g) }
            val mine = balances.firstOrNull { it.uid == uid }
            Card(shape = RoundedCornerShape(18.dp), modifier = Modifier.clickable { onOpen(g.id) }) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(g.info.name.ifBlank { "Group" }, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                        if (g.info.archived) AssistChip(onClick = {}, label = { Text("Archived") })
                    }
                    Text("${g.members.size} members · Base currency ${g.info.baseCurrency} · ${g.expenses.size} expenses", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                    if (mine != null) {
                        val txt = when {
                            mine.netMinor > 0 -> "You are owed ${fmtMinor(mine.netMinor, g.info.baseCurrency)}"
                            mine.netMinor < 0 -> "You owe ${fmtMinor(-mine.netMinor, g.info.baseCurrency)}"
                            else -> "All settled up"
                        }
                        val col = when {
                            mine.netMinor > 0 -> Color(0xFF1B7A43)
                            mine.netMinor < 0 -> Color(0xFFB3261E)
                            else -> Color.Gray
                        }
                        Text(txt, color = col, fontWeight = FontWeight.SemiBold)
                    }
                    Text("Tap to open", color = SplitPurple, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun CreateGroupDialog(uid: String, displayName: String, onDismiss: () -> Unit, onDone: (String?) -> Unit) {
    var name by remember { mutableStateOf("") }
    var currency by remember { mutableStateOf("INR") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create split group") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Group name") }, placeholder = { Text("e.g. Goa Trip, Flat 302") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Base currency", fontWeight = FontWeight.SemiBold)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Currencies.ALL.forEach { c ->
                        FilterChip(selected = currency == c.code, onClick = { currency = c.code }, label = { Text("${c.symbol} ${c.code}") })
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = !busy, onClick = {
                if (name.isBlank()) return@Button
                busy = true
                SplitRepository.createGroup(name, currency, uid, displayName) { err -> busy = false; onDone(err) }
            }) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun JoinGroupDialog(uid: String, displayName: String, onDismiss: () -> Unit, onDone: (String?) -> Unit) {
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Join split group") },
        text = {
            OutlinedTextField(code, { code = it.filter { c -> c.isDigit() }.take(6) }, label = { Text("6-digit invite code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = {
            Button(enabled = !busy && code.length == 6, onClick = {
                busy = true
                SplitRepository.joinGroupByCode(code, uid, displayName) { err -> busy = false; onDone(err) }
            }) { Text("Join") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun SplitGroupDetail(
    modifier: Modifier, uid: String, displayName: String, group: SplitGroupData,
    section: String, onSection: (String) -> Unit, onBack: () -> Unit,
    onAddExpense: () -> Unit, onEditExpense: (SplitExpense) -> Unit,
    onAddRecurring: () -> Unit, onEditRecurring: (RecurringRule) -> Unit,
    onSettle: (DebtTransfer?) -> Unit, onMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val balances = remember(group.id, group.expenses, group.settlements, group.members) { BalanceCalculator.balances(group) }
    val isCreator = group.info.createdBy == uid
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("← Groups") }
            Column(Modifier.weight(1f)) {
                Text(group.info.name.ifBlank { "Group" }, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                Text("${group.members.size} members · ${group.info.baseCurrency}", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            }
            if (group.info.inviteCode.isNotBlank()) {
                TextButton(onClick = { shareText(context, "Join my RoomMate Expenses split group \"${group.info.name}\" with code ${group.info.inviteCode}", "Share invite") }) { Text("Invite") }
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf("Balances", "Expenses", "Settle", "Recurring", "Activity", "Members").forEach { s ->
                FilterChip(selected = section == s, onClick = { onSection(s) }, label = { Text(s) })
            }
        }
        when (section) {
            "Expenses" -> SplitExpensesSection(group, uid, balances, onAddExpense, onEditExpense, onMessage, Modifier.weight(1f))
            "Settle" -> SplitSettleSection(group, uid, balances, onSettle, onMessage, Modifier.weight(1f))
            "Recurring" -> SplitRecurringSection(group, uid, balances, onAddRecurring, onEditRecurring, onMessage, Modifier.weight(1f))
            "Activity" -> SplitActivitySection(group, Modifier.weight(1f))
            "Members" -> SplitMembersSection(group, uid, displayName, balances, onMessage, Modifier.weight(1f))
            else -> SplitBalancesSection(group, uid, balances, isCreator, onSettle, onMessage, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SplitBalancesSection(
    group: SplitGroupData, uid: String, balances: List<MemberBalance>, isCreator: Boolean,
    onSettle: (DebtTransfer?) -> Unit, onMessage: (String) -> Unit, modifier: Modifier
) {
    val context = LocalContext.current
    val mine = balances.firstOrNull { it.uid == uid }
    val transfers = remember(balances, group.info.simplifyDebts) {
        if (group.info.simplifyDebts) BalanceCalculator.simplify(balances) else balances.filter { it.netMinor < 0 }
            .map { DebtTransfer(it.uid, balances.filter { b -> b.netMinor > 0 }.maxByOrNull { b -> b.netMinor }?.uid ?: "", -it.netMinor) }
            .filter { it.toUid.isNotBlank() && it.amountMinor > 0 }
    }
    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SplitPale), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("YOUR BALANCE · ${group.info.baseCurrency}", color = SplitPurple, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    when {
                        mine == null -> Text("—", style = MaterialTheme.typography.headlineSmall)
                        mine.netMinor > 0 -> {
                            Text("You are owed ${fmtMinor(mine.netMinor, group.info.baseCurrency)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = SplitPurple)
                            Text("Others owe you this amount in total.", color = Color.DarkGray)
                        }
                        mine.netMinor < 0 -> {
                            Text("You owe ${fmtMinor(-mine.netMinor, group.info.baseCurrency)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = Color(0xFFB3261E))
                            Text("Settle up from the Settle tab.", color = Color.DarkGray)
                        }
                        else -> {
                            Text("All settled up", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = SplitPurple)
                            Text("Nobody owes anyone in this group.", color = Color.DarkGray)
                        }
                    }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Simplify debts", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Switch(checked = group.info.simplifyDebts, onCheckedChange = { v ->
                    if (!isCreator) onMessage("Only the group creator can change this") else {
                        SplitRepository.setSimplifyDebts(group.id, v); onMessage(if (v) "Debt simplification on" else "Debt simplification off")
                    }
                })
            }
            Text(if (group.info.simplifyDebts) "Balances are grouped into the fewest payments." else "Balances show each person's net amount.", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
        item { Text("Who owes whom", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        if (transfers.isEmpty()) {
            item { Card(shape = RoundedCornerShape(16.dp)) { Text("Nothing to settle. Everyone is balanced.", Modifier.padding(16.dp)) } }
        }
        items(transfers, key = { "${it.fromUid}-${it.toUid}-${it.amountMinor}" }) { t ->
            Card(shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${group.memberName(t.fromUid)} → ${group.memberName(t.toUid)}", fontWeight = FontWeight.SemiBold)
                        Text(fmtMinor(t.amountMinor, group.info.baseCurrency), color = SplitPurple, fontWeight = FontWeight.Bold)
                    }
                    Button(onClick = { onSettle(t) }) { Text("Settle") }
                    Spacer(Modifier.width(6.dp))
                    OutlinedButton(onClick = {
                        shareText(context, "Hi ${group.memberName(t.fromUid)}, you owe ${fmtMinor(t.amountMinor, group.info.baseCurrency)} to ${group.memberName(t.toUid)} in \"${group.info.name}\". Please settle up when you can.", "Remind")
                    }) { Text("Remind") }
                }
            }
        }
        item { Text("Member balances", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(balances, key = { it.uid }) { b ->
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row {
                        Text(b.name + if (b.uid == uid) " (You)" else "", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(
                            when { b.netMinor > 0 -> "+${fmtMinor(b.netMinor, group.info.baseCurrency)}"; b.netMinor < 0 -> "−${fmtMinor(-b.netMinor, group.info.baseCurrency)}"; else -> "Settled" },
                            fontWeight = FontWeight.Bold,
                            color = when { b.netMinor > 0 -> Color(0xFF1B7A43); b.netMinor < 0 -> Color(0xFFB3261E); else -> Color.Gray }
                        )
                    }
                    Text("Paid ${fmtMinor(b.paidMinor, group.info.baseCurrency)} · Owes ${fmtMinor(b.owedMinor, group.info.baseCurrency)} · Settled ${fmtMinor(b.settledMinor, group.info.baseCurrency)}", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { shareCsv(context, group.info.name, "expenses", CsvExporter.expensesCsv(group), onMessage) }, modifier = Modifier.weight(1f)) { Text("Export expenses CSV") }
                OutlinedButton(onClick = { shareCsv(context, group.info.name, "balances", CsvExporter.balancesCsv(group, balances), onMessage) }, modifier = Modifier.weight(1f)) { Text("Export balances CSV") }
            }
        }
    }
}

@Composable
private fun SplitExpensesSection(
    group: SplitGroupData, uid: String, balances: List<MemberBalance>,
    onAddExpense: () -> Unit, onEditExpense: (SplitExpense) -> Unit, onMessage: (String) -> Unit, modifier: Modifier
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf("All") }
    var monthOffset by remember { mutableStateOf(0) } // 0 = this month filter off? use null via Int.MAX sentinel
    var monthFilterEnabled by remember { mutableStateOf(false) }
    var expenseToDelete by remember { mutableStateOf<SplitExpense?>(null) }

    val cal = Calendar.getInstance()
    val targetYearMonth = Calendar.getInstance().apply { add(Calendar.MONTH, monthOffset) }
    fun inMonth(at: Long): Boolean {
        if (!monthFilterEnabled) return true
        val c = Calendar.getInstance().apply { timeInMillis = at }
        return c.get(Calendar.YEAR) == targetYearMonth.get(Calendar.YEAR) && c.get(Calendar.MONTH) == targetYearMonth.get(Calendar.MONTH)
    }
    val filtered = group.expenses.filter { e ->
        inMonth(e.date) &&
            (categoryFilter == "All" || e.category == categoryFilter) &&
            (search.isBlank() || e.description.contains(search.trim(), true) || e.notes.contains(search.trim(), true) ||
                group.memberName(e.createdBy).contains(search.trim(), true) ||
                e.paidBy.keys.any { group.memberName(it).contains(search.trim(), true) })
    }
    val monthExpenses = group.expenses.filter { e ->
        val c = Calendar.getInstance().apply { timeInMillis = e.date }
        c.get(Calendar.YEAR) == cal.get(Calendar.YEAR) && c.get(Calendar.MONTH) == cal.get(Calendar.MONTH)
    }
    val categoryTotals = monthExpenses.groupBy { it.category }.mapValues { entry -> entry.value.sumOf { it.baseAmountMinor } }
    val maxCat = (categoryTotals.values.maxOrNull() ?: 1L).coerceAtLeast(1L)
    val categories = listOf("All") + group.expenses.map { it.category }.distinct().sorted()

    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = SplitPale), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("GROUP SPENDING · THIS MONTH", color = SplitPurple, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text(fmtMinor(monthExpenses.sumOf { it.baseAmountMinor }, group.info.baseCurrency), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.ExtraBold, color = SplitPurple)
                    Text("${monthExpenses.size} expense entries", color = Color.DarkGray)
                }
            }
        }
        if (categoryTotals.isNotEmpty()) {
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Spending by category · this month", fontWeight = FontWeight.Bold)
                        categoryTotals.entries.sortedByDescending { it.value }.forEach { (cat, total) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(cat, modifier = Modifier.width(90.dp), style = MaterialTheme.typography.bodySmall)
                                Box(Modifier.weight(1f).height(12.dp).background(Color(0xFFE8E0F5), RoundedCornerShape(6.dp))) {
                                    Box(Modifier.fillMaxWidth((total.toFloat() / maxCat.toFloat()).coerceIn(0.02f, 1f)).height(12.dp).background(SplitPurple, RoundedCornerShape(6.dp)))
                                }
                                Text(fmtMinor(total, group.info.baseCurrency), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        item { Button(onClick = onAddExpense, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("+ Add expense") } }
        item {
            OutlinedTextField(search, { search = it }, label = { Text("Search description, member…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    categories.forEach { c ->
                        FilterChip(selected = categoryFilter == c, onClick = { categoryFilter = c }, label = { Text(c) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(selected = !monthFilterEnabled, onClick = { monthFilterEnabled = false }, label = { Text("All time") })
                    FilterChip(selected = monthFilterEnabled, onClick = { monthFilterEnabled = true }, label = { Text("Month filter") })
                    if (monthFilterEnabled) {
                        TextButton(onClick = { monthOffset -= 1 }) { Text("‹") }
                        Text(SimpleDateFormat("MMM yyyy", Locale("en", "IN")).format(targetYearMonth.time), fontWeight = FontWeight.Bold)
                        TextButton(onClick = { monthOffset += 1 }) { Text("›") }
                    }
                }
                OutlinedButton(onClick = { shareCsv(context, group.info.name, "settlements", CsvExporter.settlementsCsv(group), onMessage) }, modifier = Modifier.fillMaxWidth()) { Text("Export settlements CSV") }
            }
        }
        item { Text("Expenses (${filtered.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(filtered, key = { it.id }) { e ->
            val canManage = e.createdBy == uid || group.info.createdBy == uid
            val myShare = e.splits[uid] ?: 0L
            Card(shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.Top) {
                    if (e.receiptUrl.isNotBlank()) {
                        ReceiptThumb(e.receiptUrl, null, Modifier.size(56.dp).clickable {
                            try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.receiptUrl))) } catch (_: Exception) { onMessage("Could not open receipt") }
                        })
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row {
                            Text(e.description, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(fmtMinor(e.baseAmountMinor, group.info.baseCurrency), fontWeight = FontWeight.Bold, color = SplitPurple)
                                if (e.currency != group.info.baseCurrency) Text("${moneyTextInput(e.amountMinor, e.currency)} ${e.currency}", color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Text("${e.category} · ${dateText(e.date)}", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                        val paidText = e.paidBy.entries.joinToString(", ") { (p, v) -> "${group.memberName(p)} paid ${fmtMinor(v, group.info.baseCurrency)}" }
                        Text(paidText, style = MaterialTheme.typography.bodySmall)
                        if (myShare > 0) Text("Your share: ${fmtMinor(myShare, group.info.baseCurrency)}", color = SplitPurple, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        if (e.notes.isNotBlank()) Text(e.notes, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
                        if (canManage) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { onEditExpense(e) }) { Text("Edit") }
                                TextButton(onClick = { expenseToDelete = e }) { Text("Delete", color = Color.Red) }
                            }
                        }
                    }
                }
            }
        }
        if (filtered.isEmpty()) item {
            Card(shape = RoundedCornerShape(16.dp)) { Text("No expenses match. Add the first expense for this group.", Modifier.padding(16.dp)) }
        }
    }

    expenseToDelete?.let { e ->
        AlertDialog(
            onDismissRequest = { expenseToDelete = null },
            title = { Text("Delete expense?") },
            text = { Text("Delete \"${e.description}\" (${fmtMinor(e.baseAmountMinor, group.info.baseCurrency)})? This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    val path = e.receiptPath
                    SplitRepository.deleteExpense(group.id, e, uid, group.memberName(uid)) { err ->
                        if (err == null) { if (path.isNotBlank()) SplitRepository.deleteReceiptFile(path); expenseToDelete = null; onMessage("Expense deleted") }
                        else onMessage(err)
                    }
                }) { Text("Delete", color = Color.Red) }
            },
            dismissButton = { TextButton(onClick = { expenseToDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SplitSettleSection(
    group: SplitGroupData, uid: String, balances: List<MemberBalance>,
    onSettle: (DebtTransfer?) -> Unit, onMessage: (String) -> Unit, modifier: Modifier
) {
    var settlementToDelete by remember { mutableStateOf<Settlement?>(null) }
    val transfers = remember(balances, group.info.simplifyDebts) {
        if (group.info.simplifyDebts) BalanceCalculator.simplify(balances)
        else balances.filter { it.netMinor < 0 }.mapNotNull { d ->
            val c = balances.filter { it.netMinor > 0 }.maxByOrNull { it.netMinor } ?: return@mapNotNull null
            DebtTransfer(d.uid, c.uid, -d.netMinor)
        }
    }
    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Settle up", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
        item {
            Button(onClick = { onSettle(null) }, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("Record a settlement") }
        }
        if (transfers.isEmpty()) {
            item { Card(shape = RoundedCornerShape(16.dp)) { Text("All settled. Nobody owes anything right now.", Modifier.padding(16.dp)) } }
        }
        items(transfers, key = { "t-${it.fromUid}-${it.toUid}" }) { t ->
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${group.memberName(t.fromUid)} pays ${group.memberName(t.toUid)}", fontWeight = FontWeight.SemiBold)
                    Text(fmtMinor(t.amountMinor, group.info.baseCurrency), color = SplitPurple, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onSettle(t) }) { Text("Settle") }
                    }
                }
            }
        }
        item { Text("Settlement history (${group.settlements.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
        items(group.settlements, key = { it.id }) { s ->
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${group.memberName(s.fromUid)} → ${group.memberName(s.toUid)} · ${fmtMinor(s.amountMinor, s.currency)}", fontWeight = FontWeight.SemiBold)
                    Text("${s.method} · ${dateText(s.date)}" + if (s.note.isNotBlank()) " · ${s.note}" else "", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                    if (s.createdBy == uid || s.fromUid == uid || s.toUid == uid) {
                        TextButton(onClick = { settlementToDelete = s }) { Text("Delete record", color = Color.Red) }
                    }
                }
            }
        }
        if (group.settlements.isEmpty()) item { Text("No settlements recorded yet.", color = Color.Gray) }
    }
    settlementToDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { settlementToDelete = null },
            title = { Text("Delete settlement?") },
            text = { Text("Remove this settlement record? Balances will update.") },
            confirmButton = {
                TextButton(onClick = {
                    SplitRepository.deleteSettlement(group.id, s, uid, group.memberName(uid)) { err ->
                        if (err == null) { settlementToDelete = null; onMessage("Settlement removed") } else onMessage(err)
                    }
                }) { Text("Delete", color = Color.Red) }
            },
            dismissButton = { TextButton(onClick = { settlementToDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SplitRecurringSection(
    group: SplitGroupData, uid: String, balances: List<MemberBalance>,
    onAddRecurring: () -> Unit, onEditRecurring: (RecurringRule) -> Unit, onMessage: (String) -> Unit, modifier: Modifier
) {
    val context = LocalContext.current
    var ruleToDelete by remember { mutableStateOf<RecurringRule?>(null) }
    var runningNow by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Recurring bills", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
        item { Text("Rent, WiFi, cook, maid and other bills that repeat. RoomMate generates each one automatically once per period.", color = Color.Gray) }
        item { Button(onClick = onAddRecurring, modifier = Modifier.fillMaxWidth().height(50.dp)) { Text("+ Add recurring bill") } }
        items(group.recurring, key = { it.id }) { rule ->
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(rule.title, fontWeight = FontWeight.SemiBold)
                            Text("${fmtMinor(Money.convertMinor(rule.amountMinor, rule.exchangeRateToBase), group.info.baseCurrency)} · ${rule.frequency.lowercase(Locale.ROOT)}${if (rule.interval > 1) " every ${rule.interval}" else ""} · ${rule.category}", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                            Text("Next: ${dateText(rule.nextRunAt)} · Paid by ${group.memberName(rule.paidByUid)}", style = MaterialTheme.typography.bodySmall, color = SplitPurple)
                        }
                        Switch(checked = rule.active, onCheckedChange = { v ->
                            val updated = rule.copy(active = v)
                            SplitRepository.saveRecurring(group.id, updated, uid, group.memberName(uid)) { err -> if (err != null) onMessage(err) }
                        })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onEditRecurring(rule) }) { Text("Edit") }
                        TextButton(enabled = !runningNow, onClick = {
                            runningNow = true
                            val now = System.currentTimeMillis()
                            val adjusted = group.copy(recurring = group.recurring.map { r ->
                                if (r.id == rule.id) r.copy(active = true, nextRunAt = now) else r
                            })
                            scope.launch {
                                val generated = withContext(Dispatchers.IO) {
                                    try { SplitRepository.generateDueRecurringBlocking(group.id, adjusted, group.memberName(uid)) } catch (_: Exception) { 0 }
                                }
                                runningNow = false
                                onMessage(if (generated > 0) "Recurring bill generated" else "No bill due to generate right now")
                            }
                        }) { Text("Run now") }
                        TextButton(onClick = { ruleToDelete = rule }) { Text("Delete", color = Color.Red) }
                    }
                }
            }
        }
        if (group.recurring.isEmpty()) item {
            Card(shape = RoundedCornerShape(16.dp)) { Text("No recurring bills yet. Add rent or WiFi to automate your monthly bills.", Modifier.padding(16.dp)) }
        }
        item { Text("Tip: opening this group also generates any due bills. They are created only once per period, even offline.", color = Color.Gray, style = MaterialTheme.typography.bodySmall) }
    }
    ruleToDelete?.let { rule ->
        AlertDialog(
            onDismissRequest = { ruleToDelete = null },
            title = { Text("Delete recurring bill?") },
            text = { Text("Stop generating \"${rule.title}\"? Past expenses remain.") },
            confirmButton = {
                TextButton(onClick = {
                    SplitRepository.deleteRecurring(group.id, rule.id, uid, group.memberName(uid), rule.title) { err ->
                        if (err == null) { ruleToDelete = null; onMessage("Recurring bill removed") } else onMessage(err)
                    }
                }) { Text("Delete", color = Color.Red) }
            },
            dismissButton = { TextButton(onClick = { ruleToDelete = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun SplitActivitySection(group: SplitGroupData, modifier: Modifier) {
    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("Activity", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
        items(group.activity, key = { it.id }) { a ->
            Card(shape = RoundedCornerShape(14.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(a.summary, style = MaterialTheme.typography.bodyMedium)
                    Text(dateText(a.at), color = Color.Gray, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (group.activity.isEmpty()) item { Text("No activity yet.", color = Color.Gray) }
    }
}

@Composable
private fun SplitMembersSection(
    group: SplitGroupData, uid: String, displayName: String, balances: List<MemberBalance>,
    onMessage: (String) -> Unit, modifier: Modifier
) {
    val context = LocalContext.current
    val me = group.members.firstOrNull { it.uid == uid }
    val isCreator = group.info.createdBy == uid
    val isAdmin = me?.role == "admin" || isCreator
    var myUpi by remember(group.id, me?.upiId) { mutableStateOf(me?.upiId ?: "") }
    var memberToRemove by remember { mutableStateOf<SplitMember?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    val balanceByUid = balances.associateBy { it.uid }

    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text("Group members", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Invite code  ${group.info.inviteCode}", color = SplitPurple, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("Split group invite", group.info.inviteCode))
                            onMessage("Invite code copied")
                        }, modifier = Modifier.weight(1f)) { Text("Copy code") }
                        OutlinedButton(onClick = { shareText(context, "Join my RoomMate Expenses split group \"${group.info.name}\" with code ${group.info.inviteCode}", "Share invite") }, modifier = Modifier.weight(1f)) { Text("Share") }
                    }
                    if (isCreator) {
                        OutlinedButton(onClick = {
                            SplitRepository.rotateInviteCode(group.id) { err -> onMessage(err ?: "New invite code generated") }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Generate new invite code") }
                    }
                }
            }
        }
        item {
            Card(shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your UPI ID (for settle links)", fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(myUpi, { myUpi = it }, label = { Text("e.g. yourname@okaxis") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(onClick = {
                        SplitRepository.updateMemberUpi(group.id, uid, myUpi) { err -> onMessage(err ?: "UPI ID saved") }
                    }, modifier = Modifier.fillMaxWidth()) { Text("Save UPI ID") }
                }
            }
        }
        items(group.members, key = { it.uid }) { m ->
            val bal = balanceByUid[m.uid]
            Card(shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(m.name + if (m.uid == uid) " (You)" else "", fontWeight = FontWeight.SemiBold)
                        if (m.upiId.isNotBlank()) Text(m.upiId, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                        Text(when { bal == null -> "No expenses yet"; bal.netMinor > 0 -> "Owed ${fmtMinor(bal.netMinor, group.info.baseCurrency)}"; bal.netMinor < 0 -> "Owes ${fmtMinor(-bal.netMinor, group.info.baseCurrency)}"; else -> "Settled up" }, color = SplitPurple, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                    if (m.role == "admin") AssistChip(onClick = {}, label = { Text("Admin") })
                    else if (isAdmin && m.uid != uid) TextButton(onClick = { memberToRemove = m }) { Text("Remove", color = Color.Red) }
                }
            }
        }
        if (isCreator) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Archived", fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Switch(checked = group.info.archived, onCheckedChange = { v ->
                        SplitRepository.setArchived(group.id, v) { err -> onMessage(err ?: if (v) "Group archived" else "Group unarchived") }
                    })
                }
            }
        }
        item {
            OutlinedButton(onClick = { confirmLeave = true }, modifier = Modifier.fillMaxWidth()) { Text("Leave group", color = Color.Red) }
        }
    }

    memberToRemove?.let { m ->
        AlertDialog(
            onDismissRequest = { memberToRemove = null },
            title = { Text("Remove member?") },
            text = { Text("Remove ${m.name} from this group? Their past expenses and settlements stay in history.") },
            confirmButton = {
                TextButton(onClick = {
                    SplitRepository.removeMember(group.id, m.uid, uid, group.memberName(uid), m.name) { err ->
                        if (err == null) { memberToRemove = null; onMessage("${m.name} removed") } else onMessage(err)
                    }
                }) { Text("Remove", color = Color.Red) }
            },
            dismissButton = { TextButton(onClick = { memberToRemove = null }) { Text("Cancel") } }
        )
    }
    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("Leave group?") },
            text = { Text("You will no longer see this group. Your past expenses remain in the group history.") },
            confirmButton = {
                TextButton(onClick = {
                    SplitRepository.leaveGroup(group.id, uid, displayName) { err ->
                        if (err == null) { confirmLeave = false; onMessage("Left group") } else onMessage(err)
                    }
                }) { Text("Leave", color = Color.Red) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Cancel") } }
        )
    }
}

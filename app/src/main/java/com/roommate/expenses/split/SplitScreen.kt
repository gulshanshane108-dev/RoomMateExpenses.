package com.roommate.expenses.split

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.DatePicker
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Group
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.ValueEventListener
import com.roommate.expenses.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs

private val SplitPurple = AppColors.Violet
private val SplitPale = AppColors.SurfaceSoft
private val OwedGreen = AppColors.Success
private val OweRed = AppColors.Danger
private val WarnAmber = AppColors.Warning
private val GroupGradients: List<List<Color>> = listOf(
    PinkVioletGradient,
    IndigoVioletGradient,
    VioletPinkGradient,
    SkyIndigoGradient
)

@Composable
private fun BalanceBadge(text: String, netMinor: Long) {
    val (bg, fg) = when {
        netMinor > 0 -> AppColors.SuccessSoft to OwedGreen
        netMinor < 0 -> AppColors.DangerSoft to OweRed
        else -> AppColors.SurfaceSoft to AppColors.Muted
    }
    Surface(color = bg, shape = RoundedCornerShape(50)) {
        Text(
            text,
            color = fg,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            maxLines = 1
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, color = AppColors.Ink)
}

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
                val bytes: ByteArray? = when {
                    localUri != null -> context.contentResolver.openInputStream(localUri)?.use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > 12 * 1024 * 1024) break
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                    url.isNotBlank() -> java.net.URL(url).openStream().use { input ->
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > 12 * 1024 * 1024) break
                            out.write(buf, 0, n)
                        }
                        out.toByteArray()
                    }
                    else -> null
                }
                val data = bytes ?: return@withContext null
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
                var sample = 1
                while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) sample *= 2
                val options = BitmapFactory.Options().apply { inSampleSize = sample }
                BitmapFactory.decodeByteArray(data, 0, data.size, options)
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
    val safeDisplayName = displayName.ifBlank { "Member" }

    BackHandler(enabled = selectedGroupId != null) { selectedGroupId = null }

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
            onDispose { idsRef.removeEventListener(idsListener) }
        }
    }

    // Per-group listeners. The registry persists across groupIds changes so only new/removed groups are touched.
    val groupListeners = remember { mutableMapOf<String, Pair<DatabaseReference, ValueEventListener>>() }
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
        onDispose { }
    }
    DisposableEffect(Unit) {
        onDispose {
            groupListeners.values.forEach { (ref, l) -> ref.removeEventListener(l) }
            groupListeners.clear()
        }
    }

    val groupList = groupIds.mapNotNull { groups[it] }
        .sortedWith(compareBy({ it.info.archived }, { it.info.name.lowercase(Locale.getDefault()) }))

    // Generate due recurring bills once per group when first seen.
    LaunchedEffect(groupList.map { it.id to it.info.archived }) {
        groupList.filter { !it.info.archived && it.id !in generatedFor && it.isActiveMember(uid) }.forEach { g ->
            val actorName = displayName.ifBlank { g.memberName(uid) }
            val ok = withContext(Dispatchers.IO) {
                try { SplitRepository.generateDueRecurringBlocking(g.id, g, uid, actorName); true } catch (_: Exception) { false }
            }
            // Leave failed groups eligible for a retry next time the group list changes.
            if (ok) generatedFor += g.id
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
            modifier = modifier, uid = uid, displayName = safeDisplayName, group = selected,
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
        CreateGroupDialog(uid, safeDisplayName, onDismiss = { showCreate = false }, onDone = { err ->
            showCreate = false
            if (err == null) onMessage("Group created") else onMessage(err)
        })
    }
    if (showJoin) {
        JoinGroupDialog(uid, safeDisplayName, onDismiss = { showJoin = false }, onDone = { err ->
            showJoin = false
            if (err == null) onMessage("Joined group") else onMessage(err)
        })
    }
    val sel = selected
    if (showExpenseEditor && sel != null) {
        ExpenseEditorDialog(
            group = sel, uid = uid, displayName = safeDisplayName, existing = editingExpense,
            onDismiss = { showExpenseEditor = false; editingExpense = null },
            onSaved = { msg -> showExpenseEditor = false; editingExpense = null; onMessage(msg) }
        )
    }
    if (showRecurringEditor && sel != null) {
        RecurringEditorDialog(
            group = sel, uid = uid, displayName = safeDisplayName, existing = editingRule,
            onDismiss = { showRecurringEditor = false; editingRule = null },
            onSaved = { msg -> showRecurringEditor = false; editingRule = null; onMessage(msg) }
        )
    }
    if (showSettleDialog && sel != null) {
        SettleDialog(
            group = sel, uid = uid, displayName = safeDisplayName, prefill = settlePrefill,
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
            GradientCard(colors = SplitGradient, shape = RoundedCornerShape(24.dp)) {
                Text("SPLITWISE-STYLE GROUPS", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text("Split expenses, settle up fairly", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, color = Color.White)
                Text("Create a group for a trip, flat, or event. Add expenses, see who owes whom, and settle over UPI.", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GradientButton(onClick = onCreate, colors = SplitGradient, modifier = Modifier.weight(1f), height = 50.dp) { Text("Create group", fontWeight = FontWeight.Bold) }
                OutlinedButton(onClick = onJoin, modifier = Modifier.weight(1f).height(50.dp), shape = RoundedCornerShape(14.dp)) { Text("Join group") }
            }
        }
        if (groups.isEmpty()) {
            item {
                SoftCard(shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        IconCircle(Icons.Filled.Group, SplitGradient, size = 48.dp, iconSize = 24.dp)
                        Text("No split groups yet", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium, color = AppColors.Ink)
                        Text("Create your first group or join one with an invite code.", color = AppColors.Muted, textAlign = TextAlign.Center)
                    }
                }
            }
        }
        itemsIndexed(groups, key = { _, g -> g.id }) { index, g ->
            val balances = remember(g.id, g.members, g.expenses, g.settlements) { BalanceCalculator.balances(g) }
            val mine = balances.firstOrNull { it.uid == uid }
            val grad = if (g.info.archived) listOf(AppColors.Muted, AppColors.Muted.copy(alpha = 0.8f)) else GroupGradients[index % GroupGradients.size]
            GradientCard(
                colors = grad,
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier.clickable { onOpen(g.id) }
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Color.White.copy(alpha = 0.22f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(initialsOf(g.info.name.ifBlank { "Group" }), color = Color.White, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium)
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(g.info.name.ifBlank { "Group" }, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge, color = Color.White, modifier = Modifier.weight(1f))
                    if (g.info.archived) {
                        Surface(color = Color.White.copy(alpha = 0.22f), shape = RoundedCornerShape(50)) {
                            Text("Archived", color = Color.White, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
                        }
                    }
                }
                Text("${g.activeMembers.size} members · Base currency ${g.info.baseCurrency} · ${g.expenses.size} expenses", color = Color.White.copy(alpha = 0.86f), style = MaterialTheme.typography.bodySmall)
                if (mine != null) {
                    val txt = when {
                        mine.netMinor > 0 -> "You are owed ${fmtMinor(mine.netMinor, g.info.baseCurrency)}"
                        mine.netMinor < 0 -> "You owe ${fmtMinor(-mine.netMinor, g.info.baseCurrency)}"
                        else -> "All settled up"
                    }
                    val fg = when {
                        mine.netMinor > 0 -> OwedGreen
                        mine.netMinor < 0 -> OweRed
                        else -> AppColors.Muted
                    }
                    val bg = if (mine.netMinor == 0L) AppColors.SurfaceSoft else Color.White
                    Surface(color = bg, shape = RoundedCornerShape(50)) {
                        Text(txt, color = fg, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
                Text("Tap to open →", color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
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
        shape = RoundedCornerShape(24.dp),
        containerColor = Color.White,
        title = { Text("Create split group", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Group name") }, placeholder = { Text("e.g. Goa Trip, Flat 302") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Base currency", fontWeight = FontWeight.SemiBold, color = AppColors.Ink)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Currencies.ALL.forEach { c ->
                        PillChip(selected = currency == c.code, onClick = { currency = c.code }, label = "${c.symbol} ${c.code}", colors = SplitGradient)
                    }
                }
                Text("All balances are tracked in this currency. Expenses in other currencies can be converted when added.", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            GradientButton(enabled = !busy, colors = SplitGradient, onClick = {
                if (name.isBlank() || busy) return@GradientButton
                busy = true
                SplitRepository.createGroup(name, currency, uid, displayName) { err -> busy = false; onDone(err) }
            }) { Text(if (busy) "Creating…" else "Create", fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = AppColors.Muted) } }
    )
}

@Composable
private fun JoinGroupDialog(uid: String, displayName: String, onDismiss: () -> Unit, onDone: (String?) -> Unit) {
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(24.dp),
        containerColor = Color.White,
        title = { Text("Join split group", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
        text = {
            OutlinedTextField(code, { code = it.filter { c -> c.isDigit() }.take(6) }, label = { Text("6-digit invite code") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = {
            GradientButton(enabled = !busy && code.length == 6, colors = SplitGradient, onClick = {
                if (busy || code.length != 6) return@GradientButton
                busy = true
                SplitRepository.joinGroupByCode(code, uid, displayName) { err -> busy = false; onDone(err) }
            }) { Text(if (busy) "Joining…" else "Join", fontWeight = FontWeight.Bold) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = AppColors.Muted) } }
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
    val balances = remember(group.id, group.members, group.expenses, group.settlements) { BalanceCalculator.balances(group) }
    val me = group.member(uid)
    val isCreator = group.info.createdBy == uid
    val isAdmin = isCreator || (me != null && me.isActive && me.role == "admin")
    val archived = group.info.archived
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(SplitGradient))
        ) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← Groups", color = Color.White, fontWeight = FontWeight.Bold) }
                Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                    Text(group.info.name.ifBlank { "Group" }, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 1)
                    Text("${group.activeMembers.size} members · ${group.info.baseCurrency}" + if (archived) " · Archived" else "", color = Color.White.copy(alpha = 0.86f), style = MaterialTheme.typography.bodySmall)
                }
                if (!archived && group.info.inviteCode.isNotBlank()) {
                    Surface(
                        onClick = { shareText(context, "Join my RoomMate Expenses split group \"${group.info.name}\" with code ${group.info.inviteCode}", "Share invite") },
                        color = Color.White.copy(alpha = 0.2f),
                        shape = RoundedCornerShape(50)
                    ) {
                        Text("Invite", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf("Balances", "Expenses", "Settle", "Recurring", "Activity", "Members").forEach { s ->
                PillChip(selected = section == s, onClick = { onSection(s) }, label = s, colors = SplitGradient)
            }
        }
        if (archived) {
            Surface(
                color = AppColors.WarningSoft,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            ) {
                Text(
                    "This group is archived and read-only. Unarchive it from the Members tab to make changes.",
                    color = WarnAmber,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
        when (section) {
            "Expenses" -> SplitExpensesSection(group, uid, isAdmin, archived, onAddExpense, onEditExpense, onMessage, Modifier.weight(1f))
            "Settle" -> SplitSettleSection(group, uid, balances, isAdmin, archived, onSettle, onMessage, Modifier.weight(1f))
            "Recurring" -> SplitRecurringSection(group, uid, displayName, isAdmin, archived, onAddRecurring, onEditRecurring, onMessage, Modifier.weight(1f))
            "Activity" -> SplitActivitySection(group, Modifier.weight(1f))
            "Members" -> SplitMembersSection(group, uid, displayName, balances, isCreator, isAdmin, archived, onMessage, onBack, Modifier.weight(1f))
            else -> SplitBalancesSection(group, uid, balances, isAdmin, archived, onSettle, onMessage, Modifier.weight(1f))
        }
    }
}

@Composable
private fun SplitBalancesSection(
    group: SplitGroupData, uid: String, balances: List<MemberBalance>, isAdmin: Boolean, archived: Boolean,
    onSettle: (DebtTransfer?) -> Unit, onMessage: (String) -> Unit, modifier: Modifier
) {
    val context = LocalContext.current
    val mine = balances.firstOrNull { it.uid == uid }
    val transfers = remember(group.id, group.members, group.expenses, group.settlements, group.info.simplifyDebts, balances) {
        BalanceCalculator.debts(group, balances)
    }
    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            GradientCard(colors = SplitGradient, shape = RoundedCornerShape(24.dp)) {
                Text("YOUR BALANCE · ${group.info.baseCurrency}", color = Color.White.copy(alpha = 0.86f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                when {
                    mine == null -> Text("—", style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.ExtraBold)
                    mine.netMinor > 0 -> {
                        Text("You are owed ${fmtMinor(mine.netMinor, group.info.baseCurrency)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        Text("Others owe you this amount in total.", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
                    }
                    mine.netMinor < 0 -> {
                        Text("You owe ${fmtMinor(-mine.netMinor, group.info.baseCurrency)}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        Text("Settle up from the Settle tab.", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
                    }
                    else -> {
                        Text("All settled up", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = Color.White)
                        Text("Nobody owes anyone in this group.", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
        item {
            SoftCard(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Simplify debts", fontWeight = FontWeight.SemiBold, color = AppColors.Ink, modifier = Modifier.weight(1f))
                        Switch(checked = group.info.simplifyDebts, enabled = isAdmin && !archived, onCheckedChange = { v ->
                            if (!isAdmin) onMessage("Only the group creator or an admin can change this")
                            else if (archived) onMessage("Unarchive the group to change settings")
                            else SplitRepository.setSimplifyDebts(group.id, v) { err ->
                                onMessage(err ?: if (v) "Debt simplification on" else "Debt simplification off")
                            }
                        })
                    }
                    Text(
                        if (group.info.simplifyDebts) "Balances are grouped into the fewest payments."
                        else "Pairwise debts: each expense is tracked between the people involved and settlements reduce that pair's balance.",
                        color = AppColors.Muted, style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
        item { SectionTitle("Who owes whom") }
        if (transfers.isEmpty()) {
            item { SoftCard(shape = RoundedCornerShape(18.dp)) { Text("Nothing to settle. Everyone is balanced.", Modifier.padding(16.dp), color = AppColors.Muted) } }
        }
        items(transfers, key = { "${it.fromUid}-${it.toUid}" }) { t ->
            SoftCard(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        InitialsAvatar(group.memberName(t.fromUid), size = 34.dp)
                        Text("→", color = AppColors.Muted, modifier = Modifier.padding(horizontal = 6.dp), fontWeight = FontWeight.Bold)
                        InitialsAvatar(group.memberName(t.toUid), size = 34.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${group.memberName(t.fromUid)} pays ${group.memberName(t.toUid)}", fontWeight = FontWeight.SemiBold, color = AppColors.Ink)
                            Text(fmtMinor(t.amountMinor, group.info.baseCurrency), color = SplitPurple, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(
                            enabled = !archived,
                            onClick = {
                                shareText(context, "Hi ${group.memberName(t.fromUid)}, you owe ${fmtMinor(t.amountMinor, group.info.baseCurrency)} to ${group.memberName(t.toUid)} in \"${group.info.name}\". Please settle up when you can.", "Remind")
                            },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                        ) { Text("Remind", fontWeight = FontWeight.SemiBold) }
                        GradientButton(enabled = !archived, onClick = { onSettle(t) }, colors = SplitGradient, height = 38.dp, shape = RoundedCornerShape(50)) {
                            Text("Settle", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
        item { SectionTitle("Member balances") }
        items(balances, key = { it.uid }) { b ->
            val member = group.member(b.uid)
            val suffix = (if (b.uid == uid) " (You)" else "") + if (member != null && !member.isActive) " (left)" else ""
            SoftCard(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        InitialsAvatar(b.name.ifBlank { "Member" }, size = 40.dp)
                        Spacer(Modifier.width(10.dp))
                        Text(b.name + suffix, fontWeight = FontWeight.SemiBold, color = AppColors.Ink, modifier = Modifier.weight(1f))
                        BalanceBadge(
                            when { b.netMinor > 0 -> "+${fmtMinor(b.netMinor, group.info.baseCurrency)}"; b.netMinor < 0 -> "−${fmtMinor(-b.netMinor, group.info.baseCurrency)}"; else -> "Settled" },
                            b.netMinor
                        )
                    }
                    Text("Paid ${fmtMinor(b.paidMinor, group.info.baseCurrency)} · Owes ${fmtMinor(b.owedMinor, group.info.baseCurrency)} · Settled ${fmtMinor(b.settledMinor, group.info.baseCurrency)}", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { shareCsv(context, group.info.name, "expenses", CsvExporter.expensesCsv(group), onMessage) },
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) { Text("Expenses CSV", maxLines = 1) }
                OutlinedButton(
                    onClick = { shareCsv(context, group.info.name, "balances", CsvExporter.balancesCsv(group, balances), onMessage) },
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) { Text("Balances CSV", maxLines = 1) }
            }
        }
    }
}

@Composable
private fun SplitExpensesSection(
    group: SplitGroupData, uid: String, isAdmin: Boolean, archived: Boolean,
    onAddExpense: () -> Unit, onEditExpense: (SplitExpense) -> Unit, onMessage: (String) -> Unit, modifier: Modifier
) {
    val context = LocalContext.current
    var search by remember { mutableStateOf("") }
    var categoryFilter by remember { mutableStateOf("All") }
    var monthOffset by remember { mutableStateOf(0) }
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
            GradientCard(colors = SplitGradient, shape = RoundedCornerShape(24.dp)) {
                Text("GROUP SPENDING · THIS MONTH", color = Color.White.copy(alpha = 0.86f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                Text(fmtMinor(monthExpenses.sumOf { it.baseAmountMinor }, group.info.baseCurrency), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.ExtraBold, color = Color.White)
                Text("${monthExpenses.size} expense entries", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (categoryTotals.isNotEmpty()) {
            item {
                SoftCard(shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Spending by category · this month", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                        categoryTotals.entries.sortedByDescending { it.value }.forEach { (cat, total) ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(cat, modifier = Modifier.width(90.dp), style = MaterialTheme.typography.bodySmall, color = AppColors.Ink, fontWeight = FontWeight.Medium, maxLines = 1)
                                Box(Modifier.weight(1f).height(12.dp).background(AppColors.SurfaceSoft, RoundedCornerShape(6.dp))) {
                                    Box(
                                        Modifier.fillMaxWidth((total.toFloat() / maxCat.toFloat()).coerceIn(0.02f, 1f)).height(12.dp)
                                            .background(Brush.horizontalGradient(SplitGradient), RoundedCornerShape(6.dp))
                                    )
                                }
                                Text(fmtMinor(total, group.info.baseCurrency), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                            }
                        }
                    }
                }
            }
        }
        if (!archived) {
            item {
                GradientButton(onClick = onAddExpense, colors = SplitGradient, modifier = Modifier.fillMaxWidth(), height = 50.dp) {
                    Text("+ Add expense", fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            OutlinedTextField(search, { search = it }, label = { Text("Search description, member…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    categories.forEach { c ->
                        PillChip(selected = categoryFilter == c, onClick = { categoryFilter = c }, label = c, colors = SplitGradient)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    PillChip(selected = !monthFilterEnabled, onClick = { monthFilterEnabled = false }, label = "All time", colors = SplitGradient)
                    PillChip(selected = monthFilterEnabled, onClick = { monthFilterEnabled = true }, label = "Month filter", colors = SplitGradient)
                    if (monthFilterEnabled) {
                        TextButton(onClick = { monthOffset -= 1 }) { Text("‹", color = SplitPurple, fontWeight = FontWeight.ExtraBold) }
                        Text(SimpleDateFormat("MMM yyyy", Locale("en", "IN")).format(targetYearMonth.time), fontWeight = FontWeight.Bold, color = AppColors.Ink)
                        if (monthOffset < 0) TextButton(onClick = { monthOffset += 1 }) { Text("›", color = SplitPurple, fontWeight = FontWeight.ExtraBold) }
                    }
                }
                OutlinedButton(
                    onClick = { shareCsv(context, group.info.name, "settlements", CsvExporter.settlementsCsv(group), onMessage) },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(14.dp)
                ) { Text("Export settlements CSV") }
            }
        }
        item { SectionTitle("Expenses (${filtered.size})") }
        items(filtered, key = { it.id }) { e ->
            val canManage = !archived && (e.createdBy == uid || isAdmin)
            val myShare = e.splits[uid] ?: 0L
            val accent = categoryColor(e.category)
            val badgeInk = if (accent == AppColors.Amber) AppColors.Warning else accent
            SoftCard(shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.Top) {
                    if (e.receiptUrl.isNotBlank()) {
                        ReceiptThumb(e.receiptUrl, null, Modifier.size(56.dp).clickable {
                            try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(e.receiptUrl))) } catch (_: Exception) { onMessage("Could not open receipt") }
                        })
                        Spacer(Modifier.width(10.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row {
                            Text(e.description, fontWeight = FontWeight.Bold, color = AppColors.Ink, modifier = Modifier.weight(1f))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(fmtMinor(e.baseAmountMinor, group.info.baseCurrency), fontWeight = FontWeight.ExtraBold, color = AppColors.Ink)
                                if (!e.currency.equals(group.info.baseCurrency, true)) Text("${moneyTextInput(e.amountMinor, e.currency)} ${e.currency}", color = AppColors.Muted, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Surface(color = accent.copy(alpha = 0.15f), shape = RoundedCornerShape(50)) {
                                Text(e.category, color = badgeInk, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp))
                            }
                            Spacer(Modifier.width(6.dp))
                            Text(dateText(e.date), color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        val paidText = e.paidBy.entries.joinToString(", ") { (p, v) -> "${group.memberName(p)} paid ${fmtMinor(v, group.info.baseCurrency)}" }
                        Text(paidText, style = MaterialTheme.typography.bodySmall, color = AppColors.Muted)
                        if (myShare > 0) Text("Your share: ${fmtMinor(myShare, group.info.baseCurrency)}", color = SplitPurple, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                        if (e.notes.isNotBlank()) Text(e.notes, style = MaterialTheme.typography.bodySmall, color = AppColors.Muted)
                        if (canManage) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                TextButton(onClick = { onEditExpense(e) }) { Text("Edit", fontWeight = FontWeight.SemiBold) }
                                TextButton(onClick = { expenseToDelete = e }) { Text("Delete", color = AppColors.Danger, fontWeight = FontWeight.SemiBold) }
                            }
                        }
                    }
                }
            }
        }
        if (filtered.isEmpty()) item {
            SoftCard(shape = RoundedCornerShape(18.dp)) { Text("No expenses match. Add the first expense for this group.", Modifier.padding(16.dp), color = AppColors.Muted) }
        }
    }

    expenseToDelete?.let { e ->
        AlertDialog(
            onDismissRequest = { expenseToDelete = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = { Text("Delete expense?", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
            text = { Text("Delete \"${e.description}\" (${fmtMinor(e.baseAmountMinor, group.info.baseCurrency)})? This cannot be undone.", color = AppColors.Muted) },
            confirmButton = {
                GradientButton(colors = CoralAmberGradient, onClick = {
                    val path = e.receiptPath
                    SplitRepository.deleteExpense(group.id, e, uid, group.memberName(uid)) { err ->
                        expenseToDelete = null
                        if (err == null) {
                            if (path.isNotBlank()) SplitRepository.deleteReceiptFile(path)
                            onMessage("Expense deleted")
                        } else onMessage(err)
                    }
                }) { Text("Delete", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { expenseToDelete = null }) { Text("Cancel", color = AppColors.Muted) } }
        )
    }
}

@Composable
private fun SplitSettleSection(
    group: SplitGroupData, uid: String, balances: List<MemberBalance>, isAdmin: Boolean, archived: Boolean,
    onSettle: (DebtTransfer?) -> Unit, onMessage: (String) -> Unit, modifier: Modifier
) {
    var settlementToDelete by remember { mutableStateOf<Settlement?>(null) }
    val transfers = remember(group.id, group.members, group.expenses, group.settlements, group.info.simplifyDebts, balances) {
        BalanceCalculator.debts(group, balances)
    }
    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Settle up") }
        item {
            GradientButton(enabled = !archived, onClick = { onSettle(null) }, colors = SplitGradient, modifier = Modifier.fillMaxWidth(), height = 50.dp) {
                Text("Record a settlement", fontWeight = FontWeight.Bold)
            }
        }
        if (transfers.isEmpty()) {
            item { SoftCard(shape = RoundedCornerShape(18.dp)) { Text("All settled. Nobody owes anything right now.", Modifier.padding(16.dp), color = AppColors.Muted) } }
        }
        items(transfers, key = { "t-${it.fromUid}-${it.toUid}" }) { t ->
            SoftCard(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        InitialsAvatar(group.memberName(t.fromUid), size = 36.dp)
                        Text("→", color = AppColors.Muted, modifier = Modifier.padding(horizontal = 6.dp), fontWeight = FontWeight.Bold)
                        InitialsAvatar(group.memberName(t.toUid), size = 36.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${group.memberName(t.fromUid)} pays ${group.memberName(t.toUid)}", fontWeight = FontWeight.SemiBold, color = AppColors.Ink)
                            Text(fmtMinor(t.amountMinor, group.info.baseCurrency), color = SplitPurple, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        GradientButton(enabled = !archived, onClick = { onSettle(t) }, colors = SplitGradient, height = 38.dp, shape = RoundedCornerShape(50)) {
                            Text("Settle", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
        item { SectionTitle("Settlement history (${group.settlements.size})") }
        items(group.settlements, key = { it.id }) { s ->
            SoftCard(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${group.memberName(s.fromUid)} → ${group.memberName(s.toUid)} · ${fmtMinor(s.amountMinor, group.info.baseCurrency)}", fontWeight = FontWeight.SemiBold, color = AppColors.Ink)
                    Text("${s.method} · ${dateText(s.date)}" + if (s.note.isNotBlank()) " · ${s.note}" else "", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                    if (!archived && (s.createdBy == uid || s.fromUid == uid || s.toUid == uid || isAdmin)) {
                        TextButton(onClick = { settlementToDelete = s }) { Text("Delete record", color = AppColors.Danger, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
        if (group.settlements.isEmpty()) item { Text("No settlements recorded yet.", color = AppColors.Muted) }
    }
    settlementToDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { settlementToDelete = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = { Text("Delete settlement?", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
            text = { Text("Remove this settlement record? Balances will update.", color = AppColors.Muted) },
            confirmButton = {
                GradientButton(colors = CoralAmberGradient, onClick = {
                    SplitRepository.deleteSettlement(group.id, s, uid, group.memberName(uid)) { err ->
                        settlementToDelete = null
                        if (err == null) onMessage("Settlement removed") else onMessage(err)
                    }
                }) { Text("Delete", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { settlementToDelete = null }) { Text("Cancel", color = AppColors.Muted) } }
        )
    }
}

@Composable
private fun SplitRecurringSection(
    group: SplitGroupData, uid: String, displayName: String, isAdmin: Boolean, archived: Boolean,
    onAddRecurring: () -> Unit, onEditRecurring: (RecurringRule) -> Unit, onMessage: (String) -> Unit, modifier: Modifier
) {
    var ruleToDelete by remember { mutableStateOf<RecurringRule?>(null) }
    var runningRuleId by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val baseInfo = Currencies.byCode(group.info.baseCurrency)
    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Recurring bills") }
        item { Text("Rent, WiFi, cook, maid and other bills that repeat. RoomMate generates each one automatically once per period.", color = AppColors.Muted) }
        if (!archived) {
            item {
                GradientButton(onClick = onAddRecurring, colors = SplitGradient, modifier = Modifier.fillMaxWidth(), height = 50.dp) {
                    Text("+ Add recurring bill", fontWeight = FontWeight.Bold)
                }
            }
        }
        items(group.recurring, key = { it.id }) { rule ->
            val canManage = !archived && (rule.createdBy == uid || isAdmin)
            val ruleCurrency = Currencies.byCode(rule.currency)
            val baseAmount = Money.convertMinor(rule.amountMinor, rule.exchangeRateToBase, ruleCurrency.minorDigits, baseInfo.minorDigits)
            SoftCard(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(rule.title + if (!rule.active) " (paused)" else "", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                            Text("${fmtMinor(baseAmount, group.info.baseCurrency)} · ${rule.frequency.lowercase(Locale.ROOT)}${if (rule.interval > 1) " every ${rule.interval}" else ""} · ${rule.category}", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                            Text("Next: ${dateText(rule.nextRunAt)} · Paid by ${group.memberName(rule.paidByUid)}", style = MaterialTheme.typography.bodySmall, color = SplitPurple, fontWeight = FontWeight.SemiBold)
                        }
                        Switch(checked = rule.active, enabled = canManage, onCheckedChange = { v ->
                            SplitRepository.setRecurringActive(group.id, rule.id, v) { err ->
                                onMessage(err ?: if (v) "Recurring bill enabled" else "Recurring bill paused")
                            }
                        })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (canManage) TextButton(onClick = { onEditRecurring(rule) }) { Text("Edit", fontWeight = FontWeight.SemiBold) }
                        if (!archived) TextButton(enabled = rule.active && runningRuleId == null, onClick = {
                            runningRuleId = rule.id
                            val actorName = displayName.ifBlank { group.memberName(uid) }
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    try { SplitRepository.generateRuleNowBlocking(group.id, group, rule, uid, actorName) }
                                    catch (_: Exception) { -1 }
                                }
                                runningRuleId = null
                                onMessage(when (result) {
                                    1 -> "Recurring bill generated"
                                    0 -> "This period is already recorded"
                                    else -> "Could not generate recurring bill right now"
                                })
                            }
                        }) { Text(if (runningRuleId == rule.id) "Running…" else "Run now", fontWeight = FontWeight.SemiBold) }
                        if (canManage) TextButton(onClick = { ruleToDelete = rule }) { Text("Delete", color = AppColors.Danger, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
        if (group.recurring.isEmpty()) item {
            SoftCard(shape = RoundedCornerShape(18.dp)) { Text("No recurring bills yet. Add rent or WiFi to automate your monthly bills.", Modifier.padding(16.dp), color = AppColors.Muted) }
        }
        item { Text("Tip: opening a group or the daily reminder generates any due bills. They are created only once per period, even offline.", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall) }
    }
    ruleToDelete?.let { rule ->
        AlertDialog(
            onDismissRequest = { ruleToDelete = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = { Text("Delete recurring bill?", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
            text = { Text("Stop generating \"${rule.title}\"? Past expenses remain.", color = AppColors.Muted) },
            confirmButton = {
                GradientButton(colors = CoralAmberGradient, onClick = {
                    SplitRepository.deleteRecurring(group.id, rule.id, uid, group.memberName(uid), rule.title) { err ->
                        ruleToDelete = null
                        if (err == null) onMessage("Recurring bill removed") else onMessage(err)
                    }
                }) { Text("Delete", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { ruleToDelete = null }) { Text("Cancel", color = AppColors.Muted) } }
        )
    }
}

@Composable
private fun SplitActivitySection(group: SplitGroupData, modifier: Modifier) {
    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { SectionTitle("Activity") }
        items(group.activity, key = { it.id }) { a ->
            SoftCard(shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text(a.summary, style = MaterialTheme.typography.bodyMedium, color = AppColors.Ink)
                    Text(dateText(a.at), color = AppColors.Muted, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        if (group.activity.isEmpty()) item { Text("No activity yet.", color = AppColors.Muted) }
    }
}

@Composable
private fun SplitMembersSection(
    group: SplitGroupData, uid: String, displayName: String, balances: List<MemberBalance>,
    isCreator: Boolean, isAdmin: Boolean, archived: Boolean,
    onMessage: (String) -> Unit, onLeftOrDeleted: () -> Unit, modifier: Modifier
) {
    val context = LocalContext.current
    val me = group.member(uid)?.takeIf { it.isActive }
    val balanceByUid = balances.associateBy { it.uid }
    val base = group.info.baseCurrency
    var myUpi by remember(group.id, me?.upiId) { mutableStateOf(me?.upiId ?: "") }
    var memberToRemove by remember { mutableStateOf<SplitMember?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { SectionTitle("Group members") }
        item {
            SoftCard(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!archived) {
                        Surface(color = SplitPale, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                                Text("INVITE CODE", color = AppColors.Muted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                Text(group.info.inviteCode, color = SplitPurple, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge, letterSpacing = 2.sp)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GradientButton(colors = SplitGradient, onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("Split group invite", group.info.inviteCode))
                                onMessage("Invite code copied")
                            }, modifier = Modifier.weight(1f)) { Text("Copy code", fontWeight = FontWeight.Bold) }
                            OutlinedButton(
                                onClick = { shareText(context, "Join my RoomMate Expenses split group \"${group.info.name}\" with code ${group.info.inviteCode}", "Share invite") },
                                modifier = Modifier.weight(1f).height(46.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Share") }
                        }
                        if (isCreator) {
                            OutlinedButton(
                                onClick = {
                                    SplitRepository.rotateInviteCode(group.id, group.info.inviteCode) { err -> onMessage(err ?: "New invite code generated") }
                                },
                                modifier = Modifier.fillMaxWidth().height(46.dp),
                                shape = RoundedCornerShape(14.dp)
                            ) { Text("Generate new invite code") }
                        }
                    } else {
                        Text("This group is archived. Unarchive it to invite new members.", color = AppColors.Muted)
                    }
                }
            }
        }
        if (me != null) {
            item {
                SoftCard(shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Your UPI ID (for settle links)", fontWeight = FontWeight.SemiBold, color = AppColors.Ink)
                        OutlinedTextField(myUpi, { myUpi = it }, label = { Text("e.g. yourname@okaxis") }, singleLine = true, enabled = !archived, modifier = Modifier.fillMaxWidth())
                        GradientButton(enabled = !archived, colors = SplitGradient, onClick = {
                            SplitRepository.updateMemberUpi(group.id, me, myUpi) { err -> onMessage(err ?: "UPI ID saved") }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Save UPI ID", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
        items(group.activeMembers, key = { it.uid }) { m ->
            val bal = balanceByUid[m.uid]
            SoftCard(shape = RoundedCornerShape(18.dp)) {
                Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    InitialsAvatar(m.name.ifBlank { "Member" }, size = 42.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(m.name + if (m.uid == uid) " (You)" else "", fontWeight = FontWeight.SemiBold, color = AppColors.Ink, modifier = Modifier.weight(1f))
                            if (m.role == "admin" || m.uid == group.info.createdBy) {
                                Surface(color = AppColors.WarningSoft, shape = RoundedCornerShape(50)) {
                                    Text("Admin", color = WarnAmber, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                }
                            }
                        }
                        if (m.upiId.isNotBlank()) Text(m.upiId, color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                        val balColor = when {
                            bal == null -> AppColors.Muted
                            bal.netMinor > 0 -> OwedGreen
                            bal.netMinor < 0 -> OweRed
                            else -> AppColors.Muted
                        }
                        Text(
                            when { bal == null -> "No expenses yet"; bal.netMinor > 0 -> "Owed ${fmtMinor(bal.netMinor, base)}"; bal.netMinor < 0 -> "Owes ${fmtMinor(-bal.netMinor, base)}"; else -> "Settled up" },
                            color = balColor,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (isAdmin && !archived && m.uid != uid && m.uid != group.info.createdBy) {
                        TextButton(onClick = { memberToRemove = m }) { Text("Remove", color = OweRed, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
        if (isAdmin) {
            item {
                SoftCard(shape = RoundedCornerShape(18.dp)) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Archived", fontWeight = FontWeight.SemiBold, color = AppColors.Ink)
                            Text(if (group.info.archived) "Read-only group" else "Active group", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = group.info.archived, onCheckedChange = { v ->
                            SplitRepository.setArchived(group.id, v) { err -> onMessage(err ?: if (v) "Group archived" else "Group unarchived") }
                        })
                    }
                }
            }
        }
        if (isCreator) {
            item {
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OweRed),
                    border = BorderStroke(1.2.dp, OweRed.copy(alpha = 0.45f))
                ) { Text("Delete group", fontWeight = FontWeight.Bold) }
            }
            item {
                Text("As the group creator you can't leave the group. Settle all balances and delete it if you no longer need it.", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
            }
        } else if (me != null) {
            val myNet = balances.firstOrNull { it.uid == uid }?.netMinor ?: 0L
            item {
                OutlinedButton(
                    onClick = {
                        if (myNet != 0L) onMessage("Settle your balance of ${fmtMinor(abs(myNet), base)} before leaving the group")
                        else confirmLeave = true
                    },
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OweRed),
                    border = BorderStroke(1.2.dp, OweRed.copy(alpha = 0.45f))
                ) { Text(if (myNet != 0L) "Settle up before leaving" else "Leave group", fontWeight = FontWeight.Bold) }
            }
        }
    }

    if (confirmLeave && me != null) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = { Text("Leave group?", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
            text = { Text("You will no longer see this group. Your past expenses remain in the group history.", color = AppColors.Muted) },
            confirmButton = {
                GradientButton(colors = CoralAmberGradient, onClick = {
                    SplitRepository.leaveGroup(group.id, me, displayName.ifBlank { me.name }) { err ->
                        confirmLeave = false
                        if (err == null) { onMessage("Left group"); onLeftOrDeleted() } else onMessage(err)
                    }
                }) { Text("Leave", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text("Cancel", color = AppColors.Muted) } }
        )
    }
    memberToRemove?.let { m ->
        val bal = balances.firstOrNull { it.uid == m.uid }?.netMinor ?: 0L
        AlertDialog(
            onDismissRequest = { memberToRemove = null },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = { Text(if (bal != 0L) "Balance outstanding" else "Remove member?", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
            text = {
                Text(
                    if (bal != 0L) "${m.name} has an outstanding balance of ${fmtMinor(abs(bal), base)}. Settle it before removing them from the group."
                    else "Remove ${m.name} from this group? Their past expenses and settlements stay in history.",
                    color = AppColors.Muted
                )
            },
            confirmButton = {
                if (bal == 0L) {
                    GradientButton(colors = CoralAmberGradient, onClick = {
                        SplitRepository.removeMember(group.id, m, uid, group.memberName(uid)) { err ->
                            memberToRemove = null
                            if (err == null) onMessage("${m.name} removed") else onMessage(err)
                        }
                    }) { Text("Remove", fontWeight = FontWeight.Bold) }
                } else {
                    GradientButton(colors = BrandGradient, onClick = { memberToRemove = null }) { Text("OK", fontWeight = FontWeight.Bold) }
                }
            },
            dismissButton = { if (bal == 0L) TextButton(onClick = { memberToRemove = null }) { Text("Cancel", color = AppColors.Muted) } }
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = { Text("Delete group?", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
            text = { Text("Delete \"${group.info.name}\" permanently? All expenses, settlements, recurring bills and history in this group will be removed.", color = AppColors.Muted) },
            confirmButton = {
                GradientButton(colors = CoralAmberGradient, onClick = {
                    SplitRepository.deleteGroup(group.id, group, group.memberName(uid)) { err ->
                        confirmDelete = false
                        if (err == null) {
                            group.expenses.map { it.receiptPath }.filter { it.isNotBlank() }.forEach { SplitRepository.deleteReceiptFile(it) }
                            onMessage("Group deleted")
                            onLeftOrDeleted()
                        } else onMessage(err)
                    }
                }) { Text("Delete", fontWeight = FontWeight.Bold) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel", color = AppColors.Muted) } }
        )
    }
}

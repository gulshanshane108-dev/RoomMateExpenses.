package com.roommate.expenses.split

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.util.Locale
import kotlin.math.abs

private val EdPurple = androidx.compose.ui.graphics.Color(0xFF6C4AB0)

@Composable
private fun MemberChipsRow(members: List<SplitMember>, selected: Set<String>, onToggle: (String, Boolean) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        members.forEach { m ->
            FilterChip(selected = m.uid in selected, onClick = { onToggle(m.uid, m.uid !in selected) }, label = { Text(m.name) })
        }
    }
}

/** Shared participant + split-input state used by both editors. */
private class SplitInputsState(
    initialType: SplitType,
    participants: Set<String>,
    exactText: Map<String, String>,
    percentText: Map<String, String>,
    sharesText: Map<String, String>
) {
    var splitType by mutableStateOf(initialType)
    var participants by mutableStateOf(participants)
    val exactText = mutableStateMapOf<String, String>().apply { putAll(exactText) }
    val percentText = mutableStateMapOf<String, String>().apply { putAll(percentText) }
    val sharesText = mutableStateMapOf<String, String>().apply { putAll(sharesText) }

    fun maps(currency: CurrencyInfo): Triple<Map<String, Long>, Map<String, Double>, Map<String, Long>> {
        val exact = participants.associateWith { Money.parseToMinor(exactText[it] ?: "", currency) ?: 0L }
        val percent = participants.associateWith { percentText[it]?.trim()?.toDoubleOrNull() ?: 0.0 }
        val shares = participants.associateWith { sharesText[it]?.trim()?.toLongOrNull() ?: 0L }
        return Triple(exact, percent, shares)
    }
}

@Composable
private fun SplitInputsSection(state: SplitInputsState, group: SplitGroupData, currency: CurrencyInfo, totalMinorText: String) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Split type", fontWeight = FontWeight.SemiBold)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SplitType.entries.forEach { t ->
                val label = when (t) { SplitType.EQUAL -> "Equal"; SplitType.EXACT -> "Exact ₹"; SplitType.PERCENT -> "Percent %"; SplitType.SHARES -> "Shares" }
                FilterChip(selected = state.splitType == t, onClick = { state.splitType = t }, label = { Text(label) })
            }
        }
        Text("Split between", fontWeight = FontWeight.SemiBold)
        MemberChipsRow(group.members, state.participants) { uid, on ->
            state.participants = if (on) state.participants + uid else state.participants - uid
        }
        TextButton(onClick = { state.participants = group.members.map { it.uid }.toSet() }) { Text("Select all members") }

        if (state.splitType != SplitType.EQUAL) {
            val hint = when (state.splitType) {
                SplitType.EXACT -> "Amount each person owes (${currency.code})"
                SplitType.PERCENT -> "Percent for each person (must add to 100)"
                SplitType.SHARES -> "Shares for each person (e.g. 2, 1, 1)"
                else -> ""
            }
            Text(hint, color = androidx.compose.ui.graphics.Color.Gray, style = MaterialTheme.typography.bodySmall)
            state.participants.sortedBy { group.memberName(it) }.forEach { muid ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(group.memberName(muid), Modifier.weight(1f))
                    val (value, onValue) = when (state.splitType) {
                        SplitType.EXACT -> (state.exactText[muid] ?: "") to { v: String -> state.exactText[muid] = v }
                        SplitType.PERCENT -> (state.percentText[muid] ?: "") to { v: String -> state.percentText[muid] = v }
                        SplitType.SHARES -> (state.sharesText[muid] ?: "") to { v: String -> state.sharesText[muid] = v }
                        else -> "" to { _: String -> }
                    }
                    OutlinedTextField(
                        value = value, onValueChange = { onValue(it.filter { c -> c.isDigit() || c == '.' }.take(10)) },
                        singleLine = true, modifier = Modifier.width(130.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                }
            }
            if (state.splitType == SplitType.PERCENT) {
                val sumPct = state.participants.sumOf { state.percentText[it]?.toDoubleOrNull() ?: 0.0 }
                Text("Total: ${"%.2f".format(sumPct)}% ${if (abs(sumPct - 100.0) < 0.005) "✓" else "(must be 100%)"}",
                    color = if (abs(sumPct - 100.0) < 0.005) EdPurple else androidx.compose.ui.graphics.Color.Red,
                    style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            }
        }
        // Live preview
        val totalMinor = Money.parseToMinor(totalMinorText, currency)
        if (totalMinor != null && totalMinor > 0 && state.participants.isNotEmpty()) {
            val (exact, percent, shares) = state.maps(currency)
            val preview = try {
                SplitCalculator.calculate(totalMinor, state.splitType, state.participants.toList(), exact, percent, shares)
            } catch (e: Exception) { null }
            if (preview != null) {
                Text("Preview — who owes what:", fontWeight = FontWeight.SemiBold)
                preview.entries.sortedByDescending { it.value }.forEach { (muid, v) ->
                    Text("• ${group.memberName(muid)}: ${Money.format(v, currency.code)}", style = MaterialTheme.typography.bodySmall)
                }
            } else {
                Text("Fix the split amounts above to see a preview.", color = androidx.compose.ui.graphics.Color.Gray, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpenseEditorDialog(
    group: SplitGroupData, uid: String, displayName: String, existing: SplitExpense?,
    onDismiss: () -> Unit, onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val isNew = existing == null
    var description by remember { mutableStateOf(existing?.description ?: "") }
    var amountText by remember { mutableStateOf(existing?.let { Money.minorToText(it.amountMinor, Currencies.byCode(it.currency)) } ?: "") }
    var currencyCode by remember { mutableStateOf(existing?.currency ?: group.info.baseCurrency) }
    var rateText by remember { mutableStateOf(existing?.let { if (it.exchangeRateToBase == 1.0) "" else it.exchangeRateToBase.toString() } ?: "") }
    var date by remember { mutableStateOf(existing?.date ?: System.currentTimeMillis()) }
    var category by remember { mutableStateOf(existing?.category ?: "Other") }
    var notes by remember { mutableStateOf(existing?.notes ?: "") }
    var errorText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var receiptUri by remember { mutableStateOf<Uri?>(null) }
    var removeReceipt by remember { mutableStateOf(false) }

    val receiptPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> receiptUri = uri }

    val currency = Currencies.byCode(currencyCode)
    val initialParticipants = existing?.splits?.keys?.toSet()?.takeIf { it.isNotEmpty() } ?: group.members.map { it.uid }.toSet()
    val splitState = remember(existing?.id) {
        SplitInputsState(
            initialType = runCatching { SplitType.valueOf(existing?.splitType ?: "EQUAL") }.getOrDefault(SplitType.EQUAL),
            participants = initialParticipants,
            exactText = existing?.splits?.mapValues { (_, v) -> Money.minorToText(v, Currencies.byCode(existing.currency)) } ?: emptyMap(),
            percentText = emptyMap(),
            sharesText = emptyMap()
        )
    }
    // Paid-by inputs (in expense currency)
    val paidByText = remember(existing?.id) {
        mutableStateMapOf<String, String>().apply {
            if (existing != null) existing.paidBy.forEach { (k, v) -> put(k, Money.minorToText(v, Currencies.byCode(existing.currency))) }
            else put(uid, "")
        }
    }
    var paidBySelected by remember(existing?.id) {
        mutableStateOf(existing?.paidBy?.keys?.toSet() ?: setOf(uid))
    }

    // Auto-fill my paid amount preview helper
    fun paidByMinorMap(): Map<String, Long> = paidBySelected.associateWith { Money.parseToMinor(paidByText[it] ?: "", currency) ?: 0L }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(0.dp)) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Text(if (isNew) "Add expense" else "Edit expense", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Button(enabled = !busy, onClick = {
                        errorText = ""
                        val amountMinor = Money.parseToMinor(amountText, currency)
                        if (description.isBlank()) { errorText = "Enter what this expense is for"; return@Button }
                        if (amountMinor == null || amountMinor <= 0) { errorText = "Enter a valid amount"; return@Button }
                        val rate = rateText.trim().toDoubleOrNull() ?: 1.0
                        if (currencyCode != group.info.baseCurrency && (rate <= 0 || !rate.isFinite())) { errorText = "Enter a valid exchange rate to ${group.info.baseCurrency}"; return@Button }
                        val paidMap = paidByMinorMap()
                        if (paidMap.values.sum() != amountMinor) { errorText = "Paid-by amounts must add up to the total amount"; return@Button }
                        val (exact, percent, shares) = splitState.maps(currency)
                        val splitsExpenseCurrency = try {
                            SplitCalculator.calculate(amountMinor, splitState.splitType, splitState.participants.toList(), exact, percent, shares)
                        } catch (e: Exception) { errorText = e.message ?: "Check the split amounts"; return@Button }
                        val baseMinor = Money.convertMinor(amountMinor, rate)
                        val paidBase = try {
                            SplitCalculator.convertPayersToBase(baseMinor, paidMap, rate)
                        } catch (e: Exception) { errorText = e.message ?: "Check who paid"; return@Button }
                        val splitsBase = SplitCalculator.adjustSum(
                            splitsExpenseCurrency.mapValues { (_, v) -> Money.convertMinor(v, rate) }, baseMinor
                        )
                        busy = true
                        val expenseId = existing?.id?.takeIf { it.isNotBlank() }
                            ?: SplitRepository.groupRef(group.id).child("expenses").push().key ?: run { busy = false; errorText = "Could not save"; return@Button }
                        val now = System.currentTimeMillis()
                        fun finish(receiptUrl: String, receiptPath: String) {
                            val record = SplitExpense(
                                id = expenseId, description = description.trim(), category = category, date = date, notes = notes.trim(),
                                currency = currencyCode.uppercase(Locale.ROOT), exchangeRateToBase = rate,
                                amountMinor = amountMinor, baseAmountMinor = baseMinor, splitType = splitState.splitType.name,
                                paidBy = paidBase, splits = splitsBase,
                                createdBy = existing?.createdBy?.takeIf { it.isNotBlank() } ?: uid,
                                createdAt = existing?.createdAt?.takeIf { it > 0 } ?: now, updatedAt = now,
                                receiptUrl = receiptUrl, receiptPath = receiptPath,
                                recurringId = existing?.recurringId ?: ""
                            )
                            SplitRepository.saveExpense(group.id, record, uid, displayName.ifBlank { group.memberName(uid) }, isNew) { err ->
                                busy = false
                                if (err == null) {
                                    if (removeReceipt && existing?.receiptPath?.isNotBlank() == true) SplitRepository.deleteReceiptFile(existing.receiptPath)
                                    onSaved(if (isNew) "Expense added" else "Expense updated")
                                } else errorText = err
                            }
                        }
                        val uri = receiptUri
                        if (uri != null) {
                            SplitRepository.uploadReceipt(group.id, expenseId, uri) { url, path, err ->
                                if (url != null && path != null) finish(url, path) else { busy = false; errorText = err ?: "Receipt upload failed" }
                            }
                        } else if (removeReceipt) {
                            finish("", "")
                        } else {
                            finish(existing?.receiptUrl ?: "", existing?.receiptPath ?: "")
                        }
                    }) { Text(if (busy) "Saving…" else "Save") }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (errorText.isNotBlank()) Text(errorText, color = androidx.compose.ui.graphics.Color.Red, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(description, { description = it }, label = { Text("What is this expense for?") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(amountText, { amountText = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                        label = { Text("Amount") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Text("Currency", fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Currencies.ALL.forEach { c ->
                            FilterChip(selected = currencyCode == c.code, onClick = { currencyCode = c.code }, label = { Text("${c.symbol} ${c.code}") })
                        }
                    }
                    if (currencyCode != group.info.baseCurrency) {
                        OutlinedTextField(rateText, { rateText = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                            label = { Text("Exchange rate: 1 ${currencyCode} = ? ${group.info.baseCurrency} (in ${group.info.baseCurrency} minor units)") },
                            singleLine = true, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            supportingText = { Text("Balances are tracked in ${group.info.baseCurrency}. Leave blank for 1:1. Example: USD to INR ≈ 83.5") })
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { openDatePicker(context, date) { picked -> date = picked } }, modifier = Modifier.weight(1f)) {
                            Text(java.text.SimpleDateFormat("dd MMM yyyy", Locale("en", "IN")).format(java.util.Date(date)))
                        }
                        TextButton(onClick = { date = System.currentTimeMillis() }) { Text("Today") }
                    }
                    Text("Category", fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Food", "Rent", "Bills", "Travel", "Shopping", "Groceries", "Entertainment", "Health", "Other").forEach { c ->
                            FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c) })
                        }
                    }
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notes (optional)") }, modifier = Modifier.fillMaxWidth(), minLines = 2)

                    Text("Receipt photo (optional)", fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        when {
                            receiptUri != null -> ReceiptThumb("", receiptUri, Modifier.size(72.dp))
                            existing?.receiptUrl?.isNotBlank() == true && !removeReceipt -> ReceiptThumb(existing.receiptUrl, null, Modifier.size(72.dp))
                            else -> Box(Modifier.size(72.dp)) { Text("No receipt", color = androidx.compose.ui.graphics.Color.Gray, style = MaterialTheme.typography.bodySmall) }
                        }
                        Column {
                            OutlinedButton(onClick = { receiptPicker.launch("image/*") }) { Text(if (receiptUri != null || existing?.receiptUrl?.isNotBlank() == true) "Change receipt" else "Attach receipt") }
                            if (receiptUri != null || existing?.receiptUrl?.isNotBlank() == true) {
                                TextButton(onClick = { receiptUri = null; removeReceipt = true }) { Text("Remove receipt", color = androidx.compose.ui.graphics.Color.Red) }
                            }
                        }
                    }

                    Text("Who paid?", fontWeight = FontWeight.SemiBold)
                    MemberChipsRow(group.members, paidBySelected) { muid, on ->
                        paidBySelected = if (on) paidBySelected + muid else paidBySelected - muid
                        if (!on) paidByText.remove(muid)
                    }
                    TextButton(onClick = {
                        paidBySelected = setOf(uid)
                        paidByText.clear()
                        paidByText[uid] = amountText
                    }) { Text("I paid the full amount") }
                    paidBySelected.sortedBy { group.memberName(it) }.forEach { muid ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(group.memberName(muid), Modifier.weight(1f))
                            OutlinedTextField(
                                value = paidByText[muid] ?: "",
                                onValueChange = { paidByText[muid] = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                                label = { Text("Paid (${currencyCode})") }, singleLine = true, modifier = Modifier.width(150.dp),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                            )
                        }
                    }
                    val paidSum = paidByMinorMap().values.sum()
                    val amtMinor = Money.parseToMinor(amountText, currency) ?: 0L
                    if (amtMinor > 0) {
                        Text("Paid total: ${Money.format(paidSum, currencyCode)} of ${Money.format(amtMinor, currencyCode)}",
                            color = if (paidSum == amtMinor) EdPurple else androidx.compose.ui.graphics.Color.Red,
                            style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }

                    SplitInputsSection(splitState, group, currency, amountText)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecurringEditorDialog(
    group: SplitGroupData, uid: String, displayName: String, existing: RecurringRule?,
    onDismiss: () -> Unit, onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val isNew = existing == null
    var title by remember { mutableStateOf(existing?.title ?: "") }
    var amountText by remember { mutableStateOf(existing?.let { Money.minorToText(it.amountMinor, Currencies.byCode(it.currency)) } ?: "") }
    var currencyCode by remember { mutableStateOf(existing?.currency ?: group.info.baseCurrency) }
    var rateText by remember { mutableStateOf(existing?.let { if (it.exchangeRateToBase == 1.0) "" else it.exchangeRateToBase.toString() } ?: "") }
    var paidByUid by remember { mutableStateOf(existing?.paidByUid?.takeIf { it.isNotBlank() } ?: uid) }
    var category by remember { mutableStateOf(existing?.category ?: "Bills") }
    var frequency by remember { mutableStateOf(existing?.frequency ?: "MONTHLY") }
    var intervalText by remember { mutableStateOf((existing?.interval ?: 1).toString()) }
    var nextRunAt by remember { mutableStateOf(existing?.nextRunAt ?: System.currentTimeMillis()) }
    var active by remember { mutableStateOf(existing?.active ?: true) }
    var errorText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val currency = Currencies.byCode(currencyCode)
    val splitState = remember(existing?.id) {
        SplitInputsState(
            initialType = runCatching { SplitType.valueOf(existing?.splitType ?: "EQUAL") }.getOrDefault(SplitType.EQUAL),
            participants = existing?.participants?.toSet()?.takeIf { it.isNotEmpty() } ?: group.members.map { it.uid }.toSet(),
            exactText = existing?.exactByUid?.mapValues { (_, v) -> Money.minorToText(v, Currencies.byCode(existing.currency)) } ?: emptyMap(),
            percentText = existing?.percentByUid?.mapValues { (_, v) -> v.toString() } ?: emptyMap(),
            sharesText = existing?.sharesByUid?.mapValues { (_, v) -> v.toString() } ?: emptyMap()
        )
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), shape = RoundedCornerShape(0.dp)) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Text(if (isNew) "Add recurring bill" else "Edit recurring bill", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Button(enabled = !busy, onClick = {
                        errorText = ""
                        val amountMinor = Money.parseToMinor(amountText, currency)
                        if (title.isBlank()) { errorText = "Enter a title (e.g. Rent, WiFi)"; return@Button }
                        if (amountMinor == null || amountMinor <= 0) { errorText = "Enter a valid amount"; return@Button }
                        val rate = rateText.trim().toDoubleOrNull() ?: 1.0
                        if (currencyCode != group.info.baseCurrency && (rate <= 0 || !rate.isFinite())) { errorText = "Enter a valid exchange rate"; return@Button }
                        if (splitState.participants.isEmpty()) { errorText = "Select at least one person to split between"; return@Button }
                        // Validate the split once with the entered amounts so bad templates are rejected early.
                        val (exact, percent, shares) = splitState.maps(currency)
                        try {
                            SplitCalculator.calculate(amountMinor, splitState.splitType, splitState.participants.toList(), exact, percent, shares)
                        } catch (e: Exception) { errorText = e.message ?: "Check the split amounts"; return@Button }
                        val interval = intervalText.trim().toIntOrNull()?.coerceIn(1, 12) ?: 1
                        busy = true
                        val rule = RecurringRule(
                            id = existing?.id ?: "",
                            title = title.trim(), amountMinor = amountMinor, currency = currencyCode.uppercase(Locale.ROOT),
                            exchangeRateToBase = rate, paidByUid = paidByUid, splitType = splitState.splitType.name,
                            participants = splitState.participants.toList(),
                            exactByUid = exact, percentByUid = percent, sharesByUid = shares,
                            category = category, frequency = frequency, interval = interval,
                            nextRunAt = nextRunAt, lastRunAt = existing?.lastRunAt ?: 0L, active = active,
                            createdBy = existing?.createdBy?.takeIf { it.isNotBlank() } ?: uid,
                            createdAt = existing?.createdAt ?: 0L
                        )
                        SplitRepository.saveRecurring(group.id, rule, uid, displayName.ifBlank { group.memberName(uid) }) { err ->
                            busy = false
                            if (err == null) onSaved(if (isNew) "Recurring bill added" else "Recurring bill updated") else errorText = err
                        }
                    }) { Text(if (busy) "Saving…" else "Save") }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (errorText.isNotBlank()) Text(errorText, color = androidx.compose.ui.graphics.Color.Red, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(title, { title = it }, label = { Text("Bill title") }, placeholder = { Text("Rent, WiFi, Cook, Maid…") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(amountText, { amountText = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                        label = { Text("Amount") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    Text("Currency", fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Currencies.ALL.forEach { c ->
                            FilterChip(selected = currencyCode == c.code, onClick = { currencyCode = c.code }, label = { Text("${c.symbol} ${c.code}") })
                        }
                    }
                    if (currencyCode != group.info.baseCurrency) {
                        OutlinedTextField(rateText, { rateText = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                            label = { Text("Exchange rate to ${group.info.baseCurrency}") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    }
                    Text("Paid by (same person each time)", fontWeight = FontWeight.SemiBold)
                    MemberChipsRow(group.members, setOf(paidByUid)) { muid, _ -> paidByUid = muid }
                    Text("Category", fontWeight = FontWeight.SemiBold)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Rent", "Bills", "Food", "Groceries", "Travel", "Other").forEach { c ->
                            FilterChip(selected = category == c, onClick = { category = c }, label = { Text(c) })
                        }
                    }
                    Text("Repeats", fontWeight = FontWeight.SemiBold)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("DAILY", "WEEKLY", "MONTHLY").forEach { f ->
                            FilterChip(selected = frequency == f, onClick = { frequency = f }, label = { Text(f.lowercase(Locale.ROOT).replaceFirstChar { it.uppercase() }) })
                        }
                    }
                    OutlinedTextField(intervalText, { intervalText = it.filter { c -> c.isDigit() }.take(2) },
                        label = { Text("Every N periods (1 = every time)") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("First / next run:", Modifier.weight(1f))
                        OutlinedButton(onClick = { openDatePicker(context, nextRunAt) { picked -> nextRunAt = picked } }) {
                            Text(java.text.SimpleDateFormat("dd MMM yyyy", Locale("en", "IN")).format(java.util.Date(nextRunAt)))
                        }
                        TextButton(onClick = { nextRunAt = System.currentTimeMillis() }) { Text("Today") }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Active", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        Switch(checked = active, onCheckedChange = { active = it })
                    }
                    SplitInputsSection(splitState, group, currency, amountText)
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettleDialog(
    group: SplitGroupData, uid: String, displayName: String, prefill: DebtTransfer?,
    onDismiss: () -> Unit, onSaved: (String) -> Unit
) {
    val context = LocalContext.current
    val baseCurrency = Currencies.byCode(group.info.baseCurrency)
    var fromUid by remember { mutableStateOf(prefill?.fromUid ?: uid) }
    var toUid by remember { mutableStateOf(prefill?.toUid ?: group.members.firstOrNull { it.uid != uid }?.uid ?: uid) }
    var amountText by remember { mutableStateOf(prefill?.let { Money.minorToText(it.amountMinor, baseCurrency) } ?: "") }
    var method by remember { mutableStateOf("UPI") }
    var note by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(System.currentTimeMillis()) }
    var errorText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }

    val amountMinor = Money.parseToMinor(amountText, baseCurrency)
    val toMember = group.members.firstOrNull { it.uid == toUid }
    val upiLink = if (amountMinor != null && amountMinor > 0 && toMember != null)
        UpiLink.build(toMember.upiId, toMember.name, amountMinor, group.info.baseCurrency, "Settle up for ${group.info.name}")
    else null

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Settle up") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (errorText.isNotBlank()) Text(errorText, color = androidx.compose.ui.graphics.Color.Red, fontWeight = FontWeight.SemiBold)
                Text("From (who pays)", fontWeight = FontWeight.SemiBold)
                MemberChipsRow(group.members, setOf(fromUid)) { m, _ -> fromUid = m }
                Text("To (who receives)", fontWeight = FontWeight.SemiBold)
                MemberChipsRow(group.members, setOf(toUid)) { m, _ -> toUid = m }
                OutlinedTextField(amountText, { amountText = it.filter { c -> c.isDigit() || c == '.' }.take(12) },
                    label = { Text("Amount (${group.info.baseCurrency})") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                Text("Method", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("UPI", "Cash", "Bank transfer", "Other").forEach { m ->
                        FilterChip(selected = method == m, onClick = { method = m }, label = { Text(m) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { openDatePicker(context, date) { picked -> date = picked } }, modifier = Modifier.weight(1f)) {
                        Text(java.text.SimpleDateFormat("dd MMM yyyy", Locale("en", "IN")).format(java.util.Date(date)))
                    }
                    TextButton(onClick = { date = System.currentTimeMillis() }) { Text("Today") }
                }
                OutlinedTextField(note, { note = it }, label = { Text("Note (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                if (toMember != null && toMember.upiId.isBlank()) {
                    Text("${toMember.name} has no UPI ID in this group (Members tab).", color = androidx.compose.ui.graphics.Color.Gray, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (upiLink != null) {
                    OutlinedButton(onClick = {
                        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(upiLink))) }
                        catch (_: Exception) { errorText = "No UPI app found on this device" }
                    }) { Text("Pay via UPI") }
                }
                Button(enabled = !busy, onClick = {
                    errorText = ""
                    if (fromUid == toUid) { errorText = "From and To must be different people"; return@Button }
                    val amt = amountMinor
                    if (amt == null || amt <= 0) { errorText = "Enter a valid amount"; return@Button }
                    busy = true
                    val settlement = Settlement(
                        fromUid = fromUid, toUid = toUid, amountMinor = amt, currency = group.info.baseCurrency.uppercase(Locale.ROOT),
                        date = date, method = method, note = note.trim(), createdBy = uid, createdAt = System.currentTimeMillis()
                    )
                    SplitRepository.saveSettlement(group.id, settlement, displayName.ifBlank { group.memberName(uid) }, group) { err ->
                        busy = false
                        if (err == null) onSaved("Settlement recorded") else errorText = err
                    }
                }) { Text(if (busy) "Saving…" else "Mark as settled") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

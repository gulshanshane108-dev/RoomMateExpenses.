package com.roommate.expenses.split

import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ServerValue
import com.google.firebase.storage.FirebaseStorage
import java.util.Calendar
import java.util.Locale

object SplitRepository {
    val db: DatabaseReference get() = FirebaseDatabase.getInstance().reference
    val auth: FirebaseAuth get() = FirebaseAuth.getInstance()
    fun groupRef(groupId: String) = db.child("splitGroups").child(groupId)
    fun userGroupsRef(uid: String) = db.child("users").child(uid).child("splitGroups")

    fun newInviteCode(): String = (100000..999999).random().toString()

    /**
     * RTDB write Tasks only complete on server acknowledgement, which never
     * arrives while offline (the write sits in the disk queue). Treat the
     * write as done after a short grace period so the UI stays responsive
     * offline; the queued write still syncs on reconnect and the local
     * listener immediately reflects the cached value.
     */
    private fun awaitOptimistic(task: Task<Void>, onDone: (String?) -> Unit) {
        val finished = java.util.concurrent.atomic.AtomicBoolean(false)
        fun done(err: String?) {
            if (finished.compareAndSet(false, true)) onDone(err)
        }
        task.addOnCompleteListener { t ->
            if (t.isSuccessful) done(null) else done(t.exception?.message)
        }
        Handler(Looper.getMainLooper()).postDelayed({ done(null) }, 1500L)
    }

    // ---------- Parsing ----------
    fun parseGroup(id: String, s: DataSnapshot): SplitGroupData {
        val infoSnap = s.child("info")
        val info = SplitGroupInfo(
            name = infoSnap.child("name").value as? String ?: "",
            createdBy = infoSnap.child("createdBy").value as? String ?: "",
            createdAt = (infoSnap.child("createdAt").value as? Number)?.toLong() ?: 0L,
            baseCurrency = infoSnap.child("baseCurrency").value as? String ?: "INR",
            simplifyDebts = infoSnap.child("simplifyDebts").value as? Boolean ?: true,
            inviteCode = infoSnap.child("inviteCode").value as? String ?: "",
            archived = infoSnap.child("archived").value as? Boolean ?: false
        )
        val members = s.child("members").children.mapNotNull { m ->
            val uid = m.key ?: return@mapNotNull null
            SplitMember(
                uid = uid,
                name = m.child("name").value as? String ?: "",
                upiId = m.child("upiId").value as? String ?: "",
                role = m.child("role").value as? String ?: "member",
                joinedAt = (m.child("joinedAt").value as? Number)?.toLong() ?: 0L
            )
        }.sortedBy { it.joinedAt }
        val expenses = s.child("expenses").children.mapNotNull { e ->
            val eid = e.key ?: return@mapNotNull null
            SplitExpense(
                id = eid,
                description = e.child("description").value as? String ?: "",
                category = e.child("category").value as? String ?: "Other",
                date = (e.child("date").value as? Number)?.toLong() ?: 0L,
                notes = e.child("notes").value as? String ?: "",
                currency = e.child("currency").value as? String ?: info.baseCurrency,
                exchangeRateToBase = (e.child("exchangeRateToBase").value as? Number)?.toDouble() ?: 1.0,
                amountMinor = (e.child("amountMinor").value as? Number)?.toLong() ?: 0L,
                baseAmountMinor = (e.child("baseAmountMinor").value as? Number)?.toLong() ?: 0L,
                splitType = e.child("splitType").value as? String ?: "EQUAL",
                paidBy = longMap(e.child("paidBy")),
                splits = longMap(e.child("splits")),
                createdBy = e.child("createdBy").value as? String ?: "",
                createdAt = (e.child("createdAt").value as? Number)?.toLong() ?: 0L,
                updatedAt = (e.child("updatedAt").value as? Number)?.toLong() ?: 0L,
                receiptUrl = e.child("receiptUrl").value as? String ?: "",
                receiptPath = e.child("receiptPath").value as? String ?: "",
                recurringId = e.child("recurringId").value as? String ?: ""
            )
        }.sortedByDescending { it.date }
        val settlements = s.child("settlements").children.mapNotNull { st ->
            val sid = st.key ?: return@mapNotNull null
            Settlement(
                id = sid,
                fromUid = st.child("fromUid").value as? String ?: "",
                toUid = st.child("toUid").value as? String ?: "",
                amountMinor = (st.child("amountMinor").value as? Number)?.toLong() ?: 0L,
                currency = st.child("currency").value as? String ?: info.baseCurrency,
                date = (st.child("date").value as? Number)?.toLong() ?: 0L,
                method = st.child("method").value as? String ?: "Cash",
                note = st.child("note").value as? String ?: "",
                createdBy = st.child("createdBy").value as? String ?: "",
                createdAt = (st.child("createdAt").value as? Number)?.toLong() ?: 0L
            )
        }.sortedByDescending { it.date }
        val recurring = s.child("recurring").children.mapNotNull { r ->
            val rid = r.key ?: return@mapNotNull null
            RecurringRule(
                id = rid,
                title = r.child("title").value as? String ?: "",
                amountMinor = (r.child("amountMinor").value as? Number)?.toLong() ?: 0L,
                currency = r.child("currency").value as? String ?: info.baseCurrency,
                exchangeRateToBase = (r.child("exchangeRateToBase").value as? Number)?.toDouble() ?: 1.0,
                paidByUid = r.child("paidByUid").value as? String ?: "",
                splitType = r.child("splitType").value as? String ?: "EQUAL",
                participants = r.child("participants").children.mapNotNull { it.value as? String },
                exactByUid = longMap(r.child("exactByUid")),
                percentByUid = r.child("percentByUid").children.mapNotNull { c ->
                    val k = c.key ?: return@mapNotNull null
                    k to ((c.value as? Number)?.toDouble() ?: 0.0)
                }.toMap(),
                sharesByUid = longMap(r.child("sharesByUid")),
                category = r.child("category").value as? String ?: "Bills",
                frequency = r.child("frequency").value as? String ?: "MONTHLY",
                interval = (r.child("interval").value as? Number)?.toInt() ?: 1,
                nextRunAt = (r.child("nextRunAt").value as? Number)?.toLong() ?: System.currentTimeMillis(),
                lastRunAt = (r.child("lastRunAt").value as? Number)?.toLong() ?: 0L,
                active = r.child("active").value as? Boolean ?: true,
                createdBy = r.child("createdBy").value as? String ?: "",
                createdAt = (r.child("createdAt").value as? Number)?.toLong() ?: 0L
            )
        }.sortedBy { it.nextRunAt }
        val activity = s.child("activity").children.mapNotNull { a ->
            val aid = a.key ?: return@mapNotNull null
            GroupActivity(
                id = aid,
                type = a.child("type").value as? String ?: "",
                actorUid = a.child("actorUid").value as? String ?: "",
                actorName = a.child("actorName").value as? String ?: "",
                at = (a.child("at").value as? Number)?.toLong() ?: 0L,
                refId = a.child("refId").value as? String ?: "",
                summary = a.child("summary").value as? String ?: ""
            )
        }.sortedByDescending { it.at }
        return SplitGroupData(id, info, members, expenses, settlements, recurring, activity)
    }

    private fun longMap(s: DataSnapshot): Map<String, Long> =
        s.children.mapNotNull { c -> val k = c.key ?: return@mapNotNull null; k to ((c.value as? Number)?.toLong() ?: 0L) }.toMap()

    // ---------- Writes ----------
    fun createGroup(name: String, baseCurrency: String, uid: String, displayName: String, onDone: (String?) -> Unit) {
        val gid = groupRef("").push().key ?: return onDone("Could not create group")
        val code = newInviteCode()
        val now = System.currentTimeMillis()
        val updates = mutableMapOf<String, Any?>()
        updates["splitGroups/$gid/info"] = mapOf(
            "name" to name.trim(), "createdBy" to uid, "createdAt" to ServerValue.TIMESTAMP,
            "baseCurrency" to baseCurrency.uppercase(Locale.ROOT), "simplifyDebts" to true,
            "inviteCode" to code, "archived" to false
        )
        updates["splitGroups/$gid/members/$uid"] = mapOf(
            "uid" to uid, "name" to displayName.ifBlank { "Member" }, "upiId" to "", "role" to "admin", "joinedAt" to now
        )
        updates["splitInviteCodes/$code"] = gid
        updates["users/$uid/splitGroups/$gid"] = true
        val actId = groupRef(gid).child("activity").push().key ?: "a$now"
        updates["splitGroups/$gid/activity/$actId"] = mapOf(
            "type" to "group_created", "actorUid" to uid, "actorName" to displayName,
            "at" to ServerValue.TIMESTAMP, "refId" to gid, "summary" to "${displayName} created the group"
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun joinGroupByCode(code: String, uid: String, displayName: String, onDone: (String?) -> Unit) {
        val clean = code.trim()
        if (clean.length < 6) return onDone("Enter the 6-digit invite code")
        db.child("splitInviteCodes").child(clean).get()
            .addOnSuccessListener { snap ->
                val gid = snap.getValue(String::class.java)
                if (gid.isNullOrBlank()) { onDone("That invite code was not found"); return@addOnSuccessListener }
                val updates = mutableMapOf<String, Any?>()
                updates["splitGroups/$gid/members/$uid"] = mapOf(
                    "uid" to uid, "name" to displayName.ifBlank { "Member" }, "upiId" to "", "role" to "member",
                    "joinedAt" to ServerValue.TIMESTAMP
                )
                updates["users/$uid/splitGroups/$gid"] = true
                val actId = groupRef(gid).child("activity").push().key ?: "a${System.currentTimeMillis()}"
                updates["splitGroups/$gid/activity/$actId"] = mapOf(
                    "type" to "member_joined", "actorUid" to uid, "actorName" to displayName,
                    "at" to ServerValue.TIMESTAMP, "refId" to gid, "summary" to "${displayName} joined the group"
                )
                awaitOptimistic(db.updateChildren(updates), onDone)
            }
            .addOnFailureListener { onDone(it.message) }
    }

    fun rotateInviteCode(groupId: String, onDone: (String?) -> Unit) {
        val code = newInviteCode()
        val updates = mutableMapOf<String, Any?>()
        updates["splitGroups/$groupId/info/inviteCode"] = code
        updates["splitInviteCodes/$code"] = groupId
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun setArchived(groupId: String, archived: Boolean, onDone: (String?) -> Unit) {
        groupRef(groupId).child("info/archived").setValue(archived)
            
    }

    fun setSimplifyDebts(groupId: String, simplify: Boolean) {
        groupRef(groupId).child("info/simplifyDebts").setValue(simplify)
    }

    fun updateMemberUpi(groupId: String, uid: String, upiId: String, onDone: (String?) -> Unit) {
        groupRef(groupId).child("members/$uid/upiId").setValue(upiId.trim())
            
    }

    fun leaveGroup(groupId: String, uid: String, displayName: String, onDone: (String?) -> Unit) {
        val updates = mutableMapOf<String, Any?>()
        updates["splitGroups/$groupId/members/$uid"] = null
        updates["users/$uid/splitGroups/$groupId"] = null
        val actId = groupRef(groupId).child("activity").push().key ?: "a${System.currentTimeMillis()}"
        updates["splitGroups/$groupId/activity/$actId"] = mapOf(
            "type" to "member_left", "actorUid" to uid, "actorName" to displayName,
            "at" to ServerValue.TIMESTAMP, "refId" to groupId, "summary" to "$displayName left the group"
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun removeMember(groupId: String, memberUid: String, actorUid: String, actorName: String, memberName: String, onDone: (String?) -> Unit) {
        val updates = mutableMapOf<String, Any?>()
        updates["splitGroups/$groupId/members/$memberUid"] = null
        updates["users/$memberUid/splitGroups/$groupId"] = null
        val actId = groupRef(groupId).child("activity").push().key ?: "a${System.currentTimeMillis()}"
        updates["splitGroups/$groupId/activity/$actId"] = mapOf(
            "type" to "member_removed", "actorUid" to actorUid, "actorName" to actorName,
            "at" to ServerValue.TIMESTAMP, "refId" to memberUid, "summary" to "$actorName removed $memberName from the group"
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun expenseToMap(e: SplitExpense): Map<String, Any?> = mapOf(
        "description" to e.description, "category" to e.category, "date" to e.date, "notes" to e.notes,
        "currency" to e.currency, "exchangeRateToBase" to e.exchangeRateToBase,
        "amountMinor" to e.amountMinor, "baseAmountMinor" to e.baseAmountMinor,
        "splitType" to e.splitType, "paidBy" to e.paidBy, "splits" to e.splits,
        "createdBy" to e.createdBy, "createdAt" to e.createdAt, "updatedAt" to ServerValue.TIMESTAMP,
        "receiptUrl" to e.receiptUrl, "receiptPath" to e.receiptPath, "recurringId" to e.recurringId
    )

    fun saveExpense(groupId: String, expense: SplitExpense, actorUid: String, actorName: String, isNew: Boolean, onDone: (String?) -> Unit) {
        val id = expense.id.ifBlank { groupRef(groupId).child("expenses").push().key ?: return onDone("Could not save expense") }
        expense.id = id
        val updates = mutableMapOf<String, Any?>()
        updates["splitGroups/$groupId/expenses/$id"] = expenseToMap(expense)
        val actId = groupRef(groupId).child("activity").push().key ?: "a${System.currentTimeMillis()}"
        val base = Currencies.byCode(groupExpenseCurrency(groupId, expense))
        val summary = if (isNew)
            "$actorName added \"${expense.description}\" (${Money.format(expense.baseAmountMinor, base.code)})"
        else "$actorName edited \"${expense.description}\""
        updates["splitGroups/$groupId/activity/$actId"] = mapOf(
            "type" to if (isNew) "expense_added" else "expense_edited", "actorUid" to actorUid, "actorName" to actorName,
            "at" to ServerValue.TIMESTAMP, "refId" to id, "summary" to summary
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    private fun groupExpenseCurrency(groupId: String, e: SplitExpense): String = e.currency

    fun deleteExpense(groupId: String, expense: SplitExpense, actorUid: String, actorName: String, onDone: (String?) -> Unit) {
        val updates = mutableMapOf<String, Any?>()
        updates["splitGroups/$groupId/expenses/${expense.id}"] = null
        val actId = groupRef(groupId).child("activity").push().key ?: "a${System.currentTimeMillis()}"
        updates["splitGroups/$groupId/activity/$actId"] = mapOf(
            "type" to "expense_deleted", "actorUid" to actorUid, "actorName" to actorName,
            "at" to ServerValue.TIMESTAMP, "refId" to expense.id, "summary" to "$actorName deleted \"${expense.description}\""
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun saveSettlement(groupId: String, s: Settlement, actorName: String, group: SplitGroupData, onDone: (String?) -> Unit) {
        val id = groupRef(groupId).child("settlements").push().key ?: return onDone("Could not record settlement")
        s.id = id
        val updates = mutableMapOf<String, Any?>()
        updates["splitGroups/$groupId/settlements/$id"] = mapOf(
            "fromUid" to s.fromUid, "toUid" to s.toUid, "amountMinor" to s.amountMinor, "currency" to s.currency,
            "date" to s.date, "method" to s.method, "note" to s.note, "createdBy" to s.createdBy,
            "createdAt" to ServerValue.TIMESTAMP
        )
        val actId = groupRef(groupId).child("activity").push().key ?: "a${System.currentTimeMillis()}"
        updates["splitGroups/$groupId/activity/$actId"] = mapOf(
            "type" to "settlement", "actorUid" to s.createdBy, "actorName" to actorName,
            "at" to ServerValue.TIMESTAMP, "refId" to id,
            "summary" to "${group.memberName(s.fromUid)} settled ${Money.format(s.amountMinor, s.currency)} with ${group.memberName(s.toUid)}"
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun deleteSettlement(groupId: String, s: Settlement, actorUid: String, actorName: String, onDone: (String?) -> Unit) {
        val updates = mutableMapOf<String, Any?>()
        updates["splitGroups/$groupId/settlements/${s.id}"] = null
        val actId = groupRef(groupId).child("activity").push().key ?: "a${System.currentTimeMillis()}"
        updates["splitGroups/$groupId/activity/$actId"] = mapOf(
            "type" to "settlement_deleted", "actorUid" to actorUid, "actorName" to actorName,
            "at" to ServerValue.TIMESTAMP, "refId" to s.id, "summary" to "$actorName removed a settlement record"
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun saveRecurring(groupId: String, rule: RecurringRule, actorUid: String, actorName: String, onDone: (String?) -> Unit) {
        val id = rule.id.ifBlank { groupRef(groupId).child("recurring").push().key ?: return onDone("Could not save recurring bill") }
        rule.id = id
        val map = mapOf<String, Any?>(
            "title" to rule.title, "amountMinor" to rule.amountMinor, "currency" to rule.currency,
            "exchangeRateToBase" to rule.exchangeRateToBase, "paidByUid" to rule.paidByUid, "splitType" to rule.splitType,
            "participants" to rule.participants, "exactByUid" to rule.exactByUid, "percentByUid" to rule.percentByUid,
            "sharesByUid" to rule.sharesByUid, "category" to rule.category, "frequency" to rule.frequency,
            "interval" to rule.interval, "nextRunAt" to rule.nextRunAt, "lastRunAt" to rule.lastRunAt,
            "active" to rule.active, "createdBy" to rule.createdBy, "createdAt" to if (rule.createdAt == 0L) ServerValue.TIMESTAMP else rule.createdAt
        )
        val updates = mutableMapOf<String, Any?>("splitGroups/$groupId/recurring/$id" to map)
        val actId = groupRef(groupId).child("activity").push().key ?: "a${System.currentTimeMillis()}"
        updates["splitGroups/$groupId/activity/$actId"] = mapOf(
            "type" to "recurring_saved", "actorUid" to actorUid, "actorName" to actorName,
            "at" to ServerValue.TIMESTAMP, "refId" to id, "summary" to "$actorName set up recurring bill \"${rule.title}\""
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    fun deleteRecurring(groupId: String, ruleId: String, actorUid: String, actorName: String, title: String, onDone: (String?) -> Unit) {
        val updates = mutableMapOf<String, Any?>()
        updates["splitGroups/$groupId/recurring/$ruleId"] = null
        val actId = groupRef(groupId).child("activity").push().key ?: "a${System.currentTimeMillis()}"
        updates["splitGroups/$groupId/activity/$actId"] = mapOf(
            "type" to "recurring_deleted", "actorUid" to actorUid, "actorName" to actorName,
            "at" to ServerValue.TIMESTAMP, "refId" to ruleId, "summary" to "$actorName removed recurring bill \"$title\""
        )
        awaitOptimistic(db.updateChildren(updates), onDone)
    }

    /**
     * Generates due recurring expenses idempotently. Each generated expense uses
     * a deterministic ID rec_<ruleId>_<periodKey>, and nextRunAt advances.
     * Returns number generated. Blocking version for the WorkManager worker.
     */
    fun generateDueRecurringBlocking(groupId: String, group: SplitGroupData, actorNameForActivity: String): Int {
        var generated = 0
        val now = System.currentTimeMillis()
        for (rule in group.recurring.filter { it.active && it.nextRunAt <= now }) {
            var next = rule.nextRunAt
            var guard = 0
            while (next <= now && guard < 24) {
                guard++
                val expenseId = RecurringSchedule.periodKey(rule.id, next, rule.frequency)
                val baseMinor = Money.convertMinor(rule.amountMinor, rule.exchangeRateToBase)
                val participants = rule.participants.ifEmpty { group.members.map { it.uid } }
                val splits = try {
                    val inRuleCurrency = SplitCalculator.calculate(
                        rule.amountMinor, SplitType.valueOf(rule.splitType), participants,
                        rule.exactByUid, rule.percentByUid, rule.sharesByUid
                    )
                    SplitCalculator.adjustSum(
                        inRuleCurrency.mapValues { (_, v) -> Money.convertMinor(v, rule.exchangeRateToBase) },
                        baseMinor
                    )
                } catch (_: Exception) { null }
                if (splits != null && participants.isNotEmpty()) {
                    val expenseRef = groupRef(groupId).child("expenses").child(expenseId)
                    val existing = Tasks.await(expenseRef.get())
                    if (!existing.exists()) {
                        val expense = SplitExpense(
                            id = expenseId, description = rule.title, category = rule.category, date = next,
                            notes = "Recurring bill", currency = rule.currency, exchangeRateToBase = rule.exchangeRateToBase,
                            amountMinor = rule.amountMinor, baseAmountMinor = baseMinor, splitType = rule.splitType,
                            paidBy = mapOf(rule.paidByUid to baseMinor), splits = splits,
                            createdBy = rule.createdBy, createdAt = now, updatedAt = now, recurringId = rule.id
                        )
                        val updates = mutableMapOf<String, Any?>()
                        updates["splitGroups/$groupId/expenses/$expenseId"] = expenseToMap(expense)
                        val actId = "act_$expenseId"
                        updates["splitGroups/$groupId/activity/$actId"] = mapOf(
                            "type" to "recurring_generated", "actorUid" to rule.createdBy, "actorName" to actorNameForActivity,
                            "at" to ServerValue.TIMESTAMP, "refId" to expenseId,
                            "summary" to "Recurring bill \"${rule.title}\" was added automatically"
                        )
                        Tasks.await(db.updateChildren(updates))
                        generated++
                    }
                }
                next = RecurringSchedule.nextRunAfter(next, rule.frequency, rule.interval)
            }
            val updates = mutableMapOf<String, Any?>(
                "splitGroups/$groupId/recurring/${rule.id}/nextRunAt" to next,
                "splitGroups/$groupId/recurring/${rule.id}/lastRunAt" to now
            )
            Tasks.await(db.updateChildren(updates))
        }
        return generated
    }

    fun uploadReceipt(groupId: String, expenseId: String, uri: Uri, onDone: (url: String?, path: String?, error: String?) -> Unit) {
        val path = "splitReceipts/$groupId/$expenseId/${System.currentTimeMillis()}.jpg"
        val ref = FirebaseStorage.getInstance().reference.child(path)
        ref.putFile(uri)
            .continueWithTask { task -> if (task.isSuccessful) ref.downloadUrl else throw task.exception ?: IllegalStateException("Upload failed") }
            .addOnSuccessListener { url -> onDone(url.toString(), path, null) }
            .addOnFailureListener { onDone(null, null, it.message) }
    }

    fun deleteReceiptFile(path: String) {
        if (path.isBlank()) return
        FirebaseStorage.getInstance().reference.child(path).delete()
    }

    fun startOfDayMillis(at: Long): Long = Calendar.getInstance().apply {
        timeInMillis = at
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
}

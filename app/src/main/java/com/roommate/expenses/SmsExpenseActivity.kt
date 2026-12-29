package com.roommate.expenses

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.FirebaseDatabase
import com.roommate.expenses.ui.*
import org.json.JSONArray
import java.util.Calendar

class SmsExpenseActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val amount = intent.getDoubleExtra("amount", 0.0)
        val merchant = intent.getStringExtra("merchant").orEmpty()
        val smsBody = intent.getStringExtra("smsBody").orEmpty()
        val prefs = getSharedPreferences("room_session", MODE_PRIVATE)
        val auth = FirebaseAuth.getInstance()
        val uid = auth.currentUser?.uid.orEmpty()
        val rooms = loadTargetRooms(prefs, uid)
        val activeRoom = prefs.getString("active_room_$uid", "").orEmpty()
        val defaultTarget = if (rooms.any { it.first == activeRoom }) activeRoom else "personal"
        val myName = prefs.getString("myName_$uid", "").orEmpty().ifBlank {
            auth.currentUser?.email?.substringBefore('@').orEmpty().ifBlank { "Member" }
        }

        setContent {
            RoomTheme {
                SmsExpensePopup(
                    amount = amount,
                    smsBody = smsBody,
                    initialItem = merchant,
                    rooms = rooms,
                    defaultTarget = defaultTarget,
                    signedIn = uid.isNotBlank(),
                    myName = myName,
                    uid = uid,
                    onDismiss = { finish() },
                    onOpenApp = {
                        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                        finish()
                    },
                    onSaved = {
                        Toast.makeText(this, "Expense added", Toast.LENGTH_SHORT).show()
                        finish()
                    }
                )
            }
        }
    }

    private fun loadTargetRooms(prefs: android.content.SharedPreferences, uid: String): List<Pair<String, String>> {
        if (uid.isBlank()) return emptyList()
        val result = mutableListOf<Pair<String, String>>()
        try {
            val raw = prefs.getString("saved_rooms_$uid", "").orEmpty()
            if (raw.isNotBlank()) {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id")
                    if (id.isNotBlank()) result.add(id to o.optString("name").ifBlank { "Room" })
                }
            }
        } catch (_: Exception) {
        }
        val activeId = prefs.getString("active_room_$uid", "").orEmpty()
        if (activeId.isNotBlank() && result.none { it.first == activeId }) {
            val activeName = prefs.getString("roomName_$uid", "").orEmpty().ifBlank { "Room" }
            result.add(activeId to activeName)
        }
        return result.distinctBy { it.first }
    }
}

@Composable
private fun SmsExpensePopup(
    amount: Double,
    smsBody: String,
    initialItem: String,
    rooms: List<Pair<String, String>>,
    defaultTarget: String,
    signedIn: Boolean,
    myName: String,
    uid: String,
    onDismiss: () -> Unit,
    onOpenApp: () -> Unit,
    onSaved: () -> Unit
) {
    var target by remember { mutableStateOf(defaultTarget) }
    var item by remember { mutableStateOf(initialItem) }
    var expanded by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }

    fun targetLabel(value: String): String =
        if (value == "personal") "Personal" else rooms.firstOrNull { it.first == value }?.second ?: "Personal"

    fun save() {
        if (!signedIn) {
            error = "Sign in to RoomMate Expenses to add this expense"
            return
        }
        if (item.isBlank()) {
            error = "Enter what you spent on"
            return
        }
        val db = FirebaseDatabase.getInstance().reference
        val ref = if (target == "personal") {
            db.child("users").child(uid).child("personalExpenses")
        } else {
            db.child("rooms").child(target).child("expenses")
        }
        val id = ref.push().key ?: run {
            error = "Could not create expense"
            return
        }
        val cal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val record = Expense(
            id = id,
            memberUid = uid,
            memberName = if (target == "personal") "You" else myName,
            item = item.trim(),
            amount = amount,
            category = "Other",
            date = cal.timeInMillis
        )
        ref.child(id).setValue(record)
        onSaved()
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(24.dp), color = Color.White, tonalElevation = 2.dp) {
            Column(Modifier.fillMaxWidth()) {
                Box(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                        .background(Brush.horizontalGradient(HomeGradient))
                        .padding(horizontal = 20.dp, vertical = 18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconCircle(Icons.Filled.Sms, listOf(Color.White.copy(alpha = 0.28f), Color.White.copy(alpha = 0.28f)), size = 38.dp, iconSize = 20.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("SMS expense detected", color = Color.White.copy(alpha = 0.88f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    SmsParser.formatAmount(amount),
                                    style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.ExtraBold,
                                    color = Color.White
                                )
                            }
                        }
                        if (smsBody.isNotBlank()) {
                            Text(smsBody, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.88f), maxLines = 3)
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!signedIn) {
                        Text("Sign in to RoomMate Expenses to add this expense.", color = AppColors.Danger, fontWeight = FontWeight.SemiBold)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Close", color = AppColors.Muted, fontWeight = FontWeight.SemiBold) }
                            GradientButton(onClick = onOpenApp, colors = HomeGradient, modifier = Modifier.weight(1f)) { Text("Open app", fontWeight = FontWeight.Bold) }
                        }
                        return@Column
                    }
                    Text("Add to", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    Box(Modifier.fillMaxWidth()) {
                        OutlinedButton(
                            onClick = { expanded = true },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(targetLabel(target), fontWeight = FontWeight.SemiBold)
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            DropdownMenuItem(
                                text = { Text("Personal") },
                                onClick = {
                                    target = "personal"
                                    expanded = false
                                }
                            )
                            rooms.forEach { (roomId, roomLabel) ->
                                DropdownMenuItem(
                                    text = { Text(roomLabel) },
                                    onClick = {
                                        target = roomId
                                        expanded = false
                                    }
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = item,
                        onValueChange = { item = it },
                        label = { Text("What did you spend on?") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    if (error.isNotBlank()) Text(error, color = AppColors.Danger, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) { Text("Dismiss", color = AppColors.Muted, fontWeight = FontWeight.SemiBold) }
                        GradientButton(onClick = { save() }, colors = HomeGradient, modifier = Modifier.weight(1f)) { Text("Add expense", fontWeight = FontWeight.Bold) }
                    }
                }
            }
        }
    }
}

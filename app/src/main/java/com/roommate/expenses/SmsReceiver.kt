package com.roommate.expenses

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.google.firebase.auth.FirebaseAuth

class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val prefs = context.getSharedPreferences("room_session", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("sms_detection_enabled", false)) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) != PackageManager.PERMISSION_GRANTED) return
        if (FirebaseAuth.getInstance().currentUser == null) return

        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        messages.groupBy { it.originatingAddress.orEmpty() }.forEach { (_, parts) ->
            val body = parts.joinToString("") { it.messageBody.orEmpty() }
            val parsed = SmsParser.parseDebitSms(body) ?: return@forEach
            val stamp = parts.firstOrNull()?.timestampMillis ?: System.currentTimeMillis()
            val hash = "${body.hashCode()}-${stamp / 60000}"
            val seen = prefs.getStringSet("sms_seen_hashes", emptySet()).orEmpty().toMutableSet()
            if (hash in seen) return@forEach
            seen.add(hash)
            while (seen.size > 50) seen.remove(seen.first())
            prefs.edit().putStringSet("sms_seen_hashes", seen).apply()

            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)) {
                val launch = Intent(context, SmsExpenseActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    putExtra("amount", parsed.amount)
                    putExtra("merchant", parsed.merchant)
                    putExtra("smsBody", body)
                }
                try {
                    context.startActivity(launch)
                } catch (_: Exception) {
                    AppNotifications.showExpensePrompt(context, "sms-$hash", parsed.amount, parsed.merchant, body)
                }
            } else {
                AppNotifications.showExpensePrompt(context, "sms-$hash", parsed.amount, parsed.merchant, body)
            }
        }
    }
}

package com.roommate.expenses

import android.Manifest
import android.app.DatePickerDialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.DatePicker
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MeetingRoom
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sms
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.database.*
import com.google.firebase.messaging.FirebaseMessaging
import com.roommate.expenses.daily.DailyMember
import com.roommate.expenses.daily.DailyScreen
import com.roommate.expenses.split.SplitScreen
import com.roommate.expenses.ui.*
import java.text.SimpleDateFormat
import java.util.*
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class Member(val uid: String = "", val name: String = "", val whatsapp: String = "", val role: String = "member")
data class Expense(val id: String = "", val memberUid: String = "", val memberName: String = "", val item: String = "", val amount: Double = 0.0, val category: String = "Other", val date: Long = System.currentTimeMillis())
data class Note(val id: String = "", val text: String = "", val authorUid: String = "", val authorName: String = "", val date: Long = System.currentTimeMillis())
data class SavedRoom(val id: String = "", val name: String = "", val invite: String = "")

private val Purple = AppColors.Violet
private val Pale = AppColors.SurfaceSoft
private val EmailPattern = Regex("^[A-Za-z0-9+_.-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$")

private fun isValidEmail(value: String) = EmailPattern.matches(value.trim())

private fun isValidPhone(value: String) = value.trim().count { it.isDigit() } in 10..15

private fun startOfDay(value: Long): Long = Calendar.getInstance().apply {
    timeInMillis = value
    set(Calendar.HOUR_OF_DAY, 0)
    set(Calendar.MINUTE, 0)
    set(Calendar.SECOND, 0)
    set(Calendar.MILLISECOND, 0)
}.timeInMillis

private fun endOfDay(value: Long): Long = Calendar.getInstance().apply {
    timeInMillis = value
    set(Calendar.HOUR_OF_DAY, 23)
    set(Calendar.MINUTE, 59)
    set(Calendar.SECOND, 59)
    set(Calendar.MILLISECOND, 999)
}.timeInMillis

private fun dateLabel(value: Long): String = SimpleDateFormat("dd MMM yyyy", Locale("en", "IN")).format(Date(value))

private fun formatMoney(value: Double) = "₹" + String.format(Locale("en", "IN"), "%,.2f", value)

private fun passwordIssue(value: String): String? = when {
    value.length < 8 -> "Password must be at least 8 characters"
    !value.any { it.isLetter() } -> "Password must include at least one letter"
    !value.any { it.isDigit() } -> "Password must include at least one number"
    else -> null
}

private fun friendlyAuthError(error: Exception): String = when (error) {
    is FirebaseAuthInvalidCredentialsException -> "Incorrect email or password."
    is FirebaseAuthInvalidUserException -> "No account found for this email."
    is FirebaseAuthUserCollisionException -> "An account already exists with this email."
    is FirebaseAuthWeakPasswordException -> "Password is too weak. Use at least 8 characters with letters and numbers."
    else -> when {
        error.message?.contains("network", true) == true -> "No internet connection. Please try again."
        error.message?.contains("too-many-requests", true) == true -> "Too many attempts. Please wait and try again."
        else -> error.message ?: "Authentication failed. Please try again."
    }
}

class MainActivity : ComponentActivity() {
    private val requestedTab = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FirebaseApp.initializeApp(this)
        consumeNotificationIntent(intent)
        setContent { RoomTheme { RoomMateApp(requestedTab) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeNotificationIntent(intent)
    }

    /** Opens the destination the tapped notification belongs to (Split lives inside Room, or Daily). */
    private fun consumeNotificationIntent(intent: Intent?) {
        val type = intent?.getStringExtra("notificationType") ?: return
        when {
            type.startsWith("split", ignoreCase = true) -> requestedTab.value = "Split"
            type.startsWith("daily", ignoreCase = true) -> requestedTab.value = "Daily"
        }
        intent.removeExtra("notificationType")
    }
}

@Composable fun RoomMateApp(requestedTab: MutableState<String?> = remember { mutableStateOf(null) }) {
    val auth = remember { FirebaseAuth.getInstance() }
    val db = remember { FirebaseDatabase.getInstance().reference }
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("room_session", Context.MODE_PRIVATE) }
    var uid by remember { mutableStateOf(auth.currentUser?.uid.orEmpty()) }
    var signedIn by remember { mutableStateOf(auth.currentUser != null) }
    var signupName by remember { mutableStateOf("") }
    var signupPhone by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var isSignUp by remember { mutableStateOf(false) }
    var showPassword by remember { mutableStateOf(false) }
    var showConfirmPassword by remember { mutableStateOf(false) }
    var linkEmail by remember { mutableStateOf("") }
    var linkPassword by remember { mutableStateOf("") }
    var linkConfirmPassword by remember { mutableStateOf("") }
    var showLinkPassword by remember { mutableStateOf(false) }
    var accountVersion by remember { mutableStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var roomId by remember { mutableStateOf("") }
    var myName by remember { mutableStateOf("") }
    var whatsapp by remember { mutableStateOf("") }
    var invite by remember { mutableStateOf("") }
    var roomName by remember { mutableStateOf("") }
    var item by remember { mutableStateOf("") }
    var amount by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Food") }
    var message by remember { mutableStateOf("Connecting to your room…") }
    var splitMessage by remember { mutableStateOf("") }
    var dailyMessage by remember { mutableStateOf("") }
    var expenses by remember { mutableStateOf(listOf<Expense>()) }
    var personalExpenses by remember { mutableStateOf(listOf<Expense>()) }
    var members by remember { mutableStateOf(listOf<Member>()) }
    var isAdmin by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf("Home") }
    var previousTab by remember { mutableStateOf("Home") }
    // App mode: "Personal" shows only the Home tab; "Room" shows Room and Daily (Split lives inside Room).
    var appMode by remember { mutableStateOf("Personal") }
    // True once the signed-in session (per-user mode pref + saved rooms) has been restored.
    var restored by remember { mutableStateOf(false) }
    var roomSection by remember { mutableStateOf("Overview") }
    var homeSection by remember { mutableStateOf("Overview") }

    fun defaultTabForMode(mode: String) = if (mode == "Room") "Room" else "Home"
    fun visibleTabs(): List<String> = if (appMode == "Room") listOf("Room", "Daily") else listOf("Home")
    fun saveMode(mode: String) {
        appMode = mode
        if (uid.isNotBlank()) prefs.edit().putString("app_mode_$uid", mode).apply()
    }
    fun switchMode(mode: String) {
        if (appMode == mode) return
        saveMode(mode)
        val target = defaultTabForMode(mode)
        previousTab = target
        tab = target
    }
    fun ensureRoomMode() {
        if (appMode != "Room") switchMode("Room")
    }
    // Opens the destination a notification belongs to (Split lives inside Room, Daily is its own tab).
    fun applyRequestedTab(wanted: String) {
        when (wanted) {
            "Split" -> {
                ensureRoomMode()
                roomSection = "Split"
                tab = "Room"
                previousTab = "Room"
            }
            "Daily" -> {
                ensureRoomMode()
                tab = "Daily"
                previousTab = "Daily"
            }
            "Room" -> {
                ensureRoomMode()
                tab = "Room"
                previousTab = "Room"
            }
            "Home" -> {
                if (appMode != "Personal") switchMode("Personal")
                tab = "Home"
                previousTab = "Home"
            }
            else -> if (wanted in visibleTabs()) {
                tab = wanted
                previousTab = wanted
            }
        }
    }
    // Tapping a split/daily notification (cold start or while running) opens its destination once restored.
    LaunchedEffect(requestedTab.value, signedIn, restored) {
        val wanted = requestedTab.value
        if (wanted != null && signedIn && restored) {
            applyRequestedTab(wanted)
            requestedTab.value = null
        }
    }
    // Keep the selected tab inside the tabs offered by the current mode.
    LaunchedEffect(appMode) {
        val allowed = visibleTabs()
        if (tab != "Profile" && tab !in allowed) tab = defaultTabForMode(appMode)
        if (previousTab !in allowed) previousTab = defaultTabForMode(appMode)
    }
    // Bottom tabs depend on the mode; Profile is toggled from the top-left avatar button.
    fun openTab(next: String) {
        if (next !in visibleTabs()) return
        if (tab == "Profile") previousTab = next
        tab = next
    }
    fun returnFromProfile() {
        val allowed = visibleTabs()
        tab = previousTab.takeIf { it in allowed } ?: defaultTabForMode(appMode)
    }
    fun toggleProfile() {
        if (tab == "Profile") {
            returnFromProfile()
        } else {
            previousTab = tab
            tab = "Profile"
        }
    }
    BackHandler(enabled = signedIn && tab == "Profile") {
        returnFromProfile()
    }
    val dailyMembers = remember(members) { members.map { DailyMember(uid = it.uid, name = it.name, role = it.role) } }
    var editing by remember { mutableStateOf<Expense?>(null) }
    var expenseEditorOpen by remember { mutableStateOf(false) }
    var expenseEditorPersonal by remember { mutableStateOf(true) }
    var expenseEditorError by remember { mutableStateOf("") }
    var restoring by remember { mutableStateOf(false) }
    var expenseDate by remember { mutableStateOf(System.currentTimeMillis()) }
    var nameFilter by remember { mutableStateOf("") }
    var dateFrom by remember { mutableStateOf<Long?>(null) }
    var dateTo by remember { mutableStateOf<Long?>(null) }
    var memberFilterUid by remember { mutableStateOf("") }
    var nameFilterDraft by remember { mutableStateOf("") }
    var dateFromDraft by remember { mutableStateOf<Long?>(null) }
    var dateToDraft by remember { mutableStateOf<Long?>(null) }
    var memberFilterDraftUid by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf(listOf<Note>()) }
    var personalNotes by remember { mutableStateOf(listOf<Note>()) }
    var noteText by remember { mutableStateOf("") }
    var profileName by remember { mutableStateOf("") }
    var savedRooms by remember { mutableStateOf(listOf<SavedRoom>()) }
    var expenseToDelete by remember { mutableStateOf<Expense?>(null) }
    var expenseToDeletePersonal by remember { mutableStateOf(false) }
    var memberToRemove by remember { mutableStateOf<Member?>(null) }
    var noteToDelete by remember { mutableStateOf<Note?>(null) }
    var noteToDeletePersonal by remember { mutableStateOf(false) }
    var expenseAddedPopup by remember { mutableStateOf<String?>(null) }
    var availableUpdate by remember { mutableStateOf<AppUpdate?>(null) }
    var updateBusy by remember { mutableStateOf(false) }
    var updateError by remember { mutableStateOf("") }
    var notifications by remember { mutableStateOf(AppNotifications.list(context)) }
    var showNotifications by remember { mutableStateOf(false) }
    var knownNoteIds by remember { mutableStateOf(emptySet<String>()) }
    var knownMemberIds by remember { mutableStateOf(emptySet<String>()) }
    var membersBaseline by remember { mutableStateOf(false) }
    var notesBaseline by remember { mutableStateOf(false) }
    var smsDetectionEnabled by remember { mutableStateOf(prefs.getBoolean("sms_detection_enabled", false)) }
    var hasSmsPermission by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED) }
    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val extraRoomExpenseListeners = remember { mutableMapOf<String, Pair<DatabaseReference, ValueEventListener>>() }

    val updateScope = rememberCoroutineScope()
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val code = BuildConfig.VERSION_CODE
            val id = "app-updated-$code"
            if (AppNotifications.list(context).any { it.id == id }) {
                AppNotifications.show(
                    context,
                    id,
                    "App updated to v${BuildConfig.VERSION_NAME}",
                    "RoomMate Expenses v${BuildConfig.VERSION_NAME} installed successfully.",
                    "update"
                )
            }
        } else {
            message = "Notifications are off. Alerts are still shown in the bell icon."
        }
    }
    val smsPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasSmsPermission = granted
        if (granted) {
            smsDetectionEnabled = true
            prefs.edit().putBoolean("sms_detection_enabled", true).apply()
            message = "SMS expense detection enabled"
        } else {
            smsDetectionEnabled = false
            prefs.edit().putBoolean("sms_detection_enabled", false).apply()
            message = "SMS permission denied. SMS expense detection is off."
        }
    }
    val overlayPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        hasOverlayPermission = Settings.canDrawOverlays(context)
        message = if (hasOverlayPermission) "Popup over other apps is allowed" else "Popup permission not granted"
    }
    val unreadCount = notifications.count { !it.read }

    fun refreshNotifications() { notifications = AppNotifications.list(context) }

    fun openNotifications() {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        AppNotifications.markAllRead(context)
        refreshNotifications()
        showNotifications = true
    }

    fun notifyEvent(id: String, title: String, body: String, type: String = "activity") {
        if (AppNotifications.record(context, id, title, body, type)) {
            AppNotifications.show(context, id, title, body, type)
            refreshNotifications()
        }
    }

    LaunchedEffect(Unit) {
        try { FirebaseMessaging.getInstance().subscribeToTopic("updates") } catch (_: Exception) { }
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !prefs.getBoolean("notifications_permission_asked", false)
        ) {
            prefs.edit().putBoolean("notifications_permission_asked", true).apply()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        val previousCode = prefs.getInt("launch_version_code", 0)
        val currentCode = BuildConfig.VERSION_CODE
        if (previousCode != currentCode) {
            val previousAppIndicators = prefs.all.keys.any { key ->
                key == "last_update_check" || key == "update_skipped_code" ||
                    key.startsWith("roomId_") || key.startsWith("saved_rooms_") ||
                    key.startsWith("update_notified_")
            }
            prefs.edit().putInt("launch_version_code", currentCode).apply()
            if (previousCode != 0 || previousAppIndicators) {
                notifyEvent(
                    "app-updated-$currentCode",
                    "App updated to v${BuildConfig.VERSION_NAME}",
                    "RoomMate Expenses v${BuildConfig.VERSION_NAME} installed successfully.",
                    "update"
                )
            }
        }
    }

    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, intent: Intent?) { refreshNotifications() }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(AppNotifications.EVENT_UPDATED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose { context.unregisterReceiver(receiver) }
    }

    fun savedRoomsKey() = "saved_rooms_$uid"

    fun activeRoomKey() = "active_room_$uid"

    fun legacySavedRooms(): List<SavedRoom> {
        val raw = prefs.getString(savedRoomsKey(), "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                SavedRoom(o.optString("id"), o.optString("name"), o.optString("invite"))
            }.filter { it.id.isNotBlank() }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun checkForUpdate(force: Boolean = false) {
        updateScope.launch {
            if (!force && BuildConfig.DEBUG) return@launch
            val now = System.currentTimeMillis()
            if (!force && now - prefs.getLong("last_update_check", 0L) < 6 * 60 * 60 * 1000L) return@launch
            prefs.edit().putLong("last_update_check", now).apply()
            if (force) updateBusy = true
            updateError = ""
            try {
                val found = withContext(Dispatchers.IO) { AppUpdater.check() }
                if (found != null && prefs.getInt("update_skipped_code", -1) != found.versionCode) {
                    availableUpdate = found
                    if (!prefs.getBoolean("update_notified_${found.versionCode}", false)) {
                        prefs.edit().putBoolean("update_notified_${found.versionCode}", true).apply()
                        notifyEvent(
                            "update-${found.versionCode}",
                            "Update available",
                            "Version ${found.versionName} is ready to install.",
                            "update"
                        )
                    }
                } else if (force) {
                    message = "You're up to date"
                }
            } catch (_: Exception) {
                if (force) message = "Could not check for updates. Check your internet connection."
            } finally {
                if (force) updateBusy = false
            }
        }
    }

    fun downloadAndInstall(update: AppUpdate) {
        if (android.os.Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            updateError = "Allow this app to install updates, then tap Update again"
            return
        }
        updateBusy = true
        updateError = ""
        updateScope.launch {
            try {
                val file = withContext(Dispatchers.IO) { AppUpdater.download(context, update.apkUrl) }
                val valid = withContext(Dispatchers.IO) { AppUpdater.verify(file, update.sha256) }
                if (!valid) {
                    file.delete()
                    updateError = "Update failed verification. Please try again later."
                } else {
                    AppUpdater.install(context, file)
                    availableUpdate = null
                }
            } catch (e: Exception) {
                updateError = e.message ?: "Could not download the update"
            } finally {
                updateBusy = false
            }
        }
    }

    fun writeSavedRooms(rooms: List<SavedRoom>) {
        if (uid.isBlank()) return
        val data = rooms.associate { room ->
            room.id to mapOf("name" to room.name, "invite" to room.invite)
        }
        db.child("users").child(uid).child("savedRooms").setValue(data)
        db.child("users").child(uid).child("roomMemberships").setValue(rooms.associate { it.id to true })
        val arr = JSONArray()
        rooms.forEach { room -> arr.put(JSONObject().put("id", room.id).put("name", room.name).put("invite", room.invite)) }
        prefs.edit().putString(savedRoomsKey(), arr.toString()).apply()
        savedRooms = rooms
    }

    fun loadSavedRooms(onLoaded: (List<SavedRoom>) -> Unit = {}) {
        if (uid.isBlank()) {
            savedRooms = emptyList()
            onLoaded(emptyList())
            return
        }
        db.child("users").child(uid).child("savedRooms").get()
            .addOnSuccessListener { snap ->
                val cloud = snap.children.mapNotNull { child ->
                    val id = child.key.orEmpty()
                    if (id.isBlank()) null else SavedRoom(
                        id,
                        child.child("name").getValue(String::class.java).orEmpty(),
                        child.child("invite").getValue(String::class.java).orEmpty()
                    )
                }
                val local = legacySavedRooms()
                val rooms = if (cloud.isEmpty() && local.isNotEmpty()) local else cloud
                savedRooms = rooms
                if (cloud.isEmpty() && local.isNotEmpty()) writeSavedRooms(local)
                onLoaded(rooms)
            }
            .addOnFailureListener {
                val local = legacySavedRooms()
                savedRooms = local
                onLoaded(local)
            }
    }

    fun persistSavedRooms(rooms: List<SavedRoom>) = writeSavedRooms(rooms)

    fun setActiveRoom(id: String) {
        if (uid.isBlank()) return
        prefs.edit().putString(activeRoomKey(), id).apply()
        db.child("users").child(uid).child("activeRoom").setValue(id)
    }

    fun clearActiveRoom() {
        if (uid.isBlank()) return
        prefs.edit().remove(activeRoomKey()).apply()
        db.child("users").child(uid).child("activeRoom").setValue("")
    }

    fun saveRoomLocally(id: String, name: String, code: String) {
        if (uid.isBlank() || id.isBlank()) return
        val updated = savedRooms.toMutableList()
        val index = updated.indexOfFirst { it.id == id }
        val entry = SavedRoom(id, name.ifBlank { "My Room" }, code)
        if (index >= 0) updated[index] = entry else updated.add(entry)
        writeSavedRooms(updated)
        setActiveRoom(id)
    }

    fun removeSavedRoom(id: String) {
        persistSavedRooms(savedRooms.filterNot { it.id == id })
        if (roomId == id) clearActiveRoom()
    }

    var memberListener by remember { mutableStateOf<ValueEventListener?>(null) }
    var expenseListener by remember { mutableStateOf<ValueEventListener?>(null) }
    var personalListener by remember { mutableStateOf<ValueEventListener?>(null) }
    var noteListener by remember { mutableStateOf<ValueEventListener?>(null) }
    var personalNoteListener by remember { mutableStateOf<ValueEventListener?>(null) }
    var listeningRoom by remember { mutableStateOf("") }
    var listeningPersonal by remember { mutableStateOf(false) }
    var listeningNotes by remember { mutableStateOf("") }
    var listeningPersonalNotes by remember { mutableStateOf(false) }

    fun clearSessionFor(userId: String) {
        if (userId.isBlank()) return
        prefs.edit()
            .remove("roomId_$userId")
            .remove("roomName_$userId")
            .remove("myName_$userId")
            .remove("whatsapp_$userId")
            .remove("invite_$userId")
            .remove("active_room_$userId")
            .apply()
        db.child("users").child(userId).child("activeRoom").setValue("")
    }

    fun clearRoomSession() = clearSessionFor(uid)

    fun saveRoomSession() {
        if (uid.isBlank() || roomId.isBlank()) return
        prefs.edit()
            .putString("roomId_$uid", roomId)
            .putString("roomName_$uid", roomName)
            .putString("myName_$uid", myName)
            .putString("whatsapp_$uid", whatsapp)
            .putString("invite_$uid", invite)
            .apply()
        setActiveRoom(roomId)
    }

    fun loadProfile(onLoaded: () -> Unit = {}) {
        if (uid.isBlank()) { onLoaded(); return }
        if (myName.isBlank()) myName = prefs.getString("myName_$uid", "").orEmpty()
        profileName = myName
        whatsapp = prefs.getString("whatsapp_$uid", "").orEmpty()
        db.child("users").child(uid).child("profile").get()
            .addOnSuccessListener { snap ->
                val savedName = snap.child("name").getValue(String::class.java).orEmpty()
                val savedPhone = snap.child("phone").getValue(String::class.java).orEmpty()
                myName = savedName.ifBlank { prefs.getString("myName_$uid", "").orEmpty() }
                profileName = myName
                whatsapp = savedPhone.ifBlank { prefs.getString("whatsapp_$uid", "").orEmpty() }
                if (myName.isBlank()) myName = auth.currentUser?.email?.substringBefore('@').orEmpty().ifBlank { "Member" }
                onLoaded()
            }
            .addOnFailureListener {
                if (myName.isBlank()) myName = auth.currentUser?.email?.substringBefore('@').orEmpty().ifBlank { "Member" }
                profileName = myName
                onLoaded()
            }
    }

    fun saveProfile() {
        if (uid.isBlank()) return
        val name = profileName.trim()
        if (name.isBlank()) { message = "Enter your name"; return }
        val profile = mapOf("name" to name, "phone" to whatsapp.trim(), "email" to (auth.currentUser?.email.orEmpty()))
        db.child("users").child(uid).child("profile").setValue(profile)
            .addOnSuccessListener { myName = name; message = "Profile saved" }
            .addOnFailureListener { message = it.message ?: "Could not save profile" }
    }

    fun notifyNewRoomExpenses(roomKey: String, current: List<Expense>) {
        if (roomKey.isBlank() || uid.isBlank()) return
        val prefKey = "known_expenses_$roomKey"
        val ids = current.map { it.id }.filter { it.isNotBlank() }.toSet()
        val stored = prefs.getStringSet(prefKey, null)
        if (stored == null) {
            prefs.edit().putStringSet(prefKey, ids).apply()
            return
        }
        val fresh = ids - stored
        if (fresh.isNotEmpty()) {
            val roomLabel = if (roomKey == roomId) {
                roomName.ifBlank { "your room" }
            } else {
                savedRooms.firstOrNull { it.id == roomKey }?.name?.takeIf { it.isNotBlank() } ?: "your room"
            }
            current.filter { it.id in fresh && it.memberUid != uid }.forEach { e ->
                val who = e.memberName.ifBlank { "A roommate" }
                notifyEvent("expense-${e.id}", "New room expense", "$who added ${e.item} (${formatMoney(e.amount)}) in $roomLabel", "expense")
            }
        }
        if (stored != ids) prefs.edit().putStringSet(prefKey, ids).apply()
    }

    fun detachRoomListeners() {
        if (listeningRoom.isNotBlank()) {
            memberListener?.let { db.child("rooms").child(listeningRoom).child("members").removeEventListener(it) }
            expenseListener?.let { db.child("rooms").child(listeningRoom).child("expenses").removeEventListener(it) }
        }
        listeningRoom = ""
        memberListener = null
        expenseListener = null
    }

    fun detachPersonalListener() {
        if (listeningPersonal) personalListener?.let { db.child("users").child(uid).child("personalExpenses").removeEventListener(it) }
        listeningPersonal = false
        personalListener = null
    }

    fun detachPersonalNotesListener() {
        if (listeningPersonalNotes) personalNoteListener?.let { db.child("users").child(uid).child("personalNotes").removeEventListener(it) }
        listeningPersonalNotes = false
        personalNoteListener = null
    }

    fun detachNotesListener() {
        if (listeningNotes.isNotBlank()) noteListener?.let { db.child("rooms").child(listeningNotes).child("notes").removeEventListener(it) }
        listeningNotes = ""
        noteListener = null
        detachPersonalNotesListener()
    }

    fun detachAllListeners() {
        detachRoomListeners()
        detachPersonalListener()
        detachNotesListener()
    }

    fun watchPersonal() {
        if (uid.isBlank()) return
        detachPersonalListener()
        detachPersonalNotesListener()
        loadProfile()
        listeningPersonal = true
        personalListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { personalExpenses = s.children.mapNotNull { it.getValue(Expense::class.java) }.sortedByDescending { it.date } }
            override fun onCancelled(e: DatabaseError) { message = e.message }
        }
        db.child("users").child(uid).child("personalExpenses").addValueEventListener(personalListener!!)
        db.child("users").child(uid).child("personalExpenses").keepSynced(true)
        db.child("users").child(uid).child("personalNotes").keepSynced(true)
        listeningPersonalNotes = true
        personalNoteListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) { personalNotes = s.children.mapNotNull { it.getValue(Note::class.java) }.sortedByDescending { it.date } }
            override fun onCancelled(e: DatabaseError) { message = e.message }
        }
        db.child("users").child(uid).child("personalNotes").addValueEventListener(personalNoteListener!!)
    }

    fun watchRoom(id: String) {
        detachRoomListeners()
        if (listeningNotes.isNotBlank()) noteListener?.let { db.child("rooms").child(listeningNotes).child("notes").removeEventListener(it) }
        listeningNotes = ""
        noteListener = null
        roomSection = "Overview"
        listeningRoom = id
        roomId = id
        notes = emptyList()
        knownNoteIds = emptySet()
        knownMemberIds = emptySet()
        membersBaseline = false
        notesBaseline = false
        saveRoomSession()
        db.child("rooms").child(id).keepSynced(true)
        val cachedRoomName = roomName.takeIf { it.isNotBlank() }
            ?: savedRooms.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() }
            ?: prefs.getString("roomName_$uid", "").orEmpty().takeIf { it.isNotBlank() }
            ?: "My Room"
        db.child("rooms").child(id).child("info").child("name").get()
            .addOnSuccessListener { snap ->
                val name = snap.getValue(String::class.java)?.takeIf { it.isNotBlank() } ?: cachedRoomName
                roomName = name
                saveRoomLocally(id, name, invite)
            }
            .addOnFailureListener { if (roomName.isBlank()) roomName = cachedRoomName }
        memberListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val current = s.children.mapNotNull { it.getValue(Member::class.java) }
                val ids = current.map { it.uid }.toSet()
                if (membersBaseline && ids != knownMemberIds) {
                    val roomLabel = roomName.ifBlank { "your room" }
                    current.filter { it.uid !in knownMemberIds && it.uid != uid }.forEach { m ->
                        notifyEvent("member-$id-${m.uid}", "New room member", "${m.name} joined $roomLabel", "member")
                    }
                }
                knownMemberIds = ids
                membersBaseline = true
                members = current
                isAdmin = s.child(uid).child("role").getValue(String::class.java) == "admin"
            }
            override fun onCancelled(e: DatabaseError) { message = e.message }
        }
        expenseListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val current = s.children.mapNotNull { it.getValue(Expense::class.java) }.sortedByDescending { it.date }
                notifyNewRoomExpenses(id, current)
                expenses = current
            }
            override fun onCancelled(e: DatabaseError) { message = e.message }
        }
        db.child("rooms").child(id).child("members").addValueEventListener(memberListener!!)
        db.child("rooms").child(id).child("expenses").addValueEventListener(expenseListener!!)
        listeningNotes = id
        noteListener = object : ValueEventListener {
            override fun onDataChange(s: DataSnapshot) {
                val current = s.children.mapNotNull { it.getValue(Note::class.java) }.sortedByDescending { it.date }
                val ids = current.map { it.id }.toSet()
                if (notesBaseline && ids != knownNoteIds) {
                    current.filter { it.id !in knownNoteIds && it.authorUid != uid }.forEach { n ->
                        val who = n.authorName.ifBlank { "A roommate" }
                        notifyEvent("note-${n.id}", "New room note", "$who wrote: ${n.text.take(80)}", "note")
                    }
                }
                knownNoteIds = ids
                notesBaseline = true
                notes = current
            }
            override fun onCancelled(e: DatabaseError) { message = e.message }
        }
        db.child("rooms").child(id).child("notes").addValueEventListener(noteListener!!)
    }

    fun openSavedRoom(room: SavedRoom) {
        if (uid.isBlank()) return
        db.child("rooms").child(room.id).child("members").child(uid).get()
            .addOnSuccessListener { snap ->
                if (!snap.exists()) {
                    removeSavedRoom(room.id)
                    message = "You are no longer a member of ${room.name}"
                    return@addOnSuccessListener
                }
                val member = snap.getValue(Member::class.java)
                myName = member?.name?.takeIf { it.isNotBlank() } ?: myName
                whatsapp = member?.whatsapp ?: whatsapp
                invite = room.invite
                roomName = room.name
                ensureRoomMode()
                watchRoom(room.id)
                tab = "Room"
                message = "Opened ${room.name}"
            }
            .addOnFailureListener {
                if (savedRooms.any { it.id == room.id }) {
                    invite = room.invite
                    roomName = room.name
                    ensureRoomMode()
                    watchRoom(room.id)
                    tab = "Room"
                    message = "Opened ${room.name} offline"
                } else {
                    message = it.message ?: "Could not open saved room"
                }
            }
    }

    DisposableEffect(Unit) {
        onDispose { detachAllListeners() }
    }

    LaunchedEffect(savedRooms, listeningRoom, uid) {
        if (uid.isBlank()) {
            extraRoomExpenseListeners.entries.forEach { (_, pair) -> pair.first.removeEventListener(pair.second) }
            extraRoomExpenseListeners.clear()
            return@LaunchedEffect
        }
        val desired = savedRooms.map { it.id }.filter { it.isNotBlank() && it != listeningRoom }.toSet()
        extraRoomExpenseListeners.keys.filter { it !in desired }.forEach { rid ->
            extraRoomExpenseListeners.remove(rid)?.let { pair -> pair.first.removeEventListener(pair.second) }
        }
        desired.filter { it !in extraRoomExpenseListeners }.forEach { rid ->
            val ref = db.child("rooms").child(rid).child("expenses")
            val listener = object : ValueEventListener {
                override fun onDataChange(s: DataSnapshot) {
                    val current = s.children.mapNotNull { it.getValue(Expense::class.java) }
                    notifyNewRoomExpenses(rid, current)
                }
                override fun onCancelled(e: DatabaseError) {}
            }
            extraRoomExpenseListeners[rid] = Pair(ref, listener)
            ref.addValueEventListener(listener)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            extraRoomExpenseListeners.entries.forEach { (_, pair) -> pair.first.removeEventListener(pair.second) }
            extraRoomExpenseListeners.clear()
        }
    }

    fun restoreRoom(user: FirebaseUser, signedInMessage: String = "You're connected") {
        val userId = user.uid
        uid = userId
        signedIn = true
        restoring = false
        val savedMode = prefs.getString("app_mode_$userId", "Personal").orEmpty()
        appMode = if (savedMode == "Room") "Room" else "Personal"
        tab = defaultTabForMode(appMode)
        previousTab = tab
        restored = true
        loadProfile()
        watchPersonal()

        fun activateRoom(target: String, entry: SavedRoom?) {
            if (target.isBlank() || target == "none") return
            invite = entry?.invite?.takeIf { it.isNotBlank() }
                ?: prefs.getString("invite_$userId", "").orEmpty()
            val cachedName = entry?.name?.takeIf { it.isNotBlank() }
                ?: prefs.getString("roomName_$userId", "").orEmpty()
            if (cachedName.isNotBlank()) roomName = cachedName
            watchRoom(target)
            message = if (signedInMessage == "You're connected") "Room restored" else signedInMessage
        }

        // Open immediately from the locally cached session so the app works offline.
        val localRooms = legacySavedRooms()
        savedRooms = localRooms
        val localActive = listOf(
            prefs.getString("active_room_$userId", "").orEmpty(),
            prefs.getString("roomId_$userId", "").orEmpty()
        ).firstOrNull { it.isNotBlank() }.orEmpty()
        if (localActive.isNotBlank()) {
            activateRoom(localActive, localRooms.firstOrNull { it.id == localActive })
            db.child("rooms").child(localActive).child("members").child(userId).get()
                .addOnSuccessListener { snap ->
                    if (!snap.exists() && roomId == localActive) {
                        removeSavedRoom(localActive)
                        clearActiveRoom()
                        detachRoomListeners()
                        roomId = ""
                        invite = ""
                        roomName = ""
                        expenses = emptyList()
                        members = emptyList()
                        message = signedInMessage
                    }
                }
        } else {
            message = signedInMessage
        }

        // Sync saved rooms (and a cloud-only active room on a fresh device) in the background.
        loadSavedRooms { rooms ->
            if (roomId.isNotBlank()) {
                val entry = rooms.firstOrNull { it.id == roomId }
                if (entry != null && entry.name.isNotBlank() && roomName.isBlank()) roomName = entry.name
                if (entry != null && entry.invite.isNotBlank() && invite.isBlank()) invite = entry.invite
                return@loadSavedRooms
            }
            db.child("users").child(userId).child("activeRoom").get()
                .addOnSuccessListener { snap ->
                    if (roomId.isNotBlank()) return@addOnSuccessListener
                    val cloudActive = snap.getValue(String::class.java).orEmpty()
                    val fallback = rooms.firstOrNull()?.id.orEmpty()
                    val target = listOf(
                        cloudActive,
                        prefs.getString("active_room_$userId", "").orEmpty(),
                        fallback
                    ).firstOrNull { it.isNotBlank() }.orEmpty()
                    if (target.isNotBlank()) {
                        activateRoom(target, rooms.firstOrNull { it.id == target })
                    }
                }
                .addOnFailureListener {
                    if (roomId.isBlank()) {
                        rooms.firstOrNull()?.let { activateRoom(it.id, it) }
                    }
                }
        }
    }

    LaunchedEffect(Unit) {
        val user = auth.currentUser
        if (user != null) {
            restoreRoom(user)
        } else {
            signedIn = false
            restoring = false
            message = "Sign in to continue"
        }
    }

    LaunchedEffect(Unit) { checkForUpdate() }

    DisposableEffect(Unit) {
        val listener = FirebaseAuth.AuthStateListener { a ->
            val user = a.currentUser
            if (user == null) {
                signedIn = false
                uid = ""
                restoring = false
                detachAllListeners()
                roomId = ""
                invite = ""
                roomName = ""
                expenses = emptyList()
                personalExpenses = emptyList()
                notes = emptyList()
                personalNotes = emptyList()
                members = emptyList()
                appMode = "Personal"
                restored = false
                tab = "Home"
                previousTab = "Home"
                expenseEditorOpen = false
            } else {
                uid = user.uid
                signedIn = true
                loadSavedRooms()
            }
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    fun validateSignIn(): Boolean {
        if (email.isBlank() || password.isBlank()) { message = "Enter email and password"; return false }
        if (!isValidEmail(email)) { message = "Enter a valid email address"; return false }
        return true
    }

    fun validateSignUp(): Boolean {
        if (signupName.isBlank()) { message = "Enter your name"; return false }
        if (!isValidPhone(signupPhone)) { message = "Enter a valid 10-15 digit mobile number"; return false }
        if (!isValidEmail(email)) { message = "Enter a valid email address"; return false }
        passwordIssue(password)?.let { message = it; return false }
        if (password != confirmPassword) { message = "Passwords do not match"; return false }
        return true
    }

    fun signIn() {
        if (!validateSignIn()) return
        busy = true
        auth.signInWithEmailAndPassword(email.trim(), password)
            .addOnSuccessListener { result ->
                busy = false
                val user = result.user ?: return@addOnSuccessListener
                restoreRoom(user)
            }
            .addOnFailureListener { busy = false; message = friendlyAuthError(it) }
    }

    fun signUp() {
        if (!validateSignUp()) return
        busy = true
        auth.createUserWithEmailAndPassword(email.trim(), password)
            .addOnSuccessListener { result ->
                val user = result.user ?: return@addOnSuccessListener
                uid = user.uid
                signedIn = true
                restoring = false
                appMode = "Personal"
                tab = "Home"
                previousTab = "Home"
                restored = true
                val name = signupName.trim()
                val phone = signupPhone.trim()
                val profile = mapOf("name" to name, "phone" to phone, "email" to (user.email.orEmpty()))
                db.child("users").child(user.uid).child("profile").setValue(profile)
                    .addOnSuccessListener {
                        myName = name
                        profileName = name
                        whatsapp = phone
                        signupName = ""
                        signupPhone = ""
                        busy = false
                        message = "Account created — you're connected"
                    }
                    .addOnFailureListener {
                        myName = name
                        profileName = name
                        whatsapp = phone
                        signupName = ""
                        signupPhone = ""
                        busy = false
                        message = "Account created, but profile could not be saved"
                    }
            }
            .addOnFailureListener { busy = false; message = friendlyAuthError(it) }
    }

    fun submitAuth() {
        if (isSignUp) signUp() else signIn()
    }

    fun sendPasswordReset() {
        if (!isValidEmail(email)) { message = "Enter a valid email address to reset your password"; return }
        busy = true
        auth.sendPasswordResetEmail(email.trim())
            .addOnSuccessListener { busy = false; message = "Password reset email sent to ${email.trim()}" }
            .addOnFailureListener { error ->
                busy = false
                message = if (error is FirebaseAuthInvalidUserException) "If an account exists, a reset link was sent." else friendlyAuthError(error)
            }
    }

    fun sendVerificationEmail(user: FirebaseUser) {
        user.sendEmailVerification()
            .addOnSuccessListener { message = "Verification email sent to ${user.email.orEmpty()}" }
            .addOnFailureListener { message = friendlyAuthError(it) }
    }

    fun refreshAccount() {
        val user = auth.currentUser ?: return
        user.reload().addOnSuccessListener {
            accountVersion++
            message = if (user.isEmailVerified) "Email verified" else "Email not verified yet"
        }.addOnFailureListener { message = friendlyAuthError(it) }
    }

    fun clearAuthFields() {
        signupName = ""
        signupPhone = ""
        email = ""
        password = ""
        confirmPassword = ""
        isSignUp = false
        showPassword = false
        showConfirmPassword = false
        linkEmail = ""
        linkPassword = ""
        linkConfirmPassword = ""
        showLinkPassword = false
    }

    fun createRoom() {
        if (uid.isBlank() || roomName.isBlank()) { message = "Enter a room name"; return }
        loadProfile {
            val name = roomName.trim()
            val code = (100000..999999).random().toString(); val id = db.child("rooms").push().key ?: return@loadProfile
            val member = Member(uid, myName.trim().ifBlank { "Member" }, whatsapp.trim(), "admin")
            db.child("rooms").child(id).child("info").setValue(mapOf("name" to name, "createdBy" to uid, "createdAt" to ServerValue.TIMESTAMP)).addOnSuccessListener {
                db.child("rooms").child(id).child("members").child(uid).setValue(member).addOnSuccessListener {
                    db.child("inviteCodes").child(code).setValue(id).addOnSuccessListener {
                        invite = code
                        saveRoomLocally(id, name, code)
                        ensureRoomMode()
                        watchRoom(id)
                        tab = "Room"
                        message = "Room created successfully"
                    }.addOnFailureListener { message = it.message ?: "Could not create invite code" }
                }.addOnFailureListener { message = it.message ?: "Could not add admin" }
            }.addOnFailureListener { message = it.message ?: "Could not create room" }
        }
    }

    fun joinRoom() {
        if (uid.isBlank() || invite.length != 6) { message = "Enter the 6-digit room code"; return }
        loadProfile {
            db.child("inviteCodes").child(invite).get().addOnSuccessListener { snap ->
                val id = snap.getValue(String::class.java)
                if (id.isNullOrBlank()) { message = "That invite code was not found"; return@addOnSuccessListener }
                val member = Member(uid, myName.trim().ifBlank { "Member" }, whatsapp.trim(), "member")
                db.child("rooms").child(id).child("members").child(uid).setValue(member).addOnSuccessListener {
                    db.child("rooms").child(id).child("info").child("name").get().addOnSuccessListener { nameSnap ->
                        val name = nameSnap.getValue(String::class.java) ?: "My Room"
                        saveRoomLocally(id, name, invite)
                        ensureRoomMode()
                        watchRoom(id)
                        tab = "Room"
                        message = "Welcome to $name!"
                    }.addOnFailureListener {
                        saveRoomLocally(id, "My Room", invite)
                        ensureRoomMode()
                        watchRoom(id)
                        tab = "Room"
                        message = "Welcome to the room!"
                    }
                }.addOnFailureListener { message = it.message ?: "Could not join room" }
            }.addOnFailureListener { message = it.message ?: "Could not check invite code" }
        }
    }
    fun openDatePicker(initial: Long, onPicked: (Long) -> Unit) {
        val c = Calendar.getInstance().apply { timeInMillis = initial }
        DatePickerDialog(
            context,
            { _: DatePicker, year: Int, month: Int, day: Int ->
                val picked = Calendar.getInstance().apply {
                    set(year, month, day, 12, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                onPicked(picked)
            },
            c.get(Calendar.YEAR),
            c.get(Calendar.MONTH),
            c.get(Calendar.DAY_OF_MONTH)
        ).apply {
            datePicker.maxDate = System.currentTimeMillis()
            show()
        }
    }

    fun expenseRef(personal: Boolean) = if (personal) db.child("users").child(uid).child("personalExpenses") else db.child("rooms").child(roomId).child("expenses")

    fun noteRef(personal: Boolean) = if (personal) db.child("users").child(uid).child("personalNotes") else db.child("rooms").child(roomId).child("notes")

    fun deleteExpense(e: Expense, personal: Boolean) {
        if (e.memberUid != uid) {
            message = "Only the person who added an expense can delete it"
            expenseToDelete = null
            expenseToDeletePersonal = false
            return
        }
        expenseRef(personal).child(e.id).removeValue()
            .addOnSuccessListener { message = "Expense deleted"; expenseToDelete = null; expenseToDeletePersonal = false }
            .addOnFailureListener { message = it.message ?: "Could not delete expense"; expenseToDelete = null; expenseToDeletePersonal = false }
    }

    fun removeMember(m: Member) {
        if (!isAdmin) { message = "Only the room admin can remove members"; memberToRemove = null; return }
        db.child("rooms").child(roomId).child("members").child(m.uid).removeValue()
            .addOnSuccessListener { message = "${m.name} removed from the room"; memberToRemove = null }
            .addOnFailureListener { message = it.message ?: "Could not remove member"; memberToRemove = null }
    }

    fun saveNote(personal: Boolean) {
        if (noteText.isBlank()) { message = "Enter a note"; return }
        if (!personal && roomId.isBlank()) { message = "Create or join a room in Profile first"; return }
        val ref = noteRef(personal)
        val id = ref.push().key ?: return
        val authorName = if (personal) (myName.ifBlank { "You" }) else myName.ifBlank { "Member" }
        val note = Note(id, noteText.trim(), uid, authorName, System.currentTimeMillis())
        ref.child(id).setValue(note)
            .addOnSuccessListener { noteText = ""; message = if (personal) "Personal note saved" else "Room note saved" }
            .addOnFailureListener { message = it.message ?: "Could not save note" }
    }

    fun deleteNote(note: Note, personal: Boolean) {
        if (note.authorUid != uid) {
            message = "Only the author can delete a note"
            noteToDelete = null
            noteToDeletePersonal = false
            return
        }
        noteRef(personal).child(note.id).removeValue()
            .addOnSuccessListener { message = "Note deleted"; noteToDelete = null; noteToDeletePersonal = false }
            .addOnFailureListener { message = it.message ?: "Could not delete note"; noteToDelete = null; noteToDeletePersonal = false }
    }

    fun saveExpense(personal: Boolean): Boolean {
        val v = amount.toDoubleOrNull()
        if (item.isBlank() || v == null || v <= 0.0) { message = "Enter an item and a valid amount"; return false }
        if (!personal && roomId.isBlank()) { message = "Create or join a room in Profile first"; return false }
        val ref = expenseRef(personal)
        val old = editing
        val id = old?.id ?: ref.push().key ?: return false
        val memberName = old?.memberName ?: if (personal) "You" else myName
        val chosenDate = if (old != null) expenseDate else startOfDay(expenseDate)
        val record = Expense(id, old?.memberUid ?: uid, memberName, item.trim(), v, category, chosenDate)
        val addedMessage = when {
            personal && old == null -> "Personal expense added"
            personal -> "Personal expense updated"
            old == null -> "Expense added for everyone"
            else -> "Expense updated"
        }
        ref.child(id).setValue(record).addOnFailureListener { message = it.message ?: "Could not save expense" }
        if (old == null) {
            val scope = if (personal) "Personal" else "Room"
            expenseAddedPopup = "$scope expense saved: ${record.item} (${formatMoney(record.amount)})"
        }
        item = ""; amount = ""; editing = null; expenseDate = System.currentTimeMillis(); category = "Food"
        message = addedMessage
        return true
    }

    fun openAddExpense(personal: Boolean) {
        editing = null
        item = ""
        amount = ""
        category = "Food"
        expenseDate = System.currentTimeMillis()
        expenseEditorPersonal = personal
        expenseEditorError = ""
        expenseEditorOpen = true
    }

    fun openEditExpense(e: Expense, personal: Boolean) {
        editing = e
        item = e.item
        amount = e.amount.toString()
        category = e.category
        expenseDate = e.date
        expenseEditorPersonal = personal
        expenseEditorError = ""
        expenseEditorOpen = true
    }

    fun dismissExpenseEditor() {
        expenseEditorOpen = false
        expenseEditorError = ""
        editing = null
        item = ""
        amount = ""
        expenseDate = System.currentTimeMillis()
        category = "Food"
    }

    fun leaveRoomOnDevice() {
        detachRoomListeners()
        if (listeningNotes.isNotBlank()) noteListener?.let { db.child("rooms").child(listeningNotes).child("notes").removeEventListener(it) }
        listeningNotes = ""
        noteListener = null
        clearRoomSession()
        roomId = ""
        invite = ""
        roomName = ""
        expenses = emptyList()
        notes = emptyList()
        members = emptyList()
        isAdmin = false
        roomSection = "Overview"
        if (appMode == "Room") tab = "Room"
        message = "Left room on this device. Your personal expenses are still here."
    }

    val cal = Calendar.getInstance()
    fun monthOf(list: List<Expense>) = list.filter {
        val c = Calendar.getInstance().apply { timeInMillis = it.date }
        c.get(Calendar.YEAR) == cal.get(Calendar.YEAR) && c.get(Calendar.MONTH) == cal.get(Calendar.MONTH)
    }
    val personalMonthExpenses = monthOf(personalExpenses)
    val roomMonthExpenses = monthOf(expenses)
    val personalTotal = personalMonthExpenses.sumOf { it.amount }
    val roomTotal = roomMonthExpenses.sumOf { it.amount }
    val isPersonalTab = tab == "Home"
    val monthExpenses = if (isPersonalTab) personalMonthExpenses else roomMonthExpenses
    val total = if (isPersonalTab) personalTotal else roomTotal
    val activeExpenses = if (isPersonalTab) personalExpenses else expenses
    val filteredExpenses = activeExpenses.filter { e ->
        (nameFilter.isBlank() || e.item.contains(nameFilter.trim(), true)) &&
            (dateFrom == null || e.date >= startOfDay(dateFrom!!)) &&
            (dateTo == null || e.date <= endOfDay(dateTo!!)) &&
            (isPersonalTab || memberFilterUid.isBlank() || e.memberUid == memberFilterUid)
    }
    val memberFilterOptions: List<Pair<String, String>> = buildList {
        val seen = mutableSetOf<String>()
        members.forEach { m ->
            if (m.uid.isNotBlank() && seen.add(m.uid)) {
                add(m.uid to (m.name.ifBlank { "Member" } + if (m.uid == uid) " (You)" else ""))
            }
        }
        expenses.forEach { e ->
            if (e.memberUid.isNotBlank() && seen.add(e.memberUid)) {
                add(e.memberUid to (e.memberName.ifBlank { "Member" } + if (e.memberUid == uid) " (You)" else ""))
            }
        }
    }
    fun money(n: Double) = formatMoney(n)
    fun resetExpenseFilters() {
        nameFilter = ""; dateFrom = null; dateTo = null; memberFilterUid = ""
        nameFilterDraft = ""; dateFromDraft = null; dateToDraft = null; memberFilterDraftUid = ""
    }
    fun applyExpenseFilters() {
        nameFilter = nameFilterDraft
        dateFrom = dateFromDraft
        dateTo = dateToDraft
        memberFilterUid = memberFilterDraftUid.takeIf { id -> id.isBlank() || memberFilterOptions.any { it.first == id } }.orEmpty()
        memberFilterDraftUid = memberFilterUid
        message = "Filters applied"
    }
    fun clearExpenseFilters() { resetExpenseFilters(); message = "Filters cleared" }
    LaunchedEffect(roomId) { resetExpenseFilters() }

    @Composable fun PersonalOverviewSection(modifier: Modifier) {
        LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                GradientCard(colors = HomeGradient, shape = RoundedCornerShape(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("YOUR SPENDING · THIS MONTH", color = Color.White.copy(alpha = 0.88f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text(money(personalTotal), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.ExtraBold, color = Color.White)
                            Text("${personalMonthExpenses.size} expense entries", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
                        }
                        IconCircle(Icons.Filled.AccountBalanceWallet, listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.18f)), size = 50.dp, iconSize = 26.dp)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SummaryTile("Your spending", money(personalTotal), Icons.Filled.AccountBalanceWallet, AppColors.Coral, Modifier.weight(1f))
                    SummaryTile("Entries", personalMonthExpenses.size.toString(), Icons.Filled.ReceiptLong, AppColors.Teal, Modifier.weight(1f))
                }
            }
            item {
                SoftCard(shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconCircle(Icons.Filled.PieChart, IndigoVioletGradient, size = 34.dp, iconSize = 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Spending by category · this month", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                        }
                        Spacer(Modifier.height(14.dp))
                        CategoryPieChart(personalMonthExpenses.groupBy { it.category }.mapValues { entry -> entry.value.sumOf { e -> e.amount } }, ::money)
                    }
                }
            }
            item { Text("Personal shortcuts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AppColors.Ink) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GradientButton(onClick = { openAddExpense(true) }, colors = HomeGradient, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add expense", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { homeSection = "Notes" }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(14.dp)) { Text("My notebook") }
                }
            }
            item { Text("Recent personal expenses", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AppColors.Ink) }
            items(personalExpenses.take(5), key = { it.id }) { e -> ExpenseRow(e, ::money, true, onEdit = { openEditExpense(e, true) }, onDelete = { expenseToDelete = e; expenseToDeletePersonal = true }) }
            if (personalExpenses.isEmpty()) item { EmptyState("No expenses yet", "Add your first personal expense to get started.") }
        }
    }

    @Composable fun RoomOverviewSection(modifier: Modifier) {
        LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (roomId.isBlank()) {
                item {
                    SoftCard(shape = RoundedCornerShape(22.dp)) {
                        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconCircle(Icons.Filled.MeetingRoom, RoomGradient, size = 38.dp, iconSize = 20.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("No room selected", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                            }
                            Text("Create or join a room from Profile (tap the avatar at top-left) to share expenses, members, and notes.", color = AppColors.Muted)
                            GradientButton(onClick = { toggleProfile() }, colors = RoomGradient, modifier = Modifier.fillMaxWidth()) { Text("Go to Profile", fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
            item {
                GradientCard(colors = RoomGradient, shape = RoundedCornerShape(24.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("ROOM SPENDING · THIS MONTH", color = Color.White.copy(alpha = 0.88f), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            Text(money(total), style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.ExtraBold, color = Color.White)
                            Text("${monthExpenses.size} expense entries", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
                        }
                        IconCircle(Icons.Filled.MeetingRoom, listOf(Color.White.copy(alpha = 0.30f), Color.White.copy(alpha = 0.18f)), size = 50.dp, iconSize = 26.dp)
                    }
                }
            }
            item {
                SoftCard(shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconCircle(Icons.Filled.PieChart, IndigoVioletGradient, size = 34.dp, iconSize = 18.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Spending by category · this month", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                        }
                        Spacer(Modifier.height(14.dp))
                        CategoryPieChart(monthExpenses.groupBy { it.category }.mapValues { entry -> entry.value.sumOf { e -> e.amount } }, ::money)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    SummaryTile("Room spending", money(total), Icons.Filled.AccountBalanceWallet, AppColors.Indigo, Modifier.weight(1f))
                    SummaryTile("Members", members.size.toString(), Icons.Filled.Group, AppColors.Amber, Modifier.weight(1f))
                }
            }
            item { Text("Room shortcuts", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AppColors.Ink) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GradientButton(onClick = { openAddExpense(false) }, colors = RoomGradient, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Add expense", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(onClick = { roomSection = "Members" }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(14.dp)) { Text("Members") }
                }
            }
            item { OutlinedButton(onClick = { roomSection = "Notes" }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) { Text("Shared notebook") } }
            item { OutlinedButton(onClick = { roomSection = "Split" }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) { Text("Split groups") } }
            item { Text("Recent room expenses", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AppColors.Ink) }
            items(expenses.take(5), key = { it.id }) { e -> ExpenseRow(e, ::money, e.memberUid == uid, onEdit = { openEditExpense(e, false) }, onDelete = { expenseToDelete = e; expenseToDeletePersonal = false }) }
            if (expenses.isEmpty()) item { EmptyState("No room expenses yet", "Add the first shared expense to get started.") }
        }
    }

    @Composable fun ExpenseSection(modifier: Modifier, personal: Boolean) {
        var memberMenuOpen by remember { mutableStateOf(false) }
        val selectedMemberLabel = memberFilterOptions.firstOrNull { it.first == memberFilterDraftUid }?.second ?: "All members"
        val sectionGradient = if (personal) HomeGradient else RoomGradient
        LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (personal) "Personal expenses" else "Room expenses", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AppColors.Ink, modifier = Modifier.weight(1f))
                    GradientButton(onClick = { openAddExpense(personal) }, colors = sectionGradient, height = 42.dp) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add expense", fontWeight = FontWeight.Bold)
                    }
                }
            }
            item {
                SoftCard(shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconCircle(Icons.Filled.Search, sectionGradient, size = 32.dp, iconSize = 17.dp)
                            Spacer(Modifier.width(10.dp))
                            Text("Filter expenses", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                        }
                        OutlinedTextField(nameFilterDraft, { nameFilterDraft = it }, label = { Text("Search by expense name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                        if (!personal) {
                            Box(Modifier.fillMaxWidth()) {
                                OutlinedButton(onClick = { memberMenuOpen = true }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) {
                                    Text("Member: $selectedMemberLabel")
                                }
                                DropdownMenu(expanded = memberMenuOpen, onDismissRequest = { memberMenuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("All members") },
                                        onClick = { memberFilterDraftUid = ""; memberMenuOpen = false }
                                    )
                                    memberFilterOptions.forEach { (memberUid, label) ->
                                        DropdownMenuItem(
                                            text = { Text(label) },
                                            onClick = { memberFilterDraftUid = memberUid; memberMenuOpen = false }
                                        )
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { openDatePicker(dateFromDraft ?: System.currentTimeMillis()) { picked -> val day = startOfDay(picked); dateFromDraft = day; if (dateToDraft != null && day > dateToDraft!!) dateToDraft = null } }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)) { Text(dateFromDraft?.let { "From ${dateLabel(it)}" } ?: "From date", maxLines = 1) }
                            OutlinedButton(onClick = { openDatePicker(dateToDraft ?: System.currentTimeMillis()) { picked -> val day = startOfDay(picked); if (dateFromDraft != null && day < dateFromDraft!!) dateFromDraft = null; dateToDraft = day } }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp)) { Text(dateToDraft?.let { "To ${dateLabel(it)}" } ?: "To date", maxLines = 1) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GradientButton(onClick = { applyExpenseFilters() }, colors = sectionGradient, modifier = Modifier.weight(1f)) { Text("Apply filters", fontWeight = FontWeight.Bold) }
                            OutlinedButton(onClick = { clearExpenseFilters() }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(14.dp)) { Text("Clear filters") }
                        }
                    }
                }
            }
            item { Text("All expenses (${filteredExpenses.size})", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AppColors.Ink) }
            items(filteredExpenses, key = { it.id }) { e -> ExpenseRow(e, ::money, e.memberUid == uid || personal, onEdit = { openEditExpense(e, personal) }, onDelete = { expenseToDelete = e; expenseToDeletePersonal = personal }) }
            if (filteredExpenses.isEmpty()) item { EmptyState("No matching expenses", if (personal) "Try a different name or date range." else "Try a different name, member, or date range.") }
        }
    }

    @Composable fun ExpenseEditorDialog() {
        val personal = expenseEditorPersonal
        val editingRecord = editing
        AlertDialog(
            onDismissRequest = { dismissExpenseEditor() },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = {
                Text(
                    when {
                        editingRecord == null && personal -> "Add personal expense"
                        editingRecord == null -> "Add room expense"
                        personal -> "Edit personal expense"
                        else -> "Edit room expense"
                    },
                    fontWeight = FontWeight.Bold,
                    color = AppColors.Ink
                )
            },
            text = {
                Column(
                    Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (expenseEditorError.isNotBlank()) {
                        Text(expenseEditorError, color = AppColors.Danger, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedTextField(item, { item = it }, label = { Text("What did you spend on?") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(amount, { amount = it.filter { c -> c.isDigit() || c == '.' }.take(10) }, label = { Text("Amount (₹)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Column {
                        Text("Expense date", fontWeight = FontWeight.SemiBold)
                        OutlinedButton(onClick = { openDatePicker(expenseDate) { expenseDate = it } }, modifier = Modifier.fillMaxWidth()) { Text(dateLabel(expenseDate)) }
                        TextButton(onClick = { expenseDate = System.currentTimeMillis() }, modifier = Modifier.fillMaxWidth()) { Text("Use today") }
                    }
                    Column {
                        Text("Category", modifier = Modifier.padding(bottom = 6.dp), fontWeight = FontWeight.SemiBold)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Food", "Rent", "Bills", "Travel").forEach { c -> PillChip(selected = category == c, onClick = { category = c }, label = c, colors = listOf(categoryColor(c), categoryColor(c))) } }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { listOf("Shopping", "Other").forEach { c -> PillChip(selected = category == c, onClick = { category = c }, label = c, colors = listOf(categoryColor(c), categoryColor(c))) } }
                    }
                }
            },
            confirmButton = {
                GradientButton(
                    onClick = {
                        val v = amount.toDoubleOrNull()
                        val error = when {
                            item.isBlank() || v == null || v <= 0.0 -> "Enter an item and a valid amount"
                            !personal && roomId.isBlank() -> "Create or join a room in Profile first"
                            else -> ""
                        }
                        if (error.isNotBlank()) {
                            expenseEditorError = error
                        } else if (saveExpense(personal)) {
                            dismissExpenseEditor()
                        } else {
                            expenseEditorError = message.ifBlank { "Could not save expense" }
                        }
                    },
                    colors = if (personal) HomeGradient else RoomGradient
                ) { Text(if (editingRecord == null) "Save expense" else "Update expense", fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { dismissExpenseEditor() }) { Text("Cancel") }
            }
        )
    }

    @Composable fun MembersSection(modifier: Modifier) {
        val memberMonthTotals = monthOf(expenses).groupBy { it.memberUid }.mapValues { entry -> entry.value.sumOf { it.amount } }
        LazyColumn(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
            item { Text("Room details", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AppColors.Ink) }
            item {
                SoftCard(shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconCircle(Icons.Filled.MeetingRoom, RoomGradient, size = 40.dp, iconSize = 21.dp)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text("ROOM", color = AppColors.Muted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                Text(roomName, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleLarge, color = AppColors.Ink)
                            }
                        }
                        Surface(color = Pale, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text("Invite code", color = AppColors.Muted, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                                    Text(invite.ifBlank { "—" }, color = Purple, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                                }
                                IconCircle(Icons.Filled.Sms, PinkVioletGradient, size = 34.dp, iconSize = 17.dp)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GradientButton(onClick = { val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager; clipboard.setPrimaryClip(ClipData.newPlainText("Room invite code", invite)); message = "Invite code copied" }, colors = RoomGradient, modifier = Modifier.weight(1f)) { Text("Copy code", fontWeight = FontWeight.Bold) }
                            OutlinedButton(onClick = { val shareIntent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, "Join my RoomMate Expenses room with code $invite") }; context.startActivity(Intent.createChooser(shareIntent, "Share invite code")) }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(14.dp)) { Text("Share") }
                        }
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Room members", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    Text("Everyone in this room can view shared expenses.", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            items(members, key = { it.uid }) { m ->
                SoftCard(shape = RoundedCornerShape(18.dp)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        InitialsAvatar(m.name.ifBlank { "Member" }, size = 42.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(m.name + if (m.uid == uid) " (You)" else "", fontWeight = FontWeight.SemiBold, color = AppColors.Ink)
                            if (m.whatsapp.isNotBlank()) Text(m.whatsapp, color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                            Text("This month: ${money(memberMonthTotals[m.uid] ?: 0.0)}", color = Purple, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                        }
                        if (m.role == "admin") {
                            Surface(color = AppColors.WarningSoft, shape = RoundedCornerShape(50)) {
                                Text("Admin", color = AppColors.Warning, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                            }
                        } else if (isAdmin) {
                            TextButton(onClick = { memberToRemove = m }) { Text("Remove", color = AppColors.Danger) }
                        }
                    }
                }
            }
            item { OutlinedButton(onClick = { leaveRoomOnDevice() }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) { Text("Leave this room on this device") } }
        }
    }

    @Composable fun NotesSection(modifier: Modifier, personal: Boolean) {
        val visibleNotes = if (personal) personalNotes else notes
        val noteGradient = if (personal) HomeGradient else RoomGradient
        LazyColumn(modifier.padding(horizontal = 16.dp), contentPadding = PaddingValues(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconCircle(Icons.Filled.Edit, noteGradient, size = 38.dp, iconSize = 20.dp)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text("Notebook", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                        Text(if (personal) "Private notes for your account." else "Shared notes for everyone in this room.", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            item {
                SoftCard(shape = RoundedCornerShape(22.dp)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(noteText, { noteText = it }, label = { Text("Write a note") }, modifier = Modifier.fillMaxWidth(), minLines = 3)
                        GradientButton(onClick = { saveNote(personal) }, colors = noteGradient, modifier = Modifier.fillMaxWidth()) { Text("Save note", fontWeight = FontWeight.Bold) }
                    }
                }
            }
            item { Text("Saved notes", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AppColors.Ink) }
            items(visibleNotes, key = { it.id }) { n ->
                SoftCard(shape = RoundedCornerShape(18.dp)) {
                    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.Top) {
                        InitialsAvatar(n.authorName.ifBlank { "You" }, size = 36.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(n.text, color = AppColors.Ink)
                            Spacer(Modifier.height(4.dp))
                            Text("${n.authorName} · ${dateLabel(n.date)}", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                            if (n.authorUid == uid) TextButton(onClick = { noteToDelete = n; noteToDeletePersonal = personal }) { Text("Delete", color = AppColors.Danger) }
                        }
                    }
                }
            }
            if (visibleNotes.isEmpty()) item { EmptyState("No notes yet", "Write the first note to get started.") }
        }
    }

    @Composable fun ProfileSection(modifier: Modifier) {
        Column(modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Your profile", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = AppColors.Ink)
            if (message.isNotBlank()) Text(message, color = Purple, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
            SoftCard(shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconCircle(Icons.Filled.SwapHoriz, RoomGradient, size = 34.dp, iconSize = 18.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Switch mode", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Personal", "Room").forEach { mode ->
                            if (appMode == mode) {
                                GradientButton(onClick = { switchMode(mode) }, colors = if (mode == "Room") RoomGradient else HomeGradient, modifier = Modifier.weight(1f)) { Text(mode, fontWeight = FontWeight.Bold) }
                            } else {
                                OutlinedButton(onClick = { switchMode(mode) }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(14.dp)) { Text(mode) }
                            }
                        }
                    }
                    Text(
                        if (appMode == "Room") "Room mode: Room and Daily tabs are shown. Split lives inside Room."
                        else "Personal mode: Home tab is shown for your private expenses and notes.",
                        color = AppColors.Muted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            SoftCard(shape = RoundedCornerShape(22.dp)) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    InitialsAvatar(myName.ifBlank { "Member" }, size = 50.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Your account", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = AppColors.Muted)
                        Text(myName.ifBlank { "Member" }, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.ExtraBold, color = AppColors.Ink)
                        if (roomId.isNotBlank()) Text(if (isAdmin) "Room admin · $roomName" else "Room member · $roomName", color = Purple, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            val user = auth.currentUser
            SoftCard(shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconCircle(Icons.Filled.Email, SkyIndigoGradient, size = 34.dp, iconSize = 18.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    }
                    Text(user?.email ?: "Guest / anonymous account", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                    if (user != null && !user.isAnonymous) {
                        key(accountVersion) {
                            Text(if (user.isEmailVerified) "Email verified" else "Email not verified", color = if (user.isEmailVerified) AppColors.Success else AppColors.Danger, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall)
                            if (!user.isEmailVerified) {
                                TextButton(onClick = { sendVerificationEmail(user) }, enabled = !busy) { Text("Send verification email") }
                                TextButton(onClick = { refreshAccount() }, enabled = !busy) { Text("Refresh verification status") }
                            }
                        }
                    }
                    if (user != null && user.isAnonymous) {
                        OutlinedTextField(linkEmail, { linkEmail = it }, label = { Text("Email for permanent account") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(), singleLine = true)
                        OutlinedTextField(
                            linkPassword,
                            { linkPassword = it },
                            label = { Text("Choose a password") },
                            visualTransformation = if (showLinkPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            trailingIcon = { TextButton(onClick = { showLinkPassword = !showLinkPassword }) { Text(if (showLinkPassword) "Hide" else "Show") } },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            linkConfirmPassword,
                            { linkConfirmPassword = it },
                            label = { Text("Confirm password") },
                            visualTransformation = if (showLinkPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        GradientButton(onClick = {
                            if (!isValidEmail(linkEmail)) { message = "Enter a valid email address"; return@GradientButton }
                            passwordIssue(linkPassword)?.let { message = it; return@GradientButton }
                            if (linkPassword != linkConfirmPassword) { message = "Passwords do not match"; return@GradientButton }
                            busy = true
                            user.linkWithCredential(EmailAuthProvider.getCredential(linkEmail.trim(), linkPassword))
                                .addOnSuccessListener { busy = false; message = "Account saved permanently"; linkEmail = ""; linkPassword = ""; linkConfirmPassword = "" }
                                .addOnFailureListener { error -> busy = false; message = friendlyAuthError(error) }
                        }, enabled = !busy, colors = ProfileGradient, modifier = Modifier.fillMaxWidth()) { Text("Make account permanent", fontWeight = FontWeight.Bold) }
                    }
                }
            }
            SoftCard(shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconCircle(Icons.Filled.MeetingRoom, VioletPinkGradient, size = 34.dp, iconSize = 18.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Rooms", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    }
                    Text("Create a room", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    OutlinedTextField(roomName, { roomName = it }, label = { Text("Room name") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    GradientButton(onClick = { createRoom() }, enabled = uid.isNotBlank(), colors = RoomGradient, modifier = Modifier.fillMaxWidth()) { Text("Create a new room", fontWeight = FontWeight.Bold) }
                    Text("Join a room", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AppColors.Ink, modifier = Modifier.padding(top = 8.dp))
                    OutlinedTextField(invite, { invite = it.filter(Char::isDigit).take(6) }, label = { Text("6-digit room code") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedButton(onClick = { joinRoom() }, enabled = uid.isNotBlank(), modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) { Text("Join with invite code") }
                    if (savedRooms.isNotEmpty()) {
                        Text("Saved rooms", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = AppColors.Ink, modifier = Modifier.padding(top = 8.dp))
                        savedRooms.forEach { room ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(onClick = { openSavedRoom(room) }, modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(horizontal = 10.dp)) { Text("Open ${room.name}", maxLines = 1) }
                                TextButton(onClick = { removeSavedRoom(room.id) }) { Text("Remove", color = AppColors.Danger) }
                            }
                        }
                    }
                    if (roomId.isNotBlank()) {
                        Surface(color = Pale, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Text("Current room: $roomName · code $invite", color = Purple, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp))
                        }
                        OutlinedButton(onClick = { leaveRoomOnDevice() }, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(14.dp)) { Text("Leave this room on this device") }
                    }
                }
            }
            SoftCard(shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconCircle(Icons.Filled.Sms, TealSkyGradient, size = 34.dp, iconSize = 18.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("SMS expense detection", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                    }
                    Text("Detect debit messages from your bank and quickly add them as expenses.", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Detect expenses from SMS", fontWeight = FontWeight.SemiBold, color = AppColors.Ink)
                            Text(
                                if (hasSmsPermission) "SMS permission granted" else "SMS permission needed",
                                color = if (hasSmsPermission) AppColors.Success else AppColors.Muted,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = if (hasSmsPermission) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                        Switch(
                            checked = smsDetectionEnabled && hasSmsPermission,
                            onCheckedChange = { checked ->
                                if (checked) {
                                    if (hasSmsPermission) {
                                        smsDetectionEnabled = true
                                        prefs.edit().putBoolean("sms_detection_enabled", true).apply()
                                        message = "SMS expense detection enabled"
                                    } else {
                                        smsPermissionLauncher.launch(Manifest.permission.RECEIVE_SMS)
                                    }
                                } else {
                                    smsDetectionEnabled = false
                                    prefs.edit().putBoolean("sms_detection_enabled", false).apply()
                                    message = "SMS expense detection off"
                                }
                            }
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            overlayPermissionLauncher.launch(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                            )
                        },
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(if (hasOverlayPermission) "Popup over other apps granted" else "Allow popup over other apps")
                    }
                    Text(
                        if (hasOverlayPermission) "A quick popup will appear over other apps when a debit SMS arrives."
                        else "Without this permission, a notification with an Add button will be shown instead.",
                        color = AppColors.Muted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            Text("RoomMate Expenses · INR (₹)", color = AppColors.Muted)
            TextButton(onClick = { checkForUpdate(force = true) }, enabled = !updateBusy, modifier = Modifier.fillMaxWidth()) { Text(if (updateBusy) "Checking for updates..." else "Check for updates", fontWeight = FontWeight.SemiBold) }
            OutlinedButton(
                onClick = {
                    clearRoomSession()
                    detachAllListeners()
                    auth.signOut()
                    signedIn = false
                    restoring = false
                    roomId = ""
                    invite = ""
                    roomName = ""
                    expenses = emptyList()
                    personalExpenses = emptyList()
                    notes = emptyList()
                    personalNotes = emptyList()
                    members = emptyList()
                    appMode = "Personal"
                    restored = false
                    expenseEditorOpen = false
                    tab = "Home"
                    previousTab = "Home"
                    splitMessage = ""
                    dailyMessage = ""
                    clearAuthFields()
                    message = "Signed out"
                },
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = AppColors.Danger),
                border = BorderStroke(1.2.dp, AppColors.Danger.copy(alpha = 0.45f))
            ) { Text("Sign out", fontWeight = FontWeight.Bold) }
        }
    }

    if (restoring) {
        Box(
            Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFFFFF1F5), Color(0xFFF2EEFF), Color(0xFFE8F6FF)))),
            contentAlignment = Alignment.Center
        ) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(22.dp)).background(Brush.linearGradient(BrandGradient)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.AccountBalanceWallet, contentDescription = null, tint = Color.White, modifier = Modifier.size(34.dp))
                }
                Spacer(Modifier.height(14.dp))
                Text("RoomMate", color = AppColors.Ink, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                Text("EXPENSES", color = Purple, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
                Spacer(Modifier.height(24.dp))
                CircularProgressIndicator(color = Purple)
                Spacer(Modifier.height(12.dp))
                Text("Restoring your room…", color = AppColors.Muted, style = MaterialTheme.typography.bodyLarge)
            }
        }
    } else if (!signedIn) {
        LoginScreen(
            signupName = signupName,
            onSignupNameChange = { signupName = it },
            signupPhone = signupPhone,
            onSignupPhoneChange = { signupPhone = it.filter { c -> c.isDigit() || c == '+' }.take(15) },
            email = email,
            onEmailChange = { email = it },
            password = password,
            onPasswordChange = { password = it },
            confirmPassword = confirmPassword,
            onConfirmPasswordChange = { confirmPassword = it },
            isSignUp = isSignUp,
            onModeChange = { isSignUp = it; message = "" },
            showPassword = showPassword,
            onToggleShowPassword = { showPassword = !showPassword },
            showConfirmPassword = showConfirmPassword,
            onToggleConfirmPassword = { showConfirmPassword = !showConfirmPassword },
            message = message,
            busy = busy,
            onSubmit = { submitAuth() },
            onForgotPassword = { sendPasswordReset() },
            unreadCount = unreadCount,
            onOpenNotifications = { openNotifications() }
        )
    } else {
        Column(Modifier.fillMaxSize().background(AppColors.Background)) {
            val headerGradient = when {
                tab == "Home" -> HomeGradient
                tab == "Room" && roomSection == "Split" -> SplitGradient
                tab == "Room" -> RoomGradient
                tab == "Daily" -> DailyGradient
                else -> ProfileGradient
            }
            Box(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
                    .background(Brush.linearGradient(headerGradient))
            ) {
                Canvas(Modifier.matchParentSize()) {
                    drawCircle(Color.White.copy(alpha = 0.12f), radius = size.minDimension * 0.70f, center = Offset(size.width * 0.94f, size.height * 0.02f))
                    drawCircle(Color.White.copy(alpha = 0.08f), radius = size.minDimension * 0.48f, center = Offset(size.width * 0.06f, size.height * 1.05f))
                    drawCircle(Color.White.copy(alpha = 0.06f), radius = size.minDimension * 0.24f, center = Offset(size.width * 0.58f, size.height * 0.18f))
                }
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 22.dp, bottom = 18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ProfileAvatarButton(name = myName, active = tab == "Profile", onClick = { toggleProfile() })
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                when {
                                    tab == "Room" && roomSection == "Split" -> "SPLIT GROUPS"
                                    tab == "Home" -> "PERSONAL EXPENSES"
                                    tab == "Room" -> "ROOMMATE EXPENSES"
                                    tab == "Daily" -> "DAILY SERVICES"
                                    else -> "YOUR PROFILE"
                                },
                                color = Color.White.copy(alpha = .85f),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                when {
                                    tab == "Room" && roomSection == "Split" -> "Split groups"
                                    tab == "Home" -> "Just for you"
                                    tab == "Room" -> if (roomId.isBlank()) "No room selected" else roomName.ifBlank { "My Room" }
                                    tab == "Daily" -> "Daily maintenance"
                                    else -> myName.ifBlank { "Your account" }
                                },
                                color = Color.White,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        NotificationBell(unreadCount, { openNotifications() }, showCircle = true)
                    }
                    Spacer(Modifier.height(12.dp))
                    Surface(color = Color.White.copy(alpha = 0.16f), shape = RoundedCornerShape(50), modifier = Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                            when {
                                tab == "Room" && roomSection == "Split" -> Text("See who owes whom · settle over UPI", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                tab == "Home" -> {
                                    Text("Private to your account", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.weight(1f))
                                    Text(money(personalTotal), color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.ExtraBold)
                                }
                                tab == "Room" -> {
                                    Text(if (invite.isBlank()) "No room selected" else "Invite code  $invite", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    Spacer(Modifier.weight(1f))
                                    Text("${members.size} members", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                }
                                tab == "Daily" -> Text(if (roomId.isBlank()) "No room selected" else "Fixed monthly rates · equal split", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                else -> Text("Manage your account and rooms", color = Color.White, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }
            availableUpdate?.let { update ->
                UpdateBanner(
                    update = update,
                    busy = updateBusy,
                    onUpdate = { downloadAndInstall(update) },
                    onLater = { availableUpdate = null },
                    onSkip = {
                        prefs.edit().putInt("update_skipped_code", update.versionCode).apply()
                        availableUpdate = null
                    }
                )
            }
            when (tab) {
                "Home" -> Column(Modifier.weight(1f)) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Overview", "Expenses", "Notes").forEach { section ->
                            PillChip(
                                selected = homeSection == section,
                                onClick = { homeSection = section },
                                label = section,
                                colors = HomeGradient
                            )
                        }
                    }
                    when (homeSection) {
                        "Expenses" -> ExpenseSection(Modifier.weight(1f), personal = true)
                        "Notes" -> NotesSection(Modifier.weight(1f), personal = true)
                        else -> PersonalOverviewSection(Modifier.weight(1f))
                    }
                }
                "Room" -> Column(Modifier.weight(1f)) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        listOf("Overview", "Members", "Expenses", "Notes", "Split").forEach { section ->
                            PillChip(
                                selected = roomSection == section,
                                onClick = { roomSection = section },
                                label = section,
                                colors = if (section == "Split") SplitGradient else RoomGradient
                            )
                        }
                    }
                    when (roomSection) {
                        "Members" -> MembersSection(Modifier.weight(1f))
                        "Expenses" -> ExpenseSection(Modifier.weight(1f), personal = false)
                        "Notes" -> NotesSection(Modifier.weight(1f), personal = false)
                        "Split" -> Column(Modifier.weight(1f)) {
                            if (splitMessage.isNotBlank()) {
                                Surface(
                                    color = Pale,
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp)
                                ) {
                                    Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Text(splitMessage, color = Purple, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                        TextButton(onClick = { splitMessage = "" }) { Text("Dismiss") }
                                    }
                                }
                            }
                            SplitScreen(uid = uid, displayName = myName, modifier = Modifier.weight(1f), onMessage = { splitMessage = it })
                        }
                        else -> RoomOverviewSection(Modifier.weight(1f))
                    }
                }
                "Daily" -> Column(Modifier.weight(1f)) {
                    if (dailyMessage.isNotBlank()) {
                        Surface(
                            color = Pale,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp)
                        ) {
                            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(dailyMessage, color = Purple, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                TextButton(onClick = { dailyMessage = "" }) { Text("Dismiss") }
                            }
                        }
                    }
                    DailyScreen(
                        uid = uid,
                        roomId = roomId,
                        isAdmin = isAdmin,
                        members = dailyMembers,
                        modifier = Modifier.weight(1f),
                        onMessage = { dailyMessage = it }
                    )
                }
                else -> ProfileSection(Modifier.weight(1f))
            }
            NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                visibleTabs().forEach { t ->
                    val selected = tab == t
                    NavigationBarItem(
                        selected = selected,
                        onClick = { openTab(t) },
                        icon = {
                            Icon(
                                imageVector = when (t) {
                                    "Home" -> Icons.Filled.Home
                                    "Room" -> Icons.Filled.MeetingRoom
                                    else -> Icons.Filled.Schedule
                                },
                                contentDescription = t,
                                modifier = Modifier.size(24.dp)
                            )
                        },
                        label = { Text(t, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AppColors.Violet,
                            selectedTextColor = AppColors.Violet,
                            indicatorColor = AppColors.SurfaceSoft,
                            unselectedIconColor = AppColors.Muted,
                            unselectedTextColor = AppColors.Muted
                        )
                    )
                }
            }
        }

        expenseToDelete?.let { e ->
            AlertDialog(
                onDismissRequest = { expenseToDelete = null; expenseToDeletePersonal = false },
                shape = RoundedCornerShape(24.dp),
                containerColor = Color.White,
                title = { Text("Delete expense?", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
                text = { Text("Delete \"${e.item}\" of ${money(e.amount)}? This cannot be undone.", color = AppColors.Muted) },
                confirmButton = { GradientButton(onClick = { deleteExpense(e, expenseToDeletePersonal) }, colors = CoralAmberGradient) { Text("Delete", fontWeight = FontWeight.Bold) } },
                dismissButton = { TextButton(onClick = { expenseToDelete = null; expenseToDeletePersonal = false }) { Text("Cancel", color = AppColors.Muted) } }
            )
        }
        memberToRemove?.let { m ->
            AlertDialog(
                onDismissRequest = { memberToRemove = null },
                shape = RoundedCornerShape(24.dp),
                containerColor = Color.White,
                title = { Text("Remove member?", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
                text = { Text("Remove ${m.name} from this room? They will no longer be able to add expenses.", color = AppColors.Muted) },
                confirmButton = { GradientButton(onClick = { removeMember(m) }, colors = CoralAmberGradient) { Text("Remove", fontWeight = FontWeight.Bold) } },
                dismissButton = { TextButton(onClick = { memberToRemove = null }) { Text("Cancel", color = AppColors.Muted) } }
            )
        }
        noteToDelete?.let { n ->
            AlertDialog(
                onDismissRequest = { noteToDelete = null; noteToDeletePersonal = false },
                shape = RoundedCornerShape(24.dp),
                containerColor = Color.White,
                title = { Text("Delete note?", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
                text = { Text("This note will be permanently removed.", color = AppColors.Muted) },
                confirmButton = { GradientButton(onClick = { deleteNote(n, noteToDeletePersonal) }, colors = CoralAmberGradient) { Text("Delete", fontWeight = FontWeight.Bold) } },
                dismissButton = { TextButton(onClick = { noteToDelete = null; noteToDeletePersonal = false }) { Text("Cancel", color = AppColors.Muted) } }
            )
        }
        if (updateError.isNotBlank()) {
            AlertDialog(
                onDismissRequest = { updateError = "" },
                shape = RoundedCornerShape(24.dp),
                containerColor = Color.White,
                title = { Text("Update problem", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
                text = { Text(updateError, color = AppColors.Muted) },
                confirmButton = { GradientButton(onClick = { updateError = "" }, colors = BrandGradient) { Text("OK", fontWeight = FontWeight.Bold) } }
            )
        }
        if (expenseEditorOpen) {
            ExpenseEditorDialog()
        }
        expenseAddedPopup?.let { popupMessage ->
            AlertDialog(
                onDismissRequest = { expenseAddedPopup = null },
                shape = RoundedCornerShape(24.dp),
                containerColor = Color.White,
                title = { Text("Expense added", fontWeight = FontWeight.Bold, color = AppColors.Ink) },
                text = { Text(popupMessage, color = AppColors.Muted) },
                confirmButton = { GradientButton(onClick = { expenseAddedPopup = null }, colors = BrandGradient) { Text("OK", fontWeight = FontWeight.Bold) } }
            )
        }
    }

    if (showNotifications) {
        AlertDialog(
            onDismissRequest = { showNotifications = false },
            shape = RoundedCornerShape(24.dp),
            containerColor = Color.White,
            title = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconCircle(Icons.Filled.Notifications, VioletPinkGradient, size = 34.dp, iconSize = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("Notifications", fontWeight = FontWeight.Bold, color = AppColors.Ink)
                }
            },
            text = {
                if (notifications.isEmpty()) {
                    Text("No notifications yet. New room activity and updates will appear here.", color = AppColors.Muted)
                } else {
                    LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(notifications, key = { it.id }) { event ->
                            SoftCard(shape = RoundedCornerShape(16.dp)) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(event.title, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                                    Spacer(Modifier.height(4.dp))
                                    Text(event.body, style = MaterialTheme.typography.bodySmall, color = AppColors.Muted)
                                    Spacer(Modifier.height(4.dp))
                                    Text(dateLabel(event.timestamp), color = Purple, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { AppNotifications.clear(context); refreshNotifications() }) {
                    Text("Clear all", color = AppColors.Danger, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = { TextButton(onClick = { showNotifications = false }) { Text("Close", color = AppColors.Muted) } }
        )
    }
}

@Composable private fun LoginScreen(
    signupName: String,
    onSignupNameChange: (String) -> Unit,
    signupPhone: String,
    onSignupPhoneChange: (String) -> Unit,
    email: String,
    onEmailChange: (String) -> Unit,
    password: String,
    onPasswordChange: (String) -> Unit,
    confirmPassword: String,
    onConfirmPasswordChange: (String) -> Unit,
    isSignUp: Boolean,
    onModeChange: (Boolean) -> Unit,
    showPassword: Boolean,
    onToggleShowPassword: () -> Unit,
    showConfirmPassword: Boolean,
    onToggleConfirmPassword: () -> Unit,
    message: String,
    busy: Boolean,
    onSubmit: () -> Unit,
    onForgotPassword: () -> Unit,
    unreadCount: Int = 0,
    onOpenNotifications: () -> Unit = {}
) {
    Column(
        Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFFFFF1F5), Color(0xFFF2EEFF), Color(0xFFE8F6FF))))
            .verticalScroll(rememberScrollState())
            .padding(22.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(58.dp).clip(RoundedCornerShape(20.dp)).background(Brush.linearGradient(BrandGradient)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.AccountBalanceWallet, contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("RoomMate", color = AppColors.Ink, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                Text("EXPENSES", color = Purple, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.ExtraBold, letterSpacing = 2.sp)
            }
            NotificationBell(unreadCount, onOpenNotifications, Purple)
        }
        Spacer(Modifier.height(10.dp))
        Text(if (isSignUp) "Create an account to protect your expenses." else "Sign in to protect your account and expenses.", style = MaterialTheme.typography.bodyLarge, color = AppColors.Muted)
        Spacer(Modifier.height(22.dp))
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = Color.White,
            shadowElevation = 3.dp,
            border = BorderStroke(1.dp, AppColors.Border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (isSignUp) {
                    OutlinedTextField(signupName, onSignupNameChange, label = { Text("Your name") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                    OutlinedTextField(signupPhone, onSignupPhoneChange, label = { Text("Mobile number") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                }
                OutlinedTextField(email, onEmailChange, label = { Text("Email") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email), modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy)
                OutlinedTextField(
                    password,
                    onPasswordChange,
                    label = { Text("Password") },
                    visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = { TextButton(onClick = onToggleShowPassword, enabled = !busy) { Text(if (showPassword) "Hide" else "Show") } },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    enabled = !busy
                )
                if (isSignUp) {
                    OutlinedTextField(
                        confirmPassword,
                        onConfirmPasswordChange,
                        label = { Text("Confirm password") },
                        visualTransformation = if (showConfirmPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        trailingIcon = { TextButton(onClick = onToggleConfirmPassword, enabled = !busy) { Text(if (showConfirmPassword) "Hide" else "Show") } },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !busy
                    )
                }
                GradientButton(onClick = onSubmit, enabled = !busy, colors = BrandGradient, modifier = Modifier.fillMaxWidth(), height = 50.dp) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color.White)
                        Spacer(Modifier.width(8.dp))
                        Text("Please wait...", fontWeight = FontWeight.Bold)
                    } else {
                        Text(if (isSignUp) "Create account" else "Sign in", fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = { onModeChange(!isSignUp) }, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text(if (isSignUp) "Already have an account? Sign in" else "New here? Create an account", fontWeight = FontWeight.SemiBold) }
                if (!isSignUp) TextButton(onClick = onForgotPassword, enabled = !busy, modifier = Modifier.fillMaxWidth()) { Text("Forgot password?", fontWeight = FontWeight.SemiBold) }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (message.isNotBlank()) {
            Text(message, color = Purple, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable private fun UpdateBanner(
    update: AppUpdate,
    busy: Boolean,
    onUpdate: () -> Unit,
    onLater: () -> Unit,
    onSkip: () -> Unit
) {
    GradientCard(
        colors = SkyIndigoGradient,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        contentPadding = PaddingValues(14.dp)
    ) {
        Text("Update available: v${update.versionName}", color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
        Text("Download the signed APK, then approve the install to keep your data.", color = Color.White.copy(alpha = 0.9f), style = MaterialTheme.typography.bodySmall)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Surface(onClick = onUpdate, enabled = !busy, color = Color.White, shape = RoundedCornerShape(50)) {
                Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (busy) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Purple)
                        Spacer(Modifier.width(6.dp))
                    }
                    Text("Download & install", color = Purple, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelLarge)
                }
            }
            Spacer(Modifier.width(4.dp))
            TextButton(onClick = onLater, enabled = !busy) { Text("Later", color = Color.White, fontWeight = FontWeight.SemiBold) }
            TextButton(onClick = onSkip, enabled = !busy) { Text("Skip", color = Color.White, fontWeight = FontWeight.SemiBold) }
        }
    }
}

@Composable private fun NotificationBell(unreadCount: Int, onClick: () -> Unit, tint: Color = Color.White, showCircle: Boolean = false) {
    Box {
        IconButton(
            onClick = onClick,
            modifier = if (showCircle) Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f)) else Modifier
        ) {
            Icon(Icons.Filled.Notifications, contentDescription = "Notifications", tint = tint)
        }
        if (unreadCount > 0) {
            Badge(
                modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp),
                containerColor = AppColors.Coral,
                contentColor = Color.White
            ) {
                Text(
                    if (unreadCount > 9) "9+" else unreadCount.toString(),
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }
    }
}

/** Circular top-left avatar that toggles the Profile screen (no bottom Profile tab). */
@Composable private fun ProfileAvatarButton(name: String, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp)
            .clip(CircleShape)
            .background(Brush.linearGradient(if (active) listOf(Color.White, Color.White) else listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.18f))))
            .border(2.dp, Color.White, CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = if (active) "Close profile" else "Open profile" },
        contentAlignment = Alignment.Center
    ) {
        Text(
            initialsOf(name),
            color = if (active) Purple else Color.White,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@Composable private fun SummaryTile(title: String, value: String, icon: ImageVector, accent: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = 0.11f)),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.22f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            IconCircle(icon, listOf(accent, accent.copy(alpha = 0.78f)), size = 36.dp, iconSize = 19.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = AppColors.Muted, style = MaterialTheme.typography.labelMedium)
                Text(value, color = AppColors.Ink, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        }
    }
}

@Composable private fun CategoryPieChart(totals: Map<String, Double>, money: (Double) -> String) {
    val entries = totals.filter { it.value > 0 }.toList().sortedByDescending { it.second }
    val sum = entries.sumOf { it.second }
    if (sum <= 0.0) {
        Surface(color = AppColors.SurfaceSoft, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
            Text("No expenses this month yet", color = AppColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(14.dp))
        }
        return
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(136.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val stroke = 22.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                val topLeft = Offset(inset, inset)
                var start = -90f
                entries.forEachIndexed { index, entry ->
                    val sweep = 360f * (entry.second / sum).toFloat()
                    drawArc(
                        color = PiePalette[index % PiePalette.size],
                        startAngle = start,
                        sweepAngle = maxOf(sweep - 3f, 1f),
                        useCenter = false,
                        topLeft = topLeft,
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                    start += sweep
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Total", color = AppColors.Muted, style = MaterialTheme.typography.labelSmall)
                Text(money(sum), color = AppColors.Ink, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            entries.take(6).forEachIndexed { index, entry ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(PiePalette[index % PiePalette.size], RoundedCornerShape(50)))
                    Spacer(Modifier.width(7.dp))
                    Text(entry.first, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = AppColors.Ink, fontWeight = FontWeight.Medium)
                    Text(money(entry.second), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Bold, color = AppColors.Ink)
                }
            }
        }
    }
}

@Composable private fun ExpenseRow(e: Expense, money: (Double) -> String, canManage: Boolean, onEdit: () -> Unit, onDelete: () -> Unit) {
    val accent = categoryColor(e.category)
    val badgeInk = if (accent == AppColors.Amber) AppColors.Warning else accent
    SoftCard(shape = RoundedCornerShape(18.dp), modifier = Modifier.padding(vertical = 2.dp)) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(accent.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.ReceiptLong, contentDescription = null, tint = badgeInk, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(11.dp))
                Column(Modifier.weight(1f)) {
                    Text(e.item, fontWeight = FontWeight.Bold, color = AppColors.Ink, maxLines = 1)
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Surface(color = accent.copy(alpha = 0.15f), shape = RoundedCornerShape(50)) {
                            Text(
                                e.category,
                                color = badgeInk,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                maxLines = 1
                            )
                        }
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "${e.memberName} · ${dateLabel(e.date)}",
                            color = AppColors.Muted,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Text(money(e.amount), color = AppColors.Ink, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
            if (canManage) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onEdit) { Text("Edit", fontWeight = FontWeight.SemiBold) }
                    TextButton(onClick = onDelete) { Text("Delete", color = AppColors.Danger, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

@Composable private fun EmptyState(title: String, body: String) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Color.White).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        IconCircle(Icons.Filled.ReceiptLong, VioletPinkGradient, size = 44.dp, iconSize = 22.dp)
        Text(title, fontWeight = FontWeight.Bold, color = AppColors.Ink)
        Text(body, color = AppColors.Muted, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}

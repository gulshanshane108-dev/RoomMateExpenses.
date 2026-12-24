package com.roommate.expenses

import android.app.Application
import com.google.firebase.FirebaseApp
import com.google.firebase.database.FirebaseDatabase
import com.roommate.expenses.daily.DailyReminderWorker
import com.roommate.expenses.split.SplitReminderWorker

class RoomMateApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        FirebaseApp.initializeApp(this)
        try {
            FirebaseDatabase.getInstance().setPersistenceEnabled(true)
        } catch (_: Exception) {
            // Persistence can only be enabled once per process.
        }
        try {
            SplitReminderWorker.schedule(this)
        } catch (_: Exception) {
            // WorkManager may not be initialised in some test/preview processes.
        }
        try {
            DailyReminderWorker.schedule(this)
        } catch (_: Exception) {
            // WorkManager may not be initialised in some test/preview processes.
        }
    }
}

package com.eventtracker.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.eventtracker.app.alarms.AlarmScheduler
import com.eventtracker.app.data.EventDatabaseHelper
import com.eventtracker.app.data.EventRecord
import com.eventtracker.app.data.SessionStore
import com.eventtracker.app.data.UserSession
import com.eventtracker.app.network.AuthApiClient
import com.eventtracker.app.network.ExtractApiClient
import com.eventtracker.app.sync.SyncScheduler
import com.eventtracker.app.ui.AuthScreen
import com.eventtracker.app.ui.EventListScreen
import com.eventtracker.app.ui.QuickCaptureSheet
import com.eventtracker.app.ui.theme.EventTrackerTheme
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MainActivity : ComponentActivity() {

    private lateinit var dbHelper: EventDatabaseHelper
    private lateinit var sessionStore: SessionStore
    private lateinit var authApiClient: AuthApiClient
    private lateinit var extractApiClient: ExtractApiClient

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* handled gracefully */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        dbHelper = EventDatabaseHelper(this)
        sessionStore = SessionStore(this)
        authApiClient = AuthApiClient(sessionStore)
        extractApiClient = ExtractApiClient(sessionStore)
        requestNotificationPermissionIfNeeded()

        setContent {
            EventTrackerTheme {
                val scope = rememberCoroutineScope()
                var activeSession by remember { mutableStateOf<UserSession?>(sessionStore.getSession()) }
                var events by remember { mutableStateOf<List<EventRecord>>(emptyList()) }
                var showCapture by remember { mutableStateOf(false) }
                var isSyncing by remember { mutableStateOf(false) }
                var lastSyncedLabel by remember { mutableStateOf(formatSyncLabel(sessionStore.getLastSyncedAt())) }
                var needsExactAlarm by remember {
                    mutableStateOf(!AlarmScheduler.canScheduleExactAlarms(this))
                }

                fun refreshLocalEvents() {
                    val userId = activeSession?.userId ?: return
                    events = dbHelper.listUpcomingEvents(userId, includePast = true)
                    needsExactAlarm = !AlarmScheduler.canScheduleExactAlarms(this)
                    lastSyncedLabel = formatSyncLabel(sessionStore.getLastSyncedAt())
                }

                fun triggerImmediateSync() {
                    val session = activeSession ?: return
                    isSyncing = true
                    scope.launch {
                        val outgoingEvents = dbHelper.getEventsForSync(session.userId, session.lastSyncedAt)
                        val outgoingReminders = dbHelper.getRemindersForSync(session.userId, session.lastSyncedAt)
                        authApiClient.syncDelta(
                            userId = session.userId,
                            lastSyncedAt = sessionStore.getLastSyncedAt(),
                            outgoingEvents = outgoingEvents,
                            outgoingReminders = outgoingReminders
                        ).onSuccess { delta ->
                            dbHelper.applyServerDelta(session.userId, delta.events, delta.reminders)
                            sessionStore.updateLastSyncedAt(delta.serverTime)
                            activeSession = sessionStore.getSession()
                            AlarmScheduler.reconcileAlarms(this@MainActivity, session.userId)
                            refreshLocalEvents()
                        }.onFailure { err ->
                            if (err.message == "UNAUTHORIZED") {
                                SyncScheduler.cancelAll(this@MainActivity)
                                sessionStore.clear()
                                activeSession = null
                                events = emptyList()
                            } else {
                                SyncScheduler.enqueueImmediate(this@MainActivity)
                            }
                        }
                        isSyncing = false
                    }
                }

                LaunchedEffect(activeSession?.userId) {
                    if (activeSession != null) {
                        SyncScheduler.schedulePeriodic(this@MainActivity)
                        refreshLocalEvents()
                        triggerImmediateSync()
                    }
                }

                val currentSession = activeSession
                if (currentSession == null) {
                    AuthScreen(
                        authApiClient = authApiClient,
                        onAuthenticated = { newSession ->
                            val previousUserId = sessionStore.getUserId()
                            if (previousUserId != null && previousUserId != newSession.userId) {
                                // Cancel previous user's alarms and clear local rows so accounts never bleed
                                AlarmScheduler.cancelAll(
                                    this,
                                    dbHelper.getRemindersForSync(previousUserId, null).map { it.id }
                                )
                                dbHelper.clearAllData()
                            }
                            sessionStore.saveSession(
                                token = newSession.token,
                                userId = newSession.userId,
                                username = newSession.username,
                                lastSyncedAt = null
                            )
                            activeSession = newSession
                            SyncScheduler.schedulePeriodic(this)
                        }
                    )
                } else {
                    EventListScreen(
                        username = currentSession.username,
                        lastSyncedLabel = lastSyncedLabel,
                        isSyncing = isSyncing,
                        events = events,
                        needsExactAlarmPermission = needsExactAlarm,
                        onRequestExactAlarm = { AlarmScheduler.requestExactAlarmPermission(this) },
                        onSyncNow = { triggerImmediateSync() },
                        onSignOut = {
                            SyncScheduler.cancelAll(this)
                            AlarmScheduler.cancelAll(
                                this,
                                dbHelper.getRemindersForSync(currentSession.userId, null).map { it.id }
                            )
                            dbHelper.clearAllData()
                            sessionStore.clear()
                            activeSession = null
                            events = emptyList()
                            showCapture = false
                        },
                        onOpenCapture = { showCapture = true },
                        onDeleteEvent = { eventId ->
                            val remIds = dbHelper.softDeleteEvent(currentSession.userId, eventId)
                            AlarmScheduler.cancelAll(this, remIds)
                            refreshLocalEvents()
                            triggerImmediateSync()
                        }
                    )

                    if (showCapture) {
                        QuickCaptureSheet(
                            apiClient = extractApiClient,
                            onDismiss = { showCapture = false },
                            onSaveEvent = { draft ->
                                dbHelper.insertEventWithReminders(
                                    userId = currentSession.userId,
                                    title = draft.title,
                                    platformName = draft.platformName,
                                    registrationUrl = draft.registrationUrl,
                                    startTimeUtc = draft.startTimeUtc,
                                    originalTz = draft.originalTz,
                                    rawSourceText = draft.rawSourceText,
                                    notes = draft.notes
                                )
                                AlarmScheduler.reconcileAlarms(this, currentSession.userId)
                                showCapture = false
                                refreshLocalEvents()
                                triggerImmediateSync()
                            }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val userId = sessionStore.getUserId()
        if (userId != null) {
            AlarmScheduler.reconcileAlarms(this, userId)
            SyncScheduler.enqueueImmediate(this)
        }
    }

    private fun formatSyncLabel(isoUtc: String?): String = if (isoUtc.isNullOrBlank()) {
        "Not synced"
    } else {
        runCatching {
            val instant = Instant.parse(isoUtc)
            "Synced ${DateTimeFormatter.ofPattern("HH:mm").format(instant.atZone(ZoneId.of("Asia/Kolkata")))}"
        }.getOrElse { "Synced" }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

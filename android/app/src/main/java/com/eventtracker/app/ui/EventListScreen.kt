package com.eventtracker.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eventtracker.app.R
import com.eventtracker.app.data.EventRecord
import com.eventtracker.app.ui.theme.TrackerColors
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import kotlinx.coroutines.delay

private val AccentViolet = Color(0xFF6366F1)
private val AccentGradient = listOf(TrackerColors.Primary, AccentViolet)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EventListScreen(
    username: String,
    lastSyncedLabel: String,
    isSyncing: Boolean,
    events: List<EventRecord>,
    needsExactAlarmPermission: Boolean,
    onRequestExactAlarm: () -> Unit,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit,
    onOpenCapture: () -> Unit,
    onDeleteEvent: (String) -> Unit
) {
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    var searchVisible by remember { mutableStateOf(true) }
    var focusSearchWhenShown by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var activeFilter by remember { mutableStateOf("All") }
    var showPast by remember { mutableStateOf(false) }
    var quickCaptureExpanded by remember { mutableStateOf(false) }
    var nowMillis by remember { mutableStateOf(System.currentTimeMillis()) }

    LaunchedEffect(Unit) {
        while (true) {
            nowMillis = System.currentTimeMillis()
            delay(1000)
        }
    }

    LaunchedEffect(searchVisible, focusSearchWhenShown) {
        if (searchVisible && focusSearchWhenShown) {
            focusRequester.requestFocus()
            focusSearchWhenShown = false
        }
    }

    val timeFilteredEvents = events.filter { event ->
        val start = parseEventTimeMillis(event.startTimeUtc)
        showPast || start == null || start >= nowMillis
    }
    val filteredEvents = timeFilteredEvents.filter { event ->
        val category = eventCategory(event)
        val matchesCategory = when (activeFilter) {
            "All" -> true
            "Urgent" -> isUrgent(event.startTimeUtc, nowMillis)
            else -> category == activeFilter
        }
        val query = searchQuery.trim()
        val matchesSearch = query.isBlank() ||
            listOf(event.title, event.platformName.orEmpty(), event.notes.orEmpty(), category)
                .any { it.contains(query, ignoreCase = true) }
        matchesCategory && matchesSearch
    }.sortedBy { parseEventTimeMillis(it.startTimeUtc) ?: Long.MAX_VALUE }

    val featuredEvent = filteredEvents
        .filter { (parseEventTimeMillis(it.startTimeUtc) ?: Long.MIN_VALUE) > nowMillis && it.status != "cancelled" }
        .minByOrNull { parseEventTimeMillis(it.startTimeUtc) ?: Long.MAX_VALUE }
    val syncTimeLabel = lastSyncedLabel.trim()
        .replace(Regex("^(?:synced\\s*:?\\s*)+", RegexOption.IGNORE_CASE), "")
    val hasSynced = syncTimeLabel.isNotBlank() && !syncTimeLabel.equals("Not synced", ignoreCase = true)
    val syncCaption = when {
        isSyncing -> "Syncing…"
        hasSynced -> "Synced $syncTimeLabel"
        else -> "Not synced yet"
    }

    Scaffold(
        containerColor = TrackerColors.Background,
        topBar = {
            DashboardTopBar(
                username = username,
                lastSyncedLabel = syncTimeLabel,
                isSyncing = isSyncing,
                hasSynced = hasSynced,
                urgentCount = timeFilteredEvents.count { isUrgent(it.startTimeUtc, nowMillis) },
                onShowUrgent = { activeFilter = "Urgent" },
                onToggleSearch = {
                    if (searchVisible) {
                        searchVisible = false
                        searchQuery = ""
                    } else {
                        searchVisible = true
                        focusSearchWhenShown = true
                    }
                },
                onSyncNow = onSyncNow,
                onSignOut = onSignOut
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Hello, $username",
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.5).sp,
                        color = TrackerColors.TextPrimary
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = syncCaption,
                            fontSize = 12.sp,
                            color = TrackerColors.TextMuted
                        )
                        Text(
                            text = " · ",
                            fontSize = 12.sp,
                            color = TrackerColors.TextMuted
                        )
                        TextButton(
                            onClick = onSyncNow,
                            enabled = !isSyncing,
                            contentPadding = PaddingValues(0.dp)
                        ) {
                            Text("Sync Now", fontSize = 12.sp, color = TrackerColors.Primary)
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (searchVisible) {
                        SearchField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            focusRequester = focusRequester,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    IconButton(
                        onClick = onSyncNow,
                        enabled = !isSyncing,
                        modifier = Modifier
                            .size(42.dp)
                            .background(TrackerColors.Surface, RoundedCornerShape(13.dp))
                            .border(1.dp, TrackerColors.Border, RoundedCornerShape(13.dp))
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh events",
                            tint = TrackerColors.TextSecondary
                        )
                    }
                    Button(
                        onClick = onOpenCapture,
                        shape = RoundedCornerShape(13.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = TrackerColors.Primary)
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add / Extract", maxLines = 1, fontSize = 12.sp)
                    }
                }
            }

            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(start = 2.dp, end = 12.dp, top = 4.dp, bottom = 4.dp)
                ) {
                    items(listOf("All", "Urgent", "Hackathons", "Workshops", "Tech")) { filter ->
                        DashboardFilterChip(
                            label = filter,
                            selected = activeFilter == filter,
                            onClick = { activeFilter = filter }
                        )
                    }
                }
            }

            item {
                QuickCaptureEntryCard(
                    expanded = quickCaptureExpanded,
                    onToggleExpanded = { quickCaptureExpanded = !quickCaptureExpanded },
                    onOpenCapture = onOpenCapture
                )
            }

            if (needsExactAlarmPermission) {
                item {
                    Surface(
                        color = TrackerColors.WarningSoft,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, Color(0xFFFCD34D))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Exact alarms disabled",
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = TrackerColors.Warning
                                )
                                Text(
                                    text = "Allow exact alarms so reminders fire on time.",
                                    fontSize = 11.sp,
                                    color = TrackerColors.TextSecondary
                                )
                            }
                            TextButton(onClick = onRequestExactAlarm) {
                                Text("Enable", color = TrackerColors.Primary, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Upcoming Event",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = TrackerColors.TextPrimary
                )
            }

            item {
                if (featuredEvent != null) {
                    FeaturedEventCard(
                        event = featuredEvent,
                        nowMillis = nowMillis,
                        onOpenLink = { openRegistrationLink(context, it) },
                        onAddToCalendar = { addEventToCalendar(context, featuredEvent) }
                    )
                } else {
                    EmptyDashboardCard(
                        title = "No upcoming event yet",
                        body = "Add or extract an event to see its countdown here."
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "List Cards",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = TrackerColors.TextPrimary
                        )
                        Text(
                            text = "${filteredEvents.size} event${if (filteredEvents.size == 1) "" else "s"}",
                            fontSize = 11.sp,
                            color = TrackerColors.TextMuted
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Show past", fontSize = 12.sp, color = TrackerColors.TextSecondary)
                        Checkbox(
                            checked = showPast,
                            onCheckedChange = { showPast = it }
                        )
                    }
                }
            }

            if (filteredEvents.isEmpty()) {
                item {
                    EmptyDashboardCard(
                        title = if (events.isEmpty()) "No events yet" else "No matching events",
                        body = if (events.isEmpty()) {
                            "Use Add / Extract Event to paste a registration URL or enter an event manually."
                        } else {
                            "Try another search or filter, or turn on Show past."
                        }
                    )
                }
            } else {
                items(filteredEvents, key = { it.id }) { event ->
                    EventCard(
                        event = event,
                        nowMillis = nowMillis,
                        onOpenLink = { openRegistrationLink(context, it) },
                        onAddToCalendar = { addEventToCalendar(context, event) },
                        onDelete = { onDeleteEvent(event.id) },
                        onEdit = {
                            Toast.makeText(
                                context,
                                "Editing is not available in this Android flow.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun DashboardTopBar(
    username: String,
    lastSyncedLabel: String,
    isSyncing: Boolean,
    hasSynced: Boolean,
    urgentCount: Int,
    onShowUrgent: () -> Unit,
    onToggleSearch: () -> Unit,
    onSyncNow: () -> Unit,
    onSignOut: () -> Unit
) {
    Surface(
        color = TrackerColors.Background,
        shadowElevation = 1.dp
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val singleRow = maxWidth >= 720.dp
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .padding(horizontal = if (singleRow) 20.dp else 12.dp, vertical = 7.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    DashboardBrand(modifier = Modifier.weight(1f))
                    IconButton(onClick = onShowUrgent, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.NotificationsActive,
                            contentDescription = if (urgentCount > 0) "Show $urgentCount urgent events" else "Show urgent events",
                            tint = if (urgentCount > 0) TrackerColors.Primary else TrackerColors.TextSecondary
                        )
                    }
                    IconButton(onClick = onToggleSearch, modifier = Modifier.size(40.dp)) {
                        Icon(
                            imageVector = Icons.Outlined.Search,
                            contentDescription = "Toggle event search",
                            tint = TrackerColors.TextSecondary
                        )
                    }
                    DashboardUserPill(username)
                    if (singleRow) {
                        Spacer(Modifier.width(10.dp))
                        SyncStateLabel(isSyncing, hasSynced)
                        Spacer(Modifier.width(9.dp))
                        SyncNowAction(isSyncing, onSyncNow)
                        SignOutAction(onSignOut)
                    }
                }

                if (!singleRow) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SyncStateLabel(isSyncing, hasSynced)
                        Text(
                            text = if (hasSynced) " · $lastSyncedLabel" else "",
                            fontSize = 10.sp,
                            color = TrackerColors.TextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 3.dp)
                        )
                        SyncNowAction(isSyncing, onSyncNow)
                        SignOutAction(onSignOut)
                    }
                }
            }
        }
    }
}

@Composable
private fun DashboardBrand(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.logo),
            contentDescription = "Event Tracker logo",
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(TrackerColors.Surface)
                .padding(2.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "Event Tracker",
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
            color = TrackerColors.TextPrimary,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun DashboardUserPill(username: String) {
    Surface(
        color = TrackerColors.Surface,
        shape = CircleShape,
        border = BorderStroke(1.dp, TrackerColors.Border)
    ) {
        Row(
            modifier = Modifier.padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .background(Brush.linearGradient(AccentGradient), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = username.filter { it.isLetterOrDigit() }.take(2).uppercase().ifBlank { "U" },
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            Text(
                text = username,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                color = TrackerColors.TextPrimary,
                modifier = Modifier.widthIn(max = 48.dp)
            )
        }
    }
}

@Composable
private fun SyncStateLabel(isSyncing: Boolean, hasSynced: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .background(
                    if (isSyncing) Color(0xFFF59E0B) else Color(0xFF22C55E),
                    CircleShape
                )
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = if (isSyncing) "Syncing…" else if (hasSynced) "Synced" else "Ready",
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = when {
                isSyncing -> TrackerColors.Warning
                hasSynced -> Color(0xFF15803D)
                else -> TrackerColors.TextMuted
            },
            maxLines = 1
        )
    }
}

@Composable
private fun SyncNowAction(isSyncing: Boolean, onSyncNow: () -> Unit) {
    TextButton(
        onClick = onSyncNow,
        enabled = !isSyncing,
        contentPadding = PaddingValues(horizontal = 4.dp)
    ) {
        Icon(Icons.Outlined.Sync, contentDescription = null, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(3.dp))
        Text("Sync Now", fontSize = 10.sp, maxLines = 1)
    }
}

@Composable
private fun SignOutAction(onSignOut: () -> Unit) {
    TextButton(
        onClick = onSignOut,
        contentPadding = PaddingValues(horizontal = 3.dp)
    ) {
        Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(2.dp))
        Text("Sign Out", fontSize = 10.sp, color = TrackerColors.TextSecondary, maxLines = 1)
    }
}

@Composable
private fun SearchField(
    value: String,
    onValueChange: (String) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.height(44.dp),
        color = TrackerColors.Surface,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, TrackerColors.Border),
        shadowElevation = 2.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Outlined.Search,
                contentDescription = null,
                tint = TrackerColors.TextMuted,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Box(modifier = Modifier.weight(1f)) {
                if (value.isEmpty()) {
                    Text("Search events...", fontSize = 13.sp, color = TrackerColors.TextMuted)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TrackerColors.TextPrimary,
                        fontSize = 13.sp
                    ),
                    keyboardOptions = KeyboardOptions.Default,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            }
        }
    }
}

@Composable
private fun DashboardFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) AccentViolet else TrackerColors.Surface,
        border = if (selected) null else BorderStroke(1.dp, TrackerColors.Border),
        shadowElevation = if (selected) 2.dp else 1.dp
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) Color.White else if (label == "Urgent") TrackerColors.Warning else TrackerColors.TextSecondary
        )
    }
}

@Composable
private fun QuickCaptureEntryCard(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onOpenCapture: () -> Unit
) {
    Surface(
        color = TrackerColors.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, TrackerColors.Border),
        shadowElevation = 1.dp
    ) {
        Column(modifier = Modifier.padding(11.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggleExpanded),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .background(TrackerColors.PrimarySoft, RoundedCornerShape(11.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = TrackerColors.Primary)
                }
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Quick capture",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = TrackerColors.TextPrimary
                    )
                    Text(
                        text = "Paste a URL or confirmation text",
                        fontSize = 11.sp,
                        color = TrackerColors.TextMuted
                    )
                }
                IconButton(onClick = onToggleExpanded) {
                    Icon(
                        imageVector = Icons.Outlined.ExpandMore,
                        contentDescription = if (expanded) "Collapse quick capture" else "Expand quick capture",
                        tint = TrackerColors.TextSecondary
                    )
                }
            }
            Text(
                text = "Default timezone: Asia/Kolkata",
                fontSize = 10.sp,
                color = TrackerColors.TextMuted,
                modifier = Modifier.padding(start = 40.dp, top = 2.dp)
            )
            if (expanded) {
                Text(
                    text = "Extract an event or enter details manually in the capture sheet.",
                    fontSize = 11.sp,
                    color = TrackerColors.TextSecondary,
                    modifier = Modifier.padding(start = 40.dp, top = 2.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onOpenCapture, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text("Open capture sheet", fontSize = 11.sp, color = TrackerColors.Primary)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeaturedEventCard(
    event: EventRecord,
    nowMillis: Long,
    onOpenLink: (String) -> Unit,
    onAddToCalendar: () -> Unit
) {
    var detailsExpanded by remember(event.id) { mutableStateOf(false) }
    val urgent = isUrgent(event.startTimeUtc, nowMillis)
    val reminders = event.reminders
        .sortedByDescending { it.offsetMinutes }
        .joinToString(" · ") { formatOffset(it.offsetMinutes) }
    val countdown = formatDetailedCountdown(event.startTimeUtc, nowMillis)
    val shape = RoundedCornerShape(21.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(7.dp, shape)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFFEAF2FF), Color(0xFFF4EEFF), Color(0xFFF8FAFC))
                )
            )
            .border(1.dp, Color(0xFFCDD7FE), shape)
            .padding(15.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "FEATURED UPCOMING EVENT",
                    fontSize = 9.sp,
                    letterSpacing = 0.8.sp,
                    fontWeight = FontWeight.Bold,
                    color = TrackerColors.TextMuted
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    PillBadge(
                        text = if (urgent) "Urgent · ${formatCountdown(event.startTimeUtc)}" else formatCountdown(event.startTimeUtc),
                        background = if (urgent) TrackerColors.WarningSoft else TrackerColors.PrimarySoft,
                        foreground = if (urgent) TrackerColors.Warning else TrackerColors.Primary
                    )
                    event.platformName?.takeIf { it.isNotBlank() }?.let {
                        PillBadge(it, TrackerColors.Surface, TrackerColors.TextSecondary)
                    }
                    PillBadge(eventCategory(event), Color(0xFFEEF2FF), Color(0xFF4338CA))
                }
                Text(
                    text = event.title,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = TrackerColors.TextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Starts ${formatLocalStartTime(event.startTimeUtc, event.originalTz)}",
                    fontSize = 11.sp,
                    color = TrackerColors.TextSecondary
                )
                Text(
                    text = if (reminders.isNotBlank()) "Reminders · $reminders" else "No reminders",
                    fontSize = 10.sp,
                    color = TrackerColors.TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompactActionButton(
                        text = "Quick Join",
                        primary = true,
                        enabled = !event.registrationUrl.isNullOrBlank(),
                        onClick = { event.registrationUrl?.let(onOpenLink) }
                    )
                    CompactActionButton(
                        text = if (detailsExpanded) "Hide details" else "Details",
                        onClick = { detailsExpanded = !detailsExpanded }
                    )
                }
            }

            Surface(
                modifier = Modifier.widthIn(min = 112.dp, max = 138.dp),
                color = Color.White.copy(alpha = 0.8f),
                shape = RoundedCornerShape(15.dp),
                border = BorderStroke(1.dp, Color.White),
                shadowElevation = 3.dp
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = countdown,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = (-0.5).sp,
                        color = TrackerColors.TextPrimary,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = if (parseEventTimeMillis(event.startTimeUtc)?.let { it <= nowMillis } == true) {
                            "event started"
                        } else {
                            "remaining"
                        },
                        fontSize = 9.sp,
                        color = TrackerColors.TextMuted,
                        maxLines = 1,
                        softWrap = false,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        if (detailsExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
            ) {
                Text(
                    text = event.notes?.takeIf { it.isNotBlank() } ?: "No additional event notes.",
                    fontSize = 11.sp,
                    color = TrackerColors.TextSecondary
                )
                event.registrationUrl?.takeIf { it.isNotBlank() }?.let {
                    Text(it, fontSize = 10.sp, color = TrackerColors.Primary, modifier = Modifier.padding(top = 4.dp))
                }
                TextButton(onClick = onAddToCalendar, contentPadding = PaddingValues(horizontal = 0.dp)) {
                    Text("Add to Calendar", fontSize = 11.sp, color = TrackerColors.Primary)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventCard(
    event: EventRecord,
    nowMillis: Long,
    onOpenLink: (String) -> Unit,
    onAddToCalendar: () -> Unit,
    onDelete: () -> Unit,
    onEdit: () -> Unit
) {
    val context = LocalContext.current
    var detailsExpanded by remember(event.id) { mutableStateOf(false) }
    val statusBg = when (event.status) {
        "registered" -> TrackerColors.SuccessSoft
        "attended" -> TrackerColors.PrimarySoft
        else -> TrackerColors.DangerSoft
    }
    val statusFg = when (event.status) {
        "registered" -> TrackerColors.Success
        "attended" -> TrackerColors.Primary
        else -> TrackerColors.Danger
    }
    val reminderLabels = event.reminders
        .sortedByDescending { it.offsetMinutes }
        .joinToString(" · ") { formatOffset(it.offsetMinutes) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = TrackerColors.Surface,
        shape = RoundedCornerShape(17.dp),
        border = BorderStroke(1.dp, TrackerColors.Border),
        shadowElevation = 4.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                PillBadge(event.status.replaceFirstChar { it.uppercase() }, statusBg, statusFg)
                event.platformName?.takeIf { it.isNotBlank() }?.let {
                    PillBadge(it, TrackerColors.SurfaceSubtle, TrackerColors.TextSecondary)
                }
                PillBadge(eventCategory(event), Color(0xFFEEF2FF), Color(0xFF4338CA))
                if (isUrgent(event.startTimeUtc, nowMillis)) {
                    PillBadge("Urgent", TrackerColors.WarningSoft, TrackerColors.Warning)
                }
            }

            Text(
                text = event.title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = TrackerColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Starts ${formatLocalStartTime(event.startTimeUtc, event.originalTz)}",
                fontSize = 11.sp,
                color = TrackerColors.TextSecondary
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Outlined.NotificationsActive,
                    contentDescription = null,
                    tint = TrackerColors.TextMuted,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = if (reminderLabels.isNotBlank()) "Reminders · $reminderLabels" else "No reminders",
                    fontSize = 10.sp,
                    color = TrackerColors.TextMuted
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                CompactActionButton(
                    text = "Join",
                    primary = true,
                    enabled = !event.registrationUrl.isNullOrBlank(),
                    onClick = { event.registrationUrl?.let(onOpenLink) }
                )
                CompactActionButton(
                    text = if (detailsExpanded) "Hide details" else "Details",
                    onClick = { detailsExpanded = !detailsExpanded }
                )
                CompactActionButton(text = "Calendar", onClick = onAddToCalendar)
                CompactActionButton(text = "Edit", onClick = onEdit)
                CompactActionButton(
                    text = "Delete",
                    foreground = TrackerColors.Danger,
                    onClick = {
                        Toast.makeText(context, "Event removed.", Toast.LENGTH_SHORT).show()
                        onDelete()
                    }
                )
            }

            if (detailsExpanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 5.dp)
                        .border(BorderStroke(0.5.dp, TrackerColors.Border), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = event.notes?.takeIf { it.isNotBlank() } ?: "No additional notes.",
                        fontSize = 11.sp,
                        color = TrackerColors.TextSecondary
                    )
                    event.registrationUrl?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            text = it,
                            fontSize = 10.sp,
                            color = TrackerColors.Primary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "Reminder status: " + (event.reminders.takeIf { it.isNotEmpty() }
                            ?.joinToString(" · ") { reminder ->
                                "${formatOffset(reminder.offsetMinutes)} ${if (reminder.isFired != 0) "Fired" else "Scheduled"}"
                            } ?: "None"),
                        fontSize = 10.sp,
                        color = TrackerColors.TextMuted
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactActionButton(
    text: String,
    onClick: () -> Unit,
    primary: Boolean = false,
    enabled: Boolean = true,
    foreground: Color? = null
) {
    val shape = RoundedCornerShape(999.dp)
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = shape,
        color = if (primary) TrackerColors.Primary else TrackerColors.Surface,
        border = if (primary) null else BorderStroke(1.dp, TrackerColors.Border),
        shadowElevation = if (primary) 2.dp else 0.dp
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (primary) Color.White else foreground ?: TrackerColors.TextSecondary
        )
    }
}

@Composable
private fun PillBadge(text: String, background: Color, foreground: Color) {
    Surface(color = background, shape = CircleShape) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            fontSize = 9.sp,
            fontWeight = FontWeight.SemiBold,
            color = foreground,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyDashboardCard(title: String, body: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = TrackerColors.Surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, TrackerColors.Border),
        shadowElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TrackerColors.TextPrimary)
            Text(body, fontSize = 12.sp, color = TrackerColors.TextSecondary)
        }
    }
}

private fun eventCategory(event: EventRecord): String {
    val searchable = "${event.title} ${event.platformName.orEmpty()} ${event.rawSourceText.orEmpty()}"
        .lowercase()
    return when {
        "hackathon" in searchable || "hack " in searchable -> "Hackathons"
        "workshop" in searchable || "webinar" in searchable || "seminar" in searchable -> "Workshops"
        else -> "Tech"
    }
}

private fun isUrgent(startTimeUtc: String, nowMillis: Long): Boolean {
    val startMillis = parseEventTimeMillis(startTimeUtc) ?: return false
    val remainingMillis = startMillis - nowMillis
    return remainingMillis in 0..24 * 60 * 60 * 1000L
}

private fun formatDetailedCountdown(startTimeUtc: String, nowMillis: Long): String {
    val startMillis = parseEventTimeMillis(startTimeUtc) ?: return "--:--:--"
    val totalSeconds = ((startMillis - nowMillis).coerceAtLeast(0L)) / 1000L
    val days = totalSeconds / 86_400L
    val hours = (totalSeconds % 86_400L) / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (days > 0) {
        "%dd %02d:%02d:%02d".format(days, hours, minutes, seconds)
    } else {
        "%02d:%02d:%02d".format(hours, minutes, seconds)
    }
}

private fun formatOffset(minutes: Int): String {
    return if (minutes >= 60) "${minutes / 60}h" else "${minutes}m"
}

private fun openRegistrationLink(context: Context, url: String) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No app is available to open this link.", Toast.LENGTH_LONG).show()
    }
}

private fun addEventToCalendar(context: Context, event: EventRecord) {
    val startMillis = parseEventTimeMillis(event.startTimeUtc)
    if (startMillis == null) {
        Toast.makeText(context, "This event has an invalid start time.", Toast.LENGTH_LONG).show()
        return
    }

    val suppliedEnd = parseEventTimeMillis(event.endTimeUtc)
    val endMillis = suppliedEnd?.takeIf { it > startMillis }
        ?: startMillis + Duration.ofHours(1).toMillis()
    val description = listOfNotNull(
        event.notes?.takeIf { it.isNotBlank() },
        event.registrationUrl?.let { "Registration link: $it" }
    ).joinToString("\n")
    val insertIntent = Intent(Intent.ACTION_INSERT)
        .setData(CalendarContract.Events.CONTENT_URI)
        .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, startMillis)
        .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMillis)
        .putExtra(CalendarContract.Events.TITLE, event.title)
        .putExtra(CalendarContract.Events.DESCRIPTION, description)
        .putExtra(CalendarContract.Events.EVENT_LOCATION, event.platformName.orEmpty())
        .putExtra(CalendarContract.Events.EVENT_TIMEZONE, event.originalTz)

    try {
        context.startActivity(Intent.createChooser(insertIntent, "Add to calendar"))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No calendar app is available on this device.", Toast.LENGTH_LONG).show()
    }
}

private fun parseEventTimeMillis(value: String?): Long? {
    if (value.isNullOrBlank()) return null
    return try {
        Instant.parse(value).toEpochMilli()
    } catch (_: DateTimeParseException) {
        null
    }
}

private fun formatLocalStartTime(startTimeUtc: String, tzId: String): String = runCatching {
    val zone = runCatching { ZoneId.of(tzId) }.getOrElse { ZoneId.of("Asia/Kolkata") }
    val instant = Instant.parse(startTimeUtc)
    val localStart = instant.atZone(zone)
    val dateLabel = if (localStart.toLocalDate() == LocalDate.now(zone)) {
        "Today"
    } else {
        DateTimeFormatter.ofPattern("EEE, d MMM").format(localStart)
    }
    val timeLabel = DateTimeFormatter.ofPattern("h:mm a").format(localStart)
    val zoneLabel = if (zone.id == "Asia/Kolkata") "IST" else zone.id
    "$dateLabel at $timeLabel $zoneLabel"
}.getOrElse { startTimeUtc }

private fun formatCountdown(startTimeUtc: String): String = runCatching {
    val start = Instant.parse(startTimeUtc)
    val diff = Duration.between(Instant.now(), start)
    when {
        diff.isNegative -> "Started"
        diff.toDays() >= 1 -> "in ${diff.toDays()}d ${diff.toHours() % 24}h"
        diff.toHours() >= 1 -> "in ${diff.toHours()}h ${diff.toMinutes() % 60}m"
        else -> "in ${maxOf(1, diff.toMinutes())}m"
    }
}.getOrElse { "Upcoming" }

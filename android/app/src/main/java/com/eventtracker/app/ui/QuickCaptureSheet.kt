package com.eventtracker.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.eventtracker.app.data.EventDraft
import com.eventtracker.app.network.ExtractApiClient
import com.eventtracker.app.ui.theme.TrackerColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickCaptureSheet(
    apiClient: ExtractApiClient,
    onDismiss: () -> Unit,
    onSaveEvent: (EventDraft) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()

    var rawInput by remember { mutableStateOf("") }
    var isExtracting by remember { mutableStateOf(false) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    var showDraftFields by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var platform by remember { mutableStateOf("") }
    var startUtc by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var rawSourceText by remember { mutableStateOf<String?>(null) }
    var confidenceNotes by remember { mutableStateOf<List<String>>(emptyList()) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = TrackerColors.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "Quick capture",
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                color = TrackerColors.TextPrimary
            )
            Text(
                text = "Paste a registration URL or confirmation email. You can also enter details manually offline.",
                fontSize = 13.sp,
                color = TrackerColors.TextSecondary
            )

            OutlinedTextField(
                value = rawInput,
                onValueChange = { rawInput = it },
                label = { Text("Registration link or confirmation text") },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = {
                        if (rawInput.isBlank()) {
                            errorMsg = "Paste a link or message first."
                            return@Button
                        }
                        isExtracting = true
                        errorMsg = null
                        scope.launch {
                            apiClient.extract(rawInput.trim())
                                .onSuccess { draft ->
                                    title = draft.title
                                    platform = draft.platformName
                                    startUtc = draft.startTimeUtc
                                    url = draft.registrationUrl
                                    notes = draft.notes
                                    rawSourceText = draft.rawSourceText
                                    confidenceNotes = draft.confidenceNotes
                                    showDraftFields = true
                                }
                                .onFailure { err ->
                                    errorMsg = "Auto-extract unavailable (${err.message ?: "offline"}). Enter details manually below."
                                    rawSourceText = rawInput.trim()
                                    showDraftFields = true
                                }
                            isExtracting = false
                        }
                    },
                    enabled = !isExtracting,
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = TrackerColors.Primary)
                ) {
                    if (isExtracting) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.height(18.dp)
                        )
                    } else {
                        Text("Extract event")
                    }
                }

                OutlinedButton(
                    onClick = { showDraftFields = true },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, TrackerColors.Border)
                ) {
                    Text("Enter manually", color = TrackerColors.TextPrimary)
                }
            }

            errorMsg?.let { msg ->
                Surface(
                    color = TrackerColors.WarningSoft,
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        text = msg,
                        fontSize = 12.sp,
                        color = TrackerColors.Warning,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            if (showDraftFields) {
                Surface(
                    color = TrackerColors.Background,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, TrackerColors.Border)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Confirm draft",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TrackerColors.TextPrimary
                        )

                        confidenceNotes.forEach { note ->
                            Text(
                                text = "• $note",
                                fontSize = 12.sp,
                                color = TrackerColors.TextSecondary
                            )
                        }

                        OutlinedTextField(
                            value = title,
                            onValueChange = { title = it },
                            label = { Text("Event title") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = platform,
                            onValueChange = { platform = it },
                            label = { Text("Platform (Unstop, Devfolio, Zoom…)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = startUtc,
                            onValueChange = { startUtc = it },
                            label = { Text("Start time (ISO-8601 UTC, e.g. 2027-01-15T13:00:00Z)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            label = { Text("Registration link") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = notes,
                            onValueChange = { notes = it },
                            label = { Text("Notes (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(4.dp))

                        Button(
                            onClick = {
                                if (title.isBlank() || startUtc.isBlank()) {
                                    errorMsg = "Title and UTC start time are required."
                                    return@Button
                                }
                                onSaveEvent(
                                    EventDraft(
                                        title = title.trim(),
                                        platformName = platform.trim(),
                                        registrationUrl = url.trim(),
                                        startTimeUtc = startUtc.trim(),
                                        originalTz = "Asia/Kolkata",
                                        rawSourceText = rawSourceText,
                                        notes = notes.trim()
                                    )
                                )
                            },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = TrackerColors.Primary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Save event & schedule alarms")
                        }
                    }
                }
            }
        }
    }
}

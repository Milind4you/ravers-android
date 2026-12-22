package com.ravers.app.features.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalProfile
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvEyebrow
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.RvPickerField
import com.ravers.app.core.components.RvDatePickerDialog
import com.ravers.app.core.components.RvTimePickerDialog
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.UserProfile
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

private const val MAX_DETAILS = 1000

/** Tomorrow at 22:00 in the device's time zone: a sensible default that can be saved as it is. */
private fun defaultRaveDate(): Instant {
    val zone = ZoneId.systemDefault()
    val tomorrow = LocalDate.now(zone).plusDays(1).atTime(LocalTime.of(22, 0)).atZone(zone)
    return Instant.fromEpochMilliseconds(tomorrow.toInstant().toEpochMilli())
}

/** Why Save is disabled, in the order the form reads. Empty when the rave can be saved. */
private fun publishProblems(name: String, venue: String, date: Instant, details: String): List<String> = buildList {
    val n = name.trim().length
    val v = venue.trim().length
    if (n < 2) add("Add a rave name (at least 2 characters).")
    if (n > 80) add("Shorten the rave name to 80 characters or fewer.")
    if (v < 2) add("Add the venue (at least 2 characters).")
    if (v > 120) add("Shorten the venue to 120 characters or fewer.")
    if (date <= Clock.System.now()) add("Pick a date and time in the future.")
    if (details.trim().length > MAX_DETAILS) add("Keep the details to 1,000 characters or fewer.")
}

@Composable
fun HostRaveView() {
    val model = LocalProfile.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    // Writes run in the session scope so a rotation or leaving the screen can't cancel them mid-request.
    val writeScope = LocalSession.current.scope

    LaunchedEffect(Unit) { if (model.profile == null) model.load() }

    Column(Modifier.fillMaxSize().background(Rv.Background).imePadding()) {
        RvTopBar(onBack = { nav.pop() }, title = "Host a rave")
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            val profile = model.profile
            when {
                profile != null -> HostRaveForm(profile, model, onDone = { nav.pop() })
                model.loadError != null && !model.isLoading -> RvErrorState(
                    model.loadError ?: "",
                    onRetry = { scope.launch { model.load(forceRefresh = true) } },
                    title = "Profile didn't load",
                )
                else -> Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.l),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                ) {
                    Skeleton(Modifier.fillMaxWidth(0.8f).height(32.dp))
                    Skeleton(Modifier.fillMaxWidth(0.6f).height(14.dp))
                    repeat(4) { Skeleton(Modifier.fillMaxWidth().height(52.dp), RvRadius.shapeControl) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HostRaveForm(profile: UserProfile, model: ProfileViewModel, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    // Writes run in the session scope so a rotation or leaving the screen can't cancel them mid-request.
    val writeScope = LocalSession.current.scope
    val haptics = rememberHaptics()
    // Seeded once from the loaded profile; a past or missing date becomes tomorrow 22:00.
    var name by remember { mutableStateOf(profile.hostedRaveName) }
    var venue by remember { mutableStateOf(profile.hostedRaveVenue) }
    var date by remember {
        mutableStateOf(profile.hostedRaveDate.takeIf { profile.hostedRaveName.isNotBlank() && it > Clock.System.now() } ?: defaultRaveDate())
    }
    var details by remember { mutableStateOf(profile.hostedRaveDetails) }
    var publishing by remember { mutableStateOf(false) }
    var unpublishing by remember { mutableStateOf(false) }
    var confirmUnpublish by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }

    val problems = publishProblems(name, venue, date, details)
    val busy = publishing || unpublishing || model.isSaving
    val isLive = profile.isHostingRave

    fun publish() {
        if (problems.isNotEmpty() || busy) return
        publishing = true // set before launching: double-tap safe
        val updated = profile.copy(
            isHostingRave = true,
            hostedRaveName = name.trim(),
            hostedRaveVenue = venue.trim(),
            hostedRaveDate = date,
            hostedRaveDetails = details.trim(),
        )
        writeScope.launch {
            try {
                if (model.saveHostedRave(updated)) {
                    haptics.confirm()
                    onDone()
                } else {
                    haptics.reject()
                    saveError = model.errorMessage ?: "Please check your connection and try again."
                    model.errorMessage = null
                }
            } finally {
                publishing = false
            }
        }
    }

    fun unpublish() {
        if (busy) return
        unpublishing = true
        writeScope.launch {
            try {
                // Use the server copy (not unsaved edits) so only the flag changes.
                if (model.saveHostedRave(profile.copy(isHostingRave = false))) {
                    confirmUnpublish = false
                    haptics.confirm()
                    onDone()
                } else {
                    confirmUnpublish = false
                    haptics.reject()
                    saveError = model.errorMessage ?: "Please check your connection and try again."
                    model.errorMessage = null
                }
            } finally {
                unpublishing = false
            }
        }
    }

    Column(
        Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = RvSpace.gutter)
            .padding(top = RvSpace.s, bottom = RvSpace.xxl)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(RvSpace.xl),
    ) {
        // Nobody else can see a hosted rave yet, so the screen says so before and after saving.
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            if (isLive) {
                RvEyebrow("Only you can see this", dot = true)
                Spacer(Modifier.height(RvSpace.xs))
            }
            Text(
                if (isLive) "Your Rave Is Saved" else "Plan Your Own Rave",
                style = RvType.displayM,
                color = Rv.Text,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                if (isLive) "It shows in your own Party tab. Other ravers can't find it or book it yet."
                else "Save your party here and it shows in your own Party tab. Other ravers can't find it or book it yet.",
                style = RvType.label,
                color = Rv.TextMuted,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
            LabeledField("Rave name", name, "e.g. Midnight Frequency", { name = it },
                capitalization = KeyboardCapitalization.Words, enabled = !busy)
            LabeledField("Venue", venue, "Venue and neighbourhood", { venue = it },
                capitalization = KeyboardCapitalization.Words, enabled = !busy)
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                RvPickerField(
                    Fmt.dateBadge(date),
                    onClick = { pickingDate = true },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Date, ${Fmt.date(date)}. Change date" },
                    label = "Date",
                    symbol = "rv.date",
                    enabled = !busy,
                )
                RvPickerField(
                    Fmt.time(date),
                    onClick = { pickingTime = true },
                    modifier = Modifier.weight(1f).semantics { contentDescription = "Start time, ${Fmt.time(date)}. Change time" },
                    label = "Start time",
                    symbol = "rv.time",
                    enabled = !busy,
                )
            }
            LabeledField(
                "About the rave", details, "Tell ravers what to expect", { details = it },
                singleLine = false, enabled = !busy,
                hint = "${details.trim().length} of 1,000",
                error = if (details.trim().length > MAX_DETAILS) "${details.trim().length} of 1,000. Trim it down to save." else null,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            RvButton(
                if (isLive) "Save changes" else "Save rave",
                onClick = { publish() },
                enabled = problems.isEmpty() && !busy,
                loading = publishing,
                loadingTitle = "Saving…",
                // Explains a disabled Save instead of leaving it silently greyed out.
                disabledReason = if (!busy && problems.isNotEmpty()) problems.first() else null,
            )
            // Any further reasons, so every missing piece is listed (the first sits under the button). Drawn like the
            // button's own reason line (Info 14 + Caption Muted, 8 apart) so the list reads as one column. The -4dp
            // offset turns the column's 12dp gap into 8, so these sit under the first reason like each other.
            if (problems.size > 1) {
                Column(
                    Modifier.fillMaxWidth().offset(y = -RvSpace.xs).semantics { liveRegion = LiveRegionMode.Polite },
                    verticalArrangement = Arrangement.spacedBy(RvSpace.s),
                ) {
                    problems.drop(1).forEach { problem ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(RvIcons.Info, null, tint = Rv.TextMuted, modifier = Modifier.size(14.dp))
                            Text(problem, style = RvType.caption, color = Rv.TextMuted)
                        }
                    }
                }
            }
            if (isLive) {
                RvButton(
                    "Remove rave",
                    onClick = { confirmUnpublish = true },
                    variant = RvButtonVariant.Destructive,
                    enabled = !busy,
                    modifier = Modifier.padding(top = RvSpace.s),
                )
            }
        }
    }

    if (confirmUnpublish) {
        RvConfirmDialog(
            title = "Remove rave?",
            message = "\"${profile.hostedRaveName}\" will leave your Party tab. Your details stay here, so you can save it again later.",
            confirmTitle = "Remove",
            onConfirm = { unpublish() },
            onDismiss = { if (!unpublishing) confirmUnpublish = false },
            loading = unpublishing,
        )
    }

    val zone = ZoneId.systemDefault()
    val local = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(date.toEpochMilliseconds()), zone)
    if (pickingDate) {
        RvDatePickerDialog(
            initial = local.toLocalDate(),
            onDismiss = { pickingDate = false },
            onConfirm = { day ->
                date = Instant.fromEpochMilliseconds(day.atTime(local.toLocalTime()).atZone(zone).toInstant().toEpochMilli())
                pickingDate = false
            },
            title = "Pick a date",
            minDate = LocalDate.now(zone),
        )
    }
    if (pickingTime) {
        RvTimePickerDialog(
            hour = local.hour,
            minute = local.minute,
            onDismiss = { pickingTime = false },
            onConfirm = { h, m ->
                date = Instant.fromEpochMilliseconds(local.withHour(h).withMinute(m).atZone(zone).toInstant().toEpochMilli())
                pickingTime = false
            },
            title = "Start time",
        )
    }
    RvAlert("Couldn't update your rave", saveError) { saveError = null }
}

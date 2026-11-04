package com.ravers.app.features.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalSession
import com.ravers.app.app.LocalProfile
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvCard
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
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
import java.time.ZoneOffset

private const val MAX_DETAILS = 1000

/** Tomorrow at 22:00 in the device's time zone: a sensible, publishable default. */
private fun defaultRaveDate(): Instant {
    val zone = ZoneId.systemDefault()
    val tomorrow = LocalDate.now(zone).plusDays(1).atTime(LocalTime.of(22, 0)).atZone(zone)
    return Instant.fromEpochMilliseconds(tomorrow.toInstant().toEpochMilli())
}

/** Why PUBLISH is disabled, in the order the form reads. Empty when the draft can be published. */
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
                    Skeleton(Modifier.fillMaxWidth().height(120.dp), RvRadius.shapeM)
                    repeat(3) { Skeleton(Modifier.fillMaxWidth().height(52.dp)) }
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
        RvCard(Modifier.fillMaxWidth()) {
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
                if (isLive) Box(Modifier.size(6.dp).clip(CircleShape).background(Rv.Red))
                Eyebrow(if (isLive) "LIVE IN PARTY" else "NEW RAVE", color = Rv.Red)
            }
            Text(
                if (isLive) "YOUR RAVE IS LIVE" else "BRING YOUR CROWD TOGETHER",
                style = RvType.displayS,
                color = Rv.Text,
                modifier = Modifier.padding(top = RvSpace.s),
            )
            Text(
                if (isLive) "Update the details and publish again, or unpublish to take it down."
                else "Publish your party for ravers to discover in the Party tab.",
                style = RvType.bodyS,
                color = Rv.TextMuted,
                modifier = Modifier.padding(top = RvSpace.xs),
            )
        }

        LabeledField("RAVE NAME", name, "e.g. Midnight Frequency", { name = it },
            capitalization = KeyboardCapitalization.Words, enabled = !busy)
        LabeledField("VENUE", venue, "Venue and neighbourhood", { venue = it },
            icon = RvIcons.of("mappin"), capitalization = KeyboardCapitalization.Words, enabled = !busy)

        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Eyebrow("DATE AND TIME", color = Rv.TextMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                PickerChip("calendar", Fmt.dateBadge(date), "Change date, ${Fmt.date(date)}", Modifier.weight(1f), !busy) { pickingDate = true }
                PickerChip("clock", Fmt.pattern(date, "HH:mm"), "Change time, ${Fmt.time(date)}", Modifier.weight(1f), !busy) { pickingTime = true }
            }
        }

        LabeledField(
            "ABOUT THE RAVE", details, "Tell ravers what to expect", { details = it },
            singleLine = false, enabled = !busy,
            hint = "${details.trim().length} / 1,000",
            error = if (details.trim().length > MAX_DETAILS) "${details.trim().length} / 1,000. Trim it down to publish." else null,
        )

        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
            RvButton(
                if (isLive) "PUBLISH CHANGES" else "PUBLISH RAVE",
                onClick = { publish() },
                enabled = problems.isEmpty() && !busy,
                loading = publishing,
                leadingSymbol = "megaphone",
            )
            // Explains a disabled PUBLISH instead of leaving it silently greyed out.
            Column(
                Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
                verticalArrangement = Arrangement.spacedBy(RvSpace.xs),
            ) {
                if (problems.isNotEmpty()) {
                    Eyebrow("TO PUBLISH", color = Rv.TextDim)
                    problems.forEach { problem ->
                        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.Top) {
                            Box(Modifier.padding(top = 7.dp).size(width = 8.dp, height = 2.dp).background(Rv.Red))
                            Text(problem, style = RvType.bodyS, color = Rv.TextMuted)
                        }
                    }
                }
            }
            if (isLive) {
                RvButton(
                    "UNPUBLISH",
                    onClick = { confirmUnpublish = true },
                    variant = RvButtonVariant.Destructive,
                    enabled = !busy,
                    height = 52.dp,
                    modifier = Modifier.padding(top = RvSpace.s),
                )
            }
        }
    }

    if (confirmUnpublish) {
        RvConfirmDialog(
            title = "Unpublish rave?",
            message = "\"${profile.hostedRaveName}\" will disappear from the Party tab straight away. Your details stay here so you can publish again later.",
            confirmTitle = "UNPUBLISH",
            onConfirm = { unpublish() },
            onDismiss = { if (!unpublishing) confirmUnpublish = false },
            loading = unpublishing,
        )
    }

    val zone = ZoneId.systemDefault()
    val local = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(date.toEpochMilliseconds()), zone)
    if (pickingDate) {
        val todayUtc = LocalDate.now(zone).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(
            initialSelectedDateMillis = local.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= todayUtc
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextAction("OK", onClick = {
                    state.selectedDateMillis?.let { millis ->
                        val day = java.time.Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        date = Instant.fromEpochMilliseconds(day.atTime(local.toLocalTime()).atZone(zone).toInstant().toEpochMilli())
                    }
                    pickingDate = false
                }, modifier = Modifier.padding(end = RvSpace.s))
            },
            dismissButton = { TextAction("Cancel", onClick = { pickingDate = false }, color = Rv.TextMuted) },
        ) { DatePicker(state) }
    }
    if (pickingTime) {
        val state = rememberTimePickerState(local.hour, local.minute, is24Hour = true)
        Dialog(onDismissRequest = { pickingTime = false }) {
            Column(
                Modifier.clip(RvRadius.shapeL).background(Rv.Surface).border(1.dp, Rv.Border, RvRadius.shapeL).padding(RvSpace.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Eyebrow("START TIME", color = Rv.TextMuted, modifier = Modifier.fillMaxWidth().padding(bottom = RvSpace.l))
                TimePicker(state)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextAction("Cancel", onClick = { pickingTime = false }, color = Rv.TextMuted)
                    TextAction("OK", onClick = {
                        date = Instant.fromEpochMilliseconds(
                            local.withHour(state.hour).withMinute(state.minute).atZone(zone).toInstant().toEpochMilli(),
                        )
                        pickingTime = false
                    })
                }
            }
        }
    }
    RvAlert("Couldn't update your rave", saveError) { saveError = null }
}

@Composable
private fun PickerChip(symbol: String, text: String, label: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    Row(
        modifier
            .heightIn(min = 52.dp)
            .clip(RvRadius.shapeS)
            .background(Rv.Surface0)
            .border(1.dp, Rv.Border, RvRadius.shapeS)
            .semantics(mergeDescendants = true) { contentDescription = label }
            .pressable(enabled = enabled, pressedScale = 0.98f, onClick = onClick)
            .padding(horizontal = RvSpace.l),
        horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(RvIcons.of(symbol), null, tint = Rv.Red, modifier = Modifier.size(18.dp))
        Text(text, style = RvType.price, color = Rv.Text)
    }
}

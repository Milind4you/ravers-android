package com.ravers.app.core.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle as JTextStyle
import java.util.Locale

/*
 * Date and time pickers (2a), pure Compose. They replace typed "YYYY-MM-DD HH:MM" fields.
 * Use them inline, or in a dialog via RvDatePickerDialog / RvTimePickerDialog.
 */

/**
 * Month calendar: Surface 2, radius 24, 18 padding (no container when [container] is false, e.g.
 * inside a dialog). Month Body 600 + 40 prev/next (48 touch); weekday Caption Dim (Sunday first);
 * days 36 tall, full radius, Label tabular; today ringed 1dp Bone; chosen Bone fill Ink 600;
 * days before [minDate] / after [maxDate] Dim and disabled.
 */
@Composable
fun RvDatePicker(
    selected: LocalDate?,
    onSelect: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    minDate: LocalDate? = null,
    maxDate: LocalDate? = null,
    container: Boolean = true,
) {
    val today = remember { LocalDate.now() }
    var monthText by rememberSaveable { mutableStateOf(YearMonth.from(selected ?: today).toString()) }
    val month = YearMonth.parse(monthText)
    val monthTitle = month.format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH))
    val canPrev = minDate == null || month.isAfter(YearMonth.from(minDate))
    val canNext = maxDate == null || month.isBefore(YearMonth.from(maxDate))

    Column(
        modifier
            .fillMaxWidth()
            .then(if (container) Modifier.clip(RvRadius.shapeDialog).background(Rv.Surface).padding(18.dp) else Modifier),
        verticalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(monthTitle, style = RvType.bodyStrong, color = Rv.Text, modifier = Modifier.weight(1f).semantics { heading() })
            CircleIconButton("rv.back", size = 40.dp, iconSize = 20.dp, background = Color.Transparent, bordered = false, contentDescription = "Previous month", enabled = canPrev) {
                monthText = month.minusMonths(1).toString()
            }
            CircleIconButton("rv.chevron.right", size = 40.dp, iconSize = 20.dp, background = Color.Transparent, bordered = false, contentDescription = "Next month", enabled = canNext) {
                monthText = month.plusMonths(1).toString()
            }
        }
        val week = listOf(DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY)
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
            week.forEach { d ->
                Text(d.getDisplayName(JTextStyle.NARROW, Locale.ENGLISH), style = RvType.caption, color = Rv.TextDim, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            }
        }
        val lead = month.atDay(1).dayOfWeek.value % 7 // Sunday = 0
        val days = month.lengthOfMonth()
        val cells = lead + days
        val rows = (cells + 6) / 7
        val fullFmt = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.ENGLISH)
        for (r in 0 until rows) {
            Row(Modifier.fillMaxWidth()) {
                for (c in 0 until 7) {
                    val index = r * 7 + c
                    val day = index - lead + 1
                    Box(Modifier.weight(1f).height(RvSpace.touch), contentAlignment = Alignment.Center) {
                        if (day in 1..days) {
                            val date = month.atDay(day)
                            val chosen = date == selected
                            val isToday = date == today
                            val allowed = (minDate == null || !date.isBefore(minDate)) && (maxDate == null || !date.isAfter(maxDate))
                            Box(
                                Modifier
                                    .size(RvSpace.touch)
                                    .semantics {
                                        contentDescription = date.format(fullFmt) + if (isToday) ", today" else ""
                                        this.selected = chosen
                                        if (!allowed) disabled()
                                    }
                                    .pressable(enabled = allowed, role = Role.RadioButton, pressedScale = 0.94f, focusShape = CircleShape) { onSelect(date) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(if (chosen) Rv.Bone else Color.Transparent)
                                        .then(if (isToday && !chosen) Modifier.border(1.dp, Rv.Bone, CircleShape) else Modifier),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "$day",
                                        style = (if (chosen) RvType.labelStrong else RvType.label).copy(fontFeatureSettings = "tnum"),
                                        color = when {
                                            chosen -> Rv.Ink
                                            !allowed -> Rv.TextDim
                                            else -> Rv.Text
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Time picker: hour and minute boxes 72×64 (radius 14; active Surface 3 + 2dp Bone ring, other
 * Surface 2) with 30sp tabular numbers, and an AM/PM column of 52×32 cells (selected Bone fill,
 * Ink). Tap a box to make it active, then use − / + (or drag the box up/down) to change it.
 * TalkBack gets increase/decrease actions on each box. [hour] is 0–23.
 */
@Composable
fun RvTimePicker(
    hour: Int,
    minute: Int,
    onChange: (hour: Int, minute: Int) -> Unit,
    modifier: Modifier = Modifier,
    minuteStep: Int = 5,
) {
    var active by rememberSaveable { mutableStateOf(0) } // 0 hour, 1 minute
    val pm = hour >= 12
    val h12 = (hour % 12).let { if (it == 0) 12 else it }
    fun stepHour(d: Int) = onChange((hour + d + 24) % 24, minute)
    fun stepMinute(d: Int) {
        val m = ((minute / minuteStep) * minuteStep + d * minuteStep + 60) % 60
        onChange(hour, m)
    }
    fun step(d: Int) = if (active == 0) stepHour(d) else stepMinute(d)

    Column(modifier, verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            TimeBox("%02d".format(h12), "Hour, $h12", active == 0, onActivate = { active = 0 }, onStep = { stepHour(it) })
            Text(":", style = RvType.displayM.copy(fontFamily = RvType.body.fontFamily, fontWeight = FontWeight.Normal), color = Rv.TextMuted, modifier = Modifier.clearAndSetSemantics { })
            TimeBox("%02d".format(minute), "Minutes, $minute", active == 1, onActivate = { active = 1 }, onStep = { stepMinute(it) })
            Spacer(Modifier.width(RvSpace.xs))
            Column(Modifier.clip(RvRadius.shapeThumb).border(1.dp, Rv.Hairline10, RvRadius.shapeThumb)) {
                listOf(false, true).forEach { isPm ->
                    val sel = isPm == pm
                    Box(
                        Modifier
                            .size(width = 52.dp, height = 32.dp)
                            .background(if (sel) Rv.Bone else Rv.Surface)
                            .semantics { selected = sel }
                            .pressable(role = Role.RadioButton, pressedScale = 1f, focusShape = null) {
                                if (!sel) onChange((hour + 12) % 24, minute)
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (isPm) "PM" else "AM", style = if (sel) RvType.labelStrong else RvType.label, color = if (sel) Rv.Ink else Rv.TextMuted)
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.CenterVertically) {
            CircleIconButton("rv.remove", contentDescription = if (active == 0) "Earlier hour" else "Fewer minutes") { step(-1) }
            CircleIconButton("rv.add", contentDescription = if (active == 0) "Later hour" else "More minutes") { step(1) }
            Text(if (active == 0) "Changing the hour" else "Changing minutes", style = RvType.caption, color = Rv.TextDim)
        }
    }
}

@Composable
private fun TimeBox(text: String, spoken: String, active: Boolean, onActivate: () -> Unit, onStep: (Int) -> Unit) {
    var drag by remember { mutableFloatStateOf(0f) }
    val shape = RvRadius.shapeCompact
    Box(
        Modifier
            .size(width = 72.dp, height = 64.dp)
            .clip(shape)
            .background(if (active) Rv.Surface3 else Rv.Surface)
            .then(if (active) Modifier.border(2.dp, Rv.Bone, shape) else Modifier)
            .semantics {
                contentDescription = spoken
                selected = active
                stateDescription = if (active) "Selected" else ""
                customActions = listOf(
                    CustomAccessibilityAction("Increase") { onStep(1); true },
                    CustomAccessibilityAction("Decrease") { onStep(-1); true },
                )
            }
            .draggable(
                rememberDraggableState { dy ->
                    drag += dy
                    val stepPx = 24f
                    while (drag <= -stepPx) { drag += stepPx; onStep(1) }
                    while (drag >= stepPx) { drag -= stepPx; onStep(-1) }
                },
                Orientation.Vertical,
                onDragStarted = { onActivate() },
                onDragStopped = { drag = 0f },
            )
            .pressable(role = Role.Button, pressedScale = 0.97f, focusShape = shape, onClick = onActivate),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = RvType.body.copy(fontSize = 30.sp, lineHeight = 32.sp, fontFeatureSettings = "tnum"), color = Rv.Text)
    }
}

/** [RvDatePicker] in an [RvDialog] with Cancel / Done. */
@Composable
fun RvDatePickerDialog(
    initial: LocalDate?,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
    title: String = "Pick a date",
    minDate: LocalDate? = null,
    maxDate: LocalDate? = null,
) {
    var picked by remember { mutableStateOf(initial) }
    RvDialog(
        title = title,
        message = null,
        onDismiss = onDismiss,
        actions = {
            RvButton("Cancel", onDismiss, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, fillWidth = false)
            RvButton(
                "Done", { picked?.let(onConfirm) }, variant = RvButtonVariant.Secondary, size = RvButtonSize.Small,
                enabled = picked != null, fillWidth = false,
            )
        },
    ) {
        RvDatePicker(picked, { picked = it }, minDate = minDate, maxDate = maxDate, container = false)
    }
}

/** [RvTimePicker] in an [RvDialog] with Cancel / Done. [hour] is 0–23. */
@Composable
fun RvTimePickerDialog(
    hour: Int,
    minute: Int,
    onDismiss: () -> Unit,
    onConfirm: (hour: Int, minute: Int) -> Unit,
    title: String = "Pick a time",
    minuteStep: Int = 5,
) {
    var h by remember { mutableStateOf(hour) }
    var m by remember { mutableStateOf(minute) }
    RvDialog(
        title = title,
        message = null,
        onDismiss = onDismiss,
        actions = {
            RvButton("Cancel", onDismiss, variant = RvButtonVariant.Ghost, size = RvButtonSize.Small, fillWidth = false)
            RvButton("Done", { onConfirm(h, m) }, variant = RvButtonVariant.Secondary, size = RvButtonSize.Small, fillWidth = false)
        },
    ) {
        RvTimePicker(h, m, { nh, nm -> h = nh; m = nm }, Modifier.heightIn(min = 64.dp).padding(top = RvSpace.xs), minuteStep = minuteStep)
    }
}

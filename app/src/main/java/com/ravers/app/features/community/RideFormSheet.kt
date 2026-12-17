package com.ravers.app.features.community

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvBottomSheet
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvDatePickerDialog
import com.ravers.app.core.components.RvIconButton
import com.ravers.app.core.components.RvInlineError
import com.ravers.app.core.components.RvPickerField
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvTimePickerDialog
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.model.RideKind
import com.ravers.app.core.model.RideMode
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.core.util.Fmt
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import java.time.Instant as JInstant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

private const val COST_MAX = 50_000

private val Zone: ZoneId get() = ZoneId.systemDefault()

private fun Instant.local(): LocalDateTime =
    JInstant.ofEpochMilli(toEpochMilliseconds()).atZone(Zone).toLocalDateTime()

private fun LocalDateTime.instant(): Instant =
    Instant.fromEpochMilliseconds(atZone(Zone).toInstant().toEpochMilli())

private val RideMode.label: String
    get() = when (this) {
        RideMode.Car -> "Car"
        RideMode.Bike -> "Bike"
        RideMode.Cab -> "Cab"
        RideMode.Train -> "Train"
        RideMode.Bus -> "Bus"
        RideMode.Flight -> "Flight"
    }

internal val RideMode.displayName: String get() = label

/**
 * Offer a ride (carpool) or post a trip (travel) for one party. The departure starts two hours before the
 * party and has to fall between one hour ago and the end of the party. [onSubmit] starts the request and calls
 * `done(ok)` once the server has answered; the sheet keeps what was typed when it did not work.
 */
@Composable
fun RideFormSheet(
    kind: RideKind,
    partyName: String,
    partyStart: Instant,
    partyEnd: Instant,
    error: String?,
    onDismiss: () -> Unit,
    onSubmit: (
        mode: RideMode, from: String, departAt: Instant, seats: Int, costShare: Int, note: String,
        done: (Boolean) -> Unit,
    ) -> Unit,
) {
    val carpool = kind == RideKind.Carpool
    val modes = remember(kind) { RideMode.entries.filter { it.kind == kind } }
    val opened = remember { Clock.System.now() }

    var modeWire by rememberSaveable { mutableStateOf(modes.first().wire) }
    val mode = modes.firstOrNull { it.wire == modeWire } ?: modes.first()
    var from by rememberSaveable { mutableStateOf("") }
    var departMillis by rememberSaveable { mutableStateOf(defaultDeparture(partyStart, partyEnd, opened).toEpochMilliseconds()) }
    var seats by rememberSaveable { mutableStateOf(if (carpool) 3 else 2) }
    var cost by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pickDate by remember { mutableStateOf(false) }
    var pickTime by remember { mutableStateOf(false) }
    var timeError by remember { mutableStateOf<String?>(null) }

    val depart = Instant.fromEpochMilliseconds(departMillis)
    val local = depart.local()
    val fromLength = from.trim().length
    val noteLength = note.trim().length
    val costValue = if (cost.isEmpty()) 0 else cost.toIntOrNull() ?: Int.MAX_VALUE
    val costOver = costValue > COST_MAX
    val inRange = departureAllowed(depart, partyEnd, opened)
    val canSubmit = fromLength in 1..PLACE_MAX && noteLength <= RIDE_NOTE_MAX && !costOver && inRange

    RvBottomSheet(onDismiss, title = if (carpool) "Offer a ride" else "Post a trip") {
        Column(
            Modifier.imePadding().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Text(
                if (carpool) "Getting to $partyName" else "Heading to $partyName",
                style = RvType.labelRegular,
                color = Rv.TextMuted,
            )
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(RvSpace.chipGap)) {
                modes.forEach { m ->
                    SelectChip(m.label, m == mode, role = Role.RadioButton, enabled = !busy) { modeWire = m.wire }
                }
            }
            RvTextField(
                value = from,
                onValueChange = { from = it },
                label = if (carpool) "Pickup" else "From city",
                placeholder = if (carpool) "Where you leave from" else "The city you leave from",
                error = if (fromLength > PLACE_MAX) "Keep it to $PLACE_MAX characters." else null,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    RvPickerField(
                        Fmt.pattern(depart, "EEE d MMM"),
                        onClick = { pickDate = true },
                        modifier = Modifier.weight(1f),
                        label = if (carpool) "Leaving on" else "Leaving date",
                        symbol = "rv.date",
                        enabled = !busy,
                    )
                    RvPickerField(
                        Fmt.time(depart),
                        onClick = { pickTime = true },
                        modifier = Modifier.weight(1f),
                        label = "Time",
                        symbol = "rv.time",
                        enabled = !busy,
                    )
                }
                val shown = timeError
                    ?: if (!inRange) "Pick a time between now and the end of the party, ${Fmt.pattern(partyEnd, "EEE d MMM, h:mm a")}." else null
                if (shown != null) RvInlineError(shown)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (carpool) "Seats" else "People wanted",
                    style = RvType.body,
                    color = Rv.Text,
                    modifier = Modifier.weight(1f),
                )
                RvIconButton(
                    "rv.remove", "Fewer ${if (carpool) "seats" else "people"}",
                    onClick = { seats = (seats - 1).coerceAtLeast(1) },
                    enabled = !busy && seats > 1,
                )
                Text(
                    seats.toString(),
                    style = RvType.mono,
                    color = Rv.Text,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(32.dp).semantics { contentDescription = "$seats" },
                )
                RvIconButton(
                    "rv.add", "More ${if (carpool) "seats" else "people"}",
                    onClick = { seats = (seats + 1).coerceAtMost(8) },
                    enabled = !busy && seats < 8,
                )
            }
            RvTextField(
                value = cost,
                onValueChange = { cost = it.filter(Char::isDigit).take(6) },
                label = "Cost share per person (optional)",
                placeholder = "0",
                helper = "In rupees, up to 50,000",
                error = if (costOver) "Keep it to 50,000 or less." else null,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            RvTextField(
                value = note,
                onValueChange = { note = it },
                label = "Note (optional)",
                placeholder = if (carpool) "Stops, luggage, anything riders should know" else "Luggage, who you are looking for",
                helper = if (carpool) null else "Add your return date here",
                singleLine = false,
                minLines = 2,
                maxLines = 5,
                error = if (noteLength > RIDE_NOTE_MAX) "Keep it to $RIDE_NOTE_MAX characters." else null,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            Text(
                "$noteLength/$RIDE_NOTE_MAX",
                style = RvType.monoCaption,
                color = if (noteLength > RIDE_NOTE_MAX) Rv.RedText else Rv.TextDim,
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.End,
            )
            error?.let { RvInlineError(it) }
            RvButton(
                if (carpool) "Offer ride" else "Post trip",
                onClick = {
                    if (!departureAllowed(depart, partyEnd, Clock.System.now())) {
                        timeError = "That time has passed. Pick a later one."
                        return@RvButton
                    }
                    timeError = null
                    busy = true
                    onSubmit(mode, from, depart, seats, costValue, note) { busy = false }
                },
                enabled = canSubmit,
                loading = busy,
            )
        }
    }

    if (pickDate) {
        RvDatePickerDialog(
            initial = local.toLocalDate(),
            onDismiss = { pickDate = false },
            onConfirm = { date: LocalDate ->
                pickDate = false
                timeError = null
                departMillis = LocalDateTime.of(date, local.toLocalTime()).instant().toEpochMilliseconds()
            },
            title = "Departure date",
            minDate = opened.local().minusHours(1).toLocalDate(),
            maxDate = partyEnd.local().toLocalDate(),
        )
    }
    if (pickTime) {
        RvTimePickerDialog(
            hour = local.hour,
            minute = local.minute,
            onDismiss = { pickTime = false },
            onConfirm = { h, m ->
                pickTime = false
                timeError = null
                departMillis = LocalDateTime.of(local.toLocalDate(), LocalTime.of(h, m)).instant().toEpochMilliseconds()
            },
            title = "Departure time",
        )
    }
}

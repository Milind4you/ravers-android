package com.ravers.app.features.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.core.util.Fmt
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HostRaveView() {
    val model = LocalProfile.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var venue by remember { mutableStateOf("") }
    var date by remember { mutableStateOf(Clock.System.now()) }
    var details by remember { mutableStateOf("") }
    var saveError by remember { mutableStateOf<String?>(null) }
    var pickingDate by remember { mutableStateOf(false) }
    var pickingTime by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        model.load()
        model.profile?.let {
            name = it.hostedRaveName
            venue = it.hostedRaveVenue
            date = it.hostedRaveDate
            details = it.hostedRaveDetails
        }
    }
    val isValid = name.trim().length >= 2 && venue.trim().length >= 2 && details.length <= 1000 && date > Clock.System.now()

    Box(Modifier.fillMaxSize().background(Rv.Background).imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).statusBarsPadding()
                .padding(horizontal = 18.dp).padding(top = 10.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Rv.Surface).border(1.dp, Rv.Border, CircleShape).plainClick { nav.pop() },
                    contentAlignment = Alignment.Center,
                ) { Icon(RvIcons.of("chevron.left"), "Back", tint = Rv.Text, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.weight(1f))
                Text("HOST A RAVE", style = RvFont.system(16, FontWeight.ExtraBold).copy(letterSpacing = 0.8.sp), color = Rv.Text)
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.size(40.dp))
            }
            val card = RoundedCornerShape(22.dp)
            Column(
                Modifier.fillMaxWidth().clip(card).background(Rv.Surface).border(1.dp, Rv.Border, card).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(RvIcons.of("sparkles"), null, tint = Rv.Red, modifier = Modifier.size(28.dp))
                Text("Bring your crowd together.", style = RvFont.system(22, FontWeight.ExtraBold), color = Rv.Text)
                Text(
                    "Publish your party details for ravers to discover in the Party tab.",
                    style = RvFont.system(13, FontWeight.Medium), color = Rv.TextMuted,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Input("RAVE NAME", name, "e.g. Midnight Frequency") { name = it }
                Input("VENUE", venue, "Venue and neighbourhood") { venue = it }
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Label("DATE AND TIME")
                    val shape = RoundedCornerShape(14.dp)
                    Row(
                        Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape).padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            Fmt.date(date), color = Rv.Red, style = RvFont.system(15, FontWeight.Medium),
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.08f))
                                .plainClick { pickingDate = true }.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                        Text(
                            Fmt.time(date), color = Rv.Red, style = RvFont.system(15, FontWeight.Medium),
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.08f))
                                .plainClick { pickingTime = true }.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Label("ABOUT THE RAVE")
                    val shape = RoundedCornerShape(14.dp)
                    Box(Modifier.fillMaxWidth().heightIn(min = 90.dp).clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape).padding(14.dp)) {
                        if (details.isEmpty()) Text("Tell ravers what to expect", style = RvFont.system(15, FontWeight.Medium), color = Rv.TextMuted.copy(alpha = 0.6f))
                        BasicTextField(
                            details, { details = it }, maxLines = 6,
                            textStyle = RvFont.system(15, FontWeight.Medium).copy(color = Rv.Text),
                            cursorBrush = SolidColor(Rv.Red), modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            Box(
                Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (isValid) Rv.Red else Rv.Red.copy(alpha = 0.4f))
                    .plainClick(isValid && !model.isSaving) {
                        val profile = model.profile ?: return@plainClick
                        scope.launch {
                            val updated = profile.copy(
                                isHostingRave = true,
                                hostedRaveName = name.trim(),
                                hostedRaveVenue = venue.trim(),
                                hostedRaveDate = date,
                                hostedRaveDetails = details.trim(),
                            )
                            if (!model.saveHostedRave(updated)) {
                                saveError = model.errorMessage ?: "Please check your connection and try again."
                                model.errorMessage = null
                            } else {
                                nav.pop()
                            }
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(if (model.isSaving) "SAVING…" else "PUBLISH RAVE", style = RvFont.system(14, FontWeight.Bold).copy(letterSpacing = 0.8.sp), color = Color.White)
            }
        }
    }

    val zone = ZoneId.systemDefault()
    val local = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(date.toEpochMilliseconds()), zone)
    if (pickingDate) {
        val todayUtc = LocalDate.now().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val state = rememberDatePickerState(
            initialSelectedDateMillis = local.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis >= todayUtc
            },
        )
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton({
                    state.selectedDateMillis?.let { millis ->
                        val day = java.time.Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()
                        date = Instant.fromEpochMilliseconds(day.atTime(local.toLocalTime()).atZone(zone).toInstant().toEpochMilli())
                    }
                    pickingDate = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ pickingDate = false }) { Text("Cancel") } },
        ) { DatePicker(state) }
    }
    if (pickingTime) {
        val state = rememberTimePickerState(local.hour, local.minute)
        Dialog(onDismissRequest = { pickingTime = false }) {
            Column(
                Modifier.clip(RoundedCornerShape(24.dp)).background(Rv.Surface).padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TimePicker(state)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton({ pickingTime = false }) { Text("Cancel") }
                    TextButton({
                        date = Instant.fromEpochMilliseconds(
                            local.withHour(state.hour).withMinute(state.minute).atZone(zone).toInstant().toEpochMilli(),
                        )
                        pickingTime = false
                    }) { Text("OK") }
                }
            }
        }
    }
    RvAlert("Couldn't publish rave", saveError) { saveError = null }
}

@Composable
private fun Label(value: String) = Text(value, style = RvFont.system(11, FontWeight.Bold), color = Rv.TextMuted)

@Composable
private fun Input(title: String, text: String, placeholder: String, onChange: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Label(title)
        val shape = RoundedCornerShape(14.dp)
        Box(
            Modifier.fillMaxWidth().height(50.dp).clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape).padding(horizontal = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (text.isEmpty()) Text(placeholder, style = RvFont.system(15, FontWeight.Medium), color = Rv.TextMuted.copy(alpha = 0.6f))
            BasicTextField(
                text, onChange, singleLine = true,
                textStyle = RvFont.system(15, FontWeight.Medium).copy(color = Rv.Text),
                cursorBrush = SolidColor(Rv.Red), modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

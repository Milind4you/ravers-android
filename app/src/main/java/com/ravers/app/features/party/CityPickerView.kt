package com.ravers.app.features.party

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.Apartment
import androidx.compose.material.icons.outlined.BeachAccess
import androidx.compose.material.icons.outlined.Business
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GpsFixed
import androidx.compose.material.icons.outlined.Landscape
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Park
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material.icons.outlined.Waves
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ravers.app.core.components.pressable
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

private fun cityIcon(city: String): ImageVector = when (city) {
    "Mumbai" -> Icons.Outlined.Waves
    "Delhi-NCR" -> Icons.Outlined.AccountBalance
    "Bengaluru" -> Icons.Outlined.Park
    "Hyderabad" -> Icons.Outlined.Apartment
    "Pune" -> Icons.Outlined.Landscape
    "Goa" -> Icons.Outlined.BeachAccess
    "Chennai" -> Icons.Outlined.WbSunny
    "Kolkata" -> Icons.Outlined.Train
    "Chandigarh" -> Icons.Outlined.PanTool
    else -> Icons.Outlined.Business
}

/**
 * Full-screen city picker for the Party tab: search, "Auto detect my location", "All cities", a grid
 * of popular cities (with party counts in red) and an A to Z list of the rest. The picked city has a
 * red tick. [onPick] gets the city (null = all cities); [onClose] closes without a change.
 */
@Composable
fun CityPickerView(
    selected: String?,
    partyCities: List<String>,
    onPick: (String?) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var detecting by remember { mutableStateOf(false) }
    var detectError by remember { mutableStateOf<String?>(null) }

    val counts = remember(partyCities) { partyCounts(partyCities) }
    val others = remember(partyCities) { otherCities(partyCities) }
    val q = query.trim()
    val popular = POPULAR_CITIES.filter { q.isEmpty() || it.contains(q, ignoreCase = true) }
    val rest = others.filter { q.isEmpty() || it.contains(q, ignoreCase = true) }

    // Each new search starts at the top; otherwise the list stays anchored on the row it was showing.
    val listState = rememberLazyListState()
    LaunchedEffect(q) { listState.scrollToItem(0) }

    fun detect() {
        detecting = true
        detectError = null
        scope.launch {
            val city = detectCity(context)
            detecting = false
            if (city != null) onPick(city) else detectError = "Couldn't find your city. Pick it from the list."
        }
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) detect() else detectError = "Location is off for RAVERS. Pick your city from the list."
    }

    Column(Modifier.fillMaxSize().background(Rv.Background).statusBarsPadding()) {
        // Top bar: close on the left, the current choice in the middle.
        Box(Modifier.fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.s)) {
            Box(
                Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(Rv.Surface1)
                    .border(1.dp, Rv.Hairline12, CircleShape)
                    .pressable(onClickLabel = null, focusShape = CircleShape, onClick = onClose)
                    .clearAndSetSemantics { contentDescription = "Close"; role = Role.Button },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Close, null, tint = Rv.Text, modifier = Modifier.size(22.dp)) }
            Text(
                selected ?: "All cities",
                style = RvType.title,
                color = Rv.Text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.align(Alignment.Center).padding(horizontal = 56.dp).semantics { heading() },
            )
        }
        // Search.
        Row(
            Modifier
                .padding(horizontal = RvSpace.gutter, vertical = RvSpace.s)
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(RvRadius.shapeControl)
                .background(Rv.Surface1)
                .border(1.dp, Rv.Hairline12, RvRadius.shapeControl)
                .padding(horizontal = RvSpace.m),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.s),
        ) {
            Icon(Icons.Outlined.Search, null, tint = Rv.TextMuted, modifier = Modifier.size(20.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Search for your city", style = RvType.body, color = Rv.TextDim)
                BasicTextField(
                    value = query,
                    onValueChange = { query = it.take(40) },
                    singleLine = true,
                    textStyle = RvType.body.copy(color = Rv.Text),
                    cursorBrush = SolidColor(Rv.Red),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Search for your city" },
                )
            }
        }
        Spacer(Modifier.height(RvSpace.s))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Rv.Hairline10))

        LazyColumn(Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(), state = listState) {
            if (q.isEmpty()) {
                item(key = "detect") {
                    Column {
                        PickerRow(
                            icon = Icons.Outlined.GpsFixed,
                            title = "Auto detect my location",
                            accent = true,
                            trailing = { if (detecting) CircularProgressIndicator(Modifier.size(20.dp), color = Rv.Red, strokeWidth = 2.dp) },
                            onClick = {
                                if (detecting) return@PickerRow
                                val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                                if (granted) detect() else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                            },
                        )
                        detectError?.let {
                            Text(it, style = RvType.caption, color = Rv.RedText, modifier = Modifier.padding(start = 72.dp, end = RvSpace.gutter, bottom = RvSpace.s))
                        }
                    }
                }
                item(key = "all") {
                    PickerRow(
                        icon = Icons.Outlined.Public,
                        title = "All cities",
                        subtitle = "Every upcoming party, everywhere",
                        selected = selected == null,
                        onClick = { onPick(null) },
                    )
                }
            }
            if (popular.isNotEmpty()) {
                item(key = "popular-head") { SectionHead("Popular cities") }
                // Four to a row; the last row is padded with empty cells so the grid lines stay even.
                popular.chunked(4).forEachIndexed { i, row ->
                    item(key = "popular-$i") {
                        Row(Modifier.fillMaxWidth()) {
                            row.forEach { c ->
                                CityCell(c, counts[c] ?: 0, selected.equals(c, ignoreCase = true), Modifier.weight(1f)) { onPick(c) }
                            }
                            repeat(4 - row.size) { Box(Modifier.weight(1f).aspectRatio(0.84f).background(Rv.Surface1)) }
                        }
                    }
                }
            }
            if (rest.isNotEmpty()) {
                item(key = "other-head") { SectionHead("Other cities") }
                items(rest, key = { "other-$it" }) { c ->
                    val n = counts[c] ?: 0
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 60.dp)
                            .pressable(role = Role.RadioButton, pressedScale = 1f, focusShape = null) { onPick(c) }
                            .semantics { this.selected = selected.equals(c, ignoreCase = true) }
                            .padding(horizontal = RvSpace.gutter),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(c, style = RvType.body, color = Rv.Text, modifier = Modifier.weight(1f))
                        if (n > 0) Text(partiesLabel(n), style = RvType.labelStrong, color = Rv.RedText, modifier = Modifier.padding(end = RvSpace.s))
                        if (selected.equals(c, ignoreCase = true)) Icon(Icons.Filled.Check, null, tint = Rv.Red, modifier = Modifier.size(22.dp))
                    }
                    Box(Modifier.padding(start = RvSpace.gutter).fillMaxWidth().height(1.dp).background(Rv.Hairline10))
                }
            }
            if (popular.isEmpty() && rest.isEmpty()) {
                item(key = "none") {
                    Text(
                        "No city called \"$q\". Try another spelling.",
                        style = RvType.labelRegular,
                        color = Rv.TextMuted,
                        modifier = Modifier.padding(RvSpace.gutter),
                    )
                }
            }
            item(key = "end") { Spacer(Modifier.height(RvSpace.xxl)) }
        }
    }
}

@Composable
private fun PickerRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    accent: Boolean = false,
    selected: Boolean = false,
    trailing: @Composable () -> Unit = {},
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .pressable(role = if (accent) Role.Button else Role.RadioButton, pressedScale = 1f, focusShape = null, onClick = onClick)
            .semantics { if (!accent) this.selected = selected }
            .padding(horizontal = RvSpace.gutter, vertical = RvSpace.s),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        Icon(icon, null, tint = Rv.Red, modifier = Modifier.size(28.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = RvType.title, color = if (accent) Rv.RedText else Rv.Text)
            subtitle?.let { Text(it, style = RvType.label, color = Rv.TextMuted) }
        }
        trailing()
        if (selected) Icon(Icons.Filled.Check, null, tint = Rv.Red, modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun SectionHead(text: String) {
    Text(
        text.uppercase(),
        style = RvType.eyebrow,
        color = Rv.TextMuted,
        modifier = Modifier
            .fillMaxWidth()
            .background(Rv.Surface1)
            .padding(horizontal = RvSpace.gutter, vertical = RvSpace.l)
            .semantics { heading() },
    )
}

@Composable
private fun CityCell(city: String, count: Int, isSelected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .aspectRatio(0.84f)
            .background(Rv.Background)
            .border(0.5.dp, Rv.Hairline10)
            .pressable(role = Role.RadioButton, pressedScale = 0.97f, focusShape = null, onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = city + if (count > 0) ", ${partiesLabel(count)}" else ""
                role = Role.RadioButton
                selected = isSelected
            }
            .padding(RvSpace.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(cityIcon(city), null, tint = if (isSelected) Rv.Red else Rv.TextMuted, modifier = Modifier.size(36.dp))
        Text(
            city,
            style = if (isSelected) RvType.labelStrong else RvType.label,
            color = if (isSelected) Rv.RedText else Rv.Text,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = RvSpace.s),
        )
        Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
            if (count > 0) Text(partiesLabel(count), style = RvType.captionStrong, color = Rv.RedText, maxLines = 1)
        }
    }
}

// ───────────────────────── Location ─────────────────────────

/**
 * The phone's city, from its approximate location and Android's geocoder, as the app's city name.
 * Null when location is off, unknown within 10 s, or the geocoder can't name it.
 */
@SuppressLint("MissingPermission")
private suspend fun detectCity(context: Context): String? = withContext(Dispatchers.IO) {
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@withContext null
    val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) }
    val last = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time }
    // A recent saved location is enough; an old one may be from another city, so it's only the fallback.
    val recent = last?.takeIf { System.currentTimeMillis() - it.time < 30 * 60_000L }
    val location: Location = recent ?: withTimeoutOrNull(10_000) {
        // GPS with only the approximate permission throws before Android 12.
        try { currentLocation(lm, providers.firstOrNull()) } catch (e: SecurityException) { null }
    } ?: last ?: return@withContext null
    if (!Geocoder.isPresent()) return@withContext null
    val place = runCatching {
        @Suppress("DEPRECATION")
        Geocoder(context, Locale.ENGLISH).getFromLocation(location.latitude, location.longitude, 1)?.firstOrNull()
    }.getOrNull() ?: return@withContext null
    cityFromPlace(place.locality, place.subAdminArea, place.adminArea)
}

@SuppressLint("MissingPermission")
internal suspend fun currentLocation(lm: LocationManager, provider: String?): Location? {
    if (provider == null) return null
    return suspendCancellableCoroutine { cont ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val signal = android.os.CancellationSignal()
            cont.invokeOnCancellation { signal.cancel() }
            lm.getCurrentLocation(provider, signal, { it.run() }) { if (cont.isActive) cont.resume(it) }
        } else {
            val listener = object : android.location.LocationListener {
                override fun onLocationChanged(location: Location) {
                    lm.removeUpdates(this)
                    if (cont.isActive) cont.resume(location)
                }
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
            }
            @Suppress("DEPRECATION")
            lm.requestSingleUpdate(provider, listener, android.os.Looper.getMainLooper())
            cont.invokeOnCancellation { lm.removeUpdates(listener) }
        }
    }
}

package com.ravers.app.features.profile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.UserProfile
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun emptyProfile() = UserProfile(
    id = "", displayName = "", handle = "", email = "", phone = "", city = "", memberSince = "", avatarName = "",
    personality = "", genres = emptyList(), venues = emptyList(), favoriteArtists = emptyList(),
    partiesCount = 0, piecesOwned = 0, crewCount = 0,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EditProfileView() {
    val model = LocalProfile.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var draft by remember { mutableStateOf(model.profile ?: emptyProfile()) }
    var saveError by remember { mutableStateOf<String?>(null) }

    fun picker(assign: (ByteArray) -> Unit) = ActivityResultContracts.PickVisualMedia()
    val primaryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
            if (bytes != null) draft = draft.copy(primaryPhoto = bytes)
        }
    }
    val secondaryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes() } }
            if (bytes != null) draft = draft.copy(secondaryPhoto = bytes)
        }
    }
    val imagesOnly = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    fun save() = scope.launch {
        if (!model.save(draft)) {
            saveError = model.errorMessage ?: "Please check your connection and try again."
            model.errorMessage = null
            return@launch
        }
        nav.pop()
    }

    Box(Modifier.fillMaxSize().background(Rv.Background).imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).statusBarsPadding()
                .padding(horizontal = 18.dp).padding(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // Top bar
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Rv.Surface).border(1.dp, Rv.Border, CircleShape).plainClick { nav.pop() },
                    contentAlignment = Alignment.Center,
                ) { Icon(RvIcons.of("chevron.left"), "Back", tint = Rv.Text, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.weight(1f))
                Text("Edit Profile", style = RvFont.system(16, FontWeight.ExtraBold), color = Rv.Text)
                Spacer(Modifier.weight(1f))
                Box(Modifier.width(52.dp).height(40.dp).plainClick(!model.isSaving) { save() }, contentAlignment = Alignment.Center) {
                    Text(if (model.isSaving) "Saving…" else "Save", style = RvFont.system(15, FontWeight.Bold), color = Rv.Red)
                }
            }
            // Header preview
            val cardShape = RoundedCornerShape(22.dp)
            Row(
                Modifier.fillMaxWidth().clip(cardShape).background(Rv.Surface).border(1.dp, Rv.Border, cardShape).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box {
                    Box(
                        Modifier.size(76.dp).clip(CircleShape).background(Rv.Background).border(1.dp, Rv.Border, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        RvImage(draft.avatarName.takeIf { it.isNotEmpty() }, Modifier.matchParentSize(), bytes = draft.primaryPhoto, fallback = {
                            Icon(RvIcons.of("person.fill"), null, tint = Rv.TextMuted, modifier = Modifier.size(26.dp))
                        })
                    }
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(26.dp).border(2.dp, Rv.Background, CircleShape).clip(CircleShape).background(Rv.Red),
                        contentAlignment = Alignment.Center,
                    ) { Icon(RvIcons.of("camera.fill"), null, tint = Rv.Text, modifier = Modifier.size(13.dp)) }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(draft.displayName.ifEmpty { "Your name" }, style = RvFont.system(24, FontWeight.ExtraBold), color = Rv.Text, maxLines = 1)
                    val handle = draft.handle.trim().let { if (it.isEmpty()) "@yourhandle" else if (it.startsWith("@")) it else "@$it" }
                    Text("$handle · since ${draft.memberSince}", style = RvFont.system(13, FontWeight.Normal, mono = true), color = Rv.TextMuted)
                    Text(draft.city, style = RvFont.system(13, FontWeight.Normal, mono = true), color = Rv.TextMuted)
                    if (draft.personality.isNotEmpty()) FlowChips(listOf(draft.personality), accent = true)
                    if (draft.genres.isNotEmpty()) FlowChips(draft.genres, accent = false)
                    if (draft.venues.isNotEmpty()) FlowChips(draft.venues, accent = false)
                }
            }
            // Details
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                ProfileField("Display name", draft.displayName, "Your name", RvIcons.of("person"), capitalization = KeyboardCapitalization.Words) { draft = draft.copy(displayName = it) }
                ProfileField("Handle", draft.handle, "@yourhandle", Icons.Filled.AlternateEmail) { draft = draft.copy(handle = it) }
                ProfileField("Email", draft.email, "you@email.com", RvIcons.of("envelope"), KeyboardType.Email) { draft = draft.copy(email = it) }
                ProfileField("City", draft.city, "Your city", RvIcons.of("location"), capitalization = KeyboardCapitalization.Words) { draft = draft.copy(city = it) }
                ProfileField("Phone number", draft.phone, "+91 00000 00000", RvIcons.of("phone"), KeyboardType.Phone) { draft = draft.copy(phone = it) }
            }
            // Photos
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("PROFILE PHOTOS", style = RvFont.system(11, FontWeight.Bold), color = Rv.TextMuted)
                Text(
                    "Add two clear photos. Both are required to appear in Partner matching.",
                    style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted.copy(alpha = 0.7f),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    PhotoSlot("Photo 1", draft.primaryPhoto, Modifier.weight(1f)) { primaryPicker.launch(imagesOnly) }
                    PhotoSlot("Photo 2", draft.secondaryPhoto, Modifier.weight(1f)) { secondaryPicker.launch(imagesOnly) }
                }
            }
            // Personality (single select)
            ChipSection("PERSONALITY", "Pick the one that's most you", model.personalityOptions, { it == draft.personality }) { option ->
                draft = draft.copy(personality = if (draft.personality == option) "" else option)
            }
            ChipSection("MUSIC TASTE", "Pick the sounds you love", model.genreOptions, { it in draft.genres }) {
                draft = draft.copy(genres = draft.genres.toggled(it))
            }
            ChipSection("ARTISTS AND DJS", "Choose the artists you want to match on", model.artistOptions, { it in draft.favoriteArtists }) {
                draft = draft.copy(favoriteArtists = draft.favoriteArtists.toggled(it))
            }
            ChipSection("PARTY STYLES", "Where you like to lose yourself", model.venueOptions, { it in draft.venues }) {
                draft = draft.copy(venues = draft.venues.toggled(it))
            }
            Box(
                Modifier.padding(top = 4.dp).fillMaxWidth().height(54.dp).clip(RoundedCornerShape(16.dp)).background(Rv.Red)
                    .plainClick(!model.isSaving) { save() },
                contentAlignment = Alignment.Center,
            ) { Text(if (model.isSaving) "Saving…" else "Save changes", style = RvFont.system(16, FontWeight.Bold), color = Color.White) }
        }
    }
    RvAlert("Couldn't save profile", saveError) { saveError = null }
}

private fun List<String>.toggled(value: String) = if (value in this) this - value else this + value

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowChips(items: List<String>, accent: Boolean) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach {
            Text(
                it, style = RvFont.system(13, FontWeight.SemiBold), color = if (accent) Rv.Red else Rv.Text,
                modifier = Modifier.clip(CircleShape).background(if (accent) Rv.Red.copy(alpha = 0.12f) else Rv.Surface)
                    .border(1.dp, if (accent) Rv.Red.copy(alpha = 0.55f) else Rv.Border, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipSection(title: String, subtitle: String, options: List<String>, isSelected: (String) -> Boolean, onToggle: (String) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = RvFont.system(11, FontWeight.Bold), color = Rv.TextMuted)
            Text(subtitle, style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted.copy(alpha = 0.7f))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            options.forEach { option ->
                val selected = isSelected(option)
                Text(
                    option, style = RvFont.system(14, FontWeight.SemiBold), color = if (selected) Color.White else Rv.Text,
                    modifier = Modifier.clip(CircleShape).background(if (selected) Rv.Red else Rv.Surface)
                        .border(1.dp, if (selected) Rv.Red else Rv.Border, CircleShape)
                        .plainClick { onToggle(option) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                )
            }
        }
    }
}

@Composable
private fun PhotoSlot(title: String, data: ByteArray?, modifier: Modifier, onPick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier
            .height(145.dp)
            .clip(shape)
            .background(Rv.Surface)
            .drawBehind {
                val dashed = data == null
                drawRoundRect(
                    color = if (dashed) Rv.Red.copy(alpha = 0.45f) else Rv.Border,
                    cornerRadius = CornerRadius(16.dp.toPx()),
                    style = Stroke(1.5.dp.toPx(), pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx())) else null),
                )
            }
            .plainClick(onClick = onPick),
        contentAlignment = Alignment.Center,
    ) {
        if (data != null) {
            RvImage(null, Modifier.matchParentSize().clip(shape), bytes = data)
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(RvIcons.of("plus"), null, tint = Rv.Text, modifier = Modifier.size(24.dp))
                Text(title, style = RvFont.system(13, FontWeight.SemiBold), color = Rv.Text)
                Text("REQUIRED", style = RvFont.system(9, FontWeight.ExtraBold, mono = true).copy(letterSpacing = 1.sp), color = Rv.Red)
            }
        }
    }
}

@Composable
private fun ProfileField(
    title: String, text: String, placeholder: String, icon: ImageVector,
    keyboard: KeyboardType = KeyboardType.Text,
    capitalization: KeyboardCapitalization = KeyboardCapitalization.None,
    onChange: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Text(title.uppercase(), style = RvFont.system(11, FontWeight.Bold), color = Rv.TextMuted)
        val shape = RoundedCornerShape(14.dp)
        Row(
            Modifier.fillMaxWidth().height(50.dp).clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = Rv.TextMuted, modifier = Modifier.size(18.dp).offset())
            Box(Modifier.weight(1f)) {
                if (text.isEmpty()) Text(placeholder, style = RvFont.system(15, FontWeight.Medium), color = Rv.TextMuted.copy(alpha = 0.6f))
                BasicTextField(
                    text, onChange, singleLine = true,
                    textStyle = RvFont.system(15, FontWeight.Medium).copy(color = Rv.Text),
                    cursorBrush = SolidColor(Rv.Red),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboard, capitalization = capitalization, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

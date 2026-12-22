package com.ravers.app.features.profile

import com.ravers.app.core.components.RvAutofill
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AlternateEmail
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.LocalToaster
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.RvSectionHeader
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.components.pressable
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.model.UserProfile
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Longest edge kept for picked photos. ProfileService re-compresses on upload. */
private const val MAX_PHOTO_EDGE = 1600

/**
 * Decodes a picked image without ever holding the full-resolution bitmap:
 * bounds first, then a power-of-two `inSampleSize`, a final scale to ≤1600 px,
 * EXIF rotation applied, re-encoded as JPEG. Runs on [Dispatchers.Default].
 */
internal suspend fun loadDownsampledPhoto(context: Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    // Android 9+: ImageDecoder reads HEIC / HEIF and very large photos, applies EXIF rotation itself and
    // downsamples while decoding. Software allocation so the bitmap can be compressed afterwards.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        val viaDecoder = runCatching {
            val source = ImageDecoder.createSource(resolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = max(info.size.width, info.size.height)
                if (longest > MAX_PHOTO_EDGE) {
                    val scale = MAX_PHOTO_EDGE.toFloat() / longest
                    decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                }
            }
        }.getOrNull()
        if (viaDecoder != null) {
            val bytes = ByteArrayOutputStream().use {
                viaDecoder.compress(Bitmap.CompressFormat.JPEG, 90, it)
                it.toByteArray()
            }
            viaDecoder.recycle()
            return@withContext bytes
        }
    }
    // Bounds-only decode: decodeStream returns null by design here, so only a stream that can't be opened
    // means failure (the old code treated that null as "can't read" and rejected every photo).
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: run {
        if (bounds.outWidth <= 0) return@withContext null
    }
    val longest = max(bounds.outWidth, bounds.outHeight)
    if (longest <= 0) return@withContext null
    var sample = 1
    while (longest / (sample * 2) >= MAX_PHOTO_EDGE) sample *= 2
    val decoded = resolver.openInputStream(uri)?.use {
        BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
    } ?: return@withContext null

    val rotation = runCatching {
        resolver.openInputStream(uri)?.use {
            when (ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
        } ?: 0f
    }.getOrDefault(0f)

    val scale = minOf(1f, MAX_PHOTO_EDGE.toFloat() / max(decoded.width, decoded.height))
    val matrix = Matrix().apply {
        if (scale < 1f) postScale(scale, scale)
        if (rotation != 0f) postRotate(rotation)
    }
    val output = if (matrix.isIdentity) decoded else Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    val bytes = ByteArrayOutputStream().use {
        output.compress(Bitmap.CompressFormat.JPEG, 90, it)
        it.toByteArray()
    }
    if (output !== decoded) decoded.recycle()
    output.recycle()
    bytes
}

@Composable
fun EditProfileView() {
    val model = LocalProfile.current
    val nav = LocalNavigator.current
    val scope = rememberCoroutineScope()
    // Writes run in the session scope so a rotation or leaving the screen can't cancel them mid-request.
    val writeScope = LocalSession.current.scope
    val context = LocalContext.current
    val haptics = rememberHaptics()
    // Visible confirmation for a save (the haptic alone was easy to miss).
    val toaster = LocalToaster.current
    // Never start from a blank profile: saving one would wipe the server copy.
    var draft by remember { mutableStateOf(model.profile) }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var photoError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { if (model.profile == null) model.load() }
    LaunchedEffect(model.profile) { if (draft == null) draft = model.profile }

    fun pickInto(assign: (UserProfile, ByteArray) -> UserProfile) = { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val bytes = runCatching { loadDownsampledPhoto(context, uri) }.getOrNull()
                val current = draft
                when {
                    bytes == null -> photoError = "That photo couldn't be read. Choose a different image."
                    current != null -> draft = assign(current, bytes)
                }
            }
        }
    }
    val primaryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), pickInto { p, b -> p.copy(primaryPhoto = b) })
    val secondaryPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia(), pickInto { p, b -> p.copy(secondaryPhoto = b) })
    val imagesOnly = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)

    val canSave = draft != null && !saving && !model.isSaving
    fun save() {
        val current = draft ?: return
        if (saving || model.isSaving) return
        saving = true // set before launching so a double tap can't submit twice
        writeScope.launch {
            try {
                if (model.save(current)) {
                    haptics.confirm()
                    toaster?.show("Profile saved")
                    nav.pop()
                } else {
                    haptics.reject()
                    saveError = model.errorMessage ?: "Please check your connection and try again."
                    model.errorMessage = null
                }
            } finally {
                saving = false
            }
        }
    }

    Column(Modifier.fillMaxSize().background(Rv.Background).imePadding()) {
        RvTopBar(onBack = { nav.pop() }, title = "Edit profile") {
            TextAction("Save", onClick = { save() }, enabled = canSave)
        }
        val current = draft
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            when {
                current != null -> EditForm(
                    draft = current,
                    model = model,
                    saving = saving || model.isSaving,
                    onChange = { draft = it },
                    onPickPrimary = { primaryPicker.launch(imagesOnly) },
                    onPickSecondary = { secondaryPicker.launch(imagesOnly) },
                    onSave = { save() },
                )
                model.loadError != null && !model.isLoading -> RvErrorState(
                    model.loadError ?: "",
                    onRetry = { scope.launch { model.load(forceRefresh = true) } },
                    title = "Profile didn't load",
                )
                else -> FormSkeleton()
            }
        }
    }
    RvAlert("Couldn't save profile", saveError) { saveError = null }
    RvAlert("Photo not added", photoError) { photoError = null }
}

@Composable
private fun FormSkeleton() {
    Column(
        Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.l),
        verticalArrangement = Arrangement.spacedBy(RvSpace.l),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.l), verticalAlignment = Alignment.CenterVertically) {
            Skeleton(Modifier.size(88.dp), CircleShape)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Skeleton(Modifier.fillMaxWidth(0.7f).height(24.dp))
                Skeleton(Modifier.fillMaxWidth(0.4f).height(14.dp))
            }
        }
        repeat(4) {
            Skeleton(Modifier.fillMaxWidth(0.3f).height(12.dp))
            Skeleton(Modifier.fillMaxWidth().height(52.dp), RvRadius.shapeControl)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditForm(
    draft: UserProfile,
    model: ProfileViewModel,
    saving: Boolean,
    onChange: (UserProfile) -> Unit,
    onPickPrimary: () -> Unit,
    onPickSecondary: () -> Unit,
    onSave: () -> Unit,
) {
    Column(
        Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = RvSpace.gutter)
            .padding(top = RvSpace.s, bottom = RvSpace.xxl)
            .navigationBarsPadding(),
        // No gap here: every section opens with a 2b section head that brings its own 32 above.
    ) {
        // Avatar: the whole avatar and its camera badge open the photo picker.
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.l), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .semantics(mergeDescendants = true) { contentDescription = "Change profile photo" }
                    .pressable(pressedScale = 0.95f, onClickLabel = "Change profile photo", onClick = onPickPrimary),
            ) {
                ProfileAvatar(draft.displayName, draft.primaryPhoto)
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(Rv.Bone)
                        .border(2.dp, Rv.Background, CircleShape),
                    contentAlignment = Alignment.Center,
                ) { Icon(RvIcons.of("camera.fill"), null, tint = Rv.Ink, modifier = Modifier.size(16.dp)) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
                Text(
                    // Shown as typed: Display text is Title case in 2b, never forced to capitals.
                    draft.displayName.ifBlank { "Your Name" },
                    style = RvType.displayM,
                    color = if (draft.displayName.isBlank()) Rv.TextDim else Rv.Text,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val handle = draft.handle.trim().trimStart('@')
                Text(if (handle.isEmpty()) "@yourhandle" else "@$handle", style = RvType.mono, color = Rv.TextMuted, maxLines = 1)
                Text(if (draft.memberSince == "New member") "New member" else "Member since ${draft.memberSince}", style = RvType.label, color = Rv.TextMuted)
            }
        }

        RvSectionHeader("Details")
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
            LabeledField("Display name", draft.displayName, "Your name", { onChange(draft.copy(displayName = it)) },
                icon = RvIcons.of("person"), capitalization = KeyboardCapitalization.Words, enabled = !saving)
            LabeledField("Handle", draft.handle, "yourhandle", { onChange(draft.copy(handle = it)) },
                icon = Icons.Filled.AlternateEmail, enabled = !saving,
                hint = "3 to 24 characters: letters, numbers, dots or underscores.")
            LabeledField("Email", draft.email, "you@email.com", { onChange(draft.copy(email = it)) },
                icon = RvIcons.of("envelope"), keyboard = KeyboardType.Email, enabled = !saving, autofill = RvAutofill.Email,
                hint = "Pass confirmations and receipts go here.")
            LabeledField("City", draft.city, "Your city", { onChange(draft.copy(city = it)) },
                icon = RvIcons.of("location"), capitalization = KeyboardCapitalization.Words, enabled = !saving, autofill = RvAutofill.City)
            LabeledField("Phone number", draft.phone, "+91 00000 00000", { onChange(draft.copy(phone = it)) },
                icon = RvIcons.of("phone"), keyboard = KeyboardType.Phone, enabled = !saving, autofill = RvAutofill.Phone)
        }

        RvSectionHeader("Profile photos", subtitle = "Add two clear photos. Both are required to appear in Partner matching.")
        Column {
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                PhotoSlot("Photo 1", draft.primaryPhoto, Modifier.weight(1f), onPickPrimary)
                PhotoSlot("Photo 2", draft.secondaryPhoto, Modifier.weight(1f), onPickSecondary)
            }
        }

        ChipSection("Personality", "Pick the one that's most you", model.personalityOptions, { it == draft.personality }, single = true) { option ->
            onChange(draft.copy(personality = if (draft.personality == option) "" else option))
        }
        ChipSection("Music taste", "Pick the sounds you love", model.genreOptions, { it in draft.genres }) {
            onChange(draft.copy(genres = draft.genres.toggled(it)))
        }
        ChipSection("Artists and DJs", "Choose the artists you want to match on", model.artistOptions, { it in draft.favoriteArtists }) {
            onChange(draft.copy(favoriteArtists = draft.favoriteArtists.toggled(it)))
        }
        ChipSection("Party styles", "Where you like to lose yourself", model.venueOptions, { it in draft.venues }) {
            onChange(draft.copy(venues = draft.venues.toggled(it)))
        }

        RvButton("Save changes", onClick = onSave, loading = saving, loadingTitle = "Saving…", modifier = Modifier.padding(top = RvSpace.section))
    }
}

private fun List<String>.toggled(value: String) = if (value in this) this - value else this + value

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipSection(
    title: String,
    subtitle: String,
    options: List<String>,
    isSelected: (String) -> Boolean,
    single: Boolean = false,
    onToggle: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        RvSectionHeader(title, subtitle = subtitle)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            // Single choice reads as a radio group; multi choice as checkboxes. Selected is bone, never red.
            val role = if (single) androidx.compose.ui.semantics.Role.RadioButton else androidx.compose.ui.semantics.Role.Checkbox
            options.forEach { option -> SelectChip(option, isSelected(option), role = role) { onToggle(option) } }
        }
    }
}

@Composable
private fun PhotoSlot(title: String, data: ByteArray?, modifier: Modifier, onPick: () -> Unit) {
    val shape = RvRadius.shapeM
    Box(
        modifier
            .height(160.dp)
            .clip(shape)
            .background(Rv.Surface1)
            .drawBehind {
                val dashed = data == null
                drawRoundRect(
                    color = if (dashed) Rv.BorderStrong else Rv.Border,
                    cornerRadius = CornerRadius(RvRadius.m.toPx()),
                    style = Stroke(1.5.dp.toPx(), pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx())) else null),
                )
            }
            .semantics(mergeDescendants = true) {
                contentDescription = if (data != null) "$title, selected. Replace photo" else "$title, required. Choose photo"
            }
            .pressable(pressedScale = 0.97f, onClick = onPick),
        contentAlignment = Alignment.Center,
    ) {
        if (data != null) {
            RvImage(null, Modifier.matchParentSize().clip(shape), bytes = data)
            Box(
                Modifier.align(Alignment.BottomEnd).padding(RvSpace.s).size(32.dp).clip(CircleShape).background(Rv.Scrim),
                contentAlignment = Alignment.Center,
            ) { Icon(RvIcons.of("pencil"), null, tint = Rv.Text, modifier = Modifier.size(16.dp)) }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Icon(RvIcons.of("plus"), null, tint = Rv.Text, modifier = Modifier.size(24.dp))
                Text(title, style = RvType.label, color = Rv.Text)
                Text("Required", style = RvType.caption, color = Rv.TextMuted)
            }
        }
    }
}

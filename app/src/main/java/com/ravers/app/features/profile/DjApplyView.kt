package com.ravers.app.features.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.LocalSession
import com.ravers.app.core.components.RvAlert
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvConfirmDialog
import com.ravers.app.core.components.RvErrorState
import com.ravers.app.core.components.RvEyebrow
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.components.SelectChip
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.components.rememberHaptics
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import com.ravers.app.features.party.PartyViewModel
import com.ravers.app.services.DjApplication
import com.ravers.app.services.DjApplicationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val MAX_BIO = 600
private const val MAX_GENRES = 6

/** Sounds a DJ can pick: the Party tab's genres (minus "All"). */
private val DjGenres = PartyViewModel().genres.filter { it != PartyViewModel.ALL }

/** Why SUBMIT is disabled, in form order. Empty when the application can be sent. */
internal fun djApplicationProblems(name: String, city: String, genres: Set<String>, years: String, mix: String, bio: String): List<String> = buildList {
    val n = name.trim().length
    if (n < 2) add("Add your artist name.")
    if (n > 60) add("Shorten your artist name to 60 characters.")
    if (city.trim().length < 2) add("Add the city you play from.")
    if (genres.isEmpty()) add("Pick at least one sound.")
    if (genres.size > MAX_GENRES) add("Pick up to $MAX_GENRES sounds.")
    if (years.isNotBlank() && (years.trim().toIntOrNull() ?: -1) !in 0..60) add("Years playing should be a number from 0 to 60.")
    val link = mix.trim()
    if (link.isEmpty()) add("Add a link to a mix or set.")
    else if (!Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(link) || link.length > 300) add("The mix link should start with https://")
    if (bio.trim().length > MAX_BIO) add("Keep your bio to $MAX_BIO characters.")
}

/** "Pending" etc. for the card and the status banner. */
internal fun djStatusLine(status: String): String = when (status) {
    "pending" -> "Application received. We'll review your mix and get back to you."
    "reviewing" -> "We're listening to your mix now."
    "approved" -> "You're in. We'll reach out about upcoming bookings."
    "declined" -> "Not this time. Keep sharing your sound, and thanks for applying."
    else -> "Application sent."
}

@Composable
fun DjApplyView() {
    val nav = LocalNavigator.current
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var existing by remember { mutableStateOf<DjApplication?>(null) }
    var attempt by remember { mutableStateOf(0) }

    LaunchedEffect(attempt) {
        loading = true
        loadError = null
        try {
            existing = DjApplicationService.mine()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = "We couldn't load your application. Check your connection and try again."
        } finally {
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().background(Rv.Background).imePadding()) {
        RvTopBar(onBack = { nav.pop() }, title = "Apply as a DJ")
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            when {
                loading -> Column(
                    Modifier.widthIn(max = 560.dp).fillMaxWidth().padding(horizontal = RvSpace.gutter, vertical = RvSpace.l),
                    verticalArrangement = Arrangement.spacedBy(RvSpace.l),
                ) {
                    Skeleton(Modifier.fillMaxWidth(0.8f).height(32.dp))
                    Skeleton(Modifier.fillMaxWidth(0.6f).height(14.dp))
                    repeat(4) { Skeleton(Modifier.fillMaxWidth().height(52.dp), RvRadius.shapeControl) }
                }
                loadError != null -> RvErrorState(loadError ?: "", onRetry = { attempt++ }, title = "Couldn't load")
                else -> DjApplyForm(existing, onDone = { nav.pop() })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DjApplyForm(existing: DjApplication?, onDone: () -> Unit) {
    val writeScope = LocalSession.current.scope
    val haptics = rememberHaptics()
    val profile = LocalProfile.current.profile
    val editable = existing == null || existing.isPending

    var name by remember { mutableStateOf(existing?.artistName ?: profile?.displayName.orEmpty()) }
    var city by remember { mutableStateOf(existing?.city ?: profile?.city.orEmpty()) }
    var genres by remember { mutableStateOf(existing?.genres?.toSet() ?: emptySet()) }
    var years by remember { mutableStateOf(existing?.yearsPlaying?.toString().orEmpty()) }
    var mix by remember { mutableStateOf(existing?.mixUrl.orEmpty()) }
    var instagram by remember { mutableStateOf(existing?.instagram.orEmpty()) }
    var bio by remember { mutableStateOf(existing?.bio.orEmpty()) }
    var sending by remember { mutableStateOf(false) }
    var withdrawing by remember { mutableStateOf(false) }
    var confirmWithdraw by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val problems = djApplicationProblems(name, city, genres, years, mix, bio)
    val busy = sending || withdrawing

    fun submit() {
        if (problems.isNotEmpty() || busy || !editable) return
        sending = true
        val app = DjApplication(
            artistName = name.trim(),
            city = city.trim(),
            genres = DjGenres.filter { it in genres },
            yearsPlaying = years.trim().toIntOrNull(),
            mixUrl = mix.trim(),
            instagram = instagram.trim().trimStart('@').ifBlank { null },
            bio = bio.trim().ifBlank { null },
        )
        writeScope.launch {
            try {
                DjApplicationService.submit(app)
                haptics.confirm()
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                haptics.reject()
                error = "We couldn't send your application. Check your connection and try again."
            } finally {
                sending = false
            }
        }
    }

    fun withdraw() {
        if (busy) return
        withdrawing = true
        writeScope.launch {
            try {
                DjApplicationService.withdraw()
                confirmWithdraw = false
                haptics.confirm()
                onDone()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                confirmWithdraw = false
                error = "We couldn't withdraw your application. Please try again."
            } finally {
                withdrawing = false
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
        // Status eyebrow + Display M heading in Title case. The status (pending, approved, declined) is
        // a Muted eyebrow with no dot: it is a state, not something live, and red would read as an error.
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xs)) {
            if (existing != null) {
                RvEyebrow(existing.status.replaceFirstChar { it.uppercase() }, dot = false, color = Rv.TextMuted)
                Spacer(Modifier.height(RvSpace.xs))
            }
            Text(
                if (existing == null) "Play for the Community" else "Your DJ Application",
                style = RvType.displayM,
                color = Rv.Text,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                existing?.let { djStatusLine(it.status) }
                    ?: "Get your profile showcased on RAVERS.IN and be considered for sets at our parties. Share your sound and a mix we can listen to.",
                style = RvType.label,
                color = Rv.TextMuted,
            )
            if (!editable) {
                Text(
                    "This application has been reviewed, so it can't be edited.",
                    style = RvType.caption,
                    color = Rv.TextDim,
                    modifier = Modifier.padding(top = RvSpace.xs),
                )
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.l)) {
            LabeledField("Artist name", name, "The name you play under", { name = it },
                capitalization = KeyboardCapitalization.Words, enabled = editable && !busy)
            LabeledField("City", city, "Where you're based", { city = it },
                capitalization = KeyboardCapitalization.Words, enabled = editable && !busy)

            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                Text("Your sound", style = RvType.label, color = Rv.TextMuted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    DjGenres.forEach { g ->
                        SelectChip(g, selected = g in genres, enabled = editable && !busy) {
                            if (editable && !busy) genres = if (g in genres) genres - g else genres + g
                        }
                    }
                }
            }

            LabeledField("Years playing", years, "e.g. 3", { years = it.filter(Char::isDigit).take(2) },
                keyboard = KeyboardType.Number, enabled = editable && !busy)
            LabeledField("Mix or set link", mix, "https://soundcloud.com/…", { mix = it },
                keyboard = KeyboardType.Uri, enabled = editable && !busy, hint = "SoundCloud, Mixcloud, YouTube or any link we can play")
            LabeledField("Instagram", instagram, "@yourhandle", { instagram = it }, enabled = editable && !busy, hint = "Optional")
            LabeledField(
                "About you", bio, "Your sound, residencies, gigs you've played", { bio = it },
                singleLine = false, enabled = editable && !busy,
                hint = "${bio.trim().length} of $MAX_BIO",
                error = if (bio.trim().length > MAX_BIO) "${bio.trim().length} of $MAX_BIO. Trim it down to send." else null,
            )
        }

        if (editable) {
            Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
                RvButton(
                    if (existing == null) "Send application" else "Update application",
                    onClick = { submit() },
                    enabled = problems.isEmpty() && !busy,
                    loading = sending,
                    loadingTitle = "Sending…",
                    // Explains a disabled Send instead of leaving it silently greyed out.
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
                if (existing != null) {
                    RvButton(
                        "Withdraw application",
                        onClick = { confirmWithdraw = true },
                        variant = RvButtonVariant.Destructive,
                        enabled = !busy,
                        modifier = Modifier.padding(top = RvSpace.s),
                    )
                }
            }
        }
    }

    if (confirmWithdraw) {
        RvConfirmDialog(
            title = "Withdraw application?",
            message = "Your application will be removed. You can apply again any time.",
            confirmTitle = "Withdraw",
            onConfirm = { withdraw() },
            onDismiss = { if (!withdrawing) confirmWithdraw = false },
            loading = withdrawing,
        )
    }
    RvAlert("Something went wrong", error) { error = null }
}

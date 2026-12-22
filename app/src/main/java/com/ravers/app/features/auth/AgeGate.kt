package com.ravers.app.features.auth

import androidx.compose.runtime.remember
import com.ravers.app.core.util.birthDateText
import com.ravers.app.core.components.RvConfirmDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvButtonVariant
import com.ravers.app.core.components.RvLoader
import com.ravers.app.core.components.RvWordmark
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.supabase.SupabaseProvider
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import io.github.jan.supabase.postgrest.postgrest
import io.github.jan.supabase.postgrest.rpc
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Server side of the 18+ gate (`my_age_status`, `confirm_adult`, migration 202611240014). */
interface AgeServicing {
    suspend fun status(): AgeStatus
    /** Records the birth date (once). [AgeResult.code] is INVALID_DATE or ALREADY_SET when refused. */
    suspend fun confirm(birthDate: LocalDate): AgeResult
}

@Serializable
data class AgeStatus(val set: Boolean = false, val adult: Boolean = false)

@Serializable
data class AgeResult(val ok: Boolean = false, val adult: Boolean = false, val code: String? = null)

object AgeService : AgeServicing {
    override suspend fun status(): AgeStatus =
        SupabaseProvider.client().postgrest.rpc("my_age_status").decodeAs()

    override suspend fun confirm(birthDate: LocalDate): AgeResult =
        SupabaseProvider.client().postgrest.rpc("confirm_adult", buildJsonObject {
            put("p_birth_date", birthDate.toString())
        }).decodeAs()
}

/**
 * The 18+ gate shown once after sign-in. A confirmed adult is remembered on this device, so the
 * app opens offline; the server is still asked on every start and wins if it disagrees.
 */
class AgeGateStore(
    private val service: AgeServicing = AgeService,
    private val cached: Boolean = false,
    private val remember: (Boolean) -> Unit = {},
    private val today: () -> LocalDate = { Clock.System.todayIn(TimeZone.currentSystemDefault()) },
) {
    enum class State { Checking, Needed, Adult, Underage, Error }

    var state by mutableStateOf(if (cached) State.Adult else State.Checking)
        private set
    var isSubmitting by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    suspend fun refresh() {
        if (state != State.Adult) state = State.Checking
        try {
            val s = service.status()
            apply(set = s.set, adult = s.adult)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Offline: a remembered adult keeps the app open; anyone else gets a retry.
            if (state != State.Adult) state = State.Error
        }
    }

    /** Validates the typed date, then records it on the server. */
    suspend fun submit(day: String, month: String, year: String) {
        val date = parse(day, month, year)
        if (date == null) {
            errorMessage = "Enter a real date of birth (DD MM YYYY)."
            return
        }
        isSubmitting = true
        errorMessage = null
        try {
            val r = service.confirm(date)
            when {
                r.ok -> apply(set = true, adult = r.adult)
                r.code == "ALREADY_SET" -> apply(set = true, adult = r.adult)
                else -> errorMessage = "Enter a real date of birth (DD MM YYYY)."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            errorMessage = "Couldn't save that. Check your connection and try again."
        } finally {
            isSubmitting = false
        }
    }

    private fun apply(set: Boolean, adult: Boolean) {
        state = when {
            !set -> State.Needed
            adult -> State.Adult
            else -> State.Underage
        }
        remember(state == State.Adult)
    }

    internal fun parse(day: String, month: String, year: String): LocalDate? {
        val d = day.trim().toIntOrNull() ?: return null
        val m = month.trim().toIntOrNull() ?: return null
        val y = year.trim().toIntOrNull() ?: return null
        if (y < 1900) return null
        val date = runCatching { LocalDate(y, m, d) }.getOrNull() ?: return null
        return date.takeIf { it <= today() }
    }
}

@Composable
fun AgeGateView(store: AgeGateStore, onSignOut: () -> Unit) {
    val scope = rememberCoroutineScope()
    // Plain black: the Signal shader is reserved for the sign-in hero.
    Box(Modifier.fillMaxSize().background(Rv.Background)) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = RvSpace.gutter, vertical = RvSpace.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(RvSpace.xl)) {
                RvWordmark(Modifier.padding(bottom = RvSpace.xl), width = AuthWordmarkWidth)
                when (store.state) {
                    AgeGateStore.State.Checking, AgeGateStore.State.Adult ->
                        Box(Modifier.fillMaxWidth().heightIn(min = 200.dp), contentAlignment = Alignment.Center) { RvLoader() }
                    AgeGateStore.State.Error -> {
                        StepHeader("Connection", "Signal\nLost", "We couldn't check your account. Connect to the internet and try again.")
                        RvButton("Try again", { scope.launch { store.refresh() } }, leadingSymbol = "arrow.clockwise")
                        RvButton("Sign out", onSignOut, variant = RvButtonVariant.Ghost, height = 48.dp)
                    }
                    AgeGateStore.State.Underage -> {
                        StepHeader("18+ only", "See You\nSoon", "RAVERS.IN is only for adults aged 18 and over. Your account can't be used until then.")
                        RvButton("Sign out", onSignOut, variant = RvButtonVariant.Secondary, height = 48.dp)
                    }
                    AgeGateStore.State.Needed -> BirthDateForm(store, onSignOut)
                }
            }
        }
    }
}

@Composable
private fun BirthDateForm(store: AgeGateStore, onSignOut: () -> Unit) {
    val scope = rememberCoroutineScope()
    var day by rememberSaveable { mutableStateOf("") }
    var month by rememberSaveable { mutableStateOf("") }
    var year by rememberSaveable { mutableStateOf("") }
    var confirming by remember { mutableStateOf<LocalDate?>(null) }
    val complete = day.isNotEmpty() && month.isNotEmpty() && year.length == 4
    StepHeader(
        "18+ only",
        "When Were\nYou Born?",
        "RAVERS.IN is for adults aged 18 and over. Your date of birth is saved once, can't be changed, and only your age is shown to matches.",
    )
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Text("Date of birth", style = RvType.bodyStrong, color = Rv.Text, modifier = Modifier.semantics { heading() })
        Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            DateBox("DD", day, 2, "Day", Modifier.weight(1f)) { day = it }
            DateBox("MM", month, 2, "Month", Modifier.weight(1f)) { month = it }
            DateBox("YYYY", year, 4, "Year", Modifier.weight(1.6f)) { year = it }
        }
        ErrorText(store.errorMessage)
    }
    RvButton(
        "Continue",
        {
            // A real date is read back first: it can't be changed once saved. Anything else shows its error.
            val date = store.parse(day, month, year)
            if (date != null) {
                confirming = date
            } else {
                scope.launch { store.submit(day, month, year) }
            }
        },
        enabled = complete,
        loading = store.isSubmitting,
        loadingTitle = "Checking…",
        disabledReason = if (!complete && !store.isSubmitting) "Enter your day, month and four-digit year of birth" else null,
    )
    confirming?.let { date ->
        RvConfirmDialog(
            title = "Born ${birthDateText(date)}?",
            message = "Check the date. You can't change it after this.",
            confirmTitle = "Yes, save it",
            destructive = false,
            dismissTitle = "Go back",
            onConfirm = {
                confirming = null
                scope.launch { store.submit(day, month, year) }
            },
            onDismiss = { confirming = null },
        )
    }
    Text(
        "Signed in with the wrong account?",
        style = RvType.label,
        color = Rv.TextDim,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
    RvButton("Sign out", onSignOut, variant = RvButtonVariant.Ghost, height = 48.dp, enabled = !store.isSubmitting)
}

@Composable
private fun DateBox(
    placeholder: String,
    value: String,
    length: Int,
    label: String,
    modifier: Modifier,
    onChange: (String) -> Unit,
) {
    RvTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter(Char::isDigit).take(length)) },
        modifier = modifier,
        label = label,
        placeholder = placeholder,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Next),
    )
}

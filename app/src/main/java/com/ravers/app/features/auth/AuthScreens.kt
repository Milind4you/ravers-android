package com.ravers.app.features.auth

import com.ravers.app.core.components.pressable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalAuth
import com.ravers.app.core.components.Eyebrow
import com.ravers.app.core.components.RvButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.SignalBackground
import com.ravers.app.core.components.TextAction
import com.ravers.app.core.theme.LocalReducedMotion
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvMotion
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace
import com.ravers.app.core.theme.RvType
import kotlinx.coroutines.delay

/** The RAVERSIN wordmark (transparent PNG, cropped to the lettering). */
@Composable
internal fun Wordmark(modifier: Modifier = Modifier, width: androidx.compose.ui.unit.Dp = 200.dp) {
    RvImage(
        "subscription-logo",
        modifier.width(width).height(width * 0.27f),
        contentScale = ContentScale.Crop,
        contentDescription = "RAVERS.IN",
    )
}

@Composable
fun EmailLoginView() {
    val auth = LocalAuth.current
    val isCode = auth.step == AuthViewModel.Step.Code
    val reduced = LocalReducedMotion.current
    val slide = RvMotion.tween<androidx.compose.ui.unit.IntOffset>(RvMotion.SLOW, RvMotion.Emphasized)
    val fade = RvMotion.tween<Float>(RvMotion.BASE)

    SignalBackground(Modifier.fillMaxSize().background(Rv.Background), intensity = 0.8f) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = RvSpace.xl, vertical = RvSpace.xxl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth()) {
                Wordmark(Modifier.padding(bottom = RvSpace.xxxl))
                AnimatedContent(
                    targetState = isCode,
                    transitionSpec = {
                        if (reduced) {
                            fadeIn(fade) togetherWith fadeOut(fade)
                        } else {
                            val dir = if (targetState) 1 else -1
                            (slideInHorizontally(slide) { dir * it / 5 } + fadeIn(fade)) togetherWith
                                (slideOutHorizontally(slide) { -dir * it / 5 } + fadeOut(fade))
                        }
                    },
                    label = "authStep",
                ) { codeStep ->
                    if (codeStep) CodeStep(auth) else EmailStep(auth)
                }
                val uri = androidx.compose.ui.platform.LocalUriHandler.current
                Text(
                    "You must be 18 or over. By continuing you agree to the RAVERS.IN Terms and Privacy Policy.",
                    style = RvType.bodyS,
                    color = Rv.TextDim,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = RvSpace.xxl)
                        .pressable(onClickLabel = "Open the Privacy Policy") {
                            runCatching { uri.openUri(com.ravers.app.features.profile.PRIVACY_URL) }
                        }
                        .padding(vertical = RvSpace.s),
                )
            }
        }
    }
}

@Composable
internal fun StepHeader(eyebrow: String, title: String, subtitle: String) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.m)) {
        Eyebrow(eyebrow, color = Rv.Red)
        Text(title, style = RvType.displayXL, color = Rv.Text, modifier = Modifier.semantics { heading() })
        Text(subtitle, style = RvType.body, color = Rv.TextMuted)
    }
}

@Composable
internal fun ErrorText(message: String?) {
    // Always composed so the live region exists before the message appears.
    Box(
        Modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Assertive },
    ) {
        if (message != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(RvSpace.s), verticalAlignment = Alignment.Top) {
                Icon(RvIcons.of("exclamationmark.triangle.fill"), null, tint = Rv.Red, modifier = Modifier.padding(top = 2.dp).size(16.dp))
                Text(message, style = RvType.bodyS, color = Rv.Red)
            }
        }
    }
}

@Composable
private fun EmailStep(auth: AuthViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xl)) {
        StepHeader("SIGN IN · 01/02", "WHAT'S YOUR\nEMAIL?", "We'll email you a six-digit code to sign in. No password needed.")
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            EmailField(
                text = auth.emailAddress,
                enabled = !auth.isLoading,
                error = auth.errorMessage,
                onChange = { auth.emailAddress = it },
                onGo = { auth.login() },
            )
            ErrorText(auth.errorMessage)
        }
        RvButton(
            title = "SEND CODE",
            onClick = { auth.login() },
            enabled = auth.isEmailValid,
            loading = auth.isLoading,
            leadingSymbol = "envelope.fill",
        )
    }
}

@Composable
private fun CodeStep(auth: AuthViewModel) {
    // Tick once a second for the resend countdown.
    var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            nowMs = System.currentTimeMillis()
        }
    }
    val seconds = auth.resendSecondsRemaining(nowMs)
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.xl)) {
        StepHeader(
            "SIGN IN · 02/02",
            "CHECK YOUR\nEMAIL",
            "Enter the six-digit code we sent to ${auth.pendingEmail ?: "your email"}.",
        )
        Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
            Eyebrow("VERIFICATION CODE", color = Rv.TextMuted)
            OTPTextField(
                otp = auth.otp,
                onChange = { auth.otp = it },
                enabled = !auth.isLoading,
                isError = auth.errorMessage != null,
                onSubmit = { auth.verifyCode() },
            )
            ErrorText(auth.errorMessage)
        }
        RvButton(
            title = "VERIFY & CONTINUE",
            onClick = { auth.verifyCode() },
            enabled = auth.isCodeValid,
            loading = auth.isLoading,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextAction(
                if (seconds > 0) "Resend code in ${seconds}s" else "Resend code",
                onClick = { auth.resendCode() },
                enabled = seconds == 0 && !auth.isLoading,
                color = if (seconds > 0) Rv.TextDim else Rv.Red,
            )
            Spacer(Modifier.weight(1f))
            TextAction("Change email", onClick = { auth.changeEmail() }, enabled = !auth.isLoading, color = Rv.TextMuted)
        }
    }
}

@Composable
private fun EmailField(text: String, enabled: Boolean, error: String?, onChange: (String) -> Unit, onGo: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val stroke by animateColorAsState(
        when {
            error != null -> Rv.Red
            focused -> Rv.BorderStrong
            else -> Rv.Border
        },
        RvMotion.tween(RvMotion.FAST),
        label = "emailStroke",
    )
    val shape = RvRadius.shapeS
    Column(verticalArrangement = Arrangement.spacedBy(RvSpace.s)) {
        Eyebrow("EMAIL ADDRESS", color = Rv.TextMuted)
        Row(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .clip(shape)
                .background(Rv.Surface0.copy(alpha = 0.85f))
                .border(1.dp, stroke, shape)
                .padding(horizontal = RvSpace.l),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RvSpace.m),
        ) {
            Icon(RvIcons.of("envelope"), null, tint = Rv.TextDim, modifier = Modifier.size(20.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (text.isEmpty()) Text("you@gmail.com", color = Rv.TextDim, style = RvType.titleM.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal))
                BasicTextField(
                    value = text,
                    onValueChange = onChange,
                    enabled = enabled,
                    singleLine = true,
                    textStyle = RvType.titleM.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal, color = Rv.Text),
                    cursorBrush = SolidColor(Rv.Red),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Go,
                    ),
                    keyboardActions = KeyboardActions(onGo = { onGo() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                        .semantics {
                            contentDescription = "Email address"
                            if (error != null) error(error)
                        },
                )
            }
        }
    }
}

/**
 * Segmented six-digit code input. A real [BasicTextField] owns input, so keyboard
 * suggestions, paste (long press or clipboard chip) and IME autofill keep working;
 * the six mono cells only render its value.
 */
@Composable
fun OTPTextField(
    otp: String,
    onChange: (String) -> Unit,
    enabled: Boolean = true,
    isError: Boolean = false,
    onSubmit: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    BasicTextField(
        value = TextFieldValue(otp, selection = TextRange(otp.length)),
        onValueChange = { v ->
            val cleaned = v.text.filter { it in '0'..'9' }.take(6)
            if (cleaned != otp) onChange(cleaned)
        },
        enabled = enabled,
        singleLine = true,
        textStyle = RvType.mono.copy(color = Color.Transparent),
        cursorBrush = SolidColor(Color.Transparent),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        modifier = Modifier
            .fillMaxWidth()
            .focusRequester(focus)
            .onFocusChanged { focused = it.isFocused }
            .semantics {
                contentDescription = "Six-digit verification code, ${otp.length} of 6 digits entered"
                if (isError) error("Code not accepted")
            },
        decorationBox = { inner ->
            Box {
                // The real text layout stays composed (selection, paste toolbar) but invisible.
                Box(Modifier.size(1.dp).alpha(0f)) { inner() }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(RvSpace.s)) {
                    repeat(6) { index ->
                        OtpCell(
                            digit = otp.getOrNull(index),
                            active = focused && index == minOf(otp.length, 5),
                            isError = isError,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        },
    )
}

@Composable
private fun OtpCell(digit: Char?, active: Boolean, isError: Boolean, modifier: Modifier) {
    val stroke by animateColorAsState(
        when {
            isError -> Rv.Red
            active -> Rv.Red
            digit != null -> Rv.BorderStrong
            else -> Rv.Border
        },
        RvMotion.tween(RvMotion.FAST),
        label = "otpStroke",
    )
    val shape = RvRadius.shapeS
    Box(
        modifier
            .heightIn(min = 64.dp)
            .clip(shape)
            .background(if (digit != null) Rv.Surface else Rv.Surface0.copy(alpha = 0.85f))
            .border(if (active) 1.5.dp else 1.dp, stroke, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (digit != null) {
            Text(digit.toString(), style = RvType.mono.copy(fontSize = 28.sp, lineHeight = 32.sp), color = Rv.Text, textAlign = TextAlign.Center)
        } else if (active) {
            Box(Modifier.size(width = 14.dp, height = 2.dp).background(Rv.Red))
        }
    }
}

@Composable
fun LoadingScreen() {
    // Plain background at first: the launch intro video usually covers the session restore. If it is still
    // loading after LOADER_DELAY_MS (no intro, slow restore), the brand loader shows so it never looks stuck.
    var showLoader by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(LOADER_DELAY_MS)
        showLoader = true
    }
    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.Center) {
        if (showLoader) com.ravers.app.core.components.RvLoader(color = Rv.Red, height = 32.dp)
    }
}

/** How long [LoadingScreen] stays a plain background before it shows the loader. */
private const val LOADER_DELAY_MS = 800L

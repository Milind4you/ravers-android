package com.ravers.app.features.auth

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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalAuth
import com.ravers.app.core.components.PrimaryButton
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import kotlinx.coroutines.delay

@Composable
fun EmailLoginView() {
    val auth = LocalAuth.current
    val isCode = auth.step == AuthViewModel.Step.Code
    Box(
        Modifier
            .fillMaxSize()
            .background(Brush.linearGradient(listOf(Color.Black, Color(0.25f, 0.02f, 0.04f), Color.Black)))
            .background(
                Brush.radialGradient(
                    listOf(Color.Red.copy(alpha = 0.25f), Color.Transparent),
                    center = Offset.Zero,
                    radius = 1050f,
                ),
            ),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 60.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically),
        ) {
            Text(
                if (isCode) "CHECK YOUR\nEMAIL" else "WHAT'S YOUR\nEMAIL?",
                color = Color.White,
                style = RvFont.system(46, FontWeight.Black).copy(lineHeight = 46.sp),
            )
            Text(
                if (isCode) "Enter the six-digit code sent to ${auth.pendingEmail ?: ""}."
                else "We’ll email you a six-digit code to sign in.",
                color = Color.White.copy(alpha = 0.8f),
                style = RvFont.system(21).copy(lineHeight = 28.sp),
            )
            if (isCode) {
                OTPTextField(
                    otp = auth.otp,
                    onChange = { auth.otp = it },
                    enabled = !auth.isLoading,
                    onSubmit = { auth.verifyCode() },
                )
            } else {
                EmailField(auth.emailAddress, enabled = !auth.isLoading, onChange = { auth.emailAddress = it }) {
                    auth.login()
                }
            }
            auth.errorMessage?.let { Text(it, color = Color.Red, style = RvFont.system(15)) }

            val valid = if (isCode) auth.isCodeValid else auth.isEmailValid
            PrimaryButton(
                title = when {
                    auth.isLoading -> if (auth.isSendingCode) "SENDING CODE…" else "VERIFYING…"
                    isCode -> "VERIFY & CONTINUE"
                    else -> "SEND CODE"
                },
                enabled = valid && !auth.isLoading,
                loading = auth.isLoading,
                modifier = Modifier.padding(top = 15.dp),
            ) { if (isCode) auth.verifyCode() else auth.login() }

            if (isCode) {
                // TimelineView(.periodic(by: 1)) — tick once a second for the countdown.
                var nowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(1000)
                        nowMs = System.currentTimeMillis()
                    }
                }
                val seconds = auth.resendSecondsRemaining(nowMs)
                val enabled = seconds == 0 && !auth.isLoading
                Text(
                    if (seconds > 0) "Resend code in ${seconds}s" else "Resend code",
                    color = Color.White.copy(alpha = if (seconds > 0) 0.5f else 1f),
                    style = RvFont.system(17),
                    modifier = Modifier.plainClick(enabled) { auth.resendCode() },
                )
                Text(
                    "Change email",
                    color = Color.White,
                    style = RvFont.system(17),
                    modifier = Modifier.plainClick(!auth.isLoading) { auth.changeEmail() },
                )
            }
            Column(
                Modifier.fillMaxWidth().padding(top = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("By continuing you agree to our", color = Color.White.copy(alpha = 0.65f), style = RvFont.system(13))
                Text("Terms & Privacy Policy.", color = Color.Red, style = RvFont.system(13))
            }
        }
    }
}

@Composable
private fun EmailField(text: String, enabled: Boolean, onChange: (String) -> Unit, onGo: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .height(65.dp)
            .clip(shape)
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, Color.White.copy(alpha = 0.12f), shape)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(RvIcons.of("envelope"), null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(20.dp))
        Box(Modifier.weight(1f)) {
            if (text.isEmpty()) Text("you@gmail.com", color = Color.White.copy(alpha = 0.3f), style = RvFont.system(17))
            BasicTextField(
                value = text,
                onValueChange = onChange,
                enabled = enabled,
                singleLine = true,
                textStyle = RvFont.system(17).copy(color = Color.White),
                cursorBrush = SolidColor(Color.White),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    autoCorrectEnabled = false,
                    imeAction = ImeAction.Go,
                ),
                keyboardActions = KeyboardActions(onGo = { onGo() }),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Email address" },
            )
        }
    }
}

/** Six boxes over a hidden numeric field (OTPTextField.swift). */
@Composable
fun OTPTextField(otp: String, onChange: (String) -> Unit, enabled: Boolean = true, onSubmit: () -> Unit = {}) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(Modifier.fillMaxWidth().plainClick { runCatching { focus.requestFocus() } }) {
        BasicTextField(
            value = TextFieldValue(otp, selection = TextRange(otp.length)),
            onValueChange = { v ->
                val cleaned = v.text.filter { it in '0'..'9' }.take(6)
                if (cleaned != otp) onChange(cleaned)
            },
            enabled = enabled,
            singleLine = true,
            textStyle = RvFont.system(1).copy(color = Color.Transparent),
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onSubmit() }),
            modifier = Modifier
                .matchParentSizeSafe()
                .alpha(0f)
                .focusRequester(focus)
                .semantics { contentDescription = "6-digit verification code, ${otp.length} of 6 digits entered" },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(6) { index ->
                val shape = RoundedCornerShape(16.dp)
                Box(
                    Modifier
                        .weight(1f)
                        .height(60.dp)
                        .border(1.5.dp, if (index == minOf(otp.length, 5)) Color.Red else Color.White.copy(alpha = 0.12f), shape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        otp.getOrNull(index)?.toString() ?: "",
                        style = RvFont.system(28, FontWeight.Bold),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

private fun Modifier.matchParentSizeSafe(): Modifier = this.fillMaxWidth().height(60.dp)

@Composable
fun LoadingScreen() {
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.weight(1f))
            com.ravers.app.core.components.RvImage(
                "logo",
                Modifier.size(300.dp).clip(RoundedCornerShape(10.dp)),
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
            )
            Spacer(Modifier.weight(1f))
            WaveformPulse()
            Spacer(Modifier.weight(1f))
        }
    }
}

/** Stand-in for SF Symbols' `.variableColor.iterative` on the waveform glyph. */
@Composable
private fun WaveformPulse() {
    var phase by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(180)
            phase++
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        val heights = listOf(18, 34, 52, 34, 18)
        heights.forEachIndexed { i, h ->
            val active = (phase % (heights.size + 2)).toInt() >= i
            Box(
                Modifier
                    .size(width = 7.dp, height = h.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White.copy(alpha = if (active) 1f else 0.25f)),
            )
        }
    }
}

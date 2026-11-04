package com.ravers.app.features.profile

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalPayments
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.PaymentMethod
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.features.checkout.PaymentPreferenceEditor
import kotlinx.coroutines.launch

@Composable
private fun SubpageScaffold(title: String, content: @Composable () -> Unit) {
    val nav = LocalNavigator.current
    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 440.dp).verticalScroll(rememberScrollState()).statusBarsPadding()
                .padding(horizontal = 18.dp).padding(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(40.dp).clip(CircleShape).background(Rv.Surface).border(1.dp, Rv.Border, CircleShape).plainClick { nav.pop() },
                    contentAlignment = Alignment.Center,
                ) { Icon(RvIcons.of("chevron.left"), "Back", tint = Rv.Text, modifier = Modifier.size(18.dp)) }
                Spacer(Modifier.weight(1f))
                Text(title, style = RvFont.system(16, FontWeight.ExtraBold), color = Rv.Text)
                Spacer(Modifier.weight(1f))
                Spacer(Modifier.size(40.dp))
            }
            content()
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, style = RvFont.system(13, FontWeight.ExtraBold, mono = true).copy(letterSpacing = 1.5.sp),
        color = Rv.TextMuted, modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Color.White.copy(alpha = 0.08f), shape)) { content() }
}

@Composable
private fun LinkRow(icon: ImageVector, title: String, subtitle: String? = null, tint: Color = Rv.Text, iconTint: Color = tint, onClick: () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().plainClick(onClick = onClick).padding(horizontal = 16.dp, vertical = 15.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = iconTint, modifier = Modifier.size(20.dp)) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = RvFont.system(15, FontWeight.SemiBold), color = tint)
            subtitle?.let { Text(it, style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted) }
        }
        Icon(RvIcons.of("chevron.right"), null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun RowDivider(inset: Boolean = true) = HorizontalDivider(Modifier.padding(start = if (inset) 56.dp else 0.dp), color = Rv.Border)

@Composable
fun AccountSettingsView() {
    val payments = LocalPayments.current
    val scope = rememberCoroutineScope()
    var showEditor by remember { mutableStateOf(false) }
    var editingMethod by remember { mutableStateOf<PaymentMethod?>(null) }
    LaunchedEffect(Unit) { payments.load() }

    SubpageScaffold("Accounts & Settings") {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { SectionTitle("PAYMENT METHODS") }
                Row(
                    Modifier.plainClick {
                        editingMethod = null
                        showEditor = true
                    },
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(RvIcons.of("plus"), null, tint = Rv.Red, modifier = Modifier.size(13.dp))
                    Text("Add account", style = RvFont.system(13, FontWeight.SemiBold), color = Rv.Red)
                }
            }
            if (payments.isLoading) CircularProgressIndicator(color = Rv.Red, modifier = Modifier.size(24.dp))
            payments.errorMessage?.let {
                Text(it, style = RvFont.system(13), color = Rv.TextMuted)
                Text("Retry payment preferences", color = Rv.Red, modifier = Modifier.plainClick { scope.launch { payments.load() } })
            }
            if (payments.methods.isEmpty()) {
                Card {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(RvIcons.of("creditcard"), null, tint = Rv.TextMuted, modifier = Modifier.size(28.dp))
                        Text("No payment methods yet", style = RvFont.system(14, FontWeight.SemiBold), color = Rv.Text)
                        Text(
                            "Save a UPI ID or masked card preference for checkout.",
                            style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted, textAlign = TextAlign.Center,
                        )
                    }
                }
            } else {
                Card {
                    payments.methods.forEachIndexed { index, method ->
                        Row(
                            Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    RvIcons.of(if (method.kind == PaymentMethod.Kind.UPI) "indianrupeesign.circle" else "creditcard"), null,
                                    tint = Rv.Red, modifier = Modifier.size(20.dp),
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(method.label, style = RvFont.system(15, FontWeight.SemiBold), color = Rv.Text)
                                Text(method.detail, style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted)
                            }
                            val enabled = !payments.isBusy
                            Box(
                                Modifier.size(40.dp).alpha(if (enabled) 1f else 0.4f).plainClick(enabled) {
                                    editingMethod = method
                                    showEditor = true
                                }.semantics { contentDescription = "Edit payment preference" },
                                contentAlignment = Alignment.Center,
                            ) { Icon(RvIcons.of("pencil"), null, tint = Rv.Red, modifier = Modifier.size(18.dp)) }
                            Box(
                                Modifier.size(40.dp).alpha(if (enabled) 1f else 0.4f).plainClick(enabled) { scope.launch { payments.delete(method) } }
                                    .semantics { contentDescription = "Remove payment preference" },
                                contentAlignment = Alignment.Center,
                            ) { Icon(RvIcons.of("trash"), null, tint = Rv.TextMuted, modifier = Modifier.size(18.dp)) }
                        }
                        if (index < payments.methods.lastIndex) RowDivider()
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle("ACCOUNT")
            Card {
                LinkRow(Icons.Outlined.Badge, "Personal details")
                RowDivider()
                LinkRow(Icons.Outlined.Download, "Download my data")
                RowDivider()
                LinkRow(RvIcons.of("trash"), "Delete account", tint = Rv.Red)
            }
        }
    }

    if (showEditor) PaymentPreferenceEditor(editingMethod) { showEditor = false }
}

private val faqs = listOf(
    "Where is my ticket?" to
        "Every pass you hold lives under Your Passes on the Profile tab. Open a pass to show its QR at the door — no printout needed.",
    "Can I get a refund?" to
        "Passes are non-refundable once a party is live, but you can transfer a pass to a crew member up to 24 hours before doors open.",
    "How do I change my phone number?" to
        "Head to Accounts & Settings and update your contact details. You'll verify the new number with a one-time code.",
    "A payment failed — what now?" to
        "No money leaves your account on a failed charge. Retry with another method from Accounts & Settings, or reach the crew above.",
)

private val termsText = """
By creating an account and using THE RAVERS you agree to these terms.
1. Passes & Entry. A pass grants entry to a single event for a single person, subject to the venue's age and conduct rules. Management reserves the right to refuse entry. Passes are non-transferable once scanned.
2. Payments. All charges are processed by our payment partners. Prices include applicable taxes unless stated. You are responsible for keeping your payment details accurate.
3. Conduct. We run a zero-tolerance policy on harassment and unsafe behaviour. Breaching venue or community rules may result in removal without refund and suspension of your account.
4. Content & Privacy. Photos and video may be captured at events for promotion. Your personal data is handled per our Privacy Policy.
5. Changes. Events may be rescheduled or cancelled. In the event of a cancellation you will be offered a credit or refund to the original payment method.
6. Liability. THE RAVERS is not liable for personal belongings, or for injury arising from misuse of a venue or its facilities.
These terms may be updated from time to time. Continued use of the app means you accept the current version.
""".trimIndent()

private val privacyText = """
We collect only what we need to get you into the party: your name, contact details, the passes you hold and how you use the app.
We never sell your data. Payment details are tokenised by our payment partners and are not stored on our servers. You can request export or deletion of your data at any time from Accounts & Settings, or by emailing support@theravers.app.
Location is used only to surface nearby parties and drops, and only while the app is in use. You can turn this off in your device settings at any time.
""".trimIndent()

@Composable
fun HelpSupportView() {
    var openSection by rememberSaveable { mutableStateOf<String?>(null) }
    fun toggle(title: String) {
        openSection = if (openSection == title) null else title
    }

    SubpageScaffold("Help & Support") {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("We've got you.", style = RvFont.system(24, FontWeight.ExtraBold), color = Rv.Text)
            Text(
                "Trouble with a pass, an order or your account? Reach the crew below or scan the common questions — most answers are a tap away.",
                style = RvFont.system(14), color = Rv.TextMuted,
            )
        }
        Card {
            LinkRow(RvIcons.of("bubble.left.and.bubble.right.fill"), "Live chat", "Typically replies in a few minutes", iconTint = Rv.Red)
            RowDivider()
            LinkRow(RvIcons.of("envelope.fill"), "Email us", "support@theravers.app", iconTint = Rv.Red)
            RowDivider()
            LinkRow(RvIcons.of("phone.fill"), "Call the crew", "Mon–Sun · 10am to 2am IST", iconTint = Rv.Red)
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle("COMMON QUESTIONS")
            Card {
                faqs.forEachIndexed { index, (q, a) ->
                    Expandable(q, a, openSection == q) { toggle(q) }
                    if (index < faqs.lastIndex) RowDivider(inset = false)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle("LEGAL")
            Card {
                Expandable("Terms & Conditions", termsText, openSection == "Terms & Conditions") { toggle("Terms & Conditions") }
                RowDivider(inset = false)
                Expandable("Privacy Policy", privacyText, openSection == "Privacy Policy") { toggle("Privacy Policy") }
            }
            Text(
                "THE RAVERS · v1.0 · Made for the night",
                style = RvFont.system(11, FontWeight.SemiBold, mono = true).copy(letterSpacing = 1.sp),
                color = Rv.TextMuted, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
    }
}

@Composable
private fun Expandable(title: String, body: String, isOpen: Boolean, onToggle: () -> Unit) {
    val rotation by animateFloatAsState(if (isOpen) 180f else 0f, label = "chevron")
    Column {
        Row(
            Modifier.fillMaxWidth().plainClick(onClick = onToggle).padding(horizontal = 16.dp, vertical = 15.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = RvFont.system(15, FontWeight.SemiBold), color = Rv.Text, modifier = Modifier.weight(1f))
            Icon(RvIcons.of("chevron.down"), null, tint = Rv.TextMuted, modifier = Modifier.size(18.dp).rotate(rotation))
        }
        AnimatedVisibility(isOpen) {
            Text(
                body, style = RvFont.system(13), color = Rv.TextMuted,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp),
            )
        }
    }
}

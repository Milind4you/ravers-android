package com.ravers.app.features.profile

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.filled.MicExternalOn
import androidx.compose.material.icons.outlined.MarkEmailUnread
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.ravers.app.app.LocalAuth
import com.ravers.app.app.LocalNavigator
import com.ravers.app.app.LocalProfile
import com.ravers.app.app.LocalVault
import com.ravers.app.app.Route
import com.ravers.app.core.components.RvIcons
import com.ravers.app.core.components.RvImage
import com.ravers.app.core.components.plainClick
import com.ravers.app.core.model.UpcomingPass
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvFont
import com.ravers.app.features.ProfileViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileView() {
    val vault = LocalVault.current
    val model = LocalProfile.current
    val auth = LocalAuth.current
    val nav = LocalNavigator.current
    var ticket by remember { mutableStateOf<UpcomingPass?>(null) }

    LaunchedEffect(Unit) { model.load(forceRefresh = true) }

    Box(Modifier.fillMaxSize().background(Rv.Background), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .widthIn(max = 440.dp)
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(top = 12.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            if (model.isLoading) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = Rv.Red, strokeWidth = 2.dp)
                    Text("Loading your profile…", style = RvFont.system(13, FontWeight.Medium), color = Rv.TextMuted)
                }
            }
            Header(model) { nav.push(Route.EditProfile) }
            val email = model.profile?.email?.trim().orEmpty()
            val phone = model.profile?.phone?.trim().orEmpty()
            if (email.isEmpty() || phone.isEmpty()) EmailPrompt(email, phone) { nav.push(Route.EditProfile) }

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("${model.profile?.partiesCount ?: 0}", "PARTIES", Modifier.weight(1f))
                StatCard("${vault.count}", "PIECES\nOWNED", Modifier.weight(1f))
                StatCard("${model.profile?.crewCount ?: 0}", "CREW", Modifier.weight(1f))
            }
            if (model.upcomingPasses.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionTitle("UPCOMING")
                    model.upcomingPasses.forEach { UpcomingRow(it) { ticket = it } }
                }
            }
            HostRaveCard(model) { nav.push(Route.HostRave) }
            SettingsCard(model)
            MenuList(model) { title ->
                when (title) {
                    "Help & Support" -> nav.push(Route.HelpSupport)
                    "Accounts & Settings" -> nav.push(Route.AccountSettings)
                }
            }
            Box(
                Modifier.padding(top = 4.dp).fillMaxWidth().height(52.dp)
                    .border(1.dp, Rv.Red.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                    .clip(RoundedCornerShape(16.dp))
                    .plainClick { auth.signOut() },
                contentAlignment = Alignment.Center,
            ) { Text("Sign out", style = RvFont.system(15, FontWeight.Bold), color = Rv.Red) }
        }
    }

    model.errorMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { model.errorMessage = null },
            confirmButton = { TextButton({ model.errorMessage = null }) { Text("OK") } },
            title = { Text("Profile sync issue") },
            text = { Text(message) },
        )
    }
    ticket?.let { pass ->
        ModalBottomSheet(onDismissRequest = { ticket = null }, containerColor = Rv.Background) { TicketQRView(pass) }
    }
}

@Composable
private fun Header(model: ProfileViewModel, onEdit: () -> Unit) {
    val firstName = model.profile?.displayName?.split(" ")?.firstOrNull()?.takeIf { it.isNotEmpty() }
        ?.let { it.take(1).uppercase() + it.drop(1).lowercase() }
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Hey${firstName?.let { ", $it" } ?: ""}!", style = RvFont.system(26, FontWeight.ExtraBold), color = Rv.Text)
            Row(Modifier.plainClick(onClick = onEdit), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Edit Profile", style = RvFont.system(13, FontWeight.SemiBold), color = Rv.Red)
                Icon(RvIcons.of("chevron.right"), null, tint = Rv.Red, modifier = Modifier.size(14.dp))
            }
        }
        Box(
            Modifier.size(52.dp).clip(CircleShape).background(Rv.Surface).border(1.dp, Rv.Border, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            val profile = model.profile
            if (profile?.primaryPhoto != null || !profile?.avatarName.isNullOrEmpty()) {
                RvImage(profile?.avatarName, Modifier.matchParentSize(), bytes = profile?.primaryPhoto, fallback = {
                    Icon(RvIcons.of("person.fill"), null, tint = Rv.TextMuted, modifier = Modifier.size(24.dp))
                })
            } else {
                Icon(RvIcons.of("person.fill"), null, tint = Rv.TextMuted, modifier = Modifier.size(24.dp))
            }
        }
    }
}

@Composable
private fun EmailPrompt(email: String, phone: String, onClick: () -> Unit) {
    val hasContact = email.isNotEmpty() || phone.isNotEmpty()
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Rv.Red.copy(alpha = 0.12f)).border(1.dp, Rv.Red.copy(alpha = 0.35f), shape)
            .plainClick(onClick = onClick).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (hasContact) RvIcons.of("envelope.fill") else Icons.Outlined.MarkEmailUnread, null, tint = Rv.Red, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (hasContact) email.ifEmpty { phone } else "Get tickets on email!",
                style = RvFont.system(15, FontWeight.Bold), color = Rv.Text, maxLines = 1,
            )
            Text(
                if (hasContact) (if (email.isNotEmpty() && phone.isNotEmpty()) phone else "Tap to edit your contact details") else "Add your email address",
                style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted,
            )
        }
        Icon(RvIcons.of("chevron.right"), null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun StatCard(value: String, label: String, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.height(96.dp).clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
    ) {
        Text(value, style = RvFont.system(30, FontWeight.ExtraBold), color = Rv.Text)
        Text(label, style = RvFont.system(11, FontWeight.SemiBold, mono = true).copy(letterSpacing = 1.5.sp), color = Rv.TextMuted, textAlign = TextAlign.Center)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = RvFont.system(18, FontWeight.ExtraBold), color = Rv.Text, modifier = Modifier.fillMaxWidth())
}

@Composable
private fun UpcomingRow(pass: UpcomingPass, onShowQR: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Rv.Border, shape).padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RvImage(pass.imageName, Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(pass.eventName, style = RvFont.system(17, FontWeight.Bold), color = Rv.Text)
            Text("${pass.dateText} · ${pass.tier}", style = RvFont.system(13, FontWeight.Normal, mono = true), color = Rv.TextMuted)
        }
        Box(Modifier.size(44.dp).plainClick(onClick = onShowQR), contentAlignment = Alignment.Center) {
            Icon(RvIcons.of("qrcode"), "Show QR", tint = Rv.Text, modifier = Modifier.size(24.dp))
        }
    }
}

@Composable
private fun HostRaveCard(model: ProfileViewModel, onClick: () -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val enabled = model.profile != null && !model.isLoading
    Row(
        Modifier.fillMaxWidth().clip(shape)
            .background(Brush.horizontalGradient(listOf(Rv.Surface, Rv.Red.copy(alpha = 0.11f))))
            .border(1.dp, Rv.Red.copy(alpha = 0.32f), shape)
            .alpha(if (enabled) 1f else 0.6f)
            .plainClick(enabled, onClick)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(88.dp).clip(RoundedCornerShape(17.dp)).background(Rv.Red.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.MicExternalOn, null, tint = Rv.Red, modifier = Modifier.size(32.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("HOST A RAVE", style = RvFont.system(17, FontWeight.ExtraBold, mono = true).copy(letterSpacing = 0.8.sp), color = Rv.Text)
            Text(
                if (model.profile?.isHostingRave == true) "Your rave is live in Party." else "Share a party with the Raverse community.",
                style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted,
            )
        }
        Icon(RvIcons.of("chevron.right"), null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun MenuList(model: ProfileViewModel, onTap: (String) -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Color.White.copy(alpha = 0.08f), shape)) {
        model.menuItems.forEachIndexed { index, item ->
            Row(
                Modifier.fillMaxWidth().plainClick { onTap(item.title) }.padding(horizontal = 16.dp, vertical = 15.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) {
                    Icon(RvIcons.of(item.icon), null, tint = Rv.Text, modifier = Modifier.size(20.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(item.title, style = RvFont.system(15, FontWeight.SemiBold), color = Rv.Text)
                    item.subtitle?.let { Text(it, style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted) }
                }
                item.badge?.let {
                    Text(
                        it, style = RvFont.system(10, FontWeight.Bold), color = Rv.Red,
                        modifier = Modifier.clip(CircleShape).background(Rv.Red.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
                Icon(RvIcons.of("chevron.right"), null, tint = Rv.TextMuted, modifier = Modifier.size(16.dp))
            }
            if (index < model.menuItems.lastIndex) HorizontalDivider(Modifier.padding(start = 56.dp), color = Rv.Border)
        }
    }
}

@Composable
private fun SettingsCard(model: ProfileViewModel) {
    var privacyOpen by rememberSaveable { mutableStateOf(false) }
    var notificationsOpen by rememberSaveable { mutableStateOf(false) }
    // `.onChange(of: model.settings)` — every toggle schedules one debounced save.
    fun set(update: () -> Unit) {
        update()
        model.scheduleSettingsSave()
    }
    val shape = RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(Rv.Surface).border(1.dp, Color.White.copy(alpha = 0.08f), shape)) {
        Disclosure(Icons.Outlined.Security, "Privacy", "Ghost mode, visibility & attendance", privacyOpen, { privacyOpen = !privacyOpen }) {
            ToggleRow("Ghost mode", "Hide your profile from Partner discovery", model.ghostMode) { set { model.ghostMode = it } }
            ToggleRow("Show my area", "Partners see your neighbourhood, never your address", model.showMyArea) { set { model.showMyArea = it } }
            ToggleRow("Share attendance", "Crew can see which parties you hold passes for", model.shareAttendance) { set { model.shareAttendance = it } }
            if (model.ghostMode) {
                Text(
                    "YOU ARE INVISIBLE ON PARTNER RIGHT NOW",
                    style = RvFont.system(11, FontWeight.SemiBold, mono = true).copy(letterSpacing = 1.sp), color = Rv.Red,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
            }
        }
        HorizontalDivider(color = Rv.Border)
        Disclosure(RvIcons.of("bell"), "Notifications", "Drops, party alerts & sync requests", notificationsOpen, { notificationsOpen = !notificationsOpen }) {
            ToggleRow("Drops", "New hardware and apparel releases", model.notifyDrops) { set { model.notifyDrops = it } }
            ToggleRow("Party alerts", "New parties near you and lineup changes", model.notifyPartyAlerts) { set { model.notifyPartyAlerts = it } }
            ToggleRow("Sync requests", "When someone wants you in their crew", model.notifySyncRequests) { set { model.notifySyncRequests = it } }
        }
    }
}

@Composable
private fun Disclosure(
    icon: ImageVector, title: String, subtitle: String, isOpen: Boolean, onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    val rotation by animateFloatAsState(if (isOpen) 180f else 0f, label = "chevron")
    Column {
        Row(
            Modifier.fillMaxWidth().plainClick(onClick = onToggle).padding(horizontal = 16.dp, vertical = 15.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(26.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Rv.Text, modifier = Modifier.size(20.dp)) }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = RvFont.system(15, FontWeight.SemiBold), color = Rv.Text)
                Text(subtitle, style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted)
            }
            Icon(RvIcons.of("chevron.down"), null, tint = Rv.TextMuted, modifier = Modifier.size(18.dp).rotate(rotation))
        }
        AnimatedVisibility(isOpen) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
        }
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = RvFont.system(15, FontWeight.SemiBold), color = Rv.Text)
            Text(subtitle, style = RvFont.system(12, FontWeight.Medium), color = Rv.TextMuted)
        }
        Switch(
            checked, onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Rv.Red, checkedThumbColor = Color.White, checkedBorderColor = Rv.Red),
        )
    }
}

@Composable
private fun TicketQRView(pass: UpcomingPass) {
    val qr = remember(pass.code) { qrBitmap(pass.code) }
    Column(
        Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp).padding(bottom = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(pass.eventName, style = RvFont.system(22, FontWeight.ExtraBold), color = Rv.Text)
            Text("${pass.dateText} · ${pass.tier}", style = RvFont.system(14, FontWeight.Normal, mono = true), color = Rv.TextMuted)
        }
        Box(Modifier.clip(RoundedCornerShape(20.dp)).background(Color.White).padding(20.dp)) {
            Image(qr.asImageBitmap(), "QR code", Modifier.size(220.dp), filterQuality = FilterQuality.None)
        }
        Text(pass.code, style = RvFont.system(15, FontWeight.SemiBold, mono = true).copy(letterSpacing = 2.sp), color = Rv.Text)
        Text("Show this at the door to be scanned", style = RvFont.system(13, FontWeight.Medium), color = Rv.TextMuted)
    }
}

/** CIFilter.qrCodeGenerator equivalent (correction level M). */
private fun qrBitmap(text: String): Bitmap {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0))
    val bmp = Bitmap.createBitmap(matrix.width, matrix.height, Bitmap.Config.ARGB_8888)
    for (x in 0 until matrix.width) for (y in 0 until matrix.height) {
        bmp.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    }
    return bmp
}

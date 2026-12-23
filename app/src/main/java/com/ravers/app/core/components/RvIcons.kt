package com.ravers.app.core.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The RAVERS icon set: outline, 1.75 stroke, round caps and joins, 24 grid (docs/design-system-2b.md).
 * 2b adds filled tab icons for the selected state, and Settings, Cart and Heart.
 * Use 16 beside 12–14 text, 20 beside 16 text, 22–24 in bars and nav. Tint with `Icon(..., tint = ...)`.
 */
object RvIconSet {
    private fun stroke(name: String, d: String, filled: Boolean = false): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            addPath(
                pathData = addPathNodes(d),
                fill = if (filled) SolidColor(Color.White) else null,
                stroke = SolidColor(Color.White),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }.build()

    /** One path of a multi-part icon: [fill] paints its inside, [evenOdd] punches overlaps and holes out. */
    private class Part(val d: String, val fill: Boolean, val evenOdd: Boolean = false)

    /** A 24-grid icon built from several parts, each stroked at 1.75 with round caps and joins. */
    private fun parts(name: String, vararg parts: Part): ImageVector =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            parts.forEach {
                addPath(
                    pathData = addPathNodes(it.d),
                    pathFillType = if (it.evenOdd) PathFillType.EvenOdd else PathFillType.NonZero,
                    fill = if (it.fill) SolidColor(Color.White) else null,
                    stroke = SolidColor(Color.White),
                    strokeLineWidth = 1.75f,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    /** An 8-tooth gear outline around a 3-radius hub, centred on the 24 grid. */
    private fun gearPath(teeth: Int = 8, outer: Double = 9.5, root: Double = 6.75): String {
        fun f(v: Double) = String.format(Locale.US, "%.2f", v)
        fun pt(a: Double, r: Double) = "${f(12 + r * cos(a))} ${f(12 + r * sin(a))}"
        val step = 2 * PI / teeth
        val tip = step * 0.17 // half the tooth's width at the tip
        val base = step * 0.26 // half the tooth's width at the root
        val sb = StringBuilder()
        for (i in 0 until teeth) {
            val a = step * i - PI / 2
            sb.append(if (i == 0) "M" else "L").append(pt(a - base, root))
            sb.append("L").append(pt(a - tip, outer))
            sb.append("L").append(pt(a + tip, outer))
            sb.append("L").append(pt(a + base, root))
            sb.append("A${f(root)} ${f(root)} 0 0 1 ").append(pt(a + step - base, root))
        }
        return sb.append("ZM9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0").toString()
    }

    private const val TICKET = "M4 7h16v3a2 2 0 0 0 0 4v3H4v-3a2 2 0 0 0 0-4z"
    private const val RINGS = "M4 12a5 5 0 1 0 10 0a5 5 0 1 0 -10 0M10 12a5 5 0 1 0 10 0a5 5 0 1 0 -10 0"
    private const val BAG = "M5 8h14l-1 12H6z"
    private const val BAG_HANDLE = "M9 8V6a3 3 0 0 1 6 0v2"
    private const val WALLET = "M3 8a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z"
    private const val PERSON = "M8 9a4 4 0 1 0 8 0a4 4 0 1 0 -8 0M4.5 20c1.5-3.6 4.3-5 7.5-5s6 1.4 7.5 5"

    val Party by lazy { stroke("party", TICKET) }
    val Partner by lazy { stroke("partner", RINGS) }
    val Shop by lazy { stroke("shop", "${BAG}$BAG_HANDLE") }
    val Vault by lazy { stroke("vault", "${WALLET}M15 12.5h3") }
    val Profile by lazy { stroke("profile", PERSON) }

    // Selected tab icons (2b): the same outlines, filled. Holes are punched with even-odd so the
    // shapes still read at 24dp: the rings' overlap, the wallet's card slot.
    val PartyFilled by lazy { parts("partyFilled", Part(TICKET, fill = true)) }
    val PartnerFilled by lazy { parts("partnerFilled", Part(RINGS, fill = true, evenOdd = true)) }
    val ShopFilled by lazy { parts("shopFilled", Part(BAG, fill = true), Part(BAG_HANDLE, fill = false)) }
    val VaultFilled by lazy {
        parts("vaultFilled", Part("${WALLET}M14.6 10.9h3.3a1.6 1.6 0 0 1 0 3.2h-3.3a1.6 1.6 0 0 1 0-3.2z", fill = true, evenOdd = true))
    }
    val ProfileFilled by lazy { parts("profileFilled", Part("${PERSON}z", fill = true)) }

    // Header icons (2b).
    val Settings by lazy { stroke("settings", gearPath()) }
    /** Cart: a shopping bag with a drawstring opening, distinct from the Shop tab's bag. */
    val Cart by lazy { stroke("cart", "M6.5 3.5h11l2.5 4V19a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V7.5zM4 7.5h16M15.5 11a3.5 3.5 0 0 1-7 0") }
    val Search by lazy { stroke("search", "M5 11a6 6 0 1 0 12 0a6 6 0 1 0 -12 0M20 20l-4.5-4.5") }
    val Back by lazy { stroke("back", "M15 5l-7 7 7 7") }
    val Close by lazy { stroke("close", "M6 6l12 12M18 6L6 18") }
    val Expand by lazy { stroke("expand", "M6 9l6 6 6-6") }
    val Collapse by lazy { stroke("collapse", "M6 15l6-6 6 6") }
    val ChevronRight by lazy { stroke("chevronRight", "M9 5l7 7-7 7") }
    val Share by lazy { stroke("share", "M12 15V4M7.5 8.5L12 4l4.5 4.5M5 13v7h14v-7") }
    val Save by lazy { stroke("save", "M12 20s-7-4.5-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.5-7 10-7 10z") }
    /** Saved state: the same heart, filled. */
    val SaveFilled by lazy { stroke("saveFilled", "M12 20s-7-4.5-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.5-7 10-7 10z", filled = true) }
    val Qr by lazy { stroke("qr", "M4 4h6v6H4zM14 4h6v6h-6zM4 14h6v6H4zM14 14h2v2h-2zM18 18h2v2h-2zM18 14h2M14 20h2") }
    val Brightness by lazy { stroke("brightness", "M8 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0M12 2v2M12 20v2M2 12h2M20 12h2M5 5l1.5 1.5M17.5 17.5L19 19M5 19l1.5-1.5M17.5 6.5L19 5") }
    val Done by lazy { stroke("done", "M5 12l5 5 9-10") }
    val Add by lazy { stroke("add", "M12 5v14M5 12h14") }
    val Remove by lazy { stroke("remove", "M5 12h14") }
    val Venue by lazy { stroke("venue", "M12 21s-6-5.5-6-11a6 6 0 0 1 12 0c0 5.5-6 11-6 11zM10 10a2 2 0 1 0 4 0a2 2 0 1 0 -4 0") }
    val Info by lazy { stroke("info", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0M12 11v5M12 8h.01") }
    val Warning by lazy { stroke("warning", "M12 4l9 16H3zM12 10v4M12 17h.01") }
    val Offline by lazy { stroke("offline", "M3 3l18 18M8.5 16.5a5 5 0 0 1 7 0M5 13a10 10 0 0 1 5-2.7M12 20h.01") }
    val Date by lazy { stroke("date", "M4 6h16v14H4zM4 10h16M8 3v4M16 3v4") }
    val Time by lazy { stroke("time", "M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0M12 7v5l3 2") }
    val Filter by lazy { stroke("filter", "M4 6h16M7 12h10M10 18h4") }
    val SendNearby by lazy { stroke("sendNearby", "M4 12l16-8-6 16-2-6z") }
    val Lock by lazy { stroke("lock", "M6 11h12v9H6zM9 11V8a3 3 0 0 1 6 0v3") }

    /** Symbol name → icon. Names are "rv.<name>" for the 2a set; common SF names are routed here too. */
    val map: Map<String, ImageVector> by lazy {
        mapOf(
            "rv.party" to Party, "rv.partner" to Partner, "rv.shop" to Shop, "rv.vault" to Vault, "rv.profile" to Profile,
            "rv.search" to Search, "rv.back" to Back, "rv.close" to Close, "rv.expand" to Expand, "rv.collapse" to Collapse,
            "rv.chevron.right" to ChevronRight, "rv.share" to Share, "rv.save" to Save, "rv.save.fill" to SaveFilled,
            "rv.qr" to Qr, "rv.brightness" to Brightness, "rv.done" to Done, "rv.add" to Add, "rv.remove" to Remove,
            "rv.venue" to Venue, "rv.info" to Info, "rv.warning" to Warning, "rv.offline" to Offline, "rv.date" to Date,
            "rv.time" to Time, "rv.filter" to Filter, "rv.send" to SendNearby,
            "rv.settings" to Settings, "rv.cart" to Cart, "rv.heart" to SaveFilled,
            "rv.party.fill" to PartyFilled, "rv.partner.fill" to PartnerFilled, "rv.shop.fill" to ShopFilled,
            "rv.vault.fill" to VaultFilled, "rv.profile.fill" to ProfileFilled,
            // Legacy SF names that have a 2a equivalent.
            "ticket" to Party, "ticket.fill" to Party,
            "bag" to Shop, "bag.fill" to Shop,
            "magnifyingglass" to Search,
            "chevron.left" to Back, "arrow.left" to Back,
            "xmark" to Close,
            "chevron.down" to Expand, "chevron.up" to Collapse, "chevron.right" to ChevronRight,
            "square.and.arrow.up" to Share,
            "heart" to Save, "heart.fill" to SaveFilled, "bookmark" to Save, "bookmark.fill" to SaveFilled,
            "qrcode" to Qr,
            "sun.max" to Brightness, "sun.max.fill" to Brightness,
            "checkmark" to Done,
            "plus" to Add, "minus" to Remove,
            "mappin" to Venue, "mappin.and.ellipse" to Venue,
            "info.circle" to Info,
            "exclamationmark.triangle" to Warning, "exclamationmark.triangle.fill" to Warning,
            "wifi.slash" to Offline,
            "calendar" to Date, "clock" to Time,
            "slider.horizontal.3" to Filter, "line.3.horizontal.decrease" to Filter,
            "location" to SendNearby, "location.fill" to SendNearby, "paperplane.fill" to SendNearby,
            "person" to Profile, "person.circle" to Profile, "person.crop.circle" to Profile,
        )
    }
}

/** Maps the SF Symbol names used by the iOS screens to icons: the 2a set first, then Material fallbacks. */
object RvIcons {
    // Direct handles to the 2a set.
    val Party get() = RvIconSet.Party
    val Partner get() = RvIconSet.Partner
    val Shop get() = RvIconSet.Shop
    val Vault get() = RvIconSet.Vault
    val Profile get() = RvIconSet.Profile
    val Search get() = RvIconSet.Search
    val Back get() = RvIconSet.Back
    val Close get() = RvIconSet.Close
    val Expand get() = RvIconSet.Expand
    val ChevronRight get() = RvIconSet.ChevronRight
    val Share get() = RvIconSet.Share
    val Save get() = RvIconSet.Save
    val SaveFilled get() = RvIconSet.SaveFilled
    val Qr get() = RvIconSet.Qr
    val Brightness get() = RvIconSet.Brightness
    val Done get() = RvIconSet.Done
    val Add get() = RvIconSet.Add
    val Remove get() = RvIconSet.Remove
    val Venue get() = RvIconSet.Venue
    val Info get() = RvIconSet.Info
    val Warning get() = RvIconSet.Warning
    val Offline get() = RvIconSet.Offline
    val Date get() = RvIconSet.Date
    val Time get() = RvIconSet.Time
    val Filter get() = RvIconSet.Filter
    val SendNearby get() = RvIconSet.SendNearby
    val Settings get() = RvIconSet.Settings
    val Cart get() = RvIconSet.Cart
    /** Filled heart: the Save path, filled (saved state, the sign-off's red heart). */
    val Heart get() = RvIconSet.SaveFilled
    val PartyFilled get() = RvIconSet.PartyFilled
    val PartnerFilled get() = RvIconSet.PartnerFilled
    val ShopFilled get() = RvIconSet.ShopFilled
    val VaultFilled get() = RvIconSet.VaultFilled
    val ProfileFilled get() = RvIconSet.ProfileFilled

    private val map: Map<String, ImageVector> = mapOf(
        // Tabs
        "person.2" to Icons.Outlined.People,
        "person.2.fill" to Icons.Filled.People,
        "waveform" to Icons.Filled.GraphicEq,
        "house" to Icons.Outlined.Home,
        "house.fill" to Icons.Filled.Home,
        "lock.square" to Icons.Outlined.Lock,
        "lock.fill" to RvIconSet.Lock,
        "lock" to RvIconSet.Lock,
        "rv.lock" to RvIconSet.Lock,
        "lock.open" to Icons.Outlined.LockOpen,
        "person.circle" to Icons.Outlined.AccountCircle,
        "person.crop.circle" to Icons.Outlined.AccountCircle,
        "person.crop.circle.fill" to Icons.Filled.AccountCircle,
        "person" to Icons.Outlined.Person,
        "person.fill" to Icons.Filled.Person,
        // Categories
        "square.grid.2x2.fill" to Icons.Filled.GridView,
        "hat.cap.fill" to Icons.Filled.Face,
        "tshirt.fill" to Icons.Filled.Checkroom,
        "tshirt" to Icons.Outlined.Checkroom,
        "hanger" to Icons.Outlined.Checkroom,
        "coat.fill" to Icons.Filled.Checkroom,
        "shoe.fill" to Icons.Filled.DirectionsWalk,
        "eyeglasses" to Icons.Outlined.Visibility,
        // Common actions
        "bookmark" to Icons.Outlined.BookmarkBorder,
        "bookmark.fill" to Icons.Filled.Bookmark,
        "heart" to Icons.Outlined.FavoriteBorder,
        "heart.fill" to Icons.Filled.Favorite,
        "xmark" to Icons.Filled.Close,
        "xmark.circle.fill" to Icons.Filled.Cancel,
        "chevron.left" to Icons.AutoMirrored.Filled.ArrowBack,
        "chevron.right" to Icons.Filled.ChevronRight,
        "chevron.down" to Icons.Filled.ExpandMore,
        "chevron.up" to Icons.Filled.ExpandLess,
        "plus" to Icons.Filled.Add,
        "minus" to Icons.Filled.Remove,
        "trash" to Icons.Outlined.Delete,
        "pencil" to Icons.Outlined.Edit,
        "square.and.pencil" to Icons.Outlined.Edit,
        "checkmark" to Icons.Filled.Check,
        "checkmark.circle.fill" to Icons.Filled.CheckCircle,
        "checkmark.seal.fill" to Icons.Filled.Verified,
        "magnifyingglass" to Icons.Filled.Search,
        "bell" to Icons.Outlined.Notifications,
        "bell.fill" to Icons.Filled.Notifications,
        "envelope" to Icons.Outlined.Email,
        "envelope.fill" to Icons.Filled.Email,
        "phone" to Icons.Outlined.Phone,
        "phone.fill" to Icons.Filled.Phone,
        "iphone" to Icons.Outlined.Smartphone,
        "mappin" to Icons.Outlined.Place,
        "mappin.and.ellipse" to Icons.Outlined.Place,
        "location" to Icons.Outlined.NearMe,
        "location.fill" to Icons.Filled.NearMe,
        "calendar" to Icons.Outlined.CalendarMonth,
        "clock" to Icons.Outlined.Schedule,
        "ticket" to Icons.Outlined.ConfirmationNumber,
        "ticket.fill" to Icons.Filled.ConfirmationNumber,
        "gift" to Icons.Outlined.CardGiftcard,
        "questionmark.circle" to Icons.AutoMirrored.Filled.HelpOutline,
        "gearshape" to Icons.Outlined.Settings,
        "gearshape.fill" to Icons.Filled.Settings,
        "creditcard" to Icons.Outlined.CreditCard,
        "indianrupeesign.circle" to Icons.Outlined.CurrencyRupee,
        "bag" to Icons.Outlined.ShoppingBag,
        "key" to Icons.Outlined.Key,
        "bag.fill" to Icons.Filled.ShoppingBag,
        "cart" to Icons.Outlined.ShoppingCart,
        "shippingbox" to Icons.Outlined.LocalShipping,
        "shippingbox.fill" to Icons.Filled.LocalShipping,
        "qrcode" to Icons.Filled.QrCode2,
        "camera" to Icons.Outlined.PhotoCamera,
        "camera.fill" to Icons.Filled.PhotoCamera,
        "photo" to Icons.Outlined.Image,
        "photo.on.rectangle" to Icons.Outlined.Collections,
        "message" to Icons.AutoMirrored.Outlined.Chat,
        "message.fill" to Icons.AutoMirrored.Filled.Chat,
        "bubble.left.and.bubble.right" to Icons.Outlined.Forum,
        "bubble.left.and.bubble.right.fill" to Icons.Filled.Forum,
        "paperplane.fill" to Icons.AutoMirrored.Filled.Send,
        "arrow.up.circle.fill" to Icons.Filled.ArrowCircleUp,
        "arrow.clockwise" to Icons.Filled.Refresh,
        "arrow.right" to Icons.AutoMirrored.Filled.ArrowBack,
        "rectangle.portrait.and.arrow.right" to Icons.AutoMirrored.Filled.Logout,
        "eye.slash" to Icons.Outlined.VisibilityOff,
        "eye" to Icons.Outlined.Visibility,
        "sparkles" to Icons.Filled.AutoAwesome,
        "star" to Icons.Outlined.StarOutline,
        "star.fill" to Icons.Filled.Star,
        "tray" to Icons.Outlined.Inbox,
        "music.note" to Icons.Filled.MusicNote,
        "music.mic" to Icons.Filled.Mic,
        "mic.fill" to Icons.Filled.Mic,
        "play.fill" to Icons.Filled.PlayArrow,
        "pause.fill" to Icons.Filled.Pause,
        "face.smiling" to Icons.Outlined.EmojiEmotions,
        "headphones" to Icons.Filled.Headphones,
        "flame.fill" to Icons.Filled.LocalFireDepartment,
        "bolt.fill" to Icons.Filled.Bolt,
        "shield" to Icons.Outlined.Shield,
        "shield.fill" to Icons.Filled.Shield,
        "hand.raised" to Icons.Outlined.PanTool,
        "info.circle" to Icons.Outlined.Info,
        "exclamationmark.triangle" to Icons.Outlined.Warning,
        "exclamationmark.triangle.fill" to Icons.Filled.Warning,
        "ellipsis" to Icons.Filled.MoreHoriz,
        "slider.horizontal.3" to Icons.Filled.Tune,
        "megaphone" to Icons.Outlined.Campaign,
        "party.popper" to Icons.Filled.Celebration,
        "doc.text" to Icons.Outlined.Description,
        "square.and.arrow.up" to Icons.Outlined.Share,
        "globe" to Icons.Outlined.Language,
        "wifi.slash" to Icons.Filled.WifiOff,
        "person.badge.plus" to Icons.Outlined.PersonAdd,
        "person.3" to Icons.Outlined.Groups,
        "person.3.fill" to Icons.Filled.Groups,
        "hourglass" to Icons.Outlined.HourglassEmpty,
        "circle" to Icons.Outlined.Circle,
    )

    private val labels = mapOf(
        "chevron.left" to "Back", "xmark" to "Close", "xmark.circle.fill" to "Clear",
        "heart" to "Add to wishlist", "heart.fill" to "Remove from wishlist",
        "bookmark" to "Save", "bookmark.fill" to "Saved", "plus" to "Increase", "minus" to "Decrease",
        "trash" to "Remove", "ellipsis" to "More options", "magnifyingglass" to "Search",
        "bag" to "Bag", "square.and.arrow.up" to "Share", "qrcode" to "Show QR code",
        "pencil" to "Edit", "square.and.pencil" to "Edit", "camera" to "Change photo", "camera.fill" to "Change photo",
        "paperplane.fill" to "Send", "arrow.up.circle.fill" to "Send", "arrow.clockwise" to "Retry",
        "gearshape" to "Settings", "bell" to "Notifications", "message" to "Messages",
        "bubble.left.and.bubble.right" to "Messages", "slider.horizontal.3" to "Filters",
    )

    /** Spoken label for icon-only buttons. */
    fun label(symbol: String): String = labels[symbol] ?: symbol.removePrefix("rv.").substringBefore('.').replaceFirstChar { it.uppercase() }

    /** Falls back to a neutral dot for symbols that have no mapping yet. */
    fun of(symbol: String): ImageVector = RvIconSet.map[symbol] ?: com.ravers.app.core.components.door.DlIcons.map[symbol] ?: map[symbol] ?: Icons.Filled.Circle
}

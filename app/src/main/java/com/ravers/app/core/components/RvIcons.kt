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
import androidx.compose.ui.graphics.vector.ImageVector

/** Maps the SF Symbol names used by the iOS screens to Material icons. */
object RvIcons {
    private val map: Map<String, ImageVector> = mapOf(
        // Tabs
        "person.2" to Icons.Outlined.People,
        "person.2.fill" to Icons.Filled.People,
        "waveform" to Icons.Filled.GraphicEq,
        "house" to Icons.Outlined.Home,
        "house.fill" to Icons.Filled.Home,
        "lock.square" to Icons.Outlined.Lock,
        "lock.fill" to Icons.Filled.Lock,
        "lock" to Icons.Outlined.Lock,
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
        "star.fill" to Icons.Filled.Star,
        "music.note" to Icons.Filled.MusicNote,
        "music.mic" to Icons.Filled.Mic,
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
    fun label(symbol: String): String = labels[symbol] ?: symbol.substringBefore('.').replaceFirstChar { it.uppercase() }

    /** Falls back to a neutral dot for symbols that have no mapping yet. */
    fun of(symbol: String): ImageVector = com.ravers.app.core.components.door.DlIcons.map[symbol] ?: map[symbol] ?: Icons.Filled.Circle
}

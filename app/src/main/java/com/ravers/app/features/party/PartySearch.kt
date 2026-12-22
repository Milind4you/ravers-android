package com.ravers.app.features.party

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import com.ravers.app.core.components.RvEmptyState
import com.ravers.app.core.components.RvTextField
import com.ravers.app.core.components.RvTopBar
import com.ravers.app.core.model.Event
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvSpace

/**
 * Parties whose name, venue, city, genre or lineup contains every word of [query], in feed order.
 * Case and extra spaces don't matter. A blank query keeps them all.
 */
internal fun searchParties(events: List<Event>, query: String): List<Event> {
    val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (words.isEmpty()) return events
    return events.filter { e ->
        val text = (listOf(e.name, e.venue, e.city) + e.genres + e.lineup.map { it.artist }).joinToString(" ").lowercase()
        words.all { it in text }
    }
}

/** Full-screen party search: every upcoming party until something is typed, then the matches. */
@Composable
fun PartySearchView(
    events: List<Event>,
    isSaved: (Event) -> Boolean,
    onSave: (Event) -> Unit,
    onOpen: (Event) -> Unit,
    onClose: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val results = remember(events, query) { searchParties(events, query) }
    val listState = rememberLazyListState()
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    // Each new search starts at the top.
    LaunchedEffect(query) { listState.scrollToItem(0) }

    Column(Modifier.fillMaxSize().background(Rv.Background).imePadding()) {
        RvTopBar(onBack = onClose, title = "Search parties")
        RvTextField(
            value = query,
            onValueChange = { query = it.take(60) },
            modifier = Modifier.padding(horizontal = RvSpace.gutter, vertical = RvSpace.s).focusRequester(focus),
            placeholder = "Party, venue, city or DJ",
            leadingSymbol = "rv.search",
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
        )
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth().navigationBarsPadding(),
            state = listState,
            contentPadding = PaddingValues(bottom = RvSpace.xxl),
        ) {
            items(results, key = { it.id }) { event ->
                PartyRowCard(
                    event,
                    isSaved = isSaved(event),
                    onSave = { onSave(event) },
                    onClick = { onOpen(event) },
                    modifier = Modifier.padding(horizontal = RvSpace.gutter).padding(top = RvSpace.l),
                )
            }
            if (results.isEmpty()) {
                item(key = "none") {
                    RvEmptyState(
                        symbol = "magnifyingglass",
                        title = "No parties found",
                        message = "Nothing matches \"${query.trim()}\". Try a city, a venue or a DJ.",
                        actionTitle = "Clear search",
                        onAction = { query = "" },
                    )
                }
            }
        }
    }
}

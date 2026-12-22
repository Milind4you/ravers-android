package com.ravers.app.features.planner

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.ravers.app.app.AppTab

/**
 * Whether the planner button is out of the way of a scrolled list: it leaves on the way down, comes
 * back on the way up, and is always there at the top. Moves under [slopPx] change nothing.
 */
internal class ScrollHide(private val slopPx: Int, hidden: Boolean = false) {
    var hidden = hidden
        private set
    private var index = -1
    private var offset = 0

    fun moveTo(newIndex: Int, newOffset: Int): Boolean {
        val down = newIndex > index || (newIndex == index && newOffset > offset + slopPx)
        val up = newIndex < index || (newIndex == index && newOffset < offset - slopPx)
        val further = newIndex == index && (if (hidden) newOffset > offset else newOffset < offset)
        when {
            newIndex == 0 && newOffset <= slopPx -> hidden = false
            index == -1 -> Unit // the first reading only sets where the list is
            down -> hidden = true
            up -> hidden = false
            !further -> return hidden
        }
        index = newIndex
        offset = newOffset
        return hidden
    }
}

/** Slides [tab]'s planner button away while [list] scrolls down. */
@Composable
fun PlannerButtonScroll(planner: PlannerStore, tab: AppTab, list: LazyListState) {
    val slop = with(LocalDensity.current) { 12.dp.roundToPx() }
    LaunchedEffect(planner, tab, list, slop) {
        val rule = ScrollHide(slop, planner.buttonHidden[tab] == true)
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
            .collect { (index, offset) -> planner.buttonHidden[tab] = rule.moveTo(index, offset) }
    }
}

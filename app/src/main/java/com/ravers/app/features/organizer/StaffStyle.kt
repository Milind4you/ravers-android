package com.ravers.app.features.organizer

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ravers.app.core.components.Skeleton
import com.ravers.app.core.theme.Rv
import com.ravers.app.core.theme.RvRadius
import com.ravers.app.core.theme.RvSpace

/*
 * Staff screens (organizer, editor, sales, till) in direction 2b. These lists are dense and used fast at the
 * door, so their section heads skip RvSectionHeader's 48 row (none of them has a trailing action) and lean on the
 * list's own 16 gap instead: [top] 16 + the gap = the 2b 32 above, the gap alone = 16 below.
 */

/**
 * Loading placeholder in the shape of an outlined staff card: Hairline 12 ring, radius 24, 20 padding, a title
 * line, a meta line and the thin progress bar (static under reduced motion, handled by [Skeleton]).
 */
@Composable
internal fun StaffCardSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .border(1.dp, Rv.Hairline12, RvRadius.shapeCard)
            .padding(RvSpace.cardInner),
        verticalArrangement = Arrangement.spacedBy(RvSpace.s),
    ) {
        Skeleton(Modifier.fillMaxWidth(0.6f).height(18.dp))
        Skeleton(Modifier.fillMaxWidth(0.4f).height(14.dp))
        Skeleton(Modifier.fillMaxWidth().height(3.dp))
    }
}

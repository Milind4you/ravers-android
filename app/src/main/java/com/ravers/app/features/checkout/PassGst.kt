package com.ravers.app.features.checkout

import com.ravers.app.core.model.Ticket

/** GST added to party passes at checkout. The server works out the charge itself (`wallet_private.gst_on`). */
const val PASS_GST_PERCENT = 18

/** Shown wherever a pass is picked, under prices from [withPassGst]. */
const val PASS_GST_NOTE = "Includes $PASS_GST_PERCENT% GST"

/** GST on [amount] rupees to the nearest rupee, the same sum as the server: 899 gives 162. */
fun passGst(amount: Int): Int = ((amount.coerceAtLeast(0).toLong() * PASS_GST_PERCENT + 50) / 100).toInt()

/** What a raver pays for one pass the organiser priced at [price], GST included: 899 gives 1061. Every price they see is this one. */
fun withPassGst(price: Int): Int = price + passGst(price)

/** What one saved booking costs the buyer, GST included. */
val Ticket.payable: Int get() = total + gst

/** Why a saved booking can't be paid: it costs something other than the [shown] total. Null when they match. */
fun priceChange(booked: Ticket, shown: Int): String? =
    if (booked.payable == shown) null
    else "The price of this pass has changed. Go back and open the party again to see the new total."

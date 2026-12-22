package com.ravers.mesh

import com.ravers.mesh.bitchat.mesh.FragmentManager
import com.ravers.mesh.bitchat.protocol.BitchatPacket
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Packets made by the iPhone app's own code (Features/Groups/OfflineMesh.swift), read by ours. */
class IPhoneBytesTest {
    private val now = 1_800_000_000_000L
    private val sender = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val group = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val receiver = OfflineGroupReceiver { id ->
        if (id != group) null else GroupKeys(
            group, mapOf(3L to ByteArray(32) { it.toByte() }),
            mapOf(sender to listOf(Ed25519.publicKey(ByteArray(32) { (100 + it).toByte() }))),
        )
    }

    private fun bytes(hex: String) = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun accepted(p: BitchatPacket): String {
        val v = receiver.accept(p.payload, p.timestamp.toLong(), p.ttl.toInt(), now)
        assertTrue("$v", v is Verdict.Accepted)
        return (v as Verdict.Accepted).value.message.body
    }

    @Test fun acceptsAnIPhoneMessage() =
        assertEquals("Sent from iPhone \u0928\u092e\u0938\u094d\u0924\u0947", accepted(BitchatPacket.fromBinaryData(bytes(WHOLE))!!))

    @Test fun joinsIPhoneFragmentsForASmallLink() {
        val fragments = FragmentManager()
        val whole = FRAGMENTS.mapNotNull { fragments.handleFragment(BitchatPacket.fromBinaryData(bytes(it))!!) }.single()
        assertEquals("Namaste ".repeat(30), accepted(whole))
    }

    private companion object {
        const val WHOLE = "012507000001a3185c50000100ea0102030405060708ffffffffffffffff010010111111112222333344445555555555550200040000000303000c0c4e5981cfc1ded14dbbdf3d0400be27da6b42d127ad702527adbe37ebb50517b3d66ad8b5b977b4d7f5ae22cecbf88ac052308dfd9f2124e43200494822e6facf6d922160013da76cd346f2ce5c2558f2880556e0cb6d4469c3e6d15d4dfb886d679868280959a31a578492d226f7346487dc56034510d24d7a936eea5becb0ac516090089bc3f744c0171112479ae8163fc6f4b41af14976c6d56f08e404807ec31a7380e509f85314343c82b2cd53afa165b3b16f2744e23436eab6396f62eaa9aa4a436f3475e7bdc143dd"
        val FRAGMENTS = listOf(
        "012007000001a3185c50000100980102030405060708ffffffffffffffff2bd2cd198f8505a60000000425012507000001a3185c50000101b70102030405060708ffffffffffffffff010010111111112222333344445555555555550200040000000303000c0226927f4120bd5dc5723cef04018bb3b7b66c7b5b7a7e2b6eb38680825e2ea36df14c0163fc4d88dabe4191172cc595ac94f742f6044e273ab6119ea77de379168a8131230ad6cbff2fdd8613ea0efd",
        "012007000001a3185c50000100980102030405060708ffffffffffffffff2bd2cd198f8505a60001000425c0b20e712d31546f49b03181347c4f0082a15317198cfea672ddb1728a7de0f1f76b8138f51d4015f5aaa054f294ae16c11b19402f09736bd89d2a1700ad21e68cb5ceb53ce97c1b4a3c602bbf1cebeb71786069233d785fe450faa6dbbfaa52a2f8a73fa1f114ac8e44271eba57c3b0eb7a5a7c03b53dd52ecc89404b03ae5b72fa7b3cda5afdbd79083e",
        "012007000001a3185c50000100980102030405060708ffffffffffffffff2bd2cd198f8505a6000200042574b260f76d5ff3220e075eca953c4e49c3b0c8c6c448c32d012bcd082be7506e4ebd0eadcfab72471838239e0a72da6d9c758733ef353a3a1feaea8007772ed0507135b7b087f495118ecfd813e276ce81a25fbc70703245ae44470d5c1b5993b21d168b35dfafa8135ebcb70b9bfb7b4f7368deaa145cabba3667808132423d13eb9c52b50900c59a3664",
        "012007000001a3185c50000100410102030405060708ffffffffffffffff2bd2cd198f8505a6000300042590d8c64f551393091dba0d1ae5b696603efa2f6a277ebce1fe56afecf625b5f94283ebc18602d9f837509de7f55893e3d53f020a",
        )
    }
}

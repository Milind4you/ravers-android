package com.ravers.app.wallet

import com.ravers.app.core.wallet.EcdsaP256
import com.ravers.app.core.wallet.QrPayload
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.security.Signature
import java.util.UUID

/**
 * One-off helper that produced the JVM-signed vectors pinned as JVM_VECTORS in
 * supabase/functions/_shared/tools/gen_vectors.ts (`jvm_signed_*`). It is skipped unless
 * RVR_PRINT_JVM_VECTOR=1:
 *
 *   RVR_PRINT_JVM_VECTOR=1 ./gradlew :app:testDebugUnitTest --tests 'com.ravers.app.wallet.JvmVectorPrinter' -i
 *
 * JVM ECDSA is randomised, so the r-short and s-short cases re-sign until the DER INTEGER for
 * r (or s) is at most 31 bytes, i.e. derToRaw must left-pad it. Expect about 512 tries each.
 */
class JvmVectorPrinter {
    /** Length byte of the first (r) or second (s) DER INTEGER. */
    private fun derIntLen(der: ByteArray, second: Boolean): Int {
        val rLen = der[3].toInt() and 0xff
        return if (!second) rLen else der[4 + rLen + 1].toInt() and 0xff
    }

    @Test fun printJvmSignedVectors() {
        assumeTrue(System.getenv("RVR_PRINT_JVM_VECTOR") == "1")
        val basic = TestSupport.valid.first { it.jsonObject["name"]!!.jsonPrimitive.content == "basic" }.jsonObject
        val key = TestSupport.privateKey(basic["private_key_pkcs8_b64"]!!.jsonPrimitive.content)
        val wid = UUID.fromString("6f1c2b9e-3d4a-4e5f-8a7b-9c0d1e2f3a4b")
        fun sign(p: QrPayload) = Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(p.signedBytes())
            sign()
        }
        val cases = listOf(
            Triple("jvm_signed_r_short_der", 1002L) { der: ByteArray -> derIntLen(der, false) <= 31 },
            Triple("jvm_signed_s_short_der", 1003L) { der: ByteArray -> derIntLen(der, true) <= 31 },
        )
        for ((name, ctr, wanted) in cases) {
            val p = QrPayload(eid = 7, wid = wid, kid = 42, ctr = ctr, amt = 750, ts = 1762345678)
            var der: ByteArray
            var tries = 0
            do {
                der = sign(p)
                tries++
            } while (!wanted(der) && tries < 100_000)
            check(wanted(der)) { "$name: not found" }
            println("$name ctr=$ctr tries=$tries")
            println("  JVM_DER_HEX=" + TestSupport.hex(der))
            println("  JVM_SIG_HEX=" + TestSupport.hex(EcdsaP256.derToRaw(der)))
        }
    }
}

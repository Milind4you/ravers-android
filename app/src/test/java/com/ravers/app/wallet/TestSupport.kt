package com.ravers.app.wallet

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.security.KeyFactory
import java.security.PrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64

internal object TestSupport {
    private const val RELATIVE = "docs/wallet/qr-vectors.json"

    /**
     * Gradle runs unit tests with the module directory (app/) as the working dir, so the file is
     * normally at ../docs/wallet/qr-vectors.json. Fall back to walking up the parents.
     */
    fun vectorsFile(): File {
        val cwd = File(System.getProperty("user.dir")).absoluteFile
        val direct = File(cwd, "../$RELATIVE")
        if (direct.isFile) return direct.canonicalFile
        var dir: File? = cwd
        while (dir != null) {
            val f = File(dir, RELATIVE)
            if (f.isFile) return f
            dir = dir.parentFile
        }
        error("qr-vectors.json not found from $cwd")
    }

    val vectors: JsonObject by lazy { Json.parseToJsonElement(vectorsFile().readText()).jsonObject }
    val valid: JsonArray get() = vectors["valid"]!!.jsonArray
    val invalid: JsonArray get() = vectors["invalid"]!!.jsonArray

    fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun unhex(s: String): ByteArray {
        require(s.length % 2 == 0)
        return ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    fun b64(s: String): ByteArray = Base64.getDecoder().decode(s)

    fun privateKey(pkcs8B64: String): PrivateKey =
        KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(b64(pkcs8B64)))
}

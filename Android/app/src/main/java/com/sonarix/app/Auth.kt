package com.sonarix.app

import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Password login. The PC password is turned into a key with PBKDF2 (slow on purpose, so it can't be
 * guessed offline). Only the key is saved on the phone, and only proofs (HMAC) travel over the network -
 * never the password itself. Must stay identical to the Python side (sonarix_server.py).
 */
object Auth {
    const val ITERATIONS = 100_000

    fun hex(b: ByteArray): String {
        val sb = StringBuilder()
        for (x in b) sb.append("%02x".format(x.toInt() and 0xFF))
        return sb.toString()
    }

    fun unhex(s: String): ByteArray = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** "abcd-efgh" -> "ABCDEFGH" */
    fun normalize(pw: String): String = pw.filter { it.code < 128 && it.isLetterOrDigit() }.uppercase()

    fun deriveKey(pw: String, saltHex: String): String {
        val spec = PBEKeySpec(normalize(pw).toCharArray(), unhex(saltHex), ITERATIONS, 256)
        return hex(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded)
    }

    fun proof(keyHex: String, tag: String, nonce: String, cnonce: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(unhex(keyHex), "HmacSHA256"))
        return hex(mac.doFinal((tag + nonce + cnonce).toByteArray()))
    }

    fun randomHex(n: Int): String {
        val b = ByteArray(n)
        SecureRandom().nextBytes(b)
        return hex(b)
    }
}

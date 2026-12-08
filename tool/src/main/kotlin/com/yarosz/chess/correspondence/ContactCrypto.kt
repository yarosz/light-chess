package com.yarosz.chess.correspondence

import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.interfaces.ECPrivateKey
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPrivateKeySpec
import java.security.spec.ECPublicKeySpec
import java.util.Base64
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable

/**
 * This Seat's key pair for one Contact offer (protocol.md "The contact secret (v3.2)"): [privateKey],
 * the P-256 scalar as 64 lowercase hex characters (32 bytes, a leading zero kept), and [contactKey],
 * its public key as the Contact key the offer sends. It lives in `correspondence.json`, in
 * `no_backup`, beside the seat secrets, until the Contact is made or the offer lapses. toString
 * leaves the private key out.
 */
@Serializable
data class ContactKeyPair(val privateKey: String, val contactKey: String) {
    override fun toString() = "ContactKeyPair($contactKey)"
}

/**
 * Contacts by a Diffie-Hellman exchange on P-256 (protocol v3.2, PV70), on the platform's JCA only:
 * `EC` key pairs, `ECDH` key agreement and `HmacSHA256` for HKDF (RFC 5869) and the Contact Invite
 * ids. No Bouncy Castle. The phone checks the other Seat's key itself ([parse]): the Relay checks
 * its form only.
 */
object ContactCrypto {
    private val random = SecureRandom()

    /** The curve's field prime p, and b of y² = x³ - 3x + b (SEC 2, secp256r1). */
    val P = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
    val B = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
    private val THREE = BigInteger.valueOf(3)

    private const val INFO_PREFIX = "chessfax-contact-3.2"
    private const val KEY_LENGTH = 87

    /** P-256's domain parameters, read off a generated key (a class literal would trip Light's reflection check). */
    private val params: ECParameterSpec by lazy { (generator().generateKeyPair().public as ECPublicKey).params }

    private fun generator() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1"), random) }

    /** A fresh key pair for one offer, never used for another Game, Seat or purpose. */
    fun newKeyPair(): ContactKeyPair {
        val pair = generator().generateKeyPair()
        val d = (pair.private as ECPrivateKey).s
        val w = (pair.public as ECPublicKey).w
        return ContactKeyPair(hex(fixed(d)), encode(w.affineX, w.affineY))
    }

    /**
     * [text] as a Contact key the phone accepts, or null: 87 unpadded base64url characters that are
     * the canonical encoding of 65 bytes starting `0x04`, X and Y each below p, and the point on the
     * curve. Whether it is this Seat's own key is the caller's check.
     */
    fun parse(text: String): ECPoint? {
        if (text.length != KEY_LENGTH || !text.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '-' || it == '_' }) return null
        val bytes = try {
            Base64.getUrlDecoder().decode(text)
        } catch (e: IllegalArgumentException) {
            return null
        }
        if (bytes.size != 65 || bytes[0] != 0x04.toByte() || b64(bytes) != text) return null
        val x = BigInteger(1, bytes.copyOfRange(1, 33))
        val y = BigInteger(1, bytes.copyOfRange(33, 65))
        if (x >= P || y >= P) return null
        val left = y.multiply(y).mod(P)
        val right = x.pow(3).subtract(THREE.multiply(x)).add(B).mod(P)
        return if (left == right) ECPoint(x, y) else null
    }

    /** z: the X coordinate of own private key × the other Seat's key, always 32 bytes. [other] must pass [parse]. */
    fun sharedZ(own: ContactKeyPair, other: String): ByteArray {
        val point = requireNotNull(parse(other)) { "a Contact key the phone refuses" }
        val factory = KeyFactory.getInstance("EC")
        val priv = factory.generatePrivate(ECPrivateKeySpec(BigInteger(own.privateKey, 16), params))
        val pub = factory.generatePublic(ECPublicKeySpec(point, params))
        val z = KeyAgreement.getInstance("ECDH").apply { init(priv); doPhase(pub, true) }.generateSecret()
        return fixed(BigInteger(1, z))
    }

    /** `chessfax-contact-3.2.<lower key>.<higher key>`, the two keys compared as ASCII strings. */
    fun info(a: String, b: String): String = if (a < b) "$INFO_PREFIX.$a.$b" else "$INFO_PREFIX.$b.$a"

    /** The contact secret: HKDF-SHA256 of [z], no salt (32 zero bytes), [info], 32 bytes. */
    fun secret(z: ByteArray, info: String): ByteArray {
        val prk = hmac(ByteArray(32), z)
        return hmac(prk, info.toByteArray(Charsets.US_ASCII) + byteArrayOf(1))
    }

    /** The contact secret two Seats share, from own key pair and the other Seat's checked key. */
    fun contactSecret(own: ContactKeyPair, other: String): ByteArray = secret(sharedZ(own, other), info(own.contactKey, other))

    /** id(n): lowercase hex of HMAC-SHA256(key = the contact secret, message = ASCII decimal of n). */
    fun inviteId(secret: ByteArray, n: Long): String = hex(hmac(secret, n.toString().toByteArray(Charsets.US_ASCII)))

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun unhex(text: String): ByteArray = ByteArray(text.length / 2) { text.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

    private fun hmac(key: ByteArray, message: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(message)

    private fun encode(x: BigInteger, y: BigInteger): String = b64(byteArrayOf(0x04) + fixed(x) + fixed(y))

    private fun b64(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    /** [n] as exactly 32 big-endian bytes, leading zeros kept. */
    private fun fixed(n: BigInteger): ByteArray {
        val raw = n.toByteArray()
        return when {
            raw.size == 32 -> raw
            raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
            else -> ByteArray(32 - raw.size) + raw
        }
    }
}

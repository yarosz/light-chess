package com.yarosz.chess.correspondence

import java.io.File
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECFieldFp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/** protocol/vectors/contacts-v3.2.json against [ContactCrypto], both Seats of every pair, and every key's phone verdict. */
class ContactVectorsTest {
    private val vectors = Json.parseToJsonElement(File("../protocol/vectors/contacts-v3.2.json").readText()).jsonObject

    private fun JsonObject.s(key: String) = getValue(key).jsonPrimitive.content

    private fun seat(o: JsonObject) = ContactKeyPair(o.s("privateKey"), o.s("contactKey"))

    @Test
    fun `every pair derives the vectors' z, info, secret and ids from both Seats`() {
        val pairs = vectors.getValue("derivation").jsonArray.map { it.jsonObject }
        assertEquals(6, pairs.size)
        for (pair in pairs) {
            val name = pair.s("name")
            val white = seat(pair.getValue("white").jsonObject)
            val black = seat(pair.getValue("black").jsonObject)
            for ((own, other) in listOf(white to black, black to white)) {
                assertNotNull(ContactCrypto.parse(other.contactKey), name)
                val z = ContactCrypto.sharedZ(own, other.contactKey)
                assertEquals(32, z.size, name)
                assertEquals(pair.s("z"), ContactCrypto.hex(z), name)
                assertEquals(pair.s("info"), ContactCrypto.info(own.contactKey, other.contactKey), name)
                val secret = ContactCrypto.contactSecret(own, other.contactKey)
                assertEquals(pair.s("secret"), ContactCrypto.hex(secret), name)
                for (id in pair.getValue("ids").jsonArray.map { it.jsonObject }) {
                    assertEquals(id.s("id"), ContactCrypto.inviteId(secret, id.getValue("n").jsonPrimitive.long), "$name id(${id.s("n")})")
                }
            }
        }
        assertTrue(pairs.any { it.s("z").startsWith("00") }, "a pair whose z starts with a zero byte")
    }

    @Test
    fun `every key gets the phone's verdict`() {
        val keys = vectors.getValue("keys").jsonArray.map { it.jsonObject }
        assertEquals(13, keys.size)
        for (key in keys) {
            val accepted = ContactCrypto.parse(key.s("contactKey")) != null
            assertEquals(key.s("phone") == "accept", accepted, key.s("name"))
        }
    }

    @Test
    fun `a fresh key pair is 32 bytes and 87 characters, parses, and agrees with another`() {
        repeat(20) {
            val a = ContactCrypto.newKeyPair()
            val b = ContactCrypto.newKeyPair()
            assertEquals(64, a.privateKey.length)
            assertEquals(87, a.contactKey.length)
            assertTrue(a.contactKey.startsWith("B"))
            assertNotNull(ContactCrypto.parse(a.contactKey))
            assertNotEquals(a, b)
            assertEquals(ContactCrypto.hex(ContactCrypto.contactSecret(a, b.contactKey)), ContactCrypto.hex(ContactCrypto.contactSecret(b, a.contactKey)))
        }
        assertNull(ContactCrypto.parse(""))
        assertEquals("ContactKeyPair(x)", ContactKeyPair("secret", "x").toString(), "toString leaves the private key out")
    }

    @Test
    fun `the curve constants are the platform's P-256`() {
        val params = (KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair().public as ECPublicKey).params
        assertEquals(ContactCrypto.P, (params.curve.field as ECFieldFp).p)
        assertEquals(ContactCrypto.B, params.curve.b)
        assertEquals(ContactCrypto.P.subtract(BigInteger.valueOf(3)), params.curve.a)
    }
}

/*
 * Copyright 2026 Morphe.
 * https://github.com/MorpheApp/morphe-patcher
 */

package app.morphe.patcher.apk

import app.morphe.patcher.apk.ApkSigner.KeyStoreType
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.cert.jcajce.JcaX509CertificateHolder
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.ValueSource
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.util.Date
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class ApkSignerTest {
    // ==================== Certificates ====================

    @Test
    fun `serial numbers of certificates are positive`() {
        val serialNumbers = List(32) { ApkSigner.newCertificate(keyPair, "Morphe", validUntil).serialNumber }

        assertTrue(serialNumbers.all { it.signum() > 0 }, "$serialNumbers")
        assertEquals(serialNumbers.size, serialNumbers.toSet().size)
    }

    @ParameterizedTest
    @ValueSource(strings = ["Morphe", "Doe, Jane", "A+B=C", "#1 \"quoted\" \\ <name>", " spaces ", "Größe"])
    fun `the common name of a certificate is kept as it is given`(commonName: String) {
        val certificate = ApkSigner.newCertificate(keyPair, commonName, validUntil)

        val name = JcaX509CertificateHolder(certificate).subject
        assertEquals(commonName, name.getRDNs(BCStyle.CN).single().first.value.toString())
        assertEquals(1, name.rdNs.size)
        assertEquals(certificate.issuerX500Principal, certificate.subjectX500Principal)
        certificate.verify(keyPair.public)
    }

    // ==================== Keystores ====================

    @ParameterizedTest
    @EnumSource(KeyStoreType::class)
    fun `a keystore opens with its password only`(type: KeyStoreType) {
        val certificate = ApkSigner.newCertificate(keyPair, "Morphe", validUntil)
        val data = ByteArrayOutputStream().also { stream ->
            type.newInstance().apply {
                load(null)
                setKeyEntry("alias", keyPair.private, "key".toCharArray(), arrayOf(certificate))
            }.store(stream, "password".toCharArray())
        }.toByteArray()

        fun read(password: String): KeyStore = ApkSigner.readKeyStore(data.inputStream(), password)

        assertEquals(type, KeyStoreType.of(data))
        assertEquals(certificate, read("password").getCertificate("alias"))
        // BouncyCastle reports the wrong password of a BKS keystore as a damaged file.
        if (type == KeyStoreType.BKS) assertFailsWith<IOException> { read("wrong") }
        else assertFailsWith<IllegalArgumentException> { read("wrong") }
    }

    @Test
    fun `a file that is no keystore is refused`() {
        assertNull(KeyStoreType.of(ByteArray(3)))
        assertNull(KeyStoreType.of(byteArrayOf(0, 0, 0, 3)))
        assertNull(KeyStoreType.of(byteArrayOf(0x50, 0x4B, 3, 4)))
        assertFailsWith<IllegalArgumentException> { ApkSigner.readKeyStore("no keystore".byteInputStream(), "password") }
    }

    @Test
    fun `a key is read with its alias and password only`() {
        val certificate = ApkSigner.newCertificate(keyPair, "Morphe", validUntil)
        val keyStore = KeyStoreType.BKS.newInstance().apply {
            load(null)
            setKeyEntry("alias", keyPair.private, "key".toCharArray(), arrayOf(certificate))
        }

        val pair = ApkSigner.readPrivateKeyCertificatePair(keyStore, "alias", "key")
        assertEquals(keyPair.private, pair.privateKey)
        assertEquals(certificate, pair.certificate)
        assertFailsWith<IllegalArgumentException> { ApkSigner.readPrivateKeyCertificatePair(keyStore, "other", "key") }
        assertFailsWith<IllegalArgumentException> { ApkSigner.readPrivateKeyCertificatePair(keyStore, "alias", "wrong") }
    }

    private companion object {
        val validUntil = Date(System.currentTimeMillis() + 86_400_000)

        // Shorter than the keys the signer makes, which take long to find.
        val keyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()!!
    }
}

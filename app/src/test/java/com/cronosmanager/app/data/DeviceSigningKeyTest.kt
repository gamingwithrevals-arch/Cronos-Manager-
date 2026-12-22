package com.cronosmanager.app.data

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceSigningKeyTest {

    @Test
    fun generatesValidSelfSignedX509AndRoundTripsPkcs12() {
        val dir = Files.createTempDirectory("cronos-signkey-test").toFile()
        try {
            val pair = DeviceSigningKey.generateRsa2048()
            val cert = DeviceSigningKey.buildSelfSignedX509(pair)

            cert.checkValidity()
            cert.verify(pair.public)
            assertEquals(3, cert.version)
            assertTrue(cert.subjectX500Principal.name.contains("Cronos Device Signing Key"))

            val ksFile = dir.resolve("device.p12")
            DeviceSigningKey.saveToFile(ksFile, "TestPass123456", pair.private, cert)
            val loaded = DeviceSigningKey.loadFromFile(ksFile, "TestPass123456")

            assertEquals(cert.serialNumber, loaded.certificate.serialNumber)
            loaded.certificate.verify(loaded.certificate.publicKey)
            assertTrue(loaded.isDeviceKey)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun eachGeneratedKeyHasUniqueIdentity() {
        val c1 = DeviceSigningKey.buildSelfSignedX509(DeviceSigningKey.generateRsa2048())
        val c2 = DeviceSigningKey.buildSelfSignedX509(DeviceSigningKey.generateRsa2048())
        assertNotEquals(c1.serialNumber, c2.serialNumber)
        assertNotEquals(c1.publicKey, c2.publicKey)
    }
}

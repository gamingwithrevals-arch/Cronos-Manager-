package com.cronosmanager.app.data

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Instant
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

data class SigningCredentials(
    val privateKey: PrivateKey,
    val certificate: X509Certificate,
    val isDeviceKey: Boolean,
)

/**
 * Manages a unique per-device RSA-2048 PKCS#12 signing identity stored privately in app filesDir.
 * Avoids sharing a single extractable test key across all users while keeping zero external crypto
 * library dependencies.
 */
object DeviceSigningKey {
    private const val KEYSTORE_FILE = "cronos_device_signing.p12"
    private const val PREFS_NAME = "cronos_device_signing_prefs"
    private const val PREF_PASSWORD = "keystore_password"
    private const val KEY_ALIAS = "cronos-device"
    private const val PASSWORD_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789"

    private val lock = Any()
    private val utcFormatter = DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'", Locale.US)
    private val genFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss'Z'", Locale.US)

    private val OID_SHA256_WITH_RSA = intArrayOf(1, 2, 840, 113549, 1, 1, 11)
    private val OID_CN = intArrayOf(2, 5, 4, 3)
    private val OID_O = intArrayOf(2, 5, 4, 10)
    private val OID_OU = intArrayOf(2, 5, 4, 11)
    private val OID_BASIC_CONSTRAINTS = intArrayOf(2, 5, 29, 19)

    fun loadOrCreate(context: Context): SigningCredentials = synchronized(lock) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ksFile = File(context.filesDir, KEYSTORE_FILE)
        val existingPass = prefs.getString(PREF_PASSWORD, null)?.takeIf { it.isNotEmpty() }

        if (ksFile.isFile && existingPass != null) {
            runCatching { loadFromFile(ksFile, existingPass) }.getOrNull()?.let { return it }
        }

        val freshPass = generatePassword()
        val pair = generateRsa2048()
        val cert = buildSelfSignedX509(pair)
        saveToFile(ksFile, freshPass, pair.private, cert)
        prefs.edit().putString(PREF_PASSWORD, freshPass).apply()
        SigningCredentials(pair.private, cert, isDeviceKey = true)
    }

    internal fun generateRsa2048(): KeyPair =
        KeyPairGenerator.getInstance("RSA").apply {
            initialize(2048, SecureRandom())
        }.generateKeyPair()

    internal fun buildSelfSignedX509(
        keyPair: KeyPair,
        commonName: String = "Cronos Device Signing Key",
        validityYears: Long = 25L,
    ): X509Certificate {
        val rng = SecureRandom()
        val serialBytes = ByteArray(16).also { rng.nextBytes(it) }
        serialBytes[0] = ((serialBytes[0].toInt() and 0x7F) or 0x01).toByte()

        val algId = derSeq(derOid(OID_SHA256_WITH_RSA), derNull())
        val subject = derSeq(
            derRdn(OID_CN, commonName),
            derRdn(OID_O, "Cronos Manager"),
            derRdn(OID_OU, "Local Device"),
        )
        val now = ZonedDateTime.ofInstant(Instant.now(), ZoneOffset.UTC).minusDays(1)
        val expiry = now.plusYears(validityYears)
        val validity = derSeq(derTime(now), derTime(expiry))

        val basicConstraintsExt = derSeq(
            derOid(OID_BASIC_CONSTRAINTS),
            derTlv(0x01, byteArrayOf(0xFF.toByte())),
            derTlv(0x04, derSeq()),
        )
        val extensions = derTlv(0xA3, derSeq(basicConstraintsExt))

        val tbs = derSeq(
            derTlv(0xA0, derInt(byteArrayOf(0x02))),
            derInt(serialBytes),
            algId,
            subject,
            validity,
            subject,
            keyPair.public.encoded,
            extensions,
        )

        val signatureBytes = Signature.getInstance("SHA256withRSA").apply {
            initSign(keyPair.private)
            update(tbs)
        }.sign()

        val certDer = derSeq(tbs, algId, derBitString(signatureBytes))
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        cert.verify(keyPair.public)
        return cert
    }

    internal fun saveToFile(
        target: File,
        password: String,
        privateKey: PrivateKey,
        cert: X509Certificate,
    ) {
        val ks = KeyStore.getInstance("PKCS12")
        ks.load(null, null)
        ks.setKeyEntry(KEY_ALIAS, privateKey, password.toCharArray(), arrayOf(cert))
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { out ->
            ks.store(out, password.toCharArray())
        }
        tmp.setReadable(false, false)
        tmp.setReadable(true, true)
        tmp.setWritable(false, false)
        tmp.setWritable(true, true)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
        target.setReadable(false, false)
        target.setReadable(true, true)
    }

    internal fun loadFromFile(file: File, password: String): SigningCredentials {
        val ks = KeyStore.getInstance("PKCS12")
        FileInputStream(file).use { stream ->
            ks.load(stream, password.toCharArray())
        }
        val key = ks.getKey(KEY_ALIAS, password.toCharArray()) as? PrivateKey
            ?: throw IllegalStateException("Device signing private key missing.")
        val cert = ks.getCertificate(KEY_ALIAS) as? X509Certificate
            ?: throw IllegalStateException("Device signing certificate missing.")
        return SigningCredentials(key, cert, isDeviceKey = true)
    }

    private fun generatePassword(): String {
        val rng = SecureRandom()
        return buildString(24) {
            repeat(24) {
                append(PASSWORD_ALPHABET[rng.nextInt(PASSWORD_ALPHABET.length)])
            }
        }
    }

    private fun derLength(len: Int): ByteArray {
        if (len < 0x80) return byteArrayOf(len.toByte())
        val bytes = ByteArrayOutputStream()
        var v = len
        val tmp = ByteArray(4)
        var n = 0
        while (v > 0) {
            tmp[n++] = (v and 0xFF).toByte()
            v = v ushr 8
        }
        bytes.write(0x80 or n)
        for (i in n - 1 downTo 0) bytes.write(tmp[i].toInt())
        return bytes.toByteArray()
    }

    private fun derTlv(tag: Int, content: ByteArray): ByteArray {
        val len = derLength(content.size)
        val out = ByteArray(1 + len.size + content.size)
        out[0] = tag.toByte()
        System.arraycopy(len, 0, out, 1, len.size)
        System.arraycopy(content, 0, out, 1 + len.size, content.size)
        return out
    }

    private fun derSeq(vararg items: ByteArray): ByteArray {
        val buf = ByteArrayOutputStream()
        for (item in items) buf.write(item)
        return derTlv(0x30, buf.toByteArray())
    }

    private fun derSet(vararg items: ByteArray): ByteArray {
        val buf = ByteArrayOutputStream()
        for (item in items) buf.write(item)
        return derTlv(0x31, buf.toByteArray())
    }

    private fun derInt(raw: ByteArray): ByteArray {
        var offset = 0
        while (offset < raw.size - 1 && raw[offset] == 0.toByte()) offset++
        val needsPad = (raw[offset].toInt() and 0x80) != 0
        val payload = ByteArray((raw.size - offset) + if (needsPad) 1 else 0)
        if (needsPad) {
            payload[0] = 0
            System.arraycopy(raw, offset, payload, 1, raw.size - offset)
        } else {
            System.arraycopy(raw, offset, payload, 0, raw.size - offset)
        }
        return derTlv(0x02, payload)
    }

    private fun derOid(arcs: IntArray): ByteArray {
        val buf = ByteArrayOutputStream()
        buf.write(arcs[0] * 40 + arcs[1])
        for (idx in 2 until arcs.size) {
            var v = arcs[idx]
            if (v == 0) {
                buf.write(0)
            } else {
                val chunks = IntArray(5)
                var count = 0
                while (v > 0) {
                    chunks[count++] = v and 0x7F
                    v = v ushr 7
                }
                for (k in count - 1 downTo 0) {
                    val b = if (k > 0) chunks[k] or 0x80 else chunks[k]
                    buf.write(b)
                }
            }
        }
        return derTlv(0x06, buf.toByteArray())
    }

    private fun derNull(): ByteArray = byteArrayOf(0x05, 0x00)

    private fun derUtf8(value: String): ByteArray = derTlv(0x0C, value.toByteArray(Charsets.UTF_8))

    private fun derBitString(data: ByteArray): ByteArray {
        val payload = ByteArray(data.size + 1)
        payload[0] = 0
        System.arraycopy(data, 0, payload, 1, data.size)
        return derTlv(0x03, payload)
    }

    private fun derTime(dt: ZonedDateTime): ByteArray {
        return if (dt.year in 1950..2049) {
            derTlv(0x17, utcFormatter.format(dt).toByteArray(Charsets.US_ASCII))
        } else {
            derTlv(0x18, genFormatter.format(dt).toByteArray(Charsets.US_ASCII))
        }
    }

    private fun derRdn(oid: IntArray, value: String): ByteArray =
        derSet(derSeq(derOid(oid), derUtf8(value)))
}

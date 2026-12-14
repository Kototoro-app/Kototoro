package org.skepsun.kototoro.desktop.app

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.Date
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/** One OS-protected item contains the complete identity. The lock file contains no credentials. */
internal object DesktopLanIdentity {
    private const val ALIAS = "lan-peer"
    private const val MAX_RECORD = 2_560 // Conservative Windows Credential Manager limit.
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()
    private val random = SecureRandom()

    @Synchronized
    fun <T> open(
        root: Path,
        credentials: DesktopDriveCredentialStore = desktopLanCredentialStore(root),
        use: (KeyStore, CharArray, Path) -> T,
    ): T {
        val directory = Files.createDirectories(root.resolve("lan-sync"))
        val record = FileChannel.open(directory.resolve("identity.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE)
            .use { channel -> channel.lock().use { credentials.read() ?: create().also(credentials::write) } }
        require(record.length <= MAX_RECORD) { "Oversize LAN identity" }
        val components = record.split(':', limit = 3)
        require(components.size == 3 && components[0] == "v1" && components[1].matches(Regex("[A-Za-z0-9_-]{43}"))) {
            "Invalid LAN identity"
        }
        val encoded = decoder.decode(components[2])
        val password = components[1].toCharArray()
        try {
            val keys = KeyStore.getInstance("PKCS12").apply { load(encoded.inputStream(), password) }
            check(keys.isKeyEntry(ALIAS) && keys.size() == 1)
            (keys.getCertificate(ALIAS) as X509Certificate).checkValidity()
            return use(keys, password, directory.resolve("peers"))
        } finally {
            password.fill('\u0000')
            encoded.fill(0)
        }
    }

    private fun create(): String {
        val pair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"), random)
        }.generateKeyPair()
        val now = Instant.now()
        val name = X500Name("CN=Kototoro LAN Peer")
        val certificate = JcaX509CertificateConverter().getCertificate(
            JcaX509v3CertificateBuilder(
                name, BigInteger(128, random).setBit(127),
                Date.from(now.minus(1, ChronoUnit.DAYS)), Date.from(now.plus(3650, ChronoUnit.DAYS)), name, pair.public,
            ).addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
                .addExtension(Extension.extendedKeyUsage, false,
                    ExtendedKeyUsage(arrayOf(KeyPurposeId.id_kp_serverAuth, KeyPurposeId.id_kp_clientAuth)))
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private)),
        )
        certificate.verify(pair.public)
        val randomness = ByteArray(32).also(random::nextBytes)
        val passText = try { encoder.encodeToString(randomness) } finally { randomness.fill(0) }
        val password = passText.toCharArray()
        try {
            val keys = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry(ALIAS, pair.private, password, arrayOf(certificate))
            }
            val buffer = ByteArrayOutputStream()
            keys.store(buffer, password)
            val encrypted = buffer.toByteArray()
            return try {
                "v1:$passText:${encoder.encodeToString(encrypted)}".also { check(it.length <= MAX_RECORD) }
            } finally { encrypted.fill(0) }
        } finally { password.fill('\u0000') }
    }
}

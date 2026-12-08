package com.hostscreenshare.viewer.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface ViewerCryptoProvider {
    fun getOrCreateIdentityPublicKeyBase64(): String
    fun computeFingerprint(publicKeyBase64: String): String
    fun signPayload(payload: ByteArray): String
    fun verifySignature(publicKeyBase64: String, payload: ByteArray, signatureBase64: String): Boolean
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertextWithIv: ByteArray): ByteArray
    fun generateRandomToken(byteLength: Int = 24): String
}

class ViewerKeystoreCryptoManager : ViewerCryptoProvider {

    private val keyStore: KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    private val secureRandom = SecureRandom()

    @Synchronized
    override fun getOrCreateIdentityPublicKeyBase64(): String {
        val entry = keyStore.getEntry(IDENTITY_KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
        val publicKey = if (entry != null) {
            entry.certificate.publicKey
        } else {
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
            val spec = KeyGenParameterSpec.Builder(
                IDENTITY_KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build()
            kpg.initialize(spec)
            kpg.generateKeyPair().public
        }
        return Base64.getEncoder().encodeToString(publicKey.encoded)
    }

    override fun computeFingerprint(publicKeyBase64: String): String {
        val keyBytes = Base64.getDecoder().decode(publicKeyBase64)
        val digest = MessageDigest.getInstance("SHA-256").digest(keyBytes)
        return digest.take(12).joinToString("") { "%02X".format(it) }
            .chunked(4)
            .joinToString("-")
    }

    @Synchronized
    override fun signPayload(payload: ByteArray): String {
        getOrCreateIdentityPublicKeyBase64()
        val privateKey = keyStore.getKey(IDENTITY_KEY_ALIAS, null) as PrivateKey
        val sig = Signature.getInstance(ECDSA_ALGORITHM).apply {
            initSign(privateKey)
            update(payload)
        }.sign()
        return Base64.getEncoder().encodeToString(sig)
    }

    override fun verifySignature(
        publicKeyBase64: String,
        payload: ByteArray,
        signatureBase64: String
    ): Boolean {
        return runCatching {
            val pubBytes = Base64.getDecoder().decode(publicKeyBase64)
            val sigBytes = Base64.getDecoder().decode(signatureBase64)
            val pubKey: PublicKey = KeyFactory.getInstance("EC")
                .generatePublic(X509EncodedKeySpec(pubBytes))
            Signature.getInstance(ECDSA_ALGORITHM).run {
                initVerify(pubKey)
                update(payload)
                verify(sigBytes)
            }
        }.getOrDefault(false)
    }

    @Synchronized
    override fun encrypt(plaintext: ByteArray): ByteArray {
        val key = getOrCreateStorageKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(4 + iv.size + ciphertext.size)
            .putInt(iv.size)
            .put(iv)
            .put(ciphertext)
            .array()
    }

    @Synchronized
    override fun decrypt(ciphertextWithIv: ByteArray): ByteArray {
        val buf = ByteBuffer.wrap(ciphertextWithIv)
        val ivLength = buf.int
        require(ivLength in 12..16) { "Invalid IV length: $ivLength" }
        val iv = ByteArray(ivLength).also { buf.get(it) }
        val ciphertext = ByteArray(buf.remaining()).also { buf.get(it) }
        val key = getOrCreateStorageKey()
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        return cipher.doFinal(ciphertext)
    }

    override fun generateRandomToken(byteLength: Int): String {
        val bytes = ByteArray(byteLength)
        secureRandom.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun getOrCreateStorageKey(): SecretKey {
        val existing = keyStore.getKey(STORAGE_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            STORAGE_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        kg.init(spec)
        return kg.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val IDENTITY_KEY_ALIAS = "viewer_identity_ecdsa_v1"
        private const val STORAGE_KEY_ALIAS = "viewer_storage_aes256_v1"
        private const val ECDSA_ALGORITHM = "SHA256withECDSA"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    }
}

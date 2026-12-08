package com.hostscreenshare.data.persistence

import android.content.Context
import com.hostscreenshare.domain.model.AppSettings
import com.hostscreenshare.domain.model.PairedViewer
import com.hostscreenshare.domain.model.SessionHistoryEntry
import com.hostscreenshare.domain.model.ViewerPairingStatus
import com.hostscreenshare.security.AppLogger
import com.hostscreenshare.security.CryptoProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets

@Serializable
data class PersistedHostState(
    val pairedViewer: PairedViewer? = null,
    val settings: AppSettings = AppSettings(),
    val sessionHistory: List<SessionHistoryEntry> = emptyList()
)

interface HostStorage {
    fun loadState(): PersistedHostState
    fun savePairedViewer(viewer: PairedViewer?)
    fun revokePairedViewer(): PersistedHostState
    fun saveSettings(settings: AppSettings)
    fun appendHistory(entry: SessionHistoryEntry)
    fun clearPairingAndHistory(): PersistedHostState
}

/**
 * Persists pairing identity, settings, and operational session metadata using
 * AES-256-GCM encrypted storage backed by Android Keystore.
 *
 * Security invariant: MediaProjection grants or capture permissions are NEVER persisted.
 */
class EncryptedFileStorage(
    private val context: Context,
    private val crypto: CryptoProvider,
    private val logger: AppLogger
) : HostStorage {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val lock = Any()

    private fun stateFile(): File = File(context.filesDir, STORAGE_FILENAME)

    override fun loadState(): PersistedHostState = synchronized(lock) {
        val file = stateFile()
        if (!file.exists()) {
            return@synchronized PersistedHostState()
        }
        return@synchronized runCatching {
            val encryptedBytes = file.readBytes()
            val plainJson = String(crypto.decrypt(encryptedBytes), StandardCharsets.UTF_8)
            json.decodeFromString<PersistedHostState>(plainJson)
        }.getOrElse { ex ->
            logger.error("Storage", "Failed to decrypt persisted state; resetting safe defaults", ex)
            PersistedHostState()
        }
    }

    override fun savePairedViewer(viewer: PairedViewer?) = synchronized(lock) {
        val current = loadState()
        writeState(current.copy(pairedViewer = viewer))
    }

    override fun revokePairedViewer(): PersistedHostState = synchronized(lock) {
        val current = loadState()
        val updated = current.pairedViewer?.copy(status = ViewerPairingStatus.REVOKED)
        // Clear active credential immediately upon revocation
        val next = current.copy(pairedViewer = null)
        writeState(next)
        if (updated != null) {
            logger.info("Storage", "Revoked paired viewer fingerprint=${updated.keyFingerprint}")
        }
        next
    }

    override fun saveSettings(settings: AppSettings) = synchronized(lock) {
        val current = loadState()
        writeState(current.copy(settings = settings))
    }

    override fun appendHistory(entry: SessionHistoryEntry) = synchronized(lock) {
        val current = loadState()
        val updated = (listOf(entry) + current.sessionHistory).take(MAX_HISTORY_ENTRIES)
        writeState(current.copy(sessionHistory = updated))
    }

    override fun clearPairingAndHistory(): PersistedHostState = synchronized(lock) {
        val current = loadState()
        val next = current.copy(pairedViewer = null, sessionHistory = emptyList())
        writeState(next)
        logger.info("Storage", "Cleared paired viewer and local operational history")
        next
    }

    private fun writeState(state: PersistedHostState) {
        runCatching {
            val plainBytes = json.encodeToString(state).toByteArray(StandardCharsets.UTF_8)
            val encrypted = crypto.encrypt(plainBytes)
            val tmpFile = File(context.filesDir, "$STORAGE_FILENAME.tmp")
            tmpFile.writeBytes(encrypted)
            val target = stateFile()
            if (!tmpFile.renameTo(target)) {
                target.writeBytes(encrypted)
                tmpFile.delete()
            }
        }.onFailure { ex ->
            logger.error("Storage", "Failed to write encrypted state", ex)
        }
    }

    companion object {
        private const val STORAGE_FILENAME = "host_screen_share_state.enc"
        private const val MAX_HISTORY_ENTRIES = 50
    }
}

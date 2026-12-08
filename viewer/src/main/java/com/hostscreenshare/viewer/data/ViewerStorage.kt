package com.hostscreenshare.viewer.data

import android.content.Context
import com.hostscreenshare.viewer.domain.PairedHost
import com.hostscreenshare.viewer.domain.ViewerSettings
import com.hostscreenshare.viewer.security.ViewerCryptoProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.charset.StandardCharsets

@Serializable
data class PersistedViewerState(
    val pairedHost: PairedHost? = null,
    val settings: ViewerSettings = ViewerSettings()
)

interface ViewerStorage {
    fun load(): PersistedViewerState
    fun savePairedHost(host: PairedHost?)
    fun saveSettings(settings: ViewerSettings)
    fun clearAll()
}

class EncryptedViewerStorage(
    private val context: Context,
    private val crypto: ViewerCryptoProvider
) : ViewerStorage {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()

    private fun file(): File = File(context.filesDir, "viewer_secure_state.enc")

    override fun load(): PersistedViewerState = synchronized(lock) {
        val f = file()
        if (!f.exists()) return@synchronized PersistedViewerState()
        return@synchronized runCatching {
            val plain = String(crypto.decrypt(f.readBytes()), StandardCharsets.UTF_8)
            json.decodeFromString<PersistedViewerState>(plain)
        }.getOrDefault(PersistedViewerState())
    }

    override fun savePairedHost(host: PairedHost?) = synchronized(lock) {
        write(load().copy(pairedHost = host))
    }

    override fun saveSettings(settings: ViewerSettings) = synchronized(lock) {
        write(load().copy(settings = settings))
    }

    override fun clearAll() = synchronized(lock) {
        write(PersistedViewerState())
    }

    private fun write(state: PersistedViewerState) {
        runCatching {
            val encrypted = crypto.encrypt(json.encodeToString(state).toByteArray(StandardCharsets.UTF_8))
            file().writeBytes(encrypted)
        }
    }
}

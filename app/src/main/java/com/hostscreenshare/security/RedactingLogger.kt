package com.hostscreenshare.security

import android.util.Log
import com.hostscreenshare.domain.model.RedactedLogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

/**
 * Structured logger that redacts pairing codes, cryptographic keys, auth tokens,
 * SDP ICE secrets, and raw credential strings before emitting to Logcat or diagnostics UI.
 */
interface AppLogger {
    val recentLogs: StateFlow<List<RedactedLogEntry>>
    fun info(tag: String, message: String)
    fun warn(tag: String, message: String)
    fun error(tag: String, message: String, throwable: Throwable? = null)
    fun clearLogs()
}

object SecretRedactor {
    private val keyValueRegex = Regex(
        """(?i)\b(token|secret|password|credential|privateKey|publicKey|signature|pairingCode|code|ice-pwd|ice-ufrag|a=fingerprint|bearer)\b(\s*[:=]\s*"?)([^"\s,}]+)("?)"""
    )
    private val base64LongRegex = Regex("""[A-Za-z0-9+/=_-]{44,}""")
    private val pairingCodeRegex = Regex("""\b[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}\b""")

    fun redact(input: String): String {
        var out = keyValueRegex.replace(input) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}[REDACTED]${match.groupValues[4]}"
        }
        out = pairingCodeRegex.replace(out, "[REDACTED_CODE]")
        out = base64LongRegex.replace(out) { match ->
            val v = match.value
            if (v.startsWith("stun:") || v.startsWith("wss://")) v
            else "[REDACTED_B64:${v.length}]"
        }
        return out
    }
}

class RedactingLogger(
    private val maxEntries: Int = 100,
    private val emitToLogcat: Boolean = true
) : AppLogger {

    private val lock = Any()
    private val buffer = ArrayDeque<RedactedLogEntry>(maxEntries)
    private val _recentLogs = MutableStateFlow<List<RedactedLogEntry>>(emptyList())
    override val recentLogs: StateFlow<List<RedactedLogEntry>> = _recentLogs.asStateFlow()

    override fun info(tag: String, message: String) {
        val clean = SecretRedactor.redact(message)
        if (emitToLogcat) {
            runCatching { Log.i("HSS/$tag", clean) }
        }
        append("INFO", tag, clean)
    }

    override fun warn(tag: String, message: String) {
        val clean = SecretRedactor.redact(message)
        if (emitToLogcat) {
            runCatching { Log.w("HSS/$tag", clean) }
        }
        append("WARN", tag, clean)
    }

    override fun error(tag: String, message: String, throwable: Throwable?) {
        val suffix = throwable?.let { " (${it::class.java.simpleName})" } ?: ""
        val clean = SecretRedactor.redact(message + suffix)
        if (emitToLogcat) {
            runCatching { Log.e("HSS/$tag", clean) }
        }
        append("ERROR", tag, clean)
    }

    override fun clearLogs() {
        synchronized(lock) {
            buffer.clear()
            _recentLogs.value = emptyList()
        }
    }

    private fun append(level: String, tag: String, cleanMessage: String) {
        synchronized(lock) {
            if (buffer.size >= maxEntries) {
                buffer.removeFirst()
            }
            buffer.addLast(
                RedactedLogEntry(
                    timestampEpochMs = System.currentTimeMillis(),
                    level = level,
                    tag = tag,
                    message = cleanMessage
                )
            )
            _recentLogs.value = buffer.toList()
        }
    }
}

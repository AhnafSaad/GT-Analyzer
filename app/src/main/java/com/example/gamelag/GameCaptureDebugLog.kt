package com.example.gamelag

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.util.ArrayDeque

/**
 * In-memory, thread-safe diagnostic log store for Game Mode VPN capture.
 * Lets users inspect logs, the exact hev-socks5-tunnel YAML config, native engine
 * logs, and full exception stack traces directly inside the app without adb/Logcat.
 */
object GameCaptureDebugLog {
    const val DEBUG_TAG = "GameCapture-Debug"
    private const val MAX_LINES = 500
    private const val MAX_NATIVE_LOG_BYTES = 16_384

    private val lock = Any()
    private val ring = ArrayDeque<String>(MAX_LINES)

    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines = _lines.asStateFlow()

    private val _yamlConfig = MutableStateFlow("")
    val yamlConfig = _yamlConfig.asStateFlow()

    private val _nativeEngineLog = MutableStateFlow("")
    val nativeEngineLog = _nativeEngineLog.asStateFlow()

    private val _lastExceptionStackTrace = MutableStateFlow("")
    val lastExceptionStackTrace = _lastExceptionStackTrace.asStateFlow()

    fun log(message: String, tag: String = DEBUG_TAG) {
        val stamped = "[${System.currentTimeMillis()}] $message"
        Log.i(tag, stamped)
        appendLine(stamped)
    }

    fun logError(message: String, throwable: Throwable? = null, tag: String = DEBUG_TAG) {
        val stamped = "[${System.currentTimeMillis()}] ERROR: $message"
        if (throwable != null) {
            Log.e(tag, stamped, throwable)
            _lastExceptionStackTrace.value = buildString {
                appendLine(stamped)
                append(throwable.stackTraceToString())
            }
        } else {
            Log.e(tag, stamped)
        }
        appendLine(stamped)
    }

    fun setYamlConfig(yaml: String) {
        _yamlConfig.value = yaml
    }

    fun refreshNativeLogFromFile(file: File?) {
        if (file == null || !file.exists()) return
        try {
            val len = file.length()
            if (len <= 0L) return
            val content = if (len <= MAX_NATIVE_LOG_BYTES) {
                file.readText()
            } else {
                file.inputStream().use { input ->
                    input.skip(len - MAX_NATIVE_LOG_BYTES)
                    "...(truncated)...\n" + input.readBytes().decodeToString()
                }
            }
            _nativeEngineLog.value = content
        } catch (_: Exception) {
            // Keep prior snapshot if file is momentarily busy
        }
    }

    fun clear() {
        synchronized(lock) {
            ring.clear()
            _lines.value = emptyList()
        }
        _yamlConfig.value = ""
        _nativeEngineLog.value = ""
        _lastExceptionStackTrace.value = ""
    }

    fun buildCopyAllText(): String {
        val snapshotLines = _lines.value
        val yaml = _yamlConfig.value
        val nativeLog = _nativeEngineLog.value
        val stack = _lastExceptionStackTrace.value

        return buildString {
            appendLine("=== YT Wifi Analyzer - Game Capture Debug Dump ===")
            appendLine("Generated at: ${System.currentTimeMillis()}")
            appendLine()
            appendLine("--- hev-socks5-tunnel YAML Config ---")
            appendLine(yaml.ifBlank { "(none captured yet)" })
            appendLine()
            appendLine("--- Last Exception Stack Trace ---")
            appendLine(stack.ifBlank { "(no exception captured)" })
            appendLine()
            appendLine("--- Native hev-socks5-tunnel Log ---")
            appendLine(nativeLog.ifBlank { "(empty or not yet created)" })
            appendLine()
            appendLine("--- Rolling Debug Logs (newest first, ${snapshotLines.size} lines) ---")
            if (snapshotLines.isEmpty()) {
                appendLine("(no log lines yet)")
            } else {
                snapshotLines.forEach { appendLine(it) }
            }
        }
    }

    private fun appendLine(line: String) {
        synchronized(lock) {
            if (ring.size >= MAX_LINES) {
                ring.removeFirst()
            }
            ring.addLast(line)
            // Publish newest first for the in-app viewer
            _lines.value = ring.toList().asReversed()
        }
    }
}

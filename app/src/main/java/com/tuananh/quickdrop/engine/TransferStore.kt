package com.tuananh.quickdrop.engine

import android.net.Uri
import android.os.Handler
import android.os.Looper
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

data class SharedFileItem(
    val id: String = UUID.randomUUID().toString().take(8),
    val uri: Uri,
    val name: String,
    val sizeBytes: Long,
    val mimeType: String
)

data class TransferRecord(
    val id: String = UUID.randomUUID().toString().take(8),
    val name: String,
    val sizeBytes: Long,
    val incoming: Boolean, // true = PC/iPhone -> Android, false = Android -> PC/iPhone
    val savedUri: Uri? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

data class ClipboardRecord(
    val id: String = UUID.randomUUID().toString().take(8),
    val text: String,
    val fromRemote: Boolean,
    val timestampMs: Long = System.currentTimeMillis()
)

object TransferStore {
    const val PORT = 8080

    @Volatile var isServerRunning: Boolean = false
    @Volatile var currentIp: String = "127.0.0.1"
    @Volatile var pinRequired: Boolean = true
    @Volatile var sessionPin: String = generatePin()
    @Volatile var liveStatusText: String = "Sẵn sàng"

    val sharedFiles = CopyOnWriteArrayList<SharedFileItem>()
    val history = CopyOnWriteArrayList<TransferRecord>()
    val clipboardItems = CopyOnWriteArrayList<ClipboardRecord>()

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun generatePin(): String {
        val n = SecureRandom().nextInt(9000) + 1000
        return n.toString()
    }

    fun regeneratePin() {
        sessionPin = generatePin()
        notifyChanged()
    }

    fun serverUrl(includePin: Boolean = false): String {
        val base = "http://$currentIp:$PORT"
        return if (includePin && pinRequired) "$base/?pin=$sessionPin" else base
    }

    fun addSharedFile(item: SharedFileItem) {
        if (sharedFiles.none { it.uri == item.uri }) {
            sharedFiles.add(0, item)
            notifyChanged()
        }
    }

    fun removeSharedFile(id: String) {
        sharedFiles.removeAll { it.id == id }
        notifyChanged()
    }

    fun addHistory(record: TransferRecord) {
        history.add(0, record)
        while (history.size > 60) history.removeAt(history.lastIndex)
        notifyChanged()
    }

    fun addClipboard(text: String, fromRemote: Boolean) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        clipboardItems.add(0, ClipboardRecord(text = clean, fromRemote = fromRemote))
        while (clipboardItems.size > 40) clipboardItems.removeAt(clipboardItems.lastIndex)
        notifyChanged()
    }

    fun subscribe(listener: () -> Unit) {
        listeners.addIfAbsent(listener)
    }

    fun unsubscribe(listener: () -> Unit) {
        listeners.remove(listener)
    }

    fun notifyChanged() {
        mainHandler.post {
            listeners.forEach { it.invoke() }
        }
    }
}

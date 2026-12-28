package radio.live

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.browser.window
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import org.w3c.files.Blob
import radio.Api
import radio.ApiException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val STORE = "clips"

class QueuedClip(
    val clipId: String,
    val userId: Long,
    val channelId: Long,
    val startedAt: Long,
    val durationMs: Long,
    val text: String?,
    val blob: Blob,
)

/** Recordings wait in IndexedDB until the server confirms them, so going offline or reloading loses nothing. */
class UploadQueue(private val userId: Long, private val isBusy: () -> Boolean) {
    /** Recordings on this device that the server does not have yet. */
    var waiting by mutableStateOf(0)
        private set

    private val running = Mutex()
    private var database: dynamic = null

    suspend fun add(clip: QueuedClip) {
        // Long is not a plain JavaScript number, so numbers are stored as Double.
        val record = jso {
            clipId = clip.clipId
            this.userId = clip.userId.toDouble()
            channelId = clip.channelId.toDouble()
            startedAt = clip.startedAt.toDouble()
            durationMs = clip.durationMs.toDouble()
            text = clip.text
            blob = clip.blob
        }
        store("readwrite") { it.put(record) }
        waiting++
    }

    /** Uploads everything that waits, oldest first. Does nothing while the user talks or is offline. */
    suspend fun flush() {
        if (!running.tryLock()) return
        try {
            val clips = load()
            waiting = clips.size
            for (clip in clips) {
                if (isBusy() || !window.navigator.onLine) return
                try {
                    Api.upload(clip)
                } catch (e: ApiException) {
                    // A refused recording stays here instead of being thrown away, and must not block the others.
                    if (e.status in 400..499 && e.status !in setOf(401, 408, 429)) continue
                    return
                }
                store("readwrite") { it.delete(clip.clipId) }
                waiting--
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Storage can be blocked by the browser. Live talk must keep working without it.
            console.warn("Reading the waiting recordings failed", e)
        } finally {
            running.unlock()
        }
    }

    private suspend fun load(): List<QueuedClip> =
        store("readonly") { it.getAll() }.unsafeCast<Array<dynamic>>()
            .filter { (it.userId as Double).toLong() == userId }
            .map {
                QueuedClip(
                    it.clipId as String,
                    userId,
                    (it.channelId as Double).toLong(),
                    (it.startedAt as Double).toLong(),
                    (it.durationMs as Double).toLong(),
                    it.text as String?,
                    it.blob.unsafeCast<Blob>(),
                )
            }
            .sortedBy { it.startedAt }

    private suspend fun store(mode: String, action: (dynamic) -> dynamic): dynamic {
        if (database == null) {
            val request = window.asDynamic().indexedDB.open("radio", 1)
            request.onupgradeneeded = { request.result.createObjectStore(STORE, jso { keyPath = "clipId" }) }
            database = result(request)
        }
        return result(action(database.transaction(STORE, mode).objectStore(STORE)))
    }

    private suspend fun result(request: dynamic): dynamic = suspendCancellableCoroutine<Any?> { continuation ->
        request.onsuccess = { continuation.resume(request.result.unsafeCast<Any?>()) }
        request.onerror = { continuation.resumeWithException(Exception("IndexedDB: ${request.error}")) }
    }
}

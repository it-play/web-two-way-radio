@file:Suppress("unused")

package radio.live

import kotlin.js.Promise
import org.khronos.webgl.Uint8Array
import org.w3c.dom.mediacapture.MediaStream
import org.w3c.dom.mediacapture.MediaStreamTrack
import org.w3c.files.Blob

// Browser APIs the Kotlin standard library does not declare. Only the members used here.

external class RTCPeerConnection(configuration: dynamic = definedExternally) {
    val connectionState: String
    var onicecandidate: ((dynamic) -> Unit)?
    var ontrack: ((dynamic) -> Unit)?
    var onconnectionstatechange: (() -> Unit)?
    fun addTransceiver(kind: String, init: dynamic = definedExternally): RTCRtpTransceiver
    fun getTransceivers(): Array<RTCRtpTransceiver>
    fun createDataChannel(label: String, options: dynamic = definedExternally): RTCDataChannel
    fun setLocalDescription(): Promise<Unit>
    fun setRemoteDescription(description: dynamic): Promise<Unit>
    fun addIceCandidate(candidate: dynamic): Promise<Unit>
    val localDescription: dynamic
    fun close()
}

external interface RTCRtpTransceiver {
    var direction: String
    val sender: RTCRtpSender
}

external interface RTCRtpSender {
    fun replaceTrack(track: MediaStreamTrack?): Promise<Unit>
}

external interface RTCDataChannel {
    val readyState: String
    var onmessage: ((dynamic) -> Unit)?
    fun send(data: String)
}

external class MediaRecorder(stream: MediaStream, options: dynamic = definedExternally) {
    val mimeType: String
    var ondataavailable: ((dynamic) -> Unit)?
    var onstop: (() -> Unit)?
    fun start()
    fun stop()

    companion object {
        fun isTypeSupported(type: String): Boolean
    }
}

external interface SpeechRecognition {
    var lang: String
    var continuous: Boolean
    var interimResults: Boolean
    var processLocally: Boolean
    var onresult: ((dynamic) -> Unit)?
    var onerror: ((dynamic) -> Unit)?
    var onend: (() -> Unit)?
    fun start(track: MediaStreamTrack = definedExternally)
    fun stop()
}

external interface PushManager {
    fun getSubscription(): Promise<PushSubscription?>
    fun subscribe(options: dynamic): Promise<PushSubscription>
}

external interface PushSubscription {
    val endpoint: String
    fun unsubscribe(): Promise<Boolean>
}

/** A JavaScript object literal. */
inline fun jso(init: dynamic.() -> Unit): dynamic {
    val o: dynamic = js("({})")
    init(o)
    return o
}

internal fun base64UrlBytes(text: String): Uint8Array {
    val binary = kotlinx.browser.window.atob(text.replace('-', '+').replace('_', '/'))
    return Uint8Array(Array(binary.length) { binary[it].code.toByte() })
}

internal fun blobOf(parts: Array<Blob>, type: String) = Blob(parts, jso { this.type = type })

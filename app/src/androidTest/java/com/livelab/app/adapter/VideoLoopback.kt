package com.livelab.app.adapter

import androidx.test.platform.app.InstrumentationRegistry
import livekit.org.webrtc.DataChannel
import livekit.org.webrtc.IceCandidate
import livekit.org.webrtc.MediaConstraints
import livekit.org.webrtc.MediaStream
import livekit.org.webrtc.PeerConnection
import livekit.org.webrtc.PeerConnectionFactory
import livekit.org.webrtc.SdpObserver
import livekit.org.webrtc.SessionDescription
import livekit.org.webrtc.SoftwareVideoDecoderFactory
import livekit.org.webrtc.SoftwareVideoEncoderFactory
import livekit.org.webrtc.VideoSink
import livekit.org.webrtc.VideoTrack
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Video-only test peers using the WebRTC binary bundled with LiveKit. No external signaling. */
internal class VideoLoopback : AutoCloseable {
    private val factory: PeerConnectionFactory
    private val host = Peer()
    private val viewer = Peer()
    private val track: VideoTrack
    val source: livekit.org.webrtc.VideoSource

    init {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(context)
                .setNativeLibraryName("lkjingle_peerconnection_so")
                .createInitializationOptions(),
        )
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(SoftwareVideoEncoderFactory())
            .setVideoDecoderFactory(SoftwareVideoDecoderFactory())
            .createPeerConnectionFactory()
        source = factory.createVideoSource(false)
        track = factory.createVideoTrack("pattern", source)
    }

    fun connect(sink: VideoSink) {
        host.open(factory)
        viewer.open(factory)
        host.connection.addTrack(track, listOf("lab"))
        host.exchange(viewer, true)
        viewer.exchange(host, false)
        val remote = viewer.connection.receivers.single().track() as VideoTrack
        remote.addSink(sink)
    }

    override fun close() {
        viewer.dispose()
        host.dispose()
        track.dispose()
        source.dispose()
        factory.dispose()
    }

    private class Peer : PeerConnection.Observer, SdpObserver {
        lateinit var connection: PeerConnection
        private val gathered = CompletableFuture<Unit>()
        private val description = CompletableFuture<SessionDescription>()
        private val remoteSet = CompletableFuture<Unit>()

        fun open(factory: PeerConnectionFactory) {
            val config = PeerConnection.RTCConfiguration(emptyList())
            config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            connection = checkNotNull(factory.createPeerConnection(config, this))
        }

        fun exchange(other: Peer, offer: Boolean) {
            if (offer) connection.createOffer(this, MediaConstraints())
            else connection.createAnswer(this, MediaConstraints())
            connection.setLocalDescription(this, description.get(5, TimeUnit.SECONDS))
            gathered.get(8, TimeUnit.SECONDS)
            other.connection.setRemoteDescription(other, connection.localDescription)
            other.remoteSet.get(5, TimeUnit.SECONDS)
        }

        fun dispose() {
            if (::connection.isInitialized) connection.dispose()
        }

        override fun onCreateSuccess(sdp: SessionDescription) { description.complete(sdp) }
        override fun onCreateFailure(message: String) { description.completeExceptionally(Exception(message)) }
        override fun onSetSuccess() {
            if (connection.remoteDescription != null) remoteSet.complete(Unit)
        }
        override fun onSetFailure(message: String) {
            gathered.completeExceptionally(Exception(message))
            remoteSet.completeExceptionally(Exception(message))
        }
        override fun onIceGatheringChange(state: PeerConnection.IceGatheringState) {
            if (state == PeerConnection.IceGatheringState.COMPLETE) gathered.complete(Unit)
        }
        override fun onIceCandidate(candidate: IceCandidate) = Unit
        override fun onIceCandidatesRemoved(candidates: Array<IceCandidate>) = Unit
        override fun onSignalingChange(state: PeerConnection.SignalingState) = Unit
        override fun onIceConnectionChange(state: PeerConnection.IceConnectionState) = Unit
        override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit
        override fun onAddStream(stream: MediaStream) = Unit
        override fun onRemoveStream(stream: MediaStream) = Unit
        override fun onDataChannel(channel: DataChannel) = Unit
        override fun onRenegotiationNeeded() = Unit
    }
}

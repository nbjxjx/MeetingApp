package com.example.meeting;

import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjection;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.*;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 网状 P2P：每两个成员之间一条 WebRTC 连接。
 * 除 WebRTC 回调外，所有方法都在主线程运行。
 */
final class MeshClient implements Signaling.Listener {
    /** 除自己外最多连接的人数。每多一人，上行流量和耗电都增加一份。 */
    static final int MAX_PEERS = 15;

    interface Listener {
        void onSignalReady();
        void onPeerJoined(String id);
        void onPeerLeft(String id);
        void onPeerVideo(String id, VideoTrack track);
        void onPeerConnected(String id);
        void onPeerFailed(String id);
        void onMessage(String id, String text);
        void onError(String text);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Context context;
    private final String room;
    private final Listener listener;
    private final String myId;
    private final Signaling signaling;
    private final EglBase egl = EglBase.create();
    private final Map<String, Peer> peers = new HashMap<>();
    private PeerConnectionFactory factory;
    private CameraVideoCapturer capturer;
    private SurfaceTextureHelper textureHelper;
    private VideoSource videoSource;
    private AudioSource audioSource;
    private VideoTrack videoTrack;
    private AudioTrack audioTrack;
    private boolean capturing;
    private boolean closed;
    private ScreenCapturerAndroid screenCapturer;
    private SurfaceTextureHelper screenHelper;
    private VideoSource screenSource;
    private VideoTrack screenTrack;
    private String screenPeer;

    MeshClient(Context context, String room, Listener listener) {
        this.context = context;
        this.room = room;
        this.listener = listener;
        myId = Long.toHexString(new SecureRandom().nextLong() | (1L << 62));
        signaling = new Signaling(myId, this);
    }

    EglBase.Context eglContext() {
        return egl.getEglBaseContext();
    }

    void start(VideoSink preview) {
        PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context).createInitializationOptions());
        factory = PeerConnectionFactory.builder()
                .setVideoEncoderFactory(new DefaultVideoEncoderFactory(eglContext(), true, true))
                .setVideoDecoderFactory(new DefaultVideoDecoderFactory(eglContext()))
                .createPeerConnectionFactory();

        audioSource = factory.createAudioSource(new MediaConstraints());
        audioTrack = factory.createAudioTrack("audio", audioSource);

        capturer = createCamera();
        videoSource = factory.createVideoSource(false);
        if (capturer != null) {
            textureHelper = SurfaceTextureHelper.create("capture", eglContext());
            capturer.initialize(textureHelper, context, videoSource.getCapturerObserver());
        }
        videoTrack = factory.createVideoTrack("video", videoSource);
        videoTrack.addSink(preview);

        signaling.connect(room);
    }

    private CameraVideoCapturer createCamera() {
        Camera2Enumerator cameras = new Camera2Enumerator(context);
        String chosen = null;
        for (String name : cameras.getDeviceNames()) {
            if (chosen == null || cameras.isFrontFacing(name)) chosen = name;
            if (cameras.isFrontFacing(name)) break;
        }
        return chosen == null ? null : cameras.createCapturer(chosen, null);
    }

    void setMic(boolean on) {
        audioTrack.setEnabled(on);
    }

    void setCamera(boolean on) {
        videoTrack.setEnabled(on);
        if (capturer == null || on == capturing) return;
        if (on) {
            capturer.startCapture(640, 480, 15);
        } else {
            try {
                capturer.stopCapture();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        capturing = on;
    }

    void switchCamera() {
        if (capturer != null && capturing) capturer.switchCamera(null);
    }

    /** 发给所有已打通的成员；没有其他人时视为成功。 */
    boolean broadcast(String text) {
        boolean ok = true;
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        for (Peer peer : peers.values()) {
            if (peer.channel.state() != DataChannel.State.OPEN
                    || !peer.channel.send(new DataChannel.Buffer(ByteBuffer.wrap(bytes), false))) {
                ok = false;
            }
        }
        return ok;
    }

    boolean sendTo(String id, String text) {
        Peer peer = peers.get(id);
        return peer != null && peer.channel.state() == DataChannel.State.OPEN
                && peer.channel.send(new DataChannel.Buffer(
                        ByteBuffer.wrap(text.getBytes(StandardCharsets.UTF_8)), false));
    }

    // ---------- 屏幕共享：只发给指定的一位成员 ----------

    void startScreen(String id, Intent permission, MediaProjection.Callback callback, int width, int height) {
        stopScreen();
        Peer peer = peers.get(id);
        if (peer == null) throw new IllegalStateException("成员已离开");
        screenCapturer = new ScreenCapturerAndroid(permission, callback);
        screenHelper = SurfaceTextureHelper.create("screen", eglContext());
        screenSource = factory.createVideoSource(true);
        screenCapturer.initialize(screenHelper, context, screenSource.getCapturerObserver());
        screenCapturer.startCapture(width, height, 15);
        screenTrack = factory.createVideoTrack("screen", screenSource);
        screenPeer = id;
        peer.videoSender.setTrack(screenTrack, false);
        setBitrate(peer.videoSender, 1_500_000);
    }

    void resizeScreen(int width, int height) {
        if (screenCapturer != null) screenCapturer.changeCaptureFormat(width, height, 15);
    }

    void stopScreen() {
        if (screenCapturer == null) return;
        Peer peer = screenPeer == null ? null : peers.get(screenPeer);
        if (peer != null) {
            peer.videoSender.setTrack(videoTrack, false);
            setBitrate(peer.videoSender, cameraBitrate());
        }
        screenCapturer.stopCapture();
        screenCapturer.dispose();
        screenCapturer = null;
        screenHelper.dispose();
        if (screenTrack != null) screenTrack.dispose();
        screenTrack = null;
        screenSource.dispose();
        screenPeer = null;
    }

    private static void setBitrate(RtpSender sender, int bitsPerSecond) {
        RtpParameters parameters = sender.getParameters();
        for (RtpParameters.Encoding encoding : parameters.encodings) {
            encoding.maxBitrateBps = bitsPerSecond;
        }
        sender.setParameters(parameters);
    }

    // ---------- 信令 ----------

    @Override
    public void onReady() {
        listener.onSignalReady();
        // 断线重连后旧连接作废，重新打洞
        for (String id : new ArrayList<>(peers.keySet())) removePeer(id);
        send("hello", "", new JSONObject());
    }

    @Override
    public void onError(String text) {
        listener.onError(text);
    }

    @Override
    public void onSignal(JSONObject message) {
        if (closed) return;
        String type = message.optString("type");
        String from = message.optString("from");
        Peer peer = peers.get(from);
        try {
            switch (type) {
                case "hello":
                    boolean broadcastHello = message.optString("to").isEmpty();
                    if (peer != null) {
                        if (!broadcastHello) return;
                        removePeer(from);
                    }
                    if (peers.size() >= MAX_PEERS) {
                        send("full", from, new JSONObject());
                        return;
                    }
                    peer = addPeer(from);
                    if (peer == null) return;
                    if (broadcastHello) send("hello", from, new JSONObject());
                    // 只由 id 较小的一方发起，避免双方同时发起
                    if (peer.offerer) offer(peer, false);
                    break;
                case "offer": {
                    if (peer == null) {
                        if (peers.size() >= MAX_PEERS) return;
                        peer = addPeer(from);
                        if (peer == null) return;
                    }
                    Peer target = peer;
                    setRemote(target, new SessionDescription(
                            SessionDescription.Type.OFFER, message.getString("sdp")), () -> answer(target));
                    break;
                }
                case "answer":
                    if (peer != null) {
                        setRemote(peer, new SessionDescription(
                                SessionDescription.Type.ANSWER, message.getString("sdp")), () -> { });
                    }
                    break;
                case "ice":
                    if (peer != null) {
                        IceCandidate candidate = new IceCandidate(message.getString("mid"),
                                message.getInt("line"), message.getString("sdp"));
                        if (peer.hasRemote) peer.connection.addIceCandidate(candidate);
                        else peer.pending.add(candidate);
                    }
                    break;
                case "bye":
                    removePeer(from);
                    break;
                case "full":
                    listener.onError("会议人数已达上限，无法连接部分成员");
                    break;
                default:
                    break;
            }
        } catch (JSONException ignored) {
        }
    }

    private void send(String type, String to, JSONObject body) {
        try {
            signaling.send(body.put("type", type).put("to", to));
        } catch (JSONException ignored) {
        }
    }

    // ---------- 连接 ----------

    private Peer addPeer(String id) {
        List<PeerConnection.IceServer> servers = new ArrayList<>();
        for (String url : Config.STUN_SERVERS) {
            servers.add(PeerConnection.IceServer.builder(url).createIceServer());
        }
        if (!Config.TURN_URL.isEmpty()) {
            servers.add(PeerConnection.IceServer.builder(Config.TURN_URL)
                    .setUsername(Config.TURN_USER).setPassword(Config.TURN_PASSWORD).createIceServer());
        }
        PeerConnection.RTCConfiguration config = new PeerConnection.RTCConfiguration(servers);
        config.sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN;
        config.continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY;

        Peer peer = new Peer(id, myId.compareTo(id) < 0);
        peer.connection = factory.createPeerConnection(config, peer);
        if (peer.connection == null) {
            listener.onError("无法建立连接");
            return null;
        }
        DataChannel.Init init = new DataChannel.Init();
        init.negotiated = true;
        init.id = 0;
        peer.channel = peer.connection.createDataChannel("app", init);
        peer.channel.registerObserver(peer.channelObserver);
        peer.connection.addTrack(audioTrack);
        peer.videoSender = peer.connection.addTrack(videoTrack);
        setBitrate(peer.videoSender, 400_000);

        peers.put(id, peer);
        balanceBitrate();
        listener.onPeerJoined(id);
        return peer;
    }

    private void removePeer(String id) {
        Peer peer = peers.remove(id);
        if (peer == null) return;
        listener.onPeerLeft(id);
        peer.dispose();
        balanceBitrate();
    }

    private int cameraBitrate() {
        return Math.max(120_000, Math.min(400_000, 2_000_000 / Math.max(1, peers.size())));
    }

    private void balanceBitrate() {
        for (Peer peer : peers.values()) {
            if (!peer.id.equals(screenPeer)) setBitrate(peer.videoSender, cameraBitrate());
        }
    }

    private void offer(Peer peer, boolean restart) {
        MediaConstraints constraints = new MediaConstraints();
        if (restart) {
            constraints.mandatory.add(new MediaConstraints.KeyValuePair("IceRestart", "true"));
        }
        peer.connection.createOffer(new Sdp() {
            @Override
            public void onCreateSuccess(SessionDescription description) {
                setLocal(peer, description, "offer");
            }
        }, constraints);
    }

    private void answer(Peer peer) {
        peer.connection.createAnswer(new Sdp() {
            @Override
            public void onCreateSuccess(SessionDescription description) {
                setLocal(peer, description, "answer");
            }
        }, new MediaConstraints());
    }

    private void setLocal(Peer peer, SessionDescription description, String type) {
        onPeer(peer, () -> peer.connection.setLocalDescription(new Sdp() {
            @Override
            public void onSetSuccess() {
                onPeer(peer, () -> {
                    try {
                        send(type, peer.id, new JSONObject().put("sdp", description.description));
                    } catch (JSONException ignored) {
                    }
                });
            }
        }, description));
    }

    private void setRemote(Peer peer, SessionDescription description, Runnable then) {
        peer.connection.setRemoteDescription(new Sdp() {
            @Override
            public void onSetSuccess() {
                onPeer(peer, () -> {
                    peer.hasRemote = true;
                    for (IceCandidate c : peer.pending) peer.connection.addIceCandidate(c);
                    peer.pending.clear();
                    then.run();
                });
            }
        }, description);
    }

    /** 回到主线程执行；成员已离开则忽略。 */
    private void onPeer(Peer peer, Runnable action) {
        ui.post(() -> {
            if (!closed && peers.get(peer.id) == peer) action.run();
        });
    }

    void close() {
        closed = true;
        stopScreen();
        signaling.close();
        for (Peer peer : peers.values()) peer.dispose();
        peers.clear();
        setCamera(false);
        if (capturer != null) capturer.dispose();
        if (textureHelper != null) textureHelper.dispose();
        videoTrack.dispose();
        audioTrack.dispose();
        videoSource.dispose();
        audioSource.dispose();
        factory.dispose();
        egl.release();
    }

    private static class Sdp implements SdpObserver {
        @Override public void onCreateSuccess(SessionDescription d) { }
        @Override public void onSetSuccess() { }
        @Override public void onCreateFailure(String error) { }
        @Override public void onSetFailure(String error) { }
    }

    private final class Peer implements PeerConnection.Observer {
        final String id;
        final boolean offerer;
        final List<IceCandidate> pending = new ArrayList<>();
        PeerConnection connection;
        DataChannel channel;
        RtpSender videoSender;
        boolean hasRemote;
        private boolean restarted;

        Peer(String id, boolean offerer) {
            this.id = id;
            this.offerer = offerer;
        }

        final DataChannel.Observer channelObserver = new DataChannel.Observer() {
            @Override
            public void onBufferedAmountChange(long previous) {
            }

            @Override
            public void onStateChange() {
                onPeer(Peer.this, () -> {
                    if (channel.state() == DataChannel.State.OPEN) listener.onPeerConnected(id);
                });
            }

            @Override
            public void onMessage(DataChannel.Buffer buffer) {
                // buffer 只在回调期间有效，先复制
                byte[] bytes = new byte[buffer.data.remaining()];
                buffer.data.get(bytes);
                String text = new String(bytes, StandardCharsets.UTF_8);
                onPeer(Peer.this, () -> listener.onMessage(id, text));
            }
        };

        @Override
        public void onIceCandidate(IceCandidate c) {
            onPeer(this, () -> {
                try {
                    send("ice", id, new JSONObject().put("mid", c.sdpMid)
                            .put("line", c.sdpMLineIndex).put("sdp", c.sdp));
                } catch (JSONException ignored) {
                }
            });
        }

        @Override
        public void onTrack(RtpTransceiver transceiver) {
            MediaStreamTrack track = transceiver.getReceiver().track();
            if (track instanceof VideoTrack) {
                onPeer(this, () -> listener.onPeerVideo(id, (VideoTrack) track));
            }
        }

        @Override
        public void onConnectionChange(PeerConnection.PeerConnectionState state) {
            if (state != PeerConnection.PeerConnectionState.FAILED) return;
            onPeer(this, () -> {
                listener.onPeerFailed(id);
                // 重试一次打洞
                if (offerer && !restarted) {
                    restarted = true;
                    offer(this, true);
                }
            });
        }

        @Override public void onSignalingChange(PeerConnection.SignalingState state) { }
        @Override public void onIceConnectionChange(PeerConnection.IceConnectionState state) { }
        @Override public void onIceConnectionReceivingChange(boolean receiving) { }
        @Override public void onIceGatheringChange(PeerConnection.IceGatheringState state) { }
        public void onIceCandidatesRemoved(IceCandidate[] candidates) { }
        @Override public void onAddStream(MediaStream stream) { }
        @Override public void onRemoveStream(MediaStream stream) { }
        @Override public void onDataChannel(DataChannel dataChannel) { }
        @Override public void onRenegotiationNeeded() { }

        void dispose() {
            channel.unregisterObserver();
            channel.dispose();
            connection.dispose();
        }
    }
}

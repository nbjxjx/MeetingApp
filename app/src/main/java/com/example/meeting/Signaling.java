package com.example.meeting;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.eclipse.paho.client.mqttv3.IMqttActionListener;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.IMqttToken;
import org.eclipse.paho.client.mqttv3.MqttAsyncClient;
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * 通过公共 MQTT 服务器交换打洞信息。公共服务器上的消息别人能看到，
 * 所以主题名和内容都由会议号派生的密钥保护。
 */
final class Signaling {
    interface Listener {
        void onReady();
        void onSignal(JSONObject message);
        void onError(String text);
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final SecureRandom random = new SecureRandom();
    private final Listener listener;
    private final String myId;
    private SecretKeySpec key;
    private String topic;
    private MqttAsyncClient mqtt;
    private volatile boolean closed;

    Signaling(String myId, Listener listener) {
        this.myId = myId;
        this.listener = listener;
    }

    void connect(String room) {
        new Thread(() -> {
            try {
                byte[] salt = "meeting-app-v1".getBytes(StandardCharsets.UTF_8);
                byte[] raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                        .generateSecret(new PBEKeySpec(room.toCharArray(), salt, 100_000, 256))
                        .getEncoded();
                key = new SecretKeySpec(raw, "AES");
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(raw);
                topic = "mtg1/" + Base64.encodeToString(Arrays.copyOf(hash, 18),
                        Base64.URL_SAFE | Base64.NO_WRAP);
                open();
            } catch (Exception e) {
                ui.post(() -> listener.onError("无法连接信令服务器：" + e.getMessage()));
            }
        }).start();
    }

    private synchronized void open() throws Exception {
        if (closed) return;
        mqtt = new MqttAsyncClient(Config.MQTT_BROKER, "m" + myId, new MemoryPersistence());
        mqtt.setCallback(new MqttCallbackExtended() {
            @Override
            public void connectComplete(boolean reconnect, String uri) {
                try {
                    mqtt.subscribe(topic, 1, null, new IMqttActionListener() {
                        @Override
                        public void onSuccess(IMqttToken token) {
                            ui.post(() -> {
                                if (!closed) listener.onReady();
                            });
                        }

                        @Override
                        public void onFailure(IMqttToken token, Throwable error) {
                            ui.post(() -> listener.onError("订阅会议失败"));
                        }
                    });
                } catch (MqttException e) {
                    ui.post(() -> listener.onError("订阅会议失败"));
                }
            }

            @Override
            public void connectionLost(Throwable cause) {
            }

            @Override
            public void messageArrived(String t, MqttMessage message) {
                try {
                    JSONObject json = decrypt(message.getPayload());
                    String from = json.getString("from");
                    String to = json.optString("to");
                    if (from.equals(myId) || (!to.isEmpty() && !to.equals(myId))) return;
                    ui.post(() -> {
                        if (!closed) listener.onSignal(json);
                    });
                } catch (Exception ignored) {
                    // 无法解密的消息直接丢弃
                }
            }

            @Override
            public void deliveryComplete(IMqttDeliveryToken token) {
            }
        });

        MqttConnectOptions options = new MqttConnectOptions();
        options.setCleanSession(true);
        options.setAutomaticReconnect(true);
        options.setConnectionTimeout(15);
        options.setKeepAliveInterval(20);
        // 异常掉线时由服务器代发 bye
        options.setWill(topic, encrypt(new JSONObject().put("type", "bye").put("from", myId)), 1, false);
        mqtt.connect(options, null, new IMqttActionListener() {
            @Override
            public void onSuccess(IMqttToken token) {
            }

            @Override
            public void onFailure(IMqttToken token, Throwable error) {
                ui.post(() -> listener.onError("连接信令服务器失败，请检查网络后重进"));
            }
        });
    }

    synchronized void send(JSONObject message) {
        if (mqtt == null || !mqtt.isConnected()) return;
        try {
            message.put("from", myId);
            mqtt.publish(topic, encrypt(message), 1, false);
        } catch (Exception e) {
            listener.onError("发送信令失败");
        }
    }

    private byte[] encrypt(JSONObject json) throws Exception {
        byte[] iv = new byte[12];
        random.nextBytes(iv);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] body = cipher.doFinal(json.toString().getBytes(StandardCharsets.UTF_8));
        byte[] out = Arrays.copyOf(iv, 12 + body.length);
        System.arraycopy(body, 0, out, 12, body.length);
        return out;
    }

    private JSONObject decrypt(byte[] data) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, data, 0, 12));
        return new JSONObject(new String(cipher.doFinal(data, 12, data.length - 12), StandardCharsets.UTF_8));
    }

    synchronized void close() {
        if (closed) return;
        try {
            JSONObject bye = new JSONObject().put("type", "bye");
            send(bye);
        } catch (Exception ignored) {
        }
        closed = true;
        MqttAsyncClient client = mqtt;
        if (client == null) return;
        new Thread(() -> {
            try {
                client.disconnect(2000).waitForCompletion(3000);
            } catch (MqttException ignored) {
            }
            try {
                client.close(true);
            } catch (MqttException ignored) {
            }
        }).start();
    }
}

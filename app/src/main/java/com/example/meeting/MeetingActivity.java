package com.example.meeting;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.VideoTrack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;


public class MeetingActivity extends Activity {
    private static final int MAX_TILES = MeshClient.MAX_PEERS + 1;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Map<String, Participant> members = new LinkedHashMap<>();
    private final StringBuilder chatLog = new StringBuilder();

    private MeshClient client;
    private String room;
    private Participant me;
    private boolean speaker = true;
    private boolean joined;
    private long joinedAt;
    private int unread;
    private TextView chatView;
    private LinearLayout grid;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_meeting);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        room = getIntent().getStringExtra("room");
        me = new Participant("", getIntent().getStringExtra("name"));
        me.mic = getIntent().getBooleanExtra("mic", true);
        me.cam = getIntent().getBooleanExtra("cam", true);
        members.put("", me);
        grid = findViewById(R.id.grid);

        bindButtons();
        try {
            startClient();
        } catch (Exception e) {
            toast("音视频启动失败：" + e.getMessage());
            client = null;
            finish();
            return;
        }
        refresh();
        ui.post(clock);
    }

    private void startClient() {
        AudioManager audio = getSystemService(AudioManager.class);
        audio.setMode(AudioManager.MODE_IN_COMMUNICATION);
        applySpeaker();

        client = new MeshClient(getApplicationContext(), room, events);
        me.tile = new VideoTile(this, client.eglContext());
        client.start(me.tile.video);
        applyMic();
        applyCam();

        Intent service = new Intent(this, MeetingService.class);
        startForegroundService(service);
    }

    private final MeshClient.Listener events = new MeshClient.Listener() {
        @Override
        public void onSignalReady() {
            if (!joined) {
                joined = true;
                joinedAt = SystemClock.elapsedRealtime();
            }
        }

        @Override
        public void onPeerJoined(String id) {
            member(id);
            refresh();
        }

        @Override
        public void onPeerLeft(String id) {
            Participant p = members.remove(id);
            refresh();
            if (p != null && p.tile != null) {
                if (p.track != null) p.track.removeSink(p.tile.video);
                p.tile.release();
            }
        }

        @Override
        public void onPeerVideo(String id, VideoTrack track) {
            Participant p = member(id);
            p.track = track;
            // 窗格已存在时在这里绑定；否则由 layoutGrid 创建窗格时绑定
            if (p.tile != null) track.addSink(p.tile.video);
            refresh();
        }

        @Override
        public void onPeerConnected(String id) {
            member(id).status = "";
            sendState();
            refresh();
        }

        @Override
        public void onPeerFailed(String id) {
            member(id).status = "（直连失败）";
            refresh();
            toast("与一位成员打洞失败，可换 Wi-Fi 或开启 IPv6 后重进");
        }

        @Override
        public void onMessage(String id, String text) {
            receive(id, text);
        }

        @Override
        public void onError(String text) {
            toast(text);
        }
    };

    private Participant member(String id) {
        Participant p = members.get(id);
        if (p == null) {
            p = new Participant(id, "用户" + id.substring(0, Math.min(4, id.length())));
            members.put(id, p);
        }
        return p;
    }

    // ---------- 通过 P2P 数据通道同步昵称、开关状态和聊天 ----------

    private void sendState() {
        try {
            send(new JSONObject().put("type", "state").put("name", me.name)
                    .put("mic", me.mic).put("cam", me.cam));
        } catch (JSONException ignored) {
        }
    }

    private boolean send(JSONObject message) {
        return client != null && client.broadcast(message.toString());
    }

    private void receive(String id, String text) {
        try {
            JSONObject json = new JSONObject(text);
            Participant p = member(id);
            p.name = json.optString("name", p.name);
            if (p.name.isEmpty()) p.name = "参会者";
            if ("state".equals(json.optString("type"))) {
                p.mic = json.optBoolean("mic", true);
                p.cam = json.optBoolean("cam", true);
            } else if ("chat".equals(json.optString("type"))) {
                appendChat(p.name, json.optString("text"));
                if (chatView == null) unread++;
            }
            refresh();
        } catch (JSONException ignored) {
        }
    }

    private void appendChat(String name, String text) {
        chatLog.append(name).append("：").append(text).append('\n');
        if (chatView != null) chatView.setText(chatLog);
    }

    // ---------- 界面 ----------

    private void bindButtons() {
        findViewById(R.id.btnMic).setOnClickListener(v -> {
            me.mic = !me.mic;
            applyMic();
            sendState();
            refresh();
        });
        findViewById(R.id.btnCam).setOnClickListener(v -> {
            me.cam = !me.cam;
            applyCam();
            sendState();
            refresh();
        });
        findViewById(R.id.btnFlip).setOnClickListener(v -> client.switchCamera());
        findViewById(R.id.btnSpeaker).setOnClickListener(v -> {
            speaker = !speaker;
            applySpeaker();
            refresh();
        });
        findViewById(R.id.btnChat).setOnClickListener(v -> showChat());
        findViewById(R.id.btnMembers).setOnClickListener(v -> showMembers());
        findViewById(R.id.btnInvite).setOnClickListener(v -> {
            Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, me.name + " 邀请你参加会议，打开“云会议”输入会议号：" + room);
            startActivity(Intent.createChooser(share, "邀请参会"));
        });
        findViewById(R.id.btnLeave).setOnClickListener(v -> confirmLeave());
    }

    private void applyMic() {
        client.setMic(me.mic);
    }

    private void applyCam() {
        client.setCamera(me.cam);
    }

    @SuppressWarnings("deprecation")
    private void applySpeaker() {
        AudioManager audio = getSystemService(AudioManager.class);
        audio.setSpeakerphoneOn(speaker);
    }

    private void refresh() {
        ((Button) findViewById(R.id.btnMic)).setText(me.mic ? "静音" : "解除静音");
        ((Button) findViewById(R.id.btnCam)).setText(me.cam ? "关视频" : "开视频");
        ((Button) findViewById(R.id.btnSpeaker)).setText(speaker ? "扬声器" : "听筒");
        ((Button) findViewById(R.id.btnChat)).setText(unread > 0 ? "聊天(" + unread + ")" : "聊天");
        ((Button) findViewById(R.id.btnMembers)).setText("成员(" + members.size() + ")");
        layoutGrid();
    }

    private void layoutGrid() {
        List<Participant> shown = new ArrayList<>(members.values());
        if (shown.size() > MAX_TILES) shown = shown.subList(0, MAX_TILES);

        boolean changed = false;
        for (Participant p : shown) {
            if (p.tile == null) {
                p.tile = new VideoTile(this, client.eglContext());
                if (p.track != null) p.track.addSink(p.tile.video);
                changed = true;
            }
            p.tile.bind(p);
        }
        String signature = shown.size() + ":" + getResources().getConfiguration().orientation
                + ":" + shown.stream().map(p -> p.id).reduce("", (a, b) -> a + "," + b);
        // 成员没有变化时不重排，避免画面闪烁
        if (!changed && signature.equals(grid.getTag())) return;
        grid.setTag(signature);

        for (int i = 0; i < grid.getChildCount(); i++) {
            ((ViewGroup) grid.getChildAt(i)).removeAllViews();
        }
        grid.removeAllViews();

        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int count = shown.size();
        int columns = count <= 1 ? 1 : count == 2 ? (landscape ? 2 : 1) : count <= 4 ? 2 : 3;
        LinearLayout row = null;
        for (int i = 0; i < count; i++) {
            if (i % columns == 0) {
                row = new LinearLayout(this);
                grid.addView(row, new LinearLayout.LayoutParams(-1, 0, 1));
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
            params.setMargins(2, 2, 2, 2);
            row.addView(shown.get(i).tile, params);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        if (client != null) refresh();
    }

    private void showChat() {
        unread = 0;
        refresh();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 24, 48, 0);

        chatView = new TextView(this);
        chatView.setText(chatLog);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(chatView);
        box.addView(scroll, new LinearLayout.LayoutParams(-1,
                getResources().getDisplayMetrics().heightPixels / 3));

        EditText input = new EditText(this);
        input.setHint("输入消息");
        input.setMaxLines(3);
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(200)});
        box.addView(input);

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("会议聊天")
                .setView(box)
                .setPositiveButton("发送", null)
                .setNegativeButton("关闭", null)
                .create();
        dialog.setOnDismissListener(d -> chatView = null);
        dialog.show();
        // 覆盖默认行为，发送后不关闭对话框
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) return;
            try {
                if (send(new JSONObject().put("type", "chat").put("name", me.name).put("text", text))) {
                    appendChat("我", text);
                    input.setText("");
                    scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
                } else {
                    toast("发送失败，请稍后再试");
                }
            } catch (JSONException ignored) {
            }
        });
    }

    private void showMembers() {
        List<String> lines = new ArrayList<>();
        for (Participant p : members.values()) {
            lines.add(p.name + (p == me ? "（我）" : "")
                    + "  " + (p.mic ? "🎤" : "🔇") + (p.cam ? " 📷" : ""));
        }
        new AlertDialog.Builder(this)
                .setTitle("成员（" + members.size() + "）")
                .setItems(lines.toArray(new String[0]), null)
                .setPositiveButton("关闭", null)
                .show();
    }

    private final Runnable clock = new Runnable() {
        @Override
        public void run() {
            String time = "连接中…";
            if (joined) {
                long s = (SystemClock.elapsedRealtime() - joinedAt) / 1000;
                time = String.format(Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
            }
            ((TextView) findViewById(R.id.tvTitle)).setText("会议号 " + room + "\n" + time);
            ui.postDelayed(this, 1000);
        }
    };

    private void confirmLeave() {
        new AlertDialog.Builder(this)
                .setMessage("确定离开会议吗？")
                .setPositiveButton("离开", (d, w) -> finish())
                .setNegativeButton("取消", null)
                .show();
    }

    @Override
    public void onBackPressed() {
        confirmLeave();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    @Override
    protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        stopService(new Intent(this, MeetingService.class));
        for (Participant p : members.values()) {
            if (p.tile != null) p.tile.release();
        }
        if (client != null) {
            client.close();
            client = null;
            getSystemService(AudioManager.class).setMode(AudioManager.MODE_NORMAL);
        }
        super.onDestroy();
    }
}

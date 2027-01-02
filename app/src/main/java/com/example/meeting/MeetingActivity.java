package com.example.meeting;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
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
    private final List<String[]> messages = new ArrayList<>();
    private LinearLayout chatList;
    private ScrollView chatScroll;

    private MeshClient client;
    private RemoteAssist assist;
    private String room;
    private Participant me;
    private boolean speaker = true;
    private boolean joined;
    private int limit;
    private long joinedAt;
    private int unread;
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
        me.host = getIntent().getBooleanExtra("host", false);
        limit = getIntent().getIntExtra("max", 6);
        me.admitted = true;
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
        assist = new RemoteAssist(this, client, members);
        me.tile = new VideoTile(this, client.eglContext());
        client.start(me.tile.video);
        applyMic();
        applyCam();

        MeetingService.start(this, false, null);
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
            assist.onPeerLeft(id);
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
            assist.onPeerLeft(id);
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
                    .put("mic", me.mic).put("cam", me.cam).put("host", me.host)
                    .put("age", joined ? (SystemClock.elapsedRealtime() - joinedAt) / 1000 : 0));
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
            if (assist.handle(id, json)) return;
            if (json.optString("type").startsWith("host_")) {
                // 只听从管理员
                if (p.host) obey(json.optString("type"));
                return;
            }
            p.name = json.optString("name", p.name);
            if (p.name.isEmpty()) p.name = "参会者";
            if ("state".equals(json.optString("type"))) {
                p.mic = json.optBoolean("mic", true);
                p.cam = json.optBoolean("cam", true);
                p.host = json.optBoolean("host", false);
                if (me.host && !p.admitted) admit(p, json.optLong("age"));
            } else if ("chat".equals(json.optString("type"))) {
                appendChat(p.name, json.optString("text"));
                if (chatList == null) unread++;
            }
            refresh();
        } catch (JSONException ignored) {
        }
    }

    // ---------- 管理员指令 ----------

    private void obey(String type) {
        switch (type) {
            case "host_mute":
                me.mic = false;
                applyMic();
                toast("管理员已将你静音");
                break;
            case "host_cam_off":
                me.cam = false;
                applyCam();
                toast("管理员已关闭你的摄像头");
                break;
            case "host_full":
                toast("会议人数已满");
                finish();
                return;
            case "host_remove":
                toast("你已被管理员移出会议");
                finish();
                return;
            case "host_end":
                toast("管理员已结束会议");
                finish();
                return;
            default:
                return;
        }
        sendState();
        refresh();
    }

    /** 管理员执行人数上限：只拒绝刚进来的人，已在会议中的不受影响。 */
    private void admit(Participant p, long age) {
        int admitted = 0;
        for (Participant other : members.values()) {
            if (other.admitted) admitted++;
        }
        if (admitted >= limit && age < 20) command(p.id, "host_full");
        else p.admitted = true;
    }

    private void changeLimit() {
        EditText input = new EditText(this);
        input.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        input.setText(String.valueOf(limit));
        new AlertDialog.Builder(this)
                .setTitle("人数上限（2–16）")
                .setView(input)
                .setPositiveButton("确定", (d, w) -> {
                    try {
                        limit = Math.max(2, Math.min(MeshClient.MAX_PEERS + 1,
                                Integer.parseInt(input.getText().toString())));
                        toast("上限已改为 " + limit + " 人，已在会议中的成员不受影响");
                    } catch (NumberFormatException e) {
                        toast("请输入数字");
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void command(String id, String type) {
        try {
            String text = new JSONObject().put("type", type).toString();
            if (id == null) client.broadcast(text);
            else client.sendTo(id, text);
        } catch (JSONException ignored) {
        }
    }

    private void manage(Participant p) {
        String[] actions = {"将其静音", "关闭其摄像头", "移出会议"};
        String[] types = {"host_mute", "host_cam_off", "host_remove"};
        new AlertDialog.Builder(this)
                .setTitle(p.name)
                .setItems(actions, (d, which) -> command(p.id, types[which]))
                .show();
    }

    private void appendChat(String name, String text) {
        String[] message = {name, text};
        messages.add(message);
        if (chatList != null) {
            addBubble(message);
            chatScroll.post(() -> chatScroll.fullScroll(ScrollView.FOCUS_DOWN));
        }
    }

    /** name 为 null 表示自己发的消息。 */
    private void addBubble(String[] message) {
        boolean mine = message[0] == null;
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setGravity(mine ? Gravity.END : Gravity.START);
        row.setPadding(0, Sheet.dp(this, 6), 0, Sheet.dp(this, 6));
        if (!mine) {
            TextView name = new TextView(this);
            name.setText(message[0]);
            name.setTextSize(11);
            name.setTextColor(Color.GRAY);
            row.addView(name, new LinearLayout.LayoutParams(-2, -2));
        }
        TextView bubble = new TextView(this);
        bubble.setText(message[1]);
        bubble.setTextSize(15);
        bubble.setTextColor(mine ? Color.rgb(8, 9, 12) : Color.rgb(245, 246, 248));
        bubble.setBackgroundResource(mine ? R.drawable.bg_bubble_me : R.drawable.bg_bubble);
        bubble.setPadding(Sheet.dp(this, 12), Sheet.dp(this, 8), Sheet.dp(this, 12), Sheet.dp(this, 8));
        bubble.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 3 / 4);
        row.addView(bubble, new LinearLayout.LayoutParams(-2, -2));
        chatList.addView(row, new LinearLayout.LayoutParams(-1, -2));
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
        findViewById(R.id.btnAssist).setOnClickListener(v -> assist.pick());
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
        tool(R.id.btnMicIcon, R.id.btnMicText, me.mic ? R.drawable.ic_mic : R.drawable.ic_mic_off,
                me.mic ? "静音" : "解除静音", me.mic);
        tool(R.id.btnCamIcon, R.id.btnCamText, me.cam ? R.drawable.ic_cam : R.drawable.ic_cam_off,
                me.cam ? "关视频" : "开视频", me.cam);
        findViewById(R.id.btnSpeaker).setAlpha(speaker ? 1f : 0.4f);
        badge(R.id.btnChatBadge, unread);
        ((TextView) findViewById(R.id.btnMembersText)).setText("成员(" + members.size() + ")");
        layoutGrid();
        updateStage();
    }

    /** 没有任何人开视频时换成圆球头像。 */
    private void updateStage() {
        boolean video = false;
        List<String> names = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (Participant p : members.values()) {
            video |= p.cam;
            names.add(p.name);
            labels.add((p.mic ? "" : "🔇 ") + p.name + (p == me ? "（我）" : "") + (p.host ? " ·管理员" : "") + p.status);
        }
        AvatarStage stage = findViewById(R.id.stage);
        stage.show(names, labels);
        stage.setVisibility(video ? View.GONE : View.VISIBLE);
        grid.setVisibility(video ? View.VISIBLE : View.INVISIBLE);
    }

    private void tool(int iconId, int textId, int image, String label, boolean on) {
        ImageView icon = findViewById(iconId);
        icon.setImageResource(image);
        icon.setColorFilter(on ? Color.WHITE : Color.rgb(229, 72, 77));
        ((TextView) findViewById(textId)).setText(label);
    }

    private void badge(int id, int count) {
        TextView view = findViewById(id);
        view.setText(count > 99 ? "99+" : String.valueOf(count));
        view.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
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
        int columns = count <= 1 ? 1 : count == 2 ? (landscape ? 2 : 1) : count <= 4 ? 2 : count <= 9 ? 3 : 4;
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
        if (client != null) {
            refresh();
            assist.onRotate();
        }
    }

    private void showChat() {
        unread = 0;
        refresh();
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);

        chatList = new LinearLayout(this);
        chatList.setOrientation(LinearLayout.VERTICAL);
        chatScroll = new ScrollView(this);
        chatScroll.addView(chatList);
        box.addView(chatScroll, new LinearLayout.LayoutParams(-1,
                getResources().getDisplayMetrics().heightPixels * 2 / 5));
        for (String[] message : messages) addBubble(message);
        chatScroll.post(() -> chatScroll.fullScroll(ScrollView.FOCUS_DOWN));

        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        EditText input = new EditText(this);
        input.setHint("说点什么…");
        input.setMaxLines(3);
        input.setTextColor(Color.rgb(245, 246, 248));
        input.setHintTextColor(Color.GRAY);
        input.setBackgroundResource(R.drawable.bg_input);
        input.setPadding(Sheet.dp(this, 14), Sheet.dp(this, 10), Sheet.dp(this, 14), Sheet.dp(this, 10));
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(200)});
        bar.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        Button send = new Button(this);
        send.setText("发送");
        send.setTextColor(Color.rgb(8, 9, 12));
        send.setBackgroundResource(R.drawable.bg_primary);
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(Sheet.dp(this, 72), Sheet.dp(this, 42));
        sendParams.setMarginStart(Sheet.dp(this, 8));
        bar.addView(send, sendParams);
        box.addView(bar);

        send.setOnClickListener(v -> {
            String text = input.getText().toString().trim();
            if (text.isEmpty()) return;
            try {
                if (send(new JSONObject().put("type", "chat").put("name", me.name).put("text", text))) {
                    appendChat(null, text);
                    input.setText("");
                } else {
                    toast("发送失败，请稍后再试");
                }
            } catch (JSONException ignored) {
            }
        });

        Dialog dialog = Sheet.create(this, "聊天", box);
        dialog.setOnDismissListener(d -> {
            chatList = null;
            chatScroll = null;
        });
        dialog.show();
    }

    private void showMembers() {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        for (Participant p : members.values()) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(this);
            name.setText(p.name + (p == me ? "（我）" : "") + (p.host ? " ·管理员" : "") + p.status);
            if (me.host && p != me) row.setOnClickListener(v -> manage(p));
            name.setTextColor(Color.rgb(245, 246, 248));
            name.setTextSize(15);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(stateIcon(p.mic ? R.drawable.ic_mic : R.drawable.ic_mic_off, p.mic));
            row.addView(stateIcon(p.cam ? R.drawable.ic_cam : R.drawable.ic_cam_off, p.cam));
            list.addView(row, new LinearLayout.LayoutParams(-1, Sheet.dp(this, 52)));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        if (me.host) {
            Button muteAll = new Button(this);
            muteAll.setText("全员静音（点成员可单独管理）");
            muteAll.setOnClickListener(v -> command(null, "host_mute"));
            list.addView(muteAll);
            Button max = new Button(this);
            max.setText("修改人数上限（当前 " + limit + "）");
            max.setOnClickListener(v -> changeLimit());
            list.addView(max);
        }
        Sheet.create(this, "成员（" + members.size() + "）", scroll).show();
    }

    private ImageView stateIcon(int image, boolean on) {
        ImageView icon = new ImageView(this);
        icon.setImageResource(image);
        icon.setColorFilter(on ? Color.rgb(134, 144, 156) : Color.rgb(229, 72, 77));
        int pad = Sheet.dp(this, 8);
        icon.setPadding(pad, pad, pad, pad);
        icon.setLayoutParams(new LinearLayout.LayoutParams(Sheet.dp(this, 38), Sheet.dp(this, 38)));
        return icon;
    }

    private final Runnable clock = new Runnable() {
        @Override
        public void run() {
            String time = "连接中…";
            if (joined) {
                long s = (SystemClock.elapsedRealtime() - joinedAt) / 1000;
                time = String.format(Locale.US, "%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
            }
            ((TextView) findViewById(R.id.tvTitle)).setText(room.replaceAll("(.{4})(?!$)", "$1 ") + "\n" + time);
            ui.postDelayed(this, 1000);
        }
    };

    private void confirmLeave() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        if (me.host) {
            builder.setNeutralButton("结束会议", (d, w) -> {
                command(null, "host_end");
                // 给指令留出发送时间
                ui.postDelayed(this::finish, 500);
            });
        }
        builder.setMessage("确定离开会议吗？")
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
    protected void onResume() {
        super.onResume();
        if (assist != null) assist.onResume();
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == RemoteAssist.REQ_SCREEN && assist != null) assist.onScreenResult(result, data);
    }

    @Override
    protected void onDestroy() {
        if (assist != null && client != null) assist.stop();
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

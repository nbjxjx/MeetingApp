package com.example.meeting;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Point;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.webrtc.RendererCommon;
import org.webrtc.SurfaceViewRenderer;

import java.util.Map;

/**
 * 远程协助的两端逻辑。被控端：弹窗确认 → 无障碍服务 → 系统录屏授权，缺一不可；
 * 只有获准的那一位成员能看到屏幕、发送操作。
 */
final class RemoteAssist {
    static final int REQ_SCREEN = 21;

    private final Activity activity;
    private final MeshClient client;
    private final Map<String, Participant> members;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private String asked;        // 我请求控制谁
    private String controlling;  // 我正在控制谁
    private String pending;      // 我同意了谁，等待系统授权
    private String controlledBy; // 谁正在控制我
    private AlertDialog consent;
    private String consentFrom;
    private boolean waitingAccessibility;
    private Dialog viewer;
    private SurfaceViewRenderer screen;

    RemoteAssist(Activity activity, MeshClient client, Map<String, Participant> members) {
        this.activity = activity;
        this.client = client;
        this.members = members;
    }

    private boolean busy() {
        return asked != null || controlling != null || pending != null || controlledBy != null || consent != null;
    }

    private String nameOf(String id) {
        Participant p = members.get(id);
        return p == null ? "对方" : p.name;
    }

    private void toast(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }

    private void send(String id, JSONObject message) {
        client.sendTo(id, message.toString());
    }

    private static JSONObject message(String type) {
        try {
            return new JSONObject().put("type", type);
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    void pick() {
        if (controlledBy != null) {
            stop();
            return;
        }
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        Dialog sheet = Sheet.create(activity, "请求协助对方的手机", list);
        for (Participant p : members.values()) {
            if (p.id.isEmpty()) continue;
            Button item = new Button(activity);
            item.setText(p.name);
            item.setOnClickListener(v -> {
                sheet.dismiss();
                if (busy()) {
                    toast("已有进行中的协助请求");
                    return;
                }
                asked = p.id;
                send(p.id, message("ctl_request"));
                toast("已发送请求，等待对方同意");
                ui.postDelayed(() -> {
                    if (p.id.equals(asked)) {
                        asked = null;
                        send(p.id, message("ctl_stop"));
                    }
                }, 90_000);
            });
            list.addView(item);
        }
        if (list.getChildCount() == 0) {
            TextView empty = new TextView(activity);
            empty.setText("还没有其他成员");
            empty.setTextColor(Color.GRAY);
            empty.setGravity(Gravity.CENTER);
            list.addView(empty);
        }
        sheet.show();
    }

    /** 返回 true 表示是协助消息且已处理。 */
    boolean handle(String id, JSONObject json) {
        switch (json.optString("type")) {
            case "ctl_request":
                if (busy()) send(id, message("ctl_reject"));
                else ask(id);
                return true;
            case "ctl_accept":
                if (id.equals(asked)) {
                    asked = null;
                    controlling = id;
                    openViewer(id);
                }
                return true;
            case "ctl_reject":
                if (id.equals(asked)) {
                    asked = null;
                    toast(nameOf(id) + " 未同意协助");
                }
                return true;
            case "ctl_stop":
                onPeerLeft(id);
                return true;
            case "ctl_input":
                // 只执行当前获准者的操作
                RemoteControlService service = RemoteControlService.instance;
                if (id.equals(controlledBy) && service != null) {
                    if (json.has("key")) service.key(json.optString("key"));
                    else service.gesture(json.optJSONArray("path"), json.optLong("ms"));
                }
                return true;
            default:
                return false;
        }
    }

    // ---------- 被控端 ----------

    private void ask(String id) {
        consentFrom = id;
        consent = new AlertDialog.Builder(activity)
                .setTitle(nameOf(id) + " 请求控制你的手机")
                .setMessage("对方将看到你的整个屏幕（含通知和输入内容），并能点击和滑动。\n\n"
                        + "⚠ 警惕诈骗：陌生人、自称客服或公检法的人要求协助，请立即拒绝。"
                        + "协助期间不要打开银行或支付应用。")
                .setCancelable(false)
                .setPositiveButton("允许", (d, w) -> {
                    consent = null;
                    pending = id;
                    proceed();
                })
                .setNegativeButton("拒绝", (d, w) -> {
                    consent = null;
                    send(id, message("ctl_reject"));
                })
                .show();
        // 强制阅读几秒后才能点“允许”
        Button allow = consent.getButton(AlertDialog.BUTTON_POSITIVE);
        allow.setEnabled(false);
        new CountDownTimer(5000, 1000) {
            @Override
            public void onTick(long left) {
                allow.setText("允许（" + (left / 1000 + 1) + "）");
            }

            @Override
            public void onFinish() {
                allow.setText("允许");
                allow.setEnabled(true);
            }
        }.start();
    }

    private void proceed() {
        if (pending == null) return;
        if (RemoteControlService.instance == null) {
            waitingAccessibility = true;
            new AlertDialog.Builder(activity)
                    .setTitle("还需开启无障碍权限")
                    .setMessage("在无障碍设置中开启“云会议”，然后返回本应用。\n\n"
                            + "如果提示“受限制的设置”：先点“应用信息”，右上角菜单选“允许受限制的设置”。")
                    .setCancelable(false)
                    .setPositiveButton("去开启", (d, w) ->
                            activity.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)))
                    .setNeutralButton("应用信息", (d, w) -> activity.startActivity(
                            new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.parse("package:" + activity.getPackageName()))))
                    .setNegativeButton("取消", (d, w) -> stop())
                    .show();
            return;
        }
        MediaProjectionManager manager = activity.getSystemService(MediaProjectionManager.class);
        Intent capture = Build.VERSION.SDK_INT >= 34
                ? manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : manager.createScreenCaptureIntent();
        activity.startActivityForResult(capture, REQ_SCREEN);
    }

    /** 仅在等待用户开启无障碍时，返回本应用后继续。 */
    void onResume() {
        if (!waitingAccessibility) return;
        // 服务连接可能稍慢于界面恢复
        ui.postDelayed(() -> {
            if (waitingAccessibility) {
                waitingAccessibility = false;
                proceed();
            }
        }, 600);
    }

    void onScreenResult(int result, Intent data) {
        String id = pending;
        if (id == null) return;
        if (result != Activity.RESULT_OK || data == null) {
            stop();
            return;
        }
        MeetingService.start(activity, true, () -> {
            if (!id.equals(pending) || RemoteControlService.instance == null) return;
            try {
                Point size = captureSize();
                client.startScreen(id, data, new MediaProjection.Callback() {
                    @Override
                    public void onStop() {
                        ui.post(RemoteAssist.this::stop);
                    }
                }, size.x, size.y);
            } catch (RuntimeException e) {
                toast("无法开始屏幕共享");
                stop();
                return;
            }
            pending = null;
            controlledBy = id;
            RemoteControlService.instance.showStop(this::stop);
            send(id, message("ctl_accept"));
        });
    }

    @SuppressWarnings("deprecation")
    private Point captureSize() {
        Point size = new Point();
        activity.getWindowManager().getDefaultDisplay().getRealSize(size);
        float scale = Math.min(1f, 1280f / Math.max(size.x, size.y));
        return new Point(Math.round(size.x * scale) & ~1, Math.round(size.y * scale) & ~1);
    }

    void onRotate() {
        if (controlledBy != null) {
            Point size = captureSize();
            client.resizeScreen(size.x, size.y);
        }
    }

    // ---------- 控制端 ----------

    private void openViewer(String id) {
        Participant target = members.get(id);
        if (target == null || target.track == null) {
            stop();
            return;
        }
        screen = new SurfaceViewRenderer(activity);
        screen.init(client.eglContext(), null);
        screen.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT);
        target.track.addSink(screen);

        JSONArray path = new JSONArray();
        long[] down = new long[1];
        screen.setOnTouchListener((view, event) -> {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                while (path.length() > 0) path.remove(0);
                down[0] = SystemClock.uptimeMillis();
            }
            if (path.length() < 120 || action == MotionEvent.ACTION_UP) {
                try {
                    path.put((double) (event.getX() / view.getWidth()));
                    path.put((double) (event.getY() / view.getHeight()));
                } catch (JSONException ignored) {
                }
            }
            if (action == MotionEvent.ACTION_UP) {
                try {
                    send(id, message("ctl_input").put("path", path)
                            .put("ms", SystemClock.uptimeMillis() - down[0]));
                } catch (JSONException ignored) {
                }
            }
            return true;
        });

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_meeting);
        FrameLayout stage = new FrameLayout(activity);
        stage.addView(screen, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout bar = new LinearLayout(activity);
        String[][] keys = {{"返回", "back"}, {"主页", "home"}, {"任务", "recents"}, {"结束", ""}};
        for (String[] key : keys) {
            Button button = new Button(activity);
            button.setText(key[0]);
            button.setOnClickListener(v -> {
                if (key[1].isEmpty()) {
                    stop();
                    return;
                }
                try {
                    send(id, message("ctl_input").put("key", key[1]));
                } catch (JSONException ignored) {
                }
            });
            bar.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        }
        root.addView(bar);

        viewer = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
        viewer.setContentView(root);
        viewer.setOnCancelListener(d -> stop());
        viewer.show();
    }

    // ---------- 结束 ----------

    void onPeerLeft(String id) {
        if (id.equals(asked) || id.equals(controlling) || id.equals(pending) || id.equals(controlledBy)) {
            stop(false);
            toast("远程协助已结束");
        }
        if (consent != null && id.equals(consentFrom)) {
            consent.dismiss();
            consent = null;
        }
    }

    void stop() {
        stop(true);
    }

    private void stop(boolean notify) {
        String other = controlledBy != null ? controlledBy : controlling != null ? controlling
                : pending != null ? pending : asked;
        boolean sharing = controlledBy != null;
        boolean preparing = pending != null;
        Participant target = controlling == null ? null : members.get(controlling);
        asked = controlling = pending = controlledBy = null;
        waitingAccessibility = false;

        if (notify && other != null) send(other, message(preparing ? "ctl_reject" : "ctl_stop"));
        if (sharing || preparing) {
            client.stopScreen();
            if (RemoteControlService.instance != null) RemoteControlService.instance.hideStop();
            if (sharing) MeetingService.start(activity, false, null);
        }
        if (screen != null) {
            if (target != null && target.track != null) target.track.removeSink(screen);
            screen.release();
            screen = null;
        }
        if (viewer != null) {
            viewer.dismiss();
            viewer = null;
        }
    }
}

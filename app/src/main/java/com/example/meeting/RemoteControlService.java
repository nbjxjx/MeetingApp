package com.example.meeting;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Button;

import org.json.JSONArray;

/** 注入对方的操作，并显示常驻的“停止协助”按钮。是否接受指令由 RemoteAssist 判断。 */
public class RemoteControlService extends AccessibilityService {
    static RemoteControlService instance;
    private Button stopButton;

    @Override
    protected void onServiceConnected() {
        instance = this;
    }

    @Override
    public void onDestroy() {
        hideStop();
        instance = null;
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
    }

    @Override
    public void onInterrupt() {
    }

    void showStop(Runnable onStop) {
        hideStop();
        stopButton = new Button(this);
        stopButton.setText("停止远程协助");
        stopButton.setTextColor(Color.WHITE);
        stopButton.setBackgroundColor(0xE6E5484D);
        stopButton.setOnClickListener(v -> onStop.run());
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        params.y = 80;
        getSystemService(WindowManager.class).addView(stopButton, params);
    }

    void hideStop() {
        if (stopButton != null) {
            getSystemService(WindowManager.class).removeView(stopButton);
            stopButton = null;
        }
    }

    /** points 为归一化坐标 [x1,y1,x2,y2,...]。 */
    @SuppressWarnings("deprecation")
    void gesture(JSONArray points, long duration) {
        if (points == null || points.length() < 2) return;
        Point size = new Point();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealSize(size);
        Path path = new Path();
        for (int i = 0; i + 1 < points.length(); i += 2) {
            float x = (float) Math.max(0, Math.min(1, points.optDouble(i))) * (size.x - 1);
            float y = (float) Math.max(0, Math.min(1, points.optDouble(i + 1))) * (size.y - 1);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        long time = Math.max(40, Math.min(3000, duration));
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, time)).build(), null, null);
    }

    void key(String key) {
        if ("back".equals(key)) performGlobalAction(GLOBAL_ACTION_BACK);
        else if ("home".equals(key)) performGlobalAction(GLOBAL_ACTION_HOME);
        else if ("recents".equals(key)) performGlobalAction(GLOBAL_ACTION_RECENTS);
    }
}

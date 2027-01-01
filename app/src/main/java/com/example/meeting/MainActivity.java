package com.example.meeting;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.Toast;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_PERMISSION = 1;

    private EditText etName, etRoom, etMax;
    private CompoundButton cbMic, cbCam;
    private String pendingRoom;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        etName = findViewById(R.id.etName);
        etRoom = findViewById(R.id.etRoom);
        etMax = findViewById(R.id.etMax);
        etMax.setText(String.valueOf(prefs().getInt("max", 6)));
        cbMic = findViewById(R.id.cbMic);
        cbCam = findViewById(R.id.cbCam);
        etName.setText(prefs().getString("name", Build.MODEL));
        etRoom.setText(prefs().getString("room", ""));

        findViewById(R.id.btnJoin).setOnClickListener(v -> {
            String room = etRoom.getText().toString().trim();
            if (room.length() != 12) {
                toast("请输入 12 位会议号");
                return;
            }
            start(room);
        });
        findViewById(R.id.btnDisclaimer).setOnClickListener(v -> Disclaimer.show(this, false, () -> { }));
        if (!prefs().getBoolean("agreed", false)) {
            Disclaimer.show(this, true, () -> prefs().edit().putBoolean("agreed", true).apply());
        }

        findViewById(R.id.btnJoinTop).setOnClickListener(v -> {
            etRoom.setText("");
            etRoom.requestFocus();
            getSystemService(android.view.inputmethod.InputMethodManager.class).showSoftInput(etRoom, 0);
        });
        findViewById(R.id.btnQuick).setOnClickListener(v -> {
            SecureRandom random = new SecureRandom();
            StringBuilder digits = new StringBuilder();
            for (int i = 0; i < 12; i++) digits.append(random.nextInt(10));
            String room = digits.toString();
            etRoom.setText(room);
            // 自己创建的会议号记下来，重进仍是管理员
            prefs().edit().putString("hosted", room).apply();
            start(room);
        });
    }

    private void start(String room) {
        pendingRoom = room;
        List<String> need = new ArrayList<>();
        addIfMissing(need, Manifest.permission.RECORD_AUDIO);
        addIfMissing(need, Manifest.permission.CAMERA);
        if (need.isEmpty()) {
            openMeeting();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            addIfMissing(need, Manifest.permission.POST_NOTIFICATIONS);
        }
        requestPermissions(need.toArray(new String[0]), REQ_PERMISSION);
    }

    private void addIfMissing(List<String> list, String permission) {
        if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
            list.add(permission);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code != REQ_PERMISSION) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openMeeting();
        } else {
            toast("需要麦克风和摄像头权限才能入会");
        }
    }

    private void openMeeting() {
        String name = etName.getText().toString().trim();
        if (name.isEmpty()) name = "参会者";
        int max = 6;
        try {
            max = Integer.parseInt(etMax.getText().toString().trim());
        } catch (NumberFormatException ignored) {
        }
        max = Math.max(2, Math.min(MeshClient.MAX_PEERS + 1, max));
        etMax.setText(String.valueOf(max));
        prefs().edit().putInt("max", max).putString("name", name).putString("room", pendingRoom).apply();
        startActivity(new Intent(this, MeetingActivity.class)
                .putExtra("room", pendingRoom)
                .putExtra("max", max)
                .putExtra("host", pendingRoom.equals(prefs().getString("hosted", "")))
                .putExtra("name", name)
                .putExtra("mic", cbMic.isChecked())
                .putExtra("cam", cbCam.isChecked()));
    }

    private SharedPreferences prefs() {
        return getSharedPreferences("meeting", MODE_PRIVATE);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }
}

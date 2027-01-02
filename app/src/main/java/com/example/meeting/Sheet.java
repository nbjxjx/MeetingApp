package com.example.meeting;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 底部弹出面板。 */
final class Sheet {
    static Dialog create(Activity activity, String title, View content) {
        int pad = dp(activity, 16);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundResource(R.drawable.bg_sheet);
        box.setPadding(pad, pad, pad, pad);

        TextView heading = new TextView(activity);
        heading.setText(title);
        heading.setTextColor(Color.rgb(245, 246, 248));
        heading.setTextSize(17);
        heading.setGravity(Gravity.CENTER);
        heading.setPadding(0, 0, 0, pad);
        box.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        box.addView(content, new LinearLayout.LayoutParams(-1, -2));

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(box);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.setLayout(-1, -2);
        window.setGravity(Gravity.BOTTOM);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        return dialog;
    }

    static int dp(Activity activity, int value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }

    private Sheet() {}
}

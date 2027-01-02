package com.example.meeting;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import org.webrtc.EglBase;
import org.webrtc.RendererCommon;
import org.webrtc.SurfaceViewRenderer;

/** 单个视频窗格：画面、关闭摄像头时的占位、昵称标签。 */
final class VideoTile extends FrameLayout {
    final SurfaceViewRenderer video;
    private final FrameLayout cover;
    private final TextView placeholder;
    private final TextView label;
    private boolean released;

    VideoTile(Context context, EglBase.Context egl) {
        super(context);
        video = new SurfaceViewRenderer(context);
        video.init(egl, null);
        video.setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FILL);
        addView(video, new LayoutParams(-1, -1, Gravity.CENTER));

        cover = new FrameLayout(context);
        cover.setBackgroundColor(Color.rgb(13, 14, 18));
        addView(cover, new LayoutParams(-1, -1));

        placeholder = new TextView(context);
        placeholder.setGravity(Gravity.CENTER);
        placeholder.setTextColor(Color.WHITE);
        placeholder.setTextSize(28);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Color.rgb(34, 37, 47));
        circle.setStroke(2, Color.argb(150, 130, 140, 162));
        placeholder.setBackground(circle);
        int size = Math.round(72 * context.getResources().getDisplayMetrics().density);
        cover.addView(placeholder, new LayoutParams(size, size, Gravity.CENTER));

        label = new TextView(context);
        label.setTextColor(Color.WHITE);
        label.setTextSize(12);
        label.setPadding(12, 6, 12, 6);
        label.setBackgroundColor(0x99000000);
        addView(label, new LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));
    }

    void bind(Participant p) {
        boolean self = p.id.isEmpty();
        label.setText((p.mic ? "" : "🔇 ") + p.name + (self ? "（我）" : "") + p.status);
        placeholder.setText(p.name.isEmpty() ? "?" : p.name.substring(0, p.name.offsetByCodePoints(0, 1)));
        cover.setVisibility(p.cam ? View.GONE : View.VISIBLE);
    }

    void release() {
        if (released) return;
        released = true;
        video.release();
    }
}

package com.example.meeting;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** 没有任何人开视频时显示的漂浮圆球头像。 */
public class AvatarStage extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<String> names = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();

    public AvatarStage(Context context, AttributeSet attributes) {
        super(context, attributes);
        paint.setTextAlign(Paint.Align.CENTER);
    }

    void show(List<String> names, List<String> labels) {
        this.names.clear();
        this.names.addAll(names);
        this.labels.clear();
        this.labels.addAll(labels);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int count = names.size();
        if (count == 0) return;
        int columns = count == 1 ? 1 : count <= 4 ? 2 : count <= 9 ? 3 : 4;
        int rows = (count + columns - 1) / columns;
        float cellW = getWidth() / (float) columns;
        float cellH = Math.min(getHeight() / (float) rows, cellW * 1.35f);
        float top = (getHeight() - cellH * rows) / 2;
        float radius = Math.min(cellW, cellH) * (count == 1 ? 0.26f : 0.3f);
        double time = SystemClock.uptimeMillis() / 700.0;
        float density = getResources().getDisplayMetrics().density;

        for (int i = 0; i < count; i++) {
            int inRow = Math.min(columns, count - i / columns * columns);
            float cx = (getWidth() - inRow * cellW) / 2 + cellW * (i % columns + 0.5f);
            float cy = top + cellH * (i / columns + 0.45f) + (float) Math.sin(time + i * 1.7) * 6 * density;
            // 石墨色球体，细边缘光
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(new RadialGradient(cx - radius * 0.3f, cy - radius * 0.6f, radius * 1.8f,
                    0xFF4E5566, 0xFF16181F, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(density);
            paint.setColor(0x96828CA2);
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setStyle(Paint.Style.FILL);

            String name = names.get(i);
            paint.setColor(Color.rgb(245, 246, 248));
            paint.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL));
            paint.setTextSize(radius * 0.65f);
            canvas.drawText(name.substring(0, name.offsetByCodePoints(0, 1)), cx, cy + radius * 0.27f, paint);
            paint.setTextSize(13 * density);
            canvas.drawText(labels.get(i), cx, cy + radius + 24 * density, paint);
        }
        postInvalidateOnAnimation();
    }

}

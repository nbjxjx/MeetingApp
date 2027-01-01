package com.example.meeting;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** 没有任何人开视频时显示的漂浮圆球头像。 */
public class AvatarStage extends View {
    private static final int[] COLORS = {0xFF4DA3FF, 0xFF9B6BFF, 0xFF1FC7A6, 0xFFFF8A5B, 0xFFFF6B9A, 0xFFF5B83D};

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
            int color = COLORS[(names.get(i).hashCode() & 0x7fffffff) % COLORS.length];

            paint.setShader(new RadialGradient(cx, cy, radius * 1.5f,
                    (color & 0x00FFFFFF) | 0x66000000, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, radius * 1.5f, paint);
            paint.setShader(new RadialGradient(cx - radius * 0.35f, cy - radius * 0.4f, radius * 1.5f,
                    new int[]{Color.WHITE, color, darker(color)}, new float[]{0f, 0.45f, 1f},
                    Shader.TileMode.CLAMP));
            canvas.drawCircle(cx, cy, radius, paint);
            paint.setShader(null);

            String name = names.get(i);
            paint.setColor(Color.WHITE);
            paint.setTextSize(radius * 0.75f);
            canvas.drawText(name.substring(0, name.offsetByCodePoints(0, 1)), cx, cy + radius * 0.27f, paint);
            paint.setTextSize(13 * density);
            canvas.drawText(labels.get(i), cx, cy + radius + 24 * density, paint);
        }
        postInvalidateOnAnimation();
    }

    private static int darker(int color) {
        return Color.rgb(Color.red(color) / 2, Color.green(color) / 2, Color.blue(color) / 2);
    }
}

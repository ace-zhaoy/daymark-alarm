package hk.daymark.clock.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/**
 * Analog clock dial rendered strictly from 基础度量.json geometry:
 * coordinate space 104x104, outer ring r=47 (#829B87, sw=0.85),
 * 36 ticks every 10 deg (#9DB299, major every 3rd r=37..43 sw=1.35, minor r=41..43 sw=0.75),
 * hour hand len=23 sw=3 (#F7F4E1), minute hand len=34 sw=2 (#ECC68B), center dot r=3 (#ECC68B).
 */
public class ClockDialView extends View {
    private static final float COORD_SIZE = 104f;
    private static final float CENTER = 52f;

    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tickPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hourPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint minutePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private int hour = 7;
    private int minute = 30;

    public ClockDialView(Context context) {
        super(context);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setColor(Color.parseColor("#829B87"));

        tickPaint.setStyle(Paint.Style.STROKE);
        tickPaint.setColor(Color.parseColor("#9DB299"));
        tickPaint.setStrokeCap(Paint.Cap.ROUND);

        hourPaint.setStyle(Paint.Style.STROKE);
        hourPaint.setColor(Color.parseColor("#F7F4E1"));
        hourPaint.setStrokeCap(Paint.Cap.ROUND);

        minutePaint.setStyle(Paint.Style.STROKE);
        minutePaint.setColor(Color.parseColor("#ECC68B"));
        minutePaint.setStrokeCap(Paint.Cap.ROUND);

        dotPaint.setStyle(Paint.Style.FILL);
        dotPaint.setColor(Color.parseColor("#ECC68B"));
    }

    public void setTime(int hour, int minute) {
        this.hour = hour;
        this.minute = minute;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float size = Math.min(getWidth(), getHeight());
        if (size <= 0f) return;
        float scale = size / COORD_SIZE;
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;

        // Outer ring
        ringPaint.setStrokeWidth(0.85f * scale);
        canvas.drawCircle(cx, cy, 47f * scale, ringPaint);

        // 36 ticks every 10 degrees starting from 12 o'clock clockwise
        for (int i = 0; i < 36; i++) {
            double rad = Math.toRadians(i * 10.0 - 90.0);
            float cos = (float) Math.cos(rad);
            float sin = (float) Math.sin(rad);
            boolean major = (i % 3 == 0);
            float rIn = (major ? 37f : 41f) * scale;
            float rOut = 43f * scale;
            tickPaint.setStrokeWidth((major ? 1.35f : 0.75f) * scale);
            canvas.drawLine(cx + cos * rIn, cy + sin * rIn, cx + cos * rOut, cy + sin * rOut, tickPaint);
        }

        // Hour hand (includes fractional minute angle)
        double hourDeg = ((hour % 12) + minute / 60.0) * 30.0 - 90.0;
        double hourRad = Math.toRadians(hourDeg);
        hourPaint.setStrokeWidth(3f * scale);
        canvas.drawLine(
                cx, cy,
                cx + (float) Math.cos(hourRad) * 23f * scale,
                cy + (float) Math.sin(hourRad) * 23f * scale,
                hourPaint
        );

        // Minute hand
        double minDeg = minute * 6.0 - 90.0;
        double minRad = Math.toRadians(minDeg);
        minutePaint.setStrokeWidth(2f * scale);
        canvas.drawLine(
                cx, cy,
                cx + (float) Math.cos(minRad) * 34f * scale,
                cy + (float) Math.sin(minRad) * 34f * scale,
                minutePaint
        );

        // Center dot
        canvas.drawCircle(cx, cy, 3f * scale, dotPaint);
    }
}

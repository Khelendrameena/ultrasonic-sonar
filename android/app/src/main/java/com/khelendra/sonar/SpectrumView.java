package com.khelendra.sonar;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

/**
 * Live bar graph zoomed to carrier +/- 200 Hz.
 * Lower sideband (motion away) = orange, center (static) = grey,
 * upper sideband (approaching) = teal. Bars are dB relative to the
 * carrier peak (0 dB top, -90 dB bottom).
 */
public class SpectrumView extends View {
    private final Paint barPaint = new Paint();
    private final Paint linePaint = new Paint();
    private final Paint textPaint = new Paint();
    private float[] spectrumDb = null;
    private int carrierHz = 19000;
    private int sampleRate = 48000;
    private int fftSize = 8192;

    public SpectrumView(Context c) {
        super(c);
        setBackgroundColor(Color.rgb(12, 14, 20));
        textPaint.setColor(Color.rgb(150, 160, 180));
        textPaint.setTextSize(26);
        linePaint.setColor(Color.rgb(60, 66, 84));
        linePaint.setStrokeWidth(2);
    }

    public void update(float[] db, int carrierHz) {
        this.spectrumDb = db;
        this.carrierHz = carrierHz;
        postInvalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        // grid lines every 30 dB
        for (int db = 0; db >= -90; db -= 30) {
            float y = (float) (h * (-db) / 90.0);
            canvas.drawLine(0, y, w, y, linePaint);
            canvas.drawText(db + " dB", 8, y + 24, textPaint);
        }
        if (spectrumDb == null) {
            canvas.drawText("Sonar off — Start dabao", 24, h / 2f, textPaint);
            return;
        }
        double binHz = (double) sampleRate / fftSize;
        int fromBin = Math.max(1, (int) Math.round((carrierHz - 200) / binHz));
        int toBin = Math.min(spectrumDb.length - 1, (int) Math.round((carrierHz + 200) / binHz));
        int count = toBin - fromBin + 1;
        if (count <= 0) return;
        float barW = (float) w / count;
        for (int i = 0; i < count; i++) {
            int bin = fromBin + i;
            double freq = bin * binHz;
            float db = spectrumDb[bin];
            float frac = Math.max(0f, Math.min(1f, (db + 90f) / 90f));
            float barH = frac * h;
            double off = freq - carrierHz;
            if (Math.abs(off) <= 10) barPaint.setColor(Color.rgb(110, 116, 134));       // center / static
            else if (off < 0) barPaint.setColor(Color.rgb(255, 150, 60));               // lower = moving away
            else barPaint.setColor(Color.rgb(50, 220, 200));                            // upper = approaching
            canvas.drawRect(i * barW + 1, h - barH, (i + 1) * barW - 1, h, barPaint);
        }
        // labels
        canvas.drawText((carrierHz - 200) / 1000f + " kHz", 8, h - 10, textPaint);
        String mid = (carrierHz / 1000f) + " kHz";
        canvas.drawText(mid, w / 2f - 30, h - 10, textPaint);
        String right = (carrierHz + 200) / 1000f + " kHz";
        canvas.drawText(right, w - 110, h - 10, textPaint);
    }
}

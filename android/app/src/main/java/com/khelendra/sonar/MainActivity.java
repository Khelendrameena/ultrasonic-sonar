package com.khelendra.sonar;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.os.Vibrator;

public class MainActivity extends Activity {

    private final SonarEngine engine = new SonarEngine();
    private final SirenPlayer siren = new SirenPlayer();
    private TextView statusView, directionView, readingsView, sensLabel;
    private SpectrumView spectrum;
    private Button toggleBtn;
    private Switch sirenSwitch;
    private boolean wasDetected = false;
    private final Button[] carrierBtns = new Button[4];
    private final int[] carriers = {18500, 19000, 19500, 20000};
    private final Handler handler = new Handler();
    private boolean polling = false;

    private final Runnable poll = new Runnable() {
        @Override public void run() {
            refreshUi();
            if (polling) handler.postDelayed(this, 120);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(44, 52, 44, 44);
        root.setBackgroundColor(Color.rgb(10, 12, 18));

        TextView title = new TextView(this);
        title.setText("📡 Ultrasonic Sonar");
        title.setTextSize(25);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(Color.WHITE);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Human Presence & Motion Detector (18–20 kHz Doppler)");
        sub.setTextSize(13);
        sub.setTextColor(Color.rgb(150, 160, 180));
        sub.setGravity(Gravity.CENTER);
        root.addView(sub);

        statusView = new TextView(this);
        statusView.setText("ROOM CLEAR");
        statusView.setTextSize(27);
        statusView.setTypeface(Typeface.DEFAULT_BOLD);
        statusView.setGravity(Gravity.CENTER);
        statusView.setTextColor(Color.rgb(80, 220, 120));
        statusView.setPadding(0, 34, 0, 2);
        root.addView(statusView);

        directionView = new TextView(this);
        directionView.setTextSize(17);
        directionView.setGravity(Gravity.CENTER);
        directionView.setTextColor(Color.rgb(255, 200, 120));
        directionView.setText("");
        root.addView(directionView);

        spectrum = new SpectrumView(this);
        LinearLayout.LayoutParams spLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 420);
        spLp.setMargins(0, 22, 0, 6);
        root.addView(spectrum, spLp);

        readingsView = new TextView(this);
        readingsView.setTextSize(14.5f);
        readingsView.setTypeface(Typeface.MONOSPACE);
        readingsView.setTextColor(Color.rgb(190, 205, 235));
        readingsView.setText("Sonar off");
        root.addView(readingsView);

        sensLabel = new TextView(this);
        sensLabel.setTextColor(Color.WHITE);
        sensLabel.setTextSize(15);
        sensLabel.setPadding(0, 24, 0, 4);
        root.addView(sensLabel);

        SeekBar sensBar = new SeekBar(this);
        sensBar.setMax(47);                       // multiplier 1.3x .. 6.0x in 0.1 steps
        sensBar.setProgress(7);                   // default 2.0x
        sensBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean fromUser) {
                engine.multiplier = 1.3 + p * 0.1;
                updateSensLabel();
            }
            @Override public void onStartTrackingTouch(SeekBar sb) {}
            @Override public void onStopTrackingTouch(SeekBar sb) {}
        });
        root.addView(sensBar);
        engine.multiplier = 2.0;
        updateSensLabel();

        sirenSwitch = new Switch(this);
        sirenSwitch.setText("Detection par siren + vibration");
        sirenSwitch.setTextColor(Color.WHITE);
        sirenSwitch.setTextSize(15);
        sirenSwitch.setChecked(true);
        sirenSwitch.setPadding(0, 18, 0, 0);
        sirenSwitch.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                if (!on) { siren.stop(); stopVibration(); }
            }
        });
        root.addView(sirenSwitch);

        Button recalBtn = new Button(this);
        recalBtn.setText("↻ Recalibrate (phone hilaya ho to)");
        recalBtn.setTextSize(14);
        recalBtn.setOnClickListener(v -> engine.recalibrate());
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rLp.setMargins(0, 14, 0, 0);
        root.addView(recalBtn, rLp);

        TextView carLabel = new TextView(this);
        carLabel.setText("Carrier frequency (speaker kamzor ho to kam wala chuno):");
        carLabel.setTextColor(Color.WHITE);
        carLabel.setTextSize(15);
        carLabel.setPadding(0, 22, 0, 6);
        root.addView(carLabel);

        LinearLayout carRow = new LinearLayout(this);
        carRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < carriers.length; i++) {
            final int hz = carriers[i];
            Button b = new Button(this);
            b.setText((hz / 1000.0) + " k");
            b.setTextSize(14);
            b.setOnClickListener(v -> {
                engine.setCarrier(hz);
                highlightCarrier();
            });
            carrierBtns[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            if (i > 0) lp.setMargins(12, 0, 0, 0);
            carRow.addView(b, lp);
        }
        root.addView(carRow);
        highlightCarrier();

        toggleBtn = new Button(this);
        toggleBtn.setText("▶ START SONAR");
        toggleBtn.setTextSize(18);
        toggleBtn.setBackgroundColor(Color.rgb(27, 120, 50));
        toggleBtn.setTextColor(Color.WHITE);
        toggleBtn.setOnClickListener(v -> toggleSonar());
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        tLp.setMargins(0, 30, 0, 0);
        root.addView(toggleBtn, tLp);

        TextView info = new TextView(this);
        info.setTextSize(13);
        info.setTextColor(Color.rgb(160, 165, 180));
        info.setPadding(0, 26, 0, 0);
        info.setText("Test kaise karein (HAATH ME MAT PAKDO): phone ko TABLE par rakho, khud 2–3 meter "
                + "door khade ho jao, media volume FULL rakho, Start dabao. 3 second bilkul shaant "
                + "(calibration). Phir kamre me andar aao ya chalo — sidebands uthengi, HUMAN DETECTED "
                + "ayega aur siren bajega.\n\n"
                + "Carrier level reading dekho: -20 se -45 dB achha hai. -60 dB se neeche dikhe to "
                + "speaker 19 kHz kamzor baja raha hai — 18.5 kHz carrier try karo.\n\n"
                + "Sach baat: ye Doppler hai — CHALTA/HILTA hua insaan pakadta hai. Bilkul pathar ki "
                + "tarah still baithe insaan ka koi Doppler shift nahi banta, wo detect nahi hoga — "
                + "ye physics hai, kisi bhi sonar app se nahi hota. Range ~1–4 meter. Screen on "
                + "rehti hai jab tak sonar chale.");
        root.addView(info);

        setContentView(root);
    }

    private void updateSensLabel() {
        sensLabel.setText(String.format("Sensitivity — threshold: baseline × %.1f", engine.multiplier));
    }

    private void highlightCarrier() {
        for (int i = 0; i < carriers.length; i++) {
            boolean sel = carriers[i] == engine.carrierHz;
            carrierBtns[i].setBackgroundColor(sel ? Color.rgb(40, 110, 200) : Color.rgb(55, 60, 75));
            carrierBtns[i].setTextColor(Color.WHITE);
        }
    }

    private void toggleSonar() {
        if (engine.running) {
            engine.stop();
            siren.stop();
            stopVibration();
            wasDetected = false;
            toggleBtn.setText("▶ START SONAR");
            toggleBtn.setBackgroundColor(Color.rgb(27, 120, 50));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 7);
            return;
        }
        engine.start();
        toggleBtn.setText("■ STOP SONAR");
        toggleBtn.setBackgroundColor(Color.rgb(160, 40, 40));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 7 && grantResults.length > 0
                && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            toggleSonar();
        }
    }

    private void startVibration() {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) v.vibrate(new long[]{0, 300, 200, 300, 200}, 0);
        } catch (Exception ignored) {}
    }

    private void stopVibration() {
        try {
            Vibrator v = (Vibrator) getSystemService(VIBRATOR_SERVICE);
            if (v != null) v.cancel();
        } catch (Exception ignored) {}
    }

    private void refreshUi() {
        // siren + vibration follow detection state
        boolean nowDetected = engine.running && !engine.calibrating && engine.detected;
        if (nowDetected && !wasDetected) {
            if (sirenSwitch.isChecked()) { siren.start(); startVibration(); }
        } else if (!nowDetected && wasDetected) {
            siren.stop();
            stopVibration();
        }
        wasDetected = nowDetected;

        if (engine.error != null) {
            statusView.setText("ERROR");
            statusView.setTextColor(Color.RED);
            directionView.setText(engine.error);
            return;
        }
        if (!engine.running) {
            statusView.setText("SONAR OFF");
            statusView.setTextColor(Color.GRAY);
            directionView.setText("");
            spectrum.update(null, engine.carrierHz);
            readingsView.setText("Sonar off — Start dabao");
            return;
        }
        spectrum.update(engine.spectrumDb, engine.carrierHz);
        if (engine.calibrating) {
            long left = Math.max(0, engine.calibEndMs - System.currentTimeMillis());
            statusView.setText("CALIBRATING… " + (left / 1000 + 1) + "s");
            statusView.setTextColor(Color.YELLOW);
            directionView.setText("Bilkul shaant raho — room ka baseline ban raha hai");
        } else if (engine.detected) {
            statusView.setText("⚠ HUMAN DETECTED");
            statusView.setTextColor(Color.RED);
            directionView.setText(engine.direction);
        } else {
            statusView.setText("ROOM CLEAR");
            statusView.setTextColor(Color.rgb(80, 220, 120));
            directionView.setText("");
        }
        double ratio = engine.baseline > 0 ? engine.currentEnergy / engine.baseline : 0;
        String levelNote = engine.carrierDbfs >= -45 ? "achha signal"
                : (engine.carrierDbfs >= -60 ? "thoda kamzor" : "BAHUT kamzor — 18.5 kHz try karo / volume full karo");
        readingsView.setText(String.format(
                "Carrier: %d Hz @ 48 kHz, FFT 8192 (%.1f Hz/bin)\nCarrier level: %.0f dB (%s)\nSideband peak: %.4f  |  Baseline: %.4f  |  Ratio: %.2fx (trigger %.1fx)",
                engine.carrierHz, SonarEngine.SAMPLE_RATE * 1.0 / SonarEngine.FFT_SIZE,
                engine.carrierDbfs, levelNote,
                engine.currentEnergy, engine.baseline, ratio, engine.multiplier));
    }

    @Override
    protected void onResume() {
        super.onResume();
        polling = true;
        handler.post(poll);
    }

    @Override
    protected void onPause() {
        super.onPause();
        polling = false;
        handler.removeCallbacks(poll);
    }

    @Override
    protected void onDestroy() {
        engine.stop();
        siren.stop();
        stopVibration();
        super.onDestroy();
    }
}

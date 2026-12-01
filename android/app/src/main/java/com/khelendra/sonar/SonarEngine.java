package com.khelendra.sonar;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;

/**
 * Ultrasonic sonar engine.
 *
 * Emits a continuous sine carrier (default 19 kHz) from the speaker and
 * listens on the microphone at 48 kHz. A rolling 8192-point FFT gives
 * ~5.86 Hz/bin resolution. Reflections of the carrier from a MOVING
 * person are Doppler-shifted, so energy appears in the sidebands
 * (carrier +/- 10..150 Hz) while static reflections stay in the center
 * peak (carrier +/- 10 Hz, ignored). Sideband energy above the
 * calibrated room baseline = motion / human presence.
 */
public class SonarEngine implements Runnable {

    public static final int SAMPLE_RATE = 48000;
    public static final int FFT_SIZE = 8192;
    private static final int HOP = 2048;              // new samples per FFT step (~43 ms)
    private static final int EMIT_FRAMES = 4800;      // 0.1 s loop buffer (seamless: carrier*0.1 is integer)

    // ---- live state, read by the UI ----
    public volatile boolean running = false;
    public volatile boolean calibrating = false;
    public volatile long calibEndMs = 0;
    public volatile boolean detected = false;
    public volatile String direction = "";            // "Approaching" / "Moving Away" / "Motion"
    public volatile double baseline = 0;
    public volatile double currentEnergy = 0;
    public volatile double lowerEnergy = 0;
    public volatile double upperEnergy = 0;
    public volatile double carrierDbfs = -120;        // approx absolute level of the carrier at the mic
    public volatile String error = null;
    public volatile float[] spectrumDb = null;        // dB relative to carrier peak, bins 0..FFT_SIZE/2-1

    // ---- settings (set from UI) ----
    public volatile int carrierHz = 19000;
    public volatile double multiplier = 3.0;          // trigger = baseline * multiplier

    private Thread thread;
    private AudioRecord recorder;
    private AudioTrack emitter;
    private int sessionEffectsToDisable = 0;

    public synchronized void start() {
        if (running) return;
        error = null;
        running = true;
        thread = new Thread(this, "sonar-engine");
        thread.start();
    }

    public synchronized void stop() {
        running = false;
        if (thread != null) {
            try { thread.join(600); } catch (InterruptedException ignored) {}
            thread = null;
        }
    }

    /** Change carrier live: restarts emitter + recalibrates. */
    public void setCarrier(int hz) {
        carrierHz = hz;
        if (running) {
            restartEmitter();
            beginCalibration();
        }
    }

    private void beginCalibration() {
        baseline = 0;
        emaLower = 0; emaUpper = 0;
        calibSum = 0; calibFrames = 0;
        calibrating = true;
        calibEndMs = System.currentTimeMillis() + 3000;
        detected = false;
        aboveFrames = 0; belowFrames = 0;
    }

    // calibration accumulators
    private double calibSum = 0;
    private int calibFrames = 0;
    private int aboveFrames = 0;
    private int belowFrames = 0;

    @Override
    public void run() {
        // ---------- emitter ----------
        if (!startEmitter()) { running = false; return; }

        // ---------- recorder ----------
        int source = MediaRecorder.AudioSource.MIC;
        if (Build.VERSION.SDK_INT >= 24) source = MediaRecorder.AudioSource.UNPROCESSED;
        int minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int bufBytes = Math.max(minBuf, FFT_SIZE * 2);
        try {
            recorder = new AudioRecord(source, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes);
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                // fall back to plain MIC source
                recorder.release();
                recorder = new AudioRecord(MediaRecorder.AudioSource.MIC, SAMPLE_RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufBytes);
            }
        } catch (Exception e) {
            error = "Mic start nahi hua: " + e.getMessage();
            cleanup();
            running = false;
            return;
        }
        disableEffects(recorder.getAudioSessionId());
        recorder.startRecording();
        beginCalibration();

        // ---------- DSP loop ----------
        double[] ring = new double[FFT_SIZE];
        int ringPos = 0;
        long filled = 0;
        short[] readBuf = new short[HOP];
        double[] re = new double[FFT_SIZE];
        double[] im = new double[FFT_SIZE];
        double[] hann = new double[FFT_SIZE];
        for (int i = 0; i < FFT_SIZE; i++) {
            hann[i] = 0.5 * (1 - Math.cos(2.0 * Math.PI * i / (FFT_SIZE - 1)));
        }
        float[] mag = new float[FFT_SIZE / 2];

        while (running) {
            int read = recorder.read(readBuf, 0, readBuf.length);
            if (read <= 0) continue;
            for (int i = 0; i < read; i++) {
                ring[ringPos] = readBuf[i] / 32768.0;
                ringPos = (ringPos + 1) % FFT_SIZE;
                filled++;
            }
            if (filled < FFT_SIZE) continue;

            // chronological copy + Hann window
            for (int i = 0; i < FFT_SIZE; i++) {
                re[i] = ring[(ringPos + i) % FFT_SIZE] * hann[i];
                im[i] = 0;
            }
            Fft.fft(re, im);
            double peak = 1e-12;
            for (int k = 0; k < FFT_SIZE / 2; k++) {
                mag[k] = (float) Math.sqrt(re[k] * re[k] + im[k] * im[k]);
                if (mag[k] > peak) peak = mag[k];
            }
            // spectrum snapshot in dB relative to carrier peak (for the graph)
            float[] snap = new float[FFT_SIZE / 2];
            for (int k = 0; k < FFT_SIZE / 2; k++) {
                snap[k] = (float) (20.0 * Math.log10((mag[k] + 1e-9) / peak));
            }
            spectrumDb = snap;

            processFrame(mag);
        }
        cleanup();
    }

    // EMA-smoothed sideband peaks (v1.1: peak metric, not band average —
    // a walking person's Doppler energy sits in a few bins, averaging over
    // the whole band diluted it ~10x and detection never fired)
    private double emaLower = 0, emaUpper = 0;

    private void processFrame(float[] mag) {
        double binHz = (double) SAMPLE_RATE / FFT_SIZE;
        int f0 = carrierHz;
        // absolute carrier level at the mic (health check for speaker->mic loop)
        double centerPeak = bandPeak(mag, binHz, f0 - 10, f0 + 10);
        carrierDbfs = 20.0 * Math.log10(Math.max(centerPeak, 1e-9) / (FFT_SIZE / 4.0));

        double lowerPk = bandPeak(mag, binHz, f0 - 150, f0 - 10);
        double upperPk = bandPeak(mag, binHz, f0 + 10, f0 + 150);
        emaLower = 0.5 * lowerPk + 0.5 * emaLower;
        emaUpper = 0.5 * upperPk + 0.5 * emaUpper;
        lowerEnergy = emaLower;
        upperEnergy = emaUpper;
        double total = (emaLower + emaUpper) / 2.0;
        currentEnergy = total;

        if (calibrating) {
            calibSum += total;
            calibFrames++;
            if (System.currentTimeMillis() >= calibEndMs) {
                baseline = calibFrames > 0 ? calibSum / calibFrames : total;
                if (baseline <= 0) baseline = Math.max(total, 1e-9);
                calibrating = false;
            }
            return;
        }

        double threshold = baseline * multiplier;
        if (total > threshold) {
            aboveFrames++;
            belowFrames = 0;
        } else if (total < threshold * 0.8) {
            belowFrames++;
            aboveFrames = 0;
        }

        if (!detected && aboveFrames >= 3) {
            detected = true;
            if (emaUpper > emaLower * 1.2) direction = "Approaching ↑";
            else if (emaLower > emaUpper * 1.2) direction = "Moving Away ↓";
            else direction = "Motion";
        } else if (detected) {
            if (emaUpper > emaLower * 1.2) direction = "Approaching ↑";
            else if (emaLower > emaUpper * 1.2) direction = "Moving Away ↓";
            else direction = "Motion";
            if (belowFrames >= 12) {
                detected = false;
                direction = "";
                belowFrames = 0;
            }
        }
    }

    private double bandPeak(float[] mag, double binHz, int fromHz, int toHz) {
        int a = Math.max(1, (int) Math.round(fromHz / binHz));
        int b = Math.min(mag.length - 1, (int) Math.round(toHz / binHz));
        if (b <= a) return 0;
        double peak = 0;
        for (int k = a; k <= b; k++) if (mag[k] > peak) peak = mag[k];
        return peak;
    }

    /** Re-run the 3 s baseline calibration (e.g. after moving the phone). */
    public void recalibrate() {
        if (running) beginCalibration();
    }

    // ---------- emitter ----------

    private boolean startEmitter() {
        try {
            int minBuf = AudioTrack.getMinBufferSize(SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
            int bufBytes = Math.max(minBuf, EMIT_FRAMES * 2);
            emitter = new AudioTrack(AudioManager.STREAM_MUSIC, SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes, AudioTrack.MODE_STREAM);
            if (emitter.getState() != AudioTrack.STATE_INITIALIZED) {
                error = "Speaker start nahi hua";
                return false;
            }
            emitter.setVolume(0.9f);
            emitter.play();
            writeToneLoop();
            return true;
        } catch (Exception e) {
            error = "Speaker start nahi hua: " + e.getMessage();
            return false;
        }
    }

    /** Writes 0.1 s sine chunks continuously from a helper thread while running. */
    private Thread toneThread;
    private void writeToneLoop() {
        final short[] chunk = new short[EMIT_FRAMES];
        final double phaseStep = 2.0 * Math.PI * carrierHz / SAMPLE_RATE;
        toneThread = new Thread(new Runnable() {
            double phase = 0;
            @Override public void run() {
                while (running && emitter != null) {
                    double step = 2.0 * Math.PI * carrierHz / SAMPLE_RATE;
                    for (int i = 0; i < chunk.length; i++) {
                        chunk[i] = (short) (Math.sin(phase) * 0.85 * 32767);
                        phase += step;
                        if (phase > 2 * Math.PI) phase -= 2 * Math.PI;
                    }
                    try {
                        emitter.write(chunk, 0, chunk.length);
                    } catch (Exception e) {
                        return;
                    }
                }
            }
        }, "sonar-tone");
        toneThread.start();
    }

    private void restartEmitter() {
        // tone thread reads carrierHz live, so nothing to rebuild —
        // phase continuity is kept and frequency glides on next chunk.
    }

    private void disableEffects(int sessionId) {
        try {
            if (AutomaticGainControl.isAvailable()) {
                AutomaticGainControl agc = AutomaticGainControl.create(sessionId);
                if (agc != null) agc.setEnabled(false);
            }
            if (NoiseSuppressor.isAvailable()) {
                NoiseSuppressor ns = NoiseSuppressor.create(sessionId);
                if (ns != null) ns.setEnabled(false);
            }
            if (AcousticEchoCanceler.isAvailable()) {
                AcousticEchoCanceler aec = AcousticEchoCanceler.create(sessionId);
                if (aec != null) aec.setEnabled(false);
            }
        } catch (Exception ignored) {}
    }

    private void cleanup() {
        try { if (recorder != null) { recorder.stop(); recorder.release(); } } catch (Exception ignored) {}
        recorder = null;
        try { if (emitter != null) { emitter.stop(); emitter.release(); } } catch (Exception ignored) {}
        emitter = null;
        detected = false;
        calibrating = false;
    }
}

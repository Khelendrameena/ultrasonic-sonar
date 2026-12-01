package com.khelendra.sonar;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/**
 * Looping two-tone siren generated live with AudioTrack (no audio file needed).
 * Plays on the ALARM stream so it is loud and rings even in silent-ish setups.
 */
public class SirenPlayer {
    private Thread thread;
    private volatile boolean playing = false;
    private AudioTrack track;

    public synchronized void start() {
        if (playing) return;
        playing = true;
        thread = new Thread(new Runnable() {
            @Override public void run() {
                int rate = 44100;
                int minBuf = AudioTrack.getMinBufferSize(rate,
                        AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
                int bufSize = Math.max(minBuf, rate / 2);
                track = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setSampleRate(rate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .build())
                        .setBufferSizeInBytes(bufSize)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
                track.setVolume(1.0f);
                track.play();
                short[] buf = new short[1024];
                double phase = 0;
                long sample = 0;
                while (playing) {
                    for (int i = 0; i < buf.length; i++) {
                        // Sweep 650 Hz <-> 1350 Hz, full cycle ~0.8 s
                        double t = (sample + i) / (double) rate;
                        double freq = 1000 + 350 * Math.sin(2 * Math.PI * t / 0.8);
                        phase += 2 * Math.PI * freq / rate;
                        buf[i] = (short) (Math.sin(phase) * 28000);
                    }
                    sample += buf.length;
                    if (track != null) track.write(buf, 0, buf.length);
                }
                try {
                    track.stop();
                    track.release();
                } catch (Exception ignored) {}
                track = null;
            }
        }, "siren");
        thread.start();
    }

    public synchronized void stop() {
        playing = false;
        if (thread != null) {
            try { thread.join(300); } catch (InterruptedException ignored) {}
            thread = null;
        }
    }
}

# Ultrasonic Sonar — Human Presence & Motion Detector

Native Android app. Emits a near-ultrasound carrier (18.5–20 kHz) from the
speaker and listens at 48 kHz on the mic (UNPROCESSED source, AGC / noise
suppression / echo cancellation disabled). A rolling 8192-point FFT
(Hann window, ~5.86 Hz/bin) watches the Doppler sidebands at carrier
+/- 10..150 Hz; the center peak (+/- 10 Hz, static reflections) is ignored.

- 3-second auto-calibration of the room's sideband noise floor
- Trigger: sideband energy > baseline x multiplier (slider 1.5x–8x,
  default 3x) for 3 consecutive frames
- Direction: upper sideband = Approaching, lower = Moving Away
- Live spectrum graph zoomed to carrier +/- 200 Hz
- Carrier selector: 18.5 / 19.0 / 19.5 / 20.0 kHz

Range is ~1–4 m and depends on how well the phone's speaker/mic respond
above 18 kHz. Test: media volume full, phone on a table, press Start,
stay still for the 3 s calibration, then walk in or wave a hand.

Download: UltrasonicSonar.apk (this repo) — install directly.

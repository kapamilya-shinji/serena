#!/usr/bin/env python3
"""
Kapamilya Serena - kalis / kris blade sound generator (v2)

Makes the feedback sounds in app/src/main/res/raw/ from a small physical model
of a wavy steel blade instead of plain sine tones:

  * Swishes (flick / scroll): air noise through a moving band-pass filter whose
    centre rises and falls as the blade passes the ear (Doppler), a thin edge
    whistle, and a light flutter from the kalis's wavy edge.
  * Steel sounds (double-tap / edge / draw / sheathe): an excitation (a tiny
    strike, or steel scraping the scabbard mouth) driving a bank of damped,
    inharmonic resonators tuned like a thin steel blade. Close mode pairs are
    detuned by a few Hz so the ring shimmers the way real steel does.
  * The draw and sheathe scrapes have seven bumps: one for each wave
    (luk) of the blade passing the scabbard mouth.

Every file is 48 kHz, mono, 16-bit PCM WAV, short, with a soft fade-out so it
stays easy on the ear for a screen reader that is used all day.

Usage:
    python3 tools/sounds/kris_sound_synth.py            # writes res/raw
    python3 tools/sounds/kris_sound_synth.py OUT_DIR    # writes elsewhere

Needs numpy and scipy. The output is deterministic (fixed random seed).
To go back to the first-generation sounds, copy the files in
tools/sounds/kris_v1_legacy/ over app/src/main/res/raw/ and set
KapamilyaKrisSoundEngine.USE_LEGACY_SYNTH = true.
"""
import os
import sys
import wave

import numpy as np
from scipy.signal import butter, lfilter, fftconvolve

SR = 48000
rng = np.random.default_rng(20261215)


# ---------------------------------------------------------------- helpers
def t_axis(dur):
    return np.arange(int(SR * dur)) / SR


def noise(n):
    return rng.standard_normal(n)


def hp(x, fc, order=2):
    b, a = butter(order, fc / (SR / 2), "high")
    return lfilter(b, a, x)


def lp(x, fc, order=2):
    b, a = butter(order, fc / (SR / 2), "low")
    return lfilter(b, a, x)


def bp(x, lo, hi, order=2):
    b, a = butter(order, [lo / (SR / 2), hi / (SR / 2)], "band")
    return lfilter(b, a, x)


def moving_bandpass(x, fc, q):
    """State-variable band-pass whose centre frequency follows the array fc."""
    y = np.zeros_like(x)
    low = band = 0.0
    damp = 1.0 / q
    for i in range(len(x)):
        f = 2.0 * np.sin(np.pi * min(fc[i], SR / 6) / SR)
        high = x[i] - low - damp * band
        band += f * high
        low += f * band
        y[i] = band
    return y


def fade(x, fade_in=0.0015, fade_out=0.02):
    n = len(x)
    fi = max(1, int(SR * fade_in))
    fo = max(1, int(SR * fade_out))
    env = np.ones(n)
    env[:fi] = np.linspace(0, 1, fi)
    env[-fo:] *= 0.5 * (1 + np.cos(np.linspace(0, np.pi, fo)))
    return x * env


def blade_ir(dur, f0, modes, detune=3.0, brightness=1.0, damping=1.0):
    """Impulse response of a thin steel blade: inharmonic modes, each split into
    a slightly detuned pair so the ring beats and shimmers."""
    t = t_axis(dur)
    ir = np.zeros_like(t)
    for ratio, amp, t60 in modes:
        f = f0 * ratio
        if f > SR * 0.45:
            continue
        tau = (t60 / damping) / 6.91
        a = amp * (brightness ** np.log2(ratio + 1))
        for k, d in enumerate((-detune * ratio ** 0.5, detune * ratio ** 0.5)):
            ph = rng.uniform(0, 2 * np.pi)
            ir += 0.5 * a * np.exp(-t / tau) * np.sin(2 * np.pi * (f + d) * t + ph)
    return ir


# Free-free bar ratios (thin blade) with a few plate-like extras.
# (ratio, amplitude, T60 seconds)
BLADE_MODES = [
    (1.000, 0.35, 0.55),
    (2.756, 0.70, 0.45),
    (5.404, 1.00, 0.38),
    (8.933, 0.85, 0.30),
    (13.34, 0.60, 0.22),
    (18.64, 0.38, 0.16),
    (24.83, 0.22, 0.11),
]


def wave_bumps(t, start, end, count=7, sharp=3.0):
    """Seven humps across [start, end]: each wave of the blade crossing the mouth."""
    p = np.clip((t - start) / (end - start), 0, 1)
    bumps = 0.5 * (1 - np.cos(2 * np.pi * count * p))
    return 0.35 + 0.65 * bumps ** (1 / sharp)


def scale_to_rms(x, rms, peak_limit=0.89):
    cur = np.sqrt(np.mean(x ** 2)) + 1e-12
    x = x * (rms / cur)
    pk = np.max(np.abs(x))
    if pk > peak_limit:
        x = x * (peak_limit / pk)
    return x


# ---------------------------------------------------------------- sounds
def swish(dur, f_lo, f_hi, peak_at, whistle_hz, rms, flutter_hz=150.0):
    """A blade cutting air past the ear."""
    t = t_axis(dur)
    n = len(t)
    p = t / dur
    # asymmetric envelope: speeds up, peaks, then falls away quickly
    env = np.where(p < peak_at, (p / peak_at) ** 1.8,
                   np.exp(-((p - peak_at) / (1 - peak_at)) * 4.2))
    # Doppler-ish sweep of the air band
    bell = np.exp(-((p - peak_at) / 0.28) ** 2)
    fc = f_lo + (f_hi - f_lo) * bell
    air = moving_bandpass(noise(n), fc, q=1.6)
    body = moving_bandpass(noise(n), fc * 0.45, q=1.2) * 0.45
    # thin edge whistle (aeolian tone off the sharpened edge)
    whistle = moving_bandpass(noise(n), whistle_hz * (0.85 + 0.3 * bell), q=22.0) * 0.9
    # wavy kalis edge -> light fast flutter
    flutter = 1.0 - 0.22 * (0.5 + 0.5 * np.sin(2 * np.pi * flutter_hz * t * (0.8 + 0.4 * bell)))
    x = (air + body + whistle * bell) * env * flutter
    x = hp(x, 160)
    x = lp(x, 3800, order=4)  # air, not hiss
    x = fade(x, 0.001, min(0.015, dur * 0.2))
    return scale_to_rms(x, rms)


def steel_tap(dur, f0, rms, scrape_len=0.022, strike=0.6, ring_damping=2.2, brightness=1.0):
    """Double-tap: a quick 'tsching' - a flick of steel on steel and a short ring."""
    n = int(SR * dur)
    t = t_axis(dur)
    exc = np.zeros(n)
    # tiny scrape (edge sliding on the scabbard's metal throat)
    m = int(SR * scrape_len)
    sc = hp(noise(m), 2500) * np.linspace(0.2, 1.0, m) ** 1.5
    sc *= 1 + 0.5 * np.sin(2 * np.pi * 380 * np.arange(m) / SR)  # little serrations
    exc[:m] += sc * 0.35
    # the contact 'tick' that sets the blade ringing
    k = int(SR * 0.0012)
    exc[m - k:m] += hp(noise(k), 3000) * strike * np.hanning(k)
    ir = blade_ir(dur, f0, BLADE_MODES, detune=4.0, damping=ring_damping, brightness=brightness)
    x = fftconvolve(exc, ir)[:n]
    x += 0.25 * exc  # a little of the direct scrape
    x = hp(x, 700)
    x = fade(x, 0.0008, dur * 0.35)
    return scale_to_rms(x, rms)


def steel_clank(dur, f0, rms):
    """Edge reached: the blade knocking against something solid."""
    n = int(SR * dur)
    exc = np.zeros(n)
    k = int(SR * 0.002)
    exc[:k] = noise(k) * np.hanning(k)
    exc[:k] += 0.6 * np.hanning(k)  # a blunter, lower-frequency push
    ir = blade_ir(dur, f0, BLADE_MODES, detune=2.5, damping=3.0, brightness=0.8)
    x = fftconvolve(exc, ir)[:n]
    # a dull body knock underneath (hilt in the hand)
    t = t_axis(dur)
    x += 0.5 * np.exp(-t * 60) * np.sin(2 * np.pi * 240 * t) * np.max(np.abs(x))
    x = hp(x, 150)
    x = fade(x, 0.0005, dur * 0.4)
    return scale_to_rms(x, rms)


def draw_blade(dur, rms, scrape_end=0.34):
    """Startup: unsheathing - a rising scrape with seven wave bumps, then the free ring."""
    n = int(SR * dur)
    t = t_axis(dur)
    p = np.clip(t / scrape_end, 0, 1)
    scrape_env = (p ** 0.7) * (t < scrape_end) * wave_bumps(t, 0.0, scrape_end)
    grit = hp(noise(n), 1800)
    # getting faster and brighter as the blade comes out
    grit = moving_bandpass(grit, 2500 + 4500 * p ** 1.3, q=0.9)
    exc = grit * scrape_env * 0.6
    # the tip leaving the scabbard: a small flick
    k = int(SR * 0.0015)
    s = int(SR * scrape_end) - k
    exc[s:s + k] += hp(noise(k), 2500) * 0.9 * np.hanning(k)
    ir = blade_ir(0.9, 430.0, BLADE_MODES, detune=3.0, damping=1.0, brightness=1.05)
    x = fftconvolve(exc, ir)[:n]
    x += 0.35 * exc
    x = hp(x, 400)
    x = fade(x, 0.002, 0.12)
    return scale_to_rms(x, rms)


def sheathe_blade(dur, rms, scrape_end=0.30):
    """Shutdown / lock: sliding home with seven bumps slowing down, then the
    wooden scabbard closing on the guard - 'tok'."""
    n = int(SR * dur)
    t = t_axis(dur)
    p = np.clip(t / scrape_end, 0, 1)
    # slowing down: bumps spread out over time
    warped = scrape_end * (1 - (1 - p) ** 1.6)
    bumps = wave_bumps(warped, 0.0, scrape_end)
    scrape_env = np.sin(np.pi * np.clip(p * 0.95, 0, 1)) ** 0.6 * (t < scrape_end) * bumps
    grit = moving_bandpass(hp(noise(n), 1200), 6000 - 3800 * p, q=0.9)
    exc = grit * scrape_env * 0.55
    ir = blade_ir(0.6, 430.0, BLADE_MODES, detune=3.0, damping=2.6, brightness=0.9)
    x = fftconvolve(exc, ir)[:n]
    x += 0.3 * exc
    x = hp(x, 300)
    # wooden 'tok' of the guard meeting the scabbard
    tt = np.clip(t - scrape_end, 0, None)
    on = (t >= scrape_end).astype(float)
    wood = on * (np.exp(-tt * 70) * (np.sin(2 * np.pi * 210 * tt) + 0.6 * np.sin(2 * np.pi * 530 * tt))
                 + np.exp(-tt * 140) * 0.5 * np.sin(2 * np.pi * 1180 * tt))
    knock = np.zeros(n)
    k = int(SR * 0.002)
    s = int(SR * scrape_end)
    knock[s:s + k] = lp(noise(k), 3000) * np.hanning(k)
    x += (wood * 0.9 + knock * 0.6) * np.max(np.abs(x))
    x = fade(x, 0.002, 0.05)
    return scale_to_rms(x, rms)


def back_slide(dur, rms):
    """Back: a short slide-in with a light wooden close - a small sheathe."""
    return sheathe_blade(dur, rms, scrape_end=dur * 0.62)


# ---------------------------------------------------------------- output
def write_wav(path, x):
    x = np.clip(x, -1, 1)
    pcm = (x * 32767).astype("<i2")
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(pcm.tobytes())


def build():
    # RMS targets are a little under the v1 files: steel is bright, and a
    # sound heard thousands of times a day should not tire the ear.
    return {
        # flick / focus move: fast swish, ~75 ms
        "serena_focus.wav": swish(0.075, 600, 2100, 0.55, 2400, rms=0.120),
        # scroll / page turn: a longer, softer swing, ~110 ms
        "serena_scroll.wav": swish(0.110, 420, 1600, 0.50, 1900, rms=0.115, flutter_hz=120),
        # double-tap / activate: 'tsching', ~160 ms
        "serena_click.wav": steel_tap(0.160, 470.0, rms=0.150),
        # edge of list: blunter steel knock, ~130 ms
        "serena_edge.wav": steel_clank(0.130, 300.0, rms=0.180),
        # back: small sheathe, ~280 ms
        "serena_back.wav": back_slide(0.280, rms=0.130),
        # startup: full draw and ring, ~650 ms
        "serena_kris_draw.wav": draw_blade(0.650, rms=0.150),
        # shutdown / lock: sheathe with wooden 'tok', ~420 ms
        "serena_kris_sheathe.wav": sheathe_blade(0.420, rms=0.140),
    }


def main():
    here = os.path.dirname(os.path.abspath(__file__))
    out = sys.argv[1] if len(sys.argv) > 1 else os.path.join(here, "..", "..", "app", "src", "main", "res", "raw")
    os.makedirs(out, exist_ok=True)
    for name, x in build().items():
        write_wav(os.path.join(out, name), x)
        print(f"{name}: {len(x) / SR * 1000:.0f} ms, peak {np.max(np.abs(x)):.2f}, rms {np.sqrt(np.mean(x ** 2)):.3f}")


if __name__ == "__main__":
    main()

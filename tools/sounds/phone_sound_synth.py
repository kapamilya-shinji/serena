#!/usr/bin/env python3
"""Classic telephone sounds for Kapamilya Serena Phone (synthesized, no recordings).

  phone_ring_bell.wav  incoming call: a desk telephone's twin metal bells struck
                       by a clapper about 16 times a second (1 s ring, 2 s quiet;
                       the app loops it)
  phone_ringback.wav   outgoing call: the caller's ringback tone, 400 Hz with a
                       16 Hz flutter as on Japanese phone lines (1 s on, 2 s off)
  phone_pickup.wav     lifting the handset: hook switch click and a light
                       plastic knock
  phone_hangup.wav     putting the handset down: heavier knock into the cradle
                       and the hook switch

48 kHz, mono, 16-bit. Run: python3 tools/sounds/phone_sound_synth.py OUT_DIR
"""
import sys, wave
import numpy as np
from scipy.signal import butter, sosfilt

SR = 48000
rng = np.random.default_rng(20261220)

def t(sec): return np.arange(int(SR * sec)) / SR

def bp(x, lo, hi, order=2):
    return sosfilt(butter(order, [lo, hi], btype='band', fs=SR, output='sos'), x)

def lp(x, f, order=2):
    return sosfilt(butter(order, f, btype='low', fs=SR, output='sos'), x)

def norm(x, peak):
    m = np.max(np.abs(x)) or 1.0
    return x / m * peak

def fade(x, ms_in=2, ms_out=8):
    n_in, n_out = int(SR * ms_in / 1000), int(SR * ms_out / 1000)
    x = x.copy()
    if n_in: x[:n_in] *= np.linspace(0, 1, n_in)
    if n_out: x[-n_out:] *= np.linspace(1, 0, n_out)
    return x

def bell_strike(f0, dur=0.5, decay=0.18):
    """One hit on a small bell: inharmonic partials of a bell dome."""
    tt = t(dur)
    ratios = [1.0, 2.32, 2.76, 4.07, 5.43]
    amps = [1.0, 0.55, 0.42, 0.22, 0.12]
    y = np.zeros_like(tt)
    for r, a in zip(ratios, amps):
        d = decay / (1 + 0.5 * (r - 1))
        y += a * np.sin(2 * np.pi * f0 * r * tt + rng.uniform(0, 6.28)) * np.exp(-tt / d)
    click = rng.standard_normal(len(tt)) * np.exp(-tt / 0.0015) * 0.35   # clapper contact
    return y + bp(click, 1500, 6000)

def ring_bell():
    total = np.zeros(int(SR * 3.0))
    rate = 16.0                       # clapper strikes per second, alternating bells
    for i in range(int(1.0 * rate)):
        start = int(i / rate * SR)
        f0 = 1310.0 if i % 2 == 0 else 1580.0     # two slightly different bells
        s = bell_strike(f0) * (0.85 + 0.15 * rng.random())
        end = min(len(total), start + len(s))
        total[start:end] += s[:end - start]
    # the bells keep sounding briefly after the last strike, then 2 s of quiet
    total[int(1.35 * SR):] = 0
    total = fade(total, 1, 0)
    return norm(total, 0.80)

def ringback():
    tt = t(1.0)
    tone = np.sin(2 * np.pi * 400 * tt) * (0.80 + 0.20 * np.sin(2 * np.pi * 16 * tt))
    tone = fade(tone, 10, 15)
    out = np.concatenate([tone, np.zeros(int(SR * 2.0))])
    return norm(out, 0.45)

def knock(f_body, dur, decay, noise_amt, peak):
    tt = t(dur)
    body = (np.sin(2 * np.pi * f_body * tt) + 0.5 * np.sin(2 * np.pi * f_body * 2.7 * tt)) * np.exp(-tt / decay)
    noise = bp(rng.standard_normal(len(tt)), 300, 3500) * np.exp(-tt / (decay * 0.6)) * noise_amt
    return norm(body + noise, peak)

def switch_click(dur=0.03, peak=0.6):
    tt = t(dur)
    x = rng.standard_normal(len(tt)) * np.exp(-tt / 0.002)
    return norm(bp(x, 2000, 8000), peak)

def place(buf, piece, at):
    s = int(at * SR); e = min(len(buf), s + len(piece)); buf[s:e] += piece[:e - s]

def pickup():
    out = np.zeros(int(SR * 0.32))
    place(out, switch_click(peak=0.55), 0.000)      # hook switch releases
    place(out, switch_click(peak=0.35), 0.018)
    place(out, knock(420, 0.20, 0.035, 0.6, 0.55), 0.045)   # handset leaves the cradle
    place(out, lp(rng.standard_normal(int(SR * 0.12)), 900) * np.exp(-t(0.12) / 0.04) * 0.08, 0.09)
    return norm(fade(out, 1, 20), 0.80)

def hangup():
    out = np.zeros(int(SR * 0.42))
    place(out, knock(260, 0.28, 0.05, 0.7, 0.85), 0.000)    # handset drops into the cradle
    place(out, knock(520, 0.12, 0.02, 0.4, 0.35), 0.055)    # small bounce
    place(out, switch_click(peak=0.6), 0.070)               # hook switch pressed
    place(out, switch_click(peak=0.4), 0.086)
    return norm(fade(out, 1, 30), 0.85)

def write(path, x):
    pcm = (np.clip(x, -1, 1) * 32767).astype('<i2')
    with wave.open(path, 'wb') as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(SR); w.writeframes(pcm.tobytes())

if __name__ == '__main__':
    out = sys.argv[1] if len(sys.argv) > 1 else '.'
    for name, fn in [('phone_ring_bell', ring_bell), ('phone_ringback', ringback), ('phone_pickup', pickup), ('phone_hangup', hangup)]:
        x = fn(); write(f'{out}/{name}.wav', x); print(name, f'{len(x)/SR*1000:.0f} ms')

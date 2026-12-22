"""Turns spoken clips into whispered ones, and puts them into scenes as loud as a phone really hears them.

A whisper has no voice in it: the vocal cords do not swing, breath noise takes their place. So the
fine structure of the spectrum is replaced by noise under the same envelope; vowels lose most of
their energy (above all below 1 kHz) while s, t, k stay; the formants move up a little.
Loudness follows Android's rule for the speech-recognition source: 90 dB SPL is an RMS of 2500, so
0 dBFS (RMS) is about 112 dB SPL.
"""
import numpy as np
SR = 16000; N = 512; H = 128
WIN = np.hanning(N + 1)[:-1]
F = np.fft.rfftfreq(N, 1 / SR)

def frames(x):
    x = np.concatenate([np.zeros(N), x, np.zeros(N)])
    k = 1 + (len(x) - N) // H
    return np.lib.stride_tricks.sliding_window_view(x, N)[::H][:k] * WIN, len(x)

def overlap(fr, n):
    out = np.zeros(n); w = np.zeros(n)
    for i, f in enumerate(fr): out[i*H:i*H+N] += f * WIN; w[i*H:i*H+N] += WIN ** 2
    return (out / np.maximum(w, 1e-3))[N:-N]

def voicing(fr):
    """0..1 for each frame: how strongly it repeats at a pitch between 70 and 400 Hz."""
    sp = np.abs(np.fft.rfft(fr, 2 * N, axis=1)) ** 2
    ac = np.fft.irfft(sp, axis=1); w = np.fft.irfft(np.abs(np.fft.rfft(WIN, 2 * N)) ** 2)
    r = ac[:, SR//400:SR//70] / w[SR//400:SR//70] / np.maximum(ac[:, :1] / w[0], 1e-12)
    return np.clip(r.max(1), 0, 1)

def whisper(x, seed=0):
    rng = np.random.default_rng(seed)
    fr, n = frames(x.astype(np.float64))
    v = voicing(fr); mag = np.abs(np.fft.rfft(fr, axis=1)) + 1e-9
    cep = np.fft.irfft(np.log(mag), axis=1); q = 40 # 2.5 ms: envelope only, no pitch
    cep[:, q:-q] = 0; env = np.exp(np.fft.rfft(cep, axis=1).real)
    up = np.stack([np.interp(F / 1.08, F, e) for e in env]) # formants a little higher
    tilt_db = np.interp(F, [0, 200, 500, 1000, 2000, 4000, 8000], [-40, -32, -24, -18, -13, -11, -11])
    k = np.clip((v - 0.45) / 0.3, 0, 1)[:, None]
    e = (1 - k) * env * 10 ** (-4 / 20) + k * up * 10 ** (tilt_db / 20)
    noise, _ = frames(rng.normal(0, 1, n - 2 * N)); z = np.fft.rfft(noise[:len(e)], axis=1)
    return overlap(np.fft.irfft(z * e[:len(z)], N, axis=1), n).astype(np.float32)

def active_rms(x):
    b = x[:len(x) // 320 * 320].reshape(-1, 320); r = np.sqrt((b ** 2).mean(1)); return float(np.sqrt((r[r > r.max() * 0.1] ** 2).mean()))

def a_weight(f):
    f2 = np.maximum(f, 1.0) ** 2
    return 1.2589 * 12194**2 * f2**2 / ((f2 + 20.6**2) * np.sqrt((f2 + 107.7**2) * (f2 + 737.9**2)) * (f2 + 12194**2))

def room(n, dba, slope, rng):
    """Noise as loud as [dba] dB(A) that falls [slope] dB an octave: -5 is a quiet room, -3 a fan."""
    z = np.fft.rfft(rng.normal(0, 1, n)); f = np.fft.rfftfreq(n, 1 / SR)
    z *= 10 ** (slope / 20 * np.log2(np.maximum(f, 40) / 1000)); x = np.fft.irfft(z, n)
    xa = np.fft.irfft(np.fft.rfft(x) * a_weight(f), n)
    return x / np.sqrt((xa ** 2).mean()) * 10 ** ((dba - 112) / 20)

def as_phone(x):
    """What Android hands over: 16-bit numbers."""
    return (np.clip(np.round(x * 32768), -32768, 32767) / 32768).astype(np.float32)

def scene(clip, spl, dba, slope, rng, pre=1.5, post=1.8):
    c = clip / active_rms(clip) * 10 ** ((spl - 112) / 20)
    x = np.concatenate([np.zeros(int(pre * SR)), c, np.zeros(int(post * SR))])
    return as_phone(x + room(len(x), dba, slope, rng)), pre, pre + len(clip) / SR

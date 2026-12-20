#!/usr/bin/env python3
"""Generate and check the spotty_sm2 miniDSP program.

The program is built in TI PurePath Studio from a script this tool writes.
Both miniDSP cores run at 46875 Hz, so every filter and time constant is
computed here for that rate instead of by PurePath (which assumes 44.1 kHz).

miniDSP_D   volume (the driver's block), level detector, two loudness bands
            (60 Hz and 5.45 kHz) whose boost follows the playback level
miniDSP_A   slow global gain, 50 Hz subsonic high-pass and voicing, 250 Hz
            crossover with mono bass, 70 Hz split of the bass into a clipped
            sub-bass and a limited, saturated upper bass, peak limiters,
            makeup gain

Commands (numpy only, except `fit`, which needs scipy):

    spotty_sm2_dsp.py script BASE.pfw GRAPH.py WIN_BASE WIN_GRAPH
        strip the shared SM2 project (files/sm2_simple.pfw) down to its
        interface blocks, write it to BASE.pfw, and write the PurePath script
        GRAPH.py that builds the program on it and saves WIN_GRAPH (Windows
        paths as PurePath sees them)
    spotty_sm2_dsp.py finish GRAPH.pfw GRAPH.log OUT.pfw
        complete the saved project: per-rate coefficients PurePath's
        scripting does not reach, shared (aliased) biquads, packed
        coefficient memory, readable block names
    spotty_sm2_dsp.py genscript GEN.py WIN_OUT
        write the PurePath script that generates code for OUT.pfw
    spotty_sm2_dsp.py check PROJECT.pfw EXPORT.cfg
        check the export: driver interface, and every biquad's words in both
        coefficient buffers against this design
    spotty_sm2_dsp.py fit
        refit the voicing equaliser to TARGET and print the parameters

PurePath runs a script with `gde.exe /script=C:\\path\\script.py`.
"""
import re
import sys
from collections import defaultdict
from pathlib import Path

import numpy as np

HERE = Path(__file__).resolve().parent
FS = 46875.0
DESIGN_FS = 44100.0          # PurePath computes time settings for the Rate44 build
LSB = 2.0 ** -23

# ------------------------------------------------------------------ targets
# Small-signal gain from the I2S input to the I2S output at 1 kHz, full volume.
GAIN_1K_DB = 10.81
# Everything between the input of miniDSP_A and the makeup runs this far
# below the output, which leaves headroom for the voicing boosts.
MAKEUP = 32.0

# Voicing design goal: small-signal response relative to 1 kHz, in dB.
TARGET = {
    20: -7.4, 25: -1.7, 31.5: 3.9, 40: 8.7, 50: 10.7, 63: 10.0, 70: 12.5,
    80: 14.1, 100: 12.8, 125: 10.3, 160: 7.6, 200: 5.2, 250: 3.1, 315: 1.2,
    400: -0.1, 500: -0.8, 630: -0.9, 800: -0.6, 1000: 0.0, 1250: 0.7,
    1600: 1.2, 2000: 1.0, 2500: 2.6, 3150: 5.6, 4000: 6.8, 5000: 7.1,
    6300: 9.3, 8000: 13.3, 10000: 14.4, 12500: 11.6, 14000: 9.8,
    16000: 15.4, 18000: 18.2, 20000: 19.2,
}
# Fitted equaliser: (kind, Hz, Q, dB), from `fit`.
EQ = [
    ('low_shelf', 154.63690699458738, 0.6307509398049157, 14.999999999999998),
    ('peak', 58.46064203220488, 2.4410844227758037, -4.819912713991373),
    ('peak', 55.09244498839043, 0.30000000000000004, 3.80140715789365),
    ('peak', 2082.084724298601, 1.2319632634974098, -5.491259215293548),
    ('high_shelf', 1357.9091998062847, 0.7022986308409914, 10.22343008418274),
    ('peak', 8018.76189492116, 1.6702991704952006, 3.8679823840126843),
    ('peak', 13617.50799887783, 1.3129420594132322, -10.553414950517807),
    ('high_shelf', 9216.29632339074, 0.9600157921262565, 11.304550398926109),
]
EQ_START = [
    ('low_shelf', 130, 0.7, 14), ('peak', 60, 2.5, -6), ('peak', 85, 1.2, 3),
    ('peak', 2200, 1.4, -3), ('high_shelf', 3500, 0.7, 8),
    ('peak', 9000, 1.5, 4), ('peak', 13500, 2.5, -7),
    ('high_shelf', 17000, 0.7, 6),
]

# Loudness bands: boost in dB versus S, the playback level in dB (the volume
# plus the held programme level, 20 log10 of the 10 ms average of |L| + |R|
# with full scale 1.0).  0 dB above T2, slope k1 down to T1, then slope k0,
# up to the cap.
LOUD = {
    'bass':   dict(f=60.0, q=1.5, T2=-27.5, k1=-0.25, T1=-51.5, k0=-0.43, cap=13.0),
    'treble': dict(f=5450.0, q=0.43, T2=-47.5, k1=-0.17, T1=-67.5, k0=-0.40, cap=6.0),
}
DETECT_TAU = 0.010           # averaging of |L| + |R|
# The boost rebuilds at 1.44 dB/s of programme level times the local slope.
# The DRC holds its own post-gain level, which moves the boost by k/(1+k)
# per dB instead of k, so the matching hold release is 1.44 * (1 + k):
# 1.08 and 0.82 dB/s for the two bass slopes; 0.95 sits between them.
HOLD_DB_PER_S = 0.95
GAIN_TAU = 0.0075            # smoothing of the loudness gains

# Limiters: threshold in dBFS at the output, release in dB/s.  The attack is
# instant (the gain follows the held peak of the same sample).
LIMITERS = {
    'high':  dict(T=-5.0, rel=90.0),     # high band, L/R linked
    'bass':  dict(T=-8.0, rel=30.0),     # upper bass (70-250 Hz), mono
    'final': dict(T=-5.5, rel=50.0),     # full band, L/R linked: the output ceiling
}
SUB_CLIP_DB = -23.0          # sub-bass (< 70 Hz) hard clip, dBFS at the output
SAT_KNEE_DB = -11.0          # upper-bass saturation: linear below this,
SAT_RATIO = 0.888            # this slope above it
# Global gain: falls while any limiter reduces more than its trigger, else
# recovers; never below the floor.
GLOBAL = dict(floor_db=-6.0, down_db_s=5.05, up_db_s=4.47,
              trigger_db={'high': 0.49, 'bass': 0.94, 'final': 0.25})


def out_db(level_db):
    """Internal level of an output level in dBFS (before the makeup)."""
    return 10 ** (level_db / 20) / MAKEUP


# ------------------------------------------------------------------ filters
def bilinear(bs, as_):
    """Analog (b2 s^2 + b1 s + b0) / (a2 s^2 + a1 s + a0) -> (b0, b1, b2, a1, a2)."""
    k = 2 * FS
    b2, b1, b0 = bs
    a2, a1, a0 = as_
    B = [b2 * k * k + b1 * k + b0, 2 * (b0 - b2 * k * k), b2 * k * k - b1 * k + b0]
    A = [a2 * k * k + a1 * k + a0, 2 * (a0 - a2 * k * k), a2 * k * k - a1 * k + a0]
    return (B[0] / A[0], B[1] / A[0], B[2] / A[0], A[1] / A[0], A[2] / A[0])


def prewarp(f):
    return 2 * FS * np.tan(np.pi * f / FS)


def zero_pole(fz, qz, fp, qp):
    """Zero pair (fz, qz) over pole pair (fp, qp), unity high-frequency gain."""
    wz, wp = 2 * np.pi * fz, 2 * np.pi * fp
    return bilinear((1, wz / qz, wz * wz), (1, wp / qp, wp * wp))


def lp2(f, q):
    w = prewarp(f)
    return bilinear((0, 0, w * w), (1, w / q, w * w))


def hp2(f, q):
    w = prewarp(f)
    return bilinear((1, 0, 0), (1, w / q, w * w))


def first_order(b1, b0, a1, a0):
    """Analog (b1 s + b0) / (a1 s + a0) -> (b0, b1, 0, a1, 0)."""
    k = 2 * FS
    d = a1 * k + a0
    return ((b1 * k + b0) / d, (b0 - b1 * k) / d, 0.0, (a0 - a1 * k) / d, 0.0)


def hp1(f):
    return first_order(1, 0, 1, prewarp(f))


def ap2(f, q):
    w = prewarp(f)
    return bilinear((1, -w / q, w * w), (1, w / q, w * w))


def ap1(f):
    w = prewarp(f)
    return first_order(-1, w, 1, w)


def bandpass(f, q):
    """Band-pass with 0 dB peak gain."""
    w = prewarp(f)
    return bilinear((0, w / q, 0), (1, w / q, w * w))


def peak(fc, q, gain):
    a = 10 ** (gain / 40)
    w = 2 * np.pi * fc / FS
    alpha = np.sin(w) / (2 * q)
    a0 = 1 + alpha / a
    return ((1 + alpha * a) / a0, -2 * np.cos(w) / a0, (1 - alpha * a) / a0,
            -2 * np.cos(w) / a0, (1 - alpha / a) / a0)


def shelf(fc, q, gain, high):
    a = 10 ** (gain / 40)
    w = 2 * np.pi * fc / FS
    c = np.cos(w)
    s = 2 * np.sqrt(a) * np.sin(w) / (2 * q)
    sign = 1 if high else -1
    b = (a * ((a + 1) + sign * (a - 1) * c + s),
         -sign * 2 * a * ((a - 1) + sign * (a + 1) * c),
         a * ((a + 1) + sign * (a - 1) * c - s))
    d = ((a + 1) - sign * (a - 1) * c + s,
         sign * 2 * ((a - 1) - sign * (a + 1) * c),
         (a + 1) - sign * (a - 1) * c - s)
    return (b[0] / d[0], b[1] / d[0], b[2] / d[0], d[1] / d[0], d[2] / d[0])


def section(kind, fc, q, gain):
    return peak(fc, q, gain) if kind == 'peak' else shelf(fc, q, gain, kind == 'high_shelf')


def resp(secs, f):
    z = np.exp(-2j * np.pi * np.asarray(f, float) / FS)
    h = np.ones_like(z)
    for b0, b1, b2, a1, a2 in secs:
        h = h * (b0 + b1 * z + b2 * z * z) / (1 + a1 * z + a2 * z * z)
    return h


def words(sec, scale=1.0):
    """miniDSP biquad words N0, N1, N2, D1, D2 (y = N0 x0 + 2 N1 x1 + N2 x2
    + 2 D1 y1 + D2 y2, 24-bit words in [-1, 1))."""
    b0, b1, b2, a1, a2 = sec
    w = [scale * b0, scale * b1 / 2, scale * b2, -a1 / 2, -a2]
    # all-pass sections have a unit word; use the largest representable one
    w = [min(v, 1 - LSB) if v < 1 + 1e-9 else v for v in w]
    assert all(-1 <= v < 1 for v in w), (sec, scale, w)
    return [round(v / LSB) * LSB for v in w]


def in_range(sec):
    """Numerator scale that brings a section's words into range."""
    b0, b1, b2, _, _ = sec
    return min(1.0, 0.98 / max(abs(b0), abs(b1) / 2, abs(b2)))


SUBSONIC = [hp1(50.0), hp2(50.0, 1.0)]       # third-order Butterworth, 50 Hz
# 250 Hz crossover: a common section on both bands, then a 4th-order
# Butterworth high-pass at 329.9 Hz (high band) or low-pass at 189.5 Hz
# (bass); the common zeros cancel the branch poles, so the bands sum flat.
XOVER = [zero_pole(329.9, 1.307, 250.0, 0.522), zero_pole(329.9, 0.541, 250.0, 0.635),
         zero_pole(189.4, 0.541, 250.0, 0.755), zero_pole(189.4, 1.306, 250.0, 3.164)]
HIGH = [hp2(329.9, 0.541), hp2(329.9, 1.307)]
LOW = [lp2(189.5, 0.541), lp2(189.5, 1.307)]
# 70 Hz doubly-complementary split from all-passes: low = (A0 + A1) / 2,
# high = (A0 - A1) / 2 (fifth-order Butterworth).  The high band gets A0 A1
# so both bands keep the same phase.
A0 = [ap2(70.0, 0.618)]
A1 = [ap1(70.0), ap2(70.0, 1.618)]


def fit():
    from scipy.optimize import least_squares
    kinds = [s[0] for s in EQ_START]
    freqs = np.array(sorted(TARGET), float)
    grid = np.geomspace(20, 20000, 400)
    goal = np.interp(np.log(grid), np.log(freqs), [TARGET[f] for f in sorted(TARGET)])
    weight = np.where(grid < 30, 0.5, 1.0)
    edge_f = np.linspace(20500, 23000, 10)
    db = lambda h: 20 * np.log10(np.abs(h))

    def residual(x):
        sos = SUBSONIC + [section(k, *x[3 * i:3 * i + 3]) for i, k in enumerate(kinds)]
        ref = db(resp(sos, [1000.0]))[0]
        err = (db(resp(sos, grid)) - ref - goal) * weight
        edge = np.maximum(db(resp(sos, edge_f)) - ref - 20.0, 0)
        return np.concatenate([err, edge])

    x0 = [v for s in EQ_START for v in s[1:]]
    x = least_squares(residual, x0, bounds=([20, 0.3, -15] * len(kinds), [22000, 6.0, 15] * len(kinds)),
                      max_nfev=20000).x
    return [(k, *x[3 * i:3 * i + 3]) for i, k in enumerate(kinds)]


def voicing():
    """High-pass and equaliser (ten biquads), cuts first, scaled so that
    1 kHz leaves at its nominal level."""
    secs = SUBSONIC + [section(*p) for p in sorted(EQ, key=lambda p: p[3])]
    want = 10 ** (GAIN_1K_DB / 20) / MAKEUP
    scales = [in_range(s) for s in secs]
    scales[0] *= want / abs(resp(secs, [1000.0])[0]) / np.prod(scales)
    return [words(s, k) for s, k in zip(secs, scales)]


# ------------------------------------------------------------------ graph
class Graph:
    def __init__(self):
        self.nodes = {}      # key -> (component, core, properties, biquad words)
        self.edges = []      # (source, port, destination, port)
        self.n = 0
        self.drc_times = {}  # key -> per-sample DRC coefficients
        self.shared = {}

    def add(self, key, comp, core, props=None, sections=None):
        assert key not in self.nodes, key
        self.nodes[key] = (comp, core, props or {}, sections)
        return key

    def link(self, src, dst, sport=1, dport=1):
        self.edges.append((src, sport, dst, dport))

    def const(self, core, value, shared=False):
        if shared and (core, value) in self.shared:
            return self.shared[core, value]
        shift = 0
        while abs(value) >= 1:
            value /= 2
            shift += 1
        self.n += 1
        key = self.add(f'k{self.n}', 'C_to_D_TI_v3', core, {'Shift': shift, 'Coef': value})
        if shared:
            self.shared[core, value * 2 ** shift] = key
        return key

    def biquad(self, key, core, ws):
        return self.add(key, 'Biquad_TI_v1', core, None, ws)

    def gain(self, key, core, gain):
        shift = 0
        while gain >= 1:
            gain /= 2
            shift += 1
        return self.add(key, 'Shift_Scale_TI_v1', core, {'Shift': shift, 'Coef': gain})

    def split_fanout(self):
        """An output port feeds one input; fan out through Split blocks."""
        users = defaultdict(list)
        for i, (s, sp, d, dp) in enumerate(self.edges):
            users[(s, sp)].append(i)
        for (s, sp), idx in list(users.items()):
            if len(idx) < 2:
                continue
            core = self.nodes[s][1] if s in self.nodes else 'miniDSP_D'
            self.n += 1
            sk = self.add(f'sp{self.n}', 'Split_TI_v1', core, {'OutputChannels': len(idx)})
            for k, i in enumerate(idx, 1):
                _, _, d, dp = self.edges[i]
                self.edges[i] = (sk, k, d, dp)
            self.edges.append((s, sp, sk, 1))


def limiter(g, name, core, xs, Ta, rel):
    """Peak limiter over the data nodes xs (linked when there are two).

    env = max(k |x|, rho env[n-1], 1/64) with k = 1/(64 Ta): instant attack,
    release linear in dB.  Inverse returns 1/(32 env) as data, so
    y = x / (32 env) = 2 x min(1, Ta / held |x|): the output carries a fixed
    factor of 2, and the Inverse output is twice the limiter gain.
    """
    k = 1 / (64 * Ta)
    assert k < 1, (name, Ta)
    levels = []
    for i, x in enumerate(xs):
        ab = g.add(f'{name}_abs{i}', 'ScaleAbs_TI_v1', core, {'Coef': k})
        g.link(x[0], ab, x[1], 1)
        levels.append(ab)
    lvl = levels[0]
    if len(levels) == 2:
        lvl = g.add(f'{name}_lr', 'MaxData_TI_v1', core)
        g.link(levels[0], lvl, 1, 1); g.link(levels[1], lvl, 1, 2)
    prev = g.add(f'{name}_d', 'Fb_Delay_TI_v1', core, {'Delay1': 1})
    decay = g.add(f'{name}_rel', 'Scale_TI_v2', core, {'Coef': 10 ** (-rel / 20 / FS)})
    g.link(prev, decay)
    held = g.add(f'{name}_h', 'MaxData_TI_v1', core)
    g.link(lvl, held, 1, 1); g.link(decay, held, 1, 2)
    env = g.add(f'{name}_env', 'MaxData_TI_v1', core)
    g.link(held, env, 1, 1); g.link(g.const(core, 1 / 64, shared=True), env, 1, 2)
    g.link(env, prev)
    inv = g.add(f'{name}_inv', 'Inverse_TI_v1', core)
    g.link(env, inv)
    ys = []
    for i, x in enumerate(xs):
        y = g.add(f'{name}_y{i}', 'XxY_TI_v2', core)
        g.link(x[0], y, x[1], 1); g.link(inv, y, 1, 2)
        ys.append(y)
    return ys, inv


# The loudness gains come from PurePath's DRC with a side chain.  It applies
# one gain to both inputs and measures the louder of its two outputs, as
# 20 log10(|out|) plus this offset.  Input 1 gets a constant far below any
# side-chain level, so output 1 is that constant times the gain.
GAIN_C = 2.0 ** -13
DRC_LEVEL_OFFSET = 20 * np.log10(2 / np.pi)
BASS_PRE = 1.5               # bass branch runs 1.5x nominal: its limiter fits Inverse's range


def build():
    g = Graph()
    D, A = 'miniDSP_D', 'miniDSP_A'

    # ---- miniDSP_D: volume, level detector, loudness bands
    for ch in (1, 2):
        g.link('I2S_In_1', 'Volume_ZeroX_1', ch, ch)
    alpha = 1 - np.exp(-1 / (DETECT_TAU * FS))
    det = g.add('det', 'Peak_TI_v1', D, {'InputChannels': 2, 'Alpha_1': alpha, 'Alpha_2': alpha})
    g.link('Volume_ZeroX_1', det, 1, 1); g.link('Volume_ZeroX_1', det, 2, 2)
    e = g.add('det_sum', 'AddData_TI_v1', D)
    g.link(det, e, 1, 1); g.link(det, e, 2, 2)
    hold = 1 - 10 ** (-HOLD_DB_PER_S / 20 / FS)
    smooth = 1 - np.exp(-1 / (GAIN_TAU * FS))
    cur = {1: ('Volume_ZeroX_1', 1), 2: ('Volume_ZeroX_1', 2)}
    for band, p in LOUD.items():
        T1, T2, k0, k1 = p['T1'], p['T2'], p['k0'], p['k1']
        off1 = (T1 - T2) * k1
        # Holding the side chain at the level where the boost reaches its
        # cap caps the boost.
        cap_level = T1 + (p['cap'] - off1) / k0
        assert cap_level > 20 * np.log10(GAIN_C) + 3, band
        floor = g.add(f'{band}_floor', 'MaxData_TI_v1', D)
        g.link(e, floor, 1, 1); g.link(g.const(D, 10 ** (cap_level / 20)), floor, 1, 2)
        # The DRC measures after its own gain: a slope k against the side
        # chain is k / (1 + k) against its measurement, and each knee moves
        # by the gain there.
        t1, t2 = T1 + off1 + DRC_LEVEL_OFFSET, T2 + DRC_LEVEL_OFFSET
        drc = g.add(f'{band}_drc', 'DRC_Stereo_Control_TI_v1', D, {
            'GainControlType': 'CompressionOnly', 'EnergyAveragingMethod': 'PeakDetector',
            'k0': k0 / (1 + k0), 'k1': k1 / (1 + k1), 'k2': 0.0, 'MT1': -t1, 'MT2': -t2,
            'Threshold1': t1, 'Threshold2': t2, 'OFF1': off1, 'OFF2': 0.0,
            'Energy': drc_ms(hold), 'Attack': drc_ms(smooth), 'Decay': drc_ms(smooth)})
        g.drc_times[drc] = {'ae': hold, 'aa': smooth, 'ad': smooth}
        g.link(g.const(D, GAIN_C), drc, 1, 1)
        g.link(floor, drc, 1, 2)
        m0 = g.add(f'{band}_m0', 'AddCtoD_TI_v1', D, {'Coef': -GAIN_C})
        g.link(drc, m0)
        m = g.gain(f'{band}_m', D, 1 / GAIN_C)       # gain - 1
        g.link(m0, m)
        for ch in (1, 2):
            x = cur[ch]
            bp = g.biquad(f'{band}_bp{ch}', D, [words(bandpass(p['f'], p['q']))])
            g.link(x[0], bp, x[1], 1)
            xy = g.add(f'{band}_xy{ch}', 'XxY_TI_v2', D)
            g.link(bp, xy, 1, 1); g.link(m, xy, 1, 2)
            y = g.add(f'{band}_y{ch}', 'AddData_TI_v1', D)   # x + (G - 1) BP(x)
            g.link(x[0], y, x[1], 1); g.link(xy, y, 1, 2)
            cur[ch] = (y, 1)
    g.add('d2a', 'DSP_D_DSP_A_TI_v1', D)
    for ch in (1, 2):
        g.link(cur[ch][0], 'd2a', cur[ch][1], ch)

    # ---- miniDSP_A.  Scales: internal value / (output value / MAKEUP).
    xs = [in_range(s) for s in XOVER]
    xover_w = [words(s, k) for s, k in zip(XOVER, xs)]
    sh = np.prod(xs)                         # the crossover runs at this scale
    gg = g.add('gg_late', 'Fb_Delay_TI_v1', A, {'Delay1': 1})
    xover, high = {}, {}
    for ch in (1, 2):
        gx = g.add(f'gg_x{ch}', 'XxY_TI_v2', A)
        g.link('d2a', gx, ch, 1); g.link(gg, gx, 1, 2)
        v = g.biquad(f'voice{ch}', A, voicing())
        g.link(gx, v)
        xo = g.biquad(f'xover{ch}', A, xover_w)
        g.link(v, xo)
        xover[ch] = xo
        hx = g.biquad(f'hx{ch}', A, [words(s) for s in HIGH])
        g.link(xo, hx)
        high[ch] = (hx, 1)
    hys, hinv = limiter(g, 'limh', A, [high[1], high[2]], out_db(LIMITERS['high']['T']) * sh,
                        LIMITERS['high']['rel'])
    sh *= 2
    mono = g.add('mono', 'Mono_Mixer_TI_v2', A, {'InputChannels': 2, 'Channel1_Gain': 0.5 * BASS_PRE,
                                                'Channel2_Gain': 0.5 * BASS_PRE})
    g.link(xover[1], mono, 1, 1); g.link(xover[2], mono, 1, 2)
    sb = np.prod(xs) * BASS_PRE
    lx = g.biquad('lx', A, [words(s) for s in LOW])
    g.link(mono, lx)
    a0b = g.biquad('a0b', A, [words(s) for s in A0])
    a1b = g.biquad('a1b', A, [words(s) for s in A1])
    g.link(lx, a0b); g.link(lx, a1b)
    lp = g.add('lp70', 'AddData_TI_v1', A)          # 2 x low part, to match the limiter's factor 2
    hp = g.add('hp70', 'Mono_Mixer_TI_v2', A, {'InputChannels': 2, 'Channel1_Gain': 0.5, 'Channel2_Gain': -0.5})
    g.link(a0b, lp, 1, 1); g.link(a1b, lp, 1, 2)
    g.link(a0b, hp, 1, 1); g.link(a1b, hp, 1, 2)
    sub = g.add('subclip', 'Limit_D_TI_v1', A)
    g.link(lp, sub, 1, 1); g.link(g.const(A, out_db(SUB_CLIP_DB) * sb * 2), sub, 1, 2)
    (bl,), binv = limiter(g, 'limb', A, [(hp, 1)], out_db(LIMITERS['bass']['T']) * sb,
                          LIMITERS['bass']['rel'])
    sb *= 2
    sat = g.add('sat', 'FastLimiterMono_TI_v1', A, {'LimitIn': out_db(SAT_KNEE_DB) * sb, 'Ratio': SAT_RATIO})
    g.link(bl, sat)
    u = g.add('u', 'AddData_TI_v1', A)
    g.link(sub, u, 1, 1); g.link(sat, u, 1, 2)
    # bass = LP70(clipped sub + processed upper) - A0(processed upper); in
    # the linear range this is A0 A1 bass, the phase of the high band
    a0u = g.biquad('a0u', A, [words(s) for s in A0])
    a1u = g.biquad('a1u', A, [words(s) for s in A1])
    a0p = g.biquad('a0p', A, [words(s) for s in A0])
    g.link(u, a0u); g.link(u, a1u); g.link(sat, a0p)
    r = sh / sb                              # bring the bass to the high band's scale
    bass = g.add('bass', 'Mono_Mixer_TI_v2', A, {'InputChannels': 3, 'Channel1_Gain': 0.5 * r,
                                                   'Channel2_Gain': 0.5 * r, 'Channel3_Gain': -r})
    g.link(a0u, bass, 1, 1); g.link(a1u, bass, 1, 2); g.link(a0p, bass, 1, 3)
    sums = []
    for ch in (1, 2):
        apc = g.biquad(f'apc{ch}', A, [words(s) for s in A0 + A1])
        g.link(hys[ch - 1], apc)
        sm = g.add(f'sum{ch}', 'AddData_TI_v1', A)
        g.link(apc, sm, 1, 1); g.link(bass, sm, 1, 2)
        sums.append((sm, 1))
    fys, finv = limiter(g, 'limf', A, sums, out_db(LIMITERS['final']['T']) * sh,
                        LIMITERS['final']['rel'])
    sh *= 2
    for ch in (1, 2):
        mk = g.gain(f'makeup{ch}', A, MAKEUP / sh)
        g.link(fys[ch - 1], mk)
        g.link(mk, 'I2S_Out_1', 1, ch)

    # global gain: multiplied per sample by `down` while any limiter's gain
    # is below its trigger, else by `up`; kept between the floor and 1
    trig = []
    for nm, inv in (('high', hinv), ('bass', binv), ('final', finv)):
        d = g.add(f'gg_{nm}', 'MinusData_TI_v1', A)
        g.link(g.const(A, 2 * 10 ** (-GLOBAL['trigger_db'][nm] / 20)), d, 1, 1)
        g.link(inv, d, 1, 2)
        trig.append(d)
    m1 = g.add('gg_m1', 'MaxData_TI_v1', A)
    g.link(trig[0], m1, 1, 1); g.link(trig[1], m1, 1, 2)
    m2 = g.add('gg_m2', 'MaxData_TI_v1', A)
    g.link(m1, m2, 1, 1); g.link(trig[2], m2, 1, 2)
    sg = g.add('gg_sign', 'SignData_TI_v1', A)
    g.link(m2, sg)
    down = 10 ** (-GLOBAL['down_db_s'] / 20 / FS)
    up = 10 ** (GLOBAL['up_db_s'] / 20 / FS)
    fs_ = g.add('gg_fs', 'Scale_TI_v2', A, {'Coef': (down - up) / 2})
    g.link(sg, fs_)
    f = g.add('gg_f', 'AddCtoD_TI_v1', A, {'Coef': (down + up) / 2})
    g.link(fs_, f)
    state = g.add('gg_d', 'Fb_Delay_TI_v1', A, {'Delay1': 1})
    mul = g.add('gg_mul', 'XxY_TI_v2', A)
    g.link(state, mul, 1, 1); g.link(f, mul, 1, 2)
    lo = g.add('gg_lo', 'MaxData_TI_v1', A)
    g.link(mul, lo, 1, 1); g.link(g.const(A, 10 ** (GLOBAL['floor_db'] / 20)), lo, 1, 2)
    hi = g.add('gg_hi', 'Limit_D_TI_v1', A)
    g.link(lo, hi, 1, 1); g.link(g.const(A, 1.0), hi, 1, 2)
    g.link(hi, state)
    g.link(hi, gg)                           # at most 5 dB/s: no further smoothing needed
    g.split_fanout()
    return g


def drc_ms(alpha):
    """PurePath's DRC time setting (ms, Rate44) for a per-sample coefficient."""
    return -1000.0 / (DESIGN_FS * np.log(1 - alpha))


# biquads that share their coefficients with another one
ALIASES = {'voice2': 'voice1', 'xover2': 'xover1', 'hx2': 'hx1', 'apc2': 'apc1',
           'a0u': 'a0b', 'a0p': 'a0b', 'a1u': 'a1b',
           'bass_bp2': 'bass_bp1', 'treble_bp2': 'treble_bp1'}
STRIP = ('StereoSplit_1', 'Int8xOut_1', 'DSP_D_DSP_A_1')


# ------------------------------------------------------------------ PurePath
def dec(v):
    """Plain decimal notation: PurePath does not read exponents."""
    return f'{float(v):.25f}'.rstrip('0').rstrip('.') or '0'


def fmt(v):
    return dec(v) if isinstance(v, (float, np.floating)) else str(v)


def strip(src, dst):
    import xml.etree.ElementTree as ET
    _ns(ET)
    t = ET.parse(src)
    ids = {f'Model.{n}' for n in STRIP}
    syms, links = t.getroot().find('symbol_nodes'), t.getroot().find('link_nodes')
    for s in list(syms):
        if s.findtext('instance_id') in ids:
            syms.remove(s)
    for l in list(links):
        if l.findtext('from_symbol') in ids or l.findtext('to_symbol') in ids:
            links.remove(l)
    t.write(dst, xml_declaration=True, encoding='utf-8')


def script(g, base, out):
    L = ['import System', 'log = []', 'N = {}',
         'def sp(n, p, v):',
         '    try:',
         '        gde.SetProperty(n, p, v)',
         '    except Exception as e:',
         '        log.append("SETFAIL %s %s=%s: %s" % (n, p, v, e))',
         'try:',
         f'    gde.LoadPFW(r"{base}")']
    col = defaultdict(int)
    for key, (comp, core, props, secs) in g.nodes.items():
        x = 60 + 70 * (col[core] % 40)
        y = (1000 if core == 'miniDSP_D' else 1600) + 70 * (col[core] // 40)
        col[core] += 1
        L.append(f'    N["{key}"] = gde.DragDrop("{comp}", {x}, {y})')
        L.append(f'    log.append("{key} = %s" % N["{key}"])')
        if comp != 'DSP_D_DSP_A_TI_v1':
            L.append(f'    sp(N["{key}"], "TargetProcessor", "{core}")')
        for p, v in props.items():
            L.append(f'    sp(N["{key}"], "{p}", "{fmt(v)}")')
        if secs:
            L.append(f'    sp(N["{key}"], "Instances", "{len(secs)}")')
            for i in range(1, len(secs) + 1):
                L.append(f'    sp(N["{key}"], "Inst{i}_On", "1")')
                L.append(f'    sp(N["{key}"], "Inst{i}_FilterType", "Custom")')
                L.append(f'    sp(N["{key}"], "Inst{i}_FilterSubType", "InitialValue")')
                L.append(f'    sp(N["{key}"], "Inst{i}_Scale", "0")')

    def ref(k):
        return f'N["{k}"]' if k in g.nodes else f'"{k}"'
    for s, sp_, d, dp in g.edges:
        L.append(f'    gde.Link({ref(s)}, "Ch{sp_}_Out", {ref(d)}, "Ch{dp}_In")')
    L += [f'    gde.SaveAsPFWFullPath(r"{out}")',
          'except Exception as e:',
          '    log.append("EXC %s" % e)',
          f'System.IO.File.WriteAllText(r"{out[:-4]}.log", "\\n".join(log))',
          'gde.ForceClose()']
    return '\n'.join(L) + '\n'


GEN_SCRIPT = '''import System
log = []
try:
    gde.LoadPFW(r"%s")
    gde.ClearOutputWindow()
    gde.GenerateCode()
    log.append(gde.GetOutputText())
except Exception as e:
    log.append("EXC %%s" %% e)
System.IO.File.WriteAllText(r"%s.log", "\\n".join(log))
gde.ForceClose()
'''


def _ns(ET):
    ET.register_namespace('xsi', 'http://www.w3.org/2001/XMLSchema-instance')
    ET.register_namespace('xsd', 'http://www.w3.org/2001/XMLSchema')


def _prop(sym, tag, name):
    for p in sym.find(tag):
        if p.findtext('name') == name:
            return p


def _get(p):
    v = p.findtext('value')
    if v is None:
        v = [x.findtext('value') for x in p.iter('rate_value_pair')][0]
    return v


def _set(p, v):
    if p.find('value') is not None:
        p.find('value').text = str(v)
    for rv in p.iter('rate_value_pair'):
        rv.find('value').text = str(v)


def finish(graph_pfw, logfile, out):
    """Per-rate values, aliases, packed coefficient memory, block names."""
    import xml.etree.ElementTree as ET
    _ns(ET)
    names = dict(l.split(' = ') for l in Path(logfile).read_text().splitlines()
                 if ' = ' in l and not l.startswith(('SETFAIL', 'EXC')))
    fails = [l for l in Path(logfile).read_text().splitlines() if l.startswith(('SETFAIL', 'EXC'))]
    assert not fails, fails
    t = ET.parse(graph_pfw)
    syms = {s.findtext('instance_name'): s for s in t.getroot().iter('symbol')}
    g = build()
    # biquad words and the DRC's per-sample time coefficients are per-rate
    # values that SetProperty does not reach (and PurePath would compute
    # them for the wrong rate)
    for key, coefs in g.drc_times.items():
        for nm, a in coefs.items():
            _set(_prop(syms[names[key]], 'runtime_properties', nm), dec(a))
            _set(_prop(syms[names[key]], 'runtime_properties', '1_' + nm), dec(1 - a))
    for key, (_, _, _, secs) in g.nodes.items():
        for i, w in enumerate(secs or [], 1):
            for nm, v in zip(('B0', 'B1', 'B2', 'A1', 'A2'), w):
                _set(_prop(syms[names[key]], 'runtime_properties', f'Inst{i}_{nm}'), dec(v))
    for k, v in ALIASES.items():
        syms[names[k]].find('alias_of').text = names[v]
    pack(syms, 'miniDSP_A', 8)
    pack(syms, 'miniDSP_D', 44)
    text = ET.tostring(t.getroot(), encoding='unicode')
    for key, old in names.items():
        text = re.sub(rf'(?<![\w]){re.escape(old)}(?![\w])', key, text)
    Path(out).write_text("<?xml version='1.0' encoding='utf-8'?>\n" + text, encoding='utf-8')


def pack(syms, core, page0):
    """Pack one core's coefficient blocks (aliased blocks share their
    source's), leaving the interface blocks where they are."""
    blocks, fixed = [], set()
    for name, s in syms.items():
        ip = s.find('i2c_properties')
        tp = _prop(s, 'design_properties', 'TargetProcessor')
        if ip is None or tp is None or _get(tp) != core:
            continue
        comp = s.findtext('component_id')
        inst = _prop(s, 'design_properties', 'Instances')
        used = int(_get(inst)) if inst is not None and comp.startswith('Biquad') else 99
        for p in ip:
            n = p.findtext('name')
            if not n.startswith('DSPCoefBlockStart') or int(n[17:]) > used:
                continue
            i = n[17:]
            ln = _prop(s, 'i2c_properties', 'DSPCoefBlockLength' + i)
            L = int(_get(ln)) if ln is not None else 1
            st = int(_get(p))
            if comp.startswith(('Volume', 'AIC3', 'I2S', 'DSP_')):
                fixed |= set(range(st, st + L))
            else:
                blocks.append((st, name, i, L))

    def place(s, i, st):
        _set(_prop(s, 'i2c_properties', 'DSPCoefBlockStart' + i), st)
        _set(_prop(s, 'i2c_properties', 'I2CPage' + i), page0 + st // 30)
        _set(_prop(s, 'i2c_properties', 'I2CRegister' + i), 8 + 4 * (st % 30))
    nxt, where = min(b[0] for b in blocks), {}
    for st, name, i, L in sorted(blocks):
        if syms[name].findtext('alias_of') not in (None, 'None'):
            continue
        while set(range(nxt, nxt + L)) & fixed:
            nxt += 1
        place(syms[name], i, nxt)
        where[name, i] = nxt
        nxt += L
    for st, name, i, L in blocks:
        a = syms[name].findtext('alias_of')
        if a not in (None, 'None'):
            place(syms[name], i, where[a, i])


def check(pfw, cfg):
    import xml.etree.ElementTree as ET
    sys.path.insert(0, str(HERE))
    from verify_sm2_cfg import parse_cfg
    import subprocess
    ok = subprocess.run([sys.executable, str(HERE / 'verify_sm2_cfg.py'), cfg]).returncode == 0
    w = parse_cfg(Path(cfg))
    syms = {s.findtext('instance_name'): s for s in ET.parse(pfw).getroot().iter('symbol')}

    def word(n, base):
        p, r = base + n // 30, 8 + 4 * (n % 30)
        v = (w[p, r] << 16) | (w[p, r + 1] << 8) | w[p, r + 2]
        return (v - (1 << 24) if v & 0x800000 else v) * LSB
    worst, count, radius = 0.0, 0, 0.0
    for key, (_, core, _, secs) in build().nodes.items():
        for n0, n1, n2, d1, d2 in secs or []:
            radius = max(radius, max(abs(np.roots([1, -2 * d1, -d2]))))
        for base in ((8, 26) if core == 'miniDSP_A' else (44, 62)):
            for i, want in enumerate(secs or [], 1):
                st = int(_get(_prop(syms[key], 'i2c_properties', f'DSPCoefBlockStart{i}')))
                worst = max(worst, max(abs(word(st + j, base) - want[j]) for j in range(5)))
                count += 1
    print(f'{cfg}: {count} biquad sections in both buffers, largest difference '
          f'from the design {worst / LSB:.0f} LSB, largest pole radius {radius:.6f}')
    return ok and worst == 0 and radius < 0.9999


def main():
    cmd, args = sys.argv[1:2], sys.argv[2:]
    if cmd == ['script'] and len(args) == 4:
        strip(HERE / 'files' / 'sm2_simple.pfw', args[0])
        Path(args[1]).write_text(script(build(), args[2], args[3]))
    elif cmd == ['finish'] and len(args) == 3:
        finish(*args)
    elif cmd == ['genscript'] and len(args) == 2:
        Path(args[0]).write_text(GEN_SCRIPT % (args[1], args[1][:-4]))
    elif cmd == ['check'] and len(args) == 2:
        return 0 if check(*args) else 1
    elif cmd == ['fit'] and not args:
        for p in fit():
            print(p)
    else:
        print(__doc__, file=sys.stderr)
        return 2
    return 0


if __name__ == '__main__':
    raise SystemExit(main())

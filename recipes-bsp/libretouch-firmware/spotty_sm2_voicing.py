#!/usr/bin/env python3
"""Design and check the static voicing of the spotty_sm2 miniDSP program.

The voicing is a 50 Hz third-order Butterworth subsonic high-pass followed by
eight equaliser sections fitted to the design-goal response below, then a
makeup gain.  The codec runs both miniDSP cores at 46875 Hz, so the filters
are designed for that rate, not for the 44.1 kHz rate PurePath assumes.

    ./spotty_sm2_voicing.py design [--json]
        fits the equaliser (needs scipy) and prints the PurePath values:
        ten Custom biquads in miniDSP form (N0, N1, N2, D1, D2) for
        Voicing_L/Voicing_R and the Shift_Scale settings for Makeup_L/Makeup_R,
        or the same as JSON

    ./spotty_sm2_voicing.py check files/libretouch-spotty-sm2-normal.cfg
        reads the voicing back out of an export (numpy only) and checks its
        response against the design goal
"""

import sys
from pathlib import Path

import numpy as np

FS = 46875.0

# Design goal: the small-signal response of the whole voicing relative to
# 1 kHz, in dB.  Strong bass around 80 Hz with a small dip near 60 Hz, a
# slightly scooped midrange and a treble lift.
TARGET = {
    20: -7.4, 25: -1.7, 31.5: 3.9, 40: 8.7, 50: 10.7, 63: 10.0, 70: 12.5,
    80: 14.1, 100: 12.8, 125: 10.3, 160: 7.6, 200: 5.2, 250: 3.1, 315: 1.2,
    400: -0.1, 500: -0.8, 630: -0.9, 800: -0.6, 1000: 0.0, 1250: 0.7,
    1600: 1.2, 2000: 1.0, 2500: 2.6, 3150: 5.6, 4000: 6.8, 5000: 7.1,
    6300: 9.3, 8000: 13.3, 10000: 14.4, 12500: 11.6, 14000: 9.8,
    16000: 15.4, 18000: 18.2, 20000: 19.2,
}

# Absolute small-signal gain at 1 kHz.  With the -24 dB volume trim of the
# default audio configuration, the loudest boost (about +20 dB relative to
# 1 kHz) still ends 10 dB below full scale at full volume.  A trim above
# -14 dB lets full-scale content clip at the output.
GAIN_1K_DB = -6.0

# Where the voicing lives in miniDSP_A coefficient memory: ten biquads of
# five words from coefficient 30, then the left and right makeup gains.
BIQUAD_BASE, MAKEUP_L, MAKEUP_R = 30, 80, 81
# Coefficient pages of miniDSP_A: buffer A and buffer B.
MINIDSP_A_PAGES = (8, 26)

# Equaliser sections and the fitter's starting point: (kind, Hz, Q, dB).
START = [
    ('low_shelf', 130, 0.7, 14), ('peak', 60, 2.5, -6), ('peak', 85, 1.2, 3),
    ('peak', 2200, 1.4, -3), ('high_shelf', 3500, 0.7, 8),
    ('peak', 9000, 1.5, 4), ('peak', 13500, 2.5, -7),
    ('high_shelf', 17000, 0.7, 6),
]

LSB = 2.0 ** -23


def db(h):
    return 20 * np.log10(np.abs(h))


def response(sos, freqs):
    """Response of (b0, b1, b2, a1, a2) sections with a0 = 1."""
    z = np.exp(-2j * np.pi * np.asarray(freqs, float) / FS)
    h = np.ones_like(z)
    for b0, b1, b2, a1, a2 in sos:
        h *= (b0 + b1 * z + b2 * z * z) / (1 + a1 * z + a2 * z * z)
    return h


def highpass1(fc):
    k = np.tan(np.pi * fc / FS)
    n = 1 / (1 + k)
    return (n, -n, 0.0, (k - 1) * n, 0.0)


def highpass2(fc, q):
    k = np.tan(np.pi * fc / FS)
    n = 1 / (1 + k / q + k * k)
    return (n, -2 * n, n, 2 * (k * k - 1) * n, (1 - k / q + k * k) * n)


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


# Third-order Butterworth at 50 Hz: a first-order and a Q = 1 second-order
# high-pass.
SUBSONIC = [highpass1(50.0), highpass2(50.0, 1.0)]


def section(kind, fc, q, gain):
    if kind == 'peak':
        return peak(fc, q, gain)
    return shelf(fc, q, gain, kind == 'high_shelf')


def target_grid():
    freqs = np.array(sorted(TARGET), float)
    gains = np.array([TARGET[f] for f in sorted(TARGET)])
    grid = np.geomspace(20, 20000, 400)
    return grid, np.interp(np.log(grid), np.log(freqs), gains)


def fit():
    from scipy.optimize import least_squares

    kinds = [s[0] for s in START]
    grid, goal = target_grid()
    weight = np.where(grid < 30, 0.5, 1.0)
    band_edge = np.linspace(20500, 23000, 10)

    def cascade(x):
        return SUBSONIC + [section(k, *x[3 * i:3 * i + 3])
                           for i, k in enumerate(kinds)]

    def residual(x):
        sos = cascade(x)
        ref = db(response(sos, [1000.0]))[0]
        err = (db(response(sos, grid)) - ref - goal) * weight
        # keep the response between 20 kHz and Nyquist from running away
        edge = np.maximum(db(response(sos, band_edge)) - ref - 20.0, 0)
        return np.concatenate([err, edge])

    x0 = [v for s in START for v in s[1:]]
    lower = [20, 0.3, -15] * len(kinds)
    upper = [22000, 6.0, 15] * len(kinds)
    x = least_squares(residual, x0, bounds=(lower, upper),
                      max_nfev=20000).x
    return [(k, *x[3 * i:3 * i + 3]) for i, k in enumerate(kinds)]


def quantise(params):
    """miniDSP words for the cascade plus the makeup gain.

    A miniDSP biquad computes y = N0 x0 + 2 N1 x1 + N2 x2 + 2 D1 y1 + D2 y2
    with 24-bit words in [-1, 1): N1 = b1 / 2, D1 = -a1 / 2, D2 = -a2.
    Each numerator is scaled into range, the first section is scaled so
    that no intermediate node exceeds -0.5 dBFS for a full-scale input, and
    the gain still needed at 1 kHz goes into the Shift_Scale makeup stage
    (Coef * 2**Shift).
    """
    # cuts before boosts keeps the intermediate levels lowest
    eq = [section(*p) for p in sorted(params, key=lambda p: p[3])]
    sos = SUBSONIC + eq
    scale = [min(1.0, 0.98 / max(abs(b0), abs(b1) / 2, abs(b2)))
             for b0, b1, b2, _, _ in sos]

    probe = np.geomspace(10, 23400, 4000)

    def worst_node(scale):
        z = np.exp(-2j * np.pi * probe / FS)
        h, worst = np.ones_like(z), -np.inf
        for (b0, b1, b2, a1, a2), k in zip(sos, scale):
            h = h * k * (b0 + b1 * z + b2 * z * z) / (1 + a1 * z + a2 * z * z)
            worst = max(worst, db(h).max())
        return worst

    scale[0] *= 10 ** (-(worst_node(scale) + 0.5) / 20)
    gain_1k = db(response(sos, [1000.0]))[0] + 20 * np.log10(np.prod(scale))
    makeup = 10 ** ((GAIN_1K_DB - gain_1k) / 20)
    shift = max(0, int(np.ceil(np.log2(makeup))))
    coef = round(makeup / 2 ** shift / LSB) * LSB

    words = []
    for (b0, b1, b2, a1, a2), k in zip(sos, scale):
        w = [k * b0, k * b1 / 2, k * b2, -a1 / 2, -a2]
        assert all(-1 <= v <= 1 - LSB for v in w), w
        words.append([round(v / LSB) * LSB for v in w])
    return words, shift, coef


def words_response(words, shift, coef, freqs):
    z = np.exp(-2j * np.pi * np.asarray(freqs, float) / FS)
    h = np.ones_like(z)
    for n0, n1, n2, d1, d2 in words:
        h *= (n0 + 2 * n1 * z + n2 * z * z) / (1 - 2 * d1 * z - d2 * z * z)
    return h * coef * 2 ** shift


def evaluate(words, shift, coef):
    """Deviation from the design goal, 1 kHz gain, peak gain, pole radius."""
    freqs = np.array(sorted(TARGET), float)
    gain_1k = db(words_response(words, shift, coef, [1000.0]))[0]
    rel = db(words_response(words, shift, coef, freqs)) - gain_1k
    deviation = np.abs(rel - np.array([TARGET[f] for f in sorted(TARGET)]))
    peak_gain = db(words_response(words, shift, coef,
                                  np.geomspace(10, 23400, 4000))).max()
    radius = max(max(abs(np.roots([1, -2 * w[3], -w[4]]))) for w in words)
    return deviation.max(), gain_1k, peak_gain, radius


def design(as_json=False):
    params = fit()
    words, shift, coef = quantise(params)
    if as_json:
        import json
        print(json.dumps({'sections': words, 'shift': shift, 'coef': coef}))
        return
    deviation, gain_1k, peak_gain, radius = evaluate(words, shift, coef)
    print('Equaliser sections (46875 Hz):')
    for kind, fc, q, gain in params:
        print(f'  {kind:10s} {fc:8.1f} Hz  Q {q:4.2f}  {gain:+6.2f} dB')
    print('\nVoicing_L / Voicing_R, Custom biquads (N0 N1 N2 D1 D2):')
    for i, w in enumerate(words, 1):
        print(f'  {i:2d}: ' + '  '.join(f'{v:+.9f}' for v in w))
    print(f'\nMakeup_L / Makeup_R: Shift {shift}, Coef {coef:.9f}')
    print(f'\n1 kHz {gain_1k:+.2f} dB, peak {peak_gain:+.2f} dB, '
          f'max deviation {deviation:.2f} dB, max pole radius {radius:.6f}')


def check(path):
    sys.path.insert(0, str(Path(__file__).resolve().parent))
    from verify_sm2_cfg import parse_cfg

    writes = parse_cfg(Path(path))

    def word(n, page):
        page, reg = page + n // 30, 8 + 4 * (n % 30)
        v = (writes[page, reg] << 16) | (writes[page, reg + 1] << 8) \
            | writes[page, reg + 2]
        return (v - (1 << 24) if v & 0x800000 else v) * LSB

    failures = []
    for page in MINIDSP_A_PAGES:
        words = [[word(BIQUAD_BASE + 5 * i + k, page) for k in range(5)]
                 for i in range(10)]
        coef_l, coef_r = word(MAKEUP_L, page), word(MAKEUP_R, page)
        # the shift is an instruction operand, not a coefficient: recover it
        # from the gain the design asks for at 1 kHz
        shift = round((GAIN_1K_DB - db(words_response(
            words, 0, coef_l, [1000.0]))[0]) / (20 * np.log10(2)))
        deviation, gain_1k, peak_gain, radius = evaluate(words, shift, coef_l)
        print(f'page {page}: 1 kHz {gain_1k:+.2f} dB with shift {shift}, '
              f'peak {peak_gain:+.2f} dB, max deviation {deviation:.2f} dB, '
              f'max pole radius {radius:.6f}')
        if coef_l != coef_r:
            failures.append(f'page {page}: makeup gains differ')
        if deviation > 1.0:
            failures.append(f'page {page}: response deviates {deviation:.2f} dB')
        if radius >= 0.9999:
            failures.append(f'page {page}: pole radius {radius:.6f}')
        if not 0 <= shift <= 4:
            failures.append(f'page {page}: implausible makeup shift {shift}')

    if failures:
        print(f'{path}: spotty voicing check failed:', file=sys.stderr)
        for failure in failures:
            print(f'  {failure}', file=sys.stderr)
        return 1
    print(f'{path}: spotty voicing matches the design goal')
    return 0


def main():
    if sys.argv[1:2] == ['design'] and sys.argv[2:] in ([], ['--json']):
        design(sys.argv[2:] == ['--json'])
        return 0
    if len(sys.argv) == 3 and sys.argv[1] == 'check':
        return check(sys.argv[2])
    print(__doc__, file=sys.stderr)
    return 2


if __name__ == '__main__':
    raise SystemExit(main())

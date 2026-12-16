#!/usr/bin/env python3
"""Generate Kototoro's original, loopable novel ambience clips.

Usage: python3 generate_novel_ambience.py OUTPUT_DIRECTORY
Requires NumPy. No samples, datasets, or network access are used.
"""
from pathlib import Path
import sys
import wave
import numpy as np

RATE = 22_050
RNG = np.random.default_rng(1011)

def band(n, low, high, power=0):
    """Circular real noise, shaped with soft frequency roll-offs."""
    frequencies = np.fft.rfftfreq(n, 1 / RATE)
    safe = np.maximum(frequencies, 1)
    low_pass = 1 / np.sqrt(1 + (frequencies / high) ** 8)
    high_pass = 1 / np.sqrt(1 + (low / safe) ** 8)
    spectrum = np.fft.rfft(RNG.standard_normal(n))
    spectrum *= low_pass * high_pass * safe ** power
    spectrum[0] = 0
    output = np.fft.irfft(spectrum, n=n)
    return output / np.std(output)

def pulse(t, at, length, attack, decay, duration):
    age = (t - at) % duration
    return (1 - np.exp(-age / attack)) * np.exp(-age / decay) * np.maximum(1 - age / length, 0) ** 2

def rain(n, duration, t):
    modulation = 0.94 + 0.05*np.sin(2*np.pi*t/duration) + 0.045*np.cos(6*np.pi*t/duration)
    steady = 0.57*band(n, 330, 5200, -0.50) + 0.40*band(n, 1300, 7000, -0.10)
    drops = np.zeros(n)
    # Soft, very short drops scattered across a continuous bed.
    for at in RNG.uniform(0, duration, 170):
        k = int(at * RATE)
        width = RNG.uniform(0.004, 0.017)
        age = np.arange(round(width * RATE * 5)) / RATE
        frequency = RNG.uniform(750, 2300)
        env = (1-np.exp(-age/.001)) * np.exp(-age/width) * np.linspace(1, 0, len(age))**2
        tone = np.sin(2*np.pi*frequency*width*(1-np.exp(-age/width))) + .45*RNG.standard_normal(len(age))
        drops[(k + np.arange(len(age))) % n] += RNG.uniform(.06, .26)*tone*env
    return steady * modulation + drops

def thunder(n, duration, t):
    def swells(events):
        return sum(level*pulse(t,at,length,attack,decay,duration) for at,length,attack,decay,level in events)
    low = swells([(2.2,6.1,.28,2.4,1), (4.1,5.8,.6,2.6,.42), (11.0,5.6,.41,2.4,.65)])
    mid = swells([(2.55,4.8,.18,1.75,.57), (3.42,5.9,.55,2.4,.31), (11.4,5.0,.27,2.0,.38)])
    return band(n, 35, 165, -0.5)*low + band(n, 95, 360, -0.7)*mid

def fire(n, duration, t):
    bed = 0.21*band(n, 135, 1600, -0.65) * (1+0.11*np.cos(4*np.pi*t/duration))
    soft = band(n, 390, 4150, -0.36)
    pops = np.zeros(n)
    for k in (RNG.uniform(0, duration, 78)*RATE).astype(int):
        decay = RNG.uniform(.008,.043)
        age = np.arange(int(decay*RATE*5))/RATE
        ids = (k + np.arange(len(age))) % n
        envelope = (1-np.exp(-age/.0012))*np.exp(-age/decay)*np.linspace(1,0,len(age))**2
        pops[ids] += soft[ids]*envelope*RNG.uniform(.07,.70)**2
    return bed+pops

def waves(n, duration, t):
    foam = sum(g*pulse(t, a, dur, att, dec, duration) for a,dur,att,dec,g in
               [(0.7,6.5,1.0,4.2,1.3), (6.0,5.7,1.2,3.5,0.75), (10.6,7.4,1.0,4.0,1.12)])
    approach = 0.45+0.19*np.cos(6*np.pi*t/duration)+0.08*np.sin(4*np.pi*t/duration)
    return band(n, 105, 950, -0.48)*approach + band(n, 430, 5100, -0.62)*foam

def write_audio(root, name, duration, synth, rms):
    n = round(duration*RATE)
    audio = synth(n, duration, np.arange(n)/RATE)
    audio -= np.mean(audio)
    audio *= rms / np.sqrt(np.mean(audio**2))
    # Protect against sharp peaks without cutting off the wrap.
    audio = .64*np.tanh(audio/.64)
    with wave.open(str(root / f"ambience_{name}.wav"), "wb") as f:
        f.setparams((1, 2, RATE, n, "NONE", "not compressed"))
        f.writeframes(np.rint(audio*32767).astype("<i2").tobytes())

def main():
    root = Path(sys.argv[1])
    root.mkdir(parents=True, exist_ok=True)
    for name, duration, synth, rms in [
        ('rain', 9, rain, .128),
        ('thunder', 16, thunder, .092),
        ('fire', 11, fire, .097),
        ('waves', 14, waves, .121),
    ]:
        write_audio(root, name, duration, synth, rms)

if __name__ == '__main__':
    main()

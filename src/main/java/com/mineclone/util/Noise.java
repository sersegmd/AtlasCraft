package com.mineclone.util;

import java.util.Random;

/**
 * Seeded Perlin noise (2D and 3D) plus fractal Brownian motion helpers.
 * Fully deterministic for a given seed, which keeps terrain generation
 * reproducible across sessions (important for the save system).
 */
public final class Noise {
    private final int[] perm = new int[512];

    public Noise(long seed) {
        int[] p = new int[256];
        for (int i = 0; i < 256; i++) p[i] = i;
        Random r = new Random(seed);
        for (int i = 255; i > 0; i--) {
            int j = r.nextInt(i + 1);
            int t = p[i]; p[i] = p[j]; p[j] = t;
        }
        for (int i = 0; i < 512; i++) perm[i] = p[i & 255];
    }

    private static double fade(double t) {
        return t * t * t * (t * (t * 6 - 15) + 10);
    }

    private static double lerp(double a, double b, double t) {
        return a + (b - a) * t;
    }

    private double grad2(int hash, double x, double y) {
        switch (hash & 7) {
            case 0: return  x + y;
            case 1: return  x - y;
            case 2: return -x + y;
            case 3: return -x - y;
            case 4: return  x;
            case 5: return -x;
            case 6: return  y;
            default: return -y;
        }
    }

    private static double grad3(int hash, double x, double y, double z) {
        int h = hash & 15;
        double u = h < 8 ? x : y;
        double v = h < 4 ? y : (h == 12 || h == 14 ? x : z);
        return ((h & 1) == 0 ? u : -u) + ((h & 2) == 0 ? v : -v);
    }

    /** 2D Perlin noise, roughly in [-1, 1]. */
    public double perlin2(double x, double y) {
        int X = (int) Math.floor(x) & 255;
        int Y = (int) Math.floor(y) & 255;
        double xf = x - Math.floor(x);
        double yf = y - Math.floor(y);
        double u = fade(xf);
        double v = fade(yf);

        int aa = perm[perm[X] + Y];
        int ab = perm[perm[X] + Y + 1];
        int ba = perm[perm[X + 1] + Y];
        int bb = perm[perm[X + 1] + Y + 1];

        double x1 = lerp(grad2(aa, xf, yf),     grad2(ba, xf - 1, yf),     u);
        double x2 = lerp(grad2(ab, xf, yf - 1), grad2(bb, xf - 1, yf - 1), u);
        return lerp(x1, x2, v) * 0.75;
    }

    /** 3D Perlin noise (improved Perlin), roughly in [-1, 1]. */
    public double perlin3(double x, double y, double z) {
        int X = (int) Math.floor(x) & 255;
        int Y = (int) Math.floor(y) & 255;
        int Z = (int) Math.floor(z) & 255;
        double xf = x - Math.floor(x);
        double yf = y - Math.floor(y);
        double zf = z - Math.floor(z);
        double u = fade(xf);
        double v = fade(yf);
        double w = fade(zf);

        int A  = perm[X] + Y;
        int AA = perm[A & 511] + Z;
        int AB = perm[(A + 1) & 511] + Z;
        int B  = perm[(X + 1) & 255] + Y;
        int BA = perm[B & 511] + Z;
        int BB = perm[(B + 1) & 511] + Z;

        double x1 = lerp(grad3(perm[AA & 511], xf, yf, zf),
                         grad3(perm[BA & 511], xf - 1, yf, zf), u);
        double x2 = lerp(grad3(perm[AB & 511], xf, yf - 1, zf),
                         grad3(perm[BB & 511], xf - 1, yf - 1, zf), u);
        double y1 = lerp(x1, x2, v);

        double x3 = lerp(grad3(perm[(AA + 1) & 511], xf, yf, zf - 1),
                         grad3(perm[(BA + 1) & 511], xf - 1, yf, zf - 1), u);
        double x4 = lerp(grad3(perm[(AB + 1) & 511], xf, yf - 1, zf - 1),
                         grad3(perm[(BB + 1) & 511], xf - 1, yf - 1, zf - 1), u);
        double y2 = lerp(x3, x4, v);

        return lerp(y1, y2, w) * 0.9;
    }

    /** Fractal Brownian motion over perlin2, normalized to roughly [-1, 1]. */
    public double fbm2(double x, double y, int octaves, double lacunarity, double gain) {
        double sum = 0, amp = 1, norm = 0, freq = 1;
        for (int i = 0; i < octaves; i++) {
            sum  += perlin2(x * freq, y * freq) * amp;
            norm += amp;
            amp  *= gain;
            freq *= lacunarity;
        }
        return sum / norm;
    }

    /**
     * TerraForged PerlinRidge (ANALYSIS_4 R2, noise/module/PerlinRidge.java:32-51):
     * ridged multifractal with the WEIGHT FEEDBACK chain - each octave only
     * contributes on the ridges of the previous ones, which connects peaks
     * into mountain chains instead of fuzzy static. Returns 0..1 (1 = crest).
     *
     * @param gain 0.975 is the TerraForged default; mountains use 1.15
     */
    public double ridge2(double x, double y, int octaves, double lacunarity, double gain) {
        double freq = 1.0, amp = 2.0, weight = 1.0, value = 0.0, norm = 0.0;
        for (int o = 0; o < octaves; o++) {
            double signal = perlin2(x * freq, y * freq);
            signal = 1.0 - Math.abs(signal);
            signal *= signal;                       // ridge: (1 - |n|)^2
            signal *= weight;
            weight = signal * amp;
            if (weight > 1.0) weight = 1.0;
            if (weight < 0.0) weight = 0.0;
            double spectral = Math.pow(lacunarity, -o);
            value += signal * spectral;
            norm  += spectral;
            freq  *= lacunarity;
            amp   *= gain;
        }
        return norm > 0.0 ? value / norm : 0.0;
    }

    /**
     * Billow (ANALYSIS_4 R3, Billow.java:50): the inverted ridge - rounded
     * bumps 0..1 (1 = bump top), used by hills/dales populators.
     */
    public double billow2(double x, double y, int octaves, double lacunarity, double gain) {
        return 1.0 - ridge2(x, y, octaves, lacunarity, gain);
    }
}

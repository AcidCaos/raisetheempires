package com.rte.server.py;

import java.util.ArrayList;
import java.util.List;

/** Bit-exact port of CPython 3.13 `random.Random` (MT19937). */
public final class PyRandom {
    private static final int N = 624, M = 397;
    private final int[] mt = new int[N];
    private int mti = N + 1;
    private static final PyRandom GLOBAL = new PyRandom();
    static { GLOBAL.seed(System.nanoTime() ^ 0x5DEECE66DL); }

    public static PyRandom global() { return GLOBAL; }
    public PyRandom() { seed(System.nanoTime()); }
    public PyRandom(long seed) { seed(seed); }

    private void initGenrand(int s) {
        mt[0] = s;
        for (mti = 1; mti < N; mti++)
            mt[mti] = 1812433253 * (mt[mti - 1] ^ (mt[mti - 1] >>> 30)) + mti;
    }

    private void initByArray(int[] key) {
        initGenrand(19650218);
        int i = 1, j = 0;
        for (int k = Math.max(N, key.length); k > 0; k--) {
            mt[i] = (mt[i] ^ ((mt[i - 1] ^ (mt[i - 1] >>> 30)) * 1664525)) + key[j] + j;
            i++; j++;
            if (i >= N) { mt[0] = mt[N - 1]; i = 1; }
            if (j >= key.length) j = 0;
        }
        for (int k = N - 1; k > 0; k--) {
            mt[i] = (mt[i] ^ ((mt[i - 1] ^ (mt[i - 1] >>> 30)) * 1566083941)) - i;
            i++;
            if (i >= N) { mt[0] = mt[N - 1]; i = 1; }
        }
        mt[0] = 0x80000000;
    }

    /** random.seed(int) */
    public void seed(long n) {
        long m = n < 0 ? -n : n; // Long.MIN_VALUE: -n == MIN, read as unsigned = 2^63 (correct)
        int lo = (int) m, hi = (int) (m >>> 32);
        initByArray(hi == 0 ? new int[]{lo} : new int[]{lo, hi});
    }

    private int genrand() {
        int y;
        if (mti >= N) {
            int kk;
            for (kk = 0; kk < N - M; kk++) {
                y = (mt[kk] & 0x80000000) | (mt[kk + 1] & 0x7fffffff);
                mt[kk] = mt[kk + M] ^ (y >>> 1) ^ ((y & 1) != 0 ? 0x9908b0df : 0);
            }
            for (; kk < N - 1; kk++) {
                y = (mt[kk] & 0x80000000) | (mt[kk + 1] & 0x7fffffff);
                mt[kk] = mt[kk + (M - N)] ^ (y >>> 1) ^ ((y & 1) != 0 ? 0x9908b0df : 0);
            }
            y = (mt[N - 1] & 0x80000000) | (mt[0] & 0x7fffffff);
            mt[N - 1] = mt[M - 1] ^ (y >>> 1) ^ ((y & 1) != 0 ? 0x9908b0df : 0);
            mti = 0;
        }
        y = mt[mti++];
        y ^= (y >>> 11);
        y ^= (y << 7) & 0x9d2c5680;
        y ^= (y << 15) & 0xefc60000;
        y ^= (y >>> 18);
        return y;
    }

    public double random() {
        long a = (genrand() & 0xffffffffL) >>> 5, b = (genrand() & 0xffffffffL) >>> 6;
        return (a * 67108864.0 + b) * (1.0 / 9007199254740992.0);
    }

    /** getrandbits(k) for 0 <= k <= 63. */
    public long getrandbits(int k) {
        if (k < 0) throw PyException.valueError("number of bits must be non-negative");
        if (k > 63) throw PyException.valueError("getrandbits: k > 63 unsupported");
        if (k == 0) return 0;
        if (k <= 32) return (genrand() & 0xffffffffL) >>> (32 - k);
        long lo = genrand() & 0xffffffffL;
        long hi = (genrand() & 0xffffffffL) >>> (64 - k);
        return lo | (hi << 32);
    }

    /** _randbelow_with_getrandbits; n > 0 (n == 0 yields 0 without consuming, like Python's falsy-guard-free path never reached). */
    public long randbelow(long n) {
        if (n <= 0) throw PyException.valueError("empty range for randrange()");
        int k = 64 - Long.numberOfLeadingZeros(n);
        long r = getrandbits(k);
        while (r >= n) r = getrandbits(k);
        return r;
    }

    public long randrange(long stop) {
        if (stop > 0) return randbelow(stop);
        throw PyException.valueError("empty range for randrange()");
    }
    public long randrange(long start, long stop) {
        long width = stop - start;
        if (width > 0) return start + randbelow(width);
        throw PyException.valueError("empty range in randrange(" + start + ", " + stop + ")");
    }
    public long randrange(long start, long stop, long step) {
        if (step == 1) return randrange(start, stop);
        long width = stop - start, n;
        if (step > 0) n = Math.floorDiv(width + step - 1, step);
        else if (step < 0) n = Math.floorDiv(width + step + 1, step);
        else throw PyException.valueError("zero step for randrange()");
        if (n <= 0) throw PyException.valueError("empty range in randrange(" + start + ", " + stop + ", " + step + ")");
        return start + step * randbelow(n);
    }
    public long randint(long a, long b) { return randrange(a, b + 1); }

    public Object choice(List<?> seq) {
        if (seq.isEmpty()) throw PyException.indexError("Cannot choose from an empty sequence");
        return seq.get((int) randbelow(seq.size()));
    }

    /** random.choices(pop, weights=weights, k=k); weights may be null. */
    public List<Object> choices(List<?> pop, List<? extends Number> weights, int k) {
        int n = pop.size();
        PyList out = new PyList();
        if (weights == null) {
            double nd = n + 0.0;
            if (n == 0) throw PyException.indexError("Cannot choose from an empty population");
            for (int i = 0; i < k; i++) out.add(pop.get((int) Math.floor(random() * nd)));
            return out;
        }
        if (weights.size() != n) throw PyException.valueError("The number of weights does not match the population");
        double[] cum = new double[n];
        double acc = 0;
        for (int i = 0; i < n; i++) { acc += weights.get(i).doubleValue(); cum[i] = acc; }
        double total = (n == 0 ? 0 : cum[n - 1]) + 0.0;
        if (total <= 0.0) throw PyException.valueError("Total of weights must be greater than zero");
        if (!Double.isFinite(total)) throw PyException.valueError("Total of weights must be finite");
        int hi = n - 1;
        for (int i = 0; i < k; i++) {
            double x = random() * total;
            int lo = 0, h = hi; // bisect_right
            while (lo < h) {
                int mid = (lo + h) >>> 1;
                if (x < cum[mid]) h = mid; else lo = mid + 1;
            }
            out.add(pop.get(lo));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    public void shuffle(List<?> x) {
        List<Object> l = (List<Object>) x;
        for (int i = l.size() - 1; i >= 1; i--) {
            int j = (int) randbelow(i + 1);
            Object t = l.get(i); l.set(i, l.get(j)); l.set(j, t);
        }
    }

    public double uniform(double a, double b) { return a + (b - a) * random(); }

    /** random.sample(population, k) */
    public List<Object> sample(List<?> pop, int k) {
        int n = pop.size();
        if (k < 0 || k > n) throw PyException.valueError("Sample larger than population or is negative");
        Object[] result = new Object[k];
        long setsize = 21;
        if (k > 5) setsize += (long) Math.pow(4, Math.ceil(Math.log(k * 3.0) / Math.log(4)));
        if (n <= setsize) {
            ArrayList<Object> pool = new ArrayList<>(pop);
            for (int i = 0; i < k; i++) {
                int j = (int) randbelow(n - i);
                result[i] = pool.get(j);
                pool.set(j, pool.get(n - i - 1));
            }
        } else {
            java.util.HashSet<Integer> sel = new java.util.HashSet<>();
            for (int i = 0; i < k; i++) {
                int j = (int) randbelow(n);
                while (sel.contains(j)) j = (int) randbelow(n);
                sel.add(j);
                result[i] = pop.get(j);
            }
        }
        PyList out = new PyList();
        for (Object o : result) out.add(o);
        return out;
    }
}

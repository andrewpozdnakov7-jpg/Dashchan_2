// Ported from ezzzzzzzzh/saechka 0.1.17, based on anon25519/HiddenThread. See docs/HIDDEN_THREAD_LICENSES.md.
package com.mishiranu.dashchan.util.ht;

/**
 * MT19937 with the exact semantics of mersennetwister@0.2.3 used by HiddenThread
 * (init_genrand multiplier 1812433253, random() = uint32 / 2^32 in [0, 1)).
 */
public final class MersenneTwister {
	private static final int N = 624;
	private static final int MATRIX_A = 0x9908B0DF;

	private final int[] mt = new int[N];
	private int mti = N + 1;

	public MersenneTwister(int seed) {
		initSeed(seed);
	}

	private void initSeed(int seed) {
		mt[0] = seed;
		for (mti = 1; mti < N; mti++) {
			int prev = mt[mti - 1] ^ (mt[mti - 1] >>> 30);
			// uint32 wraparound arithmetic, equal to the JS split multiplication.
			mt[mti] = (int) (1812433253L * (long) prev + mti);
		}
	}

	public double random() {
		return (nextInt32() & 0xFFFFFFFFL) / 4294967296.0;
	}

	public int nextInt32() {
		int y;

		if (mti >= N) {
			int kk;
			if (mti == N + 1)
				initSeed(5489);
			for (kk = 0; kk < N - 397; kk++) {
				y = (mt[kk] & 0x80000000) | (mt[kk + 1] & 0x7FFFFFFF);
				mt[kk] = mt[kk + 397] ^ (y >>> 1) ^ ((y & 1) != 0 ? MATRIX_A : 0);
			}
			for (; kk < N - 1; kk++) {
				y = (mt[kk] & 0x80000000) | (mt[kk + 1] & 0x7FFFFFFF);
				mt[kk] = mt[kk + (397 - N)] ^ (y >>> 1) ^ ((y & 1) != 0 ? MATRIX_A : 0);
			}
			y = (mt[N - 1] & 0x80000000) | (mt[0] & 0x7FFFFFFF);
			mt[N - 1] = mt[397 - 1] ^ (y >>> 1) ^ ((y & 1) != 0 ? MATRIX_A : 0);
			mti = 0;
		}

		y = mt[mti++];
		y ^= (y >>> 11);
		y ^= (y << 7) & 0x9D2C5680;
		y ^= (y << 15) & 0xEFC60000;
		y ^= (y >>> 18);
		return y;
	}
}

// Ported from ezzzzzzzzh/saechka 0.1.17, based on anon25519/HiddenThread. See docs/HIDDEN_THREAD_LICENSES.md.
package com.mishiranu.dashchan.util.ht;

/**
 * LSB steganography compatible with HiddenThread stegano.js: carriers are the R, G, B bytes of
 * every RGBA pixel (alpha skipped), positions are shuffled with a Durstenfeld walk from the end
 * driven by MersenneTwister(1337), payload bits are written MSB-first starting at bit plane 0.
 * The pixel array is the ARGB_8888 int representation of the canvas RGBA byte array.
 * Only the shuffled tail actually gets touched, so the walk materialises the tail window instead
 * of the full carrier index list (the untouched prefix keeps its identity mapping j -> j + j/3).
 */
public final class Stegano {
	private Stegano() {}

	public static int carrierCount(int pixelCount) {
		return pixelCount * 3;
	}

	/** Index of the {@code j}-th RGB carrier byte in the raw RGBA buffer, skipping alpha bytes. */
	private static int identityValue(int j) {
		return j + j / 3;
	}

	/**
	 * Returns the last {@code steps} entries of the Durstenfeld-shuffled carrier index list,
	 * byte-for-byte identical to shuffling the whole list. Only the tail window is materialised;
	 * positions below it are identity values plus the sparse set of swaps that landed there,
	 * which a later iteration may legitimately read back. Cost is O(steps), not O(carriers).
	 * Falls back to the full array when the payload would consume (nearly) all carriers.
	 */
	private static int[] shuffledTail(int carriers, int steps) {
		if (steps >= carriers) {
			int[] list = new int[carriers];
			for (int i = 0; i < carriers; i++)
				list[i] = identityValue(i);
			shuffleArrayFull(list, steps, new MersenneTwister(1337));
			return list;
		}
		int start = carriers - steps;
		int[] tail = new int[steps];
		java.util.HashMap<Integer, Integer> low = null;
		MersenneTwister random = new MersenneTwister(1337);
		for (int i = 0; i < steps; i++)
			tail[i] = identityValue(start + i);
		for (int i = carriers - 1, idx = steps - 1; idx >= 0; i--, idx--) {
			int j = (int) (random.random() * (i + 1));
			int old = tail[idx];
			int from;
			if (j >= start) {
				from = tail[j - start];
				tail[j - start] = old;
			} else {
				from = low != null ? low.getOrDefault(j, identityValue(j)) : identityValue(j);
				if (low == null)
					low = new java.util.HashMap<>();
				low.put(j, old);
			}
			tail[idx] = from;
		}
		return tail;
	}

	/** Durstenfeld shuffle over the last {@code steps} positions, exactly as HiddenThread. */
	private static void shuffleArrayFull(int[] array, int steps, MersenneTwister random) {
		int end = array.length - 1 - steps;
		if (end < 0)
			end = 0;
		for (int i = array.length - 1; i > end; i--) {
			int j = (int) (random.random() * (i + 1));
			int temp = array[i];
			array[i] = array[j];
			array[j] = temp;
		}
	}

	public static void hide(int[] argb, byte[] data) throws IllegalStateException {
		int carriers = argb.length * 3;
		int[] list = shuffledTail(carriers, data.length * 8);
		int arrayIndex = list.length - 1;
		int arrayBitIndex = 0;
		for (int dataIndex = 0; dataIndex < data.length; dataIndex++) {
			for (int bitIndex = 7; bitIndex >= 0; bitIndex--) {
				int bit = (data[dataIndex] >> bitIndex) & 1;
				if (arrayBitIndex < 8)
					writeBit(argb, list[arrayIndex], arrayBitIndex, bit);
				arrayIndex--;
				if (arrayIndex < 0) {
					arrayIndex = list.length - 1;
					arrayBitIndex++;
					if (arrayBitIndex == 8 && dataIndex < data.length - 1)
						throw new IllegalStateException("Container too small, " +
								(data.length - dataIndex - 1) + " of " + data.length + " bytes left");
				}
			}
		}
	}

	public static byte[] extract(int[] argb, int dataLength) throws IllegalStateException {
		byte[] data = new byte[dataLength];
		int carriers = argb.length * 3;
		int[] list = shuffledTail(carriers, dataLength * 8);
		int arrayBitIndex = 0;
		int dataBitIndex = 7;
		int dataIndex = 0;
		int arrayIndex = list.length - 1;
		while (true) {
			int bit = readBit(argb, list[arrayIndex], arrayBitIndex);
			data[dataIndex] |= (byte) (bit << dataBitIndex);
			dataBitIndex--;
			if (dataBitIndex < 0) {
				dataBitIndex = 7;
				dataIndex++;
				if (dataIndex >= data.length)
					return data;
			}
			arrayIndex--;
			if (arrayIndex < 0) {
				arrayIndex = list.length - 1;
				arrayBitIndex++;
				if (arrayBitIndex == 8)
					throw new IllegalStateException("Unexpected container end, " +
							(data.length - dataIndex) + " of " + data.length + " bytes left");
			}
		}
	}

	/** Raw RGBA byte index: pixel = index / 4, channel 0..2 = R,G,B at int shifts 16/8/0. */
	private static void writeBit(int[] argb, int index, int bitPlane, int bit) {
		int pixel = index >> 2;
		int shift = 8 * (2 - (index & 3)) + bitPlane;
		int value = argb[pixel];
		value &= ~(1 << shift);
		value |= bit << shift;
		argb[pixel] = value;
	}

	private static int readBit(int[] argb, int index, int bitPlane) {
		int pixel = index >> 2;
		int shift = 8 * (2 - (index & 3)) + bitPlane;
		return (argb[pixel] >>> shift) & 1;
	}
}

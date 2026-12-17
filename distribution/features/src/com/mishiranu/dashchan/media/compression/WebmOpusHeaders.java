package com.mishiranu.dashchan.media.compression;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

final class WebmOpusHeaders {
	private static final int SEGMENT = 0x18538067, TRACKS = 0x1654ae6b, TRACK_ENTRY = 0xae;
	private static final int CODEC_ID = 0x86, CODEC_PRIVATE = 0x63a2, CODEC_DELAY = 0x56aa, SEEK_PRE_ROLL = 0x56bb;
	private static final int AUDIO = 0xe1, BIT_DEPTH = 0x6264, VOID = 0xec;
	private static final int OPUS_HEADER_MIN_SIZE = 19, RESERVED_BYTES = 32;
	private static final long SEEK_PRE_ROLL_NS = 80_000_000;
	private static final byte[] OPUS_HEAD = "OpusHead".getBytes(StandardCharsets.US_ASCII);
	private static final byte[] ANDROID_OPUS_HEADER = "AOPUSHDR".getBytes(StandardCharsets.US_ASCII);
	private static final byte[] OPUS_CODEC_ID = "A_OPUS".getBytes(StandardCharsets.US_ASCII);

	static byte[] identificationHeader(byte[] codecData) throws IOException {
		int offset = 0;
		int length = codecData.length;
		if (startsWith(codecData, 0, ANDROID_OPUS_HEADER) && length >= 16) {
			long size = ByteBuffer.wrap(codecData, 8, 8).order(ByteOrder.LITTLE_ENDIAN).getLong();
			if (size < OPUS_HEADER_MIN_SIZE || size > length - 16) {
				throw new IOException("Invalid Android Opus identification header length");
			}
			offset = 16;
			length = (int) size;
		}
		if (length < OPUS_HEADER_MIN_SIZE || length > 21 + 255 || !startsWith(codecData, offset, OPUS_HEAD)) {
			throw new IOException("Missing Opus identification header");
		}
		int version = codecData[offset + 8] & 0xff;
		int channels = codecData[offset + 9] & 0xff;
		int mapping = codecData[offset + 18] & 0xff;
		int requiredLength = mapping == 0 ? OPUS_HEADER_MIN_SIZE : 21 + channels;
		if (version == 0 || version > 15 || channels == 0 || (mapping == 0 && channels > 2)
				|| length < requiredLength) {
			throw new IOException("Invalid Opus identification header");
		}
		return Arrays.copyOfRange(codecData, offset, offset + length);
	}

	static byte[] reserveTrackHeaderSpace(byte[] identificationHeader) {
		// Media3 1.11.1 writes this entire buffer as CodecPrivate. Reserve room for
		// CodecDelay and SeekPreRoll so the final header can keep all cluster and cue offsets.
		return Arrays.copyOf(identificationHeader, identificationHeader.length + RESERVED_BYTES);
	}

	static void finalizeTrack(String path, byte[] identificationHeader) throws IOException {
		try (RandomAccessFile file = new RandomAccessFile(path, "rw")) {
			Element segment = requiredElement(file, 0, file.length(), SEGMENT);
			Element tracks = requiredElement(file, segment.data, segment.end, TRACKS);
			for (long next = tracks.data; next < tracks.end; ) {
				Element item = readElement(file, next, tracks.end);
				next = item.end;
				if (item.id == TRACK_ENTRY && hasOpusCodecId(file, item)) {
					writeOpusTrack(file, item, identificationHeader);
					return;
				}
			}
			throw new IOException("Opus track missing from WebM output");
		}
	}

	private static boolean hasOpusCodecId(RandomAccessFile file, Element track) throws IOException {
		Element codec = findElement(file, track.data, track.end, CODEC_ID);
		if (codec == null || codec.end - codec.data != OPUS_CODEC_ID.length) return false;
		byte[] value = new byte[OPUS_CODEC_ID.length];
		file.seek(codec.data);
		file.readFully(value);
		return Arrays.equals(value, OPUS_CODEC_ID);
	}

	private static void writeOpusTrack(RandomAccessFile file, Element track, byte[] header) throws IOException {
		Element audio = requiredElement(file, track.data, track.end, AUDIO);
		Element bitDepth = findElement(file, audio.data, audio.end, BIT_DEPTH);
		Element codecPrivate = requiredElement(file, track.data, track.end, CODEC_PRIVATE);
		byte[] expected = reserveTrackHeaderSpace(header);
		// With the reserve above, Media3 uses shortest EBML sizes (one or two bytes).
		int originalSizeWidth = expected.length < 127 ? 1 : 2;
		if (codecPrivate.data - codecPrivate.start != 2 + originalSizeWidth
				|| codecPrivate.end - codecPrivate.data != expected.length
				|| findElement(file, track.data, track.end, CODEC_DELAY) != null
				|| findElement(file, track.data, track.end, SEEK_PRE_ROLL) != null) {
			throw new IOException("Unexpected Media3 Opus track layout");
		}
		byte[] actual = new byte[expected.length];
		file.seek(codecPrivate.data);
		file.readFully(actual);
		if (!Arrays.equals(expected, actual)) throw new IOException("Unexpected Media3 Opus codec data");
		long bitDepthLength = bitDepth != null ? bitDepth.end - bitDepth.start : 0;
		if (bitDepth != null && (bitDepthLength < 2 || bitDepthLength > 128)) {
			throw new IOException("Unexpected WebM BitDepth size");
		}
		int preSkip = (header[10] & 0xff) | (header[11] & 0xff) << 8;
		ByteBuffer replacement = ByteBuffer.allocate((int) (codecPrivate.end - codecPrivate.start));
		replacement.putShort((short) CODEC_PRIVATE);
		if (header.length < 127) replacement.put((byte) (0x80 | header.length));
		else replacement.putShort((short) (0x4000 | header.length));
		replacement.put(header);
		putNanoseconds(replacement, CODEC_DELAY, preSkip * 1_000_000_000L / 48_000);
		putNanoseconds(replacement, SEEK_PRE_ROLL, SEEK_PRE_ROLL_NS);
		int paddingLength = replacement.remaining() - 2;
		replacement.put((byte) VOID).put((byte) (0x80 | paddingLength));
		file.seek(codecPrivate.start);
		file.write(replacement.array());
		if (bitDepth != null) {
			// BitDepth is optional for Opus. Media3 1.11.1 writes the PCM encoding
			// enum as a float there, while Matroska readers interpret it as an integer.
			int length = (int) bitDepthLength;
			byte[] padding = new byte[length];
			padding[0] = (byte) VOID;
			padding[1] = (byte) (0x80 | (length - 2));
			file.seek(bitDepth.start);
			file.write(padding);
		}
	}

	private static void putNanoseconds(ByteBuffer out, int id, long value) {
		out.putShort((short) id).put((byte) 0x88).putLong(value);
	}

	private static boolean startsWith(byte[] bytes, int start, byte[] prefix) {
		if (bytes.length - start < prefix.length) return false;
		for (int i = 0; i < prefix.length; i++) {
			if (bytes[start + i] != prefix[i]) return false;
		}
		return true;
	}

	private static Element requiredElement(RandomAccessFile file, long start, long end, int id) throws IOException {
		Element element = findElement(file, start, end, id);
		if (element == null) throw new IOException("WebM output missing element " + Integer.toHexString(id));
		return element;
	}

	private static Element findElement(RandomAccessFile file, long start, long end, int id) throws IOException {
		for (long next = start; next < end; ) {
			Element element = readElement(file, next, end);
			if (element.id == id) return element;
			next = element.end;
		}
		return null;
	}

	private static Element readElement(RandomAccessFile file, long start, long end) throws IOException {
		file.seek(start);
		int first = file.readUnsignedByte();
		int width = ebmlWidth(first, 4);
		int id = first;
		for (int left = width - 1; left > 0; left--) id = id << 8 | file.readUnsignedByte();
		first = file.readUnsignedByte();
		width = ebmlWidth(first, 8);
		long size = first & (0xff >> width);
		for (int left = width - 1; left > 0; left--) size = size << 8 | file.readUnsignedByte();
		long data = file.getFilePointer();
		if (data > end) throw new IOException("Truncated WebM element header");
		if (size == (1L << (7 * width)) - 1) {
			if (id != SEGMENT) throw new IOException("Unknown WebM element size");
			size = end - data;
		}
		if (size > end - data) throw new IOException("Truncated WebM element");
		return new Element(id, start, data, data + size);
	}

	private static int ebmlWidth(int first, int maxWidth) throws IOException {
		int width = Integer.numberOfLeadingZeros(first) - 23;
		if (width > maxWidth) throw new IOException("Invalid WebM element header");
		return width;
	}

	private record Element(int id, long start, long data, long end) {}

	private WebmOpusHeaders() {}
}

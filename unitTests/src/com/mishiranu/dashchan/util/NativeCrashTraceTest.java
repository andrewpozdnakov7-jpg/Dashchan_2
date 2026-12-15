package com.mishiranu.dashchan.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;

public class NativeCrashTraceTest {
	@Test public void reportsCrashingThreadFirstAndKeepsOnlySymbolicationFields() {
		byte[] frame = concat(number(1, 0x1234), number(2, 0xfedcba), number(3, 0x654321),
				string(4, "decode_frame"), number(5, 28), string(6, "/data/local/PRIVATE_INSTALL/base.apk!libplayer.so"),
				number(7, 4096), string(8, "FEEDBEAD"));
		byte[] hidden = concat(number(1, 0xdeadbeefL), string(4, "PRIVATE_HANDLER"), string(6, "/data/local/PRIVATE.bin"));
		byte[] input = concat(number(1, 1),
				thread(82, 81, hidden), thread(81, 82, frame), number(5, 82), number(6, 81),
				data(10, concat(number(1, 11), number(3, -6), number(9, 0xfade))), number(20, 98),
				number(22, 16384), string(14, "PRIVATE_ABORT"), string(18, "PRIVATE_LOGS"));
		String report = read(input);
		assertTrue(report.contains("Architecture: arm64"));
		assertTrue(report.contains("Signal/code: 11/-6"));
		assertTrue(report.contains("Process uptime seconds: 98"));
		assertTrue(report.contains("Process page size bytes: 16384"));
		assertTrue(report.indexOf("Crashing thread (TID 81)") < report.indexOf("Main thread (TID 82)"));
		assertTrue(report.contains("#00 pc 00001234 libplayer.so [file offset 0x1000] (decode_frame+28) (BuildId: feedbead)"));
		assertTrue(report.contains("<unmapped or private module>"));
		for (String privateValue : new String[] {"PRIVATE", "deadbeef", "fedcba", "654321", "fade", "/data/"}) {
			assertFalse(report.contains(privateValue));
		}
	}

	@Test public void preservesCompleteFramesBeforeATruncatedField() {
		byte[] valid = concat(number(5, 42), number(6, 42),
				thread(42, 42, concat(number(1, 26), string(6, "/system/lib64/libc.so"))));
		String report = read(concat(valid, varint((18 << 3) | 2), varint(100), new byte[2]));
		assertTrue(report.contains("Crashing thread (TID 42)"));
		assertTrue(report.contains("0000001a libc.so"));
		assertTrue(report.contains("Native trace is partial"));
		assertTrue(read(new byte[] {0, 0, 0}).contains("no readable signal or frames"));
	}

	@Test public void dropsNamesAndArbitraryFieldsFromAnrNativeFrames() {
		String frame = NativeCrashTrace.anrFrame("  native: #00 pc 00000123  /apex/private/lib64/libc.so (epoll_pwait+8) (BuildId: abcdef01)");
		assertTrue(frame.contains("00000123 libc.so (epoll_pwait+8) (BuildId: abcdef01)"));
		assertFalse(frame.contains("/apex/"));
		String privateFrame = NativeCrashTrace.anrFrame("  native: #01 pc abcdef99 /data/user/private.txt");
		assertFalse(privateFrame.contains("abcdef99"));
		assertFalse(privateFrame.contains("private.txt"));
	}

	private static String read(byte[] bytes) {
		return NativeCrashTrace.read(new ByteArrayInputStream(bytes));
	}

	private static byte[] thread(int mapId, int innerId, byte[] frame) {
		return data(16, concat(number(1, mapId), data(2, concat(number(1, innerId), string(2, "PRIVATE_THREAD"),
				string(3, "PRIVATE_REGISTERS"), data(4, frame), string(5, "PRIVATE_MEMORY")))));
	}

	private static byte[] number(int field, long value) {
		return concat(varint(field << 3), varint(value));
	}

	private static byte[] string(int field, String value) {
		return data(field, value.getBytes(StandardCharsets.UTF_8));
	}

	private static byte[] data(int field, byte[] value) {
		return concat(varint((field << 3) | 2), varint(value.length), value);
	}

	private static byte[] varint(long value) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		while ((value & ~127L) != 0) {
			bytes.write((int) (value & 127) | 128);
			value >>>= 7;
		}
		bytes.write((int) value);
		return bytes.toByteArray();
	}

	private static byte[] concat(byte[]... parts) {
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		for (byte[] part : parts) bytes.write(part, 0, part.length);
		return bytes.toByteArray();
	}
}

package com.mishiranu.dashchan.util;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Comparator;

/** Fixed-size timeline in app-private storage. Process death leaves the mapped pages readable. */
final class CrashVideoSurfaceTrace {
	private static final int MAGIC = 0x53565431; // SVT1
	private static final int HEADER_BYTES = 4;
	private static final int SLOT_BYTES = 32;
	private static final int CAPACITY = 64;
	private static final int FILE_BYTES = HEADER_BYTES + CAPACITY * SLOT_BYTES;
	private static final CrashReports.VideoSurfaceEvent[] EVENTS = CrashReports.VideoSurfaceEvent.values();

	private final ByteBuffer buffer;
	private int sequence;

	CrashVideoSurfaceTrace(File file) throws IOException {
		try (RandomAccessFile opened = new RandomAccessFile(file, "rw")) {
			opened.setLength(0);
			buffer = opened.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, FILE_BYTES);
			buffer.putInt(0, MAGIC);
		}
	}

	synchronized void record(long elapsed, CrashReports.VideoSurfaceEvent event, int player, long generation, int detail) {
		int next = ++sequence;
		int offset = HEADER_BYTES + ((next - 1) % CAPACITY) * SLOT_BYTES;
		// Invalidate the slot first. Commit its sequence only after writing the entire event.
		buffer.putInt(offset, 0);
		buffer.putInt(offset + 4, event.ordinal());
		buffer.putLong(offset + 8, elapsed);
		buffer.putInt(offset + 16, player);
		buffer.putInt(offset + 20, detail);
		buffer.putLong(offset + 24, generation);
		buffer.putInt(offset, next);
	}

	static void append(StringBuilder report, File file) throws IOException {
		if (!file.isFile()) return;
		try (RandomAccessFile opened = new RandomAccessFile(file, "r")) {
			if (opened.length() != FILE_BYTES || opened.readInt() != MAGIC) return;
			ArrayList<Entry> entries = new ArrayList<>();
			for (int i = 0; i < CAPACITY; i++) {
				int sequence = opened.readInt();
				int code = opened.readInt();
				long elapsed = opened.readLong();
				int player = opened.readInt();
				int detail = opened.readInt();
				long generation = opened.readLong();
				if (sequence > 0 && code >= 0 && code < EVENTS.length && elapsed >= 0 && player > 0 && generation >= 0) {
					entries.add(new Entry(sequence, EVENTS[code], elapsed, player, generation, detail));
				}
			}
			if (entries.isEmpty()) return;
			entries.sort(Comparator.comparingInt(Entry::sequence));
			report.append("\nVideo surface events (elapsed ms since boot):\n");
			for (Entry entry : entries) {
				report.append(entry.elapsed).append(' ').append(entry.event).append(" player=").append(entry.player)
						.append(" generation=").append(entry.generation);
				switch (entry.event) {
					case DECODER_OPEN -> report.append(" hardware_requested=").append((entry.detail & 1) != 0)
							.append(" foreground=").append((entry.detail & 2) != 0);
					case OUTPUT_APPLIED -> report.append(" decoder_reset=").append(entry.detail != 0);
					case TEXTURE_DESTROY_RESULT -> report.append(" retained=").append(entry.detail != 0);
					default -> { }
				}
				report.append('\n');
			}
		}
	}

	private record Entry(int sequence, CrashReports.VideoSurfaceEvent event, long elapsed, int player, long generation, int detail) {}
}

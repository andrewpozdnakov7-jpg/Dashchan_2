package com.mishiranu.dashchan.util;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.MappedByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Comparator;

/** Fixed-size timeline in app-private storage. Process death leaves the mapped pages readable. */
final class CrashEventJournal {
	private static final int LEGACY_MAGIC = 0x53565431; // SVT1
	private static final int MAGIC = 0x434a4e31; // CJN1
	private static final int HEADER_BYTES = 4;
	private static final int SLOT_BYTES = 32;
	private static final int CAPACITY = 64;
	private static final int VIDEO_BYTES = HEADER_BYTES + CAPACITY * SLOT_BYTES;
	private static final int FILE_BYTES = VIDEO_BYTES + CAPACITY * SLOT_BYTES;
	private static final CrashReports.VideoSurfaceEvent[] VIDEO_EVENTS = CrashReports.VideoSurfaceEvent.values();
	private static final CrashReports.Event[] APP_EVENTS = CrashReports.Event.values();

	private final MappedByteBuffer buffer;
	private int videoSequence, appSequence;

	CrashEventJournal(File file) throws IOException {
		try (RandomAccessFile opened = new RandomAccessFile(file, "rw")) {
			opened.setLength(0);
			opened.setLength(FILE_BYTES);
			buffer = opened.getChannel().map(FileChannel.MapMode.READ_WRITE, 0, FILE_BYTES).load();
			buffer.putInt(0, MAGIC);
		}
	}

	synchronized void recordVideo(long elapsed, CrashReports.VideoSurfaceEvent event, int player, long value, int detail) {
		record(HEADER_BYTES, ++videoSequence, elapsed, event.ordinal(), player, value, detail);
	}

	synchronized void recordApp(long elapsed, CrashReports.Event event, int detail) {
		record(VIDEO_BYTES, ++appSequence, elapsed, event.ordinal(), 0, 0, detail);
	}

	private void record(int section, int next, long elapsed, int code, int player, long value, int detail) {
		int offset = section + ((next - 1) % CAPACITY) * SLOT_BYTES;
		// Invalidate the slot first. Commit its sequence only after writing the entire event.
		buffer.putInt(offset, 0);
		buffer.putInt(offset + 4, code);
		buffer.putLong(offset + 8, elapsed);
		buffer.putInt(offset + 16, player);
		buffer.putInt(offset + 20, detail);
		buffer.putLong(offset + 24, value);
		buffer.putInt(offset, next);
	}

	static void append(StringBuilder report, File file) throws IOException {
		if (!file.isFile()) return;
		try (RandomAccessFile opened = new RandomAccessFile(file, "r")) {
			long bytes = opened.length();
			if (bytes != VIDEO_BYTES && bytes != FILE_BYTES) return;
			int magic = opened.readInt();
			if (bytes == FILE_BYTES && magic == MAGIC) {
				appendVideo(report, read(opened, VIDEO_EVENTS.length, true));
				appendApp(report, read(opened, APP_EVENTS.length, false));
			} else if (bytes == VIDEO_BYTES && magic == LEGACY_MAGIC) {
				appendVideo(report, read(opened, VIDEO_EVENTS.length, true));
			}
		}
	}

	private static ArrayList<Entry> read(RandomAccessFile opened, int events, boolean video) throws IOException {
		ArrayList<Entry> entries = new ArrayList<>();
		for (int i = 0; i < CAPACITY; i++) {
			int sequence = opened.readInt();
			int code = opened.readInt();
			long elapsed = opened.readLong();
			int player = opened.readInt();
			int detail = opened.readInt();
			long value = opened.readLong();
			if (sequence > 0 && code >= 0 && code < events && elapsed >= 0 && (video ? player > 0 : player == 0)) {
				entries.add(new Entry(sequence, code, elapsed, player, value, detail));
			}
		}
		entries.sort(Comparator.comparingInt(Entry::sequence));
		return entries;
	}

	private static void appendApp(StringBuilder report, ArrayList<Entry> entries) {
		if (entries.isEmpty()) return;
		report.append("\nApp events (elapsed ms since boot):\n");
		for (Entry entry : entries) {
			CrashReports.Event event = APP_EVENTS[entry.code];
			report.append(entry.elapsed).append(' ').append(event);
			if (event == CrashReports.Event.MEMORY_TRIM) report.append(" level=").append(entry.detail);
			report.append('\n');
		}
	}

	private static void appendVideo(StringBuilder report, ArrayList<Entry> entries) {
		if (entries.isEmpty()) return;
		report.append("\nVideo surface events (elapsed ms since boot):\n");
		for (Entry entry : entries) {
			CrashReports.VideoSurfaceEvent event = VIDEO_EVENTS[entry.code];
			report.append(entry.elapsed).append(' ').append(event).append(" player=").append(entry.player);
			switch (event) {
				case SEEK_REQUEST, SEEK_REWIND_BEGIN, SEEK_REWIND_RESULT, SEEK_RESULT ->
						report.append(" position_ms=").append(entry.value);
				default -> report.append(" generation=").append(entry.value);
			}
			switch (event) {
				case DECODER_OPEN -> report.append(" hardware_requested=").append((entry.detail & 1) != 0)
						.append(" foreground=").append((entry.detail & 2) != 0)
						.append(" fresh_surface_fix=").append((entry.detail & 4) != 0);
				case OUTPUT_APPLIED -> report.append(" decoder_reset=").append(entry.detail != 0);
				case TEXTURE_DESTROY_RESULT -> report.append(" retained=").append(entry.detail != 0);
				case TRANSFERRED -> {
					if (entry.detail > 0) report.append(" origin=").append(entry.detail == 1 ? "prepared" : "window_transfer");
				}
				case OUTPUT_BACKEND, BACKEND_FALLBACK -> report.append(" backend=").append(switch (entry.detail) {
					case 1 -> "software";
					case 2 -> "mediacodec";
					default -> "unavailable";
				});
				case SEEK_REQUEST -> report.append(" has_video=").append((entry.detail & 1) != 0)
						.append(" has_audio=").append((entry.detail & 2) != 0);
				case SEEK_REWIND_RESULT, SEEK_RESULT -> report.append(" result=").append(entry.detail);
				default -> { }
			}
			report.append('\n');
		}
	}

	private record Entry(int sequence, int code, long elapsed, int player, long value, int detail) {}
}

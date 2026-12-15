package com.mishiranu.dashchan.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.mishiranu.dashchan.util.CrashReports.Event;
import com.mishiranu.dashchan.util.CrashReports.VideoSurfaceEvent;
import java.io.File;
import java.io.RandomAccessFile;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class CrashEventJournalTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();

	@Test public void retainsLatestEventsInChronologicalOrderAfterWraparound() throws Exception {
		File file = folder.newFile();
		CrashEventJournal trace = new CrashEventJournal(file);
		for (int i = 1; i <= 70; i++) trace.recordVideo(i, VideoSurfaceEvent.OUTPUT_REQUESTED, 1, i, 0);
		trace.recordVideo(71, VideoSurfaceEvent.OUTPUT_APPLIED, 1, 70, 1);
		StringBuilder report = new StringBuilder();
		CrashEventJournal.append(report, file);
		String text = report.toString();
		assertFalse(text.contains("\n7 OUTPUT_REQUESTED"));
		int first = text.indexOf("\n8 OUTPUT_REQUESTED player=1 generation=8");
		int last = text.indexOf("\n71 OUTPUT_APPLIED player=1 generation=70 decoder_reset=true");
		assertTrue(first >= 0);
		assertTrue(last > first);
	}

	@Test public void busyVideoPlaybackDoesNotEvictAppBreadcrumbs() throws Exception {
		File file = folder.newFile();
		CrashEventJournal trace = new CrashEventJournal(file);
		trace.recordApp(1, Event.POSTING_OPEN, 0);
		trace.recordApp(2, Event.MEMORY_TRIM, 20);
		for (int i = 3; i <= 105; i++) trace.recordVideo(i, VideoSurfaceEvent.SEEK_REQUEST, 1, 0, 3);
		StringBuilder report = new StringBuilder();
		CrashEventJournal.append(report, file);
		assertTrue(report.toString().contains("\n105 SEEK_REQUEST player=1 position_ms=0 has_video=true has_audio=true"));
		assertTrue(report.toString().contains("\n1 POSTING_OPEN\n2 MEMORY_TRIM level=20"));
	}

	@Test public void readsVideoTimelineFromThePreviousFormat() throws Exception {
		File file = folder.newFile();
		try (RandomAccessFile opened = new RandomAccessFile(file, "rw")) {
			opened.setLength(4 + 64 * 32);
			opened.writeInt(0x53565431); // SVT1
			opened.writeInt(1);
			opened.writeInt(VideoSurfaceEvent.TRANSFERRED.ordinal());
			opened.writeLong(99);
			opened.writeInt(3);
			opened.writeInt(0);
			opened.writeLong(2);
		}
		StringBuilder report = new StringBuilder();
		CrashEventJournal.append(report, file);
		assertTrue(report.toString().contains("\n99 TRANSFERRED player=3 generation=2\n"));
	}

	@Test public void ignoresAnEventInterruptedBeforeItsSequenceWasCommitted() throws Exception {
		File file = folder.newFile();
		CrashEventJournal trace = new CrashEventJournal(file);
		trace.recordVideo(100, VideoSurfaceEvent.TEXTURE_RELEASE_BEGIN, 2, 1, 0);
		trace.recordVideo(101, VideoSurfaceEvent.TEXTURE_RELEASED, 2, 1, 0);
		try (RandomAccessFile reopened = new RandomAccessFile(file, "rw")) {
			reopened.seek(4 + 32); // Header plus the first slot.
			reopened.writeInt(0);
		}
		StringBuilder report = new StringBuilder();
		CrashEventJournal.append(report, file);
		assertTrue(report.toString().contains("TEXTURE_RELEASE_BEGIN"));
		assertFalse(report.toString().contains("TEXTURE_RELEASED"));
	}
}

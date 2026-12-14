package com.mishiranu.dashchan.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.mishiranu.dashchan.util.CrashReports.VideoSurfaceEvent;
import java.io.File;
import java.io.RandomAccessFile;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class CrashVideoSurfaceTraceTest {
	@Rule public TemporaryFolder folder = new TemporaryFolder();

	@Test public void retainsLatestEventsInChronologicalOrderAfterWraparound() throws Exception {
		File file = folder.newFile();
		CrashVideoSurfaceTrace trace = new CrashVideoSurfaceTrace(file);
		for (int i = 1; i <= 70; i++) trace.record(i, VideoSurfaceEvent.OUTPUT_REQUESTED, 1, i, 0);
		trace.record(71, VideoSurfaceEvent.OUTPUT_APPLIED, 1, 70, 1);
		StringBuilder report = new StringBuilder();
		CrashVideoSurfaceTrace.append(report, file);
		String text = report.toString();
		assertFalse(text.contains("\n7 OUTPUT_REQUESTED"));
		int first = text.indexOf("\n8 OUTPUT_REQUESTED player=1 generation=8");
		int last = text.indexOf("\n71 OUTPUT_APPLIED player=1 generation=70 decoder_reset=true");
		assertTrue(first >= 0);
		assertTrue(last > first);
	}

	@Test public void ignoresAnEventInterruptedBeforeItsSequenceWasCommitted() throws Exception {
		File file = folder.newFile();
		CrashVideoSurfaceTrace trace = new CrashVideoSurfaceTrace(file);
		trace.record(100, VideoSurfaceEvent.TEXTURE_RELEASE_BEGIN, 2, 1, 0);
		trace.record(101, VideoSurfaceEvent.TEXTURE_RELEASED, 2, 1, 0);
		try (RandomAccessFile reopened = new RandomAccessFile(file, "rw")) {
			reopened.seek(4 + 32); // Header plus the first slot.
			reopened.writeInt(0);
		}
		StringBuilder report = new StringBuilder();
		CrashVideoSurfaceTrace.append(report, file);
		assertTrue(report.toString().contains("TEXTURE_RELEASE_BEGIN"));
		assertFalse(report.toString().contains("TEXTURE_RELEASED"));
	}
}

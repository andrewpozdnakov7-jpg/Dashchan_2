package com.mishiranu.dashchan.ui.posting;

import static org.junit.Assert.*;
import org.junit.Test;

public class VideoOptionTextTest {
	@Test public void useFileFormatAndSkipUnknownFields() {
		assertEquals("WebM", VideoOptionText.format("clip.WeBm", "video/mp4"));
		assertEquals("MKV", VideoOptionText.format("unnamed", "video/x-matroska"));
		assertNull(VideoOptionText.format("id", null));
		assertEquals("MP4 · 00:24", VideoOptionText.join("MP4", null, "", VideoOptionText.duration(24_000_000)));
		assertEquals("", VideoOptionText.join(null, ""));
		assertEquals("1:01:03", VideoOptionText.duration(3_663_000_000L));
		assertNull(VideoOptionText.duration(0));
		assertNull(VideoOptionText.codec("unknown"));
		assertEquals("H.264", VideoOptionText.codec("video/avc"));
		assertEquals("1080 × 1920", VideoOptionText.dimensions(1920, 1080, 270));
		assertEquals("1920 × 1080", VideoOptionText.dimensions(1920, 1080, 180));
		assertNull(VideoOptionText.dimensions(0, 1080, 0));
	}

	@Test public void sizeDeltaUsesBytesAndNeverPromisesSavings() {
		assertEquals("−33%", VideoOptionText.change(1_800_000, 1_200_000));
		assertEquals("+50%", VideoOptionText.change(1_200_000, 1_800_000));
		assertNull(VideoOptionText.change(-1, 200));
		assertNull(VideoOptionText.change(0, 200));
		assertNull(VideoOptionText.change(200, 0));
		assertNull(VideoOptionText.change(200, 200));
		assertNull(VideoOptionText.change(1000, 999));
	}

	@Test public void reusedOriginalNeverClaimsAnOutput() {
		VideoSizeSummary original = new VideoSizeSummary(25, 25, 25, false, false, true, "same", "out.webm");
		assertNull(original.resultHash);
		assertNull(original.resultName);
		VideoSizeSummary output = new VideoSizeSummary(20, 25, 20, true, false, true, "new", "out.webm");
		assertEquals("out.webm", output.resultName);
		assertEquals("new", output.resultHash);
	}
}

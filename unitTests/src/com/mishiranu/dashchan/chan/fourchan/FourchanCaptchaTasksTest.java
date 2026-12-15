package com.mishiranu.dashchan.chan.fourchan;

import org.junit.Test;
import static org.junit.Assert.*;

public class FourchanCaptchaTasksTest {
	@Test public void extractsInlineInstructionImage() {
		String html = "<img src=\"data:image/png;base64,AAAA//==\" style=\"float:right;margin:10px 0 0 10px\">"
				+ "Use the scroll bar below to find the image that contains the object on the right, then click Next.";
		assertEquals("AAAA//==", FourchanCaptchaTasks.inlineImageBase64(html));
	}

	@Test public void textOnlyTaskHasNoInstructionImage() {
		assertNull(FourchanCaptchaTasks.inlineImageBase64(
				"Use the scroll bar below to find the image that is not like the others, then click Next."));
		assertNull(FourchanCaptchaTasks.inlineImageBase64(null));
		assertNull(FourchanCaptchaTasks.inlineImageBase64("<img src=\"https://example.invalid/x.png\">"));
	}

	@Test public void plainTextDropsInstructionImageAndKeepsInlineMarkup() {
		String withImage = "<img src=\"data:image/png;base64,AAAA\" style=\"float:right\">"
				+ "Use the scroll bar below to find the image that contains the object on the right, then click Next.";
		assertEquals("Use the scroll bar below to find the image that contains the object on the right, then click Next.",
				FourchanCaptchaTasks.plainText(withImage));
		assertEquals("Use the scroll bar below to find the image that is not like the others, then click Next.",
				FourchanCaptchaTasks.plainText("Use the scroll bar below to find the image that is "
						+ "<b>not like the others</b>, then click Next."));
		assertEquals("a & b < c", FourchanCaptchaTasks.plainText("a &amp; b &lt; c"));
		assertEquals("", FourchanCaptchaTasks.plainText(null));
	}

	@Test public void wideStripsUseOneColumn() {
		assertEquals(3, FourchanCaptchaTasks.columns(80, 80));
		assertEquals(1, FourchanCaptchaTasks.columns(300, 80));
		assertEquals(3, FourchanCaptchaTasks.columns(80, 300));
		assertEquals(3, FourchanCaptchaTasks.columns(0, 0));
	}
}

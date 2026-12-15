package com.mishiranu.dashchan.ui.posting;

import static org.junit.Assert.*;
import org.junit.Test;

public class ReplyReceiptTest {
	@Test public void onlyPositiveIntReplies() {
		for (String id : new String[] {null, "", "-1", "0", "012", "1.2", "42", " 52", "2147483648",
				"99999999999999999999"}) assertFalse(ReplyReceipt.isReply(id, "42"));
		// Soyjak new-thread posts have no existing thread number.
		assertTrue(ReplyReceipt.isReply("43", null));
		assertTrue(ReplyReceipt.isReply("2147483647", "42"));
	}

	@Test public void htmlRequiresOneExplicitReceiptForThisThread() {
		String receipt = "<!-- thread:42,no:43 -->";
		assertEquals("43", ReplyReceipt.htmlReply(receipt, "42"));
		assertNull(ReplyReceipt.htmlReply(receipt, "52"));
		assertNull(ReplyReceipt.htmlReply(receipt + receipt, "42"));
		assertNull(ReplyReceipt.htmlReply("thread:42,no:43", "42"));
		assertNull(ReplyReceipt.htmlReply("<!-- thread:42,no:42 -->", "42"));
	}

	@Test public void suppliedLinkMustMatchForumBoardThreadAndPost() {
		assertTrue(ReplyReceipt.matchesLink(true, "/soy/thread/42.html#43", "soy", "42", "43"));
		assertTrue(ReplyReceipt.matchesLink(true, "https://soyjak.st/soy/res/42.html#p43", "soy", "42", "43"));
		assertTrue(ReplyReceipt.matchesLink(false, "/g/thread/42/title#p43", "g", "42", "43"));
		for (String url : new String[] {"https://example.org/soy/thread/42.html#43",
				"http://soyjak.st/soy/thread/42.html", "/other/thread/42.html", "/soy/thread/142.html",
				"/soy/thread/42.html#44", "//example.org/soy/thread/42.html", "/soy/thread/42.html#%zz"}) {
			assertFalse(url, ReplyReceipt.matchesLink(true, url, "soy", "42", "43"));
		}
	}
}

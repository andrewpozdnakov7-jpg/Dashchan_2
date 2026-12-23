package com.mishiranu.dashchan.chan.fourchan;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class FourchanReadResetTest {
	@Test public void preserveOtherSessionFieldsAndSimilarNames() {
		assertEquals("auth=a=b; other=ok; cf_clearance_hint=1", FourchanBrowserSession.withoutAccessCookie(
				"auth=a=b; cf_clearance=test; other=ok; cf_clearance_hint=1; cf_clearance=again"));
		assertEquals("", FourchanBrowserSession.withoutAccessCookie("cf_clearance=test"));
		assertEquals("", FourchanBrowserSession.withoutAccessCookie(""));
	}
}

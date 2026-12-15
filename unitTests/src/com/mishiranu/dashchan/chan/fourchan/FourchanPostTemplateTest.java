package com.mishiranu.dashchan.chan.fourchan;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class FourchanPostTemplateTest {
	@Test public void substitutesOnceWithoutRetouchingUserText() {
		Map<String, String> values = new HashMap<>();
		values.put("__COMMENT__", "\"hello __NAME__ and __SPOILER__\"");
		values.put("__NAME__", "\"Anonymous\"");
		values.put("__SPOILER__", "false");
		String result = FourchanPostTemplate.substitute(
				"var c=__COMMENT__;var n=__NAME__;var s=__SPOILER__;", values);
		assertEquals("var c=\"hello __NAME__ and __SPOILER__\";var n=\"Anonymous\";var s=false;", result);
	}

	@Test public void keepsQuotesBackslashesAndDollarSigns() {
		Map<String, String> values = new HashMap<>();
		values.put("__COMMENT__", "\"a\\\"b\\\\c $1 $ __OTHER__\"");
		String result = FourchanPostTemplate.substitute("x=__COMMENT__;", values);
		assertEquals("x=\"a\\\"b\\\\c $1 $ __OTHER__\";", result);
	}

	@Test public void leavesUnknownPlaceholdersUntouched() {
		Map<String, String> values = new HashMap<>();
		values.put("__KNOWN__", "1");
		assertEquals("1 __MISSING__", FourchanPostTemplate.substitute(
				"__KNOWN__ __MISSING__", values));
		assertEquals("", FourchanPostTemplate.substitute(null, values));
	}

	@Test public void replacesEveryOccurrence() {
		Map<String, String> values = new HashMap<>();
		values.put("__NAME__", "\"n\"");
		assertEquals("a \"n\" b \"n\"", FourchanPostTemplate.substitute(
				"a __NAME__ b __NAME__", values));
	}
}

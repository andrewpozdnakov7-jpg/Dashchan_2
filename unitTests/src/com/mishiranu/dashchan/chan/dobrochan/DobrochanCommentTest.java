package com.mishiranu.dashchan.chan.dobrochan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.jsoup.Jsoup;
import org.junit.Test;

public class DobrochanCommentTest {
	@Test public void turnsEditorPairsIntoWakabaSuffixes() {
		assertEquals("До текст^H^H^H^H^H после", DobrochanComment.forSite("До ^Hтекст^H после"));
		assertEquals("а😀^H^H", DobrochanComment.forSite("^Hа😀^H"));
		assertEquals("а^Hб^H", DobrochanComment.forSite("^Hа^H^Hб^H"));
		assertEquals("а^H\nб^H", DobrochanComment.forSite("^Hа^H\n^Hб^H"));
	}

	@Test public void keepsNativeSuffixesUnmatchedMarkersAndCode() {
		assertNull(DobrochanComment.forSite(null));
		assertEquals("тест^H^H^H^H", DobrochanComment.forSite("тест^H^H^H^H"));
		assertEquals("^H тест", DobrochanComment.forSite("^H тест"));
		assertEquals("`^Hпример^H`", DobrochanComment.forSite("`^Hпример^H`"));
	}

	@Test public void rendersTheLiteralSuffixFromTheThreadApi() {
		String before = "<div class=\"message\"><a href=\"/mad/res/71.xhtml#i78\">&gt;&gt;78</a><br>"
				+ "<span class=\"spoiler\">спойлер</span><br><br>";
		var message = Jsoup.parseBodyFragment(
				DobrochanComment.renderHtmlStrikes(before + "12345^H^H^H^H^H<br></div>")).body();
		assertEquals("12345", message.select("del").text());
		assertEquals("/mad/res/71.xhtml#i78", message.select("a").attr("href"));
		assertEquals("спойлер", message.select(".spoiler").text());
	}

	@Test public void preservesLinksCodeAndAlreadyRenderedStrikes() {
		String html = "<a href=\"https://example.org/a^H\">x^H</a>"
				+ "<code>^H пример x^H</code><del>y^H</del>";
		assertEquals(html, DobrochanComment.renderHtmlStrikes(html));
	}

	@Test public void rendersNativeSuffixesInPlainBoardResponses() {
		assertEquals("x <del>&lt;😀</del>\n^H пример",
				DobrochanComment.escapeRawWithStrikes("x <😀^H^H\n^H пример", s -> s.replace("<", "&lt;")));
		assertEquals("`x^H` https://example.org/a^H", DobrochanComment.escapeRawWithStrikes(
				"`x^H` https://example.org/a^H", s -> s));
	}
}

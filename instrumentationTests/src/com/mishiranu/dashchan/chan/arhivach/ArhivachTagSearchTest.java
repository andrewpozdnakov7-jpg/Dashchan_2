package com.mishiranu.dashchan.chan.arhivach;

import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import chan.content.Chan;
import chan.content.InvalidResponseException;
import chan.text.ParseException;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Legacy-format fixtures, with no live requests. */
@RunWith(AndroidJUnit4.class)
public class ArhivachTagSearchTest {
	@Test public void preservesAllDistinctChoicesAndTheirOrder() throws Exception {
		var tags = ArhivachChanPerformer.parseTagSuggestions(
				"({\"tags\":[{\"id\":12,\"title\":\"/b/\"},{\"id\":13,\"title\":\"/biz/\"},"
						+ "{\"id\":12,\"title\":\"Duplicate\"}]});");
		assertEquals(List.of(new ArhivachChanPerformer.Tag("12", "/b/"),
				new ArhivachChanPerformer.Tag("13", "/biz/")), tags.suggestions().stream()
				.map(ArhivachChanPerformer.TagSuggestion::tag).collect(java.util.stream.Collectors.toList()));
		assertTrue(ArhivachChanPerformer.parseTagSuggestions("{\"tags\":[]}").suggestions().isEmpty());
		assertTrue(ArhivachChanPerformer.parseTagSuggestions("slooop_tags({\"limit\":1,\"tags\":[{\"id\":12,\"title\":\"/b/\"}]});").hasMore());
	}

	@Test public void technicalFalseHintIsOmittedButZeroCountAndRealLabelsRemain() throws Exception {
		var tags = ArhivachChanPerformer.parseTagSuggestions("{\"tags\":["
				+ "{\"id\":1,\"title\":\"false\",\"hint\":false,\"count\":0},"
				+ "{\"id\":2,\"title\":\"name\",\"hint\":\" false \"},"
				+ "{\"id\":3,\"title\":\"name\",\"hint\":null},"
				+ "{\"id\":4,\"title\":\"name\"},"
				+ "{\"id\":5,\"title\":\"name\",\"hint\":\"false positive\"},"
				+ "{\"id\":6,\"title\":\"name\",\"hint\":\" \"}]}").suggestions();
		assertEquals("false", tags.get(0).tag().title());
		assertEquals("0", tags.get(0).count());
		for (int i = 0; i < 4; i++) assertEquals("", tags.get(i).hint());
		assertEquals("false positive", tags.get(4).hint());
		assertEquals("", tags.get(5).hint());
	}

	@Test public void taggedPageDoesNotChangeTheOrdinaryBoardUri() {
		ArhivachChanLocator locator = (ArhivachChanLocator) Chan.get("arhivach").locator;
		var query = ArhivachQuery.DEFAULT.withTags(List.of(new ArhivachChanPerformer.Tag("62", "/a/"),
				new ArhivachChanPerformer.Tag("4", "2ch")));
		var uri = locator.createFilteredBoardUri(2, query);
		assertEquals("/index/50/", uri.getPath());
		assertEquals("62,4", uri.getQueryParameter("tags"));
		assertEquals(locator.createBoardUri(null, 0), locator.createFilteredBoardUri(0, ArhivachQuery.DEFAULT));
		assertEquals("/index/viewed/weekly/", locator.createFilteredBoardUri(0, query.withSort(ArhivachQuery.Sort.VIEWS)
				.withPeriod(ArhivachQuery.Period.WEEK, null, null)).getPath());
		assertEquals("/index/viewed/weekly/25/", locator.createFilteredBoardUri(1, query.withSort(ArhivachQuery.Sort.VIEWS)
				.withPeriod(ArhivachQuery.Period.WEEK, null, null)).getPath());
		assertEquals("/index/bydate/1.1.2026-2.12.2026/", locator.createFilteredBoardUri(0,
				query.withPeriod(ArhivachQuery.Period.CUSTOM, "2026-01-01", "2026-12-02")).getPath());
		assertEquals(query, ArhivachQuery.fromBundle(query.toBundle()));
	}

	@Test(expected = InvalidResponseException.class)
	public void rejectsHtmlAndOtherNonTagResponses() throws Exception {
		ArhivachChanPerformer.parseTagSuggestions("<html>Unavailable</html>");
	}

	@Test public void paginationAndActiveFiltersAreParsedIndependently() throws Exception {
		var parser = new ArhivachThreadsParser(Chan.get("arhivach").performer, false);
		String html = "<div id=\"sort_group\"><a href=\"/index/bydate/weekly/\" class=\"btn active\">Date</a></div>"
				+ "<div id=\"filter_date_group\"><a href=\"/index/faved/alltime/\" class=\"btn active\">All</a></div>"
				+ "<div class=\"pagination pagination-centered\"><ul><li><a href=\"/index/0/\">1</a></li>"
				+ "<li><a href=\"/index/50/\">3</a></li></ul></div>";
		parser.convertThreads(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
		assertEquals(3, parser.getPagesCount());
		assertTrue(parser.matchesQuery(ArhivachQuery.DEFAULT));
		assertFalse(parser.matchesQuery(ArhivachQuery.DEFAULT.withSort(ArhivachQuery.Sort.VIEWS)));
		assertFalse(parser.matchesQuery(ArhivachQuery.DEFAULT.withPeriod(ArhivachQuery.Period.WEEK, null, null)));
	}

	private static ArhivachThreadsParser parseFiltered(String html, ArhivachQuery query) throws Exception {
		var parser = new ArhivachThreadsParser(Chan.get("arhivach").performer, false);
		parser.convertFilteredThreads(new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)), query);
		return parser;
	}

	@Test public void validEmptyListingDiffersFromUnexpectedHtml() throws Exception {
		String empty = "<div class=\"thread_list\"><div class=\"alert\">Ничего не найдено.</div></div>";
		assertTrue(parseFiltered(empty, ArhivachQuery.DEFAULT).isRecognizedListing());
		try { parseFiltered("<html><title>Unavailable</title></html>", ArhivachQuery.DEFAULT); fail(); }
		catch (ParseException expected) {}
	}

	@Test public void verifiesCountersTagsAndSortInFilteredListing() throws Exception {
		String listing = "<table><tr id=\"thread_row_25\"><td><span class=\"thread_posts_count\">5</span></td></tr></table>";
		assertTrue(parseFiltered(listing, ArhivachQuery.DEFAULT).isRecognizedListing());
		for (String counter : List.of("", "invalid")) {
			try { parseFiltered(listing.replace(">5<", ">" + counter + "<"), ArhivachQuery.DEFAULT); fail(); }
			catch (ParseException expected) {}
		}
		String selected = "<input id=\"sel1\" value=\"62:/a/ - Anime;4:2ch\">";
		var query = ArhivachQuery.DEFAULT.withTags(List.of(new ArhivachChanPerformer.Tag("62", "/a/"),
				new ArhivachChanPerformer.Tag("4", "2ch")));
		assertTrue(parseFiltered(selected + listing, query).matchesQuery(query));
		try { parseFiltered(selected + listing, ArhivachQuery.DEFAULT); fail(); }
		catch (ParseException expected) {}
		String sort = "<div id=\"sort_group\"><a href=\"/index/bydate/weekly/\" class=\"btn active\">Date</a></div>";
		try { parseFiltered(sort + listing, query.withSort(ArhivachQuery.Sort.VIEWS)); fail(); }
		catch (ParseException expected) {}
		String period = "<div id=\"filter_date_group\"><a id=\"daterange\" href=\"#\" class=\"btn active\">1.1.2026 - 2.12.2026</a></div>";
		assertTrue(parseFiltered(period + listing, ArhivachQuery.DEFAULT.withPeriod(ArhivachQuery.Period.CUSTOM,
				"2026-01-01", "2026-12-02")).isRecognizedListing());
		try { parseFiltered(period + listing, ArhivachQuery.DEFAULT.withPeriod(ArhivachQuery.Period.CUSTOM,
				"2026-12-01", "2026-12-02")); fail(); }
		catch (ParseException expected) {}
	}
}

package com.mishiranu.dashchan.chan.dobrochan;

import static org.junit.Assert.assertEquals;

import chan.text.ParseException;
import org.junit.Test;

public class DobrochanBoardsParserTest {
	@Test
	public void keepsSectionsAndRemovesCountersAndDuplicates() throws Exception {
		String html = """
				<label class='section-header'>Общее</label>
				<a href="/mad/index.xhtml"><!-- /mad/ — --> Эксперименты <span class="board-count">[123]</span></a>
				<a href="/settings">Настройки</a>
				<label class="section-header">Новая секция</label>
				<a href="/mad/index.xhtml">Повтор</a>
				<a href="/news/index.xhtml">/news/ — Новости &amp; объявления</a>
				""";
		var result = new DobrochanBoardsParser().convert(html);
		assertEquals(2, result.size());
		assertEquals("Общее", result.get(0).getTitle());
		assertEquals("mad", result.get(0).getBoards()[0].getBoardName());
		assertEquals("Эксперименты", result.get(0).getBoards()[0].getTitle());
		assertEquals("Новая секция", result.get(1).getTitle());
		assertEquals(1, result.get(1).getBoards().length);
		assertEquals("Новости & объявления", result.get(1).getBoards()[0].getTitle());
	}

	@Test(expected = ParseException.class)
	public void invalidNavigationIsNotReportedAsAnEmptyForum() throws Exception {
		new DobrochanBoardsParser().convert("<title>Unavailable</title>");
	}
}

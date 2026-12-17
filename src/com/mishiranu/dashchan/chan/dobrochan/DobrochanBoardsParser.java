package com.mishiranu.dashchan.chan.dobrochan;

import chan.content.model.Board;
import chan.content.model.BoardCategory;
import chan.text.ParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** Reads the public Hanabira navigation frame, including site-defined sections. */
final class DobrochanBoardsParser {
	private static final Pattern BOARD = Pattern.compile("^/([a-zA-Z0-9_]+)/index\\.xhtml$");

	ArrayList<BoardCategory> convert(String html) throws ParseException {
		var sections = new LinkedHashMap<String, ArrayList<Board>>();
		var seen = new HashSet<String>();
		String section = "";
		for (Element element : Jsoup.parse(html).select("label.section-header, a[href]")) {
			if (element.normalName().equals("label")) {
				section = element.text().trim();
				continue;
			}
			var address = BOARD.matcher(element.attr("href"));
			if (!address.matches() || !seen.add(address.group(1))) continue;
			String name = address.group(1);
			Element label = element.clone();
			label.select(".board-count").remove();
			String title = label.text().replaceFirst("^/" + name + "/\\s*[-–—]?\\s*", "").trim();
			sections.computeIfAbsent(section, key -> new ArrayList<>())
					.add(new Board(name, title.isEmpty() ? null : title));
		}
		ArrayList<BoardCategory> result = new ArrayList<>();
		for (var group : sections.entrySet()) {
			result.add(new BoardCategory(group.getKey().isEmpty() ? null : group.getKey(), group.getValue()));
		}
		if (result.isEmpty()) throw new ParseException();
		return result;
	}
}

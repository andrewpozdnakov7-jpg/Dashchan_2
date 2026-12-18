package com.mishiranu.dashchan.chan.dobrochan;

import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Entities;

final class DobrochanComment {
	static final String STRIKE_MARK = "^H";
	private static final String SITE_STRIKE_MARK = "~~";
	private static final String NATIVE_PAIR = "~~[^`\\r\\n]+?~~";
	private static final String INLINE_CODE = "`[^`\r\n]*`";
	private static final String RAW_SKIP = INLINE_CODE + "|https?://\\S+";
	// Preserve literal code, existing native markup and native ^H runs in older drafts.
	private static final Pattern EDITOR_STRIKE = Pattern.compile(INLINE_CODE + "|" + NATIVE_PAIR
			+ "|(?:(?<!\\^H)|\\G)\\^H(?!\\^H)([^`\\r\\n]+?)\\^H");
	private static final Pattern LEGACY_STRIKE = Pattern.compile(RAW_SKIP + "|(?:\\^H)+");
	private static final Pattern RAW_STRIKE = Pattern.compile(RAW_SKIP + "|" + NATIVE_PAIR + "|(?:\\^H)+");

	private DobrochanComment() {}

	static String forSite(String comment) {
		if (comment == null || !comment.contains(STRIKE_MARK)) return comment;
		Matcher matcher = EDITOR_STRIKE.matcher(comment);
		StringBuilder output = new StringBuilder(comment.length());
		int start = 0;
		while (matcher.find()) {
			String text = matcher.group(1);
			if (text == null) continue;
			if (start > 0 && start == matcher.start()) {
				// Adjacent marked selections are one continuous strike.
				output.setLength(output.length() - SITE_STRIKE_MARK.length());
			} else {
				output.append(comment, start, matcher.start()).append(SITE_STRIKE_MARK);
			}
			output.append(text).append(SITE_STRIKE_MARK);
			start = matcher.end();
		}
		return start == 0 ? comment : output.append(comment, start, comment.length()).toString();
	}

	// The API can return otherwise formatted HTML with the original ^H suffixes intact.
	static String renderHtmlStrikes(String message) {
		if (!message.contains(STRIKE_MARK)) return message;
		Document document = Jsoup.parseBodyFragment(message);
		document.outputSettings().prettyPrint(false);
		boolean changed = false;
		for (var element : document.body().getAllElements()) {
			if (element.closest("a, code, pre, s, strike, del, script, style, textarea") != null) continue;
			for (var node : element.textNodes()) {
				String text = node.getWholeText();
				if (!text.contains(STRIKE_MARK)) continue;
				String rendered = escapeWithStrikes(text, Entities::escape, LEGACY_STRIKE);
				if (!rendered.equals(Entities.escape(text))) {
					node.before(rendered);
					node.remove();
					changed = true;
				}
			}
		}
		return changed ? document.body().html() : message;
	}

	static String escapeRawWithStrikes(String message, Function<String, String> escape) {
		if (!message.contains(STRIKE_MARK) && !message.contains(SITE_STRIKE_MARK)) return escape.apply(message);
		return escapeWithStrikes(message, escape, RAW_STRIKE);
	}

	private static String escapeWithStrikes(String message, Function<String, String> escape, Pattern pattern) {
		String[] lines = message.split("\\n", -1);
		StringBuilder html = new StringBuilder(message.length());
		for (int i = 0; i < lines.length; i++) {
			if (i > 0) html.append('\n');
			String line = lines[i];
			Matcher matcher = pattern.matcher(line);
			int start = 0;
			int boundary = 0;
			while (matcher.find()) {
				int end = matcher.start();
				if (line.startsWith(SITE_STRIKE_MARK, end)) {
					int markLength = SITE_STRIKE_MARK.length();
					html.append(escape.apply(line.substring(start, end))).append("<s>")
							.append(escape.apply(line.substring(end + markLength, matcher.end() - markLength)))
							.append("</s>");
					start = matcher.end();
				} else if (line.startsWith(STRIKE_MARK, end)) {
					int count = (matcher.end() - end) / STRIKE_MARK.length();
					if (count <= line.codePointCount(boundary, end)) {
						int strikeStart = line.offsetByCodePoints(end, -count);
						html.append(escape.apply(line.substring(start, strikeStart))).append("<del>")
								.append(escape.apply(line.substring(strikeStart, end))).append("</del>");
						start = matcher.end();
					}
				}
				boundary = matcher.end();
			}
			html.append(escape.apply(line.substring(start)));
		}
		return html.toString();
	}
}

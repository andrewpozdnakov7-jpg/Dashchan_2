package com.mishiranu.dashchan.chan.fourchan;

import java.util.Locale;

/** Parsing helpers for 4chan task CAPTCHA payloads, shared by the WebView and native readers. */
public final class FourchanCaptchaTasks {
	private FourchanCaptchaTasks() {}

	/** Base64 payload of the first inline data-URI instruction image, or null when there is none. */
	public static String inlineImageBase64(String html) {
		if (html == null) return null;
		int index = 0;
		while (true) {
			int start = findImageTag(html, index);
			if (start < 0) return null;
			int end = html.indexOf('>', start + 4);
			if (end < 0) return null;
			String src = findAttribute(html, start + 4, end, "src");
			if (src != null) {
				String value = dataImageBase64(src);
				if (value != null) return value;
			}
			index = end + 1;
		}
	}

	/** Strips markup (including the inline instruction image) and decodes the common entities. */
	public static String plainText(String html) {
		if (html == null) return "";
		StringBuilder builder = new StringBuilder(html.length());
		int index = 0;
		while (index < html.length()) {
			char c = html.charAt(index);
			if (c != '<') {
				builder.append(c);
				index++;
				continue;
			}
			int end = html.indexOf('>', index + 1);
			if (end < 0) {
				builder.append(html, index, html.length());
				break;
			}
			if (isSpacedTag(html, index, end)) builder.append(' ');
			index = end + 1;
		}
		return collapseWhitespace(builder.toString()
				.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
				.replace("&gt;", ">").replace("&quot;", "\"").replace("&#039;", "'"));
	}

	/** How many grid columns fit the server images; wide strips (300x80) need one. */
	public static int columns(int width, int height) {
		return width > 0 && height > 0 && width > height * 3 / 2 ? 1 : 3;
	}

	private static int findImageTag(String html, int from) {
		for (int index = html.indexOf('<', from); index >= 0; index = html.indexOf('<', index + 1)) {
			if (index + 4 <= html.length() && html.regionMatches(true, index, "<img", 0, 4)
					&& (index + 4 == html.length() || !isNameChar(html.charAt(index + 4)))) {
				return index;
			}
		}
		return -1;
	}

	private static boolean isNameChar(char c) {
		return Character.isLetterOrDigit(c) || c == '_';
	}

	private static String findAttribute(String html, int start, int end, String name) {
		int index = start;
		while (index < end) {
			while (index < end && Character.isWhitespace(html.charAt(index))) index++;
			if (index >= end) return null;
			if (html.charAt(index) == '/') {
				index++;
				continue;
			}
			int nameStart = index;
			while (index < end && !Character.isWhitespace(html.charAt(index))
					&& html.charAt(index) != '=' && html.charAt(index) != '/') index++;
			String attribute = html.substring(nameStart, index);
			while (index < end && Character.isWhitespace(html.charAt(index))) index++;
			String value = null;
			if (index < end && html.charAt(index) == '=') {
				index++;
				while (index < end && Character.isWhitespace(html.charAt(index))) index++;
				if (index < end && (html.charAt(index) == '"' || html.charAt(index) == '\'')) {
					char quote = html.charAt(index++);
					int valueStart = index;
					while (index < end && html.charAt(index) != quote) index++;
					value = html.substring(valueStart, index);
					if (index < end) index++;
				} else {
					int valueStart = index;
					while (index < end && !Character.isWhitespace(html.charAt(index))
							&& html.charAt(index) != '>') index++;
					value = html.substring(valueStart, index);
				}
			}
			if (name.equalsIgnoreCase(attribute)) return value;
			if (index == nameStart) index++;
		}
		return null;
	}

	private static String dataImageBase64(String value) {
		if (value == null || value.length() < 11
				|| !value.regionMatches(true, 0, "data:image/", 0, 11)) return null;
		int marker = value.toLowerCase(Locale.ROOT).indexOf(";base64,", 11);
		if (marker < 0) return null;
		int start = marker + 8;
		int end = start;
		while (end < value.length()) {
			char c = value.charAt(end);
			if (Character.isWhitespace(c) || c == '"' || c == '\'' || c == '>') break;
			end++;
		}
		return end > start ? value.substring(start, end) : null;
	}

	private static boolean isSpacedTag(String html, int start, int end) {
		int index = start + 1;
		boolean closing = index < end && html.charAt(index) == '/';
		if (closing) index++;
		int nameStart = index;
		while (index < end && !Character.isWhitespace(html.charAt(index))
				&& html.charAt(index) != '/' && html.charAt(index) != '>') index++;
		String name = html.substring(nameStart, index);
		if (name.equalsIgnoreCase("img")) return !closing;
		switch (name.toLowerCase(Locale.ROOT)) {
			case "div": case "p": case "br": case "li":
			case "tr": case "td": case "ul": case "ol":
				return true;
			default:
				return false;
		}
	}

	private static String collapseWhitespace(String text) {
		StringBuilder builder = new StringBuilder(text.length());
		boolean pendingSpace = false;
		for (int i = 0; i < text.length(); i++) {
			char c = text.charAt(i);
			if (Character.isWhitespace(c)) {
				pendingSpace = builder.length() > 0;
			} else {
				if (pendingSpace) {
					builder.append(' ');
					pendingSpace = false;
				}
				builder.append(c);
			}
		}
		return builder.toString();
	}
}

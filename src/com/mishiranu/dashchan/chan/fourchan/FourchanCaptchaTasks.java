package com.mishiranu.dashchan.chan.fourchan;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parsing helpers for 4chan task CAPTCHA payloads, shared by the WebView and native readers. */
public final class FourchanCaptchaTasks {
	private static final Pattern INLINE_IMAGE = Pattern.compile(
			"(?is)<img\\b[^>]*?src\\s*=\\s*[\"']?data:image/[^;\"'\\s]+;base64,([^\"'\\s>]+)");

	private FourchanCaptchaTasks() {}

	/** Base64 payload of the first inline data-URI instruction image, or null when there is none. */
	public static String inlineImageBase64(String html) {
		if (html == null) return null;
		Matcher matcher = INLINE_IMAGE.matcher(html);
		return matcher.find() ? matcher.group(1) : null;
	}

	/** Strips markup (including the inline instruction image) and decodes the common entities. */
	public static String plainText(String html) {
		if (html == null) return "";
		return html.replaceAll("(?is)<img\\b[^>]*>", " ")
				.replaceAll("(?is)</?(?:div|p|br|li|tr|td|ul|ol)\\b[^>]*>", " ")
				.replaceAll("(?is)<[^>]*>", "")
				.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
				.replace("&gt;", ">").replace("&quot;", "\"").replace("&#039;", "'")
				.replaceAll("\\s+", " ").trim();
	}

	/** How many grid columns fit the server images; wide strips (300x80) need one. */
	public static int columns(int width, int height) {
		return width > 0 && height > 0 && width > height * 3 / 2 ? 1 : 3;
	}
}

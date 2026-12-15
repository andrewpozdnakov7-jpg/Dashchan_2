package com.mishiranu.dashchan.chan.fourchan;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Single-pass substitution of the placeholders in the scripts injected into the 4chan page.
 * Text that the user typed is inserted only after matching, so a comment or a file name
 * that itself looks like {@code __NAME__} is not replaced a second time.
 */
public final class FourchanPostTemplate {
	private static final Pattern PLACEHOLDER = Pattern.compile("__[A-Z][A-Z_]*__");

	private FourchanPostTemplate() {}

	public static String substitute(String template, Map<String, String> values) {
		if (template == null) return "";
		Matcher matcher = PLACEHOLDER.matcher(template);
		StringBuilder builder = new StringBuilder(template.length() + 64);
		int end = 0;
		while (matcher.find()) {
			builder.append(template, end, matcher.start());
			String replacement = values != null ? values.get(matcher.group()) : null;
			builder.append(replacement != null ? replacement : matcher.group());
			end = matcher.end();
		}
		builder.append(template, end, template.length());
		return builder.toString();
	}
}

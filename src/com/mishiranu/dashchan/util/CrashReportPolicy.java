package com.mishiranu.dashchan.util;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Bounded, data-minimizing report format. Never serializes Throwable messages or arbitrary UI text. */
public final class CrashReportPolicy {
	public static final int MAX_REPORTS = 8;
	public static final int MAX_BYTES = 64 * 1024;
	public static final long MAX_AGE = 14L * 24 * 60 * 60 * 1000;
	public static final long SHARE_LIFETIME = 10L * 60 * 1000;
	static final int MAX_EVENTS = 32;
	private static final int MAX_STATE_BYTES = 128;
	private static final java.util.regex.Pattern ANR_FRAME = java.util.regex.Pattern.compile(
			"\\s*at ([A-Za-z0-9_.$<>]+)\\(([A-Za-z0-9_.$-]+|Native Method|Unknown Source)(?::(-?[0-9]+))?\\)\\s*");
	private static final java.util.regex.Pattern ANR_THREAD = java.util.regex.Pattern.compile(
			"^\\s*\"(.*)\"(?: daemon)? prio=-?[0-9]+ tid=([0-9]{1,10})"
					+ "(?: (Runnable|Native|Waiting|TimedWaiting|Sleeping|Suspended|Blocked))?(?:\\s.*)?$");
	private CrashReportPolicy() {}
	public static boolean reportId(String id) {
		return id != null && id.matches("report-[0-9]{1,20}-[a-f0-9]{12}\\.txt");
	}
	public static boolean hasMemoryLimiterMarker(String description) {
		return description != null && description.contains("MemoryLimiter:AnonSwap");
	}
	public static boolean shareName(String name) {
		return name != null && name.matches("share-[a-f0-9]{32}\\.txt");
	}
	public static boolean freshShare(long created, long now) {
		return created > 0 && now >= created && now - created <= SHARE_LIFETIME;
	}
	public static String token(String value, int limit) {
		if (value == null) return "unknown";
		StringBuilder result = new StringBuilder();
		for (int i = 0; i < value.length() && result.length() < limit; i++) {
			char c = value.charAt(i);
			result.append(c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
					|| "._$<>:-".indexOf(c) >= 0 ? c : '_');
		}
		return result.toString();
	}
	public static String summary(String session, int code, String version, String event) {
		return summary(session, code, version, event, 0, "");
	}
	public static String summary(String session, int code, String version, String event, int sdk, String variant) {
		if (session == null || !session.matches("[a-f0-9]{32}")) throw new IllegalArgumentException("Invalid session");
		if (code < 0) throw new IllegalArgumentException("Invalid version");
		return "SLC1|" + session + "|" + code + "|" + token(version, 20) + "|" + token(event, 32)
				+ "|" + Math.max(0, Math.min(999, sdk)) + "|" + token(variant, 16);
	}
	static String summaryWithHistory(String session, int code, String version, String event,
			int sdk, String variant, String history) {
		String state = "SLC2" + summary(session, code, version, event, sdk, variant).substring(4) + "|";
		int count = Math.min(history.length(), Math.min(MAX_EVENTS, MAX_STATE_BYTES - state.length()));
		return state + history.substring(history.length() - count);
	}
	public static String[] parseSummary(String value) {
		if (value == null || value.length() > MAX_STATE_BYTES) return null;
		String[] parts = value.split("\\|", -1);
		boolean supported = parts.length == 7 && parts[0].equals("SLC1")
				|| parts.length == 8 && parts[0].equals("SLC2") && parts[7].matches("[A-Z]{0," + MAX_EVENTS + "}");
		return supported && parts[1].matches("[a-f0-9]{32}")
				&& parts[2].matches("[0-9]{1,10}") && parts[3].matches("[A-Za-z0-9._$<>:-]{0,20}")
				&& parts[4].matches("[A-Za-z0-9._$<>:-]{0,32}") && parts[5].matches("[0-9]{1,3}")
				&& parts[6].matches("[A-Za-z0-9._$<>:-]{0,16}") ? parts : null;
	}
	public static String stack(Throwable error) {
		StringBuilder text = new StringBuilder();
		Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		appendException(text, error, "Exception", 0, visited);
		text.append("Exception messages are omitted.\n");
		return text.toString();
	}
	private static void appendException(StringBuilder text, Throwable error, String label, int depth, Set<Throwable> visited) {
		if (error == null || depth >= 8 || visited.size() >= 16 || text.length() >= 28000 || !visited.add(error)) return;
		text.append(label).append(": ").append(token(error.getClass().getName(), 200)).append('\n');
		StackTraceElement[] frames = error.getStackTrace();
		for (int i = 0; i < frames.length && i < 64 && text.length() < 28000; i++) {
			StackTraceElement frame = frames[i];
			text.append("  at ").append(token(frame.getClassName(), 160)).append('.')
					.append(token(frame.getMethodName(), 100)).append('(')
					.append(sourceFile(frame.getFileName())).append(':').append(frame.getLineNumber()).append(")\n");
		}
		appendException(text, error.getCause(), "Caused by", depth + 1, visited);
		if (text.length() < 28000 && visited.size() < 16) {
			Throwable[] suppressed = error.getSuppressed();
			for (int i = 0; i < Math.min(4, suppressed.length); i++) {
				appendException(text, suppressed[i], "Suppressed", depth + 1, visited);
			}
		}
	}
	static String anrThread(String line) {
		if (line == null || line.length() > 500) return null;
		java.util.regex.Matcher match = ANR_THREAD.matcher(line);
		if (!match.matches()) return null;
		return (match.group(1).equals("main") ? "Main thread" : "Thread") + " (ART TID " + match.group(2) + ")"
				+ (match.group(3) != null ? " " + match.group(3) : "") + ":";
	}
	public static String anrFrame(String line) {
		if (line == null || line.length() > 500) return null;
		java.util.regex.Matcher match = ANR_FRAME.matcher(line);
		return match.matches() ? "  at " + match.group(1) + "(" + sourceFile(match.group(2))
				+ (match.group(3) != null ? ":" + match.group(3) : "") + ")" : null;
	}
	private static String sourceFile(String value) {
		return value != null && (value.equals("Native Method") || value.equals("Unknown Source")
				|| value.equals("SourceFile") || value.matches("[A-Za-z0-9_.$-]{1,90}\\.(java|kt)")) ? value : "source";
	}
}

package com.mishiranu.dashchan.ui.posting;

import android.os.Bundle;
import java.net.URI;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONObject;

/** Local operation identity is never supplied by the page. */
final class ReplyReceipt {
	static final String ATTEMPT = "reply.attempt";
	static final String FINGERPRINT = "reply.fingerprint";
	static final String COMMENT = "reply.comment";
	static final String SAGE = "reply.sage";
	private static final String BOARD = "reply.board";
	private static final String THREAD = "reply.thread";

	private ReplyReceipt() {}

	static Bundle result(Bundle arguments) {
		Bundle result = new Bundle();
		result.putString(ATTEMPT, arguments.getString(ATTEMPT));
		result.putString(FINGERPRINT, arguments.getString(FINGERPRINT));
		result.putString(BOARD, arguments.getString("board"));
		result.putString(THREAD, arguments.getString("thread"));
		result.putString(COMMENT, arguments.getString("comment"));
		result.putBoolean(SAGE, arguments.getBoolean("sage")
				|| "sage".equalsIgnoreCase(arguments.getString("email", "").trim()));
		return result;
	}

	static boolean matches(Bundle result, String attempt, String board, String thread) {
		return attempt != null && attempt.equals(result.getString(ATTEMPT))
				&& Objects.equals(board, result.getString(BOARD))
				&& Objects.equals(thread, result.getString(THREAD));
	}

	static boolean isReply(String id, String thread) {
		if (!positive(id)) return false;
		return thread == null || thread.isEmpty() || positive(thread) && !id.equals(thread);
	}

	static boolean matchesFields(JSONObject json, String board, String thread) {
		if (thread == null || thread.isEmpty()) {
			return !json.has("board") || Objects.equals(board, json.optString("board"));
		}
		return (!json.has("board") || board.equals(json.optString("board")))
				&& (!json.has("thread") || thread.equals(json.optString("thread")))
				&& (!json.has("resto") || thread.equals(json.optString("resto")))
				&& (!json.has("thread_id") || thread.equals(json.optString("thread_id")));
	}

	static boolean matchesLink(boolean soyjak, String link, String board, String thread, String id) {
		if (link == null || link.isEmpty()) return true;
		String origin = soyjak ? "https://soyjak.st" : "https://boards.4chan.org";
		try {
			URI uri = URI.create(origin + "/").resolve(link);
			if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getRawUserInfo() != null
					|| uri.getPort() != -1 && uri.getPort() != 443) return false;
			String host = uri.getHost();
			if (soyjak ? !"soyjak.st".equalsIgnoreCase(host) && !"www.soyjak.st".equalsIgnoreCase(host)
					: !"boards.4chan.org".equalsIgnoreCase(host)) return false;
			String path = uri.getRawPath();
			String prefix = "/" + board + "/";
			if (path == null || !path.startsWith(prefix)) return false;
			String target = path.substring(prefix.length());
			if (soyjak) {
				if (thread == null || thread.isEmpty()) {
					if (!target.isEmpty() && !target.matches("(?:thread|res)/"
							+ Pattern.quote(id) + "(?:\\.html)?")) return false;
				} else if (!target.matches("(?:thread|res)/" + Pattern.quote(thread) + "(?:\\.html)?")) {
					return false;
				}
			} else if (!target.equals("thread/" + thread) && !target.startsWith("thread/" + thread + "/")) {
				return false;
			}
			String anchor = uri.getRawFragment();
			return anchor == null || anchor.isEmpty() || anchor.equals(id) || anchor.equals("p" + id)
					|| soyjak && anchor.equals("q" + id);
		} catch (IllegalArgumentException e) {
			return false;
		}
	}

	private static final Pattern SUCCESS = Pattern.compile("<!--\\s*thread:(\\d+),no:(\\d+)\\s*-->");

	static String htmlReply(String text, String thread) {
		Matcher match = SUCCESS.matcher(text);
		if (!match.find() || !thread.equals(match.group(1))) return null;
		String id = match.group(2);
		return isReply(id, thread) && !match.find() ? id : null;
	}

	private static boolean positive(String value) {
		if (value == null || !value.matches("[1-9][0-9]{0,9}")) return false;
		try {
			return Integer.parseInt(value) > 0;
		} catch (NumberFormatException e) {
			return false;
		}
	}
}

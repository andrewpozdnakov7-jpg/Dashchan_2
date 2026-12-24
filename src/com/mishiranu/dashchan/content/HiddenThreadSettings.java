package com.mishiranu.dashchan.content;

import java.util.LinkedHashSet;
import java.util.Set;

public final class HiddenThreadSettings {
	public static final String ENABLED = "hidden_thread_enabled";
	public static final String PREFETCH = "hidden_thread_prefetch";
	private static final String BOARDS = "hidden_thread_boards_";

	private HiddenThreadSettings() {}

	public static boolean enabled() {
		return Preferences.PREFERENCES.getBoolean(ENABLED, false);
	}

	public static boolean autoRead(String forum, String board) {
		return enabled() && forum != null && board != null && boards(forum).contains(board);
	}

	public static boolean prefetch() {
		return enabled() && Preferences.PREFERENCES.getBoolean(PREFETCH, false);
	}

	public static Set<String> boards(String forum) {
		return new LinkedHashSet<>(Preferences.PREFERENCES.getStringSet(BOARDS + forum, Set.of()));
	}

	public static void setBoards(String forum, Set<String> boards) {
		try (var editor = Preferences.PREFERENCES.edit()) {
			editor.put(BOARDS + forum, boards);
		}
	}
}

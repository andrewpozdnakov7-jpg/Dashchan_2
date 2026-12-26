package com.mishiranu.dashchan.chan.u18chan;

import android.net.Uri;
import chan.content.ChanLocator;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

public class U18chanLocator extends ChanLocator {
	private static final Pattern BOARD_CANONICAL_PATH = Pattern.compile("^/board/u18chan/([a-z0-9_]+)(?:/(?:[0-9]+)?)?/?$");
	private static final Pattern BOARD_SHORT_PATH = Pattern.compile("^/([a-z0-9_]+)(?:/(?:[0-9]+)?)?/?$");
	private static final Pattern THREAD_CANONICAL_PATH = Pattern.compile("^/board/u18chan/([a-z0-9_]+)/topic/([1-9][0-9]*)/?$");
	private static final Pattern THREAD_SHORT_PATH = Pattern.compile("^/([a-z0-9_]+)/topic/([1-9][0-9]*)/?$");
	private static final Pattern ATTACHMENT_PATH = Pattern.compile("^/(?:uploads|themes)/.+");
	private static final Pattern POST_FRAGMENT = Pattern.compile("^(?:p|post_|replybox_)?([1-9][0-9]*)$");

	private static final Set<String> NON_BOARD_PATHS = createNonBoardPaths();
	private static final Map<String, String> BOARD_TO_INDEX = createBoardToIndexMap();
	private static final Map<String, String> INDEX_TO_BOARD = createIndexToBoardMap();

	public U18chanLocator() {
		addChanHost("u18chan.com");
		addConvertableChanHost("www.u18chan.com");
		setHttpsMode(HttpsMode.HTTPS_ONLY);
	}

	private static Set<String> createNonBoardPaths() {
		HashSet<String> set = new HashSet<>();
		Collections.addAll(set,
				"board", "uploads", "themes", "source", "admin", "cdn-cgi",
				"ads", "chat", "chatold", "fapmode", "jc", "guide", "down",
				"r", "stats", "api", "robots.txt", "favicon.ico");
		return Collections.unmodifiableSet(set);
	}

	private static Map<String, String> createBoardToIndexMap() {
		HashMap<String, String> map = new HashMap<>();
		map.put("fur", "ifur");
		map.put("c", "ic");
		map.put("gfur", "igfur");
		map.put("gc", "igc");
		map.put("i", "ii");
		map.put("a", "ia");
		map.put("p", "ip");
		map.put("f", "if");
		map.put("cub", "icub");
		map.put("gore", "igore");
		return Collections.unmodifiableMap(map);
	}

	private static Map<String, String> createIndexToBoardMap() {
		HashMap<String, String> map = new HashMap<>();
		for (Map.Entry<String, String> entry : BOARD_TO_INDEX.entrySet()) {
			map.put(entry.getValue(), entry.getKey());
		}
		return Collections.unmodifiableMap(map);
	}

	public static boolean hasIndexBoard(String boardName) {
		return boardName != null && BOARD_TO_INDEX.containsKey(boardName);
	}

	public static boolean isIndexBoard(String boardName) {
		return boardName != null && INDEX_TO_BOARD.containsKey(boardName);
	}

	public static String getIndexBoardName(String boardName) {
		return boardName != null ? BOARD_TO_INDEX.get(boardName) : null;
	}

	public static String getBoardForIndex(String indexBoardName) {
		return indexBoardName != null ? INDEX_TO_BOARD.get(indexBoardName) : null;
	}

	public static boolean isNonBoardSegment(String segment) {
		return segment == null || segment.isEmpty() || NON_BOARD_PATHS.contains(segment);
	}

	@Override
	public boolean isBoardUri(Uri uri) {
		if (!isChanHostOrRelative(uri)) return false;
		String path = uri.getPath();
		if (path == null) return false;
		String canonicalBoard = getGroupValue(path, BOARD_CANONICAL_PATH, 1);
		if (canonicalBoard != null) return !isNonBoardSegment(canonicalBoard);
		String shortBoard = getGroupValue(path, BOARD_SHORT_PATH, 1);
		return shortBoard != null && !isNonBoardSegment(shortBoard);
	}

	@Override
	public boolean isThreadUri(Uri uri) {
		return isChanHostOrRelative(uri)
				&& (isPathMatches(uri, THREAD_CANONICAL_PATH) || isPathMatches(uri, THREAD_SHORT_PATH));
	}

	@Override
	public boolean isAttachmentUri(Uri uri) {
		return isChanHostOrRelative(uri) && isPathMatches(uri, ATTACHMENT_PATH);
	}

	@Override
	public String getBoardName(Uri uri) {
		if (!isChanHostOrRelative(uri)) return null;
		String path = uri.getPath();
		if (path == null) return null;
		String board = getGroupValue(path, THREAD_CANONICAL_PATH, 1);
		if (board == null) board = getGroupValue(path, THREAD_SHORT_PATH, 1);
		if (board == null) board = getGroupValue(path, BOARD_CANONICAL_PATH, 1);
		if (board == null) board = getGroupValue(path, BOARD_SHORT_PATH, 1);
		if (isNonBoardSegment(board)) return null;
		String parentBoard = getBoardForIndex(board);
		return parentBoard != null ? parentBoard : board;
	}

	@Override
	public String getThreadNumber(Uri uri) {
		if (!isChanHostOrRelative(uri)) return null;
		String path = uri.getPath();
		if (path == null) return null;
		String thread = getGroupValue(path, THREAD_CANONICAL_PATH, 2);
		return thread != null ? thread : getGroupValue(path, THREAD_SHORT_PATH, 2);
	}

	@Override
	public String getPostNumber(Uri uri) {
		if (!isThreadUri(uri)) return null;
		return getGroupValue(uri.getFragment(), POST_FRAGMENT, 1);
	}

	@Override
	public Uri createBoardUri(String boardName, int pageNumber) {
		if (pageNumber == -1) {
			String indexBoard = getIndexBoardName(boardName);
			if (indexBoard != null) {
				return buildPath(indexBoard).buildUpon().appendEncodedPath("").build();
			}
		}
		if (pageNumber > 0) {
			return buildPath("board", "u18chan", boardName, Integer.toString(pageNumber))
					.buildUpon().appendEncodedPath("").build();
		}
		return buildPath("board", "u18chan", boardName).buildUpon().appendEncodedPath("").build();
	}

	@Override
	public Uri createThreadUri(String boardName, String threadNumber) {
		return buildPath("board", "u18chan", boardName, "topic", threadNumber);
	}

	@Override
	public Uri createPostUri(String boardName, String threadNumber, String postNumber) {
		Uri threadUri = createThreadUri(boardName, threadNumber);
		return postNumber != null ? threadUri.buildUpon().fragment(postNumber).build() : threadUri;
	}

	public Uri createHomeUri() {
		return buildPath();
	}

	public Uri createPostSubmitUri(String boardName) {
		return buildPath("board", "u18chan", boardName, "post").buildUpon().appendEncodedPath("").build();
	}

	public Uri createActionUri(String boardName, String action) {
		return buildPath("board", "u18chan", boardName, action).buildUpon().appendEncodedPath("").build();
	}

	@Override
	public String createAttachmentForcedName(Uri fileUri) {
		String segment = fileUri != null ? fileUri.getLastPathSegment() : null;
		if (segment != null) {
			int index = segment.lastIndexOf("_u18chan.");
			if (index >= 0) {
				return segment.substring(0, index) + segment.substring(index + 8);
			}
		}
		return null;
	}
}

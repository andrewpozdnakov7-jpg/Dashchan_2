package com.mishiranu.dashchan.chan.anchorchan;

import android.net.Uri;
import chan.content.ChanLocator;
import java.util.regex.Pattern;

public class AnchorchanLocator extends ChanLocator {
	private static final Pattern BOARD = Pattern.compile("^/([a-z0-9]+)/?$");
	private static final Pattern THREAD = Pattern.compile("^/([a-z0-9]+)/([1-9][0-9]*)/?$");
	private static final Pattern POST = Pattern.compile("^([1-9][0-9]*)$");

	public AnchorchanLocator() {
		addChanHost("anchorchan.ink");
		setHttpsMode(HttpsMode.HTTPS_ONLY);
	}

	@Override
	public boolean isBoardUri(Uri uri) {
		return isChanHostOrRelative(uri) && isPathMatches(uri, BOARD);
	}

	@Override
	public boolean isThreadUri(Uri uri) {
		return isChanHostOrRelative(uri) && isPathMatches(uri, THREAD);
	}

	@Override
	public boolean isAttachmentUri(Uri uri) {
		if (!isChanHostOrRelative(uri)) return false;
		String path = uri.getPath();
		String file = uri.getLastPathSegment();
		return path != null && path.startsWith("/res/") && file != null && file.contains(".");
	}

	@Override
	public String getBoardName(Uri uri) {
		if (!isChanHostOrRelative(uri)) return null;
		String board = getGroupValue(uri.getPath(), THREAD, 1);
		return board != null ? board : getGroupValue(uri.getPath(), BOARD, 1);
	}

	@Override
	public String getThreadNumber(Uri uri) {
		return isChanHostOrRelative(uri) ? getGroupValue(uri.getPath(), THREAD, 2) : null;
	}

	@Override
	public String getPostNumber(Uri uri) {
		return isThreadUri(uri) ? getGroupValue(uri.getFragment(), POST, 1) : null;
	}

	@Override
	public Uri createBoardUri(String boardName, int pageNumber) {
		return buildPath(boardName);
	}

	@Override
	public Uri createThreadUri(String boardName, String threadNumber) {
		return buildPath(boardName, threadNumber);
	}

	@Override
	public Uri createPostUri(String boardName, String threadNumber, String postNumber) {
		return createThreadUri(boardName, threadNumber).buildUpon().fragment(postNumber).build();
	}
}

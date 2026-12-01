package com.mishiranu.dashchan.chan.chan014;

import android.net.Uri;
import chan.content.ChanLocator;
import java.util.regex.Pattern;

public class Chan014Locator extends ChanLocator {
	private static final String CDN = "014.cdn.ganbaranai.moe";
	private static final Pattern BOARD = Pattern.compile("^/([a-z0-9]+)/(?:catalog\\.html|[0-9]+\\.html)?$");
	private static final Pattern THREAD = Pattern.compile("^/([a-z0-9]+)/res/([1-9][0-9]*)(?:\\+50)?\\.html$");
	private static final Pattern POST = Pattern.compile("^i?([1-9][0-9]*)$");
	private static final Pattern MEDIA = Pattern.compile("^/[a-z0-9]+/(?:src|thumb)/[^/]+\\.[^/]+$");

	public Chan014Locator() {
		addChanHost("014chan.org");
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
		return uri != null && (isChanHostOrRelative(uri) || CDN.equals(uri.getHost())) && isPathMatches(uri, MEDIA);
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
		if (pageNumber == -1) return buildPath(boardName, "catalog.html");
		if (pageNumber > 0) return buildPath(boardName, pageNumber + ".html");
		return buildPath(boardName).buildUpon().appendEncodedPath("").build();
	}

	@Override
	public Uri createThreadUri(String boardName, String threadNumber) {
		return buildPath(boardName, "res", threadNumber + ".html");
	}

	@Override
	public Uri createPostUri(String boardName, String threadNumber, String postNumber) {
		return createThreadUri(boardName, threadNumber).buildUpon().fragment(postNumber).build();
	}
}

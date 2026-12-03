package com.mishiranu.dashchan.chan.onechan;

import android.net.Uri;
import chan.content.ChanLocator;
import java.util.regex.Pattern;

public class OnechanChanLocator extends ChanLocator {
	private static final Pattern BOARD = Pattern.compile("^/news(?:/(all|hidden)(?:/([0-9]+))?)?/?$");
	private static final Pattern CA_APPROVED = Pattern.compile("^/news/([0-9]+)/?$");
	private static final Pattern DISCUSSION_BOARD = Pattern.compile("^/(oo|rail)(?:/([0-9]+))?/?$");
	private static final Pattern THREAD = Pattern.compile("^/(news|oo|rail)/res/([1-9][0-9]*)/?$");
	private static final Pattern CA_ATTACHMENT = Pattern.compile("^/uploads/[^/]+/[^/]+\\.[a-zA-Z0-9]+$");
	private static final Pattern POST = Pattern.compile("^(?:comment_)?([1-9][0-9]*)$");

	final boolean hasDiscussionBoards;

	public OnechanChanLocator() {
		this("1chan.ink", false);
	}

	protected OnechanChanLocator(String host, boolean hasDiscussionBoards) {
		this.hasDiscussionBoards = hasDiscussionBoards;
		addChanHost(host);
		setHttpsMode(HttpsMode.HTTPS_ONLY);
	}

	boolean isDiscussionBoard(String boardName) {
		return hasDiscussionBoards && ("oo".equals(boardName) || "rail".equals(boardName));
	}

	@Override public boolean isBoardUri(Uri uri) {
		return isChanHostOrRelative(uri) && (isPathMatches(uri, BOARD)
				|| hasDiscussionBoards && (isPathMatches(uri, CA_APPROVED) || isPathMatches(uri, DISCUSSION_BOARD)));
	}

	@Override public boolean isThreadUri(Uri uri) {
		if (!isChanHostOrRelative(uri)) return false;
		String board = getGroupValue(uri.getPath(), THREAD, 1);
		return OnechanChanConfiguration.BOARD.equals(board) || isDiscussionBoard(board);
	}

	@Override public boolean isAttachmentUri(Uri uri) {
		return hasDiscussionBoards && isChanHostOrRelative(uri) && isPathMatches(uri, CA_ATTACHMENT);
	}

	@Override public String getBoardName(Uri uri) {
		if (isThreadUri(uri)) return getGroupValue(uri.getPath(), THREAD, 1);
		if (!isBoardUri(uri)) return null;
		String path = uri.getPath();
		String discussion = getGroupValue(path, DISCUSSION_BOARD, 1);
		if (discussion != null) return discussion;
		String feed = getGroupValue(path, BOARD, 1);
		if (feed == null) return OnechanChanConfiguration.APPROVED;
		return "hidden".equals(feed) ? OnechanChanConfiguration.HIDDEN : OnechanChanConfiguration.BOARD;
	}

	@Override public String getThreadNumber(Uri uri) {
		return isThreadUri(uri) ? getGroupValue(uri.getPath(), THREAD, 2) : null;
	}

	@Override public String getPostNumber(Uri uri) {
		return uri != null ? getGroupValue(uri.getFragment(), POST, 1) : null;
	}

	@Override public Uri createBoardUri(String boardName, int pageNumber) {
		if (isDiscussionBoard(boardName) || OnechanChanConfiguration.APPROVED.equals(boardName)) {
			String path = isDiscussionBoard(boardName) ? boardName : "news";
			return (hasDiscussionBoards && pageNumber > 0 ? buildPath(path, Integer.toString(pageNumber)) : buildPath(path))
					.buildUpon().appendEncodedPath("").build();
		}
		String feed = OnechanChanConfiguration.HIDDEN.equals(boardName) ? "hidden" : "all";
		return (pageNumber > 0 ? buildPath("news", feed, Integer.toString(pageNumber)) : buildPath("news", feed))
				.buildUpon().appendEncodedPath("").build();
	}

	int getBoardPageNumber(Uri uri) {
		if (!isBoardUri(uri)) return 0;
		String path = uri.getPath();
		String number = getGroupValue(path, BOARD, 2);
		if (number == null && hasDiscussionBoards) {
			number = getGroupValue(path, CA_APPROVED, 1);
			if (number == null) number = getGroupValue(path, DISCUSSION_BOARD, 2);
		}
		if (number == null) return 0;
		try {
			return Integer.parseInt(number);
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	@Override public Uri createThreadUri(String boardName, String threadNumber) {
		String board = isDiscussionBoard(boardName) ? boardName : "news";
		return buildPath(board, "res", threadNumber).buildUpon().appendEncodedPath("").build();
	}

	@Override public Uri createPostUri(String boardName, String threadNumber, String postNumber) {
		return createThreadUri(boardName, threadNumber).buildUpon().fragment(postNumber).build();
	}

	Uri createAddUri() {
		return buildPath("news", "add").buildUpon().appendEncodedPath("").build();
	}

	Uri createReplyUri(String threadNumber) {
		return buildPath("news", "res", threadNumber, "add_comment").buildUpon().appendEncodedPath("").build();
	}

	Uri createBumpSortUri() {
		return buildPath("news", "sort", "updated_at").buildUpon().appendEncodedPath("").build();
	}

	Uri createVoteUri(String threadNumber, boolean like) {
		return buildPath("news", "res", threadNumber, "rate_post", like ? "up" : "down")
				.buildUpon().appendEncodedPath("").build();
	}
}

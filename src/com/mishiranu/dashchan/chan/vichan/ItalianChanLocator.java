package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import chan.content.ChanLocator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ItalianChanLocator extends ChanLocator {
	private static final String BOARD = "[a-z0-9][a-z0-9_-]*";
	private static final Pattern BOARD_PATH = Pattern.compile("/" + BOARD
			+ "(?:/(?:index\\.html|catalog\\.(?:html|json)|[0-9]+\\.(?:html|json))?)?");
	private static final Pattern THREAD_PATH = Pattern.compile("/" + BOARD
			+ "/res/([0-9]+)(?:\\+[0-9]+)?\\.(?:html|json)");
	private static final Pattern ATTACHMENT_PATH = Pattern.compile("/(?:external/)?" + BOARD + "/(?:src|thumb)/[^/]+");
	private static final Pattern POST_FRAGMENT = Pattern.compile("^[pq]?([0-9]+)$");
	private static final Pattern MEDIA_ID = Pattern.compile("(?:(external)/(" + BOARD + ")/src/)?([a-zA-Z0-9_-]+)");
	private static final Pattern EXTENSION = Pattern.compile("\\.[a-zA-Z0-9]+");
	private static final Pattern THUMBNAIL = Pattern.compile("[a-zA-Z0-9_-]+\\.[a-zA-Z0-9]+");
	private static final Set<String> NON_BOARDS = Set.of("static", "inc", "templates", "stylesheets", "js",
			"api", "search", "archive", "faq", "regole", "contatti", "statistiche", "stats", "indice");

	private ItalianChanLocator(String domain) {
		addChanHost("www." + domain);
		addConvertableChanHost(domain);
		setHttpsMode(HttpsMode.HTTPS_ONLY);
	}

	public static final class Diochan extends ItalianChanLocator {
		public Diochan() {
			super("diochan.com");
		}
	}

	public static final class Vecchiochan extends ItalianChanLocator {
		public Vecchiochan() {
			super("vecchiochan.com");
		}
	}

	@Override
	public boolean isBoardUri(Uri uri) {
		return isLocalUri(uri) && isPathMatches(uri, BOARD_PATH) && uri.getFragment() == null
				&& !NON_BOARDS.contains(getBoardName(uri));
	}

	@Override
	public boolean isThreadUri(Uri uri) {
		return isLocalUri(uri) && isPathMatches(uri, THREAD_PATH);
	}

	@Override
	public boolean isAttachmentUri(Uri uri) {
		return isLocalUri(uri) && isPathMatches(uri, ATTACHMENT_PATH);
	}

	private boolean isLocalUri(Uri uri) {
		return uri != null && (uri.getScheme() == null || isWebScheme(uri))
				&& (uri.getAuthority() == null ? uri.isRelative() : isChanHost(uri.getHost()));
	}

	@Override
	public String getBoardName(Uri uri) {
		List<String> segments = uri.getPathSegments();
		int index = isAttachmentUri(uri) && !segments.isEmpty() && "external".equals(segments.get(0)) ? 1 : 0;
		return segments.size() > index ? segments.get(index) : null;
	}

	@Override
	public String getThreadNumber(Uri uri) {
		return isThreadUri(uri) ? getGroupValue(uri.getPath(), THREAD_PATH, 1) : null;
	}

	@Override
	public String getPostNumber(Uri uri) {
		return uri != null && (isThreadUri(uri) || uri.getAuthority() == null && uri.getScheme() == null
				&& (uri.getPath() == null || uri.getPath().isEmpty()))
				? getGroupValue(uri.getFragment(), POST_FRAGMENT, 1) : null;
	}

	@Override
	public Uri createBoardUri(String boardName, int pageNumber) {
		String page = pageNumber < 0 ? "catalog.html" : pageNumber > 0 ? (pageNumber + 1) + ".html" : "";
		return buildPath(boardName, page);
	}

	@Override
	public Uri createThreadUri(String boardName, String threadNumber) {
		return buildPath(boardName, "res", threadNumber + ".html");
	}

	@Override
	public Uri createPostUri(String boardName, String threadNumber, String postNumber) {
		Uri uri = createThreadUri(boardName, threadNumber);
		return postNumber != null ? uri.buildUpon().fragment(postNumber).build() : uri;
	}

	Uri createThreadsApiUri(String boardName, int pageNumber) {
		return buildPath(boardName, (pageNumber < 0 ? "catalog" : Integer.toString(pageNumber)) + ".json");
	}

	Uri createThreadApiUri(String boardName, String threadNumber) {
		return buildPath(boardName, "res", threadNumber + ".json");
	}

	static VichanModelMapper.Media resolveMedia(ChanLocator locator, String board, String mediaId,
			String extension, String thumbnail, boolean hasThumbnail, boolean spoiler) {
		Matcher matcher = MEDIA_ID.matcher(mediaId);
		if (!matcher.matches() || !EXTENSION.matcher(extension).matches()) return null;
		String external = matcher.group(1);
		String mediaBoard = external != null ? matcher.group(2) : board;
		if (!board.equals(mediaBoard)) return null;
		String name = matcher.group(3);
		String thumbnailExtension = switch (extension.toLowerCase(Locale.ROOT)) {
			case ".mp4", ".webm" -> ".jpg";
			default -> ".png";
		};
		Uri file = locator.buildPath(external, mediaBoard, "src", name + extension);
		Uri thumb = null;
		if (!spoiler) {
			if (THUMBNAIL.matcher(thumbnail).matches()) {
				thumb = locator.buildPath(external, mediaBoard, "thumb", thumbnail);
			} else if (hasThumbnail && !"file".equals(thumbnail) && !"spoiler".equals(thumbnail)
					&& (locator.isImageExtension(extension) || locator.isVideoExtension(extension))) {
				thumb = locator.buildPath(external, mediaBoard, "thumb", name + thumbnailExtension);
			}
		}
		return new VichanModelMapper.Media(file, thumb, spoiler);
	}

	static VichanModelMapper.Media resolveMedia(ChanLocator locator, String board, String postNumber, String mediaId,
			String extension, String thumbnail, boolean hasThumbnail, boolean spoiler, boolean spoilerKnown) {
		return resolveMedia(locator, board, mediaId, extension, thumbnail, hasThumbnail,
				spoiler || !spoilerKnown);
	}
}

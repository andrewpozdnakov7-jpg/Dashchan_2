package com.mishiranu.dashchan.chan.arhivach;

import android.net.Uri;
import chan.content.ChanLocator;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Pattern;

public class ArhivachChanLocator extends ChanLocator {
	private static final Pattern THREAD_PATH = Pattern.compile("/thread/(\\d+)/?");

	public ArhivachChanLocator() {
		addChanHost("arhivach.vc");
		addSpecialChanHost("arhivachqqqvwqcotafhk4ks2he56seuwcshpayrm5myeq45vlff44yd.onion");
		setHttpsMode(HttpsMode.HTTPS_ONLY);
	}

	@Override public boolean isBoardUri(Uri uri) { return false; }
	@Override public boolean isThreadUri(Uri uri) {
		return isChanHostOrRelative(uri) && isPathMatches(uri, THREAD_PATH);
	}
	@Override public boolean isAttachmentUri(Uri uri) {
		return uri != null && (isImageExtension(uri.getPath()) || isAudioExtension(uri.getPath())
				|| isVideoExtension(uri.getPath()));
	}
	@Override public String getBoardName(Uri uri) { return null; }
	@Override public String getThreadNumber(Uri uri) {
		return uri != null ? getGroupValue(uri.getPath(), THREAD_PATH, 1) : null;
	}
	@Override public String getPostNumber(Uri uri) { return uri != null ? uri.getFragment() : null; }
	@Override public Uri createBoardUri(String boardName, int pageNumber) {
		return pageNumber > 0 ? buildPath("index", Integer.toString(ArhivachChanPerformer.PAGE_SIZE * pageNumber))
				: buildPath();
	}

	Uri createTagSuggestionsUri(String query, int page) {
		return buildQuery("ajax/", "callback", "slooop_tags", "act", "tagcomplete", "create", "0",
				"nobrackets", "0", "only_board", "0", "q", query, "page", Integer.toString(page));
	}

	Uri createFilteredBoardUri(int pageNumber, ArhivachQuery query) {
		if (query.isDefault()) return createBoardUri(null, pageNumber);
		String sort = switch (query.sort()) {
			case DATE -> "bydate";
			case VIEWS -> "viewed";
			case BOOKMARKS -> "faved";
			case POSTS -> "postcount";
		};
		String period = switch (query.period()) {
			case ALL -> "alltime";
			case DAY -> "daily";
			case WEEK -> "weekly";
			case MONTH -> "monthly";
			case CUSTOM -> {
				DateTimeFormatter format = DateTimeFormatter.ofPattern("d.M.uuuu", Locale.ROOT);
				yield LocalDate.parse(query.from()).format(format) + "-" + LocalDate.parse(query.to()).format(format);
			}
		};
		String offset = pageNumber > 0 ? Integer.toString(ArhivachChanPerformer.PAGE_SIZE * pageNumber) : null;
		Uri.Builder uri;
		if (query.sort() == ArhivachQuery.Sort.DATE && query.period() == ArhivachQuery.Period.ALL) {
			// These are the exact links emitted by the archive for tag-only results.
			uri = (offset != null ? buildPath("index", offset + "/") : buildPath("/")).buildUpon();
		} else {
			// The server recognizes the offset after the sort and period segments.
			uri = (offset != null ? buildPath("index", sort, period, offset + "/")
					: buildPath("index", sort, period + "/")).buildUpon();
		}
		if (!query.tags().isEmpty()) {
			ArrayList<String> ids = new ArrayList<>();
			for (var tag : query.tags()) ids.add(tag.id());
			uri.appendQueryParameter("tags", String.join(",", ids));
		}
		return uri.build();
	}
	Uri createAllImagesUri(String threadNumber) {
		return buildPath("thread", threadNumber, "allimages/");
	}

	@Override public Uri createThreadUri(String boardName, String threadNumber) {
		return buildPath("thread", threadNumber);
	}
	@Override public Uri createPostUri(String boardName, String threadNumber, String postNumber) {
		return createThreadUri(boardName, threadNumber).buildUpon().fragment(postNumber).build();
	}
	@Override public String createAttachmentForcedName(Uri fileUri) {
		if (isChanHostOrRelative(fileUri) && "a_cimg".equals(fileUri.getLastPathSegment())) {
			String query = fileUri.getQuery();
			if (query != null) return query.startsWith("h=") ? query.substring(2).replace("&", "")
					: query.replace("&", "");
		}
		return null;
	}
}

package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import chan.content.ChanLocator;
import chan.content.model.Attachment;
import chan.content.model.FileAttachment;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.model.PostNumber;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

public final class VichanModelMapper {
	public interface MediaResolver {
		Media resolve(ChanLocator locator, String board, String postNumber, String mediaId, String extension,
				String thumbnail, boolean hasThumbnail, boolean spoiler, boolean spoilerKnown);
	}

	public record Media(Uri file, Uri thumbnail, boolean spoiler) {}

	private VichanModelMapper() {}

	public static Posts readCatalogEntry(JSONObject starter, ChanLocator locator, String boardName, MediaResolver mediaResolver) throws JSONException {
		String threadNumber = readNumber(starter);
		return threadPreview(starter, Collections.singletonList(readPost(starter, locator, boardName,
				threadNumber, true, mediaResolver)), true);
	}

	public static Posts readPreview(JSONArray posts, ChanLocator locator, String boardName, MediaResolver mediaResolver) throws JSONException {
		JSONObject starter = posts.getJSONObject(0);
		return threadPreview(starter, readPosts(posts, locator, boardName, readNumber(starter), mediaResolver), false);
	}

	private static Posts threadPreview(JSONObject starter, List<Post> posts, boolean catalog) {
		int omitted = starter.optInt("omitted_posts", -1);
		int replies = starter.optInt("replies", -1);
		long observed = (long) posts.size() - 1 + Math.max(0, omitted);
		if (!starter.has("replies") && !catalog && omitted >= 0) replies = observed <= Integer.MAX_VALUE ? (int) observed : -1;
		boolean countValid = replies >= posts.size() - 1 && (catalog || omitted < 0 || replies == observed)
				&& (!starter.has("omitted_posts") || omitted >= 0) && replies < Integer.MAX_VALUE;
		int originalFiles = posts.get(0).getAttachmentsCount();
		int visibleReplyFiles = 0;
		for (int i = 1; i < posts.size(); i++) visibleReplyFiles += posts.get(i).getAttachmentsCount();
		// Both sites export the preview's visible and omitted reply files separately, including in the catalog.
		int replyFiles = starter.optInt("images", catalog ? -1 : visibleReplyFiles);
		int omittedFiles = starter.optInt("omitted_images", omitted > 0 ? -1 : 0);
		long filesCount = (long) originalFiles + replyFiles + omittedFiles;
		Posts result = new Posts(posts);
		if (countValid) result.addPostsCount(replies + 1);
		if (replyFiles >= visibleReplyFiles && omittedFiles >= 0 && filesCount <= Integer.MAX_VALUE) {
			result.addFilesCount((int) filesCount);
		}
		return result;
	}

	public static ArrayList<Post> readPosts(JSONArray entries, ChanLocator locator, String boardName,
			String threadNumber, MediaResolver mediaResolver) throws JSONException {
		if (entries.length() == 0) {
			throw new JSONException("Thread has no original post");
		}
		ArrayList<Post> posts = new ArrayList<>(entries.length());
		long previous = 0;
		for (int i = 0; i < entries.length(); i++) {
			Post post = readPost(entries.getJSONObject(i), locator, boardName, threadNumber, i == 0, mediaResolver);
			long number = Long.parseLong(post.getPostNumber());
			if (number <= previous) throw new JSONException("Post numbers are not strictly increasing");
			previous = number;
			posts.add(post);
		}
		return posts;
	}

	static ArrayList<Post> readFullThread(JSONArray entries, ItalianChanLocator locator, String board, String thread,
			MediaResolver resolver)
			throws JSONException {
		JSONObject original = entries.getJSONObject(0);
		if (original.has("omitted_posts") && original.getInt("omitted_posts") != 0
				|| original.has("omitted_images") && original.getInt("omitted_images") != 0
				|| original.has("replies") && original.getInt("replies") != entries.length() - 1) {
			throw new JSONException("Incomplete thread response");
		}
		ArrayList<Post> posts = readPosts(entries, locator, board, thread, resolver);
		if (original.has("images")) {
			int images = 0;
			for (int i = 1; i < posts.size(); i++) images += posts.get(i).getAttachmentsCount();
			if (original.getInt("images") != images) throw new JSONException("Thread file count disagrees with full response");
		}
		return posts;
	}

	static boolean hasRegressedTail(List<Post> posts, String lastPostNumber) {
		PostNumber last = PostNumber.parseNullable(lastPostNumber);
		return last != null && !posts.isEmpty()
				&& PostNumber.parseOrThrow(posts.get(posts.size() - 1).getPostNumber()).compareTo(last) < 0;
	}

	static boolean isSuspiciousReduction(List<Post> posts, String lastPostNumber, int cachedCount) {
		return hasRegressedTail(posts, lastPostNumber)
				|| cachedCount - posts.size() >= 6 && (long) posts.size() * 2 < cachedCount;
	}

	private static String readNumber(JSONObject value) throws JSONException {
		String raw = value.getString("no");
		if (!raw.matches("[1-9][0-9]{0,9}")) throw new JSONException("Invalid post number");
		long number = Long.parseLong(raw);
		if (number <= 0 || number > Integer.MAX_VALUE) {
			throw new JSONException("Invalid post number");
		}
		return Long.toString(number);
	}

	private static Post readPost(JSONObject value, ChanLocator locator, String boardName,
			String threadNumber, boolean original, MediaResolver mediaResolver) throws JSONException {
		String number = readNumber(value);
		if (original ? !threadNumber.equals(number) || !"0".equals(value.optString("resto"))
				: !threadNumber.equals(value.optString("resto")) || threadNumber.equals(number)) {
			throw new JSONException("Post does not belong to the requested thread");
		}
		String email = value.optString("email");
		boolean diochan = locator instanceof ItalianChanLocator.Diochan;
		boolean sage = "sage".equalsIgnoreCase(email) || diochan && "salvia".equalsIgnoreCase(email);
		boolean archived = flag(value, "archived");
		Post post = new Post().setPostNumber(number).setThreadNumber(threadNumber)
				.setParentPostNumber(original ? null : threadNumber)
				.setTimestamp(value.optLong("time") * 1000L)
				.setName(StringUtils.clearHtml(value.optString("name")).trim())
				.setSubject(StringUtils.clearHtml(value.optString("sub")).trim())
				.setComment(normalizeComment(value.optString("com"), locator, boardName, threadNumber))
				.setIdentifier(value.optString("id")).setTripcode(value.optString("trip"))
				.setCapcode(value.optString("capcode")).setSage(sage)
				.setEmail(sage || !diochan && "rabbia".equals(email) ? null : email)
				.setSticky(flag(value, "sticky")).setArchived(archived)
				.setClosed(archived || flag(value, "locked") || flag(value, "closed"))
				.setCyclical(flag(value, "cyclical"));
		ArrayList<Attachment> attachments = new ArrayList<>();
		addAttachment(attachments, value, locator, boardName, number, mediaResolver);
		JSONArray extra = value.optJSONArray("extra_files");
		if (extra != null) {
			for (int i = 0; i < extra.length(); i++) {
				JSONObject file = extra.optJSONObject(i);
				if (file != null) {
					addAttachment(attachments, file, locator, boardName, number, mediaResolver);
				}
			}
		}
		String embed = safeEmbeddedLink(value.optString("embed"));
		String displayedComment = StringUtils.emptyIfNull(post.getComment());
		if (embed != null && !displayedComment.contains(embed)) {
			post.setComment(displayedComment + (displayedComment.isEmpty() ? "" : "<br>")
					+ new Element("a").attr("href", embed).text(embed).outerHtml());
		}
		if (!diochan && "rabbia".equals(email)) {
			displayedComment = StringUtils.emptyIfNull(post.getComment());
			post.setComment("<b>RABBIA!</b>" + (displayedComment.isEmpty() ? "" : "<br>" + displayedComment));
		}
		return post.setAttachments(attachments);
	}

	static String normalizeComment(String comment, ChanLocator locator, String board, String thread) {
		if (comment.contains("href=")) {
			Uri base = locator.safe(false).createThreadUri(board, thread);
			if (base != null) {
				Document document = Jsoup.parseBodyFragment(comment, base.toString());
				document.outputSettings().prettyPrint(false);
				for (Element link : document.select("a[href]")) {
					String absolute = link.absUrl("href");
					Uri uri = Uri.parse(absolute);
					if (locator.isChanHost(uri.getHost())) {
						link.attr("href", absolute);
						String targetBoard = locator.safe(false).getBoardName(uri);
						if (targetBoard != null && !board.equals(targetBoard) && link.text().matches(">>[0-9]+")) {
							link.text(">>>/" + targetBoard + "/" + link.text().substring(2));
						}
					}
				}
				comment = document.body().html();
			}
		}
		return StringUtils.linkify(comment);
	}

	static String safeEmbeddedLink(String html) {
		for (Element element : Jsoup.parseBodyFragment(html).select("iframe[src], a[href]")) {
			String raw = element.hasAttr("src") ? element.attr("src") : element.attr("href");
			Uri uri = Uri.parse(raw.startsWith("//") ? "https:" + raw : raw);
			if (!"https".equals(uri.getScheme()) && !"http".equals(uri.getScheme())) continue;
			String host = uri.getHost();
			if (host == null || uri.getUserInfo() != null || uri.getPort() != -1) continue;
			if (host.equals("www.youtube-nocookie.com") || host.equals("youtube-nocookie.com")) {
				if (uri.getPath() != null && uri.getPath().matches("/embed/[A-Za-z0-9_-]{11}")) {
					return "https://www.youtube.com/watch?v=" + uri.getLastPathSegment();
				}
			} else if (Set.of("www.youtube.com", "youtube.com", "youtu.be", "vimeo.com", "player.vimeo.com",
					"soundcloud.com", "w.soundcloud.com", "open.spotify.com").contains(host)) {
				return uri.toString();
			}
		}
		return null;
	}

	private static void addAttachment(ArrayList<Attachment> attachments, JSONObject file,
			ChanLocator locator, String boardName, String postNumber, MediaResolver mediaResolver) {
		String mediaId = file.optString("tim");
		String extension = file.optString("ext");
		if (flag(file, "filedeleted") || flag(file, "pending_approval")) {
			return;
		}
		boolean spoiler = flag(file, "spoiler") || "spoiler".equals(file.optString("thumb"));
		boolean spoilerKnown = file.has("spoiler") && !file.isNull("spoiler") || spoiler;
		Media media = mediaResolver.resolve(locator, boardName, postNumber, mediaId, extension, file.optString("thumb"),
				file.optInt("tn_w") > 0 && file.optInt("tn_h") > 0, spoiler, spoilerKnown);
		if (media == null) return;
		String name = StringUtils.clearHtml(file.optString("filename"));
		attachments.add(new FileAttachment().setFileUri(locator, media.file())
				.setThumbnailUri(locator, media.thumbnail())
				.setOriginalName(StringUtils.isEmpty(name) ? null
						: StringUtils.getNormalizedOriginalName(name, media.file().getLastPathSegment()))
				.setSize(Math.max(0, file.optInt("fsize")))
				.setWidth(Math.max(0, file.optInt("w"))).setHeight(Math.max(0, file.optInt("h")))
				.setSpoiler(media.spoiler()));
	}

	private static boolean flag(JSONObject value, String name) {
		return value.optBoolean(name) || value.optInt(name) != 0;
	}
}

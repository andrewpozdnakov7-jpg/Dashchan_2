package com.mishiranu.dashchan.chan.vichan;

import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import chan.content.ApiException;
import chan.content.ChanConfiguration;
import chan.content.ChanPerformer;
import chan.content.InvalidResponseException;
import chan.content.model.Board;
import chan.content.model.BoardCategory;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.http.HttpException;
import chan.http.MultipartEntity;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.HttpValidator;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.model.ErrorItem;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.util.NetworkActivityDiagnostics;

// Based on piguet's Italian board integration in Dashchan_Ultra PR #1 (GPL-3.0).
public class ItalianChanPerformer extends ChanPerformer {
	private record BoardEntry(String section, Board board) {}

	@Override
	public ReadBoardsResult onReadBoards(ReadBoardsData data) throws HttpException, InvalidResponseException {
		ItalianChanLocator locator = ItalianChanLocator.get(this);
		Uri home = locator.buildPath();
		HttpResponse response = new HttpRequest(home, data).perform();
		ArrayList<BoardCategory> categories = readBoardCategories(response.readString(), home, locator);
		if (categories.isEmpty()) throw new InvalidResponseException();
		return new ReadBoardsResult(categories);
	}

	static ArrayList<BoardCategory> readBoardCategories(String html, Uri home, ItalianChanLocator locator) {
		LinkedHashMap<String, BoardEntry> boards = new LinkedHashMap<>();
		String section = "";
		for (Element element : Jsoup.parse(html, home.toString())
				.select(".menuitem p, .board_list_column_header, h1, h2, h3, h4, h5, h6, a[href]")) {
			if (!"a".equals(element.normalName())) {
				String heading = element.text().trim();
				if (heading.matches("(?i)SFW|NSFW|Utils|Altro|Utilit[àa]")) section = heading;
				else if (element.hasClass("board_list_column_header") || element.closest(".menuitem") != null
						|| heading.matches("(?i)Altre board|Contatti|Italiche IB")) section = "";
				continue;
			}
			Uri uri = Uri.parse(element.absUrl("href"));
			if (!locator.isBoardUri(uri) || !locator.isChanHost(uri.getHost()) || uri.getPathSegments().size() != 1) {
				continue;
			}
			String name = locator.getBoardName(uri);
			if (section.isEmpty()) continue;
			String label = element.text().trim();
			String title = element.attr("title").trim();
			if (label.equals("/" + name + "/") && element.parent() != null
					&& "li".equals(element.parent().normalName())) label = element.parent().text();
			if (title.isEmpty() && !label.startsWith("/" + name + "/")) continue;
			if (label.startsWith("/" + name + "/") && label.length() > name.length() + 2) {
				title = label.substring(name.length() + 2).replaceFirst("^\\s*[-–—:•]?\\s*", "");
			}
			boards.putIfAbsent(name, new BoardEntry(section, new Board(name, title)));
		}
		LinkedHashMap<String, ArrayList<Board>> sections = new LinkedHashMap<>();
		for (BoardEntry entry : boards.values()) {
			sections.computeIfAbsent(entry.section(), key -> new ArrayList<>()).add(entry.board());
		}
		ArrayList<BoardCategory> categories = new ArrayList<>();
		for (var sectionEntry : sections.entrySet()) {
			categories.add(new BoardCategory(sectionEntry.getKey(), sectionEntry.getValue()));
		}
		return categories;
	}

	@Override
	public ReadThreadsResult onReadThreads(ReadThreadsData data) throws HttpException, InvalidResponseException {
		ItalianChanLocator locator = ItalianChanLocator.get(this);
		Uri endpoint = locator.createThreadsApiUri(data.boardName, data.pageNumber);
		HttpResponse response = new HttpRequest(endpoint, data)
				.setValidator(data.validator).perform();
		validateResponseRoute(locator, endpoint, response);
		HttpValidator validator = response.getValidator();
		try {
			ArrayList<Posts> threads = new ArrayList<>();
			HashSet<String> seen = new HashSet<>();
			String body = response.readString();
			if (data.isCatalog()) {
				JSONArray pages = new JSONArray(body);
				VichanModelMapper.MediaResolver resolver = readMediaResolver(locator, pages,
						locator.createBoardUri(data.boardName, data.pageNumber), data);
				boolean sequential = true;
				for (int i = 0; i < pages.length(); i++) {
					JSONObject page = pages.getJSONObject(i);
					sequential &= page.optInt("page", -1) == i;
					JSONArray entries = page.getJSONArray("threads");
					for (int j = 0; j < entries.length(); j++) {
						Posts thread = VichanModelMapper.readCatalogEntry(entries.getJSONObject(j), locator,
								data.boardName, resolver);
						if (seen.add(thread.getThreadNumber())) threads.add(thread);
					}
				}
				if (sequential && pages.length() > 0 && !threads.isEmpty()) {
					ItalianChanConfiguration.get(this).storePagesCount(data.boardName, pages.length());
				}
			} else {
				JSONArray entries = new JSONObject(body).getJSONArray("threads");
				VichanModelMapper.MediaResolver resolver = readMediaResolver(locator, entries,
						locator.createBoardUri(data.boardName, data.pageNumber), data);
				for (int i = 0; i < entries.length(); i++) {
					Posts thread = VichanModelMapper.readPreview(entries.getJSONObject(i).getJSONArray("posts"), locator,
							data.boardName, resolver);
					if (seen.add(thread.getThreadNumber())) threads.add(thread);
				}
			}
			return new ReadThreadsResult(threads).setValidator(validator);
		} catch (JSONException e) {
			NetworkActivityDiagnostics.event("italian_board_invalid source=" + get().name, false);
			throw new InvalidResponseException();
		}
	}

	@Override
	public ReadPostsResult onReadPosts(ReadPostsData data) throws HttpException, InvalidResponseException {
		ItalianChanLocator locator = ItalianChanLocator.get(this);
		Uri endpoint = locator.createThreadApiUri(data.boardName, data.threadNumber);
		HttpResponse response = new HttpRequest(endpoint, data)
				.setValidator(data.validator).perform();
		validateResponseRoute(locator, endpoint, response);
		try {
			JSONArray entries = new JSONObject(response.readString()).getJSONArray("posts");
			ArrayList<Post> posts = VichanModelMapper.readFullThread(entries, locator, data.boardName, data.threadNumber,
					ItalianChanLocator::resolveMedia);
			int cachedCount = data.lastPostNumber != null ? PagesDatabase.getInstance().getExistingPostCount(
					new PagesDatabase.ThreadKey(get().name, data.boardName, data.threadNumber)) : 0;
			if (VichanModelMapper.isSuspiciousReduction(posts, data.lastPostNumber, cachedCount)) {
				NetworkActivityDiagnostics.event("italian_thread_reduced source=" + get().name + " retry=true", false);
				response = new HttpRequest(endpoint, data).perform();
				validateResponseRoute(locator, endpoint, response);
				entries = new JSONObject(response.readString()).getJSONArray("posts");
				posts = VichanModelMapper.readFullThread(entries, locator, data.boardName, data.threadNumber,
						ItalianChanLocator::resolveMedia);
				if (VichanModelMapper.isSuspiciousReduction(posts, data.lastPostNumber, cachedCount)
						&& !entries.getJSONObject(0).has("replies")) {
					throw new JSONException("Thread shrank without a complete reply count");
				}
			}
			HttpValidator validator = response.getValidator();
			if (VichanMediaIndex.needsHtml(entries)) {
				VichanModelMapper.MediaResolver resolver = readMediaResolver(locator, entries,
						locator.createThreadUri(data.boardName, data.threadNumber), data);
				posts = VichanModelMapper.readFullThread(entries, locator, data.boardName, data.threadNumber, resolver);
			}
			return new ReadPostsResult(posts).setFullThread(true).setValidator(validator);
		} catch (JSONException e) {
			NetworkActivityDiagnostics.event("italian_thread_invalid source=" + get().name, false);
			throw new InvalidResponseException();
		}
	}

	private VichanModelMapper.MediaResolver readMediaResolver(ItalianChanLocator locator, Object json, Uri html,
			HttpRequest.Preset data) throws HttpException {
		if (!VichanMediaIndex.needsHtml(json)) return ItalianChanLocator::resolveMedia;
		data.getHolder().setMayResolveFirewallBlock(false);
		try {
			HttpResponse response = new HttpRequest(html, data).perform();
			validateResponseRoute(locator, html, response);
			return VichanMediaIndex.read(response.readString(), html, locator);
		} catch (InvalidResponseException | HttpException e) {
			if (data.getHolder().isInterrupted() && e instanceof HttpException httpException) throw httpException;
			NetworkActivityDiagnostics.event("italian_media_metadata_unavailable source=" + get().name, false);
			return new VichanMediaIndex();
		}
	}

	@Override
	public ReadSearchPostsResult onReadSearchPosts(ReadSearchPostsData data) throws HttpException, InvalidResponseException {
		if (data.pageNumber != 0) return new ReadSearchPostsResult();
		ItalianChanLocator locator = ItalianChanLocator.get(this);
		Uri endpoint = locator.buildQuery("search.php", "search", data.searchQuery, "board", data.boardName);
		HttpResponse response = new HttpRequest(endpoint, data).perform();
		validateResponseRoute(locator, endpoint, response);
		return new ReadSearchPostsResult(VichanSearchParser.read(response.readString(), endpoint, locator, data.boardName));
	}

	@Override
	public SendPostResult onSendPost(SendPostData data) throws HttpException, ApiException, InvalidResponseException {
		ItalianChanLocator locator = ItalianChanLocator.get(this);
		ItalianChanConfiguration configuration = ItalianChanConfiguration.get(this);
		boolean newThread = data.threadNumber == null;
		boolean diochan = locator instanceof ItalianChanLocator.Diochan;
		ChanConfiguration.Posting posting = configuration.obtainPostingConfiguration(data.boardName, newThread);
		if (!configuration.obtainBoardConfiguration(data.boardName).allowPosting) {
			throw new ApiException(ApiException.SEND_ERROR_NO_ACCESS);
		}
		int attachmentCount = data.attachments != null ? data.attachments.length : 0;
		validatePostingFiles(diochan, data.boardName, newThread, attachmentCount);
		if (attachmentCount == 0 && StringUtils.isEmptyOrWhitespace(data.comment)) {
			throw new ApiException(ApiException.SEND_ERROR_EMPTY_COMMENT);
		}
		boolean spoiler = data.optionSpoiler;
		if (data.attachments != null) {
			for (SendPostData.Attachment attachment : data.attachments) {
				validateAttachment(configuration, posting, attachment, diochan);
				spoiler |= attachment.optionSpoiler;
			}
		}

		Uri page = newThread ? locator.createBoardUri(data.boardName, 0)
				: locator.createThreadUri(data.boardName, data.threadNumber);
		if (!isSiteUri(page, locator)) throw new InvalidResponseException();
		data.getHolder().setMayResolveFirewallBlock(false);
		HttpResponse pageResponse = new HttpRequest(page, data).setSuccessOnly(false).perform();
		Uri formPage;
		String html;
		try {
			if (pageResponse.getResponseCode() == HttpURLConnection.HTTP_NOT_FOUND) {
				throw new ApiException(newThread ? ApiException.SEND_ERROR_NO_BOARD : ApiException.SEND_ERROR_NO_THREAD);
			}
			pageResponse.checkResponseCode();
			formPage = validateResponseRoute(locator, page, pageResponse);
			html = pageResponse.readString();
		} finally {
			pageResponse.cleanupAndDisconnect();
		}
		VecchiochanForms.Posting form = VecchiochanForms.readPosting(html, formPage, locator,
				data.boardName, data.threadNumber);

		Map<String, String> fields = form.fields(data.name, data.email, data.subject, data.comment,
				data.password, spoiler, data.optionSage);
		MultipartEntity entity = new MultipartEntity();
		for (Map.Entry<String, String> entry : fields.entrySet()) {
			entity.add(entry.getKey(), entry.getValue() != null ? entry.getValue() : "");
		}
		List<String> fileFields = form.fileFields(attachmentCount);
		if (data.attachments != null) {
			for (int i = 0; i < data.attachments.length; i++) {
				data.attachments[i].addToEntity(entity, fileFields.get(i));
			}
		}

		PostingLocation location;
		try {
			HttpResponse response = new HttpRequest(form.action(), data).setPostMethod(entity)
					.addHeader("Referer", formPage.toString()).setSuccessOnly(false)
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
			try {
				location = readPostingLocation(locator, formPage, form.action(), response,
						data.boardName, data.threadNumber);
			} finally {
				response.cleanupAndDisconnect();
			}
		} catch (InvalidResponseException e) {
			throw unknownPostingResult(configuration);
		} catch (HttpException e) {
			if (!data.getHolder().isInterrupted() && isUnconfirmedRequest(e)) {
				throw unknownPostingResult(configuration);
			}
			throw e;
		}
		if (location.confirmOnThread()) {
			try {
				verifyPostedMessage(data, locator, location);
			} catch (InvalidResponseException e) {
				throw unknownPostingResult(configuration);
			} catch (HttpException e) {
				if (data.getHolder().isInterrupted()) throw e;
				throw unknownPostingResult(configuration);
			}
		}
		return new SendPostResult(location.thread(), newThread ? null : location.post());
	}

	static void validatePostingFiles(boolean diochan, String board, boolean newThread, int count) throws ApiException {
		if (count < 0 || count > ItalianChanConfiguration.attachmentLimit(diochan, board, newThread)) {
			throw new ApiException(ApiException.SEND_ERROR_FILES_TOO_MANY);
		}
		if (count == 0 && ItalianChanConfiguration.requiresAttachment(diochan, board, newThread)) {
			throw new ApiException(ApiException.SEND_ERROR_EMPTY_FILE);
		}
	}

	@Override
	public SendDeletePostsResult onSendDeletePosts(SendDeletePostsData data)
			throws HttpException, ApiException, InvalidResponseException {
		return VichanDeletion.send(ItalianChanLocator.get(this), ItalianChanConfiguration.get(this), data);
	}

	private static void validateAttachment(ItalianChanConfiguration configuration, ChanConfiguration.Posting posting,
			SendPostData.Attachment attachment, boolean diochan) throws ApiException {
		String mime = attachment.getMimeType();
		if (!posting.attachmentMimeTypes.contains(mime)) {
			throw new ApiException(ApiException.SEND_ERROR_FILE_NOT_SUPPORTED);
		}
		long size = attachment.getSize();
		if (size <= 0L) throw new ApiException(ApiException.SEND_ERROR_EMPTY_FILE);
		if (size > ItalianChanConfiguration.MAX_ATTACHMENT_BYTES) {
			throw new ApiException(ApiException.SEND_ERROR_FILE_TOO_BIG);
		}
		if (!mime.startsWith("video/")) return;
		int limit = ItalianChanConfiguration.maxVideoSeconds(diochan);
		try (ParcelFileDescriptor descriptor = attachment.fileHolder.openFileDescriptor();
				MediaMetadataRetriever retriever = new MediaMetadataRetriever()) {
			retriever.setDataSource(descriptor.getFileDescriptor());
			String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
			if (duration != null && Long.parseLong(duration) > limit * 1000L) {
				throw new ApiException(configuration.getResources().getString(R.string.italian_attachment_duration, limit));
			}
		} catch (IOException | RuntimeException e) {
			// Leave validation to the board when the device cannot obtain video metadata.
		}
	}

	static boolean isUnconfirmedRequest(HttpException e) {
		ErrorItem.Type type = e.getErrorItemAndHandle().type;
		return type == ErrorItem.Type.READ_TIMEOUT || type == ErrorItem.Type.CONNECTION_RESET
				|| type == ErrorItem.Type.EMPTY_RESPONSE || (type == ErrorItem.Type.DOWNLOAD && e.isSocketException())
				|| e.getResponseCode() >= 500;
	}

	private static ApiException unknownPostingResult(ItalianChanConfiguration configuration) {
		return new ApiException(configuration.getResources().getString(R.string.italian_posting_outcome_unknown));
	}

	record PostingLocation(String thread, String post, boolean confirmOnThread) {}

	private static PostingLocation readPostingLocation(ItalianChanLocator locator, Uri page, Uri action,
			HttpResponse response, String board, String thread)
			throws HttpException, ApiException, InvalidResponseException {
		int code = response.getResponseCode();
		if (isCompletionRedirect(code)) {
			return validatePostingLocation(locator, resolveRedirect(action, response), board, thread, null);
		}
		if (code >= 500 || (code >= 300 && code < 400)) throw new InvalidResponseException();
		JSONObject json = null;
		try {
			json = new JSONObject(response.readString());
		} catch (JSONException ignored) {
			// HTTP rejection and an unrecognized success response have different meanings.
		} catch (HttpException e) {
			if (code >= 400) throw e;
			throw new InvalidResponseException(e);
		}
		if (json != null) {
			if (json.optBoolean("banned")) throw new ApiException(ApiException.SEND_ERROR_BANNED);
			Object error = json.opt("error");
			if (error instanceof String message && !message.isEmpty()) throw mapPostingError(message);
			if (Boolean.TRUE.equals(error)) {
				if (code >= 400) response.checkResponseCode();
				throw new InvalidResponseException();
			}
		}
		if (code >= 400) response.checkResponseCode();
		return parsePostingLocation(locator, page, board, thread, json);
	}

	static PostingLocation parsePostingLocation(ItalianChanLocator locator, Uri page,
			String board, String thread, JSONObject json) throws InvalidResponseException {
		if (json == null) throw new InvalidResponseException();
		String id = json.optString("id").trim();
		if (!isPostNumber(id)) throw new InvalidResponseException();
		return validatePostingLocation(locator, resolveLocation(page, json.optString("redirect")), board, thread, id);
	}

	static boolean isCompletionRedirect(int code) {
		return code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
				|| code == HttpURLConnection.HTTP_SEE_OTHER;
	}

	static Uri resolveRedirect(Uri action, HttpResponse response) throws InvalidResponseException {
		for (Map.Entry<String, List<String>> header : response.getHeaderFields().entrySet()) {
			if ("Location".equalsIgnoreCase(header.getKey()) && !header.getValue().isEmpty()) {
				return resolveLocation(action, header.getValue().get(0));
			}
		}
		return response.getRedirectedUri();
	}

	static Uri resolveLocation(Uri base, String location) throws InvalidResponseException {
		if (StringUtils.isEmptyOrWhitespace(location)) throw new InvalidResponseException();
		try {
			URI url = URI.create(base.toString()).resolve(location.trim()).normalize();
			return Uri.parse(url.toASCIIString());
		} catch (IllegalArgumentException e) {
			throw new InvalidResponseException(e);
		}
	}

	static PostingLocation validatePostingLocation(ItalianChanLocator locator, Uri target,
			String board, String thread, String id) throws InvalidResponseException {
		if (!isSiteUri(target, locator) || !Objects.equals(board, locator.getBoardName(target))) {
			throw new InvalidResponseException();
		}
		if (locator.isBoardUri(target) && isPostNumber(id)) {
			// Vichan can return the board index instead of the thread after a successful post.
			return new PostingLocation(thread != null ? thread : id, id, true);
		}
		String resultThread = locator.getThreadNumber(target);
		String fragmentPost = locator.getPostNumber(target);
		if (!isPostNumber(resultThread) || !locator.isThreadUri(target)
				|| (thread != null && !thread.equals(resultThread))
				|| (thread == null && id != null && !id.equals(resultThread))
				|| (thread == null && fragmentPost != null && !fragmentPost.equals(resultThread))
				|| (id != null && fragmentPost != null && !id.equals(fragmentPost))) {
			throw new InvalidResponseException();
		}
		String post = thread == null ? resultThread : id != null ? id : fragmentPost;
		if (!isPostNumber(post) || (thread != null && post.equals(thread))) throw new InvalidResponseException();
		return new PostingLocation(resultThread, post, false);
	}

	static boolean isPostNumber(String number) {
		return number != null && number.matches("[1-9][0-9]{0,17}");
	}

	private static void verifyPostedMessage(SendPostData data, ItalianChanLocator locator, PostingLocation location)
			throws HttpException, InvalidResponseException {
		Uri endpoint = locator.createThreadApiUri(data.boardName, location.thread());
		HttpResponse response = new HttpRequest(endpoint, data).perform();
		try {
			validateResponseRoute(locator, endpoint, response);
			if (containsPostedMessage(new JSONObject(response.readString()), location)) return;
		} catch (JSONException e) {
			throw new InvalidResponseException(e);
		} finally {
			response.cleanupAndDisconnect();
		}
		throw new InvalidResponseException();
	}

	static boolean containsPostedMessage(JSONObject result, PostingLocation location) throws JSONException {
		JSONArray posts = result.getJSONArray("posts");
		JSONObject op = posts.optJSONObject(0);
		if (op == null || !location.thread().equals(op.optString("no"))) return false;
		for (int i = 0; i < posts.length(); i++) {
			JSONObject post = posts.getJSONObject(i);
			if (location.post().equals(post.optString("no"))) {
				return i == 0 || location.thread().equals(post.optString("resto"));
			}
		}
		return false;
	}

	static boolean isSiteUri(Uri uri, ItalianChanLocator locator) {
		return uri != null && "https".equalsIgnoreCase(uri.getScheme()) && uri.getHost() != null
				&& locator.isChanHost(uri.getHost()) && uri.getUserInfo() == null
				&& (uri.getPort() == -1 || uri.getPort() == 443);
	}

	private static ApiException mapPostingError(String message) {
		String normalized = message.toLowerCase(Locale.ROOT);
		if (normalized.contains("bann")) return new ApiException(ApiException.SEND_ERROR_BANNED);
		if (normalized.contains("captcha")) return new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		if (normalized.contains("troppo veloce") || normalized.contains("troppo spesso")
				|| normalized.contains("flood") || normalized.contains("aspetta") || normalized.contains("attendi")) {
			return new ApiException(ApiException.SEND_ERROR_TOO_FAST);
		}
		if (normalized.contains("troppo corto") || normalized.contains("corpo del testo")
				|| normalized.contains("messaggio vuoto") || normalized.contains("testo vuoto")) {
			return new ApiException(ApiException.SEND_ERROR_EMPTY_COMMENT);
		}
		if (normalized.contains("troppo grande") || normalized.contains("troppo pesante")
				|| normalized.contains("dimensione massima") || normalized.contains("file troppo")) {
			return new ApiException(ApiException.SEND_ERROR_FILE_TOO_BIG);
		}
		if (normalized.contains("tipo di file") || normalized.contains("formato")
				|| normalized.contains("non supportato")) {
			return new ApiException(ApiException.SEND_ERROR_FILE_NOT_SUPPORTED);
		}
		return new ApiException(message);
	}

	static Uri validateResponseRoute(ItalianChanLocator locator, Uri expected, HttpResponse response)
			throws InvalidResponseException {
		var requested = response.getRequestedUris();
		Uri actual = requested.isEmpty() ? null : requested.get(requested.size() - 1);
		if (!isSiteUri(actual, locator) || response.getResponseCode() != HttpURLConnection.HTTP_OK) {
			throw new InvalidResponseException();
		}
		String path = expected.getPath();
		boolean samePath = path.equals(actual.getPath());
		if (!samePath && locator.isBoardUri(expected) && expected.getPathSegments().size() == 1) {
			String root = "/" + locator.getBoardName(expected);
			samePath = root.equals(actual.getPath()) || (root + "/").equals(actual.getPath())
					|| (root + "/index.html").equals(actual.getPath());
		}
		if (!samePath || !Objects.equals(expected.getQuery(), actual.getQuery())) {
			throw new InvalidResponseException();
		}
		return actual;
	}
}

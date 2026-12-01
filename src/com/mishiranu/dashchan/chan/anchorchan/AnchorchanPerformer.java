package com.mishiranu.dashchan.chan.anchorchan;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.util.Base64;
import chan.content.ApiException;
import chan.content.ChanPerformer;
import chan.content.InvalidResponseException;
import chan.content.model.Board;
import chan.content.model.BoardCategory;
import chan.content.model.FileAttachment;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.http.HttpException;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.HttpValidator;
import chan.http.MultipartEntity;
import chan.http.SimpleEntity;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.model.PostNumber;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

public class AnchorchanPerformer extends ChanPerformer {
	private static final String SESSION = "session";
	private static final String BOARD = "board";
	private static final String THREAD = "thread";
	private static final String CAPTCHA_IMAGE_PREFIX = "data:image/png;base64,";
	private final ConcurrentHashMap<String, String> boardCursors = new ConcurrentHashMap<>();

	@Override
	public ReadBoardsResult onReadBoards(ReadBoardsData data) throws HttpException, InvalidResponseException {
		HttpResponse response = new HttpRequest(get().locator.buildPath("api", "board", "list"), data).perform();
		try {
			JSONArray boards = readJson(response).getJSONArray("boards");
			ArrayList<Board> result = new ArrayList<>();
			for (int i = 0; i < boards.length(); i++) {
				JSONObject board = boards.getJSONObject(i);
				String name = board.getString("dir");
				if (name.matches("[a-z0-9]+")) {
					storePostingOptions(name, board);
					result.add(new Board(name, board.optString("name", name)));
				}
			}
			return new ReadBoardsResult(new BoardCategory(null, result));
		} catch (JSONException e) {
			throw new InvalidResponseException(e);
		}
	}

	@Override
	public ReadThreadsResult onReadThreads(ReadThreadsData data) throws HttpException, InvalidResponseException {
		try {
			String board = data.boardName;
			int page = Math.max(0, data.pageNumber) + 1;
			String cursor = page > 1 ? boardCursors.get(board) : null;
			if (page > 1 && cursor == null) cursor = loadCursor(board, data);
			HttpResponse response = requestBoard(board, page, cursor, data, page == 1 ? data.validator : null);
			HttpValidator validator = response.getValidator();
			JSONObject json = readJson(response);
			JSONObject pagination = json.getJSONObject("pagination");
			// The API restarts from the first batch if the server-side cursor expired.
			if (page > 1 && !cursor.equals(pagination.getString("cursor"))) {
				cursor = loadCursor(board, data);
				response = requestBoard(board, page, cursor, data, null);
				validator = response.getValidator();
				json = readJson(response);
				pagination = json.getJSONObject("pagination");
			}
			if (pagination.getInt("page") != page
					|| (page > 1 && !cursor.equals(pagination.getString("cursor")))) {
				throw new InvalidResponseException();
			}
			if (page == 1) boardCursors.put(board, pagination.getString("cursor"));
			JSONObject boardInfo = json.getJSONObject("board");
			if (!board.equals(boardInfo.getString("dir"))) throw new InvalidResponseException();
			storePostingOptions(board, boardInfo);
			get().configuration.storeBoardTitle(board, boardInfo.optString("name"));
			get().configuration.storeBoardDescription(board, boardInfo.optString("description"));
			get().configuration.storePagesCount(board, page + (pagination.getBoolean("hasMore") ? 1 : 0));
			JSONArray rows = json.getJSONArray("threads");
			ArrayList<Posts> threads = new ArrayList<>();
			for (int i = 0; i < rows.length(); i++) {
				JSONObject row = rows.getJSONObject(i);
				JSONObject thread = row.getJSONObject("thread");
				JSONObject first = row.getJSONObject("opPost");
				JSONArray replies = row.getJSONArray("lastPosts");
				threads.add(new Posts(readThread(thread, first, replies, 0))
						.addPostsCount(1 + replies.length() + Math.max(0, row.optInt("skippedPosts"))));
			}
			return new ReadThreadsResult(threads).setValidator(validator);
		} catch (JSONException | IllegalArgumentException e) {
			throw new InvalidResponseException(e);
		}
	}

	private String loadCursor(String board, ReadThreadsData data) throws HttpException, JSONException {
		String cursor = readJson(requestBoard(board, 1, null, data, null))
				.getJSONObject("pagination").getString("cursor");
		boardCursors.put(board, cursor);
		return cursor;
	}

	private HttpResponse requestBoard(String board, int page, String cursor, ReadThreadsData data,
			HttpValidator validator) throws HttpException {
		Uri.Builder uri = get().locator.buildQuery("api/board", "dir", board, "page", Integer.toString(page))
				.buildUpon();
		if (cursor != null) uri.appendQueryParameter("cursor", cursor);
		return new HttpRequest(uri.build(), data).setValidator(validator).perform();
	}

	@Override
	public ReadPostsResult onReadPosts(ReadPostsData data) throws HttpException, InvalidResponseException {
		Uri uri = get().locator.buildQuery("api/thread", "thread", data.threadNumber);
		HttpResponse response = new HttpRequest(uri, data).setValidator(data.validator).perform();
		HttpValidator validator = response.getValidator();
		try {
			JSONObject json = readJson(response);
			JSONObject thread = json.getJSONObject("thread");
			JSONObject board = json.getJSONObject("board");
			if (!data.threadNumber.equals(thread.getString("id"))
					|| !data.boardName.equals(board.getString("dir"))) {
				throw new InvalidResponseException();
			}
			storePostingOptions(data.boardName, board);
			JSONArray rows = json.getJSONArray("posts");
			JSONObject first = rows.getJSONObject(0);
			if (!first.optBoolean("isOpPost")) throw new InvalidResponseException();
			return new ReadPostsResult(readThread(thread, first, rows, 1))
					.setValidator(validator).setFullThread(true);
		} catch (JSONException | IllegalArgumentException e) {
			throw new InvalidResponseException(e);
		}
	}

	private void storePostingOptions(String boardName, JSONObject board) {
		if (board.has(AnchorchanConfiguration.TEXT_ONLY)) {
			get().configuration.set(boardName, AnchorchanConfiguration.TEXT_ONLY,
					board.optBoolean(AnchorchanConfiguration.TEXT_ONLY));
		}
		if (board.has(AnchorchanConfiguration.SAGE)) {
			get().configuration.set(boardName, AnchorchanConfiguration.SAGE,
					board.optBoolean(AnchorchanConfiguration.SAGE));
		}
	}

	@Override
	public ReadCaptchaResult onReadCaptcha(ReadCaptchaData data) throws HttpException, InvalidResponseException {
		if (data.mayShowLoadButton) return new ReadCaptchaResult(CaptchaState.NEED_LOAD, null);
		data.holder.setMayResolveFirewallBlock(false);
		CaptchaData captcha = new CaptchaData();
		captcha.put(BOARD, data.boardName);
		captcha.put(THREAD, data.threadNumber);
		try {
			HttpResponse response = new HttpRequest(get().locator.buildPath("api", "captcha"), data)
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
			updateSession(captcha, response);
			JSONObject json = readJson(response);
			String challenge = json.getString("captcha");
			String image = json.getString("image");
			if (challenge.isEmpty() || captcha.get(SESSION) == null || !image.startsWith(CAPTCHA_IMAGE_PREFIX)) {
				throw new InvalidResponseException();
			}
			byte[] bytes = Base64.decode(image.substring(CAPTCHA_IMAGE_PREFIX.length()), Base64.DEFAULT);
			Bitmap bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
			if (bitmap == null) throw new InvalidResponseException();
			captcha.put(CaptchaData.CHALLENGE, challenge);
			return new ReadCaptchaResult(CaptchaState.CAPTCHA, captcha).setImage(bitmap);
		} catch (JSONException | IllegalArgumentException e) {
			throw new InvalidResponseException(e);
		}
	}

	@Override
	public SendPostResult onSendPost(SendPostData data) throws HttpException, InvalidResponseException, ApiException {
		CaptchaData captcha = data.captchaData;
		String answer = captcha != null ? captcha.get(CaptchaData.INPUT) : null;
		if (captcha == null || answer == null || answer.trim().isEmpty() || captcha.get(SESSION) == null
				|| captcha.get(CaptchaData.CHALLENGE) == null || !Objects.equals(data.boardName, captcha.get(BOARD))
				|| !Objects.equals(data.threadNumber, captcha.get(THREAD))) {
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}
		int fileCount = data.attachments != null ? data.attachments.length : 0;
		if (fileCount > AnchorchanConfiguration.MAX_ATTACHMENTS) {
			throw new ApiException(ApiException.SEND_ERROR_FILES_TOO_MANY);
		}
		for (int i = 0; i < fileCount; i++) {
			if (data.attachments[i].getSize() > AnchorchanConfiguration.MAX_ATTACHMENT_BYTES) {
				throw new ApiException(ApiException.SEND_ERROR_FILE_TOO_BIG);
			}
		}
		String message = StringUtils.emptyIfNull(data.comment);
		if (message.trim().isEmpty() && fileCount == 0) throw new ApiException(ApiException.SEND_ERROR_EMPTY_COMMENT);
		data.getHolder().setMayResolveFirewallBlock(false);
		try {
			boolean reply = data.threadNumber != null;
			String parent = reply ? readReplyParent(data) : null;
			String challenge = captcha.get(CaptchaData.CHALLENGE);
			Uri check = get().locator.buildQuery("api/captcha", "captcha", challenge, "answer", answer.trim(),
					SESSION, captcha.get(SESSION));
			JSONObject validated = readPostingJson(postingRequest(check, data).perform(), captcha);
			if (!validated.optBoolean("ok") || !challenge.equals(validated.optString("captcha"))) {
				throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
			}
			JSONArray images = new JSONArray();
			for (int i = 0; i < fileCount; i++) {
				Uri upload = get().locator.buildQuery("api/attachment/upload", SESSION, captcha.get(SESSION));
				MultipartEntity entity = new MultipartEntity();
				data.attachments[i].addToEntity(entity, "file");
				JSONObject result = readPostingJson(postingRequest(upload, data).setPostMethod(entity).perform(), captcha);
				String reason = result.optString("reason");
				if (!result.optBoolean("ok") && !reason.isEmpty()) throw new ApiException(reason);
				checkPostingResult(result);
				String token = result.getJSONObject("attachment").getString("token");
				if (token.isEmpty()) throw new InvalidResponseException();
				images.put(token);
			}
			Uri endpoint = get().locator.buildQuery(reply ? "api/thread/reply" : "api/thread/create",
					reply ? "parent" : "board", reply ? parent : data.boardName,
					SESSION, captcha.get(SESSION));
			JSONObject body = new JSONObject().put("message", message).put("sage", data.optionSage)
					.put("images", images).put("captcha", challenge);
			SimpleEntity entity = new SimpleEntity();
			entity.setContentType("application/json; charset=utf-8");
			entity.setData(body.toString());
			JSONObject result = readPostingJson(postingRequest(endpoint, data).setPostMethod(entity).perform(), captcha);
			checkPostingResult(result);
			JSONObject post = result.getJSONObject("post");
			String thread = post.getString("threadId");
			if (!data.boardName.equals(post.getString("boardDir")) || (reply && !data.threadNumber.equals(thread))) {
				throw new InvalidResponseException();
			}
			return new SendPostResult(thread, post.getString("id"));
		} catch (JSONException | IllegalArgumentException e) {
			throw new InvalidResponseException(e);
		}
	}

	private String readReplyParent(SendPostData data) throws HttpException, JSONException, InvalidResponseException,
			ApiException {
		Uri uri = get().locator.buildQuery("api/thread", "thread", data.threadNumber);
		JSONObject json = readJson(new HttpRequest(uri, data).setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform());
		JSONObject thread = json.getJSONObject("thread");
		JSONObject first = json.getJSONArray("posts").getJSONObject(0);
		String parent = first.getString("id");
		if (!data.threadNumber.equals(thread.getString("id"))
				|| !data.boardName.equals(json.getJSONObject("board").getString("dir"))
				|| !first.optBoolean("isOpPost") || PostNumber.parseNullable(parent) == null) {
			throw new InvalidResponseException();
		}
		if (thread.optBoolean("isLocked")) throw new ApiException(ApiException.SEND_ERROR_CLOSED);
		return parent;
	}

	private static HttpRequest postingRequest(Uri uri, HttpRequest.Preset preset) {
		return new HttpRequest(uri, preset).setSuccessOnly(false).setRedirectHandler(HttpRequest.RedirectHandler.NONE);
	}

	private static void updateSession(CaptchaData captcha, HttpResponse response) {
		for (var header : response.getHeaderFields().entrySet()) {
			if ("X-Session".equalsIgnoreCase(header.getKey()) && !header.getValue().isEmpty()) {
				String session = header.getValue().get(0);
				if (!session.isEmpty()) captcha.put(SESSION, session);
				return;
			}
		}
	}

	private static JSONObject readPostingJson(HttpResponse response, CaptchaData captcha) throws HttpException,
			JSONException, ApiException {
		int status = response.getResponseCode();
		updateSession(captcha, response);
		JSONObject result;
		try {
			result = readJson(response);
		} catch (JSONException e) {
			if (status >= 300) throw new HttpException(status, null);
			throw e;
		}
		JSONObject details = result.optJSONObject("details");
		if (details != null && "captcha".equals(details.optString("require"))) {
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}
		if (status >= 300 && !result.has("reason")) throw new HttpException(status, null);
		return result;
	}

	private static void checkPostingResult(JSONObject result) throws ApiException, InvalidResponseException {
		if (result.optBoolean("ok")) return;
		int error;
		switch (result.optString("reason")) {
			case "deleted": error = ApiException.SEND_ERROR_NO_THREAD; break;
			case "locked": error = ApiException.SEND_ERROR_CLOSED; break;
			case "post_timeout":
			case "thread_timeout":
			case "global_timeout": error = ApiException.SEND_ERROR_TOO_FAST; break;
			case "ban": error = ApiException.SEND_ERROR_BANNED; break;
			case "spamlist": error = ApiException.SEND_ERROR_SPAM_LIST; break;
			case "gimme_media": error = ApiException.SEND_ERROR_EMPTY_FILE; break;
			case "textboard": error = ApiException.SEND_ERROR_FILE_NOT_SUPPORTED; break;
			case "registerRequired":
			case "tor_disabled":
			case "blockRu": error = ApiException.SEND_ERROR_NO_ACCESS; break;
			case "form": error = ApiException.SEND_ERROR_FIELD_TOO_LONG; break;
			default: throw new InvalidResponseException();
		}
		throw new ApiException(error);
	}

	private static JSONObject readJson(HttpResponse response) throws HttpException, JSONException {
		return new JSONObject(response.readString());
	}

	private ArrayList<Post> readThread(JSONObject thread, JSONObject first, JSONArray rows, int firstReply)
			throws JSONException {
		String threadId = thread.getString("id");
		String original = first.getString("id");
		Set<String> postIds = new HashSet<>();
		postIds.add(original);
		for (int i = firstReply; i < rows.length(); i++) postIds.add(rows.getJSONObject(i).getString("id"));
		Post op = readPost(threadId, original, first, postIds).setSubject(thread.optString("title"))
				.setSticky(thread.optBoolean("isPinned")).setClosed(thread.optBoolean("isLocked"))
				.setBumpLimitReached(thread.optBoolean("isBumpLimitReached"));
		ArrayList<Post> posts = new ArrayList<>();
		posts.add(op);
		for (int i = firstReply; i < rows.length(); i++) {
			posts.add(readPost(threadId, original, rows.getJSONObject(i), postIds));
		}
		Collections.sort(posts);
		return posts;
	}

	private Post readPost(String thread, String original, JSONObject item, Set<String> postIds)
			throws JSONException {
		String number = item.getString("id");
		String parent = item.optString("parentId", "");
		JSONObject identity = item.optJSONObject("identity");
		Post post = new Post().setPostNumber(number).setThreadNumber(thread)
				.setParentPostNumber(original.equals(number) ? null : original)
				.setTimestamp(item.optLong("date") * 1000L).setSage(item.optBoolean("sage"))
				.setCommentMarkup(item.optString("message", ""))
				.setComment(readComment(original, parent, item.optString("messageHtml", ""), postIds));
		if (identity != null) {
			post.setName(identity.optString("name")).setIdentifier(identity.optString("address"));
		}
		JSONArray files = item.optJSONArray("attachments");
		ArrayList<FileAttachment> attachments = new ArrayList<>();
		for (int i = 0; files != null && i < files.length(); i++) {
			JSONObject file = files.getJSONObject(i);
			if (file.optBoolean("isDeleted")) continue;
			JSONObject images = file.optJSONObject("images");
			if (images == null) continue;
			JSONObject source = images.optJSONObject("original");
			if (source == null) continue;
			Uri uri = mediaUri(source);
			if (uri == null) continue;
			Uri thumbUri = mediaUri(images.optJSONObject("thumb_200px"));
			if (thumbUri == null) thumbUri = mediaUri(images.optJSONObject("thumb_100px"));
			int size = (int) Math.min(Integer.MAX_VALUE, Math.max(0, source.optDouble("size_kb", 0) * 1024));
			attachments.add(new FileAttachment().setFileUri(get().locator, uri)
					.setThumbnailUri(get().locator, thumbUri).setOriginalName(source.optString("name"))
					.setSize(size).setWidth(source.optInt("width")).setHeight(source.optInt("height")));
		}
		return post.setAttachments(attachments);
	}

	private static String readComment(String original, String parent, String html, Set<String> postIds) {
		Element body = Jsoup.parseBodyFragment(html).body();
		body.ownerDocument().outputSettings().prettyPrint(false);
		for (Element link : body.select("a[data-post]:not([href])")) {
			String target = link.attr("data-post");
			if (postIds.contains(target)) link.attr("href", "#" + target);
		}
		if (!parent.equals(original) && PostNumber.parseNullable(parent) != null) {
			Element link = body.prependElement("div").appendElement("a").text(">>" + parent);
			link.attr("href", "#" + parent);
		}
		return body.html();
	}

	private Uri mediaUri(JSONObject image) {
		String url = image != null ? image.optString("url") : "";
		if (url.isEmpty()) return null;
		Uri uri = Uri.parse(url.startsWith("//") ? "https:" + url : url);
		String scheme = uri.getScheme();
		return (scheme == null || "https".equals(scheme) || "http".equals(scheme))
				&& ((AnchorchanLocator) get().locator).isAttachmentUri(uri) ? uri : null;
	}
}

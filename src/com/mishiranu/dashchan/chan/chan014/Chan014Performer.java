package com.mishiranu.dashchan.chan.chan014;

import android.graphics.Bitmap;
import android.net.Uri;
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
import chan.http.UrlEncodedEntity;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.model.PostNumber;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

public class Chan014Performer extends ChanPerformer {
	private static final String SESSION_COOKIE = "PHPSESSID";
	private static final String BOARD = "board";
	private static final String THREAD = "replythread";
	private static final String IMAGE_CAPTCHA = "imageCaptcha";
	private static final String MAX_FILE_SIZE = "MAX_FILE_SIZE";
	private static final String NO_FILE = "nofile";
	private static final String POSTING_OPTIONS = "postingOptions";
	private static final Pattern SIZE = Pattern.compile("\\(([0-9]+(?:[.,][0-9]+)?)\\s*([KMG]?B)\\b",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern OMITTED = Pattern.compile("^\\s*([0-9]+)\\D+(?:\\s([0-9]+)\\D+)?$");
	private static final Pattern PAGE = Pattern.compile("([0-9]+)\\.html");
	private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.uuuu HH:mm:ss", Locale.ROOT);
	private static final ZoneId SERVER_ZONE = ZoneId.of("Europe/Moscow");

	private Chan014Locator locator() {
		return (Chan014Locator) get().locator;
	}

	@Override
	public ReadBoardsResult onReadBoards(ReadBoardsData data) throws HttpException, InvalidResponseException {
		Uri uri = locator().createBoardUri("b", 0);
		Document document = readDocument(new HttpRequest(uri, data).perform(), uri);
		ArrayList<Board> boards = new ArrayList<>();
		Element navigation = document.selectFirst(".navbar");
		if (navigation == null) throw new InvalidResponseException();
		for (Element link : navigation.select("a[title][href]")) {
			Uri target = Uri.parse(link.absUrl("href"));
			String board = locator().getBoardName(target);
			if (board == null || !locator().isBoardUri(target)) continue;
			String title = link.attr("title");
			String prefix = "/" + board + "/";
			if (title.startsWith(prefix)) title = title.substring(prefix.length()).trim();
			boards.add(new Board(board, title));
		}
		if (boards.isEmpty()) throw new InvalidResponseException();
		storePostingOptions("b", null, findPostingForm(document, "b", null));
		return new ReadBoardsResult(new BoardCategory(null, boards));
	}

	@Override
	public ReadThreadsResult onReadThreads(ReadThreadsData data) throws HttpException, InvalidResponseException {
		Uri uri = locator().createBoardUri(data.boardName, data.pageNumber);
		HttpResponse response = new HttpRequest(uri, data).setValidator(data.validator).perform();
		HttpValidator validator = response.getValidator();
		Document document = readDocument(response, uri);
		storePostingOptions(data.boardName, null, findPostingForm(document, data.boardName, null));
		if (data.isCatalog()) {
			return new ReadThreadsResult(readCatalog(document, data.boardName)).setValidator(validator);
		}
		if (document.selectFirst("#delform") == null) throw new InvalidResponseException();
		ArrayList<Posts> threads = new ArrayList<>();
		for (Element row : document.select("#delform .thrdcntnr")) {
			String thread = readNumber(row.selectFirst(".reflink .numlink"));
			if (thread == null) throw new InvalidResponseException();
			ArrayList<Post> preview = readThread(row, thread);
			int files = 0;
			int skipped = 0;
			for (Post post : preview) files += post.getAttachmentsCount();
			Matcher omitted = OMITTED.matcher(text(row, ".omittedposts"));
			if (omitted.matches()) {
				skipped = count(omitted.group(1));
				files += count(omitted.group(2));
			}
			threads.add(new Posts(preview).addPostsCount(preview.size() + skipped).addFilesCount(files));
		}
		int lastPage = data.pageNumber;
		for (Element link : document.select(".pgnmrs a[href]")) {
			Uri target = Uri.parse(link.absUrl("href"));
			String segment = target.getLastPathSegment();
			if (segment != null && data.boardName.equals(locator().getBoardName(target))) {
				Matcher matcher = PAGE.matcher(segment);
				if (matcher.matches()) lastPage = Math.max(lastPage, count(matcher.group(1)));
			}
		}
		get().configuration.storePagesCount(data.boardName, lastPage + 1);
		return new ReadThreadsResult(threads).setValidator(validator);
	}

	@Override
	public ReadPostsResult onReadPosts(ReadPostsData data) throws HttpException, InvalidResponseException {
		Uri uri = locator().createThreadUri(data.boardName, data.threadNumber);
		HttpResponse response = new HttpRequest(uri, data).setValidator(data.validator).perform();
		HttpValidator validator = response.getValidator();
		Document document = readDocument(response, uri);
		Element row = document.getElementById("thread" + data.threadNumber + data.boardName);
		if (row == null || !row.hasClass("thrdcntnr")) throw new InvalidResponseException();
		ArrayList<Post> posts = readThread(row, data.threadNumber);
		posts.get(0).setClosed(document.getElementById("postform") == null);
		storePostingOptions(data.boardName, data.threadNumber, findPostingForm(document, data.boardName, data.threadNumber));
		return new ReadPostsResult(posts).setValidator(validator).setFullThread(true);
	}

	@Override
	public ReadCaptchaResult onReadCaptcha(ReadCaptchaData data) throws HttpException, InvalidResponseException {
		if (data.mayShowLoadButton) return new ReadCaptchaResult(CaptchaState.NEED_LOAD, null);
		Uri page = postingPage(data.boardName, data.threadNumber);
		data.holder.setMayResolveFirewallBlock(false);
		CaptchaData captcha = new CaptchaData();
		captcha.put(BOARD, data.boardName);
		captcha.put(THREAD, replyThread(data.threadNumber));
		HttpResponse response = new HttpRequest(page, data).setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
		updatePostingSession(response, captcha);
		Element form = findPostingForm(readDocument(response, page), data.boardName, data.threadNumber);
		if (form == null) throw new InvalidResponseException();
		captcha.put(MAX_FILE_SIZE, attribute(form, "input[name=MAX_FILE_SIZE]", "value"));
		captcha.put(NO_FILE, Boolean.toString(hasPostingInput(form, NO_FILE)));
		captcha.put(POSTING_OPTIONS, Integer.toString(storePostingOptions(data.boardName, data.threadNumber, form)));
		Element image = form.selectFirst("img#captchaimage[src]");
		if (image == null && form.selectFirst("input[name=captcha], input[name=faptcha]") == null) {
			return new ReadCaptchaResult(CaptchaState.SKIP, captcha);
		}
		Uri captchaUri = locator().buildPath("captcha.php");
		if (image == null || form.selectFirst("input[name=captcha]") == null
				|| !captchaUri.equals(Uri.parse(image.absUrl("src")))) {
			throw new InvalidResponseException();
		}
		HttpResponse imageResponse = postingRequest(captchaUri, data, page, captcha).perform();
		updatePostingSession(imageResponse, captcha);
		Bitmap bitmap = imageResponse.readBitmap();
		if (bitmap == null || captcha.get(SESSION_COOKIE) == null) throw new InvalidResponseException();
		captcha.put(IMAGE_CAPTCHA, "true");
		return new ReadCaptchaResult(CaptchaState.CAPTCHA, captcha).setImage(bitmap);
	}

	@Override
	public SendPostResult onSendPost(SendPostData data) throws HttpException, InvalidResponseException, ApiException {
		Uri endpoint = postingEndpoint(data.boardName);
		Uri page = postingPage(data.boardName, data.threadNumber);
		boolean newThread = data.threadNumber == null;
		CaptchaData captcha = data.captchaData;
		if (captcha == null || !Objects.equals(data.boardName, captcha.get(BOARD))
				|| !replyThread(data.threadNumber).equals(captcha.get(THREAD)) || captcha.get(POSTING_OPTIONS) == null) {
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}
		boolean needsCaptcha = Boolean.parseBoolean(captcha.get(IMAGE_CAPTCHA));
		String answer = captcha.get(CaptchaData.INPUT);
		if (needsCaptcha && (answer == null || answer.trim().isEmpty() || captcha.get(SESSION_COOKIE) == null)) {
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}
		int fileCount = data.attachments != null ? data.attachments.length : 0;
		if (fileCount > 1) throw new ApiException(ApiException.SEND_ERROR_FILES_TOO_MANY);
		String message = StringUtils.emptyIfNull(data.comment);
		if (message.trim().isEmpty() && fileCount == 0) throw new ApiException(ApiException.SEND_ERROR_EMPTY_COMMENT);
		boolean allowNoFile = Boolean.parseBoolean(captcha.get(NO_FILE));
		if (newThread && fileCount == 0 && !allowNoFile) {
			throw new ApiException(ApiException.SEND_ERROR_EMPTY_FILE, ApiException.FLAG_KEEP_CAPTCHA);
		}
		int options = count(captcha.get(POSTING_OPTIONS));
		MultipartEntity body = new MultipartEntity();
		body.add("board", data.boardName);
		body.add("replythread", replyThread(data.threadNumber));
		if ((options & Chan014Configuration.OPTION_NAME) != 0) body.add("name", StringUtils.emptyIfNull(data.name));
		body.add("email", "");
		body.add("em", "");
		body.add("subject", StringUtils.emptyIfNull(data.subject));
		body.add("message", message);
		body.add("postpassword", StringUtils.emptyIfNull(data.password));
		body.add("noko", "on");
		if (data.optionSage && (options & Chan014Configuration.OPTION_SAGE) != 0) body.add("sage", "on");
		if (needsCaptcha) body.add("captcha", answer.trim());
		if (fileCount != 0) {
			long limit = fileSizeLimit(captcha.get(MAX_FILE_SIZE));
			if (limit > 0) {
				if (data.attachments[0].getSize() > limit) throw new ApiException(ApiException.SEND_ERROR_FILE_TOO_BIG);
				body.add(MAX_FILE_SIZE, Long.toString(limit));
			}
			data.attachments[0].addToEntity(body, "imagefile");
			if ((options & Chan014Configuration.OPTION_FILE_SPOILER) != 0
					&& (data.attachments[0].optionSpoiler || data.optionSpoiler)) body.add("spoiler", "on");
		} else if (newThread) {
			body.add(NO_FILE, "on");
		}
		data.getHolder().setMayResolveFirewallBlock(false);
		HttpResponse response = postingRequest(endpoint, data, page, captcha).setSuccessOnly(false)
				.setPostMethod(body).perform();
		return readPostResult(response, endpoint, data);
	}

	@Override
	public SendDeletePostsResult onSendDeletePosts(SendDeletePostsData data)
			throws HttpException, ApiException, InvalidResponseException {
		if (StringUtils.isEmpty(data.password)) throw new ApiException(ApiException.DELETE_ERROR_PASSWORD);
		if (data.postNumbers.size() != 1) throw new InvalidResponseException();

		Chan014Locator locator = locator();
		Uri endpoint = locator.buildPath("board.php");
		Uri page = locator.createThreadUri(data.boardName, data.threadNumber);
		UrlEncodedEntity body = new UrlEncodedEntity("board", data.boardName, "delete[]", data.postNumbers.get(0),
				"postpassword", data.password, "deletepost", "1");
		if (data.optionFilesOnly) body.add("fileonly", "on");
		data.getHolder().setMayResolveFirewallBlock(false);
		HttpResponse response = new HttpRequest(endpoint, data).addHeader("Referer", page.toString())
				.setPostMethod(body).setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
		Document result = readDocument(response, endpoint);
		// Flower Bus Engine adds a board refresh only when deletion succeeds.
		Element refresh = result.selectFirst("meta[http-equiv=refresh]");
		if (refresh != null && ("1;url=" + data.boardName).equals(refresh.attr("content"))) {
			return new SendDeletePostsResult();
		}
		String message = result.body().text().toLowerCase(Locale.ROOT);
		if (message.contains("incorrect password") || message.contains("неверный пароль")
				|| message.contains("неправильный пароль")) {
			throw new ApiException(ApiException.DELETE_ERROR_PASSWORD);
		}
		if (message.contains("already doesn't have an image")) {
			throw new ApiException(ApiException.DELETE_ERROR_NOT_FOUND);
		}
		throw new InvalidResponseException();
	}

	private Element findPostingForm(Document document, String boardName, String threadNumber)
			throws InvalidResponseException {
		Element form = document.getElementById("postform");
		if (form == null || !postingEndpoint(boardName).equals(Uri.parse(form.absUrl("action")))
				|| !boardName.equals(attribute(form, "input[name=board]", "value"))
				|| !replyThread(threadNumber).equals(attribute(form, "input[name=replythread]", "value"))) return null;
		return form;
	}

	private int storePostingOptions(String boardName, String threadNumber, Element form) {
		if (form == null) return 0;
		int options = 0;
		if (hasPostingInput(form, "name")) options |= Chan014Configuration.OPTION_NAME;
		if (hasPostingInput(form, "sage")) options |= Chan014Configuration.OPTION_SAGE;
		if (hasPostingInput(form, "spoiler")) options |= Chan014Configuration.OPTION_FILE_SPOILER;
		((Chan014Configuration) get().configuration).storePostingOptions(boardName, threadNumber == null, options);
		return options;
	}

	private static boolean hasPostingInput(Element form, String name) {
		return form.selectFirst("input[name=" + name + "]:not([type=hidden]):not([disabled])") != null;
	}

	private SendPostResult readPostResult(HttpResponse response, Uri endpoint, SendPostData data)
			throws HttpException, ApiException, InvalidResponseException {
		int status = response.getResponseCode();
		Uri target = response.getRedirectedUri();
		if (target != null) {
			response.cleanupAndDisconnect();
		} else {
			Document document = readDocument(response, endpoint);
			Element heading = document.selectFirst("h1");
			String error = text(document, "h2");
			if (heading != null && "Error".equalsIgnoreCase(heading.text()) && !error.isEmpty()) {
				String lower = error.toLowerCase(Locale.ROOT);
				if (lower.contains("captcha") || lower.contains("\u043a\u0430\u043f\u0447")) {
					throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
				}
				throw new ApiException(error);
			}
			if (status >= 400) throw new HttpException(status, null);
			throw new InvalidResponseException();
		}
		if (status != 302 || !"https".equals(target.getScheme()) || !endpoint.getHost().equals(target.getHost())
				|| !locator().isThreadUri(target) || !data.boardName.equals(locator().getBoardName(target))) {
			throw new InvalidResponseException();
		}
		String thread = locator().getThreadNumber(target);
		if (data.threadNumber != null && !data.threadNumber.equals(thread)) throw new InvalidResponseException();
		String post = data.threadNumber == null ? thread : locator().getPostNumber(target);
		return new SendPostResult(thread, post);
	}

	private Uri postingEndpoint(String board) throws InvalidResponseException {
		if (board == null || !board.matches("[a-z0-9]+")) throw new InvalidResponseException();
		return locator().buildPath("board.php").buildUpon().encodedQuery(board).build();
	}

	private Uri postingPage(String board, String thread) {
		return thread != null ? locator().createThreadUri(board, thread) : locator().createBoardUri(board, 0);
	}

	private static String replyThread(String thread) {
		return thread != null ? thread : "0";
	}

	private static void updatePostingSession(HttpResponse response, CaptchaData captcha) {
		String session = response.getCookieValue(SESSION_COOKIE);
		if (session != null && !session.isEmpty()) captcha.put(SESSION_COOKIE, session);
	}

	private static HttpRequest postingRequest(Uri uri, HttpRequest.Preset preset, Uri page, CaptchaData captcha) {
		return new HttpRequest(uri, preset).setRedirectHandler(HttpRequest.RedirectHandler.NONE)
				.addHeader("Referer", page.toString()).addCookie(SESSION_COOKIE, captcha.get(SESSION_COOKIE));
	}

	private static long fileSizeLimit(String limit) throws InvalidResponseException {
		if (limit == null || limit.isEmpty()) return 0;
		try {
			return Long.parseLong(limit);
		} catch (NumberFormatException e) {
			throw new InvalidResponseException(e);
		}
	}

	private ArrayList<Posts> readCatalog(Document document, String board) throws InvalidResponseException {
		Element catalog = document.selectFirst(".cataloglist");
		if (catalog == null) throw new InvalidResponseException();
		ArrayList<Posts> result = new ArrayList<>();
		for (Element link : catalog.select("a[href]:has(> .catalogthread)")) {
			Uri target = Uri.parse(link.absUrl("href"));
			String thread = locator().getThreadNumber(target);
			if (!board.equals(locator().getBoardName(target)) || PostNumber.parseNullable(thread) == null) continue;
			Post post = new Post().setPostNumber(thread).setThreadNumber(thread)
					.setSubject(text(link, ".catalogsubject")).setComment(html(link, ".catalogmsg"));
			Element image = link.selectFirst(".catalogpic img[src]");
			Uri thumbnail = image != null ? attachmentUri(image.absUrl("src")) : null;
			if (thumbnail != null) {
				post.setAttachments(new FileAttachment().setThumbnailUri(get().locator, thumbnail));
			}
			result.add(new Posts(post).addPostsCount(1 + count(text(link, ".catalogposts"))));
		}
		return result;
	}

	private ArrayList<Post> readThread(Element row, String thread) throws InvalidResponseException {
		ArrayList<Post> posts = new ArrayList<>();
		posts.add(readPost(row, thread, thread, true));
		for (Element reply : row.select("div.reply[id]")) {
			String number = readNumber(reply.selectFirst(".reflink .numlink"));
			if (number == null) throw new InvalidResponseException();
			posts.add(readPost(reply, thread, number, false));
		}
		return posts;
	}

	private Post readPost(Element element, String thread, String number, boolean opening)
			throws InvalidResponseException {
		Element comment = element.selectFirst("> .postbody > blockquote");
		if (comment == null || !comment.id().equals("post" + number)) throw new InvalidResponseException();
		Element label = element.selectFirst("> label");
		String email = label != null ? attribute(label, "a[href^=mailto:]", "href") : "";
		if (!email.isEmpty()) email = email.substring("mailto:".length());
		Post post = new Post().setPostNumber(number).setThreadNumber(thread)
				.setParentPostNumber(opening ? null : thread).setComment(comment.html());
		if (label != null) {
			post.setSubject(text(label, ".filetitle")).setName(text(label, ".postername"))
					.setTripcode(text(label, ".postertrip")).setEmail(email).setSage("sage".equalsIgnoreCase(email))
					.setTimestamp(timestamp(text(label, ".time")));
		}
		ArrayList<FileAttachment> files = new ArrayList<>();
		for (Element entry : element.select("> .attachment")) {
			Element original = entry.selectFirst(".filesize a[href]");
			Uri file = original != null ? attachmentUri(original.absUrl("href")) : null;
			if (file == null) continue;
			Element image = entry.selectFirst("a.imglink");
			FileAttachment attachment = new FileAttachment().setFileUri(get().locator, file)
					.setOriginalName(original.text()).setSize(size(text(entry, ".filesize")));
			if (image != null) {
				attachment.setThumbnailUri(get().locator, attachmentUri(image.absUrl("data-thumb-src")))
						.setWidth(count(image.attr("data-full-width"))).setHeight(count(image.attr("data-full-height")));
			}
			files.add(attachment);
		}
		return post.setAttachments(files);
	}

	private Uri attachmentUri(String url) {
		if (url.isEmpty()) return null;
		Uri uri = Uri.parse(url);
		return ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme()))
				&& locator().isAttachmentUri(uri) ? uri : null;
	}

	private static Document readDocument(HttpResponse response, Uri uri) throws HttpException {
		Document document = Jsoup.parse(response.readString(), uri.toString());
		document.outputSettings().prettyPrint(false);
		return document;
	}

	private static String readNumber(Element link) {
		String number = link != null ? link.text().trim() : null;
		return PostNumber.parseNullable(number) != null ? number : null;
	}

	private static String text(Element element, String selector) {
		Element child = element.selectFirst(selector);
		return child != null ? child.text() : "";
	}

	private static String html(Element element, String selector) {
		Element child = element.selectFirst(selector);
		return child != null ? child.html() : "";
	}

	private static String attribute(Element element, String selector, String name) {
		Element child = element.selectFirst(selector);
		return child != null ? child.attr(name) : "";
	}

	private static int count(String value) {
		if (value == null || value.isEmpty()) return 0;
		try {
			return Math.max(0, Integer.parseInt(value));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static long timestamp(String value) {
		try {
			return LocalDateTime.parse(value.replaceFirst("\\s*\\([^)]*\\)\\s*", " "), DATE)
					.atZone(SERVER_ZONE).toInstant().toEpochMilli();
		} catch (DateTimeParseException e) {
			return 0L;
		}
	}

	private static int size(String value) {
		Matcher matcher = SIZE.matcher(value);
		if (!matcher.find()) return 0;
		double multiplier = switch (matcher.group(2).toUpperCase(Locale.ROOT)) {
			case "GB" -> 1024d * 1024 * 1024;
			case "MB" -> 1024d * 1024;
			case "KB" -> 1024d;
			default -> 1d;
		};
		return (int) Math.min(Integer.MAX_VALUE, Double.parseDouble(matcher.group(1).replace(',', '.')) * multiplier);
	}
}

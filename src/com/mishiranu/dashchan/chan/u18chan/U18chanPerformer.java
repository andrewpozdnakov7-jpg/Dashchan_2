package com.mishiranu.dashchan.chan.u18chan;

import android.net.Uri;
import chan.content.ApiException;
import chan.content.ChanPerformer;
import chan.content.InvalidResponseException;
import chan.content.model.Attachment;
import chan.content.model.Board;
import chan.content.model.BoardCategory;
import chan.content.model.EmbeddedAttachment;
import chan.content.model.FileAttachment;
import chan.content.model.Icon;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.http.HttpException;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.HttpValidator;
import chan.http.MultipartEntity;
import chan.http.UrlEncodedEntity;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.model.ErrorItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class U18chanPerformer extends ChanPerformer {
	private U18chanLocator locator() {
		return (U18chanLocator) get().locator;
	}

	private U18chanConfiguration configuration() {
		return (U18chanConfiguration) get().configuration;
	}

	@Override
	public ReadBoardsResult onReadBoards(ReadBoardsData data) throws HttpException, InvalidResponseException {
		Uri uri = locator().createHomeUri();
		HttpResponse response = attachSessionCookie(new HttpRequest(uri, data)).perform();
		updateSessionCookie(response);
		String html = response.readString();
		List<U18chanHtmlParser.ParsedBoardCategory> parsed = U18chanHtmlParser.parseBoards(html);
		if (parsed.isEmpty()) throw new InvalidResponseException();
		ArrayList<BoardCategory> categories = new ArrayList<>(parsed.size());
		for (U18chanHtmlParser.ParsedBoardCategory parsedCategory : parsed) {
			ArrayList<Board> boards = new ArrayList<>(parsedCategory.boards.size());
			for (U18chanHtmlParser.ParsedBoard parsedBoard : parsedCategory.boards) {
				boards.add(new Board(parsedBoard.boardName, parsedBoard.title));
			}
			categories.add(new BoardCategory(parsedCategory.title, boards));
		}
		return new ReadBoardsResult(categories);
	}

	@Override
	public ReadThreadsResult onReadThreads(ReadThreadsData data) throws HttpException, InvalidResponseException {
		U18chanLocator locator = locator();
		if (data.isCatalog()) {
			if (!U18chanLocator.hasIndexBoard(data.boardName)) {
				throw new InvalidResponseException();
			}
			Uri catalogUri = locator.createBoardUri(data.boardName, ReadThreadsData.PAGE_NUMBER_CATALOG);
			HttpResponse response = new HttpRequest(catalogUri, data).setValidator(data.validator).perform();
			HttpValidator validator = response.getValidator();
			List<U18chanHtmlParser.ParsedCatalogItem> items = U18chanHtmlParser.parseCatalogPage(
					response.readString(), catalogUri.toString());
			ArrayList<Posts> threads = new ArrayList<>(items.size());
			for (U18chanHtmlParser.ParsedCatalogItem item : items) {
				Post post = new Post()
						.setPostNumber(item.threadNumber)
						.setThreadNumber(item.threadNumber)
						.setSubject(item.subject);
				if (item.thumbnailUrl != null && !item.thumbnailUrl.isEmpty()) {
					Uri thumbUri = parseAttachmentUri(locator, item.thumbnailUrl);
					if (thumbUri != null) {
						post.setAttachments(new FileAttachment().setThumbnailUri(locator, thumbUri));
					}
				}
				threads.add(new Posts(post));
			}
			return new ReadThreadsResult(threads).setValidator(validator);
		}

		Uri boardUri = locator.createBoardUri(data.boardName, data.pageNumber);
		HttpResponse response = attachSessionCookie(new HttpRequest(boardUri, data).setValidator(data.validator)).perform();
		updateSessionCookie(response);
		HttpValidator validator = response.getValidator();
		U18chanHtmlParser.ParsedBoardPage page = U18chanHtmlParser.parseBoardPage(
				response.readString(), boardUri.toString(), data.boardName, data.pageNumber);
		if (page.errorMessage != null && page.threads.isEmpty()) {
			if (isNotFoundMessage(page.errorMessage)) {
				throw HttpException.createNotFoundException();
			}
			throw new InvalidResponseException();
		}
		configuration().updateBoardRules(data.boardName, page.rules);
		configuration().storePagesCount(data.boardName, page.pagesCount);

		ArrayList<Posts> threads = new ArrayList<>(page.threads.size());
		String defaultName = configuration().getDefaultName(data.boardName);
		for (U18chanHtmlParser.ParsedThreadSummary summary : page.threads) {
			ArrayList<Post> posts = new ArrayList<>(summary.posts.size());
			int visibleFiles = 0;
			for (U18chanHtmlParser.ParsedPost parsedPost : summary.posts) {
				Post post = mapPost(locator, parsedPost, defaultName);
				visibleFiles += post.getAttachmentsCount();
				posts.add(post);
			}
			if (!posts.isEmpty()) {
				threads.add(new Posts(posts)
						.addPostsCount(posts.size() + summary.omittedPosts)
						.addFilesCount(visibleFiles + summary.omittedFiles));
			}
		}
		return new ReadThreadsResult(threads).setValidator(validator);
	}

	@Override
	public ReadPostsResult onReadPosts(ReadPostsData data) throws HttpException, InvalidResponseException {
		U18chanLocator locator = locator();
		Uri threadUri = locator.createThreadUri(data.boardName, data.threadNumber);
		HttpResponse response = attachSessionCookie(new HttpRequest(threadUri, data).setValidator(data.validator)).perform();
		updateSessionCookie(response);
		HttpValidator validator = response.getValidator();
		U18chanHtmlParser.ParsedThreadPage page = U18chanHtmlParser.parseThreadPage(
				response.readString(), threadUri.toString(), data.threadNumber);
		if (page.posts.isEmpty()) {
			if (isNotFoundMessage(page.errorMessage)) {
				throw HttpException.createNotFoundException();
			}
			throw new InvalidResponseException();
		}
		configuration().updateBoardRules(data.boardName, page.rules);
		String defaultName = configuration().getDefaultName(data.boardName);
		ArrayList<Post> posts = new ArrayList<>(page.posts.size());
		for (U18chanHtmlParser.ParsedPost parsedPost : page.posts) {
			posts.add(mapPost(locator, parsedPost, defaultName));
		}
		return new ReadPostsResult(posts).setValidator(validator).setFullThread(true);
	}

	@Override
	public ReadPostsCountResult onReadPostsCount(ReadPostsCountData data)
			throws HttpException, InvalidResponseException {
		U18chanLocator locator = locator();
		Uri threadUri = locator.createThreadUri(data.boardName, data.threadNumber);
		HttpResponse response = attachSessionCookie(new HttpRequest(threadUri, data).setValidator(data.validator)).perform();
		updateSessionCookie(response);
		HttpValidator validator = response.getValidator();
		U18chanHtmlParser.ParsedThreadPage page = U18chanHtmlParser.parseThreadPage(
				response.readString(), threadUri.toString(), data.threadNumber);
		if (page.posts.isEmpty()) {
			if (isNotFoundMessage(page.errorMessage)) {
				throw HttpException.createNotFoundException();
			}
			throw new InvalidResponseException();
		}
		return new ReadPostsCountResult(page.posts.size()).setValidator(validator);
	}

	@Override
	public ReadCaptchaResult onReadCaptcha(ReadCaptchaData data) {
		return new ReadCaptchaResult(CaptchaState.SKIP, null);
	}

	@Override
	public SendPostResult onSendPost(SendPostData data) throws HttpException, ApiException, InvalidResponseException {
		U18chanLocator locator = locator();
		U18chanConfiguration configuration = configuration();
		int fileCount = data.attachments != null ? data.attachments.length : 0;
		if (fileCount > U18chanConfiguration.MAX_ATTACHMENTS) {
			throw new ApiException(ApiException.SEND_ERROR_FILES_TOO_MANY);
		}
		String comment = StringUtils.emptyIfNull(data.comment);
		if (comment.trim().isEmpty() && fileCount == 0) {
			throw new ApiException(ApiException.SEND_ERROR_EMPTY_COMMENT);
		}
		long maxFileSize = configuration.getMaxFileSize(data.boardName);
		if (data.attachments != null) {
			for (SendPostData.Attachment attachment : data.attachments) {
				if (maxFileSize > 0L && attachment.getSize() > maxFileSize) {
					throw new ApiException(ApiException.SEND_ERROR_FILE_TOO_BIG);
				}
			}
		}

		MultipartEntity entity = new MultipartEntity();
		entity.add("topicid", data.threadNumber != null ? data.threadNumber : "0");
		entity.add("editid", "0");
		// Hidden honeypot field must remain empty
		entity.add("st", "");
		entity.add("name", StringUtils.emptyIfNull(data.name));
		entity.add("email", data.optionSage ? "sage" : StringUtils.emptyIfNull(data.email));
		entity.add("subject", StringUtils.emptyIfNull(data.subject));
		entity.add("comment", comment);
		entity.add("mediaLink", "");
		entity.add("mediaWebsite", "youtube");

		boolean spoiler = data.optionSpoiler;
		if (data.attachments != null) {
			for (int i = 0; i < data.attachments.length; i++) {
				SendPostData.Attachment attachment = data.attachments[i];
				attachment.addToEntity(entity, "file" + (i + 1));
				entity.add("tags[]", "");
				if (attachment.optionSpoiler) spoiler = true;
			}
		}
		entity.add("password", StringUtils.emptyIfNull(data.password));
		if (spoiler) {
			entity.add("isSpoiler", "on");
		}

		Uri endpoint = locator.createPostSubmitUri(data.boardName);
		Uri referer = data.threadNumber != null
				? locator.createThreadUri(data.boardName, data.threadNumber)
				: locator.createBoardUri(data.boardName, 0);
		HttpResponse response;
		try {
			response = attachSessionCookie(new HttpRequest(endpoint, data))
					.addHeader("Referer", referer.toString())
					.setPostMethod(entity)
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE)
					.setSuccessOnly(false)
					.perform();
		} catch (HttpException e) {
			if (e.getErrorItemAndHandle().type == ErrorItem.Type.FIREWALL_BLOCK) {
				U18chanBrowserSession.clearStoredClearance();
			}
			throw e;
		}
		updateSessionCookie(response);

		int status = response.getResponseCode();
		Uri redirected = response.getRedirectedUri();
		if (redirected != null) {
			response.cleanupAndDisconnect();
			return resultFromTargetUri(locator, redirected, data.threadNumber);
		}

		String body = response.readString();
		String error = U18chanHtmlParser.parseErrorMessage(body);
		if (error != null) {
			throw mapSendError(error);
		}
		String refreshUrl = U18chanHtmlParser.extractRefreshUrl(body);
		if (refreshUrl != null && !refreshUrl.isEmpty()) {
			Uri target = Uri.parse(refreshUrl);
			if (target.isRelative()) target = locator.convert(target);
			return resultFromTargetUri(locator, target, data.threadNumber);
		}
		if (status >= 400) {
			throw new HttpException(status, null);
		}
		return new SendPostResult(data.threadNumber, null);
	}

	@Override
	public SendDeletePostsResult onSendDeletePosts(SendDeletePostsData data)
			throws HttpException, ApiException, InvalidResponseException {
		if (StringUtils.isEmpty(data.password)) {
			throw new ApiException(ApiException.DELETE_ERROR_PASSWORD);
		}
		U18chanLocator locator = locator();
		UrlEncodedEntity entity = new UrlEncodedEntity();
		entity.add("postID", data.threadNumber);
		for (String postNumber : data.postNumbers) {
			entity.add("post_" + postNumber, "on");
		}
		if (data.optionFilesOnly) {
			entity.add("fileOnly", "on");
		}
		entity.add("password", data.password);
		entity.add("deleteAction", "delete");

		Uri endpoint = locator.createActionUri(data.boardName, "delete");
		Uri referer = locator.createThreadUri(data.boardName, data.threadNumber);
		HttpResponse response = attachSessionCookie(new HttpRequest(endpoint, data))
				.addHeader("Referer", referer.toString())
				.setPostMethod(entity)
				.setRedirectHandler(HttpRequest.RedirectHandler.NONE)
				.setSuccessOnly(false)
				.perform();
		updateSessionCookie(response);
		if (response.getRedirectedUri() != null) {
			response.cleanupAndDisconnect();
			return new SendDeletePostsResult();
		}
		String body = response.readString();
		String error = U18chanHtmlParser.parseErrorMessage(body);
		if (error != null) {
			throw mapDeleteError(error);
		}
		if (response.getResponseCode() >= 400) {
			throw new HttpException(response.getResponseCode(), null);
		}
		return new SendDeletePostsResult();
	}

	@Override
	public SendReportPostsResult onSendReportPosts(SendReportPostsData data)
			throws HttpException, ApiException, InvalidResponseException {
		U18chanLocator locator = locator();
		UrlEncodedEntity entity = new UrlEncodedEntity();
		entity.add("postID", data.threadNumber);
		for (String postNumber : data.postNumbers) {
			entity.add("post_" + postNumber, "on");
		}
		entity.add("deleteAction", "report");
		entity.add("reportDescription", StringUtils.emptyIfNull(data.comment));

		Uri endpoint = locator.createActionUri(data.boardName, "report");
		Uri referer = locator.createThreadUri(data.boardName, data.threadNumber);
		HttpResponse response = attachSessionCookie(new HttpRequest(endpoint, data))
				.addHeader("Referer", referer.toString())
				.setPostMethod(entity)
				.setRedirectHandler(HttpRequest.RedirectHandler.NONE)
				.setSuccessOnly(false)
				.perform();
		updateSessionCookie(response);
		if (response.getRedirectedUri() != null) {
			response.cleanupAndDisconnect();
			return new SendReportPostsResult();
		}
		String body = response.readString();
		String error = U18chanHtmlParser.parseErrorMessage(body);
		if (error != null) {
			throw new ApiException(error);
		}
		if (response.getResponseCode() >= 400) {
			throw new HttpException(response.getResponseCode(), null);
		}
		return new SendReportPostsResult();
	}

	private HttpRequest attachSessionCookie(HttpRequest request) {
		String session = configuration().getCookie(U18chanBrowserSession.SESSION_COOKIE);
		if (!StringUtils.isEmpty(session)) {
			request.addCookie(U18chanBrowserSession.SESSION_COOKIE, session);
		}
		return request;
	}

	private void updateSessionCookie(HttpResponse response) {
		if (response == null) return;
		String session = response.getCookieValue(U18chanBrowserSession.SESSION_COOKIE);
		if (!StringUtils.isEmpty(session)) {
			configuration().storeCookie(U18chanBrowserSession.SESSION_COOKIE, session, null);
		}
	}

	private static Post mapPost(U18chanLocator locator, U18chanHtmlParser.ParsedPost parsed, String defaultName) {
		Post post = new Post()
				.setPostNumber(parsed.postNumber)
				.setThreadNumber(parsed.threadNumber)
				.setParentPostNumber(parsed.opening ? null : parsed.threadNumber)
				.setSubject(parsed.subject)
				.setTripcode(parsed.tripcode)
				.setCapcode(parsed.capcode)
				.setEmail(parsed.email)
				.setSage(parsed.sage)
				.setTimestamp(parsed.timestamp)
				.setSticky(parsed.sticky)
				.setClosed(parsed.closed)
				.setPosterBanned(parsed.posterBanned)
				.setComment(parsed.commentHtml);

		String boardDefault = !StringUtils.isEmpty(defaultName) ? defaultName : U18chanConfiguration.DEFAULT_NAME;
		if (parsed.name != null && !parsed.name.isEmpty() && !boardDefault.equals(parsed.name)) {
			post.setName(parsed.name);
		}

		if (!parsed.icons.isEmpty()) {
			ArrayList<Icon> icons = new ArrayList<>(parsed.icons.size());
			for (U18chanHtmlParser.ParsedIcon parsedIcon : parsed.icons) {
				Uri iconUri = parseAttachmentUri(locator, parsedIcon.url);
				if (iconUri != null) {
					icons.add(new Icon(locator, iconUri, parsedIcon.title));
				}
			}
			if (!icons.isEmpty()) {
				post.setIcons(icons);
			}
		}

		ArrayList<Attachment> attachments = new ArrayList<>();
		for (U18chanHtmlParser.ParsedFile file : parsed.files) {
			Uri fileUri = parseAttachmentUri(locator, file.fileUrl);
			if (fileUri == null) continue;
			FileAttachment attachment = new FileAttachment()
					.setFileUri(locator, fileUri)
					.setOriginalName(file.originalName)
					.setSize(file.size)
					.setWidth(file.width)
					.setHeight(file.height)
					.setSpoiler(file.spoiler);
			if (!file.spoiler && file.thumbnailUrl != null && !file.thumbnailUrl.isEmpty()) {
				Uri thumbUri = parseAttachmentUri(locator, file.thumbnailUrl);
				if (thumbUri != null) {
					attachment.setThumbnailUri(locator, thumbUri);
				}
			}
			attachments.add(attachment);
		}
		for (String embedUrl : parsed.embedUrls) {
			EmbeddedAttachment embedded = EmbeddedAttachment.obtain(embedUrl);
			if (embedded != null) {
				attachments.add(embedded);
			}
		}
		if (!attachments.isEmpty()) {
			post.setAttachments(attachments);
		}
		return post;
	}

	private static Uri parseAttachmentUri(U18chanLocator locator, String url) {
		if (url == null || url.isEmpty()) return null;
		Uri uri = Uri.parse(url);
		return locator.isAttachmentUri(uri) ? uri : null;
	}

	private static SendPostResult resultFromTargetUri(U18chanLocator locator, Uri target, String fallbackThread) {
		if (target != null && locator.isThreadUri(target)) {
			String thread = locator.getThreadNumber(target);
			String post = locator.getPostNumber(target);
			if (thread != null) {
				return new SendPostResult(thread, post != null ? post : (fallbackThread == null ? thread : null));
			}
		}
		return new SendPostResult(fallbackThread, null);
	}

	private static boolean isNotFoundMessage(String message) {
		if (message == null || message.isEmpty()) return false;
		String lower = message.toLowerCase(Locale.ROOT);
		return lower.contains("could not be found") || lower.contains("not found") || lower.contains("does not exist");
	}

	private static ApiException mapSendError(String error) {
		String lower = error.toLowerCase(Locale.ROOT);
		if (lower.contains("banned")) return new ApiException(ApiException.SEND_ERROR_BANNED);
		if (lower.contains("locked") || lower.contains("closed")) return new ApiException(ApiException.SEND_ERROR_CLOSED);
		if (lower.contains("flood") || lower.contains("wait") || lower.contains("too fast")) {
			return new ApiException(ApiException.SEND_ERROR_TOO_FAST);
		}
		if (lower.contains("too large") || lower.contains("too big") || lower.contains("file size")) {
			return new ApiException(ApiException.SEND_ERROR_FILE_TOO_BIG);
		}
		if (lower.contains("file type") || lower.contains("unsupported") || lower.contains("invalid file")) {
			return new ApiException(ApiException.SEND_ERROR_FILE_NOT_SUPPORTED);
		}
		if (lower.contains("duplicate") || lower.contains("already been uploaded") || lower.contains("file exists")) {
			return new ApiException(ApiException.SEND_ERROR_FILE_EXISTS);
		}
		if (lower.contains("must upload") || lower.contains("image is required") || lower.contains("no file")) {
			return new ApiException(ApiException.SEND_ERROR_EMPTY_FILE);
		}
		if (lower.contains("topic") && lower.contains("not found")) {
			return new ApiException(ApiException.SEND_ERROR_NO_THREAD);
		}
		return new ApiException(error);
	}

	private static ApiException mapDeleteError(String error) {
		String lower = error.toLowerCase(Locale.ROOT);
		if (lower.contains("password")) return new ApiException(ApiException.DELETE_ERROR_PASSWORD);
		if (lower.contains("not found") || lower.contains("does not exist")) {
			return new ApiException(ApiException.DELETE_ERROR_NOT_FOUND);
		}
		return new ApiException(error);
	}
}

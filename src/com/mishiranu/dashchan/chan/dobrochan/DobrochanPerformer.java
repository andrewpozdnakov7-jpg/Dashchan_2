package com.mishiranu.dashchan.chan.dobrochan;

import android.graphics.Bitmap;
import android.net.Uri;
import chan.content.ApiException;
import chan.content.ChanConfiguration;
import chan.content.ChanLocator;
import chan.content.ChanPerformer;
import chan.content.InvalidResponseException;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.http.CookieBuilder;
import chan.http.HttpException;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.MultipartEntity;
import chan.http.UrlEncodedEntity;
import chan.text.JsonSerial;
import chan.text.ParseException;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

public class DobrochanPerformer extends ChanPerformer {
	private static final String COOKIE_HANABIRA = "hanabira";
	private static final String COOKIE_HANABIRA_TEMP = "hanabira_temp";

	private static final String CAPTCHA_BOARD = "board";
	private static final String CAPTCHA_THREAD = "thread";

	private HttpResponse read(HttpRequest request) throws HttpException {
		return request.addCookie(buildCookies()).perform();
	}

	private CookieBuilder buildCookies(CaptchaData captchaData) {
		DobrochanConfiguration configuration = ChanConfiguration.get(this);
		String hanabira = captchaData != null ? captchaData.get(COOKIE_HANABIRA)
				: configuration.getCookie(COOKIE_HANABIRA);
		String hanabiraTemp = captchaData != null ? captchaData.get(COOKIE_HANABIRA_TEMP)
				: configuration.getCookie(COOKIE_HANABIRA_TEMP);
		return new CookieBuilder().append(COOKIE_HANABIRA, hanabira).append(COOKIE_HANABIRA_TEMP, hanabiraTemp);
	}

	private CookieBuilder buildCookies() {
		return buildCookies(null);
	}

	@SuppressWarnings("SwitchStatementWithTooFewBranches")
	@Override
	public ReadThreadsResult onReadThreads(ReadThreadsData data) throws HttpException, InvalidResponseException {
		DobrochanLocator locator = ChanLocator.get(this);
		DobrochanConfiguration configuration = ChanConfiguration.get(this);
		Uri uri = locator.buildPath(data.boardName, Math.max(0, data.pageNumber) + ".json");
		HttpResponse response = read(new HttpRequest(uri, data).setValidator(data.validator));
		try (InputStream input = response.open();
				JsonSerial.Reader reader = JsonSerial.reader(input)) {
			ArrayList<Posts> threads = new ArrayList<>();
			boolean foundBoard = false;
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case "boards": {
						reader.startObject();
						while (!reader.endStruct()) {
							if (reader.nextName().equals(data.boardName)) {
								foundBoard = true;
								reader.startObject();
								while (!reader.endStruct()) {
									switch (reader.nextName()) {
										case "threads": {
											reader.startArray();
											while (!reader.endStruct()) {
												threads.add(DobrochanModelMapper.createThread(reader, locator));
											}
											break;
										}
										case "pages": {
											int pagesCount = reader.nextInt();
											configuration.storePagesCount(data.boardName, pagesCount);
											break;
										}
										default: {
											reader.skip();
											break;
										}
									}
								}
							} else {
								reader.skip();
							}
						}
						break;
					}
					default: {
						reader.skip();
						break;
					}
				}
			}
			if (!foundBoard) throw new InvalidResponseException();
			return new ReadThreadsResult(threads).setValidator(response.getValidator());
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
	}

	@SuppressWarnings({"SwitchStatementWithTooFewBranches", "StatementWithEmptyBody"})
	@Override
	public ReadPostsResult onReadPosts(ReadPostsData data) throws HttpException, InvalidResponseException {
		DobrochanLocator locator = ChanLocator.get(this);
		DobrochanConfiguration configuration = ChanConfiguration.get(this);
		Uri uri = locator.createApiUri("thread", data.boardName, data.threadNumber + "/all.json",
				"new_format", "1", "message_html", "1", "board", "1");
		HttpResponse response = read(new HttpRequest(uri, data).setValidator(data.validator));
		try (InputStream input = response.open();
				JsonSerial.Reader reader = JsonSerial.reader(input)) {
			DobrochanModelMapper.BoardConfiguration boardConfiguration = new DobrochanModelMapper.BoardConfiguration();
			List<Post> posts = null;
			boolean closed = false, archived = false;
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case "error": {
						handleMobileApiError(reader);
						break;
					}
					case "result": {
						reader.startObject();
						while (!reader.endStruct()) {
							String name = reader.nextName();
							if (!boardConfiguration.handle(reader, name)) {
								switch (name) {
									case "threads": {
										reader.startArray();
										reader.startObject();
										while (!reader.endStruct()) {
											switch (reader.nextName()) {
												case "posts": {
													posts = DobrochanModelMapper.createPosts(reader,
															locator, data.threadNumber);
													break;
												}
												case "closed": closed = reader.nextBoolean(); break;
												case "archived": archived = reader.nextBoolean(); break;
												default: {
													reader.skip();
													break;
												}
											}
										}
										while (!reader.endStruct()) reader.skip();
										break;
									}
									default: {
										reader.skip();
									}
								}
							}
						}
						break;
					}
					default: {
						reader.skip();
						break;
					}
				}
			}
			configuration.updateFromPostsJson(data.boardName, boardConfiguration);
			if (posts == null) {
				throw new InvalidResponseException();
			}
			for (Post post : posts) {
				if (data.threadNumber.equals(post.getPostNumber())) {
					post.setArchived(archived).setClosed(closed || archived);
					break;
				}
			}
			return new ReadPostsResult(posts).setValidator(response.getValidator());
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
	}

	@SuppressWarnings({"SwitchStatementWithTooFewBranches", "StatementWithEmptyBody"})
	@Override
	public ReadSinglePostResult onReadSinglePost(ReadSinglePostData data) throws HttpException,
			InvalidResponseException {
		DobrochanLocator locator = ChanLocator.get(this);
		Uri uri = locator.createApiUri("post", data.boardName, data.postNumber + ".json",
				"new_format", "1", "message_html", "1", "thread", "1");
		HttpResponse response = read(new HttpRequest(uri, data));
		try (InputStream input = response.open();
				JsonSerial.Reader reader = JsonSerial.reader(input)) {
			String threadNumber = null;
			Post post = null;
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case "error": {
						handleMobileApiError(reader);
						break;
					}
					case "result": {
						reader.startObject();
						while (!reader.endStruct()) {
							switch (reader.nextName()) {
								case "threads": {
									reader.startArray();
									reader.startObject();
									while (!reader.endStruct()) {
										switch (reader.nextName()) {
											case "display_id": {
												threadNumber = reader.nextString();
												break;
											}
											case "posts": {
												reader.startArray();
												post = DobrochanModelMapper.createPost(reader, locator);
												while (!reader.endStruct()) reader.skip();
												break;
											}
											default: {
												reader.skip();
												break;
											}
										}
									}
									while (!reader.endStruct()) reader.skip();
									break;
								}
								default: {
									reader.skip();
								}
							}
						}
						break;
					}
					default: {
						reader.skip();
						break;
					}
				}
			}
			if (post == null || threadNumber == null || !data.postNumber.equals(post.getPostNumber())) {
				throw new InvalidResponseException();
			}
			post.setParentPostNumber(threadNumber);
			return new ReadSinglePostResult(post);
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
	}

	@Override
	public ReadBoardsResult onReadBoards(ReadBoardsData data) throws HttpException, InvalidResponseException {
		DobrochanLocator locator = ChanLocator.get(this);
		Uri uri = locator.buildPath("frame.xhtml");
		HttpResponse response = new HttpRequest(uri, data).perform();
		try {
			return new ReadBoardsResult(new DobrochanBoardsParser().convert(response.readString()));
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		}
	}

	@SuppressWarnings("SwitchStatementWithTooFewBranches")
	@Override
	public ReadPostsCountResult onReadPostsCount(ReadPostsCountData data) throws HttpException,
			InvalidResponseException {
		DobrochanLocator locator = ChanLocator.get(this);
		Uri uri = locator.createApiUri("thread", data.boardName, data.threadNumber + "/last.json",
				"count", "0", "new_format", "1");
		HttpResponse response = read(new HttpRequest(uri, data).setValidator(data.validator));
		try (InputStream input = response.open();
				JsonSerial.Reader reader = JsonSerial.reader(input)) {
			int postCount = 0;
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case "error": {
						handleMobileApiError(reader);
						break;
					}
					case "result": {
						reader.startObject();
						while (!reader.endStruct()) {
							switch (reader.nextName()) {
								case "posts_count": {
									postCount = reader.nextInt();
									break;
								}
								default: {
									reader.skip();
									break;
								}
							}
						}
						break;
					}
					default: {
						reader.skip();
						break;
					}
				}
			}
			return new ReadPostsCountResult(postCount).setValidator(response.getValidator());
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
	}

	@SuppressWarnings("SwitchStatementWithTooFewBranches")
	private void handleMobileApiError(JsonSerial.Reader reader) throws IOException, ParseException,
			HttpException, InvalidResponseException {
		reader.startObject();
		while (!reader.endStruct()) {
			switch (reader.nextName()) {
				case "message": {
					String message = reader.nextString();
					if ("Specified element does not exist.".equals(message) || "Post is deleted.".equals(message)) {
						throw HttpException.createNotFoundException();
					} else {
						throw new HttpException(0, message);
					}
				}
				default: reader.skip(); break;
			}
		}
		throw new InvalidResponseException();
	}

	@Override
	public ReadCaptchaResult onReadCaptcha(ReadCaptchaData data) throws HttpException, InvalidResponseException {
		DobrochanLocator locator = ChanLocator.get(this);
		DobrochanConfiguration configuration = ChanConfiguration.get(this);
		CaptchaData captcha = new CaptchaData();
		captcha.put(CAPTCHA_BOARD, data.boardName);
		captcha.put(CAPTCHA_THREAD, data.threadNumber);
		if (!configuration.requiresCaptcha(data.boardName)) {
			copySession(configuration, captcha, null);
			return new ReadCaptchaResult(CaptchaState.SKIP, captcha);
		}
		Uri uri = locator.buildPath("captcha", data.boardName, System.currentTimeMillis() + ".png");
		HttpResponse response = read(new HttpRequest(uri, data));
		copySession(configuration, captcha, response);
		Bitmap image = response.readBitmap();
		if (image == null) throw new InvalidResponseException();
		return new ReadCaptchaResult(CaptchaState.CAPTCHA, captcha).setImage(image);
	}

	private static void copySession(DobrochanConfiguration configuration, CaptchaData captcha, HttpResponse response) {
		for (String cookie : new String[] {COOKIE_HANABIRA, COOKIE_HANABIRA_TEMP}) {
			String value = response != null ? response.getCookieValue(cookie) : null;
			if (value != null) configuration.storeCookie(cookie, value, cookie);
			else value = configuration.getCookie(cookie);
			if (value != null) captcha.put(cookie, value);
		}
	}

	@SuppressWarnings("SwitchStatementWithTooFewBranches")
	public String readThreadId(HttpRequest.Preset preset, String boardName, String threadNumber) throws HttpException,
			InvalidResponseException {
		DobrochanLocator locator = ChanLocator.get(this);
		Uri uri = locator.createApiUri("thread", boardName, threadNumber + "/last.json",
				"count", "0", "new_format", "1");
		HttpResponse response = read(new HttpRequest(uri, preset));
		try (InputStream input = response.open();
				JsonSerial.Reader reader = JsonSerial.reader(input)) {
			String threadId = null;
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case "error": {
						handleMobileApiError(reader);
						break;
					}
					case "result": {
						reader.startObject();
						while (!reader.endStruct()) {
							switch (reader.nextName()) {
								case "thread_id": {
									threadId = reader.nextString();
									break;
								}
								default: {
									reader.skip();
									break;
								}
							}
						}
						break;
					}
					default: {
						reader.skip();
						break;
					}
				}
			}
			if (threadId == null) {
				throw new InvalidResponseException();
			}
			return threadId;
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
	}

	private static HttpRequest formRequest(Uri uri, HttpRequest.Preset preset) {
		return new HttpRequest(uri, preset).setSuccessOnly(false)
				.setRedirectHandler(HttpRequest.RedirectHandler.NONE);
	}

	@Override
	public SendPostResult onSendPost(SendPostData data) throws HttpException, ApiException, InvalidResponseException {
		DobrochanConfiguration configuration = ChanConfiguration.get(this);
		boolean newThread = data.threadNumber == null;
		CaptchaData captcha = data.captchaData;
		String answer = captcha != null ? captcha.get(CaptchaData.INPUT) : null;
		if (configuration.isRestricted(data.boardName, newThread)) throw new ApiException(ApiException.SEND_ERROR_NO_ACCESS);
		if (configuration.requiresCaptcha(data.boardName) && (captcha == null || answer == null || answer.trim().isEmpty()
				|| !Objects.equals(data.boardName, captcha.get(CAPTCHA_BOARD))
				|| !Objects.equals(data.threadNumber, captcha.get(CAPTCHA_THREAD)))) {
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}
		int fileCount = data.attachments != null ? data.attachments.length : 0;
		if (fileCount == 0 && configuration.requiresFile(data.boardName, newThread)) {
			throw new ApiException(ApiException.SEND_ERROR_EMPTY_FILE, ApiException.FLAG_KEEP_CAPTCHA);
		}
		if (fileCount > configuration.obtainPostingConfiguration(data.boardName, newThread).attachmentCount) {
			throw new ApiException(ApiException.SEND_ERROR_FILES_TOO_MANY, ApiException.FLAG_KEEP_CAPTCHA);
		}
		MultipartEntity entity = new MultipartEntity();
		entity.add("task", "post");
		entity.add("new_post", "Post");
		entity.add("thread_id", newThread ? "0" : data.threadNumber);
		entity.add("name", data.name);
		entity.add("subject", data.subject);
		entity.add("message", DobrochanComment.forSite(data.comment));
		entity.add("password", data.password);
		entity.add("goto", "thread");
		if (data.optionSage) entity.add("sage", "on");
		int maxFileSize = configuration.maxFileSize(data.boardName);
		for (int i = 0; i < fileCount; i++) {
			SendPostData.Attachment attachment = data.attachments[i];
			if (maxFileSize > 0 && attachment.fileHolder.getSize() > maxFileSize) {
				throw new ApiException(ApiException.SEND_ERROR_FILE_TOO_BIG, ApiException.FLAG_KEEP_CAPTCHA);
			}
			String field = "file_" + (i + 1);
			attachment.addToEntity(entity, field);
			entity.add(field + "_rating", attachment.rating != null ? attachment.rating : "SFW");
		}
		entity.add("post_files_count", Integer.toString(Math.max(1, fileCount)));
		if (answer != null) entity.add("captcha", answer.trim());

		DobrochanLocator locator = ChanLocator.get(this);
		HttpResponse response = formRequest(locator.buildPath(data.boardName, "post", "new.xhtml"), data)
				.setPostMethod(entity).addCookie(buildCookies(captcha)).perform();
		Uri redirect = redirect(response, locator);
		if (redirect != null && locator.isThreadUri(redirect)) {
			String thread = locator.getThreadNumber(redirect);
			if (!Objects.equals(data.boardName, locator.getBoardName(redirect))
					|| !newThread && !Objects.equals(data.threadNumber, thread)) {
				throw new InvalidResponseException();
			}
			return new SendPostResult(thread, locator.getPostNumber(redirect));
		}
		throwFormError(response, redirect, data, captcha, data.boardName);
		throw new InvalidResponseException();
	}

	private static Uri redirect(HttpResponse response, DobrochanLocator locator) throws InvalidResponseException {
		int code = response.getResponseCode();
		if (code != HttpURLConnection.HTTP_MOVED_TEMP && code != HttpURLConnection.HTTP_SEE_OTHER) return null;
		Uri uri = response.getRedirectedUri();
		if (uri == null || uri.getPath() == null || uri.getHost() != null && !locator.isChanHost(uri.getHost())) {
			throw new InvalidResponseException();
		}
		Uri normalized = locator.convert(uri);
		if (!"https".equals(normalized.getScheme()) || !locator.isChanHost(normalized.getHost())) {
			throw new InvalidResponseException();
		}
		return normalized;
	}

	private void throwFormError(HttpResponse response, Uri redirect, HttpRequest.Preset preset, CaptchaData captcha,
			String boardName)
			throws HttpException, ApiException, InvalidResponseException {
		if (redirect != null) {
			if (!redirect.getPath().equals("/error") && !redirect.getPath().startsWith("/error/")) {
				throw new InvalidResponseException();
			}
			response = formRequest(redirect, preset).addCookie(buildCookies(captcha)).perform();
		}
		int code = response.getResponseCode();
		if (code == 403 || code == 429 || code >= 500) throw new HttpException(code, null);
		Element error = Jsoup.parse(response.readString()).selectFirst(".post-error, h2");
		if (error == null || error.text().isEmpty()) return;
		String text = error.text();
		String lower = text.toLowerCase(Locale.ROOT);
		if (lower.contains("капч") || lower.contains("captcha") || lower.contains("кукисы")
				|| lower.contains("вы человек")) {
			DobrochanConfiguration configuration = ChanConfiguration.get(this);
			configuration.requireCaptcha(boardName);
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}
		if (lower.contains("вы должны прикрепить")) throw new ApiException(ApiException.SEND_ERROR_EMPTY_FILE);
		if (lower.contains("вы должны указать тему") || lower.contains("вы должны написать текст")) {
			throw new ApiException(ApiException.SEND_ERROR_EMPTY_COMMENT);
		}
		if (lower.contains("сообщение не должно превышать")) throw new ApiException(ApiException.SEND_ERROR_FIELD_TOO_LONG);
		if (lower.contains("закрыт")) throw new ApiException(ApiException.SEND_ERROR_CLOSED);
		if (lower.contains("неправильный пароль")) throw new ApiException(ApiException.DELETE_ERROR_PASSWORD);
		throw new ApiException(text);
	}

	@Override
	public SendDeletePostsResult onSendDeletePosts(SendDeletePostsData data) throws HttpException, ApiException,
			InvalidResponseException {
		String threadId = readThreadId(data, data.boardName, data.threadNumber);
		DobrochanLocator locator = ChanLocator.get(this);
		Uri uri = locator.buildPath(data.boardName, "delete");
		UrlEncodedEntity entity = new UrlEncodedEntity("task", "delete", "password", data.password);
		for (String postNumber : data.postNumbers) entity.add(postNumber, threadId);
		HttpResponse response = formRequest(uri, data).setPostMethod(entity).addCookie(buildCookies()).perform();
		Uri redirect = redirect(response, locator);
		if (redirect != null && (locator.isThreadUri(redirect) || locator.isBoardUri(redirect))
				&& Objects.equals(data.boardName, locator.getBoardName(redirect))) return null;
		throwFormError(response, redirect, data, null, data.boardName);
		throw new InvalidResponseException();
	}
}

package com.mishiranu.dashchan.chan.fourchan;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Pair;
import chan.content.ApiException;
import chan.content.ChanMarkup;
import chan.content.ChanPerformer;
import chan.content.InvalidResponseException;
import chan.content.model.Board;
import chan.content.model.BoardCategory;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.content.model.ThreadSummary;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.HttpValidator;
import chan.http.MultipartEntity;
import chan.http.SimpleEntity;
import chan.http.UrlEncodedEntity;
import chan.text.JsonSerial;
import chan.text.ParseException;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

public class FourchanChanPerformer extends ChanPerformer {
	private static final String RECAPTCHA_API_KEY = "6Ldp2bsSAAAAAAJ5uyx_lx34lJeEpTLVkP5k04qc";

	private static final String CAPTCHA_DATA_KEY_TYPE = "captchaType";
	private static final String CAPTCHA_DATA_KEY_PASS_COOKIE = "captchaPassCookie";

	private static final String COOKIE_FOURCHAN_PASS = "4chan_pass";
	private static final String COOKIE_CLEARANCE = "cf_clearance";

	private final HashMap<String, Long> lastRulesUpdate = new HashMap<>();

    private final HttpRequest.RedirectHandler unsafeRedirectHandler =
            new HttpRequestUnsafeRedirectHandler();

    private final HttpRequest.RedirectHandler strictUnsafeRedirectHandler =
            new HttpRequestUnsafeRedirectHandler(HttpRequest.RedirectHandler.STRICT);

	private void updateBoardRules(HttpRequest.Preset preset,
			String boardName, List<Posts> threads) throws HttpException {
		Long update;
		synchronized (lastRulesUpdate) {
			update = lastRulesUpdate.get(boardName);
		}
		if (update != null && update + 24 * 60 * 60 * 1000 > SystemClock.elapsedRealtime()) {
			return;
		}
		String postNumber = null;
		for (Posts posts : threads) {
			Post post = posts.getPosts()[0];
			if (!post.isClosed() && !post.isArchived() && !post.isSticky()) {
				postNumber = post.getPostNumber();
			}
		}
		HttpResponse response = null;
		if (postNumber != null) {
			FourchanChanLocator locator = FourchanChanLocator.get(this);
			Uri uri = locator.createSysUri(boardName, "imgboard.php").buildUpon()
					.appendQueryParameter("mode", "report").appendQueryParameter("no", postNumber).build();
			response = new HttpRequest(uri, preset)
                    .setSuccessOnly(false)
					.setRedirectHandler(unsafeRedirectHandler)
                    .perform();
		}
		List<ReportReason> reportReasons = Collections.emptyList();
		if (response != null) {
			try (InputStream input = response.open()) {
				reportReasons = new FourchanRulesParser().parse(input);
			} catch (ParseException e) {
				// Ignore
			} catch (IOException e) {
				throw response.fail(e);
			}
		}
		if (!reportReasons.isEmpty()) {
			synchronized (lastRulesUpdate) {
				lastRulesUpdate.put(boardName, SystemClock.elapsedRealtime());
			}
			FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
			configuration.updateReportingConfiguration(boardName, reportReasons);
		}
	}

	@SuppressWarnings("SwitchStatementWithTooFewBranches")
	@Override
	public ReadThreadsResult onReadThreads(ReadThreadsData data) throws HttpException, InvalidResponseException {
		FourchanChanLocator locator = FourchanChanLocator.get(this);
		FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
		Uri uri = locator.createApiUri(data.boardName, (data.isCatalog() ? "catalog"
				: Integer.toString(data.pageNumber + 1)) + ".json");
		HttpResponse response = new HttpRequest(uri, data)
                .setValidator(data.validator)
                .setRedirectHandler(unsafeRedirectHandler)
                .perform();
		HttpValidator validator = response.getValidator();
		ArrayList<Posts> threads = new ArrayList<>();
		boolean handleMathTags = configuration.isMathTagsHandlingEnabled();
		try (InputStream input = response.open();
				JsonSerial.Reader reader = JsonSerial.reader(input)) {
			if (data.isCatalog()) {
				reader.startArray();
				while (!reader.endStruct()) {
					reader.startObject();
					while (!reader.endStruct()) {
						switch (reader.nextName()) {
							case "threads": {
								reader.startArray();
								while (!reader.endStruct()) {
									threads.add(FourchanModelMapper.createThread(reader,
											locator, data.boardName, handleMathTags, true));
								}
								break;
							}
							default: {
								reader.skip();
								break;
							}
						}
					}
				}
			} else {
				reader.startObject();
				while (!reader.endStruct()) {
					switch (reader.nextName()) {
						case "threads": {
							reader.startArray();
							while (!reader.endStruct()) {
								threads.add(FourchanModelMapper.createThread(reader,
										locator, data.boardName, handleMathTags, false));
							}
							break;
						}
						default: {
							reader.skip();
							break;
						}
					}
				}
			}
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
		return new ReadThreadsResult(threads).setValidator(validator);
	}

	@SuppressWarnings("SwitchStatementWithTooFewBranches")
	@Override
	public ReadPostsResult onReadPosts(ReadPostsData data) throws HttpException, InvalidResponseException {
		FourchanChanLocator locator = FourchanChanLocator.get(this);
		FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
		boolean handleMathTags = configuration.isMathTagsHandlingEnabled();
		boolean tail = ThreadsWithTailCache.INSTANCE.contains(data.threadNumber) &&
				data.partialThreadLoading && data.lastPostNumber != null;
		ArrayList<Post> posts = new ArrayList<>();
		int uniquePosters = 0;
		if (tail) {
			Uri uri = locator.createApiUri(data.boardName, "thread", data.threadNumber + "-tail.json");
			HttpResponse response = new HttpRequest(uri, data)
                    .setValidator(data.validator)
					.setSuccessOnly(false)
                    .setRedirectHandler(unsafeRedirectHandler)
                    .perform();
			if (response.getResponseCode() == HttpURLConnection.HTTP_OK) {
				TRY: try (InputStream input = response.open();
						JsonSerial.Reader reader = JsonSerial.reader(input)) {
					reader.startObject();
					while (!reader.endStruct()) {
						switch (reader.nextName()) {
							case "posts": {
								reader.startArray();
								String sincePostNumber = null;
								reader.startObject();
								while (!reader.endStruct()) {
									switch (reader.nextName()) {
										case "unique_ips": {
											uniquePosters = reader.nextInt();
											break;
										}
										case "tail_id": {
											sincePostNumber = reader.nextString();
											break;
										}
										default: {
											reader.skip();
											break;
										}
									}
								}
								if (sincePostNumber != null && Integer.parseInt(data.lastPostNumber)
										>= Integer.parseInt(sincePostNumber)) {
									while (!reader.endStruct()) {
										posts.add(FourchanModelMapper.createPost(reader,
												locator, data.boardName, handleMathTags, null));
									}
									return new ReadPostsResult(new Posts(posts).setUniquePosters(uniquePosters));
								} else {
									// Load full thread
									break TRY;
								}
							}
							default: {
								reader.skip();
								break;
							}
						}
					}
				} catch (ParseException e) {
					throw new InvalidResponseException(e);
				} catch (IOException e) {
					throw response.fail(e);
				}
			}
		}
		Uri uri = locator.createApiUri(data.boardName, "thread", data.threadNumber + ".json");
		HttpResponse response = new HttpRequest(uri, data)
                .setValidator(data.validator)
                .setRedirectHandler(unsafeRedirectHandler)
                .perform();
		try (InputStream input = response.open();
				JsonSerial.Reader reader = JsonSerial.reader(input)) {
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case "posts": {
						FourchanModelMapper.Extra extra = new FourchanModelMapper.Extra();
						reader.startArray();
						while (!reader.endStruct()) {
							posts.add(FourchanModelMapper.createPost(reader,
									locator, data.boardName, handleMathTags, extra));
							if (extra != null) {
								uniquePosters = extra.uniquePosters;
								extra = null;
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
			return new ReadPostsResult(new Posts(posts).setUniquePosters(uniquePosters)).setFullThread(true);
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
	}

	@SuppressWarnings("SwitchStatementWithTooFewBranches")
	@Override
	public ReadSearchPostsResult onReadSearchPosts(ReadSearchPostsData data)
			throws HttpException, InvalidResponseException {
		FourchanChanLocator locator = FourchanChanLocator.get(this);
		FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
		boolean handleMathTags = configuration.isMathTagsHandlingEnabled();
		Uri uri = locator.createSearchApiUri("b", data.boardName, "q", data.searchQuery,
				"o", Integer.toString(10 * data.pageNumber));
		HttpResponse response = new HttpRequest(uri, data)
                .setRedirectHandler(unsafeRedirectHandler)
                .perform();
		Locale locale = Locale.US;
		String lowerSearchQuery = data.searchQuery.toLowerCase(locale);
		try (InputStream input = response.open();
				JsonSerial.Reader reader = JsonSerial.reader(input)) {
			ArrayList<Post> posts = new ArrayList<>();
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case "threads": {
						reader.startArray();
						while (!reader.endStruct()) {
							reader.startObject();
							while (!reader.endStruct()) {
								switch (reader.nextName()) {
									case "posts": {
										reader.startArray();
										while (!reader.endStruct()) {
											Post post = FourchanModelMapper.createPost(reader, locator,
													data.boardName, handleMathTags, null);
											boolean matches = post.getParentPostNumber() != null;
											if (!matches) {
												matches = StringUtils.clearHtml(post.getSubject())
														.toLowerCase(locale).contains(lowerSearchQuery);
											}
											if (!matches) {
												matches = StringUtils.clearHtml(post.getComment())
														.toLowerCase(locale).contains(lowerSearchQuery);
											}
											if (matches) {
												posts.add(post);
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
						}
						break;
					}
					default: {
						reader.skip();
						break;
					}
				}
			}
			return new ReadSearchPostsResult(posts);
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
	}

	@SuppressWarnings("SwitchStatementWithTooFewBranches")
	@Override
	public ReadBoardsResult onReadBoards(ReadBoardsData data) throws HttpException, InvalidResponseException {
		FourchanChanLocator locator = FourchanChanLocator.get(this);
		FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
		ArrayList<Board> workSafeBoards = new ArrayList<>();
		ArrayList<Board> notSafeForWorkBoards = new ArrayList<>();
		Uri uri = locator.createApiUri("boards.json");
		HttpResponse response = new HttpRequest(uri, data)
				.setRedirectHandler(unsafeRedirectHandler)
				.perform();
		try (InputStream input = response.open();
				JsonSerial.Reader reader = JsonSerial.reader(input)) {
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case "boards": {
						reader.startArray();
						while (!reader.endStruct()) {
							Board board = configuration.updateBoard(reader);
							if (board != null) {
								ArrayList<Board> boards = configuration.isSafeForWork(board.getBoardName())
										? workSafeBoards : notSafeForWorkBoards;
								boards.add(board);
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
			Collections.sort(workSafeBoards);
			Collections.sort(notSafeForWorkBoards);
			ArrayList<BoardCategory> boardCategories = new ArrayList<>(2);
			if (!workSafeBoards.isEmpty()) {
				boardCategories.add(new BoardCategory(configuration.getResources()
						.getString(R.string.boards_work_safe), workSafeBoards));
			}
			if (!notSafeForWorkBoards.isEmpty()) {
				boardCategories.add(new BoardCategory(configuration.getResources()
						.getString(R.string.boards_not_safe_for_work), notSafeForWorkBoards));
			}
			return new ReadBoardsResult(boardCategories);
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
	}

	@Override
	public ReadThreadSummariesResult onReadThreadSummaries(ReadThreadSummariesData data) throws HttpException,
			InvalidResponseException {
		if (data.type == ReadThreadSummariesData.TYPE_ARCHIVED_THREADS) {
			FourchanChanLocator locator = FourchanChanLocator.get(this);
			Uri archiveUri = locator.createBoardUri(data.boardName, 0).buildUpon().appendPath("archive").build();
			ArrayList<ThreadSummary> threadSummaries = new ArrayList<>();
			try {
				String responseText = new HttpRequest(archiveUri, data)
						.setRedirectHandler(unsafeRedirectHandler)
						.perform()
						.readString();
				for (Element row : Jsoup.parse(responseText, archiveUri.toString()).select("tr")) {
					Element numberCell = row.selectFirst("td");
					Element descriptionCell = row.selectFirst("td.teaser-col");
					if (numberCell == null || descriptionCell == null) continue;
					String number = numberCell.text().trim();
					if (!isDigits(number)) continue;
					String description = StringUtils.nullIfEmpty(descriptionCell.text().trim());
					threadSummaries.add(new ThreadSummary(data.boardName, number, description));
				}
			} catch (HttpException e) {
				// Fall back to the official numeric archive below.
			}
			if (threadSummaries.isEmpty()) {
				Uri apiUri = locator.createApiUri(data.boardName, "archive.json");
				HttpResponse response = new HttpRequest(apiUri, data)
						.setRedirectHandler(unsafeRedirectHandler)
						.perform();
				try (InputStream input = response.open(); JsonSerial.Reader reader = JsonSerial.reader(input)) {
					reader.startArray();
					while (!reader.endStruct()) {
						threadSummaries.add(new ThreadSummary(data.boardName,
								Long.toString(reader.nextLong()), null));
					}
					Collections.reverse(threadSummaries);
				} catch (ParseException e) {
					throw new InvalidResponseException(e);
				} catch (IOException e) {
					throw response.fail(e);
				}
			}
			return new ReadThreadSummariesResult(threadSummaries);
		} else {
			return super.onReadThreadSummaries(data);
		}
	}

	private static boolean isDigits(String value) {
		if (StringUtils.isEmpty(value)) return false;
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c < '0' || c > '9') return false;
		}
		return true;
	}

	@Override
	public ReadContentResult onReadContent(ReadContentData data) throws HttpException, InvalidResponseException {
		FourchanChanLocator locator = FourchanChanLocator.get(this);
		String mathData = locator.extractMathData(data.uri);
		if (mathData != null) {
			Uri uri = locator.buildPathWithHost("quicklatex.com", "latex3.f");
			SimpleEntity entity = new SimpleEntity();
			entity.setData("formula=" + mathData.replace("%", "%25").replace("&", "%26") + "&fsize=60px&" +
					"fcolor=000000&mode=0&out=1&remhost=quicklatex.com&preamble=\\usepackage{amsmath}\n" +
					"\\usepackage{amsfonts}\n\\usepackage{amssymb}");
			entity.setContentType("application/x-www-form-urlencoded");
			String responseText = new HttpRequest(uri, data)
					.setPostMethod(entity)
                    .setRedirectHandler(unsafeRedirectHandler)
                    .perform()
                    .readString();
			String[] splitted = responseText.split("\r?\n| ");
			if (splitted.length >= 2 && "0".equals(splitted[0])) {
				uri = Uri.parse(splitted[1]);
				return new ReadContentResult(
                        new HttpRequest(uri, data)
                        .setRedirectHandler(unsafeRedirectHandler)
                        .perform()
                );
			}
			throw HttpException.createNotFoundException();
		}
		return super.onReadContent(data);
	}

	private static String removeErrorFromMessage(String message) {
		if (message != null && message.startsWith("Error: ")) {
			message = message.substring(7);
		}
		return message;
	}

	private static String readHtmlElementText(String responseText, String selector, boolean stopAtBreak) {
		if (StringUtils.isEmpty(responseText)) {
			return null;
		}
		Element element = Jsoup.parse(responseText).selectFirst(selector);
		if (element == null) return null;
		if (!stopAtBreak) return element.text();
		String html = element.html();
		int breakIndex = html.toLowerCase(Locale.US).indexOf("<br");
		if (breakIndex >= 0) html = html.substring(0, breakIndex);
		return StringUtils.clearHtml(html);
	}

	@Override
	public CheckAuthorizationResult onCheckAuthorization(CheckAuthorizationData data) throws HttpException,
			InvalidResponseException {
		return new CheckAuthorizationResult(readCaptchaPass(data,
				data.authorizationData[0], data.authorizationData[1]) != null);
	}

	private String lastCaptchaPassData;
	private String lastCaptchaPassCookie;

	private String getCaptchaPassData(String token, String pin) {
		return token + '|' + pin;
	}

	private String readCaptchaPass(HttpRequest.Preset preset, String token, String pin)
			throws HttpException, InvalidResponseException {
		lastCaptchaPassData = null;
		lastCaptchaPassCookie = null;
		FourchanChanLocator locator = FourchanChanLocator.get(this);
		Uri uri = locator.createSysUri(null, "auth");
		UrlEncodedEntity entity = new UrlEncodedEntity("act", "do_login", "id", token, "pin", pin, "long_login", "yes");
		HttpResponse response = new HttpRequest(uri, preset)
                .setPostMethod(entity)
				.setRedirectHandler(strictUnsafeRedirectHandler)
                .perform();
		String responseText = response.readString();
		String message = readHtmlElementText(responseText, "h2", true);
		if (message != null) {
			if (message.startsWith("Error: ")) {
				message = message.substring(7);
			}
			if (message.contains("Your device is now authorized")) {
				String captchaPassCookie = null;
				List<String> cookies = response.getHeaderFields().get("Set-Cookie");
				if (cookies != null) {
					for (String cookie : cookies) {
						if (cookie.startsWith("pass_id=") && !cookie.startsWith("pass_id=0;")) {
							int index = cookie.indexOf(';');
							captchaPassCookie = cookie.substring(8, index >= 0 ? index : cookie.length());
							break;
						}
					}
				}
				if (captchaPassCookie == null) {
					throw new InvalidResponseException();
				}
				lastCaptchaPassData = getCaptchaPassData(token, pin);
				lastCaptchaPassCookie = captchaPassCookie;
				return captchaPassCookie;
			}
			if (message.contains("Incorrect Token or PIN") || message.contains("Your Token must be exactly") ||
					message.contains("You have left one or more fields blank")) {
				return null;
			}
			message = removeErrorFromMessage(message);
			throw new HttpException(0, message);
		} else {
			throw new InvalidResponseException();
		}
	}

	private static final String REQUIREMENT_BANNED = "banned";
	private static final String REQUIREMENT_REPORT = "report";

	@Override
	public ReadCaptchaResult onReadCaptcha(ReadCaptchaData data) throws HttpException, InvalidResponseException {
		FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
		boolean reply = data.requirement == null;
		if (reply) {
			if (!configuration.isNativeRepliesEnabled() || data.threadNumber == null) {
				throw new HttpException(HttpURLConnection.HTTP_FORBIDDEN, "Posting is unavailable");
			}
		}
		boolean banned = REQUIREMENT_BANNED.equals(data.requirement);
		if (!reply && !banned) {
			String token = data.captchaPass != null ? data.captchaPass[0] : null;
			String pin = data.captchaPass != null ? data.captchaPass[1] : null;
			String captchaPassCookie = null;
			if (token != null || pin != null) {
				if (getCaptchaPassData(token, pin).equals(lastCaptchaPassData)) {
					captchaPassCookie = lastCaptchaPassCookie;
				} else {
					captchaPassCookie = readCaptchaPass(data, token, pin);
				}
			}
			if (captchaPassCookie != null) {
				CaptchaData captchaData = new CaptchaData();
				captchaData.put(CAPTCHA_DATA_KEY_PASS_COOKIE, captchaPassCookie);
				return new ReadCaptchaResult(CaptchaState.PASS, captchaData)
						.setValidity(FourchanChanConfiguration.Captcha.Validity.LONG_LIFETIME);
			}
		}
		String captchaType = banned ? FourchanChanConfiguration.CAPTCHA_TYPE_RECAPTCHA_2 : data.captchaType;
		FourchanChanLocator locator = FourchanChanLocator.get(this);
		ReadCaptchaResult result;
		if (FourchanChanConfiguration.CAPTCHA_TYPE_4CHAN_CAPTCHA.equals(captchaType)) {
			if (data.mayShowLoadButton) {
				return new ReadCaptchaResult(CaptchaState.NEED_LOAD, null);
			}
			String threadNumber = data.requirement == null ? data.threadNumber : "1";
			Uri.Builder builder = locator.createSysUri("captcha").buildUpon()
					.appendQueryParameter("board", data.boardName);
			if (threadNumber != null) {
				builder.appendQueryParameter("thread_id", threadNumber);
			}
			String captchaTicket = getCaptchaTicket();
			if (captchaTicket != null) {
				builder.appendQueryParameter("ticket", captchaTicket);
			}
			Uri uri = builder.build();
			NetworkDiagnostics trace = reply ? NetworkDiagnostics.startApp("fourchan_captcha") : null;
			String challenge;
			Bitmap image;
			Bitmap background;
			String fourchanPassCookie = getFourchanPassCookie(configuration, data.boardName);
			Uri referer = threadNumber != null
					? locator.createThreadUri(data.boardName, threadNumber)
					: locator.createBoardUri(data.boardName, 0);
			// A browser fetches the CAPTCHA from the thread page, so both headers describe
			// the boards origin rather than sys.4chan.org.
			String refererValue = referer != null ? referer.toString() : null;
			String refererOrigin = referer != null
					? referer.getScheme() + "://" + referer.getHost() : null;
			String bridge = FourchanBrowserSession.cookieStatus() + " "
					+ FourchanBrowserSession.userAgentStatus();
			if (trace != null) trace.event("captcha_bridge " + bridge);
			FourchanBrowserSession.log("captcha_request board=" + data.boardName
					+ " thread=" + (threadNumber != null) + " params=" + uri.getQueryParameterNames()
					+ " ticket=" + ticketReport(captchaTicket)
					+ " email=" + (data.requirement == null ? "reply" : data.requirement)
					+ " epoch=" + (System.currentTimeMillis() / 1000L)
					+ " tz=" + java.util.TimeZone.getDefault().getID()
					+ " locale=" + java.util.Locale.getDefault().toLanguageTag()
					+ " storedCookies=" + FourchanBrowserSession.storedCookieNames(uri.getHost())
					+ " cookieValues=" + FourchanBrowserSession.storedCookieValues(uri.getHost())
					+ " " + bridge);
			String webViewPayload = FourchanBrowserSession.consumeWebViewChallenge();
			String responseText = null;
			if (webViewPayload != null) {
				responseText = webViewPayload;
				FourchanBrowserSession.log("captcha_from_webview len=" + responseText.length());
				if (trace != null) trace.event("captcha_source webview len=" + responseText.length());
			}
			try (HttpHolder.Use direct = reply ? data.getHolder().use() : null) {
				if (responseText == null) {
					HttpRequest captchaRequest = new HttpRequest(uri, data)
							.addCookie(COOKIE_FOURCHAN_PASS, fourchanPassCookie)
							.addCookie(COOKIE_CLEARANCE, FourchanBrowserSession.getClearance())
							.addHeader("Accept", "application/json, text/javascript, */*; q=0.01")
							.addHeader("X-Requested-With", "XMLHttpRequest")
							.addHeader("Origin", refererOrigin)
							.addHeader("Referer", refererValue)
							.setRedirectHandler(HttpRequest.RedirectHandler.NONE)
							.setSuccessOnly(!reply);
					FourchanBrowserSession.refreshTcsCookie(uri.getHost());
					addSessionCookies(captchaRequest, uri.getHost());
					HttpResponse response = captchaRequest.perform();
					int status = response.getResponseCode();
					boolean browserCheck = reply && isBrowserChallenge(response);
					if (trace != null) trace.event("captcha_http status=" + status + " browserCheck=" + browserCheck);
					FourchanDiagnostics.setLastResponse("captcha status=" + status
							+ " browserCheck=" + browserCheck);
					FourchanBrowserSession.log("captcha_response status=" + status
							+ " browserCheck=" + browserCheck
							+ " cfMitigated=" + hasHeader(response, "cf-mitigated"));
					FourchanBrowserSession.log("captcha_response_headers " + headerReport(response));
					FourchanBrowserSession.applyResponseCookies(uri.getHost(), response.getHeaderFields());
					FourchanBrowserSession.log("captcha_cookie_values host=" + uri.getHost()
							+ " values=" + FourchanBrowserSession.storedCookieValues(uri.getHost()));
					if (browserCheck) throw new HttpException(ErrorItem.Type.BROWSER_CHALLENGE, true, false);
					if (reply && (status < 200 || status >= 300) && status != 429) {
						throw new HttpException(status, "4chan");
					}
					handleFourchanPass(response, data.boardName);
					responseText = response.readString();
				}
				FourchanBrowserSession.log("captcha_payload len=" + responseText.length()
						+ (responseText.length() <= 4096 ? " body=" + printableBody(responseText, 4096)
						: " head=" + printableBody(responseText, 512)));
				JSONObject jsonObject = parseCaptchaPayload(responseText);
				String newCaptchaTicket = jsonObject.optString("ticket");
				String oldCaptchaTicket = getCaptchaTicket();
				if (!newCaptchaTicket.isEmpty()) {
					saveCaptchaTicket(newCaptchaTicket);
					FourchanBrowserSession.log("captcha_ticket old=" + ticketReport(oldCaptchaTicket)
							+ " new=" + ticketReport(newCaptchaTicket));
				} else if (!StringUtils.isEmpty(oldCaptchaTicket)) {
					FourchanBrowserSession.log("captcha_ticket kept=" + ticketReport(oldCaptchaTicket)
							+ " responseTicket=none");
				}
				String error = jsonObject.optString("error");
				int cd = jsonObject.optInt("cd", -1);
				int pcd = jsonObject.optInt("pcd", -1);
				int cooldownSeconds = cd >= 0 ? cd : pcd;
				if (!error.isEmpty() || cd >= 0 || pcd >= 0) {
					FourchanBrowserSession.log("captcha_status error="
							+ (error.isEmpty() ? "none" : plainText(error, 200))
							+ " cd=" + cd + " pcd=" + pcd + " keys=" + jsonKeys(jsonObject));
				}
				if (cooldownSeconds >= 0
						&& (!error.isEmpty() || jsonObject.has("pcd") || !jsonObject.has("challenge"))) {
					int wait = cooldownSeconds < Integer.MAX_VALUE ? cooldownSeconds + 1 : cooldownSeconds;
					captchaCooldownUntil = android.os.SystemClock.elapsedRealtime() + wait * 1000L;
					if (trace != null) trace.event("captcha_wait seconds=" + wait);
					throw new HttpException(0, configuration.getResources().getQuantityString(
							R.plurals.capthca_cooldown_message__format, wait, wait));
				}
				if (!error.isEmpty()) {
					if (trace != null) trace.event("captcha_refused");
					throw new HttpException(0, error);
				}
				challenge = jsonObject.optString("challenge");
				if (challenge.isEmpty()) {
					FourchanBrowserSession.log("captcha_json keys=" + jsonKeys(jsonObject));
					throw new JSONException("Missing challenge");
				}
				captchaCooldownUntil = 0L;
				JSONArray tasks = jsonObject.optJSONArray("tasks");
				if (tasks != null && tasks.length() > 0) {
					// New 4chan CAPTCHA type: each task shows a question and candidate images,
					// and the solved answer is the concatenation of the chosen indices.
					int ttl = jsonObject.optInt("ttl", -1);
					int taskCd = jsonObject.optInt("cd", -1);
					FourchanBrowserSession.log("captcha_tasks count=" + tasks.length()
							+ " ttl=" + ttl + " cd=" + taskCd
							+ " preview=" + questionPreview(tasks.optJSONObject(0)));
					if (trace != null) trace.event("captcha_tasks count=" + tasks.length()
							+ " ttl=" + ttl);
					StringBuilder answer = new StringBuilder();
					for (int i = 0; i < tasks.length(); i++) {
						JSONObject task = tasks.getJSONObject(i);
						String rawQuestion = task.optString("str");
						String question = plainText(rawQuestion, 200);
						List<Bitmap> items = new ArrayList<>();
						JSONArray itemArray = task.optJSONArray("items");
						if (itemArray != null) {
							for (int j = 0; j < itemArray.length(); j++) {
								Bitmap bitmap = decodeBase64Bitmap(itemArray.optString(j));
								if (bitmap != null) items.add(bitmap);
							}
						}
						Bitmap questionImage = decodeBase64Bitmap(task.optString("img"));
						if (questionImage == null) {
							questionImage = decodeInlineImage(rawQuestion);
						}
						int columns = 3;
						if (!items.isEmpty()) {
							Bitmap first = items.get(0);
							if (first.getWidth() > first.getHeight() * 3 / 2) {
								columns = 1;
							}
						}
						FourchanBrowserSession.log("captcha_task index=" + i
								+ " items=" + items.size() + " columns=" + columns
								+ " question=" + question
								+ " questionImage=" + (questionImage != null));
						if (items.isEmpty()) {
							recycleBitmaps(items, questionImage);
							throw new InvalidResponseException(new Exception("Captcha task has no items"));
						}
						Integer choice;
						try {
							choice = requireUserImageSingleChoice(columns, -1,
									items.toArray(new Bitmap[0]), question, questionImage, false);
						} finally {
							recycleBitmaps(items, questionImage);
						}
						if (choice == null || choice < 0) {
							if (trace != null) trace.event("captcha_task_cancelled index=" + i);
							return new ReadCaptchaResult(CaptchaState.NEED_LOAD, null);
						}
						answer.append(choice);
					}
					CaptchaData captchaData = new CaptchaData();
					captchaData.put(CAPTCHA_DATA_KEY_TYPE, captchaType);
					captchaData.put(CaptchaData.CHALLENGE, challenge);
					captchaData.put(CaptchaData.INPUT, answer.toString());
					FourchanBrowserSession.log("captcha_tasks_solved answer=" + answer
							+ " answerLen=" + answer.length());
					if (trace != null) trace.event("captcha_tasks_solved answerLen=" + answer.length());
					return new ReadCaptchaResult(CaptchaState.SKIP, captchaData);
				}
				byte[] imageBytes = Base64.decode(jsonObject.getString("img"), 0);
				byte[] backgroundBytes = Base64.decode(jsonObject.optString("bg"), 0);
				image = imageBytes.length == 0 ? null : BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.length);
				background = backgroundBytes.length == 0 ? null
						: BitmapFactory.decodeByteArray(backgroundBytes, 0, backgroundBytes.length);
			} catch (HttpException e) {
				String type = errorType(e);
				FourchanBrowserSession.clearOnChallenge(e.getResponseCode(), type);
				FourchanBrowserSession.log("captcha_failed status=" + e.getResponseCode()
						+ " type=" + type + " " + FourchanBrowserSession.cookieStatus());
				if (trace != null) trace.failure("captcha_failed status=" + e.getResponseCode(), e);
				throw e;
			} catch (JSONException | IllegalArgumentException e) {
				if (trace != null) trace.failure("captcha_response_unrecognized", e);
				throw new InvalidResponseException(e);
			}
			if (image == null) {
				if (trace != null) trace.event("captcha_image_unavailable");
				if (background != null) background.recycle();
				throw new InvalidResponseException(new Exception("Image is null"));
			}
			try {
				int centerOffset = 0;
				if (background != null) {
					Integer offset = FourchanCaptchaUtils.findCenterOffset(image);
					if (offset != null) {
						centerOffset = offset;
					} else {
						background.recycle();
						background = null;
					}
				}
				if (background != null) {
					if (image.getHeight() != background.getHeight()) {
						throw new InvalidResponseException(new Exception("Image heights are not equal"));
					} else if (background.getWidth() < image.getWidth()) {
						throw new InvalidResponseException(new Exception("Invalid image sizes"));
					}
				}
				int resultOffset = 0;
				if (background != null) {
					// Use user-driven binary search to find the offset for the most readable image
					String description = configuration.getResources().getString(R.string.select_the_most_readable_captcha);
					Integer offset = FourchanCaptchaUtils.binarySearchOffset(image, background, 9, centerOffset,
							images -> requireUserImageSingleChoice(-1, images, description, null));
					if (offset != null) {
						resultOffset = offset;
					} else {
						if (trace != null) trace.event("captcha_choice_cancelled");
						return new ReadCaptchaResult(CaptchaState.NEED_LOAD, null);
					}
				}
				Bitmap resultImage = FourchanCaptchaUtils.create(image, background, resultOffset);
				CaptchaData captchaData = new CaptchaData();
				captchaData.put(CAPTCHA_DATA_KEY_TYPE, captchaType);
				captchaData.put(CaptchaData.CHALLENGE, challenge);
				result = new ReadCaptchaResult(CaptchaState.CAPTCHA, captchaData).setImage(resultImage);
				if (trace != null) trace.event("captcha_ready");
			} catch (InvalidResponseException e) {
				if (trace != null) trace.failure("captcha_image_unrecognized", e);
				throw e;
			} finally {
				image.recycle();
				if (background != null) background.recycle();
			}
		} else if (FourchanChanConfiguration.CAPTCHA_TYPE_RECAPTCHA_2.equals(captchaType)) {
			CaptchaData captchaData = new CaptchaData();
			captchaData.put(CAPTCHA_DATA_KEY_TYPE, captchaType);
			captchaData.put(CaptchaData.API_KEY, RECAPTCHA_API_KEY);
			if (banned) {
				captchaData.put(CaptchaData.REFERER, locator.buildPath("banned").toString());
			} else {
				captchaData.put(CaptchaData.REFERER, locator.createBoardsRootUri(data.boardName).toString());
			}
			result = new ReadCaptchaResult(CaptchaState.CAPTCHA, captchaData)
					.setValidity(FourchanChanConfiguration.Captcha.Validity.IN_BOARD_SEPARATELY);
		} else {
			throw new IllegalStateException();
		}
		if (!CommonUtils.equals(data.captchaType, captchaType)) {
			result.setCaptchaType(captchaType);
		}
		return result;
	}

	private static final String CAPTCHA_TICKET_KEY = "captcha_ticket";
	private static volatile long captchaCooldownUntil;

	/**
	 * Remaining CAPTCHA request cooldown reported by 4chan, in milliseconds. The endpoint
	 * rate-limits requests per client, so the form waits out the window before reloading.
	 */
	public static long captchaCooldownRemaining() {
		long remaining = captchaCooldownUntil - android.os.SystemClock.elapsedRealtime();
		return remaining > 0L ? remaining : 0L;
	}

	private void saveCaptchaTicket(String captchaTicket) {
		FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
		configuration.set(null, CAPTCHA_TICKET_KEY, captchaTicket);
	}

	private String getCaptchaTicket() {
		FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
		return configuration.get(null, CAPTCHA_TICKET_KEY, null);
	}

	private void handleFourchanPass(HttpResponse response, String boardName) {
		FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
		String fourchanPassCookie = response.getCookieValue(COOKIE_FOURCHAN_PASS);
		if (fourchanPassCookie != null) {
			String fourchanPassCookieKey = getFourchanPassCookieStoreKey(configuration, boardName);
			String displayName = configuration.isSafeForWork(boardName) ? "4channel pass" : "4chan pass";
			configuration.storeCookie(fourchanPassCookieKey, fourchanPassCookie, displayName);
		}
	}

	private String getFourchanPassCookie(FourchanChanConfiguration configuration, String boardName){
		String fourchanPassCookieKey = getFourchanPassCookieStoreKey(configuration, boardName);
		return configuration.getCookie(fourchanPassCookieKey);
	}

	private String getFourchanPassCookieStoreKey(FourchanChanConfiguration configuration, String boardName){
		String prefix = configuration.isSafeForWork(boardName) ? "4channel" : "4chan";
		return prefix + "_" + COOKIE_FOURCHAN_PASS;
	}

	private static final Pattern PATTERN_POST_SUCCESS = Pattern.compile("<!-- thread:(\\d+),no:(\\d+) -->");
	private static final Pattern INLINE_IMAGE = Pattern.compile(
			"(?is)<img\\b[^>]*?src\\s*=\\s*[\"']?data:image/[^;\"'\\s]+;base64,([^\"'\\s>]+)");

	private static final HashSet<String> FORBIDDEN_OPTIONS = new HashSet<>(Arrays.asList("nonoko", "nonokosage"));

	@Override
	public SendPostResult onSendPost(SendPostData data) throws HttpException, ApiException, InvalidResponseException {
		FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
		if (!configuration.isNativeRepliesEnabled() || data.boardName == null
				|| !data.boardName.matches("[a-z0-9]+") || data.threadNumber == null
				|| !data.threadNumber.matches("[1-9][0-9]*")) {
			throw new ApiException(ApiException.SEND_ERROR_NO_ACCESS);
		}
		int attachmentCount = data.attachments != null ? data.attachments.length : 0;
		if (attachmentCount > 1) {
			throw new ApiException(ApiException.SEND_ERROR_FILES_TOO_MANY, ApiException.FLAG_KEEP_CAPTCHA);
		}
		if (attachmentCount == 0 && (data.comment == null || data.comment.trim().isEmpty())) {
			throw new ApiException(ApiException.SEND_ERROR_EMPTY_COMMENT, ApiException.FLAG_KEEP_CAPTCHA);
		}
		if (!FourchanChanConfiguration.CAPTCHA_TYPE_4CHAN_CAPTCHA.equals(data.captchaType)
				|| data.captchaData == null) {
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}
		String challenge = data.captchaData.get(CaptchaData.CHALLENGE);
		String answer = data.captchaData.get(CaptchaData.INPUT);
		if (StringUtils.isEmpty(challenge) || answer == null || answer.trim().isEmpty()) {
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}

		NetworkDiagnostics trace = NetworkDiagnostics.startApp("fourchan_reply");
		SendPostData.Attachment attachment = attachmentCount == 1 ? data.attachments[0] : null;
		if (attachment != null) {
			validateReplyAttachment(configuration, data.boardName, attachment, trace);
		}
		MultipartEntity entity = new MultipartEntity();
		entity.add("mode", "regist");
		entity.add("resto", data.threadNumber);
		entity.add("com", StringUtils.emptyIfNull(data.comment));
		entity.add("name", data.name);
		if (data.optionSage) {
			entity.add("email", "sage");
		} else if (data.email != null && !FORBIDDEN_OPTIONS.contains(data.email.toLowerCase(Locale.US))) {
			entity.add("email", data.email);
		}
		entity.add("pwd", data.password);
		entity.add("flag", data.userIcon);
		if (attachment != null) {
			attachment.addToEntity(entity, "upfile");
			if (attachment.optionSpoiler && configuration.isTagSupported(data.boardName, ChanMarkup.TAG_SPOILER)) {
				entity.add("spoiler", "on");
			}
		}
		entity.add("t-challenge", challenge);
		entity.add("t-response", answer);

		FourchanChanLocator locator = FourchanChanLocator.get(this);
		Uri uri = locator.createSysUri(data.boardName, "post");
		Uri referer = locator.createThreadUri(data.boardName, data.threadNumber);
		String origin = referer.getScheme() + "://" + referer.getHost();
		String bridge = FourchanBrowserSession.cookieStatus() + " "
				+ FourchanBrowserSession.userAgentStatus();
		if (trace != null) trace.event("reply_bridge " + bridge);
		FourchanBrowserSession.log("reply_request board=" + data.boardName
				+ " attachment=" + (attachment != null)
				+ " comment=" + (data.comment != null ? data.comment.length() : 0)
				+ " options=" + (data.optionSage ? "sage," : "") + (data.optionSpoiler ? "spoiler," : "")
				+ " ticket=" + ticketReport(getCaptchaTicket())
				+ " epoch=" + (System.currentTimeMillis() / 1000L)
				+ " storedCookies=" + FourchanBrowserSession.storedCookieNames(uri.getHost())
				+ " cookieValues=" + FourchanBrowserSession.storedCookieValues(uri.getHost())
				+ " " + bridge);
		// Use a nested HTTP session so posting never imports a firewall resolver's browser cookies.
		try (HttpHolder.Use direct = data.getHolder().use()) {
			HttpRequest replyRequest = new HttpRequest(uri, data)
					.addCookie(COOKIE_FOURCHAN_PASS, getFourchanPassCookie(configuration, data.boardName))
					.addCookie(COOKIE_CLEARANCE, FourchanBrowserSession.getClearance())
					.addHeader("Origin", origin)
					.addHeader("Referer", referer.toString())
					.addHeader("Sec-Fetch-Site", "same-site")
					.setPostMethod(entity)
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE)
					.setSuccessOnly(false);
			FourchanBrowserSession.refreshTcsCookie(uri.getHost());
			addSessionCookies(replyRequest, uri.getHost());
			HttpResponse response = replyRequest.perform();
			boolean browserCheck = isBrowserChallenge(response);
			if (trace != null) trace.event("reply_http status=" + response.getResponseCode() + " browserCheck=" + browserCheck);
			FourchanDiagnostics.setLastResponse("reply status=" + response.getResponseCode()
					+ " browserCheck=" + browserCheck);
			FourchanBrowserSession.log("reply_response status=" + response.getResponseCode()
					+ " browserCheck=" + browserCheck
					+ " cfMitigated=" + hasHeader(response, "cf-mitigated"));
			FourchanBrowserSession.log("reply_response_headers " + headerReport(response));
			FourchanBrowserSession.applyResponseCookies(uri.getHost(), response.getHeaderFields());
			if (browserCheck) throw new HttpException(ErrorItem.Type.BROWSER_CHALLENGE, true, false);
			handleFourchanPass(response, data.boardName);
			SendPostResult result = readReplyResponse(locator, data, response);
			if (trace != null) trace.event("reply_confirmed");
			FourchanDiagnostics.setLastResponse("reply confirmed");
			return result;
		} catch (HttpException e) {
			String type = errorType(e);
			FourchanBrowserSession.clearOnChallenge(e.getResponseCode(), type);
			FourchanBrowserSession.log("reply_failed status=" + e.getResponseCode()
					+ " type=" + type + " " + FourchanBrowserSession.cookieStatus());
			if (trace != null) trace.failure("reply_transport_failed status=" + e.getResponseCode(), e);
			throw e;
		} catch (ApiException e) {
			if (trace != null) trace.event("reply_refused apiError=" + e.getErrorType());
			throw e;
		} catch (InvalidResponseException e) {
			if (trace != null) trace.failure("reply_response_unrecognized", e);
			throw e;
		}
	}

	private static void validateReplyAttachment(FourchanChanConfiguration configuration, String boardName,
			SendPostData.Attachment attachment, NetworkDiagnostics trace) throws ApiException {
		FourchanChanConfiguration.ReplyMediaLimits limits = configuration.getReplyMediaLimits(boardName);
		if (limits.textOnly()) {
			if (trace != null) trace.event("attachment_rejected reason=text_only");
			throw attachmentError(configuration, R.string.fourchan_attachment_disabled);
		}
		String mime = attachment.getMimeType();
		if (mime == null || !FourchanChanConfiguration.REPLY_ATTACHMENT_TYPES.contains(mime)) {
			if (trace != null) trace.event("attachment_rejected reason=format");
			throw new ApiException(ApiException.SEND_ERROR_FILE_NOT_SUPPORTED, ApiException.FLAG_KEEP_CAPTCHA);
		}
		boolean webm = "video/webm".equals(mime);
		int maxBytes = webm ? limits.webmBytes() : limits.imageBytes();
		if (maxBytes > 0 && attachment.getSize() > maxBytes) {
			if (trace != null) trace.event("attachment_rejected reason=size");
			throw attachmentError(configuration, R.string.fourchan_attachment_size_limit,
					StringUtils.formatFileSize(maxBytes, false));
		}
		if (webm) {
			validateWebm(configuration, attachment, limits, trace);
		} else if (limits.minImageWidth() > 0 || limits.minImageHeight() > 0) {
			Pair<Integer, Integer> size = attachment.getImageSize();
			if (size != null && (size.first < limits.minImageWidth() || size.second < limits.minImageHeight())) {
				if (trace != null) trace.event("attachment_rejected reason=dimensions");
				throw attachmentError(configuration, R.string.fourchan_attachment_dimensions,
						Math.max(1, limits.minImageWidth()), Math.max(1, limits.minImageHeight()));
			}
		}
		if (trace != null) trace.event(webm ? "attachment_ready kind=webm" : "attachment_ready kind=image");
	}

	private static ApiException attachmentError(FourchanChanConfiguration configuration, int message, Object... args) {
		return new ApiException(configuration.getResources().getString(message, args), ApiException.FLAG_KEEP_CAPTCHA);
	}

	private static void validateWebm(FourchanChanConfiguration configuration, SendPostData.Attachment attachment,
			FourchanChanConfiguration.ReplyMediaLimits limits, NetworkDiagnostics trace) throws ApiException {
		if (limits.webmAudio() && limits.webmSeconds() <= 0) return;
		try (ParcelFileDescriptor descriptor = attachment.fileHolder.openFileDescriptor();
				MediaMetadataRetriever retriever = new MediaMetadataRetriever()) {
			retriever.setDataSource(descriptor.getFileDescriptor());
			String audio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO);
			if (!limits.webmAudio() && "yes".equalsIgnoreCase(audio)) {
				if (trace != null) trace.event("attachment_rejected reason=webm_audio");
				throw attachmentError(configuration, R.string.fourchan_attachment_audio);
			}
			String duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
			if (limits.webmSeconds() > 0 && duration != null && Long.parseLong(duration) > limits.webmSeconds() * 1000L) {
				if (trace != null) trace.event("attachment_rejected reason=webm_duration");
				throw attachmentError(configuration, R.string.fourchan_attachment_duration, limits.webmSeconds());
			}
		} catch (IOException | RuntimeException e) {
			// Let the server validate videos whose metadata Android cannot read.
			if (trace != null) trace.failure("attachment_metadata_unavailable", e);
		}
	}

	private static boolean isBrowserChallenge(HttpResponse response) {
		int code = response.getResponseCode();
		boolean cloudflare = false;
		for (Map.Entry<String, List<String>> header : response.getHeaderFields().entrySet()) {
			String name = header.getKey();
			if ("cf-mitigated".equalsIgnoreCase(name)) {
				for (String value : header.getValue()) {
					if ("challenge".equalsIgnoreCase(value)) return true;
				}
			}
			if ("cf-ray".equalsIgnoreCase(name)) cloudflare = true;
		}
		// A Cloudflare 403/503 may omit cf-mitigated on the JSON endpoints.
		return cloudflare && (code == HttpURLConnection.HTTP_FORBIDDEN
				|| code == HttpURLConnection.HTTP_UNAVAILABLE);
	}

	private static boolean hasHeader(HttpResponse response, String name) {
		for (String key : response.getHeaderFields().keySet()) {
			if (name.equalsIgnoreCase(key)) return true;
		}
		return false;
	}

	/** One-line dump of every response header, for the shared diagnostics log. */
	private static String headerReport(HttpResponse response) {
		StringBuilder builder = new StringBuilder();
		boolean includeStatus = true;
		for (Map.Entry<String, List<String>> entry : response.getHeaderFields().entrySet()) {
			String name = entry.getKey();
			if (name == null) {
				// OkHttp keeps the status line under a null key.
				if (includeStatus && entry.getValue() != null) {
					for (String value : entry.getValue()) {
						appendReport(builder, "status", value, 200);
					}
					includeStatus = false;
				}
				continue;
			}
			if (entry.getValue() == null) continue;
			for (String value : entry.getValue()) {
				boolean setCookie = "Set-Cookie".equalsIgnoreCase(name);
				appendReport(builder, name, value, setCookie ? 500 : 240);
			}
		}
		return builder.length() == 0 ? "none" : builder.toString();
	}

	private static void appendReport(StringBuilder builder, String name, String value, int limit) {
		if (builder.length() > 0) builder.append(" | ");
		builder.append(name).append(": ");
		builder.append(value.length() > limit ? value.substring(0, limit) + "…" : value);
	}

	/** Short report of the CAPTCHA ticket: its timestamp prefix, length and fingerprint. */
	private static String ticketReport(String ticket) {
		if (StringUtils.isEmpty(ticket)) return "none";
		int dot = ticket.indexOf('.');
		String prefix = dot > 0 ? ticket.substring(0, dot) : ticket;
		return "prefix=" + prefix + " len=" + ticket.length()
				+ " fp=" + FourchanBrowserSession.fingerprint(ticket);
	}

	private static Bitmap decodeBase64Bitmap(String base64) {
		if (StringUtils.isEmpty(base64)) return null;
		try {
			byte[] bytes = Base64.decode(base64.replaceAll("\\s+", ""), 0);
			return bytes.length == 0 ? null : BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	private static Bitmap decodeInlineImage(String html) {
		if (StringUtils.isEmpty(html)) return null;
		Matcher matcher = INLINE_IMAGE.matcher(html);
		return matcher.find() ? decodeBase64Bitmap(matcher.group(1)) : null;
	}

	private static void recycleBitmaps(List<Bitmap> items, Bitmap questionImage) {
		for (Bitmap bitmap : items) {
			bitmap.recycle();
		}
		if (questionImage != null) questionImage.recycle();
	}

	private static String questionPreview(JSONObject task) {
		if (task == null) return "none";
		String text = task.optString("str");
		if (StringUtils.isEmpty(text)) return task.has("img") ? "image" : "text:empty";
		return printableHead(text.replaceAll("<[^>]{1,200}>", " ").replaceAll("\\s+", " ").trim(), 80);
	}

	/**
	 * Parses the CAPTCHA payload. 4chan returns raw JSON without the {@code framed}
	 * parameter and an HTML shell with {@code window.parent.postMessage} when it decides to
	 * answer in the framed form, so the embedded object is tried as a fallback.
	 */
	private static JSONObject parseCaptchaPayload(String text) throws JSONException {
		JSONObject jsonObject;
		try {
			jsonObject = new JSONObject(text);
		} catch (JSONException e) {
			JSONObject embedded = extractPostMessageJson(text);
			if (embedded == null) {
				logUnrecognizedCaptchaResponse(text);
				throw e;
			}
			FourchanBrowserSession.log("captcha_framed_payload keys=" + jsonKeys(embedded));
			jsonObject = embedded;
		}
		// 4chan wraps the challenge into {"twister": {...}} when it answers in the framed form.
		// The challenge, images, ttl and cooldown live inside the wrapper.
		JSONObject twister = jsonObject.optJSONObject("twister");
		if (twister == null) return jsonObject;
		FourchanBrowserSession.log("captcha_twister keys=" + jsonKeys(twister));
		java.util.Iterator<String> keys = jsonObject.keys();
		while (keys.hasNext()) {
			String key = keys.next();
			if (!twister.has(key)) twister.put(key, jsonObject.opt(key));
		}
		return twister;
	}

	private static JSONObject extractPostMessageJson(String text) {
		int marker = text.indexOf("postMessage");
		if (marker < 0) return null;
		int start = text.indexOf('{', marker);
		if (start < 0) return null;
		int depth = 0;
		boolean inString = false;
		char quote = 0;
		for (int i = start; i < text.length(); i++) {
			char c = text.charAt(i);
			if (inString) {
				if (c == '\\') {
					i++;
				} else if (c == quote) {
					inString = false;
				}
			} else if (c == '"' || c == '\'') {
				inString = true;
				quote = c;
			} else if (c == '{') {
				depth++;
			} else if (c == '}' && --depth == 0) {
				try {
					return new JSONObject(text.substring(start, i + 1));
				} catch (JSONException e) {
					return null;
				}
			}
		}
		return null;
	}

	/**
	 * Records a bounded, sanitized signature of a CAPTCHA response that is not a JSON object.
	 * The body may carry a challenge token, so only the length, the first characters, the HTML
	 * marker, the page title and a short body excerpt are kept.
	 */
	private static void logUnrecognizedCaptchaResponse(String text) {
		int scan = Math.min(text.length(), 8192);
		String lower = text.substring(0, scan).toLowerCase(Locale.ROOT);
		boolean html = lower.contains("<!doctype") || lower.contains("<html");
		String title = "none";
		int start = lower.indexOf("<title>");
		if (start >= 0) {
			int end = lower.indexOf("</title>", start + 7);
			if (end > start + 7 && end - start <= 256) {
				title = printableHead(text.substring(start + 7, end).trim(), 60);
			}
		}
		FourchanBrowserSession.log("captcha_body len=" + text.length()
				+ " head=" + printableHead(text, 24) + " html=" + html + " title=" + title
				+ " text=" + (html ? htmlText(text, scan) : "none")
				+ " body=" + printableBody(text, 1800));
	}

	/** Single-line, printable excerpt of a short response body, used for diagnostics only. */
	private static String printableBody(String text, int limit) {
		StringBuilder builder = new StringBuilder(Math.min(text.length(), limit));
		for (int i = 0; i < text.length() && builder.length() < limit; i++) {
			char c = text.charAt(i);
			builder.append(c >= 0x20 && c != 0x7f ? c : ' ');
		}
		return builder.toString().replaceAll("\\s+", " ").trim();
	}

	/** First printable words of an HTML page, with tags removed. Used only for diagnostics. */
	private static String htmlText(String text, int scan) {
		String chunk = text.substring(0, scan);
		int body = chunk.toLowerCase(Locale.ROOT).indexOf("<body");
		if (body >= 0) chunk = chunk.substring(body);
		StringBuilder plain = new StringBuilder();
		boolean inTag = false;
		for (int i = 0; i < chunk.length() && plain.length() < 160; i++) {
			char c = chunk.charAt(i);
			if (c == '<') {
				inTag = true;
			} else if (c == '>') {
				inTag = false;
			} else if (!inTag && c >= 0x20 && c != 0x7f) {
				plain.append(c);
			}
		}
		return printableHead(plain.toString().replaceAll("\\s+", " ").trim(), 120);
	}

	/**
	 * Forwards the cookies of the visible 4chan session. The anti-bot check behind the CAPTCHA
	 * (spur.us / mcl.io) stores its own cookies, so a native request that carries only the
	 * CloudFlare clearance is refused. Explicitly added cookies are skipped.
	 */
	private static void addSessionCookies(HttpRequest request, String host) {
		String cookies = FourchanBrowserSession.getStoredCookies(host);
		if (StringUtils.isEmpty(cookies)) return;
		for (String pair : cookies.split(";\\s*")) {
			int equals = pair.indexOf('=');
			if (equals <= 0) continue;
			String name = pair.substring(0, equals).trim();
			String value = pair.substring(equals + 1);
			if (name.isEmpty() || value.isEmpty()) continue;
			if (COOKIE_CLEARANCE.equals(name) || COOKIE_FOURCHAN_PASS.equals(name)) continue;
			request.addCookie(name, value);
		}
	}

	/** Strips markup and whitespace runs from a short server message for the log. */
	private static String plainText(String text, int limit) {
		return printableHead(text.replaceAll("(?is)<img\\b[^>]*>", " ")
				.replaceAll("(?is)</?(?:div|p|br|li|tr|td|ul|ol)\\b[^>]*>", " ")
				.replaceAll("(?is)<[^>]*>", "")
				.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<")
				.replace("&gt;", ">").replace("&quot;", "\"").replace("&#039;", "'")
				.replaceAll("\\s+", " ").trim(), limit);
	}

	private static String printableHead(String text, int limit) {
		int end = Math.min(text.length(), limit);
		StringBuilder builder = new StringBuilder(end);
		for (int i = 0; i < end; i++) {
			char c = text.charAt(i);
			builder.append(c >= 0x20 && c != 0x7f ? c : '.');
		}
		return builder.toString();
	}

	private static String jsonKeys(JSONObject jsonObject) {
		StringBuilder builder = new StringBuilder();
		java.util.Iterator<String> keys = jsonObject.keys();
		while (keys.hasNext() && builder.length() < 120) {
			if (builder.length() > 0) builder.append(',');
			builder.append(keys.next());
		}
		return builder.length() == 0 ? "none" : builder.toString();
	}

	private static String errorType(HttpException exception) {
		ErrorItem item = exception.getErrorItemAndHandle();
		return item != null && item.type != null ? item.type.name() : "UNKNOWN";
	}

	private SendPostResult readReplyResponse(FourchanChanLocator locator, SendPostData data, HttpResponse response)
			throws HttpException, ApiException, InvalidResponseException {
		int responseCode = response.getResponseCode();
		Uri redirect = response.getRedirectedUri();
		if ((responseCode == HttpURLConnection.HTTP_MOVED_TEMP || responseCode == HttpURLConnection.HTTP_SEE_OTHER)
				&& redirect != null && "https".equals(redirect.getScheme()) && locator.isThreadUri(redirect)
				&& data.boardName.equals(locator.getBoardName(redirect))
				&& data.threadNumber.equals(locator.getThreadNumber(redirect))) {
			String postNumber = locator.getPostNumber(redirect);
			if (postNumber != null && postNumber.matches("[1-9][0-9]*") && !postNumber.equals(data.threadNumber)) {
				response.cleanupAndDisconnect();
				return new SendPostResult(data.threadNumber, postNumber);
			}
		}
		String responseText = response.readString();
		FourchanBrowserSession.log("reply_payload len=" + responseText.length()
				+ " body=" + printableBody(responseText, 600));
		if (responseCode >= 200 && responseCode < 300) {
			Matcher matcher = PATTERN_POST_SUCCESS.matcher(responseText);
			if (matcher.find() && data.threadNumber.equals(matcher.group(1))) {
				String postNumber = matcher.group(2);
				if (postNumber != null && postNumber.matches("[1-9][0-9]*") && !postNumber.equals(data.threadNumber)) {
					return new SendPostResult(data.threadNumber, postNumber);
				}
			}
		}
		String errorMessage = readHtmlElementText(responseText, "span#errmsg", false);
		if (errorMessage != null) {
			int errorType = 0;
			if (errorMessage.toLowerCase(Locale.ROOT).contains("captcha")) {
				errorType = ApiException.SEND_ERROR_CAPTCHA;
			} else if (errorMessage.contains("No text entered")) {
				errorType = ApiException.SEND_ERROR_EMPTY_COMMENT;
			} else if (errorMessage.contains("No file selected")) {
				errorType = ApiException.SEND_ERROR_EMPTY_FILE;
			} else if (errorMessage.contains("File too large")) {
				errorType = ApiException.SEND_ERROR_FILE_TOO_BIG;
			} else if (errorMessage.contains("Field too long")) {
				errorType = ApiException.SEND_ERROR_FIELD_TOO_LONG;
			} else if (errorMessage.contains("You cannot reply to this thread anymore")) {
				errorType = ApiException.SEND_ERROR_CLOSED;
			} else if (errorMessage.contains("This board doesn't exist")) {
				errorType = ApiException.SEND_ERROR_NO_BOARD;
			} else if (errorMessage.contains("Specified thread does not exist")) {
				errorType = ApiException.SEND_ERROR_NO_THREAD;
			} else if (errorMessage.contains("You must wait")) {
				errorType = ApiException.SEND_ERROR_TOO_FAST;
			} else if (errorMessage.contains("Corrupted file or unsupported file type")) {
				errorType = ApiException.SEND_ERROR_FILE_NOT_SUPPORTED;
			} else if (errorMessage.contains("Duplicate file exists")) {
				errorType = ApiException.SEND_ERROR_FILE_EXISTS;
			} else if (errorMessage.contains("has been blocked due to abuse") || errorMessage.contains("banned")) {
				errorType = ApiException.SEND_ERROR_BANNED;
			} else if (errorMessage.contains("image replies has been reached")) {
				errorType = ApiException.SEND_ERROR_FILES_LIMIT;
			}
			if (errorType != 0) {
				throw new ApiException(errorType);
			}
			throw new ApiException(errorMessage);
		}
		if (responseCode == HttpURLConnection.HTTP_FORBIDDEN) {
			throw new ApiException(ApiException.SEND_ERROR_NO_ACCESS);
		}
		if (responseCode == 429) {
			throw new ApiException(ApiException.SEND_ERROR_TOO_FAST);
		}
		throw new InvalidResponseException();
	}

	@Override
	public SendDeletePostsResult onSendDeletePosts(SendDeletePostsData data) throws HttpException, ApiException {
		FourchanChanLocator locator = FourchanChanLocator.get(this);
		Uri uri = locator.createSysUri(data.boardName, "imgboard.php");
		UrlEncodedEntity entity = new UrlEncodedEntity("mode", "usrdel", "pwd", data.password);
		for (String postNumber : data.postNumbers) {
			entity.add(postNumber, "delete");
		}
		if (data.optionFilesOnly) {
			entity.add("onlyimgdel", "on");
		}
		String responseText = new HttpRequest(uri, data).setPostMethod(entity)
				.setRedirectHandler(strictUnsafeRedirectHandler)
                .perform()
				.readString();
		String errorMessage = readHtmlElementText(responseText, "span#errmsg", false);
		if (errorMessage != null) {
			int errorType = 0;
			if (errorMessage.contains("Password incorrect")) {
				errorType = ApiException.DELETE_ERROR_PASSWORD;
			} else if (errorMessage.contains("You must wait longer before deleting this post")) {
				errorType = ApiException.DELETE_ERROR_TOO_NEW;
			} else if (errorMessage.contains("You cannot delete a post this old")) {
				errorType = ApiException.DELETE_ERROR_TOO_OLD;
			} else if (errorMessage.contains("Can't find the post")) {
				errorType = ApiException.DELETE_ERROR_NOT_FOUND;
			} else if (errorMessage.contains("You cannot delete posts this often")) {
				errorType = ApiException.DELETE_ERROR_TOO_OFTEN;
			}
			if (errorType == ApiException.SEND_ERROR_CAPTCHA) {
				lastCaptchaPassData = null;
				lastCaptchaPassCookie = null;
			}
			if (errorType != 0) {
				throw new ApiException(errorType);
			}
			errorMessage = removeErrorFromMessage(errorMessage);
			CommonUtils.writeLog("4chan delete message", errorMessage);
			throw new ApiException(errorMessage);
		}
		return null;
	}

	@Override
	public SendReportPostsResult onSendReportPosts(SendReportPostsData data) throws HttpException, ApiException,
			InvalidResponseException {
		ReportReason reportReason = ReportReason.fromKey(data.type);
		FourchanChanConfiguration configuration = FourchanChanConfiguration.get(this);
		FourchanChanLocator locator = FourchanChanLocator.get(this);
		Uri uri = locator.createSysUri(data.boardName, "imgboard.php").buildUpon()
				.appendQueryParameter("mode", "report").appendQueryParameter("no", data.postNumbers.get(0)).build();
		boolean retry = false;
		String message;
		while (true) {
			CaptchaData captchaData = requireUserCaptcha(REQUIREMENT_REPORT, data.boardName, data.threadNumber, retry);
			retry = true;
			if (captchaData == null) {
				throw new ApiException(ApiException.REPORT_ERROR_NO_ACCESS);
			}
			UrlEncodedEntity entity = new UrlEncodedEntity("cat", reportReason.category, "cat_id", reportReason.value,
					"board", data.boardName);
			String captchaType = captchaData.get(CAPTCHA_DATA_KEY_TYPE);
			if (FourchanChanConfiguration.CAPTCHA_TYPE_4CHAN_CAPTCHA.equals(captchaType)) {
				entity.add("t-challenge", captchaData.get(CaptchaData.CHALLENGE));
				entity.add("t-response", captchaData.get(CaptchaData.INPUT));
			} else if (FourchanChanConfiguration.CAPTCHA_TYPE_RECAPTCHA_2.equals(captchaType)) {
				entity.add("g-recaptcha-response", captchaData.get(CaptchaData.INPUT));
			}
			String fourchanPassCookie = getFourchanPassCookie(configuration, data.boardName);
			HttpResponse response = new HttpRequest(uri, data).setPostMethod(entity)
					.addCookie(COOKIE_FOURCHAN_PASS, fourchanPassCookie)
					.setRedirectHandler(strictUnsafeRedirectHandler)
                    .perform();
			handleFourchanPass(response, data.boardName);
			String responseText = response.readString();
			message = readHtmlElementText(responseText, "font", true);
			if (message != null) {
				if (!message.contains("CAPTCHA")) {
					break;
				}
			} else {
				throw new InvalidResponseException();
			}
		}
		message = StringUtils.clearHtml(message).trim();
		int errorType = 0;
		if (message.contains("Report submitted") || message.contains("You have already reported this post")) {
			return null;
		} else if (message.contains("You cannot report a sticky")) {
			errorType = ApiException.REPORT_ERROR_NO_ACCESS;
		}
		if (errorType != 0) {
			throw new ApiException(errorType);
		}
		message = removeErrorFromMessage(message);
		CommonUtils.writeLog("4chan report message", message);
		throw new ApiException(message);
	}
}

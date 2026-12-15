package com.mishiranu.dashchan.chan.onechan;

import android.graphics.Bitmap;
import android.net.Uri;
import chan.content.ApiException;
import chan.content.ChanConfiguration;
import chan.content.ChanPerformer;
import chan.content.InvalidResponseException;
import chan.content.model.Board;
import chan.content.model.BoardCategory;
import chan.content.model.FileAttachment;
import chan.content.model.Icon;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.http.HttpException;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.HttpValidator;
import chan.http.UrlEncodedEntity;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.Preferences.OnechanCaNewsSort;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics;
import java.net.HttpURLConnection;
import java.time.DateTimeException;
import java.time.LocalDateTime;
import java.time.Month;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

public class OnechanChanPerformer extends ChanPerformer {
	private static final String SESSION_COOKIE = "PHPSESSID";
	private static final String SITE_SESSION_COOKIE = "key";
	private static final String SESSION = "onechan_session";
	private static final String SITE_SESSION = "onechan_site_session";
	private static final String VOTE_ENDPOINT = "onechan_vote_endpoint";
	private static final String BUMP_SORT_LINK = ".b-blog-panel_b-submenu a[href='/news/sort/updated_at/']";
	private static final String ENTRY = ".b-blog-entry[id]";
	private static final String COMMENT = ".b-comment[id]";
	private static final String VOTE_CAPTCHA_FORM = "form[method=post]:has(input[name=captcha])";
	private static final String NUMBER = "[1-9][0-9]*";
	private static final Pattern CA_POST_ID = Pattern.compile(
			"(?:post|comment)_(?:(?:oo|rail|[0-9]+)_)?(" + NUMBER + ")");
	private static final Pattern DISCUSSION_REPLY_COUNT = Pattern.compile("(?iu)ответить\\s*\\(([0-9]+)\\)");
	private static final Pattern REPLY_COUNT = Pattern.compile("(?iu)обсуждение:\\s*([0-9]+)");
	private static final Pattern DATE = Pattern.compile(
			"([0-9]{1,2})\\s+([а-яА-ЯёЁ]+)(?:\\s+([0-9]{4}))?\\s*@\\s*([0-9]{2}):([0-9]{2}):([0-9]{2})");
	private static final Pattern MEDIA = Pattern.compile("(?i).*\\.(?:jpe?g|png|gif|webp|webm|mp4)$");
	// Easter-egg smileys whose HTML has no class or text label.
	private static final Map<String, String> UNMARKED_SMILEYS = Map.of(
			"/img/lips.png", ":lips:", "/img/ssaksa.png", ":ssaksa:");
	private static final String[] MONTHS = {"января", "февраля", "марта", "апреля", "мая", "июня",
			"июля", "августа", "сентября", "октября", "ноября", "декабря"};
	private volatile NewsSession bumpSession;
	private volatile OnechanCaNewsSort appliedNewsSort;
	private volatile boolean siteCategoriesLoaded;

	private OnechanChanLocator locator() {
		return (OnechanChanLocator) get().locator;
	}

	private OnechanChanConfiguration configuration() {
		return (OnechanChanConfiguration) get().configuration;
	}

	private static Document readDocument(HttpResponse response, Uri page) throws HttpException {
		return Jsoup.parse(response.readString(), page.toString());
	}

	/**
	 * Performs a page request and writes one logcat line before and after it for the
	 * 1chan.ca channel. The log shows whether the clearance cookie is present, which user
	 * agent is used and what Cloudflare answered, so one device run is enough to diagnose
	 * the bridge. The 1chan.ink channel keeps the silent request path.
	 */
	private HttpResponse perform(HttpRequest request, Uri uri) throws HttpException {
		OnechanChanLocator locator = locator();
		boolean bridge = locator.hasDiscussionBoards;
		if (bridge) {
			OnechanBrowserSession.log("native_request path=" + uri.getPath()
					+ " " + OnechanBrowserSession.cookieStatus()
					+ " " + OnechanBrowserSession.userAgentStatus());
		}
		try {
			HttpResponse response = request.perform();
			if (bridge) {
				String status = "status=" + response.getResponseCode()
						+ " cfMitigated=" + hasHeader(response, "cf-mitigated")
						+ " type=" + header(response, "content-type");
				OnechanDiagnostics.setLastResponse(status);
				OnechanBrowserSession.log("native_response path=" + uri.getPath() + " " + status);
			}
			return response;
		} catch (HttpException e) {
			if (bridge) {
				// The site no longer accepts the copy: drop it and let the user pass again.
				String type = errorName(e);
				if (e.getResponseCode() == HttpURLConnection.HTTP_FORBIDDEN) {
					OnechanBrowserSession.clearOnForbidden(e.getResponseCode());
				} else {
					OnechanBrowserSession.clearOnChallenge(e.getResponseCode(), type);
				}
				String status = "status=failed error=" + type;
				OnechanDiagnostics.setLastResponse(status);
				OnechanBrowserSession.log("native_error path=" + uri.getPath()
						+ " code=" + e.getResponseCode() + " type=" + type);
			}
			throw e;
		}
	}

	private static boolean hasHeader(HttpResponse response, String name) {
		for (String key : response.getHeaderFields().keySet()) {
			if (key != null && key.equalsIgnoreCase(name)) return true;
		}
		return false;
	}

	private static String header(HttpResponse response, String name) {
		for (Map.Entry<String, List<String>> entry : response.getHeaderFields().entrySet()) {
			if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(name)) {
				List<String> values = entry.getValue();
				return values != null && !values.isEmpty() ? values.get(0) : "none";
			}
		}
		return "none";
	}

	private static String errorName(HttpException exception) {
		ErrorItem item = exception.getErrorItemAndHandle();
		return item != null && item.type != null ? item.type.name() : "UNKNOWN";
	}

	@Override
	public ReadBoardsResult onReadBoards(ReadBoardsData data) {
		OnechanChanConfiguration configuration = configuration();
		ArrayList<Board> boards = new ArrayList<>();
		for (String name : new String[] {OnechanChanConfiguration.APPROVED, OnechanChanConfiguration.BOARD,
				OnechanChanConfiguration.HIDDEN}) {
			boards.add(new Board(name, configuration.getBoardTitle(name)));
		}
		if (locator().hasDiscussionBoards) {
			for (String name : new String[] {"oo", "rail"}) {
				boards.add(new Board(name, configuration.getBoardTitle(name)));
			}
		}
		return new ReadBoardsResult(new BoardCategory(null, boards.toArray(new Board[0])));
	}

	@Override
	public ReadThreadsResult onReadThreads(ReadThreadsData data) throws HttpException, InvalidResponseException {
		OnechanChanLocator locator = locator();
		Uri page = locator.createBoardUri(data.boardName, data.pageNumber);
		boolean discussion = locator.isDiscussionBoard(data.boardName);
		OnechanCaNewsSort sort = locator instanceof OnechanCaLocator && !discussion
				? Preferences.getOnechanCaNewsSort() : null;
		if (locator.hasDiscussionBoards) data.holder.setMayResolveFirewallBlock(false);
		NewsSession savedSession = bumpSession;
		HttpRequest request = new HttpRequest(page, data);
		if (savedSession != null) {
			savedSession.addCookies(request);
			if (sort == null || sort == appliedNewsSort) request.setValidator(data.validator);
		}
		HttpResponse response = perform(request, page);
		HttpValidator validator = response.getValidator();
		NewsSession session = NewsSession.read(response, savedSession);
		Document document = readDocument(response, page);
		Uri sortUri = !discussion ? findNewsSortChange(document, page, sort) : null;
		if (sortUri != null) {
			// The site saves its sort preference in the session for every page of the feed.
			response = session.addCookies(new HttpRequest(sortUri, data))
					.addHeader("Referer", page.toString()).setSuccessOnly(false).perform();
			try {
				if (response.getResponseCode() != 303) response.checkResponseCode();
				session = NewsSession.read(response, session);
			} finally {
				response.cleanupAndDisconnect();
			}
			response = perform(session.addCookies(new HttpRequest(page, data)), page);
			validator = response.getValidator();
			session = NewsSession.read(response, session);
			document = readDocument(response, page);
			if (findNewsSortChange(document, page, sort) != null) throw new InvalidResponseException();
		}
		ArrayList<Posts> threads = new ArrayList<>();
		LinkedHashSet<String> categories = new LinkedHashSet<>();
		for (Element entry : document.select(ENTRY)) {
			String number = readPostNumber(entry, "post_");
			if (number == null) continue;
			Post post = readEntry(entry, number, true, discussion);
			Element info = entry.selectFirst(discussion ? ".b-blog-entry_b-info" : ".b-blog-entry_b-info_b-link");
			Matcher count = (discussion ? DISCUSSION_REPLY_COUNT : REPLY_COUNT).matcher(info != null ? info.text() : "");
			threads.add(new Posts(post).addPostsCount(count.find() ? 1 + Integer.parseInt(count.group(1)) : 1));
			Element category = entry.selectFirst(".b-blog-entry_b-header_m-category");
			if (category != null && !category.text().isEmpty() && categories.size() < 100) categories.add(category.text());
		}
		configuration().rememberCategories(categories);
		if (threads.isEmpty() && document.selectFirst(".b-blog-panel") == null) throw new InvalidResponseException();
		int lastPage = Math.max(0, data.pageNumber);
		String pagination = discussion ? "a[href^=/" + data.boardName + "/]" : "a[href^=/news/]";
		for (Element link : document.select(pagination)) {
			Uri target = Uri.parse(link.absUrl("href"));
			if (data.boardName.equals(locator.getBoardName(target))) {
				int candidate = locator.getBoardPageNumber(target);
				if (candidate < Integer.MAX_VALUE) lastPage = Math.max(lastPage, candidate);
			}
		}
		get().configuration.storePagesCount(data.boardName, lastPage + 1);
		bumpSession = session;
		if (sort != null) appliedNewsSort = sort;
		return new ReadThreadsResult(threads).setValidator(validator);
	}

	private Uri findNewsSortChange(Document document, Uri page, OnechanCaNewsSort sort) {
		if (sort != OnechanCaNewsSort.CREATED) {
			return document.selectFirst(BUMP_SORT_LINK) != null ? locator().createBumpSortUri() : null;
		}
		for (Element link : document.select(".b-blog-panel_b-submenu a[href]")) {
			if (!"создания".equalsIgnoreCase(link.text())) continue;
			Uri uri = Uri.parse(link.absUrl("href"));
			List<String> segments = uri.getPathSegments();
			if (segments.size() == 3 && "news".equals(segments.get(0)) && "sort".equals(segments.get(1))
					&& !"updated_at".equals(segments.get(2)) && page.getScheme().equals(uri.getScheme())
					&& page.getHost().equals(uri.getHost()) && page.getPort() == uri.getPort()) return uri;
		}
		return null;
	}

	private String readPostNumber(Element element, String prefix) {
		String id = element.id();
		if (!id.startsWith(prefix)) return null;
		if (locator().hasDiscussionBoards) {
			Matcher matcher = CA_POST_ID.matcher(id);
			return matcher.matches() ? matcher.group(1) : null;
		}
		String number = id.substring(prefix.length());
		return number.matches(NUMBER) ? number : null;
	}

	private record NewsSession(String id, String key) {
		static NewsSession read(HttpResponse response, NewsSession previous) {
			String id = response.getCookieValue(SESSION_COOKIE);
			String key = response.getCookieValue(SITE_SESSION_COOKIE);
			return new NewsSession(id != null || previous == null ? id : previous.id,
					key != null || previous == null ? key : previous.key);
		}

		HttpRequest addCookies(HttpRequest request) {
			return request.addCookie(SESSION_COOKIE, id).addCookie(SITE_SESSION_COOKIE, key)
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE);
		}
	}

	@Override
	public ReadPostsResult onReadPosts(ReadPostsData data) throws HttpException, InvalidResponseException {
		OnechanChanLocator locator = locator();
		Uri page = locator.createThreadUri(data.boardName, data.threadNumber);
		boolean discussion = locator.isDiscussionBoard(data.boardName);
		if (locator.hasDiscussionBoards) data.holder.setMayResolveFirewallBlock(false);
		NewsSession session = bumpSession;
		HttpRequest request = new HttpRequest(page, data);
		if (session != null) session.addCookies(request).setValidator(data.validator);
		HttpResponse response = perform(request, page);
		HttpValidator validator = response.getValidator();
		bumpSession = NewsSession.read(response, session);
		Document document = readDocument(response, page);
		Element entry = document.getElementById("post_" + data.threadNumber);
		if (locator.hasDiscussionBoards && entry == null) {
			for (Element candidate : document.select(ENTRY)) {
				if (data.threadNumber.equals(readPostNumber(candidate, "post_"))) {
					entry = candidate;
					break;
				}
			}
		}
		if (entry == null || !entry.hasClass("b-blog-entry")) throw new InvalidResponseException();
		ArrayList<Post> posts = new ArrayList<>();
		boolean closed = !discussion && document.getElementById("comment_form") == null;
		posts.add(readEntry(entry, data.threadNumber, false, discussion).setClosed(closed));
		String comments = locator.hasDiscussionBoards ? COMMENT : ".l-comments-wrap " + COMMENT;
		for (Element comment : document.select(comments)) {
			String number = readPostNumber(comment, "comment_");
			if (number == null) continue;
			Element body = comment.selectFirst(".b-comment_b-body");
			if (body == null) throw new InvalidResponseException();
			Element info = comment.selectFirst(".b-comment_b-info");
			Post post = readContent(body, null).setPostNumber(number).setThreadNumber(data.threadNumber)
					.setParentPostNumber(data.threadNumber).setTimestamp(parseDate(info));
			readAffiliation(post, comment);
			posts.add(post);
		}
		return new ReadPostsResult(posts).setValidator(validator).setFullThread(true);
	}

	private Post readEntry(Element entry, String number, boolean preview, boolean discussion)
			throws InvalidResponseException {
		Element body = entry.selectFirst(".b-blog-entry_b-body");
		Element header = entry.selectFirst(".b-blog-entry_b-header");
		if (body == null || header == null) throw new InvalidResponseException();
		OnechanChanLocator locator = locator();
		Element title = null;
		for (Element link : header.select("a[href]")) {
			Uri target = Uri.parse(link.absUrl("href"));
			if (locator.isThreadUri(target) && number.equals(locator.getThreadNumber(target))) {
				title = link;
				break;
			}
		}
		String external = null;
		if (title == null) {
			title = header.selectFirst("a.m-external[href]");
			if (title != null) {
				Uri target = Uri.parse(title.absUrl("href"));
				if (target.getHost() != null && locator.isWebScheme(target)) external = target.toString();
			}
		}
		if (title == null && !discussion) throw new InvalidResponseException();
		if (external != null) {
			body = body.clone();
			body.prependElement("p").appendElement("a").attr("href", external).text(title.text());
		}
		Element info = entry.selectFirst(discussion ? ".b-blog-entry_b-info" : ".b-blog-entry_b-info_b-control");
		Post post = readContent(body, preview ? number : null).setPostNumber(number).setThreadNumber(number)
				.setSubject(title != null ? title.text() : null).setTimestamp(parseDate(info))
				.setSticky(header.selectFirst(".b-blog-entry_b-header_b-pinned-icon") != null);
		readAffiliation(post, entry);
		Element rating = entry.selectFirst(".js-rate");
		if (rating != null && entry.selectFirst("a.js-rate-up-button, a.js-rate-down-button") != null) {
			try {
				int score = Integer.parseInt(rating.text().replace('\u2212', '-'));
				if (score != Integer.MIN_VALUE) post.setVote(Math.max(0, score), Math.max(0, -score));
			} catch (NumberFormatException e) {
				// Older and unrated news can render text in the rating slot.
			}
		}
		return post;
	}

	@Override
	public SendVotePostResult onSendVotePost(SendVotePostData data) throws HttpException, InvalidResponseException,
			ApiException {
		if (!OnechanChanConfiguration.isFeed(data.boardName) || !data.threadNumber.equals(data.postNumber)
				|| !data.threadNumber.matches(NUMBER) || data.vote == SendVotePostData.VOTE_NONE) {
			throw new ApiException(ApiException.SEND_ERROR_NO_ACCESS);
		}
		Uri page = locator().createThreadUri(data.boardName, data.threadNumber);
		Uri endpoint = locator().createVoteUri(data.threadNumber, data.isLike);
		data.getHolder().setMayResolveFirewallBlock(false);
		long capture = PostingFormDiagnostics.captureId();
		if (data.refreshCaptcha) {
			CaptchaData captcha = data.captchaData;
			if (!isVoteCaptchaFor(captcha, page, endpoint) || !StringUtils.isEmpty(captcha.get(CaptchaData.INPUT))) {
				throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
			}
			recordVoteStage(capture, "captcha_refresh_requested");
			NewsSession session = new NewsSession(captcha.get(SESSION), captcha.get(SITE_SESSION));
			ReadCaptchaResult refreshed = readVoteCaptcha(data, page, endpoint, session);
			recordVoteStage(capture, "captcha_ready");
			return new SendVotePostResult(refreshed);
		}
		if (data.captchaData != null) return sendVoteAnswer(data, page, endpoint, capture);
		recordVoteStage(capture, "requested");
		NewsSession session = bumpSession;
		HttpRequest request = new HttpRequest(endpoint, data).addHeader("Referer", page.toString())
				.addHeader("Accept", "application/json").addHeader("X-Requested-With", "XMLHttpRequest")
				.setRedirectHandler(HttpRequest.RedirectHandler.NONE);
		if (session != null) session.addCookies(request);
		HttpResponse response = request.perform();
		session = NewsSession.read(response, session);
		bumpSession = session;
		try {
			Object result = new JSONObject(response.readString()).get("rate");
			if ("captcha".equals(result)) {
				recordVoteStage(capture, "captcha_required");
				ReadCaptchaResult captcha = readVoteCaptcha(data, page, endpoint, session);
				recordVoteStage(capture, "captcha_ready");
				return new SendVotePostResult(captcha);
			}
			if (Boolean.FALSE.equals(result)) {
				recordVoteStage(capture, "vote_refused");
				throw new ApiException(get().configuration.getResources().getString(R.string.onechan_vote_refused));
			}
			if (result instanceof Number || Boolean.TRUE.equals(result)) {
				return acceptVote(data, capture);
			}
			throw new InvalidResponseException();
		} catch (JSONException e) {
			throw new InvalidResponseException(e);
		}
	}

	private SendVotePostResult acceptVote(SendVotePostData data, long capture) {
		configuration().rememberConfirmedVote(data.threadNumber, data.vote);
		recordVoteStage(capture, "vote_accepted");
		return new SendVotePostResult();
	}

	private void recordVoteStage(long capture, String stage) {
		PostingFormDiagnostics.recordNetwork(capture, "onechan_vote stage=" + stage + " forum=" + get().name);
	}

	private ReadCaptchaResult readVoteCaptcha(SendVotePostData data, Uri page, Uri endpoint, NewsSession session)
			throws HttpException, InvalidResponseException {
		HttpResponse response = session.addCookies(new HttpRequest(endpoint, data))
				.addHeader("Referer", page.toString()).addHeader("Accept", "text/html").perform();
		session = NewsSession.read(response, session);
		Element form = readDocument(response, endpoint).selectFirst(VOTE_CAPTCHA_FORM);
		return readVoteCaptchaForm(form, data, page, endpoint, session);
	}

	private ReadCaptchaResult readVoteCaptchaForm(Element form, SendVotePostData data, Uri page,
			Uri endpoint, NewsSession session) throws HttpException, InvalidResponseException {
		if (form == null || (!form.attr("action").isEmpty() && !endpoint.toString().equals(form.absUrl("action")))) {
			throw new InvalidResponseException();
		}
		Element referer = form.selectFirst("input[type=hidden][name=referer]");
		if (referer == null || !page.toString().equals(referer.val())) throw new InvalidResponseException();
		CaptchaData captcha = new CaptchaData();
		captcha.put(SESSION, session.id());
		captcha.put(SITE_SESSION, session.key());
		captcha.put(CaptchaData.REFERER, referer.val());
		captcha.put(VOTE_ENDPOINT, endpoint.toString());
		return readImageCaptcha(form, endpoint, data, captcha);
	}

	private static boolean isVoteCaptchaFor(CaptchaData captcha, Uri page, Uri endpoint) {
		return captcha != null && !StringUtils.isEmpty(captcha.get(SESSION))
				&& page.toString().equals(captcha.get(CaptchaData.REFERER))
				&& endpoint.toString().equals(captcha.get(VOTE_ENDPOINT));
	}

	private SendVotePostResult sendVoteAnswer(SendVotePostData data, Uri page, Uri endpoint, long capture)
			throws HttpException, InvalidResponseException, ApiException {
		CaptchaData captcha = data.captchaData;
		String answer = captcha.get(CaptchaData.INPUT);
		String key = captcha.get(CaptchaData.CHALLENGE);
		if (!isVoteCaptchaFor(captcha, page, endpoint) || StringUtils.isEmpty(answer) || StringUtils.isEmpty(key)) {
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}
		UrlEncodedEntity entity = new UrlEncodedEntity("referer", page.toString(), "captcha_key", key, "captcha", answer);
		recordVoteStage(capture, "captcha_submitted");
		HttpResponse response;
		try {
			response = addSessionCookies(new HttpRequest(endpoint, data), captcha)
					.addHeader("Referer", endpoint.toString())
					.addHeader("Origin", "https://" + endpoint.getAuthority())
					.setPostMethod(entity).setSuccessOnly(false)
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
		} catch (HttpException e) {
			OnechanBrowserSession.clearOnChallenge(e.getResponseCode(), errorName(e));
			throw e;
		}
		NewsSession session;
		Element form;
		try {
			int status = response.getResponseCode();
			Uri target = response.getRedirectedUri();
			session = NewsSession.read(response, new NewsSession(captcha.get(SESSION), captcha.get(SITE_SESSION)));
			if (status == HttpURLConnection.HTTP_MOVED_TEMP || status == HttpURLConnection.HTTP_SEE_OTHER) {
				if (target != null && page.equals(target.buildUpon().fragment(null).build())) {
					bumpSession = session;
					return acceptVote(data, capture);
				}
				throw new InvalidResponseException();
			}
			response.checkResponseCode();
			form = readDocument(response, endpoint).selectFirst(VOTE_CAPTCHA_FORM);
		} finally {
			response.cleanupAndDisconnect();
		}
		if (form != null) recordVoteStage(capture, "captcha_rejected");
		ReadCaptchaResult nextCaptcha = readVoteCaptchaForm(form, data, page, endpoint, session);
		recordVoteStage(capture, "captcha_ready");
		return new SendVotePostResult(nextCaptcha);
	}

	private void readAffiliation(Post post, Element element) {
		Element icon = element.selectFirst("img[src*='/ico/homeboards/']");
		if (icon == null) return;
		Uri uri = readAffiliationIcon(icon);
		if (uri == null) return;
		String title = icon.parent() != null ? icon.parent().attr("title") : "";
		post.setIcons(new Icon(locator(), uri, !title.isEmpty() ? title : uri.getLastPathSegment()));
	}

	private Uri readAffiliationIcon(Element icon) {
		if (icon == null) return null;
		Uri uri = Uri.parse(icon.absUrl("src"));
		String path = uri.getPath();
		return "https".equals(uri.getScheme()) && locator().isChanHost(uri.getHost())
				&& path != null && path.startsWith("/ico/homeboards/") ? uri : null;
	}

	private void removePreviewContinuation(Element comment, String threadNumber) {
		OnechanChanLocator locator = locator();
		for (Element link : comment.select("a[href]")) {
			String label = link.text();
			if (!"Читать дальше".equalsIgnoreCase(label) && !"Читать далее".equalsIgnoreCase(label)) continue;
			Uri target = Uri.parse(link.absUrl("href"));
			if (!locator.isThreadUri(target) || !threadNumber.equals(locator.getThreadNumber(target))
					|| locator.getPostNumber(target) != null) continue;
			Element parent = link.parent();
			if (parent != comment && "p".equals(parent.normalName()) && parent.childrenSize() == 1
					&& parent.ownText().isEmpty()) {
				parent.remove();
			} else {
				link.remove();
			}
		}
	}

	private Post readContent(Element body, String previewThreadNumber) {
		Post post = new Post();
		Element comment = body.clone();
		comment.select("script, style, iframe, form").remove();
		if (previewThreadNumber != null) removePreviewContinuation(comment, previewThreadNumber);
		List<FileAttachment> files = new ArrayList<>();
		boolean onechanCa = locator() instanceof OnechanCaLocator;
		if (onechanCa) {
			for (Element image : comment.select(".mediaspoiler img.spoiler-media[src]")) {
				Uri source = Uri.parse(image.absUrl("src"));
				if (image.hasClass("smiley") || source.getPath() == null
						|| !locator().isImageExtension(source.getPath())) continue;
				Element eyeContainer = image.closest(".mediaspoiler").previousElementSibling();
				if (eyeContainer != null) eyeContainer.select("img.eye-icon").remove();
			}
		}
		for (Element image : comment.select("img[src]")) {
			Uri src = Uri.parse(image.absUrl("src"));
			String path = src.getEncodedPath();
			String smiley = path != null ? UNMARKED_SMILEYS.get(path) : null;
			if (smiley != null && OnechanChanMarkup.isSmileySource(locator(), src)) {
				image.addClass("smiley").attr("alt", smiley);
			}
			if (image.hasClass("smiley")) {
				if (OnechanChanMarkup.isSmileySource(locator(), src)) image.attr("src", src.toString());
				else image.removeAttr("src");
				continue;
			}
			if (src.getHost() == null || !"https".equals(src.getScheme()) || src.getPath() == null
					|| !MEDIA.matcher(src.getPath()).matches()) continue;
			Uri file = src;
			Element parent = image.parent();
			if (parent != null && parent.tagName().equals("a")) {
				Uri target = Uri.parse(parent.absUrl("href"));
				if (target.getHost() != null && "https".equals(target.getScheme()) && target.getPath() != null
						&& MEDIA.matcher(target.getPath()).matches()) file = target;
			}
			boolean spoiler = onechanCa && isHiddenImageMarkup(image)
					&& locator().isImageExtension(file.getPath());
			files.add(new FileAttachment().setFileUri(locator(), file).setThumbnailUri(locator(), src).setSpoiler(spoiler));
			if (spoiler) {
				// The thumbnail is rendered as an attachment. Remove its link from the comment as well.
				if (parent != null && parent.normalName().equals("a") && parent.childrenSize() == 1
						&& parent.ownText().isEmpty()) parent.remove();
				else image.remove();
			}
		}
		if (!files.isEmpty()) post.setAttachments(files);
		for (Element link : comment.select("a[href]")) {
			Uri uri = Uri.parse(link.absUrl("href"));
			if (locator().isThreadUri(uri)) {
				String fragment = locator().getPostNumber(uri);
				link.attr("href", uri.getEncodedPath() + (fragment != null ? "#" + fragment : ""));
			} else if ("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) {
				link.attr("href", uri.toString());
			}
		}
		return post.setComment(comment.html());
	}

	static boolean isHiddenImageMarkup(Element image) {
		return image.hasClass("spoiler-media") && image.closest(".mediaspoiler") != null;
	}

	private static long parseDate(Element element) {
		if (element == null) return 0;
		Matcher date = DATE.matcher(element.text());
		if (!date.find()) return 0;
		for (int i = 0; i < MONTHS.length; i++) {
			if (!MONTHS[i].equalsIgnoreCase(date.group(2))) continue;
			try {
				ZoneId zone = ZoneId.of("Europe/Moscow");
				ZonedDateTime now = ZonedDateTime.now(zone);
				String year = date.group(3);
				LocalDateTime time = LocalDateTime.of(year == null ? now.getYear() : Integer.parseInt(year),
						Month.of(i + 1), Integer.parseInt(date.group(1)), Integer.parseInt(date.group(4)),
						Integer.parseInt(date.group(5)), Integer.parseInt(date.group(6)));
				if (year == null && time.isAfter(now.toLocalDateTime().plusDays(1))) time = time.minusYears(1);
				return time.atZone(zone).toInstant().toEpochMilli();
			} catch (DateTimeException e) {
				return 0;
			}
		}
		return 0;
	}

	@Override
	public ReadCaptchaResult onReadCaptcha(ReadCaptchaData data) throws HttpException, InvalidResponseException {
		if (!OnechanChanConfiguration.isFeed(data.boardName)) throw new InvalidResponseException();
		if (data.mayShowLoadButton && configuration().hasAffiliations()
				&& (data.threadNumber != null || siteCategoriesLoaded)) {
			return new ReadCaptchaResult(CaptchaState.NEED_LOAD, null);
		}
		OnechanChanLocator locator = locator();
		boolean reply = data.threadNumber != null;
		Uri page = reply ? locator.createThreadUri(data.boardName, data.threadNumber) : locator.createAddUri();
		Uri endpoint = reply ? locator.createReplyUri(data.threadNumber) : locator.createAddUri();
		data.holder.setMayResolveFirewallBlock(false);
		CaptchaData captcha = new CaptchaData();
		if (!reply) {
			// The site's news form is only served once visiting the feed has created a session.
			Uri board = locator.createBoardUri(data.boardName, 0);
			HttpResponse response = new HttpRequest(board, data).perform();
			try {
				readSessionCookies(response, captcha);
			} finally {
				response.cleanupAndDisconnect();
			}
		}
		HttpResponse response = addSessionCookies(new HttpRequest(page, data), captcha)
				.setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
		readSessionCookies(response, captcha);
		Element form = readDocument(response, page).getElementById(reply ? "comment_form" : "blog_form");
		if (form == null || !endpoint.equals(Uri.parse(form.absUrl("action")))) throw new InvalidResponseException();
		LinkedHashMap<String, OnechanChanConfiguration.Affiliation> affiliations = new LinkedHashMap<>();
		for (Element option : form.select(".js-homeboard-select-link[name][title]")) {
			String id = option.attr("name");
			String title = option.attr("title");
			if (!id.isEmpty() && !title.isEmpty()) {
				affiliations.put(id, new OnechanChanConfiguration.Affiliation(title,
						readAffiliationIcon(option.selectFirst("img[src]"))));
			}
		}
		configuration().storeAffiliations(affiliations);
		if (!reply && !siteCategoriesLoaded) readSiteCategories(data, page, captcha);
		Element key = form.selectFirst("input[name=captcha_key]");
		if (key == null && form.selectFirst("input[name=captcha]") == null) {
			return new ReadCaptchaResult(CaptchaState.SKIP, captcha);
		}
		if (data.mayShowLoadButton) return new ReadCaptchaResult(CaptchaState.NEED_LOAD, null);
		return readImageCaptcha(form, page, data, captcha);
	}

	private void readSiteCategories(ReadCaptchaData data, Uri postingPage, CaptchaData captcha) throws HttpException {
		Uri endpoint = locator().buildPath("news", "cat").buildUpon().appendEncodedPath("").build();
		try {
			HttpResponse response = addSessionCookies(new HttpRequest(endpoint, data), captcha)
					.addHeader("Referer", postingPage.toString()).addHeader("Accept", "application/json")
					.addHeader("X-Requested-With", "XMLHttpRequest")
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
			readSessionCookies(response, captcha);
			JSONArray options = new JSONArray(response.readString());
			LinkedHashSet<String> categories = new LinkedHashSet<>();
			for (int i = 0; i < options.length() && categories.size() < 100; i++) {
				JSONObject option = options.optJSONObject(i);
				if (option == null || option.isNull("value")) continue;
				String title = option.optString("title").trim();
				if (!title.isEmpty()) categories.add(title + " <" + option.optString("value") + ">");
			}
			if (!categories.isEmpty()) {
				configuration().storeSiteCategories(categories);
				siteCategoriesLoaded = true;
			}
		} catch (HttpException e) {
			if (Thread.currentThread().isInterrupted()) throw e;
		} catch (JSONException ignored) {
			// Retain the cached choices and keep the custom category field usable.
		}
	}

	private ReadCaptchaResult readImageCaptcha(Element form, Uri page, HttpRequest.Preset data,
			CaptchaData captcha) throws HttpException, InvalidResponseException {
		Element key = form.selectFirst("input[name=captcha_key]");
		Element image = form.selectFirst("img#captchaimage[src], img[src*=/captcha/]");
		if (image == null || key == null || key.val().isEmpty()) throw new InvalidResponseException();
		Uri imageUri = Uri.parse(image.absUrl("src"));
		if (!"https".equals(imageUri.getScheme()) || !page.getAuthority().equals(imageUri.getAuthority())
				|| !"/captcha/".equals(imageUri.getPath()) || !key.val().equals(imageUri.getQueryParameter("key"))) {
			throw new InvalidResponseException();
		}
		HttpResponse imageResponse = addSessionCookies(new HttpRequest(imageUri, data), captcha)
				.addHeader("Referer", page.toString()).setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
		readSessionCookies(imageResponse, captcha);
		Bitmap bitmap = imageResponse.readBitmap();
		if (bitmap == null || captcha.get(SESSION) == null) throw new InvalidResponseException();
		captcha.put(CaptchaData.CHALLENGE, key.val());
		ChanConfiguration.Captcha.Input input = OnechanChanConfiguration.CAPTCHA_INPUT;
		if (locator().hasDiscussionBoards && form.selectFirst("input[name=captcha][inputmode=numeric], "
				+ "input[name=captcha][type=number]") == null) {
			input = ChanConfiguration.Captcha.Input.ALL;
		}
		return new ReadCaptchaResult(CaptchaState.CAPTCHA, captcha).setImage(bitmap).setInput(input)
				.setValidity(ChanConfiguration.Captcha.Validity.SHORT_LIFETIME);
	}

	private static void readSessionCookies(HttpResponse response, CaptchaData captcha) {
		String session = response.getCookieValue(SESSION_COOKIE);
		String key = response.getCookieValue(SITE_SESSION_COOKIE);
		if (session != null) captcha.put(SESSION, session);
		if (key != null) captcha.put(SITE_SESSION, key);
	}

	private static HttpRequest addSessionCookies(HttpRequest request, CaptchaData captcha) {
		return captcha != null ? request.addCookie(SESSION_COOKIE, captcha.get(SESSION))
				.addCookie(SITE_SESSION_COOKIE, captcha.get(SITE_SESSION)) : request;
	}

	@Override
	public SendPostResult onSendPost(SendPostData data) throws HttpException, ApiException,
			InvalidResponseException {
		if (!OnechanChanConfiguration.isFeed(data.boardName)) throw new ApiException(ApiException.SEND_ERROR_NO_ACCESS);
		OnechanChanLocator locator = locator();
		boolean reply = data.threadNumber != null;
		Uri endpoint = reply ? locator.createReplyUri(data.threadNumber) : locator.createAddUri();
		Uri page = reply ? locator.createThreadUri(data.boardName, data.threadNumber) : endpoint;
		String comment = StringUtils.emptyIfNull(data.comment);
		UrlEncodedEntity entity = new UrlEncodedEntity("homeboard", data.userIcon != null ? data.userIcon : "anonymous",
				"email", "", "text", comment);
		if (reply) {
			entity.add("post_id", data.threadNumber);
		} else {
			if (StringUtils.isEmpty(data.subject)) throw new ApiException(ApiException.SEND_ERROR_EMPTY_SUBJECT);
			if (comment.codePointCount(0, comment.length()) > 1024) {
				throw new ApiException(ApiException.SEND_ERROR_FIELD_TOO_LONG, ApiException.FLAG_KEEP_CAPTCHA);
			}
			entity.add("title", data.subject);
			entity.add("link", StringUtils.emptyIfNull(data.newsFields.link()).trim());
			entity.add("category", StringUtils.emptyIfNull(data.newsFields.category()).trim());
			entity.add("text_full", StringUtils.emptyIfNull(data.newsFields.fullText()));
			if (data.newsFields.hidden()) entity.add("hidepost", "on");
		}
		if (data.captchaData != null) {
			entity.add("captcha_key", data.captchaData.get(CaptchaData.CHALLENGE));
			entity.add("captcha", data.captchaData.get(CaptchaData.INPUT));
		}
		data.getHolder().setMayResolveFirewallBlock(false);
		HttpResponse response;
		try {
			response = addSessionCookies(new HttpRequest(endpoint, data), data.captchaData)
					.addHeader("Referer", page.toString()).setPostMethod(entity).setSuccessOnly(false)
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
		} catch (HttpException e) {
			OnechanBrowserSession.clearOnChallenge(e.getResponseCode(), errorName(e));
			throw e;
		}
		int status = response.getResponseCode();
		if (status >= 400) {
			try {
				response.checkResponseCode();
			} finally {
				response.cleanupAndDisconnect();
			}
			throw new HttpException(status, null);
		}
		Uri target = response.getRedirectedUri();
		if (target != null) {
			response.cleanupAndDisconnect();
			String thread = locator.getThreadNumber(target);
			String post = locator.getPostNumber(target);
			if (!"https".equals(target.getScheme()) || !page.getHost().equals(target.getHost())
					|| !locator.isThreadUri(target) || (reply && !data.threadNumber.equals(thread))) {
				throw new InvalidResponseException();
			}
			if (!reply || post != null) return new SendPostResult(thread, reply ? post : thread);
			if (!"comment_form".equals(target.getFragment())) throw new InvalidResponseException();
			response = addSessionCookies(new HttpRequest(page, data), data.captchaData)
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
		}
		Document document = readDocument(response, page);
		Element error = document.getElementById(reply ? "comment_form_error" : "blog_form_error");
		if (document.selectFirst("input[name=captcha].g-input-error") != null) {
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}
		if (error != null && !error.text().isEmpty()) {
			String message = error.text();
			if (message.toLowerCase(Locale.ROOT).contains("капч")) throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
			throw new ApiException(message);
		}
		throw new InvalidResponseException();
	}
}

package com.mishiranu.dashchan.chan.pikabu;

import android.webkit.CookieManager;
import chan.content.ApiException;
import chan.content.ChanConfiguration;
import chan.content.ChanPerformer;
import chan.content.InvalidResponseException;
import chan.content.model.Board;
import chan.content.model.BoardCategory;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.http.CookieBuilder;
import chan.http.HttpException;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.HttpValidator;
import chan.http.UrlEncodedEntity;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.net.UserAgentProvider;
import com.mishiranu.dashchan.util.Hasher;
import com.mishiranu.dashchan.util.NetworkActivityCheck;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Objects;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONException;
import org.json.JSONArray;
import org.json.JSONObject;
import org.jsoup.Jsoup;

public class PikabuChanPerformer extends ChanPerformer {
	private static final int COMMENTS_BATCH_SIZE = PikabuCommentPlan.BATCH_SIZE;
	private static final int COMMUNITIES_PAGE_SIZE = 50;
	private static final int MAX_COMMUNITIES = 200;
	private static final String PIKABU_REFERER = "https://pikabu.ru/";
	private static final Pattern REPLY_PREFIX = Pattern.compile(
			"\\A[\\t ]*>>(\\d+)[\\t ]*(?:\\r?\\n|\\z)");
	private static final String[] COMMENT_MARKUP_OPEN = {
			"[b]", "[i]", "[s]"
	};
	private static final String[] COMMENT_MARKUP_CLOSE = {
			"[/b]", "[/i]", "[/s]"
	};
	private static final String[] COMMENT_HTML_OPEN = {
			"<b>", "<i>", "<strike>"
	};
	private static final String[] COMMENT_HTML_CLOSE = {
			"</b>", "</i>", "</strike>"
	};
	private static final String HTML_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9," +
			"image/avif,image/webp,image/apng,*/*;q=0.8";
	private static final HttpRequest.RedirectHandler PIKABU_REDIRECT_HANDLER = response ->
			isPikabuDomain(response.getRedirectedUri())
					? HttpRequest.RedirectHandler.BROWSER.onRedirect(response)
					: HttpRequest.RedirectHandler.Action.CANCEL;

	private static boolean isPikabuDomain(android.net.Uri uri) {
		if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())) return false;
		String host = uri.getHost();
		return host != null && ("pikabu.ru".equalsIgnoreCase(host)
				|| host.toLowerCase(java.util.Locale.US).endsWith(".pikabu.ru"));
	}

	private HttpRequest prepareRequest(android.net.Uri uri, HttpRequest.Preset preset) {
		String userAgent = UserAgentProvider.getInstance().getUserAgent();
		HttpRequest request = new HttpRequest(uri, preset)
				.addHeader("User-Agent", userAgent)
				.addHeader("Accept-Language", "ru-RU,ru;q=0.9,en;q=0.5");
		PikabuChanConfiguration configuration = PikabuChanConfiguration.getConfiguration(this);
		String cookies = isPikabuDomain(uri) ? configuration.getAuthorizationCookies() : null;
		if (!StringUtils.isEmpty(cookies)) {
			String webViewCookies = getWebViewCookies(uri);
			if (!StringUtils.isEmpty(webViewCookies)) {
				String mergedCookies = mergeCookies(cookies, webViewCookies);
				if (!cookies.equals(mergedCookies)) {
					configuration.storeAuthorization(mergedCookies, configuration.getAuthorizedUserName());
				}
				cookies = mergedCookies;
			}
		}
		if (isPikabuDomain(uri)) request.setRedirectHandler(PIKABU_REDIRECT_HANDLER);
		return StringUtils.isEmpty(cookies) ? request : request.addCookie(cookies);
	}

	private HttpRequest preparePageRequest(android.net.Uri uri, HttpRequest.Preset preset) {
		return prepareRequest(uri, preset).addHeader("Accept", HTML_ACCEPT);
	}

	private static String getWebViewCookies(android.net.Uri uri) {
		try {
			return CookieManager.getInstance().getCookie(uri.toString());
		} catch (RuntimeException e) {
			return null;
		}
	}

	private static void syncResponseCookies(android.net.Uri uri, HttpResponse response) {
		if (!isPikabuDomain(uri)) return;
		boolean changed = false;
		try {
			CookieManager cookieManager = CookieManager.getInstance();
			for (Map.Entry<String, List<String>> header : response.getHeaderFields().entrySet()) {
				if (header.getKey() == null || !"Set-Cookie".equalsIgnoreCase(header.getKey())) continue;
				for (String value : header.getValue()) {
					cookieManager.setCookie(uri.toString(), value);
					changed = true;
				}
			}
			if (changed) cookieManager.flush();
		} catch (RuntimeException e) {
			// The stored HTTP session remains authoritative when WebView cookies are unavailable.
		}
	}

	private HttpResponse perform(android.net.Uri uri, HttpRequest request) throws HttpException {
		HttpResponse response = request.perform();
		PikabuChanConfiguration configuration = PikabuChanConfiguration.getConfiguration(this);
		String current = configuration.getAuthorizationCookies();
		if (!StringUtils.isEmpty(current)) {
			String updated = mergeCookies(current, response);
			syncResponseCookies(uri, response);
			if (!current.equals(updated)) {
				configuration.storeAuthorization(updated, configuration.getAuthorizedUserName());
			}
		}
		return response;
	}

	private static CookieBuilder buildCookies(Map<String, String> cookies) {
		CookieBuilder builder = new CookieBuilder();
		for (Map.Entry<String, String> entry : cookies.entrySet()) builder.append(entry.getKey(), entry.getValue());
		return builder;
	}

	private static String mergeCookies(String current, String updated) {
		LinkedHashMap<String, String> cookies = new LinkedHashMap<>();
		mergeCookies(cookies, current);
		mergeCookies(cookies, updated);
		return buildCookies(cookies).build();
	}

	private static void mergeCookies(LinkedHashMap<String, String> cookies, String source) {
		if (StringUtils.isEmpty(source)) return;
		CookieBuilder parsed = new CookieBuilder().append(source);
		for (String key : parsed.getKeys()) {
			String value = extractCookieValue(source, key);
			if (value != null) cookies.put(key, value);
		}
	}

	private static String mergeCookies(String current, HttpResponse response) {
		LinkedHashMap<String, String> cookies = new LinkedHashMap<>();
		mergeCookies(cookies, current);
		mergeCookies(cookies, response);
		return buildCookies(cookies).build();
	}

	private static void mergeCookies(LinkedHashMap<String, String> cookies, HttpResponse response) {
		for (Map.Entry<String, List<String>> header : response.getHeaderFields().entrySet()) {
			if (header.getKey() == null || !"Set-Cookie".equalsIgnoreCase(header.getKey())) continue;
			for (String value : header.getValue()) {
				int separator = value.indexOf(';');
				String nameValue = (separator >= 0 ? value.substring(0, separator) : value).trim();
				int equals = nameValue.indexOf('=');
				if (equals <= 0) continue;
				String name = nameValue.substring(0, equals).trim();
				String cookieValue = nameValue.substring(equals + 1);
				if (!isCookieName(name)) continue;
				String attributes = separator >= 0 ? value.substring(separator + 1) : "";
				boolean expired = attributes.matches("(?is).*(?:^|;)\\s*max-age\\s*=\\s*0(?:\\s*;|$).*");
				if (cookieValue.isEmpty() || "deleted".equalsIgnoreCase(cookieValue) || expired) cookies.remove(name);
				else cookies.put(name, cookieValue);
			}
		}
	}

	private static String extractCookieValue(String cookies, String key) {
		for (String part : cookies.split("; *")) {
			int equals = part.indexOf('=');
			if (equals > 0 && key.equals(part.substring(0, equals))) return part.substring(equals + 1);
		}
		return null;
	}

	private static boolean isCookieName(String name) {
		if (name.isEmpty()) return false;
		for (int i = 0; i < name.length(); i++) {
			char c = name.charAt(i);
			if (c <= 0x20 || c >= 0x7f || "()<>@,;:\\\"/[]?={}".indexOf(c) >= 0) return false;
		}
		return true;
	}

	@Override
	public ReadThreadsResult onReadThreads(ReadThreadsData data) throws HttpException, InvalidResponseException {
		PikabuChanLocator locator = PikabuChanLocator.get(this);
		if (!PikabuHtmlParser.isBoardName(data.boardName) || data.isCatalog()) {
			throw new InvalidResponseException();
		}
		android.net.Uri uri = locator.createBoardUri(data.boardName, data.pageNumber);
		HttpResponse response = perform(uri, preparePageRequest(uri, data)
				.setValidator(data.validator));
		String html = response.readString();
		PikabuHtmlParser.ParsedThreads parsed = PikabuHtmlParser.parseThreads(html, locator,
				data.boardName);
		if (!parsed.validPage) throw new InvalidResponseException();
		ChanConfiguration configuration = ChanConfiguration.get(this);
		String dynamicTitle = PikabuChanLocator.getDynamicBoardTitle(data.boardName);
		if (dynamicTitle != null) {
			configuration.storeBoardTitle(data.boardName,
					!StringUtils.isEmpty(parsed.title) ? parsed.title : dynamicTitle);
			if (!StringUtils.isEmpty(parsed.description)) {
				configuration.storeBoardDescription(data.boardName, parsed.description);
			}
		}
		if (parsed.pagesCount > 0) {
			configuration.storePagesCount(data.boardName, parsed.pagesCount);
		}
		return new ReadThreadsResult(parsed.threads).setValidator(response.getValidator());
	}

	@Override
	public ReadSearchPostsResult onReadSearchPosts(ReadSearchPostsData data)
			throws HttpException, InvalidResponseException {
		String query = data.searchQuery != null ? data.searchQuery.trim() : "";
		if (query.isEmpty()) return new ReadSearchPostsResult();
		PikabuChanLocator locator = PikabuChanLocator.get(this);
		android.net.Uri uri = locator.createSearchUri(query, data.pageNumber);
		HttpResponse response = perform(uri, preparePageRequest(uri, data));
		String html = response.readString();
		PikabuHtmlParser.ParsedThreads parsed = PikabuHtmlParser.parseSearch(html, locator, query);
		if (!parsed.validPage) throw new InvalidResponseException();
		ArrayList<Post> posts = new ArrayList<>();
		for (Posts thread : parsed.threads) {
			Post[] threadPosts = thread.getPosts();
			if (threadPosts != null && threadPosts.length > 0) posts.add(threadPosts[0]);
		}
		return new ReadSearchPostsResult(posts);
	}

	@Override
	public ReadPostsResult onReadPosts(ReadPostsData data) throws HttpException, InvalidResponseException {
		data.holder.setNetworkActivityOperation("pikabu_story");
		if (data instanceof PikabuReadData adaptive) return readAdaptivePosts(adaptive);
		PikabuChanLocator locator = PikabuChanLocator.get(this);
		android.net.Uri uri = locator.createThreadUri(data.boardName, data.threadNumber);
		HttpResponse response = perform(uri, preparePageRequest(uri, data)
				.setValidator(data.validator));
		String html = response.readString();
		PikabuHtmlParser.ParsedPosts parsed = PikabuHtmlParser.parsePosts(html, locator,
				data.threadNumber);
		if (!parsed.validPage || parsed.posts.length() == 0) throw new InvalidResponseException();
		Posts posts = parsed.posts;
		boolean fullThread = parsed.fullThread;
		if (!fullThread && !parsed.commentIds.isEmpty()) {
			try {
				ArrayList<Post> comments = readCommentsByIds(locator, data, data.threadNumber,
						parsed.commentIds);
				if (comments != null) {
					LinkedHashMap<String, Post> allPosts = mergePosts(posts, comments);
					posts = new Posts(allPosts.values());
					fullThread = parsed.expectedComments >= 0
							&& allPosts.size() - 1 >= parsed.expectedComments;
				}
			} catch (HttpException e) {
				// Fall through to the legacy read-only endpoint when a batch is unavailable.
			}
		}
		if (!fullThread) {
			try {
				data.holder.setNetworkActivityOperation("pikabu_xml");
				android.net.Uri commentsUri = locator.createThreadCommentsUri(data.threadNumber);
				ArrayList<Post> comments = PikabuHtmlParser.parseCommentsXml(perform(commentsUri,
						prepareRequest(commentsUri, data)).readString(), locator,
						data.threadNumber);
				if (parsed.expectedComments >= 0 && comments != null
						&& comments.size() >= parsed.expectedComments) {
					LinkedHashMap<String, Post> allPosts = mergePosts(posts, comments);
					posts = new Posts(allPosts.values());
					fullThread = true;
				}
			} catch (HttpException e) {
				// The story page remains usable if the read-only comments endpoint is unavailable.
			}
		}
		return new ReadPostsResult(posts).setValidator(response.getValidator()).setFullThread(fullThread);
	}

	public String authorizationContext() {
		PikabuChanConfiguration configuration = PikabuChanConfiguration.getConfiguration(this);
		if (!configuration.isAuthorized()) return "anonymous";
		String user = configuration.getAuthorizedUserName();
		if (StringUtils.isEmpty(user)) return null;
		return StringUtils.formatHex(Hasher.getInstanceSha256().calculate(
				("pikabu_account:" + user).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
	}

	private static LinkedHashMap<String, Post> indexPosts(Posts posts) {
		LinkedHashMap<String, Post> result = new LinkedHashMap<>();
		for (Post post : posts.getPosts()) result.put(post.getPostNumber(), post);
		return result;
	}

	private static List<String> postIds(List<Post> posts) {
		ArrayList<String> ids = new ArrayList<>(posts.size());
		for (Post post : posts) ids.add(post.getPostNumber());
		return ids;
	}

	private static boolean formatUnavailable(HttpException exception) {
		// The comment endpoint is optional. Its absence is not a missing story.
		int status = exception.getResponseCode();
		return status == 304 || status == 400 || status == 404 || status == 405 || status == 410
				|| status == 415 || status == 422;
	}

	private ArrayList<Post> readStrictComments(PikabuChanLocator locator, PikabuReadData data, List<String> ids)
			throws HttpException {
		try {
			return readCommentsByIds(locator, data, data.threadNumber, ids, true);
		} catch (HttpException e) {
			if (!formatUnavailable(e)) throw e;
			return null;
		}
	}

	private static boolean belongToTree(Iterable<Post> posts, Set<String> all, String op) {
		for (Post post : posts) {
			String id = post.getPostNumber();
			if (!all.contains(id) || !op.equals(post.getThreadNumber())) return false;
			if (!op.equals(id) && !PikabuCommentPlan.validId(post.getParentPostNumber())) return false;
		}
		return true;
	}

	private static void recordPlan(PikabuReadData data, PikabuHtmlParser.ParsedPosts parsed,
			int html, int cacheHits, int missing, String reason) {
		NetworkActivityCheck check = data.holder.getNetworkActivityCheck();
		if (check != null) check.event("pikabu_plan reason=" + reason + " tree_ids=" + parsed.commentIds.size()
				+ " tree_reliable=" + parsed.treeReliable + " expected_comments=" + parsed.expectedComments
				+ " html_ids=" + html + " cache_hits=" + cacheHits + " missing_ids=" + missing, false);
	}

	private ReadPostsResult completePikabu(PikabuReadData data, LinkedHashMap<String, Post> posts,
			HttpValidator pageValidator, String context, PikabuReadData.Mode mode, int count) throws InvalidResponseException {
		if (data.holder.isInterrupted() || !Objects.equals(context, authorizationContext())) {
			throw new InvalidResponseException();
		}
		long fullTime = mode == PikabuReadData.Mode.FULL ? context != null ? System.currentTimeMillis() : 0L
				: mode == PikabuReadData.Mode.INCREMENTAL ? data.baseline.fullTime : 0L;
		data.complete(mode, fullTime, context, count);
		NetworkActivityCheck check = data.holder.getNetworkActivityCheck();
		if (check != null) check.event("pikabu_result mode=" + mode + " applied_candidates=" + posts.size()
				+ " expected_live=" + count, false);
		// Only the story's validator belongs to the story. Incomplete results must not hide
		// missing comments behind a future conditional response.
		return new ReadPostsResult(posts.values())
				.setValidator(mode == PikabuReadData.Mode.INCOMPLETE ? null : pageValidator)
				.setFullThread(mode == PikabuReadData.Mode.FULL);
	}

	private ReadPostsResult readAdaptivePosts(PikabuReadData data) throws HttpException, InvalidResponseException {
		data.reset();
		PikabuChanLocator locator = PikabuChanLocator.get(this);
		String op = data.threadNumber;
		String context = authorizationContext();
		android.net.Uri uri = locator.createThreadUri(data.boardName, op);
		// Obtain the current tree every time. The page validator is not known to cover
		// changes in the separately loaded comments.
		HttpResponse response = perform(uri, preparePageRequest(uri, data));
		HttpValidator pageValidator = response.getValidator();
		String storyHtml = response.readString();
		PikabuHtmlParser.ParsedPosts parsed = PikabuHtmlParser.parsePosts(storyHtml, locator, op, true);
		if (!parsed.validPage || parsed.posts.length() == 0) throw new InvalidResponseException();
		LinkedHashMap<String, Post> html = indexPosts(parsed.posts);
		LinkedHashMap<String, Post> available = new LinkedHashMap<>(html);
		boolean treeReliable = PikabuCommentPlan.validTree(op, parsed.commentIds, parsed.expectedComments, parsed.treeReliable);
		HashSet<String> tree = new HashSet<>(parsed.commentIds);
		tree.add(op);
		if (parsed.htmlReliable && PikabuCommentPlan.fullCoverage(op, html.keySet(), parsed.commentIds,
				parsed.expectedComments, treeReliable) && (!treeReliable || belongToTree(html.values(), tree, op))) {
			recordPlan(data, parsed, html.size() - 1, 0, 0, "html_complete");
			return completePikabu(data, html, pageValidator, context, PikabuReadData.Mode.FULL, html.size());
		}

		boolean triedBatches = false;
		if (data.mayReuse(context, System.currentTimeMillis()) && parsed.htmlReliable) {
			PikabuCommentPlan.Plan plan = PikabuCommentPlan.plan(op, parsed.commentIds, parsed.expectedComments,
					treeReliable, html.keySet(), data.baseline.liveIds());
			if (plan.partial() && belongToTree(html.values(), tree, op)) {
				recordPlan(data, parsed, html.size() - 1, plan.cacheHits(), plan.missing().size(), plan.reason());
				ArrayList<Post> missing = plan.missing().isEmpty() ? new ArrayList<>()
						: readStrictComments(locator, data, plan.missing());
				triedBatches = !plan.missing().isEmpty();
				if (missing != null && belongToTree(missing, tree, op)) {
					LinkedHashMap<String, Post> posts = new LinkedHashMap<>(html);
					for (Post post : missing) posts.putIfAbsent(post.getPostNumber(), post);
					return completePikabu(data, posts, pageValidator, context, PikabuReadData.Mode.INCREMENTAL, tree.size());
				}
			} else recordPlan(data, parsed, html.size() - 1, 0, 0, plan.reason());
		} else {
			recordPlan(data, parsed, html.size() - 1, 0, 0,
					!data.observation ? "explicit_full" : data.baseline == null ? "no_confirmed_cache" : "periodic_or_context_full");
		}

		// Full reconciliation. Reuse the HTML already received; the current cache
		// cannot establish completeness after a changed or unreliable tree.
		if (!triedBatches && treeReliable && parsed.htmlReliable && belongToTree(html.values(), tree, op)) {
			ArrayList<String> needed = new ArrayList<>();
			for (String id : parsed.commentIds) if (!html.containsKey(id)) needed.add(id);
			recordPlan(data, parsed, html.size() - 1, 0, needed.size(), "full_reconcile");
			ArrayList<Post> fetched = needed.isEmpty() ? new ArrayList<>() : readStrictComments(locator, data, needed);
			if (fetched != null && belongToTree(fetched, tree, op)) {
				for (Post post : fetched) available.putIfAbsent(post.getPostNumber(), post);
				LinkedHashMap<String, Post> posts = new LinkedHashMap<>(html);
				for (Post post : fetched) posts.putIfAbsent(post.getPostNumber(), post);
				if (PikabuCommentPlan.fullCoverage(op, posts.keySet(), parsed.commentIds, parsed.expectedComments, true)) {
					return completePikabu(data, posts, pageValidator, context, PikabuReadData.Mode.FULL, posts.size());
				}
			}
		}

		// A format mismatch may use the existing XML reader once; HTTP rate limits,
		// challenge pages, and transport failures leave the operation immediately.
		if (!data.holder.isInterrupted()) {
			try {
				data.holder.setNetworkActivityOperation("pikabu_xml");
				android.net.Uri commentsUri = locator.createThreadCommentsUri(op);
				String xml = perform(commentsUri, prepareRequest(commentsUri, data)).readString();
				ArrayList<Post> comments = PikabuHtmlParser.parseCommentsXml(xml, locator, op, true);
				if (comments != null) {
					List<String> ids = postIds(comments);
					LinkedHashMap<String, Post> posts = new LinkedHashMap<>();
					if (parsed.htmlReliable) posts.putAll(html);
					else posts.put(op, html.get(op));
					for (Post post : comments) posts.putIfAbsent(post.getPostNumber(), post);
					if (new HashSet<>(ids).size() == ids.size() && !ids.contains(op)
							&& PikabuCommentPlan.fullCoverage(op, posts.keySet(), parsed.commentIds,
									parsed.expectedComments, treeReliable)
							&& (!treeReliable || belongToTree(posts.values(), tree, op))) {
						return completePikabu(data, posts, pageValidator, context, PikabuReadData.Mode.FULL, posts.size());
					}
				}
				if (!data.observation) {
					ArrayList<Post> display = comments != null ? comments : PikabuHtmlParser.parseCommentsXml(xml, locator, op);
					if (display != null) for (Post post : display) available.putIfAbsent(post.getPostNumber(), post);
				}
			} catch (HttpException e) {
				if (!formatUnavailable(e)) throw e;
			}
		}
		// A background check cannot claim a complete read. The visible thread may
		// still display known HTML posts, with partial insertion preserving old rows.
		if (data.observation || data.holder.isInterrupted()) throw new InvalidResponseException();
		for (Post post : PikabuHtmlParser.parsePosts(storyHtml, locator, op).posts.getPosts()) {
			available.putIfAbsent(post.getPostNumber(), post);
		}
		return completePikabu(data, available, null, context, PikabuReadData.Mode.INCOMPLETE, 0);
	}

	@Override
	protected ReadContentResult onReadContent(ReadContentData data)
			throws HttpException, InvalidResponseException {
		long scramblerOffset = PikabuImageScrambler.getOffset(data.uri);
		android.net.Uri requestUri = PikabuImageScrambler.getRequestUri(data.uri);
		HttpRequest request = prepareRequest(requestUri, scramblerOffset >= 0 ? data : data.direct);
		if (isPikabuDomain(requestUri)) {
			request.addHeader("Referer", PIKABU_REFERER);
			HttpResponse response = perform(requestUri, request);
			if (scramblerOffset >= 0) {
				return new ReadContentResult(PikabuImageScrambler.decode(response, scramblerOffset));
			}
			return new ReadContentResult(response);
		}
		return new ReadContentResult(request.perform());
	}

	private ArrayList<Post> readCommentsByIds(PikabuChanLocator locator, HttpRequest.Preset preset,
			String threadNumber, List<String> commentIds) throws HttpException {
		return readCommentsByIds(locator, preset, threadNumber, commentIds, false);
	}

	private ArrayList<Post> readCommentsByIds(PikabuChanLocator locator, HttpRequest.Preset preset,
			String threadNumber, List<String> commentIds, boolean strict) throws HttpException {
		preset.getHolder().setNetworkActivityOperation("pikabu_comments");
		ArrayList<Post> comments = new ArrayList<>();
		for (int start = 0; start < commentIds.size(); start += COMMENTS_BATCH_SIZE) {
			int end = Math.min(start + COMMENTS_BATCH_SIZE, commentIds.size());
			StringBuilder ids = new StringBuilder();
			for (int i = start; i < end; i++) {
				if (ids.length() > 0) ids.append(',');
				ids.append(commentIds.get(i));
			}
			UrlEncodedEntity entity = new UrlEncodedEntity("action", "get_comments_by_ids",
					"ids", ids.toString());
			android.net.Uri commentsActionsUri = locator.createCommentsActionsUri();
			String json = perform(commentsActionsUri, prepareRequest(commentsActionsUri, preset)
					.addHeader("Accept", "application/json")
					.addHeader("Referer", locator.createThreadUri(PikabuChanLocator.BOARD_HOT,
							threadNumber).toString())
					.setPostMethod(entity)).readString();
			ArrayList<Post> batch = PikabuHtmlParser.parseCommentsJson(json, locator, threadNumber, strict);
			NetworkActivityCheck check = preset.getHolder().getNetworkActivityCheck();
			if (check != null) check.event("pikabu_batch batch=" + (start / COMMENTS_BATCH_SIZE + 1)
					+ " requested_ids=" + (end - start) + " received_ids=" + (batch != null ? batch.size() : 0), false);
			if (batch == null || strict && !PikabuCommentPlan.exactBatch(commentIds.subList(start, end), postIds(batch))) return null;
			comments.addAll(batch);
		}
		return comments;
	}

	private static LinkedHashMap<String, Post> mergePosts(Posts current, List<Post> comments) {
		LinkedHashMap<String, Post> allPosts = new LinkedHashMap<>();
		for (Post post : current.getPosts()) allPosts.put(post.getPostNumber(), post);
		for (Post post : comments) allPosts.putIfAbsent(post.getPostNumber(), post);
		return allPosts;
	}

	private static final class PreparedComment {
		public final String text;
		public final String html;
		public final String parentId;

		private PreparedComment(String text, String html, String parentId) {
			this.text = text;
			this.html = html;
			this.parentId = parentId;
		}
	}

	private static int findMarkupTag(String text, int index, String[] tags) {
		for (int i = 0; i < tags.length; i++) {
			if (text.regionMatches(true, index, tags[i], 0, tags[i].length())) return i;
		}
		return -1;
	}

	private static void appendEscapedCharacter(StringBuilder builder, char character) {
		switch (character) {
			case '&': builder.append("&amp;"); break;
			case '<': builder.append("&lt;"); break;
			case '>': builder.append("&gt;"); break;
			default: builder.append(character); break;
		}
	}

	private static String renderInlineMarkup(String text) {
		StringBuilder builder = new StringBuilder(text.length() + 32);
		ArrayDeque<Integer> openedTags = new ArrayDeque<>();
		for (int index = 0; index < text.length();) {
			int closeTag = findMarkupTag(text, index, COMMENT_MARKUP_CLOSE);
			if (closeTag >= 0 && !openedTags.isEmpty() && openedTags.peek() == closeTag) {
				builder.append(COMMENT_HTML_CLOSE[closeTag]);
				openedTags.pop();
				index += COMMENT_MARKUP_CLOSE[closeTag].length();
				continue;
			}
			int openTag = findMarkupTag(text, index, COMMENT_MARKUP_OPEN);
			if (openTag >= 0) {
				builder.append(COMMENT_HTML_OPEN[openTag]);
				openedTags.push(openTag);
				index += COMMENT_MARKUP_OPEN[openTag].length();
				continue;
			}
			appendEscapedCharacter(builder, text.charAt(index++));
		}
		while (!openedTags.isEmpty()) builder.append(COMMENT_HTML_CLOSE[openedTags.pop()]);
		return builder.toString();
	}

	private static String renderCommentHtml(String text) {
		StringBuilder builder = new StringBuilder(text.length() + 64);
		boolean blockquote = false;
		for (String sourceLine : text.split("\\n", -1)) {
			boolean quoted = sourceLine.equals(">") || sourceLine.startsWith("> ");
			String line = quoted ? sourceLine.substring(sourceLine.length() == 1 ? 1 : 2) : sourceLine;
			if (quoted != blockquote) {
				builder.append(quoted ? "<blockquote>" : "</blockquote>");
				blockquote = quoted;
			}
			builder.append("<p>");
			if (line.isEmpty()) builder.append("<br>");
			else builder.append(renderInlineMarkup(line));
			builder.append("</p>");
		}
		if (blockquote) builder.append("</blockquote>");
		return builder.toString();
	}

	private static PreparedComment prepareComment(String threadNumber, String comment) throws ApiException {
		String text = StringUtils.emptyIfNull(comment).replace("\r\n", "\n").replace('\r', '\n');
		String parentId = null;
		Matcher matcher = REPLY_PREFIX.matcher(text);
		if (matcher.find()) {
			String replyTo = matcher.group(1);
			if (!replyTo.equals(threadNumber)) parentId = replyTo;
			text = text.substring(matcher.end());
		}
		if (text.trim().isEmpty()) throw new ApiException(ApiException.SEND_ERROR_EMPTY_COMMENT);

		String commentHtml = renderCommentHtml(text);
		String plainText = Jsoup.parseBodyFragment(commentHtml, PIKABU_REFERER).text();
		if (plainText.trim().isEmpty()) throw new ApiException(ApiException.SEND_ERROR_EMPTY_COMMENT);
		return new PreparedComment(plainText, commentHtml, parentId);
	}

	private static boolean isSuccessfulResult(Object result) {
		return Boolean.TRUE.equals(result) || result instanceof Number && ((Number) result).intValue() == 1
				|| "1".equals(String.valueOf(result)) || "true".equalsIgnoreCase(String.valueOf(result));
	}

	private JSONObject performCommentAction(PikabuChanLocator locator, HttpRequest.Preset preset,
			android.net.Uri threadUri, String csrfToken, UrlEncodedEntity entity)
			throws HttpException, ApiException, InvalidResponseException {
		android.net.Uri uri = locator.createCommentsActionsUri();
		int timezoneOffsetMinutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000;
		String response = perform(uri, prepareRequest(uri, preset)
				.addHeader("Accept", "application/json, text/javascript, */*; q=0.01")
				.addHeader("Origin", PIKABU_REFERER.substring(0, PIKABU_REFERER.length() - 1))
				.addHeader("Referer", threadUri.toString())
				.addHeader("X-Csrf-Token", csrfToken)
				.addHeader("X-Requested-With", "XMLHttpRequest")
				.addHeader("X-Timezone-Offset", Integer.toString(timezoneOffsetMinutes))
				.setPostMethod(entity)).readString();
		try {
			JSONObject object = new JSONObject(response);
			if (!isSuccessfulResult(object.opt("result"))) {
				String message = object.optString("message", null);
				if (!StringUtils.isEmpty(message)) throw new ApiException(message);
				throw new InvalidResponseException();
			}
			return object;
		} catch (JSONException e) {
			throw new InvalidResponseException(e);
		}
	}

	@Override
	protected SendPostResult onSendPost(SendPostData data) throws HttpException, ApiException,
			InvalidResponseException {
		if (StringUtils.isEmpty(data.threadNumber)) {
			throw new ApiException(ApiException.SEND_ERROR_NO_THREAD);
		}
		if (data.attachments != null && data.attachments.length > 0) {
			throw new ApiException(ApiException.SEND_ERROR_FILE_NOT_SUPPORTED);
		}
		PikabuChanConfiguration configuration = PikabuChanConfiguration.getConfiguration(this);
		if (!configuration.isAuthorized()) {
			throw new ApiException(configuration.getResources().getString(R.string.pikabu_sign_in_to_post));
		}

		PreparedComment comment = prepareComment(data.threadNumber, data.comment);
		PikabuChanLocator locator = PikabuChanLocator.get(this);
		android.net.Uri threadUri = locator.createThreadUri(data.boardName, data.threadNumber);
		String html = perform(threadUri, preparePageRequest(threadUri, data)).readString();
		PikabuHtmlParser.SessionData sessionData = PikabuHtmlParser.parseSessionData(html);
		if (sessionData == null || StringUtils.isEmpty(sessionData.csrfToken)) {
			throw new InvalidResponseException();
		}
		if (!sessionData.authorized) {
			configuration.clearAuthorization();
			throw new ApiException(configuration.getResources().getString(R.string.pikabu_sign_in_to_post));
		}

		JSONObject offensive = performCommentAction(locator, data, threadUri, sessionData.csrfToken,
				new UrlEncodedEntity("action", "is_offensive", "text", comment.text,
						"story_id", data.threadNumber, "parent_id", StringUtils.emptyIfNull(comment.parentId)));
		JSONObject offensiveData = offensive.optJSONObject("data");
		if (offensiveData != null && offensiveData.optBoolean("result", false)) {
			throw new ApiException(configuration.getResources()
					.getString(R.string.pikabu_comment_requires_review));
		}

		JSONObject result = performCommentAction(locator, data, threadUri, sessionData.csrfToken,
				new UrlEncodedEntity("action", "create", "images", "[]", "desc", comment.html,
						"parent_id", StringUtils.emptyIfNull(comment.parentId),
						"parents", StringUtils.emptyIfNull(comment.parentId), "story_id", data.threadNumber,
						"is_official", "false", "by_moderator", "false", "ad_caption", "",
						"by_anonymous", "false"));
		JSONObject resultData = result.optJSONObject("data");
		String commentId = resultData != null ? resultData.optString("comment_id", null) : null;
		if (StringUtils.isEmpty(commentId) || !commentId.matches("\\d+")) {
			throw new InvalidResponseException();
		}
		return new SendPostResult(data.threadNumber, commentId);
	}

	@Override
	protected SendDeletePostsResult onSendDeletePosts(SendDeletePostsData data) throws HttpException, ApiException,
			InvalidResponseException {
		PikabuChanConfiguration configuration = PikabuChanConfiguration.getConfiguration(this);
		if (!configuration.isAuthorized()) {
			throw new ApiException(configuration.getResources().getString(R.string.pikabu_sign_in_to_post));
		}
		if (data.postNumbers == null || data.postNumbers.size() != 1) throw new InvalidResponseException();
		String commentId = data.postNumbers.get(0);
		if (StringUtils.isEmpty(commentId) || !commentId.matches("\\d+")
				|| commentId.equals(data.threadNumber)) {
			throw new InvalidResponseException();
		}

		PikabuChanLocator locator = PikabuChanLocator.get(this);
		android.net.Uri threadUri = locator.createThreadUri(data.boardName, data.threadNumber);
		String html = perform(threadUri, preparePageRequest(threadUri, data)).readString();
		PikabuHtmlParser.SessionData sessionData = PikabuHtmlParser.parseSessionData(html);
		if (sessionData == null || StringUtils.isEmpty(sessionData.csrfToken)) {
			throw new InvalidResponseException();
		}
		if (!sessionData.authorized) {
			configuration.clearAuthorization();
			throw new ApiException(configuration.getResources().getString(R.string.pikabu_sign_in_to_post));
		}

		performCommentAction(locator, data, threadUri, sessionData.csrfToken,
				new UrlEncodedEntity("action", "delete", "id", commentId));
		return new SendDeletePostsResult();
	}

	@Override
	public CheckAuthorizationResult onCheckAuthorization(CheckAuthorizationData data)
			throws HttpException, InvalidResponseException {
		if (data.type != CheckAuthorizationData.TYPE_USER_AUTHORIZATION) {
			throw new InvalidResponseException();
		}
		PikabuChanConfiguration configuration = PikabuChanConfiguration.getConfiguration(this);
		android.net.Uri uri = android.net.Uri.parse(PIKABU_REFERER);
		HttpResponse response = perform(uri, preparePageRequest(uri, data));
		String html = response.readString();
		PikabuHtmlParser.SessionData sessionData = PikabuHtmlParser.parseSessionData(html);
		if (sessionData == null) throw new InvalidResponseException();
		if (sessionData.authorized) {
			configuration.storeAuthorization(configuration.getAuthorizationCookies(), sessionData.userName);
		} else {
			configuration.clearAuthorization();
		}
		return new CheckAuthorizationResult(sessionData.authorized);
	}

	@Override
	public SendVotePostResult onSendVotePost(SendVotePostData data) throws HttpException, ApiException,
			InvalidResponseException {
		PikabuChanConfiguration configuration = PikabuChanConfiguration.getConfiguration(this);
		if (!configuration.isAuthorized()) {
			throw new ApiException("Для голосования войдите в аккаунт Пикабу в настройках «Кекабу».");
		}
		if (data.vote < SendVotePostData.VOTE_DOWN || data.vote > SendVotePostData.VOTE_UP) {
			throw new InvalidResponseException();
		}
		PikabuChanLocator locator = PikabuChanLocator.get(this);
		android.net.Uri threadUri = locator.createThreadUri(data.boardName, data.threadNumber);
		String html = perform(threadUri, preparePageRequest(threadUri, data)).readString();
		PikabuHtmlParser.SessionData sessionData = PikabuHtmlParser.parseSessionData(html);
		if (sessionData == null || StringUtils.isEmpty(sessionData.csrfToken)) {
			throw new InvalidResponseException();
		}
		if (!sessionData.authorized) {
			configuration.clearAuthorization();
			throw new ApiException("Сессия Пикабу завершена. Войдите в аккаунт заново.");
		}

		boolean story = data.postNumber.equals(data.threadNumber);
		android.net.Uri voteUri = story ? locator.createStoryVoteUri() : locator.createCommentVoteUri();
		UrlEncodedEntity entity = new UrlEncodedEntity(story ? "story_id" : "comment_id", data.postNumber,
				"vote", Integer.toString(data.vote));
		int timezoneOffsetMinutes = TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000;
		String response = perform(voteUri, prepareRequest(voteUri, data)
				.addHeader("Accept", "application/json")
				.addHeader("Referer", threadUri.toString())
				.addHeader("X-Csrf-Token", sessionData.csrfToken)
				.addHeader("X-Timezone-Offset", Integer.toString(timezoneOffsetMinutes))
				.setPostMethod(entity)).readString();
		try {
			JSONObject object = new JSONObject(response);
			Object result = object.opt("result");
			if (isSuccessfulResult(result)) {
				return new SendVotePostResult();
			}
			String message = object.optString("message", null);
			if (StringUtils.isEmpty(message)) message = object.optString("error", null);
			if (!StringUtils.isEmpty(message)) throw new ApiException(message);
			throw new InvalidResponseException();
		} catch (JSONException e) {
			throw new InvalidResponseException(e);
		}
	}

	private static final int[] COMMUNITY_CATEGORY_TITLES = {
		R.string.pikabu_category_humor, R.string.pikabu_category_technology,
		R.string.pikabu_category_science, R.string.pikabu_category_gaming,
		R.string.pikabu_category_entertainment, R.string.pikabu_category_news,
		R.string.pikabu_category_business, R.string.pikabu_category_home,
		R.string.pikabu_category_food, R.string.pikabu_category_nature,
		R.string.pikabu_category_lifestyle, R.string.pikabu_category_sports,
		R.string.pikabu_category_adult, R.string.pikabu_category_other
	};

	private static final String[][] COMMUNITY_CATEGORY_KEYWORDS = {
		{"юмор", "мем", "смеш", "прикол", "комикс", "анекдот", "ирони"},
		{"технолог", "айти", "программ", "компьютер", "гаджет", "интернет", "android", "linux",
				"windows", "искусственный интеллект", "нейросет"},
		{"наука", "образован", "обучен", "истори", "космос", "физик", "хими", "биолог", "медицин"},
		{"игр", "gaming", "steam", "playstation", "xbox", "nintendo", "настольн"},
		{"кино", "фильм", "сериал", "музык", "книг", "литератур", "аниме", "театр", "искусств"},
		{"новост", "политик", "общество", "происшеств", "мир", "страна", "город"},
		{"бизнес", "работ", "финанс", "эконом", "деньг", "карьер", "маркетплейс", "торговл"},
		{"дом", "ремонт", "строитель", "сделай сам", "diy", "рукодел", "инструмент", "авто"},
		{"еда", "рецепт", "кулинар", "напит", "кофе", "чай", "выпеч"},
		{"животн", "кот", "кош", "собак", "природ", "растен", "путешеств", "туризм"},
		{"отношен", "семья", "дет", "здоров", "психолог", "жизн", "мужчин", "женщин"},
		{"спорт", "футбол", "хоккей", "баскетбол", "фитнес", "бокс", "единоборств"},
		{}, {}
	};

	private static int chooseCommunityCategory(PikabuHtmlParser.Community community) {
		int adultIndex = COMMUNITY_CATEGORY_TITLES.length - 2;
		if (community.adult) return adultIndex;
		StringBuilder builder = new StringBuilder(community.board.getTitle().toLowerCase(Locale.ROOT));
		for (String tag : community.tags) builder.append('\n').append(tag.toLowerCase(Locale.ROOT));
		String text = builder.toString();
		int bestIndex = COMMUNITY_CATEGORY_TITLES.length - 1;
		int bestScore = 0;
		for (int i = 0; i < adultIndex; i++) {
			int score = 0;
			for (String keyword : COMMUNITY_CATEGORY_KEYWORDS[i]) if (text.contains(keyword)) score++;
			if (score > bestScore) {
				bestScore = score;
				bestIndex = i;
			}
		}
		return bestIndex;
	}

	private String loadCommunityDirectory(PikabuChanLocator locator, ReadBoardsData data,
			String firstPageHtml) {
		StringBuilder html = new StringBuilder(firstPageHtml);
		int loaded = PikabuHtmlParser.parseCommunityDirectory(firstPageHtml).size();
		for (int page = 2; loaded < MAX_COMMUNITIES; page++) {
			android.net.Uri uri = locator.createCommunitiesActionsUri();
			UrlEncodedEntity entity = new UrlEncodedEntity("action", "get_communities", "text", "",
					"filterType", "", "sort", "actual", "type", "all", "tag", "",
					"page", Integer.toString(page));
			String response;
			try {
				response = perform(uri, prepareRequest(uri, data)
						.addHeader("Accept", "application/json")
						.addHeader("X-Requested-With", "XMLHttpRequest")
						.addHeader("Referer", locator.createCommunitiesUri().toString())
						.setPostMethod(entity)).readString();
			} catch (HttpException e) {
				break;
			}
			try {
				JSONObject root = new JSONObject(response);
				JSONObject result = root.optJSONObject("data");
				JSONArray list = result != null ? result.optJSONArray("list") : null;
				if (!root.optBoolean("result") || list == null || list.length() == 0) break;
				for (int i = 0; i < list.length() && loaded < MAX_COMMUNITIES; i++) {
					String item = list.optString(i, null);
					if (!StringUtils.isEmpty(item)) {
						html.append(item);
						loaded++;
					}
				}
				if (!result.optBoolean("has_more", false) || list.length() < COMMUNITIES_PAGE_SIZE) break;
			} catch (JSONException e) {
				break;
			}
		}
		return html.toString();
	}

	private void appendCommunityCategories(ArrayList<BoardCategory> categories,
			List<PikabuHtmlParser.Community> communities, List<String> customBoardNames) {
		Set<String> customSet = new LinkedHashSet<>(customBoardNames);
		LinkedHashMap<String, Board> knownBoards = new LinkedHashMap<>();
		for (PikabuHtmlParser.Community community : communities) {
			knownBoards.put(community.board.getBoardName(), community.board);
		}
		if (!customBoardNames.isEmpty()) {
			ArrayList<Board> customBoards = new ArrayList<>();
			for (String boardName : customBoardNames) {
				if (!PikabuChanLocator.isCommunityBoardName(boardName)) continue;
				Board board = knownBoards.get(boardName);
				if (board == null) board = new Board(boardName, PikabuChanLocator.getDynamicBoardTitle(boardName));
				customBoards.add(board);
			}
			if (!customBoards.isEmpty()) categories.add(1, new BoardCategory(
					PikabuChanConfiguration.getConfiguration(this).getResources().getString(
							R.string.pikabu_category_my_communities), customBoards));
		}
		ArrayList<List<Board>> grouped = new ArrayList<>(COMMUNITY_CATEGORY_TITLES.length);
		for (int i = 0; i < COMMUNITY_CATEGORY_TITLES.length; i++) grouped.add(null);
		for (PikabuHtmlParser.Community community : communities) {
			if (customSet.contains(community.board.getBoardName())) continue;
			int index = chooseCommunityCategory(community);
			List<Board> group = grouped.get(index);
			if (group == null) {
				group = new ArrayList<>();
				grouped.set(index, group);
			}
			group.add(community.board);
		}
		for (int i = 0; i < grouped.size(); i++) {
			List<Board> group = grouped.get(i);
			if (group != null && !group.isEmpty()) {
				categories.add(new BoardCategory(PikabuChanConfiguration.getConfiguration(this).getResources()
						.getString(COMMUNITY_CATEGORY_TITLES[i]), group));
			}
		}
	}

	@Override
	public ReadBoardsResult onReadBoards(ReadBoardsData data) {
		PikabuChanLocator locator = PikabuChanLocator.get(this);
		PikabuChanConfiguration configuration = PikabuChanConfiguration.getConfiguration(this);
		ArrayList<BoardCategory> categories = new ArrayList<>();
		categories.add(new BoardCategory(configuration.getResources().getString(R.string.pikabu_category_feeds), Arrays.asList(
				new Board(PikabuChanLocator.BOARD_HOT, "Горячее", "Популярные истории"),
				new Board(PikabuChanLocator.BOARD_BEST, "Лучшее", "Лучшие истории"),
				new Board(PikabuChanLocator.BOARD_NEW, "Свежее", "Новые истории"))));
		categories.add(new BoardCategory(configuration.getResources().getString(R.string.pikabu_category_filters), Arrays.asList(
				new Board(PikabuChanLocator.createBrowseBoardName(PikabuChanLocator.BROWSE_ORIGINAL),
						"Авторские", "Истории с отметкой «моё»"),
				new Board(PikabuChanLocator.createBrowseBoardName(PikabuChanLocator.BROWSE_TEXT),
						"Текстовые", "Истории с текстом"),
				new Board(PikabuChanLocator.createBrowseBoardName(PikabuChanLocator.BROWSE_IMAGES),
						"Изображения", "Истории с изображениями"),
				new Board(PikabuChanLocator.createBrowseBoardName(PikabuChanLocator.BROWSE_VIDEO),
						"Видео", "Истории с видео"),
				new Board(PikabuChanLocator.createBrowseBoardName(PikabuChanLocator.BROWSE_REPLIES),
						"Ответы на истории", "Истории-ответы"),
				new Board(PikabuChanLocator.createBrowseBoardName(PikabuChanLocator.BROWSE_SERIES),
						"Серии", "Истории из серий"),
				new Board(PikabuChanLocator.createBrowseBoardName(PikabuChanLocator.BROWSE_LONG),
						"Длиннопосты", "Длинные истории"))));

		String communitiesHtml = null;
		ArrayList<PikabuHtmlParser.Community> communities = new ArrayList<>();
		try {
			android.net.Uri communitiesUri = locator.createCommunitiesUri();
			communitiesHtml = perform(communitiesUri, preparePageRequest(communitiesUri, data)).readString();
			communitiesHtml = loadCommunityDirectory(locator, data, communitiesHtml);
			communities = PikabuHtmlParser.parseCommunityDirectory(communitiesHtml);
			if (communities.size() >= MAX_COMMUNITIES) Preferences.setPikabuCommunityCatalogCurrent();
		} catch (HttpException e) {
			// Keep the built-in feeds and filters available when the directory is temporarily unavailable.
		}
		appendCommunityCategories(categories, communities, Preferences.getPikabuCustomCommunities());
		try {
			android.net.Uri tagsUri = locator.createTagsUri();
			String tagsHtml = perform(tagsUri, preparePageRequest(tagsUri, data)).readString();
			ArrayList<Board> tags = PikabuHtmlParser.parseTags(tagsHtml);
			if (!tags.isEmpty()) categories.add(new BoardCategory(configuration.getResources()
					.getString(R.string.pikabu_category_popular_tags), tags));
		} catch (HttpException e) {
			// Tags are optional navigation data; reading known feeds must continue to work.
		}
		if (communitiesHtml != null) {
			ArrayList<Board> authors = PikabuHtmlParser.parsePopularAuthors(communitiesHtml);
			if (!authors.isEmpty()) categories.add(new BoardCategory(configuration.getResources()
					.getString(R.string.pikabu_category_popular_authors), authors));
		}
		return new ReadBoardsResult(categories);
	}
}

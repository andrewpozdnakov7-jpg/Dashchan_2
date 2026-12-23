package com.mishiranu.dashchan.chan.arhivach;

import android.net.Uri;
import chan.content.ChanPerformer;
import chan.content.InvalidResponseException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.HttpValidator;
import chan.text.ParseException;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostNumber;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class ArhivachChanPerformer extends ChanPerformer {
	public static final int PAGE_SIZE = 25;

	@Override
	public ReadThreadsResult onReadThreads(ReadThreadsData data) throws HttpException, InvalidResponseException {
		ArhivachChanLocator locator = ArhivachChanLocator.get(this);
		Uri uri = locator.createBoardUri(null, data.pageNumber);
		return readThreadList(uri, data, data.validator, true, null).result();
	}

	public record FilteredThreads(ReadThreadsResult result, int pagesCount) {}

	private FilteredThreads readThreadList(Uri uri, HttpRequest.Preset preset, HttpValidator validator,
			boolean updateBoardPagesCount, ArhivachQuery expectedQuery) throws HttpException, InvalidResponseException {
		HttpResponse response = perform(uri, preset, validator);
		try (InputStream input = response.open()) {
			ArhivachThreadsParser parser = new ArhivachThreadsParser(this, updateBoardPagesCount);
			ReadThreadsResult result = new ReadThreadsResult(expectedQuery != null
					? parser.convertFilteredThreads(input, expectedQuery) : parser.convertThreads(input)).setValidator(response.getValidator());
			return new FilteredThreads(result, parser.getPagesCount());
		} catch (ParseException | RuntimeException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
	}

	public record Tag(String id, String title) {}
	public record TagSuggestion(Tag tag, String hint, String count) {}
	public record TagSuggestions(List<TagSuggestion> suggestions, boolean hasMore) {}

	/** Legacy Arhivach tag completion, returning all choices for explicit selection in the UI. */
	public TagSuggestions readTagSuggestions(String query, int page, HttpHolder holder)
			throws HttpException, InvalidResponseException {
		String text = query != null ? query.trim() : "";
		ArhivachChanLocator locator = ArhivachChanLocator.get(this);
		Uri uri = locator.createTagSuggestionsUri(text, page);
		return parseTagSuggestions(perform(uri, () -> holder, null).readString());
	}

	static TagSuggestions parseTagSuggestions(String response) throws InvalidResponseException {
		String json = response != null ? response.trim() : "";
		if (json.endsWith(";")) json = json.substring(0, json.length() - 1).trim();
		if (json.startsWith("slooop_tags(")) json = json.substring("slooop_tags".length());
		if (json.startsWith("(") && json.endsWith(")")) {
			json = json.substring(1, json.length() - 1).trim();
		}
		try {
			JSONObject object = new JSONObject(json);
			JSONArray tags = object.getJSONArray("tags");
			LinkedHashMap<String, TagSuggestion> results = new LinkedHashMap<>();
			for (int i = 0; i < tags.length(); i++) {
				JSONObject item = tags.getJSONObject(i);
				String id = item.getString("id").trim(), title = item.getString("title").trim();
				if (id.isEmpty() || id.contains(",") || title.isEmpty() || item.isNull("id")
						|| item.isNull("title")) throw new JSONException("Invalid tag");
				String hint = item.isNull("hint") ? "" : item.optString("hint", "").trim();
				if ("false".equalsIgnoreCase(hint)) hint = "";
				if (id.matches("[0-9]+")) results.putIfAbsent(id, new TagSuggestion(new Tag(id, title), hint,
						item.isNull("count") ? "" : item.optString("count", "")));
			}
			int limit = object.optInt("limit", 0);
			return new TagSuggestions(List.copyOf(results.values()), limit > 0 && tags.length() >= limit);
		} catch (JSONException e) {
			throw new InvalidResponseException(e);
		}
	}

	/** Load the page for exactly the selected tags; keep global board pagination independent. */
	public FilteredThreads readFilteredThreads(ArhivachQuery query, int pageNumber, HttpHolder holder,
			HttpValidator validator) throws HttpException, InvalidResponseException {
		if (pageNumber < 0 || pageNumber > Integer.MAX_VALUE / PAGE_SIZE || query.tags().size() > 5) {
			throw new InvalidResponseException(new IllegalArgumentException("Invalid archive query"));
		}
		LinkedHashSet<String> ids = new LinkedHashSet<>();
		for (Tag tag : query.tags()) {
			if (tag.id == null || !tag.id.matches("[0-9]+") || !ids.add(tag.id)) {
				throw new InvalidResponseException(new IllegalArgumentException("Invalid tag identifier"));
			}
		}
		ArhivachChanLocator locator = ArhivachChanLocator.get(this);
		Uri uri;
		try { uri = locator.createFilteredBoardUri(pageNumber, query); }
		catch (java.time.DateTimeException | IllegalArgumentException e) { throw new InvalidResponseException(e); }
		return readThreadList(uri, () -> holder, validator, query.isDefault(), query);
	}

	@Override
	public ReadPostsResult onReadPosts(ReadPostsData data) throws HttpException, InvalidResponseException {
		ArhivachChanLocator locator = ArhivachChanLocator.get(this);
		Uri uri = locator.createThreadUri(null, data.threadNumber);
		HttpResponse response = perform(uri, data, data.validator);
		try (InputStream input = response.open()) {
			return new ReadPostsResult(new ArhivachPostsParser(this, data.threadNumber).convert(input))
					.setValidator(response.getValidator()).setFullThread(true);
		} catch (ParseException e) {
			throw new InvalidResponseException(e);
		} catch (IOException e) {
			throw response.fail(e);
		}
	}

	// A supplementary read only. Never feed /allimages/ to the watcher or PagesDatabase.
	public Map<PostNumber, Post> readDeletedImages(String threadNumber, HttpHolder holder)
			throws HttpException, IOException, ParseException {
		ArhivachChanLocator locator = ArhivachChanLocator.get(this);
		Uri uri = locator.createAllImagesUri(threadNumber);
		HttpResponse response = perform(uri, () -> holder, null);
		try (InputStream input = response.open()) {
			chan.content.model.Post[] posts = new ArhivachPostsParser(this, threadNumber)
					.convertAllImages(input).getPosts();
			return selectDeletedImages(posts);
		}
	}

	static Map<PostNumber, Post> selectDeletedImages(chan.content.model.Post[] posts) throws ParseException {
		if (posts == null || posts.length == 0) throw new ParseException();
		Map<PostNumber, Post> media = new HashMap<>();
		HashSet<PostNumber> seen = new HashSet<>();
		for (chan.content.model.Post raw : posts) {
			PostNumber number = PostNumber.parseOrThrow(raw.getPostNumber());
			if (!seen.add(number)) {
				media.remove(number);
			} else if (raw.getAttachmentsCount() > 0) {
				Post post = raw.build();
				if (post.isArhivachDeleted() && !post.attachments.isEmpty()) media.put(number, post);
			}
		}
		return media;
	}

	public static boolean matchesDeletedImagePost(Post base, Post extra) {
		if (base.deleted || !extra.isArhivachDeleted() || !base.number.equals(extra.number)) return false;
		if (base.isArhivachDeleted() && base.number.minor == 0) return true;
		// Old cached posts have no archive flag. Generated numbers can also shift after a refresh.
		// In either case require independent evidence and never replace an existing file.
		return base.attachments.isEmpty() && (base.timestamp != 0 || !base.comment.isEmpty())
				&& base.timestamp == extra.timestamp && base.comment.equals(extra.comment)
				&& base.subject.equals(extra.subject) && base.name.equals(extra.name);
	}

	/**
	 * Performs a page request and writes one logcat line before and after it. The log
	 * shows whether the clearance cookie is present, which user agent is used and what
	 * Cloudflare answered, so one device run is enough to diagnose the bridge.
	 */
	private static HttpResponse perform(Uri uri, HttpRequest.Preset preset, HttpValidator validator)
			throws HttpException {
		ArhivachBrowserSession.log("native_request path=" + uri.getPath()
				+ " " + ArhivachBrowserSession.cookieStatus()
				+ " " + ArhivachBrowserSession.userAgentStatus());
		try {
			HttpResponse response = new HttpRequest(uri, preset).setValidator(validator).perform();
			ArhivachBrowserSession.log("native_response path=" + uri.getPath()
					+ " status=" + response.getResponseCode()
					+ " cfMitigated=" + hasHeader(response, "cf-mitigated")
					+ " type=" + header(response, "content-type"));
			return response;
		} catch (HttpException e) {
			// The site no longer accepts the copy: drop it and let the user pass again.
			String type = errorName(e);
			ArhivachBrowserSession.clearOnChallenge(e.getResponseCode(), type);
			ArhivachBrowserSession.log("native_error path=" + uri.getPath()
					+ " code=" + e.getResponseCode() + " type=" + type);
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
}

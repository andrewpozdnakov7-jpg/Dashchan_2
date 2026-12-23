package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import chan.content.ChanPerformer;
import chan.content.InvalidResponseException;
import chan.content.model.Board;
import chan.content.model.BoardCategory;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.http.HttpException;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.HttpValidator;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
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

	private static void validateResponseRoute(ItalianChanLocator locator, Uri expected, HttpResponse response)
			throws InvalidResponseException {
		var requested = response.getRequestedUris();
		Uri actual = requested.isEmpty() ? null : requested.get(requested.size() - 1);
		if (actual == null || !locator.isChanHost(actual.getHost()) || !"https".equalsIgnoreCase(actual.getScheme())
				|| response.getResponseCode() != 200) {
			throw new InvalidResponseException();
		}
		String path = expected.getPath();
		boolean samePath = path.equals(actual.getPath());
		if (!samePath && locator.isBoardUri(expected) && expected.getPathSegments().size() == 1) {
			String root = "/" + locator.getBoardName(expected);
			samePath = root.equals(actual.getPath()) || (root + "/").equals(actual.getPath())
					|| (root + "/index.html").equals(actual.getPath());
		}
		if (!samePath || !java.util.Objects.equals(expected.getQuery(), actual.getQuery())) {
			throw new InvalidResponseException();
		}
	}
}

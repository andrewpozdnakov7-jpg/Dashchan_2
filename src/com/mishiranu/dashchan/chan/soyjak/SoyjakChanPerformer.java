package com.mishiranu.dashchan.chan.soyjak;

import android.net.Uri;
import chan.content.ApiException;
import chan.content.Chan;
import chan.content.ChanPerformer;
import chan.content.InvalidResponseException;
import chan.content.model.Board;
import chan.content.model.BoardCategory;
import chan.content.model.Post;
import chan.content.model.Posts;
import chan.http.HttpException;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.MultipartEntity;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

public class SoyjakChanPerformer extends ChanPerformer {
	@Override
	public ReadBoardsResult onReadBoards(ReadBoardsData data) throws HttpException, InvalidResponseException {
		SoyjakChanLocator locator = SoyjakChanLocator.get(this);
		Uri home = locator.buildPath();
		HttpResponse response = new HttpRequest(home, data).perform();
		List<Board> boards = parseBoards(response.readString(), home, locator);
		recordParse(response, "boards", !boards.isEmpty(), boards.size());
		if (boards.isEmpty()) throw new InvalidResponseException();
		return new ReadBoardsResult(new BoardCategory("soyjak.st", boards));
	}

	static List<Board> parseBoards(String html, Uri home, SoyjakChanLocator locator) {
		LinkedHashMap<String, Board> boards = new LinkedHashMap<>();
		for (Element table : Jsoup.parse(html, home.toString()).select("table")) {
			boolean boardTable = false;
			for (Element row : table.select("tr")) {
				Elements cells = row.children();
				if (cells.size() < 2) continue;
				if (!boardTable) {
					boardTable = "Board".equalsIgnoreCase(cells.get(0).text())
							&& "Subtitle".equalsIgnoreCase(cells.get(1).text());
					continue;
				}
				Element cell = cells.get(0);
				Element link = cell.selectFirst("a[href]");
				if (link == null) continue;
				Uri uri = Uri.parse(link.absUrl("href"));
				if (!locator.isBoardUri(uri)) continue;
				String boardName = locator.getBoardName(uri);
				String prefix = "/" + boardName + "/";
				String label = cell.text();
				if (!label.startsWith(prefix)) continue;
				String title = label.substring(prefix.length()).trim().replaceFirst("^[-–—]\\s*", "");
				boards.putIfAbsent(boardName, new Board(boardName,
						StringUtils.isEmpty(title) ? boardName : title));
			}
		}
		return new ArrayList<>(boards.values());
	}

	@Override
	public ReadThreadsResult onReadThreads(ReadThreadsData data) throws HttpException, InvalidResponseException {
		SoyjakChanLocator locator = SoyjakChanLocator.get(this);
		HttpResponse response = new HttpRequest(locator.createThreadsApiUri(data.boardName, data.pageNumber), data)
				.setValidator(data.validator).perform();
		String body = response.readString();
		String resource = data.isCatalog() ? "catalog" : "board_page";
		try {
			List<Posts> threads;
			if (data.isCatalog()) {
				JSONArray pages = new JSONArray(body);
				threads = parseCatalog(pages, locator, data.boardName);
				if (pages.length() > 0) {
					SoyjakChanConfiguration.get(this).storePagesCount(data.boardName, pages.length());
				}
			} else {
				threads = parseBoardPage(new JSONObject(body), locator, data.boardName);
			}
			recordParse(response, resource, true, threads.size());
			return new ReadThreadsResult(threads).setValidator(response.getValidator());
		} catch (JSONException e) {
			recordParse(response, resource, false, 0);
			throw new InvalidResponseException(e);
		}
	}

	static List<Posts> parseCatalog(JSONArray pages, SoyjakChanLocator locator, String boardName) throws JSONException {
		ArrayList<Posts> threads = new ArrayList<>();
		for (int i = 0; i < pages.length(); i++) {
			JSONArray entries = pages.getJSONObject(i).getJSONArray("threads");
			for (int j = 0; j < entries.length(); j++) {
				threads.add(SoyjakModelMapper.readCatalogEntry(entries.getJSONObject(j), locator, boardName));
			}
		}
		return threads;
	}

	static List<Posts> parseCatalogDocument(String boardName, String document) throws JSONException {
		JSONTokener tokener = new JSONTokener(document);
		Object value = tokener.nextValue();
		if (!(value instanceof JSONArray) || tokener.nextClean() != '\0') {
			throw new JSONException("Expected a catalog array");
		}
		if (!(Chan.get("soyjak").locator instanceof SoyjakChanLocator locator)) {
			throw new JSONException("Soyjak is unavailable");
		}
		return parseCatalog((JSONArray) value, locator, boardName);
	}

	static List<Posts> parseBoardPage(JSONObject page, SoyjakChanLocator locator, String boardName) throws JSONException {
		ArrayList<Posts> threads = new ArrayList<>();
		JSONArray entries = page.getJSONArray("threads");
		for (int i = 0; i < entries.length(); i++) {
			threads.add(SoyjakModelMapper.readPreview(entries.getJSONObject(i).getJSONArray("posts"), locator, boardName));
		}
		return threads;
	}

	@Override
	public ReadPostsResult onReadPosts(ReadPostsData data) throws HttpException, InvalidResponseException {
		SoyjakChanLocator locator = SoyjakChanLocator.get(this);
		HttpResponse response = new HttpRequest(locator.createThreadApiUri(data.boardName, data.threadNumber), data)
				.setValidator(data.validator).perform();
		try {
			List<Post> parsed = parseThread(new JSONObject(response.readString()), locator, data.boardName, data.threadNumber);
			recordParse(response, "thread", true, parsed.size());
			return new ReadPostsResult(parsed)
					.setFullThread(true).setValidator(response.getValidator());
		} catch (JSONException e) {
			recordParse(response, "thread", false, 0);
			throw new InvalidResponseException(e);
		}
	}

	static List<Post> parseThread(JSONObject thread, SoyjakChanLocator locator, String boardName,
			String threadNumber) throws JSONException {
		return SoyjakModelMapper.readPosts(thread.getJSONArray("posts"), locator, boardName, threadNumber);
	}

	private static void recordParse(HttpResponse response, String resource, boolean success, int count) {
		NetworkDiagnostics diagnostics = response.getNetworkDiagnostics();
		if (diagnostics != null) diagnostics.event("parse_result resource=" + resource + " success=" + success + " items=" + count);
		SoyjakDiagnostics.event("parse_result", "resource=" + resource + " success=" + success + " items=" + count);
	}

	@Override
	public ReadCaptchaResult onReadCaptcha(ReadCaptchaData data) {
		// The site normally accepts text posts with the same clearance as reads. If Cloudflare
		// turns the POST into a Turnstile challenge, onSendPost reports a clear error and the
		// post can be sent from the visible browser instead.
		return new ReadCaptchaResult(CaptchaState.SKIP, new CaptchaData());
	}

	@Override
	public SendPostResult onSendPost(SendPostData data) throws HttpException, ApiException,
			InvalidResponseException {
		SoyjakChanLocator locator = SoyjakChanLocator.get(this);
		boolean reply = data.threadNumber != null;
		Uri page = reply ? locator.createThreadUri(data.boardName, data.threadNumber)
				: locator.createBoardUri(data.boardName, 0);
		Uri endpoint = locator.buildPath("post.php");
		MultipartEntity entity = new MultipartEntity();
		entity.add("board", data.boardName);
		if (reply) entity.add("thread", data.threadNumber);
		entity.add("email", data.optionSage ? "sage" : StringUtils.emptyIfNull(data.email));
		if (!reply) entity.add("subject", StringUtils.emptyIfNull(data.subject));
		entity.add("body", StringUtils.emptyIfNull(data.comment));
		entity.add("password", StringUtils.emptyIfNull(data.password));
		entity.add("json_response", "1");
		entity.add("post", "Post");
		entity.add("hash", "");
		data.getHolder().setMayResolveFirewallBlock(false);
		HttpResponse response;
		try {
			response = new HttpRequest(endpoint, data)
					.addHeader("Accept", "application/json, text/plain, */*")
					.addHeader("Referer", page.toString())
					.addHeader("Sec-Fetch-Mode", "cors")
					.addHeader("Sec-Fetch-Dest", "empty")
					.setPostMethod(entity)
					.setSuccessOnly(false)
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE)
					.perform();
		} catch (HttpException e) {
			ErrorItem item = e.getErrorItemAndHandle();
			if (item != null && item.type == ErrorItem.Type.BROWSER_CHALLENGE) {
				throw new ApiException("Soyjak requires browser verification to post");
			}
			throw e;
		}
		if (response.getResponseCode() == 403) {
			throw new ApiException("Soyjak requires browser verification to post");
		}
		String body = response.readString();
		try {
			JSONObject object = new JSONObject(body);
			if (object.has("error")) {
				throw new ApiException(object.optString("error"));
			}
			String id = object.optString("id", null);
			String redirect = object.optString("redirect", null);
			if (StringUtils.isEmpty(id)) throw new InvalidResponseException();
			String thread = data.threadNumber;
			if (thread == null) {
				thread = id;
				if (!StringUtils.isEmpty(redirect)) {
					String parsed = locator.getThreadNumber(Uri.parse(redirect));
					if (parsed != null) thread = parsed;
				}
			}
			return new SendPostResult(thread, id);
		} catch (JSONException e) {
			throw new InvalidResponseException(e);
		}
	}

}

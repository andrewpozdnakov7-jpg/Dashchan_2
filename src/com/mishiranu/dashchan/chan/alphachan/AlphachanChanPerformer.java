package com.mishiranu.dashchan.chan.alphachan;

import android.net.Uri;
import chan.content.ApiException;
import chan.content.ChanConfiguration;
import chan.content.InvalidResponseException;
import chan.content.model.BoardCategory;
import chan.http.HttpException;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.MultipartEntity;
import chan.util.StringUtils;
import com.mishiranu.dashchan.chan.apachan.ApachanChanPerformer;
import com.mishiranu.dashchan.chan.apachan.ApachanHtmlParser;
import java.net.HttpURLConnection;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

public class AlphachanChanPerformer extends ApachanChanPerformer {
	private static final String POST_OWNER = "post_owner";

	@Override
	protected BoardCategory parseBoards(String html) {
		AlphachanChanLocator locator = AlphachanChanLocator.get(this);
		return ApachanHtmlParser.parseBoards(html, "#uppernavbar nav a[href]", locator::isBoardUri);
	}

	@Override
	public SendPostResult onSendPost(SendPostData data) throws HttpException, ApiException, InvalidResponseException {
		int attachmentCount = data.attachments != null ? data.attachments.length : 0;
		if (attachmentCount == 0 && StringUtils.isEmpty(data.comment)) {
			throw new ApiException(ApiException.SEND_ERROR_EMPTY_COMMENT);
		}
		if (attachmentCount > 1) throw new InvalidResponseException();

		AlphachanChanLocator locator = AlphachanChanLocator.get(this);
		ChanConfiguration configuration = ChanConfiguration.get(this);
		boolean newThread = data.threadNumber == null;
		Uri page = newThread ? locator.createBoardUri(data.boardName, 0)
				: locator.createThreadUri(data.boardName, data.threadNumber);
		Uri action = locator.createPostingUri(newThread);
		if (!isSiteUri(page) || !isSiteUri(action)) throw new InvalidResponseException();
		data.getHolder().setMayResolveFirewallBlock(false);

		String owner = configuration.getCookie(POST_OWNER);
		HttpRequest pageRequest = new HttpRequest(page, data).setRedirectHandler(HttpRequest.RedirectHandler.NONE)
				.setSuccessOnly(false);
		if (!StringUtils.isEmpty(owner)) pageRequest.addCookie(POST_OWNER, owner);
		HttpResponse pageResponse = pageRequest.perform();
		if (pageResponse.getResponseCode() == HttpURLConnection.HTTP_NOT_FOUND) {
			pageResponse.cleanupAndDisconnect();
			throw new ApiException(newThread ? ApiException.SEND_ERROR_NO_BOARD : ApiException.SEND_ERROR_NO_THREAD);
		}
		pageResponse.checkResponseCode();
		String updatedOwner = pageResponse.getCookieValue(POST_OWNER);
		String html = pageResponse.readString();
		if (updatedOwner != null) {
			owner = updatedOwner;
			configuration.storeCookie(POST_OWNER, owner, "Post owner");
		}
		if (StringUtils.isEmpty(owner)) throw new ApiException(ApiException.SEND_ERROR_NO_ACCESS);

		String targetField = newThread ? "sec" : "id";
		String target = readPostingTarget(html, page, action, targetField);
		if (!newThread && !data.threadNumber.equals(target)) throw new InvalidResponseException();
		MultipartEntity entity = new MultipartEntity();
		entity.add(targetField, target);
		entity.add("title", StringUtils.emptyIfNull(data.subject));
		entity.add("email", StringUtils.emptyIfNull(data.email));
		entity.add("text", StringUtils.emptyIfNull(data.comment));
		entity.add("www_file", "");
		if (attachmentCount == 1) data.attachments[0].addToEntity(entity, "img");

		HttpResponse response = new HttpRequest(action, data).setPostMethod(entity)
				.addCookie(POST_OWNER, owner).addHeader("Referer", page.toString())
				.setRedirectHandler(HttpRequest.RedirectHandler.NONE).setSuccessOnly(false).perform();
		int status = response.getResponseCode();
		String responseOwner = response.getCookieValue(POST_OWNER);
		if (responseOwner != null) configuration.storeCookie(POST_OWNER, responseOwner, "Post owner");
		if (status == HttpURLConnection.HTTP_MOVED_TEMP || status == HttpURLConnection.HTTP_SEE_OTHER) {
			Uri redirect = response.getRedirectedUri();
			response.cleanupAndDisconnect();
			if (!isSiteUri(redirect) || !locator.isThreadUri(redirect)) throw new InvalidResponseException();
			String thread = locator.getThreadNumber(redirect);
			String post = locator.getPostNumber(redirect);
			if (!thread.matches("[0-9]+") || (!newThread && !data.threadNumber.equals(thread))) {
				throw new InvalidResponseException();
			}
			return new SendPostResult(thread, !newThread && post != null && post.matches("[0-9]+") ? post : null);
		}
		String error = ApachanHtmlParser.parseError(response.readString());
		if (!StringUtils.isEmpty(error)) throw new ApiException(error);
		response.checkResponseCode();
		throw new InvalidResponseException();
	}

	private static String readPostingTarget(String html, Uri page, Uri action, String targetField)
			throws InvalidResponseException {
		for (Element form : Jsoup.parse(html, page.toString()).select("form[action][method=post]")) {
			if (!action.toString().equals(form.absUrl("action"))
					|| !"multipart/form-data".equalsIgnoreCase(form.attr("enctype"))
					|| form.selectFirst("textarea[name=text]") == null) continue;
			Element input = form.selectFirst("input[type=hidden][name=" + targetField + "]");
			if (input != null && input.val().matches("[0-9]+")) return input.val();
		}
		throw new InvalidResponseException();
	}

	private static boolean isSiteUri(Uri uri) {
		return uri != null && "https".equals(uri.getScheme()) && AlphachanChanLocator.HOST.equals(uri.getHost())
				&& (uri.getPort() == -1 || uri.getPort() == 443) && uri.getUserInfo() == null;
	}
}

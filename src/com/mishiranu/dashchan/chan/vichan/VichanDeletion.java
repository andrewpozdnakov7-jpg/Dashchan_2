package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import chan.content.ApiException;
import chan.content.ChanPerformer.SendDeletePostsData;
import chan.content.ChanPerformer.SendDeletePostsResult;
import chan.content.InvalidResponseException;
import chan.http.HttpException;
import chan.http.HttpRequest;
import chan.http.HttpResponse;
import chan.http.UrlEncodedEntity;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import java.net.HttpURLConnection;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

final class VichanDeletion {
	private VichanDeletion() {}

	static SendDeletePostsResult send(ItalianChanLocator locator, ItalianChanConfiguration configuration,
			SendDeletePostsData data) throws HttpException, ApiException, InvalidResponseException {
		if (StringUtils.isEmpty(data.password)) throw new ApiException(ApiException.DELETE_ERROR_PASSWORD);
		if (data.postNumbers == null || data.postNumbers.size() != 1
				|| !ItalianChanPerformer.isPostNumber(data.threadNumber)
				|| !ItalianChanPerformer.isPostNumber(data.postNumbers.get(0))) {
			throw new InvalidResponseException();
		}
		String post = data.postNumbers.get(0);
		Uri thread = locator.createThreadUri(data.boardName, data.threadNumber);
		if (!ItalianChanPerformer.isSiteUri(thread, locator) || !locator.isThreadUri(thread)) {
			throw new InvalidResponseException();
		}

		data.getHolder().setMayResolveFirewallBlock(false);
		HttpResponse pageResponse = new HttpRequest(thread, data).setSuccessOnly(false).perform();
		Uri formPage;
		String html;
		try {
			if (pageResponse.getResponseCode() == HttpURLConnection.HTTP_NOT_FOUND) {
				throw new ApiException(ApiException.DELETE_ERROR_NOT_FOUND);
			}
			pageResponse.checkResponseCode();
			formPage = ItalianChanPerformer.validateResponseRoute(locator, thread, pageResponse);
			html = pageResponse.readString();
		} finally {
			pageResponse.cleanupAndDisconnect();
		}

		var form = VecchiochanForms.readDelete(html, formPage, locator, data.boardName,
				post, data.password, data.optionFilesOnly);
		UrlEncodedEntity entity = new UrlEncodedEntity();
		form.fields().forEach(entity::add);

		try {
			HttpResponse response = new HttpRequest(form.action(), data).setPostMethod(entity)
					.addHeader("Referer", formPage.toString()).setSuccessOnly(false)
					.setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
			try {
				if (accepted(locator, data, form.action(), response)) return new SendDeletePostsResult();
			} finally {
				response.cleanupAndDisconnect();
			}
		} catch (InvalidResponseException e) {
			throw unconfirmed(configuration);
		} catch (HttpException e) {
			if (!data.getHolder().isInterrupted() && ItalianChanPerformer.isUnconfirmedRequest(e)) {
				throw unconfirmed(configuration);
			}
			throw e;
		}

		try {
			if (verifyDeleted(locator, data, post)) return new SendDeletePostsResult();
		} catch (InvalidResponseException | JSONException e) {
			throw unconfirmed(configuration);
		} catch (HttpException e) {
			if (data.getHolder().isInterrupted()) throw e;
			throw unconfirmed(configuration);
		}
		throw unconfirmed(configuration);
	}

	private static boolean accepted(ItalianChanLocator locator, SendDeletePostsData data, Uri action,
			HttpResponse response) throws HttpException, ApiException, InvalidResponseException {
		int code = response.getResponseCode();
		if (ItalianChanPerformer.isCompletionRedirect(code)) {
			Uri target = ItalianChanPerformer.resolveRedirect(action, response);
			if (!ItalianChanPerformer.isSiteUri(target, locator)
					|| !data.boardName.equals(locator.getBoardName(target))
					|| (!locator.isBoardUri(target) && (!locator.isThreadUri(target)
					|| !data.threadNumber.equals(locator.getThreadNumber(target))))) {
				throw new InvalidResponseException();
			}
			// A redirect alone is not proof of deletion.
			return false;
		}
		if (code >= 500 || (code >= 300 && code < 400)) throw new InvalidResponseException();
		String body = response.readString();
		if (acceptsBody(body) && code >= 200 && code < 300) return true;
		response.checkResponseCode();
		return false;
	}

	static boolean acceptsBody(String body) throws ApiException {
		JSONObject result;
		try {
			result = new JSONObject(body);
		} catch (JSONException e) {
			Element heading = Jsoup.parse(body).selectFirst("h2");
			if (heading != null) {
				int errorId = deleteError(heading.text());
				if (errorId != 0) throw new ApiException(errorId);
			}
			return false;
		}
		Object error = result.opt("error");
		if (error instanceof String message && !message.isEmpty()) {
			int errorId = deleteError(Jsoup.parse(message).text());
			throw new ApiException(errorId != 0 ? errorId : ApiException.DELETE_ERROR_NO_ACCESS);
		}
		if (Boolean.TRUE.equals(error) || result.optBoolean("banned")) {
			throw new ApiException(ApiException.DELETE_ERROR_NO_ACCESS);
		}
		return result.optBoolean("success");
	}

	private static int deleteError(String message) {
		String lower = message.toLowerCase(Locale.ROOT);
		if (lower.contains("password")) return ApiException.DELETE_ERROR_PASSWORD;
		if (lower.contains("captcha")) return ApiException.SEND_ERROR_CAPTCHA;
		if (lower.contains("non esiste") || lower.contains("inesistente") || lower.contains("not found")
				|| lower.contains("doesn't exist") || lower.contains("does not exist")) {
			return ApiException.DELETE_ERROR_NOT_FOUND;
		}
		if (lower.contains("troppo presto") || lower.contains("too soon")) return ApiException.DELETE_ERROR_TOO_NEW;
		if (lower.contains("troppo tardi") || lower.contains("too old")) return ApiException.DELETE_ERROR_TOO_OLD;
		return 0;
	}

	private static ApiException unconfirmed(ItalianChanConfiguration configuration) {
		return new ApiException(configuration.getResources().getString(R.string.italian_deletion_outcome_unknown));
	}

	private static boolean verifyDeleted(ItalianChanLocator locator, SendDeletePostsData data, String post)
			throws HttpException, InvalidResponseException, JSONException {
		Uri endpoint = locator.createThreadApiUri(data.boardName, data.threadNumber);
		HttpResponse response = new HttpRequest(endpoint, data).setSuccessOnly(false)
				.setRedirectHandler(HttpRequest.RedirectHandler.NONE).perform();
		try {
			if (response.getResponseCode() == HttpURLConnection.HTTP_NOT_FOUND) {
				return !data.optionFilesOnly && post.equals(data.threadNumber);
			}
			ItalianChanPerformer.validateResponseRoute(locator, endpoint, response);
			return confirmsDeletion(new JSONObject(response.readString()), data.threadNumber, post,
					data.optionFilesOnly);
		} finally {
			response.cleanupAndDisconnect();
		}
	}

	static boolean confirmsDeletion(JSONObject result, String thread, String post, boolean filesOnly) throws JSONException {
		JSONArray posts = result.getJSONArray("posts");
		JSONObject op = posts.optJSONObject(0);
		if (op == null || !thread.equals(op.optString("no"))) return false;
		for (int i = 0; i < posts.length(); i++) {
			JSONObject entry = posts.getJSONObject(i);
			if (!post.equals(entry.optString("no"))) continue;
			if (!filesOnly || (i != 0 && !thread.equals(entry.optString("resto"))) || hasFile(entry)) return false;
			JSONArray extra = entry.optJSONArray("extra_files");
			if (extra != null) {
				for (int j = 0; j < extra.length(); j++) {
					if (hasFile(extra.getJSONObject(j))) return false;
				}
			}
			return true;
		}
		return !filesOnly;
	}

	private static boolean hasFile(JSONObject entry) {
		return !entry.optBoolean("filedeleted") && entry.optInt("filedeleted") == 0
				&& (!entry.optString("tim").isEmpty() || !entry.optString("filename").isEmpty());
	}
}

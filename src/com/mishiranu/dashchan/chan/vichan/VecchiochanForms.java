package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import chan.content.ApiException;
import chan.content.InvalidResponseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** Posting-form fields for DioChan and Vecchiochan (Vichan). */
final class VecchiochanForms {
	private static final Set<String> EDITABLE_FIELDS = Set.of("name", "email", "subject", "body", "password", "spoiler");

	record Posting(String board, String thread, String submit, Uri action, boolean diochan,
			LinkedHashMap<String, String> controls, Set<String> availableFields) {
		Map<String, String> fields(String name, String email, String subject, String comment, String password,
				boolean spoiler) {
			return fields(name, email, subject, comment, password, spoiler, false);
		}

		Map<String, String> fields(String name, String email, String subject, String comment, String password,
				boolean spoiler, boolean sage) {
			LinkedHashMap<String, String> result = new LinkedHashMap<>(controls);
			putIfAvailable(result, "name", name);
			putIfAvailable(result, "email", sage ? "sage" : email);
			if (thread == null) putIfAvailable(result, "subject", subject);
			putIfAvailable(result, "body", comment);
			putIfAvailable(result, "password", password);
			if (availableFields.contains("spoiler")) {
				result.remove("spoiler");
				if (spoiler) result.put("spoiler", "on");
			}
			result.put("json_response", "1");
			result.put("post", submit);
			return result;
		}

		private void putIfAvailable(Map<String, String> result, String key, String value) {
			if (availableFields.contains(key)) result.put(key, value != null ? value : "");
		}

		List<String> fileFields(int count) {
			int limit = ItalianChanConfiguration.attachmentLimit(diochan, board, thread == null);
			if (count < 0 || count > limit) {
				throw new IllegalArgumentException("Invalid attachment count");
			}
			ArrayList<String> names = new ArrayList<>(count);
			for (int i = 0; i < count; i++) names.add(i == 0 ? "file" : "file" + (i + 1));
			return names;
		}
	}

	static Posting readPosting(String html, Uri base, ItalianChanLocator locator, String board, String thread)
			throws InvalidResponseException, ApiException {
		Element form = Jsoup.parse(html, base.toString()).selectFirst("form[name=post]");
		validateForm(form, locator);
		if (!"multipart/form-data".equalsIgnoreCase(form.attr("enctype"))) throw new InvalidResponseException();
		requireNoCaptcha(form);
		LinkedHashMap<String, String> controls = new LinkedHashMap<>();
		LinkedHashSet<String> availableFields = new LinkedHashSet<>();
		String submit = null;
		for (Element element : form.select("input[name]:not([disabled]), textarea[name]:not([disabled]), "
				+ "select[name]:not([disabled])")) {
			String tag = element.normalName();
			String key = element.attr("name");
			if (element.hasAttr("required") && !EDITABLE_FIELDS.contains(key)
					&& !"file".equalsIgnoreCase(element.attr("type"))) {
				throw new InvalidResponseException();
			}
			if ("select".equals(tag)) {
				availableFields.add(key);
				if (!EDITABLE_FIELDS.contains(key)) controls.put(key, element.val());
				continue;
			}
			if ("textarea".equals(tag)) {
				availableFields.add(key);
				if (!EDITABLE_FIELDS.contains(key)) controls.put(key, element.val());
				continue;
			}
			String type = element.attr("type").toLowerCase(Locale.ROOT);
			if ("submit".equals(type)) {
				if ("post".equals(key)) {
					submit = element.val();
					availableFields.add(key);
				}
				continue;
			}
			if ("file".equals(type)) {
				availableFields.add(key);
				continue;
			}
			if ("button".equals(type) || "reset".equals(type) || "image".equals(type)) continue;
			if ("checkbox".equals(type) || "radio".equals(type)) {
				if ("spoiler".equals(key)) {
					availableFields.add(key);
				} else if (element.hasAttr("checked")) {
					controls.put(key, element.hasAttr("value") ? element.val() : "on");
				}
				continue;
			}
			availableFields.add(key);
			if (!EDITABLE_FIELDS.contains(key)) controls.put(key, element.val());
		}
		if (submit == null || submit.isEmpty()
				|| !availableFields.containsAll(Set.of("board", "body", "password"))
				|| !Objects.equals(board, controls.get("board"))
				|| !Objects.equals(thread, controls.get("thread"))
				|| thread != null && availableFields.contains("subject")) {
			throw new InvalidResponseException();
		}
		return new Posting(board, thread, submit, Uri.parse(form.absUrl("action")),
				locator instanceof ItalianChanLocator.Diochan, controls, Set.copyOf(availableFields));
	}

	record Deletion(Uri action, Map<String, String> fields) {}

	static Deletion readDelete(String html, Uri base, ItalianChanLocator locator, String board,
			String post, String password, boolean filesOnly) throws InvalidResponseException, ApiException {
		Element form = Jsoup.parse(html, base.toString()).selectFirst("form[name=postcontrols]");
		validateForm(form, locator);
		requireNoCaptcha(form);
		String enctype = form.attr("enctype");
		Element boardField = form.selectFirst("input[type=hidden][name=board]:not([disabled])");
		Element submit = form.selectFirst("input[type=submit][name=delete][value]:not([disabled])");
		Element file = form.selectFirst("input[type=checkbox][name=file]:not([disabled])");
		if ((!enctype.isEmpty() && !"application/x-www-form-urlencoded".equalsIgnoreCase(enctype))
				|| boardField == null || !board.equals(boardField.val()) || submit == null || submit.val().isEmpty()
				|| form.selectFirst("input[name=password]:not([disabled])") == null
				|| post == null || !post.matches("[1-9][0-9]{0,17}") || (filesOnly && file == null)) {
			throw new InvalidResponseException();
		}
		String name = "delete_" + post;
		Element checkbox = form.selectFirst("input[type=checkbox][name=" + name + "]:not([disabled])");
		if (checkbox == null) throw new ApiException(ApiException.DELETE_ERROR_NOT_FOUND);
		LinkedHashMap<String, String> result = new LinkedHashMap<>();
		result.put("board", board);
		result.put(name, checkbox.hasAttr("value") ? checkbox.val() : "on");
		result.put("password", password);
		if (filesOnly) result.put("file", file.hasAttr("value") ? file.val() : "on");
		if (form.selectFirst("input[type=hidden][name=file_single]:not([disabled])") != null) {
			// A blank index is the board's normal all-files selection.
			result.put("file_single", "");
		}
		result.put("delete", submit.val());
		result.put("json_response", "1");
		return new Deletion(Uri.parse(form.absUrl("action")), Map.copyOf(result));
	}

	private static void requireNoCaptcha(Element form) throws ApiException {
		if (form.selectFirst("iframe, .g-recaptcha, .h-captcha, .captcha, .cf-turnstile") != null) {
			throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
		}
		for (Element input : form.select("input[name]:not([disabled]), textarea[name]:not([disabled]), "
				+ "select[name]:not([disabled])")) {
			String name = input.attr("name").toLowerCase(Locale.ROOT);
			if (name.contains("captcha") || name.contains("turnstile")) {
				throw new ApiException(ApiException.SEND_ERROR_CAPTCHA);
			}
		}
	}

	private static void validateForm(Element form, ItalianChanLocator locator) throws InvalidResponseException {
		if (form == null || !"post".equalsIgnoreCase(form.attr("method"))) throw new InvalidResponseException();
		Uri target = Uri.parse(form.absUrl("action"));
		if (!locator.isChanHost(target.getHost()) || !"https".equalsIgnoreCase(target.getScheme())
				|| target.getUserInfo() != null || target.getFragment() != null
				|| (target.getPort() != -1 && target.getPort() != 443)
				|| !"/post.php".equals(target.getEncodedPath()) || target.getQuery() != null) {
			throw new InvalidResponseException();
		}
	}
}

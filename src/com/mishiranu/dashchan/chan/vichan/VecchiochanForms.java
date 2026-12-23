package com.mishiranu.dashchan.chan.vichan;

import android.net.Uri;
import chan.content.InvalidResponseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;

/** Local representation of the confirmed form fields. Network submission remains disabled pending site tests. */
final class VecchiochanForms {
	private static final Set<String> POST_FIELDS = Set.of("board", "thread", "name", "email", "subject", "body",
			"post", "spoiler", "file", "password", "embed");
	private static final Set<String> REQUIRED_FIELDS = Set.of("board", "body", "post", "password");

	record Posting(String board, String thread, String submit, Set<String> availableFields) {
		Map<String, String> fields(String name, String email, String subject, String comment, String password,
				boolean spoiler) {
			LinkedHashMap<String, String> result = new LinkedHashMap<>();
			result.put("board", board);
			if (thread != null) result.put("thread", thread);
			putIfAvailable(result, "name", name);
			putIfAvailable(result, "email", email);
			if (thread == null) putIfAvailable(result, "subject", subject);
			putIfAvailable(result, "body", comment);
			putIfAvailable(result, "password", password);
			if (spoiler && availableFields.contains("spoiler")) result.put("spoiler", "on");
			result.put("post", submit);
			result.put("json_response", "1");
			return result;
		}

		private void putIfAvailable(Map<String, String> result, String key, String value) {
			if (availableFields.contains(key)) result.put(key, value != null ? value : "");
		}

		List<String> fileFields(int count) {
			if (count < 0 || count > 10 || count > 0 && !availableFields.contains("file")) {
				throw new IllegalArgumentException("Invalid attachment count");
			}
			ArrayList<String> names = new ArrayList<>(count);
			for (int i = 0; i < count; i++) names.add(i == 0 ? "file" : "file" + (i + 1));
			return names;
		}
	}

	static Posting readPosting(String html, Uri base, ItalianChanLocator locator, String board, String thread)
			throws InvalidResponseException {
		Element form = Jsoup.parse(html, base.toString()).selectFirst("form[name=post]");
		validateForm(form, locator);
		if (!"multipart/form-data".equalsIgnoreCase(form.attr("enctype"))) throw new InvalidResponseException();
		if (form.selectFirst("iframe, .g-recaptcha, .h-captcha, .captcha, .cf-turnstile") != null) {
			throw new InvalidResponseException();
		}
		LinkedHashMap<String, String> controls = new LinkedHashMap<>();
		for (Element element : form.select("input[name]:not([disabled]), textarea[name]:not([disabled]), "
				+ "button[name]:not([disabled]), select[name]:not([disabled])")) {
			String key = element.attr("name");
			if (!POST_FIELDS.contains(key)) throw new InvalidResponseException();
			controls.put(key, element.val());
		}
		if (!controls.keySet().containsAll(REQUIRED_FIELDS) || !board.equals(controls.get("board"))
				|| !Objects.equals(thread, controls.get("thread")) || controls.get("post").isEmpty()
				|| thread != null && controls.containsKey("subject")) throw new InvalidResponseException();
		// A separate native embed input is not implemented. Do not silently drop one on boards that require it.
		if (form.selectFirst("[name=embed][required]") != null) throw new InvalidResponseException();
		return new Posting(board, thread, controls.get("post"), Set.copyOf(controls.keySet()));
	}

	static Map<String, String> readDelete(String html, Uri base, ItalianChanLocator locator, String board,
			List<String> ownPosts, String password, boolean filesOnly) throws InvalidResponseException {
		Element form = Jsoup.parse(html, base.toString()).selectFirst("form[name=postcontrols]");
		validateForm(form, locator);
		Element boardField = form.selectFirst("input[name=board]");
		Element submit = form.selectFirst("input[name=delete][value]");
		if (boardField == null || !board.equals(boardField.val()) || submit == null
				|| form.selectFirst("input[name=password]") == null || ownPosts.isEmpty()
				|| filesOnly && form.selectFirst("input[name=file][type=checkbox]") == null) {
			throw new InvalidResponseException();
		}
		LinkedHashMap<String, String> result = new LinkedHashMap<>();
		result.put("board", board);
		for (String number : ownPosts) {
			if (!number.matches("[1-9][0-9]*")) throw new InvalidResponseException();
			String name = "delete_" + number;
			Element checkbox = form.selectFirst("input[type=checkbox][name=" + name + "]");
			if (checkbox == null) throw new InvalidResponseException();
			result.put(name, checkbox.hasAttr("value") ? checkbox.val() : "on");
		}
		result.put("password", password);
		if (filesOnly) result.put("file", "on");
		result.put("delete", submit.val());
		return result;
	}

	private static void validateForm(Element form, ItalianChanLocator locator) throws InvalidResponseException {
		if (!(locator instanceof ItalianChanLocator.Vecchiochan) || form == null
				|| !"post".equalsIgnoreCase(form.attr("method"))) throw new InvalidResponseException();
		Uri target = Uri.parse(form.absUrl("action"));
		if (!locator.isChanHost(target.getHost()) || !"https".equals(target.getScheme())
				|| !"/post.php".equals(target.getPath()) || target.getQuery() != null) throw new InvalidResponseException();
	}
}

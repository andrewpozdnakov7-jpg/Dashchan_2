package com.mishiranu.dashchan.chan.onechan;

import android.net.Uri;
import android.util.Pair;
import chan.content.ChanConfiguration;
import com.mishiranu.dashchan.R;
import java.util.LinkedHashSet;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONException;

public class OnechanChanConfiguration extends ChanConfiguration {
	static final String BOARD = "news";
	static final String APPROVED = "approved";
	static final String HIDDEN = "hidden";
	static final String CAPTCHA_TYPE = "onechan_image";
	static final Captcha.Input CAPTCHA_INPUT = Captcha.Input.NUMERIC;
	private static final String AFFILIATIONS = "affiliations";
	private static final String CATEGORIES = "categories";
	private static final String SITE_CATEGORIES = "site_categories";
	record Affiliation(String title, Uri icon) {}

	public OnechanChanConfiguration() {
		addCaptchaType(CAPTCHA_TYPE);
	}

	@Override
	protected String obtainBoardDisplayName(String boardName) {
		if (APPROVED.equals(boardName)) return "news";
		if (BOARD.equals(boardName)) return "news/all";
		if (HIDDEN.equals(boardName)) return "news/hidden";
		return boardName;
	}

	@Override
	protected String obtainBoardTitle(String boardName) {
		if (APPROVED.equals(boardName)) return getResources().getString(R.string.onechan_approved);
		if (BOARD.equals(boardName)) return getResources().getString(R.string.onechan_all);
		if (HIDDEN.equals(boardName)) return getResources().getString(R.string.onechan_hidden);
		return null;
	}

	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowPosting = isFeed(boardName);
		board.allowVotes = isFeed(boardName);
		if (isFeed(boardName)) board.threadBoardName = BOARD;
		return board;
	}

	static boolean isFeed(String boardName) {
		return BOARD.equals(boardName) || APPROVED.equals(boardName) || HIDDEN.equals(boardName);
	}

	@Override
	protected Voting obtainVotingConfiguration(String boardName) {
		if (!isFeed(boardName)) return null;
		Voting voting = new Voting();
		voting.allowLike = true;
		voting.allowDislike = true;
		voting.singleScore = true;
		voting.ratedPostsOnly = true;
		return voting;
	}

	@Override
	public Posting obtainPostingConfiguration(String boardName, boolean newThread) {
		if (!isFeed(boardName)) return null;
		Posting posting = new Posting();
		posting.allowSubject = newThread;
		posting.allowNewsFields = newThread;
		posting.maxCommentLength = newThread ? 1024 : 2048;
		posting.userIconDefaultLabel = getResources().getString(R.string.onechan_anonymous_affiliation);
		JSONArray affiliations = readChoices(AFFILIATIONS);
		for (int i = 0; i < affiliations.length(); i++) {
			JSONArray item = affiliations.optJSONArray(i);
			if (item == null) continue;
			String id = item.optString(0);
			if (!"anonymous".equals(id)) posting.userIcons.add(new Pair<>(id, item.optString(1)));
			String icon = item.optString(2);
			if (!icon.isEmpty()) posting.userIconUris.put(id, Uri.parse(icon));
		}
		if (newThread) {
			JSONArray categories = readChoices(SITE_CATEGORIES);
			if (categories.length() == 0) categories = readChoices(CATEGORIES);
			for (int i = 0; i < categories.length(); i++) posting.newsCategories.add(categories.optString(i));
		}
		return posting;
	}

	void storeAffiliations(Map<String, Affiliation> affiliations) {
		if (affiliations.isEmpty()) return;
		JSONArray values = new JSONArray();
		for (Map.Entry<String, Affiliation> item : affiliations.entrySet()) {
			Affiliation affiliation = item.getValue();
			values.put(new JSONArray().put(item.getKey()).put(affiliation.title())
					.put(affiliation.icon() != null ? affiliation.icon().toString() : ""));
		}
		set(null, AFFILIATIONS, values.toString());
	}

	boolean hasAffiliations() {
		JSONArray affiliations = readChoices(AFFILIATIONS);
		JSONArray first = affiliations.optJSONArray(0);
		return first != null && first.length() > 2;
	}

	void storeSiteCategories(LinkedHashSet<String> categories) {
		set(null, SITE_CATEGORIES, new JSONArray(categories).toString());
	}

	synchronized void rememberCategories(LinkedHashSet<String> categories) {
		if (categories.isEmpty()) return;
		JSONArray previous = readChoices(CATEGORIES);
		for (int i = 0; i < previous.length() && categories.size() < 100; i++) categories.add(previous.optString(i));
		set(null, CATEGORIES, new JSONArray(categories).toString());
	}

	private JSONArray readChoices(String key) {
		try {
			return new JSONArray(get(null, key, "[]"));
		} catch (JSONException e) {
			return new JSONArray();
		}
	}

	@Override
	public Captcha obtainCustomCaptchaConfiguration(String captchaType) {
		if (!CAPTCHA_TYPE.equals(captchaType)) return null;
		Captcha captcha = new Captcha();
		captcha.title = getResources().getString(R.string.forum_image_captcha);
		captcha.input = CAPTCHA_INPUT;
		captcha.validity = Captcha.Validity.SHORT_LIFETIME;
		return captcha;
	}
}

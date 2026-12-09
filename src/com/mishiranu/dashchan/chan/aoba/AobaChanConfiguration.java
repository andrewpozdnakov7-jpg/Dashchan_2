package com.mishiranu.dashchan.chan.aoba;

import chan.content.ChanConfiguration;
import com.mishiranu.dashchan.R;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

public class AobaChanConfiguration extends ChanConfiguration {
	static final String CAPTCHA_TYPE = "aoba_image";
	static final String LATIN_CAPTCHA_TYPE = "aoba_latin";
	static final String JAPANESE_CAPTCHA_TYPE = "aoba_japanese";
	public static final String MT_CAPTCHA_TYPE = "aoba_mt";
	private static final String CAPTCHA_MODES = "captcha_modes";

	public AobaChanConfiguration() {
		addCaptchaType(MT_CAPTCHA_TYPE);
		addCaptchaType(CAPTCHA_TYPE);
		addCaptchaType(LATIN_CAPTCHA_TYPE);
		addCaptchaType(JAPANESE_CAPTCHA_TYPE);
	}

	static String getCaptchaMode(String captchaType) {
		if (MT_CAPTCHA_TYPE.equals(captchaType)) return "mt";
		if (LATIN_CAPTCHA_TYPE.equals(captchaType)) return "en";
		if (JAPANESE_CAPTCHA_TYPE.equals(captchaType)) return "jp";
		return "ru";
	}

	void storeCaptchaModes(String modes) {
		set(null, CAPTCHA_MODES, modes);
	}

	@Override
	protected Collection<String> filterCaptchaTypes(Collection<String> types) {
		List<String> modes = List.of(get(null, CAPTCHA_MODES, "ru,mt").split(","));
		ArrayList<String> available = new ArrayList<>();
		for (String type : types) if (modes.contains(getCaptchaMode(type))) available.add(type);
		return available.isEmpty() ? List.of(CAPTCHA_TYPE) : available;
	}

	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowPosting = true;
		board.allowDeleting = true;
		return board;
	}

	@Override
	public Deleting obtainDeletingConfiguration(String boardName) {
		Deleting deleting = new Deleting();
		deleting.password = true;
		deleting.optionFilesOnly = true;
		return deleting;
	}

	@Override
	public Posting obtainPostingConfiguration(String boardName, boolean newThread) {
		Posting posting = new Posting();
		posting.allowSubject = true;
		posting.optionSage = !newThread;
		posting.maxCommentLength = 30 * 1024;
		posting.maxCommentLengthEncoding = "UTF-8";
		posting.attachmentCount = 1;
		Collections.addAll(posting.attachmentMimeTypes, "image/jpeg", "image/png", "image/gif", "image/webp",
				"audio/mp4", "audio/mpeg", "audio/ogg", "video/mp4", "video/webm");
		posting.attachmentSpoiler = true;
		return posting;
	}

	@Override
	public Captcha obtainCustomCaptchaConfiguration(String captchaType) {
		Captcha captcha = new Captcha();
		if (MT_CAPTCHA_TYPE.equals(captchaType)) {
			captcha.title = getResources().getString(R.string.aoba_mtcaptcha);
		} else if (LATIN_CAPTCHA_TYPE.equals(captchaType)) {
			captcha.title = getResources().getString(R.string.aoba_latin_captcha);
			captcha.input = Captcha.Input.LATIN;
		} else if (JAPANESE_CAPTCHA_TYPE.equals(captchaType)) {
			captcha.title = getResources().getString(R.string.aoba_japanese_captcha);
		} else if (CAPTCHA_TYPE.equals(captchaType)) {
			captcha.title = getResources().getString(R.string.aoba_cyrillic_captcha);
		} else return null;
		captcha.validity = Captcha.Validity.SHORT_LIFETIME;
		return captcha;
	}
}

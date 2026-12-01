package com.mishiranu.dashchan.chan.chan014;

import chan.content.ChanConfiguration;
import com.mishiranu.dashchan.R;
import java.util.Collections;

public class Chan014Configuration extends ChanConfiguration {
	static final String CAPTCHA_TYPE = "chan014_image";

	public Chan014Configuration() {
		setDefaultName("Anonymous");
		addCaptchaType(CAPTCHA_TYPE);
	}

	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowCatalog = true;
		board.allowPosting = boardName != null;
		return board;
	}

	@Override
	public Posting obtainPostingConfiguration(String boardName, boolean newThread) {
		Posting posting = new Posting();
		posting.allowName = true;
		posting.allowTripcode = true;
		posting.allowSubject = true;
		posting.optionSage = !newThread;
		posting.attachmentCount = 1;
		Collections.addAll(posting.attachmentMimeTypes, "image/jpeg", "image/png", "image/gif", "image/webp");
		if (!"d".equals(boardName)) Collections.addAll(posting.attachmentMimeTypes,
				"video/mp4", "video/webm", "video/ogg");
		return posting;
	}

	@Override
	public Captcha obtainCustomCaptchaConfiguration(String captchaType) {
		if (!CAPTCHA_TYPE.equals(captchaType)) return null;
		Captcha captcha = new Captcha();
		captcha.title = getResources().getString(R.string.forum_image_captcha);
		captcha.validity = Captcha.Validity.SHORT_LIFETIME;
		return captcha;
	}
}

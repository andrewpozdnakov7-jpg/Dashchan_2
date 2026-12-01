package com.mishiranu.dashchan.chan.anchorchan;

import chan.content.ChanConfiguration;
import com.mishiranu.dashchan.R;
import java.util.Collections;

public class AnchorchanConfiguration extends ChanConfiguration {
	static final String CAPTCHA_TYPE = "anchorchan_image";
	static final String TEXT_ONLY = "textboard";
	static final String SAGE = "sage";
	static final int MAX_ATTACHMENTS = 8;
	static final int MAX_ATTACHMENT_BYTES = 20 * 1024 * 1024;

	public AnchorchanConfiguration() {
		setDefaultName("Anonymous");
		addCaptchaType(CAPTCHA_TYPE);
	}

	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowPosting = boardName != null;
		return board;
	}

	@Override
	public Posting obtainPostingConfiguration(String boardName, boolean newThread) {
		Posting posting = new Posting();
		posting.optionSage = !newThread && get(boardName, SAGE, false);
		if (!get(boardName, TEXT_ONLY, false)) {
			posting.attachmentCount = MAX_ATTACHMENTS;
			Collections.addAll(posting.attachmentMimeTypes, "image/jpeg", "image/png", "image/gif");
		}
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

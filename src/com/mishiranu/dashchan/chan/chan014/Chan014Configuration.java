package com.mishiranu.dashchan.chan.chan014;

import chan.content.ChanConfiguration;
import com.mishiranu.dashchan.R;
import java.util.Collections;

public class Chan014Configuration extends ChanConfiguration {
	static final String CAPTCHA_TYPE = "chan014_image";
	static final int OPTION_NAME = 1;
	static final int OPTION_SAGE = 2;
	static final int OPTION_FILE_SPOILER = 4;

	public Chan014Configuration() {
		setDefaultName("Anonymous");
		addCaptchaType(CAPTCHA_TYPE);
	}

	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowCatalog = true;
		board.allowPosting = boardName != null;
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
		int defaults = OPTION_SAGE | ("b".equals(boardName) ? OPTION_FILE_SPOILER : OPTION_NAME);
		int options = get(boardName, postingOptionsKey(newThread), -1);
		if (options < 0) options = get(boardName, postingOptionsKey(!newThread), defaults);
		posting.allowName = (options & OPTION_NAME) != 0;
		posting.allowTripcode = posting.allowName;
		posting.allowSubject = true;
		posting.optionSage = (options & OPTION_SAGE) != 0;
		posting.attachmentSpoiler = (options & OPTION_FILE_SPOILER) != 0;
		posting.attachmentCount = 1;
		Collections.addAll(posting.attachmentMimeTypes, "image/jpeg", "image/png", "image/gif", "image/webp");
		if (!"d".equals(boardName)) Collections.addAll(posting.attachmentMimeTypes,
				"video/mp4", "video/webm", "video/ogg");
		return posting;
	}

	void storePostingOptions(String boardName, boolean newThread, int options) {
		String key = postingOptionsKey(newThread);
		if (options != get(boardName, key, -1)) set(boardName, key, options);
	}

	private static String postingOptionsKey(boolean newThread) {
		return newThread ? "posting_thread_options" : "posting_reply_options";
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

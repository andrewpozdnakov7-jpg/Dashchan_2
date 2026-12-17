package com.mishiranu.dashchan.chan.dobrochan;

import android.util.Pair;
import chan.content.ChanConfiguration;

public class DobrochanConfiguration extends ChanConfiguration {
	public static final String CAPTCHA_TYPE_DOBROCHAN = "dobrochan";

	private static final String KEY_NAMES_ENABLED = "names_enabled";
	private static final String KEY_TRIPCODES_ENABLED = "tripcodes_enabled";
	private static final String KEY_ATTACHMENTS_COUNT = "attachments_count";
	private static final String KEY_CAPTCHA_REQUIRED = "captcha_required";
	private static final String KEY_NEW_THREAD_RESTRICTED = "new_thread_restricted";
	private static final String KEY_REPLY_RESTRICTED = "reply_restricted";
	private static final String KEY_THREAD_FILE_REQUIRED = "thread_file_required";
	private static final String KEY_REPLY_FILE_REQUIRED = "reply_file_required";
	private static final String KEY_ALLOWED_FILES = "allowed_files";
	private static final String KEY_FILE_SIZE = "file_size";

	public DobrochanConfiguration() {
		request(OPTION_READ_SINGLE_POST);
		request(OPTION_READ_POSTS_COUNT);
		setDefaultName("Анонимус");
		setDefaultName("s", "Доброкодер");
		setDefaultName("sw", "Лоуренс");
		setDefaultName("wn", "Анонимный эксперт");
		setDefaultName("slow", "Добропок");
		setDefaultName("mad", "Экспериментатор");
		addCaptchaType(CAPTCHA_TYPE_DOBROCHAN);
	}

	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowPosting = boardName != null && (!isRestricted(boardName, true) || !isRestricted(boardName, false));
		board.allowDeleting = boardName != null;
		return board;
	}

	@Override
	public Captcha obtainCustomCaptchaConfiguration(String captchaType) {
		if (DobrochanConfiguration.CAPTCHA_TYPE_DOBROCHAN.equals(captchaType)) {
			Captcha captcha = new Captcha();
			captcha.title = getResources().getString(com.mishiranu.dashchan.R.string.forum_image_captcha);
			captcha.input = Captcha.Input.ALL;
			captcha.validity = Captcha.Validity.SHORT_LIFETIME;
			return captcha;
		}
		return null;
	}

	@Override
	public Posting obtainPostingConfiguration(String boardName, boolean newThread) {
		Posting posting = new Posting();
		posting.allowName = get(boardName, KEY_NAMES_ENABLED, true);
		posting.allowTripcode = get(boardName, KEY_TRIPCODES_ENABLED, true);
		posting.allowSubject = true;
		posting.optionSage = true;
		posting.attachmentCount = get(boardName, KEY_ATTACHMENTS_COUNT, 5);
		for (String type : get(boardName, KEY_ALLOWED_FILES, "image,video").split(",")) {
			switch (type) {
				case "image", "video", "audio" -> posting.attachmentMimeTypes.add(type + "/*");
				case "pdf" -> posting.attachmentMimeTypes.add("application/pdf");
				case "archive" -> {
					posting.attachmentMimeTypes.add("application/zip");
					posting.attachmentMimeTypes.add("application/x-rar-compressed");
				}
				case "text" -> posting.attachmentMimeTypes.add("text/plain");
				default -> { if (type.contains("/")) posting.attachmentMimeTypes.add(type); }
			}
		}
		if (posting.attachmentMimeTypes.isEmpty()) posting.attachmentCount = 0;
		posting.attachmentRatings.add(new Pair<>("SFW", "SFW"));
		posting.attachmentRatings.add(new Pair<>("R-15", "R-15"));
		posting.attachmentRatings.add(new Pair<>("R-18", "R-18"));
		posting.attachmentRatings.add(new Pair<>("R-18G", "R-18G"));
		return posting;
	}

	@Override
	public Deleting obtainDeletingConfiguration(String boardName) {
		Deleting deleting = new Deleting();
		deleting.password = true;
		deleting.multiplePosts = true;
		return deleting;
	}

	boolean requiresCaptcha(String board) {
		return get(board, KEY_CAPTCHA_REQUIRED, true);
	}

	void requireCaptcha(String board) {
		set(board, KEY_CAPTCHA_REQUIRED, true);
	}

	boolean isRestricted(String board, boolean thread) {
		return get(board, thread ? KEY_NEW_THREAD_RESTRICTED : KEY_REPLY_RESTRICTED, false);
	}

	boolean requiresFile(String board, boolean thread) {
		return get(board, thread ? KEY_THREAD_FILE_REQUIRED : KEY_REPLY_FILE_REQUIRED, false);
	}

	int maxFileSize(String board) {
		return get(board, KEY_FILE_SIZE, 0);
	}

	public void updateFromPostsJson(String boardName, DobrochanModelMapper.BoardConfiguration boardConfiguration) {
		boolean filesEnabled = boardConfiguration.filesEnabled == null || boardConfiguration.filesEnabled;
		boolean namesEnabled = boardConfiguration.namesEnabled == null || boardConfiguration.namesEnabled;
		boolean tripcodesEnabled = boardConfiguration.tripcodesEnabled == null || boardConfiguration.tripcodesEnabled;
		int attachmentsCount = filesEnabled ? boardConfiguration.attachmentsCount != null
				? boardConfiguration.attachmentsCount : 5 : 0;
		set(boardName, KEY_NAMES_ENABLED, namesEnabled);
		set(boardName, KEY_TRIPCODES_ENABLED, tripcodesEnabled);
		set(boardName, KEY_ATTACHMENTS_COUNT, Math.max(0, Math.min(5, attachmentsCount)));
		if (boardConfiguration.requireCaptcha != null) set(boardName, KEY_CAPTCHA_REQUIRED, boardConfiguration.requireCaptcha);
		if (boardConfiguration.restrictNewThread != null) set(boardName, KEY_NEW_THREAD_RESTRICTED, boardConfiguration.restrictNewThread);
		if (boardConfiguration.restrictNewReply != null) set(boardName, KEY_REPLY_RESTRICTED, boardConfiguration.restrictNewReply);
		if (boardConfiguration.requireThreadFile != null) set(boardName, KEY_THREAD_FILE_REQUIRED, boardConfiguration.requireThreadFile);
		if (boardConfiguration.requireReplyFile != null) set(boardName, KEY_REPLY_FILE_REQUIRED, boardConfiguration.requireReplyFile);
		if (boardConfiguration.allowedFileTypes != null) set(boardName, KEY_ALLOWED_FILES, boardConfiguration.allowedFileTypes);
		if (boardConfiguration.maxFileSize != null) set(boardName, KEY_FILE_SIZE, boardConfiguration.maxFileSize);
	}
}

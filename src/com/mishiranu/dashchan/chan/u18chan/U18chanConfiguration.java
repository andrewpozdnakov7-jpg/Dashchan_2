package com.mishiranu.dashchan.chan.u18chan;

import chan.content.ChanConfiguration;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Locale;

public class U18chanConfiguration extends ChanConfiguration {
	public static final String DEFAULT_NAME = "Furrynomous";
	public static final int MAX_ATTACHMENTS = 20;
	public static final long DEFAULT_MAX_FILE_SIZE = 20L * 1024L * 1024L;

	private static final String KEY_ALLOWED_FILE_TYPES = "allowed_file_types";
	private static final String KEY_MAX_FILE_SIZE = "max_file_size";
	private static final String DEFAULT_ALLOWED_FILE_TYPES = "jpg,jpeg,png,gif,swf,mp3";

	public U18chanConfiguration() {
		request(OPTION_READ_POSTS_COUNT);
		setDefaultName(DEFAULT_NAME);
		for (String boardName : new String[] {"p", "f", "cub", "gore", "scale", "pb"}) {
			setDefaultName(boardName, "Anonymous");
		}
	}

	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowCatalog = U18chanLocator.hasIndexBoard(boardName);
		board.allowPosting = boardName != null && !U18chanLocator.isIndexBoard(boardName);
		board.allowDeleting = board.allowPosting;
		board.allowReporting = board.allowPosting;
		return board;
	}

	@Override
	public Posting obtainPostingConfiguration(String boardName, boolean newThread) {
		Posting posting = new Posting();
		posting.allowName = true;
		posting.allowTripcode = true;
		posting.allowEmail = true;
		posting.allowSubject = true;
		posting.optionSage = true;
		posting.optionSpoiler = true;
		posting.attachmentSpoiler = true;
		posting.attachmentCount = MAX_ATTACHMENTS;
		String allowed = get(boardName, KEY_ALLOWED_FILE_TYPES, DEFAULT_ALLOWED_FILE_TYPES);
		LinkedHashSet<String> mimeTypes = mapExtensionsToMimeTypes(allowed);
		if (mimeTypes.isEmpty()) {
			Collections.addAll(mimeTypes, "image/jpeg", "image/png", "image/gif");
		}
		posting.attachmentMimeTypes.addAll(mimeTypes);
		return posting;
	}

	@Override
	public Deleting obtainDeletingConfiguration(String boardName) {
		Deleting deleting = new Deleting();
		deleting.password = true;
		deleting.multiplePosts = true;
		deleting.optionFilesOnly = true;
		return deleting;
	}

	@Override
	public Reporting obtainReportingConfiguration(String boardName) {
		Reporting reporting = new Reporting();
		reporting.comment = true;
		reporting.multiplePosts = true;
		return reporting;
	}

	public void updateBoardRules(String boardName, U18chanHtmlParser.ParsedBoardRules rules) {
		if (boardName == null || rules == null) return;
		if (rules.allowedExtensions != null && !rules.allowedExtensions.isEmpty()) {
			set(boardName, KEY_ALLOWED_FILE_TYPES, rules.allowedExtensions);
		}
		if (rules.maxFileSizeBytes > 0L) {
			set(boardName, KEY_MAX_FILE_SIZE, (int) Math.min(Integer.MAX_VALUE, rules.maxFileSizeBytes));
		}
	}

	public long getMaxFileSize(String boardName) {
		int stored = get(boardName, KEY_MAX_FILE_SIZE, 0);
		return stored > 0 ? stored : DEFAULT_MAX_FILE_SIZE;
	}

	static LinkedHashSet<String> mapExtensionsToMimeTypes(String extensionsCsv) {
		LinkedHashSet<String> result = new LinkedHashSet<>();
		if (extensionsCsv == null || extensionsCsv.isEmpty()) return result;
		for (String raw : extensionsCsv.split("[,\\s]+")) {
			String ext = raw.trim().toLowerCase(Locale.ROOT);
			switch (ext) {
				case "jpg", "jpeg" -> result.add("image/jpeg");
				case "png" -> result.add("image/png");
				case "gif" -> result.add("image/gif");
				case "webp" -> result.add("image/webp");
				case "mp3" -> result.add("audio/mpeg");
				case "ogg" -> result.add("audio/ogg");
				case "webm" -> result.add("video/webm");
				case "mp4" -> result.add("video/mp4");
				case "swf" -> result.add("application/x-shockwave-flash");
				default -> {}
			}
		}
		return result;
	}
}

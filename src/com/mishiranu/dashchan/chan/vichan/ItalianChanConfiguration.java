package com.mishiranu.dashchan.chan.vichan;

import chan.content.ChanConfiguration;
import java.util.Set;

public class ItalianChanConfiguration extends ChanConfiguration {
	static final long MAX_ATTACHMENT_BYTES = 20 * 1024 * 1024;
	private static final Set<String> DIOCHAN_MIME_TYPES = Set.of("image/jpeg", "image/png", "image/webp",
			"image/gif", "video/webm", "video/mp4", "audio/ogg", "audio/flac", "audio/mpeg",
			"application/pdf", "application/x-mobipocket-ebook", "application/epub+zip");
	private static final Set<String> VECCHIOCHAN_MIME_TYPES = Set.of("image/jpeg", "image/png", "image/webp",
			"image/gif", "video/webm", "video/mp4", "audio/ogg", "audio/flac", "audio/mpeg",
			"application/pdf", "text/plain");

	public ItalianChanConfiguration() {
		setDefaultName("Anonimo");
	}

	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowCatalog = true;
		board.allowSearch = true;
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
		boolean diochan = "diochan".equals(get().name);
		Posting posting = new Posting();
		posting.allowName = true;
		posting.allowEmail = true;
		posting.allowSubject = newThread;
		posting.optionSage = !newThread;
		posting.attachmentCount = attachmentLimit(diochan, boardName, newThread);
		posting.attachmentSpoiler = posting.attachmentCount > 0;
		posting.attachmentMimeTypes.addAll(diochan ? DIOCHAN_MIME_TYPES : VECCHIOCHAN_MIME_TYPES);
		posting.maxCommentLength = diochan ? 0 : 7200;
		return posting;
	}

	static boolean requiresAttachment(boolean diochan, String board, boolean newThread) {
		return diochan && newThread && !"sug".equals(board);
	}

	static int attachmentLimit(boolean diochan, String board, boolean newThread) {
		if (!diochan) return 10;
		if ("sug".equals(board)) return 0;
		return newThread ? 1 : 3;
	}

	static int maxVideoSeconds(boolean diochan) {
		return diochan ? 600 : 300;
	}

	@Override
	public Statistics obtainStatisticsConfiguration() {
		Statistics statistics = new Statistics();
		statistics.postsSent = true;
		statistics.threadsCreated = true;
		return statistics;
	}
}

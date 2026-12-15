package com.mishiranu.dashchan.chan.soyjak;

import chan.content.ChanConfiguration;
import com.mishiranu.dashchan.R;

public class SoyjakChanConfiguration extends ChanConfiguration {
	private static final String KEY_WEBSITE_REPLIES = "website_replies";
	private static final String KEY_MANUAL_WEBVIEW_TEST = "manual_webview_test";
	private static final String KEY_NATIVE_POST = "native_post";
	private static final String KEY_EXTRA_RECEIPT_PROBE = "extra_receipt_probe";
	private static final String KEY_NATIVE_INTEGRITY = "native_integrity";
	private static final String KEY_QUIET_POST = "quiet_post";
	private static final String KEY_MAX_IMAGES = "max_images";
	private static final String KEY_LIMIT_UPDATED = "max_images_updated_minute";

	public static int limitMinute() {
		return (int) (System.currentTimeMillis() / 60_000L);
	}

	public boolean hasRecentLimit(String boardName) {
		int age = limitMinute() - get(boardName, KEY_LIMIT_UPDATED, 0);
		return age >= 0 && age < 30;
	}

	public SoyjakChanConfiguration() {
		setDefaultName("Anonymous");
		// Protected feature: Soyjak posting is enabled by default. The guard in
		// tools/check_soyjak_posting.py and the required Android CI job reject changes
		// that silently disable it.
		addCustomPreference(KEY_WEBSITE_REPLIES, true);
		addCustomPreference(KEY_MANUAL_WEBVIEW_TEST, false);
		addCustomPreference(KEY_NATIVE_POST, false);
		addCustomPreference(KEY_EXTRA_RECEIPT_PROBE, true);
		addCustomPreference(KEY_NATIVE_INTEGRITY, false);
		addCustomPreference(KEY_QUIET_POST, true);
	}

	@Override
	protected CustomPreference obtainCustomPreferenceConfiguration(String key) {
		if (KEY_WEBSITE_REPLIES.equals(key)) {
			CustomPreference preference = new CustomPreference();
			preference.title = getResources().getString(R.string.soyjak_allow_posts);
			preference.summary = getResources().getString(R.string.soyjak_allow_posts_summary);
			return preference;
		}
		if (KEY_MANUAL_WEBVIEW_TEST.equals(key)) {
			CustomPreference preference = new CustomPreference();
			preference.title = getResources().getString(R.string.soyjak_manual_webview_test);
			preference.summary = getResources().getString(R.string.soyjak_manual_webview_test_summary);
			return preference;
		}
		if (KEY_NATIVE_POST.equals(key)) {
			CustomPreference preference = new CustomPreference();
			preference.title = getResources().getString(R.string.soyjak_native_post);
			preference.summary = getResources().getString(R.string.soyjak_native_post_summary);
			return preference;
		}
		if (KEY_EXTRA_RECEIPT_PROBE.equals(key)) {
			CustomPreference preference = new CustomPreference();
			preference.title = getResources().getString(R.string.soyjak_extra_receipt_probe);
			preference.summary = getResources().getString(R.string.soyjak_extra_receipt_probe_summary);
			return preference;
		}
		if (KEY_NATIVE_INTEGRITY.equals(key)) {
			CustomPreference preference = new CustomPreference();
			preference.title = getResources().getString(R.string.soyjak_native_integrity);
			preference.summary = getResources().getString(R.string.soyjak_native_integrity_summary);
			return preference;
		}
		if (KEY_QUIET_POST.equals(key)) {
			CustomPreference preference = new CustomPreference();
			preference.title = getResources().getString(R.string.soyjak_quiet_post);
			preference.summary = getResources().getString(R.string.soyjak_quiet_post_summary);
			return preference;
		}
		return null;
	}

	public boolean isWebsiteReplyEnabled() {
		return get(null, KEY_WEBSITE_REPLIES, true);
	}

	public boolean isManualWebViewControlEnabled() {
		return get(null, KEY_MANUAL_WEBVIEW_TEST, false);
	}

	public boolean isNativePostEnabled() {
		return get(null, KEY_NATIVE_POST, false);
	}

	public boolean isExtraReceiptProbeEnabled() {
		return get(null, KEY_EXTRA_RECEIPT_PROBE, true);
	}

	public boolean isNativeIntegrityEnabled() {
		return get(null, KEY_NATIVE_INTEGRITY, false);
	}

	public boolean isQuietPostEnabled() {
		return get(null, KEY_QUIET_POST, true);
	}

	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowCatalog = true;
		board.allowSearch = false;
		board.allowPosting = isWebsiteReplyEnabled();
		board.allowDeleting = false;
		board.allowReporting = false;
		return board;
	}

	@Override
	protected Posting obtainPostingConfiguration(String boardName, boolean newThread) {
		if (newThread || !isWebsiteReplyEnabled()) return null;
		Posting posting = new Posting();
		posting.allowEmail = true;
		posting.optionSage = true;
		posting.maxCommentLength = 4096;
		// The reply form exposes its real limit as data-max-images. Until the board
		// page has been read, one file is the safe default. The exact per-board
		// accept list and size limit are read from the posting form in SoyjakPostChallenge.
		int maxImages = getCachedMaxImages(boardName);
		posting.attachmentCount = maxImages >= 0 ? maxImages : 1;
		posting.attachmentMimeTypes.add("image/*");
		posting.attachmentMimeTypes.add("video/webm");
		posting.attachmentMimeTypes.add("video/mp4");
		posting.attachmentMimeTypes.add("video/quicktime");
		return posting;
	}

	public int getCachedMaxImages(String boardName) {
		return get(boardName, KEY_MAX_IMAGES, -1);
	}

	public void setMaxImages(String boardName, int count) {
		if (count < 0 || count > 16) return;
		set(boardName, KEY_MAX_IMAGES, count);
		set(boardName, KEY_LIMIT_UPDATED, limitMinute());
	}

	@Override
	public Statistics obtainStatisticsConfiguration() {
		Statistics statistics = new Statistics();
		statistics.postsSent = true;
		statistics.threadsCreated = true;
		return statistics;
	}
}

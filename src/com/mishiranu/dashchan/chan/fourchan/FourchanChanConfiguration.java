package com.mishiranu.dashchan.chan.fourchan;

import android.content.res.Resources;
import android.util.Pair;
import chan.content.ChanConfiguration;
import chan.content.ChanMarkup;
import chan.text.JsonSerial;
import chan.text.ParseException;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import java.io.IOException;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import org.json.JSONException;
import org.json.JSONObject;

public class FourchanChanConfiguration extends ChanConfiguration {
	public static final String CAPTCHA_TYPE_4CHAN_CAPTCHA = "4chan_captcha";

	private static final String KEY_FLAGS_ENABLED = "flags_enabled";
	private static final String KEY_BOARD_FLAGS = "board_flags_enabled";
	private static final String KEY_SPOILERS_ENABLED = "spoilers_enabled";
	private static final String KEY_CODE_ENABLED = "code_enabled";
	private static final String KEY_MAX_COMMENT_LENGTH = "max_comment_length";
	private static final String KEY_SAFE_FOR_WORK = "safe_for_work";
	private static final String KEY_ARCHIVE_ENABLED = "archive_enabled";
	private static final String KEY_REPORT_REASONS = "report_reasons";
	private static final String KEY_FORCED_ANON = "forced_anon";
	private static final String KEY_REPLY_RULES_READ = "reply_rules_read_v1";

	public boolean hasReplyRules(String boardName) {
		return get(boardName, KEY_REPLY_RULES_READ, false);
	}
	private static final String KEY_TEXT_ONLY = "text_only";
	private static final String KEY_MAX_IMAGE_BYTES = "max_filesize";
	private static final String KEY_MAX_WEBM_BYTES = "max_webm_filesize";
	private static final String KEY_MAX_WEBM_DURATION = "max_webm_duration";
	private static final String KEY_WEBM_AUDIO = "webm_audio";
	private static final String KEY_MIN_IMAGE_WIDTH = "min_image_width";
	private static final String KEY_MIN_IMAGE_HEIGHT = "min_image_height";

	static final Set<String> REPLY_ATTACHMENT_TYPES = Set.of("image/jpeg", "image/png", "image/gif", "video/webm");

	record ReplyMediaLimits(boolean textOnly, int imageBytes, int webmBytes, int webmSeconds,
			boolean webmAudio, int minImageWidth, int minImageHeight) {}

	private static final String KEY_MATH_TAGS = "math_tags";
	private static final String KEY_NATIVE_REPLIES = "native_replies";

	public FourchanChanConfiguration() {
		request(OPTION_READ_THREAD_PARTIALLY);
		setDefaultName("Anonymous");
		setBumpLimit(300);
		addCaptchaType(CAPTCHA_TYPE_4CHAN_CAPTCHA);
		addCustomPreference(KEY_MATH_TAGS, false);
		addCustomPreference(KEY_NATIVE_REPLIES, false);
	}

	@Override
	public Board obtainBoardConfiguration(String boardName) {
		Board board = new Board();
		board.allowSearch = false;
		board.allowCatalog = true;
		board.allowArchive = get(boardName, KEY_ARCHIVE_ENABLED, false);
		board.allowPosting = isNativeRepliesEnabled();
		board.allowDeleting = false;
		board.allowReporting = false;
		return board;
	}

	public boolean isNativeRepliesEnabled() {
		return get(null, KEY_NATIVE_REPLIES, false);
	}

	@Override
	protected Collection<String> filterCaptchaTypes(Collection<String> types) {
		return isNativeRepliesEnabled() ? types : Collections.emptyList();
	}

	@Override
	public Captcha obtainCustomCaptchaConfiguration(String captchaType) {
		if (CAPTCHA_TYPE_4CHAN_CAPTCHA.equals(captchaType)) {
			Captcha captcha = new Captcha();
			captcha.title = "4chan Captcha";
			captcha.input = Captcha.Input.LATIN;
			captcha.validity = Captcha.Validity.SHORT_LIFETIME;
			return captcha;
		}
		return null;
	}

	@Override
	public Posting obtainPostingConfiguration(String boardName, boolean newThread) {
		if (newThread || !isNativeRepliesEnabled()) return null;
		Posting posting = new Posting();
		boolean forcedAnon = get(boardName, KEY_FORCED_ANON, "b".equals(boardName) || "soc".equals(boardName));
		posting.allowName = !forcedAnon;
		posting.allowTripcode = !forcedAnon;
		posting.allowEmail = true;
		posting.optionSage = true;
		posting.maxCommentLength = get(boardName, KEY_MAX_COMMENT_LENGTH, 2000);
		if (!get(boardName, KEY_TEXT_ONLY, false)) {
			posting.attachmentCount = 1;
			posting.attachmentMimeTypes.addAll(REPLY_ATTACHMENT_TYPES);
			posting.attachmentSpoiler = get(boardName, KEY_SPOILERS_ENABLED, false);
		}
		posting.hasCountryFlags = get(boardName, KEY_FLAGS_ENABLED, false);
		String flags = StringUtils.emptyIfNull(get(boardName, KEY_BOARD_FLAGS, null));
		try {
			JSONObject jsonObject = new JSONObject(flags);
			Iterator<String> iterator = jsonObject.keys();
			while (iterator.hasNext()) {
				String key = iterator.next();
				String title = jsonObject.getString(key);
				posting.userIcons.add(new Pair<>(key, title));
			}
			Collections.sort(posting.userIcons, Comparator.comparing(pair -> pair.first));
		} catch (JSONException e) {
			// Ignore
		}
		return posting;
	}

	ReplyMediaLimits getReplyMediaLimits(String boardName) {
		return new ReplyMediaLimits(get(boardName, KEY_TEXT_ONLY, false),
				get(boardName, KEY_MAX_IMAGE_BYTES, 0), get(boardName, KEY_MAX_WEBM_BYTES, 0),
				get(boardName, KEY_MAX_WEBM_DURATION, 0), get(boardName, KEY_WEBM_AUDIO, true),
				get(boardName, KEY_MIN_IMAGE_WIDTH, 0), get(boardName, KEY_MIN_IMAGE_HEIGHT, 0));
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
		List<ReportReason> reportReasons = ReportReason.parse(get(boardName, KEY_REPORT_REASONS, ""));
		Reporting reporting = new Reporting();
		for (ReportReason reportReason : reportReasons) {
			reporting.types.add(new Pair<>(reportReason.getKey(), reportReason.title));
		}
		return reporting;
	}

	@Override
	public Authorization obtainCaptchaPassConfiguration() {
		Authorization authorization = new Authorization();
		authorization.fieldsCount = 2;
		authorization.hints = new String[] {"Token", "PIN"};
		return authorization;
	}

	@Override
	public CustomPreference obtainCustomPreferenceConfiguration(String key) {
		if (KEY_NATIVE_REPLIES.equals(key)) {
			Resources resources = getResources();
			CustomPreference preference = new CustomPreference();
			preference.title = resources.getString(R.string.fourchan_native_replies);
			preference.summary = resources.getString(R.string.fourchan_native_replies_summary);
			return preference;
		}
		if (KEY_MATH_TAGS.equals(key)) {
			Resources resources = getResources();
			CustomPreference customPreference = new CustomPreference();
			customPreference.title = resources.getString(R.string.preference_math_tags);
			customPreference.summary = resources.getString(R.string.preference_math_tags_summary);
			return customPreference;
		}
		return null;
	}

	public boolean isTagSupported(String boardName, int tag) {
		if (tag == ChanMarkup.TAG_SPOILER) {
			return get(boardName, KEY_SPOILERS_ENABLED, false);
		}
		if (tag == ChanMarkup.TAG_CODE) {
			return get(boardName, KEY_CODE_ENABLED, false);
		}
		return false;
	}

	public boolean isMathTagsHandlingEnabled() {
		return get(null, KEY_MATH_TAGS, false);
	}

	public boolean isSafeForWork(String boardName) {
		return get(boardName, KEY_SAFE_FOR_WORK, false);
	}

	public chan.content.model.Board updateBoard(JsonSerial.Reader reader) throws IOException, ParseException {
		String boardName = null;
		String title = null;
		String description = null;
		boolean areSpoilersEnabled = false;
		boolean isCodeEnabled = false;
		boolean areFlagsEnabled = false;
		JSONObject boardFlags = null;
		int bumpLimit = 0;
		int maxCommentLength = 0;
		boolean safeForWork = false;
		boolean archiveEnabled = false;
		boolean textOnly = false;
		Boolean forcedAnon = null;
		int pages = 0;
		boolean webmAudio = false;
		int maxImageBytes = 0;
		int maxWebmBytes = 0;
		int maxWebmDuration = 0;
		int minImageWidth = 0;
		int minImageHeight = 0;
		reader.startObject();
		while (!reader.endStruct()) {
			switch (reader.nextName()) {
				case "board": {
					boardName = reader.nextString();
					break;
				}
				case "title": {
					title = reader.nextString();
					break;
				}
				case "meta_description": {
					description = StringUtils.clearHtml(reader.nextString());
					break;
				}
				case "spoilers": {
					areSpoilersEnabled = reader.nextBoolean();
					break;
				}
				case "code_tags": {
					isCodeEnabled = reader.nextBoolean();
					break;
				}
				case "country_flags": {
					areFlagsEnabled = reader.nextBoolean();
					break;
				}
				case "board_flags": {
					boardFlags = new JSONObject();
					reader.startObject();
					while (!reader.endStruct()) {
						try {
							boardFlags.put(reader.nextName(), reader.nextString());
						} catch (JSONException e) {
							throw new RuntimeException(e);
						}
					}
					break;
				}
				case "bump_limit": {
					bumpLimit = reader.nextInt();
					break;
				}
				case "max_comment_chars": {
					maxCommentLength = reader.nextInt();
					break;
				}
				case "pages": pages = reader.nextInt(); break;
				case KEY_FORCED_ANON: forcedAnon = reader.nextBoolean(); break;
				case KEY_TEXT_ONLY: textOnly = reader.nextBoolean(); break;
				case KEY_WEBM_AUDIO: webmAudio = reader.nextBoolean(); break;
				case KEY_MAX_IMAGE_BYTES: maxImageBytes = reader.nextInt(); break;
				case KEY_MAX_WEBM_BYTES: maxWebmBytes = reader.nextInt(); break;
				case KEY_MAX_WEBM_DURATION: maxWebmDuration = reader.nextInt(); break;
				case KEY_MIN_IMAGE_WIDTH: minImageWidth = reader.nextInt(); break;
				case KEY_MIN_IMAGE_HEIGHT: minImageHeight = reader.nextInt(); break;
				case "ws_board": {
					safeForWork = reader.nextBoolean();
					break;
				}
				case "is_archived": {
					archiveEnabled = reader.nextBoolean();
					break;
				}
				default: {
					reader.skip();
					break;
				}
			}
		}
		if (boardName != null && title != null) {
			if (description != null) {
				String find = " is 4chan's ";
				int index = description.indexOf(find);
				if (index < 0) {
					find = " is the ";
					index = description.indexOf(find);
				}
				if (index < 0) {
					find = " is a ";
					index = description.indexOf(find);
				}
				if (index >= 0) {
					index += find.length();
					if (index + 1 < description.length()) {
						description = Character.toUpperCase(description.charAt(index)) +
								description.substring(index + 1);
					}
				}
			}
			set(boardName, KEY_SPOILERS_ENABLED, areSpoilersEnabled);
			set(boardName, KEY_CODE_ENABLED, isCodeEnabled);
			set(boardName, KEY_FLAGS_ENABLED, areFlagsEnabled);
			if (boardFlags != null && boardFlags.keys().hasNext()) {
				set(boardName, KEY_BOARD_FLAGS, boardFlags.toString());
			} else {
				set(boardName, KEY_BOARD_FLAGS, null);
			}
			if (bumpLimit != 0) {
				storeBumpLimit(boardName, bumpLimit);
			}
			if (maxCommentLength > 0) {
				set(boardName, KEY_MAX_COMMENT_LENGTH, maxCommentLength);
			}
			set(boardName, KEY_SAFE_FOR_WORK, safeForWork);
			set(boardName, KEY_ARCHIVE_ENABLED, archiveEnabled);
			set(boardName, KEY_TEXT_ONLY, textOnly);
			if (forcedAnon != null) set(boardName, KEY_FORCED_ANON, forcedAnon.booleanValue());
			if (pages > 0) storePagesCount(boardName, pages);
			set(boardName, KEY_WEBM_AUDIO, webmAudio);
			set(boardName, KEY_MAX_IMAGE_BYTES, maxImageBytes);
			set(boardName, KEY_MAX_WEBM_BYTES, maxWebmBytes);
			set(boardName, KEY_MAX_WEBM_DURATION, maxWebmDuration);
			set(boardName, KEY_MIN_IMAGE_WIDTH, minImageWidth);
			set(boardName, KEY_MIN_IMAGE_HEIGHT, minImageHeight);
			set(boardName, KEY_REPLY_RULES_READ, true);
			return new chan.content.model.Board(boardName, title, description);
		}
		return null;
	}

	public void updateReportingConfiguration(String boardName, List<ReportReason> reportReasons) {
		set(boardName, KEY_REPORT_REASONS, ReportReason.serialize(reportReasons));
	}
}

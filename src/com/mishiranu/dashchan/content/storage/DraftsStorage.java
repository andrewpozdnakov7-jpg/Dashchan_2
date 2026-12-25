package com.mishiranu.dashchan.content.storage;

import chan.content.model.NewsPostFields;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.Pair;
import chan.content.ChanConfiguration;
import chan.content.ChanPerformer;
import chan.text.JsonSerial;
import chan.text.ParseException;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.async.ReadCaptchaTask;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.util.CacheDirectory;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.Hasher;
import com.mishiranu.dashchan.util.LruCache;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

public class DraftsStorage extends StorageManager.Storage<Pair<List<DraftsStorage.PostDraft>,
		List<DraftsStorage.AttachmentDraft>>> {
	private static final int ATTACHMENT_HASH_LENGTH = 64;
	private static final String KEY_POST_DRAFTS = "postDrafts";
	private static final String KEY_FUTURE_ATTACHMENT_DRAFTS = "futureAttachmentDrafts";

	private static final DraftsStorage INSTANCE = new DraftsStorage();

	public static DraftsStorage getInstance() {
		return INSTANCE;
	}

	private final LruCache<String, PostDraft> postDrafts = new LruCache<>(5, (k, v) -> handleRemovePostDraft(v));

	private String captchaChanName;
	private CaptchaDraft captchaDraft;
	private final ArrayList<AttachmentDraft> futureAttachmentDrafts = new ArrayList<>();
	private final HashMap<String, Integer> retainedAttachmentDraftHashes = new HashMap<>();

	private DraftsStorage() {
		super("drafts", 2000, 10000);
		startRead();
		HashSet<String> hashes = collectAttachmentDraftHashes();
		for (File directory : getAttachmentDraftsDirectories()) {
			File[] files = directory != null ? directory.listFiles() : null;
			if (files != null && files.length > 0) {
				for (File file : files) {
					if (!hashes.contains(file.getName())) {
						file.delete();
					}
				}
			}
		}
	}

	@Override
	public Pair<List<PostDraft>, List<AttachmentDraft>> onClone() {
		return new Pair<>(new ArrayList<>(postDrafts.values()), new ArrayList<>(futureAttachmentDrafts));
	}

	@Override
	public void onRead(InputStream input) throws IOException {
		try {
			JsonSerial.Reader reader = JsonSerial.reader(input);
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case KEY_POST_DRAFTS: {
						reader.startArray();
						while (!reader.endStruct()) {
							PostDraft postDraft = PostDraft.deserialize(reader);
							if (postDraft != null) {
								postDrafts.put(makeKey(postDraft), postDraft);
							}
						}
						break;
					}
					case KEY_FUTURE_ATTACHMENT_DRAFTS: {
						reader.startArray();
						while (!reader.endStruct()) {
							AttachmentDraft attachmentDraft = AttachmentDraft.deserialize(reader);
							if (attachmentDraft != null) {
								futureAttachmentDrafts.add(attachmentDraft);
							}
						}
						break;
					}
					default: {
						reader.skip();
						break;
					}
				}
			}
		} catch (ParseException e) {
			throw new IOException(e);
		}
	}

	@Override
	public void onWrite(Pair<List<PostDraft>, List<AttachmentDraft>> pair, OutputStream output) throws IOException {
		JsonSerial.Writer writer = JsonSerial.writer(output);
		writer.startObject();
		if (pair.first.size() > 0) {
			writer.name(KEY_POST_DRAFTS);
			writer.startArray();
			for (PostDraft postDraft : pair.first) {
				postDraft.serialize(writer);
			}
			writer.endArray();
		}
		if (pair.second.size() > 0) {
			writer.name(KEY_FUTURE_ATTACHMENT_DRAFTS);
			writer.startArray();
			for (AttachmentDraft attachmentDraft : pair.second) {
				attachmentDraft.serialize(writer);
			}
			writer.endArray();
		}
		writer.endObject();
		writer.flush();
	}

	private static String makeKey(String chanName, String boardName, String threadNumber) {
		return chanName + "/" + boardName + "/" + threadNumber;
	}

	private static String makeKey(PostDraft postDraft) {
		return makeKey(postDraft.chanName, postDraft.boardName, postDraft.threadNumber);
	}

	public void store(PostDraft postDraft) {
		if (postDraft != null) {
			boolean serialize = true;
			if (postDraft.isEmpty()) {
				serialize = postDrafts.remove(makeKey(postDraft)) != null;
			} else {
				postDrafts.put(makeKey(postDraft), postDraft);
			}
			if (serialize) {
				serialize();
			}
		}
	}

	public PostDraft getPostDraft(String chanName, String boardName, String threadNumber) {
		return postDrafts.get(makeKey(chanName, boardName, threadNumber));
	}

	public void removePostDraft(String chanName, String boardName, String threadNumber) {
		PostDraft postDraft = postDrafts.remove(makeKey(chanName, boardName, threadNumber));
		if (postDraft != null) {
			serialize();
		}
	}

	public boolean removePostDraft(PostDraft expectedPostDraft) {
		String key = makeKey(expectedPostDraft);
		if (postDrafts.get(key) == expectedPostDraft) {
			postDrafts.remove(key);
			serialize();
			return true;
		}
		return false;
	}

	public void store(String chanName, CaptchaDraft captchaDraft) {
		this.captchaChanName = chanName;
		this.captchaDraft = captchaDraft;
	}

	public CaptchaDraft getCaptchaDraft(String chanName) {
		if (captchaDraft != null && captchaChanName.equals(chanName) && SystemClock.elapsedRealtime() -
				captchaDraft.loadTime <= 5 * 60 * 1000) {
			return captchaDraft;
		}
		return null;
	}

	public void removeCaptchaDraft() {
		captchaDraft = null;
		captchaChanName = null;
	}

	private static File[] getAttachmentDraftsDirectories() {
		MainApplication application = MainApplication.getInstance();
		return new File[] {CacheDirectory.child(application.getExternalCacheDir(), "attachments"),
				CacheDirectory.child(application.getCacheDir(), "attachments")};
	}

	private static void deleteAttachmentDraftFiles(String hash, File[] directories) {
		if (!isAttachmentDraftHash(hash)) return;
		for (File directory : directories) {
			if (directory != null) new File(directory, hash).delete();
		}
	}

	private static boolean isAttachmentDraftHash(String hash) {
		return hash != null && hash.length() == ATTACHMENT_HASH_LENGTH && hash.matches("[0-9a-f]{64}");
	}

	public File getAttachmentDraftFile(String hash) {
		if (!isAttachmentDraftHash(hash)) return null;
		for (File directory : getAttachmentDraftsDirectories()) {
			File file = CacheDirectory.child(directory, hash);
			if (file != null && file.isFile() && file.canRead()) return file;
		}
		return null;
	}

	public FileHolder getAttachmentDraftFileHolder(String hash) {
		File file = getAttachmentDraftFile(hash);
		return file != null && file.isFile() ? FileHolder.obtain(file) : null;
	}

	public String store(FileHolder fileHolder) {
		return storeAttachmentFile(fileHolder, true);
	}

	public String storeAttachmentFile(FileHolder fileHolder) {
		return storeAttachmentFile(fileHolder, false);
	}

	private String storeAttachmentFile(FileHolder fileHolder, boolean serializeNewFile) {
		for (File directory : getAttachmentDraftsDirectories()) {
			if (!CacheDirectory.prepare(directory)) continue;
			String hash = storeAttachmentFile(fileHolder::openInputStream, serializeNewFile, directory);
			if (hash != null) return hash;
		}
		android.util.Log.w("DraftsStorage", "attachment_cache_write_failed");
		return null;
	}

	@FunctionalInterface
	private interface AttachmentSource {
		InputStream open() throws IOException;
	}

	// Keep the transformed bytes under their own digest so pending media never points at the original.
	public String storePreparedAttachment(chan.content.ChanPerformer.SendPostData.Attachment attachment) {
		for (File directory : getAttachmentDraftsDirectories()) {
			if (!CacheDirectory.prepare(directory)) continue;
			String hash = storeAttachmentFile(attachment::openInputSteam, false, directory);
			if (hash != null) return hash;
		}
		return null;
	}

	private String storeAttachmentFile(AttachmentSource source, boolean serializeNewFile, File directory) {
		File tempFile;
		try {
			tempFile = File.createTempFile("attachment-", ".tmp", directory);
		} catch (IOException e) {
			return null;
		}
		try {
			String hash;
			try (InputStream input = source.open();
					FileOutputStream output = new FileOutputStream(tempFile)) {
				hash = StringUtils.formatHex(Hasher.getInstanceSha256().calculateAndCopy(input, output));
			}
			File file = new File(directory, hash);
			boolean newFile = !file.isFile() || !file.canRead();
			if (newFile && !tempFile.renameTo(file)) {
				if (!file.isFile() || !file.canRead()) {
					return null;
				}
				newFile = false;
			}
			if (serializeNewFile && newFile) {
				serialize();
			}
			return hash;
		} catch (IOException e) {
			return null;
		} finally {
			tempFile.delete();
		}
	}

	private HashSet<String> collectAttachmentDraftHashes() {
		HashSet<String> hashes = new HashSet<>(retainedAttachmentDraftHashes.keySet());
		SoyjakPendingMediaStorage.collectActiveHashes(hashes);
		for (PostDraft postDraft : postDrafts.values()) {
			if (postDraft.attachmentDrafts != null) {
				for (AttachmentDraft attachmentDraft : postDraft.attachmentDrafts) {
					attachmentDraft.collectHashes(hashes);
				}
			}
		}
		for (AttachmentDraft attachmentDraft : futureAttachmentDrafts) {
			attachmentDraft.collectHashes(hashes);
		}
		return hashes;
	}

	public void retainAttachmentDrafts(Collection<String> hashes) {
		for (String hash : hashes) {
			Integer count = retainedAttachmentDraftHashes.get(hash);
			retainedAttachmentDraftHashes.put(hash, count != null ? count + 1 : 1);
		}
	}

	public void releaseAttachmentDrafts(Collection<String> hashes) {
		for (String hash : hashes) {
			Integer count = retainedAttachmentDraftHashes.get(hash);
			if (count != null) {
				if (count > 1) {
					retainedAttachmentDraftHashes.put(hash, count - 1);
				} else {
					retainedAttachmentDraftHashes.remove(hash);
				}
			}
		}
		deleteUnreferencedAttachmentFiles(hashes);
	}

	void deleteUnreferencedAttachmentFiles(Collection<String> hashes) {
		File[] directories = getAttachmentDraftsDirectories();
		HashSet<String> referencedHashes = collectAttachmentDraftHashes();
		for (String hash : hashes) {
			if (!referencedHashes.contains(hash)) {
				deleteAttachmentDraftFiles(hash, directories);
			}
		}
	}

	public boolean storeFuture(FileHolder fileHolder) {
		AttachmentDraft attachmentDraft = prepareFutureAttachmentDraft(fileHolder);
		if (attachmentDraft == null) return false;
		storeFutureAttachmentDrafts(Collections.singletonList(attachmentDraft));
		return true;
	}

	public AttachmentDraft prepareFutureAttachmentDraft(FileHolder fileHolder) {
		String hash = storeAttachmentFile(fileHolder, false);
		return hash != null ? new AttachmentDraft(hash, fileHolder.getName(),
				null, false, false, false, false, null) : null;
	}

	public void storeFutureAttachmentDrafts(Collection<AttachmentDraft> attachmentDrafts) {
		if (!attachmentDrafts.isEmpty()) {
			futureAttachmentDrafts.addAll(attachmentDrafts);
			serialize();
		}
	}

	public void discardPreparedAttachmentDrafts(Collection<AttachmentDraft> attachmentDrafts) {
		handleRemoveAttachmentDrafts(new ArrayList<>(attachmentDrafts));
	}

	public ArrayList<AttachmentDraft> getFutureAttachmentDrafts() {
		return futureAttachmentDrafts;
	}

	public void consumeFutureAttachmentDrafts() {
		if (!futureAttachmentDrafts.isEmpty()) {
			ArrayList<AttachmentDraft> attachmentDrafts = new ArrayList<>(futureAttachmentDrafts.size());
			attachmentDrafts.addAll(futureAttachmentDrafts);
			futureAttachmentDrafts.clear();
			handleRemoveAttachmentDrafts(attachmentDrafts);
			serialize();
		}
	}

	private void handleRemovePostDraft(PostDraft postDraft) {
		if (postDraft.attachmentDrafts != null) {
			handleRemoveAttachmentDrafts(postDraft.attachmentDrafts);
		}
	}

	private void handleRemoveAttachmentDrafts(ArrayList<AttachmentDraft> attachmentDrafts) {
		HashSet<String> hashes = collectAttachmentDraftHashes();
		HashSet<String> removed = new HashSet<>();
		for (AttachmentDraft attachmentDraft : attachmentDrafts) {
			attachmentDraft.collectHashes(removed);
		}
		File[] directories = getAttachmentDraftsDirectories();
		for (String hash : removed) {
			if (!hashes.contains(hash)) {
				deleteAttachmentDraftFiles(hash, directories);
			}
		}
	}

	public static class PostDraft {
		private static final String KEY_CHAN_NAME = "chanName";
		private static final String KEY_BOARD_NAME = "boardName";
		private static final String KEY_THREAD_NUMBER = "threadNumber";

		private static final String KEY_NAME = "name";
		private static final String KEY_EMAIL = "email";
		private static final String KEY_PASSWORD = "password";
		private static final String KEY_SUBJECT = "subject";
		private static final String KEY_COMMENT = "comment";
		private static final String KEY_COMMENT_CARRIAGE = "commentCarriage";
		private static final String KEY_ATTACHMENT_DRAFTS = "attachmentDrafts";
		private static final String KEY_OPTION_SAGE = "optionSage";
		private static final String KEY_OPTION_SPOILER = "optionSpoiler";
		private static final String KEY_OPTION_ORIGINAL_POSTER = "optionOriginalPoster";
		private static final String KEY_USER_ICON = "userIcon";
		private static final String KEY_NEWS_LINK = "newsLink";
		private static final String KEY_NEWS_FULL_TEXT = "newsFullText";
		private static final String KEY_NEWS_CATEGORY = "newsCategory";
		private static final String KEY_NEWS_HIDDEN = "newsHidden";

		public final String chanName;
		public final String boardName;
		public final String threadNumber;

		public final String name;
		public final String email;
		public final String password;
		public final String subject;
		public final String comment;
		public final int commentCarriage;
		public final ArrayList<AttachmentDraft> attachmentDrafts;
		public final boolean optionSage;
		public final boolean optionSpoiler;
		public final boolean optionOriginalPoster;
		public final String userIcon;
		public final NewsPostFields newsFields;

		public PostDraft(String chanName, String boardName, String threadNumber,
				String name, String email, String password, String subject, String comment, int commentCarriage,
				ArrayList<AttachmentDraft> attachmentDrafts, boolean optionSage, boolean optionSpoiler,
				boolean optionOriginalPoster, String userIcon) {
			this(chanName, boardName, threadNumber, name, email, password, subject, comment, commentCarriage,
					attachmentDrafts, optionSage, optionSpoiler, optionOriginalPoster, userIcon,
					NewsPostFields.EMPTY);
		}

		public PostDraft(String chanName, String boardName, String threadNumber,
				String name, String email, String password, String subject, String comment, int commentCarriage,
				ArrayList<AttachmentDraft> attachmentDrafts, boolean optionSage, boolean optionSpoiler,
				boolean optionOriginalPoster, String userIcon, NewsPostFields newsFields) {
			this.chanName = chanName;
			this.boardName = boardName;
			this.threadNumber = threadNumber;
			this.name = name;
			this.email = email;
			this.password = password;
			this.optionSage = optionSage;
			this.optionOriginalPoster = optionOriginalPoster;
			this.userIcon = userIcon;
			this.newsFields = newsFields;
			this.subject = subject;
			this.comment = comment;
			this.commentCarriage = commentCarriage;
			this.attachmentDrafts = attachmentDrafts;
			this.optionSpoiler = optionSpoiler;
		}

		public PostDraft(String chanName, String boardName, String threadNumber,
				String name, String email, String password,
				boolean optionSage, boolean optionOriginalPoster, String userIcon) {
			this(chanName, boardName, threadNumber, name, email, password, null, null, 0,
					null, optionSage, false, optionOriginalPoster, userIcon);
		}

		public boolean isEmpty() {
			return StringUtils.isEmpty(name) && StringUtils.isEmpty(email) && StringUtils.isEmpty(password) &&
					StringUtils.isEmpty(subject) && StringUtils.isEmpty(comment) &&
					(attachmentDrafts == null || attachmentDrafts.isEmpty()) &&
					!optionSage && !optionSpoiler && !optionOriginalPoster && StringUtils.isEmpty(userIcon)
					&& newsFields.isEmpty();
		}

		public void serialize(JsonSerial.Writer writer) throws IOException {
			writer.startObject();
			if (!StringUtils.isEmpty(chanName)) {
				writer.name(KEY_CHAN_NAME);
				writer.value(chanName);
			}
			if (!StringUtils.isEmpty(boardName)) {
				writer.name(KEY_BOARD_NAME);
				writer.value(boardName);
			}
			if (!StringUtils.isEmpty(threadNumber)) {
				writer.name(KEY_THREAD_NUMBER);
				writer.value(threadNumber);
			}
			if (!StringUtils.isEmpty(name)) {
				writer.name(KEY_NAME);
				writer.value(name);
			}
			if (!StringUtils.isEmpty(email)) {
				writer.name(KEY_EMAIL);
				writer.value(email);
			}
			if (!StringUtils.isEmpty(password)) {
				writer.name(KEY_PASSWORD);
				writer.value(password);
			}
			if (!StringUtils.isEmpty(subject)) {
				writer.name(KEY_SUBJECT);
				writer.value(subject);
			}
			if (!StringUtils.isEmpty(comment)) {
				writer.name(KEY_COMMENT);
				writer.value(comment);
			}
			writer.name(KEY_COMMENT_CARRIAGE);
			writer.value(commentCarriage);
			if (attachmentDrafts != null && !attachmentDrafts.isEmpty()) {
				writer.name(KEY_ATTACHMENT_DRAFTS);
				writer.startArray();
				for (AttachmentDraft attachmentDraft : attachmentDrafts) {
					attachmentDraft.serialize(writer);
				}
				writer.endArray();
			}
			writer.name(KEY_OPTION_SAGE);
			writer.value(optionSage);
			writer.name(KEY_OPTION_SPOILER);
			writer.value(optionSpoiler);
			writer.name(KEY_OPTION_ORIGINAL_POSTER);
			writer.value(optionOriginalPoster);
			if (!StringUtils.isEmpty(userIcon)) {
				writer.name(KEY_USER_ICON);
				writer.value(userIcon);
			}
			if (!StringUtils.isEmpty(newsFields.link())) {
				writer.name(KEY_NEWS_LINK);
				writer.value(newsFields.link());
			}
			if (!StringUtils.isEmpty(newsFields.fullText())) {
				writer.name(KEY_NEWS_FULL_TEXT);
				writer.value(newsFields.fullText());
			}
			if (!StringUtils.isEmpty(newsFields.category())) {
				writer.name(KEY_NEWS_CATEGORY);
				writer.value(newsFields.category());
			}
			if (newsFields.hidden()) {
				writer.name(KEY_NEWS_HIDDEN);
				writer.value(true);
			}
			writer.endObject();
		}

		public static PostDraft deserialize(JsonSerial.Reader reader) throws IOException, ParseException {
			String chanName = null;
			String newsLink = null, newsFullText = null, newsCategory = null;
			boolean newsHidden = false;
			String boardName = null;
			String threadNumber = null;
			String name = null;
			String email = null;
			String password = null;
			String subject = null;
			String comment = null;
			int commentCarriage = 0;
			ArrayList<AttachmentDraft> attachmentDrafts = null;
			boolean optionSage = false;
			boolean optionSpoiler = false;
			boolean optionOriginalPoster = false;
			String userIcon = null;
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case KEY_CHAN_NAME: {
						chanName = reader.nextString();
						break;
					}
					case KEY_BOARD_NAME: {
						boardName = reader.nextString();
						break;
					}
					case KEY_THREAD_NUMBER: {
						threadNumber = reader.nextString();
						break;
					}
					case KEY_NAME: {
						name = reader.nextString();
						break;
					}
					case KEY_EMAIL: {
						email = reader.nextString();
						break;
					}
					case KEY_PASSWORD: {
						password = reader.nextString();
						break;
					}
					case KEY_SUBJECT: {
						subject = reader.nextString();
						break;
					}
					case KEY_COMMENT: {
						comment = reader.nextString();
						break;
					}
					case KEY_COMMENT_CARRIAGE: {
						commentCarriage = reader.nextInt();
						break;
					}
					case KEY_ATTACHMENT_DRAFTS: {
						reader.startArray();
						while (!reader.endStruct()) {
							AttachmentDraft attachmentDraft = AttachmentDraft.deserialize(reader);
							if (attachmentDraft != null) {
								if (attachmentDrafts == null) {
									attachmentDrafts = new ArrayList<>();
								}
								attachmentDrafts.add(attachmentDraft);
							}
						}
						break;
					}
					case KEY_OPTION_SAGE: {
						optionSage = reader.nextBoolean();
						break;
					}
					case KEY_OPTION_SPOILER: {
						optionSpoiler = reader.nextBoolean();
						break;
					}
					case KEY_OPTION_ORIGINAL_POSTER: {
						optionOriginalPoster = reader.nextBoolean();
						break;
					}
					case KEY_USER_ICON: {
						userIcon = reader.nextString();
						break;
					}
					case KEY_NEWS_LINK: newsLink = reader.nextString(); break;
					case KEY_NEWS_FULL_TEXT: newsFullText = reader.nextString(); break;
					case KEY_NEWS_CATEGORY: newsCategory = reader.nextString(); break;
					case KEY_NEWS_HIDDEN: newsHidden = reader.nextBoolean(); break;
					default: {
						reader.skip();
						break;
					}
				}
			}
			return new PostDraft(chanName, boardName, threadNumber, name, email, password, subject, comment,
					commentCarriage, attachmentDrafts, optionSage, optionSpoiler, optionOriginalPoster, userIcon,
					new NewsPostFields(newsLink, newsFullText, newsCategory, newsHidden));
		}
	}

	public static class CaptchaDraft implements Parcelable {
		public final String captchaType;
		public final ReadCaptchaTask.CaptchaState captchaState;
		public final ChanPerformer.CaptchaData captchaData;
		public final String loadedCaptchaType;
		public final ChanConfiguration.Captcha.Input loadedInput;
		public final ChanConfiguration.Captcha.Validity loadedValidity;
		public final String text;
		public final Bitmap image;
		public final boolean large;
		public final boolean blackAndWhite;
		public final long loadTime;

		public final String boardName;
		public final String threadNumber;

		public CaptchaDraft(String captchaType, ReadCaptchaTask.CaptchaState captchaState,
				ChanPerformer.CaptchaData captchaData, String loadedCaptchaType,
				ChanConfiguration.Captcha.Input loadedInput, ChanConfiguration.Captcha.Validity loadedValidity,
				String text, Bitmap image, boolean large, boolean blackAndWhite, long loadTime,
				String boardName, String threadNumber) {
			this.captchaType = captchaType;
			this.captchaState = captchaState;
			this.captchaData = captchaData;
			this.loadedCaptchaType = loadedCaptchaType;
			this.loadedInput = loadedInput;
			this.loadedValidity = loadedValidity;
			this.text = text;
			this.image = image;
			this.large = large;
			this.blackAndWhite = blackAndWhite;
			this.loadTime = loadTime;
			this.boardName = boardName;
			this.threadNumber = threadNumber;
		}

		@Override
		public int describeContents() {
			return 0;
		}

		@Override
		public void writeToParcel(Parcel dest, int flags) {
			dest.writeString(captchaType);
			dest.writeString(captchaState != null ? captchaState.name() : null);
			dest.writeByte((byte) (captchaData != null ? 1 : 0));
			if (captchaData != null) {
				captchaData.writeToParcel(dest, flags);
			}
			dest.writeString(loadedCaptchaType);
			dest.writeString(loadedInput != null ? loadedInput.name() : null);
			dest.writeString(loadedValidity != null ? loadedValidity.name() : null);
			dest.writeString(text);
			byte[] imageBytes = null;
			if (image != null && !image.isRecycled()) {
				// Avoid direct writing Bitmaps to Parcel to allow Parcel.marshall
				ByteArrayOutputStream output = new ByteArrayOutputStream();
				image.compress(Bitmap.CompressFormat.PNG, 100, output);
				imageBytes = output.size() > 1000000 ? null : output.toByteArray();
			}
			dest.writeByteArray(imageBytes);
			dest.writeInt(large ? 1 : 0);
			dest.writeInt(blackAndWhite ? 1 : 0);
			dest.writeLong(loadTime);
			dest.writeString(boardName);
			dest.writeString(threadNumber);
		}

		public static final Creator<CaptchaDraft> CREATOR = new Creator<CaptchaDraft>() {
			@Override
			public CaptchaDraft createFromParcel(Parcel source) {
				String captchaType = source.readString();
				String captchaStateString = source.readString();
				ReadCaptchaTask.CaptchaState captchaState = ReadCaptchaTask.CaptchaState.fromSaved(captchaStateString);
				ChanPerformer.CaptchaData captchaData = source.readByte() != 0
						? ChanPerformer.CaptchaData.CREATOR.createFromParcel(source) : null;
				String loadedCaptchaType = source.readString();
				String loadedInputString = source.readString();
				ChanConfiguration.Captcha.Input loadedInput = loadedInputString != null
						? ChanConfiguration.Captcha.Input.valueOf(loadedInputString) : null;
				String loadedValidityString = source.readString();
				ChanConfiguration.Captcha.Validity loadedValidity = loadedValidityString != null
						? ChanConfiguration.Captcha.Validity.valueOf(loadedValidityString) : null;
				String text = source.readString();
				byte[] imageBytes = source.createByteArray();
				Bitmap image = imageBytes != null ? BitmapFactory
						.decodeByteArray(imageBytes, 0, imageBytes.length) : null;
				boolean large = source.readInt() != 0;
				boolean blackAndWhite = source.readInt() != 0;
				long loadTime = source.readLong();
				String boardName = source.readString();
				String threadNumber = source.readString();
				return new CaptchaDraft(captchaType, captchaState, captchaData, loadedCaptchaType, loadedInput,
						loadedValidity, text, image, large, blackAndWhite, loadTime, boardName, threadNumber);
			}

			@Override
			public CaptchaDraft[] newArray(int size) {
				return new CaptchaDraft[size];
			}
		};
	}

	public static class AttachmentDraft {
		private static final String KEY_HIDDEN_THREAD = "hiddenThread";
		private static final String KEY_HASH = "hash";
		private static final String KEY_NAME = "name";
		private static final String KEY_RATING = "rating";
		private static final String KEY_OPTION_UNIQUE_HASH = "optionUniqueHash";
		private static final String KEY_OPTION_REMOVE_METADATA = "optionRemoveMetadata";
		private static final String KEY_OPTION_REMOVE_FILE_NAME = "optionRemoveFileName";
		private static final String KEY_OPTION_SPOILER = "optionSpoiler";
		private static final String KEY_REENCODING = "reencoding";
		private static final String KEY_FORCE_VIDEO_CONVERSION = "forceVideoConversion";
		private static final String KEY_VIDEO_INPUT = "videoSourceMime", KEY_VIDEO_OUTPUT = "videoOutputFormat";
		private static final String KEY_CONVERSION = "videoConversion";
		private static final String KEY_PHOTO = "photoOptionsV1", KEY_ID = "attachmentId", KEY_EDITOR_REQUEST = "photoEditorRequest";

		private static final String KEY_REENCODING_FORMAT = "format";
		private static final String KEY_REENCODING_QUALITY = "quality";
		private static final String KEY_REENCODING_REDUCE = "reduce";

		public final String hash;
		public final String name;
		public final String rating;
		public final boolean optionUniqueHash;
		public final boolean optionRemoveMetadata;
		public final boolean optionRemoveFileName;
		public final boolean optionSpoiler;
		public final GraphicsUtils.Reencoding reencoding;
		public final boolean forceVideoConversion;
		public final String videoSourceMime, videoOutputFormat;
		public final AttachmentConversion conversion;
		public final com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions photoOptions;
		public final String attachmentId, photoEditorRequest;
		public final boolean hiddenThread;

		public AttachmentDraft(String hash, String name, String rating, boolean optionUniqueHash,
				boolean optionRemoveMetadata, boolean optionRemoveFileName, boolean optionSpoiler,
				GraphicsUtils.Reencoding reencoding) {
			this(hash, name, rating, optionUniqueHash, optionRemoveMetadata, optionRemoveFileName,
					optionSpoiler, reencoding, false, null);
		}
		public AttachmentDraft(String hash, String name, String rating, boolean optionUniqueHash,
				boolean optionRemoveMetadata, boolean optionRemoveFileName, boolean optionSpoiler,
				GraphicsUtils.Reencoding reencoding, boolean forceVideoConversion, AttachmentConversion conversion) {
            this(hash,name,rating,optionUniqueHash,optionRemoveMetadata,optionRemoveFileName,optionSpoiler,
                    reencoding,forceVideoConversion,conversion,null,null,null);
        }
        public AttachmentDraft(String hash, String name, String rating, boolean optionUniqueHash,
                boolean optionRemoveMetadata, boolean optionRemoveFileName, boolean optionSpoiler,
                GraphicsUtils.Reencoding reencoding, boolean forceVideoConversion, AttachmentConversion conversion,
                com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions photoOptions, String attachmentId, String photoEditorRequest) {
			this(hash, name, rating, optionUniqueHash, optionRemoveMetadata, optionRemoveFileName, optionSpoiler,
					reencoding, forceVideoConversion, conversion, photoOptions, attachmentId, photoEditorRequest, null, null);
		}

		public AttachmentDraft(String hash, String name, String rating, boolean optionUniqueHash,
				boolean optionRemoveMetadata, boolean optionRemoveFileName, boolean optionSpoiler,
				GraphicsUtils.Reencoding reencoding, boolean forceVideoConversion, AttachmentConversion conversion,
				com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions photoOptions, String attachmentId,
				String photoEditorRequest, String videoSourceMime, String videoOutputFormat) {
			this(hash, name, rating, optionUniqueHash, optionRemoveMetadata, optionRemoveFileName, optionSpoiler,
					reencoding, forceVideoConversion, conversion, photoOptions, attachmentId, photoEditorRequest,
					videoSourceMime, videoOutputFormat, false);
		}

		public AttachmentDraft(String hash, String name, String rating, boolean optionUniqueHash,
				boolean optionRemoveMetadata, boolean optionRemoveFileName, boolean optionSpoiler,
				GraphicsUtils.Reencoding reencoding, boolean forceVideoConversion, AttachmentConversion conversion,
				com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions photoOptions, String attachmentId,
				String photoEditorRequest, String videoSourceMime, String videoOutputFormat, boolean hiddenThread) {
			this.hash = hash;
			this.hiddenThread = hiddenThread;
			this.name = name;
			this.rating = rating;
			this.optionUniqueHash = optionUniqueHash;
			this.optionRemoveMetadata = optionRemoveMetadata;
			this.optionRemoveFileName = optionRemoveFileName;
			this.optionSpoiler = optionSpoiler;
			this.photoOptions = photoOptions != null ? photoOptions.withFlags(optionUniqueHash,optionRemoveMetadata,optionRemoveFileName,optionSpoiler) : null;
            this.reencoding = this.photoOptions != null ? this.photoOptions.pending(hash) : reencoding;
            this.attachmentId = attachmentId != null && attachmentId.matches("[a-f0-9-]{36}") ? attachmentId : java.util.UUID.randomUUID().toString();
            this.photoEditorRequest = photoEditorRequest != null && photoEditorRequest.matches("[a-f0-9-]{36}") ? photoEditorRequest : null;
			this.forceVideoConversion = forceVideoConversion;
			this.videoSourceMime = videoSourceMime != null && videoSourceMime.startsWith("video/") ? videoSourceMime : null;
			this.videoOutputFormat = "mp4".equals(videoOutputFormat) || "webm".equals(videoOutputFormat)
					? videoOutputFormat : null;
			this.conversion = conversion != null && conversion.isValid() ? conversion : null;
		}
		public void collectHashes(Collection<String> hashes) {
			hashes.add(hash);
			if (conversion != null) conversion.collectHash(hashes);
		}

		public void serialize(JsonSerial.Writer writer) throws IOException {
			writer.startObject();
			if (!StringUtils.isEmpty(hash)) {
				writer.name(KEY_HASH);
				writer.value(hash);
			}
			if (!StringUtils.isEmpty(name)) {
				writer.name(KEY_NAME);
				writer.value(name);
			}
			if (!StringUtils.isEmpty(rating)) {
				writer.name(KEY_RATING);
				writer.value(rating);
			}
			writer.name(KEY_ID); writer.value(attachmentId);
			if (hiddenThread) { writer.name(KEY_HIDDEN_THREAD); writer.value(true); }
            if (photoEditorRequest != null) { writer.name(KEY_EDITOR_REQUEST); writer.value(photoEditorRequest); }
            if (photoOptions != null) {
                writer.name(KEY_PHOTO);
                try { writer.value(photoOptions.toJson().toString()); }
                catch (org.json.JSONException e) { throw new IOException(e); }
            }
            writer.name(KEY_OPTION_UNIQUE_HASH);
			writer.value(optionUniqueHash);
			writer.name(KEY_OPTION_REMOVE_METADATA);
			writer.value(optionRemoveMetadata);
			writer.name(KEY_OPTION_REMOVE_FILE_NAME);
			writer.value(optionRemoveFileName);
			writer.name(KEY_OPTION_SPOILER);
			writer.value(optionSpoiler);
			if (forceVideoConversion) {
				writer.name(KEY_FORCE_VIDEO_CONVERSION); writer.value(true);
			}
			if (videoSourceMime != null) { writer.name(KEY_VIDEO_INPUT); writer.value(videoSourceMime); }
			if (videoOutputFormat != null) { writer.name(KEY_VIDEO_OUTPUT); writer.value(videoOutputFormat); }
			if (conversion != null) {
				writer.name(KEY_CONVERSION); conversion.serialize(writer);
			}
			if (reencoding != null) {
				writer.name(KEY_REENCODING);
				writer.startObject();
				if (!StringUtils.isEmpty(reencoding.format)) {
					writer.name(KEY_REENCODING_FORMAT);
					writer.value(reencoding.format);
				}
				writer.name(KEY_REENCODING_QUALITY);
				writer.value(reencoding.quality);
				writer.name(KEY_REENCODING_REDUCE);
				writer.value(reencoding.reduce);
                if (reencoding.width > 0) {
                    writer.name("width"); writer.value(reencoding.width);
                    writer.name("height"); writer.value(reencoding.height);
                }
				writer.endObject();
			}
			writer.endObject();
		}

		public static AttachmentDraft deserialize(JsonSerial.Reader reader) throws IOException, ParseException {
			String hash = null;
			String name = null;
			String rating = null;
			boolean optionUniqueHash = false;
			boolean hiddenThread = false;
			boolean optionRemoveMetadata = false;
			boolean optionRemoveFileName = false;
			boolean optionSpoiler = false;
			GraphicsUtils.Reencoding reencoding = null;
			boolean forceVideoConversion = false;
			String videoSourceMime = null, videoOutputFormat = null;
			AttachmentConversion conversion = null;
            com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions photoOptions = null;
            String attachmentId = null, photoEditorRequest = null;
            reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case KEY_HASH: {
						hash = reader.nextString();
						break;
					}
					case KEY_NAME: {
						name = reader.nextString();
						break;
					}
					case KEY_RATING: {
						rating = reader.nextString();
						break;
					}
					case KEY_HIDDEN_THREAD: {
						hiddenThread = reader.nextBoolean();
						break;
					}
					case KEY_OPTION_UNIQUE_HASH: {
						optionUniqueHash = reader.nextBoolean();
						break;
					}
					case KEY_OPTION_REMOVE_METADATA: {
						optionRemoveMetadata = reader.nextBoolean();
						break;
					}
					case KEY_OPTION_REMOVE_FILE_NAME: {
						optionRemoveFileName = reader.nextBoolean();
						break;
					}
					case KEY_OPTION_SPOILER: {
						optionSpoiler = reader.nextBoolean();
						break;
					}
					case KEY_PHOTO: { photoOptions = com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions.parse(reader.nextString()); break; }
                    case KEY_ID: { attachmentId = reader.nextString(); break; }
                    case KEY_EDITOR_REQUEST: { photoEditorRequest = reader.nextString(); break; }
                    case KEY_FORCE_VIDEO_CONVERSION: {
						forceVideoConversion = reader.nextBoolean(); break;
					}
					case KEY_CONVERSION: {
						conversion = AttachmentConversion.deserialize(reader); break;
					}
					case KEY_VIDEO_INPUT: { videoSourceMime = reader.nextString(); break; }
					case KEY_VIDEO_OUTPUT: { videoOutputFormat = reader.nextString(); break; }
					case KEY_REENCODING: {
						String format = null;
						int quality = 0;
						int reduce = 0, width = 0, height = 0;
						reader.startObject();
						while (!reader.endStruct()) {
							switch (reader.nextName()) {
								case "width": { width = reader.nextInt(); break; }
                                case "height": { height = reader.nextInt(); break; }
                                case KEY_REENCODING_FORMAT: {
									format = reader.nextString();
									break;
								}
								case KEY_REENCODING_QUALITY: {
									quality = reader.nextInt();
									break;
								}
								case KEY_REENCODING_REDUCE: {
									reduce = reader.nextInt();
									break;
								}
								default: {
									reader.skip();
									break;
								}
							}
						}
						reencoding = new GraphicsUtils.Reencoding(format, quality, reduce, width, height);
						break;
					}
					default: {
						reader.skip();
						break;
					}
				}
			}
			if (!isAttachmentDraftHash(hash)) {
				return null;
			}
			return new AttachmentDraft(hash, name, rating, optionUniqueHash, optionRemoveMetadata,
					optionRemoveFileName, optionSpoiler, reencoding, forceVideoConversion, conversion, photoOptions,
					attachmentId, photoEditorRequest, videoSourceMime, videoOutputFormat, hiddenThread);
		}
	}
}

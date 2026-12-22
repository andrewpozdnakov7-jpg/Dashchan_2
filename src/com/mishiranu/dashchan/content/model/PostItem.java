package com.mishiranu.dashchan.content.model;

import android.content.res.Resources;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import androidx.annotation.NonNull;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanMarkup;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.onechan.OnechanChanConfiguration;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.storage.AutohideStorage.HideMode;
import com.mishiranu.dashchan.graphics.ColorScheme;
import com.mishiranu.dashchan.text.HtmlParser;
import com.mishiranu.dashchan.text.style.CutSpan;
import com.mishiranu.dashchan.text.style.LinkSpan;
import com.mishiranu.dashchan.text.style.LinkSuffixSpan;
import com.mishiranu.dashchan.text.style.MediumSpan;
import com.mishiranu.dashchan.text.style.NameColorSpan;
import com.mishiranu.dashchan.text.style.SpoilerSpan;
import com.mishiranu.dashchan.util.PostDateFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

public class PostItem implements AttachmentItem.Master, ChanMarkup.MarkupExtra, Comparable<PostItem>,
		Preferences.CatalogSort.Comparable {
	public enum HideState {
		UNDEFINED(false),
		HIDDEN(true),
		SHOWN(false);

		public final boolean hidden;

		HideState(boolean hidden) {
			this.hidden = hidden;
		}

		public static class Map<T> {
			private final HashMap<T, Boolean> map = new HashMap<>();

			public HideState get(T key) {
				Boolean hidden = map.get(key);
				return hidden == null ? UNDEFINED : hidden ? HIDDEN : SHOWN;
			}

			public void set(T key, HideState hideState) {
				switch (hideState) {
					case HIDDEN: {
						map.put(key, true);
						break;
					}
					case SHOWN: {
						map.put(key, false);
						break;
					}
					default: {
						map.remove(key);
						break;
					}
				}
			}

			public void addAll(Map<T> map) {
				this.map.putAll(map.map);
			}

			public void clear() {
				map.clear();
			}

			public int size() {
				return map.size();
			}
		}
	}

	private final Post post;
	private String e444Data;
	public String getE444Data() { return e444Data != null ? e444Data : post.e444Data; }
	public void setE444Data(String data) { e444Data = data; }
	private final ThreadData threadData;
	private final String chanName;
	private final String boardName;
	private final String threadNumber;
	private final PostNumber originalPostNumber;
	private final List<AttachmentItem> attachmentItems;

	public static final int ORDINAL_INDEX_NONE = -1;
	public static final int ORDINAL_INDEX_DELETED = -2;

	private int ordinalIndex = ORDINAL_INDEX_NONE;

	private String subject;
	private CharSequence comment;
	private CharSequence fullName;
	private ColorScheme.Span[] commentSpans;
	private ColorScheme.Span[] fullNameSpans;
	private LinkSpan[] linkSpans;
	private LinkSuffixSpan[] linkSuffixSpans;
	private String translatedCommentKey;
	private String translatedSubject;
	private CharSequence translatedComment;
	private ColorScheme.Span[] translatedCommentSpans;
	private LinkSpan[] translatedLinkSpans;
	private LinkSuffixSpan[] translatedLinkSuffixSpans;
	private PostDateFormatter.Holder dateTimeHolder;
	private boolean useDefaultName;

	private final Set<PostNumber> referencesTo;
	private Set<PostNumber> referencesFrom;

	private HideState hideState = HideState.UNDEFINED;
	private String hideReason;
	private HideMode hideMode = HideMode.INHERIT;
	private long autohideRevision = -1;
	private int localLikeOffset;
	private int localDislikeOffset;
	private int submittedVote;

	private static class ThreadData {
		public static class Base {
			public final int postsCount;
			public final int filesCount;
			public final int postsWithFilesCount;
			public final List<Post> posts;

			public Base(int postsCount, int filesCount, int postsWithFilesCount, List<Post> posts) {
				this.postsCount = postsCount;
				this.filesCount = filesCount;
				this.postsWithFilesCount = postsWithFilesCount;
				this.posts = posts;
			}
		}

		public final Base base;
		public final CharSequence commentShort;
		public final ColorScheme.Span[] commentShortSpans;
		public final GalleryItem.Set gallerySet;
		private List<PostItem> postItems;

		public ThreadData(Base base, CharSequence commentShort, ColorScheme.Span[] commentShortSpans,
				GalleryItem.Set gallerySet) {
			this.base = base;
			this.commentShort = commentShort;
			this.commentShortSpans = commentShortSpans;
			this.gallerySet = gallerySet;
		}
	}

	public static PostItem createPost(Post post, Chan chan,
			String boardName, String threadNumber, PostNumber originalPostNumber) {
		return new PostItem(post, null, chan, boardName, threadNumber, originalPostNumber);
	}

	public static PostItem createThread(List<Post> posts, int postsCount, int filesCount, int postsWithFilesCount,
			Chan chan, String boardName, String threadNumber) {
		Post post = posts.get(0);
		ThreadData.Base threadData = new ThreadData.Base(postsCount, filesCount, postsWithFilesCount, posts);
		return new PostItem(post, threadData, chan, boardName, threadNumber, post.number);
	}

	private PostItem(Post post, ThreadData.Base threadDataBase, Chan chan,
			String boardName, String threadNumber, PostNumber originalPostNumber) {
		this.post = post;
		this.chanName = chan.name;
		this.boardName = boardName;
		this.threadNumber = threadNumber;
		this.originalPostNumber = originalPostNumber;
		submittedVote = post.vote != null ? post.vote.userVote : 0;
		attachmentItems = AttachmentItem.obtain(this, post, chan.locator);
		if (threadDataBase != null) {
			CharSequence commentShort = obtainThreadComment(post.comment, chan.markup, this);
			ColorScheme.Span[] commentShortSpans = ColorScheme.getSpans(commentShort);
			GalleryItem.Set gallerySet = null;
			if (attachmentItems != null) {
				gallerySet = new GalleryItem.Set(false);
				gallerySet.setThreadTitle(getSubjectOrComment());
				gallerySet.put(post.number, attachmentItems);
			}
			threadData = new ThreadData(threadDataBase, commentShort, commentShortSpans, gallerySet);
			referencesTo = Collections.emptySet();
		} else {
			threadData = null;
			Set<PostNumber> referencesTo = collectReferences(null, post.comment);
			this.referencesTo = referencesTo != null ? referencesTo : Collections.emptySet();
		}
	}

	public Post getPost() {
		return post;
	}

	public boolean isShowVotes() {
		return post.vote != null;
	}

	public int getLikes() {
		return post.vote != null ? post.vote.likes + localLikeOffset : 0;
	}

	public int getDislikes() {
		return post.vote != null ? post.vote.dislikes + localDislikeOffset : 0;
	}

	public boolean hasSubmittedVote() {
		return getSubmittedVote() != 0;
	}

	public boolean isSubmittedVoteLike() {
		return getSubmittedVote() > 0;
	}

	public int getSubmittedVote() {
		if (submittedVote == 0 && post.vote != null && isOriginalPost()
				&& Chan.get(chanName).configuration instanceof OnechanChanConfiguration onechan) {
			// A reloaded score already includes accepted votes; share only the button state.
			return onechan.getConfirmedVote(threadNumber);
		}
		return submittedVote;
	}

	public void applyVote(boolean like) {
		applyVote(like ? 1 : -1, false);
	}

	public void applyVote(int vote, boolean singleScore) {
		vote = Math.max(-1, Math.min(1, vote));
		if (vote == submittedVote) return;
		if (singleScore) {
			int rating = getLikes() - getDislikes() + vote - submittedVote;
			localLikeOffset = Math.max(rating, 0) - (post.vote != null ? post.vote.likes : 0);
			localDislikeOffset = Math.max(-rating, 0) - (post.vote != null ? post.vote.dislikes : 0);
		} else {
			if (submittedVote > 0) localLikeOffset--;
			else if (submittedVote < 0) localDislikeOffset--;
			if (vote > 0) localLikeOffset++;
			else if (vote < 0) localDislikeOffset++;
		}
		submittedVote = vote;
	}

	public static Set<PostNumber> collectReferences(Set<PostNumber> references, String comment) {
		if (!StringUtils.isEmpty(comment)) {
			// Fast find all <a.+?>(?:>>|&gt;&gt;)(\d+)(?:\.(\d+))?</a>
			int index1 = -1;
			while (true) {
				index1 = StringUtils.nearestIndexOf(comment, index1, "<a ", "<a\n", "<a\r");
				if (index1 == -1) {
					break;
				}
				index1 = comment.indexOf(">", index1);
				if (index1 == -1) {
					break;
				}
				int index2 = comment.indexOf("</a>", index1);
				if (index2 > index1++) {
					int start = -1;
					int length = index2 - index1;
					if (length > 2 && comment.startsWith(">>", index1)) {
						start = 2;
					} else if (length > 8 && comment.startsWith("&gt;&gt;", index1)) {
						start = 8;
					}
					if (start >= 0) {
						boolean number = true;
						int dotIndex = -1;
						for (int i = start; i < length; i++) {
							char c = comment.charAt(index1 + i);
							if (c == '.') {
								if (dotIndex < 0) {
									dotIndex = i;
								} else {
									number = false;
									break;
								}
							} else if (c < '0' || c > '9') {
								number = false;
								break;
							}
						}
						if (!number || dotIndex >= 0 && dotIndex <= start || dotIndex >= length - 1) {
							continue;
						}
						if (references == null) {
							references = new TreeSet<>();
						}
						int major = Integer.parseInt(comment.substring(index1 + start,
								index1 + (dotIndex >= 0 ? dotIndex : length)));
						int minor = dotIndex >= 0 ? Integer.parseInt(comment.substring(index1 + dotIndex + 1,
								index1 + length)) : 0;
						references.add(new PostNumber(major, minor));
					}
				} else {
					break;
				}
			}
		}
		return references;
	}

	public void setOrdinalIndex(int ordinalIndex) {
		this.ordinalIndex = ordinalIndex;
	}

	public int getOrdinalIndex() {
		return ordinalIndex;
	}

	public String getOrdinalIndexString() {
		if (ordinalIndex >= 0) {
			return Integer.toString(ordinalIndex + 1);
		}
		if (ordinalIndex == ORDINAL_INDEX_DELETED) {
			return "X";
		}
		return null;
	}

	@Override
	public String getBoardName() {
		return boardName;
	}

	public String getChanName() {
		return chanName;
	}

	@Override
	public String getThreadNumber() {
		return threadNumber;
	}

	@Override
	public PostNumber getPostNumber() {
		return post.number;
	}

	public PostNumber getOriginalPostNumber() {
		return originalPostNumber;
	}

	public boolean isOriginalPost() {
		return originalPostNumber.equals(post.number);
	}

	@Override
	public int compareTo(PostItem another) {
		return post.compareTo(another.getPost());
	}

	// Returns whether name is default. Call this method only after getFullName.
	public boolean isUseDefaultName() {
		return useDefaultName;
	}

	private CharSequence makeFullName(ChanConfiguration configuration) {
		String name = post.name;
		String identifier = post.identifier;
		String tripcode = post.tripcode;
		String capcode = post.capcode;
		String defaultName = configuration.getDefaultName(boardName);
		if (StringUtils.isEmptyOrWhitespace(defaultName)) {
			defaultName = "Anonymous";
		}
		if (StringUtils.isEmptyOrWhitespace(name)) {
			name = defaultName;
		} else {
			name = name.trim();
		}
		boolean useDefaultName = post.isDefaultName() || name.equals(defaultName);
		boolean hasIdentifier = !StringUtils.isEmptyOrWhitespace(identifier);
		boolean hasTripcode = !StringUtils.isEmptyOrWhitespace(tripcode);
		boolean hasCapcode = !StringUtils.isEmptyOrWhitespace(capcode);
		CharSequence fullName;
		if (hasIdentifier || hasTripcode || hasCapcode) {
			SpannableStringBuilder spannable = new SpannableStringBuilder();
			if (!useDefaultName) {
				spannable.append(name);
			}
			if (hasIdentifier) {
				if (spannable.length() > 0) {
					spannable.append(' ');
				}
				StringUtils.appendSpan(spannable, identifier, new NameColorSpan(NameColorSpan.TYPE_TRIPCODE));
			}
			if (hasTripcode) {
				if (spannable.length() > 0) {
					spannable.append(' ');
				}
				StringUtils.appendSpan(spannable, tripcode, new NameColorSpan(NameColorSpan.TYPE_TRIPCODE));
			}
			if (hasCapcode) {
				if (spannable.length() > 0) {
					spannable.append(' ');
				}
				StringUtils.appendSpan(spannable, "## " + capcode, new NameColorSpan(NameColorSpan.TYPE_CAPCODE));
			}
			fullName = spannable;
			useDefaultName = false;
		} else {
			fullName = name;
		}
		this.useDefaultName = useDefaultName;
		return fullName;
	}

	@NonNull
	public CharSequence getFullName(Chan chan) {
		if (fullName == null) {
			CharSequence fullName = makeFullName(chan.configuration);
			if (StringUtils.isEmpty(fullName)) {
				fullName = "";
			}
			fullNameSpans = ColorScheme.getSpans(fullName);
			this.fullName = fullName;
		}
		return fullName;
	}

	public ColorScheme.Span[] getFullNameSpans() {
		return fullNameSpans;
	}

	public String getEmail() {
		return post.email;
	}

	public boolean isSage() {
		return post.isSage() && !isOriginalPost();
	}

	public boolean isSticky() {
		return post.isSticky() && isOriginalPost();
	}

	public boolean isClosed() {
		return (post.isClosed() || post.isArchived()) && isOriginalPost();
	}

	public boolean isCyclical() {
		return post.isCyclical() && isOriginalPost();
	}

	public boolean isOriginalPoster() {
		return post.isOriginalPoster() || isOriginalPost();
	}

	public boolean isPosterWarned() {
		return post.isPosterWarned();
	}

	public boolean isPosterBanned() {
		return post.isPosterBanned();
	}

	public boolean isAIGenerated() {
		return post.isAIGenerated();
	}

	public boolean isAiGenerated() {
		return isAIGenerated();
	}

	public enum BumpLimitState {NOT_REACHED, REACHED, NEED_COUNT}

	public BumpLimitState getBumpLimitReachedState(Chan chan, int postsCount) {
		if (!isOriginalPost() || isSticky() || isCyclical()) {
			return BumpLimitState.NOT_REACHED;
		}
		if (post.isBumpLimitReached()) {
			return BumpLimitState.REACHED;
		}
		if (threadData != null) {
			postsCount = threadData.base.postsCount;
		}
		if (postsCount > 0) {
			int bumpLimit = chan.configuration.getBumpLimitWithMode(getBoardName());
			if (bumpLimit != ChanConfiguration.BUMP_LIMIT_INVALID) {
				return postsCount >= bumpLimit ? BumpLimitState.REACHED : BumpLimitState.NOT_REACHED;
			}
		}
		return threadData != null ? BumpLimitState.NOT_REACHED : BumpLimitState.NEED_COUNT;
	}

	public boolean isDeleted() {
		return post.deleted;
	}

	public boolean isDeletable() {
		return post.isDeletable();
	}

	@NonNull
	public String getSubjectOrComment() {
		String subject = getSubject();
		if (!StringUtils.isEmpty(subject)) {
			return subject;
		}
		return StringUtils.cutIfLongerToLine(HtmlParser.clear(post.comment), 50, true);
	}

	@NonNull
	public String getSubject() {
		if (subject == null) {
			String subject = post.subject;
			if (!StringUtils.isEmpty(subject)) {
				subject = subject.replace("\r", "").replace("\n", " ").trim();
				if (subject.length() == 1 && (subject.charAt(0) == '\u202d'
						|| subject.charAt(0) == '\u202e')) {
					subject = "";
				}
			} else {
				subject = "";
			}
			this.subject = subject;
		}
		return subject;
	}

	public String getSubject(boolean translated) {
		return translated && translatedSubject != null ? translatedSubject : getSubject();
	}

	private static CharSequence obtainComment(String comment, ChanMarkup markup,
			String threadNumber, PostNumber originalPostNumber, ChanMarkup.MarkupExtra extra) {
		return StringUtils.isEmpty(comment) ? "" : HtmlParser.spanify(comment, markup.getMarkup(),
				threadNumber, originalPostNumber, extra);
	}

	private static CharSequence obtainThreadComment(String comment, ChanMarkup markup, ChanMarkup.MarkupExtra extra) {
		SpannableStringBuilder commentBuilder = new SpannableStringBuilder(obtainComment(comment,
				markup, null, null, extra));
		int linebreaks = 0;
		// Remove more than one linebreaks in sequence
		for (int i = commentBuilder.length() - 1; i >= 0; i--) {
			char c = commentBuilder.charAt(i);
			if (c == '\n') {
				linebreaks++;
			} else {
				if (linebreaks > 1) {
					// Remove linebreaks - 1 characters, keeping one line break
					commentBuilder.delete(i + 1, i + linebreaks);
				}
				linebreaks = 0;
			}
		}
		return commentBuilder;
	}

	@NonNull
	public CharSequence getComment(Chan chan) {
		if (comment == null) {
			CharSequence comment = obtainComment(post.comment, chan.markup,
					getThreadNumber(), getOriginalPostNumber(), this);
			comment = StringUtils.reduceEmptyLines(comment);
			commentSpans = ColorScheme.getSpans(comment);
			linkSpans = comment instanceof Spanned ? ((Spanned) comment)
					.getSpans(0, comment.length(), LinkSpan.class) : null;
			linkSuffixSpans = comment instanceof Spanned ? ((Spanned) comment)
					.getSpans(0, comment.length(), LinkSuffixSpan.class) : null;
			this.comment = comment;
		}
		return comment;
	}

	@NonNull
	public CharSequence getComment(Chan chan, PostNumber repliesToPost) {
		SpannableString comment = new SpannableString(getComment(chan));
		LinkSpan[] spans = comment.getSpans(0, comment.length(), LinkSpan.class);
		if (spans != null) {
			String commentString = comment.toString();
			String reference = ">>" + repliesToPost;
			for (LinkSpan linkSpan : spans) {
				int start = comment.getSpanStart(linkSpan);
				if (commentString.indexOf(reference, start) == start) {
					int end = comment.getSpanEnd(linkSpan);
					comment.setSpan(new MediumSpan(), start, end, SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE);
				}
			}
		}
		return comment;
	}

	@NonNull
	public CharSequence getComment(Chan chan, PostNumber repliesToPost, boolean translated) {
		CharSequence source = translated && translatedComment != null ? translatedComment : getComment(chan);
		if (repliesToPost == null) {
			return source;
		}
		SpannableString comment = new SpannableString(source);
		LinkSpan[] spans = comment.getSpans(0, comment.length(), LinkSpan.class);
		String commentString = comment.toString();
		String reference = ">>" + repliesToPost;
		for (LinkSpan linkSpan : spans) {
			int start = comment.getSpanStart(linkSpan);
			if (commentString.indexOf(reference, start) == start) {
				comment.setSpan(new MediumSpan(), start, comment.getSpanEnd(linkSpan),
						SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE);
			}
		}
		return comment;
	}

	public ColorScheme.Span[] getCommentSpans() {
		return commentSpans;
	}

	public ColorScheme.Span[] getCommentSpans(boolean translated) {
		return translated && translatedComment != null ? translatedCommentSpans : commentSpans;
	}

	public String getCommentHtmlForTranslation() {
		return post.comment;
	}

	public boolean hasTranslatedComment(String key) {
		return key != null && key.equals(translatedCommentKey) && translatedComment != null;
	}

	public void setTranslatedPost(String key, String subject, String html, Chan chan) {
		CharSequence comment;
		if (threadData != null) {
			comment = obtainThreadComment(html, chan.markup, this);
		} else {
			comment = obtainComment(html, chan.markup,
					getThreadNumber(), getOriginalPostNumber(), this);
			comment = StringUtils.reduceEmptyLines(comment);
		}
		translatedCommentKey = key;
		translatedSubject = subject != null ? subject.replace("\r", "").replace("\n", " ").trim() : null;
		if (translatedSubject != null && translatedSubject.length() == 1 &&
				(translatedSubject.charAt(0) == '\u202d' || translatedSubject.charAt(0) == '\u202e')) {
			translatedSubject = "";
		}
		translatedComment = comment;
		translatedCommentSpans = ColorScheme.getSpans(comment);
		translatedLinkSpans = comment instanceof Spanned ? ((Spanned) comment)
				.getSpans(0, comment.length(), LinkSpan.class) : null;
		translatedLinkSuffixSpans = comment instanceof Spanned ? ((Spanned) comment)
				.getSpans(0, comment.length(), LinkSuffixSpan.class) : null;
	}

	public CharSequence getThreadCommentShort(int maxWidth, float textSize, int maxLines) {
		return getThreadCommentShort(maxWidth, textSize, maxLines, false);
	}

	public CharSequence getThreadCommentShort(int maxWidth, float textSize, int maxLines, boolean translated) {
		float factor = maxWidth * maxLines / textSize;
		int count = (int) (factor * 3f);
		CharSequence comment = translated && translatedComment != null ? translatedComment : threadData.commentShort;
		if (comment instanceof Spanned) {
			SpoilerSpan[] spoilerSpans = ((Spanned) comment).getSpans(0, comment.length(), SpoilerSpan.class);
			if (spoilerSpans != null) {
				boolean enabled = !Preferences.isShowSpoilers();
				for (SpoilerSpan spoilerSpan : spoilerSpans) {
					spoilerSpan.setEnabled(enabled);
				}
			}
		}
		comment = CutSpan.render(comment, null);
		return count > 0 && comment.length() > count ? comment.subSequence(0, count) : comment;
	}

	public ColorScheme.Span[] getThreadCommentShortSpans() {
		return threadData.commentShortSpans;
	}

	public ColorScheme.Span[] getThreadCommentShortSpans(boolean translated) {
		return translated && translatedComment != null ? translatedCommentSpans : threadData.commentShortSpans;
	}

	public String getCommentMarkup(Chan chan) {
		if (!StringUtils.isEmpty(post.commentMarkup)) {
			return post.commentMarkup;
		} else if (!StringUtils.isEmpty(post.comment)) {
			return HtmlParser.unmark(post.comment, chan.markup.getMarkup(), this);
		} else {
			return "";
		}
	}

	// Must be called only after getComment.
	public LinkSuffixSpan[] getLinkSuffixSpansAfterComment() {
		return linkSuffixSpans;
	}

	public LinkSuffixSpan[] getLinkSuffixSpansAfterComment(boolean translated) {
		return translated && translatedComment != null ? translatedLinkSuffixSpans : linkSuffixSpans;
	}

	// Must be called only after getComment.
	public LinkSpan[] getLinkSpansAfterComment() {
		return linkSpans;
	}

	public LinkSpan[] getLinkSpansAfterComment(boolean translated) {
		return translated && translatedComment != null ? translatedLinkSpans : linkSpans;
	}

	public List<Post.Icon> getIcons() {
		return post.icons;
	}

	public int getSoyjakAttachmentSlotCount() {
		return post.attachments.size() + post.soyjakPendingMediaPositions.size();
	}

	public List<Integer> getSoyjakPendingMediaPositions() {
		return post.soyjakPendingMediaPositions;
	}

	public boolean hasAttachments() {
		return attachmentItems != null;
	}

	public List<AttachmentItem> getAttachmentItems() {
		return attachmentItems;
	}

	public String getAttachmentsDescription(Resources resources, AttachmentItem.FormatMode formatMode) {
		return getAttachmentsDescription(attachmentItems, resources, formatMode);
	}

	public static String getAttachmentsDescription(List<AttachmentItem> attachmentItems, Resources resources,
			AttachmentItem.FormatMode formatMode) {
		int count = attachmentItems.size();
		if (count == 1) {
			AttachmentItem attachmentItem = attachmentItems.get(0);
			return attachmentItem.getDescription(formatMode);
		} else {
			int size = 0;
			for (int i = 0; i < count; i++) {
				size += attachmentItems.get(i).getSize();
			}
			StringBuilder builder = new StringBuilder();
			if (size > 0) {
				builder.append(StringUtils.formatFileSize(size, true)).append(' ');
			}
			builder.append(resources.getQuantityString(R.plurals.number_files__format, count, count));
			return builder.toString();
		}
	}

	public void addReferenceFrom(PostNumber postNumber) {
		if (referencesFrom == null) {
			referencesFrom = new TreeSet<>();
		}
		referencesFrom.add(postNumber);
	}

	public void removeReferenceFrom(PostNumber postNumber) {
		if (referencesFrom != null) {
			referencesFrom.remove(postNumber);
		}
	}

	public void clearReferencesFrom() {
		if (referencesFrom != null) {
			referencesFrom.clear();
		}
	}

	public Set<PostNumber> getReferencesTo() {
		return referencesTo;
	}

	public Set<PostNumber> getReferencesFrom() {
		return referencesFrom != null ? referencesFrom : Collections.emptySet();
	}

	public int getPostReplyCount() {
		return referencesFrom != null ? referencesFrom.size() : 0;
	}

	public GalleryItem.Set getThreadGallerySet() {
		return threadData.gallerySet;
	}

	@Override
	public int getThreadPostsCount() {
		return threadData.base.postsCount;
	}

	@Override
	public int getThreadRating() {
		return getLikes() - getDislikes();
	}

	public List<PostItem> getThreadPosts(Chan chan) {
		if (threadData.postItems != null) {
			return threadData.postItems;
		}
		int count = threadData.base.posts.size();
		if (count >= 2) {
			int startIndex = threadData.base.postsCount - count + 1;
			ArrayList<PostItem> postItems = new ArrayList<>(count - 1);
			for (Post post : threadData.base.posts.subList(1, count)) {
				PostItem postItem = createPost(post, chan, boardName, threadNumber, originalPostNumber);
				postItem.setOrdinalIndex(startIndex > 0 ? startIndex++ : ORDINAL_INDEX_NONE);
				postItems.add(postItem);
			}
			threadData.postItems = Collections.unmodifiableList(postItems);
			return threadData.postItems;
		}
		threadData.postItems = Collections.emptyList();
		return threadData.postItems;
	}

	public interface DescriptionBuilder {
		void append(String value);
	}

	public void formatThreadCardDescription(Resources resources, boolean repliesOnly, DescriptionBuilder builder) {
		int originalPostFiles = post.attachments.size();
		int replies = threadData.base.postsCount - 1;
		int files = threadData.base.filesCount - originalPostFiles;
		int postsWithFiles = threadData.base.postsWithFilesCount - (originalPostFiles > 0 ? 1 : 0);
		boolean hasInformation = false;
		if (replies >= 0) {
			hasInformation = true;
			builder.append(resources.getQuantityString(R.plurals.number_replies__format, replies, replies));
		}
		if (!repliesOnly) {
			if (postsWithFiles >= 0) {
				hasInformation = true;
				builder.append(resources.getString(R.string.number_with_files__format, postsWithFiles));
			} else if (files >= 0) {
				hasInformation = true;
				builder.append(resources.getQuantityString(R.plurals.number_files__format, files, files));
			}
			if (hasAttachments()) {
				int size = 0;
				for (AttachmentItem attachmentItem : attachmentItems) {
					size += attachmentItem.getSize();
				}
				if (size > 0) {
					hasInformation = true;
					builder.append(StringUtils.formatFileSize(size, true));
				}
			}
		}
		if (!hasInformation) {
			builder.append(resources.getString(R.string.no_information));
		}
	}

	@Override
	public long getTimestamp() {
		return post.timestamp;
	}

	public long getThreadLatestTimestamp() {
		long timestamp = post.timestamp;
		if (threadData != null && threadData.base.posts != null) {
			for (Post threadPost : threadData.base.posts) {
				timestamp = Math.max(timestamp, threadPost.timestamp);
			}
		}
		return timestamp;
	}

	public String getDateTime(PostDateFormatter formatter) {
		long time = getTimestamp();
		if (time > 0L) {
			dateTimeHolder = formatter.formatDateTime(getTimestamp(), dateTimeHolder);
			return dateTimeHolder.text;
		} else {
			return null;
		}
	}

	public boolean isThreadItem() {
		return threadData != null;
	}

	public HideState getHideState() {
		return hideState;
	}

	public String getHideReason() {
		return hideReason;
	}

	public HideMode getHideMode() {
		return hideMode;
	}

	public boolean isHideStateResolved(long revision) {
		return hideState != HideState.UNDEFINED && (autohideRevision < 0 || autohideRevision == revision);
	}

	public void setAutohideResult(String reason, HideMode mode, long revision) {
		hideState = reason != null ? HideState.HIDDEN : HideState.SHOWN;
		hideReason = reason;
		hideMode = mode;
		autohideRevision = revision;
	}

	public void setHidden(HideState hideState, String hideReason) {
		this.hideState = hideState;
		this.hideReason = hideReason;
		hideMode = HideMode.INHERIT;
		autohideRevision = -1;
	}
}

package com.mishiranu.dashchan.ui.navigator.manager;

import com.mishiranu.dashchan.widget.ElementMotion;
import android.animation.Animator;
import android.animation.ArgbEvaluator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.SystemClock;
import android.os.Trace;
import android.text.Layout;
import android.text.SpannableString;
import android.text.SpannableStringBuilder;
import android.text.style.BackgroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewStub;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.HiddenThreadMedia;
import com.mishiranu.dashchan.content.HiddenThreadSettings;
import com.mishiranu.dashchan.ui.HiddenThreadUi;
import com.mishiranu.dashchan.chan.onechan.OnechanChanConfiguration;
import com.mishiranu.dashchan.chan.dvach.DvachChanConfiguration;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.ImageLoader;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.WallpaperManager;
import com.mishiranu.dashchan.content.model.AttachmentItem;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.storage.SoyjakPendingMediaStorage;
import com.mishiranu.dashchan.graphics.ColorScheme;
import com.mishiranu.dashchan.text.style.LinkSpan;
import com.mishiranu.dashchan.text.style.LightSpan;
import com.mishiranu.dashchan.text.style.LinkSuffixSpan;
import com.mishiranu.dashchan.ui.gallery.GalleryOverlay;
import com.mishiranu.dashchan.ui.posting.Replyable;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.ListViewUtils;
import com.mishiranu.dashchan.util.PostDateFormatter;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.AttachmentView;
import com.mishiranu.dashchan.widget.CardView;
import com.mishiranu.dashchan.widget.CommentTextView;
import com.mishiranu.dashchan.widget.InlineSmileys;
import com.mishiranu.dashchan.widget.LinebreakLayout;
import com.mishiranu.dashchan.util.OpaqueColors;
import com.mishiranu.dashchan.widget.OnechanCardFooter;
import com.mishiranu.dashchan.widget.PostLinearLayout;
import com.mishiranu.dashchan.widget.PostMarksColorProvider;
import com.mishiranu.dashchan.widget.SoyjakPendingMediaNotice;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.ThreadDescriptionView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class ViewUnit {
	private final UiManager uiManager;
	private final PostDateFormatter postDateFormatter;
	private final List<CommentTextView.ExtraButton> extraButtons;
	private final Lazy<PostViewHolder.Dimensions> postDimensions = new Lazy<>();

	private static final float ALPHA_HIDDEN_POST = 0.2f;
	private static final float ALPHA_DELETED_POST = 0.5f;
	private static final int VOTE_LIKE_COUNT_COLOR = 0xff008000;
	private static final int VOTE_DISLIKE_COLOR = 0xffff0000;
	private static final int VOTE_LIKE_ACTIVE_COLOR = 0xffff6600;
	private static final int VOTE_ICON_LIGHT_COLOR = 0xff9e9e9e;
	private static final int VOTE_ICON_DARK_COLOR = 0xff565656;

	@SuppressLint("InflateParams")
	ViewUnit(UiManager uiManager) {
		Context context = uiManager.getContext();
		this.uiManager = uiManager;
		postDateFormatter = new PostDateFormatter(context, Preferences.isDisplayPostYear());

		extraButtons = Arrays
				.asList(new CommentTextView.ExtraButton(context.getString(R.string.quote__verb),
						R.attr.iconActionPaste, (view, text, click) -> {
					PostViewHolder holder = ListViewUtils.getViewHolder(view, PostViewHolder.class);
					if (holder == null) {
						return false;
					}
					UiManager.ConfigurationSet configurationSet = holder.getConfigurationSet();
					if (configurationSet.replyable != null && configurationSet.replyable.onRequestReply(false)) {
						if (click) {
							configurationSet.replyable.onRequestReply(true, new Replyable
									.ReplyData(holder.getPostItem().getPostNumber(), text.toPreparedString(view)));
						}
						return true;
					}
					return false;
				}), new CommentTextView.ExtraButton(context.getString(R.string.web_browser),
						R.attr.iconActionForward, (view, text, click) -> {
					Uri uri = extractUri(text.toString());
					if (uri != null) {
						PostViewHolder holder = ListViewUtils.getViewHolder(view, PostViewHolder.class);
						if (holder == null) {
							return false;
						}
						if (click) {
							UiManager.ConfigurationSet configurationSet = holder.getConfigurationSet();
							CommentTextView.LinkListener linkListener = configurationSet.linkListener != null
									? configurationSet.linkListener : defaultLinkListener;
							linkListener.onLinkClick(view, uri, CommentTextView.LinkListener.Extra.EMPTY, true);
						}
						return true;
					}
					return false;
				}), new CommentTextView.ExtraButton(context.getString(R.string.add_theme),
						R.attr.iconActionAddRule, (view, text, click) -> {
					ThemeEngine.Theme theme = ThemeEngine.fastParseThemeFromText(context, text.toString());
					if (theme != null) {
						if (click) {
							uiManager.navigator().navigateSetTheme(theme);
						}
						return true;
					}
					return false;
				}));
	}

	private static Uri extractUri(String text) {
		String fixedText = StringUtils.fixParsedUriString(text);
		if (text.equals(fixedText)) {
			if (!text.matches("[a-z]+:.*")) {
				text = "http://" + text.replaceAll("^/+", "");
			}
			Uri uri = Uri.parse(text);
			if (uri != null) {
				if (StringUtils.isEmpty(uri.getAuthority())) {
					uri = uri.buildUpon().scheme("http").build();
				}
				String host = uri.getHost();
				if (host != null && host.matches(".+\\..+") && Chan.getFallback().locator.isWebScheme(uri)) {
					return uri;
				}
			}
		}
		return null;
	}

	private final CommentTextView.LinkListener defaultLinkListener = new CommentTextView.LinkListener() {
		@Override
		public void onLinkClick(CommentTextView view, Uri uri, Extra extra, boolean confirmed) {
			UiManager.Holder holder = ListViewUtils.getViewHolder(view, UiManager.Holder.class);
			if (holder != null) {
				uiManager.interaction().handleLinkClick(holder.getConfigurationSet(), uri, extra, confirmed);
			}
		}

		@Override
		public void onLinkLongClick(CommentTextView view, Uri uri, Extra extra) {
			UiManager.Holder holder = ListViewUtils.getViewHolder(view, UiManager.Holder.class);
			if (holder != null) {
				uiManager.interaction().handleLinkLongClick(holder.getConfigurationSet(), uri);
			}
		}
	};

	private void onSpanStateChanged(CommentTextView view) {
		uiManager.sendPostItemMessage(view, UiManager.Message.INVALIDATE_COMMENT_VIEW);
	}

	private final CommentTextView.SpanStateListener spanStateListener = this::onSpanStateChanged;

	private final CommentTextView.PrepareToCopyListener prepareToCopyListener =
			(view, text, start, end) -> InteractionUnit.getCopyReadyComment(text, start, end);

	public enum ViewType {THREAD, THREAD_HIDDEN, THREAD_CARD, THREAD_CARD_HIDDEN, THREAD_CARD_CELL, POST, POST_HIDDEN}
	private enum ThreadViewType {LIST, CARD, CELL}

	private final ListViewUtils.UnlimitedRecycledViewPool threadsPostsViewPool =
			new ListViewUtils.UnlimitedRecycledViewPool();
	private static final int PREWARM_POST_VIEW_COUNT = 10;
	private static final int PREWARM_HIDDEN_POST_VIEW_COUNT = 2;
	private int postViewPrewarmGeneration;
	private final RecyclerView.Adapter<RecyclerView.ViewHolder> postViewPrewarmAdapter =
			new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
		@Override
		@NonNull
		public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
			return createView(parent, ViewType.values()[viewType]);
		}

		@Override
		public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {}

		@Override
		public int getItemCount() {
			return 0;
		}
	};

	private final RecyclerView.OnScrollListener commentSelectionScrollListener = new RecyclerView.OnScrollListener() {
		@Override
		public void onScrolled(RecyclerView recyclerView, int dx, int dy) {
			if (dx != 0 || dy != 0) {
				stopCommentSelectionIfOutsideVisibleArea(recyclerView);
			}
		}
	};

	public void bindThreadsPostRecyclerView(RecyclerView recyclerView) {
		recyclerView.setRecycledViewPool(threadsPostsViewPool);
		((LinearLayoutManager) recyclerView.getLayoutManager()).setRecycleChildrenOnDetach(true);
		recyclerView.removeOnScrollListener(commentSelectionScrollListener);
		recyclerView.addOnScrollListener(commentSelectionScrollListener);
	}

	public void prewarmPostViews(ViewGroup parent) {
		int generation = ++postViewPrewarmGeneration;
		int postType = ViewType.POST.ordinal();
		int hiddenPostType = ViewType.POST_HIDDEN.ordinal();
		int postsReady = threadsPostsViewPool.getRecycledViewCount(postType);
		int hiddenPostsReady = threadsPostsViewPool.getRecycledViewCount(hiddenPostType);
		if (postsReady >= PREWARM_POST_VIEW_COUNT &&
				hiddenPostsReady >= PREWARM_HIDDEN_POST_VIEW_COUNT) {
			Log.d("DrawerNavPerf", "event=post_pool_ready posts=" + postsReady
					+ " hidden_posts=" + hiddenPostsReady);
			return;
		}
		Log.d("DrawerNavPerf", "event=post_pool_prewarm_start posts=" + postsReady
				+ " hidden_posts=" + hiddenPostsReady);
		parent.postOnAnimation(new Runnable() {
			@Override
			public void run() {
				if (generation != postViewPrewarmGeneration || !parent.isAttachedToWindow()) {
					return;
				}
				int viewType;
				if (threadsPostsViewPool.getRecycledViewCount(postType) < PREWARM_POST_VIEW_COUNT) {
					viewType = postType;
				} else if (threadsPostsViewPool.getRecycledViewCount(hiddenPostType) <
						PREWARM_HIDDEN_POST_VIEW_COUNT) {
					viewType = hiddenPostType;
				} else {
					Log.d("DrawerNavPerf", "event=post_pool_prewarm_end posts="
							+ threadsPostsViewPool.getRecycledViewCount(postType)
							+ " hidden_posts=" + threadsPostsViewPool.getRecycledViewCount(hiddenPostType));
					return;
				}
				Trace.beginSection("DrawerNavigation/prewarmPostHolder");
				try {
					RecyclerView.ViewHolder holder = postViewPrewarmAdapter.createViewHolder(parent, viewType);
					threadsPostsViewPool.putRecycledView(holder);
				} finally {
					Trace.endSection();
				}
				parent.postOnAnimation(this);
			}
		});
	}

	public void cancelPostViewPrewarm() {
		postViewPrewarmGeneration++;
	}

	private void stopCommentSelectionIfOutsideVisibleArea(RecyclerView recyclerView) {
		int safeTop = recyclerView.getPaddingTop();
		int safeBottom = recyclerView.getHeight() - recyclerView.getPaddingBottom();
		int[] bounds = new int[2];
		for (int i = 0, count = recyclerView.getChildCount(); i < count; i++) {
			View view = recyclerView.getChildAt(i);
			CommentTextView.RecyclerKeeper.Holder holder =
					ListViewUtils.getViewHolder(view, CommentTextView.RecyclerKeeper.Holder.class);
			if (holder != null) {
				CommentTextView comment = holder.getCommentTextView();
				if (comment.isSelectionMode() && comment.getSelectionVerticalBounds(bounds)) {
					int top = view.getTop() + comment.getTop() + bounds[0];
					int bottom = view.getTop() + comment.getTop() + bounds[1];
					if (top < safeTop || bottom <= safeTop || top >= safeBottom) {
						comment.stopSelection();
					}
					break;
				}
			}
		}
	}

	public RecyclerView.ViewHolder createView(ViewGroup parent, ViewType viewType) {
		switch (viewType) {
			case THREAD: {
				return new ThreadViewHolder(parent, uiManager, ThreadViewType.LIST);
			}
			case THREAD_HIDDEN: {
				return new HiddenViewHolder(parent, false, true);
			}
			case THREAD_CARD: {
				return new ThreadViewHolder(parent, uiManager, ThreadViewType.CARD);
			}
			case THREAD_CARD_HIDDEN: {
				return new HiddenViewHolder(parent, true, true);
			}
			case THREAD_CARD_CELL: {
				return new ThreadViewHolder(parent, uiManager, ThreadViewType.CELL);
			}
			case POST: {
				return new PostViewHolder(parent, uiManager, postDimensions);
			}
			case POST_HIDDEN: {
				return new HiddenViewHolder(parent, false, false);
			}
			default: {
				throw new IllegalArgumentException();
			}
		}
	}

	public void bindThreadView(RecyclerView.ViewHolder viewHolder,
			PostItem postItem, UiManager.ConfigurationSet configurationSet) {
		bindThreadView(viewHolder, postItem, configurationSet, null);
	}

	public void bindThreadView(RecyclerView.ViewHolder viewHolder,
			PostItem postItem, UiManager.ConfigurationSet configurationSet, String sourceLabel) {
		bindThreadView(viewHolder, postItem, configurationSet, sourceLabel, null);
	}

	// Use only the already rendered preview. Never recover hidden text from raw markup.
	private static CharSequence archiveMatch(CharSequence value, String query) {
		if (StringUtils.isEmpty(value) || StringUtils.isEmpty(query) || query.trim().isEmpty()) return value;
		if (value instanceof android.text.Spanned && ((android.text.Spanned) value)
				.getSpans(0, value.length(), Object.class).length > 0) return value;
		java.util.Locale locale = java.util.Locale.getDefault();
		String normalized = value.toString().toLowerCase(locale);
		String needle = query.toLowerCase(locale);
		if (normalized.length() != value.length() || needle.length() != query.length()) return value;
		int hit = normalized.indexOf(needle);
		if (hit < 0) return value;
		int start = 0;
		if (hit > 36) {
			java.text.BreakIterator words = java.text.BreakIterator.getWordInstance(locale);
			words.setText(value.toString());
			int boundary = words.following(hit - 24);
			start = boundary > 0 && boundary <= hit ? boundary : hit;
		}
		SpannableStringBuilder result = new SpannableStringBuilder();
		if (start > 0) result.append("… ");
		int first = result.length() + hit - start;
		result.append(value, start, value.length());
		result.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
				first, first + query.length(), android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
		return result;
	}

	public void bindThreadView(RecyclerView.ViewHolder viewHolder, PostItem postItem,
			UiManager.ConfigurationSet configurationSet, String sourceLabel, String archivePreviewQuery) {
		Context context = uiManager.getContext();
		ColorScheme colorScheme = ThemeEngine.getColorScheme(context);
		ThreadViewHolder holder = (ThreadViewHolder) viewHolder;
		Chan chan = Chan.get(configurationSet.chanName);
		holder.configure(postItem, configurationSet);

		boolean bumpLimitReached = postItem.getBumpLimitReachedState(chan, 0) == PostItem.BumpLimitState.REACHED;
		PostState.Predicate.Data stateData = new PostState.Predicate.Data(postItem, configurationSet, bumpLimitReached);
		for (int i = 0; i < PostState.THREAD_ITEM_STATES.size(); i++) {
			boolean visible = PostState.THREAD_ITEM_STATES.get(i).predicate.apply(stateData);
			holder.stateImages[i].setVisibility(visible ? View.VISIBLE : View.GONE);
		}

		boolean translated = configurationSet.showTranslatedComments &&
				postItem.hasTranslatedComment(configurationSet.translationKey);
		String subject = postItem.getSubject(translated);
		if (translated || !"arhivach".equals(configurationSet.chanName)) archivePreviewQuery = null;
		if (!StringUtils.isEmpty(subject)) {
			holder.subject.setVisibility(View.VISIBLE);
			holder.subject.setText(archiveMatch(subject, archivePreviewQuery));
		} else {
			holder.subject.setVisibility(View.GONE);
		}
		int parentWidth = (int) (ResourceUtils.obtainDensity(holder.itemView) *
				holder.itemView.getResources().getConfiguration().screenWidthDp);
		CharSequence comment = postItem.getThreadCommentShort(parentWidth, holder.comment.getTextSize(), 8,
				translated);
		colorScheme.apply(postItem.getThreadCommentShortSpans(translated));
		// Only the list/card preview. Do not remove similar prefixes, markup,
		// the original comment used for search, or translated text.
		if (!translated && "arhivach".equals(configurationSet.chanName)
				&& !StringUtils.isEmpty(subject) && comment != null && subject.contentEquals(comment)
				&& (!(comment instanceof android.text.Spanned) || ((android.text.Spanned) comment)
						.getSpans(0, comment.length(), Object.class).length == 0)) {
			comment = "";
		}
		if (StringUtils.isEmpty(subject) && StringUtils.isEmpty(comment)) {
			// Avoid 0 height
			comment = " ";
		}
		comment = archiveMatch(comment, archivePreviewQuery);
		InlineSmileys.setText(holder.comment, comment, configurationSet.contextCacheOnly);
		holder.comment.setVisibility(holder.comment.getText().length() > 0 ? View.VISIBLE : View.GONE);
		holder.description.clear();
		holder.description.setToEnd(StringUtils.isEmpty(sourceLabel) && holder.descriptionToEnd);
		if (!StringUtils.isEmpty(sourceLabel)) {
			holder.description.appendPreserveCase(sourceLabel);
		}
		postItem.formatThreadCardDescription(context.getResources(), false, holder.description::append);
		bindThreadVoting(holder, postItem, chan, sourceLabel);
		holder.bindAffiliation(chan);

		List<AttachmentItem> attachmentItems = postItem.getAttachmentItems();
		if (attachmentItems != null) {
			AttachmentItem attachmentItem = attachmentItems.get(0);
			boolean needShowMultipleIcon = attachmentItems.size() > 1;
			configurationSet.stackInstance.bindAttachment(attachmentItem, holder.thumbnail, chan, needShowMultipleIcon,
					false, configurationSet.isAttachmentCacheOnly());
			holder.attachmentPreviewCacheOnly = configurationSet.isAttachmentCacheOnly();
			holder.thumbnailClickListener.update(0, true, GalleryOverlay.NavigatePostMode.DISABLED);
			holder.thumbnailLongClickListener.update(attachmentItem);
			holder.thumbnail.setSfwMode(Preferences.isSfwMode());
			holder.thumbnail.setVisibility(View.VISIBLE);
		} else {
			ImageLoader.getInstance().cancel(holder.thumbnail);
			holder.thumbnail.resetImage(null);
			holder.thumbnail.setVisibility(View.GONE);
		}
		holder.thumbnail.setOnClickListener(holder.thumbnailClickListener);
		holder.thumbnail.setOnLongClickListener(holder.thumbnailLongClickListener);
	}

	public void bindThreadCellView(RecyclerView.ViewHolder viewHolder,
			PostItem postItem, UiManager.ConfigurationSet configurationSet, boolean small, int contentHeight) {
		bindThreadCellView(viewHolder, postItem, configurationSet, small, contentHeight, null);
	}

	public void bindThreadCellView(RecyclerView.ViewHolder viewHolder,
			PostItem postItem, UiManager.ConfigurationSet configurationSet, boolean small, int contentHeight,
			String sourceLabel) {
		Context context = uiManager.getContext();
		ColorScheme colorScheme = ThemeEngine.getColorScheme(context);
		ThreadViewHolder holder = (ThreadViewHolder) viewHolder;
		Chan chan = Chan.get(configurationSet.chanName);
		holder.configure(postItem, configurationSet);

		List<AttachmentItem> attachmentItems = postItem.getAttachmentItems();
		boolean hidden = postItem.getHideState().hidden;
		((View) holder.threadContent.getParent()).setAlpha(hidden ? ALPHA_HIDDEN_POST : 1f);
		boolean translated = configurationSet.showTranslatedComments &&
				postItem.hasTranslatedComment(configurationSet.translationKey);
		String subject = postItem.getSubject(translated);
		if (!StringUtils.isEmptyOrWhitespace(subject) && !hidden) {
			holder.subject.setVisibility(View.VISIBLE);
			holder.subject.setSingleLine(!small);
			SpannableStringBuilder builder = new SpannableStringBuilder(subject.trim());
			builder.setSpan(new LightSpan(), 0, builder.length(),
					SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
			if (!small) {
				builder.setSpan(new RelativeSizeSpan(4f / 3f), 0, builder.length(),
						SpannableStringBuilder.SPAN_EXCLUSIVE_EXCLUSIVE);
			}
			holder.subject.setText(builder);
		} else {
			holder.subject.setVisibility(View.GONE);
		}
		CharSequence comment = null;
		if (hidden) {
			comment = postItem.getHideReason();
		} else if (!small || attachmentItems == null) {
			int parentWidth = (int) (ResourceUtils.obtainDensity(holder.itemView) *
					holder.itemView.getResources().getConfiguration().screenWidthDp);
			comment = postItem.getThreadCommentShort(parentWidth / 2,
					holder.comment.getTextSize(), attachmentItems != null ? 4 : 12, translated);
			colorScheme.apply(postItem.getThreadCommentShortSpans(translated));
		}
		InlineSmileys.setText(holder.comment, comment, configurationSet.contextCacheOnly);
		holder.comment.setVisibility(StringUtils.isEmpty(comment) ? View.GONE : View.VISIBLE);
		holder.description.clear();
		holder.description.setToEnd(StringUtils.isEmpty(sourceLabel) && holder.descriptionToEnd);
		if (!StringUtils.isEmpty(sourceLabel)) {
			holder.description.appendPreserveCase(sourceLabel);
		}
		postItem.formatThreadCardDescription(context.getResources(), true, holder.description::append);
		bindThreadVoting(holder, postItem, chan, sourceLabel);
		holder.bindAffiliation(chan);

		if (attachmentItems != null && !hidden) {
			AttachmentItem attachmentItem = attachmentItems.get(0);
			boolean needShowMultipleIcon = attachmentItems.size() > 1;
			configurationSet.stackInstance.bindAttachment(attachmentItem, holder.thumbnail, chan, needShowMultipleIcon,
					false, configurationSet.isAttachmentCacheOnly());
			holder.attachmentPreviewCacheOnly = configurationSet.isAttachmentCacheOnly();
			holder.thumbnailClickListener.update(0, true, GalleryOverlay.NavigatePostMode.DISABLED);
			holder.thumbnailLongClickListener.update(attachmentItem);
			holder.thumbnail.setSfwMode(Preferences.isSfwMode());
			holder.thumbnail.setVisibility(View.VISIBLE);
		} else {
			ImageLoader.getInstance().cancel(holder.thumbnail);
			holder.thumbnail.resetImage(null);
			holder.thumbnail.setVisibility(View.GONE);
		}
		holder.thumbnail.setOnClickListener(holder.thumbnailClickListener);
		holder.thumbnail.setOnLongClickListener(holder.thumbnailLongClickListener);

		holder.threadContent.getLayoutParams().height = contentHeight;
	}

	private void bindThreadVoting(ThreadViewHolder holder, PostItem postItem, Chan chan, String sourceLabel) {
		ChanConfiguration.Voting voting = postItem.isShowVotes() && !postItem.getHideState().hidden
				? chan.configuration.safe().obtainVoting(postItem.getBoardName()) : null;
		boolean singleScore = voting != null && voting.singleScore;
		if (singleScore && chan.configuration instanceof OnechanChanConfiguration) {
			if (holder.votingRow == null) {
				ViewStub stub = holder.itemView.findViewById(R.id.thread_voting_stub);
				View votingView = stub.inflate();
				boolean onechanStyle = votingView instanceof OnechanCardFooter;
				holder.votingRow = new VotingRow(votingView, holder, uiManager, onechanStyle);
				if (!onechanStyle) ViewUtils.applyScaleSize(Preferences.getMetadataTextScale(), holder.votingRow.score);
			}
			if (holder.votingRow.view instanceof OnechanCardFooter) {
				holder.bindCardFooter(postItem, sourceLabel, uiManager);
				holder.showOriginalPost.setVisibility(View.GONE);
			}
			holder.votingRow.bindContent(postItem, true);
			holder.votingRow.bindInteraction(postItem, voting, true);
			return;
		}
		if (holder.votingRow != null) {
			holder.votingRow.view.setVisibility(View.GONE);
			if (holder.votingRow.view instanceof OnechanCardFooter) holder.showOriginalPost.setVisibility(View.VISIBLE);
		}
		if (singleScore) {
			holder.description.append(holder.itemView.getContext().getString(R.string.onechan_rating_value,
					postItem.getLikes() - postItem.getDislikes()));
		}
	}

	public void bindThreadViewReloadAttachment(RecyclerView.ViewHolder viewHolder, AttachmentItem attachmentItem) {
		ThreadViewHolder holder = (ThreadViewHolder) viewHolder;
		List<AttachmentItem> attachmentItems = holder.getPostItem().getAttachmentItems();
		if (attachmentItems != null && !attachmentItems.isEmpty() && attachmentItems.get(0) == attachmentItem) {
			UiManager.ConfigurationSet configurationSet = holder.getConfigurationSet();
			Chan chan = Chan.get(configurationSet.chanName);
			if (attachmentItem.getHiddenImageKey() == null) {
				attachmentItem.startLoad(holder.thumbnail, chan, true);
			} else {
				configurationSet.stackInstance.bindAttachment(attachmentItem, holder.thumbnail, chan,
						attachmentItems.size() > 1, false, configurationSet.isAttachmentCacheOnly());
			}
		}
	}

	/** Revisit visible feed cells that were bound while only the local cache was allowed. */
	public void retryMissingThreadThumbnail(RecyclerView.ViewHolder viewHolder, boolean previouslyCacheOnly) {
		if (!(viewHolder instanceof ThreadViewHolder holder) || holder.thumbnail.getVisibility() != View.VISIBLE
				|| holder.thumbnail.hasImage() || previouslyCacheOnly && !holder.attachmentPreviewCacheOnly) return;
		BasePostViewHolder binding = holder;
		UiManager.ConfigurationSet configurationSet = binding.configurationSet != null ? binding.configurationSet.get() : null;
		PostItem postItem = binding.postItem != null ? binding.postItem.get() : null;
		if (configurationSet == null || !configurationSet.hasActiveAttachmentPreviews() || postItem == null
				|| postItem.getHideState().hidden) return;
		List<AttachmentItem> attachmentItems = postItem.getAttachmentItems();
		if (attachmentItems == null || attachmentItems.isEmpty()) return;
		AttachmentItem item = attachmentItems.get(0);
		if (configurationSet.stackInstance.isImageConcealed(item) || ImageLoader.getInstance().hasRunningNetworkTask(holder.thumbnail)) return;
		holder.attachmentPreviewCacheOnly = false;
		configurationSet.stackInstance.bindAttachment(item, holder.thumbnail, Chan.get(configurationSet.chanName),
				attachmentItems.size() > 1, false, false);
	}

	public void bindThreadHiddenView(RecyclerView.ViewHolder viewHolder,
			PostItem postItem, UiManager.ConfigurationSet configurationSet) {
		HiddenViewHolder holder = (HiddenViewHolder) viewHolder;
		holder.configure(postItem, configurationSet);
		String description = postItem.getHideReason();
		if (description == null) {
			description = postItem.getSubjectOrComment();
		}
		holder.comment.setText(description);
	}

	public void bindPostView(RecyclerView.ViewHolder viewHolder,
			PostItem postItem, UiManager.ConfigurationSet configurationSet, UiManager.DemandSet demandSet) {
		ColorScheme colorScheme = ThemeEngine.getColorScheme(uiManager.getContext());
		PostViewHolder holder = (PostViewHolder) viewHolder;
		com.mishiranu.dashchan.widget.StatusExplanationPopup.dismissForOwner(holder.itemView);
		Chan chan = Chan.get(configurationSet.chanName);
		holder.resetAnimations();
		holder.configure(postItem, configurationSet);
		holder.selection = demandSet.selection;

		PostNumber postNumber = postItem.getPostNumber();
		boolean bumpLimitReached = false;
		PostItem.BumpLimitState bumpLimitReachedState = postItem.getBumpLimitReachedState(chan, 0);
		if (bumpLimitReachedState == PostItem.BumpLimitState.REACHED) {
			bumpLimitReached = true;
		} else if (bumpLimitReachedState == PostItem.BumpLimitState.NEED_COUNT &&
				configurationSet.postsProvider != null) {
			int postsCount = 0;
			for (PostItem itPostItem : configurationSet.postsProvider) {
				if (!itPostItem.isDeleted()) {
					postsCount++;
				}
			}
			bumpLimitReached = postItem.getBumpLimitReachedState(chan, postsCount) == PostItem.BumpLimitState.REACHED;
		}
		holder.bumpLimitReached = bumpLimitReached;
		holder.number.setText("#" + postNumber);
		PostState.Predicate.Data stateData = new PostState.Predicate.Data(postItem, configurationSet, bumpLimitReached);
		for (int i = 0; i < PostState.POST_ITEM_STATES.size(); i++) {
			PostState state = PostState.POST_ITEM_STATES.get(i);
			boolean visible = state.predicate.apply(stateData);
			View status = holder.stateImages[i];
			status.setVisibility(visible ? View.VISIBLE : View.GONE);
			if (com.mishiranu.dashchan.widget.CompactDialogUi.isEnabled()) {
				status.setContentDescription(postStatusTitle(state, postItem, bumpLimitReached));
				status.setFocusable(true);
				status.setOnClickListener(view -> showPostStatusDescription(holder, false, view));
				status.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
				androidx.core.view.ViewCompat.replaceAccessibilityAction(status,
						androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
						uiManager.getContext().getString(R.string.compact_show_post_statuses),
						(view, args) -> { showPostStatusDescription(holder, false, view); return true; });
			} else {
				androidx.core.view.ViewCompat.removeAccessibilityAction(status, android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
				status.setContentDescription(null); status.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
				status.setOnClickListener(null); status.setClickable(false); status.setFocusable(false);
			}
		}
		viewHolder.itemView.setAlpha(postItem.isDeleted() ? ALPHA_DELETED_POST : 1f);

		CharSequence name = postItem.getFullName(chan);
		colorScheme.apply(postItem.getFullNameSpans());
		List<AttachmentItem> visibleAttachments = configurationSet.attachmentsFor(postItem);
		boolean archiveDeleted = postItem.getPost().isArhivachDeleted()
				|| !postItem.hasAttachments() && visibleAttachments != null;
		if (archiveDeleted) {
			Context context = holder.name.getContext();
			android.text.SpannableString label = new android.text.SpannableString(
					context.getText(R.string.arhivach_deleted_post));
			label.setSpan(new android.text.style.ForegroundColorSpan(
					ResourceUtils.getColor(context, R.attr.colorTextError)), 0, label.length(),
					android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
			name = android.text.TextUtils.concat(name, "  ", label);
		}
		holder.name.setText(makeHighlightedText(demandSet.highlightText, name));
		holder.date.setText(postItem.getDateTime(postDateFormatter));

		boolean translated = configurationSet.showTranslatedComments &&
				postItem.hasTranslatedComment(configurationSet.translationKey);
		String subject = postItem.getSubject(translated);
		CharSequence comment = postItem.getComment(chan, configurationSet.repliesToPost, translated);
		colorScheme.apply(postItem.getCommentSpans(translated));
		LinkSuffixSpan[] linkSuffixSpans = postItem.getLinkSuffixSpansAfterComment(translated);
		boolean showMyPosts = Preferences.isShowMyPosts();
		if (linkSuffixSpans != null) {
			for (LinkSuffixSpan span : linkSuffixSpans) {
				span.setSuffix(LinkSuffixSpan.SUFFIX_USER_POST, showMyPosts &&
						configurationSet.postStateProvider.isUserPost(span.getPostNumber()));
			}
		}
		int postMark = PostLinearLayout.MARK_NONE;
		if (showMyPosts && !configurationSet.isDialog && demandSet.selection != UiManager.Selection.THREADSHOT) {
			if (configurationSet.postStateProvider.isUserPost(postNumber)) {
				postMark = PostLinearLayout.MARK_USER_POST;
			} else {
				for (PostNumber referenceTo : postItem.getReferencesTo()) {
					if (configurationSet.postStateProvider.isUserPost(referenceTo)) {
						postMark = PostLinearLayout.MARK_REPLY;
						break;
					}
				}
			}
		}
		int postMarkColor = 0;
		if (postMark != PostLinearLayout.MARK_NONE) {
			PostMarksColorProvider.Colors colors = PostMarksColorProvider.obtain(holder.layout.getContext(), false);
			postMarkColor = postMark == PostLinearLayout.MARK_USER_POST ? colors.userPost : colors.reply;
		}
		holder.layout.setPostMark(postMark, postMarkColor);
		LinkSpan[] linkSpans = postItem.getLinkSpansAfterComment(translated);
		if (linkSpans != null) {
			for (LinkSpan linkSpan : linkSpans) {
				if (linkSpan.postNumber != null) {
					boolean hidden = false;
					if (postItem.getReferencesTo().contains(linkSpan.postNumber)
							&& configurationSet.postsProvider != null) {
						PostItem linkPostItem = configurationSet.postsProvider.findPostItem(linkSpan.postNumber);
						if (linkPostItem != null) {
							hidden = configurationSet.postStateProvider.isHiddenResolve(linkPostItem);
						}
					}
					linkSpan.setHidden(hidden);
				}
			}
		}
		holder.comment.setSpoilersEnabled(!Preferences.isShowSpoilers());
		holder.comment.setAIGeneratedStyleEnabled(Preferences.isClassicMonkeyResponses(chan));
		// Suppress only the duplicate OP heading on the full thread page, never the source data.
		// Translated/different headings and standalone previews or threadshots retain their context.
		if (postItem.isOriginalPost() && !configurationSet.isDialog
				&& demandSet.selection != UiManager.Selection.THREADSHOT
				&& !Preferences.isShowOriginalPostTitle() && !Preferences.isHideThreadTitle()
				&& configurationSet.openedThreadTitle != null
				&& !StringUtils.isEmpty(subject) && subject.equals(configurationSet.openedThreadTitle.get())) {
			subject = "";
		}
		holder.comment.setInlineSmileysCacheOnly(configurationSet.contextCacheOnly);
		holder.comment.setSubjectAndComment(makeHighlightedText(demandSet.highlightText, subject),
				makeHighlightedText(demandSet.highlightText, comment));
		holder.comment.setVisibility(subject.length() > 0 || comment.length() > 0 ? View.VISIBLE : View.GONE);
		holder.comment.bindSelectionPaddingView(demandSet.lastInList ? holder.textSelectionPadding : null);
		VotingRow previousVotingRow = holder.activeVotingRow;
		holder.activeVotingRow = null;
		if (postItem.isShowVotes()
				&& (!(chan.configuration instanceof DvachChanConfiguration dvach) || dvach.isPostVotingShown())) {
			ChanConfiguration.Voting voting = chan.configuration.safe().obtainVoting(postItem.getBoardName());
			boolean singleScore = voting != null && voting.singleScore;
			holder.activeVotingRow = holder.votingRow;
			if (singleScore && chan.configuration instanceof OnechanChanConfiguration) {
				if (holder.onechanVotingRow == null) {
					ViewStub stub = holder.itemView.findViewById(R.id.onechan_post_voting_stub);
					holder.onechanVotingRow = new VotingRow(stub.inflate(), holder, uiManager, true);
				}
				holder.activeVotingRow = holder.onechanVotingRow;
			}
			holder.activeVotingRow.bindContent(postItem, singleScore);
		}
		if (previousVotingRow != null && previousVotingRow != holder.activeVotingRow) {
			previousVotingRow.view.setVisibility(View.GONE);
		}

		handlePostViewIcons(holder);
		handlePostViewAttachments(holder, visibleAttachments);
		holder.index.setText(postItem.getOrdinalIndexString());
		boolean showName = archiveDeleted ||
				holder.thumbnail.getVisibility() == View.VISIBLE ||
				!postItem.isUseDefaultName() && !StringUtils.isEmpty(name);
		holder.name.setVisibility(showName ? View.VISIBLE : View.GONE);
		boolean showIndex = postItem.getOrdinalIndex() != PostItem.ORDINAL_INDEX_NONE;
		holder.index.setVisibility(showIndex ? View.VISIBLE : View.GONE);

		if (demandSet.selection == UiManager.Selection.THREADSHOT) {
			holder.bottomBarReplies.setVisibility(View.GONE);
			holder.bottomBarExpand.setVisibility(View.GONE);
			holder.bottomBarOpenThread.setVisibility(View.GONE);
		} else {
			int replyCount = configurationSet.getVisibleReplyCount(postItem);
			if (replyCount > 0) {
				holder.bottomBarReplies.setText(holder.itemView.getResources().getQuantityString
						(R.plurals.number_replies__format, replyCount, replyCount));
				holder.bottomBarReplies.setVisibility(View.VISIBLE);
			} else {
				holder.bottomBarReplies.setVisibility(View.GONE);
			}
			holder.bottomBarExpand.setVisibility(View.GONE);
			holder.bottomBarOpenThread.setVisibility(demandSet.showOpenThreadButton ? View.VISIBLE : View.GONE);
		}
		boolean resetLimit = true;
		if (configurationSet.mayCollapse && !configurationSet.postStateProvider.isExpanded(postNumber)) {
			int maxLines = Preferences.getPostMaxLines();
			if (maxLines > 0) {
				resetLimit = false;
				holder.comment.setLinesLimit(maxLines, holder.dimensions.commentAdditionalHeight);
			}
		}
		if (resetLimit) {
			holder.comment.setLinesLimit(0, 0);
		}
		holder.bottomBarExpand.setVisibility(View.GONE);
		holder.invalidateBottomBar();

		holder.bindHiddenThread(chan, postItem, configurationSet);
		holder.e444.bind(uiManager, postItem, configurationSet.chanName);
		bindPostViewSelection(viewHolder, postItem, configurationSet, demandSet.selection);
	}

	/** Selection changes must not restart attachments or replace the comment/its text selection. */
	public void bindPostViewSelection(RecyclerView.ViewHolder viewHolder, PostItem postItem,
			UiManager.ConfigurationSet configurationSet, UiManager.Selection selection) {
		PostViewHolder holder = (PostViewHolder) viewHolder;
		holder.selection = selection;
		boolean viewsEnabled = selection == UiManager.Selection.DISABLED;
		ChanConfiguration.Voting voting = Chan.get(configurationSet.chanName).configuration.safe()
				.obtainVoting(postItem.getBoardName());
		if (holder.activeVotingRow != null) holder.activeVotingRow.bindInteraction(postItem, voting, viewsEnabled);
		holder.e444.setInteractionEnabled(viewsEnabled);
		holder.thumbnail.setEnabled(viewsEnabled);
		holder.comment.setEnabled(viewsEnabled);
		holder.head.setEnabled(viewsEnabled);
		holder.bottomBarReplies.setEnabled(viewsEnabled);
		holder.bottomBarReplies.setClickable(viewsEnabled);
		holder.bottomBarExpand.setEnabled(viewsEnabled);
		holder.bottomBarExpand.setClickable(viewsEnabled);
		holder.bottomBarOpenThread.setEnabled(viewsEnabled);
		holder.bottomBarOpenThread.setClickable(viewsEnabled);
		holder.installBackground();
	}

	public void bindPostViewInvalidateComment(RecyclerView.ViewHolder viewHolder) {
		PostViewHolder holder = (PostViewHolder) viewHolder;
		holder.comment.invalidateAllSpans();
	}

	public void bindPostViewReloadAttachment(RecyclerView.ViewHolder viewHolder, AttachmentItem attachmentItem) {
		PostViewHolder holder = (PostViewHolder) viewHolder;
		List<AttachmentItem> attachmentItems = holder.getConfigurationSet().attachmentsFor(holder.getPostItem());
		AttachmentView attachmentView = null;
		if (attachmentItems != null) {
			int index = attachmentItems.indexOf(attachmentItem);
			if (index >= 0 && (index == 0 || Preferences.isAllAttachments())) {
				if (holder.attachmentViewCount >= 2) {
					for (int position : holder.getPostItem().getSoyjakPendingMediaPositions()) {
						if (position > index) break;
						index++;
					}
					attachmentView = holder.attachmentHolders.get(index).thumbnail;
				} else {
					attachmentView = holder.thumbnail;
				}
			}
		}
		if (attachmentView != null) {
			UiManager.ConfigurationSet configurationSet = holder.getConfigurationSet();
			Chan chan = Chan.get(configurationSet.chanName);
			if (attachmentItem.getHiddenImageKey() == null) {
				attachmentItem.startLoad(attachmentView, chan, true);
			} else {
				configurationSet.stackInstance.bindAttachment(attachmentItem, attachmentView, chan,
						!Preferences.isAllAttachments() && attachmentItems.size() > 1, false,
						configurationSet.isAttachmentCacheOnly());
			}
		}
	}

	public void bindPostHiddenView(RecyclerView.ViewHolder viewHolder,
			PostItem postItem, UiManager.ConfigurationSet configurationSet) {
		HiddenViewHolder holder = (HiddenViewHolder) viewHolder;
		holder.configure(postItem, configurationSet);
		holder.index.setText(postItem.getOrdinalIndexString());
		holder.number.setText("#" + postItem.getPostNumber());
		String description = postItem.getHideReason();
		if (description == null) {
			description = postItem.getSubjectOrComment();
		}
		holder.comment.setText(description);
		configurationSet.postStateProvider.setRead(postItem.getPostNumber());
	}

	private static int getPostBackgroundColor(Context context, UiManager.ConfigurationSet configurationSet) {
		ColorScheme colorScheme = ThemeEngine.getColorScheme(context);
		return configurationSet.isDialog ? colorScheme.dialogBackgroundColor : colorScheme.windowBackgroundColor;
	}

	private static SoyjakPendingMediaStorage.LocalImage findPendingImage(PostItem postItem, int position) {
		return SoyjakPendingMediaStorage.find(postItem.getBoardName(), postItem.getThreadNumber(),
				postItem.getPostNumber(), position, postItem.getSoyjakAttachmentSlotCount());
	}

	private static void bindPendingMedia(PostItem postItem, int position, UiManager.ConfigurationSet configurationSet,
			AttachmentView thumbnail, TextView attachmentInfo) {
		ImageLoader loader = ImageLoader.getInstance();
		loader.cancel(thumbnail);
		SoyjakPendingMediaStorage.LocalImage image = findPendingImage(postItem, position);
		boolean sfwMode = image != null && Preferences.isSfwMode();
		Uri uri = image != null && !sfwMode ? Uri.fromFile(image.file()) : null;
		String key = uri != null ? CacheManager.getInstance().getCachedFileKey(uri) : null;
		thumbnail.resetImage(key, AttachmentView.Overlay.PENDING_APPROVAL);
		thumbnail.setMediaResource(uri != null ? uri.toString() : null);
		thumbnail.setSfwMode(sfwMode);
		if (key != null) {
			loader.loadImage(Chan.get(configurationSet.chanName), uri, key, configurationSet.contextCacheOnly, thumbnail);
		}
		thumbnail.setOnClickListener(view -> {
			SoyjakPendingMediaStorage.LocalImage current = findPendingImage(postItem, position);
			if (current == null || Preferences.isSfwMode()) {
				SoyjakPendingMediaNotice.showInWindow(view);
			} else if (!configurationSet.fragmentManager.isStateSaved() &&
					configurationSet.fragmentManager.findFragmentByTag("soyjak-pending-image") == null) {
				GalleryOverlay.forSoyjakPendingImage(current, view).show(configurationSet.fragmentManager,
						"soyjak-pending-image");
			}
		});
		thumbnail.setOnLongClickListener(null);
		thumbnail.setLongClickable(false);
		CharSequence status = attachmentInfo.getResources().getText(R.string.soyjak_media_pending_approval);
		if (image != null) {
			String format = image.extension().toUpperCase(Locale.ROOT);
			if ("JPG".equals(format)) format = "JPEG";
			attachmentInfo.setText(format + " " + StringUtils.formatFileSize(image.file().length(), false) +
					"\n" + status);
		} else {
			attachmentInfo.setText(status);
		}
	}

	@SuppressLint("InflateParams")
	private void handlePostViewAttachments(PostViewHolder holder, List<AttachmentItem> attachmentItems) {
		PostItem postItem = holder.getPostItem();
		UiManager.ConfigurationSet configurationSet = holder.getConfigurationSet();
		Context context = uiManager.getContext();
		Chan chan = Chan.get(configurationSet.chanName);
		boolean archivePlaceholder = attachmentItems == null && postItem.getPost().hasArhivachHiddenMedia();
		List<Integer> pendingPositions = postItem.getSoyjakPendingMediaPositions();
		ViewGroup.LayoutParams thumbnailLayout = holder.thumbnail.getLayoutParams();
		int thumbnailHeight = archivePlaceholder || !pendingPositions.isEmpty()
				|| Preferences.getThumbnailsScale() != 1f
				? thumbnailLayout.width : ViewGroup.LayoutParams.MATCH_PARENT;
		if (thumbnailLayout.height != thumbnailHeight) {
			thumbnailLayout.height = thumbnailHeight;
			holder.thumbnail.setLayoutParams(thumbnailLayout);
		}
		int attachmentCount = attachmentItems != null ? attachmentItems.size() : 0;
		boolean showAll = Preferences.isAllAttachments();
		int size = (showAll ? attachmentCount : Math.min(1, attachmentCount)) + pendingPositions.size();
		if (size < 2 && holder.attachmentViewCount >= 2) {
			for (AttachmentHolder attachmentHolder : holder.attachmentHolders) {
				ImageLoader.getInstance().cancel(attachmentHolder.thumbnail);
				attachmentHolder.thumbnail.resetImage(null);
			}
		}
		if (archivePlaceholder) {
			ImageLoader.getInstance().cancel(holder.thumbnail);
			holder.thumbnail.resetImage(null, AttachmentView.Overlay.ARHIVACH_HIDDEN);
			holder.thumbnail.setMediaResource(null);
			holder.thumbnail.setSfwMode(false);
			holder.thumbnail.setOnClickListener(null);
			holder.thumbnail.setOnLongClickListener(null);
			holder.thumbnail.setClickable(false);
			holder.thumbnail.setLongClickable(false);
			holder.thumbnail.setVisibility(View.VISIBLE);
			holder.attachmentInfo.setSingleLine(false);
			holder.attachmentInfo.setMaxLines(2);
			holder.attachmentInfo.setText(R.string.arhivach_hidden_image);
			holder.attachmentInfo.setVisibility(View.VISIBLE);
			holder.attachments.setVisibility(View.GONE);
			holder.attachmentViewCount = 1;
		} else if (size > 0) {
			if (size >= 2) {
				ImageLoader.getInstance().cancel(holder.thumbnail);
				holder.thumbnail.resetImage(null);
				holder.thumbnail.setVisibility(View.GONE);
				holder.attachmentInfo.setText("");
				holder.attachmentInfo.setVisibility(View.GONE);
				ArrayList<AttachmentHolder> attachmentHolders = holder.attachmentHolders;
				if (attachmentHolders == null) {
					attachmentHolders = new ArrayList<>();
					holder.attachmentHolders = attachmentHolders;
				}
				int holders = attachmentHolders.size();
				if (holders < size) {
					int postBackgroundColor = getPostBackgroundColor(uiManager.getContext(), configurationSet);
					float thumbnailsScale = Preferences.getThumbnailsScale();
					float textScale = Preferences.getMetadataTextScale();
					for (int i = holders; i < size; i++) {
						View view = LayoutInflater.from(context).inflate(R.layout.list_item_post_attachment, null);
						AttachmentHolder attachmentHolder = new AttachmentHolder();
						attachmentHolder.container = view;
						attachmentHolder.thumbnail = view.findViewById(R.id.thumbnail);
						attachmentHolder.attachmentInfo = view.findViewById(R.id.attachment_info);
						attachmentHolder.thumbnail.setDrawTouching(true);
						attachmentHolder.thumbnail.setPostVideoStyle(true);
						attachmentHolder.thumbnail.applyRoundedCorners(postBackgroundColor);
						attachmentHolder.attachmentInfo.getLayoutParams().width =
								holder.dimensions.multipleAttachmentInfoWidth;
						ViewGroup.LayoutParams thumbnailLayoutParams = attachmentHolder.thumbnail.getLayoutParams();
						if (thumbnailsScale != 1f) {
							thumbnailLayoutParams.width = (int) (holder.dimensions.thumbnailWidth * thumbnailsScale);
							thumbnailLayoutParams.height = thumbnailLayoutParams.width;
						} else {
							thumbnailLayoutParams.width = holder.dimensions.thumbnailWidth;
							thumbnailLayoutParams.height = holder.dimensions.thumbnailWidth;
						}
						if (textScale != 1f) {
							ViewUtils.applyScaleSize(textScale, attachmentHolder.attachmentInfo);
						}
						attachmentHolders.add(attachmentHolder);
						holder.attachments.addView(view);
					}
				}
				boolean sfwMode = Preferences.isSfwMode();
				int row = 0;
				int attachmentIndex = 0;
				int pendingIndex = 0;
				for (int position = 0; row < size; position++) {
					boolean pending = pendingIndex < pendingPositions.size() && pendingPositions.get(pendingIndex) == position;
					if (!pending && !showAll && attachmentIndex > 0) {
						attachmentIndex++;
						continue;
					}
					AttachmentHolder attachmentHolder = attachmentHolders.get(row++);
					if (pending) {
						pendingIndex++;
						bindPendingMedia(postItem, position, configurationSet,
								attachmentHolder.thumbnail, attachmentHolder.attachmentInfo);
					} else {
						AttachmentItem attachmentItem = attachmentItems.get(attachmentIndex);
						boolean group = !showAll && attachmentCount > 1;
						configurationSet.stackInstance.bindAttachment(attachmentItem, attachmentHolder.thumbnail, chan,
								group, false, configurationSet.isAttachmentCacheOnly());
						attachmentHolder.thumbnailClickListener.update(attachmentIndex++, group, configurationSet.isDialog
								? GalleryOverlay.NavigatePostMode.MANUALLY : GalleryOverlay.NavigatePostMode.ENABLED);
						attachmentHolder.thumbnailLongClickListener.update(attachmentItem);
						attachmentHolder.thumbnail.setOnClickListener(attachmentHolder.thumbnailClickListener);
						attachmentHolder.thumbnail.setOnLongClickListener(attachmentHolder.thumbnailLongClickListener);
						attachmentHolder.thumbnail.setSfwMode(sfwMode);
						attachmentHolder.attachmentInfo.setText(group
								? PostItem.getAttachmentsDescription(attachmentItems,
										context.getResources(), AttachmentItem.FormatMode.THREE_LINES)
								: attachmentItem.getDescription(AttachmentItem.FormatMode.THREE_LINES));
					}
					attachmentHolder.container.setVisibility(View.VISIBLE);
				}
				for (int i = size; i < holders; i++) {
					AttachmentHolder attachmentHolder = attachmentHolders.get(i);
					ImageLoader.getInstance().cancel(attachmentHolder.thumbnail);
					attachmentHolder.thumbnail.resetImage(null);
					attachmentHolder.attachmentInfo.setText("");
					attachmentHolder.container.setVisibility(View.GONE);
				}
				holder.attachments.setVisibility(View.VISIBLE);
				holder.attachmentViewCount = size;
			} else {
				if (!pendingPositions.isEmpty()) {
					holder.attachmentInfo.setSingleLine(false);
					holder.attachmentInfo.setMaxLines(3);
					bindPendingMedia(postItem, pendingPositions.get(0), configurationSet,
							holder.thumbnail, holder.attachmentInfo);
				} else {
					holder.attachmentInfo.setSingleLine(true);
					AttachmentItem attachmentItem = attachmentItems.get(0);
					configurationSet.stackInstance.bindAttachment(attachmentItem, holder.thumbnail, chan,
							attachmentCount > 1, false, configurationSet.isAttachmentCacheOnly());
					holder.thumbnailClickListener.update(0, true, configurationSet.isDialog
							? GalleryOverlay.NavigatePostMode.MANUALLY : GalleryOverlay.NavigatePostMode.ENABLED);
					holder.thumbnailLongClickListener.update(attachmentItem);
					holder.thumbnail.setOnClickListener(holder.thumbnailClickListener);
					holder.thumbnail.setOnLongClickListener(holder.thumbnailLongClickListener);
					holder.thumbnail.setSfwMode(Preferences.isSfwMode());
					holder.attachmentInfo.setText(PostItem.getAttachmentsDescription(attachmentItems,
							context.getResources(), AttachmentItem.FormatMode.LONG));
				}
				holder.thumbnail.setVisibility(View.VISIBLE);
				holder.attachmentInfo.setVisibility(View.VISIBLE);
				holder.attachments.setVisibility(View.GONE);
				holder.attachmentViewCount = 1;
			}
		} else {
			ImageLoader.getInstance().cancel(holder.thumbnail);
			holder.thumbnail.resetImage(null);
			holder.thumbnail.setVisibility(View.GONE);
			holder.attachmentInfo.setText("");
			holder.attachmentInfo.setVisibility(View.GONE);
			holder.attachments.setVisibility(View.GONE);
			holder.attachmentViewCount = 1;
		}
	}

	private void handlePostViewIcons(PostViewHolder holder) {
		PostItem postItem = holder.getPostItem();
		UiManager.ConfigurationSet configurationSet = holder.getConfigurationSet();
		Context context = uiManager.getContext();
		Chan chan = Chan.get(configurationSet.chanName);
		List<Post.Icon> icons = postItem.getIcons();
		if (!icons.isEmpty() && Preferences.isDisplayIcons()) {
			if (holder.badgeImages == null) {
				holder.badgeImages = new ArrayList<>();
			}
			int count = holder.badgeImages.size();
			int add = icons.size() - count;
			// Create more image views for icons
			if (add > 0) {
				View anchorView = count > 0 ? holder.badgeImages.get(count - 1) : holder.index;
				int anchorIndex = holder.head.indexOfChild(anchorView) + 1;
				float density = ResourceUtils.obtainDensity(context);
				int size = (int) (12f * density);
				float textScale = Preferences.getMetadataTextScale();
				for (int i = 0; i < add; i++) {
					ImageView imageView = new ImageView(context);
					holder.head.addView(imageView, anchorIndex + i, new ViewGroup.LayoutParams(size, size));
					if (textScale != 1f) {
						ViewUtils.applyScaleSize(textScale, imageView);
					}
					holder.badgeImages.add(imageView);
				}
			}
			for (int i = 0; i < holder.badgeImages.size(); i++) {
				ImageView imageView = holder.badgeImages.get(i);
				if (i < icons.size()) {
					imageView.setVisibility(View.VISIBLE);
					if (com.mishiranu.dashchan.widget.CompactDialogUi.isEnabled()) {
						imageView.setContentDescription(icons.get(i).title);
						imageView.setFocusable(true);
						imageView.setOnClickListener(view -> showPostStatusDescription(holder, true, view));
						imageView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
						androidx.core.view.ViewCompat.replaceAccessibilityAction(imageView,
								androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat.ACTION_CLICK,
								context.getString(R.string.compact_show_post_statuses),
								(view, args) -> { showPostStatusDescription(holder, true, view); return true; });
					} else {
						androidx.core.view.ViewCompat.removeAccessibilityAction(imageView, android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
						imageView.setContentDescription(null); imageView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_AUTO);
						imageView.setOnClickListener(null); imageView.setClickable(false); imageView.setFocusable(false);
					}
					Uri uri = icons.get(i).uri;
					if (uri != null) {
						uri = uri.isRelative() ? chan.locator.convert(uri) : uri;
						ImageLoader.getInstance().loadImage(chan, uri, configurationSet.contextCacheOnly, imageView);
					} else {
						ImageLoader.getInstance().cancel(imageView);
						imageView.setTag(null);
						imageView.setImageDrawable(null);
					}
				} else {
					ImageLoader.getInstance().cancel(imageView);
					imageView.setVisibility(View.GONE);
				}
			}
		} else if (holder.badgeImages != null) {
			for (ImageView imageView : holder.badgeImages) {
				imageView.setTag(null);
				imageView.setVisibility(View.GONE);
			}
		}
	}

	private CharSequence makeHighlightedText(Collection<String> highlightText, CharSequence text) {
		if (!highlightText.isEmpty() && text != null) {
			Locale locale = Locale.getDefault();
			SpannableString spannable = new SpannableString(text);
			String searchable = text.toString().toLowerCase(locale);
			ColorScheme colorScheme = ThemeEngine.getColorScheme(uiManager.getContext());
			for (String highlight : highlightText) {
				highlight = highlight.toLowerCase(locale);
				int textIndex = -1;
				while ((textIndex = searchable.indexOf(highlight, textIndex + 1)) >= 0) {
					spannable.setSpan(new BackgroundColorSpan(colorScheme.highlightTextColor),
							textIndex, textIndex + highlight.length(), SpannableString.SPAN_EXCLUSIVE_EXCLUSIVE);
				}
				text = spannable;
			}
		}
		return text;
	}

	boolean handlePostForDoubleClick(final View view) {
		final PostViewHolder holder = ListViewUtils.getViewHolder(view, PostViewHolder.class);
		if (holder != null) {
			if (holder.comment.getVisibility() != View.VISIBLE || holder.comment.isSelectionMode()) {
				return false;
			}
			long t = SystemClock.elapsedRealtime();
			long timeout = holder.comment.getPreferredDoubleTapTimeout();
			if (t - holder.lastCommentClick > timeout) {
				holder.lastCommentClick = t;
			} else {
				final RecyclerView recyclerView = (RecyclerView) view.getParent();
				final int position = recyclerView.getChildAdapterPosition(view);
				holder.comment.startSelection();
				int padding = holder.comment.getSelectionPadding();
				if (padding > 0) {
					final int listHeight = recyclerView.getHeight() - recyclerView.getPaddingTop() -
							recyclerView.getPaddingBottom();
					recyclerView.post(() -> {
						int end = holder.comment.getSelectionEnd();
						if (end >= 0) {
							Layout layout = holder.comment.getLayout();
							int line = layout.getLineForOffset(end);
							int count = layout.getLineCount();
							if (count - line <= 4) {
								((LinearLayoutManager) recyclerView.getLayoutManager())
										.scrollToPositionWithOffset(position, listHeight - view.getHeight());
							}
						}
					});
				}
			}
			return true;
		} else {
			return false;
		}
	}

	private final View.OnClickListener repliesBlockClickListener = new View.OnClickListener() {
		@Override
		public void onClick(View v) {
			PostViewHolder holder = ListViewUtils.getViewHolder(v, PostViewHolder.class);
			uiManager.dialog().displayReplies(holder.getConfigurationSet(), holder.getPostItem());
		}
	};

	private final View.OnClickListener threadLinkBlockClickListener = new View.OnClickListener() {
		@Override
		public void onClick(View v) {
			PostViewHolder holder = ListViewUtils.getViewHolder(v, PostViewHolder.class);
			PostItem postItem = holder.getPostItem();
			PostNumber postNumber = postItem.isOriginalPost() ? null : postItem.getPostNumber();
			uiManager.navigator().navigatePosts(holder.getConfigurationSet().chanName, postItem.getBoardName(),
					postItem.getThreadNumber(), postNumber, null);
		}
	};

	private final View.OnClickListener threadShowOriginalPostClickListener = new View.OnClickListener() {
		@Override
		public void onClick(View v) {
			ThreadViewHolder holder = ListViewUtils.getViewHolder(v, ThreadViewHolder.class);
			uiManager.dialog().displayThread(holder.getConfigurationSet(), holder.getPostItem());
		}
	};

	private final View.OnTouchListener headContentTouchListener = new View.OnTouchListener() {
		private static final int TYPE_NONE = 0;
		private static final int TYPE_BADGES = 1;
		private static final int TYPE_STATES = 2;

		private int type;
		private float startX, startY;
		private View touchedAnchor;

		@SuppressLint("ClickableViewAccessibility")
		@Override
		public boolean onTouch(View v, MotionEvent event) {
			switch (event.getAction()) {
				case MotionEvent.ACTION_DOWN: {
					type = TYPE_NONE; touchedAnchor = null;
					float x = event.getX();
					float y = event.getY();
					PostViewHolder holder = ListViewUtils.getViewHolder(v, PostViewHolder.class);
					LinebreakLayout head = holder.head;
					for (int i = 0; i < head.getChildCount(); i++) {
						View child = head.getChildAt(i);
						if (child.getVisibility() == View.VISIBLE) {
							int width = child.getWidth();
							int height = child.getHeight();
							int radius = (int) (Math.sqrt(Math.pow(width, 2) + Math.pow(height, 2)) / 2f);
							int centerX = child.getLeft() + child.getWidth() / 2;
							int centerY = child.getTop() + child.getHeight() / 2;
							int distance = (int) (Math.sqrt(Math.pow(centerX - x, 2) + Math.pow(centerY - y, 2)) / 2f);
							if (distance <= radius * 3 / 2) {
								startX = x;
								startY = y;
								// noinspection SuspiciousMethodCalls
								if (holder.badgeImages != null && holder.badgeImages.contains(child)) {
									type = TYPE_BADGES; touchedAnchor = child;
									return true;
								}
								// noinspection SuspiciousMethodCalls
								if (Arrays.asList(holder.stateImages).contains(child)) {
									type = TYPE_STATES; touchedAnchor = child;
									return true;
								}
							}
						}
					}
					break;
				}
				case MotionEvent.ACTION_UP: {
					if (type != TYPE_NONE) {
						Context context = uiManager.getContext();
						PostViewHolder holder = ListViewUtils.getViewHolder(v, PostViewHolder.class);
						int touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
						if (Math.abs(event.getX() - startX) <= touchSlop &&
								Math.abs(event.getY() - startY) <= touchSlop) {
							showPostStatusDescription(holder, type == TYPE_BADGES, touchedAnchor);
						}
						type = TYPE_NONE; touchedAnchor = null;
						return true;
					}
					break;
				}
				case MotionEvent.ACTION_CANCEL: {
					type = TYPE_NONE; touchedAnchor = null;
					break;
				}
			}
			return false;
		}
	};


	private void showPostStatusDescription(PostViewHolder holder, boolean badges, View anchor) {
		if (holder == null || !holder.itemView.isAttachedToWindow() || !holder.itemView.isShown()) return;
		PostItem postItem = holder.getPostItem();
		UiManager.ConfigurationSet configurationSet = holder.getConfigurationSet();
		if (postItem == null || configurationSet == null || configurationSet.fragmentManager.isDestroyed()) return;
		ArrayList<DialogUnit.IconData> icons = new ArrayList<>();
		if (badges) {
			Chan chan = Chan.get(configurationSet.chanName);
			for (Post.Icon postIcon : postItem.getIcons()) {
				Uri uri = postIcon.uri;
				if (uri != null && uri.isRelative()) uri = chan.locator.convert(uri);
				icons.add(new DialogUnit.IconData(postIcon.title, uri));
			}
		} else {
			for (int i = 0; i < PostState.POST_ITEM_STATES.size(); i++) {
				if (holder.stateImages[i].getVisibility() == View.VISIBLE) {
					PostState state = PostState.POST_ITEM_STATES.get(i);
					String title = postStatusTitle(state, postItem, holder.bumpLimitReached);
					icons.add(new DialogUnit.IconData(title, state.iconAttrResId));
				}
			}
		}
		if (!icons.isEmpty()) uiManager.dialog().showPostDescriptionDialog(configurationSet.fragmentManager,
				icons, configurationSet.chanName, null, anchor, holder.itemView);
	}

	private String postStatusTitle(PostState state, PostItem postItem, boolean bumpLimitReached) {
		Context context = uiManager.getContext();
		if (state == PostState.SAGE && bumpLimitReached) {
			return context.getString(R.string.compact_bump_limit);
		}
		return state.titleProvider.get(context, postItem);
	}

	private enum PostState {
		USER_POST(R.attr.iconPostUserPost, R.string.my_post,
				data -> Preferences.isShowMyPosts() && data.configurationSet.postStateProvider
						.isUserPost(data.postItem.getPostNumber())),
		ORIGINAL_POSTER(R.attr.iconPostOriginalPoster, R.string.original_poster,
				data -> data.postItem.isOriginalPoster()),
		SAGE(R.attr.iconPostSage, R.string.doesnt_bring_up_thread,
				data -> data.postItem.isSage() || data.bumpLimitReached),
		EMAIL(R.attr.iconPostEmail,
				(context, postItem) -> {
					String email = postItem.getEmail();
					if (email != null && email.startsWith("mailto:")) {
						email = email.substring(7);
					}
					return email;
				},
				data -> !StringUtils.isEmpty(data.postItem.getEmail())),
		STICKY(R.attr.iconPostSticky, R.string.sticky_thread, data -> data.postItem.isSticky()),
		CLOSED(R.attr.iconPostClosed, R.string.thread_is_closed, data -> data.postItem.isClosed()),
		CYCLICAL(R.attr.iconPostCyclical, R.string.cyclical_thread, data -> data.postItem.isCyclical()),
		WARNED(R.attr.iconPostWarned, R.string.user_is_warned, data -> data.postItem.isPosterWarned()),
		BANNED(R.attr.iconPostBanned, R.string.user_is_banned, data -> data.postItem.isPosterBanned());

		public interface TitleProvider {
			String get(Context context, PostItem postItem);
		}

		public interface Predicate {
			class Data {
				public final PostItem postItem;
				public final UiManager.ConfigurationSet configurationSet;
				public final boolean bumpLimitReached;

				public Data(PostItem postItem, UiManager.ConfigurationSet configurationSet, boolean bumpLimitReached) {
					this.postItem = postItem;
					this.configurationSet = configurationSet;
					this.bumpLimitReached = bumpLimitReached;
				}
			}

			boolean apply(Data data);
		}

		public static final List<PostState> POST_ITEM_STATES = Arrays
				.asList(USER_POST, ORIGINAL_POSTER, SAGE, EMAIL, STICKY, CLOSED, CYCLICAL, WARNED, BANNED);

		public static final List<PostState> THREAD_ITEM_STATES = Arrays
				.asList(SAGE, STICKY, CLOSED, CYCLICAL);

		public final int iconAttrResId;
		public final TitleProvider titleProvider;
		public final Predicate predicate;

		PostState(int iconAttrResId, int titleResId, Predicate predicate) {
			this(iconAttrResId, (c, p) -> c.getString(titleResId), predicate);
		}

		PostState(int iconAttrResId, TitleProvider titleProvider, Predicate predicate) {
			this.iconAttrResId = iconAttrResId;
			this.titleProvider = titleProvider;
			this.predicate = predicate;
		}
	}

	private class AttachmentHolder {
		public AttachmentView thumbnail;
		public final UiManager.ThumbnailClickListener thumbnailClickListener;
		public final UiManager.ThumbnailLongClickListener thumbnailLongClickListener;

		public View container;
		public TextView attachmentInfo;

		public AttachmentHolder() {
			thumbnailClickListener = uiManager.interaction().createThumbnailClickListener();
			thumbnailLongClickListener = uiManager.interaction().createThumbnailLongClickListener();
		}
	}

	private static CardView createCardLayout(ViewGroup parent) {
		ThemeEngine.Theme theme = ThemeEngine.getTheme(parent.getContext());
		CardView cardView = new CardView(parent.getContext());
		cardView.setBackgroundColor(WallpaperManager.applyCardOpacity(theme.card));
		FrameLayout content = new FrameLayout(cardView.getContext());
		ViewUtils.setSelectableItemBackground(content);
		cardView.addView(content, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		cardView.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT));
		return cardView;
	}

	private static void fillStateImages(ViewGroup parent, int anchorIndex,
			ImageView[] images, List<PostState> states, float topDp, float startDp, float endDp) {
		float density = ResourceUtils.obtainDensity(parent);
		int size = (int) (12f * density + 0.5f);
		int top = (int) (topDp * density + 0.5f);
		int start = (int) (startDp * density + 0.5f);
		int end = (int) (endDp * density + 0.5f);
		boolean rtl = parent.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
		int left = rtl ? end : start;
		int right = rtl ? start : end;
		int[] attrs = new int[states.size()];
		for (int i = 0; i < attrs.length; i++) {
			attrs[i] = states.get(i).iconAttrResId;
		}
		TypedArray typedArray = parent.getContext().obtainStyledAttributes(attrs);
		for (int i = 0; i < images.length; i++) {
			ImageView imageView = new ImageView(parent.getContext());
			imageView.setImageDrawable(typedArray.getDrawable(i));
			parent.addView(imageView, anchorIndex + i, new ViewGroup.LayoutParams(size, size));
			ViewGroup.LayoutParams layoutParams = imageView.getLayoutParams();
			if (layoutParams instanceof ViewGroup.MarginLayoutParams) {
				ViewGroup.MarginLayoutParams marginLayoutParams = (ViewGroup.MarginLayoutParams) layoutParams;
				marginLayoutParams.topMargin = top;
				marginLayoutParams.leftMargin = left;
				marginLayoutParams.rightMargin = right;
			}
			images[i] = imageView;
		}
		typedArray.recycle();
		if (images.length > 0) {
			ColorStateList tint = ColorStateList.valueOf(ThemeEngine.getTheme(images[0].getContext()).meta);
			for (ImageView image : images) {
				image.setImageTintList(tint);
			}
		}
	}

	private static class Lazy<T> {
		public interface Provider<T> {
			T createLazy();
		}

		private T data;

		public T get(Provider<T> provider) {
			if (data == null) {
				data = provider.createLazy();
			}
			return data;
		}
	}

	private static class BasePostViewHolder extends RecyclerView.ViewHolder
			implements UiManager.Holder, ListViewUtils.ClickCallback<Void, BasePostViewHolder> {
		private WeakReference<PostItem> postItem;
		private WeakReference<UiManager.ConfigurationSet> configurationSet;

		public BasePostViewHolder(View itemView) {
			super(itemView);
		}

		protected void onConfigure(PostItem postItem, UiManager.ConfigurationSet configurationSet) {}

		public final void configure(PostItem postItem, UiManager.ConfigurationSet configurationSet) {
			this.postItem = new WeakReference<>(postItem);
			this.configurationSet = new WeakReference<>(configurationSet);
			onConfigure(postItem, configurationSet);
		}

		@Override
		public final PostItem getPostItem() {
			return Objects.requireNonNull(postItem.get());
		}

		@Override
		public final UiManager.ConfigurationSet getConfigurationSet() {
			return Objects.requireNonNull(configurationSet.get());
		}

		private void sendVote(UiManager uiManager, boolean like) {
			PostItem item = postItem != null ? postItem.get() : null;
			UiManager.ConfigurationSet configuration = configurationSet != null ? configurationSet.get() : null;
			if (item != null && configuration != null) {
				uiManager.dialog().performSendVotePost(configuration.fragmentManager,
						item.getChanName(), item, like);
			}
		}

		@Override
		public final boolean onItemClick(BasePostViewHolder holder, int position, Void item, boolean longClick) {
			return getConfigurationSet().clickCallback.onItemClick(holder, position, getPostItem(), longClick);
		}
	}

	private static final class VotingRow {
		final View view;
		final TextView like;
		final TextView score;
		final TextView dislike;
		final boolean onechanStyle;

		VotingRow(View view, BasePostViewHolder holder, UiManager uiManager, boolean onechanStyle) {
			this.view = view;
			this.onechanStyle = onechanStyle;
			like = view.findViewById(R.id.vote_like);
			score = view.findViewById(R.id.vote_score);
			dislike = view.findViewById(R.id.vote_dislike);
			like.setTextColor(VOTE_LIKE_COUNT_COLOR);
			dislike.setTextColor(VOTE_DISLIKE_COLOR);
			if (onechanStyle) {
				score.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
				score.setTextColor(ThemeEngine.getTheme(view.getContext()).post);
				ViewUtils.applyScaleSize(Preferences.getMetadataTextScale(), score);
			}
			like.setOnClickListener(v -> holder.sendVote(uiManager, true));
			dislike.setOnClickListener(v -> holder.sendVote(uiManager, false));
		}

		void bindContent(PostItem postItem, boolean singleScore) {
			Context context = view.getContext();
			int likes = postItem.getLikes();
			int dislikes = postItem.getDislikes();
			score.setVisibility(singleScore ? View.VISIBLE : View.GONE);
			if (singleScore) {
				int rating = likes - dislikes;
				String value = Integer.toString(rating);
				score.setText(onechanStyle ? value.replace('-', '−') : value);
				score.setContentDescription(context.getString(R.string.onechan_rating_value, rating));
			}
			like.setText(singleScore ? null : Integer.toString(likes));
			dislike.setText(singleScore ? null : Integer.toString(dislikes));
			String likeLabel = context.getString(R.string.vote_like);
			String dislikeLabel = context.getString(R.string.vote_dislike);
			like.setContentDescription(singleScore ? likeLabel : likeLabel + ": " + likes);
			dislike.setContentDescription(singleScore ? dislikeLabel : dislikeLabel + ": " + dislikes);
			view.setVisibility(View.VISIBLE);
		}

		void bindInteraction(PostItem postItem, ChanConfiguration.Voting voting, boolean viewsEnabled) {
			boolean voteEnabled = viewsEnabled && !postItem.isDeleted() && voting != null
					&& (!postItem.hasSubmittedVote() || voting.allowVoteChange);
			like.setEnabled(voteEnabled);
			dislike.setEnabled(voteEnabled);
			int inactiveColor = ThemeEngine.getTheme(view.getContext()).base == ThemeEngine.Theme.Base.DARK
					? VOTE_ICON_DARK_COLOR : VOTE_ICON_LIGHT_COLOR;
			boolean submittedLike = postItem.hasSubmittedVote() && postItem.isSubmittedVoteLike();
			boolean submittedDislike = postItem.hasSubmittedVote() && !postItem.isSubmittedVoteLike();
			int upColor = VOTE_LIKE_ACTIVE_COLOR, downColor = VOTE_DISLIKE_COLOR;
			if (onechanStyle) {
				ThemeEngine.Theme theme = ThemeEngine.getTheme(view.getContext());
				int surface = OpaqueColors.over(view instanceof OnechanCardFooter ? theme.card : theme.thread, theme.window);
				boolean dark = theme.base == ThemeEngine.Theme.Base.DARK;
				upColor = view.getContext().getColor(dark ? R.color.onechan_card_like_dark : R.color.onechan_card_like_light);
				downColor = view.getContext().getColor(dark ? R.color.onechan_card_dislike_dark : R.color.onechan_card_dislike_light);
				inactiveColor = OpaqueColors.readable(theme.meta, surface, 3, OpaqueColors.Policy.INTERFACE_COMPATIBILITY);
				upColor = OpaqueColors.readable(upColor, surface, 3, OpaqueColors.Policy.INTERFACE_COMPATIBILITY);
				downColor = OpaqueColors.readable(downColor, surface, 3, OpaqueColors.Policy.INTERFACE_COMPATIBILITY);
				like.setSelected(submittedLike);
				dislike.setSelected(submittedDislike);
			}
			like.setCompoundDrawableTintList(ColorStateList.valueOf(submittedLike ? upColor : inactiveColor));
			dislike.setCompoundDrawableTintList(ColorStateList.valueOf(submittedDislike ? downColor : inactiveColor));
			like.setAlpha(1f);
			dislike.setAlpha(1f);
		}
	}

	private static class ThreadViewHolder extends BasePostViewHolder {
		private boolean attachmentPreviewCacheOnly;
		private final CardView cardView;
		public final AttachmentView thumbnail;
		public final TextView subject;
		public final TextView comment;
		public final ThreadDescriptionView description;
		public final boolean descriptionToEnd;
		public final ImageView[] stateImages;
		public final View threadContent;
		public final View showOriginalPost;
		private ImageLoader.Target affiliationTarget;
		private ImageView[] footerStates;
		private ViewGroup footerMeta;
		private TextView footerReplies;
		private VotingRow votingRow;

		public final UiManager.ThumbnailClickListener thumbnailClickListener;
		public final UiManager.ThumbnailLongClickListener thumbnailLongClickListener;

		public ThreadViewHolder(ViewGroup parent, UiManager uiManager, ThreadViewType threadViewType) {
			super(threadViewType != ThreadViewType.LIST ? createCardLayout(parent)
					: LayoutInflater.from(parent.getContext()).inflate(R.layout.list_item_thread, parent, false));

			if (threadViewType != ThreadViewType.LIST) {
				cardView = (CardView) itemView;
				ViewGroup cardContent = (ViewGroup) cardView.getChildAt(0);
				LayoutInflater inflater = LayoutInflater.from(itemView.getContext());
				inflater.inflate(threadViewType == ThreadViewType.CELL ? R.layout.list_item_thread_cell
						: R.layout.list_item_thread_card, cardContent);
				ListViewUtils.bind(this, cardContent, true, null, this);
			} else {
				cardView = null;
				ViewUtils.setSelectableItemBackground(itemView);
				ListViewUtils.bind(this, itemView, true, null, this);
			}

			thumbnail = itemView.findViewById(R.id.thumbnail);
			subject = itemView.findViewById(R.id.subject);
			comment = itemView.findViewById(R.id.comment);
			description = itemView.findViewById(R.id.thread_description);
			threadContent = itemView.findViewById(R.id.thread_content);
			ViewGroup showOriginalPost = itemView.findViewById(R.id.show_original_post);
			this.showOriginalPost = showOriginalPost;
			(threadViewType == ThreadViewType.CELL ? description : showOriginalPost)
					.setOnClickListener(uiManager.view().threadShowOriginalPostClickListener);

			thumbnailClickListener = uiManager.interaction().createThumbnailClickListener();
			thumbnailLongClickListener = uiManager.interaction().createThumbnailLongClickListener();

			float density = ResourceUtils.obtainDensity(itemView);
			float textScale = Preferences.getMetadataTextScale();
			ViewUtils.applyScaleSize(Preferences.getTextScale(), comment);
			ViewUtils.applyScaleSize(Preferences.getSubjectTextScale(), subject);
			int descriptionSpacingDp = 8;
			thumbnail.setDrawTouching(true);
			description.setTextColor(ThemeEngine.getTheme(description.getContext()).meta);
			description.setTextSizeSp(11f * textScale);
			description.setSpacing((int) (descriptionSpacingDp * density));
			boolean descriptionToEnd;
			if (threadViewType == ThreadViewType.CELL) {
				thumbnail.setFitSquare(true);
				stateImages = null;
				descriptionToEnd = true;
			} else {
				stateImages = new ImageView[PostState.THREAD_ITEM_STATES.size()];
				fillStateImages(showOriginalPost, threadViewType == ThreadViewType.CARD ? 1 : 0,
						stateImages, PostState.THREAD_ITEM_STATES, 0.5f,
						threadViewType == ThreadViewType.CARD ? descriptionSpacingDp : 0,
						threadViewType == ThreadViewType.CARD ? 0 : descriptionSpacingDp);
				ViewGroup.MarginLayoutParams thumbnailLayoutParams =
						(ViewGroup.MarginLayoutParams) thumbnail.getLayoutParams();
				ViewUtils.applyScaleSize(textScale, stateImages);
				if (ResourceUtils.isTablet(itemView.getResources().getConfiguration()) &&
						threadViewType == ThreadViewType.CARD) {
					descriptionToEnd = false;
					int thumbnailSize = (int) (72f * density);
					thumbnailLayoutParams.width = thumbnailSize;
					thumbnailLayoutParams.height = thumbnailSize;
					int descriptionPaddingLeft = thumbnailSize + thumbnailLayoutParams.leftMargin +
							thumbnailLayoutParams.rightMargin;
					description.setPadding(descriptionPaddingLeft, description.getPaddingTop(),
							description.getPaddingRight(), description.getPaddingBottom());
					comment.setMaxLines(8);
				} else {
					descriptionToEnd = threadViewType != ThreadViewType.LIST;
					comment.setMaxLines(6);
				}
				float thumbnailsScale = Preferences.getThumbnailsScale();
				if (thumbnailsScale != 1f) {
					thumbnailLayoutParams.width = (int) (thumbnailLayoutParams.width * thumbnailsScale);
					thumbnailLayoutParams.height = (int) (thumbnailLayoutParams.height * thumbnailsScale);
				}
			}
			this.descriptionToEnd = descriptionToEnd;
			description.setToEnd(descriptionToEnd);
		}

		@Override
		protected void onConfigure(PostItem postItem, UiManager.ConfigurationSet configurationSet) {
			int thumbnailBackground = cardView != null ? cardView.getBackgroundColor()
					: getPostBackgroundColor(itemView.getContext(), configurationSet);
			thumbnail.applyRoundedCorners(thumbnailBackground);
		}

		private void bindCardFooter(PostItem item, String sourceLabel, UiManager uiManager) {
			Context c = itemView.getContext();
			if (footerMeta == null) {
				footerMeta = votingRow.view.findViewById(R.id.onechan_card_meta);
				footerReplies = footerMeta.findViewById(R.id.onechan_card_replies);
				footerReplies.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
				ThemeEngine.Theme theme = ThemeEngine.getTheme(c);
				footerReplies.setTextColor(theme.meta);
				ViewUtils.applyScaleSize(Preferences.getMetadataTextScale(), footerReplies);
				footerStates = new ImageView[stateImages.length];
				fillStateImages(footerMeta, 1, footerStates, PostState.THREAD_ITEM_STATES, 0, 6, 0);
				int size = Math.round(14 * ResourceUtils.obtainDensity(footerMeta));
				for (ImageView icon : footerStates) {
					ViewGroup.LayoutParams lp = icon.getLayoutParams();
					lp.height = lp.width = size;
					icon.setLayoutParams(lp);
					icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
				}
				footerMeta.setOnClickListener(uiManager.view().threadShowOriginalPostClickListener);
			}
			int count = item.getThreadPostsCount() - 1;
			String replies = count >= 0 ? c.getResources().getQuantityString(R.plurals.number_replies__format, count, count)
					: c.getString(R.string.no_information);
			String prefix = StringUtils.isEmpty(sourceLabel) ? "" : sourceLabel + " · ";
			footerReplies.setText(prefix + replies.toUpperCase(Locale.getDefault()));
			StringBuilder accessible = new StringBuilder(prefix).append(replies);
			for (int i = 0; i < footerStates.length; i++) {
				int visible = stateImages[i].getVisibility();
				footerStates[i].setVisibility(visible);
				if (visible == View.VISIBLE) {
					accessible.append(", ").append(PostState.THREAD_ITEM_STATES.get(i).titleProvider.get(c, item));
				}
			}
			footerMeta.setContentDescription(accessible.toString());
		}

		private void bindAffiliation(Chan chan) {
			PostItem item = getPostItem();
			List<Post.Icon> icons = item.getIcons();
			Post.Icon icon = chan.configuration instanceof OnechanChanConfiguration
					&& Preferences.isDisplayIcons() && !icons.isEmpty()
					&& !item.getHideState().hidden && subject.getVisibility() == View.VISIBLE ? icons.get(0) : null;
			Uri uri = icon != null ? icon.uri : null;
			if (uri == null && affiliationTarget == null) return;
			ImageLoader loader = ImageLoader.getInstance();
			if (affiliationTarget != null) loader.cancel(affiliationTarget);
			subject.setCompoundDrawablesRelative(null, null, null, null);
			subject.setContentDescription(uri != null ? subject.getText() + ", " + icon.title : null);
			if (uri == null) return;
			if (affiliationTarget == null) {
				float density = ResourceUtils.obtainDensity(subject);
				int size = Math.round(14 * density * Preferences.getMetadataTextScale());
				subject.setCompoundDrawablePadding(Math.round(6 * density));
				affiliationTarget = new ImageLoader.Target() {
					@Override
					public void onResult(String key, Bitmap bitmap, boolean error, boolean instantly) {
						if (bitmap != null) {
							BitmapDrawable drawable = new BitmapDrawable(subject.getResources(), bitmap);
							drawable.setBounds(0, 0, size, size);
							subject.setCompoundDrawablesRelative(drawable, null, null, null);
						}
					}
				};
			}
			loader.loadImage(chan, uri.isRelative() ? chan.locator.convert(uri) : uri, null,
					getConfigurationSet().contextCacheOnly, affiliationTarget);
		}
	}

	private static class NewPostAnimation implements Runnable, ValueAnimator.AnimatorUpdateListener {
		private final PostLinearLayout layout;
		private final UiManager.PostStateProvider postStateProvider;
		private final PostNumber postNumber;
		private final ColorDrawable drawable;

		private ValueAnimator animator;
		private boolean applied = false;

		public NewPostAnimation(PostLinearLayout layout, UiManager.PostStateProvider postStateProvider,
				PostNumber postNumber, int color) {
			this.layout = layout;
			this.postStateProvider = postStateProvider;
			this.postNumber = postNumber;
			drawable = new ColorDrawable(color);
			layout.setSecondaryBackground(drawable);
			layout.postDelayed(this, 500);
		}

		@Override
		public void run() {
			int color = drawable.getColor();
			animator = ValueAnimator.ofObject(new ArgbEvaluator(), color, color & 0x00ffffff);
			animator.addUpdateListener(this);
			boolean modernMotion = com.mishiranu.dashchan.util.InterfaceMotion.isEnabled();
			animator.setDuration(modernMotion ? com.mishiranu.dashchan.util.InterfaceMotion.duration(420) : 500);
			if (modernMotion) animator.setInterpolator(com.mishiranu.dashchan.util.InterfaceMotion.STANDARD);
			animator.start();
		}

		@Override
		public void onAnimationUpdate(ValueAnimator animation) {
			if (!applied) {
				applied = true;
				postStateProvider.setRead(postNumber);
			}
			drawable.setColor((int) animation.getAnimatedValue());
		}

		public void cancel() {
			layout.removeCallbacks(this);
			if (animator != null) {
				animator.cancel();
				animator = null;
			}
		}
	}

	private static class PostViewHolder extends BasePostViewHolder implements
			Lazy.Provider<PostViewHolder.Dimensions>, CommentTextView.RecyclerKeeper.Holder,
			View.OnAttachStateChangeListener, CommentTextView.LimitListener,
			CommentTextView.LinkListener, CommentTextView.LinkConfiguration, View.OnClickListener {
		public static class Dimensions {
			public final int thumbnailWidth;
			public final int multipleAttachmentInfoWidth;
			public final int commentAdditionalHeight;

			public Dimensions(int thumbnailWidth, int multipleAttachmentInfoWidth, int commentAdditionalHeight) {
				this.thumbnailWidth = thumbnailWidth;
				this.multipleAttachmentInfoWidth = multipleAttachmentInfoWidth;
				this.commentAdditionalHeight = commentAdditionalHeight;
			}
		}

		public final Dimensions dimensions;
		public final PostLinearLayout layout;
		public final LinebreakLayout head;
		public final TextView number;
		public final TextView name;
		public final TextView index;
		public final TextView date;
		public final ViewGroup attachments;
		public final AttachmentView thumbnail;
		public final TextView attachmentInfo;
		public final CommentTextView comment;
		public final VotingRow votingRow;
		private VotingRow onechanVotingRow;
		private VotingRow activeVotingRow;
		public final View textSelectionPadding;
		public final View textBarPadding;
		public final com.mishiranu.dashchan.chan.e444.E444PostView e444;
		private final TextView hiddenThreadPreview;
		private Object hiddenThreadBinding;
		public final View bottomBar;
		public final TextView bottomBarReplies;
		public final TextView bottomBarExpand;
		public final TextView bottomBarOpenThread;

		public ArrayList<AttachmentHolder> attachmentHolders;
		public int attachmentViewCount = 1;
		public ArrayList<ImageView> badgeImages;
		public final ImageView[] stateImages = new ImageView[PostState.POST_ITEM_STATES.size()];
		public final int highlightBackgroundColor;

		public final UiManager.ThumbnailClickListener thumbnailClickListener;
		public final UiManager.ThumbnailLongClickListener thumbnailLongClickListener;
		public final CommentTextView.LinkListener defaultLinkListener;

		public UiManager.Selection selection;
		public boolean bumpLimitReached;
		public Animator expandAnimator;
		public NewPostAnimation newPostAnimation;
		public long lastCommentClick;

		private void bindHiddenThread(Chan chan, PostItem item, UiManager.ConfigurationSet configuration) {
			Object binding = new Object();
			hiddenThreadBinding = binding;
			HiddenThreadUi.bindPreview(hiddenThreadPreview, null, null);
			if (Preferences.isSfwMode() || !HiddenThreadSettings.autoRead(chan.name, item.getBoardName())) return;
			var attachments = configuration.attachmentsFor(item);
			if (attachments == null) return;
			var results = new java.util.TreeMap<Integer, HiddenThreadMedia.Result>();
			int index = 0;
			for (AttachmentItem attachment : attachments) {
				if (!attachment.hasOriginalFile() || attachment.isMarkedSpoiler()
						|| !HiddenThreadMedia.pngName(attachment.getFileName(chan))) continue;
				var file = HiddenThreadMedia.cached(attachment.getFileUri(chan));
				if (file == null || !file.isFile()) continue;
				int position = index++;
				HiddenThreadMedia.scan(itemView.getContext(), file, null, false, scan -> {
					if (hiddenThreadBinding != binding || scan.result() == null || Preferences.isSfwMode()
							|| !HiddenThreadSettings.autoRead(chan.name, item.getBoardName())) return;
					results.put(position, scan.result());
					HiddenThreadMedia.Result first = results.firstEntry().getValue();
					HiddenThreadUi.bindPreview(hiddenThreadPreview, first, () -> {
						if (hiddenThreadBinding != binding) return;
						var activity = HiddenThreadUi.activity(itemView.getContext());
						if (activity == null) return;
						if (results.size() == 1) HiddenThreadUi.show(activity, first);
						else {
							var values = new ArrayList<>(results.values());
							String[] rows = new String[values.size()];
							for (int i = 0; i < rows.length; i++) {
								String text = HiddenThreadUi.text(activity, values.get(i));
								rows[i] = text.length() <= 80 ? text : text.substring(0, 80) + "…";
							}
							HiddenThreadUi.protect(HiddenThreadUi.dialog(activity).setTitle(R.string.hidden_thread)
									.setItems(rows, (d, which) -> HiddenThreadUi.show(activity, values.get(which)))
									.create()).show();
						}
					});
				});
			}
		}

		public PostViewHolder(ViewGroup parent, UiManager uiManager, Lazy<Dimensions> dimensions) {
			super(LayoutInflater.from(parent.getContext()).inflate(R.layout.list_item_post, parent, false));

			layout = (PostLinearLayout) itemView;
			layout.addOnAttachStateChangeListener(this);
			ViewUtils.setSelectableItemBackground(layout);
			head = itemView.findViewById(R.id.head);
			number = itemView.findViewById(R.id.number);
			name = itemView.findViewById(R.id.name);
			index = itemView.findViewById(R.id.index);
			date = itemView.findViewById(R.id.date);
			fillStateImages(head, head.indexOfChild(number) + 1, stateImages, PostState.POST_ITEM_STATES, 0, 0, 0);
			attachments = itemView.findViewById(R.id.attachments);
			thumbnail = itemView.findViewById(R.id.thumbnail);
			attachmentInfo = itemView.findViewById(R.id.attachment_info);
			comment = itemView.findViewById(R.id.comment);
			votingRow = new VotingRow(itemView.findViewById(R.id.voting), this, uiManager, false);
			textSelectionPadding = itemView.findViewById(R.id.text_selection_padding);
			textBarPadding = itemView.findViewById(R.id.text_bar_padding);
			hiddenThreadPreview = itemView.findViewById(R.id.hidden_thread_preview);
			e444 = new com.mishiranu.dashchan.chan.e444.E444PostView(parent.getContext());
			layout.addView(e444, layout.indexOfChild(textBarPadding), new android.widget.LinearLayout.LayoutParams(
					ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
			bottomBar = itemView.findViewById(R.id.bottom_bar);
			bottomBarReplies = itemView.findViewById(R.id.bottom_bar_replies);
			bottomBarExpand = itemView.findViewById(R.id.bottom_bar_expand);
			bottomBarOpenThread = itemView.findViewById(R.id.bottom_bar_open_thread);
			highlightBackgroundColor = ThemeEngine.getColorScheme(itemView.getContext()).highlightBackgroundColor;

			thumbnailClickListener = uiManager.interaction().createThumbnailClickListener();
			thumbnailLongClickListener = uiManager.interaction().createThumbnailLongClickListener();
			defaultLinkListener = uiManager.view().defaultLinkListener;
			ListViewUtils.bind(this, itemView, true, null, this);

			head.setOnTouchListener(uiManager.view().headContentTouchListener);
			comment.setLimitListener(this);
			comment.setSpanStateListener(uiManager.view().spanStateListener);
			comment.setPrepareToCopyListener(uiManager.view().prepareToCopyListener);
			comment.setLinkListener(this, this);
			comment.setExtraButtons(uiManager.view().extraButtons);
			thumbnail.setOnClickListener(thumbnailClickListener);
			thumbnail.setOnLongClickListener(thumbnailLongClickListener);
			bottomBarReplies.setOnClickListener(uiManager.view().repliesBlockClickListener);
			bottomBarExpand.setOnClickListener(this);
			bottomBarOpenThread.setOnClickListener(uiManager.view().threadLinkBlockClickListener);

			index.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
			bottomBarReplies.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
			bottomBarExpand.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
			bottomBarOpenThread.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
			comment.setSubjectTextSize(Math.round(comment.getTextSize() * Preferences.getSubjectTextScale()) * (4f / 3f));
			ViewUtils.applyScaleSize(Preferences.getTextScale(), comment);
			float textScale = Preferences.getMetadataTextScale();
			if (textScale != 1f) {
				ViewUtils.applyScaleSize(textScale, number, name, index, date, attachmentInfo,
						votingRow.like, votingRow.dislike, bottomBarReplies, bottomBarExpand, bottomBarOpenThread);
				ViewUtils.applyScaleSize(textScale, stateImages);
				head.setHorizontalSpacing((int) (head.getHorizontalSpacing() * textScale));
			}

			this.dimensions = dimensions.get(this);
			thumbnail.setDrawTouching(true);
			thumbnail.setPostVideoStyle(true);
			ViewGroup.LayoutParams thumbnailLayoutParams = thumbnail.getLayoutParams();
			float thumbnailsScale = Preferences.getThumbnailsScale();
			if (thumbnailsScale != 1f) {
				thumbnailLayoutParams.width = (int) (this.dimensions.thumbnailWidth * thumbnailsScale);
				thumbnailLayoutParams.height = thumbnailLayoutParams.width;
			} else {
				thumbnailLayoutParams.width = this.dimensions.thumbnailWidth;
			}
		}

		@Override
		public Dimensions createLazy() {
			float density = ResourceUtils.obtainDensity(itemView);
			Configuration configuration = itemView.getResources().getConfiguration();
			int widthMeasureSpec = View.MeasureSpec.makeMeasureSpec
					((int) (320 * density + 0.5f), View.MeasureSpec.AT_MOST);
			int heightMeasureSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
			itemView.measure(widthMeasureSpec, heightMeasureSpec);
			int commentAdditionalHeight = bottomBar.getMeasuredHeight();
			int thumbnailWidth = head.getMeasuredHeight();
			// Approximately equals to thumbnail width + right padding
			int additionalAttachmentInfoWidthDp = 64;
			int minAttachmentInfoWidthDp = additionalAttachmentInfoWidthDp + 68;
			int maxAttachmentInfoWidthDp = additionalAttachmentInfoWidthDp + 84;
			int attachmentInfoWidthDp = configuration.smallestScreenWidthDp * minAttachmentInfoWidthDp / 320;
			attachmentInfoWidthDp = Math.max(Math.min(attachmentInfoWidthDp, maxAttachmentInfoWidthDp),
					minAttachmentInfoWidthDp);
			attachmentInfoWidthDp -= additionalAttachmentInfoWidthDp;
			int multipleAttachmentInfoWidth = (int) (attachmentInfoWidthDp * density + 0.5f);
			return new Dimensions(thumbnailWidth, multipleAttachmentInfoWidth, commentAdditionalHeight);
		}

		public void installBackground() {
			if (itemView.isAttachedToWindow()) {
				installBackgroundUnchecked();
			}
		}

		private void installBackgroundUnchecked() {
			if (newPostAnimation != null) {
				newPostAnimation.cancel();
				newPostAnimation = null;
			}
			PostItem postItem = getPostItem();
			UiManager.ConfigurationSet configurationSet = getConfigurationSet();
			if (selection == UiManager.Selection.DISABLED &&
					!configurationSet.postStateProvider.isRead(postItem.getPostNumber())) {
				switch (Preferences.getHighlightUnreadMode()) {
					case AUTOMATICALLY: {
						newPostAnimation = new NewPostAnimation(layout,
								configurationSet.postStateProvider, postItem.getPostNumber(),
								highlightBackgroundColor);
						break;
					}
					case MANUALLY: {
						layout.setSecondaryBackgroundColor(highlightBackgroundColor);
						break;
					}
					case NEVER: {
						layout.setSecondaryBackground(null);
						break;
					}
					default: {
						throw new IllegalStateException();
					}
				}
			} else if (selection == UiManager.Selection.SELECTED) {
				layout.setSecondaryBackgroundColor(highlightBackgroundColor);
			} else {
				layout.setSecondaryBackground(null);
			}
		}

		public void resetAnimations() {
			if (expandAnimator != null) {
				expandAnimator.cancel();
				expandAnimator = null;
				comment.getLayoutParams().height = ViewGroup.LayoutParams.WRAP_CONTENT;
			}
			if (newPostAnimation != null) {
				newPostAnimation.cancel();
				newPostAnimation = null;
			}
		}

		public void invalidateBottomBar() {
			boolean repliesVisible = bottomBarReplies.getVisibility() == View.VISIBLE;
			boolean expandVisible = bottomBarExpand.getVisibility() == View.VISIBLE;
			boolean openThreadVisible = bottomBarOpenThread.getVisibility() == View.VISIBLE;
			boolean needBar = repliesVisible || expandVisible || openThreadVisible;
			bottomBarReplies.getLayoutParams().width = repliesVisible && !expandVisible && !openThreadVisible ?
					ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
			bottomBarExpand.getLayoutParams().width = expandVisible && !openThreadVisible ?
					ViewGroup.LayoutParams.MATCH_PARENT : ViewGroup.LayoutParams.WRAP_CONTENT;
			bottomBar.setVisibility(needBar ? View.VISIBLE : View.GONE);
			boolean hasText = comment.getVisibility() == View.VISIBLE;
			float density = ResourceUtils.obtainDensity(textBarPadding);
			textBarPadding.getLayoutParams().height = (int) ((needBar ? 0f : hasText ? 10f : 6f) * density);
		}

		@Override
		public void onViewAttachedToWindow(View v) {
			installBackgroundUnchecked();
		}

		@Override
		public void onViewDetachedFromWindow(View v) {
			resetAnimations();
		}

		@Override
		public void onApplyLimit(boolean limited) {
			if (limited != (bottomBarExpand.getVisibility() == View.VISIBLE)) {
				bottomBarExpand.setVisibility(limited ? View.VISIBLE : View.GONE);
				invalidateBottomBar();
			}
		}

		private CommentTextView.LinkListener getLinkListener() {
			UiManager.ConfigurationSet configurationSet = getConfigurationSet();
			return configurationSet.linkListener != null ? configurationSet.linkListener : defaultLinkListener;
		}

		@Override
		public void onLinkClick(CommentTextView view, Uri uri, Extra extra, boolean confirmed) {
			getLinkListener().onLinkClick(view, uri, extra, confirmed);
		}

		@Override
		public void onLinkLongClick(CommentTextView view, Uri uri, Extra extra) {
			getLinkListener().onLinkLongClick(view, uri, extra);
		}

		@Override
		public String getChanName() {
			return getConfigurationSet().chanName;
		}

		@Override
		public String getBoardName() {
			return getPostItem().getBoardName();
		}

		@Override
		public String getThreadNumber() {
			return getPostItem().getThreadNumber();
		}

		@Override
		public void onClick(View v) {
			PostItem postItem = getPostItem();
			PostNumber postNumber = postItem.getPostNumber();
			UiManager.ConfigurationSet configurationSet = getConfigurationSet();
			if (v == bottomBarExpand && !configurationSet.postStateProvider.isExpanded(postNumber)) {
				configurationSet.postStateProvider.setExpanded(postNumber);
				comment.setLinesLimit(0, 0);
				bottomBarExpand.setVisibility(View.GONE);
				int bottomBarHeight = bottomBar.getHeight();
				invalidateBottomBar();
				if (expandAnimator != null) {
					expandAnimator.cancel();
				}
				int fromHeight = comment.getHeight();
				AnimationUtils.measureDynamicHeight(comment);
				int toHeight = comment.getMeasuredHeight();
				if (bottomBarHeight > 0 && bottomBar.getVisibility() == View.GONE) {
					// When button bar becomes hidden, height of the view becomes smaller, so it can cause
					// a short list jump; Solution - start the animation from fromHeight + bottomBarHeight
					fromHeight += bottomBarHeight;
				}
				if (toHeight > fromHeight) {
					float density = ResourceUtils.obtainDensity(comment);
					float value = (toHeight - fromHeight) / density / 400;
					if (value > 1f) {
						value = 1f;
					} else if (value < 0.2f) {
						value = 0.2f;
					}
					boolean modernMotion = com.mishiranu.dashchan.util.InterfaceMotion.isEnabled();
					Animator animator = modernMotion ? ElementMotion.height(comment, fromHeight, toHeight,
							ViewGroup.LayoutParams.WRAP_CONTENT) : AnimationUtils.ofHeight(comment, fromHeight,
							ViewGroup.LayoutParams.WRAP_CONTENT, false);
					this.expandAnimator = animator;
					if (!modernMotion) animator.setDuration((int) (200 * value));
					animator.start();
				}
			}
		}

		@Override
		protected void onConfigure(PostItem postItem, UiManager.ConfigurationSet configurationSet) {
			thumbnail.applyRoundedCorners(getPostBackgroundColor(itemView.getContext(), configurationSet));
		}

		@Override
		public CommentTextView getCommentTextView() {
			return comment;
		}
	}

	private static class HiddenViewHolder extends BasePostViewHolder {
		public final TextView index;
		public final TextView number;
		public final TextView comment;

		private static View createBaseView(ViewGroup parent, boolean card) {
			if (card) {
				CardView cardView = createCardLayout(parent);
				ViewGroup cardContent = (ViewGroup) cardView.getChildAt(0);
				LayoutInflater.from(cardView.getContext()).inflate(R.layout.list_item_hidden, cardContent);
				return cardView;
			} else {
				return LayoutInflater.from(parent.getContext()).inflate(R.layout.list_item_hidden, parent, false);
			}
		}

		public HiddenViewHolder(ViewGroup parent, boolean card, boolean thread) {
			super(createBaseView(parent, card));

			index = itemView.findViewById(R.id.index);
			number = itemView.findViewById(R.id.number);
			comment = itemView.findViewById(R.id.comment);
			itemView.findViewById(R.id.head).setAlpha(ALPHA_HIDDEN_POST);

			float textScale = Preferences.getMetadataTextScale();
			ViewUtils.applyScaleSize(textScale, index, number);
			ViewUtils.applyScaleMarginLR(textScale, index, number);
			ViewUtils.applyScaleSize(Preferences.getTextScale(), comment);
			ViewUtils.applyScaleMarginLR(Preferences.getTextScale(), comment);
			index.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
			if (thread) {
				index.setVisibility(View.GONE);
				number.setVisibility(View.GONE);
			}
			if (card) {
				CardView cardView = (CardView) itemView;
				ViewGroup cardContent = (ViewGroup) cardView.getChildAt(0);
				ListViewUtils.bind(this, cardContent, true, null, this);
			} else {
				ViewUtils.setSelectableItemBackground(itemView);
				ListViewUtils.bind(this, itemView, true, null, this);
			}
		}
	}
}

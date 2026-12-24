package com.mishiranu.dashchan.ui.navigator.page;

import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.SystemClock;
import android.util.Pair;
import android.view.ActionMode;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import chan.content.ChanPerformer;
import chan.content.ChanConfiguration;
import chan.content.ChanManager;
import chan.content.RedirectException;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.text.ParseException;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.HiddenThreadPrefetch;
import com.mishiranu.dashchan.content.HiddenThreadSettings;
import com.mishiranu.dashchan.chan.arhivach.ArhivachChanPerformer;
import com.mishiranu.dashchan.chan.soyjak.SoyjakChanConfiguration;
import com.mishiranu.dashchan.chan.soyjak.SoyjakReaderPage;
import com.mishiranu.dashchan.content.HidePerformer;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.Preferences.ThreadFabAction;
import com.mishiranu.dashchan.content.Preferences.ThreadFabPressAction;
import com.mishiranu.dashchan.content.Preferences.ThreadFabRefreshLongPress;
import com.mishiranu.dashchan.content.PostsWindowCache;
import com.mishiranu.dashchan.content.WatcherNotifications;
import com.mishiranu.dashchan.content.async.CallbackProxy;
import com.mishiranu.dashchan.content.async.ExtractPostsTask;
import com.mishiranu.dashchan.content.async.HttpHolderTask;
import com.mishiranu.dashchan.content.async.ReadPostsWindowTask;
import com.mishiranu.dashchan.content.async.TaskViewModel;
import com.mishiranu.dashchan.content.database.CommonDatabase;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.content.database.PostsDatabase;
import com.mishiranu.dashchan.content.model.AttachmentItem;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.service.PostingService;
import com.mishiranu.dashchan.content.service.WatcherService;
import com.mishiranu.dashchan.content.storage.FavoritesStorage;
import com.mishiranu.dashchan.content.storage.MyPostsStorage;
import com.mishiranu.dashchan.text.HtmlParser;
import com.mishiranu.dashchan.content.storage.StatisticsStorage;
import com.mishiranu.dashchan.content.translation.TranslationController;
import com.mishiranu.dashchan.ui.ApachanEditPostDialog;
import com.mishiranu.dashchan.ui.BrowserFragment;
import com.mishiranu.dashchan.ui.DrawerForm;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.InstanceDialog;
import com.mishiranu.dashchan.ui.ReplySwipeController;
import com.mishiranu.dashchan.ui.ReplySwipeOverlap;
import com.mishiranu.dashchan.ui.gallery.GalleryOverlay;
import com.mishiranu.dashchan.ui.navigator.Page;
import com.mishiranu.dashchan.ui.navigator.adapter.PostsAdapter;
import com.mishiranu.dashchan.ui.navigator.manager.DialogUnit;
import com.mishiranu.dashchan.ui.navigator.manager.ThreadshotPerformer;
import com.mishiranu.dashchan.ui.navigator.manager.UiManager;
import com.mishiranu.dashchan.ui.posting.Replyable;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.ListViewUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.SearchHelper;
import com.mishiranu.dashchan.util.ThreadOpenDiagnostics;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.CommentTextView;
import com.mishiranu.dashchan.widget.DividerItemDecoration;
import com.mishiranu.dashchan.widget.ImportantPostsMarksFastScrollBarDecoration;
import com.mishiranu.dashchan.widget.ListPosition;
import com.mishiranu.dashchan.widget.PaddedRecyclerView;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.ThreadFabMenu;
import com.mishiranu.dashchan.widget.PostsLayoutManager;
import com.mishiranu.dashchan.widget.PullableWrapper;
import com.mishiranu.dashchan.widget.SummaryLayout;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

public class PostsPage extends ListPage implements PostsAdapter.Callback, FavoritesStorage.Observer,
		UiManager.Observer, ExtractPostsTask.Callback, ReadPostsWindowTask.Callback,
		PostsAdapter.WindowCallback, WatcherService.Session.Callback {
	private static class RetainableExtra implements Retainable {
		public static final ExtraFactory<RetainableExtra> FACTORY = RetainableExtra::new;

		public PagesDatabase.Cache cache;
		public PagesDatabase.Cache.State cacheState;
		public long contextEpoch = -1;
		public long userFlagsRevision = -1;
		public boolean initialExtract = true;
		public boolean eraseExtract;
		public boolean windowedMode;
		public boolean retentionValidated;
		public final HashMap<PostNumber, PostItem> postItems = new HashMap<>();
		public final PostItem.HideState.Map<PostNumber> hiddenPosts = new PostItem.HideState.Map<>();
		public final HashSet<PostNumber> userPosts = new HashSet<>();
		public ImportantPostsMarksFastScrollBarDecoration.Data importantPostsMarksFastScrollBarDecorationData;
		public byte[] threadExtra;
		public ErrorItem errorItem;

		public Uri archivedThreadUri;
		public int uniquePosters;

		public List<PostNumber> searchPostNumbers = Collections.emptyList();
		public boolean searching = false;
		public int searchLastIndex;

		public DialogUnit.StackInstance.State dialogsState;

		public boolean shouldExtract() {
			return cache == null || !cache.state.equals(cacheState);
		}

		@Override
		public void clear() {
			if (dialogsState != null) {
				dialogsState.dropState();
				dialogsState = null;
			}
		}
	}

	private static class ParcelableExtra extends PostsStateCodec.ThreadState implements Parcelable {
		public static final ExtraFactory<ParcelableExtra> FACTORY = ParcelableExtra::new;

		@Override
		public int describeContents() {
			return 0;
		}

		@Override
		public void writeToParcel(Parcel dest, int flags) {
			PostsStateCodec.writeToParcel(this, dest, flags);
		}

		public static final Creator<ParcelableExtra> CREATOR = new Creator<ParcelableExtra>() {
			@Override
			public ParcelableExtra createFromParcel(Parcel source) {
				ParcelableExtra extra = new ParcelableExtra();
				PostsStateCodec.readFromParcel(source, extra);
				return extra;
			}

			@Override
			public ParcelableExtra[] newArray(int size) {
				return new ParcelableExtra[size];
			}
		};
	}

	// One visit only. Do not persist the opt-in or the supplementary response in the page cache.
	public static class ArhivachModeViewModel extends ViewModel {
		private boolean enabled;
		private Map<PostNumber, Post> media;
	}

	private ArhivachModeViewModel arhivachMode;
	private ArhivachImagesTask arhivachTask;
	private String arhivachImagesToastId;

	private final class ArhivachImagesTask extends HttpHolderTask<Void, Map<PostNumber, Post>> {
		private final ArhivachChanPerformer performer;
		private final String threadNumber;

		ArhivachImagesTask(Chan chan, ArhivachChanPerformer performer, String threadNumber) {
			super(chan);
			this.performer = performer;
			this.threadNumber = threadNumber;
		}

		@Override
		protected Map<PostNumber, Post> run(HttpHolder holder) {
			try {
				return performer.readDeletedImages(threadNumber, holder);
			} catch (HttpException | IOException | ParseException | RuntimeException e) {
				return null;
			}
		}

		@Override
		protected void onComplete(Map<PostNumber, Post> media) {
			if (arhivachTask != this) return;
			arhivachTask = null;
			if (!arhivachMode.enabled) return;
			boolean first = arhivachMode.media == null;
			if (media == null) {
				disableArhivachImages();
				if (isRunning()) arhivachImagesToastId = ClickableToast.show(R.string.arhivach_images_error);
				return;
			}
			arhivachMode.media = media;
			applyArhivachImages(media);
			if (first && media.isEmpty() && isRunning()) {
				arhivachImagesToastId = ClickableToast.show(R.string.arhivach_images_empty);
			}
		}
	}

	private void cancelArhivachTask() {
		if (arhivachTask != null) {
			arhivachTask.cancel();
			arhivachTask = null;
		}
	}

	private void requestArhivachImages() {
		Chan chan = getChan();
		if (arhivachMode == null || !(chan.performer instanceof ArhivachChanPerformer performer)) return;
		cancelArhivachTask();
		arhivachMode.enabled = true;
		arhivachTask = new ArhivachImagesTask(chan, performer, getPage().threadNumber);
		arhivachTask.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
		updateOptionsMenu();
	}

	private void disableArhivachImages() {
		dismissArhivachImagesToast();
		cancelArhivachTask();
		arhivachMode.enabled = false;
		arhivachMode.media = null;
		applyArhivachImages(Collections.emptyMap());
	}

	private void applyArhivachImages(Map<PostNumber, Post> media) {
		PaddedRecyclerView list = getRecyclerView();
		ListPosition anchor = ListPosition.obtain(list, null);
		getAdapter().setArhivachMedia(media);
		if (anchor != null && list.getScrollState() == RecyclerView.SCROLL_STATE_IDLE
				&& anchor.position < getAdapter().getItemCount()) anchor.apply(list);
		updateOptionsMenu();
	}

	public static class ExtractViewModel extends TaskViewModel.Proxy<ExtractPostsTask, ExtractPostsTask.Callback> {}

	/** One visit: survives view/configuration recreation, but is not saved in the navigation stack. */
	public static class HistoryVisitViewModel extends ViewModel {
		private boolean recorded;

		void recordIfNeeded(boolean rememberHistory, Runnable record) {
			if (!recorded && rememberHistory) {
				record.run();
				recorded = true;
			}
		}
	}

	private void recordHistoryVisit() {
		getViewModel(HistoryVisitViewModel.class).recordIfNeeded(Preferences.isRememberHistory(), () -> {
			Page page = getPage();
			CommonDatabase.getInstance().getHistory().addHistoryAsync(page.chanName,
					page.boardName, page.threadNumber, getParcelableExtra(ParcelableExtra.FACTORY).threadTitle);
		});
	}

	public static class ReadViewModel extends ViewModel {
		private WatcherService.Session session;
		private final MutableLiveData<Pair<CallbackProxy<WatcherService.Session.Callback>,
				Boolean>> result = new MutableLiveData<>();

		private boolean visibleRefresh;
		private boolean recoveryPending;
		public boolean visibleReadResult;
		public boolean visibleRecoveryResult;

		public void init(WatcherService.Client client, String chanName, String boardName, String threadNumber) {
			if (session == null) {
				WatcherService.Session.Callback callback;
				callback = CallbackProxy.create(WatcherService.Session.Callback.class, result -> {
					boolean visible = visibleRefresh;
					visibleRefresh = false;
					visibleRecoveryResult = recoveryPending;
					recoveryPending = false;
					this.result.setValue(new Pair<>(result, visible));
				});
				session = client.newSession(chanName, boardName, threadNumber, callback);
			}
		}

		public void refresh(boolean reload, boolean visible, int checkInterval) {
			refresh(reload, visible, checkInterval, null);
		}

		public void refresh(boolean reload, boolean visible, int checkInterval, NetworkDiagnostics.PostTrace postTrace) {
			if (session != null && session.refresh(reload, checkInterval, postTrace)) {
				visibleRefresh = visible;
			}
		}

		public void recover(ChanPerformer.ReadPostsResult recovered) {
			visibleRefresh = true;
			recoveryPending = true;
			session.recover(recovered);
		}

		boolean hasPendingRead() {
			return (session != null && session.hasTask()) || result.getValue() != null;
		}

		public boolean hasTaskOrValue() {
			if (session != null && session.hasTask() && visibleRefresh) {
				return true;
			}
			Pair<CallbackProxy<WatcherService.Session.Callback>, Boolean> result = this.result.getValue();
			return result != null && result.second;
		}

		public void notifyExtracted() {
			if (session != null) {
				session.notifyExtracted();
			}
		}

		public void notifyEraseStarted() {
			if (session != null) {
				session.notifyEraseStarted();
			}
		}

		public void observe(LifecycleOwner owner, WatcherService.Session.Callback callback) {
			result.observe(owner, result -> {
				if (result != null) {
					this.result.setValue(null);
					visibleReadResult = result.second;
					result.first.invoke(callback);
				}
			});
		}

		@Override
		protected void onCleared() {
			session.destroy();
			session = null;
		}
	}

	private SearchWorker searchWorker;
	private final PostsRefreshController refreshController = new PostsRefreshController(new PostsRefreshController.Host() {
		@Override public int autoRefreshInterval() { return getAutoRefreshInterval(); }
		@Override public boolean hasReadTask() { return getViewModel(ReadViewModel.class).hasTaskOrValue(); }
		@Override public boolean hasExtractTask() { return getViewModel(ExtractViewModel.class).hasTaskOrValue(); }
		@Override public boolean isErasing() { return getRetainableExtra(RetainableExtra.FACTORY).eraseExtract; }
		@Override public boolean canRefreshGallery() { return PostsPage.this.canRefreshGallery(); }
		@Override public void startProgress() { startProgressIfNecessary(); }
		@Override public void refreshRead(boolean reload, boolean visible, int checkInterval) {
			getViewModel(ReadViewModel.class).refresh(reload, visible, checkInterval);
		}
		@Override public Set<PostNumber> galleryPostNumbers() { return getGalleryPostNumbers(); }
		@Override public PostItem findPost(PostNumber number) { return getAdapter().findPostItem(number); }
		@Override public List<GalleryItem> galleryItems() { return getVisibleGallerySet().createList(); }
	});

	public boolean canRefreshGallery() {
		return isRunning() && !windowedMode && !getChan().configuration
				.getOption(ChanConfiguration.OPTION_LOCAL_MODE);
	}

	public Set<PostNumber> getGalleryPostNumbers() { return getAdapter().copyPostNumbers(); }

	public Runnable refreshGallery(com.mishiranu.dashchan.ui.gallery.GalleryRefreshCallback callback,
			Set<PostNumber> knownPosts) {
		return refreshController.refreshGallery(callback, knownPosts);
	}

	private void finishGalleryRefresh(ErrorItem error) { refreshController.finishGalleryRefresh(error); }
	private boolean windowedMode;
	private boolean showOriginalPostTitle = Preferences.isShowOriginalPostTitle();
	private ReadPostsWindowTask postsWindowTask;
	private int requestedWindowPosition = -1;
	private PostNumber requestedWindowPostNumber;
	private PostNumber pendingDialogPostNumber;
	private ListPosition pendingWindowListPosition;
	private int threadOpenDiagnosticSessionId;
	private boolean threadOpenFirstWindowShown;
	private ThreadOpenDiagnostics.Operation threadOpenFullPrepareOperation;

	private Replyable replyable;
	private List<ThreadFabAction> threadFabActions = Preferences.getEnabledThreadFabActions();
	private ThreadFabPressAction threadFabClick = Preferences.getThreadFabPressAction(false);
	private ThreadFabPressAction threadFabHold = Preferences.getThreadFabPressAction(true);
	private ThreadFabMenu.Action threadFabRefreshAction = createThreadFabRefreshAction();
	private ThreadFabMenu.Action threadFabRefreshHoldAction = createThreadFabRefreshHoldAction(threadFabRefreshAction);
	private ReplySwipeController replySwipe;
	private HidePerformer hidePerformer;

	private ActionMode selectionMode;

	private View searchControlView;
	private View searchProcessView;
	private Button searchResultText;

	private Set<PostNumber> lastNewPostNumbers = Collections.emptySet();
	private Set<PostNumber> lastEditedPostNumbers = Collections.emptySet();
	private ImportantPostsMarksFastScrollBarDecoration importantPostsMarksFastScrollBarDecoration;

	private final UiManager.PostStateProvider postStateProvider = new UiManager.PostStateProvider() {
		@Override
		public boolean isHiddenResolve(PostItem postItem) {
			if (!hidePerformer.isResolved(postItem)) {
				RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
				PostItem.HideState hideState = retainableExtra.hiddenPosts.get(postItem.getPostNumber());
				if (hideState != PostItem.HideState.UNDEFINED) {
					postItem.setHidden(hideState, null);
				} else {
					hidePerformer.resolve(getChan(), postItem);
				}
			}
			return postItem.getHideState().hidden;
		}

		@Override
		public boolean isUserPost(PostNumber postNumber) {
			RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
			return retainableExtra.userPosts.contains(postNumber);
		}

		@Override
		public boolean isExpanded(PostNumber postNumber) {
			ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
			return parcelableExtra.expandedPosts.contains(postNumber);
		}

		@Override
		public void setExpanded(PostNumber postNumber) {
			ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
			parcelableExtra.expandedPosts.add(postNumber);
		}

		@Override
		public boolean isRead(PostNumber postNumber) {
			ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
			return !parcelableExtra.unreadPosts.contains(postNumber);
		}

		@Override
		public void setRead(PostNumber postNumber) {
			ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
			parcelableExtra.unreadPosts.remove(postNumber);
		}
	};

	private PostsAdapter getAdapter() {
		return (PostsAdapter) getRecyclerView().getAdapter();
	}

	private static final long TRACKED_REPLY_READ_DELAY_MS = 500L;
	private final HashSet<PostNumber> pendingTrackedReplies = new HashSet<>();
	private final HashMap<PostNumber, Long> visibleTrackedReplies = new HashMap<>();
	private final Rect trackedReplyViewport = new Rect(), trackedReplyBounds = new Rect();
	private ViewTreeObserver trackedReplyTree;
	private long trackedReplyDeadline = Long.MAX_VALUE;
	private final Runnable trackedRepliesChanged = this::refreshTrackedReplyVisibility;
	private final Runnable confirmTrackedReplies = () -> {
		trackedReplyDeadline = Long.MAX_VALUE;
		checkTrackedReplyVisibility(true);
	};
	private final ViewTreeObserver.OnPreDrawListener trackedReplyPreDraw = () -> {
		checkTrackedReplyVisibility(false);
		return true;
	};

	private void refreshTrackedReplyVisibility() {
		if (getLifecycle().getCurrentState() != Lifecycle.State.RESUMED) return;
		Page page = getPage();
		pendingTrackedReplies.clear();
		pendingTrackedReplies.addAll(MyPostsStorage.getInstance().getUnreadReplyNumbers(
				page.chanName, page.boardName, page.threadNumber));
		visibleTrackedReplies.keySet().retainAll(pendingTrackedReplies);
		if (pendingTrackedReplies.isEmpty()) {
			stopTrackedReplyVisibility();
		} else {
			ViewTreeObserver tree = getRecyclerView().getViewTreeObserver();
			if (trackedReplyTree != tree) {
				detachTrackedReplyPreDraw();
				trackedReplyTree = tree;
				tree.addOnPreDrawListener(trackedReplyPreDraw);
			}
			// A push can update storage while the thread itself has no pending layout or redraw.
			getRecyclerView().postInvalidateOnAnimation();
		}
	}

	private void scheduleTrackedReplyConfirmation(long deadline) {
		if (trackedReplyDeadline == deadline) return;
		ConcurrentUtils.HANDLER.removeCallbacks(confirmTrackedReplies);
		trackedReplyDeadline = deadline;
		if (deadline != Long.MAX_VALUE) {
			ConcurrentUtils.HANDLER.postDelayed(confirmTrackedReplies,
					Math.max(1L, deadline - SystemClock.uptimeMillis()));
		}
	}

	private void stopTrackedReplyVisibility() {
		detachTrackedReplyPreDraw();
		pendingTrackedReplies.clear();
		visibleTrackedReplies.clear();
		scheduleTrackedReplyConfirmation(Long.MAX_VALUE);
	}

	private void detachTrackedReplyPreDraw() {
		if (trackedReplyTree != null) {
			ViewTreeObserver current = getRecyclerView().getViewTreeObserver();
			if (trackedReplyTree.isAlive()) trackedReplyTree.removeOnPreDrawListener(trackedReplyPreDraw);
			// A detached view's observer may have been merged into the window observer on attachment.
			if (current != trackedReplyTree && current.isAlive()) current.removeOnPreDrawListener(trackedReplyPreDraw);
			trackedReplyTree = null;
		}
	}

	private void checkTrackedReplyVisibility(boolean confirm) {
		PaddedRecyclerView recycler = getRecyclerView();
		if (getLifecycle().getCurrentState() != Lifecycle.State.RESUMED || !recycler.isShown() || recycler.getAlpha() < 0.5f
				|| !recycler.hasWindowFocus()
				|| getContext() instanceof FragmentHandler handler && handler.isContentObscured()
				|| !recycler.getGlobalVisibleRect(trackedReplyViewport)) {
			visibleTrackedReplies.clear();
			scheduleTrackedReplyConfirmation(Long.MAX_VALUE);
			return;
		}
		long now = SystemClock.uptimeMillis();
		HashSet<PostNumber> visible = new HashSet<>();
		HashSet<PostNumber> read = new HashSet<>();
		PostsAdapter adapter = getAdapter();
		for (int i = 0; i < recycler.getChildCount(); i++) {
			View child = recycler.getChildAt(i);
			RecyclerView.ViewHolder holder = recycler.getChildViewHolder(child);
			int position = holder.getBindingAdapterPosition();
			if (!(holder instanceof UiManager.Holder postHolder) || position == RecyclerView.NO_POSITION) continue;
			PostItem post = postHolder.getPostItem();
			if (post == null || adapter.getItem(position) != post || !pendingTrackedReplies.contains(post.getPostNumber())
					|| post.getHideState().hidden || !child.isShown() || child.getAlpha() < 0.5f
					|| !child.getGlobalVisibleRect(trackedReplyBounds)
					|| !trackedReplyBounds.intersect(trackedReplyViewport)) continue;
			// Half of the post, or half of the viewport for a long post, must actually be visible.
			if (trackedReplyBounds.height() < Math.max(1, Math.min(child.getHeight(), trackedReplyViewport.height()) / 2)) continue;
			PostNumber number = post.getPostNumber();
			visible.add(number);
			long seenAt = visibleTrackedReplies.computeIfAbsent(number, key -> now);
			if (confirm && now - seenAt >= TRACKED_REPLY_READ_DELAY_MS) read.add(number);
		}
		visibleTrackedReplies.keySet().retainAll(visible);
		if (!read.isEmpty()) {
			Page page = getPage();
			Set<PostNumber> marked = MyPostsStorage.getInstance().markRepliesRead(
					page.chanName, page.boardName, page.threadNumber, read);
			pendingTrackedReplies.removeAll(read);
			visibleTrackedReplies.keySet().removeAll(read);
			if (!marked.isEmpty()) {
				WatcherNotifications.cancelReplies(getContext(), page.chanName, page.boardName, page.threadNumber, marked);
				com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("tracked_reply_read source=thread_visible count="
						+ marked.size() + " pending=" + pendingTrackedReplies.size());
			}
			if (pendingTrackedReplies.isEmpty()) {
				stopTrackedReplyVisibility();
				return;
			}
		}
		long deadline = Long.MAX_VALUE;
		for (long seenAt : visibleTrackedReplies.values()) {
			deadline = Math.min(deadline, seenAt + TRACKED_REPLY_READ_DELAY_MS);
		}
		scheduleTrackedReplyConfirmation(deadline);
	}

	private void setupReplyWithSwipe(PaddedRecyclerView recyclerView, PostsAdapter adapter) {
		Page source = getPage();
		replySwipe = new ReplySwipeController(recyclerView, adapter, new ReplySwipeController.Host() {
			@Override public PostNumber post(RecyclerView.ViewHolder holder) {
				int position = holder.getBindingAdapterPosition();
				if (position == RecyclerView.NO_POSITION || position >= adapter.getItemCount()
						|| !(holder instanceof UiManager.Holder)
						|| !(holder instanceof CommentTextView.RecyclerKeeper.Holder)) return null;
				CommentTextView comment = ((CommentTextView.RecyclerKeeper.Holder) holder).getCommentTextView();
				PostItem item = adapter.getItem(position);
				return !comment.isSelectionMode() && item != null ? item.getPostNumber() : null;
			}
			@Override public boolean canReply() {
				return isRunning() && getPage() == source
						&& getLifecycle().getCurrentState() == androidx.lifecycle.Lifecycle.State.RESUMED
						&& replyable != null && replyable.onRequestReply(false);
			}
			@Override public void reply(PostNumber post, ReplySwipeOverlap.Request swipeRequest) {
				if (canReply() && adapter.findPostItem(post) != null) {
					replyable.onRequestReplyFromSwipe(true, swipeRequest, new Replyable.ReplyData(post, null));
				}
			}
		});
	}

	@Override
	protected void onCreate() {
		Context context = getContext();
		PaddedRecyclerView recyclerView = getRecyclerView();
		recyclerView.setLayoutManager(new PostsLayoutManager(recyclerView.getContext()));
		Page page = getPage();
		getFragmentManager().setFragmentResultListener(ApachanEditPostDialog.RESULT_KEY, this,
				(requestKey, result) -> {
					if (CommonUtils.equals(page.chanName,
							result.getString(ApachanEditPostDialog.RESULT_CHAN_NAME))
							&& CommonUtils.equals(page.boardName,
									result.getString(ApachanEditPostDialog.RESULT_BOARD_NAME))
							&& CommonUtils.equals(page.threadNumber,
									result.getString(ApachanEditPostDialog.RESULT_THREAD_NUMBER))) {
						refreshPosts(false);
					}
				});
		UiManager uiManager = getUiManager();
		uiManager.view().bindThreadsPostRecyclerView(recyclerView);
		float density = ResourceUtils.obtainDensity(context);
		int dividerPadding = (int) (12f * density);
		hidePerformer = new HidePerformer(context);
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
		boolean threadExpired = PagesDatabase.getInstance().beginThreadView(this,
				new PagesDatabase.ThreadKey(page.chanName, page.boardName, page.threadNumber), retainableExtra.retentionValidated);
		retainableExtra.retentionValidated = true;
		if (threadExpired) {
			retainableExtra.clear();
			retainableExtra.cache = null;
			retainableExtra.cacheState = null;
			retainableExtra.postItems.clear();
			retainableExtra.searchPostNumbers = Collections.emptyList();
			retainableExtra.searching = false;
		}
		boolean windowedEnabled = Preferences.isWindowedThreadLoadingEnabled();
		if (retainableExtra.windowedMode != windowedEnabled) {
			retainableExtra.cache = null;
			retainableExtra.postItems.clear();
			retainableExtra.searchPostNumbers = Collections.emptyList();
			retainableExtra.searching = false;
		}
		retainableExtra.windowedMode = windowedEnabled;
		windowedMode = windowedEnabled && (retainableExtra.cache == null || retainableExtra.postItems.isEmpty());
		ThreadOpenDiagnostics.markModeState(windowedEnabled, windowedMode, retainableExtra.postItems.size());
		if (windowedMode) {
			threadOpenDiagnosticSessionId = ThreadOpenDiagnostics.beginSession();
		}
		replyable = new Replyable() {
			@Override public boolean onRequestReply(boolean click, ReplyData... data) { return request(null, click, data); }
			@Override public boolean onRequestReplyFromSwipe(boolean click, ReplySwipeOverlap.Request swipeRequest, ReplyData... data) {
				return swipeRequest.getAsBoolean() && request(swipeRequest, click, data);
			}
			private boolean request(ReplySwipeOverlap.Request swipeRequest, boolean click, ReplyData... data) {
				ChanConfiguration.Board board = getChan().configuration.safe().obtainBoard(page.boardName);
				if (click && board.allowPosting) {
					if (swipeRequest != null) getUiManager().navigator().navigatePostingFromSwipe(page.chanName, page.boardName, page.threadNumber, swipeRequest, data);
					else getUiManager().navigator().navigatePosting(page.chanName, page.boardName, page.threadNumber, data);
				}
				return board.allowPosting;
			}
		};
		PostsAdapter adapter = new PostsAdapter(this, page.chanName, uiManager,
				replyable, postStateProvider, getFragmentManager(), recyclerView, retainableExtra.postItems,
				windowedMode ? this : null);
		if (getChan().performer instanceof ArhivachChanPerformer) {
			arhivachMode = getViewModel(ArhivachModeViewModel.class);
			if (arhivachMode.enabled && arhivachMode.media != null) {
				adapter.setArhivachMedia(arhivachMode.media);
			}
		}
		adapter.getConfigurationSet().openedThreadTitle = this::obtainTitle;
		if (!windowedMode && retainableExtra.cache != null) {
			adapter.setContextRevision(retainableExtra.cache.state, retainableExtra.contextEpoch);
		}
		if (parcelableExtra.translationEnabled == null) {
			parcelableExtra.translationEnabled = TranslationController.isEnabledForChan(page.chanName) &&
					Preferences.isTranslationAutoEnabled();
		}
		adapter.setTranslationEnabled(Boolean.TRUE.equals(parcelableExtra.translationEnabled));
		com.mishiranu.dashchan.content.translation.TranslationDiagnostics.log("display", "page_init",
				"kind", "posts", "enabled", adapter.isTranslationEnabled(), "auto", Preferences.isTranslationAutoEnabled());
		recyclerView.setAdapter(adapter);
		setupReplyWithSwipe(recyclerView, adapter);
		recyclerView.addItemDecoration(new DividerItemDecoration(recyclerView.getContext(),
				(c, position) -> adapter.configureDivider(c, position).horizontal(dividerPadding, dividerPadding)));
		recyclerView.addItemDecoration(adapter.createPostItemDecoration(context, dividerPadding));
		recyclerView.getPullable().setPullSides(PullableWrapper.Side.BOTH);
		recyclerView.addOnScrollListener(scrollListener);
		uiManager.observable().register(this);
		FavoritesStorage.getInstance().getObservable().register(this);
		CommonDatabase.getInstance().getPosts().getOwnPostObservable().register(ownPostObserver);
		hidePerformer.setPostsProvider(adapter);
		initializeImportantPostsMarksFastScrollBarDecoration(recyclerView, retainableExtra);

		Context toolbarContext = getToolbarContext();
		LinearLayout searchControlLayout = new LinearLayout(toolbarContext);
		this.searchControlView = searchControlLayout;
		searchControlLayout.setOrientation(LinearLayout.HORIZONTAL);
		searchControlLayout.setGravity(Gravity.CENTER_VERTICAL);
		int buttonPadding = (int) (10f * density);
		searchResultText = new Button(toolbarContext, null, android.R.attr.borderlessButtonStyle);
		ThemeEngine.applyStyle(searchResultText);
		ViewUtils.setTextSizeScaled(searchResultText, 11);
		searchResultText.setPadding((int) (14f * density), 0, (int) (14f * density), 0);
		searchResultText.setMinimumWidth(0);
		searchResultText.setMinWidth(0);
		searchResultText.setOnClickListener(v -> showSearchDialog());
		searchControlLayout.addView(searchResultText, LinearLayout.LayoutParams.WRAP_CONTENT,
				LinearLayout.LayoutParams.WRAP_CONTENT);
		ImageView backButtonView = new ImageView(toolbarContext, null, android.R.attr.borderlessButtonStyle);
		backButtonView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
		backButtonView.setImageDrawable(getActionBarIcon(R.attr.iconActionBack));
		backButtonView.setPadding(buttonPadding, buttonPadding, buttonPadding, buttonPadding);
		backButtonView.setOnClickListener(v -> findNext(-1));
		searchControlLayout.addView(backButtonView, (int) (48f * density), (int) (48f * density));
		ImageView forwardButtonView = new ImageView(toolbarContext, null, android.R.attr.borderlessButtonStyle);
		forwardButtonView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
		forwardButtonView.setImageDrawable(getActionBarIcon(R.attr.iconActionForward));
		forwardButtonView.setPadding(buttonPadding, buttonPadding, buttonPadding, buttonPadding);
		forwardButtonView.setOnClickListener(v -> findNext(1));
		searchControlLayout.addView(forwardButtonView, (int) (48f * density), (int) (48f * density));
		for (int i = 0, last = searchControlLayout.getChildCount() - 1; i <= last; i++) {
			View view = searchControlLayout.getChildAt(i);
			if (i == 0) {
				ViewUtils.setNewMarginRelative(view, (int) (-6f * density), null, null, null);
			}
			if (i == last) {
				ViewUtils.setNewMarginRelative(view, null, null, (int) (6f * density), null);
			} else {
				ViewUtils.setNewMarginRelative(view, null, null, (int) (-6f * density), null);
			}
		}
		FrameLayout searchProcessLayout = new FrameLayout(toolbarContext);
		ProgressBar searchProgress = new ProgressBar(toolbarContext, null, android.R.attr.progressBarStyleSmall);
		int color = ResourceUtils.getColor(toolbarContext, android.R.attr.textColorPrimary);
		searchProgress.setIndeterminateTintList(ColorStateList.valueOf(color));
		com.mishiranu.dashchan.widget.InterfaceAppearance.standardCompactLoading(searchProgress);
		searchProcessLayout.addView(searchProgress, (int) (20f * density), (int) (20f * density));
		((FrameLayout.LayoutParams) searchProgress.getLayoutParams()).gravity = Gravity.CENTER;
		ViewUtils.setNewMarginRelative(searchProgress, (int) (12f * density), 0, (int) (16f * density), 0);
		searchProcessView = searchProcessLayout;

		InitRequest initRequest = getInitRequest();
		ExtractViewModel extractViewModel = getViewModel(ExtractViewModel.class);
		ReadViewModel readViewModel = getViewModel(ReadViewModel.class);
		readViewModel.init(uiManager.callback().getWatcherClient(), page.chanName, page.boardName, page.threadNumber);
		if (initRequest.threadTitle != null && parcelableExtra.threadTitle == null) {
			parcelableExtra.threadTitle = initRequest.threadTitle;
		}
		if (initRequest.postNumber != null) {
			parcelableExtra.scrollToPostNumber = initRequest.postNumber;
		}
		PostingService.NewPostData newPost = consumeNewPostData();
		boolean load = initRequest.recovered == null && (threadExpired || initRequest.shouldLoad || newPost != null);
		if (initRequest.recovered != null) readViewModel.recover(initRequest.recovered.posts());
		if (windowedMode) {
			pendingWindowListPosition = takeListPosition();
			if (initRequest.errorItem != null && !load) {
				switchError(initRequest.errorItem);
			} else {
				int position = pendingWindowListPosition != null ? pendingWindowListPosition.position : -1;
				PagesDatabase.ThreadKey threadKey = new PagesDatabase.ThreadKey(page.chanName,
						page.boardName, page.threadNumber);
				PostsWindowCache.Window cachedWindow = PostsWindowCache.getInstance().get(threadKey);
				boolean cachedPosition = cachedWindow != null && (position >= 0
						? cachedWindow.containsPosition(position) : parcelableExtra.scrollToPostNumber != null
								? cachedWindow.postItems.containsKey(parcelableExtra.scrollToPostNumber) : true);
				if (cachedPosition) {
					adapter.setWindow(cachedWindow);
					if (!cachedWindow.postNumbers.isEmpty()) {
						recordHistoryVisit();
					}
					if (pendingWindowListPosition != null && pendingWindowListPosition.position >= 0) {
						pendingWindowListPosition.apply(recyclerView);
						pendingWindowListPosition = null;
					}
					recyclerView.getPullable().cancelBusyState();
					switchList();
					markThreadOpenFirstWindowShown(cachedWindow);
				}
				if (initRequest.recovered == null) loadPostsWindow(parcelableExtra.scrollToPostNumber, position, false);
				if (load && !readViewModel.hasTaskOrValue()) {
					refreshPostsWithoutIndication(newPost);
				}
				if (!cachedPosition && adapter.getItemCount() == 0) {
					recyclerView.getPullable().startBusyState(PullableWrapper.Side.BOTH);
					switchProgress();
				}
			}
		} else if (initRequest.errorItem != null && !load) {
			switchError(initRequest.errorItem);
		} else {
			boolean extract = true;
			if (retainableExtra.cache != null && retainableExtra.postItems.size() > 0) {
				extract = false;
				decodeThreadExtra();
				if (adapter.setRemoveHiddenPosts(Preferences.isRemoveHiddenPosts())) {
					updateImportantPostsFastScrollBarDecorationData();
				}
				onExtractPostsCompleteInternal(true, null);
				String searchSubmitQuery = getInitSearch().submitQuery;
				if (searchSubmitQuery == null) {
					retainableExtra.searching = false;
				}
				if (retainableExtra.searching && !retainableExtra.searchPostNumbers.isEmpty()) {
					setCustomSearchView(searchControlView);
					updateSearchTitle();
				}
				if (retainableExtra.dialogsState != null) {
					uiManager.dialog().restoreState(adapter.getConfigurationSet(), retainableExtra.dialogsState);
					retainableExtra.dialogsState.dropState();
					retainableExtra.dialogsState = null;
				}
			} else {
				retainableExtra.cache = null;
				if (!retainableExtra.postItems.isEmpty()) {
					throw new IllegalStateException();
				}
				retainableExtra.initialExtract = true;
				retainableExtra.searching = false;
			}
			boolean progress = false;
			if (extractViewModel.hasTaskOrValue()) {
				progress = true;
			} else if (extract && initRequest.recovered == null) {
				extractPostsWithoutIndication(PagesDatabase.Cleanup.NONE);
				progress = true;
			}
			if (readViewModel.hasTaskOrValue()) {
				progress = true;
			} else if (load) {
				refreshPostsWithoutIndication(newPost);
				progress = true;
			}
			if (progress) {
				if (adapter.getItemCount() == 0) {
					recyclerView.getPullable().startBusyState(PullableWrapper.Side.BOTH);
					switchProgress();
				} else {
					recyclerView.getPullable().startBusyState(PullableWrapper.Side.BOTTOM);
				}
			}
		}
		if (adapter.setRemoveHiddenPosts(Preferences.isRemoveHiddenPosts())) {
			updateImportantPostsFastScrollBarDecorationData();
		}
		extractViewModel.observe(this, this);
		readViewModel.observe(this, this);
		if (retainableExtra.dialogsState != null) {
			retainableExtra.dialogsState.dropState();
			retainableExtra.dialogsState = null;
		}
		queueNextRefresh(true);
	}

	@Override
	protected void onResume() {
		hiddenThreadPrefetch.resume();
		scheduleHiddenThreadPrefetch();
		if (arhivachMode != null && arhivachMode.enabled && arhivachMode.media == null && arhivachTask == null) {
			requestArhivachImages();
		}
		MyPostsStorage.getInstance().getObservable().register(trackedRepliesChanged);
		refreshTrackedReplyVisibility();
		// Experimental toolbar preferences can change while this thread remains on the back stack.
		threadFabActions = Preferences.getEnabledThreadFabActions();
		threadFabClick = Preferences.getThreadFabPressAction(false);
		threadFabHold = Preferences.getThreadFabPressAction(true);
		threadFabRefreshAction = createThreadFabRefreshAction();
		threadFabRefreshHoldAction = createThreadFabRefreshHoldAction(threadFabRefreshAction);
		updateOptionsMenu();
		updateOriginalPostTitle();
		if (getAdapter().setRemoveHiddenPosts(Preferences.isRemoveHiddenPosts())) {
			updateImportantPostsFastScrollBarDecorationData();
		}
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		if (retainableExtra.userFlagsRevision >= 0 &&
				retainableExtra.userFlagsRevision < CommonDatabase.getInstance().getPosts().getFlagsRevision()) {
			refreshPostFlags();
		}
		if (retainableExtra.dialogsState != null) {
			retainableExtra.dialogsState.dropState();
			retainableExtra.dialogsState = null;
		}
		if (replySwipe != null) replySwipe.resume();
		scheduleSoyjakRetry();
	}

	private void dismissArhivachImagesToast() {
		if (arhivachImagesToastId == null) return;
		if (ClickableToast.isShowing(arhivachImagesToastId)) ClickableToast.cancel();
		arhivachImagesToastId = null;
	}

	@Override protected void onPause() {
		hiddenThreadPrefetch.pause();
		ConcurrentUtils.HANDLER.removeCallbacks(hiddenThreadPrefetchPass);
		dismissArhivachImagesToast();
		dismissArhivachEditedToast();
		MyPostsStorage.getInstance().getObservable().unregister(trackedRepliesChanged);
		stopTrackedReplyVisibility();
		ConcurrentUtils.HANDLER.removeCallbacks(soyjakRetry);
		if (replySwipe != null) replySwipe.pause();
	}

	private void updateOriginalPostTitle() {
		boolean show = Preferences.isShowOriginalPostTitle();
		if (showOriginalPostTitle != show) {
			showOriginalPostTitle = show;
			getAdapter().refreshOriginalPostTitle();
		}
	}

	private void loadPostsWindow(PostNumber postNumber, int position, boolean force) {
		if (!windowedMode) {
			return;
		}
		if (postsWindowTask != null) {
			boolean samePost = postNumber != null && CommonUtils.equals(postNumber, requestedWindowPostNumber);
			boolean nearbyPosition = postNumber == null && requestedWindowPostNumber == null && position >= 0 &&
					requestedWindowPosition >= 0 && Math.abs(position - requestedWindowPosition) <
					PostsWindowCache.WINDOW_SIZE / 2;
			if (samePost || nearbyPosition) {
				return;
			}
			postsWindowTask.cancel();
		}
		requestedWindowPosition = position;
		requestedWindowPostNumber = postNumber;
		Page page = getPage();
		postsWindowTask = new ReadPostsWindowTask(this, getChan(), page.boardName,
				page.threadNumber, postNumber, position, force, threadOpenDiagnosticSessionId);
		postsWindowTask.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
	}

	@Override
	public void onRequestWindow(int position) {
		PostsAdapter adapter = getAdapter();
		if (position < adapter.getWindowStartPosition() || position >= adapter.getWindowEndPosition()) {
			loadPostsWindow(null, position, false);
		}
	}

	@Override
	public void onRequestPost(PostNumber postNumber) {
		pendingDialogPostNumber = postNumber;
		loadPostsWindow(postNumber, -1, false);
	}

	@Override
	public void onReadPostsWindowComplete(ReadPostsWindowTask task, ReadPostsWindowTask.Result result) {
		if (task != postsWindowTask) {
			return;
		}
		postsWindowTask = null;
		if (!windowedMode) {
			return;
		}
		if (result == null || result.window == null) {
			requestedWindowPostNumber = null;
			requestedWindowPosition = -1;
			if (pendingDialogPostNumber != null) {
				pendingDialogPostNumber = null;
				ClickableToast.show(R.string.post_is_not_found);
			}
			if (getAdapter().getItemCount() == 0) {
				switchError(new ErrorItem(ErrorItem.Type.UNKNOWN));
			}
			return;
		}

		PostNumber requestedPostNumber = requestedWindowPostNumber;
		int requestedPosition = requestedWindowPosition;
		requestedWindowPostNumber = null;
		requestedWindowPosition = -1;
		// The drawer already covers most of the destination while it closes. Apply the prepared small window
		// immediately behind it instead of holding a ready result until onDrawerClosed. This preserves the
		// concurrent transition and removes the fixed drawer-animation-length loading delay.
		ThreadOpenDiagnostics.mark(threadOpenDiagnosticSessionId, "first_window_ready",
				result.window.postNumbers.size(), result.window.totalCount);
		applyReadPostsWindowResult(result, requestedPostNumber, requestedPosition);
	}

	private void applyReadPostsWindowResult(ReadPostsWindowTask.Result result,
			PostNumber requestedPostNumber, int requestedPosition) {
		ThreadOpenDiagnostics.Operation applyOperation = ThreadOpenDiagnostics.beginOperation(
				threadOpenDiagnosticSessionId, "first_window_apply");
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		applyPostFlags(retainableExtra, result.flags);
		Pair<PostNumber, Integer> storedPosition = null;
		if (result.stateExtra != null) {
			storedPosition = decodeThreadState(result.stateExtra.state);
			retainableExtra.threadExtra = result.stateExtra.extra;
			decodeThreadExtra();
		}
		retainableExtra.archivedThreadUri = result.archivedThreadUri;
		retainableExtra.uniquePosters = result.uniquePosters;
		if (pendingWindowListPosition == null && requestedPostNumber == null && requestedPosition < 0 &&
				storedPosition != null && !result.window.postItems.containsKey(storedPosition.first)) {
			pendingWindowListPosition = new ListPosition(-1, storedPosition.second);
			loadPostsWindow(storedPosition.first, -1, false);
			ThreadOpenDiagnostics.endOperation(applyOperation, "redirected", -1, result.window.totalCount);
			return;
		}

		PostsAdapter adapter = getAdapter();
		adapter.setWindow(result.window);
		adapter.invalidateHidden();
		if (pendingDialogPostNumber != null) {
			PostItem postItem = adapter.findPostItem(pendingDialogPostNumber);
			if (postItem != null) {
				getUiManager().dialog().displaySingle(adapter.getConfigurationSet(), postItem);
			} else {
				ClickableToast.show(R.string.post_is_not_found);
			}
			pendingDialogPostNumber = null;
		}
		PaddedRecyclerView recyclerView = getRecyclerView();
		if (pendingWindowListPosition != null) {
			if (pendingWindowListPosition.position >= 0) {
				pendingWindowListPosition.apply(recyclerView);
			} else if (storedPosition != null) {
				int position = adapter.positionOfPostNumber(storedPosition.first);
				if (position >= 0) {
					new ListPosition(position, pendingWindowListPosition.offset).apply(recyclerView);
				}
			}
			pendingWindowListPosition = null;
		} else if (requestedPostNumber != null) {
			int position = adapter.positionOfPostNumber(requestedPostNumber);
			if (position >= 0) {
				((LinearLayoutManager) recyclerView.getLayoutManager()).scrollToPositionWithOffset(position, 0);
			}
		} else if (requestedPosition >= 0) {
			((LinearLayoutManager) recyclerView.getLayoutManager()).scrollToPositionWithOffset(requestedPosition, 0);
		} else if (storedPosition != null) {
			int position = adapter.positionOfPostNumber(storedPosition.first);
			if (position >= 0) {
				new ListPosition(position, storedPosition.second).apply(recyclerView);
			}
		}

		if (!result.window.postNumbers.isEmpty()) {
			recordHistoryVisit();
		}
		recyclerView.getPullable().cancelBusyState();
		switchList();
		markThreadOpenFirstWindowShown(result.window);
		updateOptionsMenu();
		if (result.window.totalCount > 0) {
			ExtractViewModel extractViewModel = getViewModel(ExtractViewModel.class);
			if (!extractViewModel.hasTaskOrValue()) {
				extractPostsWithoutIndication(PagesDatabase.Cleanup.NONE);
			}
		}
		ThreadOpenDiagnostics.endOperation(applyOperation, "ready", result.window.postNumbers.size(),
				result.window.totalCount);
	}

	private void markThreadOpenFirstWindowShown(PostsWindowCache.Window window) {
		if (threadOpenDiagnosticSessionId <= 0 || threadOpenFirstWindowShown) {
			return;
		}
		threadOpenFirstWindowShown = true;
		int sessionId = threadOpenDiagnosticSessionId;
		int posts = window.postNumbers.size();
		int totalPosts = window.totalCount;
		ThreadOpenDiagnostics.mark(sessionId, "first_window_applied", posts, totalPosts);
		getRecyclerView().postOnAnimation(() -> {
			if (threadOpenDiagnosticSessionId == sessionId && isRunning()) {
				ThreadOpenDiagnostics.mark(sessionId, "first_window_frame", posts, totalPosts);
			}
		});
	}

	@Override
	protected void onDestroy() {
		hiddenThreadPrefetch.pause();
		ConcurrentUtils.HANDLER.removeCallbacks(hiddenThreadPrefetchPass);
		dismissArhivachImagesToast();
		dismissArhivachEditedToast();
		cancelArhivachTask();
		stopTrackedReplyVisibility();
		clearSoyjakRefresh();
		CommonDatabase.getInstance().getPosts().getOwnPostObservable().unregister(ownPostObserver);
		if (replySwipe != null) { replySwipe.close(); replySwipe = null; }
		finishGalleryRefresh(new ErrorItem(ErrorItem.Type.UNKNOWN));
		stopRefresh();
		if (postsWindowTask != null) {
			postsWindowTask.cancel();
			postsWindowTask = null;
		}
		if (threadOpenFullPrepareOperation != null) {
			ThreadOpenDiagnostics.endOperation(threadOpenFullPrepareOperation, "destroyed", -1, -1);
			threadOpenFullPrepareOperation = null;
		}
		if (threadOpenDiagnosticSessionId > 0) {
			ThreadOpenDiagnostics.endSession(threadOpenDiagnosticSessionId, "destroyed");
			threadOpenDiagnosticSessionId = 0;
		}
		if (selectionMode != null) {
			selectionMode.finish();
			selectionMode = null;
		}
		getAdapter().cancelPreloading();
		getUiManager().dialog().closeDialogs(getAdapter().getConfigurationSet().stackInstance);
		getUiManager().observable().unregister(this);
		if (searchWorker != null) {
			searchWorker.cancel();
			searchWorker = null;
		}
		getRecyclerView().removeOnScrollListener(scrollListener);
		ConcurrentUtils.HANDLER.removeCallbacks(storePositionRunnable);
		storePositionRunnable.run();
		FavoritesStorage.getInstance().getObservable().unregister(this);
		PagesDatabase.getInstance().endThreadView(this);
		setCustomSearchView(null);
	}

	@Override
	protected void onNotifyAllAdaptersChanged() {
		getUiManager().dialog().notifyDataSetChangedToAll(getAdapter().getConfigurationSet().stackInstance);
	}

	@Override
	protected void onHandleNewPostDataList() {
		PostingService.NewPostData newPost = consumeNewPostData();
		if (newPost != null) {
			startProgressIfNecessary();
			refreshPostsWithoutIndication(newPost);
		}
	}

	private static final int SOYJAK_REFRESH_LIMIT = 3;
	private static final int SOYJAK_REFRESH_RETRY_MS = 5000;
	private final HashMap<PostNumber, Integer> pendingSoyjakPosts = new HashMap<>();
	private final Runnable soyjakRetry = this::runSoyjakRefresh;
	private int soyjakCacheGeneration;
	private boolean checkingSoyjakCache;

	public void refreshSoyjakPosts(Collection<PostNumber> postNumbers) {
		for (PostNumber number : postNumbers) pendingSoyjakPosts.putIfAbsent(number, 0);
		runSoyjakRefresh();
	}

	private void runSoyjakRefresh() {
		ConcurrentUtils.HANDLER.removeCallbacks(soyjakRetry);
		if (!isRunning() || getLifecycle().getCurrentState() != Lifecycle.State.RESUMED
				|| pendingSoyjakPosts.isEmpty() || checkingSoyjakCache
				|| getViewModel(ReadViewModel.class).hasPendingRead()) return;
		pendingSoyjakPosts.values().removeIf(attempts -> attempts >= SOYJAK_REFRESH_LIMIT);
		if (pendingSoyjakPosts.isEmpty()) return;
		for (Map.Entry<PostNumber, Integer> entry : pendingSoyjakPosts.entrySet()) {
			entry.setValue(entry.getValue() + 1);
		}
		refreshPosts(false);
	}

	private void checkSoyjakRefreshResult() {
		if (pendingSoyjakPosts.isEmpty()) return;
		ConcurrentUtils.HANDLER.removeCallbacks(soyjakRetry);
		checkingSoyjakCache = true;
		int generation = ++soyjakCacheGeneration;
		Page page = getPage();
		if (page == null || page.threadNumber == null) {
			clearSoyjakRefresh();
			return;
		}
		PagesDatabase.ThreadKey key = new PagesDatabase.ThreadKey(page.chanName, page.boardName, page.threadNumber);
		Set<PostNumber> checking = new HashSet<>(pendingSoyjakPosts.keySet());
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
			try {
				// The adapter may contain only one window of a large thread.
				checking.retainAll(PagesDatabase.getInstance().getPostNumbers(key));
			} catch (RuntimeException e) {
				ConcurrentUtils.HANDLER.post(() -> {
					if (generation == soyjakCacheGeneration) clearSoyjakRefresh();
				});
				return;
			}
			ConcurrentUtils.HANDLER.post(() -> {
				if (generation != soyjakCacheGeneration) return;
				// Reset even when the page paused during the cache check, otherwise the
				// pending refresh would remain blocked after resume.
				checkingSoyjakCache = false;
				if (!isRunning()) return;
				pendingSoyjakPosts.keySet().removeAll(checking);
				pendingSoyjakPosts.values().removeIf(attempts -> attempts >= SOYJAK_REFRESH_LIMIT);
				scheduleSoyjakRetry();
			});
		});
	}

	private void scheduleSoyjakRetry() {
		ConcurrentUtils.HANDLER.removeCallbacks(soyjakRetry);
		if (!pendingSoyjakPosts.isEmpty() && !checkingSoyjakCache
				&& getLifecycle().getCurrentState() == Lifecycle.State.RESUMED) {
			ConcurrentUtils.HANDLER.postDelayed(soyjakRetry, SOYJAK_REFRESH_RETRY_MS);
		}
	}

	private void clearSoyjakRefresh() {
		++soyjakCacheGeneration;
		checkingSoyjakCache = false;
		pendingSoyjakPosts.clear();
		ConcurrentUtils.HANDLER.removeCallbacks(soyjakRetry);
	}

	@Override
	protected void onScrollToPost(PostNumber postNumber) {
		int position = getAdapter().positionOfPostNumber(postNumber);
		com.mishiranu.dashchan.media.VideoDiagnostics.recordImageCache("thread_sync", "target", null, null,
				"found=" + (position >= 0) + " index=" + position + " windowed=" + windowedMode);
		if (position >= 0) {
			getUiManager().dialog().closeDialogs(getAdapter().getConfigurationSet().stackInstance);
			ListViewUtils.smoothScrollToPosition(getRecyclerView(), position);
		} else if (windowedMode) {
			loadPostsWindow(postNumber, -1, false);
		}
	}

	@Override
	protected void onRequestStoreExtra(boolean saveToStack) {
		PostsAdapter adapter = getAdapter();
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		if (retainableExtra.dialogsState != null) {
			retainableExtra.dialogsState.dropState();
		}
		retainableExtra.dialogsState = adapter.getConfigurationSet().stackInstance.collectState(!saveToStack);
		ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
		parcelableExtra.selectedPosts = null;
		if (selectionMode != null && !saveToStack) {
			ArrayList<PostItem> selected = adapter.getSelectedItems();
			parcelableExtra.selectedPosts = new HashSet<>(selected.size());
			for (PostItem postItem : selected) {
				parcelableExtra.selectedPosts.add(postItem.getPostNumber());
			}
		}
	}

	@Override
	public String obtainTitle() {
		ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
		if (!StringUtils.isEmptyOrWhitespace(parcelableExtra.threadTitle)) {
			return parcelableExtra.threadTitle;
		} else {
			Page page = getPage();
			return StringUtils.formatThreadTitle(page.chanName, page.boardName, page.threadNumber);
		}
	}

	@Override
	public void onItemClick(View view, PostItem postItem) {
		if (selectionMode != null) {
			getAdapter().toggleItemSelected(postItem);
			selectionMode.setTitle(ResourceUtils.getColonString(getResources(), R.string.selected,
					getAdapter().getSelectedCount()));
			return;
		}
		getUiManager().interaction().handlePostClick(view, postStateProvider, postItem, getAdapter());
	}

	@Override
	public boolean onItemLongClick(PostItem postItem) {
		if (selectionMode != null) {
			return false;
		}
		getUiManager().interaction().handlePostContextMenu(getAdapter().getConfigurationSet(), postItem);
		return true;
	}

	private void setPostUserPost(PostItem postItem, boolean userPost) {
		userFlagEdits++;
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		if (userPost) {
			retainableExtra.userPosts.add(postItem.getPostNumber());
		} else {
			retainableExtra.userPosts.remove(postItem.getPostNumber());
		}
		CommonDatabase.getInstance().getPosts().setFlags(true, getPage().chanName, postItem.getBoardName(),
				postItem.getThreadNumber(), postItem.getPostNumber(),
				retainableExtra.hiddenPosts.get(postItem.getPostNumber()), userPost);
		if (Preferences.isTrackMyPostsEnabled()) {
			if (userPost) {
				MyPostsStorage.getInstance().add(getPage().chanName, postItem.getBoardName(),
						postItem.getThreadNumber(), postItem.getPostNumber(),
						HtmlParser.clear(postItem.getPost().comment), postItem.getPost().timestamp);
			} else {
				MyPostsStorage.getInstance().remove(getPage().chanName, postItem.getBoardName(),
						postItem.getThreadNumber(), postItem.getPostNumber());
			}
		}
	}

	private long userFlagEdits;
	private final Consumer<PagesDatabase.ThreadKey> ownPostObserver = key -> {
		if (isRunning() && key.equals(getPostFlagsThreadKey())) refreshPostFlags();
	};

	private PagesDatabase.ThreadKey getPostFlagsThreadKey() {
		Page page = getPage();
		return new PagesDatabase.ThreadKey(page.chanName, page.boardName, page.threadNumber);
	}

	private void refreshPostFlags() {
		long edit = userFlagEdits;
		CommonDatabase.getInstance().getPosts().readFlagsAsync(getPostFlagsThreadKey(), flags -> {
			if (!isRunning()) return;
			if (edit != userFlagEdits) {
				// The manual change was queued after this read. Pick it up with the next snapshot.
				refreshPostFlags();
				return;
			}
			RetainableExtra extra = getRetainableExtra(RetainableExtra.FACTORY);
			if (flags.revision <= extra.userFlagsRevision) return;
			boolean changed = PostsExtractController.replaceUserFlags(extra.userPosts, flags, extra.userFlagsRevision);
			extra.userFlagsRevision = flags.revision;
			if (changed) {
				notifyAllAdaptersChanged();
				updateImportantPostsFastScrollBarDecorationData();
			}
		});
	}

	private static boolean applyPostFlags(RetainableExtra extra, PostsDatabase.Flags flags) {
		if (!PostsExtractController.replaceFlags(extra.hiddenPosts, extra.userPosts, flags, extra.userFlagsRevision)) {
			return false;
		}
		extra.userFlagsRevision = Math.max(extra.userFlagsRevision, flags.revision);
		return true;
	}

	private void setPostHideState(PostItem postItem, PostItem.HideState hideState) {
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		retainableExtra.hiddenPosts.set(postItem.getPostNumber(), hideState);
		CommonDatabase.getInstance().getPosts().setFlags(true, getPage().chanName, postItem.getBoardName(),
				postItem.getThreadNumber(), postItem.getPostNumber(),
				hideState, retainableExtra.userPosts.contains(postItem.getPostNumber()));
		postItem.setHidden(hideState, null);
	}

	/** Business rules shared by the ordinary toolbar and the opt-in floating menu. */
	public boolean usesThreadFabMenu() {
		return Preferences.isThreadFabMenuEnabled()
				&& !threadFabActions.isEmpty()
				&& !getChan().configuration.getOption(ChanConfiguration.OPTION_LOCAL_MODE);
	}

	public boolean canShowThreadFabMenu() {
		if (!isRunning() || !usesThreadFabMenu() || selectionMode != null) return false;
		boolean hasAction = false;
		for (ThreadFabAction action : threadFabActions) {
			if (isThreadFabActionAvailable(action)) {
				hasAction = true;
				break;
			}
		}
		if (!hasAction) return false;
		PostsAdapter adapter = getAdapter();
		return adapter.getItemCount() > 0 && adapter.getItem(adapter.isWindowed() ? adapter.getWindowStartPosition() : 0) != null;
	}

	private boolean canArchiveThread() {
		return !windowedMode && (!ChanManager.getInstance().getArchiveChanNames(getPage().chanName).isEmpty()
				|| !getChan().configuration.getOption(ChanConfiguration.OPTION_LOCAL_MODE));
	}

	private boolean canOpenSoyjakReply() {
		Page page = getPage();
		return getChan().configuration instanceof SoyjakChanConfiguration configuration
				&& !StringUtils.isEmpty(page.boardName) && !StringUtils.isEmpty(page.threadNumber)
				&& configuration.isWebsiteReplyEnabled();
	}

	private void openSoyjakReplyPage() {
		Page page = getPage();
		Chan chan = getChan();
		Uri uri = chan.locator.safe(false).createThreadUri(page.boardName, page.threadNumber);
		if (SoyjakReaderPage.isSite(uri) && chan.locator.safe(false).isThreadUri(uri)) {
			((FragmentHandler) getContext()).pushFragment(BrowserFragment.forSoyjakReply(uri));
		} else {
			ClickableToast.show(R.string.unknown_address);
		}
	}

	private boolean isThreadFabActionAvailable(ThreadFabAction action) {
		switch (action) {
			case REPLY: return canOpenSoyjakReply() || replyable != null && replyable.onRequestReply(false);
			case ARCHIVE: return canArchiveThread();
			case GALLERY: return !windowedMode;
			default: return true;
		}
	}

	private boolean hasThreadFabAction(ThreadFabAction action) {
		return usesThreadFabMenu() && threadFabActions.contains(action) && isThreadFabActionAvailable(action);
	}

	private boolean hasReachableThreadFabAction(ThreadFabAction action) {
		if (!hasThreadFabAction(action)) return false;
		ThreadFabAction click = getThreadFabClickChoice();
		return click == null || threadFabHold == ThreadFabPressAction.MENU || click == action
				|| threadFabHold.action == action;
	}

	public List<ThreadFabMenu.Action> getThreadFabActions() {
		ArrayList<ThreadFabMenu.Action> actions = new ArrayList<>(threadFabActions.size());
		for (ThreadFabAction action : threadFabActions) {
			if (isThreadFabActionAvailable(action)) actions.add(getThreadFabAction(action));
		}
		return actions;
	}

	private ThreadFabAction getThreadFabClickChoice() {
		ThreadFabAction action = threadFabClick == ThreadFabPressAction.AUTO && threadFabActions.size() == 1
				? threadFabActions.get(0) : threadFabClick.action;
		return action != null && threadFabActions.contains(action) && isThreadFabActionAvailable(action) ? action : null;
	}

	public ThreadFabMenu.Action getThreadFabClickAction() {
		ThreadFabAction action = getThreadFabClickChoice();
		return action != null ? getThreadFabAction(action) : ThreadFabMenu.OPEN_MENU;
	}

	public ThreadFabMenu.Action getThreadFabHoldAction() {
		if (threadFabHold == ThreadFabPressAction.MENU) return ThreadFabMenu.OPEN_MENU;
		if (threadFabHold == ThreadFabPressAction.AUTO) {
			// Keep the previous refresh shortcut for the automatic one-action button.
			if (threadFabClick == ThreadFabPressAction.AUTO && threadFabActions.size() == 1
					&& threadFabActions.get(0) == ThreadFabAction.REFRESH && !hasReadTask() && !hasExtractTask()) {
				return threadFabRefreshHoldAction;
			}
			return null;
		}
		ThreadFabAction action = threadFabHold.action;
		return action != null && hasThreadFabAction(action) ? getThreadFabAction(action) : ThreadFabMenu.NO_ACTION;
	}

	private static final ThreadFabMenu.Action FAB_REPLY = new ThreadFabMenu.Action(
			R.id.menu_add_post, R.string.reply, R.drawable.ic_reply, true, true);
	private static final ThreadFabMenu.Action FAB_REFRESH_BUSY = new ThreadFabMenu.Action(
			R.id.menu_refresh, R.string.thread_fab_refresh, R.drawable.ic_refresh, false, false);
	private static final ThreadFabMenu.Action FAB_ADD_FAVORITE = new ThreadFabMenu.Action(
			R.id.menu_star_text, R.string.add_to_favorites, R.drawable.ic_star_outline, true, false);
	private static final ThreadFabMenu.Action FAB_REMOVE_FAVORITE = new ThreadFabMenu.Action(
			R.id.menu_unstar_text, R.string.remove_from_favorites, R.drawable.ic_star, true, false, true);
	private static final ThreadFabMenu.Action FAB_ARCHIVE = new ThreadFabMenu.Action(
			R.id.menu_archive, R.string.thread_fab_save, R.drawable.ic_save, true, true);
	private static final ThreadFabMenu.Action FAB_GALLERY = new ThreadFabMenu.Action(
			R.id.menu_gallery, R.string.gallery, R.drawable.ic_photo_library, true, true);

	private static ThreadFabMenu.Action createThreadFabRefreshAction() {
		ThreadFabRefreshLongPress option = Preferences.getThreadFabRefreshLongPress();
		return new ThreadFabMenu.Action(R.id.menu_refresh, R.string.thread_fab_refresh, R.drawable.ic_refresh,
				true, false, false, option.menuId, option.titleResId, option != ThreadFabRefreshLongPress.RELOAD);
	}

	private static ThreadFabMenu.Action createThreadFabRefreshHoldAction(ThreadFabMenu.Action refresh) {
		return new ThreadFabMenu.Action(refresh.longPressId, refresh.longPressTitle, 0, true,
				refresh.longPressOpensSurface);
	}

	private ThreadFabMenu.Action getThreadFabAction(ThreadFabAction action) {
		return switch (action) {
			case REPLY -> FAB_REPLY;
			case REFRESH -> hasReadTask() || hasExtractTask() ? FAB_REFRESH_BUSY : threadFabRefreshAction;
			case FAVORITE -> {
				Page page = getPage();
				boolean favorite = FavoritesStorage.getInstance().hasFavorite(page.chanName, page.boardName, page.threadNumber);
				yield favorite ? FAB_REMOVE_FAVORITE : FAB_ADD_FAVORITE;
			}
			case ARCHIVE -> FAB_ARCHIVE;
			case GALLERY -> FAB_GALLERY;
		};
	}

	public void performThreadFabAction(int id) {
		performThreadAction(id, true);
	}

	private boolean performThreadAction(int id, boolean fromFab) {
		Page page = getPage();
		if (id == R.id.menu_add_post) {
			if (replyable != null && replyable.onRequestReply(false)) {
				getUiManager().navigator().navigatePosting(page.chanName, page.boardName, page.threadNumber);
			} else if (canOpenSoyjakReply()) {
				openSoyjakReplyPage();
			}
		} else if (id == R.id.menu_soyjak_reply_with_file) {
			if (canOpenSoyjakReply()) openSoyjakReplyPage();
		} else if (id == R.id.menu_refresh || id == R.id.menu_reload) {
			if (!hasReachableThreadFabAction(ThreadFabAction.REFRESH) || !hasReadTask() && !hasExtractTask()) {
				refreshPosts(id == R.id.menu_reload);
			}
		} else if (id == R.id.menu_star_text || id == R.id.menu_star_icon) {
			FavoritesStorage.getInstance().add(page.chanName, page.boardName, page.threadNumber,
					getParcelableExtra(ParcelableExtra.FACTORY).threadTitle, true);
			updateOptionsMenu();
		} else if (id == R.id.menu_unstar_text || id == R.id.menu_unstar_icon) {
			FavoritesStorage.getInstance().remove(page.chanName, page.boardName, page.threadNumber);
			updateOptionsMenu();
		} else if (id == R.id.menu_archive) {
			if (!canArchiveThread()) return true;
			String threadTitle = null;
			ArrayList<Post> posts = new ArrayList<>();
			for (PostItem postItem : getAdapter()) {
				if (threadTitle == null) threadTitle = StringUtils.emptyIfNull(postItem.getSubjectOrComment());
				posts.add(postItem.getPost());
			}
			getUiManager().dialog().performSendArchiveThread(getFragmentManager(),
					page.chanName, page.boardName, page.threadNumber, threadTitle, posts);
		} else if (id == R.id.menu_gallery || id == R.id.menu_gallery_toolbar) {
			if (!windowedMode) openThreadGallery();
		} else if (id == R.id.menu_erase) {
			performThreadCleanup(PagesDatabase.Cleanup.ERASE, R.string.erase,
					R.string.thread_will_be_deleted_from_cache__sentence, fromFab);
		} else if (id == R.id.menu_clear_old) {
			performThreadCleanup(PagesDatabase.Cleanup.OLD, R.string.clear_old,
					R.string.old_posts_will_be_deleted__sentence, fromFab);
		} else if (id == R.id.menu_clear_deleted) {
			performThreadCleanup(PagesDatabase.Cleanup.DELETED, R.string.clear_deleted,
					R.string.deleted_posts_will_be_deleted__sentence, fromFab);
		} else return false;
		return true;
	}

	@Override
	public void onCreateOptionsMenu(Menu menu) {
		menu.add(0, R.id.menu_add_post, 0, R.string.reply)
				.setIcon(getActionBarIcon(R.attr.iconActionAddPost))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
		menu.add(0, R.id.menu_soyjak_reply_with_file, 0, R.string.soyjak_reply_with_file);
		menu.add(0, R.id.menu_search, 0, R.string.search)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW);
		menu.add(0, R.id.menu_gallery, 0, R.string.gallery);
		if (arhivachMode != null) {
			menu.add(0, R.id.menu_arhivach_images, 999, R.string.arhivach_images_show)
					.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		}
		android.graphics.drawable.Drawable galleryIcon = getToolbarContext()
				.getDrawable(R.drawable.ic_photo_library).mutate();
		galleryIcon.setTint(ResourceUtils.getColor(getToolbarContext(), android.R.attr.textColorPrimary));
		// Keep the shortcut next to overflow, even on narrow portrait screens.
		menu.add(0, R.id.menu_gallery_toolbar, 1000, R.string.gallery).setIcon(galleryIcon)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		menu.add(0, R.id.menu_select, 0, R.string.select);
		menu.add(0, R.id.menu_thread_title, 0, R.string.thread_title).setCheckable(true);
		SubMenu contentsMenu = menu.addSubMenu(0, R.id.menu_contents, 0, R.string.contents);
		contentsMenu.getItem().setIcon(getActionBarIcon(R.attr.iconActionSync))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
		contentsMenu.add(0, R.id.menu_refresh, 0, R.string.refresh);
		contentsMenu.add(0, R.id.menu_reload, 0, R.string.reload);
		contentsMenu.add(0, R.id.menu_erase, 0, R.string.erase);
		contentsMenu.add(0, R.id.menu_clear_old, 0, R.string.clear_old);
		contentsMenu.add(0, R.id.menu_clear_deleted, 0, R.string.clear_deleted);
		menu.add(0, R.id.menu_translate, 0, R.string.translate_posts)
				.setIcon(getActionBarIcon(R.attr.iconActionTranslate))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
		menu.add(0, R.id.menu_summary, 0, R.string.summary);
		menu.add(0, R.id.menu_hidden_posts, 0, R.string.hidden_posts);
		menu.addSubMenu(0, R.id.menu_appearance, 0, R.string.appearance);
		menu.add(0, R.id.menu_star_text, 0, R.string.add_to_favorites);
		menu.add(0, R.id.menu_unstar_text, 0, R.string.remove_from_favorites);
		menu.add(0, R.id.menu_star_icon, 0, R.string.add_to_favorites)
				.setIcon(getActionBarIcon(R.attr.iconActionAddToFavorites))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		menu.add(0, R.id.menu_unstar_icon, 0, R.string.remove_from_favorites)
				.setIcon(getActionBarIcon(R.attr.iconActionRemoveFromFavorites))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		menu.add(0, R.id.menu_open_original_thread, 0, R.string.open_original);
		menu.add(0, R.id.menu_archive, 0, R.string.archive__verb);
	}

	@Override
	public void onPrepareOptionsMenu(Menu menu) {
		Page page = getPage();
		PostsAdapter adapter = getAdapter();
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		menu.findItem(R.id.menu_add_post).setVisible(isThreadFabActionAvailable(ThreadFabAction.REPLY)
				&& !hasReachableThreadFabAction(ThreadFabAction.REPLY));
		menu.findItem(R.id.menu_soyjak_reply_with_file).setVisible(canOpenSoyjakReply());
		menu.findItem(R.id.menu_search).setVisible(!windowedMode);
		menu.findItem(R.id.menu_thread_title).setChecked(Preferences.isShowOriginalPostTitle());
		MenuItem eye = menu.findItem(R.id.menu_arhivach_images);
		if (eye != null && arhivachMode != null) {
			boolean enabled = arhivachMode.enabled;
			boolean pending = enabled && arhivachMode.media == null;
			android.graphics.drawable.Drawable icon = getToolbarContext().getDrawable(pending
					? R.drawable.ic_arhivach_wait : enabled ? R.drawable.ic_arhivach_eye : R.drawable.ic_pe_hide).mutate();
			icon.setTint(enabled ? ThemeEngine.getColorScheme(getToolbarContext()).linkColor
					: ResourceUtils.getColor(getToolbarContext(), android.R.attr.textColorPrimary));
			eye.setIcon(icon).setTitle(pending ? R.string.arhivach_images_cancel
					: enabled ? R.string.arhivach_images_hide : R.string.arhivach_images_show);
		}
		boolean floatingGallery = hasReachableThreadFabAction(ThreadFabAction.GALLERY);
		boolean galleryButton = Preferences.isThreadGalleryButtonEnabled() && !floatingGallery;
		menu.findItem(R.id.menu_gallery).setVisible(!windowedMode && !galleryButton && !floatingGallery);
		menu.findItem(R.id.menu_gallery_toolbar).setVisible(!windowedMode && galleryButton);
		// Pin the existing primary actions too: otherwise the required gallery shortcut consumes
		// an action slot and pushes refresh (or reply) into overflow on compact screens.
		int primaryActionMode = galleryButton && !windowedMode
				? MenuItem.SHOW_AS_ACTION_ALWAYS : MenuItem.SHOW_AS_ACTION_IF_ROOM;
		menu.findItem(R.id.menu_add_post).setShowAsAction(primaryActionMode);
		menu.findItem(R.id.menu_contents).setShowAsAction(primaryActionMode);
		menu.findItem(R.id.menu_summary).setVisible(!windowedMode);
		menu.findItem(R.id.menu_erase).setVisible(canCleanThread(PagesDatabase.Cleanup.ERASE));
		menu.findItem(R.id.menu_clear_old).setVisible(canCleanThread(PagesDatabase.Cleanup.OLD));
		menu.findItem(R.id.menu_clear_deleted).setVisible(canCleanThread(PagesDatabase.Cleanup.DELETED));
		menu.findItem(R.id.menu_hidden_posts).setVisible(hidePerformer.hasLocalFilters());
		MenuItem translateItem = menu.findItem(R.id.menu_translate);
		boolean showTranslation = TranslationController.isEnabledForChan(page.chanName);
		if (!showTranslation &&
				adapter.isTranslationEnabled()) {
			getParcelableExtra(ParcelableExtra.FACTORY).translationEnabled = false;
			adapter.setTranslationEnabled(false);
		}
		translateItem.setVisible(showTranslation);
		if (showTranslation) {
			translateItem.setTitle(adapter.isTranslationEnabled()
					? R.string.show_original_posts : R.string.translate_posts);
		}
		boolean isFavorite = FavoritesStorage.getInstance().hasFavorite(page.chanName, page.boardName,
				page.threadNumber);
		boolean iconFavorite = ResourceUtils.isTabletOrLandscape(getResources().getConfiguration());
		boolean toolbarFavorite = !hasReachableThreadFabAction(ThreadFabAction.FAVORITE);
		menu.findItem(R.id.menu_star_text).setVisible(toolbarFavorite && !iconFavorite && !isFavorite);
		menu.findItem(R.id.menu_unstar_text).setVisible(toolbarFavorite && !iconFavorite && isFavorite);
		menu.findItem(R.id.menu_star_icon).setVisible(toolbarFavorite && iconFavorite && !isFavorite);
		menu.findItem(R.id.menu_unstar_icon).setVisible(toolbarFavorite && iconFavorite && isFavorite);
		menu.findItem(R.id.menu_open_original_thread)
				.setVisible(Chan.getPreferred(null, retainableExtra.archivedThreadUri).name != null);
		menu.findItem(R.id.menu_archive).setVisible(canArchiveThread()
				&& !hasReachableThreadFabAction(ThreadFabAction.ARCHIVE));
		boolean floatingRefresh = hasReachableThreadFabAction(ThreadFabAction.REFRESH);
		if (floatingRefresh) {
			menu.findItem(R.id.menu_contents).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
		}
		menu.findItem(R.id.menu_refresh).setVisible(!floatingRefresh);
		menu.findItem(R.id.menu_reload).setTitle(floatingRefresh ? R.string.thread_fab_reload : R.string.reload);
	}

	private void openThreadGallery() {
		PostsAdapter adapter = getAdapter();
		int imageIndex = -1;
		PaddedRecyclerView recyclerView = getRecyclerView();
		View child = recyclerView.getChildAt(0);
		GalleryItem.Set gallerySet = getVisibleGallerySet();
		if (child != null) {
			int position = recyclerView.getChildAdapterPosition(child);
			OUTER: for (int v = 0; v <= 1; v++) {
				for (PostItem postItem : adapter.iterate(v == 0, position)) {
					imageIndex = gallerySet.findIndex(postItem);
					if (imageIndex >= 0) break OUTER;
				}
			}
		}
		getUiManager().navigator().navigateGallery(getPage().chanName, gallerySet, imageIndex,
				null, GalleryOverlay.NavigatePostMode.ENABLED, true);
	}

	private GalleryItem.Set getVisibleGallerySet() {
		PostsAdapter adapter = getAdapter();
		return adapter.getConfigurationSet().stackInstance.visibleGallery(adapter.getGallerySet());
	}

	@Override
	public boolean onOptionsItemSelected(MenuItem item) {
		Page page = getPage();
		PostsAdapter adapter = getAdapter();
		if (item.getItemId() == R.id.menu_arhivach_images && arhivachMode != null) {
			if (arhivachMode.enabled) disableArhivachImages();
			else requestArhivachImages();
			return true;
		}
		if (performThreadAction(item.getItemId(), false)) return true;
		if (item.getItemId() == R.id.menu_thread_title) {
			boolean show = !Preferences.isShowOriginalPostTitle();
			Preferences.setShowOriginalPostTitle(show);
			item.setChecked(Preferences.isShowOriginalPostTitle());
			updateOriginalPostTitle();
			updateOptionsMenu();
			return true;
		} else if (item.getItemId() == R.id.menu_select) {
			selectionMode = startActionMode(new SelectionCallback(this));
			return true;
		} else if (item.getItemId() == R.id.menu_translate) {
			if (!TranslationController.isEnabledForChan(page.chanName)) {
				ClickableToast.show(R.string.translation_package_unavailable);
				return true;
			}
			boolean enabled = !adapter.isTranslationEnabled();
			boolean initializing = false;
			if (enabled) {
				LinearLayoutManager layoutManager = (LinearLayoutManager) getRecyclerView().getLayoutManager();
				initializing = adapter.hasUntranslatedPosts(layoutManager.findFirstVisibleItemPosition(),
						layoutManager.findLastVisibleItemPosition());
			}
			getParcelableExtra(ParcelableExtra.FACTORY).translationEnabled = enabled;
			adapter.setTranslationEnabled(enabled);
			if (initializing) {
				ClickableToast.show(R.string.translation_initializing);
			}
			updateOptionsMenu();
			return true;
		} else if (item.getItemId() == R.id.menu_summary) {
			showSummaryDialog(getFragmentManager());
			return true;
		} else if (item.getItemId() == R.id.menu_hidden_posts) {
			List<String> localFilters = hidePerformer.getReadableLocalFilters(getContext());
			showHiddenPostsDialog(getFragmentManager(), localFilters);
			return true;
		} else if (item.getItemId() == R.id.menu_open_original_thread) {
			RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
			Chan chan = Chan.getPreferred(null, retainableExtra.archivedThreadUri);
			if (chan.name != null) {
				Uri uri = retainableExtra.archivedThreadUri;
				String boardName = chan.locator.safe(true).getBoardName(uri);
				String threadNumber = chan.locator.safe(true).getThreadNumber(uri);
				if (threadNumber != null) {
					PostItem originalPost = adapter.getItem(0);
					String threadTitle = originalPost != null ? originalPost.getSubjectOrComment()
							: getParcelableExtra(ParcelableExtra.FACTORY).threadTitle;
					getUiManager().navigator().navigatePosts(chan.name, boardName, threadNumber, null, threadTitle);
				}
			}
			return true;
		}
		return false;
	}

	private boolean canCleanThread(PagesDatabase.Cleanup cleanup) {
		PostsAdapter adapter = getAdapter();
		return switch (cleanup) {
			case ERASE -> adapter.getItemCount() > 0;
			case OLD -> adapter.hasOldPosts();
			case DELETED -> adapter.hasDeletedPosts();
			case NONE -> false;
		};
	}

	private void performThreadCleanup(PagesDatabase.Cleanup cleanup, int title, int message, boolean fromFab) {
		if (fromFab && !canCleanThread(cleanup)) {
			ClickableToast.show(R.string.thread_fab_nothing_to_clear);
		} else if (!fromFab && cleanup == PagesDatabase.Cleanup.OLD) {
			extractPosts(cleanup);
		} else {
			new InstanceDialog(getFragmentManager(), null, provider ->
					MotionDialogBuilder.standard(provider.getContext(), true)
							.setTitle(title)
							.setMessage(message)
							.setPositiveButton(fromFab ? title : android.R.string.ok, (d, w) -> {
								PostsPage postsPage = extract(provider);
								if (postsPage != null) postsPage.extractPosts(cleanup);
							})
							.setNegativeButton(android.R.string.cancel, null)
							.create());
		}
	}

	private static void showSummaryDialog(FragmentManager fragmentManager) {
		new InstanceDialog(fragmentManager, null, provider -> {
			Context context = provider.getContext();
			PostsPage postsPage = extract(provider);
			Page page = postsPage.getPage();
			RetainableExtra retainableExtra = postsPage.getRetainableExtra(RetainableExtra.FACTORY);
			int files = 0;
			int postsWithFiles = 0;
			int links = 0;
			for (PostItem postItem : postsPage.getAdapter()) {
				List<AttachmentItem> attachmentItems = postsPage.getAdapter().attachmentsFor(postItem);
				if (attachmentItems != null) {
					int itFiles = 0;
					for (AttachmentItem attachmentItem : attachmentItems) {
						AttachmentItem.GeneralType generalType = attachmentItem.getGeneralType();
						switch (generalType) {
							case FILE:
							case EMBEDDED: {
								itFiles++;
								break;
							}
							case LINK: {
								links++;
								break;
							}
						}
					}
					if (itFiles > 0) {
						postsWithFiles++;
						files += itFiles;
					}
				}
			}
			AlertDialog dialog = MotionDialogBuilder.standard(context).withPredictiveDismissal()
					.setTitle(R.string.summary)
					.setPositiveButton(android.R.string.ok, null)
					.create();
			SummaryLayout layout = SummaryLayout.standard(dialog);
			String boardName = page.boardName;
			if (boardName != null) {
				Chan chan = Chan.get(page.chanName);
				String title = chan.configuration.formatBoardTitle(boardName);
				layout.add(context.getString(R.string.board), title);
			}
			layout.add(context.getString(R.string.files__genitive), Integer.toString(files));
			layout.add(context.getString(R.string.posts_with_files__genitive), Integer.toString(postsWithFiles));
			layout.add(context.getString(R.string.links_attachments__genitive), Integer.toString(links));
			if (retainableExtra.uniquePosters > 0) {
				layout.add(context.getString(R.string.unique_posters__genitive),
						Integer.toString(retainableExtra.uniquePosters));
			}
			return dialog;
		});
	}

	private static void showHiddenPostsDialog(FragmentManager fragmentManager, List<String> localFilters) {
		boolean[] checked = new boolean[localFilters.size()];
		new InstanceDialog(fragmentManager, null, provider -> MotionDialogBuilder.standard(provider.getContext(), true)
				.setTitle(R.string.remove_rules)
				.setMultiChoiceItems(CommonUtils.toArray(localFilters, String.class),
						checked, (d, which, isChecked) -> checked[which] = isChecked)
				.setPositiveButton(android.R.string.ok, (d, which) -> {
					PostsPage postsPage = extract(provider);
					boolean hasDeleted = false;
					for (int i = 0, j = 0; i < checked.length; i++, j++) {
						if (checked[i]) {
							postsPage.hidePerformer.removeLocalFilter(j--);
							hasDeleted = true;
						}
					}
					if (hasDeleted) {
						PostsAdapter adapter = postsPage.getAdapter();
						adapter.invalidateHidden();
						postsPage.notifyAllAdaptersChanged();
						postsPage.encodeAndStoreThreadExtra();
						adapter.preloadPosts(((LinearLayoutManager) postsPage.getRecyclerView()
								.getLayoutManager()).findFirstVisibleItemPosition());
					}
				})
				.setNegativeButton(android.R.string.cancel, null)
				.create());
	}

	@Override
	public void onFavoritesUpdate(FavoritesStorage.FavoriteItem favoriteItem, FavoritesStorage.Action action) {
		switch (action) {
			case ADD:
			case REMOVE: {
				Page page = getPage();
				if (favoriteItem.equals(page.chanName, page.boardName, page.threadNumber)) {
					updateOptionsMenu();
				}
				break;
			}
		}
	}

	@Override
	public void onAppearanceOptionChanged(int what) {
		if (what == R.id.menu_spoilers || what == R.id.menu_my_posts || what == R.id.menu_sfw_mode) {
			notifyAllAdaptersChanged();
		}
	}

	private boolean onCreateSelection(ActionMode mode, Menu menu) {
		Page page = getPage();
		Chan chan = getChan();
		getAdapter().setSelectionModeEnabled(true);
		mode.setTitle(ResourceUtils.getColonString(getResources(),
				R.string.selected, getAdapter().getSelectedCount()));
		ChanConfiguration.Board board = chan.configuration.safe().obtainBoard(page.boardName);
		menu.add(0, R.id.menu_make_threadshot, 0, R.string.make_threadshot)
				.setIcon(getActionBarIcon(R.attr.iconActionMakeThreadshot))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		if (replyable != null && replyable.onRequestReply(false)) {
			menu.add(0, R.id.menu_reply, 0, R.string.reply)
					.setIcon(getActionBarIcon(R.attr.iconActionPaste))
					.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		}
		if (board.allowDeleting) {
			ChanConfiguration.Deleting deleting = chan.configuration.safe().obtainDeleting(page.boardName);
			if (deleting != null && deleting.multiplePosts) {
				menu.add(0, R.id.menu_delete, 0, R.string.delete)
						.setIcon(getActionBarIcon(R.attr.iconActionDelete))
						.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
			}
		}
		if (board.allowReporting) {
			ChanConfiguration.Reporting reporting = chan.configuration.safe().obtainReporting(page.boardName);
			if (reporting != null && reporting.multiplePosts) {
				menu.add(0, R.id.menu_report, 0, R.string.report)
						.setIcon(getActionBarIcon(R.attr.iconActionReport))
						.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
			}
		}
		return true;
	}

	private boolean onSelectionItemSelected(ActionMode mode, MenuItem item) {
		PostsAdapter adapter = getAdapter();
		if (item.getItemId() == R.id.menu_make_threadshot) {
			ArrayList<PostItem> postItems = adapter.getSelectedItems();
			if (postItems.size() > 0) {
				Page page = getPage();
				PostItem originalPost = adapter.getItem(0);
				String threadTitle = originalPost != null ? originalPost.getSubjectOrComment()
						: getParcelableExtra(ParcelableExtra.FACTORY).threadTitle;
				new ThreadshotPerformer(getFragmentManager(), page.chanName, page.boardName, page.threadNumber,
						threadTitle, postItems, getRecyclerView().getWidth());
			}
			mode.finish();
			return true;
		} else if (item.getItemId() == R.id.menu_reply) {
			ArrayList<Replyable.ReplyData> data = new ArrayList<>();
			for (PostItem postItem : adapter.getSelectedItems()) {
				data.add(new Replyable.ReplyData(postItem.getPostNumber(), null));
			}
			if (data.size() > 0) {
				replyable.onRequestReply(true, CommonUtils.toArray(data, Replyable.ReplyData.class));
			}
			mode.finish();
			return true;
		} else if (item.getItemId() == R.id.menu_delete) {
			ArrayList<PostItem> postItems = adapter.getSelectedItems();
			ArrayList<PostNumber> postNumbers = new ArrayList<>();
			for (PostItem postItem : postItems) {
				if (!postItem.isDeleted()) {
					postNumbers.add(postItem.getPostNumber());
				}
			}
			if (postNumbers.size() > 0) {
				Page page = getPage();
				getUiManager().dialog().performSendDeletePosts(getFragmentManager(),
						page.chanName, page.boardName, page.threadNumber, postNumbers);
			}
			mode.finish();
			return true;
		} else if (item.getItemId() == R.id.menu_report) {
			ArrayList<PostItem> postItems = adapter.getSelectedItems();
			ArrayList<PostNumber> postNumbers = new ArrayList<>();
			for (PostItem postItem : postItems) {
				if (!postItem.isDeleted()) {
					postNumbers.add(postItem.getPostNumber());
				}
			}
			if (postNumbers.size() > 0) {
				Page page = getPage();
				getUiManager().dialog().performSendReportPosts(getFragmentManager(),
						page.chanName, page.boardName, page.threadNumber, postNumbers);
			}
			mode.finish();
			return true;
		}
		return false;
	}

	private void onDestroySelection() {
		getAdapter().setSelectionModeEnabled(false);
		selectionMode = null;
	}

	@Override
	public boolean onSearchSubmit(String query) {
		PostsAdapter adapter = getAdapter();
		if (adapter.getItemCount() == 0) {
			return true;
		}
		List<PostItem> postItems = adapter.copyItems();
		if (searchWorker != null) {
			searchWorker.cancel();
		}
		searchWorker = new SearchWorker(postStateProvider, getChan(), adapter, postItems, query,
				lastEditedPostNumbers, lastNewPostNumbers, this::onSearchResult);
		setCustomSearchView(searchProcessView);
		return false;
	}

	@Override
	public void onSearchCancel() {
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		if (retainableExtra.searching) {
			retainableExtra.searching = false;
			setCustomSearchView(null);
			updateOptionsMenu();
			getAdapter().setHighlightText(Collections.emptyList());
		}
	}

	private void onSearchResult(List<PostNumber> foundPostNumbers, Set<String> queries) {
		searchWorker = null;
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		retainableExtra.searchPostNumbers = foundPostNumbers;
		retainableExtra.searching = true;
		if (foundPostNumbers.isEmpty()) {
			setCustomSearchView(null);
			getAdapter().setHighlightText(Collections.emptyList());
			ClickableToast.show(R.string.not_found);
			updateSearchTitle();
		} else {
			setCustomSearchView(searchControlView);
			getAdapter().setHighlightText(queries);
			int listPosition = ((LinearLayoutManager) getRecyclerView().getLayoutManager())
					.findFirstVisibleItemPosition();
			clearSearchFocus();
			PostItem visibleItem = listPosition >= 0 ? getAdapter().getItem(listPosition) : null;
			PostNumber postNumber = visibleItem != null ? visibleItem.getPostNumber() : null;
			int index = 0;
			if (postNumber != null) {
				for (int i = 0; i < foundPostNumbers.size(); i++) {
					if (foundPostNumbers.get(i).compareTo(postNumber) >= 0) {
						index = i;
						break;
					}
				}
			}
			retainableExtra.searchLastIndex = index;
			findNext(index);
		}
	}

	private void showSearchDialog() {
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		if (!retainableExtra.searchPostNumbers.isEmpty()) {
			getUiManager().dialog().displayList(getAdapter().getConfigurationSet(), retainableExtra.searchPostNumbers);
		}
	}

	private void findNext(int addIndex) {
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		int count = retainableExtra.searchPostNumbers.size();
		if (count > 0) {
			retainableExtra.searchLastIndex = (retainableExtra.searchLastIndex + addIndex + count) % count;
			int position = getAdapter().positionOfPostNumber(retainableExtra.searchPostNumbers
					.get(retainableExtra.searchLastIndex));
			if (position >= 0) {
				ListViewUtils.smoothScrollToPosition(getRecyclerView(), position);
			} else if (windowedMode) {
				loadPostsWindow(retainableExtra.searchPostNumbers.get(retainableExtra.searchLastIndex), -1, false);
			}
			updateSearchTitle();
		}
	}

	private void updateSearchTitle() {
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		searchResultText.setText((retainableExtra.searchLastIndex + 1) + "/" +
				retainableExtra.searchPostNumbers.size());
	}

	private PostingService.NewPostData consumeNewPostData() {
		Page page = getPage();
		return PostingService.consumeNewPostData(getContext(), page.chanName, page.boardName, page.threadNumber);
	}

	@Override
	public int onDrawerNumberEntered(int number) {
		PostsAdapter adapter = getAdapter();
		int count = adapter.getItemCount();
		boolean success = false;
		if (count > 0 && number > 0) {
			if (number <= count) {
				int position = adapter.positionOfOrdinalIndex(number - 1);
				if (position >= 0) {
					ListViewUtils.smoothScrollToPosition(getRecyclerView(), position);
					success = true;
				} else if (windowedMode) {
					loadPostsWindow(null, number - 1, false);
					success = true;
				}
			}
			if (!success) {
				int position = adapter.positionOfPostNumber(new PostNumber(number, 0));
				if (position >= 0) {
					ListViewUtils.smoothScrollToPosition(getRecyclerView(), position);
					success = true;
				} else if (windowedMode) {
					loadPostsWindow(new PostNumber(number, 0), -1, false);
					success = true;
				} else {
					ClickableToast.show(R.string.post_is_not_found);
				}
			}
		}
		int result = DrawerForm.RESULT_REMOVE_ERROR_MESSAGE;
		if (success) {
			result |= DrawerForm.RESULT_SUCCESS;
		}
		return result;
	}

	@Override
	public void updatePageConfiguration(PostNumber postNumber) {
		ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
		parcelableExtra.scrollToPostNumber = postNumber;
		if (!scrollToPostFromExtra(false)) {
			if (!hasReadTask()) {
				refreshPosts(false);
			}
		}
	}

	@Override
	public void onListPulled(PullableWrapper wrapper, PullableWrapper.Side side) {
		switchList();
		refreshPostsWithoutIndication(false);
	}

	private boolean scrollToPostFromExtra(boolean instantly) {
		ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
		if (parcelableExtra.scrollToPostNumber != null) {
			int position = getAdapter().positionOfPostNumber(parcelableExtra.scrollToPostNumber);
			if (position >= 0) {
				PaddedRecyclerView recyclerView = getRecyclerView();
				if (instantly) {
					((LinearLayoutManager) recyclerView.getLayoutManager())
							.scrollToPositionWithOffset(position, 0);
				} else {
					ListViewUtils.smoothScrollToPosition(recyclerView, position);
				}
				parcelableExtra.scrollToPostNumber = null;
				return true;
			} else if (windowedMode) {
				PostNumber postNumber = parcelableExtra.scrollToPostNumber;
				parcelableExtra.scrollToPostNumber = null;
				loadPostsWindow(postNumber, -1, false);
				return true;
			}
		}
		return false;
	}

	private void decodeThreadExtra() {
		RetainableExtra extra = getRetainableExtra(RetainableExtra.FACTORY);
		extra.threadExtra = PostsStateCodec.decodeThreadExtra(extra.threadExtra, hidePerformer);
	}

	private void encodeAndStoreThreadExtra() {
		byte[] extra = PostsStateCodec.encodeThreadExtra(hidePerformer);
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		retainableExtra.threadExtra = extra;
		Page page = getPage();
		CommonDatabase.getInstance().getThreads().setStateExtra(true,
				page.chanName, page.boardName, page.threadNumber, false, null, true, extra);
	}

	private Pair<PostNumber, Integer> decodeThreadState(byte[] state) {
		return PostsStateCodec.decodeThreadState(state);
	}

	private final Runnable storePositionRunnable = () -> {
		ListPosition listPosition = ListPosition.obtain(getRecyclerView(), null);
		PostItem positionItem = listPosition != null ? getAdapter().getItem(listPosition.position) : null;
		if (listPosition == null || positionItem == null) {
			return;
		}
		byte[] state = PostsStateCodec.encodePosition(positionItem.getPostNumber(), listPosition.offset);
		Page page = getPage();
		// This runs only after scrolling has been idle for a while and once more when the page is destroyed.
		// Store synchronously so reopening a just-closed favorite cannot observe an older queued position.
		CommonDatabase.getInstance().getThreads().setStateExtra(false,
				page.chanName, page.boardName, page.threadNumber, true, state, false, null);
	};

	private final HiddenThreadPrefetch hiddenThreadPrefetch = new HiddenThreadPrefetch();
	private final Runnable hiddenThreadPrefetchPass = this::offerHiddenThreadPrefetch;

	private void scheduleHiddenThreadPrefetch() {
		if (!HiddenThreadSettings.prefetch()) return;
		ConcurrentUtils.HANDLER.removeCallbacks(hiddenThreadPrefetchPass);
		ConcurrentUtils.HANDLER.postDelayed(hiddenThreadPrefetchPass, 350L);
	}

	private void offerHiddenThreadPrefetch() {
		if (!isRunning() || !HiddenThreadSettings.prefetch()
				|| !HiddenThreadSettings.autoRead(getChan().name, getPage().boardName)) return;
		var recycler = getRecyclerView();
		if (!(recycler.getLayoutManager() instanceof LinearLayoutManager layout)
				|| recycler.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) return;
		int first = layout.findFirstVisibleItemPosition();
		int last = layout.findLastVisibleItemPosition();
		if (first < 0 || last < first) return;
		var adapter = getAdapter();
		var visible = new ArrayList<com.mishiranu.dashchan.content.model.AttachmentItem>();
		for (int index = first; index <= last && index < adapter.getItemCount(); index++) {
			PostItem post = adapter.getItem(index);
			if (post == null || postStateProvider.isHiddenResolve(post)) continue;
			var attachments = adapter.getConfigurationSet().attachmentsFor(post);
			if (attachments != null) visible.addAll(attachments);
		}
		hiddenThreadPrefetch.offer(recycler.getContext(), getChan(), getPage().boardName, visible, item -> {
			int position = adapter.positionOfPostNumber(item.getPostNumber());
			if (position >= 0) adapter.notifyItemChanged(position);
		});
	}

	private final RecyclerView.OnScrollListener scrollListener = new RecyclerView.OnScrollListener() {
		@Override
		public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
			scheduleHiddenThreadPrefetch();
			ConcurrentUtils.HANDLER.removeCallbacks(storePositionRunnable);
			ConcurrentUtils.HANDLER.postDelayed(storePositionRunnable, 2000L);
			if (windowedMode && dy != 0) {
				LinearLayoutManager layoutManager = (LinearLayoutManager) recyclerView.getLayoutManager();
				PostsAdapter adapter = getAdapter();
				if (dy > 0) {
					int last = layoutManager.findLastVisibleItemPosition();
					if (last >= adapter.getWindowEndPosition() - 10 &&
							adapter.getWindowEndPosition() < adapter.getItemCount()) {
						onRequestWindow(Math.min(adapter.getItemCount() - 1, last + 20));
					}
				} else {
					int first = layoutManager.findFirstVisibleItemPosition();
					if (first >= 0 && first <= adapter.getWindowStartPosition() + 10 &&
							adapter.getWindowStartPosition() > 0) {
						onRequestWindow(Math.max(0, first - 20));
					}
				}
			}
		}
	};

	private Pair<PostNumber, Integer> transformListPositionToPair(ListPosition listPosition) {
		PostItem postItem = listPosition != null ? getAdapter().getItem(listPosition.position) : null;
		PostNumber postNumber = postItem != null ? postItem.getPostNumber() : null;
		return postNumber != null ? new Pair<>(postNumber, listPosition.offset) : null;
	}

	private ListPosition transformPairToListPosition(Pair<PostNumber, Integer> positionPair) {
		if (positionPair != null) {
			int position = getAdapter().positionOfPostNumber(positionPair.first);
			return position >= 0 ? new ListPosition(position, positionPair.second) : null;
		} else {
			return null;
		}
	}

	private void extractPosts(PagesDatabase.Cleanup cleanup) {
		startProgressIfNecessary();
		extractPostsWithoutIndication(cleanup);
	}

	private void extractPostsWithoutIndication(PagesDatabase.Cleanup cleanup) {
		Page page = getPage();
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		if (cleanup == PagesDatabase.Cleanup.ERASE) {
			retainableExtra.eraseExtract = true;
		}
		if (cleanup == PagesDatabase.Cleanup.NONE && Preferences.getCyclicalRefreshMode() ==
				Preferences.CyclicalRefreshMode.FULL_LOAD_CLEANUP) {
			cleanup = PagesDatabase.Cleanup.OLD;
		}
		if (retainableExtra.eraseExtract) {
			cleanup = PagesDatabase.Cleanup.ERASE;
			ReadViewModel readViewModel = getViewModel(ReadViewModel.class);
			readViewModel.notifyEraseStarted();
		}
		ExtractViewModel extractViewModel = getViewModel(ExtractViewModel.class);
		if (windowedMode && threadOpenDiagnosticSessionId > 0 && threadOpenFullPrepareOperation == null) {
			threadOpenFullPrepareOperation = ThreadOpenDiagnostics.beginOperation(
					threadOpenDiagnosticSessionId, "full_prepare");
		}
		ExtractPostsTask task = new ExtractPostsTask(extractViewModel.callback, retainableExtra.cache,
				getChan(), page.boardName, page.threadNumber, retainableExtra.initialExtract, cleanup);
		task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
		extractViewModel.attach(task);
	}

	private int getAutoRefreshInterval() {
		return Preferences.getAutoRefreshInterval() * 1000;
	}



	private void queueNextRefresh(boolean instant) { refreshController.queueNextRefresh(instant); }

	private void stopRefresh() { refreshController.stopRefresh(); }

	private void refreshPosts(boolean reload) { refreshController.refreshPosts(reload); }

	private void refreshPostsWithoutIndication(boolean reload) { refreshController.refreshPostsWithoutIndication(reload); }

	private void refreshPostsWithoutIndication(PostingService.NewPostData newPost) {
		if (newPost != null && newPost.postTrace != null) {
			newPost.postTrace.event("thread_refresh_requested");
			getViewModel(ReadViewModel.class).refresh(false, true, 0, newPost.postTrace);
		} else {
			refreshPostsWithoutIndication(false);
		}
	}

	private boolean hasExtractTask() { return refreshController.hasExtractTask(); }

	private boolean hasReadTask() { return refreshController.hasReadTask(); }

	private void startProgressIfNecessary() {
		if (!hasExtractTask() && !hasReadTask()) {
			PaddedRecyclerView recyclerView = getRecyclerView();
			if (getAdapter().getItemCount() == 0) {
				recyclerView.getPullable().startBusyState(PullableWrapper.Side.BOTH);
				switchProgress();
			} else {
				recyclerView.getPullable().startBusyState(PullableWrapper.Side.BOTTOM);
				switchList();
			}
		}
	}

	private void cancelProgressIfNecessary() {
		if (!hasExtractTask() && !hasReadTask()) {
			finishGalleryRefresh(null);
			PaddedRecyclerView recyclerView = getRecyclerView();
			recyclerView.getPullable().cancelBusyState();
			switchList();
			RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
			ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
			if (retainableExtra.errorItem != null) {
				ErrorItem errorItem = retainableExtra.errorItem;
				retainableExtra.errorItem = null;
				showOrSwitchError(errorItem);
			}
			if (parcelableExtra.scrollToPostNumber != null) {
				scrollToPostFromExtra(recyclerView.getChildCount() == 0);
				// Forget about the request on fail
				parcelableExtra.scrollToPostNumber = null;
			}
		}
	}

	private void handleError(ErrorItem errorItem) {
		if (refreshController.hasGalleryRefresh()) {
			finishGalleryRefresh(errorItem);
			getRecyclerView().getPullable().cancelBusyState();
			return;
		}
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		retainableExtra.errorItem = errorItem;
		if (!hasExtractTask() && !hasReadTask()) {
			retainableExtra.errorItem = null;
			showOrSwitchError(errorItem);
		} else {
			retainableExtra.errorItem = errorItem;
		}
	}

	private void showOrSwitchError(ErrorItem errorItem) {
		if (getAdapter().getItemCount() == 0) {
			switchError(errorItem);
		} else if (!showBrowserChallenge(errorItem)) {
			ClickableToast.show(errorItem);
		}
	}

	private static class LastToast {
		public String id;
		public int newCount;
		public int deletedCount;
		public boolean hasEdited;
		public int replyCount;
		public PostNumber postNumber;
		com.mishiranu.dashchan.content.ArhivachDiffDiagnostics.Operation archiveExtraction;

		boolean editedOnly() { return hasEdited && newCount == 0 && deletedCount == 0 && replyCount == 0; }

		public boolean update(boolean toastVisible, int newCount, int deletedCount, boolean hasEdited, int replyCount) {
			if (toastVisible) {
				this.newCount += newCount;
				this.deletedCount += deletedCount;
				this.hasEdited |= hasEdited;
				this.replyCount += replyCount;
			} else {
				this.newCount = newCount;
				this.deletedCount = deletedCount;
				this.hasEdited = hasEdited;
				this.replyCount = replyCount;
			}
			return this.newCount > 0 || this.deletedCount > 0 || this.hasEdited || this.replyCount > 0;
		}
	}

	private final LastToast lastToast = new LastToast();

	private void dismissArhivachEditedToast() {
		if (!"arhivach".equals(getPage().chanName) || !lastToast.editedOnly()) return;
		if (ClickableToast.isShowing(lastToast.id)) {
			ClickableToast.cancel();
			com.mishiranu.dashchan.content.ArhivachDiffDiagnostics.log(lastToast.archiveExtraction,
					"stage=toast action=close active=false visible_before=true");
		}
		lastToast.id = null;
		lastToast.archiveExtraction = null;
	}

	@Override
	public void onExtractPostsComplete(ExtractPostsTask.Result result, boolean cancelled) {
		if (cancelled) finishGalleryRefresh(new ErrorItem(ErrorItem.Type.UNKNOWN));
		Page page = getPage();
		if (threadOpenFullPrepareOperation != null) {
			ThreadOpenDiagnostics.endOperation(threadOpenFullPrepareOperation,
					cancelled ? "cancelled" : result != null ? "ready" : "failed",
					result != null ? result.postItems.size() : -1,
					windowedMode ? getAdapter().getItemCount() : -1);
			threadOpenFullPrepareOperation = null;
		}
		if (result == null) {
			if (!cancelled) {
				handleError(new ErrorItem(ErrorItem.Type.UNKNOWN));
			}
			return;
		}
		if (cancelled) {
			return;
		}
		if (windowedMode) {
			if (deferUiWorkUntilDrawerIdle(() -> {
				if (isRunning() && windowedMode) {
					onExtractPostsComplete(result, false);
				} else {
					ThreadOpenDiagnostics.mark(threadOpenDiagnosticSessionId,
							"full_apply_discarded", -1, -1);
				}
			})) {
				ThreadOpenDiagnostics.mark(threadOpenDiagnosticSessionId, "full_apply_deferred",
						result.postItems.size(), result.postItems.size());
				return;
			}
		}
		// Keep notifications for tracked replies until the corresponding post is actually read.
		// Preserve the existing cancellation for ordinary untracked reply notifications.
		if (!result.replyPosts.isEmpty()) {
			HashSet<PostNumber> untrackedReplies = new HashSet<>(result.replyPosts);
			untrackedReplies.removeAll(MyPostsStorage.getInstance().getUnreadReplyNumbers(
					page.chanName, page.boardName, page.threadNumber));
			if (!untrackedReplies.isEmpty()) {
				WatcherNotifications.cancelReplies(getContext(),
						page.chanName, page.boardName, page.threadNumber, untrackedReplies);
			}
		}

		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		PaddedRecyclerView recyclerView = getRecyclerView();
		PostsAdapter adapter = getAdapter();
		ExtractApplication application = new ExtractApplication(page, retainableExtra, recyclerView, adapter);
		if (!handleWindowedExtractTransition(result, application)) return;
		ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
		application.parcelableExtra = parcelableExtra;
		boolean initial = retainableExtra.initialExtract;
		retainableExtra.initialExtract = false;
		boolean erase = retainableExtra.eraseExtract;
		retainableExtra.eraseExtract = false;
		boolean wasEmpty = adapter.getItemCount() == 0;

		if (result != null) {
			if (PostsExtractController.removeEmptyThread(erase, result.cache.isEmpty(),
					() -> FavoritesStorage.getInstance().remove(page.chanName, page.boardName, page.threadNumber),
					this::closePage)) return;
			applyExtractedPostItems(result, application);
			applyExtractedHiddenAndState(result, application);
			updateNewDeletedEditedNotification(result, application);

			updateImportantPostsFastScrollBarDecorationData();
			ReadViewModel readViewModel = getViewModel(ReadViewModel.class);
			readViewModel.notifyExtracted();
		}

		finishExtractApplication(result, application, initial, wasEmpty);
	}

	/** UI application context for a single extraction callback, never retained beyond it. */
	private static final class ExtractApplication {
		final Page page;
		final RetainableExtra retainableExtra;
		final PaddedRecyclerView recyclerView;
		final PostsAdapter adapter;
		ParcelableExtra parcelableExtra;
		boolean updateAdapters;
		Pair<PostNumber, Integer> keepPositionPair;
		ListPosition listPositionFromState;
		ThreadOpenDiagnostics.Operation operation;
		ExtractApplication(Page page, RetainableExtra extra, PaddedRecyclerView recyclerView, PostsAdapter adapter) {
			this.page = page; this.retainableExtra = extra; this.recyclerView = recyclerView; this.adapter = adapter;
		}
	}

	private boolean handleWindowedExtractTransition(ExtractPostsTask.Result result, ExtractApplication application) {
		Page page = application.page;
		RetainableExtra retainableExtra = application.retainableExtra;
		PaddedRecyclerView recyclerView = application.recyclerView;
		PostsAdapter adapter = application.adapter;
		if (!windowedMode) return true;
		if (PostsExtractController.removeEmptyThread(retainableExtra.eraseExtract, result.cache.isEmpty(),
				() -> FavoritesStorage.getInstance().remove(page.chanName, page.boardName, page.threadNumber),
				this::closePage)) return false;
		return PostsExtractController.transitionWindowToFull(result.postItems.size(), adapter.getItemCount(),
				new PostsExtractController.WindowHost() {
			@Override public void preservePosition() {
				application.operation = ThreadOpenDiagnostics.beginOperation(threadOpenDiagnosticSessionId, "full_apply");
				application.keepPositionPair = transformListPositionToPair(ListPosition.obtain(recyclerView, null));
			}
			@Override public void invalidateWindow() {
				PostsWindowCache.getInstance().invalidate(new PagesDatabase.ThreadKey(
						page.chanName, page.boardName, page.threadNumber));
			}
			@Override public void reloadWindow() {
				LinearLayoutManager layoutManager = (LinearLayoutManager) recyclerView.getLayoutManager();
				int position = layoutManager.findFirstVisibleItemPosition();
				loadPostsWindow(null, position >= 0 ? position : adapter.getWindowStartPosition(), true);
			}
			@Override public void cancelWindowTask() {
				if (postsWindowTask != null) {
					postsWindowTask.cancel();
					postsWindowTask = null;
				}
			}
			@Override public void clearWindowRequest() {
				requestedWindowPosition = -1;
				requestedWindowPostNumber = null;
				pendingWindowListPosition = null;
			}
			@Override public void completeWindowedLoading() { adapter.completeWindowedLoading(); }
			@Override public void enterFullMode() { windowedMode = false; }
		});
	}

	private void applyExtractedPostItems(ExtractPostsTask.Result result, ExtractApplication application) {
		RetainableExtra retainableExtra = application.retainableExtra;
		ParcelableExtra parcelableExtra = application.parcelableExtra;
		PaddedRecyclerView recyclerView = application.recyclerView;
		PostsAdapter adapter = application.adapter;

		boolean newThread = result.cache.isNewThreadOnce();
		PostsExtractController.markUnread(parcelableExtra.unreadPosts, newThread, result.postItems.keySet(),
				result.newPosts, result.deletedPosts, result.editedPosts);
		if (newThread) StatisticsStorage.getInstance().incrementThreadsViewed(getPage().chanName);
		retainableExtra.cache = result.cache;
		if (retainableExtra.cacheState == null) {
			retainableExtra.cacheState = retainableExtra.cache.state;
		}
		if (result.cacheChanged) {
			retainableExtra.archivedThreadUri = result.archivedThreadUri;
			retainableExtra.uniquePosters = result.uniquePosters;
		}
		boolean postItemsChanged = !result.postItems.isEmpty() || !result.removedPosts.isEmpty();
		if (postItemsChanged) {
			if (application.keepPositionPair == null && adapter.getItemCount() > 0) {
				ListPosition listPosition = ListPosition.obtain(recyclerView,
						position -> !adapter.getItem(position).isDeleted());
				if (listPosition == null) {
					listPosition = ListPosition.obtain(recyclerView, null);
				}
				application.keepPositionPair = transformListPositionToPair(listPosition);
			}
			adapter.insertItems(result.postItems, result.removedPosts);
			application.updateAdapters = true;
		}
	}

	private void applyExtractedHiddenAndState(ExtractPostsTask.Result result, ExtractApplication application) {
		RetainableExtra retainableExtra = application.retainableExtra;
		PostsAdapter adapter = application.adapter;

		retainableExtra.contextEpoch = result.contextEpoch;
		adapter.setContextRevision(result.cache.state, result.contextEpoch);
		boolean postItemsChanged = !result.postItems.isEmpty() || !result.removedPosts.isEmpty();
		boolean hiddenRulesChanged = applyPostFlags(retainableExtra, result.flags);
		if (result.stateExtra != null) {
			application.listPositionFromState = transformPairToListPosition(decodeThreadState(result.stateExtra.state));
			retainableExtra.threadExtra = result.stateExtra.extra;
			decodeThreadExtra();
			hiddenRulesChanged = true;
		}
		if (PostsExtractController.updateHiddenVisibility(hiddenRulesChanged, postItemsChanged,
				new PostsExtractController.HiddenHost() {
			@Override public void invalidateHidden() { adapter.invalidateHidden(); }
			@Override public boolean refreshHiddenVisibility() { return adapter.refreshHiddenVisibility(); }
		})) {
			application.updateAdapters = true;
		}
	}

	private void updateNewDeletedEditedNotification(ExtractPostsTask.Result result, ExtractApplication application) {
		RetainableExtra retainableExtra = application.retainableExtra;
		PostsAdapter adapter = application.adapter;

		int newCount = result.newPosts.size();
		int deletedCount = result.deletedPosts.size();
		boolean hasEdited = !result.editedPosts.isEmpty();
		int replyCount = result.replyPosts.size();
		boolean toastVisible = ClickableToast.isShowing(lastToast.id);
		boolean archive = "arhivach".equals(getPage().chanName);
		boolean active = getLifecycle().getCurrentState() == Lifecycle.State.RESUMED;
		String toastAction = "skip_no_changes";
		if (lastToast.update(toastVisible, newCount, deletedCount, hasEdited, replyCount)) {
			application.updateAdapters = true;
			String message;
			if (lastToast.replyCount > 0 || lastToast.deletedCount > 0) {
				message = getResources().getQuantityString(R.plurals.number_new__format,
						lastToast.newCount, lastToast.newCount);
				if (lastToast.replyCount > 0) {
					message = getString(R.string.__enumeration_format, message,
							getResources().getQuantityString(R.plurals.number_replies__format,
									lastToast.replyCount, lastToast.replyCount));
				}
				if (lastToast.deletedCount > 0) {
					message = getString(R.string.__enumeration_format, message,
							getResources().getQuantityString(R.plurals.number_deleted__format,
									lastToast.deletedCount, lastToast.deletedCount));
				}
			} else if (lastToast.newCount > 0) {
				message = getResources().getQuantityString(R.plurals.number_new_posts__format,
						lastToast.newCount, lastToast.newCount);
			} else {
				message = getString(R.string.some_posts_have_been_edited);
			}

			boolean galleryRefresh = refreshController.hasGalleryRefresh();
			boolean skipEdited = archive && lastToast.editedOnly() && !active;
			if (galleryRefresh) toastAction = "skip_gallery";
			else if (skipEdited) toastAction = "skip_inactive";
			else if (lastToast.newCount > 0) {
				PostNumber showPostNumber;
				if (toastVisible && lastToast.postNumber != null) {
					showPostNumber = lastToast.postNumber;
				} else {
					showPostNumber = Collections.min(result.newPosts);
					adapter.preloadPosts(showPostNumber);
					lastToast.postNumber = showPostNumber;
				}
				lastToast.id = ClickableToast.show(message, lastToast.id,
						new ClickableToast.Button(R.string.show, true, () -> {
							if (isRunning()) {
								int newPostIndex = adapter.positionOfPostNumber(showPostNumber);
								if (newPostIndex >= 0) {
									ListViewUtils.smoothScrollToPosition(getRecyclerView(), newPostIndex);
								}
							}
						}));
				toastAction = lastToast.id != null ? toastVisible ? "update" : "show" : "unavailable";
			} else {
				lastToast.id = ClickableToast.show(message, lastToast.id, null);
				toastAction = lastToast.id != null ? toastVisible ? "update" : "show" : "unavailable";
			}
			if (!galleryRefresh && !skipEdited && lastToast.id != null) lastToast.archiveExtraction = result.archiveExtraction;

			if (deletedCount > 0 || hasEdited) {
				HashSet<PostNumber> editedPostNumbers = toastVisible
						? new HashSet<>(lastEditedPostNumbers) : new HashSet<>();
				editedPostNumbers.addAll(result.deletedPosts);
				editedPostNumbers.addAll(result.editedPosts);
				lastEditedPostNumbers = editedPostNumbers;
			}
			if (newCount > 0) {
				HashSet<PostNumber> newPostNumbers = toastVisible
						? new HashSet<>(lastNewPostNumbers) : new HashSet<>();
				newPostNumbers.addAll(result.newPosts);
				lastNewPostNumbers = newPostNumbers;
			}
			retainableExtra.errorItem = null;
		}
		if (result.archiveExtraction != null) com.mishiranu.dashchan.content.ArhivachDiffDiagnostics.log(result.archiveExtraction,
				"stage=toast action=" + toastAction + " active=" + active + " visible_before=" + toastVisible
						+ " new=" + newCount + " deleted=" + deletedCount + " edited=" + result.editedPosts.size()
						+ " replies=" + replyCount + " accumulated_new=" + lastToast.newCount
						+ " accumulated_deleted=" + lastToast.deletedCount + " accumulated_edited=" + lastToast.hasEdited
						+ " accumulated_replies=" + lastToast.replyCount);
	}

	private void finishExtractApplication(ExtractPostsTask.Result result, ExtractApplication application,
			boolean initial, boolean wasEmpty) {
		RetainableExtra retainableExtra = application.retainableExtra;
		PaddedRecyclerView recyclerView = application.recyclerView;
		PostsAdapter adapter = application.adapter;

		if (application.updateAdapters) {
			getUiManager().dialog().updateAdapters(getAdapter().getConfigurationSet().stackInstance);
			notifyAllAdaptersChanged();
			ListPosition listPosition = transformPairToListPosition(application.keepPositionPair);
			if (listPosition != null) {
				listPosition.apply(recyclerView);
			}
		}
		if (result != null) {
			if (initial && result.postItems.isEmpty()) {
				if (!hasReadTask()) {
					refreshPostsWithoutIndication(false);
				}
			} else {
				if (wasEmpty && !result.postItems.isEmpty()) {
					recyclerView.getPullable().cancelBusyState();
					switchList();
					recyclerView.getPullable().startBusyState(PullableWrapper.Side.BOTTOM);
					showScaleAnimation();
				}
				if (retainableExtra.shouldExtract()) {
					extractPostsWithoutIndication(PagesDatabase.Cleanup.NONE);
				}
			}
			onExtractPostsCompleteInternal(wasEmpty, application.listPositionFromState);
		} else {
			cancelProgressIfNecessary();
			handleError(new ErrorItem(ErrorItem.Type.UNKNOWN));
		}
		if (application.operation != null) {
			int posts = adapter.getItemCount();
			ThreadOpenDiagnostics.endOperation(application.operation, "ready", posts, posts);
			int sessionId = threadOpenDiagnosticSessionId;
			recyclerView.postOnAnimation(() -> {
				if (threadOpenDiagnosticSessionId == sessionId && isRunning()) {
					ThreadOpenDiagnostics.mark(sessionId, "complete_thread_frame", posts, posts);
					ThreadOpenDiagnostics.endSession(sessionId, "ready");
					threadOpenDiagnosticSessionId = 0;
				}
			});
		}
	}

	private void onExtractPostsCompleteInternal(boolean firstLayout, ListPosition listPositionFromState) {
		PostsAdapter adapter = getAdapter();
		ListPosition listPosition = takeListPosition();
		if (listPosition == null) {
			listPosition = listPositionFromState;
		}
		ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
		Page page = getPage();
		if (firstLayout && (parcelableExtra.scrollToPostNumber == null ||
				!scrollToPostFromExtra(true)) && listPosition != null) {
			listPosition.apply(getRecyclerView());
		}

		recordHistoryVisit();
		Iterator<PostItem> iterator = getAdapter().iterator();
		if (iterator.hasNext()) {
			String title = iterator.next().getSubjectOrComment();
			if (StringUtils.isEmptyOrWhitespace(title)) {
				title = null;
			}
			FavoritesStorage.getInstance().updateTitle(page.chanName, page.boardName,
					page.threadNumber, title, false);
			if (!CommonUtils.equals(StringUtils.nullIfEmpty(parcelableExtra.threadTitle), title)) {
				CommonDatabase.getInstance().getHistory()
						.updateTitleAsync(page.chanName, page.boardName, page.threadNumber, title);
				parcelableExtra.threadTitle = title;
				notifyTitleChanged();
			}
		}

		if (parcelableExtra.selectedPosts != null) {
			Set<PostNumber> selected = parcelableExtra.selectedPosts;
			parcelableExtra.selectedPosts = null;
			for (PostNumber postNumber : selected) {
				PostItem postItem = adapter.findPostItem(postNumber);
				if (postItem != null) {
					adapter.toggleItemSelected(postItem);
				}
			}
			selectionMode = startActionMode(new SelectionCallback(this));
		}

		updateOptionsMenu();
		cancelProgressIfNecessary();
	}

	private void initializeImportantPostsMarksFastScrollBarDecoration(PaddedRecyclerView recyclerView,
			RetainableExtra retainableExtra) {
		if (Preferences.isActiveScrollbar()) {
			importantPostsMarksFastScrollBarDecoration =
					new ImportantPostsMarksFastScrollBarDecoration(recyclerView);
			recyclerView.setImportantPostsMarksFastScrollBarDecoration(importantPostsMarksFastScrollBarDecoration);
			ImportantPostsMarksFastScrollBarDecoration.Data data =
					retainableExtra.importantPostsMarksFastScrollBarDecorationData;
			if (data != null) {
				importantPostsMarksFastScrollBarDecoration.setData(data);
			} else {
				updateImportantPostsFastScrollBarDecorationData();
			}
		} else {
			importantPostsMarksFastScrollBarDecoration = null;
			retainableExtra.importantPostsMarksFastScrollBarDecorationData = null;
			recyclerView.setImportantPostsMarksFastScrollBarDecoration(null);
		}
	}

	private void updateImportantPostsFastScrollBarDecorationData() {
		if (importantPostsMarksFastScrollBarDecoration == null) {
			return;
		}

		ImportantPostsMarksFastScrollBarDecoration.Data data = null;
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		if (!retainableExtra.userPosts.isEmpty()) {
			PostsAdapter adapter = getAdapter();
			Set<Integer> userPostsPositions = new HashSet<>();
			Set<Integer> repliesPositions = new HashSet<>();
			for (PostNumber userPostNumber : retainableExtra.userPosts) {
				int userPostPosition = adapter.positionOfPostNumber(userPostNumber);
				if (userPostPosition < 0) {
					continue;
				}
				PostItem userPostItem = adapter.getItem(userPostPosition);
				if (!postStateProvider.isHiddenResolve(userPostItem)) {
					userPostsPositions.add(userPostPosition);
				}
				for (PostNumber replyPostNumber : userPostItem.getReferencesFrom()) {
					int replyPosition = adapter.positionOfPostNumber(replyPostNumber);
					if (replyPosition >= 0) {
						PostItem replyPostItem = adapter.getItem(replyPosition);
						if (!postStateProvider.isHiddenResolve(replyPostItem)) {
							repliesPositions.add(replyPosition);
						}
					}
				}
			}
			data = new ImportantPostsMarksFastScrollBarDecoration.Data(userPostsPositions,
					repliesPositions, adapter.getItemCount());
		}

		retainableExtra.importantPostsMarksFastScrollBarDecorationData = data;
		importantPostsMarksFastScrollBarDecoration.setData(data);
		getRecyclerView().invalidate();
	}

	@Override
	public void onReadPostsSuccess(PagesDatabase.Cache.State cacheState, ConsumeReplies consumeReplies) {
		scheduleHiddenThreadPrefetch();
		checkSoyjakRefreshResult();
		clearBrowserChallenge();
		ReadViewModel readViewModel = getViewModel(ReadViewModel.class);
		if (!readViewModel.visibleRecoveryResult) setThreadDeleted(false);
		refreshController.markReadComplete();
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		if (arhivachMode != null && arhivachMode.enabled && (readViewModel.visibleReadResult
				|| !CommonUtils.equals(cacheState, retainableExtra.cacheState))) {
			requestArhivachImages();
		}
		retainableExtra.cacheState = cacheState;
		if (windowedMode) {
			consumeReplies.consume();
			Page page = getPage();
			PostsWindowCache.getInstance().invalidate(new PagesDatabase.ThreadKey(page.chanName,
					page.boardName, page.threadNumber));
			LinearLayoutManager layoutManager = (LinearLayoutManager) getRecyclerView().getLayoutManager();
			int position = layoutManager.findFirstVisibleItemPosition();
			if (position < 0) {
				position = getAdapter().getWindowStartPosition();
			}
			PostNumber target = readViewModel.visibleRecoveryResult
					? getParcelableExtra(ParcelableExtra.FACTORY).scrollToPostNumber : null;
			loadPostsWindow(target, position, true);
			queueNextRefresh(false);
			return;
		}
		if ((refreshController.hasGalleryRefresh() || readViewModel.visibleReadResult || getAutoRefreshInterval() > 0) &&
				!hasExtractTask() && retainableExtra.shouldExtract()) {
			consumeReplies.consume();
			if (!readViewModel.visibleReadResult) {
				startProgressIfNecessary();
			}
			extractPostsWithoutIndication(PagesDatabase.Cleanup.NONE);
		} else {
			cancelProgressIfNecessary();
		}
		queueNextRefresh(false);
	}

	@Override
	public void onReadPostsRedirect(RedirectException.Target target) {
		clearSoyjakRefresh();
		finishGalleryRefresh(new ErrorItem(ErrorItem.Type.THREAD_NOT_EXISTS));
		cancelProgressIfNecessary();
		queueNextRefresh(false);
		handleRedirect(target.chanName, target.boardName, target.threadNumber, target.postNumber);
	}

	@Override
	public void onReadPostsFail(ErrorItem errorItem) {
		clearSoyjakRefresh();
		if (errorItem.type == ErrorItem.Type.THREAD_NOT_EXISTS) setThreadDeleted(true);
		cancelProgressIfNecessary();
		handleError(errorItem);
		ParcelableExtra parcelableExtra = getParcelableExtra(ParcelableExtra.FACTORY);
		parcelableExtra.scrollToPostNumber = null;
		queueNextRefresh(false);
	}

	private Runnable postNotifyDataSetChanged;

	@Override
	public void onPostItemMessage(PostItem postItem, UiManager.Message message) {
		int position = getAdapter().positionOfPostNumber(postItem.getPostNumber());
		if (position < 0) {
			return;
		}
		PaddedRecyclerView recyclerView = getRecyclerView();
		switch (message) {
			case POST_INVALIDATE_ALL_VIEWS: {
				if (postNotifyDataSetChanged == null) {
					postNotifyDataSetChanged = getAdapter()::notifyDataSetChanged;
				}
				recyclerView.removeCallbacks(postNotifyDataSetChanged);
				recyclerView.post(postNotifyDataSetChanged);
				break;
			}
			case INVALIDATE_COMMENT_VIEW: {
				getAdapter().invalidateComment(position);
				break;
			}
			case PERFORM_SWITCH_USER_MARK: {
				setPostUserPost(postItem, !postStateProvider.isUserPost(postItem.getPostNumber()));
				updateImportantPostsFastScrollBarDecorationData();
				getUiManager().sendPostItemMessage(postItem, UiManager.Message.POST_INVALIDATE_ALL_VIEWS);
				break;
			}
			case PERFORM_SWITCH_HIDE: {
				PostsAdapter adapter = getAdapter();
				setPostHideState(postItem, !postItem.getHideState().hidden
						? PostItem.HideState.HIDDEN : PostItem.HideState.SHOWN);
				if (adapter.refreshHiddenVisibility()) {
					notifyAllAdaptersChanged();
				}
				updateImportantPostsFastScrollBarDecorationData();
				getUiManager().sendPostItemMessage(postItem, UiManager.Message.POST_INVALIDATE_ALL_VIEWS);
				break;
			}
			case PERFORM_HIDE_REPLIES:
			case PERFORM_HIDE_NAME:
			case PERFORM_HIDE_SIMILAR: {
				PostsAdapter adapter = getAdapter();
				adapter.cancelPreloading();
				HidePerformer.AddResult result;
				switch (message) {
					case PERFORM_HIDE_REPLIES: {
						result = hidePerformer.addHideByReplies(postItem);
						break;
					}
					case PERFORM_HIDE_NAME: {
						result = hidePerformer.addHideByName(getChan(), postItem);
						break;
					}
					case PERFORM_HIDE_SIMILAR: {
						result = hidePerformer.addHideSimilar(getChan(), postItem);
						break;
					}
					default: {
						throw new RuntimeException();
					}
				}
				if (result == HidePerformer.AddResult.SUCCESS) {
					setPostHideState(postItem, PostItem.HideState.UNDEFINED);
					adapter.invalidateHidden();
					notifyAllAdaptersChanged();
					encodeAndStoreThreadExtra();
					updateImportantPostsFastScrollBarDecorationData();
				} else if (result == HidePerformer.AddResult.EXISTS && !postItem.getHideState().hidden) {
					setPostHideState(postItem, PostItem.HideState.UNDEFINED);
					adapter.refreshHiddenVisibility();
					notifyAllAdaptersChanged();
					updateImportantPostsFastScrollBarDecorationData();
				}
				adapter.preloadPosts(((LinearLayoutManager) recyclerView.getLayoutManager())
						.findFirstVisibleItemPosition());
				break;
			}
			case PERFORM_GO_TO_POST: {
				// Avoid concurrent modification
				recyclerView.post(() -> getUiManager().dialog()
						.closeDialogs(getAdapter().getConfigurationSet().stackInstance));
				ListViewUtils.smoothScrollToPosition(recyclerView, position);
				break;
			}
			case PERFORM_REFRESH_AFTER_DELETE: {
				refreshPosts(false);
				break;
			}
		}
	}

	@Override
	public void onReloadAttachmentItem(AttachmentItem attachmentItem) {
		PostsAdapter adapter = getAdapter();
		int position = adapter.positionOfPostNumber(attachmentItem.getPostNumber());
		if (position >= 0) {
			adapter.reloadAttachment(position, attachmentItem);
		}
	}

	private static class SelectionCallback implements ActionMode.Callback {
		private final WeakReference<PostsPage> postsPage;

		public SelectionCallback(PostsPage postsPage) {
			this.postsPage = new WeakReference<>(postsPage);
		}

		@Override
		public boolean onCreateActionMode(ActionMode mode, Menu menu) {
			PostsPage postsPage = this.postsPage.get();
			return postsPage != null && postsPage.onCreateSelection(mode, menu);
		}

		@Override
		public boolean onPrepareActionMode(ActionMode mode, Menu menu) {
			return false;
		}

		@Override
		public boolean onActionItemClicked(ActionMode mode, MenuItem item) {
			PostsPage postsPage = this.postsPage.get();
			return postsPage != null && postsPage.onSelectionItemSelected(mode, item);
		}

		@Override
		public void onDestroyActionMode(ActionMode mode) {
			PostsPage postsPage = this.postsPage.get();
			if (postsPage != null) {
				postsPage.onDestroySelection();
			}
		}
	}

	private static class SearchWorker implements Runnable {
		public interface Callback {
			void onResult(List<PostNumber> foundPostNumbers, Set<String> queries);
		}

		private final UiManager.PostStateProvider postStateProvider;
		private final Chan chan;
		private final UiManager.PostsProvider postsProvider;
		private final List<PostItem> postItems;
		private final Set<PostNumber> editedPostNumbers;
		private final Set<PostNumber> newPostNumbers;
		private final Callback callback;

		private final SearchHelper helper;
		private final Set<String> queries;
		private final HashSet<String> fileNames = new HashSet<>();
		private final ArrayList<PostNumber> foundPostNumbers = new ArrayList<>();

		private int start = 0;

		public SearchWorker(UiManager.PostStateProvider postStateProvider, Chan chan,
				UiManager.PostsProvider postsProvider, List<PostItem> postItems,
				String query, Set<PostNumber> editedPostNumbers, Set<PostNumber> newPostNumbers, Callback callback) {
			this.postStateProvider = postStateProvider;
			this.chan = chan;
			this.postsProvider = postsProvider;
			this.postItems = postItems;
			this.newPostNumbers = newPostNumbers;
			this.editedPostNumbers = editedPostNumbers;
			this.callback = callback;
			helper = new SearchHelper(Preferences.isAdvancedSearch());
			helper.setFlags("m", "r", "a", "d", "e", "n", "op");
			queries = helper.handleQueries(Locale.getDefault(), query);
			ConcurrentUtils.HANDLER.post(this);
		}

		@Override
		public void run() {
			long time = SystemClock.elapsedRealtime();
			Locale locale = Locale.getDefault();
			HashSet<String> fileNames = this.fileNames;
			OUTER: while (true) {
				if (SystemClock.elapsedRealtime() - time >= ConcurrentUtils.HALF_FRAME_TIME_MS) {
					ConcurrentUtils.HANDLER.post(this);
					break;
				}
				int index = start++;
				if (index >= postItems.size()) {
					Collections.sort(foundPostNumbers);
					callback.onResult(foundPostNumbers, queries);
					break;
				}
				PostItem postItem = postItems.get(index);
				if (!postStateProvider.isHiddenResolve(postItem)) {
					PostNumber postNumber = postItem.getPostNumber();
					String comment = postItem.getComment(chan).toString().toLowerCase(locale);
					boolean userPost = postStateProvider.isUserPost(postNumber);
					boolean reply = false;
					for (PostNumber referenceTo : postItem.getReferencesTo()) {
						if (postStateProvider.isUserPost(referenceTo)) {
							reply = true;
							break;
						}
					}
					List<AttachmentItem> attachmentItems = postsProvider.attachmentsFor(postItem);
					boolean hasAttachments = attachmentItems != null;
					boolean deleted = postItem.isDeleted() || postItem.getPost().isArhivachDeleted()
							|| hasAttachments && !postItem.hasAttachments();
					boolean edited = editedPostNumbers.contains(postNumber);
					boolean newPost = newPostNumbers.contains(postNumber);
					boolean originalPoster = postItem.isOriginalPoster();
					if (!helper.checkFlags("m", userPost, "r", reply, "a", hasAttachments, "d", deleted, "e", edited,
							"n", newPost, "op", originalPoster)) {
						continue;
					}
					for (String lowQuery : helper.getExcluded()) {
						if (comment.contains(lowQuery)) {
							continue OUTER;
						}
					}
					String subject = postItem.getSubject().toLowerCase(locale);
					String name = postItem.getFullName(chan).toString().toLowerCase(locale);
					fileNames.clear();
					if (attachmentItems != null) {
						for (AttachmentItem attachmentItem : attachmentItems) {
							String fileName = attachmentItem.getFileName(chan);
							if (!StringUtils.isEmpty(fileName)) {
								fileNames.add(fileName.toLowerCase(locale));
								String originalName = attachmentItem.getOriginalName();
								if (!StringUtils.isEmpty(originalName)) {
									fileNames.add(originalName.toLowerCase(locale));
								}
							}
						}
					}
					boolean found = false;
					if (helper.hasIncluded()) {
						QUERIES: for (String lowQuery : helper.getIncluded()) {
							if (comment.contains(lowQuery)) {
								found = true;
								break;
							} else if (subject.contains(lowQuery)) {
								found = true;
								break;
							} else if (name.contains(lowQuery)) {
								found = true;
								break;
							} else {
								for (String fileName : fileNames) {
									if (fileName.contains(lowQuery)) {
										found = true;
										break QUERIES;
									}
								}
							}
						}
					} else {
						found = true;
					}
					if (found) {
						foundPostNumbers.add(postNumber);
					}
				}
			}
		}

		public void cancel() {
			ConcurrentUtils.HANDLER.removeCallbacks(this);
		}
	}
}

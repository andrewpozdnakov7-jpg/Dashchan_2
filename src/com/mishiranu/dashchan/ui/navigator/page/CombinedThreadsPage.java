package com.mishiranu.dashchan.ui.navigator.page;

import android.content.Context;
import android.net.Uri;
import android.util.Pair;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.SubMenu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.Observer;
import androidx.lifecycle.ViewModel;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import chan.content.RedirectException;
import chan.http.HttpValidator;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.HidePerformer;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.async.ReadThreadsTask;
import com.mishiranu.dashchan.content.database.CommonDatabase;
import com.mishiranu.dashchan.content.model.AttachmentItem;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.storage.CombinedFeedStorage;
import com.mishiranu.dashchan.content.translation.TranslationController;
import com.mishiranu.dashchan.ui.DialogMenu;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.InstanceDialog;
import com.mishiranu.dashchan.ui.navigator.adapter.ThreadsAdapter;
import com.mishiranu.dashchan.ui.navigator.manager.DialogUnit;
import com.mishiranu.dashchan.ui.navigator.manager.UiManager;
import com.mishiranu.dashchan.ui.preference.CombinedFeedsFragment;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.NavigationUtils;
import com.mishiranu.dashchan.util.NetworkActivityCheck;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.DividerItemDecoration;
import com.mishiranu.dashchan.widget.ListPosition;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.PaddedRecyclerView;
import com.mishiranu.dashchan.widget.PullableWrapper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

public class CombinedThreadsPage extends ListPage implements ThreadsAdapter.Callback, UiManager.Observer,
		CombinedFeedStorage.Observer {
	private static class RetainableExtra implements Retainable {
		public static final ExtraFactory<RetainableExtra> FACTORY = RetainableExtra::new;

		final ArrayList<PostItem> cachedPostItems = new ArrayList<>();
		final PostItem.HideState.Map<String> hiddenThreads = new PostItem.HideState.Map<>();
		final LinkedHashMap<String, SourceState> sources = new LinkedHashMap<>();
		int failedSources;
		int pendingSources;
		int totalSources;
		LoadResult notifiedResult;
		Boolean translationEnabled;
		boolean sortDirty;
		String savedAnchorKey;
		ThreadsAdapter.SearchSnapshot savedSearch;
		ListPosition savedAnchorPosition;
		DialogUnit.StackInstance.State dialogsState;

		@Override
		public void clear() {
			sources.clear();
			cachedPostItems.clear();
			hiddenThreads.clear();
			notifiedResult = null;
			savedAnchorKey = null;
			savedSearch = null;
			savedAnchorPosition = null;
			if (dialogsState != null) {
				dialogsState.dropState();
				dialogsState = null;
			}
		}
	}

	private record PageSnapshot(List<PostItem> postItems, HttpValidator validator, String access) {}

	private static final class SourceState {
		final CombinedFeedStorage.Source source;
		final FeedSourcePages<PageSnapshot> pages = new FeedSourcePages<>();
		ErrorItem error;
		int failedPage;

		SourceState(CombinedFeedStorage.Source source) {
			this.source = new CombinedFeedStorage.Source(source);
		}

		boolean canAppend() {
			Chan chan = Chan.get(source.chanName);
			return error == null && chan.name != null
					&& pages.canAppend(chan.configuration.getPagesCount(source.boardName));
		}
	}

	private static final class PendingRead {
		final String key;
		final SourceState source;
		final int page;
		final PageSnapshot snapshot;
		boolean unconditionalRetry;
		ReadThreadsTask task;

		PendingRead(String key, SourceState source, int page) {
			this.key = key;
			this.source = source;
			this.page = page;
			snapshot = source.pages.get(page);
		}
	}

	private record LoadResult(int pending, int total, boolean append, boolean notifyFailure) {}

	public static class ReadViewModel extends ViewModel {
		private final LinkedHashMap<String, PendingRead> pending = new LinkedHashMap<>();
		private final HashSet<String> operationSources = new HashSet<>();
		private final MutableLiveData<LoadResult> result = new MutableLiveData<>();
		private RetainableExtra data;
		private String feedId;
		private int total;
		private boolean append;
		private NetworkActivityCheck.FeedOperation operation;

		private boolean isLoading() { return !pending.isEmpty(); }
		private boolean isAppending() { return isLoading() && append; }
		private boolean shouldStartInitial() {
			if (data == null || feedId == null || isLoading()) return false;
			ArrayList<FeedSourcePages<?>> pages = new ArrayList<>();
			for (SourceState source : data.sources.values()) if (active(source.source)) pages.add(source.pages);
			return FeedSourcePages.shouldStartInitial(pages);
		}

		private static boolean active(CombinedFeedStorage.Source source) {
			return Preferences.isChanEnabled(source.chanName) && Chan.get(source.chanName).name != null;
		}

		private boolean bind(RetainableExtra extra, CombinedFeedStorage.Feed feed) {
			boolean changed = data != extra;
			if (changed) {
				cancel("new_retained_state");
				data = extra;
			}
			feedId = feed != null ? feed.id : null;
			LinkedHashMap<String, SourceState> retained = new LinkedHashMap<>();
			if (feed != null) {
				for (CombinedFeedStorage.Source source : feed.sources) {
					if (!active(source)) continue;
					String key = makeSourceKey(source.chanName, source.boardName);
					SourceState existing = data.sources.get(key);
					retained.putIfAbsent(key, existing != null ? existing : new SourceState(source));
				}
			}
			boolean sourcesChanged = !new ArrayList<>(retained.keySet()).equals(new ArrayList<>(data.sources.keySet()));
			changed |= sourcesChanged;
			if (sourcesChanged && data.dialogsState != null) {
				data.dialogsState.dropState();
				data.dialogsState = null;
			}
			for (PendingRead request : new ArrayList<>(pending.values())) {
				if (retained.get(request.key) != request.source) {
					cancelSource(request, "source_removed_or_disabled");
				}
			}
			data.sources.clear();
			data.sources.putAll(retained);
			if (!operationSources.isEmpty()) {
				operationSources.retainAll(retained.keySet());
				total = operationSources.size();
			}
			if (changed) {
				PostItem.HideState.Map<String> retainedHidden = new PostItem.HideState.Map<>();
				for (SourceState source : retained.values()) for (PageSnapshot snapshot : source.pages.snapshots()) {
					for (PostItem item : snapshot.postItems()) {
						String key = makeThreadKey(item);
						PostItem.HideState state = data.hiddenThreads.get(key);
						if (state != PostItem.HideState.UNDEFINED) retainedHidden.set(key, state);
					}
				}
				data.hiddenThreads.clear();
				data.hiddenThreads.addAll(retainedHidden);
			}
			if (pending.isEmpty()) endOperation("reconciled");
			if (changed) publish(false);
			return changed;
		}

		private boolean load(boolean failedOnly, boolean next, String reason) {
			if (data == null || feedId == null || isLoading()) return false;
			boolean initial = "initial_empty".equals(reason);
			if (initial && !shouldStartInitial()) return false;
			ArrayList<PendingRead> requests = new ArrayList<>();
			for (java.util.Map.Entry<String, SourceState> entry : data.sources.entrySet()) {
				SourceState source = entry.getValue();
				if (!active(source.source)) continue;
				if (initial && !source.pages.canRequestInitial()) continue;
				int page;
				if (failedOnly) {
					if (source.error == null) continue;
					page = source.failedPage;
				} else if (next) {
					if (!source.canAppend()) continue;
					page = source.pages.nextPage();
				} else page = 0;
				requests.add(new PendingRead(entry.getKey(), source, page));
			}
			if (requests.isEmpty()) return false;
			append = true;
			for (PendingRead request : requests) if (request.page == 0) append = false;
			total = requests.size();
			operationSources.clear();
			operation = NetworkActivityCheck.beginFeed(feedId, reason, total);
			for (PendingRead request : requests) {
				if (request.page == 0) request.source.pages.markFirstAttempted();
				pending.put(request.key, request);
				operationSources.add(request.key);
			}
			publish(false);
			for (PendingRead request : requests) {
				if (operation != null) operation.sourceEvent(request.key, "feed_source_queued page=" + request.page);
				startTask(request);
			}
			return true;
		}

		private void startTask(PendingRead request) {
			Chan chan = Chan.get(request.source.source.chanName);
			PageSnapshot snapshot = request.unconditionalRetry ? null : request.snapshot;
			ReadThreadsTask.Callback callback = new ReadThreadsTask.Callback() {
				@Override public void onReadThreadsSuccess(List<PostItem> items, int pageNumber, int boardSpeed,
						boolean append, boolean checkModified, HttpValidator validator,
						PostItem.HideState.Map<String> hiddenThreads) {
					if (!isCurrent(request)) return;
					if (items == null) {
						PageSnapshot saved = request.source.pages.get(request.page);
						String access = request.task.getFeedAccess();
						if (request.source.pages.reuse(request.page, snapshot) && request.task.usedFeedValidator()
								&& access != null && access.equals(saved.access())) {
							// A 304 preserves the complete source snapshot and its existing pagination cursor.
							request.task.recordFeedApplication(true, true);
							request.source.error = null;
							finish(request);
						} else if (!request.unconditionalRetry) {
							request.task.recordFeedApplication(false, false);
							request.unconditionalRetry = true;
							if (operation != null) operation.sourceEvent(request.key, "feed_snapshot_missing page=" + request.page);
							startTask(request);
						} else fail(request, new ErrorItem(ErrorItem.Type.INVALID_RESPONSE));
					} else accept(request, items, validator, hiddenThreads);
				}

				@Override public void onReadThreadsRedirect(RedirectException.Target target) {
					fail(request, new ErrorItem(ErrorItem.Type.INVALID_RESPONSE));
				}

				@Override public void onReadThreadsFail(ErrorItem error, int pageNumber) {
					if (request.page > 0 && error != null && error.type == ErrorItem.Type.BOARD_NOT_EXISTS) {
						accept(request, Collections.emptyList(), null, null);
					} else fail(request, error != null ? error : new ErrorItem(ErrorItem.Type.UNKNOWN));
				}
			};
			request.task = new ReadThreadsTask(callback, chan, request.source.source.boardName, request.page,
					snapshot != null ? snapshot.validator() : null, request.page > 0)
					.forCombinedFeed(snapshot != null ? snapshot.access() : null, operation);
			try {
				request.task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
			} catch (java.util.concurrent.RejectedExecutionException e) {
				fail(request, new ErrorItem(ErrorItem.Type.UNKNOWN));
			}
		}

		private boolean isCurrent(PendingRead request) {
			if (pending.get(request.key) != request) return false;
			if (data.sources.get(request.key) == request.source && active(request.source.source)) return true;
			cancelSource(request, "source_removed_or_disabled");
			data.sources.remove(request.key, request.source);
			operationSources.remove(request.key);
			total = operationSources.size();
			if (pending.isEmpty()) endOperation("cancelled");
			publish(false);
			return false;
		}

		private void accept(PendingRead request, List<PostItem> items, HttpValidator validator,
				PostItem.HideState.Map<String> hidden) {
			if (!isCurrent(request)) return;
			SourceState source = request.source;
			if (request.page == 0) data.sortDirty = true;
			String access = request.task.getFeedAccess();
			source.pages.accept(request.page, new PageSnapshot(new ArrayList<>(items),
					access != null ? validator : null, access), items.isEmpty());
			source.error = null;
			if (hidden != null) for (PostItem item : items) {
				PostItem.HideState state = hidden.get(item.getThreadNumber());
				if (state != PostItem.HideState.UNDEFINED) data.hiddenThreads.set(makeThreadKey(item), state);
			}
			request.task.recordFeedApplication(true, false);
			finish(request);
		}

		private void fail(PendingRead request, ErrorItem error) {
			if (!isCurrent(request)) return;
			request.source.error = error;
			request.source.failedPage = request.page;
			request.task.recordFeedApplication(false, false);
			finish(request);
		}

		private void finish(PendingRead request) {
			pending.remove(request.key);
			boolean finished = pending.isEmpty();
			if (finished) endOperation("completed");
			publish(finished);
		}

		private void publish(boolean notifyFailure) {
			if (data == null) return;
			data.pendingSources = pending.size();
			data.totalSources = total;
			data.failedSources = 0;
			for (SourceState source : data.sources.values()) if (source.error != null) data.failedSources++;
			result.setValue(new LoadResult(pending.size(), total, append, notifyFailure));
		}

		private void endOperation(String outcome) {
			if (operation != null) {
				operation.event("feed_operation_end outcome=" + outcome);
				operation = null;
			}
		}

		private void cancelSource(PendingRead request, String reason) {
			pending.remove(request.key);
			if (request.task != null) {
				request.task.recordFeedApplication(false, false);
				request.task.cancel();
			}
			if (operation != null) operation.sourceEvent(request.key, "feed_source_cancel page=" + request.page + " cause=" + reason);
		}

		private void cancel(String reason) {
			for (PendingRead request : new ArrayList<>(pending.values())) cancelSource(request, reason);
			endOperation("cancelled");
			total = 0;
			operationSources.clear();
			publish(false);
		}

		private void cancelAppend() {
			if (isAppending()) cancel("append_interrupted");
		}

		@Override protected void onCleared() {
			cancel("view_model_cleared");
			data = null;
		}
	}

	private CombinedFeedStorage.Feed feed;
	private HidePerformer hidePerformer;
	private static final int MENU_RETRY_FAILED = Menu.FIRST + 100;
	private static final int MENU_SOURCE_ERRORS = Menu.FIRST + 101;
	private String pendingAnchorKey;
	private ListPosition pendingAnchorPosition;
	private boolean keepStartPosition = true;
	private boolean pageActive;
	private boolean rebindCachedPreviews;
	private String currentFilter;
	private TextView emptyHint;
	private boolean userScrolling, userAppendConsumed, pendingUserAppend;
	private LoadResult pendingRender;
	private final Runnable renderFrame = () -> {
		LoadResult result = pendingRender;
		pendingRender = null;
		if (result != null && getRecyclerView().getAdapter() != null) render(result, false);
	};

	private final Runnable autoAppend = () -> {
		boolean requested = pendingUserAppend;
		pendingUserAppend = false;
		if (!requested || !pageActive || feed == null || !getRecyclerView().hasWindowFocus()
				|| getRecyclerView().getAdapter() == null
				|| !Preferences.isThreadPagePreloadEnabled() || !StringUtils.isEmpty(currentFilter)
				|| getAdapter().isRealEmpty() || getRecyclerView().canScrollVertically(1)) return;
		appendNext("scroll_bottom");
	};

	private void resetScrollIntent() {
		userScrolling = false;
		userAppendConsumed = false;
		pendingUserAppend = false;
		getRecyclerView().removeCallbacks(autoAppend);
	}

	private final RecyclerView.OnScrollListener readingScrollListener = new RecyclerView.OnScrollListener() {
		@Override public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
			if (dy > 0 && userScrolling && !userAppendConsumed
					&& recyclerView.getScrollState() != RecyclerView.SCROLL_STATE_IDLE
					&& !recyclerView.canScrollVertically(1) && Preferences.isThreadPagePreloadEnabled()
					&& !getViewModel(ReadViewModel.class).isLoading()) {
				userAppendConsumed = true;
				pendingUserAppend = true;
				getRecyclerView().post(autoAppend);
			}
		}

		@Override public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
			if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
				keepStartPosition = false;
				pendingAnchorKey = null;
				pendingAnchorPosition = null;
				userScrolling = true;
				userAppendConsumed = false;
			} else if (newState == RecyclerView.SCROLL_STATE_IDLE) userScrolling = false;
		}
	};

	private final SharedPreferences.Listener forumListener = key -> {
		if (Preferences.getChanNameByEnabledKey(key) != null && getRecyclerView().getAdapter() != null) {
			syncFeedSettings();
			maybeLoadInitial();
		}
	};

	private boolean appendNext(String reason) {
		if (!pageActive || feed == null || getRecyclerView().getAdapter() == null
				|| !Preferences.isThreadPagePreloadEnabled()) return false;
		ReadViewModel model = getViewModel(ReadViewModel.class);
		if (model.isLoading()) return false;
		getRecyclerView().getPullable().startBusyState(PullableWrapper.Side.BOTTOM);
		boolean started = model.load(false, true, reason);
		if (started) getAdapter().getConfigurationSet().contextCacheOnly = false;
		else getRecyclerView().getPullable().cancelBusyState();
		return started;
	}

	private final UiManager.PostStateProvider postStateProvider = new UiManager.PostStateProvider() {
		@Override
		public boolean isHiddenResolve(PostItem postItem) {
			if (!hidePerformer.isResolved(postItem)) {
				PostItem.HideState hideState = getRetainableExtra(RetainableExtra.FACTORY).hiddenThreads
						.get(makeThreadKey(postItem));
				if (hideState != PostItem.HideState.UNDEFINED) {
					postItem.setHidden(hideState, null);
				} else {
					hidePerformer.resolve(Chan.get(postItem.getChanName()), postItem);
				}
			}
			return postItem.getHideState().hidden;
		}
	};

	private ThreadsAdapter getAdapter() {
		return (ThreadsAdapter) getRecyclerView().getAdapter();
	}

	@Override
	protected void onCreate() {
		feed = CombinedFeedStorage.getInstance().getFeed(getPage().boardName);
		if (feed == null || feed.sources.size() < 2) {
			switchError(R.string.combined_feed_not_found);
			return;
		}
		Context context = getContext();
		PaddedRecyclerView recyclerView = getRecyclerView();
		GridLayoutManager layoutManager = new GridLayoutManager(context, 1);
		recyclerView.setLayoutManager(layoutManager);
		// Match regular boards: incremental updates must not fade cards out before replacements appear.
		recyclerView.setItemAnimator(null);
		recyclerView.addOnScrollListener(readingScrollListener);
		hidePerformer = new HidePerformer(context);
		UiManager uiManager = getUiManager();
		uiManager.view().bindThreadsPostRecyclerView(recyclerView);
		ThreadsAdapter adapter = new ThreadsAdapter(context, this, getPage().chanName, uiManager,
				postStateProvider, getFragmentManager(), this::formatSourceLabel);
		RetainableExtra retainableExtra = getRetainableExtra(RetainableExtra.FACTORY);
		adapter.getConfigurationSet().contextCacheOnly = true;
		adapter.getConfigurationSet().setAttachmentNetworkActive(() -> pageActive);
		ReadViewModel readViewModel = getViewModel(ReadViewModel.class);
		readViewModel.bind(retainableExtra, feed);
		if (retainableExtra.translationEnabled == null) {
			retainableExtra.translationEnabled = TranslationController.isEnabledForChan(getPage().chanName)
					&& Preferences.isTranslationAutoEnabled();
		}
		adapter.setTranslationEnabled(Boolean.TRUE.equals(retainableExtra.translationEnabled));
		com.mishiranu.dashchan.content.translation.TranslationDiagnostics.log("display", "page_init",
				"kind", "combined", "enabled", adapter.isTranslationEnabled(), "auto", Preferences.isTranslationAutoEnabled());
		recyclerView.setAdapter(adapter);
		emptyHint = new TextView(context);
		ThemeEngine.applyStyle(emptyHint);
		InterfaceAppearance.serviceState(emptyHint, emptyHint);
		emptyHint.setGravity(Gravity.CENTER);
		emptyHint.setClickable(false);
		emptyHint.setFocusable(false);
		emptyHint.setVisibility(View.GONE);
		((ViewGroup) recyclerView.getParent()).addView(emptyHint,
				new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
		recyclerView.addItemDecoration(new RecyclerView.ItemDecoration() {
			@Override
			public void getItemOffsets(@NonNull android.graphics.Rect outRect, @NonNull android.view.View view,
					@NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
				int column = ((GridLayoutManager.LayoutParams) view.getLayoutParams()).getSpanIndex();
				adapter.applyItemPadding(view, parent.getChildAdapterPosition(view), column, outRect);
			}
		});
		recyclerView.addItemDecoration(new DividerItemDecoration(context, adapter::configureDivider));
		recyclerView.getPullable().setPullSides(Preferences.isThreadPagePreloadEnabled()
				? PullableWrapper.Side.BOTH : PullableWrapper.Side.TOP);
		layoutManager.setSpanCount(adapter.setThreadsView(Preferences.getThreadsView()));
		currentFilter = getInitSearch().currentQuery;
		adapter.applyFilter(currentFilter);
		uiManager.observable().register(this);
		CombinedFeedStorage.getInstance().getObservable().register(this);
		Preferences.PREFERENCES.register(forumListener);

		// Only retained, complete source pages may be displayed on entry.
		ListPosition listPosition = takeListPosition();
		String savedAnchor = retainableExtra.savedAnchorKey;
		ThreadsAdapter.SearchSnapshot savedSearch = retainableExtra.savedSearch;
		retainableExtra.savedSearch = null;
		if (retainableExtra.savedAnchorPosition != null) listPosition = retainableExtra.savedAnchorPosition;
		ArrayList<PostItem> restored = collectCards(retainableExtra, !retainableExtra.sortDirty);
		retainableExtra.sortDirty = false;
		retainableExtra.cachedPostItems.clear();
		retainableExtra.cachedPostItems.addAll(restored);
		if (!restored.isEmpty()) {
			adapter.setItems(Collections.singleton(retainableExtra.cachedPostItems), false);
			adapter.restoreSearchSnapshot(savedSearch);
			// Restored content must enable the same overlays as a completed load.
			switchList();
			if (listPosition != null && listPosition.position >= 0 && adapter.getItemCount() > 0) {
				keepStartPosition = false;
				pendingAnchorPosition = new ListPosition(
						Math.min(listPosition.position, adapter.getItemCount() - 1), listPosition.offset);
				PostItem anchor = adapter.getThread(pendingAnchorPosition.position);
				pendingAnchorKey = savedAnchor != null ? savedAnchor : anchor != null ? makeThreadKey(anchor) : null;
				restoreScrollAnchor();
			} else if (listPosition != null && !StringUtils.isEmpty(currentFilter)) {
				keepStartPosition = false;
				pendingAnchorPosition = listPosition; pendingAnchorKey = savedAnchor;
				adapter.restoreAnchorAfterSearch(this::restoreScrollAnchor);
			} else {
				new ListPosition(0, 0).apply(recyclerView);
			}
			if (retainableExtra.dialogsState != null) {
				uiManager.dialog().restoreState(adapter.getConfigurationSet(), retainableExtra.dialogsState);
				retainableExtra.dialogsState.dropState();
				retainableExtra.dialogsState = null;
			}
		}
		// Reattach to the current manual operation if the view was recreated.
		LoadResult current = readViewModel.result.getValue();
		if (current != null) render(current, false);
		else render(new LoadResult(0, 0, false, false), false);
		readViewModel.result.observe(this, this::onLoadResult);
	}

	@Override
	protected void onResume() {
		pageActive = true;
		resetScrollIntent();
		getRecyclerView().getPullable().setPullSides(Preferences.isThreadPagePreloadEnabled()
				? PullableWrapper.Side.BOTH : PullableWrapper.Side.TOP);
		if (getRecyclerView().getAdapter() == null) return;
		ThreadsAdapter adapter = getAdapter();
		adapter.getConfigurationSet().contextCacheOnly = true;
		if (rebindCachedPreviews) {
			rebindCachedPreviews = false;
			captureScrollAnchor();
			adapter.notifyDataSetChanged();
			restoreScrollAnchor();
		}
		RetainableExtra extra = getRetainableExtra(RetainableExtra.FACTORY);
		if (adapter.hasHideFilterChanged() && !extra.cachedPostItems.isEmpty()) {
			adapter.setItems(Collections.singleton(extra.cachedPostItems), false);
		}
		adapter.setSearchActive(true);
		syncFeedSettings();
		maybeLoadInitial();
		LoadResult current = getViewModel(ReadViewModel.class).result.getValue();
		if (feed != null && current != null) render(current, false);
		adapter.retryVisibleAttachmentPreviews(getRecyclerView());
		getUiManager().dialog().retryVisibleAttachmentPreviews(adapter.getConfigurationSet().stackInstance);
	}

	@Override
	protected void onPause() {
		pageActive = false;
		resetScrollIntent();
		getRecyclerView().removeCallbacks(renderFrame);
		pendingRender = null;
		if (getRecyclerView().getAdapter() != null) {
			rebindCachedPreviews |= !getAdapter().getConfigurationSet().contextCacheOnly;
			getAdapter().getConfigurationSet().contextCacheOnly = true;
			getAdapter().setSearchActive(false);
			getViewModel(ReadViewModel.class).cancelAppend();
		}
		super.onPause();
	}

	@Override
	protected void onDestroy() {
		pageActive = false;
		resetScrollIntent();
		getRecyclerView().removeCallbacks(renderFrame);
		pendingRender = null;
		getRecyclerView().removeOnScrollListener(readingScrollListener);
		if (emptyHint != null && emptyHint.getParent() instanceof ViewGroup parent) parent.removeView(emptyHint);
		if (getRecyclerView().getAdapter() != null) {
			getViewModel(ReadViewModel.class).cancelAppend();
			getAdapter().disposeSearch();
			getUiManager().dialog().closeDialogs(getAdapter().getConfigurationSet().stackInstance);
			Preferences.PREFERENCES.unregister(forumListener);
		}
		getUiManager().observable().unregister(this);
		CombinedFeedStorage.getInstance().getObservable().unregister(this);
	}

	@Override
	protected void onNotifyAllAdaptersChanged() {
		if (getRecyclerView().getAdapter() != null) {
			getUiManager().dialog().notifyDataSetChangedToAll(getAdapter().getConfigurationSet().stackInstance);
		}
	}

	@Override
	protected void onRequestStoreExtra(boolean saveToStack) {
		if (getRecyclerView().getAdapter() == null) {
			return;
		}
		RetainableExtra extra = getRetainableExtra(RetainableExtra.FACTORY);
		captureScrollAnchor();
		extra.savedSearch = getAdapter().saveSearchSnapshot();
		extra.savedAnchorKey = pendingAnchorKey;
		extra.savedAnchorPosition = pendingAnchorPosition;
		if (extra.dialogsState != null) {
			extra.dialogsState.dropState();
		}
		extra.dialogsState = getAdapter().getConfigurationSet().stackInstance.collectState();
	}

	@Override
	public Pair<String, String> obtainTitleSubtitle() {
		String title = feed != null ? feed.title : getString(R.string.combined_feeds);
		int count = feed != null ? feed.sources.size() : 0;
		int failed = getRetainableExtra(RetainableExtra.FACTORY).failedSources;
		String subtitle = getResources().getQuantityString(R.plurals.number_boards__format, count, count);
		RetainableExtra extra = getRetainableExtra(RetainableExtra.FACTORY);
		if (extra.pendingSources > 0) {
			subtitle += " - " + getString(R.string.combined_feed_progress__format,
					extra.totalSources - extra.pendingSources, extra.totalSources);
		}
		if (failed > 0) {
			subtitle += " - " + getString(R.string.combined_feed_failed__format, failed);
		}
		return new Pair<>(title, subtitle);
	}

	private String formatSourceLabel(PostItem postItem) {
		if (feed == null || !feed.showBoard) {
			return null;
		}
		Chan chan = Chan.get(postItem.getChanName());
		String title;
		if ("dvach".equals(postItem.getChanName())) {
			title = "2ch";
		} else {
			title = chan.name != null ? chan.configuration.getTitle() : postItem.getChanName();
		}
		if (StringUtils.isEmpty(title)) {
			title = postItem.getChanName();
		}
		if (title.indexOf(' ') < 0) {
			int dotIndex = title.indexOf('.');
			if (dotIndex > 0) {
				title = title.substring(0, dotIndex);
			}
		}
		return title + " /" + postItem.getBoardName() + "/";
	}

	private static String makeThreadKey(PostItem postItem) {
		return postItem.getChanName() + '\n' + postItem.getBoardName() + '\n' + postItem.getThreadNumber();
	}

	private static String makeSourceKey(String chanName, String boardName) {
		return chanName + '\n' + boardName;
	}

	private static boolean sameActiveSources(RetainableExtra extra, CombinedFeedStorage.Feed feed) {
		if (feed == null) return extra.sources.isEmpty();
		java.util.LinkedHashSet<String> keys = new java.util.LinkedHashSet<>();
		for (CombinedFeedStorage.Source source : feed.sources) if (ReadViewModel.active(source)) {
			keys.add(makeSourceKey(source.chanName, source.boardName));
		}
		return new ArrayList<>(keys).equals(new ArrayList<>(extra.sources.keySet()));
	}

	private void syncFeedSettings() {
		CombinedFeedStorage.Feed previous = feed;
		feed = CombinedFeedStorage.getInstance().getFeed(getPage().boardName);
		ReadViewModel model = getViewModel(ReadViewModel.class);
		RetainableExtra extra = getRetainableExtra(RetainableExtra.FACTORY);
		boolean presentationChanged = feed == null || previous == null || !Objects.equals(previous.title, feed.title)
				|| previous.showSticky != feed.showSticky || previous.showBoard != feed.showBoard;
		// If the enabled-source set changes, existing local data is rendered without loading media.
		boolean sourceSettingsChanged = !sameActiveSources(extra, feed);
		boolean cacheOnlyRebind = (presentationChanged || sourceSettingsChanged)
				&& !getAdapter().getConfigurationSet().contextCacheOnly;
		if (presentationChanged || sourceSettingsChanged) getAdapter().getConfigurationSet().contextCacheOnly = true;
		boolean changed = model.bind(extra, feed);
		if (feed == null) {
			getAdapter().getConfigurationSet().contextCacheOnly = true;
			extra.cachedPostItems.clear();
			getAdapter().setItems(Collections.emptyList(), false);
			getRecyclerView().getPullable().cancelBusyState();
			if (emptyHint != null) emptyHint.setVisibility(View.GONE);
			switchError(R.string.combined_feed_not_found);
			notifyTitleChanged();
			updateOptionsMenu();
			return;
		}
		if (changed || presentationChanged) {
			getAdapter().getConfigurationSet().contextCacheOnly = true;
			resetScrollIntent();
			LoadResult current = model.result.getValue();
			if (current == null) current = new LoadResult(0, 0, false, false);
			render(current, true);
			if (cacheOnlyRebind || previous == null || previous.showBoard != feed.showBoard) {
				captureScrollAnchor();
				getAdapter().notifyDataSetChanged();
				restoreScrollAnchor();
			}
		}
	}

	private void refresh(String reason, boolean failedOnly) {
		if (feed == null || getRecyclerView().getAdapter() == null) return;
		ReadViewModel model = getViewModel(ReadViewModel.class);
		if (model.isLoading()) {
			if (!failedOnly && model.isAppending()) model.cancelAppend();
			else return;
		}
		resetScrollIntent();
		syncFeedSettings();
		if (feed == null) return;
		boolean wasCacheOnly = getAdapter().getConfigurationSet().contextCacheOnly;
		getAdapter().getConfigurationSet().contextCacheOnly = false;
		getRecyclerView().getPullable().startBusyState(PullableWrapper.Side.TOP);
		boolean started = model.load(failedOnly, false, reason);
		if (!started) {
			getRecyclerView().getPullable().cancelBusyState();
			render(new LoadResult(0, 0, false, false), false);
		} else if (wasCacheOnly && !getAdapter().isRealEmpty()) {
			// A manual refresh may also load thumbnails that were absent from the local cache.
			captureScrollAnchor();
			getAdapter().notifyDataSetChanged();
			restoreScrollAnchor();
		}
	}

	private void maybeLoadInitial() {
		if (!pageActive || feed == null || getRecyclerView().getAdapter() == null) return;
		ReadViewModel model = getViewModel(ReadViewModel.class);
		if (model.shouldStartInitial()) refresh("initial_empty", false);
	}

	private ArrayList<PostItem> collectCards(RetainableExtra extra, boolean preserveOrder) {
		LinkedHashMap<String, PostItem> current = new LinkedHashMap<>();
		if (feed != null) for (SourceState source : extra.sources.values()) {
			if (!ReadViewModel.active(source.source)) continue;
			for (PageSnapshot snapshot : source.pages.snapshots()) for (PostItem item : snapshot.postItems()) {
				if (feed.showSticky || !item.isSticky()) current.putIfAbsent(makeThreadKey(item), item);
			}
		}
		ArrayList<PostItem> items = new ArrayList<>(current.size());
		if (preserveOrder) {
			for (PostItem item : extra.cachedPostItems) {
				PostItem retained = current.remove(makeThreadKey(item));
				if (retained != null) items.add(retained);
			}
		}
		items.addAll(current.values());
		if (!preserveOrder) items.sort((first, second) -> {
			int compare = Long.compare(second.getThreadLatestTimestamp(), first.getThreadLatestTimestamp());
			return compare != 0 ? compare : makeThreadKey(first).compareTo(makeThreadKey(second));
		});
		return items;
	}

	private void onLoadResult(LoadResult loadResult) {
		if (loadResult == null || feed == null || getRecyclerView().getAdapter() == null) return;
		pendingRender = loadResult;
		getRecyclerView().removeCallbacks(renderFrame);
		// Never defer the first visible result. Subsequent completions in the same frame are merged.
		if (getAdapter().isRealEmpty() || !pageActive || loadResult.pending() == 0) renderFrame.run();
		else getRecyclerView().postOnAnimation(renderFrame);
	}

	private void render(LoadResult loadResult, boolean localChange) {
		if (feed == null || getRecyclerView().getAdapter() == null) return;
		RetainableExtra extra = getRetainableExtra(RetainableExtra.FACTORY);
		boolean preserveOrder = !localChange && !extra.sortDirty;
		ArrayList<PostItem> items = collectCards(extra, preserveOrder);
		extra.sortDirty = false;
		if (!extra.cachedPostItems.equals(items)) {
			captureScrollAnchor();
			extra.cachedPostItems.clear();
			extra.cachedPostItems.addAll(items);
			getAdapter().setItems(Collections.singleton(items), false, !preserveOrder);
			restoreScrollAnchor();
		}
		PaddedRecyclerView recyclerView = getRecyclerView();
		if (loadResult.pending() > 0) {
			recyclerView.getPullable().startBusyState(loadResult.append() ? PullableWrapper.Side.BOTTOM : PullableWrapper.Side.TOP);
		} else recyclerView.getPullable().cancelBusyState();
		switchList();
		if (emptyHint != null) {
			boolean empty = items.isEmpty() && loadResult.pending() == 0 && !getViewModel(ReadViewModel.class).shouldStartInitial();
			emptyHint.setVisibility(empty ? View.VISIBLE : View.GONE);
			if (empty) {
				ErrorItem firstError = null;
				for (SourceState source : extra.sources.values()) if (source.error != null) {
					firstError = source.error;
					break;
				}
				if (firstError != null) emptyHint.setText(firstError.toString());
				else if (extra.sources.isEmpty()) emptyHint.setText(R.string.combined_feed_no_active_sources);
				else if (extra.sources.values().stream().anyMatch(source -> source.pages.hasFirstPage())) {
					emptyHint.setText(R.string.combined_feed_no_visible_threads);
				} else emptyHint.setText(R.string.combined_feed_pull_to_load);
			}
		}
		if (loadResult.notifyFailure() && extra.failedSources > 0 && !items.isEmpty()
				&& extra.notifiedResult != loadResult && pageActive) {
			extra.notifiedResult = loadResult;
			ClickableToast.show(getString(R.string.combined_feed_partial_failure__format,
					extra.failedSources, extra.sources.size()));
		}
		notifyTitleChanged();
		updateOptionsMenu();
	}

	private void captureScrollAnchor() {
		PaddedRecyclerView recyclerView = getRecyclerView();
		// Before the restored/updated list is laid out, canScrollVertically may still report
		// the top and child positions may describe the old snapshot. Keep the known anchor.
		if (!keepStartPosition && pendingAnchorPosition != null &&
				(recyclerView.hasPendingAdapterUpdates() || recyclerView.isLayoutRequested() ||
						recyclerView.getChildCount() == 0)) return;
		if (!recyclerView.canScrollVertically(-1)) {
			pendingAnchorKey = null;
			pendingAnchorPosition = new ListPosition(0, 0);
			return;
		}
		pendingAnchorPosition = ListPosition.obtain(recyclerView,
				position -> position < getAdapter().getItemCount() && getAdapter().getThread(position) != null);
		pendingAnchorKey = pendingAnchorPosition != null
				? makeThreadKey(getAdapter().getThread(pendingAnchorPosition.position)) : null;
	}

	private void restoreScrollAnchor() {
		if (pendingAnchorPosition == null) return;
		if (pendingAnchorKey == null) {
			pendingAnchorPosition.apply(getRecyclerView());
			return;
		}
		ThreadsAdapter adapter = getAdapter();
		for (int i = 0; i < adapter.getItemCount(); i++) {
			PostItem postItem = adapter.getThread(i);
			if (postItem != null && makeThreadKey(postItem).equals(pendingAnchorKey)) {
				pendingAnchorPosition = new ListPosition(i, pendingAnchorPosition.offset);
				pendingAnchorPosition.apply(getRecyclerView());
				return;
			}
		}
		if (adapter.getItemCount() > 0) {
			new ListPosition(Math.min(pendingAnchorPosition.position, adapter.getItemCount() - 1),
					pendingAnchorPosition.offset).apply(getRecyclerView());
		}
	}

	@Override
	public void onItemClick(PostItem postItem) {
		onThreadClick(postItem, null);
	}

	@Override
	public boolean onItemClick(RecyclerView.ViewHolder holder, int position, PostItem postItem, boolean longClick) {
		if (longClick) return onItemLongClick(postItem);
		onThreadClick(postItem, holder.itemView);
		return true;
	}

	private void onThreadClick(PostItem postItem, View source) {
		resetScrollIntent();
		if (postItem == null) {
			return;
		}
		if (postItem.getHideState().hidden) {
			setThreadHideState(postItem, PostItem.HideState.SHOWN);
			getAdapter().notifyThreadChanged(postItem);
		} else {
			getUiManager().navigator().navigatePostsFromCard(postItem.getChanName(), postItem.getBoardName(),
					postItem.getThreadNumber(), null, postItem.getSubjectOrComment(), source);
		}
	}

	@Override
	public boolean onItemLongClick(PostItem postItem) {
		resetScrollIntent();
		if (postItem != null) {
			showItemPopupMenu(getFragmentManager(), postItem);
			return true;
		}
		return false;
	}

	private static void showItemPopupMenu(FragmentManager fragmentManager, PostItem postItem) {
		new InstanceDialog(fragmentManager, null, provider -> {
			CombinedThreadsPage page = extract(provider);
			Chan chan = Chan.get(postItem.getChanName());
			Uri uri = chan.locator.safe(true).createThreadUri(postItem.getBoardName(), postItem.getThreadNumber());
			DialogMenu menu = new DialogMenu(provider.getContext());
			if (uri != null) {
				menu.add(R.string.copy_link,
						() -> StringUtils.copyToClipboard(provider.getContext(), uri.toString()));
				menu.add(R.string.share_link, () -> {
					String subject = postItem.getSubjectOrComment();
					NavigationUtils.shareLink(provider.getContext(), StringUtils.isEmptyOrWhitespace(subject)
							? uri.toString() : subject, uri);
				});
			}
			if (!postItem.getHideState().hidden) {
				menu.add(R.string.hide, () -> {
					page.setThreadHideState(postItem, PostItem.HideState.HIDDEN);
					page.getAdapter().notifyThreadHidden(postItem);
				});
			}
			return menu.create();
		});
	}

	private void setThreadHideState(PostItem postItem, PostItem.HideState hideState) {
		getRetainableExtra(RetainableExtra.FACTORY).hiddenThreads.set(makeThreadKey(postItem), hideState);
		CommonDatabase.getInstance().getThreads().setFlagsAsync(postItem.getChanName(), postItem.getBoardName(),
				postItem.getThreadNumber(), hideState);
		postItem.setHidden(hideState, null);
	}

	@Override
	public void onCreateOptionsMenu(Menu menu) {
		if (feed == null) {
			return;
		}
		menu.add(0, R.id.menu_refresh, 0, R.string.refresh)
				.setIcon(getActionBarIcon(R.attr.iconActionRefresh))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
		menu.add(0, R.id.menu_translate, 0, R.string.translate_posts)
				.setIcon(getActionBarIcon(R.attr.iconActionTranslate))
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
		menu.add(0, R.id.menu_search, 0, R.string.filter)
				.setShowAsAction(MenuItem.SHOW_AS_ACTION_COLLAPSE_ACTION_VIEW);
		menu.add(0, R.id.menu_configure_feed, 0, R.string.configure_combined_feed);
		menu.add(0, MENU_RETRY_FAILED, 0, R.string.combined_feed_retry_failed);
		menu.add(0, MENU_SOURCE_ERRORS, 0, R.string.combined_feed_errors);
		menu.addSubMenu(0, R.id.menu_appearance, 0, R.string.appearance);
		SubMenu viewOptions = menu.addSubMenu(0, R.id.menu_threads_view, 0, R.string.threads_view);
		for (Preferences.ThreadsView threadsView : Preferences.ThreadsView.values()) {
			viewOptions.add(R.id.menu_threads_view, threadsView.menuItemId, 0, threadsView.titleResId);
		}
		viewOptions.setGroupCheckable(R.id.menu_threads_view, true, true);
	}

	@Override
	public void onPrepareOptionsMenu(Menu menu) {
		if (feed == null || getRecyclerView().getAdapter() == null) {
			return;
		}
		boolean enabled = TranslationController.isEnabledForChan(getPage().chanName);
		MenuItem translate = menu.findItem(R.id.menu_translate);
		translate.setVisible(enabled);
		if (enabled) {
			translate.setTitle(getAdapter().isTranslationEnabled()
					? R.string.show_original_posts : R.string.translate_posts);
		}
		menu.findItem(Preferences.getThreadsView().menuItemId).setChecked(true);
		RetainableExtra extra = getRetainableExtra(RetainableExtra.FACTORY);
		menu.findItem(MENU_RETRY_FAILED).setVisible(extra.failedSources > 0)
				.setEnabled(extra.pendingSources == 0);
		menu.findItem(MENU_SOURCE_ERRORS).setVisible(extra.failedSources > 0);
	}

	@Override
	public boolean onOptionsItemSelected(MenuItem item) {
		if (feed == null || getRecyclerView().getAdapter() == null) {
			return false;
		}
		if (item.getItemId() == R.id.menu_refresh) {
			refresh("menu_refresh", false);
			return true;
		}
		if (item.getItemId() == MENU_RETRY_FAILED) {
			refresh("retry_failed", true);
			return true;
		}
		if (item.getItemId() == MENU_SOURCE_ERRORS) {
			new InstanceDialog(getFragmentManager(), null, provider -> {
				CombinedThreadsPage page = extract(provider);
				DialogMenu menu = new DialogMenu(provider.getContext()).setTitle(
						provider.getContext().getString(R.string.combined_feed_errors));
				for (SourceState source : page.getRetainableExtra(RetainableExtra.FACTORY).sources.values()) {
					if (source.error != null) {
						String label = source.source.chanName + " /" + source.source.boardName + "/: " + source.error;
						menu.add(label, () -> ClickableToast.show(source.error));
					}
				}
				return menu.create();
			});
			return true;
		}
		if (item.getItemId() == R.id.menu_translate) {
			if (!TranslationController.isEnabledForChan(getPage().chanName)) {
				ClickableToast.show(R.string.translation_package_unavailable);
				return true;
			}
			boolean enabled = !getAdapter().isTranslationEnabled();
			getRetainableExtra(RetainableExtra.FACTORY).translationEnabled = enabled;
			getAdapter().setTranslationEnabled(enabled);
			updateOptionsMenu();
			return true;
		}
		if (item.getItemId() == R.id.menu_configure_feed) {
			Context context = getContext();
			if (context instanceof FragmentHandler) {
				((FragmentHandler) context).pushFragment(CombinedFeedsFragment.forFeed(feed.id));
				return true;
			}
		}
		for (Preferences.ThreadsView threadsView : Preferences.ThreadsView.values()) {
			if (item.getItemId() == threadsView.menuItemId) {
				getAdapter().getConfigurationSet().contextCacheOnly = true;
				Preferences.setThreadsView(threadsView);
				GridLayoutManager manager = (GridLayoutManager) getRecyclerView().getLayoutManager();
				manager.setSpanCount(getAdapter().setThreadsView(threadsView));
				getAdapter().notifyDataSetChanged();
				return true;
			}
		}
		return false;
	}

	@Override
	public boolean canRememberSearchPreview() {
		return !StringUtils.isEmpty(currentFilter) && getAdapter().saveSearchSnapshot() != null
				&& !getRecyclerView().hasPendingAdapterUpdates() && !getRecyclerView().isLayoutRequested();
	}
	@Override public boolean isBackPreviewDestinationReady() {
		return StringUtils.isEmpty(currentFilter) || !getRecyclerView().isShown()
				|| getAdapter().isSearchPreviewReady() && !getRecyclerView().hasPendingAdapterUpdates();
	}
	@Override
	public void onSearchQueryChange(String query) {
		resetScrollIntent();
		getViewModel(ReadViewModel.class).cancelAppend();
		currentFilter = query;
		if (getRecyclerView().getAdapter() != null) {
			getAdapter().getConfigurationSet().contextCacheOnly = true;
			getAdapter().applyFilter(query);
		}
	}

	@Override
	public void onListPulled(PullableWrapper wrapper, PullableWrapper.Side side) {
		if (side == PullableWrapper.Side.BOTTOM) {
			if (!appendNext("pull_bottom") && !getViewModel(ReadViewModel.class).isLoading()) wrapper.cancelBusyState();
		} else refresh("pull_top", false);
	}

	@Override
	public void onAppearanceOptionChanged(int what) {
		if (getRecyclerView().getAdapter() != null &&
				(what == R.id.menu_spoilers || what == R.id.menu_sfw_mode)) {
			getAdapter().getConfigurationSet().contextCacheOnly = true;
			notifyAllAdaptersChanged();
		}
	}

	@Override
	public void onReloadAttachmentItem(AttachmentItem attachmentItem) {
		getAdapter().reloadAttachment(attachmentItem);
	}

	@Override
	public void onCombinedFeedsChanged() {
		if (getRecyclerView().getAdapter() != null) {
			syncFeedSettings();
			maybeLoadInitial();
		}
	}
}

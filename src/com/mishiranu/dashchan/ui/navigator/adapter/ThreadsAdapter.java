package com.mishiranu.dashchan.ui.navigator.adapter;

import com.mishiranu.dashchan.util.AuditDiagnostics;
import android.content.Context;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.ThreadMotionKey;
import com.mishiranu.dashchan.ui.ThreadHideSwipeController;
import com.mishiranu.dashchan.content.async.AsyncCatalogSearch;
import com.mishiranu.dashchan.content.async.CatalogSearch;
import com.mishiranu.dashchan.content.model.AttachmentItem;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.storage.AutohideStorage;
import com.mishiranu.dashchan.content.storage.AutohideStorage.HideMode;
import com.mishiranu.dashchan.content.translation.TranslationController;
import com.mishiranu.dashchan.ui.SecretAbuThread;
import com.mishiranu.dashchan.ui.navigator.manager.UiManager;
import com.mishiranu.dashchan.ui.navigator.manager.ViewUnit;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.ListViewUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.DividerItemDecoration;
import com.mishiranu.dashchan.widget.PaddedRecyclerView;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.HashSet;
import java.util.List;

public class ThreadsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder>
		implements GalleryItem.Provider, PaddedRecyclerView.ItemFastScrollProvider {
	public interface Callback extends ListViewUtils.SimpleCallback<PostItem> {}
	public interface SourceLabelProvider {
		String getSourceLabel(PostItem postItem);
	}

	private static final int LIST_PADDING = 12;
	private static final int VIEW_SECRET_ABU = -100;
	// A retained swiped grid cell needs a new holder so ItemTouchHelper can retire the outgoing one.
	private static final int VIEW_SWIPED_HIDDEN_CELL = -101;
	private final HashSet<ThreadMotionKey> swipeCellReplacements = new HashSet<>();
	private boolean secretAbuAllowed;
	private final SecretAbuThread.State secretAbuState = new SecretAbuThread.State();
	private String secretAbuBoardName = "abu";

	public void setSecretAbuBoardName(String boardName) {
		secretAbuBoardName = !StringUtils.isEmpty(boardName) ? boardName : "abu";
	}
	private static final int CARD_MIN_WIDTH_LARGE_DP = 120;
	private static final int CARD_MIN_WIDTH_SMALL_DP = 90;
	private static final int CARD_PADDING_OUT_DP = 8;
	private static final int CARD_PADDING_IN_DP = 4;
	private static final int CARD_PADDING_IN_EXTRA_DP = 1;

	private static class GridMode {
		public final int columns;
		public final boolean small;
		public final int gridItemContentHeight;

		private GridMode(int columns, boolean small, int gridItemContentHeight) {
			this.columns = columns;
			this.small = small;
			this.gridItemContentHeight = gridItemContentHeight;
		}
	}

	private final ArrayList<PostItem> postItems = new ArrayList<>();
	private ArrayList<PostItem> catalogSortedPostItems;
	private ArrayList<PostItem> filteredPostItems;
	private boolean catalog;
	private long hideRulesRevision = -1;
	private boolean removeHiddenThreads;
	private boolean threadsSortingEnabled;
	private boolean ratingSortingEnabled;

	private final Context context;
	private final UiManager uiManager;
	private final UiManager.ConfigurationSet configurationSet;
	private final SourceLabelProvider sourceLabelProvider;

	private String filterText;
	// Bound together with the last completed result, never with text still being typed.
	private String archivePreviewQuery;
	private final AsyncCatalogSearch<PostItem> catalogSearch;
	private boolean searchActive;
	private SearchSnapshot completedSearch;
	private Runnable restoredSearchAnchor;
	public static final class SearchSnapshot {
		private final String query;
		private final java.util.Locale locale = java.util.Locale.getDefault();
		private final ArrayList<PostItem> source, result;
		private SearchSnapshot(String query, List<PostItem> source, List<PostItem> result) {
			this.query = query; this.source = new ArrayList<>(source); this.result = new ArrayList<>(result);
		}
		private boolean matches(String query, List<PostItem> source) {
			if (!java.util.Objects.equals(this.query, query) || !locale.equals(java.util.Locale.getDefault())
					|| this.source.size() != source.size()) return false;
			for (int i = 0; i < source.size(); i++) if (this.source.get(i) != source.get(i)) return false;
			return true;
		}
	}
	private List<PostItem> searchSource() { return catalogSortedPostItems != null ? catalogSortedPostItems : postItems; }
	public SearchSnapshot saveSearchSnapshot() {
		return completedSearch != null && !catalogSearch.isPending() && completedSearch.matches(filterText, searchSource())
				? completedSearch : null;
	}
	public boolean restoreSearchSnapshot(SearchSnapshot snapshot) {
		if (snapshot == null || !snapshot.matches(filterText, searchSource())) {
			if (!StringUtils.isEmpty(filterText) && com.mishiranu.dashchan.media.VideoDiagnostics.isExtendedRecording())
				com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("back_catalog_search restore=async");
			return false;
		}
		List<AdapterListUpdate.Row> before = captureRows();
		catalogSearch.cancel();
		filteredPostItems = new ArrayList<>(snapshot.result);
		completedSearch = snapshot;
		archivePreviewQuery = "arhivach".equals(configurationSet.chanName) ? filterText : null;
		dispatchRows(before, true, "restore_search");
		if (com.mishiranu.dashchan.media.VideoDiagnostics.isExtendedRecording())
			com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("back_catalog_search restore=retained rows=" + getItemCount());
		return true;
	}
	public boolean isSearchPreviewReady() {
		return StringUtils.isEmpty(filterText) || !catalogSearch.isPending()
				&& (searchActive || completedSearch != null || postItems.isEmpty());
	}
	public void restoreAnchorAfterSearch(Runnable action) { restoredSearchAnchor = action; }
	private Preferences.CatalogSort catalogSort = Preferences.CatalogSort.UNSORTED;
	private boolean cardsMode;
	private GridMode gridMode;
	private boolean compactHiddenRows;

	public ThreadsAdapter(Context context, Callback callback, String chanName, UiManager uiManager,
			UiManager.PostStateProvider postStateProvider, FragmentManager fragmentManager) {
		this(context, callback, chanName, uiManager, postStateProvider, fragmentManager, null);
	}

	public ThreadsAdapter(Context context, Callback callback, String chanName, UiManager uiManager,
			UiManager.PostStateProvider postStateProvider, FragmentManager fragmentManager,
			SourceLabelProvider sourceLabelProvider) {
		this.context = context;
		this.uiManager = uiManager;
		this.sourceLabelProvider = sourceLabelProvider;
		configurationSet = new UiManager.ConfigurationSet(chanName, null, null, postStateProvider,
				this, fragmentManager, uiManager.dialog().createStackInstance(), null, callback,
				false, false, false, false, false, null);
		catalogSearch = new AsyncCatalogSearch<>(postItem -> new CatalogSearch.Document(postItem.getSubject(),
				postItem.getComment(Chan.get(sourceChanName(postItem))).toString()), result -> {
			List<AdapterListUpdate.Row> before = captureRows();
			filteredPostItems = new ArrayList<>(result);
			String query = "arhivach".equals(configurationSet.chanName) ? filterText : null;
			boolean rebind = !java.util.Objects.equals(archivePreviewQuery, query);
			archivePreviewQuery = query;
			completedSearch = new SearchSnapshot(filterText, searchSource(), result);
			dispatchRows(before, rebind, "search_result");
			Runnable anchor = restoredSearchAnchor; restoredSearchAnchor = null;
			if (anchor != null) anchor.run();
			if (com.mishiranu.dashchan.media.VideoDiagnostics.isExtendedRecording())
				com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("back_catalog_search rows=" + getItemCount()
						+ " restored_anchor=" + (anchor != null));
		}, () -> {
			restoredSearchAnchor = null;
			if (com.mishiranu.dashchan.media.VideoDiagnostics.isExtendedRecording())
				com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("back_catalog_search outcome=error rows=" + getItemCount());
		});
		registerAdapterDataObserver(new RecyclerView.AdapterDataObserver() {
			@Override public void onChanged() {
				// Includes restoring a hidden thread through the page's full-refresh path.
				updateFastScrollGeometry();
			}
		});
	}

	@NonNull
	@Override
	public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
		if (viewType == VIEW_SECRET_ABU) {
			return SecretAbuThread.createCatalogViewHolder(parent, secretAbuState, uiManager,
					configurationSet.fragmentManager, cardsMode, secretAbuBoardName);
		}
		return uiManager.view().createView(parent, viewType(viewType));
	}

	private static ViewUnit.ViewType viewType(int type) {
		return type == VIEW_SWIPED_HIDDEN_CELL ? ViewUnit.ViewType.THREAD_CARD_CELL : ViewUnit.ViewType.values()[type];
	}

	public void prepareSwipeReplacement(PostItem item) {
		if (gridMode != null && Preferences.isDisplayHiddenThreads()) {
			swipeCellReplacements.add(new ThreadMotionKey(item.getChanName(), item.getBoardName(), item.getThreadNumber()));
		}
	}

	@Override
	public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
		onBindViewHolder(holder, position, Collections.emptyList());
	}

	@Override
	public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder,
			int position, @NonNull List<Object> payloads) {
		ThreadHideSwipeController.onBinding(holder.itemView);
		if (holder.getItemViewType() == VIEW_SECRET_ABU) {
			holder.itemView.setTag(R.id.thread_motion_key, null);
			SecretAbuThread.bindViewHolder(holder, uiManager);
			return;
		}
		PostItem postItem = getItem(position);
		UiManager.ConfigurationSet itemConfiguration = configurationSet.forChan(sourceChanName(postItem));
		holder.itemView.setTag(R.id.thread_motion_key, new ThreadMotionKey(postItem.getChanName(),
				postItem.getBoardName(), postItem.getThreadNumber()));
		switch (viewType(holder.getItemViewType())) {
			case THREAD:
			case THREAD_CARD: {
				if (payloads.isEmpty()) {
					uiManager.view().bindThreadView(holder, postItem, itemConfiguration,
							sourceLabelProvider != null ? sourceLabelProvider.getSourceLabel(postItem) : null,
							archivePreviewQuery);
				} else {
					for (Object object : payloads) {
						if (object instanceof AttachmentItem) {
							uiManager.view().bindThreadViewReloadAttachment(holder, (AttachmentItem) object);
						}
					}
				}
				requestTranslation(postItem);
				break;
			}
			case THREAD_HIDDEN:
			case THREAD_CARD_HIDDEN: {
				uiManager.view().bindThreadHiddenView(holder, postItem, itemConfiguration);
				break;
			}
			case THREAD_CARD_CELL: {
				if (payloads.isEmpty()) {
					uiManager.view().bindThreadCellView(holder, postItem, itemConfiguration,
							gridMode.small, gridMode.gridItemContentHeight,
							sourceLabelProvider != null ? sourceLabelProvider.getSourceLabel(postItem) : null);
				} else {
					for (Object object : payloads) {
						if (object instanceof AttachmentItem) {
							uiManager.view().bindThreadViewReloadAttachment(holder, (AttachmentItem) object);
						}
					}
				}
				requestTranslation(postItem);
				break;
			}
		}
	}

	@Override public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
		ThreadHideSwipeController.onBinding(holder.itemView);
		super.onViewRecycled(holder);
	}

	@Override public void onViewAttachedToWindow(@NonNull RecyclerView.ViewHolder holder) {
		super.onViewAttachedToWindow(holder);
		if (configurationSet.hasActiveAttachmentPreviews() && holder.getBindingAdapterPosition() != RecyclerView.NO_POSITION) {
			uiManager.view().retryMissingThreadThumbnail(holder, true);
		}
	}

	public void retryVisibleAttachmentPreviews(RecyclerView recyclerView) {
		if (!configurationSet.hasActiveAttachmentPreviews()) return;
		Rect visible = new Rect();
		for (int i = 0; i < recyclerView.getChildCount(); i++) {
			android.view.View child = recyclerView.getChildAt(i);
			RecyclerView.ViewHolder holder = recyclerView.getChildViewHolder(child);
			if (holder.getBindingAdapterPosition() != RecyclerView.NO_POSITION && child.isShown() && child.getGlobalVisibleRect(visible)) {
				uiManager.view().retryMissingThreadThumbnail(holder, false);
			}
		}
	}

	private String sourceChanName(PostItem postItem) {
		return sourceLabelProvider != null ? postItem.getChanName() : configurationSet.chanName;
	}

	private void requestTranslation(PostItem postItem) {
		if (configurationSet.showTranslatedComments &&
				!postItem.hasTranslatedComment(configurationSet.translationKey)) {
			TranslationController.getInstance().requestPostTranslation(postItem,
					Chan.get(sourceChanName(postItem)), () -> {
				int position = getPostItems().indexOf(postItem);
				if (position >= 0) {
					notifyItemChanged(position + getSecretAbuOffset());
				}
			});
		}
	}

	public void setTranslationEnabled(boolean enabled) {
		configurationSet.showTranslatedComments = enabled;
		configurationSet.translationKey = enabled ? TranslationController.getCurrentCacheKey() : null;
		notifyItemRangeChanged(getSecretAbuOffset(), getPostItems().size());
	}

	public boolean isTranslationEnabled() {
		return configurationSet.showTranslatedComments;
	}

	public boolean hasUntranslatedThreads(int firstPosition, int lastPosition) {
		if (firstPosition < 0 || lastPosition < firstPosition) {
			return false;
		}
		String key = TranslationController.getCurrentCacheKey();
		int end = Math.min(lastPosition, getItemCount() - 1);
		for (int position = firstPosition; position <= end; position++) {
			if (isSecretAbuPosition(position)) continue;
			ViewUnit.ViewType viewType = viewType(getItemViewType(position));
			if (viewType != ViewUnit.ViewType.THREAD_HIDDEN && viewType != ViewUnit.ViewType.THREAD_CARD_HIDDEN &&
					!getItem(position).hasTranslatedComment(key)) {
				return true;
			}
		}
		return false;
	}

	public UiManager.ConfigurationSet getConfigurationSet() {
		return configurationSet;
	}

	@Override
	public GalleryItem.Set getGallerySet(PostItem postItem) {
		return postItem.getThreadGallerySet();
	}

	public boolean isRealEmpty() {
		return postItems.isEmpty();
	}

	public int getLoadedThreadsCount() {
		return postItems.size();
	}

	public boolean isSecretAbuVisible() {
		return secretAbuAllowed && StringUtils.isEmpty(filterText);
	}

	public boolean isSecretAbuPosition(int position) {
		return position == 0 && isSecretAbuVisible();
	}

	private int getSecretAbuOffset() {
		return isSecretAbuVisible() ? 1 : 0;
	}

	public void setSecretAbuAllowed(boolean allowed) {
		boolean wasVisible = isSecretAbuVisible();
		secretAbuAllowed = allowed;
		if (wasVisible != isSecretAbuVisible()) {
			if (wasVisible) notifyItemRemoved(0);
			else notifyItemInserted(0);
		}
	}

	@Override
	public int getItemViewType(int position) {
		if (isSecretAbuPosition(position)) return VIEW_SECRET_ABU;
		PostItem postItem = getItem(position);
		if (gridMode != null && !swipeCellReplacements.isEmpty()
				&& swipeCellReplacements.contains(new ThreadMotionKey(postItem.getChanName(), postItem.getBoardName(), postItem.getThreadNumber()))
				&& configurationSet.postStateProvider.isHiddenResolve(postItem)) {
			return VIEW_SWIPED_HIDDEN_CELL;
		}
		return (gridMode != null ? ViewUnit.ViewType.THREAD_CARD_CELL
				: configurationSet.postStateProvider.isHiddenResolve(postItem)
				? (cardsMode ? ViewUnit.ViewType.THREAD_CARD_HIDDEN : ViewUnit.ViewType.THREAD_HIDDEN)
				: (cardsMode ? ViewUnit.ViewType.THREAD_CARD : ViewUnit.ViewType.THREAD)).ordinal();
	}

	private List<PostItem> getPostItems() {
		return filteredPostItems != null ? filteredPostItems : catalogSortedPostItems != null
				? catalogSortedPostItems : postItems;
	}

	private PostItem getItem(int position) {
		return getPostItems().get(position - getSecretAbuOffset());
	}

	@Override
	public int getItemCount() {
		return getPostItems().size() + getSecretAbuOffset();
	}

	public void applyItemPadding(View view, int position, int column, Rect rect) {
		float density = ResourceUtils.obtainDensity(view);
		if (isSecretAbuPosition(position)) {
			rect.set(0, 0, 0, 0);
			return;
		}
		int paddingOut = (int) (CARD_PADDING_OUT_DP * density);
		int paddingIn = (int) (CARD_PADDING_IN_DP * density);
		if (!cardsMode) {
			rect.set(0, 0, 0, 0);
		} else {
			int columns = gridMode != null ? gridMode.columns : 1;
			int left;
			int right;
			if (columns >= 2) {
				int paddingInExtra = (int) ((CARD_PADDING_IN_DP + CARD_PADDING_IN_EXTRA_DP) * density);
				int total = 2 * paddingOut + (columns - 1) * paddingInExtra;
				float average = (float) total / columns;
				left = (int) AnimationUtils.lerp(paddingOut, average - paddingOut, (float) column / (columns - 1));
				right = (int) average - left;
			} else {
				left = paddingOut;
				right = paddingOut;
			}
			boolean firstRow = position - getSecretAbuOffset() - column == 0;
			boolean lastRow = position + columns - column >= getItemCount();
			rect.set(left, firstRow ? paddingOut : paddingIn, right, lastRow ? paddingOut : 0);
		}
	}

	public DividerItemDecoration.Configuration configureDivider
			(DividerItemDecoration.Configuration configuration, int position) {
		if (isSecretAbuPosition(position)) return configuration.need(false);
		if (cardsMode) {
			return configuration.need(false);
		} else {
			PostItem current = getItem(position);
			PostItem next = position + 1 < getItemCount() ? getItem(position + 1) : null;
			float density = ResourceUtils.obtainDensity(context);
			float scale = Preferences.getThumbnailsScale();
			int padding = (int) (LIST_PADDING * density);
			int imagePadding = (int) ((10 + 64 * scale + 10) * density);
			boolean currentImage = current.hasAttachments() &&
					!configurationSet.postStateProvider.isHiddenResolve(current);
			boolean nextImage = next != null && next.hasAttachments() &&
					!configurationSet.postStateProvider.isHiddenResolve(next);
			return configuration.need(true).horizontal(currentImage && nextImage ? imagePadding : padding, padding);
		}
	}

	public void setItems(Collection<List<PostItem>> postItemsCollection, boolean catalog) {
		setItems(postItemsCollection, catalog, true);
	}

	public void setItems(Collection<List<PostItem>> postItemsCollection, boolean catalog, boolean refreshRetained) {
		List<AdapterListUpdate.Row> before = captureRows();
		hideRulesRevision = AutohideStorage.getInstance().getRevision();
		removeHiddenThreads = Preferences.isRemoveHiddenThreads();
		boolean mayRemove = mayRemoveHiddenThreads();
		postItems.clear();
		for (List<PostItem> postItems : postItemsCollection) {
			appendItemsInternal(postItems, removeHiddenThreads, mayRemove);
		}
		this.catalog = catalog;
		if (!swipeCellReplacements.isEmpty()) {
			HashSet<ThreadMotionKey> retainedKeys = new HashSet<>();
			for (PostItem item : postItems) retainedKeys.add(new ThreadMotionKey(item.getChanName(), item.getBoardName(), item.getThreadNumber()));
			swipeCellReplacements.retainAll(retainedKeys);
		}
		catalogSearch.retainItems(postItems);
		applyCurrentSortingAndFilter(true, true);
		// Refresh may also change mutable hide/vote/state-provider data on retained objects.
		dispatchRows(before, refreshRetained, "replace");
	}

	public void appendItems(List<PostItem> postItems) {
		List<AdapterListUpdate.Row> before = captureRows();
		appendItemsInternal(postItems, Preferences.isRemoveHiddenThreads(), mayRemoveHiddenThreads());
		applyCurrentSortingAndFilter(true, true);
		dispatchRows(before, false, "append");
	}

	private List<AdapterListUpdate.Row> captureRows() {
		try (AuditDiagnostics.Scope scope = AuditDiagnostics.begin("Audit/Diff/threads/snapshot")) {
			ArrayList<AdapterListUpdate.Row> rows = new ArrayList<>();
			if (isSecretAbuVisible()) rows.add(new AdapterListUpdate.Row("secret", cardsMode));
			for (PostItem postItem : getPostItems()) {
				// Thread numbers are not globally unique, particularly on My Boards.
				rows.add(new AdapterListUpdate.Row(AdapterListUpdate.values(postItem.getChanName(),
						postItem.getBoardName(), postItem.getThreadNumber()), postItem));
			}
			scope.count(rows.size());
			scope.result("ok");
			return rows;
		}
	}

	private void dispatchRows(List<AdapterListUpdate.Row> before, boolean refresh, String reason) {
		updateFastScrollGeometry();
		AdapterListUpdate.dispatch(this, before, captureRows(), refresh, reason);
	}

	@Override
	public boolean useItemFastScrollGeometry() {
		return gridMode == null && compactHiddenRows;
	}

	private void updateFastScrollGeometry() {
		// Resolve once when the displayed dataset changes, never while drawing or scrolling.
		// Include offscreen rows so crossing a hidden row does not switch coordinate systems.
		compactHiddenRows = false;
		if (gridMode == null) {
			for (PostItem postItem : getPostItems()) {
				if (configurationSet.postStateProvider.isHiddenResolve(postItem)) {
					compactHiddenRows = true;
					break;
				}
			}
		}
	}

	public void setSearchActive(boolean active) {
		if (searchActive != active) {
			searchActive = active;
			if (active) {
				if (!StringUtils.isEmpty(filterText) && (completedSearch == null
						|| !completedSearch.matches(filterText, searchSource()))) {
					// Resume the same query without clearing its existing rows/scroll position.
					catalogSearch.submit(catalogSortedPostItems != null ? catalogSortedPostItems : postItems,
							filterText);
				}
			} else {
				catalogSearch.cancel();
			}
		}
	}

	public void disposeSearch() {
		searchActive = false;
		restoredSearchAnchor = null; completedSearch = null;
		catalogSearch.clear();
	}

	public void notifyNotModified() {
		for (PostItem postItem : postItems) {
			postItem.setHidden(PostItem.HideState.UNDEFINED, null);
		}
		notifyDataSetChanged();
	}

	public boolean hasHideFilterChanged() {
		return hideRulesRevision != AutohideStorage.getInstance().getRevision()
				|| removeHiddenThreads != Preferences.isRemoveHiddenThreads();
	}

	public static boolean mayRemoveHiddenThreads() {
		return Preferences.isRemoveHiddenThreads() || AutohideStorage.getInstance().getStrongestMode(true) == HideMode.REMOVE;
	}

	private void appendItemsInternal(List<PostItem> postItems, boolean removeByDefault, boolean mayRemove) {
		if (postItems != null) {
			for (PostItem postItem : postItems) {
				if (!mayRemove || !configurationSet.postStateProvider.isRemovedResolve(postItem, removeByDefault)) {
					this.postItems.add(postItem);
				}
			}
		}
	}

	public void applyFilter(String text) {
		if (!StringUtils.emptyIfNull(filterText).equals(StringUtils.emptyIfNull(text))) {
			completedSearch = null; restoredSearchAnchor = null;
			if (searchActive && "arhivach".equals(configurationSet.chanName)
					&& !StringUtils.isEmpty(text)) {
				// A query edit does not change the dataset. Keep the last published rows
				// until the matching generation replaces them in one diff. submit cancels
				// the previous task. Dataset updates still follow the identity checks below.
				filterText = text;
				catalogSearch.submit(catalogSortedPostItems != null ? catalogSortedPostItems : postItems, text);
				return;
			}
			List<AdapterListUpdate.Row> before = captureRows();
			filterText = text;
			applyCurrentSortingAndFilter(false, true);
			boolean clearPreview = archivePreviewQuery != null && StringUtils.isEmpty(text);
			if (clearPreview) archivePreviewQuery = null;
			dispatchRows(before, clearPreview, "filter");
		}
	}

	public void setCatalogSort(Preferences.CatalogSort catalogSort) {
		if (this.catalogSort != catalogSort) {
			this.catalogSort = catalogSort;
			if (catalog || threadsSortingEnabled) {
				List<AdapterListUpdate.Row> before = captureRows();
				applyCurrentSortingAndFilter(true, false);
				dispatchRows(before, false, "sort");
			}
		}
	}

	public void setThreadsSortingEnabled(boolean enabled, boolean ratingEnabled) {
		if (threadsSortingEnabled != enabled || ratingSortingEnabled != ratingEnabled) {
			List<AdapterListUpdate.Row> before = captureRows();
			threadsSortingEnabled = enabled;
			ratingSortingEnabled = ratingEnabled;
			applyCurrentSortingAndFilter(true, false);
			dispatchRows(before, false, "sorting_mode");
		}
	}

	private void applyCurrentSortingAndFilter(boolean sorting, boolean filter) {
		if (sorting) {
			Comparator<Preferences.CatalogSort.Comparable> comparator =
					catalogSort != null ? catalogSort.comparator : null;
			boolean supported = catalog || threadsSortingEnabled;
			if (catalogSort == Preferences.CatalogSort.RATING && !ratingSortingEnabled) supported = false;
			if (supported && comparator != null) {
				if (catalogSortedPostItems == null) {
					catalogSortedPostItems = new ArrayList<>(postItems);
				} else {
					catalogSortedPostItems.clear();
					catalogSortedPostItems.addAll(postItems);
				}
				Collections.sort(catalogSortedPostItems, comparator);
			} else {
				catalogSortedPostItems = null;
			}
		}
		if (sorting || filter) {
			if (completedSearch != null && completedSearch.matches(filterText, searchSource())) return;
			completedSearch = null;
			catalogSearch.cancel();
			String text = filterText;
			if (!StringUtils.isEmpty(text)) {
				// A changed query clears old results. For the same query, retain only identical
				// content revisions still in this dataset, in its new order. Never resurrect removed rows.
				IdentityHashMap<PostItem, Boolean> retained = new IdentityHashMap<>();
				if (sorting && filteredPostItems != null) {
					for (PostItem item : filteredPostItems) retained.put(item, Boolean.TRUE);
				}
				List<PostItem> source = catalogSortedPostItems != null ? catalogSortedPostItems : postItems;
				filteredPostItems = new ArrayList<>();
				for (PostItem item : source) if (retained.containsKey(item)) filteredPostItems.add(item);
				if (searchActive) {
					catalogSearch.submit(source, text);
				}
			} else {
				filteredPostItems = null;
			}
		}
	}

	public void reloadAttachment(AttachmentItem attachmentItem) {
		for (int i = 0; i < getPostItems().size(); i++) {
			PostItem postItem = getPostItems().get(i);
			List<AttachmentItem> attachmentItems = postItem.getAttachmentItems();
			if (attachmentItems != null && attachmentItems.contains(attachmentItem)) {
				notifyItemChanged(i + getSecretAbuOffset(), attachmentItem);
			}
		}
	}

	private static int calculateColumnsCount(int totalWidth, int minWidth, int paddingOut, int paddingInExtra) {
		return Math.min(Math.max(1, (totalWidth - 2 * paddingOut + paddingInExtra)
				/ (minWidth + paddingInExtra)), 6);
	}

	public int setThreadsView(Preferences.ThreadsView threadsView) {
		if (threadsView == Preferences.ThreadsView.LARGE_GRID ||
				threadsView == Preferences.ThreadsView.SMALL_GRID) {
			float density = ResourceUtils.obtainDensity(context);
			int totalWidth = ViewUtils.getWindowContentSize(context).x;
			int minWidthSmall = (int) (CARD_MIN_WIDTH_SMALL_DP * density);
			int minWidthLarge = (int) (CARD_MIN_WIDTH_LARGE_DP * density);
			int paddingOut = (int) (CARD_PADDING_OUT_DP * density);
			int paddingInExtra = (int) ((CARD_PADDING_IN_DP + CARD_PADDING_IN_EXTRA_DP) * density);
			int smallColumns = calculateColumnsCount(totalWidth, minWidthSmall, paddingOut, paddingInExtra);
			int largeColumns = calculateColumnsCount(totalWidth, minWidthLarge, paddingOut, paddingInExtra);
			if (smallColumns == largeColumns) {
				smallColumns++;
			}
			boolean small = threadsView == Preferences.ThreadsView.SMALL_GRID;
			int columns = small ? smallColumns : largeColumns;
			int contentWidth = (totalWidth - 2 * paddingOut - (columns - 1) * paddingInExtra) / columns;
			int contentHeight = (int) (contentWidth * (small ? 1.35f : 1.5f));
			cardsMode = true;
			gridMode = new GridMode(columns, small, contentHeight);
			updateFastScrollGeometry();
			return columns;
		} else {
			cardsMode = threadsView == Preferences.ThreadsView.CARDS;
			gridMode = null;
			updateFastScrollGeometry();
			return 1;
		}
	}

	public PostItem getThread(int position) {
		return isSecretAbuPosition(position) ? null : getItem(position);
	}

	public int findThreadPosition(String threadNumber) {
		List<PostItem> items = getPostItems();
		for (int i = 0; i < items.size(); i++) {
			if (items.get(i).getThreadNumber().equals(threadNumber)) return i + getSecretAbuOffset();
		}
		return -1;
	}

	public void notifyThreadHidden(PostItem postItem) {
		int position = getPostItems().indexOf(postItem);
		if (position >= 0) position += getSecretAbuOffset();
		if (!configurationSet.postStateProvider.isRemovedResolve(postItem, Preferences.isRemoveHiddenThreads())) {
			updateFastScrollGeometry();
			if (position >= 0) notifyItemChanged(position);
		} else {
			postItems.remove(postItem);
			if (catalogSortedPostItems != null) {
				catalogSortedPostItems.remove(postItem);
			}
			if (filteredPostItems != null) {
				filteredPostItems.remove(postItem);
			}
			updateFastScrollGeometry();
			if (position >= 0) notifyItemRemoved(position);
			catalogSearch.retainItems(postItems);
			// A pending snapshot must not resurrect the hidden thread.
			catalogSearch.cancel();
			if (searchActive && !StringUtils.isEmpty(filterText)) {
				catalogSearch.submit(catalogSortedPostItems != null ? catalogSortedPostItems : postItems, filterText);
			}
		}
	}

	public void notifyThreadChanged(PostItem postItem) {
		int position = getPostItems().indexOf(postItem);
		if (position >= 0) notifyItemChanged(position + getSecretAbuOffset());
	}
}

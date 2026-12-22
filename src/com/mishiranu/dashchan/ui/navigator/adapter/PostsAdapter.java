package com.mishiranu.dashchan.ui.navigator.adapter;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import chan.util.CommonUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.arhivach.ArhivachChanPerformer;
import com.mishiranu.dashchan.content.HidePerformer;
import com.mishiranu.dashchan.content.PostsWindowCache;
import com.mishiranu.dashchan.content.context.ContextGraph;
import com.mishiranu.dashchan.content.context.ContextSource;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.content.model.AttachmentItem;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.storage.AutohideStorage;
import com.mishiranu.dashchan.content.translation.TranslationController;
import com.mishiranu.dashchan.ui.navigator.manager.UiManager;
import com.mishiranu.dashchan.ui.navigator.manager.ViewUnit;
import com.mishiranu.dashchan.ui.posting.Replyable;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.ListViewUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.CommentTextView;
import com.mishiranu.dashchan.widget.DividerItemDecoration;
import com.mishiranu.dashchan.widget.SimpleViewHolder;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public class PostsAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder>
		implements CommentTextView.LinkListener, UiManager.PostsProvider, HidePerformer.PostsProvider {
	public interface WindowCallback {
		void onRequestWindow(int position);
		void onRequestPost(PostNumber postNumber);
	}

	public interface Callback extends ListViewUtils.ClickCallback<PostItem, RecyclerView.ViewHolder> {
		void onItemClick(View view, PostItem postItem);
		boolean onItemLongClick(PostItem postItem);

		@Override
		default boolean onItemClick(RecyclerView.ViewHolder holder,
				int position, PostItem postItem, boolean longClick) {
			if (longClick) {
				return onItemLongClick(postItem);
			} else {
				onItemClick(holder.itemView, postItem);
				return true;
			}
		}
	}

	private static final String PAYLOAD_INVALIDATE_COMMENT = "invalidateComment";
	private static final String PAYLOAD_SELECTION = "selection";
	private static final int VIEW_TYPE_LOADING = ViewUnit.ViewType.values().length;

	private final UiManager uiManager;
	private final UiManager.ConfigurationSet configurationSet;
	private final UiManager.DemandSet demandSet = new UiManager.DemandSet();
	private final GalleryItem.Set gallerySet = new GalleryItem.Set(true);
	private final CommentTextView.RecyclerKeeper recyclerKeeper;

	private final ArrayList<PostNumber> postNumbers = new ArrayList<>();
	private final Map<PostNumber, PostItem> postItemsMap;
	// Page-local overlay. A cached PostItem may be shared by other views of this thread.
	private Map<PostNumber, Post> arhivachMedia = Collections.emptyMap();
	private final Map<PostNumber, List<AttachmentItem>> arhivachFiles = new HashMap<>();
	private final HashSet<PostNumber> selected = new HashSet<>();
	private final WindowCallback windowCallback;
	private boolean windowedLoading;
	private int windowStartPosition;
	private int windowTotalCount;
	private PagesDatabase.Cache.State contextRevision;
	private long contextEpoch = -1;
	private WeakReference<ContextSource.Snapshot> contextSnapshot = new WeakReference<>(null);

	public void setContextRevision(PagesDatabase.Cache.State revision, long epoch) {
		if (!java.util.Objects.equals(contextRevision, revision) || contextEpoch != epoch) contextSnapshot.clear();
		contextRevision = revision;
		contextEpoch = epoch;
	}

	@Override public ContextSource.Seed getContextSeed(ContextGraph.Key target) {
		if (isWindowed() || contextRevision == null || postItemsMap.isEmpty()
				|| postItemsMap.size() > ContextGraph.MAX_POSTS) return null;
		List<Post> posts = new ArrayList<>(postItemsMap.size());
		for (PostItem post : postItemsMap.values()) {
			if (!target.sameThread(ContextSource.key(
					configurationSet.chanName, post.getBoardName(), post.getThreadNumber(), post.getPostNumber()))) return null;
			posts.add(post.getPost());
		}
		return new ContextSource.Seed(contextRevision, contextEpoch, posts);
	}

	@Override public ContextSource.Snapshot getContextSnapshot() {
		return contextSnapshot.get();
	}

	@Override public void setContextSnapshot(ContextSource.Snapshot snapshot) {
		// Do not retain another entire thread solely for an optional closed dialog.
		contextSnapshot = new WeakReference<>(snapshot);
	}

	private int bumpLimitOrdinalIndex = PostItem.ORDINAL_INDEX_NONE;
	private boolean selection = false;
	private boolean removeHiddenPosts = false;
	private long hideRulesRevision = AutohideStorage.getInstance().hasFullHideRules()
			? -1 : AutohideStorage.getInstance().getRevision();

	public PostsAdapter(Callback callback, String chanName, UiManager uiManager, Replyable replyable,
			UiManager.PostStateProvider postStateProvider, FragmentManager fragmentManager, RecyclerView recyclerView,
			Map<PostNumber, PostItem> postItemsMap) {
		this(callback, chanName, uiManager, replyable, postStateProvider, fragmentManager,
				recyclerView, postItemsMap, null);
	}

	public PostsAdapter(Callback callback, String chanName, UiManager uiManager, Replyable replyable,
			UiManager.PostStateProvider postStateProvider, FragmentManager fragmentManager, RecyclerView recyclerView,
			Map<PostNumber, PostItem> postItemsMap, WindowCallback windowCallback) {
		this.uiManager = uiManager;
		configurationSet = new UiManager.ConfigurationSet(chanName, replyable, this, postStateProvider,
				gallerySet, fragmentManager, uiManager.dialog().createStackInstance(), this, callback,
				true, false, true, true, true, null);
		recyclerKeeper = new CommentTextView.RecyclerKeeper(recyclerView);
		super.registerAdapterDataObserver(recyclerKeeper);
		this.postItemsMap = postItemsMap;
		this.windowCallback = windowCallback;
		windowedLoading = windowCallback != null;
		rebuildPosts(false);
		preloadPosts(0);
	}

	public boolean isWindowed() {
		return windowedLoading;
	}

	public void completeWindowedLoading() {
		if (!isWindowed()) {
			throw new IllegalStateException("Adapter is not windowed");
		}
		windowedLoading = false;
		windowStartPosition = 0;
		windowTotalCount = postNumbers.size();
	}

	public void setWindow(PostsWindowCache.Window window) {
		contextRevision = null;
		if (!isWindowed()) {
			throw new IllegalStateException("Adapter is not windowed");
		}
		cancelPreloading();
		postItemsMap.clear();
		postItemsMap.putAll(window.postItems);
		prepareArhivachFiles();
		postNumbers.clear();
		postNumbers.addAll(window.postNumbers);
		windowStartPosition = window.startPosition;
		windowTotalCount = window.totalCount;
		gallerySet.clear();
		for (PostNumber postNumber : postNumbers) {
			PostItem postItem = postItemsMap.get(postNumber);
			if (postItem != null) {
				if (postItem.isOriginalPost()) {
					gallerySet.setThreadTitle(postItem.getSubjectOrComment());
				}
				gallerySet.put(postNumber, attachmentsFor(postItem));
			}
		}
		selected.retainAll(postNumbers);
		notifyDataSetChanged();
		preloadPosts(windowStartPosition);
	}

	public int getWindowStartPosition() {
		return windowStartPosition;
	}

	public int getWindowEndPosition() {
		return windowStartPosition + postNumbers.size();
	}

	public RecyclerView.ItemDecoration createPostItemDecoration(Context context, int dividerPadding) {
		return new BumpLimitItemDecorator(context, dividerPadding);
	}

	@Override
	public void registerAdapterDataObserver(@NonNull RecyclerView.AdapterDataObserver observer) {
		super.registerAdapterDataObserver(observer);

		// Move observer to the end
		super.unregisterAdapterDataObserver(recyclerKeeper);
		super.registerAdapterDataObserver(recyclerKeeper);
	}

	@Override
	public int getItemCount() {
		return isWindowed() ? windowTotalCount : postNumbers.size();
	}

	@Override
	public int getItemViewType(int position) {
		PostItem postItem = getItem(position);
		if (postItem == null) {
			requestWindow(position);
			return VIEW_TYPE_LOADING;
		}
		return (configurationSet.postStateProvider.isHiddenResolve(postItem)
				? ViewUnit.ViewType.POST_HIDDEN : ViewUnit.ViewType.POST).ordinal();
	}

	@NonNull
	@Override
	public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
		if (viewType == VIEW_TYPE_LOADING) {
			FrameLayout layout = new FrameLayout(parent.getContext());
			int height = (int) (72f * ResourceUtils.obtainDensity(parent.getContext()));
			layout.setMinimumHeight(height);
			ProgressBar progressBar = new ProgressBar(parent.getContext(), null,
					android.R.attr.progressBarStyleSmall);
			FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(
					FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
			layout.addView(progressBar, layoutParams);
			com.mishiranu.dashchan.widget.InterfaceAppearance.standardLoading(progressBar);
			return new SimpleViewHolder(layout);
		}
		return uiManager.view().createView(parent, ViewUnit.ViewType.values()[viewType]);
	}

	@Override
	public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
		onBindViewHolder(holder, position, Collections.emptyList());
	}

	@Override
	public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position,
			@NonNull List<Object> payloads) {
		PostItem postItem = getItem(position);
		if (postItem == null) {
			requestWindow(position);
			return;
		}
		switch (ViewUnit.ViewType.values()[holder.getItemViewType()]) {
			case POST: {
				UiManager.DemandSet demandSet = this.demandSet;
				demandSet.selection = selection ? selected.contains(postItem.getPostNumber())
						? UiManager.Selection.SELECTED : UiManager.Selection.NOT_SELECTED : UiManager.Selection.DISABLED;
				demandSet.lastInList = position == getItemCount() - 1;
				if (payloads.isEmpty() || payloads.contains(SimpleViewHolder.EMPTY_PAYLOAD)) {
					uiManager.view().bindPostView(holder, postItem, configurationSet, demandSet);
				} else {
					if (payloads.contains(PAYLOAD_SELECTION)) {
						uiManager.view().bindPostViewSelection(holder, postItem, configurationSet, demandSet.selection);
					}
					if (payloads.contains(PAYLOAD_INVALIDATE_COMMENT)) {
						uiManager.view().bindPostViewInvalidateComment(holder);
					}
					for (Object object : payloads) {
						if (object instanceof AttachmentItem) {
							uiManager.view().bindPostViewReloadAttachment(holder, (AttachmentItem) object);
						}
					}
				}
				if (configurationSet.showTranslatedComments &&
						!postItem.hasTranslatedComment(configurationSet.translationKey)) {
					TranslationController.getInstance().requestPostTranslation(postItem,
							Chan.get(configurationSet.chanName), () -> {
						int currentPosition = positionOfPostNumber(postItem.getPostNumber());
						if (currentPosition >= 0) {
							notifyItemChanged(currentPosition, SimpleViewHolder.EMPTY_PAYLOAD);
						}
					});
				}
				break;
			}
			case POST_HIDDEN: {
				uiManager.view().bindPostHiddenView(holder, postItem, configurationSet);
				break;
			}
		}
	}

	public List<PostItem> copyItems() {
		ArrayList<PostItem> postItems = new ArrayList<>(postNumbers.size());
		for (PostNumber postNumber : postNumbers) {
			postItems.add(postItemsMap.get(postNumber));
		}
		return postItems;
	}

	public Set<PostNumber> copyPostNumbers() {
		return new HashSet<>(postItemsMap.keySet());
	}

	public void setTranslationEnabled(boolean enabled) {
		configurationSet.showTranslatedComments = enabled;
		configurationSet.translationKey = enabled ? TranslationController.getCurrentCacheKey() : null;
		notifyItemRangeChanged(0, getItemCount(), SimpleViewHolder.EMPTY_PAYLOAD);
	}

	public boolean isTranslationEnabled() {
		return configurationSet.showTranslatedComments;
	}

	public boolean hasUntranslatedPosts(int firstPosition, int lastPosition) {
		if (firstPosition < 0 || lastPosition < firstPosition) {
			return false;
		}
		String key = TranslationController.getCurrentCacheKey();
		int end = Math.min(lastPosition, getItemCount() - 1);
		for (int position = firstPosition; position <= end; position++) {
			PostItem postItem = getItem(position);
			if (postItem != null && !configurationSet.postStateProvider.isHiddenResolve(postItem) &&
					!postItem.hasTranslatedComment(key)) {
				return true;
			}
		}
		return false;
	}

	public PostItem getItem(int position) {
		int localPosition = isWindowed() ? position - windowStartPosition : position;
		return localPosition >= 0 && localPosition < postNumbers.size()
				? postItemsMap.get(postNumbers.get(localPosition)) : null;
	}

	public int positionOfPostNumber(PostNumber postNumber) {
		int position = Collections.binarySearch(postNumbers, postNumber);
		return position >= 0 && isWindowed() ? windowStartPosition + position : position;
	}

	public int positionOfOrdinalIndex(int ordinalIndex) {
		int start = isWindowed() ? windowStartPosition : 0;
		int end = isWindowed() ? getWindowEndPosition() : getItemCount();
		for (int i = start; i < end; i++) {
			PostItem postItem = getItem(i);
			if (postItem.getOrdinalIndex() == ordinalIndex) {
				return i;
			}
		}
		return -1;
	}

	@Override
	public PostItem findPostItem(PostNumber postNumber) {
		return postItemsMap.get(postNumber);
	}

	@NonNull
	@Override
	public Iterator<PostItem> iterator() {
		return new PostsIterator(true, 0);
	}

	public GalleryItem.Set getGallerySet() {
		return gallerySet;
	}

	public UiManager.ConfigurationSet getConfigurationSet() {
		return configurationSet;
	}

	@Override
	public List<AttachmentItem> attachmentsFor(PostItem item) {
		PostNumber number = item.getPostNumber();
		if (!arhivachFiles.isEmpty() && postItemsMap.get(number) == item) {
			return arhivachFiles.getOrDefault(number, item.getAttachmentItems());
		}
		return item.getAttachmentItems();
	}

	private void prepareArhivachFiles() {
		arhivachFiles.clear();
		if (arhivachMedia.isEmpty()) return;
		Chan chan = Chan.get(configurationSet.chanName);
		for (Post extra : arhivachMedia.values()) {
			PostItem item = postItemsMap.get(extra.number);
			if (item == null || !ArhivachChanPerformer.matchesDeletedImagePost(item.getPost(), extra)) continue;
			List<AttachmentItem> files = AttachmentItem.obtain(item, extra, chan.locator);
			if (files != null) arhivachFiles.put(extra.number, files);
		}
	}

	public void setArhivachMedia(Map<PostNumber, Post> media) {
		HashSet<PostNumber> changed = new HashSet<>(arhivachFiles.keySet());
		arhivachMedia = media;
		prepareArhivachFiles();
		changed.addAll(arhivachFiles.keySet());
		for (PostNumber number : changed) {
			gallerySet.remove(number);
			int position = positionOfPostNumber(number);
			if (position < 0) continue;
			PostItem item = postItemsMap.get(number);
			if (item != null && (isWindowed() || !mayRemoveHiddenPosts()
					|| !configurationSet.postStateProvider.isRemovedResolve(item, removeHiddenPosts))) {
				gallerySet.put(number, attachmentsFor(item));
			}
			notifyItemChanged(position, SimpleViewHolder.EMPTY_PAYLOAD);
		}
	}

	private void rebuildPosts(boolean filterHidden) {
		prepareArhivachFiles();
		postNumbers.clear();
		gallerySet.clear();
		boolean remove = filterHidden && mayRemoveHiddenPosts();
		for (PostItem postItem : postItemsMap.values()) {
			if (postItem.isOriginalPost()) {
				gallerySet.setThreadTitle(postItem.getSubjectOrComment());
			}
			boolean hidden = remove && configurationSet.postStateProvider.isRemovedResolve(postItem, removeHiddenPosts);
			if (!hidden || postItem.isOriginalPost()) {
				postNumbers.add(postItem.getPostNumber());
			}
			if (!hidden) {
				gallerySet.put(postItem.getPostNumber(), attachmentsFor(postItem));
			}
		}
		Collections.sort(postNumbers);
		selected.retainAll(postNumbers);
	}

	private void requestWindow(int position) {
		if (isWindowed() && position >= 0 && position < windowTotalCount) {
			windowCallback.onRequestWindow(position);
		}
	}

	public boolean setRemoveHiddenPosts(boolean removeHiddenPosts) {
		long revision = AutohideStorage.getInstance().getRevision();
		if (this.removeHiddenPosts == removeHiddenPosts && hideRulesRevision == revision) {
			return false;
		}
		this.removeHiddenPosts = removeHiddenPosts;
		hideRulesRevision = revision;
		cancelPreloading();
		if (isWindowed()) {
			notifyDataSetChanged();
			preloadPosts(windowStartPosition);
			return true;
		}
		rebuildPosts(true);
		notifyDataSetChanged();
		preloadPosts(0);
		return true;
	}

	public boolean refreshHiddenVisibility() {
		if (!mayRemoveHiddenPosts()) {
			return false;
		}
		cancelPreloading();
		if (isWindowed()) {
			notifyDataSetChanged();
			preloadPosts(windowStartPosition);
			return true;
		}
		rebuildPosts(true);
		preloadPosts(0);
		return true;
	}

	private boolean mayRemoveHiddenPosts() {
		return removeHiddenPosts || AutohideStorage.getInstance().hasFullHideRules();
	}

	@Override
	public void onLinkClick(CommentTextView view, Uri uri, Extra extra, boolean confirmed) {
		PostItem originalPostItem = postNumbers.isEmpty() ? null : postItemsMap.get(postNumbers.get(0));
		if (originalPostItem == null) {
			return;
		}
		Chan chan = Chan.get(extra.chanName);
		String boardName = originalPostItem.getBoardName();
		String threadNumber = originalPostItem.getThreadNumber();
		if (extra.chanName != null && chan.locator.safe(false).isThreadUri(uri)
				&& (extra.inBoardLink || CommonUtils.equals(boardName, chan.locator.safe(false).getBoardName(uri)))
				&& CommonUtils.equals(threadNumber, chan.locator.safe(false).getThreadNumber(uri))) {
			PostNumber postNumber = chan.locator.safe(false).getPostNumber(uri);
			int position = postNumber == null ? 0 : positionOfPostNumber(postNumber);
			if (postNumber == null && getItem(position) == null && isWindowed()) {
				windowCallback.onRequestWindow(0);
				return;
			}
			if (position < 0) {
				if (isWindowed() && postNumber != null) {
					windowCallback.onRequestPost(postNumber);
					return;
				}
				ClickableToast.show(R.string.post_is_not_found);
				return;
			}
			uiManager.dialog().displaySingle(configurationSet, getItem(position));
		} else {
			uiManager.interaction().handleLinkClick(configurationSet, uri, extra, confirmed);
		}
	}

	@Override
	public void onLinkLongClick(CommentTextView view, Uri uri, Extra extra) {
		uiManager.interaction().handleLinkLongClick(configurationSet, uri);
	}

	private void removeOldReferences(Collection<PostNumber> changedOrRemoved) {
		for (PostNumber postNumber : changedOrRemoved) {
			PostItem oldPostItem = postItemsMap.get(postNumber);
			if (oldPostItem != null) {
				gallerySet.remove(oldPostItem.getPostNumber());
				for (PostNumber referenceTo : oldPostItem.getReferencesTo()) {
					PostItem referenced = postItemsMap.get(referenceTo);
					if (referenced != null) {
						referenced.removeReferenceFrom(oldPostItem.getPostNumber());
					}
				}
			}
		}
	}

	public void insertItems(Map<PostNumber, PostItem> changed, Collection<PostNumber> removed) {
		contextRevision = null;
		cancelPreloading();

		removeOldReferences(changed.keySet());
		removeOldReferences(removed);
		for (PostItem postItem : changed.values()) {
			PostItem oldPostItem = postItemsMap.get(postItem.getPostNumber());
			if (oldPostItem != null) {
				for (PostNumber postNumber : oldPostItem.getReferencesFrom()) {
					if (!changed.containsKey(postNumber)) {
						postItem.addReferenceFrom(postNumber);
					}
				}
			}
		}

		postItemsMap.putAll(changed);
		postItemsMap.keySet().removeAll(removed);

		for (PostItem postItem : changed.values()) {
			for (PostNumber referenceTo : postItem.getReferencesTo()) {
				PostItem referenced = postItemsMap.get(referenceTo);
				if (referenced != null) {
					referenced.addReferenceFrom(postItem.getPostNumber());
				}
			}
		}
		// Hidden flags and local filters are restored by PostsPage after this method.
		rebuildPosts(false);

		int ordinalIndex = 0;
		bumpLimitOrdinalIndex = PostItem.ORDINAL_INDEX_NONE;
		Chan chan = Chan.get(configurationSet.chanName);
		int bumpLimit = getItemCount() > 0 ? chan.configuration.getBumpLimitWithMode(getItem(0).getBoardName()) : -1;
		for (PostItem postItem : iterate(true, 0)) {
			if (postItem.isDeleted()) {
				postItem.setOrdinalIndex(PostItem.ORDINAL_INDEX_DELETED);
			} else {
				postItem.setOrdinalIndex(ordinalIndex++);
				if (ordinalIndex == bumpLimit && getItem(0).getBumpLimitReachedState(chan, ordinalIndex) ==
						PostItem.BumpLimitState.REACHED) {
					bumpLimitOrdinalIndex = ordinalIndex;
				}
			}
		}

		notifyDataSetChanged();
		preloadPosts(0);
	}

	public void invalidateComment(int position) {
		notifyItemChanged(position, PAYLOAD_INVALIDATE_COMMENT);
	}

	/** Rebind only the loaded OP; no thread reload, window request or list reset. */
	public void refreshOriginalPostTitle() {
		for (PostNumber number : postNumbers) {
			PostItem post = postItemsMap.get(number);
			if (post != null && post.isOriginalPost()) {
				int position = positionOfPostNumber(number);
				if (position >= 0) notifyItemChanged(position, SimpleViewHolder.EMPTY_PAYLOAD);
				break;
			}
		}
	}

	public void reloadAttachment(int position, AttachmentItem attachmentItem) {
		notifyItemChanged(position, attachmentItem);
	}

	public boolean clearDeletedPosts() {
		boolean removed = false;
		Iterator<PostItem> iterator = postItemsMap.values().iterator();
		while (iterator.hasNext()) {
			PostItem postItem = iterator.next();
			if (postItem.isDeleted()) {
				if (!removed) {
					removed = true;
					cancelPreloading();
				}
				for (PostNumber referenceTo : postItem.getReferencesTo()) {
					PostItem referenced = postItemsMap.get(referenceTo);
					if (referenced != null) {
						referenced.removeReferenceFrom(postItem.getPostNumber());
					}
				}
				gallerySet.remove(postItem.getPostNumber());
				iterator.remove();
			}
		}
		if (removed) {
			rebuildPosts(true);
			notifyDataSetChanged();
		}
		return removed;
	}

	public boolean hasOldPosts() {
		PostNumber first = null;
		PostNumber second = null;
		for (PostNumber postNumber : postItemsMap.keySet()) {
			if (first == null || postNumber.compareTo(first) < 0) {
				second = first;
				first = postNumber;
			} else if (second == null || postNumber.compareTo(second) < 0) {
				second = postNumber;
			}
		}
		return second != null && postItemsMap.get(first).isCyclical() && postItemsMap.get(second).isDeleted();
	}

	public boolean hasDeletedPosts() {
		for (PostItem postItem : postItemsMap.values()) {
			if (postItem.isDeleted()) {
				return true;
			}
		}
		return false;
	}

	public void setSelectionModeEnabled(boolean enabled) {
		if (selection == enabled) return;
		selection = enabled;
		if (!enabled) {
			selected.clear();
		}
		notifyItemRangeChanged(0, getItemCount(), PAYLOAD_SELECTION);
	}

	public void toggleItemSelected(PostItem postItem) {
		PostNumber postNumber = postItem.getPostNumber();
		if (selected.contains(postNumber)) {
			selected.remove(postNumber);
		} else {
			if (!configurationSet.postStateProvider.isHiddenResolve(postItem)) {
				selected.add(postNumber);
			}
		}
		int position = positionOfPostNumber(postNumber);
		if (position >= 0) {
			notifyItemChanged(position, PAYLOAD_SELECTION);
		}
	}

	public ArrayList<PostItem> getSelectedItems() {
		ArrayList<PostItem> selected = new ArrayList<>(this.selected.size());
		for (PostNumber postNumber : this.selected) {
			PostItem postItem = postItemsMap.get(postNumber);
			if (postItem != null) {
				selected.add(postItem);
			}
		}
		Collections.sort(selected);
		return selected;
	}

	public int getSelectedCount() {
		return selected.size();
	}

	public void cancelPreloading() {
		preloadHandler.removeMessages(0);
	}

	private static class PreloadIterator implements Iterator<PostItem> {
		private final Iterator<PostItem> ascending;
		private final Iterator<PostItem> descending;

		private boolean lastAscending;

		public PreloadIterator(Iterator<PostItem> ascending, Iterator<PostItem> descending) {
			this.ascending = ascending;
			this.descending = descending;
		}

		@Override
		public boolean hasNext() {
			return ascending.hasNext() || descending.hasNext();
		}

		@Override
		public PostItem next() {
			if (lastAscending) {
				lastAscending = false;
				return (descending.hasNext() ? descending : ascending).next();
			} else {
				lastAscending = true;
				return (ascending.hasNext() ? ascending : descending).next();
			}
		}

		@Override
		public void remove() {
			throw new UnsupportedOperationException();
		}
	}

	public void preloadPosts(PostNumber fromPostNumber) {
		int position = fromPostNumber != null ? positionOfPostNumber(fromPostNumber) : -1;
		if (position >= 0) {
			preloadPosts(position);
		}
	}

	public void preloadPosts(int from) {
		if (from >= 0 && from < getItemCount()) {
			cancelPreloading();
			// Preload to both sides
			Iterator<PostItem> ascending = new PostsIterator(true, from);
			Iterator<PostItem> descending = new PostsIterator(false, from);
			preloadHandler.obtainMessage(0, 0, 0, new PreloadIterator(ascending, descending)).sendToTarget();
		}
	}

	private final Handler preloadHandler = new Handler(Looper.getMainLooper(), new PreloadCallback());

	private class PreloadCallback implements Handler.Callback {
		@Override
		public boolean handleMessage(Message msg) {
			// Take only 8ms per frame for preloading in main thread
			PreloadIterator iterator = (PreloadIterator) msg.obj;
			Chan chan = Chan.get(configurationSet.chanName);
			long time = SystemClock.elapsedRealtime();
			while (SystemClock.elapsedRealtime() - time < ConcurrentUtils.HALF_FRAME_TIME_MS && iterator.hasNext()) {
				PostItem postItem = iterator.next();
				configurationSet.postStateProvider.isHiddenResolve(postItem);
				postItem.getComment(chan);
			}
			if (iterator.hasNext()) {
				msg.getTarget().obtainMessage(0, 0, 0, iterator).sendToTarget();
			}
			return true;
		}
	}

	public boolean invalidateHidden() {
		cancelPreloading();
		for (PostItem postItem : postItemsMap.values()) {
			postItem.setHidden(PostItem.HideState.UNDEFINED, null);
		}
		return refreshHiddenVisibility();
	}

	public void setHighlightText(Collection<String> highlightText) {
		demandSet.highlightText = highlightText;
		// Text can change height and spans; retain the complete row binding, but not a structural invalidation.
		notifyItemRangeChanged(0, getItemCount(), SimpleViewHolder.EMPTY_PAYLOAD);
	}

	public Iterable<PostItem> iterate(final boolean ascending, final int from) {
		return () -> new PostsIterator(ascending, from);
	}

	public DividerItemDecoration.Configuration configureDivider
			(DividerItemDecoration.Configuration configuration, int position) {
		return configuration.need(!needBumpLimitDividerAbove(position + 1));
	}

	private boolean needBumpLimitDividerAbove(int position) {
		PostItem postItem = position >= 0 && position < getItemCount() ? getItem(position) : null;
		return postItem != null && bumpLimitOrdinalIndex >= 0 && postItem.getOrdinalIndex() == bumpLimitOrdinalIndex;
	}

	private class BumpLimitItemDecorator extends RecyclerView.ItemDecoration {
		private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
		private final Rect rect = new Rect();
		private final int height;
		private final int padding;

		public BumpLimitItemDecorator(Context context, int dividerPadding) {
			paint.setColor(ResourceUtils.getColor(context, R.attr.colorTextError));
			height = (int) (2f * ResourceUtils.obtainDensity(context));
			padding = dividerPadding;
		}

		@Override
		public void onDraw(@NonNull Canvas c, @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
			int childCount = parent.getChildCount();
			int left = parent.getPaddingLeft();
			int right = parent.getWidth() - parent.getPaddingRight();
			for (int i = 0; i < childCount; i++) {
				View view = parent.getChildAt(i);
				int position = parent.getChildAdapterPosition(view);
				if (needBumpLimitDividerAbove(position)) {
					parent.getDecoratedBoundsWithMargins(view, rect);
					c.drawRect(left + padding, rect.top, right - padding, rect.top + height, paint);
				}
			}
		}

		@Override
		public void getItemOffsets(@NonNull Rect outRect, @NonNull View view, @NonNull RecyclerView parent,
				@NonNull RecyclerView.State state) {
			int position = parent.getChildAdapterPosition(view);
			if (needBumpLimitDividerAbove(position)) {
				outRect.set(0, height, 0, 0);
			} else {
				outRect.set(0, 0, 0, 0);
			}
		}
	}

	private class PostsIterator implements Iterator<PostItem> {
		private final boolean ascending;
		private int position;

		private PostsIterator(boolean ascending, int from) {
			this.ascending = ascending;
			if (isWindowed()) {
				position = ascending ? Math.max(from, windowStartPosition)
						: Math.min(from, getWindowEndPosition() - 1);
			} else {
				position = from;
			}
		}

		@Override
		public boolean hasNext() {
			int start = isWindowed() ? windowStartPosition : 0;
			int end = isWindowed() ? getWindowEndPosition() : getItemCount();
			return ascending ? position < end : position >= start;
		}

		private PostItem nextInternal() {
			PostItem postItem = getItem(position);
			if (ascending) {
				position++;
			} else {
				position--;
			}
			return postItem;
		}

		@Override
		public PostItem next() {
			return nextInternal();
		}

		@Override
		public void remove() {
			throw new UnsupportedOperationException();
		}
	}
}

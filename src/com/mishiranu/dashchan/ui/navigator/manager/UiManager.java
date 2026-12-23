package com.mishiranu.dashchan.ui.navigator.manager;

import android.content.Context;
import android.view.View;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.ChanLocator;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.context.ContextGraph;
import com.mishiranu.dashchan.content.context.ContextSource;
import com.mishiranu.dashchan.content.model.AttachmentItem;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.storage.AutohideStorage;
import com.mishiranu.dashchan.content.storage.AutohideStorage.HideMode;
import com.mishiranu.dashchan.ui.ReplySwipeOverlap;
import com.mishiranu.dashchan.content.service.DownloadService;
import com.mishiranu.dashchan.content.service.WatcherService;
import com.mishiranu.dashchan.ui.InstanceDialog;
import com.mishiranu.dashchan.ui.gallery.GalleryOverlay;
import com.mishiranu.dashchan.ui.posting.Replyable;
import com.mishiranu.dashchan.util.ListViewUtils;
import com.mishiranu.dashchan.util.WeakObservable;
import com.mishiranu.dashchan.widget.CommentTextView;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.lang.ref.WeakReference;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.function.Supplier;

public class UiManager {
	private final Context context;
	private final ViewUnit viewUnit;
	private final DialogUnit dialogUnit;
	private final InteractionUnit interactionUnit;
	private final WeakObservable<Observer> observable = new WeakObservable<>();

	private final Callback callback;
	private final LocalNavigator localNavigator;

	public UiManager(Context context, Callback callback, LocalNavigator localNavigator) {
		this.context = context;
		viewUnit = new ViewUnit(this);
		dialogUnit = new DialogUnit(this);
		interactionUnit = new InteractionUnit(this);
		this.callback = callback;
		this.localNavigator = localNavigator;
	}

	Context getContext() {
		return context;
	}

	public ViewUnit view() {
		return viewUnit;
	}

	public DialogUnit dialog() {
		return dialogUnit;
	}

	public InteractionUnit interaction() {
		return interactionUnit;
	}

	public Callback callback() {
		return callback;
	}

	public LocalNavigator navigator() {
		return localNavigator;
	}

	public enum Message {
		POST_INVALIDATE_ALL_VIEWS,
		INVALIDATE_COMMENT_VIEW,
		PERFORM_SWITCH_USER_MARK,
		PERFORM_SWITCH_HIDE,
		PERFORM_HIDE_REPLIES,
		PERFORM_HIDE_NAME,
		PERFORM_HIDE_SIMILAR,
		PERFORM_GO_TO_POST,
		PERFORM_REFRESH_AFTER_DELETE
	}

	public interface Observer {
		default void onPostItemMessage(PostItem postItem, Message message) {}
		default void onReloadAttachmentItem(AttachmentItem attachmentItem) {}
	}

	public void sendPostItemMessage(View view, Message message) {
		Holder holder = ListViewUtils.getViewHolder(view, Holder.class);
		sendPostItemMessage(holder.getPostItem(), message);
	}

	public void sendPostItemMessage(PostItem postItem, Message message) {
		for (Observer observer : observable) {
			observer.onPostItemMessage(postItem, message);
		}
	}

	public void reloadAttachmentItem(AttachmentItem attachmentItem) {
		Iterator<Observer> iterator = observable.iterator();
		Observer observer = null;
		while (iterator.hasNext()) {
			observer = iterator.next();
		}
		if (observer != null) {
			observer.onReloadAttachmentItem(attachmentItem);
		}
	}

	public WeakObservable<Observer> observable() {
		return observable;
	}

	public interface PostsProvider extends Iterable<PostItem> {
		default List<AttachmentItem> attachmentsFor(PostItem item) {
			return item.getAttachmentItems();
		}

		PostItem findPostItem(PostNumber postNumber);
		default ContextSource.Seed getContextSeed(ContextGraph.Key target) { return null; }
		default ContextSource.Snapshot getContextSnapshot() { return null; }
		default void setContextSnapshot(ContextSource.Snapshot snapshot) {}
	}

	public interface PostStateProvider {
		PostStateProvider DEFAULT = new PostStateProvider() {};

		default boolean isHiddenResolve(PostItem postItem) {
			return postItem.getHideState().hidden;
		}

		default boolean isRemovedResolve(PostItem postItem, boolean removeByDefault) {
			return isHiddenResolve(postItem) && postItem.getHideMode().removes(removeByDefault);
		}

		default boolean isUserPost(PostNumber postNumber) {
			return false;
		}

		default boolean isExpanded(PostNumber postNumber) {
			return true;
		}

		default void setExpanded(PostNumber postNumber) {}

		default boolean isRead(PostNumber postNumber) {
			return true;
		}

		default void setRead(PostNumber postNumber) {}
	}

	public interface Callback {
		void onDialogStackOpen();
		DownloadService.Binder getDownloadBinder();
		WatcherService.Client getWatcherClient();
	}

	public interface LocalNavigator {
		void navigateBoardsOrThreads(String chanName, String boardName);
		void navigateBoardCatalog(String chanName, String boardName);
		void navigatePosts(String chanName, String boardName, String threadNumber,
				PostNumber postNumber, String threadTitle);
		default void navigatePostsFromCard(String chanName, String boardName, String threadNumber,
				PostNumber postNumber, String threadTitle, View source) {
			navigatePosts(chanName, boardName, threadNumber, postNumber, threadTitle);
		}
		void navigateSearch(String chanName, String boardName, String searchQuery);
		void navigateArchive(String chanName, String boardName);
		void navigateTargetAllowReturn(String chanName, ChanLocator.NavigationData data);
		void navigatePosting(String chanName, String boardName, String threadNumber,
				Replyable.ReplyData... data);
		default void navigatePostingFromSwipe(String chanName, String boardName, String threadNumber,
				ReplySwipeOverlap.Request swipeRequest, Replyable.ReplyData... data) {
			if (swipeRequest.getAsBoolean()) navigatePosting(chanName, boardName, threadNumber, data);
		}
		void navigateGallery(String chanName, GalleryItem.Set gallerySet, int imageIndex,
				View view, GalleryOverlay.NavigatePostMode navigatePostMode, boolean galleryMode);
		void navigateSetTheme(ThemeEngine.Theme theme);
	}

	public enum Selection {DISABLED, NOT_SELECTED, SELECTED, THREADSHOT}

	public static class DemandSet {
		public boolean lastInList = false;
		public Selection selection = Selection.DISABLED;
		public boolean showOpenThreadButton = false;
		public Collection<String> highlightText = Collections.emptyList();
	}

	public static class ConfigurationSet {
		public List<AttachmentItem> attachmentsFor(PostItem item) {
			return postsProvider != null ? postsProvider.attachmentsFor(item) : item.getAttachmentItems();
		}

		public final String chanName;
		public final Replyable replyable;
		public final PostsProvider postsProvider;
		public final PostStateProvider postStateProvider;
		public final GalleryItem.Provider galleryProvider;
		public final FragmentManager fragmentManager;
		public final DialogUnit.StackInstance stackInstance;
		public final CommentTextView.LinkListener linkListener;
		public final ListViewUtils.ClickCallback<PostItem, RecyclerView.ViewHolder> clickCallback;

		public final boolean mayCollapse;
		public final boolean isDialog;
		public final boolean allowMyMarkEdit;
		public final boolean allowHiding;
		public final boolean allowGoToPost;
		public final PostNumber repliesToPost;
		public boolean showTranslatedComments;
		public String translationKey;
		public boolean contextCacheOnly;
		private java.util.function.BooleanSupplier attachmentNetworkActive;
		private final java.util.HashMap<String, ConfigurationSet> sourceConfigurations = new java.util.HashMap<>();
		public java.util.function.Consumer<PostItem> contextSelect;
		// Only the full thread page supplies its toolbar title. Do not copy this into previews.
		public Supplier<String> openedThreadTitle;

		public ConfigurationSet(String chanName, Replyable replyable,
				PostsProvider postsProvider, PostStateProvider postStateProvider,
				GalleryItem.Provider galleryProvider, FragmentManager fragmentManager,
				DialogUnit.StackInstance stackInstance, CommentTextView.LinkListener linkListener,
				ListViewUtils.ClickCallback<PostItem, RecyclerView.ViewHolder> clickCallback,
				boolean mayCollapse, boolean isDialog, boolean allowMyMarkEdit,
				boolean allowHiding, boolean allowGoToPost, PostNumber repliesToPost) {
			this.chanName = chanName;
			this.replyable = replyable;
			this.postsProvider = postsProvider;
			this.postStateProvider = postStateProvider;
			this.galleryProvider = galleryProvider;
			this.stackInstance = stackInstance;
			this.fragmentManager = fragmentManager;
			this.linkListener = linkListener;
			this.clickCallback = clickCallback;

			this.mayCollapse = mayCollapse;
			this.isDialog = isDialog;
			this.allowMyMarkEdit = allowMyMarkEdit;
			this.allowHiding = allowHiding;
			this.allowGoToPost = allowGoToPost;
			this.repliesToPost = repliesToPost;
		}

		public ConfigurationSet copy(ListViewUtils.ClickCallback<PostItem, RecyclerView.ViewHolder> clickCallback,
				boolean mayCollapse, boolean isDialog, PostNumber repliesToPost) {
			return new ConfigurationSet(chanName, replyable, postsProvider, postStateProvider,
					galleryProvider, fragmentManager, stackInstance, linkListener, clickCallback,
					mayCollapse, isDialog, allowMyMarkEdit, allowHiding, allowGoToPost, repliesToPost)
					.copyDisplayStateFrom(this);
		}

		public ConfigurationSet forChan(String sourceChan) {
			if (java.util.Objects.equals(chanName, sourceChan)) return this;
			// Hold source configurations for the lifetime of the adapter. View holders retain them weakly.
			return sourceConfigurations.computeIfAbsent(sourceChan, name -> new ConfigurationSet(name, replyable, postsProvider, postStateProvider,
					galleryProvider, fragmentManager, stackInstance, linkListener, clickCallback,
					mayCollapse, isDialog, allowMyMarkEdit, allowHiding, allowGoToPost, repliesToPost))
					.copyDisplayStateFrom(this);
		}

		public void setAttachmentNetworkActive(java.util.function.BooleanSupplier active) {
			attachmentNetworkActive = active;
		}

		public boolean hasActiveAttachmentPreviews() {
			return attachmentNetworkActive != null && attachmentNetworkActive.getAsBoolean();
		}

		public boolean isAttachmentCacheOnly() {
			return attachmentNetworkActive != null ? !attachmentNetworkActive.getAsBoolean() : contextCacheOnly;
		}

		void restrictToLocalContext() {
			contextCacheOnly = true;
			attachmentNetworkActive = null;
		}

		ConfigurationSet copyDisplayStateFrom(ConfigurationSet source) {
			contextCacheOnly = source.contextCacheOnly;
			attachmentNetworkActive = source.attachmentNetworkActive;
			contextSelect = source.contextSelect;
			showTranslatedComments = source.showTranslatedComments;
			translationKey = source.translationKey;
			return this;
		}

		public int getVisibleReplyCount(PostItem postItem) {
			Collection<PostNumber> referencesFrom = postItem.getReferencesFrom();
			boolean removeByDefault = Preferences.isRemoveHiddenPosts();
			if (!removeByDefault && AutohideStorage.getInstance().getStrongestMode(false) != HideMode.REMOVE) {
				return referencesFrom.size();
			}
			if (postsProvider == null) {
				return removeByDefault ? 0 : referencesFrom.size();
			}
			int replyCount = 0;
			for (PostNumber postNumber : referencesFrom) {
				PostItem replyPostItem = postsProvider.findPostItem(postNumber);
				if (replyPostItem == null ? !removeByDefault
						: !postStateProvider.isRemovedResolve(replyPostItem, removeByDefault)) {
					replyCount++;
				}
			}
			return replyCount;
		}
	}

	public interface ThumbnailClickListener extends View.OnClickListener {
		void update(int index, boolean mayShowDialog, GalleryOverlay.NavigatePostMode navigatePostMode);
	}

	public interface ThumbnailLongClickListener extends View.OnLongClickListener {
		void update(AttachmentItem attachmentItem);
	}

	public interface Holder {
		PostItem getPostItem();
		ConfigurationSet getConfigurationSet();

		default GalleryItem.Set getGallerySet() {
			ConfigurationSet configurationSet = getConfigurationSet();
			return configurationSet.stackInstance.visibleGallery(configurationSet.galleryProvider.getGallerySet(getPostItem()));
		}
	}

	public static class UiManagerViewModel extends ViewModel {
		private WeakReference<UiManager> uiManager;
	}

	public static UiManager extract(InstanceDialog.Provider provider) {
		FragmentActivity activity = provider.getActivity();
		UiManagerViewModel viewModel = new ViewModelProvider(activity).get(UiManagerViewModel.class);
		UiManager uiManager = viewModel.uiManager != null ? viewModel.uiManager.get() : null;
		return uiManager != null && uiManager.context == activity ? uiManager : null;
	}

	public void attach(FragmentActivity activity) {
		UiManagerViewModel viewModel = new ViewModelProvider(activity).get(UiManagerViewModel.class);
		viewModel.uiManager = new WeakReference<>(this);
	}
}

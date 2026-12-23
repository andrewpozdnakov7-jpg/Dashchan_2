package com.mishiranu.dashchan.ui.navigator.manager;

import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import android.animation.ObjectAnimator;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.net.Uri;
import android.text.InputFilter;
import android.text.InputType;
import android.util.Pair;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanLocator;
import chan.content.ChanManager;
import chan.content.ChanPerformer;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.DataRetention;
import com.mishiranu.dashchan.chan.onechan.OnechanChanConfiguration;
import com.mishiranu.dashchan.content.ImageLoader;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.async.LocalArchiveViewModel;
import com.mishiranu.dashchan.content.async.ReadSinglePostTask;
import com.mishiranu.dashchan.content.async.ReadThreadPreviewTask;
import com.mishiranu.dashchan.content.async.SendLocalArchiveTask;
import com.mishiranu.dashchan.content.async.SendMultifunctionalTask;
import com.mishiranu.dashchan.content.async.TaskViewModel;
import com.mishiranu.dashchan.content.model.AttachmentItem;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.service.AudioPlayerService;
import com.mishiranu.dashchan.content.storage.FavoritesStorage;
import com.mishiranu.dashchan.content.translation.TranslationController;
import com.mishiranu.dashchan.ui.InstanceDialog;
import com.mishiranu.dashchan.ui.ReplySwipeController;
import com.mishiranu.dashchan.ui.ReplySwipeOverlap;
import com.mishiranu.dashchan.ui.gallery.GalleryOverlay;
import com.mishiranu.dashchan.ui.gallery.AttachmentGridDialog;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.ui.posting.Replyable;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.ListViewUtils;
import com.mishiranu.dashchan.util.NavigationUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.util.WeakObservable;
import com.mishiranu.dashchan.widget.AttachmentView;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.CommentTextView;
import com.mishiranu.dashchan.widget.DialogStack;
import com.mishiranu.dashchan.widget.DividerItemDecoration;
import com.mishiranu.dashchan.widget.InsetsLayout;
import com.mishiranu.dashchan.widget.ListPosition;
import com.mishiranu.dashchan.widget.PaddedRecyclerView;
import com.mishiranu.dashchan.widget.PostsLayoutManager;
import com.mishiranu.dashchan.widget.ProgressDialog;
import com.mishiranu.dashchan.widget.SafePasteEditText;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.ViewFactory;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

public class DialogUnit {
	private final UiManager uiManager;

	public static class StackInstance {
		private static class AttachmentDialog {
			public final String chanName;
			public final List<AttachmentItem> attachmentItems;
			public final GalleryOverlay.NavigatePostMode navigatePostMode;
			public final GalleryItem.Set gallerySet;

			private AttachmentDialog(String chanName, List<AttachmentItem> attachmentItems,
					GalleryOverlay.NavigatePostMode navigatePostMode, GalleryItem.Set gallerySet) {
				this.chanName = chanName;
				this.attachmentItems = attachmentItems;
				this.navigatePostMode = navigatePostMode;
				this.gallerySet = gallerySet;
			}
		}

		public static class State {
			private final List<DialogProvider.Factory<?>> factories;
			private final AttachmentDialog attachmentDialog;
			private final PostNumber postContextMenu;
			private final Set<AttachmentItem.HiddenImageKey> revealedImages;

			public State(List<DialogProvider.Factory<?>> factories, AttachmentDialog attachmentDialog,
					PostNumber postContextMenu, Set<AttachmentItem.HiddenImageKey> revealedImages) {
				this.factories = factories;
				this.attachmentDialog = attachmentDialog;
				this.postContextMenu = postContextMenu;
				this.revealedImages = revealedImages;
			}

			public void dropState() {
				for (DialogProvider.Factory<?> factory : factories) {
					factory.release();
				}
			}
		}

		private final DialogStack<DialogFactory> dialogStack;
		private Pair<AttachmentDialog, Dialog> attachmentDialog;
		private Runnable retryAttachmentGridPreviews;
		private Pair<PostNumber, Dialog> postContextMenu;
		private final Set<AttachmentItem.HiddenImageKey> revealedImages = new HashSet<>();

		private StackInstance(DialogStack<DialogFactory> dialogStack) {
			this.dialogStack = dialogStack;
		}

		public State collectState() {
			return collectState(false);
		}

		public State collectState(boolean keepRevealedImages) {
			ArrayList<DialogProvider.Factory<?>> factories = new ArrayList<>();
			for (Pair<DialogFactory, View> pair : dialogStack) {
				if (pair.second != null) {
					pair.first.delegate.saveState(pair.second);
				}
				factories.add(pair.first.delegate.factory);
				pair.first.delegate.factory.use();
			}
			return new State(factories, attachmentDialog != null ? attachmentDialog.first : null,
					postContextMenu != null ? postContextMenu.first : null,
					keepRevealedImages ? new HashSet<>(revealedImages) : Collections.emptySet());
		}

		public GalleryItem.Set visibleGallery(GalleryItem.Set gallery) {
			return gallery.withRevealedImages(Preferences.isSfwMode() ? Collections.emptySet() : revealedImages);
		}

		boolean isImageConcealed(AttachmentItem item) {
			AttachmentItem.HiddenImageKey key = item.getHiddenImageKey();
			return key != null && (Preferences.isSfwMode() || !revealedImages.contains(key));
		}

		void bindAttachment(AttachmentItem item, AttachmentView view, Chan chan, boolean group, boolean force,
				boolean cacheOnly) {
			if (isImageConcealed(item)) {
				ImageLoader.getInstance().cancel(view);
				view.resetImage(null, group ? AttachmentView.Overlay.MULTIPLE : AttachmentView.Overlay.NONE);
				view.setMediaResource(null);
			} else {
				item.configureAndLoad(view, chan, group, force, cacheOnly);
			}
			if (item.getHiddenImageKey() != null) {
				view.setSfwMode(Preferences.isSfwMode());
				view.setHiddenImagePreview(item.getDialogTitle(chan), group);
			}
		}

		boolean consumeImageTap(AttachmentItem item, AttachmentView view, Chan chan, boolean cacheOnly) {
			AttachmentItem.HiddenImageKey key = item.getHiddenImageKey();
			if (key == null) return false;
			if (Preferences.isSfwMode()) return true;
			boolean newlyRevealed = revealedImages.add(key);
			if (newlyRevealed || !view.hasImage()) {
				if (newlyRevealed || !ImageLoader.getInstance().hasRunningTask(view)) {
					bindAttachment(item, view, chan, false, false, cacheOnly);
				}
				return true;
			}
			return false;
		}
	}

	DialogUnit(UiManager uiManager) {
		this.uiManager = uiManager;
	}

	public StackInstance createStackInstance() {
		return new StackInstance(new DialogStack<>(uiManager.getContext()));
	}

	private static class DialogFactory implements DialogStack.ViewFactory<DialogFactory> {
		public final TypedDialogFactory<?> delegate;

		public DialogFactory(DialogProvider.Factory<?> factory,
				UiManager uiManager, UiManager.ConfigurationSet configurationSet) {
			delegate = new TypedDialogFactory<>(factory, uiManager, configurationSet);
		}

		@Override
		public View createView(DialogStack<DialogFactory> dialogStack) {
			return delegate.createView(dialogStack);
		}

		@Override
		public void destroyView(View view, boolean remove) {
			delegate.destroyView(view, remove);
		}

		@Override public boolean onBackPressed() { return delegate.provider.onBackPressed(); }
		@Override public boolean canHandleBack() { return delegate.provider.canHandleBack(); }
		@Override public long backActionRevision() { return delegate.provider.backActionRevision(); }
		@Override public com.mishiranu.dashchan.widget.HistoryBackPreview startBackPreview(boolean fromLeft) {
			return delegate.provider.startBackPreview(fromLeft);
		}
		@Override public void clearBackPreviews() { delegate.provider.clearBackPreviews(); }

		@Override
		public boolean isScrolledToTop(View view) {
			return delegate.isScrolledToTop(view);
		}

		@Override
		public boolean isScrolledToBottom(View view) {
			return delegate.isScrolledToBottom(view);
		}
	}

	private static class TypedDialogFactory<T> {
		private final DialogProvider<T> provider;
		private final DialogProvider.Factory<T> factory;

		public TypedDialogFactory(DialogProvider.Factory<T> factory,
				UiManager uiManager, UiManager.ConfigurationSet configurationSet) {
			factory.use();
			this.provider = factory.create(uiManager, configurationSet);
			this.factory = factory;
		}

		public View createView(DialogStack<DialogFactory> dialogStack) {
			Context context = provider.uiManager.getContext();
			float density = ResourceUtils.obtainDensity(context);
			FrameLayout content = new FrameLayout(context);
			content.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT));
			PaddedRecyclerView recyclerView = new PaddedRecyclerView(context);
			content.addView(recyclerView, FrameLayout.LayoutParams.MATCH_PARENT,
					FrameLayout.LayoutParams.WRAP_CONTENT);
			View controls = provider.createControls(recyclerView);
			if (controls != null) {
				content.removeView(recyclerView);
				LinearLayout column = new LinearLayout(context);
				column.setOrientation(LinearLayout.VERTICAL);
				column.addView(controls, new LinearLayout.LayoutParams(-1, -2));
				column.addView(recyclerView, new LinearLayout.LayoutParams(-1, -2));
				content.addView(column, new FrameLayout.LayoutParams(-1, -2));
			}
			recyclerView.setMotionEventSplittingEnabled(false);
			recyclerView.setVerticalScrollBarEnabled(true);
			recyclerView.setClipToPadding(false);
			View progress = ViewFactory.createProgressLayout(content, true, true);
			progress.setPadding(0, (int) (60f * density), 0, (int) (60f * density));
			int dividerPadding = (int) (12f * density);
			recyclerView.setLayoutManager(new PostsLayoutManager(recyclerView.getContext()));
			provider.uiManager.view().bindThreadsPostRecyclerView(recyclerView);
			DialogPostsAdapter<T> adapter = new DialogPostsAdapter<>(provider.uiManager, provider, recyclerView);
			recyclerView.setAdapter(adapter);
			recyclerView.addItemDecoration(new DividerItemDecoration(recyclerView.getContext(),
					(c, position) -> c.need(true).horizontal(dividerPadding, dividerPadding)));
			DialogHolder<T> holder = new DialogHolder<>(adapter, provider, recyclerView, progress);
			if (provider instanceof RepliesDialogProvider || provider instanceof SingleDialogProvider) {
				holder.enableReplySwipe(dialogStack, content);
			}
			provider.uiManager.observable().register(holder);
			content.setTag(holder);
			if (factory.listPosition != null) {
				factory.listPosition.apply(recyclerView);
				factory.listPosition = null;
			}
			provider.setStateListener((state) -> {
				switch (state) {
					case LIST: {
						holder.setShowLoading(false);
						holder.requestUpdate();
						return true;
					}
					case LOADING: {
						holder.setShowLoading(true);
						return true;
					}
					case ERROR: {
						if (!holder.cancelled) {
							dialogStack.pop();
							return true;
						}
						return false;
					}
				}
				return false;
			});
			provider.onViewBound(content);
			return content;
		}

		public void destroyView(View view, boolean remove) {
			saveState(view);
			if (remove) {
				factory.release();
			}
			DialogHolder<?> holder = (DialogHolder<?>) view.getTag();
			provider.uiManager.observable().unregister(holder);
			holder.cancel();
		}

		public void saveState(View view) {
			DialogHolder<?> holder = (DialogHolder<?>) view.getTag();
			ListPosition listPosition = ListPosition.obtain(holder.recyclerView, null);
			if (listPosition != null) {
				factory.listPosition = listPosition;
			}
		}

		public boolean isScrolledToTop(View view) {
			DialogHolder<?> holder = (DialogHolder<?>) view.getTag();
			if (holder.recyclerView.getVisibility() == View.VISIBLE) {
				// Post heights vary widely; scrollbar estimates are not reliable gesture boundaries.
				return holder.recyclerView.isScrolledToTop();
			}
			return true;
		}

		public boolean isScrolledToBottom(View view) {
			DialogHolder<?> holder = (DialogHolder<?>) view.getTag();
			if (holder.recyclerView.getVisibility() == View.VISIBLE) {
				return holder.recyclerView.isScrolledToBottom();
			}
			return true;
		}
	}

	private static class DialogHolder<T> implements UiManager.Observer {
		public final DialogPostsAdapter<T> adapter;
		public final DialogProvider<T> dialogProvider;

		public final PaddedRecyclerView recyclerView;
		public final View progress;
		private ReplySwipeController replySwipe;

		public DialogHolder(DialogPostsAdapter<T> adapter, DialogProvider<T> dialogProvider,
				PaddedRecyclerView recyclerView, View progress) {
			this.adapter = adapter;
			this.dialogProvider = dialogProvider;
			this.recyclerView = recyclerView;
			this.progress = progress;
		}

		public void enableReplySwipe(DialogStack<DialogFactory> dialogStack, View content) {
			Replyable replyable = dialogProvider.configurationSet.replyable;
			if (replyable == null) return;
			replySwipe = new ReplySwipeController(recyclerView, adapter, new ReplySwipeController.Host() {
				@Override public PostNumber post(RecyclerView.ViewHolder holder) {
					int position = holder.getBindingAdapterPosition();
					if (position == RecyclerView.NO_POSITION || position >= adapter.getItemCount()
							|| !(holder instanceof CommentTextView.RecyclerKeeper.Holder)) return null;
					CommentTextView comment = ((CommentTextView.RecyclerKeeper.Holder) holder).getCommentTextView();
					return !comment.isSelectionMode() ? adapter.getItem(position).getPostNumber() : null;
				}

				@Override public boolean canReply() {
					return !cancelled && Preferences.isSwipeReplyInRepliesEnabled()
							&& dialogStack.canInteractWith(content) && replyable.onRequestReply(false);
				}

				// The dialog has its own window. Finish the row animation before opening the composer.
				@Override public boolean supportsOverlap() { return false; }

				@Override public void reply(PostNumber post, ReplySwipeOverlap.Request request) {
					if (request.getAsBoolean()) {
						replyable.onRequestReply(true, new Replyable.ReplyData(post, null));
					}
				}
			});
			replySwipe.resume();
		}

		public boolean cancelled = false;

		private Runnable postNotifyDataSetChanged;

		@Override
		public void onPostItemMessage(PostItem postItem, UiManager.Message message) {
			dialogProvider.onPostItemMessage(postItem, message);
			switch (message) {
				case POST_INVALIDATE_ALL_VIEWS: {
					boolean notify = adapter.postItems.contains(postItem);
					if (!notify) {
						for (PostItem dialogPostItem : dialogProvider) {
							if (dialogPostItem.getPostNumber().equals(postItem.getPostNumber())) {
								notify = true;
								break;
							}
						}
					}
					if (!notify) {
						// Must notify adapter to update links to shown/hidden posts
						for (PostNumber referenceFrom : postItem.getReferencesFrom()) {
							if (adapter.postNumbers.contains(referenceFrom)) {
								notify = true;
								break;
							}
						}
					}
					if (notify) {
						if (postNotifyDataSetChanged == null) {
							postNotifyDataSetChanged = adapter::notifyDataSetChanged;
						}
						recyclerView.removeCallbacks(postNotifyDataSetChanged);
						recyclerView.post(postNotifyDataSetChanged);
					}
					break;
				}
				case INVALIDATE_COMMENT_VIEW: {
					int position = adapter.postItems.indexOf(postItem);
					if (position >= 0) {
						adapter.invalidateComment(position);
					}
					break;
				}
			}
		}

		@Override
		public void onReloadAttachmentItem(AttachmentItem attachmentItem) {
			dialogProvider.onReloadAttachmentItem(attachmentItem);
			adapter.reloadAttachment(attachmentItem);
		}

		public void requestUpdate() {
			if (cancelled) {
				return;
			}
			dialogProvider.onRequestUpdate();
			adapter.notifyDataSetChanged();
		}

		public void cancel() {
			if (cancelled) {
				return;
			}
			if (replySwipe != null) replySwipe.close();
			dialogProvider.onCancel();
			cancelled = true;
		}

		public void notifyDataSetChanged() {
			if (cancelled) {
				return;
			}
			adapter.notifyDataSetChanged();
		}

		public void setShowLoading(boolean loading) {
			if (cancelled) {
				return;
			}
			if (loading) {
				progress.setVisibility(View.VISIBLE);
				recyclerView.setVisibility(View.GONE);
			} else {
				recyclerView.setVisibility(View.VISIBLE);
				if (progress.getVisibility() == View.VISIBLE) {
					ObjectAnimator alphaAnimator = ObjectAnimator.ofFloat(progress, View.ALPHA, 1f, 0f);
					alphaAnimator.setDuration(200);
					alphaAnimator.addListener(new AnimationUtils.VisibilityListener(progress, View.GONE));
					alphaAnimator.start();
					recyclerView.setAlpha(0f);
					recyclerView.animate().alpha(1f).setStartDelay(200).setDuration(200).start();
				}
			}
		}
	}

	enum State {LIST, LOADING, ERROR}

	private interface StateListener {
		boolean onStateChanged(State state);
	}

	static abstract class DialogProvider<T> implements UiManager.Observer, Iterable<PostItem>,
			ListViewUtils.ClickCallback<PostItem, RecyclerView.ViewHolder> {
		public interface ConfigurationSetProvider<T> {
			UiManager.ConfigurationSet create(T dialogProvider);
		}

		public static abstract class Factory<T> {
			public ListPosition listPosition;
			public int useCount;

			public abstract DialogProvider<T> create(UiManager uiManager, UiManager.ConfigurationSet configurationSet);
			public void destroy() {}

			public final void use() {
				useCount++;
			}

			public final void release() {
				useCount--;
				if (useCount == 0) {
					destroy();
				}
			}
		}

		public final UiManager uiManager;
		public final UiManager.ConfigurationSet configurationSet;

		public DialogProvider(UiManager uiManager, ConfigurationSetProvider<T> configurationSetProvider) {
			T self = getThis();
			if (this != self) {
				throw new IllegalStateException();
			}
			this.uiManager = uiManager;
			this.configurationSet = configurationSetProvider.create(self);
		}

		protected abstract T getThis();

		public void onRequestUpdateDemandSet(UiManager.DemandSet demandSet, int index) {}
		public View createControls(RecyclerView recyclerView) { return null; }
		public CharSequence placeholder(PostItem postItem) { return null; }
		public void onPlaceholderClick(PostItem postItem) {}
		public boolean onBackPressed() { return false; }
		public boolean canHandleBack() { return false; }
		public long backActionRevision() { return 0; }
		public com.mishiranu.dashchan.widget.HistoryBackPreview startBackPreview(boolean fromLeft) { return null; }
		public void onViewBound(View content) {}
		public void clearBackPreviews() {}

		public void onRequestUpdate() {}

		public void onCancel() {}

		protected StateListener stateListener;

		private State queuedState = null;
		private Runnable queuedChangeCallback = null;

		public final void setStateListener(StateListener listener) {
			stateListener = listener;
			if (queuedState != null) {
				invokeStateChanged(queuedState, queuedChangeCallback);
				queuedState = null;
				queuedChangeCallback = null;
			}
		}

		protected final void switchState(State state, Runnable changeCallback) {
			if (stateListener != null) {
				invokeStateChanged(state, changeCallback);
			} else {
				queuedState = state;
				queuedChangeCallback = changeCallback;
			}
		}

		private void invokeStateChanged(State state, Runnable changeCallback) {
			boolean success = stateListener.onStateChanged(state);
			if (success && changeCallback != null) {
				changeCallback.run();
			}
		}

		@Override
		public boolean onItemClick(RecyclerView.ViewHolder holder, int position, PostItem postItem, boolean longClick) {
			if (longClick) {
				uiManager.interaction().handlePostContextMenu(configurationSet, postItem);
			} else {
				uiManager.interaction().handlePostClick(holder.itemView,
						configurationSet.postStateProvider, postItem, this);
			}
			return true;
		}
	}

	private static class SingleDialogProvider extends DialogProvider<SingleDialogProvider> {
		public static class Factory extends DialogProvider.Factory<SingleDialogProvider> {
			private final PostItem postItem;

			private Factory(PostItem postItem) {
				this.postItem = postItem;
			}

			@Override
			public SingleDialogProvider create(UiManager uiManager, UiManager.ConfigurationSet configurationSet) {
				return new SingleDialogProvider(uiManager, dialogProvider -> configurationSet
						.copy(dialogProvider, false, true, null), postItem);
			}
		}

		private final PostItem postItem;

		private SingleDialogProvider(UiManager uiManager,
				ConfigurationSetProvider<SingleDialogProvider> configurationSetProvider, PostItem postItem) {
			super(uiManager, configurationSetProvider);
			this.postItem = postItem;
		}

		@Override
		protected SingleDialogProvider getThis() {
			return this;
		}

		@NonNull
		@Override
		public Iterator<PostItem> iterator() {
			return Collections.singletonList(postItem).iterator();
		}
	}

	private static class ThreadDialogProvider extends DialogProvider<ThreadDialogProvider>
			implements CommentTextView.LinkListener, UiManager.PostsProvider {
		public static class Factory extends DialogProvider.Factory<ThreadDialogProvider>
				implements ReadThreadPreviewTask.Callback {
			private final WeakObservable<Runnable> observable = new WeakObservable<>();
			public final PostItem postItem;
			private ReadThreadPreviewTask.Result previewResult;
			private ErrorItem errorItem;
			private ReadThreadPreviewTask readTask;

			public Factory(PostItem postItem) {
				this.postItem = postItem;
			}

			@Override
			public ThreadDialogProvider create(UiManager uiManager, UiManager.ConfigurationSet configurationSet) {
				String sourceName = postItem.getChanName();
				UiManager.ConfigurationSet source = sourceName != null ? configurationSet.forChan(sourceName) : configurationSet;
				String chanName = source.chanName;
				Chan chan = Chan.get(chanName);
				boolean includeOriginalPost = Chan.get(chanName).configuration instanceof OnechanChanConfiguration;
				if (previewResult == null && errorItem == null && readTask == null && (includeOriginalPost
						|| (postItem.getThreadPostsCount() > 1 && postItem.getThreadPosts(chan).isEmpty()))) {
					readTask = new ReadThreadPreviewTask(this, chan,
							postItem.getBoardName(), postItem.getThreadNumber(), includeOriginalPost);
					readTask.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
				}
				Replyable replyable = (click, data) -> {
					ChanConfiguration.Board board = chan.configuration.safe().obtainBoard(postItem.getBoardName());
					if (click && board.allowPosting) {
						uiManager.navigator().navigatePosting(chanName,
								postItem.getBoardName(), postItem.getThreadNumber(), data);
					}
					return board.allowPosting;
				};
				GalleryItem.Set gallerySet = new GalleryItem.Set(false);
				return new ThreadDialogProvider(uiManager, dialogProvider -> new UiManager
						.ConfigurationSet(source.chanName, replyable, dialogProvider,
						UiManager.PostStateProvider.DEFAULT, gallerySet, source.fragmentManager,
						source.stackInstance, dialogProvider, dialogProvider,
						false, true, false, false, false, null).copyDisplayStateFrom(source),
						this, postItem, gallerySet);
			}

			private void notifyObservers() {
				ArrayList<Runnable> observers = null;
				for (Runnable runnable : observable) {
					if (observers == null) observers = new ArrayList<>(1);
					observers.add(runnable);
				}
				if (observers != null) {
					for (Runnable runnable : observers) runnable.run();
				}
			}

			@Override
			public void onReadThreadPreviewSuccess(ReadThreadPreviewTask.Result result) {
				readTask = null;
				previewResult = result;
				notifyObservers();
			}

			@Override
			public void onReadThreadPreviewFail(ErrorItem errorItem) {
				readTask = null;
				this.errorItem = errorItem;
				notifyObservers();
			}

			@Override
			public void destroy() {
				if (readTask != null) {
					readTask.cancel();
					readTask = null;
				}
			}
		}

		private final ArrayList<PostItem> postItems = new ArrayList<>();
		private final Factory factory;
		private final GalleryItem.Set gallerySet;

		private ThreadDialogProvider(UiManager uiManager,
				ConfigurationSetProvider<ThreadDialogProvider> configurationSetProvider,
				Factory factory, PostItem postItem, GalleryItem.Set gallerySet) {
			super(uiManager, configurationSetProvider);
			this.factory = factory;
			this.gallerySet = gallerySet;
			if (!postItem.isThreadItem()) {
				throw new RuntimeException("Not thread item");
			}
			updatePostItems();
			if (factory.readTask != null) {
				switchState(State.LOADING, null);
				factory.observable.register(takeResult);
			} else if (factory.errorItem != null) {
				ConcurrentUtils.HANDLER.post(updateErrorItem);
			}
		}

		private void updatePostItems() {
			ReadThreadPreviewTask.Result preview = factory.previewResult;
			PostItem postItem = preview != null && preview.originalPost() != null
					? preview.originalPost() : factory.postItem;
			postItems.clear();
			postItem.setOrdinalIndex(0);
			postItem.clearReferencesFrom();
			postItems.add(postItem);
			List<PostItem> childPostItems = preview != null ? preview.replies()
					: factory.postItem.getThreadPosts(Chan.get(configurationSet.chanName));
			if (!childPostItems.isEmpty()) {
				for (int i = 0; i < childPostItems.size(); i++) {
					PostItem childPostItem = childPostItems.get(i);
					postItems.add(childPostItem);
					for (PostNumber postNumber : childPostItem.getReferencesTo()) {
						for (int j = 0; j < i + 1; j++) {
							PostItem foundPostItem = postItems.get(j);
							if (postNumber.equals(foundPostItem.getPostNumber())) {
								foundPostItem.addReferenceFrom(childPostItem.getPostNumber());
							}
						}
					}
				}
			}
			gallerySet.clear();
			gallerySet.setThreadTitle(postItem.getSubjectOrComment());
			for (PostItem childPostItem : postItems) {
				gallerySet.put(childPostItem.getPostNumber(), childPostItem.getAttachmentItems());
			}
		}

		private void updateErrorItem() {
			ErrorItem errorItem = factory.errorItem;
			switchState(State.ERROR, () -> ClickableToast.show(errorItem.toString(), null,
					new ClickableToast.Button(R.string.open_thread, false, () -> uiManager.navigator()
							.navigatePosts(configurationSet.chanName, factory.postItem.getBoardName(),
									factory.postItem.getThreadNumber(), null, null))));
		}

		private void takeResult() {
			factory.observable.unregister(takeResult);
			if (factory.previewResult != null) {
				updatePostItems();
				switchState(State.LIST, null);
			} else {
				updateErrorItem();
			}
		}

		private final Runnable updateErrorItem = this::updateErrorItem;
		private final Runnable takeResult = this::takeResult;

		@Override
		public void onCancel() {
			ConcurrentUtils.HANDLER.removeCallbacks(updateErrorItem);
			factory.observable.unregister(takeResult);
		}

		@Override
		protected ThreadDialogProvider getThis() {
			return this;
		}

		@Override
		public PostItem findPostItem(PostNumber postNumber) {
			for (PostItem postItem : postItems) {
				if (postNumber.equals(postItem.getPostNumber())) {
					return postItem;
				}
			}
			return null;
		}

		@NonNull
		@Override
		public Iterator<PostItem> iterator() {
			return postItems.iterator();
		}

		@Override
		public void onRequestUpdateDemandSet(UiManager.DemandSet demandSet, int index) {
			demandSet.showOpenThreadButton = index == 0;
		}

		@Override
		public void onLinkClick(CommentTextView view, Uri uri, Extra extra, boolean confirmed) {
			PostItem originalPostItem = postItems.get(0);
			String boardName = originalPostItem.getBoardName();
			String threadNumber = originalPostItem.getThreadNumber();
			Chan chan = Chan.get(configurationSet.chanName);
			if (extra.chanName != null && chan.locator.safe(false).isThreadUri(uri)
					&& (extra.inBoardLink || CommonUtils.equals(boardName, chan.locator.safe(false).getBoardName(uri)))
					&& CommonUtils.equals(threadNumber, chan.locator.safe(false).getThreadNumber(uri))) {
				PostNumber postNumber = chan.locator.safe(false).getPostNumber(uri);
				if (postNumber != null) {
					for (PostItem postItem : postItems) {
						if (postNumber.equals(postItem.getPostNumber())) {
							uiManager.dialog().displaySingle(configurationSet, postItem);
							return;
						}
					}
				} else {
					uiManager.dialog().displaySingle(configurationSet, originalPostItem);
					return;
				}
			}
			uiManager.interaction().handleLinkClick(configurationSet, uri, extra, confirmed);
		}

		@Override
		public void onLinkLongClick(CommentTextView view, Uri uri, Extra extra) {
			uiManager.interaction().handleLinkLongClick(configurationSet, uri);
		}
	}

	private static class RepliesDialogProvider extends DialogProvider<RepliesDialogProvider> {
		public static class Factory extends DialogProvider.Factory<RepliesDialogProvider> {
			private final PostItem postItem;

			public Factory(PostItem postItem) {
				this.postItem = postItem;
			}

			@Override
			public RepliesDialogProvider create(UiManager uiManager, UiManager.ConfigurationSet configurationSet) {
				return new RepliesDialogProvider(uiManager, dialogProvider -> configurationSet
						.copy(dialogProvider, false, true, postItem.getPostNumber()), postItem);
			}
		}

		private final PostItem postItem;
		private final ArrayList<PostItem> postItems = new ArrayList<>();

		private RepliesDialogProvider(UiManager uiManager,
				ConfigurationSetProvider<RepliesDialogProvider> configurationSetProvider, PostItem postItem) {
			super(uiManager, configurationSetProvider);
			this.postItem = postItem;
			onRequestUpdate();
		}

		@Override
		protected RepliesDialogProvider getThis() {
			return this;
		}

		@NonNull
		@Override
		public Iterator<PostItem> iterator() {
			return postItems.iterator();
		}

		@Override
		public void onRequestUpdate() {
			super.onRequestUpdate();
			postItems.clear();
			Set<PostNumber> referencesFrom = postItem.getReferencesFrom();
			if (!referencesFrom.isEmpty()) {
				boolean removeHiddenPosts = Preferences.isRemoveHiddenPosts();
				for (PostItem replyPostItem : configurationSet.postsProvider) {
					if (referencesFrom.contains(replyPostItem.getPostNumber()) &&
							!configurationSet.postStateProvider.isRemovedResolve(replyPostItem, removeHiddenPosts)) {
						postItems.add(replyPostItem);
					}
				}
			}
		}

		@Override
		public void onPostItemMessage(PostItem postItem, UiManager.Message message) {
			if (message == UiManager.Message.POST_INVALIDATE_ALL_VIEWS &&
					this.postItem.getReferencesFrom().contains(postItem.getPostNumber())) {
				onRequestUpdate();
			}
		}
	}

	private static class ListDialogProvider extends DialogProvider<ListDialogProvider> {
		public static class Factory extends DialogProvider.Factory<ListDialogProvider> {
			private final HashSet<PostNumber> postNumbers;

			public Factory(Collection<PostNumber> postNumbers) {
				this.postNumbers = new HashSet<>(postNumbers);
			}

			@Override
			public ListDialogProvider create(UiManager uiManager, UiManager.ConfigurationSet configurationSet) {
				return new ListDialogProvider(uiManager, dialogProvider -> configurationSet
						.copy(dialogProvider, false, true, null), postNumbers);
			}
		}

		private final HashSet<PostNumber> postNumbers;
		private final ArrayList<PostItem> postItems = new ArrayList<>();

		private ListDialogProvider(UiManager uiManager,
				ConfigurationSetProvider<ListDialogProvider> configurationSetProvider,
				HashSet<PostNumber> postNumbers) {
			super(uiManager, configurationSetProvider);
			this.postNumbers = postNumbers;
			onRequestUpdate();
		}

		@Override
		protected ListDialogProvider getThis() {
			return this;
		}

		@NonNull
		@Override
		public Iterator<PostItem> iterator() {
			return postItems.iterator();
		}

		@Override
		public void onRequestUpdate() {
			super.onRequestUpdate();
			postItems.clear();
			for (PostItem postItem : configurationSet.postsProvider) {
				if (postNumbers.contains(postItem.getPostNumber())) {
					postItems.add(postItem);
				}
			}
		}
	}

	private static class AsyncDialogProvider extends DialogProvider<AsyncDialogProvider>
			implements UiManager.PostsProvider {
		public static class Factory extends DialogProvider.Factory<AsyncDialogProvider>
				implements ReadSinglePostTask.Callback {
			private final WeakObservable<Runnable> observable = new WeakObservable<>();

			private final String chanName;
			private final String boardName;
			private final String threadNumber;
			private final PostNumber postNumber;

			private PostItem postItem;
			private ErrorItem errorItem;
			private ReadSinglePostTask readTask;

			public Factory(String chanName, String boardName, String threadNumber, PostNumber postNumber) {
				this.chanName = chanName;
				this.boardName = boardName;
				this.threadNumber = threadNumber;
				this.postNumber = postNumber;
			}

			@Override
			public AsyncDialogProvider create(UiManager uiManager, UiManager.ConfigurationSet configurationSet) {
				GalleryItem.Set gallerySet = new GalleryItem.Set(false);
				if (postItem == null && errorItem == null && readTask == null) {
					readTask = new ReadSinglePostTask(this, Chan.get(chanName), boardName, threadNumber, postNumber);
					readTask.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
				}
				return new AsyncDialogProvider(uiManager, dialogProvider -> new UiManager
						.ConfigurationSet(configurationSet.chanName, null, dialogProvider,
						UiManager.PostStateProvider.DEFAULT, gallerySet, configurationSet.fragmentManager,
						configurationSet.stackInstance, null, dialogProvider,
						false, true, false, false, false, null).copyDisplayStateFrom(configurationSet), this,
						chanName, boardName, threadNumber, postNumber, gallerySet);
			}

			private void notifyObservers() {
				// Error will cause observer to unregister
				ArrayList<Runnable> observers = null;
				for (Runnable runnable : observable) {
					if (observers == null) {
						observers = new ArrayList<>(1);
					}
					observers.add(runnable);
				}
				if (observers != null) {
					for (Runnable runnable : observers) {
						runnable.run();
					}
				}
			}

			@Override
			public void onReadSinglePostSuccess(PostItem postItem) {
				readTask = null;
				this.postItem = postItem;
				notifyObservers();
			}

			@Override
			public void onReadSinglePostFail(ErrorItem errorItem) {
				readTask = null;
				this.errorItem = errorItem;
				notifyObservers();
			}

			@Override
			public void destroy() {
				if (readTask != null) {
					readTask.cancel();
					readTask = null;
				}
			}
		}

		private final Factory factory;
		private final String chanName;
		private final String boardName;
		private final String threadNumber;
		private final PostNumber postNumber;
		private final GalleryItem.Set gallerySet;

		private AsyncDialogProvider(UiManager uiManager,
				ConfigurationSetProvider<AsyncDialogProvider> configurationSetProvider, Factory factory,
				String chanName, String boardName, String threadNumber, PostNumber postNumber,
				GalleryItem.Set gallerySet) {
			super(uiManager, configurationSetProvider);
			this.factory = factory;
			this.chanName = chanName;
			this.boardName = boardName;
			this.threadNumber = threadNumber;
			this.postNumber = postNumber;
			this.gallerySet = gallerySet;
			if (factory.postItem != null) {
				updatePostItem();
			} else if (factory.errorItem != null) {
				ConcurrentUtils.HANDLER.post(updateErrorItem);
			} else {
				switchState(State.LOADING, null);
				factory.observable.register(takeResult);
			}
		}

		@Override
		protected AsyncDialogProvider getThis() {
			return this;
		}

		@Override
		public PostItem findPostItem(PostNumber postNumber) {
			return factory.postItem != null && factory.postItem.getPostNumber().equals(postNumber)
					? factory.postItem : null;
		}

		@NonNull
		@Override
		public Iterator<PostItem> iterator() {
			List<PostItem> list;
			if (factory.postItem != null) {
				list = Collections.singletonList(factory.postItem);
			} else {
				list = Collections.emptyList();
			}
			return list.iterator();
		}

		@Override
		public void onRequestUpdateDemandSet(UiManager.DemandSet demandSet, int index) {
			demandSet.showOpenThreadButton = true;
		}

		@Override
		public void onCancel() {
			ConcurrentUtils.HANDLER.removeCallbacks(updateErrorItem);
			factory.observable.unregister(takeResult);
		}

		private void updatePostItem() {
			PostItem postItem = factory.postItem;
			List<AttachmentItem> attachmentItems = postItem.getAttachmentItems();
			if (attachmentItems != null) {
				if (postItem.isOriginalPost()) {
					gallerySet.setThreadTitle(postItem.getSubjectOrComment());
				}
				gallerySet.put(postItem.getPostNumber(), attachmentItems);
			}
		}

		private void updateErrorItem() {
			ErrorItem errorItem = factory.errorItem;
			switchState(State.ERROR, () -> ClickableToast.show(errorItem.toString(), null,
					new ClickableToast.Button(R.string.open_thread, false, () -> uiManager.navigator()
							.navigatePosts(chanName, boardName, threadNumber, postNumber, null))));
		}

		private void takeResult() {
			if (factory.postItem != null) {
				updatePostItem();
				switchState(State.LIST, null);
			} else {
				updateErrorItem();
			}
		}

		private final Runnable updateErrorItem = this::updateErrorItem;
		private final Runnable takeResult = this::takeResult;
	}

	public void notifyDataSetChangedToAll(StackInstance stackInstance) {
		for (View view : stackInstance.dialogStack.getVisibleViews()) {
			DialogHolder<?> holder = (DialogHolder<?>) view.getTag();
			holder.notifyDataSetChanged();
		}
	}

	public void retryVisibleAttachmentPreviews(StackInstance stackInstance) {
		for (View view : stackInstance.dialogStack.getVisibleViews()) {
			DialogHolder<?> holder = (DialogHolder<?>) view.getTag();
			UiManager.ConfigurationSet configuration = holder.dialogProvider.configurationSet;
			if (configuration.hasActiveAttachmentPreviews()) {
				configuration.contextCacheOnly = true;
				holder.notifyDataSetChanged();
			}
		}
		if (stackInstance.retryAttachmentGridPreviews != null) stackInstance.retryAttachmentGridPreviews.run();
	}

	public void updateAdapters(StackInstance stackInstance) {
		for (View view : stackInstance.dialogStack.getVisibleViews()) {
			DialogHolder<?> holder = (DialogHolder<?>) view.getTag();
			holder.requestUpdate();
		}
	}

	public void closeDialogs(StackInstance stackInstance) {
		if (stackInstance.postContextMenu != null) {
			stackInstance.postContextMenu.second.dismiss();
			stackInstance.postContextMenu = null;
		}
		if (stackInstance.attachmentDialog != null) {
			stackInstance.attachmentDialog.second.dismiss();
			stackInstance.attachmentDialog = null;
		}
		stackInstance.retryAttachmentGridPreviews = null;
		stackInstance.dialogStack.clear();
	}

	public void displaySingle(UiManager.ConfigurationSet configurationSet, PostItem postItem) {
		display(configurationSet, new SingleDialogProvider.Factory(postItem));
	}

	public void displayContext(UiManager.ConfigurationSet configurationSet, PostItem postItem) {
		if (Preferences.isDiscussionContextEnabled() && configurationSet.postsProvider != null) {
			display(configurationSet, new ContextDialogProvider.Factory(configurationSet.chanName, postItem));
		}
	}

	public void displayThread(UiManager.ConfigurationSet configurationSet, PostItem postItem) {
		display(configurationSet, new ThreadDialogProvider.Factory(postItem));
	}

	public void displayReplies(UiManager.ConfigurationSet configurationSet, PostItem postItem) {
		if (configurationSet.getVisibleReplyCount(postItem) > 0) {
			display(configurationSet, new RepliesDialogProvider.Factory(postItem));
		}
	}

	public void displayList(UiManager.ConfigurationSet configurationSet, Collection<PostNumber> postNumbers) {
		display(configurationSet, new ListDialogProvider.Factory(postNumbers));
	}

	public void displayReplyAsync(UiManager.ConfigurationSet configurationSet,
			String chanName, String boardName, String threadNumber, PostNumber postNumber) {
		display(configurationSet, new AsyncDialogProvider.Factory(chanName, boardName, threadNumber, postNumber));
	}

	private void display(UiManager.ConfigurationSet configurationSet, DialogProvider.Factory<?> factory) {
		configurationSet.stackInstance.dialogStack.push(new DialogFactory(factory, uiManager, configurationSet));
		uiManager.callback().onDialogStackOpen();
	}

	public void restoreState(UiManager.ConfigurationSet configurationSet, StackInstance.State state) {
		configurationSet.stackInstance.revealedImages.addAll(state.revealedImages);
		if (!state.factories.isEmpty()) {
			ArrayList<DialogFactory> dialogFactories = new ArrayList<>();
			for (DialogProvider.Factory<?> factory : state.factories) {
				DialogFactory dialogFactory = new DialogFactory(factory, uiManager, configurationSet);
				configurationSet = dialogFactory.delegate.provider.configurationSet;
				dialogFactories.add(dialogFactory);
			}
			configurationSet.stackInstance.dialogStack.addAll(dialogFactories);
			uiManager.callback().onDialogStackOpen();
		}
		if (state.attachmentDialog != null) {
			showAttachmentsGrid(configurationSet.forChan(state.attachmentDialog.chanName),
					state.attachmentDialog.attachmentItems,
					state.attachmentDialog.navigatePostMode, state.attachmentDialog.gallerySet);
		}
		if (state.postContextMenu != null && configurationSet.postsProvider != null) {
			PostItem postItem = configurationSet.postsProvider.findPostItem(state.postContextMenu);
			if (postItem != null) {
				uiManager.interaction().handlePostContextMenu(configurationSet, postItem);
			}
		}
	}

	private static class DialogPostsAdapter<T> extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
		private static final String PAYLOAD_INVALIDATE_COMMENT = "invalidateComment";
		private static final int CONTEXT_PLACEHOLDER = 1000;

		private final UiManager uiManager;
		private final DialogProvider<T> dialogProvider;
		private final UiManager.DemandSet demandSet = new UiManager.DemandSet();
		private final RecyclerView.AdapterDataObserver updateObserver;
		private final CommentTextView.RecyclerKeeper recyclerKeeper;

		public final ArrayList<PostItem> postItems = new ArrayList<>();
		public final HashSet<PostNumber> postNumbers = new HashSet<>();

		public DialogPostsAdapter(UiManager uiManager, DialogProvider<T> dialogProvider, RecyclerView recyclerView) {
			this.uiManager = uiManager;
			this.dialogProvider = dialogProvider;
			updateObserver = new RecyclerView.AdapterDataObserver() {
				@Override
				public void onChanged() {
					postItems.clear();
					postNumbers.clear();
					for (PostItem postItem : dialogProvider) {
						postItems.add(postItem);
						postNumbers.add(postItem.getPostNumber());
					}
				}
			};
			recyclerKeeper = new CommentTextView.RecyclerKeeper(recyclerView);
			super.registerAdapterDataObserver(updateObserver);
			super.registerAdapterDataObserver(recyclerKeeper);
			updateObserver.onChanged();
		}

		@Override
		public void registerAdapterDataObserver(@NonNull RecyclerView.AdapterDataObserver observer) {
			super.registerAdapterDataObserver(observer);

			// Move observer to the end
			super.unregisterAdapterDataObserver(updateObserver);
			super.registerAdapterDataObserver(updateObserver);
			// Move observer to the end
			super.unregisterAdapterDataObserver(recyclerKeeper);
			super.registerAdapterDataObserver(recyclerKeeper);
		}

		@Override
		public int getItemCount() {
			return postItems.size();
		}

		@Override
		public int getItemViewType(int position) {
			PostItem postItem = getItem(position);
			if (dialogProvider.placeholder(postItem) != null) return CONTEXT_PLACEHOLDER;
			return (dialogProvider.configurationSet.postStateProvider.isHiddenResolve(postItem)
					? ViewUnit.ViewType.POST_HIDDEN : ViewUnit.ViewType.POST).ordinal();
		}

		private PostItem getItem(int position) {
			return postItems.get(position);
		}

		@NonNull
		@Override
		public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
			if (viewType == CONTEXT_PLACEHOLDER) {
				TextView text = new TextView(parent.getContext());
				int padding = (int) (12 * ResourceUtils.obtainDensity(parent));
				text.setPadding(padding, padding, padding, padding);
				text.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
				return new RecyclerView.ViewHolder(text) {};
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
			if (holder.getItemViewType() == CONTEXT_PLACEHOLDER) {
				((TextView) holder.itemView).setText(dialogProvider.placeholder(postItem));
				holder.itemView.setOnClickListener(v -> dialogProvider.onPlaceholderClick(postItem));
				return;
			}
			switch (ViewUnit.ViewType.values()[holder.getItemViewType()]) {
				case POST: {
					if (payloads.isEmpty()) {
						dialogProvider.onRequestUpdateDemandSet(demandSet, position);
						uiManager.view().bindPostView(holder, postItem, dialogProvider.configurationSet, demandSet);
					} else {
						if (payloads.contains(PAYLOAD_INVALIDATE_COMMENT)) {
							uiManager.view().bindPostViewInvalidateComment(holder);
						}
						for (Object object : payloads) {
							if (object instanceof AttachmentItem) {
								uiManager.view().bindPostViewReloadAttachment(holder, (AttachmentItem) object);
							}
						}
					}
					UiManager.ConfigurationSet configurationSet = dialogProvider.configurationSet;
					if (configurationSet.showTranslatedComments &&
							!postItem.hasTranslatedComment(configurationSet.translationKey)) {
						TranslationController.getInstance().requestPostTranslation(postItem,
								Chan.get(configurationSet.chanName), () -> {
							int currentPosition = postItems.indexOf(postItem);
							if (currentPosition >= 0) {
								notifyItemChanged(currentPosition);
							}
						});
					}
					break;
				}
				case POST_HIDDEN: {
					uiManager.view().bindPostHiddenView(holder, postItem, dialogProvider.configurationSet);
					break;
				}
			}
		}

		@Override
		public void onViewRecycled(@NonNull RecyclerView.ViewHolder holder) {
			if (holder.getItemViewType() == CONTEXT_PLACEHOLDER) {
				holder.itemView.setOnClickListener(null);
				((TextView) holder.itemView).setText(null);
			}
			super.onViewRecycled(holder);
		}

		public void invalidateComment(int position) {
			notifyItemChanged(position, PAYLOAD_INVALIDATE_COMMENT);
		}

		public void reloadAttachment(AttachmentItem attachmentItem) {
			for (int i = 0; i < postItems.size(); i++) {
				PostItem postItem = postItems.get(i);
				if (postItem.getPostNumber().equals(attachmentItem.getPostNumber())) {
					notifyItemChanged(i, attachmentItem);
					break;
				}
			}
		}
	}

	private void showAttachmentsGrid(UiManager.ConfigurationSet configurationSet, List<AttachmentItem> attachmentItems,
			GalleryOverlay.NavigatePostMode navigatePostMode, GalleryItem.Set gallerySet) {
		showAttachmentsGrid(configurationSet, attachmentItems, navigatePostMode, gallerySet, null);
	}

	private void showAttachmentsGrid(UiManager.ConfigurationSet configurationSet, List<AttachmentItem> attachmentItems,
			GalleryOverlay.NavigatePostMode navigatePostMode, GalleryItem.Set gallerySet,
			View sourceImageView) {
		Context context = uiManager.getContext();
		AttachmentGridDialog dialog = new AttachmentGridDialog(context, R.style.Theme_Gallery);
		Context styledContext = dialog.getContext();
		Pair<StackInstance.AttachmentDialog, Dialog> attachmentDialog = new Pair<>(new StackInstance
				.AttachmentDialog(configurationSet.chanName, attachmentItems, navigatePostMode, gallerySet), dialog);
		dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
		dialog.setOnKeyListener((d, keyCode, event) -> {
			if (keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_DOWN && event.isLongPress()) {
				closeDialogs(configurationSet.stackInstance);
				return true;
			}
			return false;
		});
		View.OnClickListener closeListener = v -> dialog.cancel();
		LayoutInflater inflater = LayoutInflater.from(styledContext);
		InsetsLayout rootView = new InsetsLayout(styledContext);
		rootView.setOnClickListener(closeListener);
		ScrollView scrollView = new ScrollView(styledContext) {
			@Override
			public void draw(Canvas canvas) {
				super.draw(canvas);
				ViewUtils.drawSystemInsetsOver(this, canvas, InsetsLayout.isTargetGesture29(this));
			}
		};
		scrollView.setWillNotDraw(false);
		scrollView.setVerticalScrollBarEnabled(false);
		scrollView.setClipToPadding(false);
		rootView.setOnApplyInsetsTarget(scrollView);
		rootView.addView(scrollView, new InsetsLayout.LayoutParams(InsetsLayout.LayoutParams.WRAP_CONTENT,
				InsetsLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
		LinearLayout container = new LinearLayout(styledContext);
		container.setOrientation(LinearLayout.VERTICAL);
		container.setMotionEventSplittingEnabled(false);
		container.setOnClickListener(closeListener);
		scrollView.addView(container, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		Chan chan = Chan.get(configurationSet.chanName);
		View.OnClickListener clickListener = v -> {
			int index = (int) v.getTag();
			AttachmentItem item = attachmentItems.get(index);
			AttachmentView thumbnail = v.getParent() instanceof View
					? ((View) v.getParent()).findViewById(R.id.thumbnail) : null;
			if (thumbnail != null && configurationSet.stackInstance.consumeImageTap(item, thumbnail, chan,
					configurationSet.isAttachmentCacheOnly())) return;
			GalleryItem.Set visibleGallery = configurationSet.stackInstance.visibleGallery(gallerySet);
			int imageIndex = visibleGallery.findIndex(item.getPostNumber());
			for (int i = 0; i < index; i++) {
				if (visibleGallery.includes(attachmentItems.get(i))) {
					imageIndex++;
				}
			}
			// The click overlay is not the image; pass the actual sibling thumbnail for geometry.
			openAttachment(thumbnail != null ? thumbnail : v, configurationSet.chanName,
					attachmentItems, index, imageIndex, navigatePostMode, visibleGallery);
		};
		Configuration configuration = context.getResources().getConfiguration();
		boolean tablet = ResourceUtils.isTablet(configuration);
		boolean tabletLarge = ResourceUtils.isTabletLarge(configuration);
		float density = ResourceUtils.obtainDensity(context);
		int total = 0;
		LinearLayout linearLayout = null;
		int padding = (int) (8f * density);
		int size = (int) ((tabletLarge ? 180f : tablet ? 160f : 120f) * density);
		int columns = tablet ? 3 : 2;
		com.mishiranu.dashchan.widget.AttachmentTilesLayout materialGrid =
				com.mishiranu.dashchan.widget.InterfaceAppearance.isEnabled(styledContext)
				? new com.mishiranu.dashchan.widget.AttachmentTilesLayout(styledContext) : null;
		if (materialGrid != null) container.addView(materialGrid, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		HashMap<AttachmentItem, AttachmentView> attachmentViews = new HashMap<>();
		for (int i = 0; i < attachmentItems.size(); i++) {
			int column = total++ % columns;
			if (materialGrid == null && column == 0) {
				boolean first = linearLayout == null;
				linearLayout = new LinearLayout(styledContext);
				linearLayout.setOrientation(LinearLayout.HORIZONTAL);
				linearLayout.setMotionEventSplittingEnabled(false);
				container.addView(linearLayout, ViewGroup.LayoutParams.MATCH_PARENT,
						ViewGroup.LayoutParams.WRAP_CONTENT);
				if (first) {
					linearLayout.setPadding(0, padding, 0, padding);
				} else {
					linearLayout.setPadding(0, 0, 0, padding);
				}
			}
			AttachmentItem attachmentItem = attachmentItems.get(i);
			@SuppressLint("InflateParams")
			View view = inflater.inflate(materialGrid != null ? R.layout.list_item_attachment_material : R.layout.list_item_attachment, null);
			ViewUtils.makeRoundedCorners(view, (int) ((materialGrid != null
					? com.mishiranu.dashchan.widget.AppearanceShapes.MEDIUM : 2f) * density + 0.5f), true);
			AttachmentView attachmentView = view.findViewById(R.id.thumbnail);
			attachmentView.enableGroupedPreview();
			TextView textView = view.findViewById(R.id.attachment_info);
			textView.setBackgroundColor(0xcc222222);
			textView.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
			com.mishiranu.dashchan.widget.InterfaceAppearance.mediaCaption(textView);
			configurationSet.stackInstance.bindAttachment(attachmentItem, attachmentView, chan, false,
					attachmentItem.getHiddenImageKey() == null, configurationSet.isAttachmentCacheOnly());
			// This standalone attachment picker keeps its existing style and cache binding.
			Uri mediaUri = attachmentItem.getFileUri(chan);
			com.mishiranu.dashchan.widget.VideoThumbnailPreview.bind(attachmentView,
					mediaUri != null && chan.locator.isVideoExtension(chan.locator.createAttachmentFileName(mediaUri))
							? mediaUri.toString() : null);
			textView.setText(attachmentItem.getDescription(AttachmentItem.FormatMode.TWO_LINES));
			View clickView = view.findViewById(R.id.attachment_click);
			if (attachmentItem.getHiddenImageKey() != null) {
				attachmentView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
				clickView.setAccessibilityDelegate(new View.AccessibilityDelegate() {
					@Override public void onInitializeAccessibilityNodeInfo(View host,
							android.view.accessibility.AccessibilityNodeInfo info) {
						super.onInitializeAccessibilityNodeInfo(host, info);
						info.setContentDescription(attachmentView.getContentDescription());
					}
				});
			}
			clickView.setOnClickListener(clickListener);
			clickView.setOnLongClickListener(v -> {
				if (configurationSet.stackInstance.isImageConcealed(attachmentItem)) return true;
				uiManager.interaction().showThumbnailLongClickDialog(configurationSet,
						attachmentItem, attachmentView, gallerySet.getThreadTitle());
				return true;
			});
			clickView.setTag(i);
			int totalSize = size;
			if (materialGrid != null) {
				materialGrid.addView(view);
			} else if (column == 0) {
				view.setPadding(padding, 0, padding, 0);
				totalSize += 2 * padding;
			} else {
				view.setPadding(0, 0, padding, 0);
				totalSize += padding;
			}
			if (materialGrid == null) linearLayout.addView(view, totalSize, size);
			attachmentViews.put(attachmentItem, attachmentView);
		}
		dialog.setContentView(rootView);
		dialog.setMotionContent(scrollView, sourceImageView);
		Window window = dialog.getWindow();
		WindowManager.LayoutParams layoutParams = window.getAttributes();
		layoutParams.flags |= WindowManager.LayoutParams.FLAG_DIM_BEHIND;
		int[] attrs = new int[] {android.R.attr.windowAnimationStyle, android.R.attr.backgroundDimAmount};
		TypedArray typedArray = styledContext.obtainStyledAttributes(null, attrs, android.R.attr.dialogTheme, 0);
		try {
			layoutParams.windowAnimations = InterfaceMotion.isEnabled() ? 0 : typedArray.getResourceId(0, 0);
			layoutParams.dimAmount = typedArray.getFloat(1, 0.6f);
		} finally {
			typedArray.recycle();
		}
		ViewUtils.setStatusBarColor(window, 0x00000000);
		ViewUtils.setNavigationBarColor(window, 0x00000000);
		ViewUtils.setWindowLayoutFullscreen(window);
		ThemeEngine.markDecorAsDialog(window.getDecorView());
		UiManager.Observer observer = new UiManager.Observer() {
			@Override
			public void onReloadAttachmentItem(AttachmentItem attachmentItem) {
				AttachmentView attachmentView = attachmentViews.get(attachmentItem);
				if (attachmentView != null) {
					configurationSet.stackInstance.bindAttachment(attachmentItem, attachmentView, chan, false,
							attachmentItem.getHiddenImageKey() == null, configurationSet.isAttachmentCacheOnly());
				}
			}
		};
		if (configurationSet.stackInstance.attachmentDialog != null) {
			configurationSet.stackInstance.attachmentDialog.second.dismiss();
			configurationSet.stackInstance.attachmentDialog = null;
		}
		configurationSet.stackInstance.attachmentDialog = attachmentDialog;
		Set<AttachmentView> pendingGridPreviews = new HashSet<>();
		if (configurationSet.isAttachmentCacheOnly()) pendingGridPreviews.addAll(attachmentViews.values());
		Runnable retryVisibleGrid = () -> {
			if (!configurationSet.hasActiveAttachmentPreviews() || !dialog.isShowing()) return;
			Rect visible = new Rect();
			for (Map.Entry<AttachmentItem, AttachmentView> entry : attachmentViews.entrySet()) {
				AttachmentItem item = entry.getKey();
				AttachmentView view = entry.getValue();
				if (pendingGridPreviews.contains(view) && view.isShown() && view.getGlobalVisibleRect(visible)) {
					pendingGridPreviews.remove(view);
					if (view.hasImage() || configurationSet.stackInstance.isImageConcealed(item)
							|| ImageLoader.getInstance().hasRunningNetworkTask(view)) continue;
					configurationSet.stackInstance.bindAttachment(item, view, chan, false,
							item.getHiddenImageKey() == null, false);
				}
			}
		};
		configurationSet.stackInstance.retryAttachmentGridPreviews = () -> {
			pendingGridPreviews.addAll(attachmentViews.values());
			scrollView.post(retryVisibleGrid);
		};
		scrollView.setOnScrollChangeListener((v, x, y, oldX, oldY) -> retryVisibleGrid.run());
		uiManager.observable().register(observer);
		dialog.setOnDismissListener(dialogInterface -> {
			if (configurationSet.stackInstance.attachmentDialog == attachmentDialog) {
				configurationSet.stackInstance.attachmentDialog = null;
				configurationSet.stackInstance.retryAttachmentGridPreviews = null;
			}
			uiManager.observable().unregister(observer);
		});
		dialog.show();
		scrollView.post(retryVisibleGrid);
	}

	public void openAttachmentOrDialog(UiManager.ConfigurationSet configurationSet, View imageView,
			List<AttachmentItem> attachmentItems, int imageIndex,
			GalleryOverlay.NavigatePostMode navigatePostMode, GalleryItem.Set gallerySet) {
		if (attachmentItems.size() > 1) {
			showAttachmentsGrid(configurationSet, attachmentItems, navigatePostMode, gallerySet, imageView);
		} else {
			openAttachment(imageView, configurationSet.chanName,
					attachmentItems, 0, imageIndex, navigatePostMode, gallerySet);
		}
	}

	public void openAttachment(View imageView, String chanName, List<AttachmentItem> attachmentItems, int index,
			int imageIndex, GalleryOverlay.NavigatePostMode navigatePostMode, GalleryItem.Set gallerySet) {
		Context context = uiManager.getContext();
		AttachmentItem attachmentItem = attachmentItems.get(index);
		if (attachmentItem.getHiddenImageKey() != null && !gallerySet.includes(attachmentItem)) return;
		if ("soyjak".equals(chanName) && attachmentItem.getGeneralType() == AttachmentItem.GeneralType.FILE
				&& !attachmentItem.hasOriginalFile()) return;
		boolean canDownload = attachmentItem.canDownloadToStorage();
		Chan chan = Chan.get(chanName);
		Uri uri = attachmentItem.getFileUri(chan);
		AttachmentItem.Type type = attachmentItem.getType();
		if (canDownload && type == AttachmentItem.Type.AUDIO) {
			AudioPlayerService.start(context, chanName, uri, attachmentItem.getFileName(chan));
		} else if (canDownload && (type == AttachmentItem.Type.IMAGE || type == AttachmentItem.Type.VIDEO &&
				NavigationUtils.isOpenableVideoExtension(attachmentItem.getExtension()))) {
			uiManager.navigator().navigateGallery(chanName, gallerySet, imageIndex,
					imageView, navigatePostMode, false);
		} else {
			NavigationUtils.handleUri(context, chanName, uri, NavigationUtils.BrowserType.EXTERNAL);
		}
	}

	void handlePostContextMenu(UiManager.ConfigurationSet configurationSet, PostNumber postNumber,
			boolean show, AlertDialog dialog) {
		if (show) {
			if (configurationSet.stackInstance.postContextMenu != null) {
				configurationSet.stackInstance.postContextMenu.second.dismiss();
			}
			configurationSet.stackInstance.postContextMenu = new Pair<>(postNumber, dialog);
		} else {
			if (configurationSet.stackInstance.postContextMenu != null &&
					configurationSet.stackInstance.postContextMenu.second == dialog) {
				configurationSet.stackInstance.postContextMenu = null;
			}
		}
	}

	public static class IconData {
		private final String title;
		private final int attrId;
		private final Uri uri;

		public IconData(String title, int attrId) {
			this.title = title;
			this.attrId = attrId;
			this.uri = null;
		}

		public IconData(String title, Uri uri) {
			this.title = title;
			this.attrId = 0;
			this.uri = uri;
		}
	}

	public void showPostDescriptionDialog(FragmentManager fragmentManager,
			Collection<IconData> icons, String chanName, String emailToCopy) {
		showPostDescriptionDialogStatic(fragmentManager, icons, chanName, emailToCopy);
	}

	public void showPostDescriptionDialog(FragmentManager fragmentManager,
			Collection<IconData> icons, String chanName, String emailToCopy, View anchor, View owner) {
		if (com.mishiranu.dashchan.widget.CompactDialogUi.isEnabled() && anchor != null && owner != null) {
			if (!anchor.isAttachedToWindow() || !owner.isAttachedToWindow()) return;
			if (!com.mishiranu.dashchan.widget.StatusExplanationPopup.isHostActive(anchor)) return;
			java.util.ArrayList<com.mishiranu.dashchan.widget.StatusExplanationPopup.Entry> entries = new java.util.ArrayList<>();
			for (IconData icon : icons) entries.add(new com.mishiranu.dashchan.widget.StatusExplanationPopup.Entry(icon.title, icon.attrId, icon.uri));
			if (com.mishiranu.dashchan.widget.StatusExplanationPopup.show(anchor, owner, chanName, entries, emailToCopy)) return;
			// Tiny/unavailable viewport: keep the explanation accessible using the existing dialog.
		}
		showPostDescriptionDialogStatic(fragmentManager, icons, chanName, emailToCopy);
	}

	private static void showPostDescriptionDialogStatic(FragmentManager fragmentManager,
			Collection<IconData> icons, String chanName, String emailToCopy) {
		new InstanceDialog(fragmentManager, null, provider -> createPostDescriptionDialog(provider.getContext(),
				icons, chanName, emailToCopy));
	}

	private static AlertDialog createPostDescriptionDialog(Context context,
			Collection<IconData> icons, String chanName, String emailToCopy) {
		float density = ResourceUtils.obtainDensity(context);
		ImageLoader imageLoader = ImageLoader.getInstance();
		Chan chan = Chan.get(chanName);
		LinearLayout container = new LinearLayout(context);
		container.setOrientation(LinearLayout.VERTICAL);
		container.setPadding(0, (int) (12f * density), 0, 0);
		for (IconData icon : icons) {
			LinearLayout linearLayout = new LinearLayout(context);
			container.addView(linearLayout, LinearLayout.LayoutParams.MATCH_PARENT,
					LinearLayout.LayoutParams.WRAP_CONTENT);
			linearLayout.setOrientation(LinearLayout.HORIZONTAL);
			linearLayout.setGravity(Gravity.CENTER_VERTICAL);
			linearLayout.setMinimumHeight((int) (40f * density));
			linearLayout.setPadding((int) (18f * density), 0, (int) (8f * density), 0); // 18f = 16f + 2f
			ImageView imageView = new ImageView(context);
			linearLayout.addView(imageView, (int) (20f * density), (int) (20f * density));
			if (icon.uri != null) {
				imageLoader.loadImage(chan, icon.uri, false, imageView);
			} else {
				imageView.setImageResource(ResourceUtils.getResourceId(context, icon.attrId, 0));
				imageView.setImageTintList(ResourceUtils.getColorStateList(imageView.getContext(),
						android.R.attr.textColorSecondary));
			}
			TextView textView = new TextView(context, null, android.R.attr.textAppearanceListItem);
			ThemeEngine.applyStyle(textView);
			linearLayout.addView(textView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
			textView.setSingleLine(true);
			textView.setText(icon.title);
			textView.setPadding((int) (26f * density), 0, 0, 0); // 26f = 24f + 2f
			ViewUtils.setTextSizeScaled(textView, 14);
			textView.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
			if (com.mishiranu.dashchan.widget.InterfaceAppearance.isEnabled(context)) {
				// Explanations are not menu actions. Keep semantic icons and let long labels wrap.
				linearLayout.setPaddingRelative(0, Math.round(8 * density), 0, Math.round(8 * density));
				textView.setSingleLine(false);
				textView.setPaddingRelative(Math.round(16 * density), 0, 0, 0);
				com.mishiranu.dashchan.widget.InterfaceAppearance.standardCustomContent(textView);
			}
		}
		AlertDialog.Builder builder = MotionDialogBuilder.standard(context).setPositiveButton(android.R.string.ok, null);
		if (!StringUtils.isEmpty(emailToCopy)) {
			builder.setNeutralButton(R.string.copy_email,
					(dialog, which) -> StringUtils.copyToClipboard(context, emailToCopy));
		}
		android.view.View content = container;
		com.mishiranu.dashchan.widget.InterfaceAppearance.standardUntitledInsets(container);
		if (com.mishiranu.dashchan.widget.InterfaceAppearance.isEnabled(context)) {
			android.widget.ScrollView scroll = new android.widget.ScrollView(context);
			scroll.addView(container, new android.widget.ScrollView.LayoutParams(-1, -2));
			content = scroll;
		}
		builder.setView(content);
		AlertDialog dialog = builder.create();
		com.mishiranu.dashchan.widget.InterfaceAppearance.standardCustomDialogContent(dialog, content);
		return dialog;
	}

	public void performSendDeletePosts(FragmentManager fragmentManager,
			String chanName, String boardName, String threadNumber, List<PostNumber> postNumbers) {
		performSendDeletePosts(fragmentManager, chanName, boardName, threadNumber, postNumbers, null);
	}

	public void performSendDeletePosts(FragmentManager fragmentManager,
			String chanName, String boardName, String threadNumber, List<PostNumber> postNumbers,
			PostItem deletedPostItem) {
		Chan chan = Chan.get(chanName);
		ChanConfiguration.Deleting deleting = chan.configuration.safe().obtainDeleting(boardName);
		if (deleting == null) {
			return;
		}
		Context context = uiManager.getContext();
		ArrayList<Pair<String, String>> options = null;
		if (deleting.optionFilesOnly) {
			options = new ArrayList<>();
			options.add(new Pair<>(SendMultifunctionalTask.OPTION_FILES_ONLY,
					context.getString(R.string.files_only)));
		}
		SendMultifunctionalTask.State state = new SendMultifunctionalTask.State(SendMultifunctionalTask
				.Operation.DELETE, chanName, boardName, threadNumber, null, options, deleting.password);
		state.postNumbers = postNumbers;
		state.deletedPostItem = deletedPostItem;
		showPerformSendDialog(fragmentManager, state, null, Preferences.getPassword(chan), null, null, true);
	}

	public void performSendReportPosts(FragmentManager fragmentManager,
			String chanName, String boardName, String threadNumber, List<PostNumber> postNumbers) {
		Chan chan = Chan.get(chanName);
		ChanConfiguration.Reporting reporting = chan.configuration.safe().obtainReporting(boardName);
		if (reporting == null) {
			return;
		}
		SendMultifunctionalTask.State state = new SendMultifunctionalTask.State(SendMultifunctionalTask
				.Operation.REPORT, chanName, boardName, threadNumber, reporting.types,
				reporting.options, reporting.comment);
		state.postNumbers = postNumbers;
		showPerformSendDialog(fragmentManager, state, null, null, null, null, true);
	}

	public void performSendVotePost(FragmentManager fragmentManager, String chanName, PostItem postItem,
			boolean like) {
		Chan chan = Chan.get(chanName);
		ChanConfiguration.Voting voting = chan.configuration.safe().obtainVoting(postItem.getBoardName());
		boolean blocked = voting == null || voting.ratedPostsOnly && !postItem.isShowVotes()
				|| postItem.hasSubmittedVote() && !voting.allowVoteChange
				|| like && !voting.allowLike || !like && !voting.allowDislike;
		boolean stateSaved = fragmentManager.isStateSaved();
		if (chan.configuration instanceof OnechanChanConfiguration) {
			recordOnechanVote("onechan_vote stage=action source=" + (postItem.isThreadItem() ? "board" : "thread")
					+ " blocked=" + blocked + " state_saved=" + stateSaved);
		}
		if (blocked || stateSaved) return;
		if (voting.authorizationRequired && !voting.authorized) {
			ClickableToast.show(R.string.sign_in_to_vote);
			return;
		}
		int requestedVote = like ? ChanPerformer.SendVotePostData.VOTE_UP
				: ChanPerformer.SendVotePostData.VOTE_DOWN;
		int vote = voting.allowVoteChange && postItem.getSubmittedVote() == requestedVote
				? ChanPerformer.SendVotePostData.VOTE_NONE : requestedVote;
		SendMultifunctionalTask.State state = new SendMultifunctionalTask.State(SendMultifunctionalTask
				.Operation.VOTE, chanName, postItem.getBoardName(), postItem.getThreadNumber(), null, null, false);
		state.postNumbers = Collections.singletonList(postItem.getPostNumber());
		state.like = like;
		state.vote = vote;
		state.singleScoreVote = voting.singleScore;
		state.votePostItem = postItem;
		startMultifunctionalProcess(fragmentManager, state, null, null, null);
	}

	public void performSendArchiveThread(FragmentManager fragmentManager,
			String chanName, String boardName, String threadNumber, String threadTitle, Collection<Post> posts) {
		performSendArchiveThread(uiManager.getContext(), fragmentManager,
				chanName, boardName, threadNumber, threadTitle, posts);
	}

	private static void performSendArchiveThread(Context context, FragmentManager fragmentManager,
			String chanName, String boardName, String threadNumber, String threadTitle, Collection<Post> posts) {
		Chan chan = Chan.get(chanName);
		boolean canArchiveLocal = !chan.configuration.getOption(ChanConfiguration.OPTION_LOCAL_MODE);
		List<String> archiveChanNames = ChanManager.getInstance().getArchiveChanNames(chanName);
		SendMultifunctionalTask.State state = new SendMultifunctionalTask.State(SendMultifunctionalTask
				.Operation.ARCHIVE, chanName, boardName, threadNumber, null, null, false);
		state.archiveThreadTitle = threadTitle;
		if (canArchiveLocal && archiveChanNames.size() > 0 || archiveChanNames.size() > 1) {
			new InstanceDialog(fragmentManager, null, provider -> {
				String[] chanNameItems = new String[archiveChanNames.size() + (canArchiveLocal ? 1 : 0)];
				String[] items = new String[archiveChanNames.size() + (canArchiveLocal ? 1 : 0)];
				if (canArchiveLocal) {
					items[0] = provider.getContext().getString(R.string.local_archive);
				}
				for (int i = 0; i < archiveChanNames.size(); i++) {
					Chan archiveChan = Chan.get(archiveChanNames.get(i));
					chanNameItems[canArchiveLocal ? i + 1 : i] = archiveChan.name;
					items[canArchiveLocal ? i + 1 : i] = archiveChan.configuration.getTitle();
				}
				return MotionDialogBuilder.standard(provider.getContext())
						.setTitle(R.string.archive__verb)
						.setItems(items, (d, which) -> performSendArchiveThreadInternal(provider.getContext(),
								provider.getFragmentManager(), state, chanNameItems[which], posts))
						.create();
			});
		} else if (canArchiveLocal) {
			performSendArchiveThreadInternal(context, fragmentManager, state, null, posts);
		}
	}

	public static final String OPTION_THUMBNAILS = "thumbnails";
	public static final String OPTION_FILES = "files";
	public static final String OPTION_ZIP = "zip";

	private static void performSendArchiveThreadInternal(Context context, FragmentManager fragmentManager,
			SendMultifunctionalTask.State state, String archiveChanName, Collection<Post> posts) {
		ChanConfiguration.Archivation archivation;
		if (archiveChanName == null) {
			archivation = new ChanConfiguration.Archivation();
			archivation.options.add(new Pair<>(OPTION_THUMBNAILS, context.getString(R.string.save_thumbnails)));
			archivation.options.add(new Pair<>(OPTION_FILES, context.getString(R.string.save_files)));
			archivation.options.add(new Pair<>(OPTION_ZIP, context.getString(R.string.create_zip_copy)));
		} else {
			Chan archiveChan = Chan.get(archiveChanName);
			archivation = archiveChan.configuration.safe().obtainArchivation();
		}
		if (archivation == null) {
			return;
		}
		state.archiveChanName = archiveChanName;
		state.options = archivation.options;
		state.archiveQueryOnly = archivation.queryOnly;
		if (state.isArchiveSimpleQueryOnly()) {
			startMultifunctionalProcess(fragmentManager, state, null, null, null);
		} else {
			showPerformSendDialog(fragmentManager, state, null, null, null, posts, true);
		}
	}

	private static void showPerformSendDialog(FragmentManager fragmentManager,
			SendMultifunctionalTask.State state, String defaultType, String defaultText, List<String> defaultOptions,
			Collection<Post> posts, boolean firstTime) {
		new InstanceDialog(fragmentManager, null, provider -> createPerformSendDialog(provider,
				state, defaultType, defaultText, defaultOptions, posts, firstTime));
	}

	private static Dialog createPerformSendDialog(InstanceDialog.Provider provider,
			SendMultifunctionalTask.State state, String defaultType,
			String defaultText, List<String> defaultOptions, Collection<Post> posts, boolean firstTime) {
		Context context = provider.getContext();
		RadioGroup radioGroup;
		if (state.types != null && state.types.size() > 0) {
			radioGroup = new RadioGroup(context);
			radioGroup.setOrientation(RadioGroup.VERTICAL);
			int check = 0;
			for (Pair<String, String> pair : state.types) {
				RadioButton button = new RadioButton(context);
				ThemeEngine.applyStyle(button);
				button.setText(pair.second);
				button.setId(radioGroup.getChildCount());
				if (CommonUtils.equals(pair.first, defaultType)) {
					check = button.getId();
				}
				radioGroup.addView(button);
			}
			radioGroup.check(check);
		} else {
			radioGroup = null;
		}

		final EditText editText;
		if (state.commentField) {
			editText = new SafePasteEditText(context);
			editText.setText(defaultText);
			if (defaultText != null) {
				editText.setSelection(defaultText.length());
			}
			if (state.operation == SendMultifunctionalTask.Operation.DELETE) {
				editText.setSingleLine(true);
				editText.setHint(R.string.password);
				editText.setInputType(InputType.TYPE_CLASS_TEXT);
				ViewUtils.applyMonospaceTypeface(editText);
			} else if (state.operation == SendMultifunctionalTask.Operation.REPORT) {
				editText.setSingleLine(false);
				editText.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
						| InputType.TYPE_TEXT_FLAG_MULTI_LINE);
				editText.setHorizontallyScrolling(false);
				editText.setMinLines(1);
				editText.setMaxLines(4);
				editText.setGravity(Gravity.TOP | Gravity.START);
				editText.setHint(R.string.reason);
			}
		} else {
			editText = null;
		}

		final LinearLayout checkBoxGroup;
		if (state.options != null && state.options.size() > 0) {
			checkBoxGroup = new LinearLayout(context);
			checkBoxGroup.setOrientation(RadioGroup.VERTICAL);
			CheckBox thumbnailsCheckBox = null;
			CheckBox filesCheckBox = null;
			for (Pair<String, String> option : state.options) {
				CheckBox checkBox = new CheckBox(context);
				ThemeEngine.applyStyle(checkBox);
				checkBox.setText(option.second);
				checkBox.setTag(option.first);
				if (defaultOptions != null && defaultOptions.contains(option.first)) {
					checkBox.setChecked(true);
				}
				if (OPTION_THUMBNAILS.equals(option.first)) {
					thumbnailsCheckBox = checkBox;
				} else if (OPTION_FILES.equals(option.first)) {
					filesCheckBox = checkBox;
				}
				checkBoxGroup.addView(checkBox);
			}
			if (state.operation == SendMultifunctionalTask.Operation.ARCHIVE && state.archiveChanName == null
					&& thumbnailsCheckBox != null && filesCheckBox != null) {
				CheckBox finalThumbnailsCheckBox = thumbnailsCheckBox;
				filesCheckBox.setOnCheckedChangeListener((buttonView, isChecked) -> {
					if (isChecked && !finalThumbnailsCheckBox.isChecked()) {
						finalThumbnailsCheckBox.setChecked(true);
					}
				});
				if (filesCheckBox.isChecked()) {
					thumbnailsCheckBox.setChecked(true);
				}
			}
		} else {
			checkBoxGroup = null;
		}

		float density = ResourceUtils.obtainDensity(context);
		LinearLayout linearLayout = new LinearLayout(context);
		linearLayout.setOrientation(LinearLayout.VERTICAL);
		if (radioGroup != null) {
			linearLayout.addView(radioGroup);
		}
		if (editText != null) {
			linearLayout.addView(editText);
		}
		if (checkBoxGroup != null) {
			linearLayout.addView(checkBoxGroup);
		}
		if (radioGroup != null && editText != null) {
			((LinearLayout.LayoutParams) editText.getLayoutParams()).topMargin = (int) (8f * density);
		}
		if ((radioGroup != null || editText != null) && checkBoxGroup != null) {
			((LinearLayout.LayoutParams) checkBoxGroup.getLayoutParams()).topMargin = (int) (8f * density);
		}
		int padding = context.getResources().getDimensionPixelSize(R.dimen.dialog_padding_view);
		linearLayout.setPadding(padding, padding, padding, padding);

		if (com.mishiranu.dashchan.widget.InterfaceAppearance.isEnabled(context)) {
			padding = Math.round(24f * density);
			linearLayout.setPadding(padding, 0, padding, Math.round(8f * density));
		}
		com.mishiranu.dashchan.widget.InterfaceAppearance.standardCustomContent(linearLayout);
		AlertDialog.Builder builder = MotionDialogBuilder.standard(context,
				state.operation == SendMultifunctionalTask.Operation.DELETE);
		if (linearLayout.getChildCount() > 0) {
			ScrollView scrollView = new ScrollView(context);
			scrollView.addView(linearLayout, ScrollView.LayoutParams.MATCH_PARENT,
					ScrollView.LayoutParams.WRAP_CONTENT);
			int resId = 0;
			switch (state.operation) {
				case DELETE: {
					resId = R.string.delete;
					break;
				}
				case REPORT: {
					resId = R.string.report;
					break;
				}
				case ARCHIVE: {
					resId = state.archiveChanName == null
							? R.string.save_or_update_thread : R.string.archive__verb;
					break;
				}
			}
			builder.setTitle(resId);
			builder.setView(scrollView);
		} else {
			if (!firstTime) {
				return provider.createDismissDialog();
			}
			int resId = 0;
			switch (state.operation) {
				case DELETE: {
					resId = R.string.confirm_deleting__sentence;
					break;
				}
				case REPORT: {
					resId = R.string.confirm_reporting__sentence;
					break;
				}
				case ARCHIVE: {
					resId = R.string.confirm_archivation__sentence;
					break;
				}
			}
			builder.setMessage(resId);
		}

		return builder.setPositiveButton(android.R.string.ok, (d, which) -> {
			String type = radioGroup != null ? state.types.get(radioGroup.getCheckedRadioButtonId()).first : null;
			String text = editText != null ? editText.getText().toString() : null;
			ArrayList<String> options = null;
			if (checkBoxGroup != null) {
				options = new ArrayList<>();
				for (int i = 0; i < checkBoxGroup.getChildCount(); i++) {
					CheckBox checkBox = (CheckBox) checkBoxGroup.getChildAt(i);
					if (checkBox.isChecked()) {
						options.add((String) checkBox.getTag());
					}
				}
			}
			if (state.operation == SendMultifunctionalTask.Operation.ARCHIVE && state.archiveChanName == null) {
				if (posts.isEmpty()) {
					ClickableToast.show(R.string.cache_is_unavailable);
				} else {
					boolean saveThumbnails = options.contains(OPTION_THUMBNAILS);
					boolean saveFiles = options.contains(OPTION_FILES);
					boolean createZip = options.contains(OPTION_ZIP);
					if (createZip && (saveThumbnails || saveFiles)) {
						showLocalArchiveWarning(provider.getFragmentManager(), state.chanName,
								state.boardName, state.threadNumber, state.archiveThreadTitle, posts,
								saveThumbnails, saveFiles);
					} else {
						startLocalArchiveProcess(provider.getFragmentManager(), state.chanName,
								state.boardName, state.threadNumber, state.archiveThreadTitle, posts,
								saveThumbnails, saveFiles, createZip);
					}
				}
			} else {
				startMultifunctionalProcess(provider.getFragmentManager(), state, type, text, options);
			}
		}).setNegativeButton(android.R.string.cancel, null).create();
	}

	public static class MultifunctionalViewModel extends
			TaskViewModel.Proxy<SendMultifunctionalTask, SendMultifunctionalTask.Callback> {}

	private static void recordOnechanVote(String event) {
		com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.recordNetwork(
				com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.captureId(), event);
	}

	private static void showVoteCaptcha(FragmentManager fragmentManager, SendMultifunctionalTask.State state,
			ChanPerformer.ReadCaptchaResult captcha, boolean rejected) {
		new InstanceDialog(fragmentManager, null, provider -> {
			MotionDialogBuilder builder = MotionDialogBuilder.standard(provider.getContext());
			Context context = builder.getContext();
			LinearLayout content = new LinearLayout(context);
			content.setOrientation(LinearLayout.VERTICAL);
			ImageView image = new ImageView(context);
			image.setAdjustViewBounds(true);
			image.setImageBitmap(captcha.image);
			image.setContentDescription(context.getText(R.string.forum_image_captcha));
			content.addView(image, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
			EditText answer = new SafePasteEditText(context);
			answer.setId(android.R.id.edit);
			answer.setSingleLine(true);
			answer.setInputType(captcha.input == ChanConfiguration.Captcha.Input.NUMERIC
					? InputType.TYPE_CLASS_NUMBER : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
			answer.setFilters(new InputFilter[] {new InputFilter.LengthFilter(50)});
			answer.setHint(R.string.captcha);
			content.addView(answer, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
			builder.setTitle(R.string.onechan_vote_captcha).setInputView(content)
					.setNegativeButton(android.R.string.cancel, null).setPositiveButton(R.string.send, null)
					.setNeutralButton(R.string.refresh, null);
			if (rejected) builder.setMessage(R.string.captcha_is_not_valid);
			AlertDialog dialog = builder.create();
			Window window = dialog.getWindow();
			if (window != null) {
				int mode = window.getAttributes().softInputMode & ~WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE;
				window.setSoftInputMode(mode | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
			}
			answer.requestFocus();
			dialog.setOnShowListener(ignored -> {
				if (Chan.get(state.chanName).configuration instanceof OnechanChanConfiguration) {
					recordOnechanVote("onechan_vote stage=captcha_shown");
				}
				Button refresh = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
				com.mishiranu.dashchan.ui.CaptchaForm.styleRefreshButton(refresh);
				refresh.setOnClickListener(v -> {
					state.voteCaptchaAnswer = captcha.captchaData.copy();
					state.voteCaptchaRefresh = true;
					provider.dismiss();
					startMultifunctionalProcess(provider.getFragmentManager(), state, null, null, null);
				});
				dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
					String input = answer.getText().toString().trim();
					if (input.isEmpty()) {
						answer.requestFocus();
						return;
					}
					ChanPerformer.CaptchaData captchaAnswer = captcha.captchaData.copy();
					captchaAnswer.put(ChanPerformer.CaptchaData.INPUT, input);
					state.voteCaptchaAnswer = captchaAnswer;
					state.voteCaptchaRefresh = false;
					provider.dismiss();
					startMultifunctionalProcess(provider.getFragmentManager(), state, null, null, null);
				});
			});
			return dialog;
		});
	}

	private static void startMultifunctionalProcess(FragmentManager fragmentManager,
			SendMultifunctionalTask.State state, String type, String text, List<String> options) {
		new InstanceDialog(fragmentManager, null, provider -> {
			Context context = provider.getContext();
			ProgressDialog dialog = ProgressDialog.standard(context, null);
			dialog.setMessage(context.getString(state.archiveQueryOnly || state.voteCaptchaRefresh
					? R.string.loading__ellipsis : R.string.sending__ellipsis));
			MultifunctionalViewModel viewModel = provider.getViewModel(MultifunctionalViewModel.class);
			if (!viewModel.hasTaskOrValue()) {
				SendMultifunctionalTask task = new SendMultifunctionalTask(viewModel.callback,
						state, type, text, options);
				task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
				viewModel.attach(task);
			}
			viewModel.observe(provider.getLifecycleOwner(), new SendMultifunctionalTask.Callback() {
				@Override
				public void onSendSuccess(String archiveBoardName, String archiveThreadNumber) {
					provider.dismiss();
					switch (state.operation) {
					case DELETE:
						case REPORT: {
							if (state.operation == SendMultifunctionalTask.Operation.DELETE
									&& state.deletedPostItem != null) {
								UiManager.extract(provider).sendPostItemMessage(state.deletedPostItem,
										UiManager.Message.PERFORM_REFRESH_AFTER_DELETE);
							}
							ClickableToast.show(R.string.request_has_been_sent_successfully);
							break;
						}
						case VOTE: {
							if (state.voteCaptcha != null) {
								ChanPerformer.ReadCaptchaResult captcha = state.voteCaptcha;
								state.voteCaptcha = null;
								showVoteCaptcha(provider.getFragmentManager(), state, captcha, state.voteCaptchaRejected);
								break;
							}
							if (state.votePostItem != null) {
								state.votePostItem.applyVote(state.vote, state.singleScoreVote);
								UiManager.extract(provider).sendPostItemMessage(state.votePostItem,
										UiManager.Message.POST_INVALIDATE_ALL_VIEWS);
							}
							ClickableToast.show(R.string.request_has_been_sent_successfully);
							break;
						}
						case ARCHIVE: {
							if (archiveThreadNumber != null) {
								String chanName = state.archiveChanName;
								ChanLocator.NavigationData navigationData = new ChanLocator
										.NavigationData(ChanLocator.NavigationData.Target.POSTS,
										archiveBoardName, archiveThreadNumber, null, null);
								UiManager uiManager = UiManager.extract(provider);
								if (state.archiveQueryOnly) {
									uiManager.navigator().navigateTargetAllowReturn(chanName, navigationData);
								} else {
									FavoritesStorage.getInstance().add(chanName, archiveBoardName,
											archiveThreadNumber, state.archiveThreadTitle, false);
									ClickableToast.show(context.getString(R.string.completed), null,
											new ClickableToast.Button(R.string.open_thread, false, () -> uiManager
													.navigator().navigateTargetAllowReturn(chanName, navigationData)));
								}
							} else if (state.archiveQueryOnly) {
								ClickableToast.show(R.string.invalid_server_response);
							} else {
								ClickableToast.show(R.string.completed);
							}
							break;
						}
					}
				}

				@Override
				public void onSendFail(ErrorItem errorItem) {
					provider.dismiss();
					if (state.operation == SendMultifunctionalTask.Operation.VOTE
							&& Chan.get(state.chanName).configuration instanceof OnechanChanConfiguration) {
						recordOnechanVote("onechan_vote stage=failed status=" + errorItem.httpResponseCode
								+ " type=" + errorItem.type);
					}
					ClickableToast.show(errorItem);
					if (state.operation != SendMultifunctionalTask.Operation.VOTE && !state.isArchiveSimpleQueryOnly()) {
						showPerformSendDialog(provider.getFragmentManager(), state, type, text, options, null, false);
					}
				}
			});
			return dialog;
		});
	}

	private static void showLocalArchiveWarning(FragmentManager fragmentManager,
			String chanName, String boardName, String threadNumber, String threadTitle, Collection<Post> posts,
			boolean saveThumbnails, boolean saveFiles) {
		new InstanceDialog(fragmentManager, null, provider -> MotionDialogBuilder.standard(provider.getContext())
				.setMessage(R.string.zip_archive_warning)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(android.R.string.ok, (dialog, which) -> startLocalArchiveProcess(
						provider.getFragmentManager(), chanName, boardName, threadNumber, threadTitle, posts,
						saveThumbnails, saveFiles, true))
				.create());
	}

	private static void startLocalArchiveProcess(FragmentManager fragmentManager,
			String chanName, String boardName, String threadNumber, String threadTitle, Collection<Post> posts,
			boolean saveThumbnails, boolean saveFiles, boolean createZip) {
		if (!DataRetention.allowManualSave(DataRetention.ManualSave.ARCHIVES)) return;
		LocalArchiveViewModel.Request request = new LocalArchiveViewModel.Request(chanName, boardName,
				threadNumber, threadTitle, posts, saveThumbnails, saveFiles, createZip);
		new InstanceDialog(fragmentManager, null, provider -> {
			Context context = provider.getContext();
			ProgressDialog dialog = ProgressDialog.standard(context, "%d / %d");
			dialog.setMessage(context.getString(R.string.processing_data__ellipsis));
			dialog.setMax(request.posts.size());
			LocalArchiveViewModel viewModel = provider.getViewModel(LocalArchiveViewModel.class);
			viewModel.observe(provider.getLifecycleOwner(), result -> {
				if (result.status == LocalArchiveViewModel.PreparationResult.Status.PREPARED) viewModel.handOff(result.downloadResult);
				provider.dismiss();
				if (result.status == LocalArchiveViewModel.PreparationResult.Status.ERROR) {
					ClickableToast.show(R.string.unknown_error);
				} else if (result.status == LocalArchiveViewModel.PreparationResult.Status.PREPARED) {
					enqueuePreparedLocalArchive(provider, result.downloadResult);
				}
			});
			viewModel.progress.observe(provider.getLifecycleOwner(), dialog::setValue);
			viewModel.startWhenStorageReady(request, UiManager.extract(provider).callback().getDownloadBinder());
			return dialog;
		});
	}

	/** Resolve the current UI host only when handing prepared data to the existing download pipeline. */
	private static void enqueuePreparedLocalArchive(InstanceDialog.Provider provider,
			SendLocalArchiveTask.DownloadResult result) {
		UiManager uiManager = UiManager.extract(provider);
		// Preserve the host/binder contract: no silent drop or successful no-op when unavailable.
		result.run(uiManager.callback().getDownloadBinder());
	}
}

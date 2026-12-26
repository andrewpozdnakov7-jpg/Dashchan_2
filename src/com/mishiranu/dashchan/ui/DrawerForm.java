package com.mishiranu.dashchan.ui;

import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.util.AuditDiagnostics;
import com.mishiranu.dashchan.ui.DrawerContentController.ListItem;
import com.mishiranu.dashchan.ui.DrawerContentController.CategoriesOrder;
import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.content.res.TypedArray;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Looper;
import android.os.SystemClock;
import android.os.Trace;
import android.text.InputType;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.FragmentManager;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import chan.content.ChanConfiguration;
import chan.content.ChanManager;
import chan.content.ChanMarkup;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.service.WatcherService;
import com.mishiranu.dashchan.content.storage.CombinedFeedStorage;
import com.mishiranu.dashchan.content.storage.FavoriteFolders;
import com.mishiranu.dashchan.content.storage.FavoritesStorage;
import com.mishiranu.dashchan.content.storage.MyPostsStorage;
import com.mishiranu.dashchan.content.storage.RedditPageStorage;
import com.mishiranu.dashchan.graphics.ChanIconDrawable;
import com.mishiranu.dashchan.graphics.DrawerGlyph;
import com.mishiranu.dashchan.widget.DrawerStyle;
import com.mishiranu.dashchan.widget.DrawerItemLayout;
import com.mishiranu.dashchan.widget.ScopeCheckBox;
import com.mishiranu.dashchan.util.FlagUtils;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.IOUtils;
import com.mishiranu.dashchan.util.ListViewUtils;
import com.mishiranu.dashchan.util.NavigationUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.MessageDialog;
import com.mishiranu.dashchan.widget.DividerItemDecoration;
import com.mishiranu.dashchan.widget.EdgeEffectHandler;
import com.mishiranu.dashchan.widget.PaddedRecyclerView;
import com.mishiranu.dashchan.widget.SafePasteEditText;
import com.mishiranu.dashchan.widget.SortableHelper;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.WatcherView;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DrawerForm extends RecyclerView.Adapter<DrawerForm.ViewHolder> implements EdgeEffectHandler.Shift,
		DrawerLayout.DrawerListener, EditText.OnEditorActionListener, SortableHelper.Callback<DrawerForm.ViewHolder> {
	private final Context context;
	private final DrawerContentController content;
	private final Callback callback;
	private final FragmentManager fragmentManager;
	private final WatcherView.ColorSet watcherViewColorSet;
	private final SortableHelper<ViewHolder> sortableHelper;
	private final int drawerIconColor;
	private final DrawerStyle drawerStyle;

	private final WatcherService.Client watcherServiceClient;
	private final InputMethodManager inputMethodManager;

	private final PaddedRecyclerView recyclerView;
	private final LinearLayout contentView;
	private final LinearLayout favoriteSelectionPanel;
	private final TextView favoriteSelectionCount;
	private final Button favoriteSelectionMove;
	private final Button favoriteSelectionDelete;
	private final EditText searchEdit;
	private final View selectorContainer;
	private final View headerView;
	private final View restartView;
	private final TextView chanNameView;
	private final ImageView chanSelectorIcon;

	private final HashMap<String, ChanIconDrawable> chanIcons = new HashMap<>();
	private final HashSet<String> watcherSupportSet = new HashSet<>();

	private final ArrayList<ListItem> chans = new ArrayList<>();
	private final HashMap<WatcherUpdateKey, WatcherService.Counter> pendingWatcherUpdates = new HashMap<>();
	private static final int PREWARM_ITEM_COUNT = 12;
	private boolean drawerPrewarmScheduled;
	private boolean drawerPrewarmed;
	private int[] drawerPrewarmViewTypes;
	private int drawerPrewarmViewTypeIndex;

	private boolean chanSelectMode = false;
	private boolean showRestartButton = false;
	private String chanName;
	private int drawerState = DrawerLayout.STATE_IDLE;
	private boolean drawerOpened;
	private boolean drawerAlwaysVisible;
	private boolean favoriteSelectionActive;
	private boolean drawerItemDragging;
	private boolean hostResumed;
	private final HashSet<Long> selectedFavoriteIds = new HashSet<>();

	public static final int RESULT_REMOVE_ERROR_MESSAGE = 0x00000001;
	public static final int RESULT_SUCCESS = 0x00000002;

	public static final int MENU_ITEM_BOARDS = 1;
	public static final int MENU_ITEM_USER_BOARDS = 2;
	public static final int MENU_ITEM_HISTORY = 3;
	public static final int MENU_ITEM_LOCAL_ARCHIVES = 4;
	public static final int MENU_ITEM_PREFERENCES = 5;
	public static final int MENU_ITEM_COMBINED_FEEDS = 6;
	public static final int MENU_ITEM_MY_POSTS = 7;
	public static final int MENU_ITEM_REDDIT_SECTIONS = 8;
	public static final int MENU_ITEM_REDDIT_OFFICIAL_APP = 9;
	public static final int MENU_ITEM_REDDIT_COMMUNITIES = 10;
	public static final int MENU_ITEM_CACHED_MEDIA = 11;

	public static final String CHAN_REDDIT = "reddit-web-reader";

	private boolean disposed;
	// Retain this exact callback until dispose(): the observable itself holds only weak references.
	private final Runnable myPostsObserver = this::refreshReplyBadge;

	private void refreshReplyBadge() {
		if (disposed) return;
		if (recyclerView.isComputingLayout()) {
			recyclerView.post(myPostsObserver);
			return;
		}
		for (int i = 0; i < content.menu.size(); i++) {
			ListItem item = content.menu.get(i);
			if (item.type == ListItem.Type.MENU && item.data == MENU_ITEM_MY_POSTS) {
				int unread = MyPostsStorage.getInstance().getUnreadCount();
				if (unread != item.badgeCount) {
					ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
					content.menu.set(i, new ListItem(item.type, item.data, item.iconResId, item.title, unread));
					dispatchAdapterDiff(previousItems);
					com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("tracked_reply_badge before="
							+ item.badgeCount + " after=" + unread);
				}
				return;
			}
		}
	}

	public static class Page implements Comparable<Page> {
		public final String chanName;
		public final String boardName;
		public final String threadNumber;
		public final String threadTitle;
		public final long createRealtime;
		public final boolean current;

		public Page(String chanName, String boardName, String threadNumber,
				String threadTitle, long createRealtime, boolean current) {
			this.chanName = chanName;
			this.boardName = boardName;
			this.threadNumber = threadNumber;
			this.threadTitle = threadTitle;
			this.createRealtime = createRealtime;
			this.current = current;
		}

		@Override
		public int compareTo(Page page) {
			return Long.compare(page.createRealtime, createRealtime);
		}
	}

	public interface Callback {
		void onSelectChan(String chanName);
		void onSelectBoard(String chanName, String boardName, boolean fromCache);
		void onSelectCombinedFeed(String feedId);
		boolean onSelectThread(String chanName, String boardName, String threadNumber, PostNumber postNumber,
				String threadTitle, boolean fromCache);
		void onClosePage(String chanName, String boardName, String threadNumber);
		void onCloseCollapsedPages(List<Page> pages);
		void onCloseAllPages();
		void onSelectRedditPage(String url);
		void onCloseRedditPage(String url);
		void onCloseAllRedditPages();
		String getCurrentRedditPageUrl();
		void onCloseCollapsedRedditPages(List<RedditPageStorage.Entry> pages);
		int onEnterNumber(int number);
		void onSelectDrawerMenuItem(int item);
		void onDraggingStateChanged(boolean dragging);
		Collection<Page> obtainDrawerPages();
		void restartApplication();
	}

	public DrawerForm(Context context, Callback callback, FragmentManager fragmentManager,
			WatcherService.Client watcherServiceClient) {
		this.context = context;
		this.callback = callback;
		this.fragmentManager = fragmentManager;
		this.watcherServiceClient = watcherServiceClient;
		content = new DrawerContentController(context, () -> this.chanName, callback,
				item -> watcherServiceClient.getCounter(item.chanName, item.boardName, item.threadNumber).deleted,
				item -> watcherServiceClient.getCounter(item.chanName, item.boardName, item.threadNumber).newCount > 0);

		ThemeEngine.Theme theme = ThemeEngine.getTheme(context);
		drawerStyle = Preferences.isNewInterfaceMotionEnabled() ? new DrawerStyle(context) : null;
		int drawerSurface = drawerStyle != null ? drawerStyle.surface : theme.card;
		int enabledColor = theme.accent;
		int disabledColor = 0xff666666;
		int unavailableColor = GraphicsUtils.mixColors(disabledColor, enabledColor & 0x7fffffff);
		watcherViewColorSet = new WatcherView.ColorSet(enabledColor, unavailableColor, disabledColor);

		recyclerView = new PaddedRecyclerView(context);
		recyclerView.setId(R.id.drawer_recycler_view);
		recyclerView.setMotionEventSplittingEnabled(false);
		recyclerView.setClipToPadding(false);
		recyclerView.setHasFixedSize(true);
		recyclerView.setEdgeEffectShift(this);
		// Drawer overscroll is not a refresh affordance, keep it from flashing accent under system bars.
		recyclerView.getEdgeEffectHandler().setColor(drawerSurface);
		recyclerView.setLayoutManager(new LinearLayoutManager(recyclerView.getContext()) {
			@Override
			public boolean requestChildRectangleOnScreen(@NonNull RecyclerView parent, @NonNull View child,
					@NonNull Rect rect, boolean immediate, boolean focusedChildVisible) {
				if (child == headerView) {
					// Keep EditText on top and don't allow LinearLayoutManager weird scrolls
					int dy = child.getTop() - parent.getPaddingTop();
					if (dy != 0) {
						if (immediate) {
							parent.scrollBy(0, dy);
						} else {
							parent.smoothScrollBy(0, dy);
						}
						return true;
					}
				}
				return false;
			}
		});
		recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
			@Override
			public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
				// Hide keyboard when list is scrolled
				if (newState == RecyclerView.SCROLL_STATE_DRAGGING) {
					View focusView = recyclerView.getFocusedChild();
					if (focusView != null) {
						focusView.clearFocus();
						hideKeyboard();
					}
				}
				applyDrawerWatcherState();
			}
		});
		setHasStableIds(true);
		recyclerView.setAdapter(this);
		DividerItemDecoration dividerItemDecoration = new DividerItemDecoration
				(recyclerView.getContext(), (c, position) -> configureDivider(c, position).translate(false),
				drawerStyle != null ? new android.graphics.drawable.ColorDrawable(drawerStyle.outline) : null);
		recyclerView.addItemDecoration(dividerItemDecoration);
		dividerItemDecoration.setAboveCallback(position -> {
			ListItem listItem = getItem(position);
			// Attach dividers to the top of sections and menus to fix decorations on dragging
			return listItem.type == ListItem.Type.SECTION || listItem.type == ListItem.Type.MENU;
		});
		recyclerView.setItemAnimator(null);
		sortableHelper = new SortableHelper<>(recyclerView, this);
		drawerIconColor = drawerStyle != null ? drawerStyle.variant : ResourceUtils.getColor(context, android.R.attr.textColorSecondary);

		float density = ResourceUtils.obtainDensity(context);
		// Keep selection controls in the drawer, not in the Activity's obscured ActionMode.
		contentView = new LinearLayout(context);
		contentView.setOrientation(LinearLayout.VERTICAL);
		if (drawerStyle != null) contentView.setBackgroundColor(drawerSurface);
		contentView.addView(recyclerView, new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
		favoriteSelectionPanel = new LinearLayout(context);
		favoriteSelectionPanel.setOrientation(LinearLayout.VERTICAL);
		favoriteSelectionPanel.setBackgroundColor(drawerSurface);
		favoriteSelectionPanel.setPadding((int) (8f * density), 0, (int) (8f * density), 0);
		favoriteSelectionPanel.setVisibility(View.GONE);
		contentView.addView(favoriteSelectionPanel, new LinearLayout.LayoutParams(
				ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
		LinearLayout selectionHeader = new LinearLayout(context);
		selectionHeader.setGravity(Gravity.CENTER_VERTICAL);
		favoriteSelectionPanel.addView(selectionHeader);
		favoriteSelectionCount = new TextView(context);
		favoriteSelectionCount.setTextColor(ResourceUtils.getColor(context, android.R.attr.textColorPrimary));
		favoriteSelectionCount.setTextSize(16);
		if (drawerStyle != null) drawerStyle.apply(favoriteSelectionCount, DrawerStyle.Role.TITLE);
		else DrawerStyle.scaleText(favoriteSelectionCount, Preferences.getDrawerTextScalePercent());
		selectionHeader.addView(favoriteSelectionCount, new LinearLayout.LayoutParams(0,
				ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		Button cancelSelection = createFavoriteSelectionButton(android.R.string.cancel);
		selectionHeader.addView(cancelSelection, new LinearLayout.LayoutParams(0,
				ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		cancelSelection.setOnClickListener(v -> finishFavoriteSelection());
		LinearLayout selectionActions = new LinearLayout(context);
		favoriteSelectionPanel.addView(selectionActions);
		Button selectAll = createFavoriteSelectionButton(R.string.select_all);
		selectionActions.addView(selectAll, new LinearLayout.LayoutParams(0,
				ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		selectAll.setOnClickListener(v -> selectAllFavoriteThreads());
		// Keep long labels out of the narrow two-column delete/select-all row.
		favoriteSelectionMove = createFavoriteSelectionButton(R.string.favorite_folder_move);
		favoriteSelectionMove.setSingleLine(false);
		favoriteSelectionMove.setVisibility(View.GONE);
		favoriteSelectionPanel.addView(favoriteSelectionMove, ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		favoriteSelectionMove.setOnClickListener(v -> {
			if (favoriteSelectionActive && content.favoriteFoldersEnabled) {
				FavoriteFolderUi.move(fragmentManager, collectSelectedFavoriteThreads());
			}
		});
		favoriteSelectionDelete = createFavoriteSelectionButton(R.string.delete);
		selectionActions.addView(favoriteSelectionDelete, new LinearLayout.LayoutParams(0,
				ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
		favoriteSelectionDelete.setOnClickListener(v -> {
			ArrayList<FavoritesStorage.FavoriteItem> selected = collectSelectedFavoriteThreads();
			if (favoriteSelectionActive && !selected.isEmpty()) showDeleteSelectedFavoritesDialog(selected);
		});

		LinearLayout headerView = new LinearLayout(context);
		headerView.setOrientation(LinearLayout.VERTICAL);
		headerView.setLayoutParams(new RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT,
				RecyclerView.LayoutParams.WRAP_CONTENT));
		this.headerView = headerView;
		if (drawerStyle != null) headerView.setBackgroundColor(drawerSurface);

		LinearLayout editTextContainer = new LinearLayout(context);
		editTextContainer.setGravity(Gravity.CENTER_VERTICAL);
		// Reset focus to parent view
		editTextContainer.setFocusableInTouchMode(true);
		headerView.addView(editTextContainer);

		searchEdit = new SafePasteEditText(context);
		searchEdit.setOnKeyListener((v, keyCode, event) -> {
			if (com.mishiranu.dashchan.widget.BackKeyPolicy.isConfirmedRelease(event)) {
				v.clearFocus();
			}
			return false;
		});
		searchEdit.setHint(context.getString(R.string.code_number_address));
		searchEdit.setOnEditorActionListener(this);
		searchEdit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
		searchEdit.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
		if (drawerStyle != null) {
			drawerStyle.apply(searchEdit, DrawerStyle.Role.THREAD);
			searchEdit.setHintTextColor(drawerStyle.variant);
		} else DrawerStyle.scaleText(searchEdit, Preferences.getDrawerTextScalePercent());

		ImageView searchIcon = new ImageView(context, null, android.R.attr.buttonBarButtonStyle);
		searchIcon.setImageResource(ResourceUtils.getResourceId(context, R.attr.iconButtonForward, 0));
		searchIcon.setImageTintList(ResourceUtils.getColorStateList(searchIcon.getContext(),
				android.R.attr.textColorPrimary));
		searchIcon.setScaleType(ImageView.ScaleType.CENTER);
		searchIcon.setOnClickListener(v -> onSearchClick());
		editTextContainer.addView(searchEdit, new LinearLayout.LayoutParams(0,
				LinearLayout.LayoutParams.WRAP_CONTENT, 1));
		editTextContainer.addView(searchIcon, (int) (40f * density), (int) (40f * density));
		editTextContainer.setPadding((int) (12f * density), (int) (8f * density), (int) (8f * density), 0);
		if (drawerStyle != null) {
			searchIcon.getLayoutParams().width = searchIcon.getLayoutParams().height = drawerStyle.dp(48);
			searchIcon.setImageTintList(ColorStateList.valueOf(drawerStyle.variant));
		}

		LinearLayout selectorContainer = new LinearLayout(context);
		this.selectorContainer = selectorContainer;
		ViewUtils.setSelectableItemBackground(selectorContainer);
		selectorContainer.setOrientation(LinearLayout.HORIZONTAL);
		selectorContainer.setGravity(Gravity.CENTER_VERTICAL);
		selectorContainer.setOnClickListener(v -> {
			hideKeyboard();
			setChanSelectMode(!chanSelectMode);
		});
		headerView.addView(selectorContainer);
		selectorContainer.setMinimumHeight((int) (40f * density));
		selectorContainer.setPadding((int) (16f * density), 0, (int) (16f * density), 0);
		((LinearLayout.LayoutParams) selectorContainer.getLayoutParams()).topMargin = (int) (4f * density);

		chanNameView = new TextView(context, null, android.R.attr.textAppearanceListItem);
		ThemeEngine.applyStyle(chanNameView);
		ViewUtils.setTextSizeScaled(chanNameView, 14);
		chanNameView.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
		if (drawerStyle != null) drawerStyle.apply(chanNameView, DrawerStyle.Role.MENU);
		else DrawerStyle.scaleText(chanNameView, Preferences.getDrawerTextScalePercent());
		selectorContainer.addView(chanNameView, new LinearLayout.LayoutParams(0,
				LinearLayout.LayoutParams.WRAP_CONTENT, 1));

		chanSelectorIcon = new ImageView(context);
		chanSelectorIcon.setImageResource(ResourceUtils.getResourceId(context, R.attr.iconButtonDropDown, 0));
		chanSelectorIcon.setImageTintList(ResourceUtils.getColorStateList(context,
				android.R.attr.textColorPrimary));
		selectorContainer.addView(chanSelectorIcon, (int) (24f * density), (int) (24f * density));
		if (drawerStyle != null) {
			selectorContainer.setMinimumHeight(drawerStyle.dp(48));
			chanSelectorIcon.setImageTintList(ColorStateList.valueOf(drawerStyle.variant));
		}
		((LinearLayout.LayoutParams) chanSelectorIcon.getLayoutParams()).gravity = Gravity.CENTER_VERTICAL
				| Gravity.END;

		LinearLayout restartView = new LinearLayout(context);
		restartView.setOrientation(LinearLayout.VERTICAL);
		this.restartView = restartView;

		TextView restartTextView = new TextView(context, null, android.R.attr.textAppearanceSmall);
		ThemeEngine.applyStyle(restartTextView);
		restartTextView.setText(R.string.new_extensions_installed__sentence);
		restartTextView.setTextColor(ResourceUtils.getColor(context, android.R.attr.textColorPrimary));
		if (drawerStyle != null) drawerStyle.apply(restartTextView, DrawerStyle.Role.THREAD);
		else DrawerStyle.scaleText(restartTextView, Preferences.getDrawerTextScalePercent());
		restartTextView.setPadding((int) (16f * density), (int) (8f * density),
				(int) (16f * density), (int) (8f * density));
		restartView.addView(restartTextView, LinearLayout.LayoutParams.MATCH_PARENT,
				LinearLayout.LayoutParams.WRAP_CONTENT);

		ViewHolder restartButtonViewHolder = createItem(ViewType.ITEM, density);
		restartButtonViewHolder.text.setText(R.string.restart);
		restartButtonViewHolder.itemView.setOnClickListener(v -> callback.restartApplication());
		restartView.addView(restartButtonViewHolder.itemView, LinearLayout.LayoutParams.MATCH_PARENT,
				LinearLayout.LayoutParams.WRAP_CONTENT);

		inputMethodManager = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
		MyPostsStorage.getInstance().getObservable().register(myPostsObserver);
		updatePreferencesWithoutConfiguration();
		updateChansWithoutConfiguration();
	}

	/** Release the owner's subscription when its Activity is destroyed, including recreation. */
	public void dispose() {
		if (disposed) return;
		disposed = true;
		MyPostsStorage.getInstance().getObservable().unregister(myPostsObserver);
	}

	private void updateConfigurationInternal(String chanName, boolean force) {
		if (chanName != null && !isSelectableChanEnabled(chanName)) {
			chanName = null;
		}
		if (chanName == null && Preferences.isRedditWebReaderEnabled() &&
				ChanManager.getInstance().getDefaultChan() == null) {
			chanName = CHAN_REDDIT;
		}
		if (!CommonUtils.equals(chanName, this.chanName) || force || content.menu.isEmpty()) {
			updateConfigurationInternal(chanName, force, createAdapterSnapshot());
		}
	}

	private void updateConfigurationInternal(String chanName, boolean force,
			ArrayList<AdapterItem> previousItems) {
		if (chanName != null && !isSelectableChanEnabled(chanName)) chanName = null;
		if (chanName == null && Preferences.isRedditWebReaderEnabled() &&
				ChanManager.getInstance().getDefaultChan() == null) chanName = CHAN_REDDIT;
		if (!CommonUtils.equals(chanName, this.chanName) || force || content.menu.isEmpty()) {
			if (!content.mergeChans && this.chanName != null && !CommonUtils.equals(chanName, this.chanName)) {
				content.folderFilter = null;
			}
			this.chanName = chanName;
			chanNameView.setText(CHAN_REDDIT.equals(chanName) ? context.getString(R.string.forum_reddit)
					: Chan.get(chanName).configuration.getTitle());
			setWatcherSiteIndicator(chanNameView, chanName);
			content.updateMenu(chanName);
			updateItems(true, true, previousItems);
		}
	}

	public void updateConfiguration(String chanName) {
		updateConfigurationInternal(chanName, false);
	}

	public View getContentView() {
		return contentView;
	}

	public View getHeaderView() {
		return headerView;
	}

	public void setChanSelectMode(boolean enabled) {
		if (chans.size() >= 2 && chanSelectMode != enabled) {
			ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
			chanSelectMode = enabled;
			chanSelectorIcon.setRotation(enabled ? 180f : 0f);
			dispatchAdapterDiff(previousItems);
			recyclerView.scrollToPosition(0);
			updateRestartViewVisibility();
		}
	}

	public boolean isChanSelectMode() {
		return chanSelectMode;
	}

	public boolean hasMultipleChans() {
		return chans.size() >= 2;
	}

	public void updateRestartViewVisibility() {
		boolean showRestartButton = !chanSelectMode && ChanManager.getInstance().isRestartRequired();
		if (this.showRestartButton != showRestartButton) {
			ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
			this.showRestartButton = showRestartButton;
			dispatchAdapterDiff(previousItems);
		}
	}

	public void updateChans() {
		ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
		updateChansWithoutConfiguration();
		updateConfigurationInternal(chanName, true, previousItems);
	}

	private void updateChansWithoutConfiguration() {
		ChanManager manager = ChanManager.getInstance();
		Iterable<Chan> availableChans = manager.getAvailableChans();
		int availableChansCount = 0;
		chans.clear();
		watcherSupportSet.clear();
		for (Chan chan : availableChans) {
			availableChansCount++;
			if (watcherServiceClient.isWatcherSupported(chan)) {
				watcherSupportSet.add(chan.name);
			}
			int icon = switch (chan.name) {
				case "aoba" -> R.drawable.ic_forum_aoba;
				case "onechan" -> R.drawable.ic_forum_1chan_ink;
				case ChanManager.BUILTIN_ONECHAN_CA_NAME -> R.drawable.ic_forum_1chan_ca;
				case "anchorchan" -> R.drawable.ic_forum_anchorchan;
				case "chan014" -> R.drawable.ic_forum_014chan;
				case "dobrochan" -> R.drawable.ic_forum_dobrochan;
				case "u18chan" -> R.drawable.ic_forum_u18chan;
				default -> 0;
			};
			String title = chan.configuration.getTitle();
			chans.add(icon != 0 ? new ListItem(ListItem.Type.CHAN, 0, icon, chan.name, null, null, title)
					: new ListItem(ListItem.Type.CHAN, 0, chan.name, null, null, title));
		}
		if (Preferences.isRedditWebReaderEnabled()) {
			availableChansCount++;
			chans.add(new ListItem(ListItem.Type.CHAN, 0, R.drawable.ic_reddit,
					CHAN_REDDIT, null, null, context.getString(R.string.forum_reddit)));
		}
		selectorContainer.setVisibility(availableChansCount >= 2 ? View.VISIBLE : View.GONE);
		if (chanSelectMode && availableChansCount <= 1) {
			chanSelectMode = false;
			chanSelectorIcon.setRotation(0f);
		}
	}

	public void updatePreferences() {
		// A section hidden through settings/restore must not strand its bulk-selection mode.
		if (favoriteSelectionActive && (!Preferences.isDrawerSectionVisible(Preferences.DrawerSection.FAVORITE_THREADS)
				|| content.favoriteFoldersEnabled != Preferences.isFavoriteFoldersEnabled())) {
			finishFavoriteSelection();
		}
		ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
		boolean redditWebReaderEnabledChanged = content.redditWebReaderEnabled != Preferences.isRedditWebReaderEnabled();
		if (updatePreferencesWithoutConfiguration()) {
			if (redditWebReaderEnabledChanged) {
				updateChansWithoutConfiguration();
			}
			updateConfigurationInternal(chanName, true, previousItems);
		}
	}

	private static boolean isSelectableChanEnabled(String chanName) {
		return CHAN_REDDIT.equals(chanName) ? Preferences.isRedditWebReaderEnabled()
				: Preferences.isChanEnabled(chanName);
	}

	@Override
	public int getEdgeEffectShift(EdgeEffectHandler.Side side) {
		int shift = recyclerView.obtainEdgeEffectShift(side);
		return side == EdgeEffectHandler.Side.TOP ? shift + headerView.getPaddingTop() : shift;
	}

	private void onItemClick(int position) {
		ListItem listItem = getItem(position);
		if (favoriteSelectionActive) {
			if (listItem.type == ListItem.Type.FAVORITE && listItem.isThreadItem()) {
				toggleFavoriteSelection(listItem);
			}
			return;
		}
		switch (listItem.type) {
			case COMBINED_FEED: {
				callback.onSelectCombinedFeed(listItem.boardName);
				break;
			}
			case PAGE:
			case FAVORITE: {
				boolean fromCache = listItem.type == ListItem.Type.PAGE;
				if (!listItem.isThreadItem()) {
					callback.onSelectBoard(listItem.chanName, listItem.boardName, fromCache);
				} else {
					callback.onSelectThread(listItem.chanName, listItem.boardName, listItem.threadNumber, null,
							listItem.title, fromCache);
				}
				break;
			}
			case REDDIT_PAGE: {
				callback.onSelectRedditPage(listItem.boardName);
				break;
			}
			case PAGES_TOGGLE: {
				content.pagesExpanded = !content.pagesExpanded;
				updateItems(true, false);
				break;
			}
			case MENU: {
				callback.onSelectDrawerMenuItem(listItem.data);
				break;
			}
			case CHAN: {
				callback.onSelectChan(listItem.chanName);
				if (drawerAlwaysVisible) {
					setChanSelectMode(false);
				}
				break;
			}
		}
	}

	private boolean onItemLongClick(ViewHolder holder) {
		int position = holder.getBindingAdapterPosition();
		if (position == RecyclerView.NO_POSITION || position >= getItemCount()) {
			return false;
		}
		ListItem listItem = getItem(position);
		if (favoriteSelectionActive) {
			if (listItem.type == ListItem.Type.FAVORITE && listItem.isThreadItem()) {
				toggleFavoriteSelection(listItem);
			}
			return true;
		}
		if (chanSelectMode) {
			sortableHelper.start(holder);
			return true;
		}
		if (listItem.type == ListItem.Type.FAVORITE && listItem.threadNumber != null &&
				FavoritesStorage.getInstance().canSortManually() && holder.isMultipleFingers()) {
			sortableHelper.start(holder);
			return true;
		}
		switch (listItem.type) {
			case PAGE:
			case FAVORITE: {
				showPageFavoriteMenu(fragmentManager, listItem.type == ListItem.Type.FAVORITE, listItem.isThreadItem(),
						listItem.chanName, listItem.boardName, listItem.threadNumber, listItem.title);
				return true;
			}
		}
		return false;
	}

	String folderFilter() {
		return content.folderFilter;
	}

	void restoreFolderFilter(String id) {
		if (content.favoriteFoldersEnabled && id != null) {
			content.folderFilter = id;
			if (content.categoriesOrder != null) updateItems(false, true);
		}
	}

	Map<String, Integer> folderCounts() {
		return content.folderCounts();
	}

	void filterFavorites(String id) {
		if (drawerItemDragging || favoriteSelectionActive || !content.favoriteFoldersEnabled) return;
		content.folderFilter = id;
		if (Preferences.isFavoriteThreadsCollapsed()) setFavoriteThreadsCollapsed(false);
		else updateItems(false, true);
	}

	private void startFavoriteSelection() {
		if (!favoriteSelectionActive && getVisibleFavoriteThreadCount() > 0) {
			ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
			favoriteSelectionActive = true;
			if (content.favoriteFoldersEnabled) {
				content.expandGroupsForSelection = true;
				content.updateDisplayedFavorites();
			}
			selectedFavoriteIds.clear();
			hideKeyboard();
			favoriteSelectionPanel.setVisibility(View.VISIBLE);
			dispatchAdapterDiff(previousItems);
			updateFavoriteSelectionPanel();
		}
	}

	private Button createFavoriteSelectionButton(int textResId) {
		Button button = new Button(context, null, android.R.attr.borderlessButtonStyle);
		button.setText(textResId);
		button.setAllCaps(false);
		button.setMinWidth(0);
		button.setMinimumWidth(0);
		button.setMinHeight((int) (48f * ResourceUtils.obtainDensity(context)));
		if (drawerStyle != null) drawerStyle.apply(button, DrawerStyle.Role.MENU);
		else DrawerStyle.scaleText(button, Preferences.getDrawerTextScalePercent());
		if (Preferences.getDrawerTextScalePercent() > Preferences.DEFAULT_TEXT_SCALE) {
			button.setSingleLine(false); button.setMaxLines(2);
		}
		return button;
	}

	void finishFavoriteSelection() {
		if (favoriteSelectionActive) {
			ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
			favoriteSelectionActive = false;
			if (content.expandGroupsForSelection) {
				content.expandGroupsForSelection = false;
				content.updateDisplayedFavorites();
			}
			selectedFavoriteIds.clear();
			favoriteSelectionPanel.setVisibility(View.GONE);
			dispatchAdapterDiff(previousItems);
			applyDrawerWatcherState();
		}
	}

	private void toggleFavoriteSelection(ListItem listItem) {
		if (!selectedFavoriteIds.add(listItem.id)) selectedFavoriteIds.remove(listItem.id);
		int position = findAdapterPosition(listItem.id);
		if (position != RecyclerView.NO_POSITION) notifyItemChanged(position);
		updateFavoriteSelectionPanel();
	}

	private int findAdapterPosition(long id) {
		for (int position = 0; position < getItemCount(); position++) {
			if (getItem(position).id == id) return position;
		}
		return RecyclerView.NO_POSITION;
	}

	private void updateFavoriteSelectionPanel() {
		if (favoriteSelectionActive) {
			favoriteSelectionCount.setText(context.getString(R.string.selected) + ": "
					+ selectedFavoriteIds.size());
			favoriteSelectionMove.setVisibility(content.favoriteFoldersEnabled ? View.VISIBLE : View.GONE);
			favoriteSelectionMove.setEnabled(!selectedFavoriteIds.isEmpty());
			favoriteSelectionDelete.setEnabled(!selectedFavoriteIds.isEmpty());
		}
	}

	private ArrayList<FavoritesStorage.FavoriteItem> collectSelectedFavoriteThreads() {
		ArrayList<FavoritesStorage.FavoriteItem> selected = new ArrayList<>();
		FavoritesStorage storage = FavoritesStorage.getInstance();
		for (ListItem listItem : content.favorites) {
			if (listItem.type == ListItem.Type.FAVORITE && listItem.isThreadItem()
					&& selectedFavoriteIds.contains(listItem.id)) {
				FavoritesStorage.FavoriteItem favoriteItem = storage.getFavorite(listItem.chanName,
						listItem.boardName, listItem.threadNumber);
				if (favoriteItem != null) selected.add(favoriteItem);
			}
		}
		return selected;
	}

	private static void showPageFavoriteMenu(FragmentManager fragmentManager, boolean isFavorite, boolean isThread,
			String chanName, String boardName, String threadNumber, String title) {
		new InstanceDialog(fragmentManager, null, provider -> {
			Context context = provider.getContext();
			// DialogMenu posts actions after dismiss. Resolve the manager while still attached.
			FragmentManager currentManager = provider.getFragmentManager();
			DialogMenu dialogMenu = new DialogMenu(provider.getContext());
			dialogMenu.add(R.string.copy_link, () -> onCopyShareLink(context, isThread, false,
					chanName, boardName, threadNumber, title));
			if (isThread) {
				dialogMenu.add(R.string.share_link, () -> onCopyShareLink(context, isThread, true,
						chanName, boardName, threadNumber, title));
			}
			if (isFavorite) {
				if (isThread && Preferences.isFavoriteFoldersEnabled()) {
					dialogMenu.add(R.string.favorite_folder_move, () -> {
						FavoritesStorage.FavoriteItem item = FavoritesStorage.getInstance()
								.getFavorite(chanName, boardName, threadNumber);
						if (item != null) FavoriteFolderUi.move(currentManager,
								Collections.singletonList(item));
					});
				}
				dialogMenu.add(R.string.remove_from_favorites, () -> FavoritesStorage.getInstance()
						.remove(chanName, boardName, threadNumber));
				if (threadNumber != null) {
					dialogMenu.add(R.string.rename, () -> showRenameFragment(currentManager,
							chanName, boardName, threadNumber, title));
				}
			} else if (!FavoritesStorage.getInstance().hasFavorite(chanName, boardName, threadNumber)) {
				dialogMenu.add(R.string.add_to_favorites, () -> {
					if (isThread) {
						FavoritesStorage.getInstance().add(chanName, boardName, threadNumber, title, true);
					} else {
						FavoritesStorage.getInstance().add(chanName, boardName);
					}
				});
			}
			return dialogMenu.create();
		});
	}

	private static void onCopyShareLink(Context context, boolean isThread, boolean share,
			String chanName, String boardName, String threadNumber, String title) {
		Chan chan = Chan.get(chanName);
		Uri uri = isThread ? chan.locator.safe(true).createThreadUri(boardName, threadNumber)
				: chan.locator.safe(true).createBoardUri(boardName, 0);
		if (uri != null) {
			if (share) {
				NavigationUtils.shareLink(context, StringUtils.isEmptyOrWhitespace(title)
						? uri.toString() : title, uri);
			} else {
				StringUtils.copyToClipboard(context, uri.toString());
			}
		}
	}

	private static void showRenameFragment(FragmentManager fragmentManager,
			String chanName, String boardName, String threadNumber, String title) {
		new InstanceDialog(fragmentManager, null, provider -> {
			Context context = provider.getContext();
			EditText editText = new SafePasteEditText(context);
			editText.setId(android.R.id.edit);
			editText.setSingleLine(false);
			editText.setHorizontallyScrolling(false);
			editText.setMinLines(1);
			editText.setMaxLines(5);
			editText.setGravity(Gravity.TOP | Gravity.START);
			editText.setText(title);
			editText.setSelection(editText.length());
			LinearLayout linearLayout = new LinearLayout(context);
			linearLayout.setOrientation(LinearLayout.HORIZONTAL);
			linearLayout.addView(editText, LinearLayout.LayoutParams.MATCH_PARENT,
					LinearLayout.LayoutParams.WRAP_CONTENT);
			int padding = context.getResources().getDimensionPixelSize(R.dimen
					.dialog_padding_view);
			if (!InterfaceAppearance.isEnabled(context)) {
				linearLayout.setPadding(padding, padding, padding, padding);
			}
			AlertDialog dialog = MotionDialogBuilder.standard(context)
					.setInputView(linearLayout).setTitle(R.string.rename)
					.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(android.R.string.ok, (d, which) -> {
						String newTitle = editText.getText().toString();
						FavoritesStorage.getInstance().updateTitle(chanName, boardName, threadNumber, newTitle, true);
					}).create();
			dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
			return dialog;
		});
	}

	@Override
	public void onDrawerSlide(@NonNull View drawerView, float slideOffset) {}

	@Override
	public void onDrawerOpened(@NonNull View drawerView) {
		drawerOpened = true;
		drawerPrewarmed = true;
		refreshReplyBadge();
		applyDrawerWatcherState();
	}

	@Override
	public void onDrawerClosed(@NonNull View drawerView) {
		drawerOpened = false;
		finishFavoriteSelection();
		setWatcherProgressAnimationsEnabled(false);
		hideKeyboard();
		setChanSelectMode(false);
		if (content.pagesExpanded && content.collapseLongOpenThreadsEnabled) {
			content.pagesExpanded = false;
			updateItems(true, false);
		}
	}

	@Override
	public void onDrawerStateChanged(int newState) {
		drawerState = newState;
		applyDrawerWatcherState();
	}

	public void setDrawerAlwaysVisible(boolean alwaysVisible) {
		if (drawerAlwaysVisible != alwaysVisible) {
			drawerAlwaysVisible = alwaysVisible;
			if (alwaysVisible) {
				drawerPrewarmed = true;
			}
			applyDrawerWatcherState();
		}
	}

	private boolean canApplyWatcherUpdates() {
		return !drawerItemDragging && !favoriteSelectionActive
				&& (drawerStyle == null || hostResumed)
				&& recyclerView.getScrollState() == RecyclerView.SCROLL_STATE_IDLE
				&& drawerState == DrawerLayout.STATE_IDLE && (drawerOpened || drawerAlwaysVisible);
	}

	public void setHostResumed(boolean resumed) {
		hostResumed = resumed;
		applyDrawerWatcherState();
	}

	private void applyDrawerWatcherState() {
		boolean active = canApplyWatcherUpdates();
		if (active) {
			flushPendingWatcherUpdates();
		}
		setWatcherProgressAnimationsEnabled(active);
	}

	private void setWatcherProgressAnimationsEnabled(boolean enabled) {
		int childCount = recyclerView.getChildCount();
		for (int i = 0; i < childCount; i++) {
			RecyclerView.ViewHolder holder = recyclerView.getChildViewHolder(recyclerView.getChildAt(i));
			if (holder instanceof ViewHolder) {
				WatcherView watcher = ((ViewHolder) holder).watcher;
				if (watcher != null) {
					watcher.setProgressAnimationEnabled(enabled);
				}
			}
		}
	}

	private void clearTextAndHideKeyboard() {
		searchEdit.setText(null);
		hideKeyboard();
	}

	private void hideKeyboard() {
		searchEdit.clearFocus();
		if (inputMethodManager != null) {
			inputMethodManager.hideSoftInputFromWindow(searchEdit.getWindowToken(), 0);
		}
	}

	private static final Pattern PATTERN_NAVIGATION_BOARD_THREAD = Pattern.compile("([\\w_-]+) (\\d+)");
	private static final Pattern PATTERN_NAVIGATION_BOARD = Pattern.compile("/?([\\w_-]+)");
	private static final Pattern PATTERN_NAVIGATION_THREAD = Pattern.compile("#(\\d+)");

	private void onSearchClick() {
		String text = searchEdit.getText().toString().trim();
		int number = -1;
		try {
			number = Integer.parseInt(text);
		} catch (NumberFormatException e) {
			// Not a number, ignore exception
		}
		if (number >= 0) {
			int result = callback.onEnterNumber(number);
			if (FlagUtils.get(result, RESULT_SUCCESS)) {
				clearTextAndHideKeyboard();
				return;
			}
			if (FlagUtils.get(result, RESULT_REMOVE_ERROR_MESSAGE)) {
				return;
			}
		} else {
			{
				String boardName = null;
				String threadNumber = null;
				Matcher matcher = PATTERN_NAVIGATION_BOARD_THREAD.matcher(text);
				if (matcher.matches()) {
					boardName = matcher.group(1);
					threadNumber = matcher.group(2);
				} else {
					matcher = PATTERN_NAVIGATION_BOARD.matcher(text);
					if (matcher.matches()) {
						boardName = matcher.group(1);
					} else {
						matcher = PATTERN_NAVIGATION_THREAD.matcher(text);
						if (matcher.matches()) {
							threadNumber = matcher.group(1);
						}
					}
				}
				if (boardName != null || threadNumber != null) {
					boolean success;
					if (threadNumber == null) {
						if (chanName != null) {
							Chan selectedChan = Chan.get(chanName);
							if (selectedChan.name != null) {
								boardName = selectedChan.locator.safe(false).normalizeUserBoardName(boardName);
							}
						}
						callback.onSelectBoard(chanName, boardName, false);
						success = true;
					} else {
						success = callback.onSelectThread(chanName, boardName, threadNumber, null, null, false);
					}
					if (success) {
						clearTextAndHideKeyboard();
						return;
					}
				}
			}
			Uri uri = Uri.parse(text);
			Chan chan = Chan.getPreferred(null, uri);
			if (chan.name != null) {
				boolean success = false;
				String boardName = null;
				String threadNumber = null;
				PostNumber postNumber = null;
				if (chan.locator.safe(false).isThreadUri(uri)) {
					boardName = chan.locator.safe(false).getBoardName(uri);
					threadNumber = chan.locator.safe(false).getThreadNumber(uri);
					postNumber = chan.locator.safe(false).getPostNumber(uri);
					success = true;
				} else if (chan.locator.safe(false).isBoardUri(uri)) {
					boardName = chan.locator.safe(false).getBoardName(uri);
					threadNumber = null;
					postNumber = null;
					success = true;
				}
				if (success) {
					if (threadNumber == null) {
						callback.onSelectBoard(chan.name, boardName, false);
					} else {
						callback.onSelectThread(chan.name, boardName, threadNumber, postNumber, null, false);
					}
					clearTextAndHideKeyboard();
					return;
				}
			}
		}
		if (text.isEmpty()) {
			SearchHelpFormat searchHelpFormat = null;
			if (chanName != null) {
				Chan chan = Chan.get(chanName);
				if (chan.name != null && !chan.configuration.getOption(ChanConfiguration.OPTION_SINGLE_BOARD_MODE)) {
					searchHelpFormat = SearchHelpFormat.obtain(chan, false);
				}
			}
			if (searchHelpFormat == null) {
				for (Chan chan : ChanManager.getInstance().getAvailableChans()) {
					if (!chan.configuration.getOption(ChanConfiguration.OPTION_SINGLE_BOARD_MODE)) {
						searchHelpFormat = SearchHelpFormat.obtain(chan, false);
						if (searchHelpFormat != null) {
							break;
						}
					}
				}
			}
			if (searchHelpFormat == null) {
				for (Chan chan : ChanManager.getInstance().getAvailableChans()) {
					if (chan.configuration.getOption(ChanConfiguration.OPTION_SINGLE_BOARD_MODE)) {
						searchHelpFormat = SearchHelpFormat.obtain(chan, true);
						if (searchHelpFormat != null) {
							break;
						}
					}
				}
			}
			if (searchHelpFormat == null) {
				searchHelpFormat = new SearchHelpFormat("mobi", "307707", "https://2ch.hk/mobi/res/307707.html");
			}
			showSearchHelp(fragmentManager, searchHelpFormat);
			return;
		}
		ClickableToast.show(R.string.enter_valid_data);
	}

	@Override
	public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
		onSearchClick();
		return true;
	}

	private static class SearchHelpFormat {
		public final String boardName;
		public final String threadNumber;
		public final String threadUrl;

		public SearchHelpFormat(String boardName, String threadNumber, String threadUrl) {
			this.boardName = boardName;
			this.threadNumber = threadNumber;
			this.threadUrl = threadUrl;
		}

		public static SearchHelpFormat obtain(Chan chan, boolean allowEmptyBoardName) {
			String boardName = Preferences.getDefaultBoardName(chan);
			if (boardName == null) {
				ArrayList<FavoritesStorage.FavoriteItem> favoriteItems = FavoritesStorage
						.getInstance().getBoards(chan.name);
				if (!favoriteItems.isEmpty()) {
					boardName = favoriteItems.get(0).boardName;
				}
			}
			if (boardName == null) {
				if (allowEmptyBoardName) {
					boardName = "b";
				} else {
					return null;
				}
			}
			String threadNumber = null;
			ArrayList<FavoritesStorage.FavoriteItem> favoriteItems = FavoritesStorage
					.getInstance().getThreads(chan.name);
			if (!favoriteItems.isEmpty()) {
				threadNumber = favoriteItems.get(0).threadNumber;
			}
			if (threadNumber == null) {
				return null;
			}
			Uri uri = chan.locator.safe(false).createThreadUri(boardName, threadNumber);
			if (uri == null) {
				return null;
			}
			return new SearchHelpFormat(boardName, threadNumber, uri.toString());
		}
	}

	private static void showSearchHelp(FragmentManager fragmentManager, SearchHelpFormat searchHelpFormat) {
		new InstanceDialog(fragmentManager, null, provider -> {
			Context context = provider.getContext();
			String html = IOUtils.readRawResourceString(context.getResources(), R.raw.markup_drawer_search)
					.replace("__REPLACE_BOARD_NAME__", searchHelpFormat.boardName)
					.replace("__REPLACE_THREAD_NUMBER__", searchHelpFormat.threadNumber)
					.replace("__REPLACE_THREAD_URL__", searchHelpFormat.threadUrl);
			return new MessageDialog.Builder(context)
					.setTitle(R.string.code_number_address)
					.setMessage(BUILDER_SEARCH_HELP.fromHtmlReduced(html))
					.setPositiveButton(android.R.string.ok, null)
					.create();
		});
	}

	private static final ChanMarkup.MarkupBuilder BUILDER_SEARCH_HELP = new ChanMarkup.MarkupBuilder(markup -> {
		markup.addTag("h1", ChanMarkup.TAG_BOLD);
		markup.addTag("u", ChanMarkup.TAG_UNDERLINE);
	});

	public void updateItems(boolean pages, boolean favorites) {
		if (pages || favorites) com.mishiranu.dashchan.content.DataRetention.threadCacheChanged();
		updateItems(pages, favorites, createAdapterSnapshot());
	}
	private void updateItems(boolean pages, boolean favorites, ArrayList<AdapterItem> previousItems) {
		content.updateItems(pages, favorites);
		if (favorites) reconcileFavoriteSelection();
		dispatchAdapterDiff(previousItems);
	}
	private void reconcileFavoriteSelection() {
		if (!favoriteSelectionActive) return;
		HashSet<Long> visibleIds = new HashSet<>();
		for (ListItem item : content.favorites) {
			if (item.type == ListItem.Type.FAVORITE && item.isThreadItem()) visibleIds.add(item.id);
		}
		selectedFavoriteIds.retainAll(visibleIds);
		updateFavoriteSelectionPanel();
	}
	private boolean updatePreferencesWithoutConfiguration() { return content.updatePreferencesWithoutConfiguration(); }
	private int getVisibleFavoriteThreadCount() { return content.getVisibleFavoriteThreadCount(); }
	private void updateDisplayedFavorites() { content.updateDisplayedFavorites(); }
	private void rebuildOrderedDrawerItems() { content.rebuildOrderedDrawerItems(); }
	private boolean isFavoriteThreadHidden(FavoritesStorage.FavoriteItem item) { return content.isFavoriteThreadHidden(item); }
	private boolean removeFavoriteThreadFromList(String chanName, String boardName, String threadNumber) {
		return content.removeFavoriteThreadFromList(chanName, boardName, threadNumber);
	}

	private String formatBoardThreadTitle(String itemChanName, boolean threadItem, String boardName,
			String threadNumber, String title) {
		if (threadItem) {
			if (!StringUtils.isEmptyOrWhitespace(title)) {
				return title;
			} else {
				return StringUtils.formatThreadTitle(itemChanName, boardName, threadNumber);
			}
		} else {
			return Chan.get(itemChanName).configuration.formatBoardTitle(boardName, title);
		}
	}

	private final View.OnClickListener closeButtonListener = new View.OnClickListener() {
		@Override
		public void onClick(View v) {
			ListItem listItem = getItemFromChild(v);
			if (listItem != null) {
				if (listItem.type == ListItem.Type.PAGE) {
					callback.onClosePage(listItem.chanName, listItem.boardName, listItem.threadNumber);
				} else if (listItem.type == ListItem.Type.REDDIT_PAGE) {
					callback.onCloseRedditPage(listItem.boardName);
				} else if (listItem.type == ListItem.Type.PAGES_TOGGLE && listItem.data == 0
						&& (!content.collapsedPages.isEmpty() || !content.collapsedRedditPages.isEmpty())) {
					// Freeze the exact hidden set; never close newly opened or visible pages.
					ArrayList<Page> targets = new ArrayList<>(content.collapsedPages);
					ArrayList<RedditPageStorage.Entry> redditTargets = new ArrayList<>(content.collapsedRedditPages);
					new InstanceDialog(fragmentManager, null, provider -> new MessageDialog.Builder(provider.getContext())
							.setTitle(R.string.close_remaining_threads)
							.setMessage(provider.getContext().getString(
									R.string.close_remaining_threads_confirmation__format,
									targets.size() + redditTargets.size()))
							.setNegativeButton(android.R.string.cancel, null)
							.setPositiveButton(R.string.close_threads, (dialog, which) -> {
								if (!redditTargets.isEmpty()) callback.onCloseCollapsedRedditPages(redditTargets);
								else callback.onCloseCollapsedPages(targets);
							})
							.create());
				}
			}
		}
	};

	static final int SECTION_ACTION_CLOSE_ALL = 0;
	static final int SECTION_ACTION_FAVORITES_MENU = 1;
	static final int SECTION_ACTION_COMBINED_FEEDS_SETTINGS = 2;
	static final int SECTION_ACTION_CLOSE_ALL_REDDIT = 3;

	private static final int FAVORITES_MENU_REFRESH = 1;
	private static final int FAVORITES_MENU_CLEAR_DELETED = 2;
	private static final int FAVORITES_MENU_HIDE_DELETED = 3;
	private static final int FAVORITES_MENU_FOLDERS = 4;
	private static final int FAVORITES_MENU_SELECT = 5;

	private void setFavoriteThreadsCollapsed(boolean collapsed) {
		finishFavoriteSelection();
		Preferences.setFavoriteThreadsCollapsed(collapsed);
		updateItems(false, true);
	}

	private final View.OnClickListener sectionButtonListener = new View.OnClickListener() {
		@Override
		public void onClick(View v) {
			ListItem listItem = getItemFromChild(v);
			if (listItem != null && listItem.type == ListItem.Type.SECTION) {
					switch (listItem.data) {
					case SECTION_ACTION_COMBINED_FEEDS_SETTINGS: {
						callback.onSelectDrawerMenuItem(MENU_ITEM_COMBINED_FEEDS);
						break;
					}
					case SECTION_ACTION_CLOSE_ALL: {
						callback.onCloseAllPages();
						break;
					}
					case SECTION_ACTION_CLOSE_ALL_REDDIT: {
						callback.onCloseAllRedditPages();
						break;
					}
					case SECTION_ACTION_FAVORITES_MENU: {
						boolean hasEnabled = false;
						ArrayList<FavoritesStorage.FavoriteItem> deleteFavoriteItems = new ArrayList<>();
						FavoritesStorage favoritesStorage = FavoritesStorage.getInstance();
						if (content.favoriteFoldersEnabled) {
							for (FavoritesStorage.FavoriteItem favorite : favoritesStorage.getThreads(content.mergeChans ? null : chanName)) {
								if (Chan.get(favorite.chanName).name == null) continue;
								hasEnabled |= favorite.watcherEnabled;
								if (FavoriteFolders.matches(content.folderFilter, favorite.getFolderId())
										&& watcherServiceClient.getCounter(favorite.chanName, favorite.boardName, favorite.threadNumber).deleted) {
									deleteFavoriteItems.add(favorite);
								}
							}
						} else for (ListItem itListItem : content.favorites) {
							if (itListItem.isThreadItem()) {
								FavoritesStorage.FavoriteItem favoriteItem = favoritesStorage.getFavorite
										(itListItem.chanName, itListItem.boardName, itListItem.threadNumber);
								if (favoriteItem != null) {
									hasEnabled |= favoriteItem.watcherEnabled;
									if (getCounter(itListItem).deleted) {
										deleteFavoriteItems.add(favoriteItem);
									}
								}
							}
						}
						int resId = ResourceUtils.getResourceId(context, android.R.attr.popupTheme, 0);
						Context context = v.getContext();
						Context popupContext = resId != 0 ? new ContextThemeWrapper(context, resId) : context;
						PopupMenu popupMenu = new PopupMenu(com.mishiranu.dashchan.widget.SurfaceMotion.popupContext(popupContext), v, Gravity.END, 0,
								com.mishiranu.dashchan.widget.SurfaceMotion.popupStyle(R.style.Widget_OverlapPopupMenu));
						popupMenu.getMenu().add(0, FAVORITES_MENU_REFRESH, 0, R.string.refresh)
								.setEnabled(hasEnabled);
						popupMenu.getMenu().add(0, FAVORITES_MENU_CLEAR_DELETED, 0, R.string.clear_deleted)
								.setEnabled(!deleteFavoriteItems.isEmpty());
						popupMenu.getMenu().add(0, FAVORITES_MENU_HIDE_DELETED, 0,
								Preferences.isFavoritesHidedDeleted()
										? R.string.favorites_show_deleted : R.string.favorites_hide_deleted);
						popupMenu.getMenu().add(0, FAVORITES_MENU_FOLDERS, 0, R.string.favorite_folders)
								.setEnabled(!favoriteSelectionActive && !drawerItemDragging);
						popupMenu.getMenu().add(0, FAVORITES_MENU_SELECT, 0, R.string.select_threads)
								.setEnabled(getVisibleFavoriteThreadCount() > 0);
						popupMenu.setOnMenuItemClickListener(item -> {
							switch (item.getItemId()) {
								case FAVORITES_MENU_REFRESH: {
									if (content.mergeChans) {
										watcherServiceClient.refreshAll(null);
									} else if (chanName != null) {
										watcherServiceClient.refreshAll(chanName);
									}
									return true;
								}
								case FAVORITES_MENU_CLEAR_DELETED: {
									StringBuilder builder = new StringBuilder(context
											.getString(R.string.threads_will_be_deleted__sentence));
									builder.append("\n");
									for (FavoritesStorage.FavoriteItem favoriteItem : deleteFavoriteItems) {
										builder.append("\n\u2022 ").append(formatBoardThreadTitle(favoriteItem.chanName,
												true, favoriteItem.boardName, favoriteItem.threadNumber, favoriteItem.title));
									}
									showDeleteFavoritesDialog(fragmentManager, builder, deleteFavoriteItems);
									return true;
								}
								case FAVORITES_MENU_HIDE_DELETED: {
									Preferences.setFavoritesHideDeleted(!Preferences.isFavoritesHidedDeleted());
									updateItems(false, true);
									return true;
								}
								case FAVORITES_MENU_FOLDERS: {
									FavoriteFolderUi.open(fragmentManager);
									return true;
								}
								case FAVORITES_MENU_SELECT: {
									if (Preferences.isFavoriteThreadsCollapsed()) setFavoriteThreadsCollapsed(false);
									startFavoriteSelection();
									return true;
								}
							}
							return false;
						});
						popupMenu.show();
						break;
					}
				}
			}
		}
	};

	private void selectAllFavoriteThreads() {
		if (!favoriteSelectionActive) return;
		ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
		selectedFavoriteIds.clear();
		for (ListItem listItem : content.favorites) {
			if (listItem.type == ListItem.Type.FAVORITE && listItem.isThreadItem()) {
				selectedFavoriteIds.add(listItem.id);
			}
		}
		dispatchAdapterDiff(previousItems);
		updateFavoriteSelectionPanel();
	}

	private void showDeleteSelectedFavoritesDialog(ArrayList<FavoritesStorage.FavoriteItem> selected) {
		new InstanceDialog(fragmentManager, null, provider -> new MessageDialog.Builder(provider.getContext())
				.setMessage(provider.getContext().getResources().getQuantityString(
						R.plurals.favorites_remove_selected_confirmation__format,
						selected.size(), selected.size()))
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(R.string.delete, (dialog, which) -> {
					// Finish first so synchronous storage observers see normal, unselected rows.
					finishFavoriteSelection();
					FavoritesStorage.getInstance().remove(selected);
				})
				.create());
	}

	private static void showDeleteFavoritesDialog(FragmentManager fragmentManager,
			CharSequence message, List<FavoritesStorage.FavoriteItem> deleteFavoriteItems) {
		new InstanceDialog(fragmentManager, null, provider -> new MessageDialog
				.Builder(provider.getContext())
				.setMessage(message)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(android.R.string.ok, (d, which) -> {
					FavoritesStorage.getInstance().remove(deleteFavoriteItems);
				})
				.create());
	}

	private enum ViewType {
		HEADER(false, false, false),
		RESTART(false, false, false),
		SECTION(false, false, false),
		SECTION_BUTTON(true, false, false),
		ITEM(false, false, false),
		ITEM_ICON(true, false, false),
		WATCHER(false, true, false),
		WATCHER_ICON(true, true, false),
		CLOSEABLE(false, false, true),
		CLOSEABLE_ICON(true, false, true),
		FOLDER_FILTER(false, false, false);

		public final boolean icon;
		public final boolean watcher;
		public final boolean closeable;

		ViewType(boolean icon, boolean watcher, boolean closeable) {
			this.icon = icon;
			this.watcher = watcher;
			this.closeable = closeable;
		}
	}

	@Override
	public int getItemViewType(int position) {
		ListItem listItem = getItem(position);
		ViewType viewType;
		switch (listItem.type) {
			case FOLDER_FILTER: {
				viewType = ViewType.FOLDER_FILTER;
				break;
			}
			case HEADER: {
				viewType = ViewType.HEADER;
				break;
			}
			case RESTART: {
				viewType = ViewType.RESTART;
				break;
			}
			case SECTION: {
				viewType = listItem.iconChan || listItem.iconResId != 0
						? ViewType.SECTION_BUTTON : ViewType.SECTION;
				break;
			}
			case FAVORITE_GROUP: {
				viewType = ViewType.SECTION;
				break;
			}
			case COMBINED_FEED: {
				viewType = ViewType.ITEM;
				break;
			}
			case PAGE: {
				viewType = content.mergeChans ? ViewType.CLOSEABLE_ICON : ViewType.CLOSEABLE;
				break;
			}
			case REDDIT_PAGE: {
				viewType = ViewType.CLOSEABLE;
				break;
			}
			case PAGES_TOGGLE: {
				viewType = listItem.data == 0 ? ViewType.CLOSEABLE_ICON : ViewType.ITEM_ICON;
				break;
			}
			case FAVORITE: {
				if (listItem.threadNumber != null) {
					boolean watcherSupported = watcherSupportSet.contains(listItem.chanName);
					if (content.mergeChans) {
						viewType = watcherSupported ? ViewType.WATCHER_ICON : ViewType.ITEM_ICON;
					} else {
						viewType = watcherSupported ? ViewType.WATCHER : ViewType.ITEM;
					}
				} else {
					viewType = content.mergeChans ? ViewType.ITEM_ICON : ViewType.ITEM;
				}
				break;
			}
			case MENU: {
				viewType = ViewType.ITEM_ICON;
				break;
			}
			case CHAN: {
				viewType = ViewType.ITEM_ICON;
				break;
			}
			default: {
				throw new IllegalStateException();
			}
		}
		return viewType.ordinal();
	}

	private static class AdapterItem {
		public final ListItem listItem;
		public final int viewType;
		public final boolean selected;
		public final boolean selectionActive;

		public AdapterItem(ListItem listItem, int viewType, boolean selected, boolean selectionActive) {
			this.listItem = listItem;
			this.viewType = viewType;
			this.selected = selected;
			this.selectionActive = selectionActive;
		}

		public boolean contentEquals(AdapterItem other) {
			return other != null && viewType == other.viewType && selected == other.selected &&
					selectionActive == other.selectionActive &&
					listItem.contentEquals(other.listItem);
		}
	}

	private ArrayList<AdapterItem> createAdapterSnapshot() {
		if (content.categoriesOrder == null) {
			return null;
		}
		int count = getItemCount();
		ArrayList<AdapterItem> items = new ArrayList<>(count);
		for (int position = 0; position < count; position++) {
			ListItem listItem = getItem(position);
			boolean selected = favoriteSelectionActive && selectedFavoriteIds.contains(listItem.id);
			// Unchecked rows also change appearance and interaction when selection starts or ends.
			items.add(new AdapterItem(listItem, getItemViewType(position), selected, favoriteSelectionActive));
		}
		return items;
	}

	private void dispatchAdapterDiff(ArrayList<AdapterItem> previousItems) {
		rebuildOrderedDrawerItems();
		if (previousItems == null) {
			notifyDataSetChanged();
			scheduleDrawerPrewarm();
			return;
		}
		ArrayList<AdapterItem> currentItems = createAdapterSnapshot();
		if (currentItems == null) {
			notifyDataSetChanged();
			scheduleDrawerPrewarm();
			return;
		}
		Trace.beginSection("DrawerForm#calculateDiff");
		try {
			DiffUtil.DiffResult result;
			try (AuditDiagnostics.Scope scope = AuditDiagnostics.begin("Audit/Diff/drawer/calculate")
					.sizes(previousItems.size(), currentItems.size())) {
				result = DiffUtil.calculateDiff(new DiffUtil.Callback() {
					@Override
					public int getOldListSize() {
						return previousItems.size();
					}

					@Override
					public int getNewListSize() {
						return currentItems.size();
					}

					@Override
					public boolean areItemsTheSame(int oldItemPosition, int newItemPosition) {
						return previousItems.get(oldItemPosition).listItem.id ==
								currentItems.get(newItemPosition).listItem.id;
					}

					@Override
					public boolean areContentsTheSame(int oldItemPosition, int newItemPosition) {
						return previousItems.get(oldItemPosition).contentEquals(currentItems.get(newItemPosition));
					}
				}, false);
				scope.result("ok");
			}
			try (AuditDiagnostics.Scope scope = AuditDiagnostics.begin("Audit/Diff/drawer/dispatch")
					.sizes(previousItems.size(), currentItems.size())) {
				result.dispatchUpdatesTo(this);
				scope.result("ok");
			}
		} finally {
			Trace.endSection();
		}
		scheduleDrawerPrewarm();
	}

	private void scheduleDrawerPrewarm() {
		if (drawerPrewarmed || drawerPrewarmScheduled || content.categoriesOrder == null) {
			return;
		}
		drawerPrewarmScheduled = true;
		drawerPrewarmViewTypes = null;
		drawerPrewarmViewTypeIndex = 0;
		// RecyclerView otherwise creates every visible drawer row during the first opening animation. Create
		// only one holder per idle opportunity so prewarming itself cannot become a long UI-thread stall.
		Looper.myQueue().addIdleHandler(this::prewarmNextDrawerHolder);
	}

	private boolean prewarmNextDrawerHolder() {
		if (drawerOpened || drawerAlwaysVisible || drawerState != DrawerLayout.STATE_IDLE || drawerPrewarmed) {
			drawerPrewarmScheduled = false;
			drawerPrewarmViewTypes = null;
			return false;
		}
		if (drawerPrewarmViewTypes == null) {
			int count = Math.min(getItemCount(), PREWARM_ITEM_COUNT);
			int[] viewTypes = new int[count];
			int viewTypesCount = 0;
			int[] typeCounts = new int[ViewType.values().length];
			for (int position = 0; position < count; position++) {
				int viewType = getItemViewType(position);
				ViewType type = ViewType.values()[viewType];
				if (type != ViewType.HEADER && type != ViewType.RESTART) {
					viewTypes[viewTypesCount++] = viewType;
					typeCounts[viewType]++;
				}
			}
			drawerPrewarmViewTypes = Arrays.copyOf(viewTypes, viewTypesCount);
			RecyclerView.RecycledViewPool pool = recyclerView.getRecycledViewPool();
			for (int viewType = 0; viewType < typeCounts.length; viewType++) {
				if (typeCounts[viewType] > 0) {
					pool.setMaxRecycledViews(viewType, Math.max(5, typeCounts[viewType]));
				}
			}
		}
		if (drawerPrewarmViewTypeIndex >= drawerPrewarmViewTypes.length) {
			drawerPrewarmed = true;
			drawerPrewarmScheduled = false;
			drawerPrewarmViewTypes = null;
			return false;
		}
		Trace.beginSection("DrawerForm#prewarmHolder");
		try {
			RecyclerView.RecycledViewPool pool = recyclerView.getRecycledViewPool();
			int viewType = drawerPrewarmViewTypes[drawerPrewarmViewTypeIndex++];
			pool.putRecycledView(createViewHolder(recyclerView, viewType));
		} finally {
			Trace.endSection();
		}
		return true;
	}

	@Override
	public int getItemCount() {
		int count = showRestartButton ? 2 : 1;
		if (chanSelectMode) {
			count += chans.size();
		} else {
			count += content.orderedDrawerItems.size();
		}
		return count;
	}

	private ListItem getItem(int position) {
		if (position == 0) {
			return ListItem.HEADER;
		}
		position--;
		if (showRestartButton) {
			if (position == 0) {
				return ListItem.RESTART;
			}
			position--;
		}
		if (position >= 0) {
			if (chanSelectMode) {
				if (position < chans.size()) {
					return chans.get(position);
				}
			} else {
				if (position < content.orderedDrawerItems.size()) {
					return content.orderedDrawerItems.get(position);
				}
			}
		}
		throw new IndexOutOfBoundsException();
	}

	@Override
	public long getItemId(int position) {
		return getItem(position).id;
	}

	private TextView makeCommonTextView(boolean section) {
		TextView textView = new TextView(context, null, android.R.attr.textAppearanceListItem);
		ThemeEngine.applyStyle(textView);
		ViewUtils.setTextSizeScaled(textView, 14);
		textView.setGravity(Gravity.CENTER_VERTICAL);
		textView.setEllipsize(TextUtils.TruncateAt.END);
		textView.setSingleLine(true);
		textView.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
		if (drawerStyle != null) {
			drawerStyle.apply(textView, section ? DrawerStyle.Role.GROUP : DrawerStyle.Role.MENU);
			return textView;
		}
		DrawerStyle.scaleText(textView, Preferences.getDrawerTextScalePercent());
		int color = textView.getTextColors().getDefaultColor();
		if (section) {
			color &= 0x5effffff;
		} else {
			color &= 0xddffffff;
		}
		textView.setTextColor(color);
		return textView;
	}

	private ViewHolder createItem(ViewType viewType, float density) {
		// Row/touch size is separate from the watcher's intrinsic decorative capsule.
		int size = drawerStyle != null ? drawerStyle.rowHeight : DrawerStyle.minimumRowHeight(context);
		int actionWidth = (int) (48f * density);
		LinearLayout linearLayout = drawerStyle != null ? new DrawerItemLayout(context, drawerStyle)
				: Preferences.getDrawerTextScalePercent() != Preferences.DEFAULT_TEXT_SCALE
						? new DrawerItemLayout(context, size) : new LinearLayout(context);
		linearLayout.setOrientation(LinearLayout.HORIZONTAL);
		linearLayout.setGravity(Gravity.CENTER_VERTICAL);
		CheckBox selectionView = ScopeCheckBox.createDrawerSelection(context);
		ScopeCheckBox.attachDrawerSelection(linearLayout, selectionView);
		selectionView.setVisibility(View.GONE);
		linearLayout.addView(selectionView, actionWidth, size);
		ImageView iconView = null;
		if (viewType.icon) {
			iconView = new ImageView(context);
			iconView.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
			linearLayout.addView(iconView, (int) (24f * density), size);
			iconView.setImageTintList(ColorStateList.valueOf(drawerIconColor));
		}
		TextView textView = makeCommonTextView(false);
		// A density floor, not a fixed ceiling: large fonts/two-line labels may grow.
		textView.setMinHeight(size); textView.setMinimumHeight(size);
		linearLayout.addView(textView, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
		TextView badgeView = makeCommonTextView(false);
		badgeView.setGravity(Gravity.CENTER);
		badgeView.setVisibility(View.GONE);
		badgeView.setPadding((int) (8f * density), 0, (int) (16f * density), 0);
		linearLayout.addView(badgeView, LinearLayout.LayoutParams.WRAP_CONTENT, size);
		WatcherView watcherView = null;
		View trailingAction = null;
		if (viewType.watcher) {
			watcherView = new WatcherView(context, watcherViewColorSet, drawerStyle);
			watcherView.setOnClickListener(watcherClickListener);
			watcherView.setOnRefreshClickListener(watcherRefreshClickListener);
			linearLayout.addView(watcherView, drawerStyle != null ? drawerStyle.chipWidth
					: LinearLayout.LayoutParams.WRAP_CONTENT, size);
			trailingAction = watcherView;
		}
		if (!viewType.watcher && viewType.closeable) {
			ImageView closeView = new ImageView(context);
			closeView.setScaleType(ImageView.ScaleType.CENTER);
			closeView.setImageResource(ResourceUtils.getResourceId(context, R.attr.iconButtonCancel, 0));
			closeView.setImageTintList(ResourceUtils.getColorStateList(closeView.getContext(),
					android.R.attr.textColorPrimary));
			closeView.setBackgroundResource(ResourceUtils.getResourceId(context,
					android.R.attr.borderlessButtonStyle, android.R.attr.background, 0));
			linearLayout.addView(closeView, actionWidth, size);
			closeView.setOnClickListener(closeButtonListener);
			closeView.setContentDescription(context.getString(R.string.close));
			trailingAction = closeView;
			if (drawerStyle != null) {
				closeView.setPadding(drawerStyle.dp(12), drawerStyle.dp(6), drawerStyle.dp(12), drawerStyle.dp(6));
				closeView.setScaleType(ImageView.ScaleType.FIT_CENTER);
				closeView.setImageTintList(ColorStateList.valueOf(drawerStyle.variant));
			}
		}
		int layoutLeftDp = 0;
		int layoutRightDp = 0;
		int textLeftDp;
		int textRightDp;
		textLeftDp = 16;
		textRightDp = 16;
		if (viewType.icon) {
			layoutLeftDp = 16;
			textLeftDp = 32;
		}
		if (viewType.watcher || viewType.closeable) {
			layoutRightDp = 4;
			textRightDp = 8;
		}
		linearLayout.setPadding((int) (layoutLeftDp * density), 0, (int) (layoutRightDp * density), 0);
		textView.setPadding((int) (textLeftDp * density), 0, (int) (textRightDp * density), 0);
		if (drawerStyle != null) {
			if (viewType.watcher) layoutRightDp = DrawerStyle.THREAD_END;
			linearLayout.setPaddingRelative(drawerStyle.dp(16), 0, drawerStyle.dp(layoutRightDp), 0);
			textView.setMinHeight(0); textView.setMinimumHeight(0);
			textView.setPaddingRelative(0, 0, drawerStyle.dp(textRightDp), 0);
			if (iconView != null) {
				((LinearLayout.LayoutParams) iconView.getLayoutParams()).setMarginEnd(drawerStyle.dp(32));
				iconView.setScaleType(ImageView.ScaleType.FIT_CENTER);
			}
		}
		if (linearLayout instanceof DrawerItemLayout) ((DrawerItemLayout) linearLayout).setContent(textView, trailingAction);
		ViewUtils.setSelectableItemBackground(linearLayout);
		linearLayout.setLayoutParams(new RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT,
				RecyclerView.LayoutParams.WRAP_CONTENT));
		return new ViewHolder(linearLayout, iconView, textView, badgeView, watcherView, selectionView);
	}

	private ViewHolder createSection(ViewGroup parent, boolean button, float density) {
		LinearLayout linearLayout = new LinearLayout(context);
		linearLayout.setOrientation(LinearLayout.VERTICAL);
		LinearLayout linearLayout2 = new LinearLayout(context);
		linearLayout2.setOrientation(LinearLayout.HORIZONTAL);
		linearLayout2.setGravity(Gravity.CENTER_VERTICAL);
		int sectionHeight = DrawerStyle.minimumRowHeight(context);
		linearLayout.setMinimumHeight(sectionHeight);
		linearLayout2.setMinimumHeight(sectionHeight);
		linearLayout.addView(linearLayout2, LinearLayout.LayoutParams.MATCH_PARENT,
				LinearLayout.LayoutParams.WRAP_CONTENT);
		TextView textView = makeCommonTextView(true);
		textView.setMinHeight((int) (32f * density)); textView.setMinimumHeight((int) (32f * density));
		LinearLayout.LayoutParams layoutParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
		layoutParams.setMargins((int) (16f * density), (int) (2f * density),
				(int) (16f * density), (int) (2f * density));
		linearLayout2.addView(textView, layoutParams);
		ImageView imageView = null;
		if (button) {
			imageView = new ImageView(context);
			imageView.setScaleType(ImageView.ScaleType.CENTER);
			imageView.setBackgroundResource(ResourceUtils.getResourceId(context,
					android.R.attr.borderlessButtonStyle, android.R.attr.background, 0));
			imageView.setOnClickListener(sectionButtonListener);
			imageView.setImageTintList(textView.getTextColors());
			int size = (int) (48f * density);
			layoutParams = new LinearLayout.LayoutParams(size, sectionHeight);
			layoutParams.rightMargin = (int) (4f * density);
			linearLayout2.addView(imageView, layoutParams);
		}
		linearLayout.setLayoutParams(new RecyclerView.LayoutParams(RecyclerView.LayoutParams.MATCH_PARENT,
				RecyclerView.LayoutParams.WRAP_CONTENT));
		ViewHolder holder = new ViewHolder(linearLayout, imageView, textView, null, null, null);
		ImageView arrow = new ImageView(context);
		arrow.setImageResource(R.drawable.ic_arrow_drop_down);
		arrow.setImageTintList(textView.getTextColors());
		arrow.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
		arrow.setVisibility(View.GONE);
		arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		LinearLayout.LayoutParams arrowParams = new LinearLayout.LayoutParams((int) (24f * density),
				sectionHeight);
		arrowParams.leftMargin = (int) (16f * density);
		linearLayout2.addView(arrow, 0, arrowParams);
		holder.sectionArrow = arrow;
		if (button) {
			ImageView add = new ImageView(context);
			add.setImageResource(R.drawable.ic_add);
			add.setScaleType(ImageView.ScaleType.CENTER);
			add.setImageTintList(textView.getTextColors());
			add.setBackgroundResource(ResourceUtils.getResourceId(context,
					android.R.attr.borderlessButtonStyle, android.R.attr.background, 0));
			add.setContentDescription(context.getString(R.string.reddit_my_communities));
			add.setVisibility(View.GONE);
			add.setOnClickListener(v -> {
				ListItem item = getItemFromChild(v);
				if (item != null && item.type == ListItem.Type.SECTION
						&& item.data == SECTION_ACTION_CLOSE_ALL_REDDIT && CHAN_REDDIT.equals(chanName)) {
					callback.onSelectDrawerMenuItem(MENU_ITEM_REDDIT_COMMUNITIES);
				}
			});
			LinearLayout.LayoutParams addParams = new LinearLayout.LayoutParams((int) (48f * density), sectionHeight);
			linearLayout2.addView(add, linearLayout2.indexOfChild(imageView), addParams);
			holder.sectionAdd = add;
		}
		if (drawerStyle != null) {
			linearLayout2.setPaddingRelative(drawerStyle.dp(16), 0, drawerStyle.dp(4), 0);
			linearLayout2.setMinimumHeight(sectionHeight);
			textView.setMinHeight(drawerStyle.dp(32)); textView.setMinimumHeight(drawerStyle.dp(32));
			LinearLayout.LayoutParams textParams = (LinearLayout.LayoutParams) textView.getLayoutParams();
			textParams.setMargins(0, drawerStyle.dp(2), drawerStyle.dp(16), drawerStyle.dp(2));
			arrowParams.width = drawerStyle.dp(24); arrowParams.height = sectionHeight;
			arrowParams.setMargins(0, 0, 0, 0);
			arrow.setImageDrawable(new DrawerGlyph(DrawerGlyph.Kind.CHEVRON, drawerStyle.variant, drawerStyle.dp(20), 1.6f));
			if (imageView != null) {
				LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) imageView.getLayoutParams();
				params.width = drawerStyle.dp(48); params.height = sectionHeight; params.setMargins(0, 0, 0, 0);
				imageView.setPadding(drawerStyle.dp(12), drawerStyle.dp(6), drawerStyle.dp(12), drawerStyle.dp(6));
				imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
			}
			if (holder.sectionAdd != null) {
				holder.sectionAdd.getLayoutParams().height = sectionHeight;
				holder.sectionAdd.setPadding(drawerStyle.dp(12), drawerStyle.dp(6), drawerStyle.dp(12), drawerStyle.dp(6));
				holder.sectionAdd.setScaleType(ImageView.ScaleType.FIT_CENTER);
			}
			ViewUtils.setSelectableItemBackground(linearLayout);
		}
		return holder;
	}

	private final ListViewUtils.ClickCallback<Void, ViewHolder> clickCallback = (holder, position, item, longClick) -> {
		if (longClick) {
			return onItemLongClick(holder);
		} else {
			onItemClick(position);
			return true;
		}
	};

	@NonNull
	@Override
	public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
		float density = ResourceUtils.obtainDensity(context);
		ViewType enumViewType = ViewType.values()[viewType];
		switch (enumViewType) {
			case FOLDER_FILTER: {
				return new ViewHolder(new FavoriteFolderChip(context, drawerStyle,
						() -> FavoriteFolderUi.open(fragmentManager), () -> filterFavorites(null)),
						null, null, null, null, null);
			}
			case HEADER: {
				return new ViewHolder(headerView, null, null, null, null, null);
			}
			case RESTART: {
				return new ViewHolder(restartView, null, null, null, null, null);
			}
			case SECTION:
			case SECTION_BUTTON: {
				return createSection(parent, enumViewType.icon, density);
			}
			case ITEM:
			case ITEM_ICON:
			case WATCHER:
			case WATCHER_ICON:
			case CLOSEABLE:
			case CLOSEABLE_ICON: {
				return ListViewUtils.bind(createItem(enumViewType, density), true, null, clickCallback);
			}
			default: {
				throw new IllegalStateException();
			}
		}
	}

	@Override
	public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
		ListItem listItem = getItem(position);
		if (holder.itemView instanceof FavoriteFolderChip chip) {
			chip.bind(listItem.title, listItem.data != 0, listItem.badgeCount, !favoriteSelectionActive);
			return;
		}
		if (holder.itemView instanceof DrawerItemLayout) ((DrawerItemLayout) holder.itemView).setThread(listItem.isThreadItem());
		if (drawerStyle != null && holder.text != null) {
			DrawerStyle.Role role = listItem.type == ListItem.Type.FAVORITE_GROUP ? DrawerStyle.Role.GROUP
					: listItem.type == ListItem.Type.SECTION ? DrawerStyle.Role.TITLE
					: listItem.isThreadItem() ? DrawerStyle.Role.THREAD : DrawerStyle.Role.MENU;
			drawerStyle.apply(holder.text, role);
			if (holder.itemView instanceof DrawerItemLayout) {
				holder.itemView.setMinimumHeight(drawerStyle.rowHeight);
			}
		}
		if (holder.text != null) {
			holder.text.setContentDescription(null);
			if (holder.text.getCompoundDrawablesRelative()[2] != null)
				holder.text.setCompoundDrawablesRelative(null, null, null, null);
			boolean multiline = drawerStyle != null && listItem.type == ListItem.Type.SECTION ||
					Preferences.getDrawerTextScalePercent() > Preferences.DEFAULT_TEXT_SCALE ||
					listItem.type == ListItem.Type.PAGES_TOGGLE ||
					listItem.type == ListItem.Type.FAVORITE_GROUP ||
					listItem.type == ListItem.Type.SECTION && listItem.data == SECTION_ACTION_FAVORITES_MENU;
			holder.text.setSingleLine(!multiline);
			holder.text.setMaxLines(multiline ? 2 : 1);
		}
		if (holder.badge != null) {
			holder.badge.setText(listItem.badgeCount > 0 ? Integer.toString(listItem.badgeCount) : null);
			holder.badge.setVisibility(listItem.badgeCount > 0 ? View.VISIBLE : View.GONE);
		}
		boolean selectableFavorite = favoriteSelectionActive
				&& listItem.type == ListItem.Type.FAVORITE && listItem.isThreadItem();
		if (holder.selection != null) {
			ScopeCheckBox.bindDrawerSelection(holder.itemView, holder.selection, selectableFavorite,
					selectedFavoriteIds.contains(listItem.id));
		}
		if (holder.watcher != null) {
			holder.watcher.setEnabled(!favoriteSelectionActive);
			holder.watcher.setAlpha(!favoriteSelectionActive ? 1f : 0.45f);
		}
		if (listItem.type == ListItem.Type.SECTION || listItem.type == ListItem.Type.FAVORITE_GROUP) {
			boolean favoriteGroup = listItem.type == ListItem.Type.FAVORITE_GROUP;
			boolean redditSection = !favoriteGroup && listItem.data == SECTION_ACTION_CLOSE_ALL_REDDIT;
			float density = ResourceUtils.obtainDensity(context);
			int actionWidth = (int) (48f * density);
			if (holder.sectionAdd != null) {
				holder.sectionAdd.setVisibility(redditSection ? View.VISIBLE : View.GONE);
				ViewGroup.LayoutParams params = holder.sectionAdd.getLayoutParams();
				if (params.width != actionWidth) {
					params.width = actionWidth;
					holder.sectionAdd.setLayoutParams(params);
				}
			}
			if (holder.icon != null) {
				LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) holder.icon.getLayoutParams();
				// Keep the close icon centered over the 48dp close buttons in the page rows.
				int rightMargin = drawerStyle != null ? 0 : (int) (4f * density);
				if (params.width != actionWidth || params.rightMargin != rightMargin) {
					params.width = actionWidth;
					params.rightMargin = rightMargin;
					holder.icon.setLayoutParams(params);
				}
				holder.icon.setEnabled(!redditSection || listItem.badgeCount > 0);
				holder.icon.setAlpha(holder.icon.isEnabled() ? 1f : 0.4f);
			}
			boolean favoriteSection = !favoriteGroup && listItem.data == SECTION_ACTION_FAVORITES_MENU;
			holder.itemView.setOnClickListener(favoriteGroup ? v -> toggleFavoriteBoardGroup(listItem) : favoriteSection
					? v -> setFavoriteThreadsCollapsed(!Preferences.isFavoriteThreadsCollapsed())
					: listItem.data == SECTION_ACTION_COMBINED_FEEDS_SETTINGS ? sectionButtonListener : null);
			if (holder.sectionArrow != null) {
				holder.sectionArrow.setVisibility(favoriteSection || favoriteGroup ? View.VISIBLE : View.GONE);
				holder.sectionArrow.setRotation(listItem.expanded ? 0f : drawerStyle != null
						&& holder.itemView.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? 90f : -90f);
				if (drawerStyle != null) {
					LinearLayout.LayoutParams textParams = (LinearLayout.LayoutParams) holder.text.getLayoutParams();
					textParams.setMarginStart(favoriteSection || favoriteGroup ? drawerStyle.dp(16) : 0);
				}
			}
		}
		switch (listItem.type) {
			case HEADER:
			case RESTART: {
				// Do nothing
				break;
			}
			case COMBINED_FEED:
			case PAGE:
			case FAVORITE: {
				holder.text.setText(listItem.type == ListItem.Type.COMBINED_FEED ? listItem.title
						: formatBoardThreadTitle(listItem.chanName, listItem.isThreadItem(),
								listItem.boardName, listItem.threadNumber, listItem.title));
				if (listItem.type == ListItem.Type.FAVORITE && listItem.isThreadItem() &&
						watcherSupportSet.contains(listItem.chanName)) {
					holder.watcher.bindThread(listItem.id, holder.text.getText().toString());
					holder.watcher.setProgressAnimationEnabled(canApplyWatcherUpdates());
					holder.watcher.update(getCounter(listItem));
				}
				break;
			}
			case REDDIT_PAGE: {
				holder.text.setText(listItem.title);
				break;
			}
			case SECTION:
			case FAVORITE_GROUP:
			case PAGES_TOGGLE:
			case MENU:
			case CHAN: {
				holder.text.setText(listItem.title);
				if (listItem.type == ListItem.Type.CHAN) setWatcherSiteIndicator(holder.text, listItem.chanName);
				break;
			}
		}
		if (drawerStyle != null && (listItem.type == ListItem.Type.FAVORITE_GROUP
				|| listItem.type == ListItem.Type.SECTION && listItem.data == SECTION_ACTION_FAVORITES_MENU)) {
			applyFavoriteHeading(holder.text, listItem);
		}
		if (holder != null && holder.icon != null) {
			holder.icon.setRotation(listItem.type == ListItem.Type.PAGES_TOGGLE && listItem.data != 0
					? 180f : 0f);
			if (listItem.iconChan) {
				if (!chanIcons.containsKey(listItem.chanName)) {
					ChanIconDrawable drawable = ChanManager.getInstance().getIcon(Chan.get(listItem.chanName));
					chanIcons.put(listItem.chanName, drawable);
				}
				ChanIconDrawable chanIcon = chanIcons.get(listItem.chanName);
				holder.icon.setImageDrawable(chanIcon != null ? chanIcon.newInstance() : null);
			} else if (listItem.iconResId != 0) {
				holder.icon.setImageResource(listItem.iconResId);
			} else {
				throw new IllegalStateException();
			}
			if (drawerStyle != null && !listItem.iconChan) {
				DrawerGlyph.Kind glyph = null;
				if (listItem.type == ListItem.Type.PAGES_TOGGLE) {
					glyph = DrawerGlyph.Kind.CHEVRON;
				} else if (listItem.type == ListItem.Type.SECTION && listItem.data == SECTION_ACTION_FAVORITES_MENU) {
					glyph = DrawerGlyph.Kind.MORE;
					holder.icon.setContentDescription(context.getString(R.string.drawer_favorite_actions));
				} else {
					holder.icon.setContentDescription(null);
					if (listItem.type == ListItem.Type.MENU) switch (listItem.data) {
						case MENU_ITEM_BOARDS: glyph = DrawerGlyph.Kind.TAG; break;
						case MENU_ITEM_USER_BOARDS: glyph = DrawerGlyph.Kind.GROUP; break;
						case MENU_ITEM_MY_POSTS: glyph = DrawerGlyph.Kind.CHAT; break;
						case MENU_ITEM_HISTORY: glyph = DrawerGlyph.Kind.HISTORY; break;
						case MENU_ITEM_LOCAL_ARCHIVES: glyph = DrawerGlyph.Kind.ARCHIVE; break;
						case MENU_ITEM_PREFERENCES: glyph = DrawerGlyph.Kind.SETTINGS; break;
					}
				}
				if (glyph != null) {
					boolean menu = listItem.type == ListItem.Type.MENU;
					holder.icon.setImageDrawable(new DrawerGlyph(glyph, drawerStyle.variant,
							drawerStyle.dp(menu ? DrawerStyle.MENU_ICON : 24), 1.6f));
					if (holder.itemView instanceof DrawerItemLayout) {
						LinearLayout.LayoutParams iconParams = (LinearLayout.LayoutParams) holder.icon.getLayoutParams();
						iconParams.setMarginEnd(drawerStyle.dp(menu ? DrawerStyle.MENU_ICON_GAP : 32));
						holder.icon.setLayoutParams(iconParams);
						holder.icon.setScaleType(menu ? ImageView.ScaleType.CENTER : ImageView.ScaleType.FIT_CENTER);
					}
				}
			}
		}
	}

	@Override public void onViewRecycled(@NonNull ViewHolder holder) {
		if (holder.watcher != null) holder.watcher.clearBinding();
		super.onViewRecycled(holder);
	}

	private void applyFavoriteHeading(TextView text, ListItem item) {
		int count;
		String title;
		if (item.type == ListItem.Type.FAVORITE_GROUP) {
			// Read the already filtered snapshot, including collapsed children. No data mutation.
			count = 0;
			for (ListItem favorite : content.favorites) {
				if (favorite.type == ListItem.Type.FAVORITE && favorite.isThreadItem()
						&& CommonUtils.equals(item.chanName, favorite.chanName)
						&& CommonUtils.equals(item.boardName, favorite.boardName)) count++;
			}
			Chan chan = Chan.get(item.chanName);
			String board = chan.configuration.formatBoardTitle(item.boardName, chan.configuration.getBoardTitle(item.boardName));
			title = context.getString(R.string.drawer_favorite_group_title_format, chan.configuration.getTitle(), board);
		} else {
			count = content.totalThreadCount();
			title = context.getString(R.string.favorite_threads);
		}
		text.setText(com.mishiranu.dashchan.widget.DrawerCountSpan.format(title, count, drawerStyle,
				text.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL));
		text.setContentDescription(context.getResources().getQuantityString(R.plurals.drawer_heading_thread_count,
				count, title, count));
	}

	@Override public void onViewAttachedToWindow(@NonNull ViewHolder holder) {
		super.onViewAttachedToWindow(holder);
		if (holder.watcher != null) holder.watcher.setProgressAnimationEnabled(canApplyWatcherUpdates());
	}

	public static class ViewHolder extends RecyclerView.ViewHolder implements View.OnTouchListener {
		public final ImageView icon;
		public final TextView text;
		public final TextView badge;
		public final WatcherView watcher;
		public final CheckBox selection;
		private ImageView sectionArrow;
		private ImageView sectionAdd;

		public ViewHolder(View itemView, ImageView icon, TextView text, TextView badge,
				WatcherView watcher, CheckBox selection) {
			super(itemView);

			this.text = text;
			this.icon = icon;
			this.badge = badge;
			this.watcher = watcher;
			this.selection = selection;

			itemView.setOnTouchListener(this);
		}

		private ColorStateList originalTextColors;
		private ColorStateList originalTintColors;

		public void setDragging(boolean dragging, int activeColor) {
			if (dragging) {
				if (originalTextColors == null) {
					originalTextColors = text.getTextColors();
				}
				text.setTextColor(activeColor);
				if (icon != null) {
					if (originalTintColors == null) {
						originalTintColors = icon.getImageTintList();
					}
					icon.setImageTintList(ColorStateList.valueOf(activeColor));
				}
			} else {
				if (originalTextColors != null) {
					text.setTextColor(originalTextColors);
				}
				if (icon != null && originalTintColors != null) {
					icon.setImageTintList(originalTintColors);
				}
			}
		}

		private boolean multipleFingersCountingTime = false;
		private long multipleFingersTime;
		private long multipleFingersStartTime;

		@SuppressLint("ClickableViewAccessibility")
		@Override
		public boolean onTouch(View v, MotionEvent event) {
			switch (event.getActionMasked()) {
				case MotionEvent.ACTION_DOWN: {
					multipleFingersCountingTime = false;
					multipleFingersStartTime = 0L;
					multipleFingersTime = 0L;
					break;
				}
				case MotionEvent.ACTION_POINTER_DOWN: {
					if (!multipleFingersCountingTime) {
						multipleFingersCountingTime = true;
						multipleFingersStartTime = SystemClock.elapsedRealtime();
					}
					break;
				}
				case MotionEvent.ACTION_POINTER_UP: {
					if (event.getPointerCount() <= 2) {
						if (multipleFingersCountingTime) {
							multipleFingersCountingTime = false;
							multipleFingersTime += SystemClock.elapsedRealtime() - multipleFingersStartTime;
						}
					}
					break;
				}
			}
			return false;
		}

		public boolean isMultipleFingers() {
			long time = multipleFingersTime;
			if (multipleFingersCountingTime) {
				time += SystemClock.elapsedRealtime() - multipleFingersStartTime;
			}
			return time >= ViewConfiguration.getLongPressTimeout() / 10;
		}
	}

	private ListItem getItemFromChild(View child) {
		View view = ListViewUtils.getRootViewInList(child);
		ViewHolder holder = ListViewUtils.getViewHolder(view, ViewHolder.class);
		int position = holder != null ? holder.getBindingAdapterPosition() : RecyclerView.NO_POSITION;
		return position >= 0 && position < getItemCount() ? getItem(position) : null;
	}

	private boolean needDivider(ListItem current, ListItem next) {
		return current.type == ListItem.Type.HEADER || current.type == ListItem.Type.RESTART ||
				current.type != ListItem.Type.CHAN && next.type == ListItem.Type.CHAN ||
				current.type != ListItem.Type.MENU && next.type == ListItem.Type.MENU ||
				current.type == ListItem.Type.MENU && current.data == MENU_ITEM_BOARDS &&
						(next.type != ListItem.Type.MENU || next.data != MENU_ITEM_USER_BOARDS) ||
				current.type == ListItem.Type.MENU && current.data == MENU_ITEM_USER_BOARDS;
	}

	private DividerItemDecoration.Configuration configureDivider
			(DividerItemDecoration.Configuration configuration, int position) {
		float density = ResourceUtils.obtainDensity(context);
		if (drawerStyle != null) configuration.height(drawerStyle.dp(1))
				.horizontal(drawerStyle.dp(16), drawerStyle.dp(16));
		int padding = (int) (8f * density);
		ListItem current = getItem(position);
		ListItem next = position + 1 < getItemCount() ? getItem(position + 1) : null;
		if (next == null) {
			return configuration.need(false).vertical(0, 0);
		} else if (next.type == ListItem.Type.SECTION) {
			return configuration.need(true).vertical(padding, 0);
		} else if (needDivider(current, next)) {
			return configuration.need(true).vertical(padding, padding);
		} else {
			return configuration.need(false).vertical(0, 0);
		}
	}

	private WatcherService.Counter getCounter(ListItem listItem) {
		return watcherServiceClient.getCounter(listItem.chanName, listItem.boardName, listItem.threadNumber);
	}

	private void toggleFavoriteBoardGroup(ListItem group) {
		if (favoriteSelectionActive || drawerItemDragging) return;
		ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
		String key = Preferences.favoriteBoardGroupKey(group.chanName, group.boardName);
		if (group.expanded) content.collapsedFavoriteBoardGroups.add(key);
		else content.collapsedFavoriteBoardGroups.remove(key);
		content.updateDisplayedFavorites();
		dispatchAdapterDiff(previousItems);
		// Publish the view state first: the synchronous preferences listener must
		// not dispatch a second diff against this operation's old adapter snapshot.
		Preferences.setFavoriteBoardGroupCollapsed(group.chanName, group.boardName, group.expanded);
	}

	private final View.OnClickListener watcherClickListener = v -> {
		DrawerContentController.ListItem listItem = getItemFromChild(v);
		if (listItem != null) {
			FavoritesStorage.getInstance().setWatcherEnabled(listItem.chanName,
					listItem.boardName, listItem.threadNumber, null);
		}
	};

	// Defer access to the constructor-initialized client until the click occurs.
	private final View.OnClickListener watcherRefreshClickListener = this::onWatcherRefreshClick;

	private void onWatcherRefreshClick(View v) {
		if (favoriteSelectionActive) return;
		DrawerContentController.ListItem item = getItemFromChild(v);
		if (item != null && item.threadNumber != null) {
			watcherServiceClient.refreshThread(item.chanName, item.boardName, item.threadNumber);
		}
	}

	private static class WatcherUpdateKey {
		public final String chanName;
		public final String boardName;
		public final String threadNumber;

		public WatcherUpdateKey(String chanName, String boardName, String threadNumber) {
			this.chanName = chanName;
			this.boardName = boardName;
			this.threadNumber = threadNumber;
		}

		@Override
		public boolean equals(Object o) {
			if (o == this) {
				return true;
			}
			if (o instanceof WatcherUpdateKey) {
				WatcherUpdateKey key = (WatcherUpdateKey) o;
				return CommonUtils.equals(chanName, key.chanName) && CommonUtils.equals(boardName, key.boardName) &&
						CommonUtils.equals(threadNumber, key.threadNumber);
			}
			return false;
		}

		@Override
		public int hashCode() {
			int result = chanName != null ? chanName.hashCode() : 0;
			result = 31 * result + (boardName != null ? boardName.hashCode() : 0);
			return 31 * result + (threadNumber != null ? threadNumber.hashCode() : 0);
		}
	}

	private boolean shouldRemoveWatcherItem(WatcherService.Counter counter) {
		return counter.deleted && Preferences.isFavoritesHidedDeleted();
	}

	private void updateVisibleWatcher(WatcherUpdateKey key, WatcherService.Counter counter) {
		if (content.mergeChans || key.chanName.equals(chanName)) {
			long id = ListItem.calculateId(ListItem.Type.FAVORITE, 0,
					key.chanName, key.boardName, key.threadNumber, null);
			RecyclerView.ViewHolder holder = recyclerView.findViewHolderForItemId(id);
			if (holder instanceof ViewHolder && ((ViewHolder) holder).watcher != null) {
				((ViewHolder) holder).watcher.update(counter);
			}
		}
	}

	private void flushPendingWatcherUpdates() {
		if (!pendingWatcherUpdates.isEmpty()) {
			Trace.beginSection("DrawerForm#flushWatcherUpdates");
			ArrayList<AdapterItem> previousItems = null;
			boolean itemsRemoved = false;
			try {
				if (content.favoritesUnreadFirst) previousItems = createAdapterSnapshot();
				for (Map.Entry<WatcherUpdateKey, WatcherService.Counter> entry
						: pendingWatcherUpdates.entrySet()) {
					WatcherService.Counter counter = entry.getValue();
					if (shouldRemoveWatcherItem(counter)) {
						if (previousItems == null) {
							previousItems = createAdapterSnapshot();
						}
						WatcherUpdateKey key = entry.getKey();
						itemsRemoved |= removeFavoriteThreadFromList(key.chanName, key.boardName,
								key.threadNumber);
					} else {
						updateVisibleWatcher(entry.getKey(), counter);
					}
				}
				pendingWatcherUpdates.clear();
				if (content.favoritesUnreadFirst) content.updateDisplayedFavorites();
				if (itemsRemoved || content.favoritesUnreadFirst) {
					if (itemsRemoved) reconcileFavoriteSelection();
					dispatchAdapterDiff(previousItems);
				}
			} finally {
				Trace.endSection();
			}
		}
	}

	private void setWatcherSiteIndicator(TextView text, String chan) {
		boolean paused = com.mishiranu.dashchan.content.service.WatcherSiteAvailability.isChallengePaused(chan);
		if (paused) {
			android.graphics.drawable.Drawable icon = context.getDrawable(R.drawable.ic_warning);
			if (icon != null) {
				icon = icon.mutate();
				icon.setTint(text.getCurrentTextColor());
				int size = Math.round(18 * context.getResources().getDisplayMetrics().density);
				icon.setBounds(0, 0, size, size);
				text.setCompoundDrawablePadding(Math.round(8 * context.getResources().getDisplayMetrics().density));
				text.setCompoundDrawablesRelative(null, null, icon, null);
			}
			text.setContentDescription(text.getText() + ", " + context.getString(R.string.adaptive_watcher_challenge_paused));
		} else {
			text.setCompoundDrawablesRelative(null, null, null, null);
			text.setContentDescription(null);
		}
	}

	public void onWatcherSiteStateChanged() {
		setWatcherSiteIndicator(chanNameView, chanName);
		if (chanSelectMode) {
			for (int position = 0; position < getItemCount(); position++) {
				if (getItem(position).type == ListItem.Type.CHAN) notifyItemChanged(position);
			}
		}
	}

	public void onWatcherUpdate(String chanName, String boardName, String threadNumber,
			WatcherService.Counter counter) {
		WatcherUpdateKey key = new WatcherUpdateKey(chanName, boardName, threadNumber);
		if (!canApplyWatcherUpdates()) {
			pendingWatcherUpdates.put(key, counter);
		} else if (shouldRemoveWatcherItem(counter)) {
			// Only structural watcher changes need a list snapshot and DiffUtil pass.
			ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
			if (removeFavoriteThreadFromList(key.chanName, key.boardName, key.threadNumber)) {
				reconcileFavoriteSelection();
				dispatchAdapterDiff(previousItems);
			}
		} else {
			updateVisibleWatcher(key, counter);
			if (content.favoritesUnreadFirst) {
				ArrayList<AdapterItem> previousItems = createAdapterSnapshot();
				content.updateDisplayedFavorites();
				dispatchAdapterDiff(previousItems);
			}
		}
	}

	private final SortableHelper.DragState chanDragState = new SortableHelper.DragState();
	private final SortableHelper.DragState favoriteDragState = new SortableHelper.DragState();

	@Override
	public void onDragStart(ViewHolder holder) {
		drawerItemDragging = true;
		content.freezeFavoriteUnreadOrder = true;
		chanDragState.reset();
		favoriteDragState.reset();
		holder.setDragging(true, watcherViewColorSet.enabledColor);
		callback.onDraggingStateChanged(true);
	}

	// In a filtered projection the preceding visible item may not be the actual predecessor.
	// Only replace slots in this forum and this drag partition. Other folders stay in place.
	private void saveFilteredDrag(ListItem moved) {
		FavoritesStorage storage = FavoritesStorage.getInstance();
		ArrayList<FavoritesStorage.FavoriteItem> order = new ArrayList<>();
		for (ListItem item : content.favorites) {
			if (item.type != ListItem.Type.FAVORITE || !item.isThreadItem()
					|| !CommonUtils.equals(moved.chanName, item.chanName)) continue;
			if (content.favoritesGroupedByBoard && !CommonUtils.equals(moved.boardName, item.boardName)) continue;
			if (content.favoritesUnreadFirst && content.isFavoriteUnread(moved) != content.isFavoriteUnread(item)) continue;
			FavoritesStorage.FavoriteItem favorite = storage.getFavorite(item.chanName, item.boardName, item.threadNumber);
			if (favorite == null) return;
			order.add(favorite);
		}
		storage.reorderFolderThreads(order);
	}

	@Override
	public void onDragFinish(ViewHolder holder, boolean cancelled) {
		if (!cancelled) {
			int chanMovedTo = chanDragState.getMovedTo();
			int favoriteMovedTo = favoriteDragState.getMovedTo();
			if (chanMovedTo >= 0) {
				ArrayList<String> chanNames = new ArrayList<>();
				for (DrawerContentController.ListItem listItem : chans) {
					chanNames.add(listItem.chanName);
				}
				Preferences.setChansOrder(chanNames);
				// Regroup favorite threads
				if (content.mergeChans) {
					updateItems(false, true);
				}
			} else if (favoriteMovedTo >= 0 && content.folderFilter != null
					&& content.favorites.get(favoriteMovedTo).isThreadItem()) {
				saveFilteredDrag(content.favorites.get(favoriteMovedTo));
			} else if (favoriteMovedTo >= 0) {
				// "to" is always > 0 since favorites list contains header
				DrawerContentController.ListItem listItem = content.favorites.get(favoriteMovedTo);
				DrawerContentController.ListItem afterListItem = content.favorites.get(favoriteMovedTo - 1);
				FavoritesStorage favoritesStorage = FavoritesStorage.getInstance();
				FavoritesStorage.FavoriteItem favoriteItem = favoritesStorage.getFavorite(listItem.chanName,
						listItem.boardName, listItem.threadNumber);
				FavoritesStorage.FavoriteItem afterFavoriteItem = afterListItem.type ==
						DrawerContentController.ListItem.Type.FAVORITE && afterListItem.chanName.equals(favoriteItem.chanName)
						? favoritesStorage.getFavorite(afterListItem.chanName, afterListItem.boardName,
						afterListItem.threadNumber) : null;
				favoritesStorage.moveAfter(favoriteItem, afterFavoriteItem);
			}
		}
		holder.setDragging(false, 0);
		drawerItemDragging = false;
		content.freezeFavoriteUnreadOrder = false;
		callback.onDraggingStateChanged(false);
		if (content.folderFilter != null && favoriteDragState.getMovedTo() >= 0) {
			recyclerView.post(() -> {
				if (!disposed && !drawerItemDragging) updateItems(false, true);
			});
		}
		// Let SortableHelper finish its own transaction before deferred structural diffs.
		recyclerView.post(this::applyDrawerWatcherState);
	}

	@Override
	public boolean onDragCanMove(ViewHolder fromHolder, ViewHolder toHolder) {
		int fromIndex = fromHolder.getBindingAdapterPosition();
		int toIndex = toHolder.getBindingAdapterPosition();
		if (fromIndex == RecyclerView.NO_POSITION || toIndex == RecyclerView.NO_POSITION
				|| fromIndex >= getItemCount() || toIndex >= getItemCount()) {
			return false;
		}
		DrawerContentController.ListItem from = getItem(fromIndex);
		DrawerContentController.ListItem to = getItem(toIndex);
		return from.type == to.type && (from.type == DrawerContentController.ListItem.Type.CHAN ||
				from.type == DrawerContentController.ListItem.Type.FAVORITE && CommonUtils.equals(from.chanName, to.chanName) &&
						(from.threadNumber == null) == (to.threadNumber == null) &&
						(!from.isThreadItem() || !content.favoritesGroupedByBoard || CommonUtils.equals(from.boardName, to.boardName)) &&
						(!from.isThreadItem() || !content.favoritesUnreadFirst || content.isFavoriteUnread(from) == content.isFavoriteUnread(to)));
	}

	@Override
	public boolean onDragMove(ViewHolder fromHolder, ViewHolder toHolder) {
		int fromIndex = fromHolder.getBindingAdapterPosition();
		int toIndex = toHolder.getBindingAdapterPosition();
		if (fromIndex == RecyclerView.NO_POSITION || toIndex == RecyclerView.NO_POSITION
				|| fromIndex >= getItemCount() || toIndex >= getItemCount()) {
			return false;
		}
		DrawerContentController.ListItem from = getItem(fromIndex);
		DrawerContentController.ListItem to = getItem(toIndex);
		int chansFrom = chans.indexOf(from);
		int chansTo = chans.indexOf(to);
		int favoritesFrom = content.favorites.indexOf(from);
		int favoritesTo = content.favorites.indexOf(to);
		ArrayList<DrawerContentController.ListItem> workList = null;
		SortableHelper.DragState dragState = null;
		int workFrom = -1;
		int workTo = -1;
		if (chansFrom >= 0 && chansTo >= 0) {
			workList = chans;
			dragState = chanDragState;
			workFrom = chansFrom;
			workTo = chansTo;
		} else if (favoritesFrom >= 0 && favoritesTo >= 0) {
			workList = content.favorites;
			dragState = favoriteDragState;
			workFrom = favoritesFrom;
			workTo = favoritesTo;
		}
		if (workList != null && dragState != null) {
			workList.add(workTo, workList.remove(workFrom));
			if (workList == content.favorites) updateDisplayedFavorites();
			rebuildOrderedDrawerItems();
			notifyItemMoved(fromIndex, toIndex);
			dragState.set(workFrom, workTo);
			return true;
		}
		return false;
	}
}

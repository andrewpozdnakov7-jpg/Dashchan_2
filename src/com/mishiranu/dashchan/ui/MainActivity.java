package com.mishiranu.dashchan.ui;

import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import static com.mishiranu.dashchan.ui.PageSessionStore.EXTRA_PAGES_STATE_VERSION;
import static com.mishiranu.dashchan.ui.PageSessionStore.PAGES_STATE_VERSION;

import android.Manifest;
import android.animation.LayoutTransition;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.SystemClock;
import android.text.TextUtils;
import android.os.Trace;
import android.provider.DocumentsContract;
import android.util.Log;
import android.util.Pair;
import android.view.ActionMode;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toolbar;
import androidx.activity.BackEventCompat;
import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import chan.content.Chan;
import chan.text.CommentEditor;
import chan.content.ChanConfiguration;
import chan.content.ChanLocator;
import chan.content.ChanManager;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.C;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.FontCatalogManager;
import com.mishiranu.dashchan.content.LocaleManager;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.database.ChanDatabase;
import com.mishiranu.dashchan.content.database.CommonDatabase;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import com.mishiranu.dashchan.content.model.GalleryItem;
import com.mishiranu.dashchan.content.model.PostNumber;
import com.mishiranu.dashchan.content.service.AudioPlayerService;
import com.mishiranu.dashchan.content.service.DownloadService;
import com.mishiranu.dashchan.content.service.PostingService;
import com.mishiranu.dashchan.content.service.WatcherService;
import com.mishiranu.dashchan.content.OwnPostRegistration;
import com.mishiranu.dashchan.content.security.ProfileVault;
import com.mishiranu.dashchan.content.security.SecurityStore;
import com.mishiranu.dashchan.content.storage.FavoritesStorage;
import com.mishiranu.dashchan.content.storage.MyPostsStorage;
import com.mishiranu.dashchan.content.storage.StatisticsStorage;
import com.mishiranu.dashchan.content.storage.CombinedFeedStorage;
import com.mishiranu.dashchan.content.storage.RedditPageStorage;
import com.mishiranu.dashchan.content.update.UpdateDialogHelper;
import com.mishiranu.dashchan.media.VideoDiagnostics;
import com.mishiranu.dashchan.ui.gallery.GalleryOverlay;
import com.mishiranu.dashchan.ui.gallery.VideoPipActivity;
import com.mishiranu.dashchan.ui.navigator.Page;
import com.mishiranu.dashchan.ui.navigator.PageFragment;
import com.mishiranu.dashchan.ui.navigator.ThreadListNavigation;
import com.mishiranu.dashchan.ui.navigator.PageItem;
import com.mishiranu.dashchan.ui.navigator.SavedPageItem;
import com.mishiranu.dashchan.ui.navigator.manager.UiManager;
import com.mishiranu.dashchan.ui.navigator.page.ListPage;
import com.mishiranu.dashchan.ui.posting.PostingFragment;
import com.mishiranu.dashchan.ui.posting.Replyable;
import com.mishiranu.dashchan.ui.preference.CategoriesFragment;
import com.mishiranu.dashchan.ui.preference.CachedMediaDialog;
import com.mishiranu.dashchan.ui.preference.CombinedFeedsFragment;
import com.mishiranu.dashchan.ui.preference.RedditCommunitiesFragment;
import com.mishiranu.dashchan.ui.preference.ThemesFragment;
import com.mishiranu.dashchan.ui.preference.UpdateFragment;
import com.mishiranu.dashchan.util.AndroidUtils;
import com.mishiranu.dashchan.util.ConcatIterable;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.DrawerToggle;
import com.mishiranu.dashchan.util.FlagUtils;
import com.mishiranu.dashchan.util.InputGestureDiagnostics;
import com.mishiranu.dashchan.util.NavigationUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ThreadMotionKey;
import com.mishiranu.dashchan.widget.ThreadMotionLayout;
import com.mishiranu.dashchan.util.PerformanceDiagnostics;
import com.mishiranu.dashchan.util.FragmentAccessDiagnostics;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.CompactToolbar;
import com.mishiranu.dashchan.widget.CustomDrawerLayout;
import com.mishiranu.dashchan.widget.DrawerMotionController;
import com.mishiranu.dashchan.widget.ExpandedScreen;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.ViewFactory;
import java.io.File;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public class MainActivity extends StateActivity implements DrawerForm.Callback, ThemeDialog.Callback,
		FavoritesStorage.Observer, CombinedFeedStorage.Observer, RedditPageStorage.Observer, WatcherService.Client.Callback,
		UiManager.Callback, UiManager.LocalNavigator, FragmentHandler, PageFragment.Callback,
		com.mishiranu.dashchan.widget.PostingScrollView.BackCallback {
	private static final String EXTRA_FRAGMENTS = "fragments";
	private static final String EXTRA_STACK_PAGE_ITEMS = "stackPageItems";
	private static final String EXTRA_PRESERVED_PAGE_ITEMS = "preservedPageItems";
	private static final String EXTRA_CURRENT_FRAGMENT = "currentFragment";
	private static final String EXTRA_CURRENT_PAGE_ITEM = "currentPageItem";
	private static final String EXTRA_DRAWER_EXPANDED = "drawerExpanded";
	private static final String EXTRA_FAVORITE_FOLDER = "favoriteFolderFilter";
	private static final String EXTRA_DRAWER_CHAN_SELECT_MODE = "drawerChanSelectMode";
	private static final String EXTRA_STORAGE_REQUEST_STATE = "storageRequestState";
	private static final String EXTRA_DEFERRED_VAULT_PAGES = "deferredVaultPages";
	private static final String EXTRA_PAGES_STATE_STORED_EXTERNALLY = "pagesStateStoredExternally";
	private static final int REQUEST_CODE_POST_NOTIFICATIONS = 1;

	private static final PageFragment REFERENCE_FRAGMENT = new PageFragment();

	public PageFragment getGalleryRefreshSource(String chanName, String boardName, String threadNumber) {
		if (contentNavigation.isPending()) return null;
		ContentFragment fragment = getCurrentFragment("FragmentAccess/getGalleryRefreshSource");
		if (fragment instanceof PageFragment) {
			PageFragment pageFragment = (PageFragment) fragment;
			Page page = pageFragment.getPage();
			if (java.util.Objects.equals(page.chanName, chanName) &&
					java.util.Objects.equals(page.boardName, boardName) &&
					java.util.Objects.equals(page.threadNumber, threadNumber) && pageFragment.canRefreshGallery()) {
				return pageFragment;
			}
		}
		return null;
	}

	private enum StorageRequestState {NONE, INITIAL_INSTRUCTIONS, INSTRUCTIONS, PICKER}

	private final ActivityResultLauncher<Intent> storageDirectoryPicker = com.mishiranu.dashchan.content.security.ProtectedActivityResults.register(this, "download-directory",
			new ActivityResultContracts.StartActivityForResult(), this::onStorageDirectoryResult);

	private final ArrayList<StackItem> fragments = new ArrayList<>();
	private final ArrayList<SavedPageItem> stackPageItems = new ArrayList<>();
	private final ArrayList<SavedPageItem> preservedPageItems = new ArrayList<>();
	private PageItem currentPageItem;
	private static final PageCleanupPolicy.AgeGate PAGE_CLEANUP_AGE_GATE = new PageCleanupPolicy.AgeGate();
	private boolean pageCleanupCountDirty = true, pageCleanupDeletedDirty = true;
	private boolean pageCleanupPosted, pageCleanupRunning;
	private int pageCleanupRetries;
	private final Runnable pageCleanup = this::runPageCleanup;

	private UiManager uiManager;
	private InstanceViewModel instanceViewModel;
	private WatcherService.Client watcherServiceClient;
	private final ExtensionsTrustLoop.State extensionsTrustLoopState = new ExtensionsTrustLoop.State();
	private DownloadDialog downloadDialog;

	private DrawerForm drawerForm;
	private FrameLayout drawerParent;
	private CustomDrawerLayout drawerLayout;
	private DrawerToggle drawerToggle;
	private DrawerMotionController drawerMotion;
	private ThreadMotionController threadMotion;
	private ScreenMotionController screenMotion;
	private ReplySwipeOverlap replySwipeOverlap;
	private long replySwipeCancelledAt = -1;
	private PredictiveBackController predictiveBack;
	private boolean predictiveNavigationDispatch;
	private boolean deferredVaultPages;
	private final PageSessionStore pageSessionStore = new PageSessionStore(this::getFilesDir,
			() -> CacheManager.getInstance().getInternalCacheFile("saved-pages"), getClass().getClassLoader());
	private final ContentNavigationCoordinator contentNavigation = new ContentNavigationCoordinator(
			new ContentNavigationCoordinator.Host() {
				@Override public boolean isUnavailable() { return isFinishing() || isDestroyed(); }
				@Override public boolean isStateSaved() { return getSupportFragmentManager().isStateSaved(); }
				@Override public void post(Runnable work) { ConcurrentUtils.HANDLER.post(work); }
				@Override public void remove(Runnable work) { ConcurrentUtils.HANDLER.removeCallbacks(work); }
			});
	private final FragmentManager.FragmentLifecycleCallbacks contentLifecycle =
			new FragmentManager.FragmentLifecycleCallbacks() {
		@Override
		public void onFragmentResumed(@NonNull FragmentManager manager, @NonNull Fragment fragment) {
			if (fragment instanceof PageFragment) requestSoyjakRefreshDrain();
			com.mishiranu.dashchan.util.CrashReports.record(
					com.mishiranu.dashchan.util.CrashReports.Event.SCREEN, fragment.getClass());
		}
		@Override
		public void onFragmentViewCreated(@NonNull FragmentManager manager, @NonNull Fragment fragment,
				@NonNull View view, Bundle savedInstanceState) {
			if (replySwipeOverlap != null && fragment instanceof PostingFragment) {
				replySwipeOverlap.bind((PostingFragment) fragment, view);
			}
		}
		@Override
		public void onFragmentViewDestroyed(@NonNull FragmentManager manager, @NonNull Fragment fragment) {
			if (replySwipeOverlap != null && fragment instanceof PostingFragment) {
				replySwipeOverlap.release((PostingFragment) fragment);
			}
		}
		@Override
		public void onFragmentPreAttached(@NonNull FragmentManager manager, @NonNull Fragment fragment,
				@NonNull Context context) {
			if (fragment instanceof ContentFragment && contentNavigation.isPendingFragment((ContentFragment) fragment)) {
				// Bind metadata before the destination's onCreate/onViewCreated callbacks.
				currentPageItem = contentNavigation.pendingPageItem();
			}
		}
	};
	private final DrawerNavigationCoordinator drawerNavigation = new DrawerNavigationCoordinator(
			new DrawerNavigationCoordinator.Host() {
				@Override public boolean isWide() { return wideMode; }
				@Override public boolean isDrawerVisible() { return drawerLayout.isDrawerVisible(GravityCompat.START); }
				@Override public void cancelPrewarm() { uiManager.view().cancelPostViewPrewarm(); }
				@Override public void closeDrawer() { drawerLayout.closeDrawer(GravityCompat.START); }
				@Override public void postAfterClose(Runnable work) { drawerLayout.post(work); }
			});
	private final HashSet<String> navigationAreaLockers = new HashSet<>();

	private ExpandedScreen expandedScreen;
	private ViewFactory.ToolbarHolder toolbarHolder;
	private FrameLayout toolbarExtra;

	private ViewGroup drawerCommon;
	private ViewGroup drawerWide;
	private boolean wideMode;

	private Intent navigateIntentOnResume;
	private Intent securityPendingIntent;
	private ImageView pictureInPictureReturnCover;
	private String pictureInPictureReturnCoverToken;
	private final Runnable pictureInPictureReturnCoverTimeout =
			() -> clearPictureInPictureReturnCover("timeout");
	private StorageRequestState storageRequestState;
	private long securityProfileGeneration;

	private static final String LOCKER_DRAWER = "drawer";
	private static final String LOCKER_NON_PAGE = "nonPage";
	private static final String LOCKER_ACTION_MODE = "actionMode";
	private static final long TEXT_SCALE_REPEAT_INTERVAL_MS = 150L;
	private static final long TEXT_SCALE_APPLY_DELAY_MS = 300L;

	private long lastTextScaleChangeTime;
	private String textScaleToastId;
	private final Runnable applyTextScaleChanges = this::recreate;

	@Override
	protected void attachBaseContext(Context newBase) {
		super.attachBaseContext(ThemeEngine.attach(LocaleManager.getInstance().apply(newBase)));
	}

	@Override
	public void onCreate(Bundle savedInstanceState) {
		Intent initialIntent = MainNavigationIntent.sanitize(this, getIntent());
		setIntent(initialIntent != null ? initialIntent : new Intent(Intent.ACTION_MAIN));
		try {
			securityProfileGeneration = com.mishiranu.dashchan.content.security.ProfileGeneration.current(this);
			if (savedInstanceState != null && savedInstanceState.getLong(
					com.mishiranu.dashchan.content.security.ProfileGeneration.BUNDLE_KEY) != securityProfileGeneration) {
				savedInstanceState = null;
			}
		} catch (java.io.IOException e) { savedInstanceState = null; securityProfileGeneration = -1; }
		deferredVaultPages = ProfileVault.enabled() && !ProfileVault.canReadPages();
		if (deferredVaultPages || savedInstanceState != null
				&& savedInstanceState.getBoolean(EXTRA_DEFERRED_VAULT_PAGES)) savedInstanceState = null;
		requestWindowFeature(Window.FEATURE_NO_TITLE);
		requestWindowFeature(Window.FEATURE_ACTION_MODE_OVERLAY);
		ExpandedScreen.PreThemeInit expandedScreenPreThemeInit = new ExpandedScreen
				.PreThemeInit(this, Preferences.isExpandedScreen());
		ThemeEngine.applyTheme(this);
		ExpandedScreen.Init expandedScreenInit = expandedScreenPreThemeInit.initAfterTheme();
		UiLifecycleDiagnostics.install(this);
		super.onCreate(savedInstanceState);
		getSupportFragmentManager().registerFragmentLifecycleCallbacks(contentLifecycle, false);
		if (VideoPipActivity.getPendingGalleryReturnToken() != null) {
			VideoDiagnostics.recordUi("pip_return host_create saved=" + (savedInstanceState != null));
		}
		getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING);
		CreationLayout layout = createDrawerAndToolbar();
		createDownloadDialog();
		attachContentInfrastructure(expandedScreenInit, layout);
		restoreDrawerPresentation(savedInstanceState);
		instanceViewModel = new ViewModelProvider(this).get(InstanceViewModel.class);
		storageRequestState = savedInstanceState != null ? StorageRequestState
				.valueOf(savedInstanceState.getString(EXTRA_STORAGE_REQUEST_STATE)) : StorageRequestState.NONE;
		if (!deferredVaultPages) restoreStartupContent(savedInstanceState);
	}

	private void restoreStartupContent(Bundle savedInstanceState) {
		CreationRestoreState state = readCreationState(savedInstanceState);
		restoreNavigationStacks(state);
		prepareDefaultBoardStartup(savedInstanceState, state);
		restoreCurrentContent(state);
		initializeStartupNavigation(savedInstanceState, state.restoredPagesSession);
		finishCreation();
		StartupNotices.install(this, () -> storageRequestState == StorageRequestState.NONE
				&& ChanManager.getInstance().getFirstUntrustedExtension() == null);
		DownloadedUpdatePrompt.install(this, () -> storageRequestState == StorageRequestState.NONE
				&& ChanManager.getInstance().getFirstUntrustedExtension() == null);
		CrashReportPrompt.install(this, () -> storageRequestState == StorageRequestState.NONE
				&& ChanManager.getInstance().getFirstUntrustedExtension() == null);
		ReplyPushWarningPrompt.install(this, () -> storageRequestState == StorageRequestState.NONE
				&& ChanManager.getInstance().getFirstUntrustedExtension() == null
				&& getCurrentFragment("FragmentAccess/replyPushFallback") instanceof PageFragment
				&& !contentNavigation.isPending() && !contentNavigation.hasRequests() && !backGestureStarted
				&& !isContentObscured() && !isInPictureInPictureMode()
				&& (screenMotion == null || !screenMotion.hasActiveSession())
				&& (threadMotion == null || !threadMotion.hasActiveSession())
				&& getSupportFragmentManager().findFragmentByTag(GalleryOverlay.class.getName()) == null);
		PageCleanupNotice.install(this, () -> storageRequestState == StorageRequestState.NONE
				&& ChanManager.getInstance().getFirstUntrustedExtension() == null
				&& !contentNavigation.isPending() && !contentNavigation.hasRequests() && !backGestureStarted
				&& !isContentObscured() && !isInPictureInPictureMode()
				&& (screenMotion == null || !screenMotion.hasActiveSession())
				&& (threadMotion == null || !threadMotion.hasActiveSession())
				&& getSupportFragmentManager().findFragmentByTag(GalleryOverlay.class.getName()) == null);
	}

	boolean canShowPlayerPanelNotice() {
		return getCurrentFragment("FragmentAccess/playerPanelNotice") instanceof PageFragment
				&& !contentNavigation.isPending() && !contentNavigation.hasRequests() && !backGestureStarted
				&& !isContentObscured() && !isInPictureInPictureMode()
				&& (screenMotion == null || !screenMotion.hasActiveSession())
				&& (threadMotion == null || !threadMotion.hasActiveSession())
				&& getSupportFragmentManager().findFragmentByTag(GalleryOverlay.class.getName()) == null;
	}

	private static final class CreationLayout {
		final int drawerBackground;
		final FrameLayout drawerInterlayer;
		final View toolbarLayout;
		CreationLayout(int drawerBackground, FrameLayout drawerInterlayer, View toolbarLayout) {
			this.drawerBackground = drawerBackground;
			this.drawerInterlayer = drawerInterlayer;
			this.toolbarLayout = toolbarLayout;
		}
	}

	private static final class CreationRestoreState {
		Bundle pagesState;
		ContentFragment currentFragmentFromSaved;
		StackItem currentStackItemFromSaved;
		boolean restoredPagesSession;
	}

	private CreationLayout createDrawerAndToolbar() {
		float density = ResourceUtils.obtainDensity(this);
		setContentView(R.layout.activity_main);
		ThreadMotionLayout motionHost = findViewById(R.id.thread_motion_host);
		threadMotion = new ThreadMotionController(motionHost);
		replySwipeOverlap = new ReplySwipeOverlap(motionHost);
		ClickableToast.register(this);
		ForegroundManager.getInstance().register(this);
		FavoritesStorage.getInstance().getObservable().register(this);
		CombinedFeedStorage.getInstance().getObservable().register(this);
		RedditPageStorage.getInstance().getObservable().register(this);
		Preferences.PREFERENCES.register(preferencesListener);
		ChanManager.getInstance().observable.register(chanManagerCallback);
		watcherServiceClient = WatcherService.getClient(this);
		watcherServiceClient.setCallback(this);
		drawerCommon = findViewById(R.id.drawer_common);
		drawerWide = findViewById(R.id.drawer_wide);
		Context drawerContext = this;
		int drawerBackground = com.mishiranu.dashchan.widget.DrawerStyle.surface(this);
		drawerCommon.setBackgroundColor(drawerBackground);
		drawerWide.setBackgroundColor(drawerBackground);
		drawerForm = new DrawerForm(drawerContext, this, getSupportFragmentManager(), watcherServiceClient);
		drawerParent = new FrameLayout(this);
		drawerParent.addView(drawerForm.getContentView());
		drawerCommon.addView(drawerParent);
		drawerLayout = findViewById(R.id.drawer_layout);
		drawerLayout.setSaveEnabled(false);
		predictiveBack = new PredictiveBackController((ViewGroup) drawerLayout.getChildAt(0),
				this::onPredictiveBackStateChanged, BackPreviewStore.forProcess(this, securityProfileGeneration));
		FrameLayout drawerInterlayer = findViewById(R.id.drawer_interlayer);
		getLayoutInflater().inflate(R.layout.widget_toolbar, drawerInterlayer);
		Toolbar toolbar = drawerInterlayer.findViewById(R.id.toolbar);
		if (toolbar instanceof CompactToolbar compactToolbar) drawerLayout.setToolbar(compactToolbar);
		setActionBar(toolbar);
		setTitle(null);
		// Allow CustomSearchView to ignore content inset
		toolbar.setClipChildren(false);
		toolbarHolder = ViewFactory.addToolbarTitle(toolbar);
		toolbarHolder.applyStandardAppearance();
		toolbarExtra = drawerInterlayer.findViewById(R.id.toolbar_extra);
		LayoutTransition layoutTransition = new LayoutTransition();
		layoutTransition.setStartDelay(LayoutTransition.APPEARING, 0);
		layoutTransition.setStartDelay(LayoutTransition.CHANGE_DISAPPEARING, 0);
		layoutTransition.setDuration(100);
		toolbarExtra.setLayoutTransition(layoutTransition);
		View toolbarLayout = drawerInterlayer.findViewById(R.id.toolbar_layout);
		screenMotion = new ScreenMotionController(motionHost, drawerInterlayer, toolbar, toolbarExtra);

		drawerToggle = new DrawerToggle(this, toolbarHolder != null
				? toolbarHolder.toolbar.getContext() : null, drawerLayout);
		drawerCommon.setElevation(4f * density);
		drawerWide.setElevation(4f * density);
		drawerMotion = new DrawerMotionController(drawerLayout, drawerCommon, drawerForm.getContentView());
		drawerLayout.addDrawerListener(drawerToggle);
		drawerLayout.addDrawerListener(drawerForm);
		drawerLayout.addDrawerListener(new DrawerActionModeListener());
		drawerLayout.addDrawerListener(new DeferredDrawerNavigationListener());
		drawerLayout.addDrawerListener(new PredictiveBackDrawerListener());
		if (toolbarHolder == null) {
			drawerLayout.addDrawerListener(new ExpandedScreenDrawerLocker());
		}
		return new CreationLayout(drawerBackground, drawerInterlayer, toolbarLayout);
	}

	private void createDownloadDialog() {
		downloadDialog = new DownloadDialog(this, new DownloadDialog.Callback() {
			@Override
			public void resolve(DownloadService.ChoiceRequest choiceRequest,
					DownloadService.DirectRequest directRequest) {
				if (downloadBinder != null) {
					downloadBinder.resolve(choiceRequest, directRequest);
				}
			}

			@Override
			public void resolve(DownloadService.ReplaceRequest replaceRequest,
					DownloadService.ReplaceRequest.Action action) {
				if (downloadBinder != null) {
					downloadBinder.resolve(replaceRequest, action);
				}
			}
		});
	}

	private void attachContentInfrastructure(ExpandedScreen.Init expandedScreenInit, CreationLayout layout) {
		int drawerBackground = layout.drawerBackground;
		FrameLayout drawerInterlayer = layout.drawerInterlayer;
		View toolbarLayout = layout.toolbarLayout;
		updateWideConfiguration(true);
		expandedScreen = new ExpandedScreen(expandedScreenInit, drawerLayout, toolbarLayout, drawerInterlayer,
				drawerParent, drawerForm.getContentView(), drawerForm.getHeaderView(), drawerBackground);
		expandedScreen.setDrawerOverToolbarEnabled(!wideMode);
		uiManager = new UiManager(this, this, this);
		uiManager.attach(this);
		ContentFragment.prepare(this);
		ViewGroup contentFragment = findViewById(R.id.content_fragment);
		contentFragment.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
			@Override
			public void onChildViewAdded(View parent, View child) {
				expandedScreen.addContentView(child);
			}

			@Override
			public void onChildViewRemoved(View parent, View child) {
				expandedScreen.removeContentView(child);
			}
		});
		// FragmentContainerView may already contain a restored fragment after inflation.
		// Register existing children too; the listener covers subsequent transactions.
		for (int i = 0; i < contentFragment.getChildCount(); i++) {
			expandedScreen.addContentView(contentFragment.getChildAt(i));
		}
		bindService(new Intent(this, PostingService.class), postingConnection, BIND_AUTO_CREATE);
		bindService(new Intent(this, DownloadService.class), downloadConnection, BIND_AUTO_CREATE);
	}

	private void restoreDrawerPresentation(Bundle savedInstanceState) {
		boolean allowSelectChan = drawerForm.hasMultipleChans();
		if (savedInstanceState == null) {
			Preferences.DrawerInitialPosition drawerInitialPosition = Preferences.getDrawerInitialPosition();
			if (drawerInitialPosition != Preferences.DrawerInitialPosition.CLOSED) {
				if (!wideMode) {
					drawerLayout.post(() -> drawerLayout.openDrawer(GravityCompat.START));
				}
				if (drawerInitialPosition == Preferences.DrawerInitialPosition.FORUMS) {
					drawerForm.setChanSelectMode(allowSelectChan);
				}
			}
		} else {
			drawerForm.restoreFolderFilter(savedInstanceState.getString(EXTRA_FAVORITE_FOLDER));
			if (!wideMode && savedInstanceState.getBoolean(EXTRA_DRAWER_EXPANDED)) {
				drawerLayout.openDrawer(GravityCompat.START);
			}
			drawerForm.setChanSelectMode(allowSelectChan &&
					savedInstanceState.getBoolean(EXTRA_DRAWER_CHAN_SELECT_MODE));
		}
	}

	private CreationRestoreState readCreationState(Bundle savedInstanceState) {
		CreationRestoreState state = new CreationRestoreState();
		state.pagesState = savedInstanceState;
		if (savedInstanceState != null &&
				savedInstanceState.getBoolean(EXTRA_PAGES_STATE_STORED_EXTERNALLY)) {
			state.pagesState = pageSessionStore.readPagesInstanceStateOrFallback(savedInstanceState);
		}

		if (savedInstanceState == null) {
			File file = getSavedPagesFile();
			state.pagesState = readPagesState(file, true, false);
			if (state.pagesState == null) {
				File sessionFile = getPagesSessionFile();
				if (Preferences.isRestorePages()) {
					state.pagesState = readPagesState(sessionFile, false, true);
					state.restoredPagesSession = state.pagesState != null;
				} else {
					deletePagesState(sessionFile);
				}
			}
			if (state.pagesState != null) {
				try {
					StackItem stackItem = AndroidUtils.getParcelable(state.pagesState,
							EXTRA_CURRENT_FRAGMENT, StackItem.class);
					state.currentStackItemFromSaved = stackItem;
					state.currentFragmentFromSaved = stackItem != null ? (ContentFragment) stackItem.create(null) : null;
				} catch (RuntimeException e) {
					state.currentFragmentFromSaved = null;
				}
				if (state.currentFragmentFromSaved == null) {
					state.pagesState = null;
					state.restoredPagesSession = false;
					deletePagesState(getPagesSessionFile());
				}
			}
		}
		return state;
	}

	private void restoreNavigationStacks(CreationRestoreState state) {
		if (state.pagesState != null) {
			ArrayList<StackItem> restoredFragments = AndroidUtils.getParcelableArrayList(state.pagesState,
					EXTRA_FRAGMENTS, StackItem.class);
			ArrayList<SavedPageItem> restoredStackPageItems = AndroidUtils.getParcelableArrayList(state.pagesState,
					EXTRA_STACK_PAGE_ITEMS, SavedPageItem.class);
			ArrayList<SavedPageItem> restoredPreservedPageItems = AndroidUtils.getParcelableArrayList(state.pagesState,
					EXTRA_PRESERVED_PAGE_ITEMS, SavedPageItem.class);
			if (restoredFragments != null) {
				fragments.addAll(restoredFragments);
			}
			if (restoredStackPageItems != null) {
				stackPageItems.addAll(restoredStackPageItems);
			}
			if (restoredPreservedPageItems != null) {
				preservedPageItems.addAll(restoredPreservedPageItems);
			}
			currentPageItem = AndroidUtils.getParcelable(state.pagesState, EXTRA_CURRENT_PAGE_ITEM, PageItem.class);
			if (state.restoredPagesSession) {
				rebasePagesRealtime();
			}
		}
		Iterator<SavedPageItem> iterator = new ConcatIterable<>(preservedPageItems, stackPageItems).iterator();
		while (iterator.hasNext()) {
			if (Chan.get(getSavedPage(iterator.next()).chanName).name == null) {
				iterator.remove();
			}
		}
	}

	private void prepareDefaultBoardStartup(Bundle savedInstanceState, CreationRestoreState state) {
		Intent intent = getIntent();
		// Only a fresh launcher start may choose a new landing page. Framework recreation,
		// explicit app restarts, links, notifications and PiP keep their own destination.
		if (savedInstanceState != null || !state.restoredPagesSession
				|| !Intent.ACTION_MAIN.equals(intent.getAction()) || !intent.hasCategory(Intent.CATEGORY_LAUNCHER)
				|| intent.getData() != null || intent.hasExtra(C.EXTRA_CHAN_NAME)
				|| intent.hasExtra(C.EXTRA_BOARD_NAME) || intent.hasExtra(C.EXTRA_THREAD_NUMBER)
				|| VideoPipActivity.getPendingGalleryReturnToken() != null) return;
		if (DrawerForm.CHAN_REDDIT.equals(getLastVisitedEnabledForum())) return;
		Chan chan = getLastVisitedEnabledChan();
		if (chan == null) return;
		// This is an explicit per-forum choice, not a single-board extension's implicit default.
		String boardName = StringUtils.validateBoardName(Preferences.PREFERENCES
				.getString(Preferences.KEY_DEFAULT_BOARD_NAME.bind(chan.name), null));
		if (boardName == null) return;

		if (state.currentFragmentFromSaved instanceof PageFragment && currentPageItem != null
				&& state.currentStackItemFromSaved != null) {
			Page page = ((PageFragment) state.currentFragmentFromSaved).getPage();
			if (Chan.get(page.chanName).name != null) {
				Iterator<SavedPageItem> iterator = new ConcatIterable<>(preservedPageItems, stackPageItems).iterator();
				while (iterator.hasNext()) {
					if (getSavedPage(iterator.next()).equals(page)) iterator.remove();
				}
				preservedPageItems.add(new SavedPageItem(state.currentStackItemFromSaved,
						currentPageItem.createdRealtime, currentPageItem.threadTitle, currentPageItem.allowReturn));
			}
		}
		// Keep the saved boards/threads, but let normal startup navigation open the default board.
		fragments.clear();
		currentPageItem = null;
		state.currentFragmentFromSaved = null;
		state.currentStackItemFromSaved = null;
	}

	private void restoreCurrentContent(CreationRestoreState state) {
		if (state.currentFragmentFromSaved != null) {
			if (state.currentFragmentFromSaved instanceof PageFragment) {
				Page page = ((PageFragment) state.currentFragmentFromSaved).getPage();
				if (!isPageEnabled(page)) {
					if (Chan.get(page.chanName).name != null && currentPageItem != null
							&& state.currentStackItemFromSaved != null) {
						preservedPageItems.add(new SavedPageItem(state.currentStackItemFromSaved,
								currentPageItem.createdRealtime, currentPageItem.threadTitle, currentPageItem.allowReturn));
					}
					state.currentFragmentFromSaved = null;
					currentPageItem = null;
				}
			}
			if (state.currentFragmentFromSaved == null) {
				SavedPageItem savedPageItem = removeLastEnabledSavedPage();
				Pair<PageFragment, PageItem> pair = savedPageItem != null ? savedPageItem.create() : null;
				if (pair != null) {
					state.currentFragmentFromSaved = pair.first;
					currentPageItem = pair.second;
				}
			}
			if (state.currentFragmentFromSaved != null) {
				commitContentFragment(state.currentFragmentFromSaved, currentPageItem, false);
			}
		} else {
			ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onCreate");
			if (currentFragment instanceof PageFragment &&
					Chan.get(((PageFragment) currentFragment).getPage().chanName).name == null) {
				currentFragment = null;
				currentPageItem = null;
			}
			if (currentFragment != null) {
				updatePostFragmentConfiguration(currentFragment);
			}
		}
	}

	private void initializeStartupNavigation(Bundle savedInstanceState, boolean restoredPagesSession) {
		boolean handleInitialIntent = !FlagUtils.get(getIntent().getFlags(), Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
				&& (savedInstanceState == null || restoredPagesSession);
		Runnable initializeNavigation = () -> {
			if (handleInitialIntent) {
				navigateIntent(getIntent(), false);
			}
			if (!contentNavigation.isPending() && getCurrentFragment("FragmentAccess/onCreate") == null) {
				if (!navigateInitial(false)) {
					ClickableToast.show(getString(R.string.no_extensions_installed), null,
							new ClickableToast.Button(R.string.install, false, () -> {
								if (getCurrentFragment("FragmentAccess/onCreate") instanceof UpdateFragment) {
									navigateFragment(new UpdateFragment(), null, true);
								} else {
									pushFragment(new UpdateFragment());
								}
							}));
				}
			}
		};
		if (!deferContentNavigation(initializeNavigation)) initializeNavigation.run();
	}

	private void finishCreation() {
		ExtensionsTrustLoop.handleUntrustedExtensions(this, extensionsTrustLoopState);
		if (storageRequestState == StorageRequestState.INITIAL_INSTRUCTIONS) {
			showInitialStorageSetupDialog();
		} else if (storageRequestState == StorageRequestState.INSTRUCTIONS) {
			showStorageInstructionsDialog();
		} else if (storageRequestState == StorageRequestState.NONE
				&& Preferences.shouldRequestDownloadDirectorySetup(this)) {
			Preferences.setDownloadDirectorySetupPrompted();
			storageRequestState = StorageRequestState.INITIAL_INSTRUCTIONS;
			showInitialStorageSetupDialog();
		} else if (storageRequestState == StorageRequestState.NONE) {
			requestNotificationPermissionIfNeeded();
		}
		FontCatalogManager.restoreSelectedFontAsync(this, restored -> {
			if (restored && !isFinishing() && !isDestroyed()) {
				if (predictiveBack != null) predictiveBack.clear("font_restored");
				recreate();
			}
		});
	}

	private void requestNotificationPermissionIfNeeded() {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
				!Preferences.isNotificationPermissionRequested()) {
			Preferences.setNotificationPermissionRequested();
			if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
				requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS},
						REQUEST_CODE_POST_NOTIFICATIONS);
			}
		}
	}

	@Override
	protected void onNewIntent(Intent intent) {
		intent = MainNavigationIntent.sanitize(this, intent);
		if (intent == null) {
			super.onNewIntent(new Intent(Intent.ACTION_MAIN));
			return;
		}
		super.onNewIntent(intent);
		if (C.ACTION_RETURN_FROM_PICTURE_IN_PICTURE.equals(intent.getAction())) {
			VideoDiagnostics.recordUi("pip_return host_new_intent changing=" + isChangingConfigurations());
		}
		if (deferredVaultPages) {
			setIntent(intent);
		} else {
			navigateIntent(intent, true);
		}
	}

	@Override
	protected void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		outState.putLong(com.mishiranu.dashchan.content.security.ProfileGeneration.BUNDLE_KEY, securityProfileGeneration);
		if (!com.mishiranu.dashchan.content.security.ProfileGeneration.canWrite(this, securityProfileGeneration)) {
			outState.clear();
			outState.putLong(com.mishiranu.dashchan.content.security.ProfileGeneration.BUNDLE_KEY, securityProfileGeneration);
			return;
		}

		if (deferredVaultPages) {
			outState.clear();
			outState.putLong(com.mishiranu.dashchan.content.security.ProfileGeneration.BUNDLE_KEY, securityProfileGeneration);
			outState.putBoolean(EXTRA_DEFERRED_VAULT_PAGES, true);
			return;
		}

		Bundle pagesState = new Bundle();
		writePagesState(pagesState);
		pagesState.putInt(EXTRA_PAGES_STATE_VERSION, PAGES_STATE_VERSION);
		File pagesStateFile = getPagesInstanceStateFile();
		if (writePagesState(pagesStateFile, pagesState)) {
			outState.putBoolean(EXTRA_PAGES_STATE_STORED_EXTERNALLY, true);
		} else if (!com.mishiranu.dashchan.content.security.ProfileVault.enabled()) {
			deletePagesState(pagesStateFile);
		}
		// This object is small and provides a safe fallback when the external file cannot be read.
		outState.putParcelable(EXTRA_CURRENT_PAGE_ITEM, currentPageItem);
		outState.putBoolean(EXTRA_DRAWER_EXPANDED, drawerLayout.isDrawerOpen(GravityCompat.START));
		outState.putString(EXTRA_FAVORITE_FOLDER, drawerForm.folderFilter());
		outState.putBoolean(EXTRA_DRAWER_CHAN_SELECT_MODE, drawerForm.isChanSelectMode());
		outState.putString(EXTRA_STORAGE_REQUEST_STATE, storageRequestState.name());
	}

	static void addLegacyExitThreads(Bundle state, java.util.Set<PagesDatabase.ThreadKey> threads) {
		addLegacyExitThread(AndroidUtils.getParcelable(state, EXTRA_CURRENT_FRAGMENT, StackItem.class), threads);
		for (String key : List.of(EXTRA_STACK_PAGE_ITEMS, EXTRA_PRESERVED_PAGE_ITEMS)) {
			var pages = AndroidUtils.getParcelableArrayList(state, key, SavedPageItem.class);
			if (pages != null) {
				for (SavedPageItem page : pages) {
					if (page != null) addLegacyExitThread(page.stackItem, threads);
				}
			}
		}
	}

	private static void addLegacyExitThread(StackItem item, java.util.Set<PagesDatabase.ThreadKey> threads) {
		if (item == null || item.arguments == null || !PageFragment.class.getName().equals(item.className)) return;
		Page page = PageFragment.readPage(item.arguments);
		if (page != null && page.content == Page.Content.POSTS && page.chanName != null && page.threadNumber != null) {
			threads.add(new PagesDatabase.ThreadKey(page.chanName, page.boardName, page.threadNumber));
		}
	}

	private void writePagesState(Bundle outState) {
		outState.putParcelableArrayList(EXTRA_FRAGMENTS, fragments);
		outState.putParcelableArrayList(EXTRA_STACK_PAGE_ITEMS, stackPageItems);
		outState.putParcelableArrayList(EXTRA_PRESERVED_PAGE_ITEMS, preservedPageItems);
		outState.putParcelable(EXTRA_CURRENT_PAGE_ITEM, currentPageItem);
	}

	private File getSavedPagesFile() { return pageSessionStore.getSavedPagesFile(); }

	private File getPagesSessionFile() { return pageSessionStore.getPagesSessionFile(); }

	private File getPagesInstanceStateFile() { return pageSessionStore.getPagesInstanceStateFile(); }

	private Bundle readPagesState(File file, boolean deleteAfterRead, boolean checkVersion) { return pageSessionStore.readPagesState(file, deleteAfterRead, checkVersion); }

	private static void deletePagesState(File file) { PageSessionStore.deletePagesState(file); }

	private boolean writePagesState(File file, Bundle state) {
		return !deferredVaultPages
				&& com.mishiranu.dashchan.content.security.ProfileGeneration.canWrite(this, securityProfileGeneration)
				&& pageSessionStore.writePagesState(file, state);
	}

	private Bundle createPagesState(boolean pagesOnly) {
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/createPagesState");
		if (currentFragment == null) {
			return null;
		}
		Bundle state = new Bundle();
		boolean restorableCurrentPage = currentFragment instanceof PageFragment && currentPageItem != null;
		boolean restorableRedditPage = currentFragment instanceof RedditSectionsFragment ||
				currentFragment instanceof RedditWebReaderFragment &&
						!((RedditWebReaderFragment) currentFragment).isAuthorizationMode();
		if (!pagesOnly || restorableCurrentPage || restorableRedditPage) {
			writePagesState(state);
			state.putParcelable(EXTRA_CURRENT_FRAGMENT,
					new StackItem(getSupportFragmentManager(), currentFragment, null));
		} else if (!stackPageItems.isEmpty()) {
			ArrayList<SavedPageItem> savedPages = new ArrayList<>(stackPageItems);
			SavedPageItem currentSavedPage = savedPages.remove(savedPages.size() - 1);
			PageItem pageItem = new PageItem();
			pageItem.createdRealtime = currentSavedPage.createdRealtime;
			pageItem.threadTitle = currentSavedPage.threadTitle;
			pageItem.allowReturn = currentSavedPage.allowReturn;
			state.putParcelableArrayList(EXTRA_FRAGMENTS, new ArrayList<StackItem>());
			state.putParcelableArrayList(EXTRA_STACK_PAGE_ITEMS, savedPages);
			state.putParcelableArrayList(EXTRA_PRESERVED_PAGE_ITEMS,
					new ArrayList<>(preservedPageItems));
			state.putParcelable(EXTRA_CURRENT_PAGE_ITEM, pageItem);
			state.putParcelable(EXTRA_CURRENT_FRAGMENT, currentSavedPage.stackItem);
		} else {
			return null;
		}
		state.putInt(EXTRA_PAGES_STATE_VERSION, PAGES_STATE_VERSION);
		return state;
	}

	private void savePagesSession() {
		if (deferredVaultPages
				|| !com.mishiranu.dashchan.content.security.ProfileGeneration.canWrite(this, securityProfileGeneration)) return;
		if (contentNavigation.isPending()) {
			contentNavigation.setSaveSessionPending(true);
			return;
		}
		contentNavigation.setSaveSessionPending(false);
		File file = getPagesSessionFile();
		if (!Preferences.isRestorePages()) {
			deletePagesState(file);
			return;
		}
		Bundle state;
		try {
			state = createPagesState(true);
		} catch (RuntimeException e) {
			return;
		}
		if (state != null) {
			writePagesState(file, state);
		}
	}

	private void rebasePagesRealtime() {
		long maximum = currentPageItem != null ? currentPageItem.createdRealtime : 0L;
		for (SavedPageItem item : new ConcatIterable<>(preservedPageItems, stackPageItems)) {
			maximum = Math.max(maximum, item.createdRealtime);
		}
		if (maximum <= 0L) {
			return;
		}
		long offset = SystemClock.elapsedRealtime() - maximum;
		if (currentPageItem != null) {
			currentPageItem.createdRealtime += offset;
		}
		rebasePagesRealtime(preservedPageItems, offset);
		rebasePagesRealtime(stackPageItems, offset);
	}

	private static PageCleanupPolicy.Key pageCleanupKey(Page page) {
		return page != null && page.content == Page.Content.POSTS
				? new PageCleanupPolicy.Key(page.chanName, page.boardName, page.threadNumber) : null;
	}

	private void touchPageVisit(ContentFragment fragment, boolean mayBeNew) {
		if (!(fragment instanceof PageFragment)) return;
		PageFragment pageFragment = (PageFragment) fragment;
		Bundle arguments = pageFragment.getArguments();
		if (pageFragment.getPage().content != Page.Content.POSTS || arguments == null) return;
		if (mayBeNew && !arguments.containsKey(PageItem.EXTRA_LAST_VISIT_TIME)) pageCleanupCountDirty = true;
		arguments.putLong(PageItem.EXTRA_LAST_VISIT_TIME, System.currentTimeMillis());
	}

	private void requestPageCleanup() {
		if (!Preferences.isPageCleanupEnabled() || pageCleanupPosted || pageCleanupRunning
				|| isFinishing() || isDestroyed()) return;
		boolean ageDue = Preferences.getPageCleanupAgeDays() > 0
				&& PAGE_CLEANUP_AGE_GATE.isDue(SystemClock.elapsedRealtime());
		if (!ageDue && !pageCleanupCountDirty && !pageCleanupDeletedDirty) return;
		pageCleanupRetries = 3;
		pageCleanupPosted = true;
		ConcurrentUtils.HANDLER.postDelayed(pageCleanup, 750);
	}

	private void runPageCleanup() {
		pageCleanupPosted = false;
		if (!Preferences.isPageCleanupEnabled() || isFinishing() || isDestroyed()
				|| !getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
				|| !com.mishiranu.dashchan.content.security.ProfileGeneration.canWrite(this, securityProfileGeneration)) return;
		// Never rewrite a destination while a gesture, animation or queued navigation owns the stack.
		boolean busy = !hasWindowFocus() || getSupportFragmentManager().isStateSaved()
				|| contentNavigation.isPending() || contentNavigation.hasRequests() || backGestureStarted
				|| isWebBackBusy() || isSearchBackBusy() || predictiveBack != null && predictiveBack.isBusy()
				|| drawerMotion != null && drawerMotion.isBusy() || drawerNavigation.isTransitionRunning()
				|| screenMotion != null && screenMotion.hasActiveSession()
				|| threadMotion != null && threadMotion.hasActiveSession()
				|| getSupportFragmentManager().findFragmentByTag(GalleryOverlay.class.getName()) != null;
		if (busy) {
			// Bounded retries only during this event; no polling timer or background worker.
			if (pageCleanupRetries-- > 0) {
				pageCleanupPosted = true;
				ConcurrentUtils.HANDLER.postDelayed(pageCleanup, 750);
			}
			return;
		}
		long now = System.currentTimeMillis(), elapsed = SystemClock.elapsedRealtime();
		int ageDays = Preferences.getPageCleanupAgeDays(), maximum = Preferences.getPageCleanupLimit();
		boolean checkAge = ageDays > 0 && PAGE_CLEANUP_AGE_GATE.isDue(elapsed);
		boolean checkLimit = pageCleanupCountDirty && maximum > 0;
		boolean checkDeleted = Preferences.isPageCleanupDeleted();
		boolean deletedDue = pageCleanupDeletedDirty && checkDeleted;
		if (!checkAge && !checkLimit && !deletedDue) {
			pageCleanupCountDirty = false; pageCleanupDeletedDirty = false;
			return;
		}
		pageCleanupCountDirty = false; pageCleanupDeletedDirty = false;
		if (checkAge) PAGE_CLEANUP_AGE_GATE.checked(elapsed);
		List<RedditPageStorage.Entry> redditPages = RedditPageStorage.getInstance().getPages();
		if (checkLimit && !checkAge && !deletedDue
				&& stackPageItems.size() + preservedPageItems.size() + redditPages.size() <= maximum) return;
		ContentFragment current = getCurrentFragment("FragmentAccess/pageCleanup");
		Page protectedPage = current instanceof PageFragment ? ((PageFragment) current).getPage() : null;
		if (protectedPage == null) {
			SavedPageItem previous = getLastEnabledSavedPage();
			if (previous != null) protectedPage = getSavedPage(previous);
		}
		PageCleanupPolicy.Key protectedKey = pageCleanupKey(protectedPage);
		boolean keepFavorites = Preferences.isPageCleanupKeepFavorites();
		java.util.LinkedHashMap<PageCleanupPolicy.Key, PageCleanupPolicy.Entry> candidates = new java.util.LinkedHashMap<>();
		for (SavedPageItem saved : new ConcatIterable<>(preservedPageItems, stackPageItems)) {
			Page page = getSavedPage(saved);
			PageCleanupPolicy.Key key = pageCleanupKey(page);
			if (key == null || saved.stackItem.arguments == null) continue;
			long visited = saved.stackItem.arguments.getLong(PageItem.EXTRA_LAST_VISIT_TIME, 0);
			if (visited <= 0 || visited > now) {
				// Upgrade/restored pages have no wall clock date: give them a full grace period.
				visited = now;
				saved.stackItem.arguments.putLong(PageItem.EXTRA_LAST_VISIT_TIME, visited);
			}
			long order = now - Math.max(0L, elapsed - saved.createdRealtime);
			boolean protect = key.equals(protectedKey)
					|| current instanceof PostingFragment
					&& ((PostingFragment) current).check(page.chanName, page.boardName, page.threadNumber)
					|| keepFavorites && FavoritesStorage.getInstance()
					.hasFavorite(page.chanName, page.boardName, page.threadNumber);
			WatcherService.Counter counter = checkDeleted ? watcherServiceClient
					.getCounter(page.chanName, page.boardName, page.threadNumber) : null;
			boolean deleted = checkDeleted && (saved.stackItem.arguments.getBoolean(PageItem.EXTRA_THREAD_DELETED, false)
					|| counter != null && counter.deleted && !counter.error);
			PageCleanupPolicy.Entry previous = candidates.get(key);
			if (previous == null || order > previous.order) {
				candidates.put(key, new PageCleanupPolicy.Entry(key, visited, order, protect, deleted));
			}
		}
		String currentReddit = getCurrentRedditPageUrl();
		for (RedditPageStorage.Entry entry : redditPages) {
			if (entry.type != RedditPageStorage.Type.THREAD) continue;
			PageCleanupPolicy.Key key = new PageCleanupPolicy.Key(DrawerForm.CHAN_REDDIT, entry.subreddit, entry.threadId);
			boolean protect = entry.url.equals(currentReddit) || keepFavorites && FavoritesStorage.getInstance()
					.hasFavorite(key.chan, key.board, key.thread);
			candidates.put(key, new PageCleanupPolicy.Entry(key, entry.timestamp, entry.timestamp, protect, false));
		}
		java.util.Set<PageCleanupPolicy.Key> remove = PageCleanupPolicy.select(new ArrayList<>(candidates.values()),
				checkLimit ? maximum : 0, ageDays * 86400000L, now, checkAge);
		if (remove.isEmpty()) return;
		pageCleanupRunning = true;
		try {
			Iterator<SavedPageItem> iterator = new ConcatIterable<>(preservedPageItems, stackPageItems).iterator();
			while (iterator.hasNext()) {
				if (remove.contains(pageCleanupKey(getSavedPage(iterator.next())))) iterator.remove();
			}
			ArrayList<RedditPageStorage.Entry> redditTargets = new ArrayList<>();
			for (RedditPageStorage.Entry entry : redditPages) {
				if (entry.type == RedditPageStorage.Type.THREAD && remove.contains(new PageCleanupPolicy.Key(
						DrawerForm.CHAN_REDDIT, entry.subreddit, entry.threadId))) redditTargets.add(entry);
			}
			if (!redditTargets.isEmpty()) RedditPageStorage.getInstance().removeThreads(redditTargets, currentReddit);
			pruneClosedPageRetainables(current);
			pruneBackPreviews(current);
			drawerForm.updateItems(true, false);
			invalidateHomeUpState();
			savePagesSession();
			VideoDiagnostics.recordUi("page_cleanup closed=" + remove.size() + " age_checked=" + checkAge);
		} finally {
			pageCleanupRunning = false;
		}
	}

	private void pruneClosedPageRetainables(ContentFragment current) {
		HashSet<String> retainIds = new HashSet<>();
		if (current instanceof PageFragment) retainIds.add(((PageFragment) current).getRetainId());
		for (SavedPageItem saved : new ConcatIterable<>(preservedPageItems, stackPageItems)) {
			REFERENCE_FRAGMENT.setArguments(saved.stackItem.arguments);
			retainIds.add(REFERENCE_FRAGMENT.getRetainId());
		}
		Iterator<HashMap.Entry<String, ListPage.Retainable>> iterator = instanceViewModel.extras.entrySet().iterator();
		while (iterator.hasNext()) {
			HashMap.Entry<String, ListPage.Retainable> entry = iterator.next();
			if (!retainIds.contains(entry.getKey())) { entry.getValue().clear(); iterator.remove(); }
		}
	}

	private static void rebasePagesRealtime(ArrayList<SavedPageItem> items, long offset) {
		for (int i = 0; i < items.size(); i++) {
			SavedPageItem item = items.get(i);
			items.set(i, new SavedPageItem(item.stackItem, item.createdRealtime + offset,
					item.threadTitle, item.allowReturn));
		}
	}

	private void onStorageDirectoryResult(ActivityResult result) {
		Intent data = result.getData();
		boolean cancel = result.getResultCode() != RESULT_OK;
		storageRequestState = StorageRequestState.NONE;
		if (!cancel && data != null) {
			Preferences.setDownloadUriTree(this, data.getData(), data.getFlags());
		}
		handleStorageRequestResult(cancel);
		requestNotificationPermissionIfNeeded();
	}

	/** Pure lookup: never flush FragmentManager transactions from a read operation. */
	private ContentFragment getCurrentFragment(String diagnosticCallSite) {
		long started = FragmentAccessDiagnostics.begin(diagnosticCallSite);
		long findNs = 0;
		boolean success = false, nullResult = false;
		try {
			Trace.beginSection("FragmentAccess/findFragmentById");
			long phaseStarted = PerformanceDiagnostics.now();
			try {
				Fragment fragment = getSupportFragmentManager().findFragmentById(R.id.content_fragment);
				ContentFragment content = fragment instanceof ContentFragment ? (ContentFragment) fragment : null;
				nullResult = content == null;
				success = true;
				return content;
			} finally {
				findNs = PerformanceDiagnostics.now() - phaseStarted;
				Trace.endSection();
			}
		} finally {
			FragmentAccessDiagnostics.end(diagnosticCallSite, started, 0, findNs,
					false, false, success, nullResult);
		}
	}

	private boolean deferContentNavigation(Runnable action) {
		// Keep the presentation scope on the queued request, never on an unrelated next request.
		boolean predictive = predictiveNavigationDispatch;
		return contentNavigation.defer(() -> {
			boolean previous = predictiveNavigationDispatch;
			predictiveNavigationDispatch = predictive;
			try { action.run(); } finally { predictiveNavigationDispatch = previous; }
		});
	}

	private void scheduleContentNavigationDrain() { contentNavigation.scheduleDrain(); }

	private void commitContentFragment(ContentFragment fragment, PageItem pageItem, boolean animate) {
		commitContentFragment(fragment, pageItem, animate, FragmentTransaction.TRANSIT_FRAGMENT_OPEN);
	}

	private void commitContentFragment(ContentFragment fragment, PageItem pageItem, boolean animate,
			int motionTransition) {
		int ticket = contentNavigation.begin(fragment, pageItem);
		try {
			FragmentTransaction transaction = getSupportFragmentManager().beginTransaction();
			boolean predictiveCommit = predictiveNavigationDispatch && predictiveBack != null &&
					predictiveBack.isDestination(fragment.getBackPreviewKey());
			if (animate && !predictiveCommit) {
				transaction.setTransition(InterfaceMotion.isEnabled() ? motionTransition
						: FragmentTransaction.TRANSIT_FRAGMENT_OPEN);
			}
			transaction.replace(R.id.content_fragment, fragment).runOnCommit(() -> {
				if (!contentNavigation.complete(ticket)) return;
				if (!isFinishing() && !isDestroyed()) {
					currentPageItem = pageItem;
					requestPageCleanup();
					PerformanceDiagnostics.run("ContentNavigation/committedConfiguration",
							() -> updatePostFragmentConfiguration(fragment));
					scheduleSystemBackCallbackUpdate();
					if (contentNavigation.shouldSaveSession()) savePagesSession();
					scheduleContentNavigationDrain();
					if (predictiveCommit) predictiveBack.destinationCommitted(fragment.getBackPreviewKey(),
							fragment::isBackPreviewDestinationReady);
					prepareBackPreview();
				}
			}).commit();
		} catch (RuntimeException | Error e) {
			contentNavigation.complete(ticket);
			throw e;
		}
	}

	@Override
	public void setTitleSubtitle(CharSequence title, CharSequence subtitle) {
		toolbarHolder.update(title, subtitle);
		toolbarHolder.applyStandardAppearance();
	}

	@Override
	public void setCompactToolbarTitle(boolean compact) {
		toolbarHolder.setCompactTitle(compact);
	}

	@Override
	public ViewGroup getToolbarView() {
		if (toolbarHolder == null) {
			throw new IllegalStateException();
		}
		return toolbarHolder.toolbar;
	}

	@Override
	public FrameLayout getToolbarExtra() {
		if (toolbarExtra == null) {
			throw new IllegalStateException();
		}
		return toolbarExtra;
	}

	@Override
	public Context getToolbarContext() {
		return toolbarHolder != null ? toolbarHolder.toolbar.getContext() : this;
	}

	@Override
	public void navigateBoardsOrThreads(String chanName, String boardName) {
		navigateBoardsOrThreads(chanName, boardName, false, false);
	}

	@Override
	public void navigateBoardCatalog(String chanName, String boardName) {
		navigatePage(Page.Content.THREADS, chanName, boardName, null, null, null, null,
				FLAG_PAGE_CLOSE_OVERLAYS | FLAG_PAGE_OPEN_CATALOG);
	}

	private void navigateBoardsOrThreads(String chanName, String boardName, boolean fromCache, boolean allowReturn) {
		navigateData(chanName, boardName, null, null, null, null, FLAG_DATA_CLOSE_OVERLAYS |
				(fromCache ? FLAG_DATA_FROM_CACHE : 0) | (allowReturn ? FLAG_DATA_ALLOW_RETURN : 0));
	}

	@Override
	public void navigatePosts(String chanName, String boardName, String threadNumber,
			PostNumber postNumber, String threadTitle) {
		navigatePosts(chanName, boardName, threadNumber, postNumber, threadTitle, false, false);
	}

	@Override
	public void navigatePostsFromCard(String chanName, String boardName, String threadNumber,
			PostNumber postNumber, String threadTitle, View source) {
		ContentFragment current = getCurrentFragment("FragmentAccess/navigatePostsFromCard");
		ThreadMotionController.Opening opening = current instanceof PageFragment && source != null
				? new ThreadMotionController.Opening(((PageFragment) current).getRetainId(),
						new ThreadMotionKey(chanName, boardName, threadNumber), source) : null;
		navigateData(chanName, boardName, threadNumber, postNumber, threadTitle, null,
				FLAG_DATA_CLOSE_OVERLAYS, opening);
	}

	private void navigatePosts(String chanName, String boardName, String threadNumber,
			PostNumber postNumber, String threadTitle, boolean fromCache, boolean allowReturn) {
		navigateData(chanName, boardName, threadNumber, postNumber, threadTitle, null, FLAG_DATA_CLOSE_OVERLAYS |
				(fromCache ? FLAG_DATA_FROM_CACHE : 0) | (allowReturn ? FLAG_DATA_ALLOW_RETURN : 0));
	}

	@Override
	public void navigateSearch(String chanName, String boardName, String searchQuery) {
		navigateSearch(chanName, boardName, searchQuery, false);
	}

	private void navigateSearch(String chanName, String boardName, String searchQuery, boolean allowReturn) {
		navigateData(chanName, boardName, null, null, null, searchQuery, FLAG_DATA_CLOSE_OVERLAYS |
				(allowReturn ? FLAG_DATA_ALLOW_RETURN : 0));
	}

	@Override
	public void navigateArchive(String chanName, String boardName) {
		navigatePage(Page.Content.ARCHIVE, chanName, boardName, null, null, null, null, FLAG_PAGE_CLOSE_OVERLAYS);
	}

	@Override
	public void navigateTargetAllowReturn(String chanName, ChanLocator.NavigationData data) {
		switch (data.target) {
			case THREADS: {
				navigateBoardsOrThreads(chanName, data.boardName, false, true);
				break;
			}
			case POSTS: {
				navigatePosts(chanName, data.boardName, data.threadNumber, data.postNumber, null, false, true);
				break;
			}
			case SEARCH: {
				navigateSearch(chanName, data.boardName, data.searchQuery, true);
				break;
			}
			default: {
				throw new IllegalArgumentException();
			}
		}
	}

	@Override
	public void navigatePosting(String chanName, String boardName, String threadNumber, Replyable.ReplyData... data) {
		if (deferContentNavigation(() -> navigatePosting(chanName, boardName, threadNumber, data))) return;
		String canonicalBoard = Chan.get(chanName).configuration.safe().obtainBoard(boardName).threadBoardName;
		fragments.clear();
		navigateFragment(new PostingFragment(chanName, canonicalBoard != null ? canonicalBoard : boardName,
				threadNumber, Arrays.asList(data)), null, true);
	}

	@Override
	public void navigatePostingFromSwipe(String chanName, String boardName, String threadNumber,
			ReplySwipeOverlap.Request swipeRequest, Replyable.ReplyData... data) {
		navigatePostingFromSwipe(getCurrentFragment("FragmentAccess/swipeReplySource"), chanName, boardName, threadNumber, swipeRequest, data);
	}
	private void navigatePostingFromSwipe(ContentFragment owner, String chanName, String boardName,
			String threadNumber, ReplySwipeOverlap.Request swipeRequest, Replyable.ReplyData... data) {
		if (!(owner instanceof PageFragment) || !swipeRequest.getAsBoolean()
				|| swipeRequest.releasedAtUptime() <= replySwipeCancelledAt || backGestureStarted) return;
		if (deferContentNavigation(() -> navigatePostingFromSwipe(owner, chanName, boardName, threadNumber, swipeRequest, data))) return;
		if (owner != getCurrentFragment("FragmentAccess/swipeReplyCommit") || !hasWindowFocus()
				|| !((PageFragment) owner).getPage().is(Page.Content.POSTS, chanName, boardName, threadNumber)
				|| !Chan.get(chanName).configuration.safe().obtainBoard(boardName).allowPosting) return;
		PostingFragment destination = new PostingFragment(chanName, boardName, threadNumber, Arrays.asList(data));
		if (!swipeRequest.prepare(replySwipeOverlap, owner.getView(), destination)) return;
		try {
			fragments.clear();
			navigateFragment(destination, null, true, navigationMotionTransition(), null, false);
		} catch (RuntimeException | Error e) {
			if (replySwipeOverlap != null) replySwipeOverlap.release(destination);
			throw e;
		}
	}

	public void navigatePostingRollover(String chanName, String boardName) {
		if (deferContentNavigation(() -> navigatePostingRollover(chanName, boardName))) return;
		fragments.clear();
		navigateFragment(PostingFragment.forRollover(chanName, boardName), null, true);
	}

	@Override
	public void navigateGallery(String chanName, GalleryItem.Set gallerySet, int imageIndex,
			View view, GalleryOverlay.NavigatePostMode navigatePostMode, boolean galleryMode) {
		List<GalleryItem> galleryItems = gallerySet.createList();
		navigatePostMode = gallerySet.isNavigatePostSupported() ? navigatePostMode
				: GalleryOverlay.NavigatePostMode.DISABLED;
		navigateOrCloseGallery(new GalleryOverlay(chanName, galleryItems, imageIndex, gallerySet.getThreadTitle(),
				view, navigatePostMode, galleryMode));
	}

	private void navigateGalleryUri(Uri uri) {
		navigateOrCloseGallery(new GalleryOverlay(uri));
	}

	private void navigateOrCloseGallery(GalleryOverlay galleryOverlay) {
		FragmentManager fragmentManager = getSupportFragmentManager();
		String tag = GalleryOverlay.class.getName();
		GalleryOverlay currentGalleryOverlay = (GalleryOverlay) fragmentManager.findFragmentByTag(tag);
		if (currentGalleryOverlay != null) {
			currentGalleryOverlay.dismiss();
		}
		if (galleryOverlay != null) {
			galleryOverlay.show(fragmentManager, tag);
		}
	}

	@Override
	public void navigateSetTheme(ThemeEngine.Theme theme) {
		ConcurrentUtils.HANDLER.post(() -> {
			if (ThemeEngine.addTheme(theme)) {
				Preferences.setThemeForCurrentMode(this, theme.name);
				recreate();
			}
		});
	}

	@Override
	public void scrollToPost(String chanName, String boardName, String threadNumber, PostNumber postNumber) {
		if (deferContentNavigation(() -> scrollToPost(chanName, boardName, threadNumber, postNumber))) return;
		ContentFragment fragment = getCurrentFragment("FragmentAccess/scrollToPost");
		if (fragment instanceof PageFragment) {
			Page page = ((PageFragment) fragment).getPage();
			if (page.content == Page.Content.POSTS && page.chanName.equals(chanName) &&
					CommonUtils.equals(page.boardName, boardName) && page.threadNumber.equals(threadNumber)) {
				((PageFragment) fragment).scrollToPost(postNumber);
			}
		}
	}

	private void navigateIntent(Intent intent, boolean newIntent) {
		if (newIntent) {
			navigateIntentOnResume = intent;
		} else {
			navigateIntentUnchecked(intent);
		}
	}

	private void navigateIntentUnchecked(Intent intent) {
		if (com.mishiranu.dashchan.content.security.SecurityStore.locked(this)) {
			securityPendingIntent = intent;
			return;
		}
		if (deferContentNavigation(() -> navigateIntentUnchecked(intent))) return;
		if (C.ACTION_RETURN_FROM_PICTURE_IN_PICTURE.equals(intent.getAction())) {
			// The pending transfer, not this one-shot intent, owns the return request.
			// Deliver after FragmentActivity has resumed its fragments, including when
			// a configuration change replaces the activity before it consumes the intent.
			VideoDiagnostics.recordUi("pip_return host_intent_deferred pending="
					+ (VideoPipActivity.getPendingGalleryReturnToken() != null));
			return;
		}
		if (C.ACTION_LOCAL_ARCHIVE.equals(intent.getAction())) {
			String id = intent.getStringExtra(C.EXTRA_LOCAL_ARCHIVE_ID);
			if (id != null && !id.isEmpty()) {
				fragments.clear();
				navigateFragment(new LocalArchiveViewerFragment(id), null, true);
			}
		} else if (C.ACTION_POSTING.equals(intent.getAction())) {
			String chanName = intent.getStringExtra(C.EXTRA_CHAN_NAME);
			String boardName = intent.getStringExtra(C.EXTRA_BOARD_NAME);
			String threadNumber = intent.getStringExtra(C.EXTRA_THREAD_NUMBER);
			PostingService.FailResult failResult = AndroidUtils.getParcelableExtra(intent,
					C.EXTRA_FAIL_RESULT, PostingService.FailResult.class);
			ContentFragment currentFragment = getCurrentFragment("FragmentAccess/navigateIntentUnchecked");
			boolean replace = true;
			if (currentFragment instanceof PostingFragment &&
					((PostingFragment) currentFragment).check(chanName, boardName, threadNumber)) {
				replace = false;
			}
			if (replace) {
				fragments.clear();
				PostingFragment postingFragment = new PostingFragment(chanName, boardName, threadNumber,
						Collections.emptyList());
				if (failResult != null) postingFragment.handleFailResult(failResult);
				navigateFragment(postingFragment, null, true);
				return;
			}
			if (failResult != null) {
				((PostingFragment) currentFragment).handleFailResult(failResult);
			}
		} else if (C.ACTION_POSTING_SHARE.equals(intent.getAction())) {
			ContentFragment currentFragment = getCurrentFragment("FragmentAccess/navigateIntentUnchecked");
			boolean handled = false;
			if (currentFragment instanceof PostingFragment) {
				((PostingFragment) currentFragment).consumeFuturePostText();
				handled = true;
			} else if (currentFragment instanceof PageFragment) {
				Page page = ((PageFragment) currentFragment).getPage();
				if (page.content == Page.Content.POSTS && page.boardName != null && page.threadNumber != null) {
					navigatePosting(page.chanName, page.boardName, page.threadNumber);
					handled = true;
				}
			}
			if (!handled) {
				ClickableToast.show(R.string.shared_text_saved_for_posting);
			}
		} else if (C.ACTION_GALLERY.equals(intent.getAction())) {
			navigateGalleryUri(intent.getData());
		} else if (C.ACTION_PLAYER.equals(intent.getAction())) {
			FragmentManager fragmentManager = getSupportFragmentManager();
			String tag = AudioPlayerDialog.class.getName();
			if (fragmentManager.findFragmentByTag(tag) == null) {
				new AudioPlayerDialog().show(fragmentManager, tag);
			}
		} else if (C.ACTION_BROWSER.equals(intent.getAction())) {
			Uri uri = intent.getData();
			if (BrowserFragment.isSupportedUri(uri)) {
				BrowserFragment browserFragment = new BrowserFragment(uri);
				if (getCurrentFragment("FragmentAccess/navigateIntentUnchecked") instanceof BrowserFragment) {
					navigateFragment(browserFragment, null, true);
				} else {
					pushFragment(browserFragment);
				}
			} else {
				ClickableToast.show(R.string.unknown_address);
			}
		} else {
			Uri uri = intent.getData();
			if (uri != null) {
				if (intent.getBooleanExtra(C.EXTRA_FROM_CLIENT, false) || !navigateUri(uri)) {
					ClickableToast.show(R.string.unknown_address);
				}
			} else {
				String chanName = intent.getStringExtra(C.EXTRA_CHAN_NAME);
				String boardName = intent.getStringExtra(C.EXTRA_BOARD_NAME);
				String threadNumber = intent.getStringExtra(C.EXTRA_THREAD_NUMBER);
				PostNumber postNumber = PostNumber.parseNullable(intent.getStringExtra(C.EXTRA_POST_NUMBER));
				navigateData(chanName, boardName, threadNumber, postNumber, null, null, FLAG_DATA_CLOSE_OVERLAYS);
			}
		}
	}

	private boolean navigateUri(Uri uri) {
		Chan chan = Chan.getPreferred(null, uri);
		if (chan.name != null) {
			boolean boardUri = chan.locator.safe(false).isBoardUri(uri);
			boolean threadUri = chan.locator.safe(false).isThreadUri(uri);
			String boardName = boardUri || threadUri ? chan.locator.safe(false).getBoardName(uri) : null;
			String threadNumber = threadUri ? chan.locator.safe(false).getThreadNumber(uri) : null;
			PostNumber postNumber = threadUri ? chan.locator.safe(false).getPostNumber(uri) : null;
			if (boardUri) {
				navigateData(chan.name, boardName, null, null, null, null,
						FLAG_DATA_CLOSE_OVERLAYS | FLAG_DATA_ALLOW_RETURN);
				return true;
			} else if (threadUri) {
				navigateData(chan.name, boardName, threadNumber, postNumber, null, null,
						FLAG_DATA_CLOSE_OVERLAYS | FLAG_DATA_ALLOW_RETURN);
				return true;
			} else if (chan.locator.isImageUri(uri)) {
				navigateGalleryUri(uri);
				return true;
			} else if (chan.locator.isAudioUri(uri)) {
				AudioPlayerService.start(this, chan.name, uri, chan.locator.createAttachmentFileName(uri));
				return true;
			} else if (chan.locator.isVideoUri(uri)) {
				String fileName = chan.locator.createAttachmentFileName(uri);
				if (NavigationUtils.isOpenableVideoPath(fileName)) {
					navigateGalleryUri(chan.locator.convert(uri));
				} else {
					NavigationUtils.handleUri(this, chan.name, chan.locator.convert(uri),
							NavigationUtils.BrowserType.EXTERNAL);
				}
				return true;
			} else if (Preferences.isUseInternalBrowser()) {
				NavigationUtils.handleUri(this, chan.name, chan.locator.convert(uri),
						NavigationUtils.BrowserType.INTERNAL);
				return true;
			}
		}
		return false;
	}

	private static boolean isSingleBoardMode(Chan chan) {
		return chan.configuration.getOption(ChanConfiguration.OPTION_SINGLE_BOARD_MODE);
	}

	private static String getSingleBoardName(Chan chan) {
		return chan.configuration.getSingleBoardName();
	}

	private Page getSavedPage(SavedPageItem savedPageItem) {
		REFERENCE_FRAGMENT.setArguments(savedPageItem.stackItem.arguments);
		return REFERENCE_FRAGMENT.getPage();
	}

	private static boolean isPageEnabled(Page page) {
		if (page.content == Page.Content.MY_POSTS) {
			return true;
		}
		if (page.content == Page.Content.COMBINED_THREADS) {
			return CombinedFeedStorage.getInstance().getFeed(page.boardName) != null;
		}
		return Chan.get(page.chanName).name != null && Preferences.isChanEnabled(page.chanName);
	}

	private static Chan getAnyInstalledChan() {
		Chan chan = ChanManager.getInstance().getDefaultChan();
		if (chan == null) {
			for (Chan installedChan : ChanManager.getInstance().getAllChans()) {
				chan = installedChan;
				break;
			}
		}
		return chan;
	}

	private static Chan getLastVisitedEnabledChan() {
		String forumName = getLastVisitedEnabledForum();
		if (forumName != null && !DrawerForm.CHAN_REDDIT.equals(forumName)) {
			return Chan.get(forumName);
		}
		return ChanManager.getInstance().getDefaultChan();
	}

	private static String getLastVisitedEnabledForum() {
		String forumName = Preferences.getLastVisitedForum();
		if (DrawerForm.CHAN_REDDIT.equals(forumName)) {
			return Preferences.isRedditWebReaderEnabled() ? forumName : null;
		}
		if (forumName != null) {
			Chan chan = Chan.get(forumName);
			if (chan.name != null && Preferences.isChanEnabled(chan.name)) {
				return chan.name;
			}
		}
		return null;
	}

	private int findLastEnabledSavedPageIndex() {
		boolean hasEnabledChan = ChanManager.getInstance().getDefaultChan() != null;
		for (int i = stackPageItems.size() - 1; i >= 0; i--) {
			Page page = getSavedPage(stackPageItems.get(i));
			// Replies remain directly accessible without enabled forums, but must not become an
			// automatic back-navigation or startup fallback in that state.
			if (isPageEnabled(page) && (hasEnabledChan || page.content != Page.Content.MY_POSTS)) {
				return i;
			}
		}
		return -1;
	}

	private SavedPageItem getLastEnabledSavedPage() {
		int index = findLastEnabledSavedPageIndex();
		return index >= 0 ? stackPageItems.get(index) : null;
	}

	private int getPagesStackSize(String chanName) {
		boolean mergeChans = Preferences.isMergeChans();
		int size = 0;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/getPagesStackSize");
		if (currentFragment instanceof PageFragment && currentPageItem != null) {
			Page page = ((PageFragment) currentFragment).getPage();
			if (isPageEnabled(page) && (mergeChans || page.chanName.equals(chanName))) {
				size++;
			}
		}
		for (SavedPageItem savedPageItem : stackPageItems) {
			Page page = getSavedPage(savedPageItem);
			if (isPageEnabled(page) && (mergeChans || page.chanName.equals(chanName))) {
				size++;
			}
		}
		return size;
	}

	private SavedPageItem removeLastEnabledSavedPage() {
		int index = findLastEnabledSavedPageIndex();
		return index >= 0 ? stackPageItems.remove(index) : null;
	}

	private SavedPageItem prepareTargetPreviousPage(boolean allowForeignChan) {
		SavedPageItem saved = peekTargetPreviousPage(allowForeignChan);
		if (saved != null) stackPageItems.remove(saved);
		return saved;
	}

	private boolean hasTargetPreviousPage(boolean allowForeignChan) {
		return peekTargetPreviousPage(allowForeignChan) != null;
	}

	private SavedPageItem peekTargetPreviousPage(boolean allowForeignChan) {
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/peekTargetPreviousPage");
		if (!(currentFragment instanceof PageFragment)) return null;
		String chanName = ((PageFragment) currentFragment).getPage().chanName;
		boolean mergeChans = Preferences.isMergeChans();
		boolean allowAnyChan = currentPageItem != null && allowForeignChan && currentPageItem.allowReturn;
		for (int i = stackPageItems.size() - 1; i >= 0; i--) {
			SavedPageItem saved = stackPageItems.get(i);
			Page page = getSavedPage(saved);
			if (isPageEnabled(page) && (allowAnyChan || mergeChans || page.chanName.equals(chanName))) return saved;
		}
		return null;
	}

	private StackItem peekBackDestination(ContentFragment current) {
		if (current instanceof PageFragment) {
			SavedPageItem saved = peekTargetPreviousPage(true);
			return saved != null ? saved.stackItem : null;
		}
		if (!fragments.isEmpty()) return fragments.get(fragments.size() - 1);
		SavedPageItem saved = getLastEnabledSavedPage();
		return saved != null ? saved.stackItem : null;
	}

	private boolean navigateInitial(boolean closeOverlays) {
		if (deferContentNavigation(() -> navigateInitial(closeOverlays))) return true;
		currentPageItem = null;
		String lastVisitedForum = Preferences.getLastVisitedForum();
		if (DrawerForm.CHAN_REDDIT.equals(lastVisitedForum) && Preferences.isRedditWebReaderEnabled()) {
			navigateFragment(new RedditSectionsFragment(), null, closeOverlays);
			return true;
		}
		Chan chan = getLastVisitedEnabledChan();
		if (chan != null) {
			navigateData(chan.name, Preferences.getDefaultBoardName(chan),
					null, null, null, null, closeOverlays ? FLAG_DATA_CLOSE_OVERLAYS : 0);
			return true;
		} else if (Preferences.isRedditWebReaderEnabled()) {
			navigateFragment(new RedditSectionsFragment(), null, closeOverlays);
			return true;
		} else {
			navigateFragment(new CategoriesFragment(), null, closeOverlays);
			return false;
		}
	}

	private static final int FLAG_DATA_CLOSE_OVERLAYS = 0x00000001;
	private static final int FLAG_DATA_FROM_CACHE = 0x00000002;
	private static final int FLAG_DATA_ALLOW_RETURN = 0x00000004;

	private void navigateData(String chanName, String boardName, String threadNumber, PostNumber postNumber,
			String threadTitle, String searchQuery, int dataFlags) {
		navigateData(chanName, boardName, threadNumber, postNumber, threadTitle, searchQuery, dataFlags, null);
	}

	private void navigateData(String chanName, String boardName, String threadNumber, PostNumber postNumber,
			String threadTitle, String searchQuery, int dataFlags, ThreadMotionController.Opening opening) {
		String requestedBoard = boardName;
		if (deferContentNavigation(() -> navigateData(chanName, requestedBoard, threadNumber, postNumber,
				threadTitle, searchQuery, dataFlags, opening))) return;
		Chan chan = Chan.get(chanName);
		if (chan.name == null) {
			return;
		}
		boolean forceBoardPage = false;
		if (isSingleBoardMode(chan)) {
			boardName = getSingleBoardName(chan);
			forceBoardPage = true;
		}
		int pageFlags = 0;
		pageFlags = FlagUtils.set(pageFlags, FLAG_PAGE_CLOSE_OVERLAYS,
				FlagUtils.get(dataFlags, FLAG_DATA_CLOSE_OVERLAYS));
		pageFlags = FlagUtils.set(pageFlags, FLAG_PAGE_ALLOW_RETURN,
				FlagUtils.get(dataFlags, FLAG_DATA_ALLOW_RETURN));
		if (boardName != null || threadNumber != null || forceBoardPage) {
			pageFlags = FlagUtils.set(pageFlags, FLAG_PAGE_FROM_CACHE,
					FlagUtils.get(dataFlags, FLAG_DATA_FROM_CACHE));
			Page.Content content = searchQuery != null ? Page.Content.SEARCH
					: threadNumber == null ? Page.Content.THREADS : Page.Content.POSTS;
			navigatePage(content, chan.name, boardName, threadNumber, postNumber, threadTitle, searchQuery, pageFlags, opening);
		} else {
			String currentChanName = null;
			ContentFragment currentFragment = getCurrentFragment("FragmentAccess/navigateData");
			if (currentFragment instanceof PageFragment) {
				currentChanName = ((PageFragment) currentFragment).getPage().chanName;
			}
			if (getPagesStackSize(chan.name) == 0 || !chan.name.equals(currentChanName)) {
				navigatePage(Page.Content.BOARDS, chan.name, null, null, null, null, null, pageFlags);
			}
		}
	}

	private Pair<PageFragment, PageItem> prepareAddPage(Page.Content content,
			String chanName, String boardName, String threadNumber, String searchQuery,
			ListPage.InitRequest initRequest) {
		SavedPageItem targetSavedPageItem = null;
		Iterator<SavedPageItem> iterator = new ConcatIterable<>(preservedPageItems, stackPageItems).iterator();
		while (iterator.hasNext()) {
			SavedPageItem savedPageItem = iterator.next();
			if (getSavedPage(savedPageItem).is(content, chanName, boardName, threadNumber)) {
				targetSavedPageItem = savedPageItem;
				iterator.remove();
				break;
			}
		}

		Page page = new Page(content, chanName, boardName, threadNumber, searchQuery);
		Pair<PageFragment, PageItem> pair;
		if (targetSavedPageItem != null) {
			Page savedPage = getSavedPage(targetSavedPageItem);
			if (savedPage.equals(page)) {
				pair = targetSavedPageItem.create();
			} else {
				pair = targetSavedPageItem.createWithNewPage(page);
			}
		} else {
			PageFragment pageFragment = new PageFragment(page, UUID.randomUUID().toString());
			PageItem pageItem = new PageItem();
			pair = new Pair<>(pageFragment, pageItem);
		}
		if (initRequest != null) {
			pair.first.setInitRequest(initRequest);
		}

		boolean mergeChans = Preferences.isMergeChans();
		int depth = 0;
		// Remove deep search, boards, etc pages if they are deep in stack
		for (int i = stackPageItems.size() - 1; i >= 0; i--) {
			SavedPageItem savedPageItem = stackPageItems.get(i);
			Page savedPage = getSavedPage(savedPageItem);
			if (savedPage.chanName.equals(chanName) || mergeChans && isPageEnabled(savedPage)) {
				if (depth++ >= 2 && savedPage.canRemoveFromStackIfDeep()) {
					stackPageItems.remove(i);
					if (!savedPage.canDestroyIfNotInStack()) {
						preservedPageItems.add(savedPageItem);
					}
				}
			}
		}
		return pair;
	}

	private static final int FLAG_PAGE_CLOSE_OVERLAYS = 0x00000001;
	private static final int FLAG_PAGE_FROM_CACHE = 0x00000002;
	private static final int FLAG_PAGE_ALLOW_RETURN = 0x00000004;
	private static final int FLAG_PAGE_RESET_SCROLL = 0x00000008;
	private static final int FLAG_PAGE_OPEN_CATALOG = 0x00000010;

	private void navigatePage(Page.Content content, String chanName, String boardName,
			String threadNumber, PostNumber postNumber, String threadTitle, String searchQuery, int pageFlags) {
		navigatePage(content, chanName, boardName, threadNumber, postNumber, threadTitle, searchQuery, pageFlags, null);
	}

	private void navigatePage(Page.Content content, String chanName, String boardName,
			String threadNumber, PostNumber postNumber, String threadTitle, String searchQuery, int pageFlags,
			ThreadMotionController.Opening opening) {
		if (deferContentNavigation(() -> navigatePage(content, chanName, boardName, threadNumber, postNumber,
				threadTitle, searchQuery, pageFlags, opening))) return;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/navigatePage");
		Page currentPage = currentFragment instanceof PageFragment
				? ((PageFragment) currentFragment).getPage() : null;
		boolean openCatalog = FlagUtils.get(pageFlags, FLAG_PAGE_OPEN_CATALOG);
		if (currentPage != null && currentPage.is(content, chanName, boardName, threadNumber) && searchQuery == null) {
			if (currentPageItem == null && (content == Page.Content.BOARDS || content == Page.Content.THREADS)) {
				// The current page may already have been removed from the stack.
				Iterator<SavedPageItem> iterator = new ConcatIterable<>(preservedPageItems, stackPageItems).iterator();
				while (iterator.hasNext()) {
					if (getSavedPage(iterator.next()).is(content, chanName, boardName, null)) {
						iterator.remove();
						break;
					}
				}
				currentPageItem = new PageItem();
				currentPageItem.createdRealtime = SystemClock.elapsedRealtime();
			}
			if (currentPageItem != null) {
				if (FlagUtils.get(pageFlags, FLAG_PAGE_CLOSE_OVERLAYS)) {
					closeOverlaysForNavigation();
				}
				currentPageItem.allowReturn &= FlagUtils.get(pageFlags, FLAG_PAGE_ALLOW_RETURN);
				PageFragment pageFragment = (PageFragment) currentFragment;
				if (openCatalog) pageFragment.openCatalog();
				else pageFragment.updatePageConfiguration(postNumber);
				invalidateHomeUpState();
				return;
			}
		}
		Pair<PageFragment, PageItem> pair;
		boolean fromCache = FlagUtils.get(pageFlags, FLAG_PAGE_FROM_CACHE);
		switch (content) {
			case THREADS: {
				pair = prepareAddPage(content, chanName, boardName, null, null,
						openCatalog ? ListPage.InitRequest.catalog() : new ListPage.InitRequest(!fromCache, null, null));
				break;
			}
			case COMBINED_THREADS: {
				pair = prepareAddPage(content, chanName, boardName, null, null,
						new ListPage.InitRequest(!fromCache, null, null));
				break;
			}
			case POSTS: {
				pair = prepareAddPage(content, chanName, boardName, threadNumber, null,
						new ListPage.InitRequest(!fromCache, postNumber, threadTitle));
				break;
			}
			case SEARCH: {
				pair = prepareAddPage(content, chanName, boardName, null, searchQuery,
						new ListPage.InitRequest(!fromCache, null, null));
				break;
			}
			case ARCHIVE:
			case BOARDS:
			case USER_BOARDS:
			case MY_POSTS:
			case HISTORY: {
				pair = prepareAddPage(content, chanName, boardName, null, null, null);
				break;
			}
			default: {
				throw new RuntimeException();
			}
		}
		if (content == Page.Content.POSTS) {
			Page thread = pair.first.getPage();
			Page origin = currentPage;
			if (currentPage != null && currentPage.content == Page.Content.POSTS) {
				origin = ((PageFragment) currentFragment).getThreadListOrigin();
			}
			pair.first.setThreadListOrigin(isThreadListOrigin(origin, thread)
					? origin : ThreadListNavigation.fallback(thread));
		}
		pair.second.allowReturn = FlagUtils.get(pageFlags, FLAG_PAGE_ALLOW_RETURN);
		if (FlagUtils.get(pageFlags, FLAG_PAGE_RESET_SCROLL)) {
			pair.first.requestResetScroll();
		}
		navigateFragment(pair.first, pair.second, FlagUtils.get(pageFlags, FLAG_PAGE_CLOSE_OVERLAYS),
				navigationMotionTransition(), opening);
	}

	private int navigationMotionTransition() {
		int scoped = contentNavigation.requestTransition();
		return scoped != FragmentTransaction.TRANSIT_NONE ? scoped : drawerNavigation.isPerforming()
				? FragmentTransaction.TRANSIT_FRAGMENT_FADE : FragmentTransaction.TRANSIT_FRAGMENT_OPEN;
	}

	private void navigateSavedPage(SavedPageItem savedPageItem, boolean closeOverlays) {
		navigateSavedPage(savedPageItem, closeOverlays, navigationMotionTransition());
	}

	private void navigateSavedPage(SavedPageItem savedPageItem, boolean closeOverlays, int motionTransition) {
		Pair<PageFragment, PageItem> pair = savedPageItem.create();
		navigateFragment(pair.first, pair.second, closeOverlays, motionTransition);
	}

	private boolean isThreadListOrigin(Page origin, Page thread) {
		CombinedFeedStorage.Feed feed = origin != null && origin.content == Page.Content.COMBINED_THREADS
				? CombinedFeedStorage.getInstance().getFeed(origin.boardName) : null;
		return ThreadListNavigation.matches(origin, thread, feed) && isPageEnabled(origin);
	}

	private boolean handleThreadToolbarAction(PageFragment fragment) {
		if (fragment.getPage().content != Page.Content.POSTS || fragment.isSearchMode()) return false;
		switch (Preferences.getEffectiveThreadToolbarAction()) {
			case BACK: return false;
			case HIDDEN: return true;
			case THREAD_LIST: {
				// Respect local Back handling without changing the system Back policy.
				if (!fragment.onBackPressed()) returnToThreadList(fragment);
				return true;
			}
			default: return false;
		}
	}

	private void returnToThreadList(PageFragment fragment) {
		finishLocalToolbarMotion();
		Page thread = fragment.getPage();
		Page origin = fragment.getThreadListOrigin();
		Page target = isThreadListOrigin(origin, thread) ? origin : ThreadListNavigation.fallback(thread);
		SavedPageItem savedTarget = null;
		for (int i = stackPageItems.size() - 1; i >= 0; i--) {
			if (getSavedPage(stackPageItems.get(i)).equals(target)) {
				// Pop to the actual source list. Keep skipped thread states available in the drawer.
				while (stackPageItems.size() - 1 > i) {
					preservedPageItems.add(stackPageItems.remove(stackPageItems.size() - 1));
				}
				savedTarget = stackPageItems.remove(i);
				break;
			}
		}
		if (savedTarget == null) {
			Iterator<SavedPageItem> iterator = preservedPageItems.iterator();
			while (iterator.hasNext()) {
				SavedPageItem item = iterator.next();
				if (getSavedPage(item).equals(target)) {
					savedTarget = item;
					iterator.remove();
					break;
				}
			}
		}
		if (currentPageItem != null) {
			if (!Preferences.isCloseOnBack()) {
				preservedPageItems.add(currentPageItem.toSaved(getSupportFragmentManager(), fragment));
			}
			// Do not push the outgoing thread behind its own list and create a Back navigation cycle.
			currentPageItem = null;
		}
		if (savedTarget != null) {
			// No InitRequest: keep the cached list, filters and reading position without forcing refresh.
			navigateSavedPage(savedTarget, true, FragmentTransaction.TRANSIT_FRAGMENT_CLOSE);
		} else {
			// No cached list (e.g. a deep link or an evicted feed): the list performs its normal initial load.
			PageFragment destination = new PageFragment(target, UUID.randomUUID().toString());
			navigateFragment(destination, new PageItem(), true, FragmentTransaction.TRANSIT_FRAGMENT_CLOSE);
		}
	}

	@Override
	public void pushFragment(ContentFragment fragment) {
		if (deferContentNavigation(() -> pushFragment(fragment))) return;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/pushFragment");
		if (currentFragment != null && !(currentFragment instanceof PageFragment)) {
			StackItem stackItem = new StackItem(getSupportFragmentManager(), currentFragment, null);
			fragments.add(stackItem);
		}
		navigateFragment(fragment, null, true);
	}

	@Override
	public void animateContentBack(ContentFragment owner, Runnable change) {
		if (owner != getCurrentFragment("FragmentAccess/animateContentBack") || owner.getView() == null) return;
		ScreenMotionController.Session session = screenMotion != null
				? screenMotion.prepare(owner, owner, FragmentTransaction.TRANSIT_FRAGMENT_CLOSE, false) : null;
		try {
			change.run();
			if (session != null) {
				session.bind(owner.requireView());
				android.animation.Animator animator = session.createAnimator(null);
				if (animator != null) animator.start();
			}
		} catch (RuntimeException | Error e) {
			if (session != null) session.finish();
			throw e;
		}
	}

	private void navigateFragment(ContentFragment fragment, PageItem pageItem, boolean closeOverlays) {
		navigateFragment(fragment, pageItem, closeOverlays, navigationMotionTransition());
	}

	private void navigateFragment(ContentFragment fragment, PageItem pageItem, boolean closeOverlays,
			int motionTransition) {
		navigateFragment(fragment, pageItem, closeOverlays, motionTransition, null);
	}

	private void navigateFragment(ContentFragment fragment, PageItem pageItem, boolean closeOverlays,
			int motionTransition, ThreadMotionController.Opening opening) {
		navigateFragment(fragment, pageItem, closeOverlays, motionTransition, opening, true);
	}

	private void navigateFragment(ContentFragment fragment, PageItem pageItem, boolean closeOverlays,
			int motionTransition, ThreadMotionController.Opening opening, boolean animate) {
		if (deferContentNavigation(() -> navigateFragment(fragment, pageItem, closeOverlays,
				motionTransition, opening, animate))) return;
		if (replySwipeOverlap != null) replySwipeOverlap.keepOnly(fragment);
		if (closeOverlays) {
			closeOverlaysForNavigation();
		}
		FragmentManager fragmentManager = getSupportFragmentManager();
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/navigateFragment");
		recordBackRoute("navigate", currentFragment, fragment.getBackPreviewKey(), fragment.getClass().getSimpleName(), -1);
		if (screenMotion != null) screenMotion.finish();
		if (threadMotion != null) threadMotion.finish();
		boolean predictiveCommit = predictiveNavigationDispatch && predictiveBack != null &&
				predictiveBack.isDestination(fragment.getBackPreviewKey());
		if (predictiveBack != null && !predictiveCommit) {
			predictiveBack.finish();
			finishLocalToolbarMotion();
			int action = currentFragment != null ? localBackAction(currentFragment) : 0;
			boolean searchPreview = action == 3 && currentFragment.canRememberSearchPreview()
					&& !com.mishiranu.dashchan.widget.PredictiveBackMotion.isImeVisible(getWindow().getDecorView());
			if (currentFragment != null && (action == 0 || searchPreview) && !isInPictureInPictureMode()) {
				if (searchPreview && VideoDiagnostics.isExtendedRecording())
					VideoDiagnostics.recordUi("back_capture search_preview=eligible");
				predictiveBack.remember(currentFragment.getBackPreviewKey());
			} else if (currentFragment != null) {
				com.mishiranu.dashchan.media.VideoDiagnostics.recordBackPreviewEvent(
						currentFragment.getBackPreviewKey(), "capture_not_requested_local_action_or_pip");
				if (com.mishiranu.dashchan.media.VideoDiagnostics.isExtendedRecording()) {
					recordBackRoute("capture_not_requested", currentFragment, fragment.getBackPreviewKey(),
							fragment.getClass().getSimpleName(), action);
				}
				predictiveBack.forget(currentFragment.getBackPreviewKey());
			}
		}
		ThreadMotionController.Session session = animate && !predictiveCommit && threadMotion != null
				? threadMotion.prepare(currentFragment, fragment, motionTransition, opening) : null;
		fragment.setThreadMotionSession(session);
		ScreenMotionController.Session screenSession = animate && !predictiveCommit && screenMotion != null
				? screenMotion.prepare(currentFragment, fragment, motionTransition, session != null) : null;
		fragment.setScreenMotionSession(screenSession);
		if (currentFragment instanceof PageFragment) {
			// currentPageItem == null means page was deleted
			if (currentPageItem != null) {
				Bundle outgoingArguments = currentFragment.getArguments();
				if (outgoingArguments != null && outgoingArguments.getBoolean(PageItem.EXTRA_THREAD_DELETED, false)) {
					pageCleanupDeletedDirty = true;
				}
				stackPageItems.add(currentPageItem.toSaved(fragmentManager,
						(PageFragment) currentFragment));
			}
			if (fragment instanceof PageFragment) {
				PostingService.clearNewThreadData();
			}
		} else if (fragment instanceof PageFragment) {
			fragments.clear();
		}

		// Install only after predictive Back remembers the neutral outgoing page.
		if (replySwipeOverlap != null) replySwipeOverlap.install(fragment);
		if (currentFragment != null) {
			currentFragment.onTerminate();
		}
		ClickableToast.cancel();
		InputMethodManager inputMethodManager = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
		if (inputMethodManager != null) {
			View view = getCurrentFocus();
			inputMethodManager.hideSoftInputFromWindow((view != null
					? view : getWindow().getDecorView()).getWindowToken(), 0);
		}
		if (pageItem != null) {
			pageItem.createdRealtime = SystemClock.elapsedRealtime();
			touchPageVisit(fragment, true);
		}
		// Configuration belongs to this destination and runs after its own commit, not via a getter flush.
		try {
			commitContentFragment(fragment, pageItem, animate, motionTransition);
		} catch (RuntimeException | Error e) {
			if (screenMotion != null) screenMotion.finish();
			if (threadMotion != null) threadMotion.finish();
			throw e;
		}

		if (currentFragment instanceof PageFragment || fragment instanceof PageFragment) {
			pruneClosedPageRetainables(fragment);
		}
		scheduleSystemBackCallbackUpdate();
	}

	private void closeOverlaysForNavigation() {
		navigateOrCloseGallery(null);
		if (!wideMode) {
			drawerLayout.closeDrawers();
		}
	}

	private boolean scheduleDrawerNavigation(Runnable navigation) { return drawerNavigation.schedule(navigation); }

	private void runPendingDrawerNavigation() { drawerNavigation.runPending(); }

	@Override
	public boolean deferUiWorkUntilDrawerIdle(Runnable runnable) { return drawerNavigation.deferUiWork(runnable); }

	private void finishDrawerNavigationTransition() { drawerNavigation.finishTransition(); }

	private void updatePostFragmentConfiguration() {
		updatePostFragmentConfiguration(getCurrentFragment("FragmentAccess/updatePostFragmentConfiguration"));
	}

	private void updatePostFragmentConfiguration(ContentFragment currentFragment) {
		String chanName;
		String drawerChanName;
		if (currentFragment instanceof PageFragment) {
			chanName = ((PageFragment) currentFragment).getPage().chanName;
			drawerChanName = chanName;
			Preferences.setLastVisitedForum(chanName);
		} else if ((currentFragment instanceof RedditSectionsFragment ||
				currentFragment instanceof RedditWebReaderFragment) &&
				Preferences.isRedditWebReaderEnabled()) {
			chanName = null;
			drawerChanName = DrawerForm.CHAN_REDDIT;
			Preferences.setLastVisitedForum(DrawerForm.CHAN_REDDIT);
		} else {
			// Utility screens retain the selected forum, regardless of background saved pages.
			String selectedForum = getLastVisitedEnabledForum();
			if (selectedForum != null) {
				chanName = DrawerForm.CHAN_REDDIT.equals(selectedForum) ? null : selectedForum;
				drawerChanName = selectedForum;
			} else {
				SavedPageItem savedPageItem = getLastEnabledSavedPage();
				if (savedPageItem != null) {
					chanName = getSavedPage(savedPageItem).chanName;
					drawerChanName = chanName;
				} else {
					Chan chan = getLastVisitedEnabledChan();
					chanName = chan != null ? chan.name : null;
					drawerChanName = chanName;
				}
			}
		}
		if (currentFragment instanceof PageFragment) {
			expandedScreen.removeLocker(LOCKER_NON_PAGE);
		} else {
			expandedScreen.addLocker(LOCKER_NON_PAGE);
		}
		watcherServiceClient.updateConfiguration(chanName);
		drawerForm.updateConfiguration(drawerChanName);
		invalidateHomeUpState();
	}

	@Override
	public void onDialogStackOpen() {
		if (!wideMode) {
			drawerLayout.closeDrawers();
		}
	}

	@Override
	public DownloadService.Binder getDownloadBinder() {
		return downloadBinder;
	}

	@Override
	public WatcherService.Client getWatcherClient() {
		return watcherServiceClient;
	}

	@Override
	public UiManager getUiManager() {
		return uiManager;
	}

	@Override
	public ListPage.Retainable getRetainableExtra(String retainId) {
		return instanceViewModel.extras.get(retainId);
	}

	@Override
	public void storeRetainableExtra(String retainId, ListPage.Retainable extra) {
		if (extra != null) {
			instanceViewModel.extras.put(retainId, extra);
		} else {
			instanceViewModel.extras.remove(retainId);
		}
	}

	@Override
	public void invalidateHomeUpState() {
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/invalidateHomeUpState");
		if (currentFragment != null && currentFragment.isSearchMode()) {
			setDrawerIndicatorMode(DrawerToggle.Mode.UP);
		} else {
			boolean displayUp;
			if (currentFragment instanceof PageFragment) {
				Page page = ((PageFragment) currentFragment).getPage();
				if (page.content == Page.Content.POSTS
						&& Preferences.getEffectiveThreadToolbarAction() == Preferences.ThreadToolbarAction.HIDDEN) {
					// Remove the navigation slot itself so the title can occupy the released space.
					setDrawerIndicatorMode(DrawerToggle.Mode.DISABLED);
					return;
				}
				switch (page.content) {
					case THREADS: {
						displayUp = getPagesStackSize(page.chanName) > 1;
						break;
					}
					case POSTS:
					case SEARCH:
					case ARCHIVE: {
						displayUp = true;
						break;
					}
					case BOARDS:
					case USER_BOARDS:
					case MY_POSTS:
					case HISTORY: {
						displayUp = page.boardName != null || getPagesStackSize(page.chanName) > 1;
						break;
					}
					default: {
						displayUp = false;
						break;
					}
				}
			} else {
				displayUp = getLastEnabledSavedPage() != null || !fragments.isEmpty();
			}
			setDrawerIndicatorMode(displayUp ? DrawerToggle.Mode.UP : wideMode
					? DrawerToggle.Mode.DISABLED : DrawerToggle.Mode.DRAWER);
		}
	}

	private void setDrawerIndicatorMode(DrawerToggle.Mode mode) {
		drawerToggle.setDrawerIndicatorMode(mode);
		if (toolbarHolder != null && toolbarHolder.toolbar instanceof CompactToolbar toolbar) {
			toolbar.setButtonGestureProtection(Preferences.isLenovoTb375fcBackFixEnabled(), mode == DrawerToggle.Mode.UP);
		}
	}

	private void updateWideConfiguration(boolean forced) {
		Configuration configuration = getResources().getConfiguration();
		boolean newWideMode = ViewUtils.isDrawerLockable(this) && Preferences.isDrawerLocked();
		if (wideMode != newWideMode || forced) {
			if (drawerMotion != null) drawerMotion.suspend();
			wideMode = newWideMode;
			if (!forced) {
				expandedScreen.setDrawerOverToolbarEnabled(!wideMode);
			}
			drawerLayout.setDrawerLockMode(wideMode ? CustomDrawerLayout.LOCK_MODE_LOCKED_CLOSED
					: CustomDrawerLayout.LOCK_MODE_UNLOCKED);
			drawerWide.setVisibility(wideMode ? View.VISIBLE : View.GONE);
			ViewUtils.removeFromParent(drawerParent);
			(wideMode ? drawerWide : drawerCommon).addView(drawerParent);
			drawerForm.setDrawerAlwaysVisible(wideMode);
			if (drawerMotion != null && !wideMode) drawerMotion.resume();
			invalidateHomeUpState();
		}
		float density = ResourceUtils.obtainDensity(this);
		int actionBarSize = getResources().getDimensionPixelSize(ResourceUtils.getResourceId(this,
				android.R.attr.actionBarSize, 0));
		int drawerWidth = Math.min(ViewUtils.getWindowContentSize(this).x - actionBarSize,
				(int) (320 * density + 0.5f));
		drawerCommon.getLayoutParams().width = drawerWide.getLayoutParams().width = drawerWidth;
	}

	@Override
	public boolean requestStorage() {
		if (storageRequestState == StorageRequestState.NONE) {
			storageRequestState = StorageRequestState.INSTRUCTIONS;
			showStorageInstructionsDialog();
			return true;
		}
		return false;
	}

	@Override
	protected void onStart() {
		super.onStart();
		if (drawerMotion != null) drawerMotion.resume();

		if (!instanceViewModel.updateCheckStarted && Preferences.isUpdateAutoCheckEnabled()) {
			instanceViewModel.updateCheckStarted = true;
			UpdateDialogHelper.checkAutomatically(this);
		}
		handleChansChangedDelayed();
		watcherServiceClient.notifyForeground();
	}

	@Override
	protected void onResume() {
		super.onResume();
		if (deferredVaultPages && ProfileVault.canReadPages() && !SecurityStore.locked(this)) {
			deferredVaultPages = false;
			restoreStartupContent(null);
		}
		touchPageVisit(getCurrentFragment("FragmentAccess/pageVisitResume"), false);
		requestPageCleanup();
		backGestureAborted = false;
		backInvocationHandled = false;
		prepareBackPreview();
		if (predictiveBack != null) predictiveBack.recordState("host_resume");
		if (drawerMotion != null && !wideMode) drawerMotion.resume();
		if (expandedScreen != null) expandedScreen.refreshSystemBarAppearance();
		drawerForm.setHostResumed(true);
		if (ThemeEngine.isDynamicThemeOutdated(this)) {
			recreate();
			return;
		}
		updateSystemBackCallback();

		drawerForm.updateRestartViewVisibility();
		drawerForm.updateItems(true, true);
		updateWideConfiguration(false);
		handleChansChangedDelayed();
		ClickableToast.register(this);
		ForegroundManager.getInstance().register(this);

		Intent navigateIntentOnResume = this.navigateIntentOnResume;
		this.navigateIntentOnResume = null;
		if (navigateIntentOnResume != null) {
			navigateIntentUnchecked(navigateIntentOnResume);
		}
		if (securityPendingIntent != null && !com.mishiranu.dashchan.content.security.SecurityStore.locked(this)) {
			Intent pending = securityPendingIntent; securityPendingIntent = null;
			navigateIntentUnchecked(pending);
		}

		if (downloadBinder != null) {
			downloadBinder.notifyReadyToHandleRequests();
		}
	}

	@Override
	protected void onPostResume() {
		super.onPostResume();
		scheduleContentNavigationDrain();
		requestSoyjakRefreshDrain();
		String token = VideoPipActivity.getPendingGalleryReturnToken();
		if (token == null) return;
		FragmentManager manager = getSupportFragmentManager();
		VideoDiagnostics.recordUi("pip_return host_post_resume saved=" + manager.isStateSaved()
				+ " changing=" + isChangingConfigurations() + " finishing=" + isFinishing());
		if (isFinishing() || isDestroyed() || isChangingConfigurations() || manager.isStateSaved()) return;
		String tag = GalleryOverlay.class.getName();
		GalleryOverlay current = (GalleryOverlay) manager.findFragmentByTag(tag);
		if (current != null && current.isPictureInPictureRestore(token)) {
			VideoDiagnostics.recordUi("pip_return host_target_already_present removing=" + current.isRemoving());
			return;
		}
		GalleryOverlay restored = VideoPipActivity.createPendingGalleryReturnOverlay();
		if (restored == null) return;
		showPictureInPictureReturnCover(token);
		// Synchronous installation avoids marking the request delivered while its
		// asynchronous fragment transaction can still be lost during recreation.
		if (current != null) current.dismissNow();
		restored.showNow(manager, tag);
		VideoDiagnostics.recordUi("pip_return host_target_installed");
	}

	@Override
	public void onWindowFocusChanged(boolean hasFocus) {
		super.onWindowFocusChanged(hasFocus);
		if (hasFocus) { backGestureAborted = false; backInvocationHandled = false; prepareBackPreview(); }
		if (!hasFocus) {
			finishThreadBackTrace("focus_lost");
			if (replySwipeOverlap != null) replySwipeOverlap.finish();
			resetPredictiveBackView(false);
			if (drawerMotion != null) drawerMotion.recover(false);
			settleThreadBackTrace();
		}
		if (hasFocus && expandedScreen != null) expandedScreen.refreshSystemBarAppearance();
		if (predictiveBack != null) predictiveBack.recordState("host_focus focused=" + hasFocus);
		updateSystemBackCallback();
	}

	private void showPictureInPictureReturnCover(String token) {
		clearPictureInPictureReturnCover("replaced");
		Bitmap frame = VideoPipActivity.getPendingGalleryReturnPreview(token);
		ImageView cover = new ImageView(this);
		cover.setBackgroundColor(Color.BLACK);
		cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
		cover.setImageBitmap(frame);
		cover.setClickable(true);
		cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		// The dialog is a separate window. Cover the thread before installing it,
		// and keep this snapshot until the dialog has submitted its first frame.
		ViewGroup decor = (ViewGroup) getWindow().getDecorView();
		decor.addView(cover, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.MATCH_PARENT));
		pictureInPictureReturnCover = cover;
		pictureInPictureReturnCoverToken = token;
		ConcurrentUtils.HANDLER.postDelayed(pictureInPictureReturnCoverTimeout, 5000L);
		VideoDiagnostics.recordUi("pip_return host_cover_shown snapshot=" + (frame != null));
	}

	public void onPictureInPictureGalleryDrawn(String token) {
		if (token != null && token.equals(pictureInPictureReturnCoverToken)) {
			clearPictureInPictureReturnCover("gallery_frame");
		}
	}

	public void onPictureInPictureGalleryClosed(String token) {
		if (token != null && token.equals(pictureInPictureReturnCoverToken)) {
			clearPictureInPictureReturnCover("gallery_closed");
		}
	}

	private void clearPictureInPictureReturnCover(String reason) {
		ConcurrentUtils.HANDLER.removeCallbacks(pictureInPictureReturnCoverTimeout);
		if (pictureInPictureReturnCover != null) {
			ViewUtils.removeFromParent(pictureInPictureReturnCover);
			// The same bitmap belongs to the gallery preview: do not recycle it here.
			pictureInPictureReturnCover.setImageDrawable(null);
			pictureInPictureReturnCover = null;
			VideoDiagnostics.recordUi("pip_return host_cover_removed reason=" + reason);
		}
		pictureInPictureReturnCoverToken = null;
	}

	@Override
	protected void onPause() {
		ConcurrentUtils.HANDLER.removeCallbacks(pageCleanup);
		pageCleanupPosted = false;
		touchPageVisit(getCurrentFragment("FragmentAccess/pageVisitPause"), false);
		if (replySwipeOverlap != null) replySwipeOverlap.finish();
		if (predictiveBack != null) predictiveBack.recordState("host_pause changing_configuration="
				+ isChangingConfigurations());
		drawerForm.setHostResumed(false);
		if (drawerMotion != null) drawerMotion.suspend();
		resetPredictiveBackView(false);
		// A transient pause (for example, posting) must not erase the previous page.
		// No background capture jobs. The process store survives window teardown within its memory budget.
		savePagesSession();
		super.onPause();
	}

	@Override
	protected void onUserLeaveHint() {
		super.onUserLeaveHint();
		if (Preferences.isVideoPictureInPicture() && Preferences.isVideoPictureInPictureAuto()) {
			String tag = GalleryOverlay.class.getName();
			GalleryOverlay galleryOverlay = (GalleryOverlay) getSupportFragmentManager().findFragmentByTag(tag);
			if (galleryOverlay != null) {
				galleryOverlay.enterPictureInPictureIfPlaying();
			}
		}
	}

	@Override
	protected void onStop() {
		if (predictiveBack != null) predictiveBack.recordState("host_stop changing_configuration="
				+ isChangingConfigurations());
		finishLocalToolbarMotion();
		if (screenMotion != null) screenMotion.finish();
		if (threadMotion != null) threadMotion.finish();
		resetPredictiveBackView(false);
		if (drawerMotion != null) drawerMotion.suspend();
		clearPictureInPictureReturnCover("host_stop");
		super.onStop();
		if (VideoPipActivity.getPendingGalleryReturnToken() != null) {
			VideoDiagnostics.recordUi("pip_return host_stop changing=" + isChangingConfigurations()
					+ " deferred_intent=" + (navigateIntentOnResume != null));
		}

		// Intent is valid only for onNewIntent -> onResume behavior
		navigateIntentOnResume = null;
	}

	@Override
	protected void onDestroy() {
		dropThreadScrollAfterBack();
		ConcurrentUtils.HANDLER.removeCallbacks(soyjakRefreshDrain);
		ConcurrentUtils.HANDLER.removeCallbacks(pageCleanup);
		if (replySwipeOverlap != null) replySwipeOverlap.close();
		if (drawerForm != null) drawerForm.dispose();
		if (expandedScreen != null) expandedScreen.dispose();
		finishLocalToolbarMotion();
		if (screenMotion != null) screenMotion.finish();
		if (threadMotion != null) threadMotion.clear();
		if (predictiveBack != null) predictiveBack.close();
		finishPredictiveTextSelection();
		contentNavigation.close();
		getSupportFragmentManager().unregisterFragmentLifecycleCallbacks(contentLifecycle);
		super.onDestroy();
	}

	@Override
	protected void onFinish() {
		clearPictureInPictureReturnCover("host_finish");
		ConcurrentUtils.HANDLER.removeCallbacks(applyTextScaleChanges);
		super.onFinish();

		if (postingBinder != null) {
			postingBinder.unregister(postingGlobalCallback);
			postingBinder = null;
		}
		if (downloadBinder != null) {
			downloadBinder.unregister(downloadCallback);
			downloadBinder = null;
		}
		unbindService(postingConnection);
		unbindService(downloadConnection);
		watcherServiceClient.setCallback(null);
		FavoritesStorage.getInstance().getObservable().unregister(this);
		CombinedFeedStorage.getInstance().getObservable().unregister(this);
		RedditPageStorage.getInstance().getObservable().unregister(this);
		Preferences.PREFERENCES.unregister(preferencesListener);
		ChanManager.getInstance().observable.unregister(chanManagerCallback);
		PerformanceDiagnostics.run("finish.chanConfiguration", () -> {
			for (Chan chan : ChanManager.getInstance().getAvailableChans()) {
				chan.configuration.commit();
			}
		});
		NotificationManager notificationManager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
		notificationManager.cancel(C.NOTIFICATION_ID_UPDATES);
		PerformanceDiagnostics.run("finish.favorites", () -> FavoritesStorage.getInstance().await(true));
		PerformanceDiagnostics.run("finish.combinedFeed", () -> CombinedFeedStorage.getInstance().await(true));
		PerformanceDiagnostics.run("finish.redditPages", () -> RedditPageStorage.getInstance().await(true));
	}

	@Override
	protected void onPostCreate(Bundle savedInstanceState) {
		super.onPostCreate(savedInstanceState);
		drawerToggle.syncState();
	}

	@Override
	public boolean onSearchRequested() {
		if (deferContentNavigation(this::onSearchRequested)) return true;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onSearchRequested");
		return currentFragment != null && currentFragment.onSearchRequested();
	}

	void returnFromReadVerification(BrowserFragment owner, Runnable action) {
		if (owner != getCurrentFragment("FragmentAccess/readVerification") || isContentObscured()) return;
		if (backGestureStarted) {
			// Leave the current gesture in charge. The user can retry the current document after it ends.
			owner.allowRecoveryRetry();
		} else if (!deferContentNavigation(() -> returnFromReadVerification(owner, action))) {
			action.run();
		}
	}

	@Override
	public void removeFragment() {
		ContentFragment requestSource = getCurrentFragment("FragmentAccess/removeFragmentSource");
		if (deferContentNavigation(() -> {
			if (getCurrentFragment("FragmentAccess/removeFragmentTarget") == requestSource) removeFragment();
		})) return;
		onBackPressed(true, false, () -> navigateInitial(true));
	}

	private long backPressed = 0;
	private boolean backGestureStarted, backGestureAborted, postingBackGesture;
	private boolean skipThreadBackTouch;
	private record ThreadScrollAfterBack(PageFragment page, View root, int width, int height,
			DeferredThreadScroll input) {}
	private ThreadScrollAfterBack threadScrollAfterBack;
	private long threadBackTraceId, threadBackLastProgress, threadBackLastSample;
	private int threadBackProgressCount, threadBackBlockedDowns;
	private float threadBackLatestProgress;
	private String threadBackTraceResult;
	private int backGestureLocalAction, backGestureEdge;
	private long backGestureLocalRevision;
	private Object backGestureLocalOwner;
	private boolean backInvocationHandled;
	private ContentFragment backGestureSource;
	private StackItem backGestureDestination;
	private com.mishiranu.dashchan.widget.PredictiveTransition searchBack;
	private com.mishiranu.dashchan.widget.PredictiveTextSelection predictiveTextSelection;
	private void onPredictiveBackStateChanged() {
		// Keep native editor windows hidden through recovery, not just until finger-up.
		if (predictiveBack == null || !predictiveBack.isBusy()) {
			finishPredictiveTextSelection();
			settleThreadBackTrace();
			if (com.mishiranu.dashchan.util.InputGestureDiagnostics.isRecording()
					&& backGestureSource instanceof PageFragment page && page.isThreadPage()
						&& page == getCurrentFragment("FragmentAccess/backRecoveryLog")) {
				page.onThreadPredictiveBack("settled", false);
				com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout, "thread_back_owners",
						"stage=settled " + describeBackInputOwners());
			}
		}
		scheduleSystemBackCallbackUpdate();
		dispatchThreadScrollAfterBack();
	}
	private void finishPredictiveTextSelection() {
		com.mishiranu.dashchan.widget.PredictiveTextSelection previous = predictiveTextSelection;
		predictiveTextSelection = null;
		if (previous != null) previous.close();
	}
	private RedditWebReaderFragment webBack;
	private boolean isWebBackBusy() { return webBack != null && webBack.isHistoryBackBusy(); }
	private View backGestureSearch;
	private long backGestureSearchRevision;
	private boolean isSearchBackBusy() { return searchBack != null && searchBack.isBusy(); }
	private void prepareBackPreview() {
		ContentFragment current = getCurrentFragment("FragmentAccess/prepareBackPreview");
		if (predictiveBack != null && current != null && !isInPictureInPictureMode()) {
			pruneBackPreviews(current);
			StackItem previous = peekBackDestination(current);
			recordBackRoute("prepare", current, previous != null ? previous.backPreviewKey : null,
					previous != null ? previous.className : "none", 0);
			predictiveBack.prepare(current.getBackPreviewKey(), previous != null ? previous.backPreviewKey : null);
		}
	}
	private void pruneBackPreviews(ContentFragment current) {
		if (predictiveBack == null || current == null || contentNavigation.isPending()
				|| contentNavigation.hasRequests()) return;
		recordBackRoute("prune", current, null, "none", -1);
		java.util.Set<Object> reachable = new java.util.HashSet<>();
		reachable.add(current.getBackPreviewKey());
		for (StackItem item : fragments) reachable.add(item.backPreviewKey);
		for (SavedPageItem item : new ConcatIterable<>(stackPageItems, preservedPageItems)) {
			if (item.stackItem != null) reachable.add(item.stackItem.backPreviewKey);
		}
		predictiveBack.retainReachable(reachable);
	}

	private static String backRouteKind(ContentFragment fragment) {
		if (fragment == null) return "none";
		return fragment instanceof PageFragment ? "PageFragment/" + ((PageFragment) fragment).getPage().content.name()
				: fragment.getClass().getSimpleName();
	}

	/** Developer-owned screen types and capture-local aliases only; no board/thread/query values. */
	private void recordBackRoute(String stage, ContentFragment source, Object target, String targetKind, int localAction) {
		if (!com.mishiranu.dashchan.media.VideoDiagnostics.isExtendedRecording()) return;
		com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("back_route stage=" + stage
				+ " source_route=" + com.mishiranu.dashchan.media.VideoDiagnostics.backRouteId(
						source != null ? source.getBackPreviewKey() : null)
				+ " source_kind=" + backRouteKind(source)
				+ " target_route=" + com.mishiranu.dashchan.media.VideoDiagnostics.backRouteId(target)
				+ " target_kind=" + targetKind + " local_action=" + localAction
				+ " fragments=" + fragments.size() + " stack_pages=" + stackPageItems.size()
				+ " preserved_pages=" + preservedPageItems.size() + " current_page_item=" + (currentPageItem != null)
				+ " pending=" + contentNavigation.isPending() + " queued=" + contentNavigation.hasRequests()
				+ " focused=" + hasWindowFocus() + " state_saved=" + getSupportFragmentManager().isStateSaved());
	}

	@Override public boolean isContentObscured() {
		return currentActionMode != null && currentActionMode.get() != null || !wideMode && isDrawerVisibleForBack();
	}

	private int localBackAction(ContentFragment fragment) {
		return localBackAction(fragment, postingBackGesture);
	}
	private int localBackAction(ContentFragment fragment, boolean postingGesture) {
		if (shouldHideImeBeforeBack(fragment, postingGesture)) return 1;
		ActionMode mode = currentActionMode != null ? currentActionMode.get() : null;
		if (mode != null && com.mishiranu.dashchan.util.PostingBackPolicy.shouldDismissTextActionMode(
				fragment instanceof PostingFragment, postingGesture, isPostingTextActionMode(fragment, mode))) return 2;
		return fragment != null && fragment.canHandleBack() ? 3 : 0;
	}

	private boolean isPostingTextActionMode(ContentFragment fragment, ActionMode mode) {
		if (!(fragment instanceof PostingFragment) || mode == null || mode.getType() != ActionMode.TYPE_FLOATING) return false;
		View editor = currentActionModeEditor != null ? currentActionModeEditor.get() : null;
		View root = fragment.getView();
		if (editor == null || root == null || !editor.hasFocus()) return false;
		for (View view = editor; view != null; view = view.getParent() instanceof View ? (View) view.getParent() : null) {
			if (view == root) return true;
		}
		return false;
	}

	private boolean shouldHideImeBeforeBack(ContentFragment fragment, boolean postingGesture) {
		return com.mishiranu.dashchan.util.PostingBackPolicy.shouldHideIme(fragment instanceof PostingFragment,
				postingGesture, com.mishiranu.dashchan.widget.PredictiveBackMotion.isImeVisible(getWindow().getDecorView()));
	}

	@Override protected boolean shouldPrioritizeSystemBackOverIme() {
		if (!com.mishiranu.dashchan.util.PostingBackPolicy.canPrioritizeIme(Build.VERSION.SDK_INT,
				isSystemPredictiveBackEnabled()) || !Preferences.isPostingBackSingleGestureEnabled()) return false;
		if (drawerLayout == null || !hasWindowFocus() || isInPictureInPictureMode()
				|| getSupportFragmentManager().isStateSaved() || contentNavigation.isPending() || contentNavigation.hasRequests()) return false;
		ContentFragment fragment = getCurrentFragment("FragmentAccess/postingBackPriority");
		return fragment instanceof PostingFragment && fragment.getView() != null && fragment.getView().isAttachedToWindow();
	}
	@Override public boolean canHandlePostingBack(View owner) {
		if (!shouldPrioritizeSystemBackOverIme()) return false;
		ContentFragment fragment = getCurrentFragment("FragmentAccess/postingBackKeyOwner");
		if (!(fragment instanceof PostingFragment)) return false;
		for (View view = owner; view != null; view = view.getParent() instanceof View ? (View) view.getParent() : null) {
			if (view == fragment.getView()) return true;
		}
		return false;
	}
	@Override public void onPostingBack(View owner) {
		if (!canHandlePostingBack(owner)) return;
		resetPredictiveBackView(false); backGestureAborted = false;
		onSystemBackPressed();
	}

	private String describeBackInputOwners() {
		ThreadMotionLayout host = findViewById(R.id.thread_motion_host);
		return "predictiveBusy=" + (predictiveBack != null && predictiveBack.isBusy())
				+ " predictiveTracking=" + (predictiveBack != null && predictiveBack.isTracking())
				+ " predictiveCommitting=" + (predictiveBack != null && predictiveBack.isCommitting())
				+ " webBusy=" + isWebBackBusy() + " searchBusy=" + isSearchBackBusy()
				+ " drawerBusy=" + (drawerMotion != null && drawerMotion.isBusy())
				+ " threadMotion=" + (threadMotion != null && threadMotion.hasActiveSession())
				+ " screenMotion=" + (screenMotion != null && screenMotion.hasActiveSession())
				+ " hostBlocking=" + (host != null && host.isMotionBlocking());
	}

	private String describeThreadBackTrace(long now) {
		return "backId=" + threadBackTraceId + " backAgeMs=" + (threadBackTraceId != 0 ? now - threadBackTraceId : -1)
				+ " sinceProgressMs=" + (threadBackLastProgress != 0 ? now - threadBackLastProgress : -1)
				+ " progress=" + threadBackLatestProgress + " progressCount=" + threadBackProgressCount
				+ " blockedDowns=" + threadBackBlockedDowns;
	}

	private void finishThreadBackTrace(String result) {
		if (threadBackTraceId != 0 && threadBackTraceResult == null) {
			threadBackTraceResult = result;
			InputGestureDiagnostics.event(drawerLayout, "thread_back_trace", "stage=" + result + " "
					+ describeThreadBackTrace(SystemClock.uptimeMillis()) + " " + describeBackInputOwners());
		}
	}

	private void settleThreadBackTrace() {
		if (threadBackTraceId != 0 && threadBackTraceResult != null) {
			InputGestureDiagnostics.event(drawerLayout, "thread_back_trace", "stage=settled result=" + threadBackTraceResult
					+ " " + describeThreadBackTrace(SystemClock.uptimeMillis()) + " " + describeBackInputOwners());
			threadBackTraceId = threadBackLastProgress = 0;
			threadBackProgressCount = threadBackBlockedDowns = 0;
			threadBackLatestProgress = 0f;
		}
	}

	private boolean isOtherBackInputBusy() {
		return isWebBackBusy() || isSearchBackBusy() || drawerMotion != null && drawerMotion.isBusy();
	}

	private boolean isBackInputBusy() {
		return isOtherBackInputBusy() || predictiveBack != null && predictiveBack.isBusy();
	}

	private boolean isThreadScrollRouteCurrent(PageFragment page) {
		return hasWindowFocus() && !isFinishing() && !isDestroyed() && !getSupportFragmentManager().isStateSaved()
				&& !contentNavigation.isPending() && !contentNavigation.hasRequests()
				&& (wideMode || !isDrawerVisibleForBack())
				&& (threadMotion == null || !threadMotion.hasActiveSession())
				&& (screenMotion == null || !screenMotion.hasActiveSession())
				&& page == getCurrentFragment("FragmentAccess/threadScrollAfterBack");
	}

	private void dropThreadScrollAfterBack() {
		ThreadScrollAfterBack pending = threadScrollAfterBack;
		threadScrollAfterBack = null;
		if (pending != null) pending.input().close();
	}

	private void dispatchThreadScrollAfterBack() {
		ThreadScrollAfterBack pending = threadScrollAfterBack;
		if (pending == null || !pending.input().canReplay() || isBackInputBusy()) return;
		if (!Preferences.isOnePlusLe2101BackFixEnabled() || !isThreadScrollRouteCurrent(pending.page())
				|| pending.page().getView() != pending.root() || pending.root().getWidth() != pending.width()
				|| pending.root().getHeight() != pending.height()) {
			if (InputGestureDiagnostics.isRecording()) InputGestureDiagnostics.event(drawerLayout,
					"back_scroll_replay_dropped", "reason=route_or_layout_changed "
							+ pending.input().describeReplay(SystemClock.uptimeMillis()) + " " + describeBackInputOwners());
			dropThreadScrollAfterBack();
			return;
		}
		threadScrollAfterBack = null;
		skipThreadBackTouch = false;
		try (DeferredThreadScroll input = pending.input()) {
			// A diagonal start may become a vertical drag. Keep the drawer from
			// claiming the initial part of a gesture already selected for the list.
			drawerLayout.protectReplayedThreadScroll(input.getDownTime());
			if (InputGestureDiagnostics.isRecording()) InputGestureDiagnostics.event(drawerLayout,
					"back_scroll_replayed", "reason=thread_back_recovery_settled "
							+ input.describeReplay(SystemClock.uptimeMillis()));
			input.dispatch(super::dispatchTouchEvent);
		}
	}

	@Override
	public boolean dispatchTouchEvent(MotionEvent event) {
		int action = event.getActionMasked();
		boolean busy = isBackInputBusy();
		// Back takes ownership of the gesture; children must still cancel their pending touch actions.
		if (action == MotionEvent.ACTION_CANCEL) {
			ThreadScrollAfterBack pending = threadScrollAfterBack;
			boolean matchesPending = pending != null && pending.input().getDownTime() == event.getDownTime();
			// A late CANCEL from the gesture Back took over must still reach children.
			// Keep any newer, buffered scroll until its own input stream ends.
			if (matchesPending) dropThreadScrollAfterBack();
			if ((busy || skipThreadBackTouch) && com.mishiranu.dashchan.util.InputGestureDiagnostics.isRecording()) {
				com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout, "back_input_cancel",
						"gesture=" + event.getDownTime() + " eventMs=" + event.getEventTime() + " raw="
								+ Math.round(event.getRawX()) + "," + Math.round(event.getRawY()) + " "
								+ "keptPendingScroll=" + (pending != null && !matchesPending) + " "
								+ describeThreadBackTrace(SystemClock.uptimeMillis()) + " " + describeBackInputOwners());
			}
			if (threadScrollAfterBack == null) skipThreadBackTouch = false;
			return super.dispatchTouchEvent(event);
		}
		if (action == MotionEvent.ACTION_DOWN) {
			dropThreadScrollAfterBack();
			skipThreadBackTouch = false;
			if (busy && Preferences.isOnePlusLe2101BackFixEnabled()
					&& getCurrentFragment("FragmentAccess/backBlockedTouch") instanceof PageFragment page && page.isThreadPage()) {
				skipThreadBackTouch = true;
				View root = page.getView();
				boolean awaitingBackCancellation = predictiveBack != null && predictiveBack.isTracking();
				if (root != null && predictiveBack != null && predictiveBack.isBusy()
						&& !predictiveBack.isCommitting() && !backGestureAborted
						&& awaitingBackCancellation == backGestureStarted
						&& !isOtherBackInputBusy() && backGestureSource == page
						&& event.isFromSource(android.view.InputDevice.SOURCE_TOUCHSCREEN)
						&& isThreadScrollRouteCurrent(page) && page.isThreadScrollTouch(event.getRawX(), event.getRawY())) {
					threadScrollAfterBack = new ThreadScrollAfterBack(page, root, root.getWidth(), root.getHeight(),
							new DeferredThreadScroll(event, ViewConfiguration.get(this).getScaledTouchSlop(),
									awaitingBackCancellation));
					if (InputGestureDiagnostics.isRecording()) {
						InputGestureDiagnostics.event(drawerLayout, "back_scroll_deferred",
								"gesture=" + event.getDownTime() + " awaitingBackCancellation=" + awaitingBackCancellation
										+ " " + describeThreadBackTrace(SystemClock.uptimeMillis()));
					}
					return true;
				}
			}
		} else if (threadScrollAfterBack != null) {
			if (!threadScrollAfterBack.input().append(event)) dropThreadScrollAfterBack();
			else dispatchThreadScrollAfterBack();
			if (action == MotionEvent.ACTION_UP) skipThreadBackTouch = false;
			return true;
		}
		if (busy || skipThreadBackTouch) {
			if (action != MotionEvent.ACTION_MOVE && InputGestureDiagnostics.isRecording()) {
				if (threadBackTraceId != 0 && action == MotionEvent.ACTION_DOWN) threadBackBlockedDowns++;
				com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout, "back_input_blocked",
						"action=" + MotionEvent.actionToString(event.getAction()) + " gesture=" + event.getDownTime()
								+ " eventMs=" + event.getEventTime() + " raw=" + Math.round(event.getRawX()) + "," + Math.round(event.getRawY())
								+ " busy=" + busy + " skipThreadTouch=" + skipThreadBackTouch + " "
								+ describeThreadBackTrace(SystemClock.uptimeMillis()) + " " + describeBackInputOwners());
			}
			if (action == MotionEvent.ACTION_UP) skipThreadBackTouch = false;
			return true;
		}
		return super.dispatchTouchEvent(event);
	}

	@Override
	public void onTrimMemory(int level) {
		// All predictive owners share PreviewMemoryPolicy's process-level decision.
		super.onTrimMemory(level);
		if (hasWindowFocus()) prepareBackPreview();
	}

	private boolean isDrawerVisibleForBack() {
		return drawerLayout != null && drawerLayout.isDrawerVisible(GravityCompat.START)
				&& drawerLayout.getDrawerLockMode(GravityCompat.START) == DrawerLayout.LOCK_MODE_UNLOCKED;
	}

	private boolean canHandleBackInApp() {
		if (contentNavigation.isPending() || contentNavigation.hasRequests()) return true;
		if (!wideMode && isDrawerVisibleForBack()) {
			return true;
		}
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/canHandleBackInApp");
		if (currentFragment == null) {
			return false;
		}
		if (currentFragment instanceof PostingFragment) return true;
		if (localBackAction(currentFragment) != 0) {
			return true;
		}
		if (currentFragment instanceof PageFragment) {
			return hasTargetPreviousPage(true);
		}
		return !fragments.isEmpty() || getLastEnabledSavedPage() != null;
	}

	private void scheduleSystemBackCallbackUpdate() {
		if (drawerLayout != null) {
			drawerLayout.post(this::updateSystemBackCallback);
		} else {
			updateSystemBackCallback();
		}
	}

	@Override
	protected boolean isSystemPredictiveBackEnabled() {
		return InterfaceMotion.isPredictiveBackEnabled();
	}

	@Override
	protected boolean shouldHandleSystemBack() {
		return backInvocationHandled || isWebBackBusy() || isSearchBackBusy() || predictiveBack != null && predictiveBack.isBusy()
				|| !isSystemPredictiveBackEnabled() || canHandleBackInApp();
	}

	@Override
	protected void onSystemBackStarted(BackEventCompat backEvent) {
		dropThreadScrollAfterBack();
		replySwipeCancelledAt = SystemClock.uptimeMillis();
		if (replySwipeOverlap != null) replySwipeOverlap.finish();
		if (VideoDiagnostics.isExtendedRecording()) VideoDiagnostics.recordUi("system_back start predictive=" + isSystemPredictiveBackEnabled());
		boolean lenovoBackFix = Preferences.isLenovoTb375fcBackFixEnabled();
		boolean recordInput = com.mishiranu.dashchan.util.InputGestureDiagnostics.isRecording();
		finishThreadBackTrace("superseded");
		threadBackTraceId = threadBackLastProgress = threadBackLastSample = 0;
		threadBackProgressCount = threadBackBlockedDowns = 0;
		threadBackLatestProgress = 0f;
		threadBackTraceResult = null;
		ContentFragment screen = recordInput || Preferences.isOnePlusLe2101BackFixEnabled()
				? getCurrentFragment("FragmentAccess/toolbarBackDiagnostics") : null;
		if (screen instanceof PageFragment page && (wideMode || !isDrawerVisibleForBack())) {
			if (recordInput && page.isThreadPage()) {
				threadBackTraceId = SystemClock.uptimeMillis();
				page.recordThreadBackStart(threadBackTraceId, backEvent.getSwipeEdge(), backEvent.getTouchX(), backEvent.getTouchY());
			}
			page.onThreadPredictiveBack("start", true);
			if (recordInput && page.isThreadPage()) com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout,
					"thread_back_owners", "stage=start " + describeBackInputOwners());
		}
		if (recordInput) {
			String toolbarState = toolbarHolder != null && toolbarHolder.toolbar instanceof CompactToolbar toolbar
					? toolbar.describeBackButtonGestureProtection() : "toolbar=none";
			com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout, "toolbar_back_system_start",
					"screen=" + (screen != null ? screen.getClass().getSimpleName() : "none")
							+ " fixEnabled=" + lenovoBackFix + " threadAction=" + Preferences.getThreadToolbarAction()
							+ " effectiveThreadAction=" + Preferences.getEffectiveThreadToolbarAction()
							+ " edge=" + backEvent.getSwipeEdge() + " wide=" + wideMode + " " + toolbarState);
		}
		if (lenovoBackFix) {
			if (toolbarHolder != null && toolbarHolder.toolbar instanceof CompactToolbar toolbar) {
				toolbar.cancelEdgeButtonTouchForSystemBack();
			}
			if (!wideMode && drawerLayout != null) drawerLayout.cancelEdgePeekForSystemBack();
		}
		if (webBack != null && webBack.isHistoryBackCommitting()) return;
		if (searchBack != null && searchBack.isCommitting()) return;
		if (predictiveBack != null && predictiveBack.isCommitting()) return;
		if (resumeBackRecovery(backEvent)) return;
		resetPredictiveBackView(false);
		if (screenMotion != null) screenMotion.finish();
		if (threadMotion != null) threadMotion.finish();
		// Do not reapply the whole chrome tree here: it can invalidate an otherwise fresh prepared frame.
		backGestureAborted = false;
		// The preference controls the preview, not system Back. Without a preview,
		// let invocation use the normal Back route instead of marking the gesture aborted.
		if (!com.mishiranu.dashchan.util.PostingBackPolicy.isPredictiveGesture(Build.VERSION.SDK_INT,
				isSystemPredictiveBackEnabled(), backEvent.getSwipeEdge(), backEvent.getTouchX(), backEvent.getTouchY())) return;
		if (isInPictureInPictureMode() || !hasWindowFocus() ||
				getSupportFragmentManager().isStateSaved() || contentNavigation.isPending() || contentNavigation.hasRequests()) {
			backGestureAborted = true; return;
		}
		if (!wideMode && drawerMotion != null &&
				drawerMotion.start(backEvent.getSwipeEdge() == BackEventCompat.EDGE_LEFT)) return;
		if (isDrawerVisibleForBack() && !wideMode) return;
		backGestureSource = getCurrentFragment("FragmentAccess/onSystemBackStarted");
		if (backGestureSource == null) return;
		postingBackGesture = backGestureSource instanceof PostingFragment && Preferences.isPostingBackSingleGestureEnabled();
		if (backGestureSource instanceof PostingFragment) {
			com.mishiranu.dashchan.widget.ElementMotion.finishTree(backGestureSource.getView());
		}
		backGestureStarted = true;
		backGestureEdge = backEvent.getSwipeEdge();
		backGestureLocalAction = localBackAction(backGestureSource);
		backGestureLocalRevision = backGestureSource.getBackActionRevision();
		backGestureLocalOwner = backGestureLocalAction == 1 ? getCurrentFocus()
				: backGestureLocalAction == 2 && currentActionMode != null ? currentActionMode.get() : null;
		if (backGestureLocalAction == 3 && backGestureSource instanceof RedditWebReaderFragment) {
			webBack = (RedditWebReaderFragment) backGestureSource;
			RedditWebReaderFragment expected = webBack;
			webBack.startHistoryBackPreview(backEvent.getSwipeEdge() == BackEventCompat.EDGE_LEFT,
					() -> getCurrentFragment("FragmentAccess/webBackOwner") == expected && localBackAction(expected) == 3
							&& !getSupportFragmentManager().isStateSaved() && !contentNavigation.isPending()
							&& !contentNavigation.hasRequests() && hasWindowFocus());
		}
		if (backGestureLocalAction == 3 && backGestureSource.getPredictiveSearchView() != null) {
			com.mishiranu.dashchan.widget.ToolbarSearchMotion.finish(toolbarHolder.toolbar);
			ContentFragment page = backGestureSource;
			View search = page.getPredictiveSearchView();
			long revision = page.getSearchBackRevision();
			backGestureSearch = search; backGestureSearchRevision = revision;
			if (search != null && toolbarHolder.layout.getWidth() > 0 &&
					android.animation.ValueAnimator.areAnimatorsEnabled()) {
				searchBack = new com.mishiranu.dashchan.widget.PredictiveTransition(toolbarHolder.toolbar,
						new com.mishiranu.dashchan.widget.PredictiveSearchPresentation(toolbarHolder.toolbar,
								toolbarHolder.layout, search, () -> isSystemPredictiveBackEnabled() && page.isAdded()
								&& getCurrentFragment("FragmentAccess/searchBackOwner") == page
								&& page.getPredictiveSearchView() == search && page.getSearchBackRevision() == revision
								&& localBackAction(page) == 3));
			}
		}
		backGestureDestination = backGestureLocalAction != 0 ? null : peekBackDestination(backGestureSource);
		recordBackRoute("gesture_start", backGestureSource,
				backGestureDestination != null ? backGestureDestination.backPreviewKey : null,
				backGestureDestination != null ? backGestureDestination.className : "none", backGestureLocalAction);
		if (predictiveBack != null && backGestureDestination != null) {
			predictiveBack.start(backGestureDestination.backPreviewKey,
					backEvent.getSwipeEdge() == BackEventCompat.EDGE_LEFT, backEvent.getTouchY());
			if (predictiveBack.isTracking() && postingBackGesture && backGestureLocalAction == 0) {
				View focus = getCurrentFocus(), root = backGestureSource.getView();
				if (focus instanceof android.widget.EditText && root != null) {
					for (View ancestor = focus; ancestor != null;
							ancestor = ancestor.getParent() instanceof View ? (View) ancestor.getParent() : null) {
						if (ancestor == root) {
							ActionMode mode = currentActionMode != null ? currentActionMode.get() : null;
							predictiveTextSelection = new com.mishiranu.dashchan.widget.PredictiveTextSelection(
									(android.widget.EditText) focus, isPostingTextActionMode(backGestureSource, mode) ? mode : null);
							break;
						}
					}
				}
			}
		}
	}

	private boolean resumeBackRecovery(BackEventCompat event) {
		if (backGestureStarted || backGestureAborted || backGestureSource == null || event.getSwipeEdge() != backGestureEdge
				|| !com.mishiranu.dashchan.util.PostingBackPolicy.isPredictiveGesture(Build.VERSION.SDK_INT,
						isSystemPredictiveBackEnabled(), event.getSwipeEdge(), event.getTouchX(), event.getTouchY())
				|| isInPictureInPictureMode() || !hasWindowFocus() || getSupportFragmentManager().isStateSaved()
				|| contentNavigation.isPending() || contentNavigation.hasRequests() || !wideMode && isDrawerVisibleForBack()) return false;
		ContentFragment current = getCurrentFragment("FragmentAccess/resumeBackRecovery");
		if (current != backGestureSource || localBackAction(current) != backGestureLocalAction
				|| current.getBackActionRevision() != backGestureLocalRevision) return false;
		boolean fromLeft = event.getSwipeEdge() == BackEventCompat.EDGE_LEFT;
		boolean resumed = false;
		if (backGestureLocalAction == 0 && predictiveBack != null && backGestureDestination != null
				&& peekBackDestination(current) == backGestureDestination) {
			resumed = predictiveBack.resumeCancelledGesture(backGestureDestination.backPreviewKey, fromLeft, event.getTouchY());
		} else if (backGestureLocalAction == 3 && current == webBack) {
			resumed = webBack.resumeHistoryBackPreview(fromLeft);
		} else if (backGestureLocalAction == 3 && searchBack != null
				&& current.getPredictiveSearchView() == backGestureSearch
				&& current.getSearchBackRevision() == backGestureSearchRevision) {
			resumed = searchBack.resumeCancelledGesture();
		}
		if (resumed) {
			backGestureStarted = true;
			postingBackGesture = current instanceof PostingFragment && Preferences.isPostingBackSingleGestureEnabled();
		}
		return resumed;
	}

	@Override
	protected void onSystemBackProgressed(BackEventCompat backEvent) {
		if (threadBackTraceId != 0 && threadBackTraceResult == null && InputGestureDiagnostics.isRecording()) {
			long now = SystemClock.uptimeMillis();
			threadBackLastProgress = now;
			threadBackLatestProgress = backEvent.getProgress();
			threadBackProgressCount++;
			if (threadBackLastSample == 0 || now - threadBackLastSample >= 100) {
				threadBackLastSample = now;
				InputGestureDiagnostics.event(drawerLayout, "thread_back_progress", "backId=" + threadBackTraceId
						+ " ageMs=" + (now - threadBackTraceId) + " progress=" + threadBackLatestProgress
						+ " backTouch=" + Math.round(backEvent.getTouchX()) + "," + Math.round(backEvent.getTouchY()));
			}
		}
		if (webBack != null && webBack.isHistoryBackTracking()) { webBack.progressHistoryBackPreview(backEvent.getProgress()); return; }
		if (searchBack != null && searchBack.isTracking()) { searchBack.progress(backEvent.getProgress()); return; }
		if (drawerMotion != null && drawerMotion.isTracking()) {
			drawerMotion.progress(backEvent.getProgress(), backEvent.getSwipeEdge() == BackEventCompat.EDGE_LEFT);
		} else if (predictiveBack != null) predictiveBack.progress(backEvent.getProgress(), backEvent.getTouchY());
	}

	@Override
	protected void onSystemBackCancelled() {
		if (VideoDiagnostics.isExtendedRecording()) VideoDiagnostics.recordUi("system_back cancel");
		finishThreadBackTrace("cancel");
		ThreadScrollAfterBack pending = threadScrollAfterBack;
		if (pending != null && pending.page() == backGestureSource && pending.input().confirmBackCancellation()
				&& InputGestureDiagnostics.isRecording()) {
			InputGestureDiagnostics.event(drawerLayout, "back_scroll_cancel_confirmed",
					pending.input().describeReplay(SystemClock.uptimeMillis()));
		}
		if ((Preferences.isOnePlusLe2101BackFixEnabled() || com.mishiranu.dashchan.util.InputGestureDiagnostics.isRecording())
				&& backGestureSource instanceof PageFragment page && page == getCurrentFragment("FragmentAccess/backCancelScroll")) {
			page.onThreadPredictiveBack("cancel", true);
			if (page.isThreadPage() && com.mishiranu.dashchan.util.InputGestureDiagnostics.isRecording()) {
				com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout, "thread_back_owners",
						"stage=cancel " + describeBackInputOwners());
			}
		}
		if (drawerMotion != null) drawerMotion.recover(true);
		BrowserFragment browser = backGestureSource instanceof BrowserFragment b ? b : null;
		resetPredictiveBackView(true);
		if (predictiveBack == null || !predictiveBack.isBusy()) settleThreadBackTrace();
		backGestureAborted = false;
		dispatchThreadScrollAfterBack();
		if (browser != null) browser.resumeReadAfterBackCancel();
	}

	private void resetPredictiveBackView(boolean animate) {
		if (!animate) dropThreadScrollAfterBack();
		if (webBack != null) { if (animate) webBack.cancelHistoryBackPreview(); else webBack.finishHistoryBackPreview(); }
		if (!animate) webBack = null;
		backGestureAborted |= backGestureStarted;
		backGestureStarted = false;
		postingBackGesture = false;
		if (!animate) { backGestureSource = null; backGestureDestination = null; }
		if (searchBack != null) { if (animate) searchBack.cancel(); else searchBack.finish(); }
		if (!animate) searchBack = null;
		if (!animate) backGestureSearch = null;
		if (predictiveBack != null) {
			if (animate) predictiveBack.cancel(); else predictiveBack.finish();
		}
		if (predictiveBack == null || !predictiveBack.isBusy()) finishPredictiveTextSelection();
	}

	@Override
	protected void onSystemBackPressed() {
		dropThreadScrollAfterBack();
		finishThreadBackTrace("invoke");
		if (VideoDiagnostics.isExtendedRecording()) VideoDiagnostics.recordUi("system_back invoke started=" + backGestureStarted
				+ " aborted=" + backGestureAborted + " focused=" + hasWindowFocus());
		if (webBack != null && webBack.isHistoryBackCommitting()) return;
		if (isWebBackBusy() && !webBack.isHistoryBackTracking()) webBack.finishHistoryBackPreview();
		if (searchBack != null && searchBack.isCommitting()) return;
		if (searchBack != null && searchBack.isBusy() && !searchBack.isTracking()) { searchBack.finish(); searchBack = null; }
		if (predictiveBack != null && predictiveBack.isCommitting()) return;
		if (backInvocationHandled || !hasWindowFocus()) return;
		if (contentNavigation.isPending() || contentNavigation.hasRequests()) {
			backGestureAborted = false;
			resetPredictiveBackView(false);
			return;
		}
		backInvocationHandled = true;
		getWindow().getDecorView().postOnAnimation(() -> { backInvocationHandled = false; updateSystemBackCallback(); });
		if (drawerMotion != null && drawerMotion.commitBack()) return;
		if (backGestureAborted) { backGestureAborted = false; resetPredictiveBackView(false); return; }
		if (backGestureStarted) {
			ContentFragment current = getCurrentFragment("FragmentAccess/onSystemBackInvoked");
			// Async navigation / a new local Back action must not redirect an already-started gesture.
			if (current != backGestureSource || localBackAction(current) != backGestureLocalAction ||
					current.getBackActionRevision() != backGestureLocalRevision ||
					(backGestureLocalAction == 1 && getCurrentFocus() != backGestureLocalOwner) ||
					(backGestureLocalAction == 2 && (currentActionMode == null || currentActionMode.get() != backGestureLocalOwner)) ||
					(!wideMode && isDrawerVisibleForBack()) || contentNavigation.isPending() ||
					contentNavigation.hasRequests() || getSupportFragmentManager().isStateSaved() ||
					(backGestureLocalAction == 0 && peekBackDestination(current) != backGestureDestination) ||
					(backGestureSearch != null && (current.getPredictiveSearchView() != backGestureSearch ||
							current.getSearchBackRevision() != backGestureSearchRevision))) {
				if (VideoDiagnostics.isExtendedRecording()) {
					long revision = current != null ? current.getBackActionRevision() : -1;
					VideoDiagnostics.recordUi("back_rejected reason=" + (current == backGestureSource
							&& revision != backGestureLocalRevision ? "revision_changed" : "owner_or_route_changed")
							+ " same_owner=" + (current == backGestureSource)
							+ " expected_action=" + backGestureLocalAction + " actual_action=" + localBackAction(current)
							+ " expected_revision=" + backGestureLocalRevision + " actual_revision=" + revision
							+ " expected_search_revision=" + backGestureSearchRevision + " actual_search_revision="
							+ (current != null ? current.getSearchBackRevision() : -1));
				}
				resetPredictiveBackView(false);
				backGestureAborted = false;
				scheduleSystemBackCallbackUpdate();
				return;
			}
		}
		if (backGestureStarted && backGestureSearch != null && searchBack != null && searchBack.isTracking()) {
			ContentFragment page = backGestureSource;
			View search = backGestureSearch; long revision = backGestureSearchRevision;
			backGestureStarted = false; backGestureSource = null; backGestureSearch = null;
			Runnable closeSearch = () -> {
				if (getCurrentFragment("FragmentAccess/commitSearchBack") == page && localBackAction(page) == 3
						&& page.getPredictiveSearchView() == search && page.getSearchBackRevision() == revision)
					page.commitPredictiveSearchBack(search, revision);
				scheduleSystemBackCallbackUpdate();
			};
			if (!searchBack.commit(closeSearch)) {
				if (VideoDiagnostics.isExtendedRecording()) VideoDiagnostics.recordUi("back_search fallback=local_close");
				closeSearch.run();
			}
			return;
		}
		if (backGestureStarted && webBack != null && backGestureSource == webBack && backGestureLocalAction == 3) {
			backGestureStarted = false; backGestureSource = null; backGestureDestination = null;
			if (webBack.commitHistoryBackPreview()) return;
		}
		ContentFragment postingGestureOwner = postingBackGesture && backGestureStarted ? backGestureSource : null;
		postingBackGesture = false;
		backGestureStarted = false; backGestureSource = null; backGestureDestination = null;
		if (screenMotion != null) screenMotion.finish();
		if (threadMotion != null) threadMotion.finish();
		if (drawerMotion != null) drawerMotion.recover(true);
		Runnable navigate = () -> {
			predictiveNavigationDispatch = predictiveBack != null && predictiveBack.isCommitting();
			try {
				boolean posting = getCurrentFragment("FragmentAccess/postingBackCommit") instanceof PostingFragment;
				if (posting) {
					onBackPressed(false, false, () -> navigateInitial(true), postingGestureOwner);
				} else {
					onBackPressed(false, true, this::performDefaultBack);
				}
			}
			finally { predictiveNavigationDispatch = false; }
			scheduleSystemBackCallbackUpdate();
		};
		completePredictivePageBack(predictiveBack, navigate);
	}

	/** Shared adapter: false means no navigation was executed; a consumed obsolete session returns true. */
	static void completePredictivePageBack(PredictiveBackController controller, Runnable navigate) {
		if (controller == null || !controller.commit(navigate)) {
			if (controller != null) controller.finish();
			navigate.run();
		}
	}

	private void onBackPressed(boolean homeHandled, boolean allowTimeout, Runnable close) {
		onBackPressed(homeHandled, allowTimeout, close, null);
	}
	private void onBackPressed(boolean homeHandled, boolean allowTimeout, Runnable close, ContentFragment postingGestureOwner) {
		replySwipeCancelledAt = SystemClock.uptimeMillis();
		if (replySwipeOverlap != null) replySwipeOverlap.finish();
		if (deferContentNavigation(() -> onBackPressed(homeHandled, allowTimeout, close, postingGestureOwner))) return;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onBackPressed");
		// A delayed gesture cannot redirect its IME bypass to a replacement form or another page.
		if (postingGestureOwner != null && currentFragment != postingGestureOwner) return;
		boolean postingGesture = currentFragment instanceof PostingFragment && currentFragment == postingGestureOwner;
		if (!homeHandled && shouldHideImeBeforeBack(currentFragment, postingGesture)) {
			com.mishiranu.dashchan.widget.PredictiveBackMotion.hideIme(getWindow().getDecorView()); return;
		}
		if (!wideMode && isDrawerVisibleForBack()) {
			drawerLayout.closeDrawers();
		} else {
			int localAction = localBackAction(currentFragment, postingGesture);
			if (!homeHandled && localAction == 1) {
				InputMethodManager manager = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
				if (manager != null) manager.hideSoftInputFromWindow(getWindow().getDecorView().getWindowToken(), 0);
				return;
			}
			if (!homeHandled && localAction == 2) {
				ActionMode mode = currentActionMode.get();
				if (mode != null) mode.finish();
				return;
			}
			if (!homeHandled && currentFragment != null && currentFragment.onBackPressed()) {
				return;
			}
			boolean handled = false;
			if (currentFragment instanceof PageFragment) {
				SavedPageItem savedPageItem = prepareTargetPreviousPage(true);
				if (savedPageItem != null) {
					if (currentFragment instanceof PageFragment) {
						Page page = ((PageFragment) currentFragment).getPage();
						if (!(page.isThreadsOrPosts() && Preferences.isCloseOnBack())) {
							preservedPageItems.add(currentPageItem.toSaved(getSupportFragmentManager(),
									(PageFragment) currentFragment));
						}
						currentPageItem = null;
					}
					navigateSavedPage(savedPageItem, true, FragmentTransaction.TRANSIT_FRAGMENT_CLOSE);
					handled = true;
				}
			} else if (!fragments.isEmpty()) {
				ContentFragment fragment = (ContentFragment) fragments.remove(fragments.size() - 1).create(null);
				navigateFragment(fragment, null, true, FragmentTransaction.TRANSIT_FRAGMENT_CLOSE);
				handled = true;
			} else {
				SavedPageItem savedPageItem = removeLastEnabledSavedPage();
				if (savedPageItem != null) {
					navigateSavedPage(savedPageItem, true, FragmentTransaction.TRANSIT_FRAGMENT_CLOSE);
					handled = true;
				}
			}
			if (!handled) {
				if (allowTimeout && SystemClock.elapsedRealtime() - backPressed > 2000) {
					ClickableToast.show(R.string.press_again_to_exit);
					backPressed = SystemClock.elapsedRealtime();
				} else {
					close.run();
				}
			}
		}
	}

	private WeakReference<ActionMode> currentActionMode;
	private WeakReference<View> currentActionModeEditor;

	@Override
	public void onActionModeStarted(ActionMode mode) {
		super.onActionModeStarted(mode);
		if (com.mishiranu.dashchan.util.InputGestureDiagnostics.isRecording()) {
			com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout, "action_mode_started",
					"type=" + mode.getType() + " focus=" + com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.viewLabel(getCurrentFocus()));
		}
		expandedScreen.setActionModeState(true);
		if (currentActionMode == null) {
			setNavigationAreaLocked(LOCKER_ACTION_MODE, true);
		}
		currentActionMode = new WeakReference<>(mode);
		View focus = getCurrentFocus();
		currentActionModeEditor = focus instanceof android.widget.EditText ? new WeakReference<>(focus) : null;
		if (predictiveTextSelection != null) predictiveTextSelection.onActionModeStarted(mode, focus);
	}

	@Override
	public void onActionModeFinished(ActionMode mode) {
		if (predictiveTextSelection != null) predictiveTextSelection.onActionModeFinished(mode);
		if (com.mishiranu.dashchan.util.InputGestureDiagnostics.isRecording()) {
			com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout, "action_mode_finished", "type=" + mode.getType());
		}
		if (currentActionMode != null) {
			if (currentActionMode.get() == mode) {
				currentActionMode = null;
				currentActionModeEditor = null;
				setNavigationAreaLocked(LOCKER_ACTION_MODE, false);
			}
		}
		super.onActionModeFinished(mode);
		expandedScreen.setActionModeState(false);
	}

	@Override
	public boolean onPrepareOptionsMenu(Menu menu) {
		boolean result = super.onPrepareOptionsMenu(menu);
		MenuItem appearanceOptionsItem = menu.findItem(R.id.menu_appearance);
		if (appearanceOptionsItem != null) {
			Menu appearanceOptionsMenu = appearanceOptionsItem.getSubMenu();
			if (appearanceOptionsMenu.size() == 0) {
				appearanceOptionsMenu.add(0, R.id.menu_change_theme, 0,
						R.string.change_theme);
				appearanceOptionsMenu.add(0, R.id.menu_expanded_screen, 0,
						R.string.expanded_screen).setCheckable(true);
				appearanceOptionsMenu.add(0, R.id.menu_spoilers, 0,
						R.string.spoilers).setCheckable(true);
				appearanceOptionsMenu.add(0, R.id.menu_my_posts, 0,
						R.string.highlight_my_posts).setCheckable(true);
				appearanceOptionsMenu.add(0, R.id.menu_drawer, 0,
						R.string.lock_navigation).setCheckable(true);
				appearanceOptionsMenu.add(0, R.id.menu_sfw_mode, 0,
						R.string.sfw_mode).setCheckable(true);
			}
			appearanceOptionsMenu.findItem(R.id.menu_expanded_screen)
					.setChecked(Preferences.isExpandedScreen());
			appearanceOptionsMenu.findItem(R.id.menu_spoilers)
					.setChecked(Preferences.isShowSpoilers());
			appearanceOptionsMenu.findItem(R.id.menu_my_posts)
					.setChecked(Preferences.isShowMyPosts());
			appearanceOptionsMenu.findItem(R.id.menu_drawer)
					.setVisible(ViewUtils.isDrawerLockable(this))
					.setChecked(Preferences.isDrawerLocked());
			appearanceOptionsMenu.findItem(R.id.menu_sfw_mode)
					.setChecked(Preferences.isSfwMode());
		}
		return result;
	}

	@Override
	public boolean onOptionsItemSelected(@NonNull MenuItem item) {
		if (deferContentNavigation(() -> onOptionsItemSelected(item))) return true;
		if (drawerToggle.onOptionsItemSelected(item)) {
			return true;
		}
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onOptionsItemSelected");
		if (item.getItemId() == android.R.id.home) {
			if (com.mishiranu.dashchan.util.InputGestureDiagnostics.isRecording()) {
				com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout, "toolbar_back_click",
						"screen=" + (currentFragment != null ? currentFragment.getClass().getSimpleName() : "none"));
			}
			if (currentFragment instanceof PageFragment
					&& handleThreadToolbarAction((PageFragment) currentFragment)) return true;
			// Match system Back: restore the previous screen, including its cached list and scroll position.
			// Do not clear the page stack or reopen the parent board with a forced load.
			onSystemBackPressed();
			return true;
		} else if (item.getItemId() == R.id.menu_change_theme || item.getItemId() == R.id.menu_expanded_screen ||
				item.getItemId() == R.id.menu_spoilers || item.getItemId() == R.id.menu_my_posts ||
				item.getItemId() == R.id.menu_drawer || item.getItemId() == R.id.menu_sfw_mode) {
			try {
				if (item.getItemId() == R.id.menu_change_theme) {
					new ThemeDialog().show(getSupportFragmentManager(), ThemeDialog.class.getName());
					return true;
				} else if (item.getItemId() == R.id.menu_expanded_screen) {
					Preferences.setExpandedScreen(!item.isChecked());
					recreate();
					return true;
				} else if (item.getItemId() == R.id.menu_spoilers) {
					Preferences.setShowSpoilers(!item.isChecked());
					return true;
				} else if (item.getItemId() == R.id.menu_my_posts) {
					Preferences.setShowMyPosts(!item.isChecked());
					return true;
				} else if (item.getItemId() == R.id.menu_drawer) {
					Preferences.setDrawerLocked(!item.isChecked());
					updateWideConfiguration(false);
					return true;
				} else if (item.getItemId() == R.id.menu_sfw_mode) {
					Preferences.setSfwMode(!item.isChecked());
					return true;
				}
			} finally {
				if (currentFragment instanceof PageFragment) {
					((PageFragment) currentFragment).onAppearanceOptionChanged(item.getItemId());
				}
			}
		}
		return super.onOptionsItemSelected(item);
	}

	@Override
	// Unhandled platform key events must still reach the Activity superclass.
	@android.annotation.SuppressLint("RestrictedApi")
	public boolean dispatchKeyEvent(KeyEvent event) {
		ContentFragment fragment = getCurrentFragment("FragmentAccess/dispatchKeyEvent");
		return !contentNavigation.isPending() && fragment != null && fragment.dispatchKeyEvent(event)
				|| handleTextScaleVolumeKey(event) || super.dispatchKeyEvent(event);
	}

	private boolean handleTextScaleVolumeKey(KeyEvent event) {
		int direction;
		switch (event.getKeyCode()) {
			case KeyEvent.KEYCODE_VOLUME_UP: {
				direction = 1;
				break;
			}
			case KeyEvent.KEYCODE_VOLUME_DOWN: {
				direction = -1;
				break;
			}
			default: {
				return false;
			}
		}
		if (!Preferences.isVolumeButtonsTextScale() || shouldPreserveMediaVolumeKeys()) {
			return false;
		}
		if (event.getAction() == KeyEvent.ACTION_DOWN && (event.getRepeatCount() == 0 ||
				event.getEventTime() - lastTextScaleChangeTime >= TEXT_SCALE_REPEAT_INTERVAL_MS)) {
			int currentScale = Preferences.getTextScalePercent();
			int newScale = Preferences.getNextVolumeButtonTextScalePercent(currentScale, direction);
			if (newScale != currentScale) {
				lastTextScaleChangeTime = event.getEventTime();
				Preferences.setTextScalePercent(newScale);
				textScaleToastId = ClickableToast.show(ResourceUtils.getColonString(getResources(),
						R.string.text_scale, newScale + "%"), textScaleToastId, null);
				ConcurrentUtils.HANDLER.removeCallbacks(applyTextScaleChanges);
				ConcurrentUtils.HANDLER.postDelayed(applyTextScaleChanges, TEXT_SCALE_APPLY_DELAY_MS);
			} else if (event.getRepeatCount() == 0) {
				textScaleToastId = ClickableToast.show(ResourceUtils.getColonString(getResources(),
						R.string.text_scale, currentScale + "%"), textScaleToastId, null);
			}
		}
		return true;
	}

	private boolean shouldPreserveMediaVolumeKeys() {
		AudioManager audioManager = getSystemService(AudioManager.class);
		if (audioManager != null && (audioManager.getMode() != AudioManager.MODE_NORMAL ||
				audioManager.isMusicActive())) {
			return true;
		}
		FragmentManager fragmentManager = getSupportFragmentManager();
		return fragmentManager.findFragmentByTag(GalleryOverlay.class.getName()) != null ||
				fragmentManager.findFragmentByTag(AudioPlayerDialog.class.getName()) != null;
	}

	@Override
	public void onThemeSelected(ThemeEngine.Theme theme) {
		if (deferContentNavigation(() -> onThemeSelected(theme))) return;
		if (theme != null) {
			Preferences.setThemeForCurrentMode(this, theme.name);
			recreate();
		} else {
			fragments.clear();
			navigateFragment(new ThemesFragment(), null, true);
		}
	}

	private void finishLocalToolbarMotion() {
		com.mishiranu.dashchan.widget.ElementMotion.finishTree(findViewById(android.R.id.content));
		com.mishiranu.dashchan.widget.ToolbarSearchMotion.finish(findViewById(R.id.toolbar));
		if (toolbarExtra instanceof com.mishiranu.dashchan.widget.MotionToolbarExtra) {
			((com.mishiranu.dashchan.widget.MotionToolbarExtra) toolbarExtra).finishPresentation();
		}
		if (expandedScreen != null) expandedScreen.finishMotion();
	}

	private com.mishiranu.dashchan.util.SystemNavigationMode.Mode appliedNavigationMode =
			com.mishiranu.dashchan.util.SystemNavigationMode.Mode.UNKNOWN;
	@Override protected void onSystemNavigationModeChanged() {
		com.mishiranu.dashchan.util.SystemNavigationMode.Mode next = com.mishiranu.dashchan.util.SystemNavigationMode.get();
		boolean changed = appliedNavigationMode != next;
		appliedNavigationMode = next;
		// Returning from the background in the same mode must keep predictive snapshots.
		if (changed && drawerForm != null && toolbarHolder != null) {
			invalidateHomeUpState();
			refreshBackMotionPolicy(predictiveBack != null && predictiveBack.navigationModeChanged(next));
		} else updateSystemBackCallback();
	}

	private void refreshBackMotionPolicy() { refreshBackMotionPolicy(true); }
	private void refreshBackMotionPolicy(boolean invalidatePreview) {
		finishLocalToolbarMotion();
		com.mishiranu.dashchan.widget.SurfaceMotion.updatePopupPolicies();
		com.mishiranu.dashchan.widget.InterfaceAppearance.refreshTree(findViewById(android.R.id.content));
		toolbarHolder.applyStandardAppearance();
		com.mishiranu.dashchan.widget.PullLoadingIndicator.refreshTree(findViewById(android.R.id.content));
		View toolbar = findViewById(R.id.toolbar);
		if (toolbar instanceof com.mishiranu.dashchan.widget.CompactToolbar) {
			((com.mishiranu.dashchan.widget.CompactToolbar) toolbar).refreshMotionPolicy();
		}
		if (toolbarExtra instanceof com.mishiranu.dashchan.widget.MotionToolbarExtra) {
			((com.mishiranu.dashchan.widget.MotionToolbarExtra) toolbarExtra).updatePolicy();
		}
		if (expandedScreen != null) expandedScreen.updateMotionPolicy();
		if (screenMotion != null) screenMotion.finish();
		if (threadMotion != null) threadMotion.clear();
		resetPredictiveBackView(false);
		if (predictiveBack != null && invalidatePreview) predictiveBack.clear("motion_policy_changed");
		if (drawerMotion != null) drawerMotion.updatePolicy();
		prepareBackPreview();
		updateSystemBackCallback();
	}

	private final SharedPreferences.Listener preferencesListener = key -> {
		drawerForm.updatePreferences();
		if (Preferences.isPageCleanupKey(key)) {
			PAGE_CLEANUP_AGE_GATE.reset();
			pageCleanupCountDirty = true; pageCleanupDeletedDirty = true;
			requestPageCleanup();
		}
		if (Preferences.KEY_NEW_INTERFACE_MOTION.equals(key)) {
			refreshBackMotionPolicy();
			// Recreate all captured drawer surfaces/holders together (including the
			// status-bar foreground and DrawerAppearance's original background).
			recreate();
		} else if (Preferences.KEY_SFW_MODE.equals(key) || Preferences.KEY_SHOW_SPOILERS.equals(key)
				|| Preferences.KEY_REMOVE_HIDDEN_THREADS.equals(key) || Preferences.KEY_REMOVE_HIDDEN_POSTS.equals(key)) {
			resetPredictiveBackView(false);
			if (predictiveBack != null) predictiveBack.clear("visibility_preference_changed");
			prepareBackPreview();
		} else if (Preferences.KEY_POSTING_BACK_SINGLE_GESTURE.equals(key)) {
			resetPredictiveBackView(false);
			updateSystemBackCallback();
		} else if (Preferences.KEY_S24_ULTRA_ONEUI9_TOOLBAR_FIX.equals(key)) {
			// Native menu widgets retain their construction theme. Recreate both enabling and
			// disabling so the original policy returns without stale per-child overrides.
			recreate();
		} else if (Preferences.KEY_THREAD_TOOLBAR_ACTION.equals(key) || Preferences.KEY_LENOVO_TB375FC_BACK_FIX.equals(key)) {
			invalidateHomeUpState();
		} else if (Preferences.KEY_ROUNDED_DIALOGS.equals(key) || Preferences.KEY_ROUNDED_DIALOGS_RADIUS.equals(key)) {
			if (drawerMotion != null) drawerMotion.updatePolicy();
		} else if (Preferences.KEY_RESTORE_PAGES.equals(key) && !Preferences.isRestorePages()) {
			deletePagesState(getPagesSessionFile());
		}
	};

	@Override
	public void onSelectChan(String chanName) {
		contentNavigation.runWithTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE, () -> handleSelectChan(chanName));
	}

	private void handleSelectChan(String chanName) {
		if (deferContentNavigation(() -> onSelectChan(chanName))) return;
		if (scheduleDrawerNavigation(() -> onSelectChan(chanName))) {
			return;
		}
		if (DrawerForm.CHAN_REDDIT.equals(chanName)) {
			if (!(getCurrentFragment("FragmentAccess/onSelectChan") instanceof RedditSectionsFragment)) {
				fragments.clear();
				navigateFragment(new RedditSectionsFragment(), null, true);
			} else {
				closeOverlaysForNavigation();
			}
			drawerForm.updateConfiguration(DrawerForm.CHAN_REDDIT);
			return;
		}
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onSelectChan");
		Page page = currentFragment instanceof PageFragment ? ((PageFragment) currentFragment).getPage() : null;
		if (page == null || !page.chanName.equals(chanName)) {
			Chan chan = Chan.get(chanName);
			if (!Preferences.isMergeChans()) {
				// Find chan page and open it. Open root page if nothing was found.
				SavedPageItem lastSavedPageItem = null;
				for (int i = stackPageItems.size() - 1; i >= 0; i--) {
					SavedPageItem savedPageItem = stackPageItems.get(i);
					if (getSavedPage(savedPageItem).chanName.equals(chanName)) {
						stackPageItems.remove(savedPageItem);
						lastSavedPageItem = savedPageItem;
						break;
					}
				}
				if (lastSavedPageItem != null) {
					if (page != null) {
						stackPageItems.add(currentPageItem.toSaved(getSupportFragmentManager(),
								(PageFragment) currentFragment));
						currentPageItem = null;
					}
					navigateSavedPage(lastSavedPageItem, true);
				} else {
					navigateBoardsOrThreads(chanName, Preferences.getDefaultBoardName(chan), false, false);
				}
			} else {
				// Open root page. If page is already opened, load it from cache.
				boolean fromCache = false;
				String boardName = Preferences.getDefaultBoardName(chan);
				for (SavedPageItem savedPageItem : new ConcatIterable<>(preservedPageItems, stackPageItems)) {
					if (getSavedPage(savedPageItem).is(Page.Content.THREADS, chanName, boardName, null)) {
						fromCache = true;
						break;
					}
				}
				navigateBoardsOrThreads(chanName, boardName, fromCache, false);
			}
			drawerForm.updateConfiguration(chanName);
		} else {
			closeOverlaysForNavigation();
		}
	}

	@Override
	public void onSelectBoard(String chanName, String boardName, boolean fromCache) {
		contentNavigation.runWithTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE,
				() -> handleSelectBoard(chanName, boardName, fromCache));
	}

	private void handleSelectBoard(String chanName, String boardName, boolean fromCache) {
		String requestedBoardName = boardName;
		if (deferContentNavigation(() -> onSelectBoard(chanName, requestedBoardName, fromCache))) return;
		if (scheduleDrawerNavigation(() -> onSelectBoard(chanName, requestedBoardName, fromCache))) {
			return;
		}
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onSelectBoard");
		Page page = currentFragment instanceof PageFragment ? ((PageFragment) currentFragment).getPage() : null;
		Chan chan = Chan.get(chanName);
		if (isSingleBoardMode(chan)) {
			boardName = getSingleBoardName(chan);
		}
		if (page == null || !page.is(Page.Content.THREADS, chanName, boardName, null)) {
			navigateBoardsOrThreads(chanName, boardName, fromCache, false);
		} else {
			closeOverlaysForNavigation();
		}
	}

	@Override
	public void onSelectCombinedFeed(String feedId) {
		contentNavigation.runWithTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE, () -> handleSelectCombinedFeed(feedId));
	}

	private void handleSelectCombinedFeed(String feedId) {
		if (deferContentNavigation(() -> onSelectCombinedFeed(feedId))) return;
		if (scheduleDrawerNavigation(() -> onSelectCombinedFeed(feedId))) {
			return;
		}
		CombinedFeedStorage.Feed feed = CombinedFeedStorage.getInstance().getFeed(feedId);
		String primaryChanName = null;
		if (feed != null) {
			for (CombinedFeedStorage.Source source : feed.sources) {
				if (Chan.get(source.chanName).name != null && Preferences.isChanEnabled(source.chanName)) {
					primaryChanName = source.chanName;
					break;
				}
			}
		}
		if (feed == null || feed.sources.size() < 2 || primaryChanName == null) {
			ClickableToast.show(R.string.combined_feed_not_found);
			return;
		}
		navigatePage(Page.Content.COMBINED_THREADS, primaryChanName, feed.id,
				null, null, null, null, FLAG_PAGE_CLOSE_OVERLAYS | FLAG_PAGE_FROM_CACHE);
	}

	@Override
	public void onCombinedFeedsChanged() {
		Iterator<SavedPageItem> iterator = new ConcatIterable<>(preservedPageItems, stackPageItems).iterator();
		while (iterator.hasNext()) {
			Page page = getSavedPage(iterator.next());
			if (page.content == Page.Content.COMBINED_THREADS && !isPageEnabled(page)) iterator.remove();
		}
		if (drawerForm != null) {
			drawerForm.updateItems(true, false);
		}
	}

	@Override
	public void onRedditPagesChanged() {
		if (pageCleanupRunning) return;
		pageCleanupCountDirty = true;
		requestPageCleanup();
		if (drawerForm != null) {
			drawerForm.updateItems(true, false);
		}
	}

	@Override
	public boolean onSelectThread(String chanName, String boardName, String threadNumber, PostNumber postNumber,
			String threadTitle, boolean fromCache) {
		return contentNavigation.callWithTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE,
				() -> handleSelectThread(chanName, boardName, threadNumber, postNumber, threadTitle, fromCache));
	}

	private boolean handleSelectThread(String chanName, String boardName, String threadNumber, PostNumber postNumber,
			String threadTitle, boolean fromCache) {
		String requestedBoardName = boardName;
		if (deferContentNavigation(() -> onSelectThread(chanName, requestedBoardName, threadNumber,
				postNumber, threadTitle, fromCache))) return true;
		if (scheduleDrawerNavigation(() -> onSelectThread(chanName, requestedBoardName, threadNumber,
				postNumber, threadTitle, fromCache))) {
			return true;
		}
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onSelectThread");
		Page page = currentFragment instanceof PageFragment ? ((PageFragment) currentFragment).getPage() : null;
		Chan chan = Chan.get(chanName);
		if (isSingleBoardMode(chan)) {
			boardName = getSingleBoardName(chan);
		} else if (boardName == null) {
			if (page == null) {
				return false;
			} else {
					switch (page.content) {
					case BOARDS:
					case USER_BOARDS:
					case MY_POSTS:
					case HISTORY: {
						return false;
					}
					default: {
						break;
					}
				}
				boardName = page.boardName;
			}
		}
		if (page == null || !page.is(Page.Content.POSTS, chanName, boardName, threadNumber)) {
			navigatePosts(chanName, boardName, threadNumber, postNumber, threadTitle, fromCache, false);
		} else {
			closeOverlaysForNavigation();
		}
		return true;
	}

	@Override
	public void onClosePage(String chanName, String boardName, String threadNumber) {
		if (deferContentNavigation(() -> onClosePage(chanName, boardName, threadNumber))) return;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onClosePage");
		Page page = currentFragment instanceof PageFragment ? ((PageFragment) currentFragment).getPage() : null;
		if (page != null && page.isThreadsOrPosts(chanName, boardName, threadNumber)) {
			SavedPageItem savedPageItem = prepareTargetPreviousPage(false);
			currentPageItem = null;
			if (savedPageItem != null) {
				navigateSavedPage(savedPageItem, false);
			} else {
				Chan chan = Chan.get(chanName);
				if (isSingleBoardMode(chan)) {
					navigatePage(Page.Content.THREADS, chanName,
							getSingleBoardName(chan), null, null, null, null, FLAG_PAGE_FROM_CACHE);
				} else {
					navigatePage(Page.Content.BOARDS, chanName,
							null, null, null, null, null, FLAG_PAGE_FROM_CACHE);
				}
			}
		} else {
			Iterator<SavedPageItem> iterator = stackPageItems.iterator();
			while (iterator.hasNext()) {
				if (getSavedPage(iterator.next()).isThreadsOrPosts(chanName, boardName, threadNumber)) {
					iterator.remove();
					break;
				}
			}
			iterator = preservedPageItems.iterator();
			while (iterator.hasNext()) {
				if (getSavedPage(iterator.next()).isThreadsOrPosts(chanName, boardName, threadNumber)) {
					iterator.remove();
					break;
				}
			}
			pruneBackPreviews(currentFragment);
			drawerForm.updateItems(true, false);
			invalidateHomeUpState();
		}
	}

	@Override
	public void onCloseCollapsedPages(List<DrawerForm.Page> targets) {
		List<DrawerForm.Page> requestedTargets = new ArrayList<>(targets);
		if (deferContentNavigation(() -> onCloseCollapsedPages(requestedTargets))) return;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onCloseCollapsedPages");
		Page currentPage = currentFragment instanceof PageFragment ? ((PageFragment) currentFragment).getPage() : null;
		Iterator<SavedPageItem> iterator = new ConcatIterable<>(preservedPageItems, stackPageItems).iterator();
		while (iterator.hasNext()) {
			SavedPageItem item = iterator.next();
			Page page = getSavedPage(item);
			if (page.content != Page.Content.POSTS || currentPage != null
					&& currentPage.isThreadsOrPosts(page.chanName, page.boardName, page.threadNumber)) {
				continue;
			}
			for (DrawerForm.Page target : targets) {
				if (target.threadNumber != null && !target.current
						&& item.createdRealtime == target.createRealtime
						&& page.is(Page.Content.POSTS, target.chanName, target.boardName, target.threadNumber)) {
					iterator.remove();
					break;
				}
			}
		}
		// Publish one update after the batch, without navigating or touching favorites/history.
		drawerForm.updateItems(true, false);
		invalidateHomeUpState();
	}

	private boolean isCloseAllTarget(Page page, String chanName, String boardName,
			boolean singleBoardMode, String singleBoardName) {
		if (!singleBoardMode && boardName == null) {
			return page.is(Page.Content.BOARDS, chanName, null, null);
		} else if (singleBoardMode) {
			return page.is(Page.Content.THREADS, chanName, singleBoardName, null);
		} else {
			return page.is(Page.Content.THREADS, chanName, boardName, null);
		}
	}

	@Override
	public void onCloseAllPages() {
		if (deferContentNavigation(this::onCloseAllPages)) return;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onCloseAllPages");
		Page page = currentFragment instanceof PageFragment ? ((PageFragment) currentFragment).getPage() : null;
		String chanName = page != null ? page.chanName : null;
		if (chanName == null) {
			SavedPageItem savedPageItem = getLastEnabledSavedPage();
			chanName = savedPageItem != null ? getSavedPage(savedPageItem).chanName : null;
		}
		if (chanName != null) {
			Chan chan = Chan.get(chanName);
			String boardName = Preferences.getDefaultBoardName(chan);
			boolean singleBoardMode = isSingleBoardMode(chan);
			String singleBoardName = getSingleBoardName(chan);
			boolean cached = page != null && isCloseAllTarget(page,
					chanName, boardName, singleBoardMode, singleBoardName);
			boolean mergeChans = Preferences.isMergeChans();
			ArrayList<SavedPageItem> addPreserved = new ArrayList<>();
			Iterator<SavedPageItem> iterator = new ConcatIterable<>(preservedPageItems, stackPageItems).iterator();
			while (iterator.hasNext()) {
				SavedPageItem savedPageItem = iterator.next();
				Page savedPage = getSavedPage(savedPageItem);
				if (savedPage.chanName.equals(chanName) || mergeChans && isPageEnabled(savedPage)) {
					cached |= isCloseAllTarget(savedPage, chanName, boardName, singleBoardMode, singleBoardName);
					iterator.remove();
					if (!(savedPage.isThreadsOrPosts() || savedPage.canDestroyIfNotInStack())) {
						addPreserved.add(savedPageItem);
					}
				}
			}
			preservedPageItems.addAll(addPreserved);
			if (page != null) {
				if (!(page.isThreadsOrPosts() || page.canDestroyIfNotInStack())) {
					preservedPageItems.add(currentPageItem.toSaved(getSupportFragmentManager(),
							(PageFragment) currentFragment));
				}
				currentPageItem = null;
				navigateData(chanName, boardName, null, null, null, null, cached ? FLAG_DATA_FROM_CACHE : 0);
			}
		} else {
			ArrayList<SavedPageItem> addPreserved = new ArrayList<>();
			Iterator<SavedPageItem> iterator = new ConcatIterable<>(preservedPageItems, stackPageItems).iterator();
			while (iterator.hasNext()) {
				SavedPageItem savedPageItem = iterator.next();
				Page savedPage = getSavedPage(savedPageItem);
				iterator.remove();
				if (!(savedPage.isThreadsOrPosts() || savedPage.canDestroyIfNotInStack())) {
					addPreserved.add(savedPageItem);
				}
			}
			preservedPageItems.addAll(addPreserved);
		}
		pruneBackPreviews(currentFragment);
		drawerForm.updateItems(true, false);
		invalidateHomeUpState();
	}

	@Override
	public String getCurrentRedditPageUrl() {
		ContentFragment fragment = getCurrentFragment("FragmentAccess/getCurrentRedditPageUrl");
		return fragment instanceof RedditWebReaderFragment ? RedditPageStorage.normalizeUrl(
				((RedditWebReaderFragment) fragment).getCurrentPageUrl()) : null;
	}

	@Override
	public void onCloseCollapsedRedditPages(List<RedditPageStorage.Entry> pages) {
		ArrayList<RedditPageStorage.Entry> targets = new ArrayList<>(pages);
		if (deferContentNavigation(() -> onCloseCollapsedRedditPages(targets))) return;
		RedditPageStorage.getInstance().removeThreads(targets, getCurrentRedditPageUrl());
	}

	@Override
	public void onSelectRedditPage(String url) {
		contentNavigation.runWithTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE, () -> handleSelectRedditPage(url));
	}

	private void handleSelectRedditPage(String url) {
		if (deferContentNavigation(() -> onSelectRedditPage(url))) return;
		String normalized = RedditPageStorage.normalizeUrl(url);
		if (normalized == null) {
			return;
		}
		if (scheduleDrawerNavigation(() -> onSelectRedditPage(normalized))) {
			return;
		}
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onSelectRedditPage");
		if (currentFragment instanceof RedditWebReaderFragment
				&& ((RedditWebReaderFragment) currentFragment).openStoredPage(normalized)) {
			closeOverlaysForNavigation();
		} else {
			fragments.clear();
			navigateFragment(RedditWebReaderFragment.newInstance(normalized), null, true);
		}
		drawerForm.updateConfiguration(DrawerForm.CHAN_REDDIT);
	}

	@Override
	public void onCloseRedditPage(String url) {
		if (deferContentNavigation(() -> onCloseRedditPage(url))) return;
		String normalized = RedditPageStorage.normalizeUrl(url);
		if (normalized == null) {
			return;
		}
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onCloseRedditPage");
		boolean closeCurrent = currentFragment instanceof RedditWebReaderFragment
				&& normalized.equals(RedditPageStorage.normalizeUrl(
						((RedditWebReaderFragment) currentFragment).getCurrentPageUrl()));
		RedditPageStorage.getInstance().remove(normalized);
		if (closeCurrent) {
			RedditPageStorage.Entry next = RedditPageStorage.getInstance().getFirstPage();
			fragments.clear();
			navigateFragment(next != null ? RedditWebReaderFragment.newInstance(next.url)
					: new RedditSectionsFragment(), null, true);
		}
	}

	@Override
	public void onCloseAllRedditPages() {
		if (deferContentNavigation(this::onCloseAllRedditPages)) return;
		RedditPageStorage.getInstance().clear();
		if (getCurrentFragment("FragmentAccess/onCloseAllRedditPages") instanceof RedditWebReaderFragment) {
			fragments.clear();
			navigateFragment(new RedditSectionsFragment(), null, true);
		}
	}

	@Override
	public int onEnterNumber(int number) {
		if (contentNavigation.isPending()) return 0;
		int result = 0;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onEnterNumber");
		if (currentFragment instanceof PageFragment) {
			result = ((PageFragment) currentFragment).onDrawerNumberEntered(number);
		}
		if (!wideMode && FlagUtils.get(result, DrawerForm.RESULT_SUCCESS)) {
			drawerLayout.closeDrawers();
		}
		return result;
	}

	@Override
	public void onSelectDrawerMenuItem(int item) {
		contentNavigation.runWithTransition(FragmentTransaction.TRANSIT_FRAGMENT_FADE, () -> handleSelectDrawerMenuItem(item));
	}

	private void handleSelectDrawerMenuItem(int item) {
		if (deferContentNavigation(() -> onSelectDrawerMenuItem(item))) return;
		if (scheduleDrawerNavigation(() -> onSelectDrawerMenuItem(item))) {
			return;
		}
		if (openRedditSection(item)) {
			return;
		}
		if (item == DrawerForm.MENU_ITEM_CACHED_MEDIA && Preferences.isCachedMediaGalleryEnabled()) {
			closeOverlaysForNavigation();
			CachedMediaDialog.open(getSupportFragmentManager());
			return;
		}
		Page.Content content = null;
		switch (item) {
			case DrawerForm.MENU_ITEM_BOARDS: {
				content = Page.Content.BOARDS;
				break;
			}
			case DrawerForm.MENU_ITEM_USER_BOARDS: {
				content = Page.Content.USER_BOARDS;
				break;
			}
			case DrawerForm.MENU_ITEM_HISTORY: {
				content = Page.Content.HISTORY;
				break;
			}
			case DrawerForm.MENU_ITEM_MY_POSTS: {
				content = Page.Content.MY_POSTS;
				break;
			}
			case DrawerForm.MENU_ITEM_LOCAL_ARCHIVES: {
				if (!(getCurrentFragment("FragmentAccess/onSelectDrawerMenuItem") instanceof LocalArchivesFragment)) {
					navigateDrawerUtility(new LocalArchivesFragment());
				}
				break;
			}
			case DrawerForm.MENU_ITEM_PREFERENCES: {
				if (!(getCurrentFragment("FragmentAccess/onSelectDrawerMenuItem") instanceof CategoriesFragment)) {
					navigateDrawerUtility(new CategoriesFragment());
				}
				break;
			}
			case DrawerForm.MENU_ITEM_COMBINED_FEEDS: {
				pushFragment(new CombinedFeedsFragment());
				break;
			}
		}
		boolean success = false;
		if (content != null) {
			ContentFragment currentFragment = getCurrentFragment("FragmentAccess/onSelectDrawerMenuItem");
			Page page = currentFragment instanceof PageFragment ? ((PageFragment) currentFragment).getPage() : null;
			if (page == null || page.content != content) {
				if (page == null) {
					SavedPageItem savedPageItem = getLastEnabledSavedPage();
					page = savedPageItem != null ? getSavedPage(savedPageItem) : null;
				}
				String chanName = page != null ? page.chanName : null;
				String boardName = page != null ? page.boardName : null;
				if (chanName == null) {
					Chan chan = content == Page.Content.MY_POSTS
							? getAnyInstalledChan() : getLastVisitedEnabledChan();
					if (chan != null) {
						chanName = chan.name;
						boardName = Preferences.getDefaultBoardName(chan);
					}
				}
				if (chanName != null) {
					navigatePage(content, chanName, boardName, null, null, null, null,
							FLAG_PAGE_CLOSE_OVERLAYS | FLAG_PAGE_RESET_SCROLL);
					success = true;
				}
			}
		}
		if (!success) {
			closeOverlaysForNavigation();
		}
	}

	private void navigateDrawerUtility(ContentFragment fragment) {
		if (deferContentNavigation(() -> navigateDrawerUtility(fragment))) return;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/navigateDrawerUtility");
		if (currentFragment != null && currentFragment.isPrimaryNavigationContent()) {
			pushFragment(fragment);
		} else {
			fragments.clear();
			navigateFragment(fragment, null, true);
		}
	}

	private boolean openRedditSection(int item) {
		switch (item) {
			case DrawerForm.MENU_ITEM_REDDIT_COMMUNITIES:
				pushFragment(new RedditCommunitiesFragment());
				return true;
			case DrawerForm.MENU_ITEM_REDDIT_SECTIONS:
				if (!(getCurrentFragment("FragmentAccess/openRedditSection") instanceof RedditSectionsFragment)) {
					fragments.clear();
					navigateFragment(new RedditSectionsFragment(), null, true);
				} else {
					closeOverlaysForNavigation();
				}
				return true;
			case DrawerForm.MENU_ITEM_REDDIT_OFFICIAL_APP:
				openOfficialRedditApp();
				return true;
			default:
				return false;
		}
	}

	private void openOfficialRedditApp() {
		Intent appIntent = new Intent(Intent.ACTION_VIEW, Uri.parse(RedditWebReaderFragment.HOME_URL))
				.addCategory(Intent.CATEGORY_BROWSABLE).setPackage("com.reddit.frontpage");
		try {
			startActivity(appIntent);
			return;
		} catch (ActivityNotFoundException | SecurityException e) {
			// The official application is not available. Offer its public store page instead.
		}
		Intent storeIntent = new Intent(Intent.ACTION_VIEW,
				Uri.parse("https://play.google.com/store/apps/details?id=com.reddit.frontpage"))
				.addCategory(Intent.CATEGORY_BROWSABLE);
		try {
			startActivity(storeIntent);
		} catch (ActivityNotFoundException | SecurityException e) {
			ClickableToast.show(R.string.unknown_address);
		}
	}

	@Override
	public void onDraggingStateChanged(boolean dragging) {
		if (!wideMode) {
			drawerLayout.setDrawerLockMode(dragging ? CustomDrawerLayout.LOCK_MODE_LOCKED_OPEN
					: CustomDrawerLayout.LOCK_MODE_UNLOCKED);
			if (drawerMotion != null) drawerMotion.onLockModeChanged();
		}
	}

	private static final class DrawerPageKey {
		private final String chanName;
		private final String boardName;
		private final String threadNumber;

		private DrawerPageKey(Page page) {
			chanName = page.chanName;
			boardName = page.boardName;
			threadNumber = page.threadNumber;
		}

		@Override
		public boolean equals(Object object) {
			if (this == object) {
				return true;
			}
			if (!(object instanceof DrawerPageKey)) {
				return false;
			}
			DrawerPageKey key = (DrawerPageKey) object;
			return CommonUtils.equals(chanName, key.chanName) &&
					CommonUtils.equals(boardName, key.boardName) &&
					CommonUtils.equals(threadNumber, key.threadNumber);
		}

		@Override
		public int hashCode() {
			int result = chanName != null ? chanName.hashCode() : 0;
			result = 31 * result + (boardName != null ? boardName.hashCode() : 0);
			return 31 * result + (threadNumber != null ? threadNumber.hashCode() : 0);
		}
	}

	@Override
	public Collection<DrawerForm.Page> obtainDrawerPages() {
		ArrayList<DrawerForm.Page> drawerPages = new ArrayList<>(1 +
				stackPageItems.size() + preservedPageItems.size());
		HashSet<DrawerPageKey> addedPages = new HashSet<>();
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/obtainDrawerPages");
		Page currentPage = currentFragment instanceof PageFragment
				? ((PageFragment) currentFragment).getPage() : null;
		DrawerPageKey currentPageKey = currentPage != null && isPageEnabled(currentPage)
				&& currentPage.isThreadsOrPosts() ? new DrawerPageKey(currentPage) : null;
		for (SavedPageItem savedPageItem : new ConcatIterable<>(preservedPageItems, stackPageItems)) {
			Page page = getSavedPage(savedPageItem);
			DrawerPageKey pageKey = new DrawerPageKey(page);
			if (isPageEnabled(page) && page.isThreadsOrPosts() && addedPages.add(pageKey)) {
				drawerPages.add(new DrawerForm.Page(page.chanName, page.boardName, page.threadNumber,
						savedPageItem.threadTitle, savedPageItem.createdRealtime,
						pageKey.equals(currentPageKey)));
			}
		}
		if (currentPageKey != null && currentPageItem != null && addedPages.add(currentPageKey)) {
			drawerPages.add(new DrawerForm.Page(currentPage.chanName, currentPage.boardName,
					currentPage.threadNumber, currentPageItem.threadTitle,
					currentPageItem.createdRealtime, true));
		}
		return drawerPages;
	}

	private final HashSet<String> changedChanNames = new HashSet<>();
	private final HashSet<String> removedChanNames = new HashSet<>();

	private void handleChansChangedDelayed() {
		if (changedChanNames.isEmpty() && removedChanNames.isEmpty()) return;
		if (deferContentNavigation(this::handleChansChangedDelayed)) return;
		if (removedChanNames.isEmpty()) {
			if (!changedChanNames.isEmpty()) {
				ContentFragment currentFragment = getCurrentFragment("FragmentAccess/handleChansChangedDelayed");
				if (currentFragment instanceof FragmentHandler.Callback) {
					((FragmentHandler.Callback) currentFragment)
							.onChansChanged(Collections.unmodifiableSet(changedChanNames), Collections.emptySet());
				}
			}
		} else {
			HashSet<String> unavailableChanNames = new HashSet<>();
			for (String chanName : removedChanNames) {
				if (Chan.get(chanName).name == null) {
					unavailableChanNames.add(chanName);
				}
			}
			Iterator<SavedPageItem> iterator = new ConcatIterable<>(preservedPageItems, stackPageItems).iterator();
			while (iterator.hasNext()) {
				Page savedPage = getSavedPage(iterator.next());
				if (unavailableChanNames.contains(savedPage.chanName)
						&& !(savedPage.content == Page.Content.COMBINED_THREADS && isPageEnabled(savedPage))) {
					iterator.remove();
				}
			}
			ContentFragment currentFragment = getCurrentFragment("FragmentAccess/handleChansChangedDelayed");
			if (currentFragment instanceof PageFragment
					&& ((PageFragment) currentFragment).getPage().content != Page.Content.MY_POSTS
					&& ((PageFragment) currentFragment).getPage().content != Page.Content.COMBINED_THREADS
					&& removedChanNames.contains(((PageFragment) currentFragment).getPage().chanName)) {
				PageFragment pageFragment = (PageFragment) currentFragment;
				if (!unavailableChanNames.contains(pageFragment.getPage().chanName) && currentPageItem != null) {
					preservedPageItems.add(currentPageItem.toSaved(getSupportFragmentManager(), pageFragment));
				}
				currentPageItem = null;
				SavedPageItem savedPageItem = removeLastEnabledSavedPage();
				if (savedPageItem != null) {
					navigateSavedPage(savedPageItem, true);
				} else {
					navigateInitial(true);
				}
			} else if (currentFragment instanceof FragmentHandler.Callback) {
				((FragmentHandler.Callback) currentFragment)
						.onChansChanged(Collections.unmodifiableSet(changedChanNames),
								Collections.unmodifiableSet(removedChanNames));
			}
			String galleryTag = GalleryOverlay.class.getName();
			GalleryOverlay currentGalleryOverlay = (GalleryOverlay) getSupportFragmentManager()
					.findFragmentByTag(galleryTag);
			if (currentGalleryOverlay != null && removedChanNames.contains(currentGalleryOverlay.getChanName())) {
				currentGalleryOverlay.dismiss();
			}
		}
		if (!changedChanNames.isEmpty() || !removedChanNames.isEmpty()) {
			changedChanNames.clear();
			removedChanNames.clear();
			drawerForm.updateChans();
			updatePostFragmentConfiguration();
		}
	}

	private final ChanManager.Callback chanManagerCallback = new ChanManager.Callback() {
		@Override
		public void onRestartRequiredChanged() {
			drawerForm.updateRestartViewVisibility();
		}

		@Override
		public void onUntrustedExtensionInstalled() {
			ExtensionsTrustLoop.handleUntrustedExtensions(MainActivity.this, extensionsTrustLoopState);
		}

		@Override
		public void onChanInstalled(Chan chan) {
			changedChanNames.add(chan.name);
			removedChanNames.remove(chan.name);
			if (!getSupportFragmentManager().isStateSaved()) {
				handleChansChangedDelayed();
			}
		}

		@Override
		public void onChanUninstalled(Chan chan) {
			changedChanNames.remove(chan.name);
			removedChanNames.add(chan.name);
			if (!getSupportFragmentManager().isStateSaved()) {
				handleChansChangedDelayed();
			}
		}
	};

	@Override
	public void restartApplication() {
		if (deferredVaultPages || deferContentNavigation(this::restartApplication)) return;
		Bundle outState = createPagesState(false);
		File file = getSavedPagesFile();
		if (file != null && outState != null && !writePagesState(file, outState)) {
			deletePagesState(file);
		}
		if (file != null && file.exists()) {
			NavigationUtils.restartApplication(this);
		}
	}

	private final PostingService.GlobalCallback postingGlobalCallback = this::handlePostingUpdate;

	private void handlePostingUpdate() {
		if (deferContentNavigation(this::handlePostingUpdate)) return;
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/postingGlobalCallback");
		if (currentFragment instanceof PageFragment && currentFragment.getView() != null) {
			((PageFragment) currentFragment).handleNewPostDataListNow();
		}
	}

	private record SoyjakPostKey(PagesDatabase.ThreadKey thread, PostNumber number) {}

	private final Runnable soyjakRefreshDrain = this::drainSoyjakRefresh;

	/** Releases refresh after the success presentation. A null result marks a duplicate presentation. */
	public Runnable holdSoyjakPostRefresh(String boardName, String threadNumber, String postNumber) {
		PostNumber number = PostNumber.parseNullable(postNumber);
		InstanceViewModel model = instanceViewModel;
		if (model == null || threadNumber == null || number == null) return () -> {};
		SoyjakPostKey key = new SoyjakPostKey(new PagesDatabase.ThreadKey("soyjak", boardName, threadNumber), number);
		if (model.soyjakSeen.contains(key) || !model.soyjakPresenting.add(key)) return null;
		return () -> {
			if (model.soyjakPresenting.remove(key)) requestSoyjakRefreshDrain();
		};
	}

	/** Confirmed reply from a forum dialog. Apply local policy once, before queuing the refresh. */
	public void onExternalPostSent(String chanName, String boardName, String threadNumber,
			String postNumber, String sentComment, boolean sage) {
		PostNumber number = PostNumber.parseNullable(postNumber);
		InstanceViewModel model = instanceViewModel;
		if (model == null || threadNumber == null || number == null) return;
		PagesDatabase.ThreadKey thread = new PagesDatabase.ThreadKey(chanName, boardName, threadNumber);
		SoyjakPostKey key = new SoyjakPostKey(thread, number);
		if (!model.soyjakSeen.add(key)) return;
		if (model.soyjakSeen.size() > 128) {
			Iterator<SoyjakPostKey> oldest = model.soyjakSeen.iterator();
			oldest.next();
			oldest.remove();
		}
		model.soyjakPending.add(key);
		requestSoyjakRefreshDrain();
		OwnPostRegistration.register(Preferences.isShowMyPosts(), Preferences.isTrackMyPostsEnabled(),
				() -> CommonDatabase.getInstance().getPosts().registerOwnPost(true, thread, number),
				() -> {
					String comment = sentComment;
					if (comment != null) {
						CommentEditor editor = Chan.get(chanName).markup.safe().obtainCommentEditor(boardName);
						if (editor != null) comment = editor.removeTags(comment);
					}
					MyPostsStorage.getInstance().add(chanName, boardName, threadNumber,
							number, comment, System.currentTimeMillis());
				});
		if (Preferences.getFavoriteOnReply().isEnabled(sage)) {
			FavoritesStorage.getInstance().add(chanName, boardName, threadNumber, null, true);
		}
		StatisticsStorage.getInstance().incrementPostsSent(chanName, false);
	}

	private void requestSoyjakRefreshDrain() {
		if (instanceViewModel == null || instanceViewModel.soyjakPending.isEmpty()) return;
		ConcurrentUtils.HANDLER.removeCallbacks(soyjakRefreshDrain);
		ConcurrentUtils.HANDLER.post(soyjakRefreshDrain);
	}

	private void drainSoyjakRefresh() {
		if (instanceViewModel == null || instanceViewModel.soyjakPending.isEmpty()
				|| isFinishing() || isDestroyed() || isChangingConfigurations()
				|| !getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)
				|| getSupportFragmentManager().isStateSaved()) return;
		if (!(getCurrentFragment("FragmentAccess/soyjakRefresh") instanceof PageFragment pageFragment)
				|| pageFragment.getView() == null || !pageFragment.isResumed()) return;
		Page page = pageFragment.getPage();
		if (page == null || page.content != Page.Content.POSTS || page.threadNumber == null) return;
		PagesDatabase.ThreadKey thread = new PagesDatabase.ThreadKey(page.chanName, page.boardName, page.threadNumber);
		Set<PostNumber> numbers = new LinkedHashSet<>();
		for (SoyjakPostKey key : instanceViewModel.soyjakPending) {
			if (key.thread().equals(thread) && !instanceViewModel.soyjakPresenting.contains(key)) {
				numbers.add(key.number());
			}
		}
		if (!numbers.isEmpty() && pageFragment.refreshSoyjakPosts(numbers)) {
			instanceViewModel.soyjakPending.removeIf(key -> key.thread().equals(thread) && numbers.contains(key.number()));
		}
	}

	private PostingService.Binder postingBinder;
	private final ServiceConnection postingConnection = new ServiceConnection() {
		@Override
		public void onServiceConnected(ComponentName componentName, IBinder binder) {
			postingBinder = (PostingService.Binder) binder;
			postingBinder.register(postingGlobalCallback);
		}

		@Override
		public void onServiceDisconnected(ComponentName componentName) {
			if (postingBinder != null) {
				postingBinder.unregister(postingGlobalCallback);
				postingBinder = null;
			}
		}
	};

	private void updateHandleDownloadRequests() {
		DownloadService.Binder binder = downloadBinder;
		downloadDialog.handleRequest(binder != null ? binder.getPrimaryRequest() : null);
	}

	private final DownloadService.Callback downloadCallback = new DownloadService.Callback() {
		@Override
		public void requestHandleRequest() {
			updateHandleDownloadRequests();
		}

		@Override
		public void requestPermission() {
			if (storageRequestState == StorageRequestState.NONE) {
				if (Preferences.getDownloadUriTree(MainActivity.this) != null) {
					downloadBinder.onPermissionResult(DownloadService.PermissionResult.SUCCESS);
				} else {
					storageRequestState = StorageRequestState.INSTRUCTIONS;
					showStorageInstructionsDialog();
				}
			}
		}
	};

	private DownloadService.Binder downloadBinder;
	private Boolean lastStorageRequestResult;
	private final ServiceConnection downloadConnection = new ServiceConnection() {
		@Override
		public void onServiceConnected(ComponentName componentName, IBinder binder) {
			downloadBinder = (DownloadService.Binder) binder;
			downloadBinder.register(downloadCallback);
			if (lastStorageRequestResult != null) {
				boolean cancel = lastStorageRequestResult;
				lastStorageRequestResult = null;
				notifyDownloadServiceStorageRequestResult(cancel);
			}
			downloadBinder.notifyReadyToHandleRequests();
		}

		@Override
		public void onServiceDisconnected(ComponentName componentName) {
			if (downloadBinder != null) {
				downloadBinder.unregister(downloadCallback);
				downloadBinder = null;
			}
			updateHandleDownloadRequests();
		}
	};

	private void showStorageInstructionsDialog() {
		MotionDialogBuilder.standard(this)
				.setTitle(R.string.download_directory)
				.setMessage(R.string.saf_instructions__sentence)
				.setPositiveButton(R.string.proceed, (d, w) -> startStorageDirectoryPicker())
				.setNegativeButton(android.R.string.cancel, (d, w) -> {
					storageRequestState = StorageRequestState.NONE;
					handleStorageRequestResult(true);
					requestNotificationPermissionIfNeeded();
				})
				.setOnCancelListener(d -> {
					storageRequestState = StorageRequestState.NONE;
					handleStorageRequestResult(true);
					requestNotificationPermissionIfNeeded();
				})
				.show();
	}

	private void showInitialStorageSetupDialog() {
		MotionDialogBuilder.standard(this)
				.setTitle(R.string.download_directory)
				.setMessage(R.string.download_directory_setup__sentence)
				.setPositiveButton(R.string.select_folder, (d, w) -> startStorageDirectoryPicker())
				.setNegativeButton(R.string.later, (d, w) -> finishInitialStorageSetup())
				.setOnCancelListener(d -> finishInitialStorageSetup())
				.show();
	}

	private void finishInitialStorageSetup() {
		storageRequestState = StorageRequestState.NONE;
		requestNotificationPermissionIfNeeded();
	}

	private void startStorageDirectoryPicker() {
		storageRequestState = StorageRequestState.PICKER;
		Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
				.putExtra("android.provider.extra.SHOW_ADVANCED", true)
				.putExtra("android.content.extra.SHOW_ADVANCED", true)
				.putExtra(Intent.EXTRA_LOCAL_ONLY, true);
		// This is only a navigation hint. Access still requires the user's selection and a persisted grant.
		intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
				DocumentsContract.buildRootUri("com.android.externalstorage.documents", "primary"));
		try {
			storageDirectoryPicker.launch(intent);
		} catch (ActivityNotFoundException e) {
			ClickableToast.show(R.string.unknown_address);
			storageRequestState = StorageRequestState.NONE;
			handleStorageRequestResult(true);
			requestNotificationPermissionIfNeeded();
		}
	}

	private void handleStorageRequestResult(boolean cancel) {
		if (deferContentNavigation(() -> handleStorageRequestResult(cancel))) return;
		notifyDownloadServiceStorageRequestResult(cancel);
		ContentFragment currentFragment = getCurrentFragment("FragmentAccess/handleStorageRequestResult");
		if (currentFragment instanceof FragmentHandler.Callback) {
			((FragmentHandler.Callback) currentFragment).onStorageRequestResult();
		}
	}

	private void notifyDownloadServiceStorageRequestResult(boolean cancel) {
		if (downloadBinder != null) {
			Uri uri = Preferences.getDownloadUriTree(this);
			downloadBinder.onPermissionResult(uri != null ? DownloadService.PermissionResult.SUCCESS
					: cancel ? DownloadService.PermissionResult.CANCEL : DownloadService.PermissionResult.FAIL);
		} else {
			lastStorageRequestResult = cancel;
		}
	}

	DrawerForm drawerForFolders() {
		return drawerForm;
	}

	@Override
	public void onFavoriteFoldersChanged() {
		if (drawerForm != null) drawerForm.updateItems(false, true);
	}

	@Override
	public void onFavoritesUpdate(FavoritesStorage.FavoriteItem favoriteItem, FavoritesStorage.Action action) {
		switch (action) {
			case ADD:
			case REMOVE:
			case MODIFY_TITLE: {
				drawerForm.updateItems(false, true);
				break;
			}
		}
	}

	@Override
	public boolean isWatcherClientForeground() {
		return getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED);
	}

	@Override
	public void onWatcherSiteStateChanged() {
		if (drawerForm != null) drawerForm.onWatcherSiteStateChanged();
	}

	@Override
	public void onWatcherUpdate(String chanName, String boardName, String threadNumber,
			WatcherService.Counter counter) {
		drawerForm.onWatcherUpdate(chanName, boardName, threadNumber, counter);
		if (counter.deleted && !counter.error && Preferences.isPageCleanupDeleted()) {
			pageCleanupDeletedDirty = true;
			requestPageCleanup();
		}
	}

	@Override
	public void setPageTitle(String title, String subtitle, String threadTitle) {
		setTitleSubtitle(title, subtitle);
		ContentFragment fragment = getCurrentFragment("FragmentAccess/setPageTitle");
		if (fragment instanceof PageFragment && ((PageFragment) fragment).getPage().content == Page.Content.POSTS
				&& currentPageItem != null) {
			currentPageItem.threadTitle = threadTitle;
		}
		drawerForm.updateItems(true, false);
	}

	@Override
	public void handleRedirect(String chanName, String boardName, String threadNumber, PostNumber postNumber) {
		ContentFragment requestSource = getCurrentFragment("FragmentAccess/handleRedirectSource");
		if (deferContentNavigation(() -> {
			if (getCurrentFragment("FragmentAccess/handleRedirectTarget") == requestSource) {
				handleRedirect(chanName, boardName, threadNumber, postNumber);
			}
		})) return;
		ContentFragment installed = getCurrentFragment("FragmentAccess/handleRedirect");
		if (!(installed instanceof PageFragment)) return;
		PageFragment currentFragment = (PageFragment) installed;
		Page page = currentFragment.getPage();
		if (page.isThreadsOrPosts()) {
			currentPageItem = null;
			if (threadNumber == null) {
				navigateBoardsOrThreads(chanName, boardName, false, false);
			} else {
				navigatePosts(chanName, boardName, threadNumber, postNumber, null, false, false);
			}
		}
	}

	@Override
	public void closeCurrentPage() {
		ContentFragment requestSource = getCurrentFragment("FragmentAccess/closeCurrentPageSource");
		if (deferContentNavigation(() -> {
			if (getCurrentFragment("FragmentAccess/closeCurrentPageTarget") == requestSource) closeCurrentPage();
		})) return;
		ContentFragment installed = getCurrentFragment("FragmentAccess/closeCurrentPage");
		if (!(installed instanceof PageFragment)) return;
		PageFragment currentFragment = (PageFragment) installed;
		Page page = currentFragment.getPage();
		SavedPageItem savedPageItem = prepareTargetPreviousPage(true);
		currentPageItem = null;
		if (savedPageItem != null) {
			navigateSavedPage(savedPageItem, false);
		} else {
			Chan chan = Chan.get(page.chanName);
			if (isSingleBoardMode(chan)) {
				navigatePage(Page.Content.THREADS, page.chanName,
						getSingleBoardName(chan), null, null, null, null, 0);
			} else {
				navigatePage(Page.Content.BOARDS, page.chanName,
						null, null, null, null, null, FLAG_PAGE_FROM_CACHE);
			}
		}
	}

	@Override
	public void setActionBarLocked(String locker, boolean locked) {
		if (locked) {
			expandedScreen.addLocker(locker);
		} else {
			expandedScreen.removeLocker(locker);
		}
	}

	@Override
	public void setNavigationAreaLocked(String locker, boolean locked) {
		if (locked) {
			navigationAreaLockers.add(locker);
		} else {
			navigationAreaLockers.remove(locker);
		}
		drawerLayout.setExpandableFromAnyPoint(navigationAreaLockers.isEmpty());
	}

	private class DrawerActionModeListener implements CustomDrawerLayout.DrawerListener {
		private boolean visible;

		private void updateVisible(View drawerView, boolean visible) {
			boolean opening = visible && !this.visible;
			this.visible = visible;
			if (opening) {
				View focusedView = getCurrentFocus();
				View ancestor = focusedView;
				while (ancestor != null) {
					if (ancestor == drawerView) {
						return;
					}
					ViewParent parent = ancestor.getParent();
					ancestor = parent instanceof View ? (View) parent : null;
				}
				// Selection handles and the floating toolbar belong to a separate window and
				// are not covered by the drawer. End their mode as soon as the drawer appears.
				// Do this once per opening, so selection in the drawer's own input still works.
				ActionMode mode = currentActionMode != null ? currentActionMode.get() : null;
				if (mode != null) {
					mode.finish();
				}
				// The single insertion handle can be visible without an ActionMode.
				// Losing focus also dismisses that editor controller, without changing text.
				if (focusedView instanceof TextView) {
					focusedView.clearFocus();
				}
			}
		}

		@Override
		public void onDrawerSlide(@NonNull View drawerView, float slideOffset) {
			updateVisible(drawerView, slideOffset > 0f);
			if (com.mishiranu.dashchan.util.InputGestureDiagnostics.isRecording()) {
				com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout, "drawer_slide",
						"offset=" + slideOffset + " focus=" + com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics.viewLabel(getCurrentFocus()));
			}
			if (expandedScreen != null) expandedScreen.setDrawerSlideOffset(slideOffset);
		}

		@Override
		public void onDrawerOpened(@NonNull View drawerView) {
			// Also handle opening without an animation / slide callback.
			updateVisible(drawerView, true);
			if (expandedScreen != null) expandedScreen.setDrawerSlideOffset(1f);
		}

		@Override
		public void onDrawerClosed(@NonNull View drawerView) {
			updateVisible(drawerView, false);
			if (expandedScreen != null) expandedScreen.setDrawerSlideOffset(0f);
		}

		@Override
		public void onDrawerStateChanged(int newState) {
			if (com.mishiranu.dashchan.util.InputGestureDiagnostics.isRecording()) {
				com.mishiranu.dashchan.util.InputGestureDiagnostics.event(drawerLayout, "drawer_state", "state=" + newState);
			}
		}
	}

	private class DeferredDrawerNavigationListener implements CustomDrawerLayout.DrawerListener {
		@Override
		public void onDrawerSlide(@NonNull View drawerView, float slideOffset) {
			if (drawerNavigation.isTransitionRunning()) {
				Trace.setCounter("DrawerNavigation/slide", Math.round(slideOffset * 1000f));
			}
		}

		@Override
		public void onDrawerOpened(@NonNull View drawerView) {
			// Populate the activity-wide post holder pool only after the opening animation has finished.
			// One holder is created per frame while the drawer is idle, so a cold post layout does not have
			// to inflate every visible row in the same frame as the next navigation transition.
			uiManager.view().prewarmPostViews(drawerLayout);
		}

		@Override
		public void onDrawerClosed(@NonNull View drawerView) {
			runPendingDrawerNavigation();
			finishDrawerNavigationTransition();
		}

		@Override
		public void onDrawerStateChanged(int newState) {
			if (newState != CustomDrawerLayout.STATE_IDLE) {
				uiManager.view().cancelPostViewPrewarm();
			}
			if (drawerNavigation.isTransitionRunning()) {
				Trace.setCounter("DrawerNavigation/state", newState);
				Log.d("DrawerNavPerf", "event=drawer_state state=" + newState);
			}
		}
	}

	private class ExpandedScreenDrawerLocker implements CustomDrawerLayout.DrawerListener {
		@Override
		public void onDrawerSlide(@NonNull View drawerView, float slideOffset) {}

		@Override
		public void onDrawerOpened(@NonNull View drawerView) {
			setActionBarLocked(LOCKER_DRAWER, true);
		}

		@Override
		public void onDrawerClosed(@NonNull View drawerView) {
			setActionBarLocked(LOCKER_DRAWER, false);
		}

		@Override
		public void onDrawerStateChanged(int newState) {}
	}

	private class PredictiveBackDrawerListener implements CustomDrawerLayout.DrawerListener {
		private boolean visible;
		@Override
		public void onDrawerSlide(@NonNull View drawerView, float slideOffset) {
			boolean nextVisible = slideOffset > 0f;
			if (InterfaceMotion.isDrawerEnabled() && visible != nextVisible) {
				visible = nextVisible;
				updateSystemBackCallback();
			}
		}

		@Override
		public void onDrawerOpened(@NonNull View drawerView) {
			updateSystemBackCallback();
		}

		@Override
		public void onDrawerClosed(@NonNull View drawerView) {
			updateSystemBackCallback();
		}

		@Override
		public void onDrawerStateChanged(int newState) {}
	}

	public static class InstanceViewModel extends ViewModel {
		private final HashMap<String, ListPage.Retainable> extras = new HashMap<>();
		private final Set<SoyjakPostKey> soyjakPresenting = new HashSet<>();
		private final Set<SoyjakPostKey> soyjakPending = new LinkedHashSet<>();
		private final Set<SoyjakPostKey> soyjakSeen = new LinkedHashSet<>();
		private final Runnable cookiesRequirement = ChanDatabase.getInstance().requireCookies();
		private boolean updateCheckStarted;

		@Override
		protected void onCleared() {
			for (ListPage.Retainable retainable : extras.values()) {
				retainable.clear();
			}
			extras.clear();
			cookiesRequirement.run();
		}
	}
}

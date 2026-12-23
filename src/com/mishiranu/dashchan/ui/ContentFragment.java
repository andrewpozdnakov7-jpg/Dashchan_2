package com.mishiranu.dashchan.ui;

import com.mishiranu.dashchan.widget.ElementMotion;
import com.mishiranu.dashchan.util.AuditDiagnostics;
import android.animation.Animator;
import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.Toolbar;
import androidx.annotation.NonNull;
import androidx.core.view.MenuProvider;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentActivity;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.lifecycle.Lifecycle;
import com.mishiranu.dashchan.C;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.widget.CustomSearchView;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.WeakHashMap;

public abstract class ContentFragment extends Fragment implements MenuProvider {
	private static final String ARG_BACK_PREVIEW_KEY = "slooop.internal.backPreviewKey";
	private static final String ARG_BACK_PREVIEW_PROCESS = "slooop.internal.backPreviewProcess";
	// Only an opaque alias and process marker are persisted. Pixels always remain process-local.
	private String backPreviewKey = java.util.UUID.randomUUID().toString();
	@Override public void onCreate(Bundle savedInstanceState) {
		if (savedInstanceState != null) backPreviewKey = savedInstanceState.getString(ARG_BACK_PREVIEW_KEY, backPreviewKey);
		Bundle source = savedInstanceState != null ? savedInstanceState : getArguments();
		com.mishiranu.dashchan.media.VideoDiagnostics.registerBackPreviewRoute(getBackPreviewKey(),
				source != null ? source.getString(ARG_BACK_PREVIEW_PROCESS) : null,
				savedInstanceState != null || readBackPreviewKey(getArguments()) != null);
		super.onCreate(savedInstanceState);
	}
	@Override public void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);
		outState.putString(ARG_BACK_PREVIEW_KEY, getBackPreviewKey());
		stampBackPreviewProcess(outState);
	}
	final String getBackPreviewKey() {
		String restored = readBackPreviewKey(getArguments());
		return restored != null ? restored : backPreviewKey;
	}
	static String readBackPreviewKey(Bundle arguments) {
		return arguments != null ? arguments.getString(ARG_BACK_PREVIEW_KEY) : null;
	}
	static void registerRestoredBackPreviewRoute(Bundle arguments) {
		com.mishiranu.dashchan.media.VideoDiagnostics.registerBackPreviewRoute(readBackPreviewKey(arguments),
				arguments != null ? arguments.getString(ARG_BACK_PREVIEW_PROCESS) : null, true);
	}
	static void stampBackPreviewProcess(Bundle arguments) {
		arguments.putString(ARG_BACK_PREVIEW_PROCESS,
				com.mishiranu.dashchan.media.VideoDiagnostics.backPreviewProcessMarker());
	}
	final Bundle copyBackPreviewArguments() {
		Bundle arguments = getArguments() != null ? new Bundle(getArguments()) : new Bundle();
		arguments.putString(ARG_BACK_PREVIEW_KEY, getBackPreviewKey());
		stampBackPreviewProcess(arguments);
		return arguments;
	}
	final void resetBackPreviewKey() {
		backPreviewKey = java.util.UUID.randomUUID().toString();
		com.mishiranu.dashchan.media.VideoDiagnostics.registerBackPreviewRoute(backPreviewKey, null, false);
		Bundle arguments = getArguments() != null ? new Bundle(getArguments()) : new Bundle();
		arguments.putString(ARG_BACK_PREVIEW_KEY, backPreviewKey);
		stampBackPreviewProcess(arguments);
		setArguments(arguments);
	}
	private ThreadMotionController.Session threadMotionSession;
	private ScreenMotionController.Session screenMotionSession;
	private boolean suppressScreenMotionExit;

	public final void setScreenMotionSession(ScreenMotionController.Session session) { screenMotionSession = session; }
	final void suppressScreenMotionExit() { suppressScreenMotionExit = true; }
	private boolean suppressThreadMotionExit;

	public final void setThreadMotionSession(ThreadMotionController.Session session) {
		threadMotionSession = session;
	}

	final void suppressThreadMotionExit() { suppressThreadMotionExit = true; }

	private static class MenuState {
		public boolean created;
		public final ArrayList<WeakReference<MenuItem>> actionItems = new ArrayList<>();
	}

	private final WeakHashMap<Menu, MenuState> menuStates = new WeakHashMap<>();
	private boolean menuTerminated;
	private boolean dispatchingMenu;

	public boolean isSearchMode() {
		return false;
	}

	public boolean onSearchRequested() {
		return false;
	}

	public boolean onHomePressed() {
		return onBackPressed();
	}

	public boolean onBackPressed() {
		return false;
	}

	public boolean canHandleBack() {
		return false;
	}
	/** Invocation-only local routes still pin their logical revision during a system gesture. */
	public long getBackActionRevision() { return 0; }

	/** Search owners expose the live toolbar view without changing the query during preview. */
	public View getPredictiveSearchView() { return null; }
	public long getSearchBackRevision() { return getBackActionRevision(); }
	public boolean commitPredictiveSearchBack(View expected, long revision) { return false; }
	public boolean canRememberSearchPreview() { return false; }
	public boolean isBackPreviewDestinationReady() { return true; }

	/**
	 * Returns whether this fragment represents the user's current forum destination rather than a temporary
	 * utility or settings screen. Drawer utilities preserve such destinations so Back returns to the same forum.
	 */
	public boolean isPrimaryNavigationContent() {
		return false;
	}

	protected final void notifyBackNavigationChanged() {
		FragmentActivity activity = getActivity();
		if (activity instanceof StateActivity) {
			((StateActivity) activity).updateSystemBackCallback();
		}
	}

	private void clearOptionMenus() {
		for (WeakHashMap.Entry<Menu, MenuState> entry : menuStates.entrySet()) {
			Menu menu = entry.getKey();
			for (WeakReference<MenuItem> reference : entry.getValue().actionItems) {
				MenuItem menuItem = reference.get();
				if (menuItem != null) {
					menuItem.setOnActionExpandListener(null);
					// A shared toolbar can already belong to another screen. Clean up only our item.
					if (menu.findItem(menuItem.getItemId()) == menuItem && menuItem.isActionViewExpanded()) {
						menuItem.collapseActionView();
					}
				}
			}
		}
		menuStates.clear();
	}

	public void onTerminate() {
		menuTerminated = true;
		if (isAdded()) {
			requireActivity().removeMenuProvider(this);
		}
		clearOptionMenus();
	}

	@Override
	public void onDestroyView() {
		menuTerminated = true;
		if (screenMotionSession != null) { screenMotionSession.finish(); screenMotionSession = null; }
		suppressScreenMotionExit = false;
		if (threadMotionSession != null) { threadMotionSession.finish(); threadMotionSession = null; }
		suppressThreadMotionExit = false;
		ElementMotion.finishTree(getView());
		InterfaceMotion.cancel(getView());
		super.onDestroyView();

		clearOptionMenus();
		ViewHolderFragment viewHolder = getViewHolder();
		if (viewHolder != null) {
			viewHolder.resetSearchView(this);
		}
	}

	public boolean dispatchKeyEvent(KeyEvent event) {
		if (event.getKeyCode() == KeyEvent.KEYCODE_MENU) {
			// Block hardware menu button if menu is empty. This fixes menu issues on some Android 5 devices
			// and ensures empty hardware menu will never appear.
			boolean hasMenuItems = false;
			for (WeakHashMap.Entry<Menu, MenuState> entry : menuStates.entrySet()) {
				hasMenuItems = entry.getValue().created && entry.getKey().hasVisibleItems();
			}
			if (!hasMenuItems) {
				return true;
			}
		}
		return false;
	}

	@Override
	public Animator onCreateAnimator(int transit, boolean enter, int nextAnim) {
		if (enter && screenMotionSession != null) {
			Animator primary = threadMotionSession != null ? threadMotionSession.createAnimator() : null;
			return screenMotionSession.createAnimator(primary);
		}
		if (enter && threadMotionSession != null) return threadMotionSession.createAnimator();
		if (!enter && (suppressThreadMotionExit || suppressScreenMotionExit)) {
			suppressThreadMotionExit = false;
			suppressScreenMotionExit = false;
			// The host already captured this page. Do not also animate the outgoing root underneath it.
			return android.animation.ValueAnimator.ofFloat(0f, 1f).setDuration(0);
		}
		if (InterfaceMotion.isEnabled() && (transit == FragmentTransaction.TRANSIT_FRAGMENT_OPEN ||
				transit == FragmentTransaction.TRANSIT_FRAGMENT_CLOSE ||
				transit == FragmentTransaction.TRANSIT_FRAGMENT_FADE)) {
			return InterfaceMotion.content(getView(), enter, transit);
		}
		if (transit == FragmentTransaction.TRANSIT_FRAGMENT_OPEN) {
			return createAnimator(getView(), enter);
		} else {
			return null;
		}
	}

	protected Animator createAnimator(View view, boolean enter) {
		if (enter) {
			ObjectAnimator alphaAnimator = ObjectAnimator.ofFloat(view, View.ALPHA, 0f, 1f);
			alphaAnimator.setDuration(150);
			ObjectAnimator scaleXAnimator = ObjectAnimator.ofFloat(view, View.SCALE_X, 0.925f, 1f);
			scaleXAnimator.setDuration(150);
			ObjectAnimator scaleYAnimator = ObjectAnimator.ofFloat(view, View.SCALE_Y, 0.925f, 1f);
			scaleYAnimator.setDuration(150);
			AnimatorSet set = new AnimatorSet();
			set.playTogether(alphaAnimator, scaleXAnimator, scaleYAnimator);
			return set;
		} else {
			ObjectAnimator animator = ObjectAnimator.ofFloat(view, View.ALPHA, 1f, 0f);
			animator.setDuration(100);
			animator.setInterpolator(new DecelerateInterpolator());
			return animator;
		}
	}

	public static void prepare(FragmentActivity activity) {
		try (AuditDiagnostics.Scope scope = AuditDiagnostics.begin("Audit/ContentFragment/prepare")) {
			FragmentManager fragmentManager = activity.getSupportFragmentManager();
			ViewHolderFragment viewHolder = (ViewHolderFragment) fragmentManager.findFragmentByTag(ViewHolderFragment.TAG);
			if (viewHolder == null) {
				viewHolder = new ViewHolderFragment();
				try (AuditDiagnostics.Scope commit = AuditDiagnostics.begin("Audit/ContentFragment/commitNow")
						.count(fragmentManager.isStateSaved() ? 1 : 0)) {
					fragmentManager.beginTransaction().add(viewHolder, ViewHolderFragment.TAG).commitNow();
					commit.result("ok");
				}
				scope.result("created");
			} else {
				scope.result("reused");
			}
		}
	}

	@Override
	public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);
		if (threadMotionSession != null) threadMotionSession.bind(view);
		if (screenMotionSession != null) screenMotionSession.bind(view);
		menuTerminated = false;
		// Activate only after view initialization; unregister automatically when its view is destroyed.
		requireActivity().addMenuProvider(this, getViewLifecycleOwner(), Lifecycle.State.STARTED);
	}

	@Override
	public void onResume() {
		super.onResume();
		// Rebuild through the host, unless the screen explicitly retains a verified current menu.
		// Never prepare a cached Menu directly: the host may have cleared it while we were stopped.
		if (shouldInvalidateOptionsMenuOnResume()) invalidateOptionsMenu();
	}

	protected boolean shouldInvalidateOptionsMenuOnResume() { return true; }

	/** Only reuse a menu still owned by this view, never a menu cleared by another provider. */
	protected final boolean hasCurrentPrimaryOptionsMenu() {
		for (WeakHashMap.Entry<Menu, MenuState> entry : menuStates.entrySet()) {
			MenuState state = entry.getValue();
			if (state.created && !state.actionItems.isEmpty() && isPrimaryMenu(entry.getKey())) {
				for (WeakReference<MenuItem> reference : state.actionItems) {
					MenuItem item = reference.get();
					if (item == null || entry.getKey().findItem(item.getItemId()) != item) return false;
				}
				return true;
			}
		}
		return false;
	}

	private MenuState obtainMenuState(Menu menu) {
		MenuState menuState = menuStates.get(menu);
		if (menuState == null) {
			menuState = new MenuState();
			menuStates.put(menu, menuState);
		}
		return menuState;
	}

	@Override
	public final void onCreateMenu(@NonNull Menu menu, @NonNull MenuInflater inflater) {
		if (dispatchingMenu) {
			return;
		}
		MenuState menuState = obtainMenuState(menu);
		// A new host creation invalidates the old contents, even if this screen is not ready yet.
		menuState.created = false;
		menuState.actionItems.clear();
		if (canUseOptionsMenu()) {
			dispatchingMenu = true;
			try {
				onCreateOptionsMenu(menu, isPrimaryMenu(menu));
				for (int i = 0; i < menu.size(); i++) {
					MenuItem item = menu.getItem(i);
					if (item.getActionView() != null) {
						menuState.actionItems.add(new WeakReference<>(item));
					}
				}
				menuState.created = true;
			} finally {
				dispatchingMenu = false;
			}
		}
	}

	@Override
	public final void onPrepareMenu(@NonNull Menu menu) {
		if (dispatchingMenu || !canUseOptionsMenu()) {
			return;
		}
		MenuState menuState = menuStates.get(menu);
		if (menuState == null || !menuState.created) {
			// If creation was skipped, ask the host to run its complete create/prepare cycle.
			// Do not clear or populate a shared toolbar menu from a preparation callback.
			invalidateOptionsMenu();
			return;
		}
		dispatchingMenu = true;
		try {
			onPrepareOptionsMenu(menu, isPrimaryMenu(menu));
		} finally {
			dispatchingMenu = false;
		}
	}

	private boolean canUseOptionsMenu() {
		return !menuTerminated && isAdded() && !isHidden() && getView() != null
				&& getViewLifecycleOwner().getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)
				&& isValidOptionsMenuState();
	}

	@Override
	public void onStop() {
		ElementMotion.finishTree(getView());
		// Keep action views for cleanup/search-state restoration, but forget readiness.
		// MenuHost removes the provider on stop and can clear the menu without notifying us.
		for (MenuState state : menuStates.values()) {
			state.created = false;
		}
		super.onStop();
	}

	public boolean isValidOptionsMenuState() {
		return true;
	}

	public void onCreateOptionsMenu(Menu menu, boolean primary) {}

	public void onPrepareOptionsMenu(Menu menu, boolean primary) {}

	@Override
	public boolean onMenuItemSelected(@NonNull MenuItem item) {
		return false;
	}

	public void invalidateOptionsMenu() {
		// Restoring an expanded search view may request an update from onCreateMenu.
		// The host will prepare that menu immediately afterwards; rebuilding again would loop.
		if (!dispatchingMenu && canUseOptionsMenu()) {
			requireActivity().invalidateMenu();
		}
	}

	private boolean isPrimaryMenu(Menu menu) {
		Toolbar toolbar = (Toolbar) ((FragmentHandler) requireActivity()).getToolbarView();
		return toolbar.getMenu() == menu;
	}

	private ViewHolderFragment getViewHolder() {
		FragmentManager fragmentManager = getParentFragmentManager();
		return (ViewHolderFragment) fragmentManager.findFragmentByTag(ViewHolderFragment.TAG);
	}

	protected CustomSearchView obtainSearchView() {
		ViewHolderFragment viewHolder = getViewHolder();
		return viewHolder.obtainSearchView(this);
	}
	/** Cleanup never obtains a view or takes it away from another screen. */
	protected final void clearCustomSearchView() {
		if (!isAdded()) return;
		ViewHolderFragment viewHolder = getViewHolder();
		if (viewHolder != null) viewHolder.clearCustomSearchView(this);
	}

	public static class ViewHolderFragment extends Fragment {
		public static final String TAG = ViewHolderFragment.class.getName();

		private CustomSearchView searchView;
		private WeakReference<ContentFragment> searchViewOwner;
		private void clearCustomSearchView(ContentFragment fragment) {
			if (searchView != null && searchViewOwner != null && searchViewOwner.get() == fragment) {
				searchView.setCustomView(null);
			}
		}

		private void resetSearchView(ContentFragment fragment) {
			if (searchView != null) {
				boolean reset;
				if (fragment != null && searchViewOwner != null) {
					ContentFragment ownerFragment = searchViewOwner.get();
					reset = ownerFragment == null || ownerFragment == fragment;
				} else {
					reset = true;
				}
				if (reset) {
					searchView.setOnSubmitListener(null);
					searchView.setOnChangeListener(null);
					searchView.setCustomView(null);
					searchViewOwner = null;
				}
			}
		}

		private CustomSearchView obtainSearchView(ContentFragment fragment) {
			resetSearchView(null);
			if (searchView == null) {
				searchView = new CustomSearchView(new ContextThemeWrapper(requireContext(),
						R.style.Theme_Special_White));
			}
			searchViewOwner = new WeakReference<>(fragment);
			ViewUtils.removeFromParent(searchView);
			searchView.setQuery("");
			return searchView;
		}
	}
}

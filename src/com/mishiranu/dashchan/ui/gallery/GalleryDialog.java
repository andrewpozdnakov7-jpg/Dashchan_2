package com.mishiranu.dashchan.ui.gallery;

import android.app.ActionBar;
import android.app.Dialog;
import android.graphics.Insets;
import android.graphics.Rect;
import android.media.AudioManager;
import android.os.Build;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Toolbar;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.InputGestureDiagnostics;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.widget.CompactToolbar;
import com.mishiranu.dashchan.widget.ViewFactory;
import java.util.List;

public class GalleryDialog extends com.mishiranu.dashchan.content.security.SecureDialog {
	public interface Callback {
		boolean onBackPressed();
		void onPredictiveBackStarted(boolean fromLeft);
		void onPredictiveBackProgressed(float progress, boolean fromLeft);
		void onPredictiveBackCancelled();
		boolean onPredictiveBackCommitted();
		void onCreateActionContextBarView();
	}

	private final GalleryOverlay fragment;
	private final MenuInflater menuInflater;

	private ViewFactory.ToolbarHolder toolbarHolder;
	private View actionBar;
	private View actionContextBar;
	private Object predictiveBackCallback;
	private ActionMode currentActionMode;
	private boolean backInvocationHandled;
	private View protectedBackButton;
	private final Rect backButtonExclusion = new Rect();
	private final ViewTreeObserver.OnGlobalLayoutListener backButtonLayout = this::updateBackButtonExclusion;
	private final InputGestureDiagnostics.Trace touchTrace = new InputGestureDiagnostics.Trace();
	private final int[] diagnosticsLocation = new int[2];
	private final Rect diagnosticsBackBounds = new Rect();
	private long lastTouchDownTime = -1;
	private long deliveredTouchDownTime = -1;
	private boolean backProtectionActive;
	private final SharedPreferences.Listener motionPreferencesListener = this::onMotionPreferenceChanged;
	private final Runnable navigationModeChanged = this::refreshPredictiveBack;
	private void onMotionPreferenceChanged(String key) {
		if (Preferences.KEY_NEW_INTERFACE_MOTION.equals(key)) refreshPredictiveBack();
		if (Preferences.KEY_LENOVO_TB375FC_BACK_FIX.equals(key)) updateBackButtonProtection();
	}

	private void refreshPredictiveBack() {
		fragment.onPredictiveBackSettingsChanged();
		unregisterPredictiveBackCallback();
		registerPredictiveBackCallback();
	}

	boolean hasLocalBackAction() {
		return localBackAction() != 0;
	}
	int localBackAction() {
		if (com.mishiranu.dashchan.widget.PredictiveBackMotion.isImeVisible(getWindow().getDecorView())) return 1;
		return currentActionMode != null ? 2 : 0;
	}
	Object localBackOwner() {
		return localBackAction() == 1 ? getCurrentFocus() : currentActionMode;
	}

	private boolean performLocalBackAction() {
		View decor = getWindow().getDecorView();
		if (com.mishiranu.dashchan.widget.PredictiveBackMotion.isImeVisible(decor)) {
			com.mishiranu.dashchan.widget.PredictiveBackMotion.hideIme(decor); return true;
		}
		if (currentActionMode != null) { currentActionMode.finish(); return true; }
		return false;
	}

	public GalleryDialog(GalleryOverlay fragment) {
		super(fragment.requireContext(), R.style.Theme_Gallery);
		this.fragment = fragment;
		this.menuInflater = fragment.requireActivity().getMenuInflater();
		getWindow().addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED);
		WindowManager.LayoutParams layoutParams = getWindow().getAttributes();
		layoutParams.setTitle(getContext().getPackageName() + "/" + getClass().getName());
		getWindow().setAttributes(layoutParams);
		setVolumeControlStream(AudioManager.STREAM_MUSIC);

		// ActionBarOverlayLayout relies on SYSTEM_UI_FLAG_LAYOUT_STABLE and uses deprecated
		// getSystemWindowInsetsAsRect instead of getInsetsIgnoringVisibility.
		View decorView = getWindow().getDecorView();
		View overlay = decorView.findViewById(fragment.getResources()
				.getIdentifier("decor_content_parent", "id", "android"));
		View container = decorView.findViewById(fragment.getResources()
				.getIdentifier("action_bar_container", "id", "android"));
		if (overlay != null && container != null) {
			overlay.setOnApplyWindowInsetsListener((v, insets) -> {
				Insets systemInsets = insets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars());
				ViewUtils.setNewMargin(container, systemInsets.left, systemInsets.top, systemInsets.right, null);
				View actionBar = getActionBarView();
				if (actionBar != null) {
					Insets cutoutInsets = insets.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout());
					ViewUtils.setNewPadding(actionBar, Math.max(0, cutoutInsets.left - systemInsets.left),
							Math.max(0, cutoutInsets.top - systemInsets.top),
							Math.max(0, cutoutInsets.right - systemInsets.right), null);
				}
				return insets;
			});
		}
	}

	private View findBackButton() {
		if (getActionBarView() instanceof Toolbar toolbar && toolbar.isShown()) {
			View button = CompactToolbar.findNavigationButton(toolbar);
			if (button != null && button.isShown() && button.isEnabled()
					&& button.getWidth() > 0 && button.getHeight() > 0) return button;
		}
		return null;
	}

	private void updateBackButtonProtection() {
		boolean enabled = Preferences.isLenovoTb375fcBackFixEnabled();
		if (enabled != backProtectionActive) {
			backProtectionActive = enabled;
			ViewTreeObserver observer = getWindow().getDecorView().getViewTreeObserver();
			if (enabled) observer.addOnGlobalLayoutListener(backButtonLayout);
			else observer.removeOnGlobalLayoutListener(backButtonLayout);
		}
		updateBackButtonExclusion();
	}

	private void updateBackButtonExclusion() {
		View button = backProtectionActive ? findBackButton() : null;
		if (protectedBackButton != button) {
			if (protectedBackButton != null) protectedBackButton.setSystemGestureExclusionRects(List.of());
			protectedBackButton = button;
			backButtonExclusion.setEmpty();
		}
		if (button != null && (backButtonExclusion.right != button.getWidth()
				|| backButtonExclusion.bottom != button.getHeight())) {
			backButtonExclusion.set(0, 0, button.getWidth(), button.getHeight());
			button.setSystemGestureExclusionRects(List.of(new Rect(backButtonExclusion)));
		}
	}

	private boolean recordBackButtonBounds(float x, float y) {
		diagnosticsBackBounds.setEmpty();
		View button = findBackButton();
		if (button == null) return false;
		button.getLocationOnScreen(diagnosticsLocation);
		diagnosticsBackBounds.set(diagnosticsLocation[0], diagnosticsLocation[1],
				diagnosticsLocation[0] + button.getWidth(), diagnosticsLocation[1] + button.getHeight());
		return diagnosticsBackBounds.contains((int) x, (int) y);
	}

	@Override public boolean dispatchTouchEvent(MotionEvent event) {
		int action = event.getActionMasked();
		boolean motionBlocked = action != MotionEvent.ACTION_CANCEL && fragment.isGalleryMotionBlocking();
		boolean hasTouchTarget = deliveredTouchDownTime == event.getDownTime();
		boolean orphaned = backProtectionActive && action != MotionEvent.ACTION_DOWN
				&& action != MotionEvent.ACTION_CANCEL && !hasTouchTarget;
		boolean cancelBlockedRelease = backProtectionActive && motionBlocked && action == MotionEvent.ACTION_UP
				&& hasTouchTarget;
		if (action == MotionEvent.ACTION_DOWN) {
			lastTouchDownTime = event.getDownTime();
			deliveredTouchDownTime = motionBlocked ? -1 : event.getDownTime();
		} else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
			deliveredTouchDownTime = -1;
		}
		if (InputGestureDiagnostics.isRecording()) {
			boolean onBack = recordBackButtonBounds(event.getRawX(), event.getRawY());
			touchTrace.motion(getWindow().getDecorView(), "gallery_window_touch", event, "onBack=" + onBack
					+ " backBounds=" + diagnosticsBackBounds.toShortString() + " protected=" + backProtectionActive
					+ " motionBlocked=" + motionBlocked + " orphaned=" + orphaned
					+ " cancelBlockedRelease=" + cancelBlockedRelease);
		}
		// Let existing cancellation reach children even when predictive motion blocks input.
		if (cancelBlockedRelease) {
			MotionEvent cancel = MotionEvent.obtain(event);
			try {
				cancel.setAction(MotionEvent.ACTION_CANCEL);
				super.dispatchTouchEvent(cancel);
			} finally {
				cancel.recycle();
			}
			return true;
		}
		return motionBlocked || orphaned || super.dispatchTouchEvent(event);
	}

	private boolean actionBarAnimationsFixed = false;

	@Override
	protected void onStart() {
		super.onStart();
		backInvocationHandled = false;
		registerPredictiveBackCallback();
		updateBackButtonProtection();
		Preferences.PREFERENCES.register(motionPreferencesListener);
		com.mishiranu.dashchan.util.SystemNavigationMode.addListener(navigationModeChanged);
	}

	@Override
	protected void onStop() {
		if (backProtectionActive) {
			backProtectionActive = false;
			getWindow().getDecorView().getViewTreeObserver().removeOnGlobalLayoutListener(backButtonLayout);
			updateBackButtonExclusion();
		}
		deliveredTouchDownTime = lastTouchDownTime = -1;
		Preferences.PREFERENCES.unregister(motionPreferencesListener);
		com.mishiranu.dashchan.util.SystemNavigationMode.removeListener(navigationModeChanged);
		fragment.finishPredictiveBack();
		currentActionMode = null;
		unregisterPredictiveBackCallback();
		super.onStop();
	}

	private void registerPredictiveBackCallback() {
		if (predictiveBackCallback == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			predictiveBackCallback = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
					InterfaceMotion.isPredictiveBackEnabled()
					? Api34Impl.register(this) : Api33Impl.register(this);
		}
	}

	private void unregisterPredictiveBackCallback() {
		if (predictiveBackCallback != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			Api33Impl.unregister(this, predictiveBackCallback);
			predictiveBackCallback = null;
		}
	}

	private void dispatchPredictiveBackStarted(boolean fromLeft) {
		if (fragment instanceof Callback) {
			((Callback) fragment).onPredictiveBackStarted(fromLeft);
		}
	}

	private void dispatchPredictiveBackProgressed(float progress, boolean fromLeft) {
		if (fragment instanceof Callback) {
			((Callback) fragment).onPredictiveBackProgressed(progress, fromLeft);
		}
	}

	private void dispatchPredictiveBackCancelled() {
		if (InputGestureDiagnostics.isRecording()) InputGestureDiagnostics.event(getWindow().getDecorView(),
				"gallery_window_back_cancel", "lastTouch=" + lastTouchDownTime + " protected=" + backProtectionActive);
		if (fragment instanceof Callback) {
			((Callback) fragment).onPredictiveBackCancelled();
		}
	}

	private void dispatchPredictiveBackPressed() {
		if (InputGestureDiagnostics.isRecording()) InputGestureDiagnostics.event(getWindow().getDecorView(),
				"gallery_window_back_invoke", "lastTouch=" + lastTouchDownTime + " duplicate=" + backInvocationHandled
						+ " localAction=" + localBackAction());
		if (backInvocationHandled) return;
		backInvocationHandled = true; getWindow().getDecorView().postOnAnimation(() -> backInvocationHandled = false);
		if (fragment instanceof Callback && fragment.isAdded()) {
			Callback callback = (Callback) fragment;
			// A progressive dismissal owns completion. Do not navigate first and then reset its view.
			if (callback.onPredictiveBackCommitted()) return;
			if (performLocalBackAction()) return;
			boolean handled = callback.onBackPressed();
			if (handled) {
				return;
			}
		}
		cancel();
	}

	@RequiresApi(Build.VERSION_CODES.TIRAMISU)
	private static class Api33Impl {
		public static Object register(GalleryDialog dialog) {
			android.window.OnBackInvokedCallback callback = dialog::dispatchPredictiveBackPressed;
			dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
					android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
			return callback;
		}

		public static void unregister(GalleryDialog dialog, Object callback) {
			dialog.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
					(android.window.OnBackInvokedCallback) callback);
		}
	}

	@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
	private static class Api34Impl {
		public static Object register(GalleryDialog dialog) {
			android.window.OnBackAnimationCallback callback = new android.window.OnBackAnimationCallback() {
				@Override
				public void onBackStarted(android.window.BackEvent backEvent) {
					if (InputGestureDiagnostics.isRecording()) {
						boolean onBack = dialog.recordBackButtonBounds(backEvent.getTouchX(), backEvent.getTouchY());
						InputGestureDiagnostics.event(dialog.getWindow().getDecorView(), "gallery_window_back_start",
								"lastTouch=" + dialog.lastTouchDownTime + " edge=" + backEvent.getSwipeEdge()
										+ " raw=" + Math.round(backEvent.getTouchX()) + "," + Math.round(backEvent.getTouchY())
										+ " onBack=" + onBack + " backBounds=" + dialog.diagnosticsBackBounds.toShortString()
										+ " protected=" + dialog.backProtectionActive
										+ " exclusion=" + dialog.backButtonExclusion.toShortString());
					}
					dialog.dispatchPredictiveBackStarted(
							backEvent.getSwipeEdge() == android.window.BackEvent.EDGE_LEFT);
				}

				@Override
				public void onBackProgressed(android.window.BackEvent backEvent) {
					dialog.dispatchPredictiveBackProgressed(backEvent.getProgress(),
							backEvent.getSwipeEdge() == android.window.BackEvent.EDGE_LEFT);
				}

				@Override
				public void onBackCancelled() {
					dialog.dispatchPredictiveBackCancelled();
				}

				@Override
				public void onBackInvoked() {
					dialog.dispatchPredictiveBackPressed();
				}
			};
			dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
					android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
			return callback;
		}
	}

	public void setTitleSubtitle(CharSequence title, CharSequence subtitle) {
		toolbarHolder.update(title, subtitle);
	}

	@Override
	public ActionBar getActionBar() {
		ActionBar actionBar = super.getActionBar();
		if (actionBar != null && !actionBarAnimationsFixed) {
			actionBarAnimationsFixed = true;
			// Action bar animations are enabled only after onStart
			// which is called first time before action bar created
			onStop();
			onStart();
		}
		if (toolbarHolder == null) {
			Toolbar toolbar = (Toolbar) getActionBarView();
			toolbarHolder = ViewFactory.addToolbarTitle(toolbar);
			WindowManager.LayoutParams layoutParams = getWindow().getAttributes();
			CharSequence title = layoutParams.getTitle();
			setTitle(null);
			layoutParams.setTitle(title);
			getWindow().setAttributes(layoutParams);
		}
		return actionBar;
	}

	private View getPhoneWindowView(String resourceName) {
		int id = fragment.getResources().getIdentifier(resourceName, "id", "android");
		return id != 0 ? getWindow().getDecorView().findViewById(id) : null;
	}

	public View getActionBarView() {
		if (actionBar == null) {
			actionBar = getPhoneWindowView("action_bar");
		}
		return actionBar;
	}

	public View getActionContextBarView() {
		if (actionContextBar == null) {
			actionContextBar = getPhoneWindowView("action_context_bar");
			if (actionContextBar != null && fragment instanceof Callback) {
				((Callback) fragment).onCreateActionContextBarView();
			}
		}
		return actionContextBar;
	}

	@Override
	@SuppressWarnings("deprecation")
	public void onBackPressed() {
		dispatchPredictiveBackPressed();
	}

	@Override
	public boolean onPreparePanel(int featureId, View view, @NonNull Menu menu) {
		super.onPreparePanel(featureId, view, menu);
		// Dialog removes the menu completely if menu becomes once empty.
		// This logic is different from Activity and causes unwanted behavior.
		// Return "true" here to always keep menu existing.
		return true;
	}

	@Override
	public boolean onCreateOptionsMenu(@NonNull Menu menu) {
		if (fragment.isAdded()) {
			// The dialog owns this menu, independently of the activity's MenuHost.
			fragment.onCreateMenu(menu, menuInflater);
		}
		return true;
	}

	@Override
	public boolean onPrepareOptionsMenu(@NonNull Menu menu) {
		if (fragment.isAdded()) {
			fragment.onPrepareMenu(menu);
		}
		return true;
	}

	@Override
	public boolean onMenuItemSelected(int featureId, @NonNull MenuItem item) {
		if (featureId == Window.FEATURE_OPTIONS_PANEL) {
			return onOptionsItemSelected(item);
		} else {
			return false;
		}
	}

	@Override
	public boolean onOptionsItemSelected(@NonNull MenuItem item) {
		boolean handled = fragment.isAdded() && fragment.onMenuItemSelected(item);
		if (item.getItemId() == android.R.id.home && InputGestureDiagnostics.isRecording()) {
			InputGestureDiagnostics.event(getWindow().getDecorView(), "gallery_toolbar_back_click",
					"lastTouch=" + lastTouchDownTime + " handled=" + handled + " protected=" + backProtectionActive);
		}
		return handled;
	}

	@Override
	public void onActionModeStarted(ActionMode mode) {
		currentActionMode = mode;
		super.onActionModeStarted(mode);
		getActionContextBarView();
	}

	@Override public void onActionModeFinished(ActionMode mode) {
		if (currentActionMode == mode) currentActionMode = null;
		super.onActionModeFinished(mode);
	}
}

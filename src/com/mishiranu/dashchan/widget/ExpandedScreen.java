package com.mishiranu.dashchan.widget;

import android.animation.Animator;
import android.animation.ValueAnimator;
import android.app.ActionBar;
import android.app.Activity;
import android.content.Context;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import androidx.annotation.NonNull;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.graphics.BaseDrawable;
import com.mishiranu.dashchan.util.AnimationUtils;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.FlagUtils;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;

public class ExpandedScreen implements RecyclerScrollTracker.OnScrollListener {
	private final boolean expandingEnabled;
	private final boolean fullScreenLayoutEnabled;

	private final Activity activity;
	private InsetsLayout.Insets windowInsets = InsetsLayout.Insets.DEFAULT;
	private boolean useGesture29;
	private int imeBottom29;

	private final View rootView;
	private final View toolbarView;
	private final FrameLayout drawerInterlayer;
	private final View drawerContent;
	private final View drawerHeader;

	private boolean drawerOverToolbarEnabled;
	private final LinkedHashMap<View, RecyclerView> contentViews = new LinkedHashMap<>();
	private View scrollOwner;
	private RecyclerView scrollOwnerList;
	private boolean threadScrollOwner, disposed;

	private final List<ForegroundDrawable> foregroundDrawables;
	private final int legacyStatusBarColor, statusBarUnderlayColor, drawerStatusBarColor;
	private Integer standardStatusBarSurface;
	private int statusBarForegroundAlpha = 255, statusGuardColor, legacyStatusBarIcons;
	private float drawerSlideOffset;
	private boolean statusBarIconsOwned;
	private WindowInsetsController statusBarController;
	private final WindowInsetsController.OnControllableInsetsChangedListener statusBarControlListener =
			(controller, types) -> {
				if ((types & android.view.WindowInsets.Type.statusBars()) != 0) refreshSystemBarAppearance();
			};
	private ValueAnimator chromeAnimator;
	private float chromeValue = 1f;
	private boolean chromeTarget = true, modernChromeOwned;
	private float chromeShiftDp = 24f;

	private ValueAnimator foregroundAnimator;
	private boolean foregroundAnimatorShow;

	private enum State {
		SHOW, ACTION_MODE, LOCKED;

		int flag() {
			return 1 << ordinal();
		}
	}

	// The same value is hardcoded in ActionBarImpl.
	private static final int ACTION_BAR_ANIMATION_TIME = 250;

	private final HashSet<String> lockers = new HashSet<>();
	private int stateFlags = State.SHOW.flag();

	private final int lastItemLimit;
	private final int minItemsCount;
	private final Rect listStartBounds = new Rect();

	public interface Layout {
		default boolean isExpandedThread() { return false; }

		default RecyclerView getRecyclerView() {
			return null;
		}

		void setVerticalInsets(int top, int bottom, boolean useGesture29);
	}

	public static class PreThemeInit {
		private final Activity activity;
		private final boolean expandingEnabled;
		private final boolean fullScreenLayoutEnabled;

		public PreThemeInit(Activity activity, boolean enabled) {
			this.activity = activity;
			expandingEnabled = enabled;
			fullScreenLayoutEnabled = true;
		}

		public Init initAfterTheme() {
			ViewUtils.setWindowLayoutFullscreen(activity.getWindow());
			return new Init(activity, expandingEnabled, fullScreenLayoutEnabled);
		}
	}

	public static class Init {
		private final Activity activity;
		private final boolean expandingEnabled;
		private final boolean fullScreenLayoutEnabled;

		private Init(Activity activity, boolean expandingEnabled, boolean fullScreenLayoutEnabled) {
			this.activity = activity;
			this.expandingEnabled = expandingEnabled;
			this.fullScreenLayoutEnabled = fullScreenLayoutEnabled;
		}
	}

	public ExpandedScreen(Init init, View rootView, View toolbarView, FrameLayout drawerInterlayer,
			FrameLayout drawerParent, View drawerContent, View drawerHeader, int drawerBackgroundColor) {
		expandingEnabled = init.expandingEnabled;
		fullScreenLayoutEnabled = init.fullScreenLayoutEnabled;
		activity = init.activity;
		Window window = activity.getWindow();
		ThemeEngine.Theme theme = ThemeEngine.getTheme(activity);
		legacyStatusBarColor = ThemeEngine.getStatusBarColor(theme) | Color.BLACK;
		statusBarUnderlayColor = GraphicsUtils.mixColors(theme.window | Color.BLACK, ViewUtils.STATUS_OVERLAY_TRANSPARENT);
		drawerStatusBarColor = GraphicsUtils.mixColors(drawerBackgroundColor | Color.BLACK, ViewUtils.STATUS_OVERLAY_TRANSPARENT);
		ForegroundDrawable contentForeground;
		ForegroundDrawable statusBarContentForeground;
		ForegroundDrawable statusBarDrawerForeground;
		List<ForegroundDrawable> foregroundDrawables;
		if (fullScreenLayoutEnabled) {
			int statusBarColor = legacyStatusBarColor;
			int navigationBarColor = Color.BLACK;
			ViewUtils.setStatusBarColor(window, Color.TRANSPARENT);
			ViewUtils.setNavigationBarColor(window, Color.TRANSPARENT);
			contentForeground = new LollipopContentForeground(statusBarColor, navigationBarColor);
			statusBarContentForeground = new LollipopStatusBarForeground(statusBarColor);
			statusBarDrawerForeground = new LollipopDrawerForeground(drawerBackgroundColor);
			foregroundDrawables = Arrays.asList(contentForeground,
					statusBarContentForeground, statusBarDrawerForeground);
		} else {
			contentForeground = null;
			statusBarContentForeground = null;
			statusBarDrawerForeground = null;
			foregroundDrawables = Collections.emptyList();
		}

		Resources resources = activity.getResources();
		float density = ResourceUtils.obtainDensity(resources);
		lastItemLimit = (int) (72f * density);
		minItemsCount = ViewUtils.getWindowContentHeightDp(activity) / 48;
		this.rootView = rootView;
		this.toolbarView = toolbarView;
		this.drawerInterlayer = drawerInterlayer;
		if (drawerInterlayer != null) {
			drawerInterlayer.setForeground(statusBarContentForeground);
		}
		this.drawerContent = drawerContent;
		this.drawerHeader = drawerHeader;
		this.foregroundDrawables = foregroundDrawables;
		if (fullScreenLayoutEnabled) {
			FrameLayout content = activity.findViewById(android.R.id.content);
			InsetsLayout insetsLayout = new InsetsLayout(activity);
			content.addView(insetsLayout, FrameLayout.LayoutParams.MATCH_PARENT,
					FrameLayout.LayoutParams.MATCH_PARENT);
			insetsLayout.setOnApplyInsetsListener(applyData -> {
				InsetsLayout.Insets windowInsets = applyData.window;
				if (!this.windowInsets.equals(windowInsets) || useGesture29 != applyData.useGesture29 ||
						imeBottom29 != applyData.imeBottom29) {
					this.windowInsets = windowInsets;
					useGesture29 = applyData.useGesture29;
					imeBottom29 = applyData.imeBottom29;
					updatePaddings();
				}
			});
			insetsLayout.setBackground(contentForeground);
			if (statusBarDrawerForeground != null && drawerParent != null) {
				drawerParent.setForeground(statusBarDrawerForeground);
			}
		}
		updatePaddings();
		refreshSystemBarAppearance();
	}

	/** The shared main window owns inset pixels; other Activities/dialog windows keep their policy. */
	public void refreshSystemBarAppearance() {
		WindowInsetsController controller = activity.getWindow().getInsetsController();
		if (controller != null && statusBarController != controller) {
			if (statusBarController != null) statusBarController.removeOnControllableInsetsChangedListener(statusBarControlListener);
			// Store before registration: Android can call the listener synchronously.
			statusBarController = controller;
			controller.addOnControllableInsetsChangedListener(statusBarControlListener);
		}
		Integer surface = toolbarView != null ? InterfaceAppearance.standardStatusBarSurface(activity) : null;
		if (!java.util.Objects.equals(standardStatusBarSurface, surface)) {
			standardStatusBarSurface = surface;
			for (ForegroundDrawable drawable : foregroundDrawables) {
				drawable.applyStatusBarColor(surface != null ? surface : legacyStatusBarColor);
			}
		}
		updateStatusBarIcons();
	}

	public void dispose() {
		disposed = true;
		ConcurrentUtils.HANDLER.removeCallbacks(showStateRunnable);
		finishMotion(); cancelChromeAnimators();
		for (RecyclerView list : contentViews.values()) if (list != null) recyclerScrollTracker.detach(list);
		contentViews.clear(); scrollOwner = null; scrollOwnerList = null; threadScrollOwner = false;
		if (toolbarView != null) toolbarView.setTranslationY(0f);
		if (statusBarController != null) {
			statusBarController.removeOnControllableInsetsChangedListener(statusBarControlListener);
			statusBarController = null;
		}
	}

	public void setDrawerSlideOffset(float offset) {
		drawerSlideOffset = Math.max(0f, Math.min(1f, offset)); updateStatusBarIcons();
	}

	static int visibleStatusBarColor(int surface, int underlay, int alpha, int guard, boolean drawer, int drawerColor) {
		return drawer ? drawerColor : ColorUtils.compositeColors(guard,
				ColorUtils.compositeColors(ColorUtils.setAlphaComponent(surface, alpha), underlay));
	}
	static boolean prefersDarkStatusBarIcons(int background) {
		return ColorUtils.calculateContrast(Color.BLACK, background) >= ColorUtils.calculateContrast(Color.WHITE, background);
	}
	static int statusBarIconAppearance(int current, boolean darkIcons) {
		int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
		return darkIcons ? current | mask : current & ~mask;
	}
	private void updateStatusBarIcons() {
		WindowInsetsController controller = activity.getWindow().getInsetsController();
		if (controller == null) return;
		int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS;
		int current = controller.getSystemBarsAppearance();
		if (standardStatusBarSurface != null) {
			if (!statusBarIconsOwned) { legacyStatusBarIcons = current & mask; statusBarIconsOwned = true; }
			int background = visibleStatusBarColor(standardStatusBarSurface, statusBarUnderlayColor,
					statusBarForegroundAlpha, statusGuardColor,
					drawerOverToolbarEnabled && drawerSlideOffset >= .5f, drawerStatusBarColor);
			int desired = statusBarIconAppearance(current, prefersDarkStatusBarIcons(background)) & mask;
			if ((current & mask) != desired) controller.setSystemBarsAppearance(desired, mask);
		} else if (statusBarIconsOwned) {
			controller.setSystemBarsAppearance(legacyStatusBarIcons, mask); statusBarIconsOwned = false;
		}
	}
	private void applyForegroundAlpha(int alpha) {
		statusBarForegroundAlpha = alpha;
		for (ForegroundDrawable drawable : foregroundDrawables) drawable.applyAlpha(alpha);
		updateStatusBarIcons();
	}

	private static class ForegroundDrawable extends BaseDrawable {
		public void applyAlpha(int alpha) {}
		public void applyStatusGuardColor(int color) {}
		public void applyStatusBarColor(int color) {}
	}

	private static class AlphaForegroundDrawable extends ForegroundDrawable {
		protected int alpha = 0xff;

		@Override
		public void applyAlpha(int alpha) {
			this.alpha = alpha;
			invalidateSelf();
		}
	}

	private class LollipopContentForeground extends AlphaForegroundDrawable {
		private final Paint paint = new Paint();
		private int statusBarColor;
		private final int navigationBarColor;

		public LollipopContentForeground(int statusBarColor, int navigationBarColor) {
			this.statusBarColor = statusBarColor;
			this.navigationBarColor = navigationBarColor;
		}
		@Override public void applyStatusBarColor(int color) { statusBarColor = color; invalidateSelf(); }

		@Override
		public void draw(@NonNull Canvas canvas) {
			int width = getBounds().width();
			int height = getBounds().height();
			Paint paint = this.paint;
			if (toolbarView == null) {
				int statusBarHeight = windowInsets.top;
				if (statusBarHeight > 0) {
					paint.setColor(ViewUtils.STATUS_OVERLAY_TRANSPARENT);
					canvas.drawRect(0f, 0f, width, statusBarHeight, paint);
					if (alpha > 0) {
						paint.setColor(statusBarColor);
						paint.setAlpha(alpha);
						canvas.drawRect(0f, 0f, width, statusBarHeight, paint);
					}
				}
			}
			int navigationBarLeft = windowInsets.left;
			int navigationBarRight = windowInsets.right;
			int navigationBarBottom = windowInsets.bottom;
			if (navigationBarLeft > 0) {
				paint.setColor(navigationBarColor);
				canvas.drawRect(0, 0, navigationBarLeft, height, paint);
			}
			if (navigationBarRight > 0) {
				paint.setColor(navigationBarColor);
				canvas.drawRect(width - navigationBarRight, 0, width, height, paint);
			}
			if (navigationBarBottom > 0 && !useGesture29) {
				paint.setColor(ViewUtils.STATUS_OVERLAY_TRANSPARENT);
				canvas.drawRect(0f, height - navigationBarBottom, width, height, paint);
				if (alpha > 0) {
					paint.setColor(navigationBarColor);
					paint.setAlpha(alpha);
					canvas.drawRect(0f, height - navigationBarBottom, width, height, paint);
				}
			}
		}
	}

	private class LollipopStatusBarForeground extends AlphaForegroundDrawable {
		private final Paint paint = new Paint();
		private int statusBarColor;

		private int statusGuardColor = 0;

		public LollipopStatusBarForeground(int statusBarColor) {
			this.statusBarColor = statusBarColor;
		}
		@Override public void applyStatusBarColor(int color) { statusBarColor = color; invalidateSelf(); }

		@Override
		public void applyStatusGuardColor(int color) {
			statusGuardColor = color;
			invalidateSelf();
		}

		@Override
		public void draw(@NonNull Canvas canvas) {
			int width = getBounds().width();
			Paint paint = this.paint;
			int statusBarHeight = windowInsets.top;
			if (statusBarHeight > 0) {
				paint.setColor(ViewUtils.STATUS_OVERLAY_TRANSPARENT);
				canvas.drawRect(0f, 0f, width, statusBarHeight, paint);
				if (alpha > 0) {
					paint.setColor(statusBarColor);
					paint.setAlpha(alpha);
					canvas.drawRect(0f, 0f, width, statusBarHeight, paint);
				}
				if (Color.alpha(statusBarColor) > 0) {
					paint.setColor(statusGuardColor);
					canvas.drawRect(0f, 0f, width, statusBarHeight, paint);
				}
			}
		}
	}

	private class LollipopDrawerForeground extends ForegroundDrawable {
		private final Paint paint = new Paint();
		private final int statusBarColor;

		public LollipopDrawerForeground(int drawerBackgroundColor) {
			// Own these pixels; transparent system bars may otherwise reveal the toolbar below the drawer.
			statusBarColor = GraphicsUtils.mixColors(0xff000000 | drawerBackgroundColor,
					ViewUtils.STATUS_OVERLAY_TRANSPARENT);
		}

		@Override
		public void draw(@NonNull Canvas canvas) {
			if (drawerOverToolbarEnabled && toolbarView != null) {
				int width = getBounds().width();
				int statusBarHeight = windowInsets.top;
				if (statusBarHeight > 0) {
					paint.setColor(statusBarColor);
					canvas.drawRect(0f, 0f, width, statusBarHeight, paint);
				}
			}
		}
	}

	private class ForegroundAnimatorListener implements ValueAnimator.AnimatorListener,
			ValueAnimator.AnimatorUpdateListener {
		private final boolean show;
		private boolean cancelled;

		public ForegroundAnimatorListener(boolean show) {
			this.show = show;
		}

		@Override
		public void onAnimationUpdate(ValueAnimator animation) {
			float value = (float) animation.getAnimatedValue();
			int alpha = (int) (0xff * value);
			applyForegroundAlpha(alpha);
			if (toolbarView != null) {
				toolbarView.setAlpha(value);
			}
		}

		@Override
		public void onAnimationStart(Animator animation) {}

		@Override
		public void onAnimationEnd(Animator animation) {
			if (foregroundAnimator != animation) return;
			if (!cancelled && toolbarView != null && !show) activity.getActionBar().hide();
			foregroundAnimator = null;
		}

		@Override
		public void onAnimationCancel(Animator animation) { cancelled = true; }

		@Override
		public void onAnimationRepeat(Animator animation) {}
	}

	private void setState(State state, boolean value) {
		if (expandingEnabled) {
			stateFlags = FlagUtils.set(stateFlags, state.flag(), value);
		}
	}

	private boolean checkState(State state) {
		return FlagUtils.get(stateFlags, state.flag());
	}

	private void applyModernChrome(float value) {
		chromeValue = value;
		applyForegroundAlpha(Math.round(255f * value));
		toolbarView.setAlpha(value);
		toolbarView.setTranslationY(-chromeShiftDp * ResourceUtils.obtainDensity(toolbarView) * (1f - value));
	}

	private void cancelChromeAnimators() {
		if (foregroundAnimator != null) { ValueAnimator old = foregroundAnimator; foregroundAnimator = null; old.cancel(); }
		if (chromeAnimator != null) { ValueAnimator old = chromeAnimator; chromeAnimator = null; old.cancel(); }
	}

	private void showModernChrome(boolean show) {
		cancelChromeAnimators();
		if (!modernChromeOwned) chromeValue = activity.getActionBar().isShowing() ? toolbarView.getAlpha() : 0f;
		modernChromeOwned = true; chromeTarget = show;
		chromeShiftDp = threadScrollOwner ? 12f : 24f;
		ToolbarSearchMotion.finish(activity.findViewById(com.mishiranu.dashchan.R.id.toolbar));
		if (show) activity.getActionBar().show();
		applyModernChrome(chromeValue);
		if (com.mishiranu.dashchan.util.InterfaceMotion.duration(1) == 0 || Math.abs(chromeValue - (show ? 1f : 0f)) < .001f) {
			finishMotion(); return;
		}
		ValueAnimator next = ValueAnimator.ofFloat(chromeValue, show ? 1f : 0f); chromeAnimator = next;
		int duration = threadScrollOwner ? Math.round((show ? 180 : 160) * Math.abs(chromeValue - (show ? 1f : 0f)))
				: show ? 240 : 180;
		next.setDuration(com.mishiranu.dashchan.util.InterfaceMotion.duration(duration));
		next.setInterpolator(com.mishiranu.dashchan.util.InterfaceMotion.STANDARD);
		next.addUpdateListener(value -> {
			if (chromeAnimator != value) return;
			if (!com.mishiranu.dashchan.util.InterfaceMotion.isEnabled()) { finishMotion(); return; }
			applyModernChrome((float) value.getAnimatedValue());
		});
		next.addListener(new android.animation.AnimatorListenerAdapter() {
			@Override public void onAnimationEnd(Animator animation) { if (chromeAnimator == animation) finishMotion(); }
		});
		next.start();
	}

	/** Settle the latest requested state; cancellation never invokes an old hide action. */
	public void finishMotion() {
		if (chromeAnimator != null) { ValueAnimator old = chromeAnimator; chromeAnimator = null; old.cancel(); }
		if (modernChromeOwned && toolbarView != null) {
			applyModernChrome(chromeTarget ? 1f : 0f);
			toolbarView.setTranslationY(0f);
			if (!chromeTarget) activity.getActionBar().hide();
		}
	}

	public void updateMotionPolicy() {
		recyclerScrollTracker.reset(scrollOwnerList);
		finishMotion();
		if (!com.mishiranu.dashchan.util.InterfaceMotion.isEnabled()) modernChromeOwned = false;
		refreshSystemBarAppearance();
	}

	private void applyShowActionBar(boolean show) {
		ActionBar actionBar = activity.getActionBar();
		if (threadScrollOwner && !ValueAnimator.areAnimatorsEnabled()) {
			cancelChromeAnimators(); chromeTarget = show; chromeValue = show ? 1f : 0f; modernChromeOwned = false;
			if (toolbarView != null) { toolbarView.setAlpha(chromeValue); toolbarView.setTranslationY(0f); }
			applyForegroundAlpha(show ? 255 : 0);
			if (show) actionBar.show(); else actionBar.hide();
			return;
		}
		if (fullScreenLayoutEnabled && toolbarView != null && com.mishiranu.dashchan.util.InterfaceMotion.isEnabled()) {
			if (chromeTarget != show || !modernChromeOwned) showModernChrome(show);
			return;
		}
		if (fullScreenLayoutEnabled) {
			boolean showing = isActionBarShowing();
			ValueAnimator foregroundAnimator = ExpandedScreen.this.foregroundAnimator;
			float start = foregroundAnimator != null ? (float) foregroundAnimator.getAnimatedValue() : showing ? 1f : 0f;
			if (foregroundAnimator != null) {
				foregroundAnimator.cancel();
			}
			if (showing != show) {
				if (toolbarView != null) {
					actionBar.show();
				}
				foregroundAnimator = ValueAnimator.ofFloat(start, show ? 1f : 0f);
				ForegroundAnimatorListener listener = new ForegroundAnimatorListener(show);
				foregroundAnimator.setInterpolator(AnimationUtils.ACCELERATE_DECELERATE_INTERPOLATOR);
				foregroundAnimator.setDuration(ACTION_BAR_ANIMATION_TIME);
				foregroundAnimator.addListener(listener);
				foregroundAnimator.addUpdateListener(listener);
				ExpandedScreen.this.foregroundAnimator = foregroundAnimator;
				foregroundAnimatorShow = show;
				foregroundAnimator.start();
			}
		}
		if (toolbarView == null) {
			if (show) {
				actionBar.show();
			} else {
				actionBar.hide();
			}
		}
	}

	private boolean isActionBarShowing() {
		if (chromeAnimator != null) return chromeTarget;
		// Native ActionMode can show its container while our regular toolbar is still at
		// the hidden endpoint. A forced show must restore that endpoint, not become a no-op.
		if (modernChromeOwned && !chromeTarget) return false;
		if (!activity.getActionBar().isShowing()) {
			return false;
		}
		if (toolbarView != null && foregroundAnimator != null) {
			return foregroundAnimatorShow;
		}
		return !expandingEnabled || toolbarView == null || toolbarView.getAlpha() > 0f;
	}

	private boolean enqueuedShowState = true;
	private long lastShowStateChanged;

	private final Runnable showStateRunnable = () -> {
		if (disposed) return;
		if (enqueuedShowState != isActionBarShowing()) {
			boolean show = enqueuedShowState;
			if (com.mishiranu.dashchan.media.VideoDiagnostics.isExtendedRecording()) {
				com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("expanded_toolbar transition show=" + show
						+ " thread=" + threadScrollOwner + " since_previous_ms="
						+ (lastShowStateChanged != 0 ? SystemClock.elapsedRealtime() - lastShowStateChanged : -1));
			}
			setState(State.SHOW, show);
			applyShowActionBar(show);
			lastShowStateChanged = SystemClock.elapsedRealtime();
			updatePaddings();
		}
	};

	public void addLocker(String name) {
		lockers.add(name);
		if (!checkState(State.LOCKED)) {
			setLocked(true);
		}
	}

	public void removeLocker(String name) {
		lockers.remove(name);
		if (lockers.size() == 0 && checkState(State.LOCKED)) {
			setLocked(false);
		}
	}

	private void setLocked(boolean locked) {
		recyclerScrollTracker.reset(scrollOwnerList);
		setState(State.LOCKED, locked);
		if (locked) {
			setShowActionBar(true, false);
		}
	}

	private void setShowActionBar(boolean show, boolean delayed) {
		if (!show) {
			show = checkState(State.LOCKED) || checkState(State.ACTION_MODE) &&
					!activity.getWindow().hasFeature(Window.FEATURE_ACTION_MODE_OVERLAY);
		}
		if (threadScrollOwner || expandingEnabled && (show || !delayed)) {
			// A confirmed reverse scroll or a locker must preempt even an already queued show.
			// Keep the legacy delay only for hiding; the thread tracker owns its own threshold.
			ConcurrentUtils.HANDLER.removeCallbacks(showStateRunnable);
			enqueuedShowState = show;
			showStateRunnable.run();
			return;
		}
		if (enqueuedShowState != show) {
			enqueuedShowState = show;
			ConcurrentUtils.HANDLER.removeCallbacks(showStateRunnable);
			long t = SystemClock.elapsedRealtime() - lastShowStateChanged;
			if (show != isActionBarShowing()) {
				if (!delayed) {
					showStateRunnable.run();
				} else if (t >= ACTION_BAR_ANIMATION_TIME + 200) {
					ConcurrentUtils.HANDLER.post(showStateRunnable);
				} else {
					ConcurrentUtils.HANDLER.postDelayed(showStateRunnable, t);
				}
			}
		}
	}

	private final RecyclerScrollTracker recyclerScrollTracker = new RecyclerScrollTracker(this);

	public void addContentView(View view) {
		if (disposed) return;
		RecyclerView recyclerView = null;
		if (view instanceof Layout) {
			recyclerView = ((Layout) view).getRecyclerView();
		}
		RecyclerView previous = contentViews.put(view, recyclerView);
		if (previous != null) recyclerScrollTracker.detach(previous);
		selectScrollOwner(view);
		if (recyclerView != null && expandingEnabled) {
			recyclerScrollTracker.attach(recyclerView, threadScrollOwner);
		}
		updatePaddings();
		setShowActionBar(true, true);
	}

	public void removeContentView(View view) {
		RecyclerView recyclerView = contentViews.remove(view);
		if (recyclerView != null && expandingEnabled) {
			recyclerScrollTracker.detach(recyclerView);
		}
		if (scrollOwner == view) {
			View next = null;
			for (View candidate : contentViews.keySet()) next = candidate;
			selectScrollOwner(next);
		}
	}

	private void selectScrollOwner(View view) {
		if (scrollOwner == view && scrollOwnerList == contentViews.get(view)) return;
		ConcurrentUtils.HANDLER.removeCallbacks(showStateRunnable);
		recyclerScrollTracker.reset(scrollOwnerList);
		boolean wasThread = threadScrollOwner;
		scrollOwner = view; scrollOwnerList = contentViews.get(view);
		threadScrollOwner = expandingEnabled && view instanceof Layout && ((Layout) view).isExpandedThread();
		recyclerScrollTracker.reset(scrollOwnerList);
		if (wasThread || threadScrollOwner) {
			// A former page cannot finish hiding the next page's toolbar. Restore the shared view
			// once at the ownership boundary, never by changing list padding or per-frame geometry.
			cancelChromeAnimators(); modernChromeOwned = false; chromeTarget = true; chromeValue = 1f;
			if (toolbarView != null) { toolbarView.setAlpha(1f); toolbarView.setTranslationY(0f); }
			applyForegroundAlpha(255); activity.getActionBar().show(); setState(State.SHOW, true);
		}
		enqueuedShowState = isActionBarShowing();
		if (expandingEnabled && view != null && !threadScrollOwner && !wasThread) {
			// A new legacy list must not inherit an unfinished hide from the previous owner.
			setShowActionBar(true, false);
		}
	}

	public void setDrawerOverToolbarEnabled(boolean drawerOverToolbarEnabled) {
		this.drawerOverToolbarEnabled = drawerOverToolbarEnabled;
		updateStatusBarIcons();
		updatePaddings();
	}

	private static int obtainActionBarHeight(Context context) {
		TypedArray typedArray = context.obtainStyledAttributes(R.styleable.ExpandedScreenAppearance);
		int actionHeight = typedArray.getDimensionPixelSize(R.styleable.ExpandedScreenAppearance_android_actionBarSize, 0);
		typedArray.recycle();
		return actionHeight;
	}

	public void updatePaddings() {
		if (expandingEnabled || fullScreenLayoutEnabled) {
			int actionBarHeight = obtainActionBarHeight(activity);
			int statusBarHeight = windowInsets.top;
			int leftNavigationBarHeight = windowInsets.left;
			int rightNavigationBarHeight = windowInsets.right;
			int bottomNavigationBarHeight = windowInsets.bottom;
			boolean useGesture29 = this.useGesture29;
			int bottomImeHeight = imeBottom29;
			if (rootView != null) {
				// Resizing the predictive host discards a valid full-window destination and
				// cancels a committing Back when the IME hides. In the main drawer layout,
				// apply the same inset to its content children, preserving the outer surface.
				boolean stableViewport = rootView instanceof CustomDrawerLayout
						&& ((CustomDrawerLayout) rootView).setImeViewportInset(bottomImeHeight);
				ViewUtils.setNewMargin(rootView, leftNavigationBarHeight, 0,
						rightNavigationBarHeight, stableViewport ? 0 : bottomImeHeight);
			}
			if (drawerInterlayer != null) {
				ViewUtils.setNewPadding(drawerInterlayer, null, statusBarHeight, null, bottomNavigationBarHeight);
			}
			for (View view : contentViews.keySet()) {
				if (view instanceof Layout) {
					((Layout) view).setVerticalInsets(statusBarHeight + actionBarHeight,
							bottomNavigationBarHeight, useGesture29);
				} else {
					ViewUtils.setNewMargin(view, null, statusBarHeight + actionBarHeight,
							null, bottomNavigationBarHeight);
				}
			}
			if (drawerContent != null) {
				int paddingTop = drawerOverToolbarEnabled && toolbarView != null
						? statusBarHeight : statusBarHeight + actionBarHeight;
				if (drawerHeader != null) {
					ViewUtils.setNewPadding(drawerHeader, null, paddingTop, null, null);
					ViewUtils.setNewPadding(drawerContent, null, 0, null, bottomNavigationBarHeight);
				} else {
					ViewUtils.setNewPadding(drawerContent, null, paddingTop, null, bottomNavigationBarHeight);
				}
			}
			for (ForegroundDrawable foregroundDrawable : foregroundDrawables) {
				foregroundDrawable.invalidateSelf();
			}
		}
	}

	@Override
	public void onScroll(ViewGroup view, boolean scrollingDown, int totalItemCount, boolean first, boolean last) {
		if (disposed || view != scrollOwnerList) return;
		if (ensureToolbarAtListStart(scrollOwnerList)) return;
		boolean show = true;
		if (scrollingDown) {
			int childCount = view.getChildCount();
			if (childCount > 0 && totalItemCount > minItemsCount) {
				if (!first || view.getChildAt(0).getTop() <= 0) {
					// List is scrolled above the top edge of the screen
					if (last) {
						View lastView = view.getChildAt(childCount - 1);
						if (view.getHeight() - view.getPaddingBottom() - lastView.getBottom() + lastItemLimit < 0) {
							show = false;
						}
					} else {
						show = false;
					}
				}
			}
		}
		setShowActionBar(show, true);
	}

	/** The first card has reached its actual padded top. Settle chrome, not list geometry. */
	private boolean ensureToolbarAtListStart(RecyclerView view) {
		if (!expandingEnabled || threadScrollOwner || view == null
				|| !RecyclerScrollTracker.isThreadAtStart(view, listStartBounds)) return false;
		recyclerScrollTracker.reset(view);
		setShowActionBar(true, false);
		boolean settling = chromeAnimator != null && chromeTarget || foregroundAnimator != null && foregroundAnimatorShow;
		if (settling && com.mishiranu.dashchan.media.VideoDiagnostics.isExtendedRecording())
			com.mishiranu.dashchan.media.VideoDiagnostics.recordUi("expanded_toolbar settled_at_list_start");
		if (chromeAnimator != null && chromeTarget) finishMotion();
		if (foregroundAnimator != null && foregroundAnimatorShow) foregroundAnimator.end();
		return true;
	}

	@Override public void onListScrollIdle(RecyclerView view) {
		if (!disposed && view == scrollOwnerList) ensureToolbarAtListStart(view);
	}

	@Override
	public void onThreadScroll(RecyclerView view, ExpandedThreadScrollState.Decision decision) {
		if (disposed || !threadScrollOwner || view != scrollOwnerList || !view.isShown() || !view.hasWindowFocus()
				|| checkState(State.LOCKED) || checkState(State.ACTION_MODE)
				&& !activity.getWindow().hasFeature(Window.FEATURE_ACTION_MODE_OVERLAY)) {
			recyclerScrollTracker.reset(view);
			return;
		}
		if (decision != ExpandedThreadScrollState.Decision.KEEP) {
			setShowActionBar(decision == ExpandedThreadScrollState.Decision.SHOW, false);
		}
	}

	private boolean actionModeViewInitialized = false;

	public void setActionModeState(boolean actionMode) {
		recyclerScrollTracker.reset(scrollOwnerList);
		if (actionMode && !actionModeViewInitialized) {
			if (drawerInterlayer != null) {
				// ActionModeBar view has lazy initialization
				int actionModeBarId = activity.getResources().getIdentifier("action_mode_bar", "id", "android");
				View actionModeView = actionModeBarId != 0 ? activity.findViewById(actionModeBarId) : null;
				if (drawerInterlayer != null && actionModeView != null) {
					actionModeViewInitialized = true;
					ViewUtils.removeFromParent(actionModeView);
					float maxZ = 0;
					int childCount = drawerInterlayer.getChildCount();
					for (int i = 0; i < childCount; i++) {
						View child = drawerInterlayer.getChildAt(i);
						maxZ = Math.max(maxZ, child.getElevation() + child.getTranslationZ());
					}
					// Use simple ViewGroup without MarginLayoutParams to avoid StatusGuardView in DecorView
					ActionModeBoxView box = new ActionModeBoxView(actionModeView, maxZ);
					drawerInterlayer.addView(box, FrameLayout.LayoutParams.MATCH_PARENT,
							FrameLayout.LayoutParams.WRAP_CONTENT);
				}
			}
			if (fullScreenLayoutEnabled) {
				updatePaddings();
			}
		}
		setState(State.ACTION_MODE, actionMode);
		if (threadScrollOwner && actionMode && !activity.getWindow().hasFeature(Window.FEATURE_ACTION_MODE_OVERLAY)) {
			setShowActionBar(true, false);
		}
		if (!actionMode && checkState(State.LOCKED) && !isActionBarShowing()) {
			// Restore action bar
			enqueuedShowState = false;
			setShowActionBar(true, true);
		}
	}

	private class ActionModeBoxView extends ViewGroup implements ViewTreeObserver.OnPreDrawListener {
		private final int backgroundColor;

		public ActionModeBoxView(View actionModeView, float maxZ) {
			super(actionModeView.getContext());
			setTranslationZ(maxZ);
			addView(actionModeView, LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
			actionModeView.getViewTreeObserver().addOnPreDrawListener(this);
			backgroundColor = ResourceUtils.getColor(getContext(), android.R.attr.colorBackground);
		}

		@Override
		protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
			View child = getChildAt(0);
			child.measure(widthMeasureSpec, heightMeasureSpec);
			setMeasuredDimension(child.getMeasuredWidth(), child.getMeasuredHeight());
		}

		@Override
		protected void onLayout(boolean changed, int l, int t, int r, int b) {
			View child = getChildAt(0);
			child.layout(0, 0, r - l, b - t);
		}

		private float lastAlpha = -1f;

		@Override
		public boolean onPreDraw() {
			View child = getChildAt(0);
			float value = child.getAlpha();
			if (child.getVisibility() != View.VISIBLE) {
				value = 0f;
			}
			if (lastAlpha != value) {
				lastAlpha = value;
				int alpha = (int) (0xff * value);
				int color = GraphicsUtils.mixColors(0xff000000 | backgroundColor,
						ViewUtils.STATUS_OVERLAY_TRANSPARENT);
				int alphaColor = (alpha << 24) | (0x00ffffff & color);
				for (ForegroundDrawable foregroundDrawable : foregroundDrawables) {
					foregroundDrawable.applyStatusGuardColor(alphaColor);
				}
				statusGuardColor = alphaColor; updateStatusBarIcons();
			}
			return true;
		}
	}
}

package com.mishiranu.dashchan.widget;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.os.Build;
import android.util.Pair;
import android.view.ActionMode;
import android.view.ContextThemeWrapper;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.core.view.ViewCompat;
import androidx.customview.widget.ViewDragHelper;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.util.ViewUtils;
import java.lang.ref.WeakReference;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.List;
import java.util.ListIterator;
import java.util.Locale;

public class DialogStack<T extends DialogStack.ViewFactory<T>> implements Iterable<Pair<T, View>> {
	private static final int VISIBLE_COUNT = 10;

	private final Context context;
	private final View contentView;
	private final DragLayout rootView;
	private final DialogStackMotion motion;
	private boolean restoring;
	private boolean clearing;
	private final int dialogAnimations;
	private final float dialogDimAmount;
	private final int dialogBackgroundResId;
	private final float dialogElevation;

	private WeakReference<ActionMode> currentActionMode;

	public DialogStack(Context context) {
		this.context = context;
		Context styledContext = new ContextThemeWrapper(context, ResourceUtils.getResourceId(context,
				android.R.attr.dialogTheme, 0));
		ThemeEngine.addWeakOnOverlayFocusListener(context, overlayFocusListener);
		InsetsLayout contentView = new InsetsLayout(context);
		this.contentView = contentView;
		rootView = new ContentView(context, DragLayout.Side.TOP, new DragLayout.Callback() {
			private DialogView getLastVisibleDialog() {
				return visibleViews.isEmpty() ? null : visibleViews.getLast().second;
			}

			@Override
			public boolean isScrolled() {
				DialogView dialogView = getLastVisibleDialog();
				return dialogView != null && dialogView.isScrolledToTop();
			}

			@Override
			public boolean onProposeShift(int shift, float acceleration) {
				DialogView dialogView = getLastVisibleDialog();
				return dialogView != null && dialogView.handleShift(shift, acceleration);
			}

			@Override
			public void onFinished() {
				clear();
			}
		});
		contentView.addView(rootView, InsetsLayout.LayoutParams.MATCH_PARENT, InsetsLayout.LayoutParams.MATCH_PARENT);
		contentView.setOnApplyInsetsTarget(rootView);
		rootView.setClipToPadding(false);
		rootView.setClipChildren(false);
		rootView.setOnClickListener(v -> {
			if (!visibleViews.isEmpty()) {
				popInternal();
			}
		});
		TypedArray typedArray = styledContext.obtainStyledAttributes(R.styleable.DialogStackAppearance);
		try {
			dialogAnimations = typedArray.getResourceId(
					R.styleable.DialogStackAppearance_android_windowAnimationStyle, 0);
			dialogDimAmount = typedArray.getFloat(R.styleable.DialogStackAppearance_android_backgroundDimAmount, 0.6f);
			dialogBackgroundResId = typedArray.getResourceId(R.styleable.DialogStackAppearance_android_windowBackground, 0);
			dialogElevation = typedArray.getDimension(R.styleable.DialogStackAppearance_android_windowElevation, 0f);
		} finally {
			typedArray.recycle();
		}

		motion = new DialogStackMotion(contentView, rootView);

		// Apply elevation to visible children only so their shadows didn't overlap each other too much.
		rootView.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
			int maxHeight = 0;
			ListIterator<Pair<T, DialogView>> iterator = visibleViews.listIterator(visibleViews.size());
			while (iterator.hasPrevious()) {
				Pair<T, DialogView> pair = iterator.previous();
				int height = pair.second.getHeight();
				boolean taller = height > maxHeight;
				if (taller) {
					maxHeight = height;
				}
				pair.second.setElevated(taller);
			}
		});
	}

	private final KeyBackHandler keyBackHandler = new RegularKeyBackHandler();

	private interface KeyBackHandler {
		boolean onBackKey(KeyEvent event, boolean allowPop);
	}

	private class RegularKeyBackHandler implements KeyBackHandler {
		@Override
		public boolean onBackKey(KeyEvent event, boolean allowPop) {
			if (providerCommitting() || predictiveMotion.isCommitting()) return true;
			if (event.getAction() == KeyEvent.ACTION_UP) {
				if (BackKeyPolicy.isConfirmedRelease(event) && allowPop) {
					handleBackInvocation();
				}
				return true;
			} else if (event.getAction() == KeyEvent.ACTION_DOWN) {
				if (event.isLongPress()) {
					clear();
				}
				return true;
			}
			return false;
		}
	}
	private final LinkedList<T> hiddenViews = new LinkedList<>();
	private final LinkedList<Pair<T, DialogView>> visibleViews = new LinkedList<>();
	private Dialog dialog;
	private Object predictiveBackCallback;
	private boolean backInvocationHandled;
	private final Runnable releaseBackInvocation = () -> backInvocationHandled = false;
	private final PredictiveBackMotion predictiveMotion = new PredictiveBackMotion();
	private HistoryBackPreview providerBack;
	private boolean providerBusy() { return providerBack != null && providerBack.isBusy(); }
	private boolean providerCommitting() { return providerBack != null && providerBack.isCommitting(); }
	private void finishProviderBack() {
		HistoryBackPreview previous = providerBack; providerBack = null; if (previous != null) previous.close();
	}
	private T predictiveSource;
	private boolean predictiveStarted, predictivePop, predictiveAborted;
	private int predictiveLocalAction;

	@SuppressWarnings("FieldCanBeLocal")
	private final ThemeEngine.OnOverlayFocusListener overlayFocusListener = stack -> {
		View decorView = dialog != null ? dialog.getWindow().getDecorView() : null;
		boolean background = false;
		if (decorView != null) {
			boolean foundSelf = false;
			boolean isDimmedByOtherWindow = false;
			for (ThemeEngine.OnOverlayFocusListener.MutableItem mutableItem : stack) {
				if (!foundSelf) {
					if (mutableItem.decorView == decorView) {
						foundSelf = true;
					}
				} else {
					if (mutableItem.indirect) {
						// Ignore next windows with dim behind, e.g. gallery -> gallery dialog
						break;
					} else {
						isDimmedByOtherWindow = true;
					}
				}
			}
			background = isDimmedByOtherWindow;
		}
		switchBackground(background);
	};

	public void push(T viewFactory) {
		finishProviderBack(); predictiveMotion.finish();
		motion.finish();
		DialogView previous = visibleViews.isEmpty() ? null : visibleViews.getLast().second;
		DialogStackMotion.Snapshot snapshot = restoring ? null : motion.capture(previous);
		boolean firstWindow = dialog == null;
		if (dialog == null) {
			Dialog dialog = new com.mishiranu.dashchan.content.security.SecureDialog(context, ResourceUtils.getResourceId(context, R.attr.overlayTheme, 0)) {
				@Override
				protected void onStart() {
					super.onStart();
					predictiveAborted = false;
					registerPredictiveBackCallback(this);
					Preferences.PREFERENCES.register(motionPreferencesListener);
					com.mishiranu.dashchan.util.SystemNavigationMode.addListener(navigationModeChanged);
				}

				@Override
				protected void onStop() {
					finishProviderBack(); predictiveMotion.finish();
					contentView.removeCallbacks(releaseBackInvocation);
					backInvocationHandled = false;
					predictiveStarted = false; predictiveSource = null;
					unregisterPredictiveBackCallback(this);
					Preferences.PREFERENCES.unregister(motionPreferencesListener);
					com.mishiranu.dashchan.util.SystemNavigationMode.removeListener(navigationModeChanged);
					for (Pair<T, DialogView> pair : visibleViews) pair.first.clearBackPreviews();
					motion.closed(getWindow());
					super.onStop();
				}

				@Override
				public void onActionModeStarted(ActionMode mode) {
					currentActionMode = new WeakReference<>(mode);
					super.onActionModeStarted(mode);
				}

				@Override
				public void onActionModeFinished(ActionMode mode) {
					if (currentActionMode != null) {
						if (currentActionMode.get() == mode) {
							currentActionMode = null;
						}
					}
					super.onActionModeFinished(mode);
				}

				@Override
				public void onWindowFocusChanged(boolean hasFocus) {
					if (hasFocus) predictiveAborted = false;
					if (!hasFocus) {
						for (Pair<T, DialogView> pair : visibleViews) pair.first.clearBackPreviews();
						predictiveAborted |= predictiveStarted;
						predictiveStarted = false; predictiveSource = null;
						finishProviderBack(); predictiveMotion.finish();
					}
					super.onWindowFocusChanged(hasFocus);
				}

				@Override
				public boolean dispatchTouchEvent(android.view.MotionEvent event) {
					// Do not leave a child's long press or swipe pending when Back owns the gesture.
					if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
						return super.dispatchTouchEvent(event);
					}
					return providerBusy() || predictiveMotion.isBusy() || super.dispatchTouchEvent(event);
				}

				@Override
				public boolean dispatchKeyEvent(@NonNull KeyEvent event) {
					if (getWindow().superDispatchKeyEvent(event)) {
						return true;
					}
					if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
						return keyBackHandler.onBackKey(event, !visibleViews.isEmpty());
					}
					return false;
				}
			};
			dialog.setContentView(contentView);
			dialog.setCancelable(false);
			rootView.resetDrag();
			Window window = dialog.getWindow();
			WindowManager.LayoutParams layoutParams = window.getAttributes();
			layoutParams.windowAnimations = dialogAnimations;
			layoutParams.flags |= WindowManager.LayoutParams.FLAG_DIM_BEHIND;
			layoutParams.dimAmount = dialogDimAmount;
			// For hierarchy view (layout inspector)
			layoutParams.setTitle(context.getPackageName() + "/" + getClass().getName());
			ViewUtils.setStatusBarColor(window, 0x00000000);
			ViewUtils.setNavigationBarColor(window, 0x00000000);
			ViewUtils.setWindowLayoutFullscreen(window);
			motion.configure(window, dialogDimAmount, dialogAnimations);
			dialog.show();
			this.dialog = dialog;
		}
		if (currentActionMode != null) {
			ActionMode mode = currentActionMode.get();
			currentActionMode = null;
			if (mode != null) {
				mode.finish();
			}
		}
		if (!visibleViews.isEmpty()) {
			visibleViews.getLast().second.setActive(false);
			if (visibleViews.size() == VISIBLE_COUNT) {
				Pair<T, DialogView> first = visibleViews.removeFirst();
				first.first.destroyView(first.second.getContent(), false);
				hiddenViews.add(first.first);
				rootView.removeView(first.second.getContainer());
			}
		}
		DialogView dialogView = addDialogView(viewFactory, rootView.getChildCount());
		if (!motion.enter(snapshot, previous, dialogView, firstWindow, restoring)) {
			dialogView.setAlpha(0f);
			dialogView.animate().alpha(1f).setDuration(100).start();
		}
		visibleViews.add(new Pair<>(viewFactory, dialogView));
		switchBackground(false);
	}

	public void addAll(List<T> viewFactories) {
		motion.finish();
		restoring = true;
		try {
			if (!viewFactories.isEmpty()) {
				int hiddenTo = viewFactories.size() - VISIBLE_COUNT;
				if (hiddenTo > 0) {
					for (Pair<T, DialogView> pair : visibleViews) {
						pair.first.destroyView(pair.second.getContent(), false);
						hiddenViews.add(pair.first);
						rootView.removeView(pair.second.getContainer());
					}
					hiddenViews.addAll(viewFactories.subList(0, hiddenTo));
				}
				for (T viewFactory : viewFactories.subList(Math.max(0, hiddenTo), viewFactories.size())) {
					push(viewFactory);
				}
			}
		} finally { restoring = false; }
	}

	public T pop() {
		return popInternal();
	}

	public boolean canInteractWith(View content) {
		return !visibleViews.isEmpty() && visibleViews.getLast().second.getContent() == content
				&& !predictiveStarted && !predictiveMotion.isBusy() && !providerBusy();
	}

	public void clear() {
		motion.finish();
		clearing = true;
		try {
			while (!visibleViews.isEmpty()) popInternal();
		} finally { clearing = false; }
	}

	private void switchBackground(boolean background) {
		for (Pair<T, DialogView> pair : visibleViews) {
			pair.second.setBackground(background);
		}
	}

	private int localBackAction() {
		if (PredictiveBackMotion.isImeVisible(contentView)) return 1;
		if (currentActionMode != null && currentActionMode.get() != null) return 2;
		return !visibleViews.isEmpty() && visibleViews.getLast().first.canHandleBack() ? 3 : 0;
	}
	private long predictiveLocalRevision;
	private WeakReference<Object> predictiveLocalOwner;
	private Object localBackOwner() {
		return localBackAction() == 1 ? contentView.findFocus() : currentActionMode != null ? currentActionMode.get() : null;
	}

	private void startPredictiveBack(boolean fromLeft) {
		if (providerCommitting() || predictiveMotion.isCommitting()) return;
		finishProviderBack(); predictiveMotion.finish(); motion.finish();
		predictiveAborted = false;
		predictiveSource = visibleViews.isEmpty() ? null : visibleViews.getLast().first;
		predictiveStarted = predictiveSource != null;
		predictiveLocalAction = localBackAction();
		predictiveLocalRevision = predictiveSource != null ? predictiveSource.backActionRevision() : 0;
		predictiveLocalOwner = new WeakReference<>(localBackOwner());
		if (predictiveSource == null) return;
		if (predictiveLocalAction == 3) { providerBack = predictiveSource.startBackPreview(fromLeft); return; }
		if (predictiveLocalAction != 0) return;
		View card = visibleViews.getLast().second;
		predictiveMotion.start(card, fromLeft ? 1f : -1f,
				Math.min(card.getWidth() * BackMotionSpec.DIALOG_TRAVEL, BackMotionSpec.DIALOG_MAX_TRAVEL_DP * ResourceUtils.obtainDensity(card)), BackMotionSpec.DIALOG_SHRINK);
	}

	private void cancelPredictiveBack() {
		predictiveAborted = false;
		predictiveStarted = false; predictiveSource = null; predictiveMotion.cancel();
		if (providerBack != null) providerBack.cancel();
	}

	private void handleBackInvocation() {
		if (dialog == null || !dialog.isShowing()) return;
		if (providerCommitting()) return;
		if (providerBusy() && !providerBack.isTracking()) finishProviderBack();
		if (predictiveMotion.isCommitting()) return;
		if (predictiveMotion.isBusy() && !predictiveMotion.isTracking()) predictiveMotion.finish();
		if (predictiveAborted) {
			predictiveAborted = predictiveStarted = false; predictiveSource = null; finishProviderBack(); predictiveMotion.finish(); return;
		}
		if (predictiveStarted && (visibleViews.isEmpty() || visibleViews.getLast().first != predictiveSource ||
				localBackAction() != predictiveLocalAction || predictiveSource.backActionRevision() != predictiveLocalRevision ||
				predictiveLocalOwner != null && predictiveLocalOwner.get() != localBackOwner())) {
			predictiveStarted = false; predictiveSource = null; finishProviderBack(); predictiveMotion.finish(); return;
		}
		predictiveStarted = false; predictiveSource = null;
		if (providerBack != null && providerBack.isTracking()) {
			T expected = visibleViews.getLast().first; long revision = expected.backActionRevision();
			Dialog expectedDialog = dialog;
			boolean accepted = providerBack.commit(() -> {
				if (dialog == expectedDialog && !visibleViews.isEmpty() && visibleViews.getLast().first == expected
						&& localBackAction() == 3 && expected.backActionRevision() == revision) performBackInvocation();
			});
			if (!accepted) performBackInvocation();
			return;
		}
		if (predictiveMotion.isTracking()) {
			if (localBackAction() != 0) {
				finishProviderBack(); predictiveMotion.finish(); return;
			}
			T expected = visibleViews.getLast().first;
			Dialog expectedDialog = dialog;
			predictiveMotion.commit(() -> {
				if (dialog != expectedDialog || expectedDialog == null || !expectedDialog.isShowing() ||
						visibleViews.isEmpty() || visibleViews.getLast().first != expected || localBackAction() != 0) return;
				predictivePop = true;
				try { performBackInvocation(); } finally { predictivePop = false; }
			});
			return;
		}
		if (!predictiveMotion.isBusy()) performBackInvocation();
	}

	private void performBackInvocation() {
		if (!backInvocationHandled && !visibleViews.isEmpty()) {
			// One mutation per frame for OEMs delivering both the platform and legacy event.
			backInvocationHandled = true;
			contentView.postOnAnimation(releaseBackInvocation);
			if (PredictiveBackMotion.isImeVisible(contentView)) { PredictiveBackMotion.hideIme(contentView); return; }
			ActionMode actionMode = currentActionMode != null ? currentActionMode.get() : null;
			if (actionMode != null) { actionMode.finish(); return; }
			if (visibleViews.getLast().first.onBackPressed()) return;
			popInternal();
		}
	}

	private T popInternal() {
		finishProviderBack(); predictiveMotion.finish();
		motion.finish();
		// Finishing an accepted predictive pop may already have removed the final entry.
		if (visibleViews.isEmpty()) return null;
		if (predictivePop && visibleViews.size() == 1 && dialog != null) dialog.getWindow().setWindowAnimations(0);
		DialogStackMotion.Snapshot snapshot = clearing || predictivePop ? null : motion.capture(visibleViews.getLast().second);
		if (hiddenViews.size() > 0) {
			int index = rootView.indexOfChild(visibleViews.getFirst().second.getContainer());
			T last = hiddenViews.removeLast();
			DialogView dialogView = addDialogView(last, index);
			dialogView.setActive(false);
			visibleViews.addFirst(new Pair<>(last, dialogView));
		}
		Pair<T, DialogView> last = visibleViews.removeLast();
		rootView.removeView(last.second.getContainer());
		Runnable close = null;
		if (visibleViews.isEmpty()) {
			Dialog closing = dialog;
			dialog = null;
			currentActionMode = null;
			close = () -> { closing.dismiss(); ViewUtils.removeFromParent(contentView); };
		} else {
			visibleViews.getLast().second.setActive(true);
		}
		// Install exit ownership before destroyView: a reentrant push must finish/dismiss this window first.
		motion.leave(snapshot, visibleViews.isEmpty() ? null : visibleViews.getLast().second,
				visibleViews.isEmpty(), close);
		// Provider cancellation is synchronous; no factory or detached View survives in the exit scene.
		last.first.destroyView(last.second.getContent(), true);
		return last.first;
	}

	private final Runnable navigationModeChanged = this::updateMotionPolicy;
	private final SharedPreferences.Listener motionPreferencesListener = key -> {
		if (Preferences.KEY_NEW_INTERFACE_MOTION.equals(key)) updateMotionPolicy();
	};

	private void updateMotionPolicy() {
		predictiveAborted |= predictiveStarted;
		predictiveStarted = false; predictiveSource = null;
		finishProviderBack(); predictiveMotion.finish(); motion.finish();
		if (dialog != null) {
			motion.configure(dialog.getWindow(), dialogDimAmount, dialogAnimations);
			unregisterPredictiveBackCallback(dialog);
			registerPredictiveBackCallback(dialog);
		}
	}

	private void registerPredictiveBackCallback(Dialog dialog) {
		if (predictiveBackCallback == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			predictiveBackCallback = Build.VERSION.SDK_INT >= 34 && InterfaceMotion.isPredictiveBackEnabled()
					? Api34Impl.register(dialog, this) : Api33Impl.register(dialog, this::handleBackInvocation);
		}
	}

	private void unregisterPredictiveBackCallback(Dialog dialog) {
		if (predictiveBackCallback != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
			Api33Impl.unregister(dialog, predictiveBackCallback);
			predictiveBackCallback = null;
		}
	}

	@RequiresApi(Build.VERSION_CODES.TIRAMISU)
	private static class Api33Impl {
		public static Object register(Dialog dialog, Runnable onBackPressed) {
			android.window.OnBackInvokedCallback callback = onBackPressed::run;
			dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
					android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
			return callback;
		}

		public static void unregister(Dialog dialog, Object callback) {
			dialog.getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(
					(android.window.OnBackInvokedCallback) callback);
		}
	}

	@RequiresApi(34)
	private static final class Api34Impl {
		static Object register(Dialog dialog, DialogStack<?> stack) {
			android.window.OnBackAnimationCallback callback = new android.window.OnBackAnimationCallback() {
				@Override public void onBackStarted(android.window.BackEvent event) {
					stack.startPredictiveBack(event.getSwipeEdge() == android.window.BackEvent.EDGE_LEFT);
				}
				@Override public void onBackProgressed(android.window.BackEvent event) {
					if (stack.providerBack != null) stack.providerBack.progress(event.getProgress());
					else stack.predictiveMotion.progress(event.getProgress());
				}
				@Override public void onBackCancelled() { stack.cancelPredictiveBack(); }
				@Override public void onBackInvoked() { stack.handleBackInvocation(); }
			};
			dialog.getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
					android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
			return callback;
		}
	}

	private DialogView addDialogView(T viewFactory, int index) {
		DialogView dialogView = new DialogView(context, dialogBackgroundResId, dialogElevation, dialogDimAmount,
				viewFactory.createView(this), viewFactory, this::handlePopSelf);
		rootView.addView(dialogView.getContainer(), index, new SimpleLayout
				.LayoutParams(SimpleLayout.LayoutParams.MATCH_PARENT, SimpleLayout.LayoutParams.MATCH_PARENT));
		return dialogView;
	}

	private void handlePopSelf(DialogView dialogView) {
		if (!visibleViews.isEmpty() && visibleViews.getLast().second == dialogView) {
			popInternal();
		}
	}

	private static class SimpleLayout extends ViewGroup {
		public SimpleLayout(Context context) {
			super(context);
		}

		@Override
		protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
			int horizontal = getPaddingLeft() + getPaddingRight();
			int vertical = getPaddingTop() + getPaddingBottom();
			int childCount = getChildCount();
			int width = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY
					? Math.max(0, MeasureSpec.getSize(widthMeasureSpec) - horizontal) : 0;
			int height = MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY
					? Math.max(0, MeasureSpec.getSize(heightMeasureSpec) - vertical) : 0;
			for (int i = 0; i < childCount; i++) {
				View child = getChildAt(i);
				LayoutParams layoutParams = child.getLayoutParams();
				child.measure(getChildMeasureSpec(widthMeasureSpec, horizontal, layoutParams.width),
						getChildMeasureSpec(heightMeasureSpec, vertical, layoutParams.height));
				width = Math.max(width, child.getMeasuredWidth());
				height = Math.max(height, child.getMeasuredHeight());
			}
			setMeasuredDimension(width + horizontal, height + vertical);
		}

		@Override
		protected void onLayout(boolean changed, int l, int t, int r, int b) {
			int left = getPaddingLeft();
			int top = getPaddingTop();
			int width = r - l - getPaddingRight() - left;
			int height = b - t - getPaddingBottom() - top;
			int childCount = getChildCount();
			for (int i = 0; i < childCount; i++) {
				View child = getChildAt(i);
				int childWidth = child.getMeasuredWidth();
				int childHeight = child.getMeasuredHeight();
				int shiftX = (width - childWidth) / 2;
				int shiftY = (height - childHeight) / 2;
				child.layout(left + shiftX, top + shiftY, left + shiftX + childWidth, top + shiftY + childHeight);
			}
		}
	}

	private static class DragLayout extends SimpleLayout implements Runnable {
		public enum Side {TOP, BOTTOM}

		public interface Callback {
			boolean isScrolled();
			boolean onProposeShift(int shift, float acceleration);
			void onFinished();
		}

		private static class LayoutData {
			public int top;
			public float multiplier;
			public int dy;
		}

		private final Callback callback;
		private final ViewDragHelper helper;

		private boolean hasWindowFocus;
		private boolean intercepted;
		private boolean accept;

		public DragLayout(Context context, Side side, Callback callback) {
			super(context);

			this.callback = callback;
			hasWindowFocus = true;
			helper = ViewDragHelper.create(this, new ViewDragHelper.Callback() {
				@Override
				public boolean tryCaptureView(@NonNull View child, int pointerId) {
					return hasWindowFocus;
				}

				@Override
				public int getViewVerticalDragRange(@NonNull View child) {
					return getHeight();
				}

				@Override
				public int clampViewPositionHorizontal(@NonNull View child, int left, int dx) {
					return child.getLeft();
				}

				@Override
				public int clampViewPositionVertical(@NonNull View child, int top, int dy) {
					int layoutTop = getChildInitialTop(child);
					boolean scrolled = intercepted || callback.isScrolled();
					switch (side) {
						case TOP: return scrolled ? Math.max(layoutTop, top) : layoutTop;
						case BOTTOM: return scrolled ? Math.min(layoutTop, top) : layoutTop;
						default: throw new IllegalStateException();
					}
				}

				@Override
				public void onViewDragStateChanged(int state) {
					if (state == ViewDragHelper.STATE_DRAGGING) {
						accept = false;
					}
				}

				@Override
				public void onViewPositionChanged(@NonNull View changedView, int left, int top, int dx, int dy) {
					int layoutTop = getChildInitialTop(changedView);
					int shift = top - layoutTop;
					int childCount = getChildCount();
					for (int i = 0; i < childCount; i++) {
						View child = getChildAt(i);
						if (child != changedView) {
							LayoutData layoutData = getLayoutData(child, false);
							if (layoutData != null) {
								int shareShift = (int) (shift * layoutData.multiplier + 0.5f);
								int childTop = child.getTop();
								int childDy = layoutData.top + shareShift - childTop;
								ViewCompat.offsetTopAndBottom(child, childDy);
							}
						}
					}
					callback.onProposeShift(Math.abs(shift), 0);
				}

				@Override
				public void onViewReleased(@NonNull View releasedChild, float xvel, float yvel) {
					int top = releasedChild.getTop();
					int layoutTop = getChildInitialTop(releasedChild);
					int shift = Math.abs(top - layoutTop);
					float velocity = top > layoutTop && yvel > 0 ? yvel : top < layoutTop && yvel < 0 ? -yvel : 0;
					float acceleration = 1f + (float) Math.sqrt(velocity / getHeight());
					if (hasWindowFocus && callback.onProposeShift(shift, acceleration)) {
						accept = true;
						int targetTop = 2 * top - layoutTop;
						int maxTop;
						int minTop;
						switch (side) {
							case TOP: {
								maxTop = getHeight();
								minTop = Math.min(targetTop, maxTop);
								break;
							}
							case BOTTOM: {
								maxTop = -getHeight();
								minTop = Math.max(targetTop, maxTop);
								break;
							}
							default: {
								throw new IllegalStateException();
							}
						}
						if (velocity > 0) {
							helper.flingCapturedView(releasedChild.getLeft(), Math.min(minTop, maxTop),
									releasedChild.getLeft(), Math.max(minTop, maxTop));
						} else {
							helper.settleCapturedViewAt(releasedChild.getLeft(), minTop);
						}
						removeCallbacks(DragLayout.this);
						postDelayed(DragLayout.this, 150);
					} else {
						helper.settleCapturedViewAt(releasedChild.getLeft(), layoutTop);
					}
					invalidate();
				}
			});
		}

		@Override
		public void onWindowFocusChanged(boolean hasWindowFocus) {
			super.onWindowFocusChanged(hasWindowFocus);
			this.hasWindowFocus = hasWindowFocus;
			if (!hasWindowFocus) {
				if (helper.getViewDragState() == ViewDragHelper.STATE_DRAGGING) {
					MotionEvent ev = MotionEvent.obtain(0, 0, MotionEvent.ACTION_CANCEL, 0, 0, 0);
					try {
						helper.processTouchEvent(ev);
					} finally {
						ev.recycle();
					}
				}
				helper.cancel();
			}
		}

		@Override
		public boolean onInterceptTouchEvent(MotionEvent ev) {
			if (ev.getAction() == MotionEvent.ACTION_DOWN) {
				intercepted = false;
			}
			boolean result = helper.shouldInterceptTouchEvent(ev);
			if (result) {
				if (!intercepted) {
					getParent().requestDisallowInterceptTouchEvent(true);
				}
				intercepted = true;
			}
			if (result || intercepted) {
				return result;
			}
			return super.onInterceptTouchEvent(ev);
		}

		@SuppressLint("ClickableViewAccessibility")
		@Override
		public boolean onTouchEvent(MotionEvent ev) {
			if (intercepted) {
				helper.processTouchEvent(ev);
				return true;
			}
			return super.onTouchEvent(ev);
		}

		@Override
		public void computeScroll() {
			super.computeScroll();
			if (helper.continueSettling(true)) {
				postInvalidateOnAnimation();
			} else {
				run();
			}
		}

		@Override
		public void run() {
			if (accept) {
				accept = false;
				callback.onFinished();
			}
		}

		public void resetDrag() {
			helper.abort();
		}

		private static LayoutData getLayoutData(View child, boolean create) {
			LayoutData layoutData = (LayoutData) child.getTag(R.id.tag_drag_layout_data);
			if (layoutData == null && create) {
				layoutData = new LayoutData();
				child.setTag(R.id.tag_drag_layout_data, layoutData);
			}
			return layoutData;
		}

		private int getChildInitialTop(View child) {
			LayoutData layoutData = getLayoutData(child, false);
			return layoutData != null ? layoutData.top : 0;
		}

		@Override
		protected void onLayout(boolean changed, int l, int t, int r, int b) {
			int childCount = getChildCount();
			for (int i = 0; i < childCount; i++) {
				View child = getChildAt(i);
				LayoutData layoutData = getLayoutData(child, false);
				if (layoutData != null) {
					layoutData.dy = child.getTop() - layoutData.top;
				}
			}

			super.onLayout(changed, l, t, r, b);
			for (int i = 0; i < childCount; i++) {
				View child = getChildAt(i);
				LayoutData layoutData = getLayoutData(child, true);
				layoutData.top = child.getTop();
				layoutData.multiplier = (float) (i + 1) / childCount;
				if (layoutData.dy != 0) {
					ViewCompat.offsetTopAndBottom(child, layoutData.dy);
				}
			}

			View capturedView = helper.getCapturedView();
			if (capturedView != null && indexOfChild(capturedView) < 0) {
				if (childCount > 0) {
					View child = getChildAt(childCount - 1);
					LayoutData layoutData = getLayoutData(child, false);
					helper.captureChildView(child, helper.getActivePointerId());
					if (layoutData != null) {
						callback.onProposeShift(Math.abs(layoutData.top - child.getTop()), 0);
					}
				} else {
					helper.abort();
				}
			}
		}
	}

	private static class ContentView extends DragLayout {
		public ContentView(Context context, Side side, Callback callback) {
			super(context, side, callback);
			setWillNotDraw(false);
		}

		@Override
		public boolean dispatchTouchEvent(MotionEvent event) {
			return DialogStackMotion.blocks(this, event) || super.dispatchTouchEvent(event);
		}

		@Override
		public void onWindowFocusChanged(boolean hasWindowFocus) {
			if (!hasWindowFocus) DialogStackMotion.lostFocus(this);
			super.onWindowFocusChanged(hasWindowFocus);
		}

		@Override
		public void draw(Canvas canvas) {
			super.draw(canvas);
			ViewUtils.drawSystemInsetsOver(this, canvas, InsetsLayout.isTargetGesture29(this));
		}
	}

	private static class DialogView extends SimpleLayout {
		public interface PopSelf {
			void onRequestPopSelf(DialogView dialogView);
		}

		private static class ArrowData {
			public final Paint paint;
			public final Path path = new Path();
			public final float size;

			public final float bottomTextShift;
			public final String topText;
			public final String bottomText;
			public final float topTextWidth;
			public final float bottomTextWidth;

			public float shift;
			public float vertical;

			public ArrowData(Paint paint, float size, String topText, String bottomText) {
				this.paint = paint;
				this.size = size;
				Paint.FontMetrics metrics = new Paint.FontMetrics();
				paint.getFontMetrics(metrics);
				bottomTextShift = (metrics.descent + metrics.ascent + metrics.bottom + metrics.top) / -2f;
				this.topText = topText;
				this.bottomText = bottomText;
				topTextWidth = paint.measureText(topText);
				bottomTextWidth = paint.measureText(bottomText);
			}
		}

		private final ViewFactory<?> viewFactory;

		private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
		private final float elevation;
		private ArrowData arrowData;

		private boolean active = false;
		private boolean background = false;
		private boolean elevated = false;

		public DialogView(Context context, int backgroundResId, float elevation, float dimAmount,
				View content, ViewFactory<?> viewFactory, PopSelf popSelf) {
			super(context);
			this.viewFactory = viewFactory;

			DragLayout container = new DragLayout(context, DragLayout.Side.BOTTOM, new DragLayout.Callback() {
				@Override
				public boolean isScrolled() {
					return isScrolledToBottom();
				}

				@Override
				public boolean onProposeShift(int shift, float acceleration) {
					return handleShift(-shift, acceleration);
				}

				@Override
				public void onFinished() {
					popSelf.onRequestPopSelf(DialogView.this);
				}
			});
			container.setClipToPadding(false);
			container.setClipChildren(false);
			container.addView(this, SimpleLayout.LayoutParams.MATCH_PARENT,
					SimpleLayout.LayoutParams.WRAP_CONTENT);
			addView(content, SimpleLayout.LayoutParams.MATCH_PARENT,
					SimpleLayout.LayoutParams.WRAP_CONTENT);
			setClickable(true);

			setBackgroundResource(backgroundResId);
			this.elevation = elevation;
			int cardColor = ThemeEngine.getTheme(context).card;
			if (Preferences.isRoundedDialogs()) {
				ThemeEngine.applyRoundedDialogBackground(this, cardColor);
			} else {
				setBackgroundTintList(ColorStateList.valueOf(cardColor));
			}
			paint.setColor((int) (dimAmount * 0xff) << 24);
			setActive(true);
		}

		public boolean isScrolledToTop() {
			return viewFactory.isScrolledToTop(getContent());
		}

		public boolean isScrolledToBottom() {
			return viewFactory.isScrolledToBottom(getContent());
		}

		public boolean handleShift(int shift, float acceleration) {
			int height = getContainer().getHeight();
			float relativeShift = shift / (height / 8f);
			relativeShift = Math.max(-1f, Math.min(relativeShift, 1f));
			updatePath(relativeShift);
			float largeHeight = height * 2f / 3f;
			float smallHeight = height / 3f;
			// Make small views easier to close: denominator is in [2 .. 4] depending on the view height
			float denominator = (getHeight() - largeHeight) / (smallHeight - largeHeight);
			denominator = 2f * (Math.max(0f, Math.min(denominator, 1f)) + 1f);
			return acceleration * Math.abs(shift) >= height / denominator;
		}

		public View getContainer() {
			return (View) getParent();
		}

		public View getContent() {
			return getChildAt(0);
		}

		public void setActive(boolean active) {
			if (this.active != active) {
				this.active = active;
				invalidate();
			}
		}

		public void setBackground(boolean background) {
			if (this.background != background) {
				this.background = background;
				invalidate();
			}
		}

		public void setElevated(boolean elevated) {
			if (this.elevated != elevated) {
				this.elevated = elevated;
				setElevation(elevated ? elevation : 0f);
			}
		}

		@Override
		public boolean dispatchTouchEvent(MotionEvent ev) {
			// A card can become inactive while it still owns the touch being cancelled.
			return (active || ev.getActionMasked() == MotionEvent.ACTION_CANCEL) && super.dispatchTouchEvent(ev);
		}

		private void updatePath(float shift) {
			if (shift == 0f && arrowData == null) {
				return;
			}
			ArrowData arrow;
			if (arrowData == null) {
				float density = ResourceUtils.obtainDensity(this);
				int arrowSize = (int) (40f * density + 0.5f);
				Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
				paint.setColor(0xffffffff);
				paint.setTypeface(ResourceUtils.TYPEFACE_MEDIUM);
				paint.setTextSize((int) (14f * density + 0.5f));
				paint.setStrokeWidth(2f * density);
				paint.setStrokeCap(Paint.Cap.ROUND);
				paint.setStrokeJoin(Paint.Join.ROUND);
				String topText = getContext().getString(R.string.close_all).toUpperCase(Locale.getDefault());
				String bottomText = getContext().getString(R.string.close).toUpperCase(Locale.getDefault());
				arrow = new ArrowData(paint, arrowSize, topText, bottomText);
				arrowData = arrow;
			} else {
				arrow = arrowData;
				if (arrow.shift == shift) {
					return;
				}
				arrow.path.rewind();
			}
			arrow.shift = shift;
			float absShift = Math.abs(shift);
			arrow.vertical = Math.signum(shift) * Math.max(0f, absShift - 2f / 3f) * 3f;
			arrow.path.moveTo(-absShift * arrow.size / 2f, -arrow.vertical * arrow.size / 4f);
			arrow.path.lineTo(0f, 0f);
			arrow.path.lineTo(absShift * arrow.size / 2f, -arrow.vertical * arrow.size / 4f);
			invalidate();
		}

		@Override
		public void draw(Canvas canvas) {
			super.draw(canvas);

			if (!active && !background) {
				Drawable background = getBackground();
				while (background instanceof InsetDrawable) {
					background = ((InsetDrawable) background).getDrawable();
				}
				float radius = 0f;
				if (background instanceof GradientDrawable) {
					GradientDrawable roundRectDrawable = (GradientDrawable) background;
					radius = GraphicsUtils.getCornerRadius(roundRectDrawable);
				}
				if (radius > 0f) {
					canvas.drawRoundRect(getPaddingLeft(), getPaddingTop(), getWidth() - getPaddingRight(),
							getHeight() - getPaddingBottom(), radius, radius, paint);
				} else {
					canvas.drawRect(getPaddingLeft(), getPaddingTop(), getWidth() - getPaddingRight(),
							getHeight() - getPaddingBottom(), paint);
				}
			}

			ArrowData arrow = this.arrowData;
			if (arrow != null && arrow.shift != 0f) {
				canvas.save();
				canvas.translate(getWidth() / 2f, arrow.shift >= 0 ? 0 : getHeight());
				arrow.paint.setStyle(Paint.Style.STROKE);
				canvas.drawPath(arrow.path, arrow.paint);
				float absVertical = Math.abs(arrow.vertical);
				if (absVertical > 0) {
					arrow.paint.setStyle(Paint.Style.FILL);
					String text = arrow.shift >= 0 ? arrow.topText : arrow.bottomText;
					float textWidth = arrow.shift >= 0 ? arrow.topTextWidth : arrow.bottomTextWidth;
					float arrowDy = -arrow.vertical * arrow.size / 4f;
					float paddingDy = arrow.shift >= 0 ? -getPaddingTop() : getPaddingBottom();
					float textDy = arrow.shift >= 0 ? 0 : arrow.bottomTextShift;
					canvas.translate(-textWidth / 2f, arrowDy + paddingDy + textDy);
					int oldAlpha = arrow.paint.getAlpha();
					arrow.paint.setAlpha((int) (0xff * absVertical));
					canvas.drawText(text, 0, 0, arrow.paint);
					arrow.paint.setAlpha(oldAlpha);
				}
				canvas.restore();
			}
		}
	}

	public interface ViewFactory<T extends ViewFactory<T>> {
		default boolean onBackPressed() { return false; }
		default boolean canHandleBack() { return false; }
		default long backActionRevision() { return 0; }
		default HistoryBackPreview startBackPreview(boolean fromLeft) { return null; }
		default void clearBackPreviews() {}
		View createView(DialogStack<T> dialogStack);
		default void destroyView(View view, boolean remove) {}

		default boolean isScrolledToTop(View view) {
			return true;
		}

		default boolean isScrolledToBottom(View view) {
			return true;
		}
	}

	public Iterable<View> getVisibleViews() {
		return () -> {
			Iterator<Pair<T, DialogView>> iterator = visibleViews.iterator();
			return new Iterator<View>() {
				@Override
				public boolean hasNext() {
					return iterator.hasNext();
				}

				@Override
				public View next() {
					Pair<T, DialogView> pair = iterator.next();
					return pair.second.getContent();
				}
			};
		};
	}

	@NonNull
	@Override
	public Iterator<Pair<T, View>> iterator() {
		Iterator<T> hidden = hiddenViews.iterator();
		Iterator<Pair<T, DialogView>> visible = visibleViews.iterator();
		return new Iterator<Pair<T, View>>() {
			@Override
			public boolean hasNext() {
				return hidden.hasNext() || visible.hasNext();
			}

			@Override
			public Pair<T, View> next() {
				if (hidden.hasNext()) {
					return new Pair<>(hidden.next(), null);
				} else if (visible.hasNext()) {
					Pair<T, DialogView> pair = visible.next();
					return new Pair<>(pair.first, pair.second.getContent());
				} else {
					return null;
				}
			}
		};
	}
}

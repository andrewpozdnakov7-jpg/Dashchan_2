package com.mishiranu.dashchan.widget;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;
import android.view.MotionEvent;
import com.mishiranu.dashchan.R;
import android.view.ViewGroup;
import android.view.ContextThemeWrapper;
import android.widget.ImageButton;
import android.widget.ActionMenuView;
import android.widget.TextView;
import android.widget.Toolbar;
import android.view.Menu;
import android.view.MenuItem;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.util.InputGestureDiagnostics;
import java.util.ArrayList;
import java.util.List;

/** Keeps navigation compact without shrinking its touch target below 48 dp. */
public class CompactToolbar extends Toolbar {
	private final boolean fixedActionSpacing;
	private ActionMenuView actionMenu;
	private int originalMenuMinimum;
	private final float[] iconCenter = new float[2];
	private final Rect backButtonBounds = new Rect(), endActionBounds = new Rect();
	private final int[] toolbarLocation = new int[2];
	private boolean protectBackButtonGestures, protectEndActionGestures;
	private View pressedEdgeButton;
	private long edgeTouchDownTime;
	private float edgeTouchX, edgeTouchY;

	public CompactToolbar(Context context, AttributeSet attrs) {
		super(toolbarContext(context), attrs);
		fixedActionSpacing = Preferences.isS24UltraOneUi9ToolbarFixEnabled();
		ThemeEngine.applyToolbarStyle(this);
	}

	private static Context toolbarContext(Context context) {
		// Scope the opt-in geometry to this toolbar, before its native menu buttons are created.
		return Preferences.isS24UltraOneUi9ToolbarFixEnabled()
				? new ContextThemeWrapper(context, R.style.Theme_CompactToolbar_S24UltraFix) : context;
	}

	public void refreshMotionPolicy() { ToolbarSearchMotion.finish(this); }

	public void setButtonGestureProtection(boolean enabled, boolean backVisible) {
		boolean protectBack = enabled && backVisible;
		if (protectBackButtonGestures != protectBack || protectEndActionGestures != enabled) {
			protectBackButtonGestures = protectBack;
			protectEndActionGestures = enabled;
			updateButtonGestureExclusion();
		}
	}

	private void buttonBounds(View button, Rect bounds) {
		bounds.setEmpty();
		if (button != null && button.getVisibility() == VISIBLE && button.isEnabled()) {
			button.getDrawingRect(bounds);
			// ActionMenuView's buttons are grandchildren, so use toolbar coordinates.
			offsetDescendantRectToMyCoords(button, bounds);
			if (!bounds.intersect(0, 0, getWidth(), getHeight())) bounds.setEmpty();
		}
	}

	private void updateButtonGestureExclusion() {
		buttonBounds(protectBackButtonGestures ? findNavigationButton() : null, backButtonBounds);
		buttonBounds(protectEndActionGestures ? findEndActionButton() : null, endActionBounds);
		List<Rect> bounds = new ArrayList<>(2);
		if (!backButtonBounds.isEmpty()) bounds.add(new Rect(backButtonBounds));
		if (!endActionBounds.isEmpty()) bounds.add(new Rect(endActionBounds));
		setSystemGestureExclusionRects(bounds);
	}

	private static boolean contains(Rect bounds, float x, float y) {
		return x >= bounds.left && x < bounds.right && y >= bounds.top && y < bounds.bottom;
	}

	private View protectedButtonAt(float x, float y) {
		if ((!protectBackButtonGestures && !protectEndActionGestures) || !isShown() || isMotionBlockingTouch()) return null;
		View button = protectBackButtonGestures && contains(backButtonBounds, x, y) ? findNavigationButton()
				: protectEndActionGestures && contains(endActionBounds, x, y) ? findEndActionButton() : null;
		return button != null && button.isShown() && button.isEnabled() ? button : null;
	}

	boolean isProtectedToolbarButtonTouch(MotionEvent event) {
		if (!protectBackButtonGestures && !protectEndActionGestures) return false;
		getLocationOnScreen(toolbarLocation);
		return protectedButtonAt(event.getRawX() - toolbarLocation[0], event.getRawY() - toolbarLocation[1]) != null;
	}

	public String describeBackButtonGestureProtection() {
		return "toolbarProtected=" + protectBackButtonGestures + " toolbarShown=" + isShown()
				+ " exclusion=" + backButtonBounds.toShortString() + " endActionProtected=" + protectEndActionGestures
				+ " endActionExclusion=" + endActionBounds.toShortString() + " edgeTouchActive=" + (pressedEdgeButton != null);
	}

	public void cancelEdgeButtonTouchForSystemBack() {
		View button = pressedEdgeButton;
		if (button == null) return;
		pressedEdgeButton = null;
		// Some firmware starts system Back but leaves the toolbar's DOWN without a timely CANCEL.
		// Cancel the existing child touch target and its pending long press before the preview starts.
		MotionEvent cancel = MotionEvent.obtain(edgeTouchDownTime, SystemClock.uptimeMillis(),
				MotionEvent.ACTION_CANCEL, edgeTouchX, edgeTouchY, 0);
		try {
			super.dispatchTouchEvent(cancel);
		} finally {
			cancel.recycle();
			button.cancelPendingInputEvents();
			button.setPressed(false);
		}
		if (InputGestureDiagnostics.isRecording()) InputGestureDiagnostics.event(this, "toolbar_edge_touch_cancelled",
				"gesture=" + edgeTouchDownTime + " button=" + (button == findNavigationButton() ? "navigation" : "action"));
	}

	private boolean isMotionBlockingTouch() {
		return getTag(R.id.screen_motion_owner) != null || getTag(R.id.toolbar_search_motion_owner) != null;
	}

	@Override public boolean dispatchTouchEvent(MotionEvent event) {
		if (isMotionBlockingTouch()) {
			cancelEdgeButtonTouchForSystemBack();
			return true;
		}
		int action = event.getActionMasked();
		if (action == MotionEvent.ACTION_DOWN) {
			pressedEdgeButton = protectedButtonAt(event.getX(), event.getY());
			if (pressedEdgeButton != null) {
				edgeTouchDownTime = event.getDownTime();
				edgeTouchX = event.getX();
				edgeTouchY = event.getY();
			}
		}
		try {
			return super.dispatchTouchEvent(event);
		} finally {
			if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) pressedEdgeButton = null;
		}
	}

	@Override protected void onDetachedFromWindow() {
		cancelEdgeButtonTouchForSystemBack();
		ToolbarSearchMotion.finish(this);
		super.onDetachedFromWindow();
	}

	@Override
	protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
		View navigationButton = findNavigationButton();
		if (navigationButton != null) {
			int width = Math.round(48f * getResources().getDisplayMetrics().density);
			if (navigationButton.getMinimumWidth() != width) navigationButton.setMinimumWidth(width);
			navigationButton.getLayoutParams().width = width;
		}
		super.onMeasure(widthMeasureSpec, heightMeasureSpec);
		if (fixedActionSpacing) {
			// The presenter may replace visible items when their measured widths change.
			// Bound remeasurement and let Toolbar reserve the menu width before measuring its title.
			for (int pass = 0; pass < 2 && measureActionSlots(); pass++) {
				super.onMeasure(widthMeasureSpec, heightMeasureSpec);
			}
		}
	}

	private View findNavigationButton() {
		return findNavigationButton(this);
	}

	public static View findNavigationButton(Toolbar toolbar) {
		Drawable navigationIcon = toolbar.getNavigationIcon();
		if (navigationIcon != null) {
			for (int i = 0; i < toolbar.getChildCount(); i++) {
				View child = toolbar.getChildAt(i);
				// Only the actual navigation button: leave menu, search and custom views alone.
				if (child instanceof ImageButton && ((ImageButton) child).getDrawable() == navigationIcon) {
					return child;
				}
			}
		}
		return null;
	}

	private ActionMenuView findActionMenu() {
		for (int i = 0; i < getChildCount(); i++) {
			if (getChildAt(i) instanceof ActionMenuView) return (ActionMenuView) getChildAt(i);
		}
		return null;
	}

	private View findOverflow(ActionMenuView menu) {
		Drawable icon = getOverflowIcon();
		for (int i = 0; i < menu.getChildCount(); i++) {
			View child = menu.getChildAt(i);
			if (child.getVisibility() == VISIBLE && child instanceof ImageButton
					&& icon != null && ((ImageButton) child).getDrawable() == icon) return child;
		}
		return null;
	}

	private View findEndActionButton() {
		ActionMenuView menu = findActionMenu();
		if (menu == null || menu.getVisibility() != VISIBLE) return null;
		boolean rtl = menu.getLayoutDirection() == LAYOUT_DIRECTION_RTL;
		View end = null;
		for (int i = 0; i < menu.getChildCount(); i++) {
			View child = menu.getChildAt(i);
			if (child.getVisibility() != VISIBLE || child.getWidth() == 0 || child.getHeight() == 0) continue;
			if (end == null || (rtl ? child.getLeft() < end.getLeft() : child.getRight() > end.getRight())) end = child;
		}
		return end != null && end.isClickable() && end.isEnabled() ? end : null;
	}

	private int iconActionCount(ActionMenuView menu, View overflow) {
		if (overflow == null) return 0;
		Menu items = menu.getMenu();
		for (int i = 0; i < items.size(); i++) if (items.getItem(i).isActionViewExpanded()) return 0;
		int count = 0;
		for (int i = 0; i < menu.getChildCount(); i++) {
			View child = menu.getChildAt(i);
			if (child.getVisibility() == GONE || child == overflow) continue;
			MenuItem item = items.findItem(child.getId());
			// Search, custom action views and actions with labels keep their native layout.
			if (!(child instanceof TextView) || ((TextView) child).length() != 0 || item == null
					|| item.getIcon() == null || item.getActionView() != null) return 0;
			count++;
		}
		return count;
	}

	private int actionStep(View overflow) {
		int minimum = Math.round(48f * getResources().getDisplayMetrics().density);
		// Keep the existing overflow button and its hit area intact, even if an OEM makes it wider.
		return Math.max(minimum, overflow.getMeasuredWidth() + Math.abs(overflow.getPaddingLeft() - overflow.getPaddingRight()));
	}

	private boolean measureActionSlots() {
		ActionMenuView menu = findActionMenu();
		if (menu == null) return false;
		if (menu != actionMenu) { actionMenu = menu; originalMenuMinimum = menu.getMinimumWidth(); }
		View overflow = findOverflow(menu);
		int count = iconActionCount(menu, overflow);
		if (count == 0) {
			if (menu.getMinimumWidth() == originalMenuMinimum) return false;
			menu.setMinimumWidth(originalMenuMinimum);
			return true;
		}
		int step = actionStep(overflow);
		boolean changed = false;
		for (int i = 0; i < menu.getChildCount(); i++) {
			View child = menu.getChildAt(i);
			if (child.getVisibility() == GONE || child == overflow) continue;
			ViewGroup.LayoutParams params = child.getLayoutParams();
			if (params.width != step || child.getPaddingRight() != 0) {
				params.width = step;
				// ActionMenuItemView computes its centered left padding during measurement.
				child.setPadding(0, child.getPaddingTop(), 0, child.getPaddingBottom());
				child.forceLayout(); changed = true;
			}
		}
		int reserve = (count + 1) * step + menu.getPaddingLeft() + menu.getPaddingRight();
		ViewGroup.LayoutParams overflowParams = overflow.getLayoutParams();
		if (overflowParams instanceof ViewGroup.MarginLayoutParams) {
			ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) overflowParams;
			reserve += Math.max(0, margins.leftMargin) + Math.max(0, margins.rightMargin);
		}
		reserve = Math.max(reserve, originalMenuMinimum);
		if (menu.getMinimumWidth() != reserve) { menu.setMinimumWidth(reserve); changed = true; }
		if (changed) menu.forceLayout();
		return changed;
	}

	@Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
		super.onLayout(changed, left, top, right, bottom);
		if (protectBackButtonGestures || protectEndActionGestures) updateButtonGestureExclusion();
		if (!fixedActionSpacing) return;
		ActionMenuView menu = findActionMenu();
		if (menu == null) return;
		View overflow = findOverflow(menu);
		int count = iconActionCount(menu, overflow);
		if (count == 0) return;
		int step = actionStep(overflow);
		ImageButton button = (ImageButton) overflow;
		Drawable icon = button.getDrawable();
		iconCenter[0] = icon.getBounds().exactCenterX(); iconCenter[1] = icon.getBounds().exactCenterY();
		button.getImageMatrix().mapPoints(iconCenter);
		float anchor = button.getLeft() + button.getPaddingLeft() + iconCenter[0];
		float offset = anchor - (button.getLeft() + button.getWidth() / 2f);
		step = Math.max(step, (int) Math.ceil(button.getWidth() + 2f * Math.abs(offset)));
		boolean rtl = menu.getLayoutDirection() == LAYOUT_DIRECTION_RTL;
		int direction = rtl ? 1 : -1;
		int near = Math.round(anchor + direction * step - step / 2f);
		int far = Math.round(anchor + direction * step * count - step / 2f);
		// Never place an action outside the menu's measured area or across the overflow hit target.
		if (Math.min(near, far) < 0 || Math.max(near, far) + step > menu.getWidth()
				|| (rtl ? near < button.getRight() : near + step > button.getLeft())) return;
		int index = 0;
		for (int i = menu.getChildCount() - 1; i >= 0; i--) {
			View child = menu.getChildAt(i);
			if (child.getVisibility() == GONE || child == overflow) continue;
			int x = Math.round(anchor + direction * step * ++index - step / 2f);
			int childTop = child.getTop(), childBottom = child.getBottom();
			if (child.getMeasuredWidth() != step) child.measure(MeasureSpec.makeMeasureSpec(step, MeasureSpec.EXACTLY),
					MeasureSpec.makeMeasureSpec(childBottom - childTop, MeasureSpec.EXACTLY));
			child.layout(x, childTop, x + step, childBottom);
		}
	}
}

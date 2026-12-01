package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.os.Bundle;
import android.text.format.DateFormat;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.function.IntToLongFunction;

/** Only the moving thumb intercepts touch; the rest of the last thumbnail column stays live. */
final class AttachmentGalleryScrubber {
	private final RecyclerView grid;
	private final GridLayoutManager lm;
	private final FrameLayout parent, touch;
	private final TextView date;
	private final IntToLongFunction secondsAt;
	private final SimpleDateFormat formatter;
	private final Runnable hideDate;
	private boolean expanded, held, dragged;
	private float down, initial;
	private int top, travel, bottom;
	private int slop;

	AttachmentGalleryScrubber(FrameLayout parent, RecyclerView grid, GridLayoutManager lm, ThemeEngine.Theme theme,
			IntToLongFunction secondsAt) {
		this.parent = parent; this.grid = grid; this.lm = lm; this.secondsAt = secondsAt;
		Context c = parent.getContext();
		Locale locale = c.getResources().getConfiguration().getLocales().get(0);
		formatter = new SimpleDateFormat(DateFormat.getBestDateTimePattern(locale, "yLLLL"), locale);
		slop = ViewConfiguration.get(c).getScaledTouchSlop();
		date = new TextView(c); ViewUtils.setTextSizeScaled(date, 13); date.setGravity(Gravity.CENTER); date.setSingleLine();
		date.setBackground(AttachmentGalleryAlbums.shape(c, theme.card, 16));
		date.setElevation(dp(2)); date.setPadding(dp(11), dp(5), dp(11), dp(5));
		date.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		FrameLayout.LayoutParams bubble = new FrameLayout.LayoutParams(-2, -2, Gravity.RIGHT | Gravity.TOP);
		bubble.rightMargin = dp(28);
		parent.addView(date, bubble);
		hideDate = () -> date.setVisibility(View.INVISIBLE);
		hideDate.run();
		touch = new FrameLayout(c) {
			@Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
				super.onInitializeAccessibilityNodeInfo(info);
				info.setClassName(android.widget.SeekBar.class.getName());
				info.setScrollable(true);
				info.setRangeInfo(new AccessibilityNodeInfo.RangeInfo(
						AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0, 100, 100 * fraction()));
				info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
				info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
				info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
			}
			@Override public boolean performAccessibilityAction(int action, Bundle args) {
				if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
					seek(fraction() + (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? .1f : -.1f)); return true;
				}
				if (action == AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId() && args != null) {
					seek(args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE) / 100f); return true;
				}
				return super.performAccessibilityAction(action, args);
			}
		};
		touch.setVisibility(View.INVISIBLE); touch.setFocusable(true);
		touch.setContentDescription(c.getString(R.string.attachment_gallery_fast_scroll));
		View mark = new View(c);
		mark.setBackground(AttachmentGalleryAlbums.shape(c, androidx.core.graphics.ColorUtils.setAlphaComponent(theme.controlNormal21, 200), 4));
		FrameLayout.LayoutParams line = new FrameLayout.LayoutParams(dp(5), dp(32), Gravity.RIGHT | Gravity.CENTER_VERTICAL);
		line.rightMargin = dp(3); touch.addView(mark, line);
		parent.addView(touch, new FrameLayout.LayoutParams(dp(26), dp(48), Gravity.RIGHT | Gravity.TOP));
		touch.setOnClickListener(v -> showDate());
		touch.setOnTouchListener((v, e) -> {
			switch (e.getActionMasked()) {
				case MotionEvent.ACTION_DOWN:
					held = true; dragged = false; down = e.getRawY(); initial = fraction(); grid.stopScroll();
					v.getParent().requestDisallowInterceptTouchEvent(true); showDate(); return true;
				case MotionEvent.ACTION_MOVE:
					if (Math.abs(e.getRawY() - down) > slop) dragged = true;
					if (held && dragged && travel > 0) seek(initial + (e.getRawY() - down) / travel);
					return true;
				case MotionEvent.ACTION_UP:
				case MotionEvent.ACTION_CANCEL:
					boolean click = !dragged && e.getActionMasked() == MotionEvent.ACTION_UP;
					held = false; v.getParent().requestDisallowInterceptTouchEvent(false);
					if (click) v.performClick();
					date.removeCallbacks(hideDate); date.postDelayed(hideDate, 700); return true;
				default: return false;
			}
		});
		grid.addOnScrollListener(new RecyclerView.OnScrollListener() {
			@Override public void onScrolled(RecyclerView v, int dx, int dy) {
				paint();
				if (held || (v.getScrollState() == RecyclerView.SCROLL_STATE_SETTLING && Math.abs(dy) > dp(16))) showDate();
			}
		});
		grid.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> paint());
	}

	void geometry(boolean full, int safeTop, int safeBottom) {
		expanded = full; top = safeTop; bottom = safeBottom; paint();
	}
	private int dp(int n) { return AttachmentGalleryAlbums.dp(parent.getContext(), n); }
	private int stride() { return lm.getChildCount() > 0 ? Math.max(1, lm.getDecoratedMeasuredHeight(lm.getChildAt(0))) : 1; }
	private int extent() {
		int rows = (lm.getItemCount() + lm.getSpanCount() - 1) / lm.getSpanCount();
		return Math.max(0, rows * stride() - grid.getHeight() + grid.getPaddingTop() + grid.getPaddingBottom());
	}
	private float fraction() {
		int first = lm.findFirstVisibleItemPosition(), max = extent();
		View cell = first >= 0 ? lm.findViewByPosition(first) : null;
		if (max <= 0 || cell == null) return 0;
		float px = (first / lm.getSpanCount()) * (float) stride() - lm.getDecoratedTop(cell) + grid.getPaddingTop();
		return Math.max(0f, Math.min(1f, px / max));
	}
	private void seek(float fraction) {
		if (!expanded || lm.getItemCount() == 0) return;
		int px = Math.round(Math.max(0f, Math.min(1f, fraction)) * extent()), cell = stride();
		int p = Math.min(lm.getItemCount() - 1, (px / cell) * lm.getSpanCount());
		lm.scrollToPositionWithOffset(p, -(px % cell)); grid.post(this::showDate);
	}
	void paint() {
		travel = parent.getHeight() - top - bottom - dp(48);
		boolean show = expanded && travel > 0 && (grid.canScrollVertically(1) || grid.canScrollVertically(-1));
		touch.setVisibility(show ? View.VISIBLE : View.INVISIBLE);
		if (!show) { hideDate.run(); return; }
		float y = top + fraction() * travel;
		touch.setTranslationY(y);
		date.setTranslationY(y + (dp(48) - date.getHeight()) / 2f);
	}
	private void showDate() {
		if (touch.getVisibility() != View.VISIBLE) return;
		int p = lm.findFirstVisibleItemPosition();
		long sec = p >= 0 && p < lm.getItemCount() ? secondsAt.applyAsLong(p) : 0;
		if (sec <= 0 || sec > Long.MAX_VALUE / 1000L) { hideDate.run(); return; }
		String month = formatter.format(new Date(sec * 1000L));
		date.setText(month); date.setVisibility(View.VISIBLE);
		androidx.core.view.ViewCompat.setStateDescription(touch, month);
		date.removeCallbacks(hideDate); if (!held) date.postDelayed(hideDate, 700);
	}
	void dispose() { date.removeCallbacks(hideDate); }
}

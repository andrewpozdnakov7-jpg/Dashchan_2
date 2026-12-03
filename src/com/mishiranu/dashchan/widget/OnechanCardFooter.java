package com.mishiranu.dashchan.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.FrameLayout;

/** Keep voting controls together and fill the remaining space with the clickable metadata. */
public final class OnechanCardFooter extends FrameLayout {
	private final int gap, bottomInset;
	private boolean wrapped;

	public OnechanCardFooter(Context context, AttributeSet attrs) {
		super(context, attrs);
		float density = getResources().getDisplayMetrics().density;
		gap = Math.round(8 * density);
		bottomInset = Math.round(6 * density);
	}

	@Override protected void onMeasure(int widthSpec, int heightSpec) {
		View votes = getChildAt(0), meta = getChildAt(1);
		int padding = getPaddingLeft() + getPaddingRight();
		int intrinsic = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
		int max = Math.max(0, MeasureSpec.getSize(widthSpec) - padding);
		int limit = MeasureSpec.getMode(widthSpec) == MeasureSpec.UNSPECIFIED
				? intrinsic : MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST);
		votes.measure(limit, intrinsic);
		meta.measure(limit, intrinsic);
		int desired = votes.getMeasuredWidth() + gap + meta.getMeasuredWidth();
		int width = resolveSize(desired + padding, widthSpec);
		int contentWidth = Math.max(0, width - padding);
		wrapped = desired > contentWidth;
		int metaWidth = wrapped ? contentWidth : contentWidth - votes.getMeasuredWidth();
		int rowHeight = Math.max(votes.getMeasuredHeight(), meta.getMeasuredHeight());
		meta.measure(MeasureSpec.makeMeasureSpec(metaWidth, MeasureSpec.EXACTLY), wrapped ? intrinsic
				: MeasureSpec.makeMeasureSpec(rowHeight, MeasureSpec.EXACTLY));
		int height = wrapped ? votes.getMeasuredHeight() + meta.getMeasuredHeight() + bottomInset
				: rowHeight;
		setMeasuredDimension(width, resolveSize(height + getPaddingTop() + getPaddingBottom(), heightSpec));
	}

	@Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
		View votes = getChildAt(0), meta = getChildAt(1);
		int start = getPaddingLeft(), end = right - left - getPaddingRight();
		boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
		int vx = rtl ? end - votes.getMeasuredWidth() : start;
		int mx = rtl ? start : end - meta.getMeasuredWidth();
		int h = bottom - top - getPaddingTop() - getPaddingBottom();
		int vy = getPaddingTop() + (wrapped ? 0 : (h - votes.getMeasuredHeight()) / 2);
		int my = getPaddingTop() + (wrapped ? votes.getMeasuredHeight() : (h - meta.getMeasuredHeight()) / 2);
		votes.layout(vx, vy, vx + votes.getMeasuredWidth(), vy + votes.getMeasuredHeight());
		meta.layout(mx, my, mx + meta.getMeasuredWidth(), my + meta.getMeasuredHeight());
	}
}

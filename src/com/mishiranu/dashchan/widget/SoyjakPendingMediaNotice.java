package com.mishiranu.dashchan.widget;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;

public final class SoyjakPendingMediaNotice {
	private static final Object TAG = new Object();

	private SoyjakPendingMediaNotice() {}

	public static void showInWindow(View source) {
		View content = source.getRootView().findViewById(android.R.id.content);
		if (content instanceof FrameLayout frame) show(frame);
		else ClickableToast.show(R.string.soyjak_media_pending_approval);
	}

	public static void show(FrameLayout container) {
		View existing = container.findViewWithTag(TAG);
		if (existing != null) ViewUtils.removeFromParent(existing);
		Context context = container.getContext();
		float density = ResourceUtils.obtainDensity(container);
		TextView label = new TextView(context);
		label.setTag(TAG);
		label.setText(R.string.soyjak_media_pending_approval);
		label.setTextColor(context.getColor(R.color.standard_media_on_surface));
		AppearanceTypography.apply(label, AppearanceTypography.Role.BODY_MEDIUM);
		label.setGravity(Gravity.CENTER);
		label.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
		int horizontal = Math.round(14 * density);
		int vertical = Math.round(8 * density);
		label.setPadding(horizontal, vertical, horizontal, vertical);
		GradientDrawable background = new GradientDrawable();
		background.setColor(context.getColor(R.color.standard_media_surface));
		background.setCornerRadius(16 * density);
		label.setBackground(background);
		FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
		WindowInsets insets = container.getRootWindowInsets();
		int bars = WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout();
		params.bottomMargin = Math.round(20 * density) +
				(insets != null ? insets.getInsetsIgnoringVisibility(bars).bottom : 0);
		params.leftMargin = params.rightMargin = horizontal;
		container.addView(label, params);
		AccessibilityManager accessibility = context.getSystemService(AccessibilityManager.class);
		int duration = accessibility != null
				? accessibility.getRecommendedTimeoutMillis(2000, AccessibilityManager.FLAG_CONTENT_TEXT) : 2000;
		label.postDelayed(() -> label.animate().alpha(0f).setDuration(InterfaceMotion.duration(160))
				.withEndAction(() -> container.removeView(label)).start(), duration);
	}
}

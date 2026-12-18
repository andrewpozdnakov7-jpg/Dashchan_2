package com.mishiranu.dashchan.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.AppearanceColors;
import com.mishiranu.dashchan.widget.DrawerStyle;
import com.mishiranu.dashchan.widget.ThemeEngine;

/** A single adapter row, with independent open and clear targets. */
final class FavoriteFolderChip extends LinearLayout {
	private final LinearLayout open;
	private final ImageView clear;
	private final TextView label, count;
	private final float density;

	FavoriteFolderChip(Context context, DrawerStyle style, Runnable choose, Runnable reset) {
		super(context);
		density = ResourceUtils.obtainDensity(context);
		AppearanceColors colors = style != null ? style.colors : AppearanceColors.drawerCompact(ThemeEngine.getTheme(context));
		setPaddingRelative(dp(16), 0, dp(8), 0);
		setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
		LinearLayout pill = new LinearLayout(context);
		pill.setGravity(Gravity.CENTER_VERTICAL);
		GradientDrawable background = new GradientDrawable();
		background.setColor(colors.primaryContainer);
		background.setCornerRadius(dp(24));
		pill.setBackground(new InsetDrawable(background, 0, dp(6), 0, dp(6)));
		pill.setPadding(0, 0, 0, 0);
		addView(pill, LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
		open = new LinearLayout(context);
		open.setGravity(Gravity.CENTER_VERTICAL);
		open.setMinimumHeight(dp(48));
		open.setPaddingRelative(dp(12), dp(10), dp(6), dp(10));
		ViewUtils.setSelectableItemBackground(open);
		open.setOnClickListener(v -> choose.run());
		pill.addView(open, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 1));
		int color = colors.onPrimaryContainer;
		open.addView(icon(R.drawable.ic_favorite_folder, color), dp(18), dp(18));
		label = text(style, color);
		label.setEllipsize(TextUtils.TruncateAt.END);
		label.setMaxLines(2);
		label.setPaddingRelative(dp(8), 0, 0, 0);
		open.addView(label, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 1));
		count = text(style, color);
		count.setPaddingRelative(dp(6), 0, 0, 0);
		open.addView(count, LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
		open.addView(icon(R.drawable.ic_arrow_drop_down, color), dp(20), dp(20));
		clear = icon(R.drawable.ic_close, color);
		clear.setPadding(dp(14), dp(14), dp(14), dp(14));
		clear.setContentDescription(context.getString(R.string.favorite_folder_reset));
		ViewUtils.setSelectableItemBackground(clear);
		clear.setOnClickListener(v -> reset.run());
		pill.addView(clear, dp(48), dp(48));
	}

	private int dp(int value) {
		return Math.round(density * value);
	}

	private TextView text(DrawerStyle style, int color) {
		TextView view = new TextView(getContext());
		if (style != null) style.apply(view, DrawerStyle.Role.MENU);
		else {
			ThemeEngine.applyStyle(view);
			ViewUtils.setTextSizeScaled(view, 14);
			DrawerStyle.scaleText(view, Preferences.getDrawerTextScalePercent());
		}
		view.setTextColor(color);
		return view;
	}

	private ImageView icon(int res, int color) {
		ImageView image = new ImageView(getContext());
		image.setImageResource(res);
		image.setImageTintList(ColorStateList.valueOf(color));
		return image;
	}

	void bind(String title, boolean filtered, int size, boolean enabled) {
		boolean animate = isAttachedToWindow() && !TextUtils.equals(title, label.getText())
				&& InterfaceMotion.isEnabled() && InterfaceMotion.duration(InterfaceMotion.FADE_DURATION) > 0;
		label.setText(title);
		count.setText(Integer.toString(size));
		count.setVisibility(filtered ? VISIBLE : GONE);
		clear.setVisibility(filtered ? VISIBLE : GONE);
		String description = getResources().getQuantityString(R.plurals.drawer_heading_thread_count,
				size, title, size);
		open.setContentDescription(getContext().getString(R.string.favorite_folder_open, description));
		if (animate) InterfaceMotion.reveal(open).start();
		open.setEnabled(enabled);
		clear.setEnabled(enabled);
		setAlpha(enabled ? 1f : .5f);
	}
}

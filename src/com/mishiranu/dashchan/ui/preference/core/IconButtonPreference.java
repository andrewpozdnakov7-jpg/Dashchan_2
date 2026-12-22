package com.mishiranu.dashchan.ui.preference.core;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.ResourceUtils;

/** Navigation row with the standard two-line preference text, icon and trailing chevron. */
public final class IconButtonPreference extends Preference.Runtime<Void> {
	private final int icon;
	private final boolean chevron;

	public IconButtonPreference(Context context, int icon, CharSequence title, SummaryProvider<Void> summary,
			boolean chevron) {
		super(context, null, null, title, summary);
		this.icon = icon;
		this.chevron = chevron;
	}

	@Override public ViewType getViewType() { return ViewType.ICON_BUTTON; }

	private static final class Holder extends IconViewHolder {
		final ImageView arrow;
		Holder(IconViewHolder holder, ImageView arrow) {
			super(holder, holder.icon);
			this.arrow = arrow;
		}
	}

	@Override public ViewHolder createViewHolder(ViewGroup parent) {
		IconViewHolder holder = createIconViewHolder(parent);
		int size = Math.round(24 * ResourceUtils.obtainDensity(parent));
		((LinearLayout.LayoutParams) holder.icon.getLayoutParams()).setMarginEnd(Math.round(16 * ResourceUtils.obtainDensity(parent)));
		ImageView arrow = new ImageView(context);
		arrow.setImageResource(R.drawable.ic_rule_chevron);
		arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		holder.widgetFrame.addView(arrow, new LinearLayout.LayoutParams(size, size));
		return new Holder(holder, arrow);
	}

	@Override public void bindViewHolder(ViewHolder viewHolder) {
		super.bindViewHolder(viewHolder);
		Holder holder = (Holder) viewHolder;
		int color = ResourceUtils.getColor(context, android.R.attr.textColorSecondary);
		holder.icon.setImageResource(icon);
		holder.icon.setImageTintList(ColorStateList.valueOf(color));
		holder.arrow.setImageTintList(ColorStateList.valueOf(color));
		holder.arrow.setRotation(holder.view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? 90 : -90);
		holder.arrow.setVisibility(chevron ? View.VISIBLE : View.GONE);
		holder.widgetFrame.setVisibility(chevron ? View.VISIBLE : View.GONE);
		holder.icon.setAlpha(isEnabled() ? 1f : .45f);
		holder.arrow.setAlpha(isEnabled() ? 1f : .45f);
	}
}

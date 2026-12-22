package com.mishiranu.dashchan.ui.preference.core;

import com.mishiranu.dashchan.widget.InterfaceAppearance;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.Switch;
import android.widget.ImageView;
import android.widget.LinearLayout;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.widget.ThemeEngine;

public class CheckPreference extends Preference<Boolean> {
	private boolean switchStyle;
	private int icon;

	public CheckPreference asSwitch() {
		switchStyle = true;
		return this;
	}

	public CheckPreference withIcon(int icon) {
		this.icon = icon;
		return this;
	}

	public CheckPreference(Context context, String key, boolean defaultValue,
			CharSequence title, CharSequence summary) {
		super(context, key, defaultValue, title, p -> summary);
	}

	@Override
	protected void extract(SharedPreferences preferences) {
		setValue(preferences.getBoolean(key, defaultValue));
	}

	@Override
	protected void persist(SharedPreferences preferences) {
		preferences.edit().put(key, getValue()).close();
	}

	@Override
	public ViewType getViewType() {
		boolean useSwitch = switchStyle && InterfaceAppearance.isEnabled(context);
		if (icon != 0) return useSwitch ? ViewType.ICON_SWITCH : ViewType.ICON_CHECK;
		return useSwitch ? ViewType.SWITCH : ViewType.CHECK;
	}

	public static class CheckViewHolder extends ViewHolder {
		public final CompoundButton check;
		public final ImageView icon;

		public CheckViewHolder(ViewHolder viewHolder, CompoundButton check) {
			this(viewHolder, check, viewHolder instanceof CheckViewHolder holder ? holder.icon : null);
		}

		public CheckViewHolder(ViewHolder viewHolder, CompoundButton check, ImageView icon) {
			super(viewHolder);
			this.check = check;
			this.icon = icon;
		}
	}

	@Override
	public CheckViewHolder createViewHolder(ViewGroup parent) {
		ViewHolder viewHolder = super.createViewHolder(parent);
		viewHolder.widgetFrame.setVisibility(View.VISIBLE);
		ViewType type = getViewType();
		CompoundButton check = type == ViewType.SWITCH || type == ViewType.ICON_SWITCH
				? new Switch(context) : new CheckBox(context);
		ThemeEngine.applyStyle(check);
		InterfaceAppearance.check(check);
		check.setClickable(false);
		check.setFocusable(false);
		viewHolder.widgetFrame.addView(check, ViewGroup.LayoutParams.WRAP_CONTENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		ImageView iconView = null;
		if (icon != 0) {
			iconView = new ImageView(context);
			int size = Math.round(24 * ResourceUtils.obtainDensity(parent));
			LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(size, size);
			params.setMarginEnd(Math.round(16 * ResourceUtils.obtainDensity(parent)));
			((LinearLayout) viewHolder.view).addView(iconView, 0, params);
		}
		return new CheckViewHolder(viewHolder, check, iconView);
	}

	@Override
	public void bindViewHolder(ViewHolder viewHolder) {
		super.bindViewHolder(viewHolder);

		if (viewHolder instanceof CheckViewHolder) {
			CheckViewHolder checkViewHolder = (CheckViewHolder) viewHolder;
			if (checkViewHolder.check != null) {
				checkViewHolder.check.setChecked(getValue());
				checkViewHolder.check.setEnabled(isEnabled());
			}
			if (checkViewHolder.icon != null) {
				checkViewHolder.icon.setImageResource(icon);
				checkViewHolder.icon.setImageTintList(ColorStateList.valueOf(ResourceUtils
						.getColor(context, android.R.attr.textColorSecondary)));
				checkViewHolder.icon.setAlpha(isEnabled() ? 1f : .45f);
			}
		}
	}
}

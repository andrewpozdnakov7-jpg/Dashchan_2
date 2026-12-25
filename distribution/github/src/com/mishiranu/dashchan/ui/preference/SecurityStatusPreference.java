package com.mishiranu.dashchan.ui.preference;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.widget.TextViewCompat;
import androidx.recyclerview.widget.RecyclerView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.ui.preference.core.Preference;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.ThemeEngine;

/** Status card reusing the existing PIN illustrations and app-theme appearance. */
final class SecurityStatusPreference extends Preference.Runtime<Void> {
	private final boolean enabled;

	SecurityStatusPreference(Context context, boolean enabled, CharSequence summary) {
		super(context, SettingsSearchIndex.AUTHENTICATION_TARGET, null, context.getString(enabled ? R.string.security_status_on : R.string.security_status_off),
				p -> summary);
		this.enabled = enabled;
	}

	@Override public ViewType getViewType() {
		return enabled ? ViewType.SECURITY_STATUS_ON : ViewType.SECURITY_STATUS_OFF;
	}

	private int dp(int value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

	private static final class Holder extends ViewHolder {
		final Button action;
		Holder(View root, TextView title, TextView summary, Button action) {
			super(root, title, summary, null);
			this.action = action;
		}
	}

	@Override public ViewHolder createViewHolder(ViewGroup parent) {
		LinearLayout root = new LinearLayout(context);
		root.setOrientation(enabled ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
		root.setGravity(Gravity.CENTER);
		root.setPaddingRelative(dp(16), dp(12), dp(16), dp(12));
		RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		params.setMargins(dp(12), dp(8), dp(12), dp(8));
		root.setLayoutParams(params);
		ImageView image = new ImageView(context);
		image.setImageResource(enabled ? R.drawable.pin_cat_neutral : R.drawable.pin_cat_head);
		image.setScaleType(ImageView.ScaleType.FIT_CENTER);
		image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		LinearLayout.LayoutParams imageParams = new LinearLayout.LayoutParams(dp(enabled ? 76 : 112), dp(enabled ? 76 : 112));
		imageParams.setMarginStart(enabled ? dp(12) : 0);
		imageParams.topMargin = dp(8);
		imageParams.bottomMargin = enabled ? dp(8) : 0;
		root.addView(image, imageParams);

		LinearLayout text = new LinearLayout(context);
		text.setOrientation(LinearLayout.VERTICAL);
		text.setGravity(enabled ? Gravity.START : Gravity.CENTER);
		LinearLayout.LayoutParams textParams = enabled
				? new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1)
				: new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		textParams.setMarginStart(enabled ? dp(4) : 0);
		textParams.topMargin = enabled ? 0 : dp(8);
		root.addView(text, textParams);
		TextView title = new TextView(context);
		int titleAppearance = ResourceUtils.getResourceId(context, android.R.attr.textAppearanceLarge, 0);
		if (titleAppearance != 0) TextViewCompat.setTextAppearance(title, titleAppearance);
		ThemeEngine.applyStyle(title);
		title.setTextColor(ResourceUtils.getColor(context, android.R.attr.textColorPrimary));
		title.setGravity(enabled ? Gravity.START : Gravity.CENTER);
		text.addView(title, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
		TextView summary = new TextView(context);
		int summaryAppearance = ResourceUtils.getResourceId(context, android.R.attr.textAppearanceSmall, 0);
		if (summaryAppearance != 0) TextViewCompat.setTextAppearance(summary, summaryAppearance);
		ThemeEngine.applyStyle(summary);
		summary.setTextColor(ResourceUtils.getColor(context, android.R.attr.textColorSecondary));
		summary.setGravity(enabled ? Gravity.START : Gravity.CENTER);
		LinearLayout.LayoutParams summaryParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
				ViewGroup.LayoutParams.WRAP_CONTENT);
		summaryParams.topMargin = dp(4);
		text.addView(summary, summaryParams);
		Button action = null;
		if (!enabled) {
			action = new Button(context);
			action.setText(R.string.security_status_setup);
			action.setAllCaps(false);
			action.setMinHeight(dp(48));
			action.setFilterTouchesWhenObscured(true);
			ThemeEngine.applyStyle(action);
			InterfaceAppearance.standardCustomAction(action, true);
			LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
					ViewGroup.LayoutParams.WRAP_CONTENT);
			actionParams.topMargin = dp(12);
			actionParams.setMarginStart(dp(16));
			actionParams.setMarginEnd(dp(16));
			actionParams.bottomMargin = dp(16);
			root.addView(action, actionParams);
		} else {
			ImageView arrow = new ImageView(context);
			arrow.setImageResource(R.drawable.ic_rule_chevron);
			arrow.setColorFilter(ResourceUtils.getColor(context, android.R.attr.textColorSecondary));
			arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
			arrow.setRotation(root.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL ? 90 : -90);
			LinearLayout.LayoutParams arrowParams = new LinearLayout.LayoutParams(dp(24), dp(24));
			arrowParams.setMarginEnd(dp(12));
			root.addView(arrow, arrowParams);
		}
		InterfaceAppearance.standardCatalogCard(root, title, summary);
		return new Holder(root, title, summary, action);
	}

	@Override public void bindViewHolder(ViewHolder viewHolder) {
		super.bindViewHolder(viewHolder);
		Holder holder = (Holder) viewHolder;
		if (holder.action != null) holder.action.setOnClickListener(v -> performClick());
	}
}

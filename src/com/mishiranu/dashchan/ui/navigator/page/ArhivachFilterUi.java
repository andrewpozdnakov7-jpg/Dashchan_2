package com.mishiranu.dashchan.ui.navigator.page;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.chan.arhivach.ArhivachQuery;
import com.mishiranu.dashchan.util.OpaqueColors;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.AppearanceColors;
import com.mishiranu.dashchan.widget.AppearanceTypography;
import com.mishiranu.dashchan.widget.AppearanceTypography.Role;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.SafePasteEditText;
import com.mishiranu.dashchan.widget.TextInputAppearance;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.ArrayList;

/** Local presentation for the archive. Query ownership stays with the screen that opened the editor. */
final class ArhivachFilterUi {
	private final Context host;
	private final AppearanceColors colors;
	private final boolean modern;
	private final float density;

	ArhivachFilterUi(Context context) {
		host = context;
		density = ResourceUtils.obtainDensity(host);
		modern = InterfaceAppearance.isEnabled(host);
		ThemeEngine.Theme theme = ThemeEngine.getTheme(host);
		colors = AppearanceColors.standardInterface(theme.base == ThemeEngine.Theme.Base.DARK,
				theme.window, theme.accent, ResourceUtils.getColor(host, android.R.attr.textColorPrimary),
				ResourceUtils.getColor(host, R.attr.colorTextError));
	}

	private int dp(int value) { return Math.round(density * value); }

	private static int readable(int color, int surface) {
		return OpaqueColors.readable(color, surface, 4.5, OpaqueColors.Policy.INTERFACE_COMPATIBILITY);
	}

	TextView text(Role role, boolean secondary) {
		TextView view = new TextView(host);
		if (modern) AppearanceTypography.apply(view, role);
		else ThemeEngine.applyStyle(view);
		view.setTextColor(secondary ? colors.onSurfaceVariant : colors.onSurface);
		return view;
	}

	private ImageView icon(int resource, int color) {
		ImageView image = new ImageView(host);
		image.setImageResource(resource);
		image.setImageTintList(ColorStateList.valueOf(color));
		image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		return image;
	}

	void divider(LinearLayout parent) {
		View line = new View(host);
		line.setBackgroundColor(OpaqueColors.blend(colors.surface, colors.onSurface, .14f));
		line.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		parent.addView(line, -1, Math.max(1, dp(1)));
	}

	LinearLayout heading(int title, CharSequence count) {
		LinearLayout row = new LinearLayout(host);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setMinimumHeight(dp(48));
		row.setPadding(0, dp(8), 0, dp(4));
		TextView name = text(Role.TITLE_MEDIUM, false);
		name.setText(title);
		name.setAccessibilityHeading(true);
		row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
		if (count != null) {
			TextView value = text(Role.BODY_MEDIUM, true);
			value.setText(count);
			row.addView(value, -2, -2);
		}
		return row;
	}

	// Use the same scoped Material context as RuleEditorPage, without changing the Activity theme.
	ChipGroup chips() {
		boolean dark = ThemeEngine.getTheme(host).base == ThemeEngine.Theme.Base.DARK;
		ChipGroup group = new ChipGroup(new ContextThemeWrapper(host, dark
				? R.style.Theme_Slooop_RuleEditor_Dark : R.style.Theme_Slooop_RuleEditor_Light));
		group.setSingleLine(false);
		group.setChipSpacingHorizontal(dp(8));
		group.setChipSpacingVertical(0);
		return group;
	}

	void chip(ChipGroup group, String title, boolean remove, Runnable action) {
		String description = remove ? host.getString(R.string.arhivach_remove_tag, title) : title;
		if (!modern) {
			Button button = new Button(host);
			button.setAllCaps(false);
			button.setText(title);
			button.setContentDescription(description);
			button.setCompoundDrawablesRelativeWithIntrinsicBounds(remove ? 0 : R.drawable.ic_add, 0,
					remove ? R.drawable.ic_close : 0, 0);
			button.setCompoundDrawableTintList(ColorStateList.valueOf(button.getCurrentTextColor()));
			button.setOnClickListener(v -> action.run());
			group.addView(button);
			return;
		}
		Chip chip = new Chip(group.getContext());
		chip.setCheckable(false);
		chip.setText(title);
		chip.setEllipsize(TextUtils.TruncateAt.END);
		chip.setContentDescription(description);
		AppearanceTypography.apply(chip, Role.LABEL_LARGE);
		int fill = remove ? OpaqueColors.blend(colors.surface, colors.primary, .20f) : colors.surface;
		int ink = readable(colors.primary, fill);
		chip.setChipBackgroundColor(ColorStateList.valueOf(fill));
		chip.setChipStrokeColor(ColorStateList.valueOf(colors.outline));
		chip.setChipStrokeWidth(remove ? 0 : dp(1));
		chip.setTextColor(ink);
		chip.setRippleColor(ColorStateList.valueOf(colors.ripple));
		if (remove) {
			chip.setCloseIconResource(R.drawable.ic_close);
			chip.setCloseIconTint(ColorStateList.valueOf(ink));
			chip.setCloseIconVisible(true);
			chip.setCloseIconContentDescription(description);
			chip.setOnCloseIconClickListener(v -> action.run());
		} else {
			chip.setChipIconResource(R.drawable.ic_add);
			chip.setChipIconTint(ColorStateList.valueOf(ink));
			chip.setChipIconVisible(true);
		}
		chip.setChipMinHeight(Math.max(dp(32), chip.getLineHeight() + dp(12)));
		chip.setEnsureMinTouchTargetSize(true);
		chip.ensureAccessibleTouchTarget(dp(48));
		chip.setOnClickListener(v -> action.run());
		group.addView(chip);
	}

	LinearLayout period(int value, Runnable choose) {
		LinearLayout row = new LinearLayout(host);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setMinimumHeight(dp(56));
		row.setPadding(0, dp(8), 0, dp(8));
		ViewUtils.setSelectableItemBackground(row);
		TextView name = text(Role.BODY_LARGE, false);
		name.setText(R.string.arhivach_period);
		row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
		TextView selected = text(Role.BODY_LARGE, false);
		selected.setText(value);
		selected.setGravity(Gravity.END);
		row.addView(selected, new LinearLayout.LayoutParams(0, -2, 1.5f));
		row.addView(icon(R.drawable.ic_rule_chevron, colors.onSurfaceVariant), dp(24), dp(24));
		row.setOnClickListener(v -> choose.run());
		row.setFocusable(true);
		return row;
	}

	EditText search(String query) {
		EditText input = new SafePasteEditText(host);
		input.setSingleLine(true);
		input.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
		input.setHint(R.string.arhivach_find_tag);
		input.setText(query);
		input.setSelection(query.length());
		input.setMinHeight(dp(48));
		if (modern) {
			AppearanceTypography.apply(input, Role.BODY_LARGE);
			GradientDrawable fill = new GradientDrawable();
			fill.setColor(colors.surfaceContainer);
			fill.setCornerRadius(dp(24));
			input.setBackgroundTintList(null);
			input.setBackground(fill);
			input.setPaddingRelative(dp(16), dp(10), dp(16), dp(10));
			input.setTextColor(readable(colors.onSurface, colors.surfaceContainer));
			int hint = readable(colors.onSurfaceVariant, colors.surfaceContainer);
			input.setHintTextColor(hint);
			input.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_search, 0, 0, 0);
			input.setCompoundDrawableTintList(ColorStateList.valueOf(hint));
			input.setCompoundDrawablePadding(dp(8));
			TextInputAppearance.apply(input, colors.primary, colors.surfaceContainer);
		} else ThemeEngine.applyStyle(input);
		return input;
	}

	LinearLayout summary(ArhivachQuery query, Runnable edit, Runnable reset) {
		LinearLayout row = new LinearLayout(host);
		row.setGravity(Gravity.CENTER_VERTICAL);
		row.setBaselineAligned(false);
		Integer toolbar = InterfaceAppearance.standardStatusBarSurface(host);
		int ink = readable(colors.onSurface, toolbar != null ? toolbar : ThemeEngine.getTheme(host).primary);
		LinearLayout open = new LinearLayout(host);
		open.setGravity(Gravity.CENTER_VERTICAL);
		open.setBaselineAligned(false);
		open.setMinimumHeight(dp(48));
		open.setPaddingRelative(dp(12), dp(4), 0, dp(4));
		ViewUtils.setSelectableItemBackground(open);
		open.addView(icon(R.drawable.ic_arhivach_funnel, ink), dp(18), dp(18));
		ArrayList<String> conditions = new ArrayList<>();
		if (query.period() != ArhivachQuery.Period.ALL)
			conditions.add(host.getString(ArhivachFiltersFragment.periodLabel(query.period())));
		if (query.sort() != ArhivachQuery.Sort.DATE)
			conditions.add(host.getString(ArhivachFiltersFragment.sortLabel(query.sort())));
		String options = String.join(" · ", conditions);
		ArrayList<String> titles = new ArrayList<>();
		for (var tag : query.tags()) titles.add(tag.title());
		String first = titles.isEmpty() ? "" : titles.get(0);
		String rest = titles.size() > 1 ? " " + host.getString(R.string.arhivach_more_selected, titles.size() - 1) : "";
		String tail = options.isEmpty() ? "" : " · " + options;
		String single = first + rest + tail;
		TextView label = new androidx.appcompat.widget.AppCompatTextView(host) {
			@Override protected void onMeasure(int widthSpec, int heightSpec) {
				int width = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight();
				String line = options;
				if (!first.isEmpty()) {
					line = single;
					if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && getPaint().measureText(single) > width) {
						float room = Math.max(0, width - getPaint().measureText(rest) - 1);
						line = TextUtils.ellipsize(first, getPaint(), room, TextUtils.TruncateAt.END) + rest
								+ (options.isEmpty() ? "" : "\n" + options);
					}
				}
				if (!TextUtils.equals(getText(), line)) setText(line);
				super.onMeasure(widthSpec, heightSpec);
			}
		};
		if (modern) AppearanceTypography.apply(label, Role.BODY_MEDIUM);
		else ThemeEngine.applyStyle(label);
		label.setPaddingRelative(dp(8), 0, 0, 0);
		label.setTextColor(ink);
		label.setMaxLines(2);
		label.setEllipsize(TextUtils.TruncateAt.END);
		label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		open.addView(label, new LinearLayout.LayoutParams(0, -2, 1));
		if (!options.isEmpty()) titles.add(options);
		open.setContentDescription(host.getString(R.string.arhivach_filters) + ", " + String.join(", ", titles));
		open.setOnClickListener(v -> edit.run());
		open.setFocusable(true);
		row.addView(open, new LinearLayout.LayoutParams(0, -2, 1));
		ImageView clear = icon(R.drawable.ic_close, ink);
		clear.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
		clear.setContentDescription(host.getString(R.string.arhivach_clear_filters));
		clear.setPadding(dp(14), dp(14), dp(14), dp(14));
		ViewUtils.setSelectableItemBackground(clear);
		clear.setOnClickListener(v -> reset.run());
		clear.setFocusable(true);
		row.addView(clear, dp(48), dp(48));
		return row;
	}
}

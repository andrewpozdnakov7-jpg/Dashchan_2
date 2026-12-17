package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.shape.ShapeAppearanceModel;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.OpaqueColors;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.widget.AppearanceColors;
import com.mishiranu.dashchan.widget.AppearanceTypography;

/** Two separate accessible actions. Stack only if the natural button widths won't fit. */
final class VideoConversionActions extends LinearLayout {
	final MaterialButton start, format;
	private final View divider;
	private final boolean multiple;
	private int lastShape = -1;

	VideoConversionActions(Context context, AppearanceColors colors, boolean multiple) {
		super(context);
		this.multiple = multiple;
		setGravity(Gravity.CENTER_VERTICAL);
		int container = OpaqueColors.blend(colors.surface, colors.primary, .19f);
		int ink = OpaqueColors.readable(colors.primary, container, 4.5, OpaqueColors.Policy.INTERFACE_COMPATIBILITY);
		start = button(colors, container, ink);
		start.setIconResource(R.drawable.ic_video_conversion_swap);
		start.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_START);
		start.setIconPadding(dp(8));
		addView(start, new LayoutParams(0, -2, 1));
		divider = new View(context);
		divider.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		divider.setBackgroundColor(OpaqueColors.blend(container, ink, .40f));
		addView(divider, new LayoutParams(dp(1), dp(44)));
		format = button(colors, container, ink);
		format.setIconResource(R.drawable.ic_arrow_drop_down);
		format.setIconGravity(MaterialButton.ICON_GRAVITY_TEXT_END);
		format.setIconPadding(dp(4));
		format.setMinWidth(dp(88));
		format.setMinimumWidth(dp(88));
		addView(format, new LayoutParams(-2, -2));
		if (!multiple) {
			format.setVisibility(GONE);
			divider.setVisibility(GONE);
		}
	}

	private int dp(int value) { return Math.round(value * ResourceUtils.obtainDensity(getContext())); }

	private MaterialButton button(AppearanceColors colors, int container, int ink) {
		MaterialButton b = new MaterialButton(getContext());
		AppearanceTypography.apply(b, AppearanceTypography.Role.LABEL_LARGE);
		b.setAllCaps(false);
		b.setMinWidth(dp(48)); b.setMinimumWidth(dp(48));
		b.setMinHeight(dp(48)); b.setMinimumHeight(dp(48));
		b.setSingleLine(false);
		b.setMaxLines(Integer.MAX_VALUE);
		b.setEllipsize(null);
		b.setInsetLeft(0); b.setInsetRight(0);
		b.setInsetTop(dp(2)); b.setInsetBottom(dp(2));
		b.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
		b.setGravity(Gravity.CENTER);
		b.setStateListAnimator(null);
		b.setElevation(0f); b.setStrokeWidth(0);
		b.setIconSize(dp(20));
		b.setBackgroundTintList(tint(container, colors.surfaceContainer));
		ColorStateList content = tint(ink, colors.disabledContent);
		b.setTextColor(content); b.setIconTint(content);
		b.setRippleColor(ColorStateList.valueOf(colors.ripple));
		return b;
	}

	private static ColorStateList tint(int active, int disabled) {
		return new ColorStateList(new int[][] {{-android.R.attr.state_enabled}, {}}, new int[] {disabled, active});
	}

	void bind(String selected, boolean canStart, boolean canChoose) {
		setVisibility(selected != null ? VISIBLE : GONE);
		start.setEnabled(canStart && selected != null);
		format.setEnabled(multiple && canChoose);
		if (selected == null) return;
		String action = getContext().getString(R.string.slooop_video_convert_to, selected);
		String label = multiple ? getContext().getString(R.string.compression_convert) : action;
		if (!label.contentEquals(start.getText())) start.setText(label);
		start.setContentDescription(action);
		if (!selected.contentEquals(format.getText())) format.setText(selected);
		format.setContentDescription(getContext().getString(R.string.slooop_video_output_format, selected));
	}

	@Override protected void onMeasure(int widthSpec, int heightSpec) {
		int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
		boolean stack = false;
		if (multiple && MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) {
			start.measure(free, free);
			format.measure(free, free);
			stack = start.getMeasuredWidth() + dp(1) + format.getMeasuredWidth() > MeasureSpec.getSize(widthSpec);
		}
		setOrientation(stack ? VERTICAL : HORIZONTAL);
		divider.setVisibility(multiple && !stack ? VISIBLE : GONE);
		LayoutParams left = (LayoutParams) start.getLayoutParams();
		left.width = stack ? LayoutParams.MATCH_PARENT : 0;
		left.weight = stack ? 0 : 1;
		LayoutParams right = (LayoutParams) format.getLayoutParams();
		right.width = stack ? LayoutParams.MATCH_PARENT : LayoutParams.WRAP_CONTENT;
		right.topMargin = stack ? dp(4) : 0;
		boolean joined = multiple && !stack;
		boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
		int shape = !joined ? 0 : rtl ? 2 : 1;
		if (shape != lastShape) {
			lastShape = shape;
			float radius = dp(22);
			float a = joined && rtl ? 0 : radius;
			float b = joined && !rtl ? 0 : radius;
			start.setShapeAppearanceModel(corners(a, b));
			format.setShapeAppearanceModel(corners(b, a));
		}
		super.onMeasure(widthSpec, heightSpec);
	}

	private static ShapeAppearanceModel corners(float left, float right) {
		return ShapeAppearanceModel.builder().setTopLeftCornerSize(left).setBottomLeftCornerSize(left)
				.setTopRightCornerSize(right).setBottomRightCornerSize(right).build();
	}
}

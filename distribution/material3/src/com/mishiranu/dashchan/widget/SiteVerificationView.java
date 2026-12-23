package com.mishiranu.dashchan.widget;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static com.mishiranu.dashchan.widget.StandardAppearance.dp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.widget.AppearanceTypography.Role;

/** The page owns the challenge and all actions. This view only presents them. */
public final class SiteVerificationView extends ScrollView {
	private final AppearanceColors colors;
	private final LinearLayout column;
	private final boolean compact;
	private TextView message;

	private SiteVerificationView(Context context, boolean compact) {
		super(context);
		this.compact = compact;
		if (compact) setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
		colors = StandardAppearance.colors(context);
		setBackgroundColor(compact ? colors.surfaceContainer : colors.window);
		setFillViewport(!compact);
		column = new LinearLayout(context);
		column.setOrientation(LinearLayout.VERTICAL);
		column.setGravity(compact ? Gravity.END : Gravity.CENTER);
		int x = dp(this, compact ? 14 : 24);
		column.setPadding(x, dp(this, compact ? 8 : 16), x, dp(this, compact ? 4 : 16));
		addView(column, new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
	}

	@Override protected void onMeasure(int width, int height) {
		// In landscape or with large fonts keep the list usable and let the notice scroll.
		if (compact && MeasureSpec.getMode(height) == MeasureSpec.AT_MOST) {
			height = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(height) / 2, MeasureSpec.AT_MOST);
		}
		super.onMeasure(width, height);
	}

	public void setHost(String host) {
		message.setText(getContext().getString(compact ? R.string.site_access_request : R.string.site_access_human_body, host));
	}

	public static SiteVerificationView page(Context context, boolean animate,
			Runnable verify, Runnable retry, Runnable reset) {
		SiteVerificationView view = new SiteVerificationView(context, false);
		boolean small = context.getResources().getConfiguration().screenHeightDp < 740;
		view.column.addView(new Glance(context, view.colors, small, animate));
		TextView title = view.label(context.getString(R.string.site_access_human_title), Role.TITLE_LARGE);
		title.setAccessibilityHeading(true);
		title.setTypeface(title.getTypeface(), Typeface.BOLD);
		title.setPadding(0, dp(view, small ? 12 : 20), 0, 0);
		view.column.addView(title, WRAP_CONTENT, WRAP_CONTENT);
		TextView body = view.label("", Role.BODY_MEDIUM);
		view.message = body;
		body.setTextColor(view.colors.onSurfaceVariant);
		body.setPadding(0, dp(view, 8), 0, dp(view, small ? 16 : 24));
		view.column.addView(body, WRAP_CONTENT, WRAP_CONTENT);
		view.column.addView(view.action(R.string.site_access_verify, R.drawable.ic_arrow_forward, true, verify),
				WRAP_CONTENT, WRAP_CONTENT);
		Button second = view.action(R.string.site_access_retry_load, R.drawable.ic_refresh, false, retry);
		LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT);
		params.topMargin = dp(view, 8);
		view.column.addView(second, params);
		view.column.addView(view.action(R.string.site_access_reset_short, 0, false, reset), WRAP_CONTENT, WRAP_CONTENT);
		return view;
	}

	public static SiteVerificationView notice(Context context, Runnable verify, Runnable later) {
		SiteVerificationView view = new SiteVerificationView(context, true);
		LinearLayout row = new LinearLayout(context);
		row.setGravity(Gravity.CENTER_VERTICAL);
		int side = dp(view, 52);
		row.addView(image(context, R.drawable.pin_cat_neutral), side, side);
		TextView label = view.label("", Role.BODY_MEDIUM);
		view.message = label;
		label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
		label.setPaddingRelative(dp(view, 10), 0, 0, 0);
		row.addView(label, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
		view.column.addView(row, MATCH_PARENT, WRAP_CONTENT);
		LinearLayout actions = new LinearLayout(context) {
			@Override protected void onMeasure(int w, int h) {
				int required = 0;
				for (int i = 0; i < getChildCount(); i++) {
					View child = getChildAt(i);
					child.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
					required += child.getMeasuredWidth();
				}
				setOrientation(MeasureSpec.getMode(w) != MeasureSpec.UNSPECIFIED && required > MeasureSpec.getSize(w)
						? VERTICAL : HORIZONTAL);
				super.onMeasure(w, h);
			}
		};
		actions.setGravity(Gravity.END);
		actions.addView(view.action(R.string.site_access_verify, 0, false, verify), WRAP_CONTENT, WRAP_CONTENT);
		actions.addView(view.action(R.string.later, 0, false, later), WRAP_CONTENT, WRAP_CONTENT);
		view.column.addView(actions, MATCH_PARENT, WRAP_CONTENT);
		return view;
	}

	private TextView label(String text, Role role) {
		TextView view = new TextView(getContext());
		AppearanceTypography.apply(view, role);
		view.setTextColor(colors.onSurface);
		view.setText(text);
		view.setGravity(Gravity.CENTER);
		if (!compact) view.setMaxWidth(dp(this, 360));
		return view;
	}

	private Button action(int title, int icon, boolean filled, Runnable action) {
		Button button = new Button(getContext(), null, android.R.attr.borderlessButtonStyle);
		AppearanceTypography.apply(button, Role.LABEL_LARGE);
		button.setSingleLine(false);
		button.setMaxLines(Integer.MAX_VALUE);
		button.setEllipsize(null);
		button.setGravity(Gravity.CENTER);
		int base = compact ? colors.surfaceContainer : colors.window;
		int ink = filled ? colors.onPrimary : InterfaceAppearance.contrasting(colors.primary, base, 4.5);
		button.setTextColor(ink);
		GradientDrawable shape = StandardAppearance.shape(button, filled ? colors.primary : Color.TRANSPARENT, 48);
		if (!filled && icon != 0) shape.setStroke(Math.max(1, dp(this, 1)), colors.outline);
		button.setBackgroundTintList(null);
		button.setBackground(new RippleDrawable(ColorStateList.valueOf(colors.ripple), shape,
				StandardAppearance.shape(button, colors.onSurface, 48)));
		int x = dp(this, 10), y = dp(this, 8);
		button.setPadding(x, y, x, y);
		button.setMinHeight(dp(this, 48));
		button.setMinimumHeight(dp(this, 48));
		if (!compact) {
			button.setMinWidth(dp(this, 274));
			button.setMaxWidth(dp(this, 274));
		}
		String text = getContext().getString(title);
		if (icon != 0) {
			Drawable mark = getContext().getDrawable(icon).mutate();
			mark.setTint(ink);
			if (filled) mark.setAutoMirrored(true);
			mark.setBounds(0, 0, dp(this, 18), dp(this, 18));
			SpannableStringBuilder line = new SpannableStringBuilder(filled ? text + "  \ufffc" : "\ufffc  " + text);
			int start = filled ? line.length() - 1 : 0;
			line.setSpan(new ImageSpan(mark, ImageSpan.ALIGN_CENTER), start, start + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
			button.setText(line);
			button.setContentDescription(text);
		} else button.setText(text);
		button.setOnClickListener(v -> action.run());
		return button;
	}

	private static ImageView image(Context context, int id) {
		ImageView image = new ImageView(context);
		image.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		image.setScaleType(ImageView.ScaleType.FIT_CENTER);
		image.setImageResource(id);
		return image;
	}

	/** Both original drawables have the same transparent canvas. Never crop the layers separately. */
	private static final class Glance extends FrameLayout {
		private final FrameLayout face;
		private final ImageView glasses;
		private final TextView question;
		private final int side;
		private boolean pending;
		private ValueAnimator animator;

		Glance(Context context, AppearanceColors colors, boolean small, boolean animate) {
			super(context);
			setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
			setClipChildren(false);
			side = dp(this, small ? 123 : 158);
			View oval = new View(context);
			GradientDrawable halo = new GradientDrawable();
			halo.setShape(GradientDrawable.OVAL);
			halo.setColor(colors.primaryContainer);
			oval.setBackground(halo);
			oval.setRotation(-8);
			addView(oval, new LayoutParams(Math.round(side * 1.07f), Math.round(side * .88f), Gravity.CENTER));
			face = new FrameLayout(context);
			face.setClipChildren(false);
			face.addView(image(context, R.drawable.pin_cat_head), MATCH_PARENT, MATCH_PARENT);
			glasses = image(context, R.drawable.pin_cat_glasses);
			face.addView(glasses, MATCH_PARENT, MATCH_PARENT);
			face.setPivotX(side * .5f);
			face.setPivotY(side * .72f);
			glasses.setPivotX(side * .51f);
			glasses.setPivotY(side * .35f);
			addView(face, new LayoutParams(side, side, Gravity.CENTER));
			question = new TextView(context);
			question.setText("?");
			question.setTypeface(Typeface.DEFAULT_BOLD);
			// This glyph is part of the drawing, independent of the text below it.
			question.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, side * .228f);
			question.setIncludeFontPadding(false);
			question.setGravity(Gravity.CENTER);
			question.setTextColor(InterfaceAppearance.contrasting(colors.primary, colors.window, 3));
			int mark = dp(this, small ? 34 : 44);
			LayoutParams position = new LayoutParams(mark, mark, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
			question.setTranslationX(side * .51f);
			addView(question, position);
			pending = animate && InterfaceMotion.isEnabled() && ValueAnimator.areAnimatorsEnabled();
			pose(pending ? 0 : 600);
		}

		private static float phase(float time, int start, int end) {
			return InterfaceMotion.STANDARD.getInterpolation(Math.min(1f, Math.max(0f, (time - start) / (end - start))));
		}

		private void pose(float time) {
			float tilt = phase(time, 0, 245), rest = phase(time, 245, 490);
			face.setRotation(-5 * tilt + 2 * rest);
			face.setTranslationY(dp(this, 2) * (rest - tilt));
			float lower = phase(time, 75, 330), settle = phase(time, 330, 420);
			glasses.setTranslationY(side * (.098f * lower - .011f * settle));
			glasses.setRotation(2 * lower - settle);
			float appear = phase(time, 200, 400), finish = phase(time, 400, 600);
			question.setAlpha(appear);
			question.setRotation(-10 + 32 * appear - 7 * finish);
			question.setTranslationY(dp(this, 9) * (1 - appear));
			float scale = .5f + .59f * appear - .09f * finish;
			question.setScaleX(scale);
			question.setScaleY(scale);
		}

		@Override public void onVisibilityAggregated(boolean visible) {
			super.onVisibilityAggregated(visible);
			if (!visible) stop();
			else if (pending) {
				pending = false;
				if (!InterfaceMotion.isEnabled() || !ValueAnimator.areAnimatorsEnabled()) {
					pose(600);
					return;
				}
				animator = ValueAnimator.ofFloat(0, 600);
				animator.setStartDelay(540);
				animator.setDuration(600);
				animator.setInterpolator(new LinearInterpolator());
				animator.addUpdateListener(a -> pose((float) a.getAnimatedValue()));
				animator.start();
			}
		}

		private void stop() {
			if (animator == null) return;
			animator.cancel();
			animator = null;
			pose(600);
		}

		@Override protected void onDetachedFromWindow() {
			stop();
			super.onDetachedFromWindow();
		}
	}
}

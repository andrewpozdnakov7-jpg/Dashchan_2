package com.mishiranu.dashchan.ui.gallery;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ResourceUtils;
import java.util.List;

/**
 * One measured layout for the player, preferences and notice. Never reparent the active SeekBar.
 * Only the secondary grid fades. Gallery transitions own the alpha of the outer container.
 */
final class WidePlayerPanel extends ViewGroup {
	private final float density;
	private final int hit, inset;
	private final View plate;
	private final ScrollView shortcuts;
	private final View play;
	private final LinearLayout time;
	private final SeekBar seek;
	private final View[] actions;
	private final TextView label;
	private final boolean allowInline;
	private final boolean sample;
	private boolean inline, separateTime, dragging, blockShortcutGesture;
	private int barHeight, actionWidth, textHeight, gridHeight;
	private int shift = -1, bottomSpace;
	private ValueAnimator fade;
	private float emphasis;

	WidePlayerPanel(Context context, ImageButton play, LinearLayout time, SeekBar seek,
			List<View> left, List<View> right, int columns, boolean allowInline, boolean sample) {
		super(context);
		this.play = play;
		this.time = time;
		this.seek = seek;
		this.actions = right.toArray(new View[0]);
		this.allowInline = allowInline;
		this.sample = sample;
		density = ResourceUtils.obtainDensity(context);
		hit = dp(48);
		inset = dp(5);
		setMotionEventSplittingEnabled(false);
		shortcuts = new ScrollView(context);
		shortcuts.setVerticalScrollBarEnabled(false);
		shortcuts.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
		shortcuts.setBackground(PlayerControlsStyle.wideSurface(density, true));
		shortcuts.setClickable(true);
		if (!left.isEmpty()) {
			// VideoUnit already applied the standard 18 dp artwork and 11 sp speed label.
			AccessibilityManager access = context.getSystemService(AccessibilityManager.class);
			boolean large = getResources().getConfiguration().fontScale > 1.3f
					|| (access != null && access.isTouchExplorationEnabled());
			int pad = large ? 0 : dp(4);
			shortcuts.setPadding(dp(8), pad, dp(8), pad);
			if (large) {
				for (View action : left) PlayerControlsStyle.wideAction(action, density, false);
			}
			View grid = large ? new PlayerButtonsGrid(context, left, columns, 48)
					: PlayerControlsStyle.createButtonGrid(context, left, columns);
			shortcuts.addView(grid, new ScrollView.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
		} else shortcuts.setVisibility(GONE);
		addView(shortcuts);
		plate = new View(context);
		plate.setClickable(true);
		plate.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		plate.setBackground(PlayerControlsStyle.wideSurface(density, false));
		addView(plate);
		PlayerControlsStyle.wideAction(play, density, true);
		time.setPadding(0, 0, 0, 0);
		for (int i = 0; i < time.getChildCount(); i++) {
			TextView part = (TextView) time.getChildAt(i);
			PlayerControlsStyle.text(part, 12);
			part.setTextColor(i == 0 ? Color.WHITE : i == 1 ? 0xff9b9fa6 : 0xffc7cbd0);
		}
		time.setLayoutDirection(LAYOUT_DIRECTION_LTR);
		addView(seek);
		addView(play);
		addView(time);
		for (View action : actions) {
			PlayerControlsStyle.wideAction(action, density, false);
			addView(action);
		}
		label = new TextView(context);
		PlayerControlsStyle.text(label, 14);
		label.setShadowLayer(0, 0, 0, 0);
		// Fixed light label above video content. Both foreground and background are independent of the app theme.
		label.setTextColor(0xff171b21);
		GradientDrawable background = new GradientDrawable();
		background.setColor(0xffedf3fc);
		background.setCornerRadius(dp(32));
		label.setBackground(background);
		label.setPadding(dp(12), dp(4), dp(12), dp(4));
		label.setMinWidth(dp(64));
		label.setMinHeight(dp(32));
		label.setText("00:00");
		label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		label.setVisibility(INVISIBLE);
		label.setAlpha(0f);
		addView(label);
	}

	private int dp(int value) { return PlayerControlsStyle.dp(density, value); }
	private static int exact(int pixels) {
		return MeasureSpec.makeMeasureSpec(Math.max(0, pixels), MeasureSpec.EXACTLY);
	}
	private static int limit(int pixels) {
		return MeasureSpec.makeMeasureSpec(Math.max(0, pixels), MeasureSpec.AT_MOST);
	}

	@Override protected void onMeasure(int widthSpec, int heightSpec) {
		int width = MeasureSpec.getSize(widthSpec);
		int maxHeight = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED
				? Integer.MAX_VALUE / 4 : MeasureSpec.getSize(heightSpec);
		int inner = Math.max(0, width - 2 * inset);
		int natural = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
		int actionTextHeight = 0;
		actionWidth = 0;
		for (View action : actions) {
			int w = hit;
			if (action instanceof TextView) {
				action.measure(natural, natural);
				actionTextHeight = Math.max(actionTextHeight, action.getMeasuredHeight()
						- action.getPaddingTop() - action.getPaddingBottom());
				w = Math.min(Math.max(hit, action.getMeasuredWidth()), Math.max(hit, inner - hit * actions.length));
			}
			action.measure(exact(w), exact(hit));
			actionWidth += w;
		}
		// Measure the three parts even when the previous layout stacked them.
		int required = 0;
		for (int i = 0; i < time.getChildCount(); i++) {
			View part = time.getChildAt(i);
			part.measure(natural, natural);
			required += part.getMeasuredWidth();
		}
		boolean stack = required > inner;
		time.setOrientation(stack ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
		time.getChildAt(1).setVisibility(stack ? GONE : VISIBLE);
		time.measure(natural, natural);
		int text = time.getMeasuredWidth();
		textHeight = time.getMeasuredHeight();
		int free = inner - hit - actionWidth;
		int track = free - text - 2 * dp(12);
		inline = !stack && PlayerPanelSpec.inline(allowInline, width, track) && textHeight <= hit;
		separateTime = !inline && (stack || free < text + dp(6) || textHeight > hit);
		if (text > inner) {
			// Very large accessibility fonts or tiny windows: retain both clocks.
			time.measure(exact(inner), natural);
		}
		// Two contiguous 48 dp targets. Move only the artwork towards their common edge.
		int nextShift = !inline && !separateTime && Math.max(textHeight, actionTextHeight) <= hit - 2 * dp(8)
				? dp(8) : 0;
		if (nextShift != shift) {
			shift = nextShift;
			// Keep the padded height constant even when the clock wraps without a width change.
			seek.setPadding(seek.getPaddingLeft(), dp(8) + shift, seek.getPaddingRight(), dp(8) - shift);
			liftButton(play);
			for (View action : actions) {
				liftButton(action);
				action.measure(exact(action.getMeasuredWidth()), exact(hit));
			}
		}
		play.measure(exact(hit), exact(hit));
		int seekWidth = inline ? free - text : width;
		seek.measure(exact(seekWidth), exact(hit));
		barHeight = inline ? hit + dp(8) : 2 * hit + (separateTime ? textHeight + dp(4) : 0);
		int trimTop = inline ? 0 : shift > 0 ? shift : dp(5);
		plate.measure(exact(width), exact(barHeight - trimTop - shift));
		label.measure(limit(width), natural);
		// The lower touch target can use part of the 16 dp gallery margin. Previews own their margins.
		bottomSpace = sample ? 0 : dp(16) - shift;
		int gap = dp(8) - trimTop;
		int remaining = Math.max(0, maxHeight - barHeight - bottomSpace - gap);
		gridHeight = 0;
		if (shortcuts.getVisibility() != GONE) {
			// An unusually tall custom grid scrolls, leaving room for the center play button.
			int safeHeight = Math.min(remaining, Math.max(hit, remaining - dp(88)));
			shortcuts.measure(limit(width), limit(safeHeight));
			gridHeight = shortcuts.getMeasuredHeight();
		}
		int reserved = gridHeight > 0 ? gridHeight + gap : sample ? 0 : Math.min(dp(48), remaining);
		setMeasuredDimension(resolveSize(width, widthSpec), resolveSize(reserved + barHeight + bottomSpace, heightSpec));
	}

	private void liftButton(View button) {
		// Preserve the drawable size, including after any number of inline / stacked transitions.
		if (button instanceof ImageButton) {
			int pad = button.getPaddingLeft();
			button.setPadding(pad, pad - shift, pad, pad + shift);
		} else {
			button.setPadding(button.getPaddingLeft(), 0, button.getPaddingRight(), 2 * shift);
		}
	}

	private void place(View child, int start, int top) {
		int x = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? getWidth() - start - child.getMeasuredWidth() : start;
		child.layout(x, top, x + child.getMeasuredWidth(), top + child.getMeasuredHeight());
	}

	@Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
		int end = getHeight() - bottomSpace;
		int y = end - barHeight;
		int row = inline ? y + dp(4) : end - hit;
		int plateBottom = end - shift;
		plate.layout(0, plateBottom - plate.getMeasuredHeight(), getWidth(), plateBottom);
		if (shortcuts.getVisibility() != GONE) place(shortcuts, 0, 0);
		place(play, inset, row);
		place(time, separateTime ? inset + dp(4) : inset + hit,
				separateTime ? y + hit : row + (hit - textHeight) / 2 - shift);
		place(seek, inline ? inset + hit + time.getMeasuredWidth() : 0, inline ? row : y);
		int cursor = getWidth() - inset - actionWidth;
		for (View button : actions) {
			place(button, cursor, row);
			cursor += button.getMeasuredWidth();
		}
		int rail = seek.getTop() + hit / 2 + shift;
		int labelTop = Math.max(0, rail - dp(53) - label.getMeasuredHeight() / 2);
		label.layout(0, labelTop, label.getMeasuredWidth(), labelTop + label.getMeasuredHeight());
		moveLabel();
	}

	private void moveLabel() {
		float part = (float) seek.getProgress() / Math.max(1, seek.getMax());
		if (seek.getLayoutDirection() == LAYOUT_DIRECTION_RTL) part = 1f - part;
		int span = seek.getWidth() - seek.getPaddingLeft() - seek.getPaddingRight();
		int thumb = seek.getLeft() + seek.getPaddingLeft() + Math.round(part * span);
		label.setTranslationX(PlayerPanelSpec.tipLeft(thumb, label.getWidth(), getWidth()));
	}

	void progress() {
		if (!dragging || sample) return;
		String value = PlayerPanelSpec.clock(seek.getProgress(), seek.getMax());
		if (!value.contentEquals(label.getText())) label.setText(value);
		moveLabel();
	}

	void scrub(boolean active, boolean animate) {
		if (dragging == active && animate) return;
		dragging = active;
		if (fade != null) { fade.cancel(); fade = null; }
		shortcuts.setImportantForAccessibility(active || sample ? IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
				: IMPORTANT_FOR_ACCESSIBILITY_AUTO);
		if (active && !sample) {
			progress();
			label.setVisibility(VISIBLE);
		}
		float start = emphasis, startTip = label.getAlpha();
		float end = active ? 1f : 0f, endTip = active && !sample ? 1f : 0f;
		int duration = active ? InterfaceMotion.FADE_DURATION : InterfaceMotion.RECOVERY_DURATION;
		int delay = active && startTip == 0f ? 55 : 0;
		int tipDuration = active ? 125 : 95;
		int total = InterfaceMotion.duration(Math.max(duration, delay + tipDuration));
		if (!animate || total == 0 || !isAttachedToWindow()) {
			render(end, endTip);
			return;
		}
		fade = ValueAnimator.ofFloat(0f, total);
		fade.setDuration(total);
		fade.setInterpolator(null);
		fade.addUpdateListener(animator -> {
			float age = (float) animator.getAnimatedValue();
			float f = ease(age / duration);
			float tip = ease((age - delay) / tipDuration);
			render(start + (end - start) * f, startTip + (endTip - startTip) * tip);
		});
		fade.start();
	}

	private static float ease(float fraction) {
		return fraction <= 0f ? 0f : fraction >= 1f ? 1f : InterfaceMotion.STANDARD.getInterpolation(fraction);
	}

	private void render(float fraction, float tip) {
		emphasis = fraction;
		shortcuts.setAlpha(1f - (1f - PlayerPanelSpec.FADED_ALPHA) * fraction);
		PlayerControlsStyle.setScrubFraction(seek, fraction);
		label.setAlpha(tip);
		label.setScaleX(.94f + .06f * tip);
		label.setScaleY(label.getScaleX());
		label.setTranslationY(dp(3) * (1f - tip));
		if (!dragging && tip <= 0f) label.setVisibility(INVISIBLE);
	}

	@Override public boolean dispatchTouchEvent(MotionEvent event) {
		int action = event.getActionMasked();
		if (action == MotionEvent.ACTION_DOWN) {
			blockShortcutGesture = (dragging || shortcuts.getAlpha() < .99f) && event.getY() < gridHeight
					&& event.getX() >= shortcuts.getLeft() && event.getX() < shortcuts.getRight();
		}
		if (blockShortcutGesture) {
			if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_UP) blockShortcutGesture = false;
			return true;
		}
		return super.dispatchTouchEvent(event);
	}

	@Override protected void onDetachedFromWindow() {
		blockShortcutGesture = false;
		scrub(false, false);
		super.onDetachedFromWindow();
	}

	@Override protected LayoutParams generateDefaultLayoutParams() {
		return new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
	}
}

package com.mishiranu.dashchan.ui.posting;

import android.app.ActivityManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.RequiresApi;
import androidx.core.graphics.ColorUtils;
import androidx.recyclerview.widget.RecyclerView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.FontManager;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.OpaqueColors;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ThemeEngine;

/** Independent actions over a scrolling media grid. No media state or navigation lives here. */
final class AttachmentGalleryHeader extends LinearLayout {
	private static final PathInterpolator EASE_OUT = new PathInterpolator(.23f, 1f, .32f, 1f);
	private static final int FADE_MS = 380;
	private final ImageButton back, more;
	private final FrameLayout album;
	private final TextView title;
	private final Drawable triangle;
	private final RecyclerView grid;
	private final FrameLayout viewport;
	private final int windowColor, minRow;
	private final Path mask = new Path();
	private final RectF bounds = new RectF();
	private final Band band;
	private boolean target, initialized, available, moreTarget;

	AttachmentGalleryHeader(Context c, ThemeEngine.Theme theme, FrameLayout viewport, RecyclerView grid,
			Runnable goBack, Runnable chooseAlbum, Runnable showMenu) {
		super(c);
		this.viewport = viewport;
		this.grid = grid;
		windowColor = ColorUtils.setAlphaComponent(theme.window, 255);
		setGravity(Gravity.CENTER_VERTICAL);
		setPaddingRelative(dp(5), 0, dp(5), 0);
		setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
		setAlpha(0f);
		setVisibility(INVISIBLE);

		title = new TextView(c);
		title.setText(R.string.gallery);
		title.setTypeface(Typeface.create(FontManager.resolveTypeface(c, true), Typeface.BOLD));
		ViewUtils.setTextSizeScaled(title, 17);
		title.setIncludeFontPadding(false);
		title.setSingleLine(true);
		title.setEllipsize(TextUtils.TruncateAt.END);
		title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
		title.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		int surface = OpaqueColors.blend(OpaqueColors.over(theme.card, windowColor),
				OpaqueColors.over(theme.primary, windowColor), .08f);
		int ink = OpaqueColors.readable(title.getCurrentTextColor(), surface, 4.5, OpaqueColors.Policy.INTERFACE_COMPATIBILITY);
		int tint = glassTint(surface, ink);
		title.setTextColor(ink);
		triangle = c.getDrawable(R.drawable.ic_arrow_drop_down).mutate();
		// The 24dp vector has a 10 x 5dp triangle and its own optical spacing.
		triangle.setBounds(0, 0, dp(24), dp(24));
		triangle.setTint(ink);
		title.setCompoundDrawablePadding(0);

		back = new ImageButton(c);
		Drawable arrow = c.getDrawable(R.drawable.ic_arrow_back).mutate();
		arrow.setAutoMirrored(true);
		back.setImageDrawable(arrow);
		back.setImageTintList(ColorStateList.valueOf(ink));
		back.setScaleType(ImageView.ScaleType.CENTER);
		back.setContentDescription(c.getString(R.string.attachment_gallery_back));
		back.setOnClickListener(v -> goBack.run());
		decorate(back, tint, ink);
		back.setPadding(0, 0, 0, 0);
		addView(back, dp(48), dp(48));

		album = new FrameLayout(c) {
			@Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
		};
		album.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
		album.setFocusable(true);
		album.setOnClickListener(v -> chooseAlbum.run());
		decorate(album, tint, ink);
		album.setPaddingRelative(dp(19), 0, dp(14), 0);
		// The click target fills the pill, but the label and its triangle measure to their content.
		album.addView(title, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));
		minRow = Math.max(dp(48), Math.max(dp(24), title.getPaint().getFontMetricsInt(null)) + dp(4));
		album.setMinimumWidth(dp(98));
		LayoutParams ap = new LayoutParams(-2, minRow);
		ap.setMarginStart(dp(4)); // 4dp between hit boxes + 1dp inset at each edge = 6dp.
		addView(album, ap);
		View spacer = new View(c);
		spacer.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
		addView(spacer, new LayoutParams(0, 1, 1f));
		more = new ImageButton(c);
		more.setImageResource(R.drawable.ic_attachment_gallery_more);
		more.setImageTintList(ColorStateList.valueOf(ink));
		more.setScaleType(ImageView.ScaleType.CENTER);
		more.setPadding(0, 0, 0, 0);
		more.setContentDescription(c.getString(R.string.attachment_gallery_more));
		more.setOnClickListener(v -> showMenu.run());
		decorate(more, tint, ink);
		more.setEnabled(false); more.setVisibility(INVISIBLE); more.setAlpha(0f);
		more.setScaleX(.6f); more.setScaleY(.6f);
		addView(more, dp(48), dp(48));
		setAlbum(c.getString(R.string.gallery), false);
		back.setEnabled(false);
		ActivityManager memory = c.getSystemService(ActivityManager.class);
		band = Build.VERSION.SDK_INT >= 31 && (memory == null || !memory.isLowRamDevice())
				? new FrostedBand(dp(10)) : null;
	}

	private int dp(int n) { return AttachmentGalleryAlbums.dp(getContext(), n); }

	@Override protected void onMeasure(int widthSpec, int heightSpec) {
		int avail = MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight() - dp(104)
				- album.getPaddingLeft() - album.getPaddingRight();
		if (title.getMaxWidth() != Math.max(1, avail)) title.setMaxWidth(Math.max(1, avail));
		super.onMeasure(widthSpec, heightSpec);
	}

	int rowHeight(int windowWidth, int windowHeight) {
		int normal = Math.min(windowWidth, windowHeight) >= dp(600) ? 58 : windowWidth > windowHeight ? 48 : 56;
		return Math.max(dp(normal), minRow);
	}

	private static int glassTint(int color, int ink) {
		for (int a = 218; a < 255; a += 6) {
			int tint = ColorUtils.setAlphaComponent(color, a);
			if (OpaqueColors.contrast(ink, OpaqueColors.over(tint, Color.BLACK)) >= 4.5
					&& OpaqueColors.contrast(ink, OpaqueColors.over(tint, Color.WHITE)) >= 4.5) return tint;
		}
		return color;
	}

	private void decorate(View v, int tint, int ink) {
		GradientDrawable fill = new GradientDrawable();
		fill.setColor(tint);
		fill.setCornerRadius(dp(100)); // clamped to half the actual pill height (23dp by default)
		fill.setStroke(dp(1), ColorUtils.setAlphaComponent(ink, 24));
		RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 38)), fill, null);
		v.setBackgroundTintList(null);
		v.setBackground(new InsetDrawable(ripple, dp(1)));
		v.setStateListAnimator(null);
		v.setElevation(0);
	}

	View albumAnchor() { return album; }
	View moreAnchor() { return more; }
	void setAlbum(String label, boolean canChoose) {
		title.setText(label);
		title.setCompoundDrawablesRelative(null, null, canChoose ? triangle : null, null);
		album.setContentDescription(getResources().getString(R.string.attachment_gallery_album_named, label));
		setAvailable(canChoose);
	}
	void setAvailable(boolean canChoose) {
		available = canChoose;
		album.setEnabled(target && available);
	}

	void present(boolean show, boolean canOpenMenu) {
		boolean motion = isLaidOut() && InterfaceMotion.isEnabled() && InterfaceMotion.duration(FADE_MS) > 0;
		boolean menu = show && canOpenMenu;
		if (moreTarget != menu || (!motion && more.getAlpha() != (menu ? 1f : 0f))) {
			moreTarget = menu;
			more.animate().cancel();
			more.setEnabled(menu); more.setFocusable(menu);
			more.setImportantForAccessibility(menu ? IMPORTANT_FOR_ACCESSIBILITY_YES : IMPORTANT_FOR_ACCESSIBILITY_NO);
			if (menu) more.setVisibility(VISIBLE);
			float a = menu ? 1f : 0f, scale = menu ? 1f : .6f;
			if (initialized && motion) {
				more.animate().alpha(a).scaleX(scale).scaleY(scale).setDuration(FADE_MS).setInterpolator(EASE_OUT)
						.withEndAction(() -> { if (!moreTarget) more.setVisibility(INVISIBLE); }).start();
			} else {
				more.setAlpha(a); more.setScaleX(scale); more.setScaleY(scale);
				if (!menu) more.setVisibility(INVISIBLE);
			}
		}
		if (initialized && show == target && (motion || getAlpha() == (show ? 1f : 0f))) return;
		boolean animateChange = initialized && motion;
		initialized = true;
		target = show;
		animate().cancel();
		back.setEnabled(show);
		album.setEnabled(show && available);
		setImportantForAccessibility(show ? IMPORTANT_FOR_ACCESSIBILITY_AUTO : IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
		if (show) setVisibility(VISIBLE);
		if (!animateChange) {
			setAlpha(show ? 1f : 0f);
			if (!show) hide();
		} else {
			animate().alpha(show ? 1f : 0f).setDuration(FADE_MS).setInterpolator(EASE_OUT)
					.withEndAction(() -> { if (!target) hide(); }).start();
		}
	}

	private void hide() {
		setVisibility(INVISIBLE);
		if (band != null) band.clear();
	}
	boolean targetShown() { return target; }
	@Override public boolean dispatchTouchEvent(MotionEvent event) {
		return target && getAlpha() > 0f && super.dispatchTouchEvent(event);
	}

	private void addPill(View v) {
		float inset = dp(1);
		float dx = (1f - v.getScaleX()) * v.getWidth() / 2f, dy = (1f - v.getScaleY()) * v.getHeight() / 2f;
		bounds.set(v.getLeft()+inset+dx, v.getTop()+inset+dy, v.getRight()-inset-dx, v.getBottom()-inset-dy);
		float radius = bounds.height()/2f;
		mask.addRoundRect(bounds, radius, radius, Path.Direction.CW);
	}
	@Override protected void dispatchDraw(Canvas canvas) {
		// Sample just the band behind the controls. Never blur the text, the grid itself or another window.
		if (band != null && canvas.isHardwareAccelerated() && grid.canScrollVertically(-1)
				&& getWidth() > 0 && getHeight() > 0) {
			mask.rewind();
			addPill(back);
			addPill(album);
			if (more.getVisibility() == VISIBLE && more.getAlpha() > 0f) addPill(more);
			int save = canvas.save();
			canvas.clipPath(mask);
			band.draw(canvas, this, viewport, grid, windowColor);
			canvas.restoreToCount(save);
		}
		super.dispatchDraw(canvas);
	}

	void dispose() {
		animate().cancel(); more.animate().cancel();
		if (band != null) band.clear();
	}

	private interface Band {
		void draw(Canvas output, View header, View viewport, RecyclerView grid, int background);
		void clear();
	}

	@RequiresApi(31)
	private static final class FrostedBand implements Band {
		private final android.graphics.RenderNode node = new android.graphics.RenderNode("attachment gallery header");
		private final int bleed;
		FrostedBand(int radius) {
			bleed = Math.max(1, radius * 2);
			node.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(radius, radius, android.graphics.Shader.TileMode.CLAMP));
		}
		@Override public void draw(Canvas output, View header, View viewport, RecyclerView grid, int background) {
			int w = header.getWidth(), h = header.getHeight();
			node.setPosition(0, -bleed, w, h+bleed);
			Canvas c = node.beginRecording(w, h + 2*bleed);
			try {
				c.drawColor(background);
				float vx = viewport.getX()-header.getX(), vy = viewport.getY()-header.getY()+bleed;
				c.clipRect(vx, vy, vx+viewport.getWidth(), vy+viewport.getHeight());
				float x = vx+grid.getX()-grid.getScrollX(), y = vy+grid.getY()-grid.getScrollY();
				for (int i = 0; i < grid.getChildCount(); i++) {
					View tile = grid.getChildAt(i);
					float t = y+tile.getY();
					if (t >= h+2*bleed || t+tile.getHeight() <= 0 || tile.getVisibility() != VISIBLE) continue;
					int saved = c.save();
					c.translate(x+tile.getX(), t);
					tile.draw(c);
					c.restoreToCount(saved);
				}
			} finally { node.endRecording(); }
			output.drawRenderNode(node);
		}
		@Override public void clear() { if (node.hasDisplayList()) node.discardDisplayList(); }
	}
}

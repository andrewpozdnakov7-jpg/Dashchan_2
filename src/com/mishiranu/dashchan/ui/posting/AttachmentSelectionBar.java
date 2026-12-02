package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.text.LineBreaker;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import androidx.core.graphics.ColorUtils;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.widget.AppearanceColors;
import com.mishiranu.dashchan.widget.AppearanceTypography;
import com.mishiranu.dashchan.widget.ThemeEngine;

/** A single inset-aware anchor for both actions. Order is physical (the existing preference). */
final class AttachmentSelectionBar extends ViewGroup {
	final Button attach, review;
	private final int gap;
	private int limit = Integer.MAX_VALUE;

	AttachmentSelectionBar(Context c, boolean right) {
		super(c);
		gap = dp(c, 8);
		AppearanceColors p = palette(c, false);
		setBackground(pill(c, p.surfaceContainer));
		setPadding(dp(c, 10), dp(c, 4), dp(c, 10), dp(c, 4));
		setElevation(dp(c, 3));
		attach = action(c, true, false);
		review = action(c, false, false);
		// Child order also controls focus order; leave the buttons' text direction alone.
		addView(right ? review : attach); addView(right ? attach : review);
	}

	void setWindowLimit(int w) {
		int n = Math.max(1, w);
		if (limit != n) { limit = n; requestLayout(); }
	}

	static AppearanceColors palette(Context c, boolean media) {
		ThemeEngine.Theme theme = ThemeEngine.getTheme(c);
		return AppearanceColors.standardInterface(media || theme.base == ThemeEngine.Theme.Base.DARK,
				media ? c.getColor(R.color.standard_media_window) : theme.window, theme.accent,
				media ? c.getColor(R.color.standard_media_on_surface) : ResourceUtils.getColor(c, android.R.attr.textColorPrimary),
				ResourceUtils.getColor(c, R.attr.colorTextError));
	}

	static int dp(Context c, int n) { return Math.round(n * c.getResources().getDisplayMetrics().density); }
	static GradientDrawable pill(Context c, int color) {
		GradientDrawable s = new GradientDrawable(); s.setColor(color); s.setCornerRadius(dp(c, 100)); return s;
	}
	private static ColorStateList state(int on, int off) {
		return new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{off,on});
	}
	static Button action(Context c, boolean primary, boolean media) {
		AppearanceColors p = palette(c, media);
		Button b = new Button(c);
		b.setAllCaps(false); b.setSingleLine(false); b.setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE);
		b.setGravity(Gravity.CENTER); b.setMinWidth(dp(c,48)); b.setMinimumWidth(dp(c,48));
		b.setMinHeight(dp(c,48)); b.setMinimumHeight(dp(c,48));
		b.setStateListAnimator(null); b.setElevation(0); b.setBackgroundTintList(null);
		AppearanceTypography.apply(b, AppearanceTypography.Role.LABEL_LARGE);
		b.setMaxLines(Integer.MAX_VALUE); b.setEllipsize(null);
		int secondary = ColorUtils.calculateContrast(p.primary, p.surfaceContainer) >= 4.5 ? p.primary : p.onSurface;
		b.setTextColor(state(primary ? p.onPrimary : secondary, p.disabledContent));
		GradientDrawable fill = pill(c, Color.TRANSPARENT);
		fill.setColor(primary ? state(p.primary, p.disabledContainer) : ColorStateList.valueOf(Color.TRANSPARENT));
		RippleDrawable ripple = new RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(
				primary ? p.onPrimary : secondary, 40)), fill, pill(c, Color.WHITE));
		b.setBackground(new InsetDrawable(ripple, 0, dp(c,4), 0, dp(c,4)));
		b.setPaddingRelative(dp(c,primary?14:11),dp(c,5),dp(c,primary?16:11),dp(c,5));
		if (primary) {
			Drawable clip = c.getDrawable(R.drawable.ic_attach_gallery_clip).mutate();
			clip.setBounds(0,0,dp(c,18),dp(c,18)); clip.setTintList(b.getTextColors());
			b.setCompoundDrawablesRelative(clip,null,null,null); b.setCompoundDrawablePadding(dp(c,7));
		}
		b.setText(primary ? R.string.attachment_gallery_attach : R.string.attachment_gallery_view_selected);
		return b;
	}
	@Override protected void onMeasure(int wSpec, int hSpec) {
		int pad = getPaddingLeft()+getPaddingRight();
		int free = MeasureSpec.getMode(wSpec)==MeasureSpec.UNSPECIFIED ? limit : Math.min(limit,MeasureSpec.getSize(wSpec));
		int unspec = MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED);
		attach.measure(unspec,unspec); review.measure(unspec,unspec);
		int a=attach.getMeasuredWidth(), b=review.getMeasuredWidth();
		if (a+b+pad+gap>free) {
			// Let long translations/large fonts wrap independently; preserve both actions and their order.
			int available=Math.max(2,free-pad-gap), min=Math.min(dp(getContext(),48),available/2);
			int first=Math.max(min,Math.min(available-min,Math.round(available*(a/(float)(a+b)))));
			attach.measure(MeasureSpec.makeMeasureSpec(first,MeasureSpec.EXACTLY),unspec);
			review.measure(MeasureSpec.makeMeasureSpec(available-first,MeasureSpec.EXACTLY),unspec);
		}
		setMeasuredDimension(resolveSize(attach.getMeasuredWidth()+review.getMeasuredWidth()+gap+pad,wSpec),
				resolveSize(Math.max(attach.getMeasuredHeight(),review.getMeasuredHeight())+getPaddingTop()+getPaddingBottom(),hSpec));
	}
	@Override protected void onLayout(boolean changed,int l,int t,int r,int b) {
		int x=getPaddingLeft();
		for(int i=0;i<2;i++){View v=getChildAt(i);int y=(b-t-v.getMeasuredHeight())/2;
			v.layout(x,y,x+v.getMeasuredWidth(),y+v.getMeasuredHeight());x+=v.getMeasuredWidth()+gap;}
	}
	@Override protected LayoutParams generateDefaultLayoutParams(){return new LayoutParams(-2,-2);}
}

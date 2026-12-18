package com.mishiranu.dashchan.ui.posting;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import androidx.core.graphics.ColorUtils;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.InputGestureDiagnostics;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.List;
import java.util.function.IntToLongFunction;

/** A floating 48dp target, not an invisible rail over the right column. */
public final class AttachmentGalleryScrubber {
	private static final int MIN_EXCLUSIVE = 30, DATE_HOLD = 2000;
	private final FrameLayout parent, touch;
	private final RecyclerView grid;
	private final GridLayoutManager lm;
	private final AttachmentGalleryMonth date;
	private final Knob mark;
	private final IntToLongFunction secondsAt;
	private final Runnable onScrollChanged;
	private final int slop, edge;
	private final Runnable timeout;
	private final RecyclerView.OnScrollListener scrollListener;
	private final View.OnLayoutChangeListener layoutListener;
	private final boolean nativeScrollBarEnabled;
	private final int[] touchLocation = new int[2];
	private final View.OnLayoutChangeListener touchLayoutListener;
	private ValueAnimator gripAnimation;
	private OneShotPreDrawListener settling;
	private boolean expanded, eligible, held, moved, dateVisible, disposed, targeting;
	private boolean hostCaptured;
	private float down, initial, finger, grip;
	private int active = -1, top, bottom, travel, lastPosition = -1, direction = 1;
	private String spoken;

	public AttachmentGalleryScrubber(FrameLayout parent, RecyclerView grid, GridLayoutManager lm, ThemeEngine.Theme theme,
			IntToLongFunction secondsAt, Runnable onScrollChanged) {
		this.parent=parent; this.grid=grid; this.lm=lm; this.secondsAt=secondsAt;
		this.onScrollChanged=onScrollChanged;
		nativeScrollBarEnabled = grid.isVerticalScrollBarEnabled();
		Context c=parent.getContext();
		slop=ViewConfiguration.get(c).getScaledTouchSlop(); edge=dp(48);
		int fill = ColorUtils.setAlphaComponent(ColorUtils.blendARGB(Color.rgb(45,57,68), theme.accent, .12f), 246);
		date=new AttachmentGalleryMonth(c,fill,Color.WHITE);
		FrameLayout.LayoutParams bubble = new FrameLayout.LayoutParams(-1,-2,Gravity.RIGHT|Gravity.TOP);
		bubble.leftMargin=dp(6); bubble.rightMargin=dp(35); parent.addView(date,bubble);
		date.setAlpha(0f); date.setScaleX(.7f); date.setScaleY(.7f); date.setVisibility(View.INVISIBLE);
		timeout=() -> { if (!held) setDateVisible(false); };
		touch=new FrameLayout(c) {
			@Override public boolean dispatchTouchEvent(MotionEvent e) {
				return eligible && super.dispatchTouchEvent(e);
			}
			@Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
				super.onInitializeAccessibilityNodeInfo(info);
				info.setClassName(android.widget.SeekBar.class.getName()); info.setScrollable(true);
				info.setRangeInfo(new AccessibilityNodeInfo.RangeInfo(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT,
						0,100,100*position()));
				info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
				info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
				info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS);
			}
			@Override public boolean performAccessibilityAction(int action, Bundle args) {
				if (!eligible) return false;
				if (action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || action==AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
					seek(position() + (action==AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? .10f : -.10f));
					rejoinGrid(); scheduleHide(); return true;
				}
				if (action==AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId() && args!=null) {
					seek(args.getFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE)/100f);
					rejoinGrid(); scheduleHide(); return true;
				}
				return super.performAccessibilityAction(action,args);
			}
		};
		mark=new Knob(c,fill);
		mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
		touch.addView(mark,new FrameLayout.LayoutParams(-1,-1));
		touch.setContentDescription(c.getString(R.string.attachment_gallery_fast_scroll));
		touch.setVisibility(View.INVISIBLE); touch.setAlpha(0f); touch.setFocusable(false);
		touch.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
		parent.addView(touch,new FrameLayout.LayoutParams(edge,edge,Gravity.RIGHT|Gravity.TOP));
		touch.setOnClickListener(v -> { describe(rowAt(position())); if (!held) scheduleHide(); });
		touch.setOnTouchListener((v,e) -> event(e));
		touchLayoutListener = (v, l, t, r, b, ol, ot, or, ob) -> updateGestureExclusion();
		touch.addOnLayoutChangeListener(touchLayoutListener);
		scrollListener=new RecyclerView.OnScrollListener() {
			@Override public void onScrolled(RecyclerView v, int dx, int dy) {
				paint();
				if (!eligible || held || targeting) return;
				if (dy!=0 && v.getScrollState()==RecyclerView.SCROLL_STATE_SETTLING && Math.abs(dy)>dp(16)) {
					describe(lm.findFirstVisibleItemPosition()); scheduleHide();
				} else if (dy!=0 && dateVisible) describe(lm.findFirstVisibleItemPosition());
			}
			@Override public void onScrollStateChanged(RecyclerView v, int state) {
				if (state==RecyclerView.SCROLL_STATE_IDLE && dateVisible && !held) scheduleHide();
			}
		};
		layoutListener=(v,l,t,r,b,ol,ot,or,ob)->paint();
		grid.addOnScrollListener(scrollListener); grid.addOnLayoutChangeListener(layoutListener);
	}

	private boolean event(MotionEvent e) {
		switch (e.getActionMasked()) {
			case MotionEvent.ACTION_DOWN:
				if (!eligible) return false;
				float start=position(); cancelRejoin();
				grid.stopScroll(); held=true; moved=false; targeting=true; finger=initial=start;
				active=e.getPointerId(0); down=e.getRawY(); touch.removeCallbacks(timeout);
				touch.getParent().requestDisallowInterceptTouchEvent(true);
				onScrollChanged.run();
				describe(rowAt(finger));
				if (InputGestureDiagnostics.isRecording()) InputGestureDiagnostics.event(touch, "gallery_date_scrubber_down",
						"row=" + rowAt(finger));
				return true;
			case MotionEvent.ACTION_MOVE: {
				int i=e.findPointerIndex(active);
				if (!held || i<0 || travel<=0) return held;
				float delta=e.getRawY(i)-down;
				if (!moved && Math.abs(delta)>slop) { moved=true; setGrip(true); }
				if (moved) seek(initial+delta/travel);
				return true;
			}
			case MotionEvent.ACTION_POINTER_UP:
				if (held && e.getPointerId(e.getActionIndex())==active) release(false);
				return true;
			case MotionEvent.ACTION_CANCEL:
				if (InputGestureDiagnostics.isRecording()) InputGestureDiagnostics.event(touch, "gallery_date_scrubber_cancel", "");
				reset(); return true;
			case MotionEvent.ACTION_UP: release(true); return true;
			default: return held;
		}
	}

	/** The full-screen gallery routes a grabbed thumb at the host, even as the thumb moves. */
	public boolean dispatchHostTouchEvent(MotionEvent motion) {
		int action = motion.getActionMasked();
		if (action == MotionEvent.ACTION_DOWN) {
			hostCaptured = false;
			if (!eligible || touch.getVisibility() != View.VISIBLE) return false;
			touch.getLocationOnScreen(touchLocation);
			float x = motion.getRawX(), y = motion.getRawY();
			if (x < touchLocation[0] || x >= touchLocation[0] + touch.getWidth()
					|| y < touchLocation[1] || y >= touchLocation[1] + touch.getHeight()) return false;
			hostCaptured = event(motion);
			return hostCaptured;
		}
		if (!hostCaptured) return false;
		event(motion);
		if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) hostCaptured = false;
		return true;
	}
	private void release(boolean up) {
		if (!held) return;
		boolean click=up && !moved;
		held=false; active=-1; moved=false;
		touch.getParent().requestDisallowInterceptTouchEvent(false);
		setGrip(false);
		if (click) touch.performClick();
		rejoinGrid(); scheduleHide();
	}
	private void rejoinGrid() {
		cancelRejoin();
		// Last MOVE can precede layout. Don't snap back to yesterday's visible row on UP.
		settling=OneShotPreDrawListener.add(grid,() -> {
			settling=null;
			if (!held) {
				targeting=false;
				paint();
				onScrollChanged.run();
			}
		});
		grid.invalidate();
	}
	private void cancelRejoin() { if (settling!=null) { settling.removeListener(); settling=null; } }
	private void scheduleHide() {
		touch.removeCallbacks(timeout);
		if (!held && dateVisible) touch.postDelayed(timeout,DATE_HOLD);
	}

	private int dp(int n) { return AttachmentGalleryAlbums.dp(parent.getContext(),n); }
	private int count() { return grid.getAdapter()==null ? 0 : grid.getAdapter().getItemCount(); }
	private int stride() {
		View v=lm.getChildAt(0);
		return v!=null ? Math.max(1,lm.getDecoratedMeasuredHeight(v)) : 1;
	}
	private long extent() {
		long rows=((long)count()+lm.getSpanCount()-1)/lm.getSpanCount();
		return Math.max(0L,rows*stride()-grid.getHeight()+grid.getPaddingTop()+grid.getPaddingBottom());
	}
	private static float clamp(float n) { return Float.isNaN(n) ? 0f : Math.max(0f,Math.min(1f,n)); }
	private float actual() {
		int first=lm.findFirstVisibleItemPosition();
		View cell=first<0 ? null : lm.findViewByPosition(first);
		long max=extent();
		if (max<=0 || cell==null) return 0f;
		long px=(long)(first/lm.getSpanCount())*stride()-lm.getDecoratedTop(cell)+grid.getPaddingTop();
		return clamp((float)((double)px/max));
	}
	private float position() { return held || targeting ? finger : actual(); }
	private long offset(float p) { return Math.round((double)clamp(p)*extent()); }
	private int row(long px) {
		return (int)Math.min(count()-1L,px/stride()*lm.getSpanCount());
	}
	private int rowAt(float p) { return row(offset(p)); }
	private void seek(float p) {
		if (!eligible || count()==0) return;
		finger=clamp(p); targeting=true;
		long px=offset(finger); int target=row(px);
		place(finger); describe(target);
		if (InputGestureDiagnostics.isRecording()) InputGestureDiagnostics.event(touch, "gallery_date_scrubber_seek",
				"row=" + target + " count=" + count());
		lm.scrollToPositionWithOffset(target,-(int)(px%stride()));
	}
	private void place(float p) {
		float y=top+clamp(p)*travel;
		touch.setTranslationY(y); date.setTranslationY(y+(edge-date.getMeasuredHeight())/2f);
	}
	public void geometry(boolean full,int safeTop,int safeBottom) {
		expanded=full; top=safeTop; bottom=safeBottom; paint();
	}
	public void setRightInset(int inset) {
		FrameLayout.LayoutParams touchParams = (FrameLayout.LayoutParams) touch.getLayoutParams();
		FrameLayout.LayoutParams dateParams = (FrameLayout.LayoutParams) date.getLayoutParams();
		if (touchParams.rightMargin != inset) {
			touchParams.rightMargin = inset;
			dateParams.rightMargin = inset + dp(35);
			touch.setLayoutParams(touchParams);
			date.setLayoutParams(dateParams);
		}
	}
	void paint() {
		if (disposed) return;
		travel=parent.getHeight()-top-bottom-edge;
		boolean show=expanded && grid.getVisibility()==View.VISIBLE && count()>MIN_EXCLUSIVE && travel>0
				&& (grid.canScrollVertically(1) || grid.canScrollVertically(-1));
		if (eligible!=show) {
			eligible=show;
			if (!show) reset();
			if (nativeScrollBarEnabled) grid.setVerticalScrollBarEnabled(!show);
			touch.setFocusable(show);
			touch.setImportantForAccessibility(show ? View.IMPORTANT_FOR_ACCESSIBILITY_YES : View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
			fade(touch,show,100,false);
			updateGestureExclusion();
		}
		if (eligible) place(position());
	}

	private void updateGestureExclusion() {
		// Only the 48dp handle claims edge gestures; the rest of the window keeps system Back.
		touch.setSystemGestureExclusionRects(eligible && touch.getWidth() > 0 && touch.getHeight() > 0
				? List.of(new Rect(0, 0, touch.getWidth(), touch.getHeight())) : List.of());
	}
	private void describe(int index) {
		long sec=index<0 || index>=count() ? 0 : secondsAt.applyAsLong(index);
		if (sec<=0 || sec>Long.MAX_VALUE/1000L) {
			setDateVisible(false); lastPosition=-1; spoken=null; ViewCompat.setStateDescription(touch,null); return;
		}
		if (lastPosition>=0 && index!=lastPosition) direction=Integer.compare(index,lastPosition);
		lastPosition=index;
		String title=date.setDate(sec,direction,dateVisible);
		if (!title.equals(spoken)) { spoken=title; ViewCompat.setStateDescription(touch,title); }
		setDateVisible(true);
	}
	private void setDateVisible(boolean visible) {
		if (dateVisible==visible) return;
		dateVisible=visible; fade(date,visible,120,true);
	}
	private static boolean motion() { return InterfaceMotion.isEnabled() && InterfaceMotion.duration(120)>0; }
	private void fade(View v,boolean show,int ms,boolean scale) {
		v.animate().cancel();
		float a=show?1f:0f, s=show||!scale ? 1f:.7f;
		if (show) v.setVisibility(View.VISIBLE);
		if (!motion() || !v.isLaidOut()) {
			v.setAlpha(a); v.setScaleX(s); v.setScaleY(s);
			if (!show) v.setVisibility(View.INVISIBLE);
		} else {
			v.animate().alpha(a).scaleX(s).scaleY(s).setDuration(ms).setInterpolator(InterfaceMotion.STANDARD)
					.withEndAction(() -> { if (!(v==touch?eligible:dateVisible)) v.setVisibility(View.INVISIBLE); }).start();
		}
	}
	private void setGrip(boolean pressed) {
		if (gripAnimation!=null) { gripAnimation.cancel(); gripAnimation=null; }
		float dest=pressed?1f:0f;
		if (grip==dest || !motion()) { drawGrip(dest); return; }
		gripAnimation=ValueAnimator.ofFloat(grip,dest); gripAnimation.setDuration(120);
		gripAnimation.setInterpolator(InterfaceMotion.STANDARD);
		gripAnimation.addUpdateListener(a->drawGrip((float)a.getAnimatedValue())); gripAnimation.start();
	}
	private void drawGrip(float p) {
		grip=p; mark.invalidate(); date.setTranslationX(-dp(30)*p);
	}
	boolean isScrolling() { return held || targeting; }
	void quiet() { touch.removeCallbacks(timeout); setDateVisible(false); }
	public void reset() {
		boolean scrolling = isScrolling();
		if (held && touch.getParent()!=null) touch.getParent().requestDisallowInterceptTouchEvent(false);
		cancelRejoin(); targeting=held=moved=false; active=-1; lastPosition=-1; spoken=null;
		ViewCompat.setStateDescription(touch,null); quiet(); setGrip(false);
		if (scrolling && !disposed) onScrollChanged.run();
	}
	public void dispose() {
		disposed=true; reset();
		hostCaptured = false;
		eligible = false;
		updateGestureExclusion();
		if (nativeScrollBarEnabled) grid.setVerticalScrollBarEnabled(true);
		touch.removeOnLayoutChangeListener(touchLayoutListener);
		grid.removeOnScrollListener(scrollListener); grid.removeOnLayoutChangeListener(layoutListener);
		if (gripAnimation!=null) gripAnimation.cancel();
		touch.animate().cancel(); date.animate().cancel(); date.clear();
	}

	private final class Knob extends View {
		private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
		private final Path up=new Path(), downArrow=new Path();
		private final int fill;
		Knob(Context c,int fill) {
			super(c); this.fill=fill;
			float half=dp(9)/2f, high=dp(5);
			up.moveTo(-half,high/2); up.lineTo(0,-high/2); up.lineTo(half,high/2); up.close();
			downArrow.moveTo(-half,-high/2); downArrow.lineTo(0,high/2); downArrow.lineTo(half,-high/2); downArrow.close();
		}
		@Override protected void onDraw(Canvas c) {
			float r=dp(23), y=getHeight()/2f, left=getWidth()-dp(30);
			paint.setColor(fill); c.drawRoundRect(left,y-r,left+dp(48),y+r,r,r,paint);
			paint.setColor(Color.WHITE);
			int n=c.save(); c.translate(left+dp(16),y-dp(5)-grip*dp(2)); c.drawPath(up,paint); c.restoreToCount(n);
			n=c.save(); c.translate(left+dp(16),y+dp(5)+grip*dp(2)); c.drawPath(downArrow,paint); c.restoreToCount(n);
		}
	}
}

package com.mishiranu.dashchan.widget;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.os.Build;
import android.os.SystemClock;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.EdgeEffect;
import android.widget.OverScroller;
import com.mishiranu.dashchan.media.VideoDiagnostics;
import com.mishiranu.dashchan.util.InputGestureDiagnostics;
import com.mishiranu.dashchan.util.ResourceUtils;
import java.util.ArrayList;

@SuppressLint("ViewConstructor")
public class PhotoViewPager extends ViewGroup {
	// Keep the original release-only confirmation on affected hardware when the fix is enabled.
	private static final boolean TB375FC = MediaTouchHold.isTb375fc(Build.MODEL)
			|| MediaTouchHold.isTb375fc(Build.DEVICE) || MediaTouchHold.isTb375fc(Build.PRODUCT);

	private final int flingDistance;
	private final int minimumVelocity;
	private final int maximumVelocity;
	private final int touchSlop;

	private final OverScroller scroller;
	private final EdgeEffect edgeEffect;
	private final GestureDetector verticalTapDetector;
	private int verticalTapIndex = -1;
	private float verticalTapRawX;
	private float verticalTapRawY;

	private final Adapter adapter;
	private final ArrayList<PhotoView> photoViews = new ArrayList<>(3);

	private boolean active = true;
	private boolean verticalPagingMode;
	private boolean verticalPhotoGestures;
	private boolean photoGestureClaimed;
	private boolean multiplePointers;
	private int innerPadding;

	public PhotoViewPager(Context context, Adapter adapter) {
		super(context);
		setWillNotDraw(false);
		float density = ResourceUtils.obtainDensity(context);
		flingDistance = (int) (HorizontalPageScroll.FLING_DISTANCE_DP * density);
		ViewConfiguration configuration = ViewConfiguration.get(context);
		minimumVelocity = (int) (HorizontalPageScroll.MIN_FLING_VELOCITY_DP * density);
		maximumVelocity = configuration.getScaledMaximumFlingVelocity();
		touchSlop = configuration.getScaledTouchSlop();
		scroller = new OverScroller(context);
		edgeEffect = new EdgeEffect(context);
		this.adapter = adapter;
		// Recognize taps without forwarding events to PhotoView's scale/close gestures.
		verticalTapDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
			@Override
			public boolean onDown(MotionEvent event) { return true; }

			@Override
			public boolean onSingleTapConfirmed(MotionEvent event) {
				if (canDispatchVerticalTap()) {
					photoViews.get(slot(currentIndex)).dispatchDirectClick(event.getX(), event.getY());
				}
				return true;
			}

			@Override
			public boolean onDoubleTapEvent(MotionEvent event) {
				if (event.getActionMasked() == MotionEvent.ACTION_UP && canDispatchVerticalTap()) {
					photoViews.get(slot(currentIndex)).dispatchDirectDoubleClick(event.getX(), event.getY());
				}
				return true;
			}

			@Override
			public void onLongPress(MotionEvent event) {
				if (canDispatchVerticalTap()) {
					longTapConfirmed = true;
					if (InputGestureDiagnostics.isRecording()) InputGestureDiagnostics.event(PhotoViewPager.this,
							"gallery_media_hold", "gesture=" + event.getDownTime() + " source=vertical_timer");
					photoViews.get(slot(currentIndex)).dispatchDirectLongClick(event.getX(), event.getY());
				}
			}
		});
		for (int i = 0; i < 3; i++) {
			View view = adapter.onCreateView(this);
			super.addView(view, -1, generateDefaultLayoutParams());
			photoViews.add(adapter.getPhotoView(view));
		}
	}

	public interface Adapter {
		View onCreateView(ViewGroup parent);
		PhotoView getPhotoView(View view);
		void onPositionChange(PhotoViewPager view, int index, View centerView, View leftView, View rightView,
				boolean manually);
		void onSwipingStateChange(PhotoViewPager view, boolean swiping);
		boolean onVerticalGestureStart(PhotoViewPager view, float x, float y);
		void onVerticalGestureProgress(PhotoViewPager view, float distance);
		void onVerticalGestureEnd(PhotoViewPager view, boolean cancelled);
		default Object getPlaybackSpeedHoldTarget(PhotoViewPager view, float x, float y) { return null; }
		default boolean onStartPlaybackSpeedHold() { return false; }
		default void onEndPlaybackSpeedHold() {}
	}

	@Override
	protected LayoutParams generateDefaultLayoutParams() {
		return new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
	}

	@Override
	public void addView(View child, int index, LayoutParams params) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
		super.onMeasure(widthMeasureSpec, heightMeasureSpec);
		int childWidthMeasureSpec = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec),
				MeasureSpec.EXACTLY);
		int childHeightMeasureSpec = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(heightMeasureSpec),
				MeasureSpec.EXACTLY);
		for (int i = 0; i < getChildCount(); i++) {
			getChildAt(i).measure(childWidthMeasureSpec, childHeightMeasureSpec);
		}
	}

	@Override
	protected void onLayout(boolean changed, int l, int t, int r, int b) {
		int width = r - l;
		int height = b - t;
		int start = currentIndex * (width + innerPadding);
		scrollTo(start, 0);
		int current = (int) ((start + width / 2f) / (width + innerPadding));
		int left = (current - 1) * (width + innerPadding);
		for (int i = current - 1; i < current + 2; i++) {
			getChildAt(slot(i)).layout(left, 0, left + width, height);
			left += width + innerPadding;
		}
	}

	public void setActive(boolean active) {
		this.active = active;
		if (!active) {
			cancelMediaHold();
			cancelVerticalTapGesture();
		}
	}

	public void setVerticalPagingMode(boolean verticalPagingMode, boolean photoGestures) {
		photoGestures &= verticalPagingMode;
		if (this.verticalPagingMode != verticalPagingMode || verticalPhotoGestures != photoGestures) {
			cancelMediaHold();
			cancelVerticalTapGesture();
			this.verticalPagingMode = verticalPagingMode;
			verticalPhotoGestures = photoGestures;
			for (PhotoView photoView : photoViews) photoView.setSwipeToCloseEnabled(!verticalPagingMode);
			// This changes input routing, not the selected item. It is also called
			// from onPositionChange: redispatching that callback would reload the
			// player recursively before the new item has finished initialization.
			queueScrollFinish = false;
			scroller.abortAnimation();
			requestLayout();
			notifySwiping(false);
		}
	}

	public void setInnerPadding(int padding) {
		innerPadding = padding;
		requestLayout();
	}

	public void setCount(int count) {
		if (count > 0) {
			this.count = count;
			if (currentIndex >= count) {
				cancelMediaHold();
				currentIndex = count - 1;
			}
			requestLayout();
		}
	}

	public int getCount() {
		return count;
	}

	public void setCurrentIndex(int index) {
		if (index >= 0 && index < count) {
			cancelMediaHold();
			cancelVerticalTapGesture();
			currentIndex = index;
			updateCurrentScrollIndex(true);
		}
	}

	public int getCurrentIndex() {
		return currentIndex;
	}

	public View getCurrentView() {
		return getChildAt(slot(currentIndex));
	}

	private int slotOffset;

	private int slot(int index) { return Math.floorMod(index + slotOffset, 3); }

	public View getPageView(int index) {
		return index >= 0 && index < count ? getChildAt(slot(index)) : null;
	}

	/** Remap indices after insertion without detaching the current video surface. */
	public void rebaseCurrentIndex(int count, int index) {
		if (count <= 0 || index < 0 || index >= count) return;
		cancelMediaHold();
		cancelVerticalTapGesture();
		scroller.abortAnimation();
		queueScrollFinish = false;
		slotOffset = Math.floorMod(slot(currentIndex) - index, 3);
		this.count = count;
		currentIndex = index;
		previousIndex = index;
		requestLayout();
	}

	private void updateCurrentScrollIndex(boolean manually) {
		queueScrollFinish = false;
		scroller.abortAnimation();
		onScrollFinish(manually);
	}

	/** Bind the page already selected by a released swipe before another gesture captures it. */
	public boolean finishPendingPageSelection() {
		if (!queueScrollFinish) return false;
		scrollTo(currentIndex * (getWidth() + innerPadding), 0);
		updateCurrentScrollIndex(false);
		return true;
	}

	private void onScrollFinish(boolean manually) {
		requestLayout();
		notifySwiping(false);
		if (previousIndex != currentIndex || manually) {
			int centerIndex = slot(currentIndex);
			int leftIndex = slot(currentIndex - 1);
			int rightIndex = slot(currentIndex + 1);
			boolean hasLeft = currentIndex > 0;
			boolean hasRight = currentIndex < count - 1;
			View centerView = getChildAt(centerIndex);
			View leftView = hasLeft ? getChildAt(leftIndex) : null;
			View rightView = hasRight ? getChildAt(rightIndex) : null;
			adapter.onPositionChange(this, currentIndex, centerView, leftView, rightView, manually);
			previousIndex = currentIndex;
		}
	}

	private int count = 1;
	private int currentIndex = 0;
	private int previousIndex = -1;

	private boolean allowMove;
	private boolean lastEventToPhotoView;
	private boolean verticalGesture;

	private float startX;
	private float startY;
	private float startRawY;
	private float lastX;
	private int startScrollX;
	private boolean longTapConfirmed;
	private Object playbackSpeedHoldTarget;
	private boolean mediaHoldConsumed;
	private final MediaTouchHold touchHold = new MediaTouchHold();
	private final InputGestureDiagnostics.Trace touchTrace = new InputGestureDiagnostics.Trace();
	private int touchHoldIndex;

	private VelocityTracker velocityTracker;

	private final Runnable longTapRunnable = () -> {
		if (InputGestureDiagnostics.isRecording()) touchTrace.state(this, "gallery_media_hold",
				"source=placeholder_timer index=" + currentIndex);
		longTapConfirmed = true;
		PhotoView photoView = photoViews.get(slot(currentIndex));
		photoView.dispatchSimpleClick(true, startX, startY);
	};

	private void startMediaHold() {
		if (!active || !isAttachedToWindow() || !touchHold.isEligible() || mediaHoldConsumed
				|| touchHoldIndex != currentIndex || allowMove || verticalGesture || multiplePointers) return;
		boolean speed = playbackSpeedHoldTarget != null;
		if (speed) {
			if (playbackSpeedHoldTarget != adapter.getPlaybackSpeedHoldTarget(this, startX, startY)
					|| !adapter.onStartPlaybackSpeedHold()) return;
		} else if (!hasWindowFocus() || !touchHold.confirmGalleryMenu(SystemClock.uptimeMillis(), TB375FC)) {
			return;
		}
		// Consume the gesture before showing a dialog, which can synchronously take focus.
		mediaHoldConsumed = true;
		cancelVerticalTapGesture();
		if (lastEventToPhotoView) {
			long now = SystemClock.uptimeMillis();
			MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, startX, startY, 0);
			photoViews.get(slot(currentIndex)).dispatchSpecialTouchEvent(cancel);
			cancel.recycle();
		}
		if (velocityTracker != null) {
			velocityTracker.recycle();
			velocityTracker = null;
		}
		if (!speed) {
			if (InputGestureDiagnostics.isRecording()) touchTrace.state(this, "gallery_media_hold",
					"source=menu_timer index=" + currentIndex);
			photoViews.get(slot(currentIndex)).dispatchDirectLongClick(startX, startY);
		}
	}

	private final Runnable mediaHoldRunnable = this::startMediaHold;

	public void disqualifyPlaybackSpeedHold() {
		if (playbackSpeedHoldTarget == null) return;
		removeCallbacks(mediaHoldRunnable);
		touchHold.disqualify();
	}

	public void cancelMediaHold() {
		removeCallbacks(mediaHoldRunnable);
		touchHold.disqualify();
		if (mediaHoldConsumed && playbackSpeedHoldTarget != null) {
			playbackSpeedHoldTarget = null;
			adapter.onEndPlaybackSpeedHold();
		}
	}

	private boolean canDispatchVerticalTap() {
		return active && verticalPagingMode && isAttachedToWindow() && verticalTapIndex == currentIndex
				&& !verticalGesture;
	}

	private void cancelVerticalTapGesture() {
		verticalTapIndex = -1;
		long now = SystemClock.uptimeMillis();
		MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0);
		verticalTapDetector.onTouchEvent(cancel);
		cancel.recycle();
	}

	private void dispatchVerticalTapEvent(MotionEvent event) {
		int action = event.getActionMasked();
		if (action == MotionEvent.ACTION_DOWN) {
			verticalTapIndex = currentIndex;
			verticalTapRawX = event.getRawX();
			verticalTapRawY = event.getRawY();
		}
		if (verticalTapIndex < 0) return;
		if (action == MotionEvent.ACTION_CANCEL || event.getPointerCount() > 1
				|| Math.abs(event.getRawX() - verticalTapRawX) > touchSlop
				|| Math.abs(event.getRawY() - verticalTapRawY) > touchSlop) {
			cancelVerticalTapGesture();
		} else {
			verticalTapDetector.onTouchEvent(event);
		}
	}

	@Override
	protected void onDetachedFromWindow() {
		cancelMediaHold();
		playbackSpeedHoldTarget = null;
		mediaHoldConsumed = false;
		touchHold.clear();
		cancelVerticalTapGesture();
		removeCallbacks(longTapRunnable);
		super.onDetachedFromWindow();
	}

	@Override
	public boolean onInterceptTouchEvent(MotionEvent ev) {
		return true;
	}

	@SuppressLint("ClickableViewAccessibility")
	@Override
	public boolean onTouchEvent(MotionEvent event) {
		if (!active) {
			return false;
		}
		int action = event.getActionMasked();
		// Finish a pending page selection before routing the first touch to its media type.
		if (action == MotionEvent.ACTION_DOWN) {
			cancelMediaHold();
			mediaHoldConsumed = false;
			updateCurrentScrollIndex(false);
			playbackSpeedHoldTarget = adapter.getPlaybackSpeedHoldTarget(this, event.getX(), event.getY());
			touchHold.start(event, playbackSpeedHoldTarget != null);
			if (!touchHold.isEligible()) playbackSpeedHoldTarget = null;
			if (touchHold.isTracking()) removeCallbacks(longTapRunnable);
			touchHoldIndex = currentIndex;
			verticalTapDetector.setIsLongpressEnabled(!touchHold.isTracking());
		} else if (action != MotionEvent.ACTION_CANCEL && playbackSpeedHoldTarget != null
				&& !touchHold.isSameTouch(event)) {
			return true;
		}
		PhotoView photoView = photoViews.get(slot(currentIndex));
		boolean photoTouch = !verticalPagingMode || verticalPhotoGestures;
		boolean trackedHold = touchHold.isTracking();
		boolean wasEligible = touchHold.isEligible();
		boolean longPressOnRelease = touchHold.update(event, touchSlop) && touchHoldIndex == currentIndex
				&& !allowMove && !verticalGesture && !multiplePointers;
		boolean endOfTouch = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL;
		if (endOfTouch || wasEligible && !touchHold.isEligible()) cancelMediaHold();
		if (mediaHoldConsumed) {
			if (endOfTouch) {
				playbackSpeedHoldTarget = null;
				mediaHoldConsumed = false;
				touchHold.clear();
			}
			return true;
		}
		if (InputGestureDiagnostics.isRecording()) touchTrace.motion(this, "gallery_media_touch", event,
				"index=" + currentIndex + " hasImage=" + photoView.hasImage() + " vertical=" + verticalPagingMode
						+ " moved=" + allowMove + " trackedHold=" + trackedHold
						+ " longPressOnRelease=" + longPressOnRelease
						+ " holdThresholdMs=" + ViewConfiguration.getLongPressTimeout());
		if (endOfTouch) touchHold.clear();
		if (verticalPagingMode && !verticalPhotoGestures) {
			if (longPressOnRelease) cancelVerticalTapGesture();
			else dispatchVerticalTapEvent(event);
		}
		if (verticalPhotoGestures && event.getPointerCount() > 1) {
			photoGestureClaimed = true;
			multiplePointers = true;
			removeCallbacks(longTapRunnable);
		}
		switch (action) {
			case MotionEvent.ACTION_DOWN: {
				photoGestureClaimed = verticalPhotoGestures && photoView.isZoomed();
				multiplePointers = false;
				if (photoTouch) {
					photoView.setTimedLongPressEnabled(!trackedHold);
					photoView.dispatchSpecialTouchEvent(event);
				}
				allowMove = false;
				verticalGesture = false;
				lastEventToPhotoView = photoTouch;
				startX = lastX = event.getX();
				startY = event.getY();
				startRawY = event.getRawY();
				startScrollX = getScrollX();
				longTapConfirmed = false;
				velocityTracker = VelocityTracker.obtain();
				velocityTracker.addMovement(event);
				if (photoTouch && !trackedHold) {
					postDelayed(longTapRunnable, ViewConfiguration.getDoubleTapTimeout());
				}
				if (touchHold.isEligible() && (playbackSpeedHoldTarget != null || !TB375FC)) {
					postDelayed(mediaHoldRunnable, ViewConfiguration.getLongPressTimeout());
				}
				return true;
			}
			case MotionEvent.ACTION_MOVE: {
				float x = event.getX();
				float y = event.getY();
				// Vertical paging translates this view; local coordinates would feed that
				// translation back into the next swipe update and make the video oscillate.
				float verticalDistance = verticalPagingMode ? startRawY - event.getRawY() : startY - y;
				if (verticalGesture) {
					adapter.onVerticalGestureProgress(this, verticalDistance);
					return true;
				}
				float previousX = x;
				float previousY = y;
				boolean previousValid = false;
				boolean singlePointer = event.getPointerCount() == 1;
				if (event.getHistorySize() > 0) {
					previousX = event.getHistoricalX(0);
					previousY = event.getHistoricalY(0);
					// Don't track repeating movements
					if (previousX == x && previousY == y && singlePointer) {
						return true;
					}
					previousValid = true;
				}
				if (!allowMove) {
					float distanceX = Math.abs(x - startX);
					float distanceY = Math.abs(y - startY);
					if (distanceX <= touchSlop && distanceY <= touchSlop) {
						// Too short movement, skip it
						return true;
					}
					removeCallbacks(longTapRunnable);
					allowMove = true;
					// Once per gesture, never per MOVE: explain rejection before the adapter is called.
					if (verticalPagingMode && VideoDiagnostics.isExtendedRecording()
							&& (!singlePointer || photoGestureClaimed || distanceY <= distanceX)) {
						VideoDiagnostics.recordUi("gallery vertical_gesture route_reject index=" + currentIndex
								+ " reason=" + (!singlePointer ? "multiple_pointers"
										: photoGestureClaimed ? "photo_pan_or_pinch" : "horizontal")
								+ " pointers=" + event.getPointerCount() + " dx=" + distanceX + " dy=" + distanceY
								+ " " + photoView.getGestureDiagnosticState());
					}
					if (singlePointer && !photoGestureClaimed && distanceY > distanceX
							&& adapter.onVerticalGestureStart(this, startX, startY)) {
						verticalGesture = true;
						if (lastEventToPhotoView) {
							MotionEvent cancelEvent = MotionEvent.obtain(event);
							cancelEvent.setAction(MotionEvent.ACTION_CANCEL);
							photoView.dispatchSpecialTouchEvent(cancelEvent);
							cancelEvent.recycle();
						}
						lastEventToPhotoView = false;
						notifySwiping(false);
						adapter.onVerticalGestureProgress(this, verticalDistance);
						return true;
					}
				}
				if (verticalPagingMode) {
					if (verticalPhotoGestures) photoView.dispatchSpecialTouchEvent(event);
					lastEventToPhotoView = verticalPhotoGestures;
					lastX = x;
					return true;
				}
				boolean sendToPhotoView = count == 1 || photoView.isScaling();
				int currentScrollX = getScrollX();
				// Scrolling right means scroll to right view (so finger moves left)
				boolean scrollingRight = x < lastX;
				boolean canScrollLeft = photoView.canScrollLeft();
				boolean canScrollRight = photoView.canScrollRight();
				boolean canScrollPhotoView = canScrollLeft && !scrollingRight || canScrollRight && scrollingRight;
				boolean canScalePhotoView = !singlePointer;
				if (startScrollX == currentScrollX) {
					if (!sendToPhotoView) {
						if (canScrollPhotoView || canScalePhotoView) {
							sendToPhotoView = true;
						} else if (previousValid) {
							float vX = x - previousX;
							float vY = y - previousY;
							float length = (float) Math.sqrt(vX * vX + vY * vY);
							float angle = (float) (Math.acos(Math.abs(vX / length)) * 180f / Math.PI);
							// angle >= 30 means vertical movement (angle is from 0 to 90)
							if (angle >= 30f) {
								sendToPhotoView = true;
							}
						}
					}
				}
				if (sendToPhotoView) {
					startX += x - lastX;
					photoView.dispatchSpecialTouchEvent(event);
					notifySwiping(false);
				} else {
					int width = getWidth();
					int deltaX = (int) (startX - x);
					int desiredScroll = startScrollX + deltaX;
					int actualScroll = HorizontalPageScroll.clamp(desiredScroll, 0, (count - 1) * (width + innerPadding));
					boolean canFocusPhotoView = currentScrollX < startScrollX && actualScroll >= startScrollX ||
							currentScrollX > startScrollX && actualScroll <= startScrollX;
					if (canFocusPhotoView && canScrollPhotoView) {
						// Fix scrolling to make PhotoView fill PhotoViewPager
						// to ensure sendToPhotoView = true on next touch event
						startX -= actualScroll - startScrollX;
						actualScroll = startScrollX;
					}
					if (desiredScroll > actualScroll) {
						if (!scrollingRight) {
							startX = x;
						}
						edgeEffect.onPull((float) (desiredScroll - actualScroll) / width);
						invalidate();
					} else if (desiredScroll < actualScroll) {
						if (scrollingRight) {
							startX = x;
						}
						edgeEffect.onPull((float) (actualScroll - desiredScroll) / width);
						invalidate();
					} else {
						notifySwiping(true);
					}
					scrollTo(actualScroll, 0);
					velocityTracker.addMovement(event);
					photoView.dispatchIdleMoveTouchEvent(event);
				}
				lastEventToPhotoView = sendToPhotoView;
				lastX = x;
				return true;
			}
			case MotionEvent.ACTION_CANCEL:
			case MotionEvent.ACTION_UP: {
				if (verticalGesture) {
					verticalGesture = false;
					playbackSpeedHoldTarget = null;
					adapter.onVerticalGestureEnd(this, action == MotionEvent.ACTION_CANCEL);
					if (velocityTracker != null) {
						velocityTracker.recycle();
						velocityTracker = null;
					}
					removeCallbacks(longTapRunnable);
					edgeEffect.onRelease();
					return true;
				}
				if (photoTouch && !longPressOnRelease && (lastEventToPhotoView || action == MotionEvent.ACTION_CANCEL)) {
					photoView.dispatchSpecialTouchEvent(event);
				} else if (photoTouch) {
					MotionEvent fakeEvent = MotionEvent.obtain(event);
					fakeEvent.setAction(MotionEvent.ACTION_CANCEL);
					photoView.dispatchSpecialTouchEvent(fakeEvent);
					fakeEvent.recycle();
				}
				int index = currentIndex;
				int velocity = 0;
				if (action == MotionEvent.ACTION_UP) {
					int deltaX = (int) (startX - event.getX());
					velocityTracker.computeCurrentVelocity(1000, maximumVelocity);
					velocity = (int) velocityTracker.getXVelocity(0);
					if (!verticalPagingMode) {
						index = determineTargetIndex(velocity, deltaX);
					}
					if (longPressOnRelease) {
						// A queued up event can overtake the timer. Keep it from opening the file menu.
						if (playbackSpeedHoldTarget == null) {
							if (InputGestureDiagnostics.isRecording()) InputGestureDiagnostics.event(this,
									"gallery_media_hold", "gesture=" + event.getDownTime() + " source=release durationMs="
											+ (event.getEventTime() - event.getDownTime()));
							photoView.dispatchDirectLongClick(startX, startY);
						}
					} else if (!allowMove && !longTapConfirmed && photoTouch && !multiplePointers) {
						photoView.dispatchSimpleClick(false, event.getX(), event.getY());
					}
				}
				velocityTracker.recycle();
				velocityTracker = null;
				playbackSpeedHoldTarget = null;
				removeCallbacks(longTapRunnable);
				smoothScrollTo(index, velocity);
				currentIndex = index;
				edgeEffect.onRelease();
				return true;
			}
			case MotionEvent.ACTION_POINTER_UP: {
				if (verticalPagingMode && !verticalPhotoGestures) {
					return true;
				}
				// Replace active pointer
				if (event.getActionIndex() == 0) {
					float deltaX = event.getX(1) - event.getX(0);
					float deltaY = event.getY(1) - event.getY(0);
					startX += deltaX;
					startY += deltaY;
					lastX += deltaX;
				}
			}
			default: {
				if (photoTouch && !verticalGesture) {
					photoView.dispatchSpecialTouchEvent(event);
				}
				return true;
			}
		}
	}

	@Override
	public void draw(Canvas canvas) {
		super.draw(canvas);
		if (!edgeEffect.isFinished() && (currentIndex == 0 || currentIndex == count - 1)) {
			int width = getWidth();
			int height = getHeight();
			canvas.save();
			if (currentIndex == 0) {
				canvas.rotate(270f);
				canvas.translate(-height, 0f);
			} else {
				canvas.rotate(90f);
				canvas.translate(0f, -((count - 1) * (width + innerPadding) + width));
			}
			edgeEffect.setSize(height, width);
			boolean invalidate = edgeEffect.draw(canvas);
			canvas.restore();
			if (invalidate) {
				invalidate();
			}
		}
	}

	private int determineTargetIndex(int velocity, int deltaX) {
		return HorizontalPageScroll.targetIndex(currentIndex, count, getWidth(), deltaX, velocity,
				flingDistance, minimumVelocity);
	}

	private void smoothScrollTo(int index, int velocity) {
		int startX = getScrollX();
		int endX = index * (getWidth() + innerPadding);
		int deltaX = endX - startX;
		if (startX != endX) {
			int duration = HorizontalPageScroll.settleDuration(deltaX, getWidth(), velocity, minimumVelocity);
			queueScrollFinish = true;
			notifySwiping(true);
			scroller.startScroll(startX, 0, deltaX, 0, duration);
			invalidate();
		} else {
			onScrollFinish(false);
		}
	}

	private boolean swiping = false;

	private void notifySwiping(boolean swiping) {
		if (this.swiping != swiping) {
			this.swiping = swiping;
			post(swiping ? swipingStateRunnableTrue : swipingStateRunnableFalse);
		}
	}

	private final Runnable swipingStateRunnableTrue = new SwipingStateRunnable(true);
	private final Runnable swipingStateRunnableFalse = new SwipingStateRunnable(false);

	private class SwipingStateRunnable implements Runnable {
		private final boolean swiping;

		public SwipingStateRunnable(boolean swiping) {
			this.swiping = swiping;
		}

		@Override
		public void run() {
			adapter.onSwipingStateChange(PhotoViewPager.this, swiping);
		}
	}

	private boolean queueScrollFinish = false;

	@Override
	public void computeScroll() {
		if (scroller.isFinished()) {
			if (queueScrollFinish) {
				queueScrollFinish = false;
				onScrollFinish(false);
			}
		} else if (scroller.computeScrollOffset()) {
			scrollTo(scroller.getCurrX(), 0);
			invalidate();
		}
	}
}

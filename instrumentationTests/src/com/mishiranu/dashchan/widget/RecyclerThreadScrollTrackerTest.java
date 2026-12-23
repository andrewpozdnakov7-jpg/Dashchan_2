package com.mishiranu.dashchan.widget;

import static org.junit.Assert.*;
import static com.mishiranu.dashchan.widget.ExpandedThreadScrollState.Decision.*;
import android.animation.ValueAnimator;
import android.content.Context;
import android.os.SystemClock;
import android.widget.FrameLayout;
import android.widget.Toolbar;
import android.view.View;
import android.view.ViewGroup;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.test.core.app.ActivityScenario;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Prepared actual-consumed-scroll fixtures. No device test execution implied. */
@RunWith(AndroidJUnit4.class)
public class RecyclerThreadScrollTrackerTest {
	private static final class Rows extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
		int count; final int height;
		Rows(int count, int height) { this.count = count; this.height = height; }
		@NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
			View view = new View(parent.getContext());
			view.setLayoutParams(new RecyclerView.LayoutParams(-1, height));
			return new RecyclerView.ViewHolder(view) {};
		}
		@Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {}
		@Override public int getItemCount() { return count; }
	}
	private static RecyclerView list(int count, int rowHeight) {
		Context context = ThemeEngine.attach(InstrumentationRegistry.getInstrumentation().getTargetContext());
		RecyclerView list = new RecyclerView(context); list.setItemAnimator(null);
		list.setLayoutManager(new LinearLayoutManager(context)); list.setPadding(0, 24, 0, 16);
		list.setAdapter(new Rows(count, rowHeight)); layout(list); return list;
	}
	private static void layout(RecyclerView list) {
		list.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
				View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY));
		list.layout(0, 0, 400, 600);
	}
	private static final class Listener implements RecyclerScrollTracker.OnScrollListener {
		final IdentityHashMap<RecyclerView, List<ExpandedThreadScrollState.Decision>> events = new IdentityHashMap<>();
		@Override public void onScroll(ViewGroup view, boolean down, int count, boolean first, boolean last) {
			throw new AssertionError("A thread must not enter the legacy last-item policy");
		}
		@Override public void onThreadScroll(RecyclerView view, ExpandedThreadScrollState.Decision decision) {
			List<ExpandedThreadScrollState.Decision> list = events.get(view);
			if (list == null) { list = new ArrayList<>(); events.put(view, list); }
			list.add(decision);
		}
		ExpandedThreadScrollState.Decision last(RecyclerView view) {
			List<ExpandedThreadScrollState.Decision> list = events.get(view);
			return list != null && !list.isEmpty() ? list.get(list.size() - 1) : KEEP;
		}
	}

	@Test public void partialOpAndOneTallPostAreNotMistakenForTheActualTop() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			RecyclerView tall = list(1, 1800);
			assertTrue(RecyclerScrollTracker.isThreadAtStart(tall));
			assertTrue(tall.canScrollVertically(1)); tall.scrollBy(0, 40);
			assertEquals(0, ((LinearLayoutManager) tall.getLayoutManager()).findFirstVisibleItemPosition());
			assertFalse(RecyclerScrollTracker.isThreadAtStart(tall));
			tall.scrollBy(0, 100000); assertFalse(RecyclerScrollTracker.isThreadAtStart(tall));
			tall.scrollBy(0, -100000); assertTrue(RecyclerScrollTracker.isThreadAtStart(tall));
			RecyclerView shortList = list(2, 100);
			assertFalse(shortList.canScrollVertically(-1)); assertFalse(shortList.canScrollVertically(1));
			assertTrue(RecyclerScrollTracker.isThreadAtStart(shortList));
		});
	}

	@Test public void arrivingAtBottomAndAppendingWithoutConsumedDyNeverShowTheToolbar() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			RecyclerView view = list(30, 100); Listener listener = new Listener();
			RecyclerScrollTracker tracker = new RecyclerScrollTracker(listener); tracker.attach(view, true);
			try {
				view.scrollBy(0, 100000); assertEquals(HIDE, listener.last(view));
				listener.events.get(view).clear();
				view.scrollBy(0, 3); // Unconsumed motion at the actual bottom.
				Rows rows = (Rows) view.getAdapter(); int old = rows.count; rows.count += 4;
				rows.notifyItemRangeInserted(old, 4); layout(view);
				for (ExpandedThreadScrollState.Decision event : listener.events.get(view)) assertNotEquals(SHOW, event);
			} finally { tracker.detach(view); }
		});
	}

	private static Object field(ExpandedScreen screen, String name) {
		try {
			var field = ExpandedScreen.class.getDeclaredField(name);
			field.setAccessible(true); return field.get(screen);
		} catch (ReflectiveOperationException e) { throw new AssertionError(e); }
	}

	private static void hideImmediately(ExpandedScreen screen, int elapsed) {
		try {
			var method = ExpandedScreen.class.getDeclaredMethod("setShowActionBar", boolean.class, boolean.class);
			method.setAccessible(true); method.invoke(screen, false, false);
			var changed = ExpandedScreen.class.getDeclaredField("lastShowStateChanged");
			changed.setAccessible(true); changed.setLong(screen, SystemClock.elapsedRealtime() - elapsed);
		} catch (ReflectiveOperationException e) { throw new AssertionError(e); }
	}

	private static boolean showing(ExpandedScreen screen) {
		try {
			var method = ExpandedScreen.class.getDeclaredMethod("isActionBarShowing");
			method.setAccessible(true); return (boolean) method.invoke(screen);
		} catch (ReflectiveOperationException e) { throw new AssertionError(e); }
	}

	@Test public void legacyListReturnShowsImmediatelyAndSettlesAtActualTop() {
		for (boolean modern : new boolean[]{true, false}) {
			try (ActivityScenario<StandardContentTestActivity> scenario = ActivityScenario.launch(StandardContentTestActivity.class)) {
				scenario.onActivity(activity -> {
					String key = Preferences.KEY_NEW_INTERFACE_MOTION;
					boolean hadValue = Preferences.PREFERENCES.contains(key);
					boolean old = Preferences.PREFERENCES.getBoolean(key, false);
					ExpandedScreen screen = null;
					try {
						Preferences.PREFERENCES.edit().put(key, modern).close();
						FrameLayout root = new FrameLayout(activity);
						ExpandedLayout owner = new ExpandedLayout(activity, false);
						RecyclerView list = new RecyclerView(activity);
						list.setLayoutManager(modern ? new GridLayoutManager(activity, 2) : new LinearLayoutManager(activity));
						list.setItemAnimator(null); list.setAdapter(new Rows(60, 100));
						owner.setRecyclerView(list); owner.addView(list, -1, -1); root.addView(owner, -1, -1);
						Toolbar toolbar = new Toolbar(activity); toolbar.setId(com.mishiranu.dashchan.R.id.toolbar);
						root.addView(toolbar, -1, 80); activity.setContentView(root); activity.setActionBar(toolbar);
						screen = new ExpandedScreen(new ExpandedScreen.PreThemeInit(activity, true).initAfterTheme(),
								root, toolbar, null, null, null, null, android.graphics.Color.BLACK);
						screen.addContentView(owner); layout(list);
						assertTrue(RecyclerScrollTracker.isThreadAtStart(list));
						for (int elapsed : new int[]{100, 300, 440, 500}) {
							list.scrollBy(0, 300); assertFalse(RecyclerScrollTracker.isThreadAtStart(list));
							hideImmediately(screen, elapsed); assertFalse(showing(screen));
							ValueAnimator hide = (ValueAnimator) field(screen, "chromeAnimator");
							if (hide == null) hide = (ValueAnimator) field(screen, "foregroundAnimator");
							if (hide != null) hide.setCurrentPlayTime(Math.min(90, hide.getDuration()));
							// Consumed reverse motion beyond the touch-slop must change the target in this call.
							int reverse = android.view.ViewConfiguration.get(activity).getScaledTouchSlop() * 2 + 1;
							list.scrollBy(0, -reverse);
							assertFalse(RecyclerScrollTracker.isThreadAtStart(list));
							assertTrue("Show delayed after " + elapsed + " ms", showing(screen));
							Runnable pending = (Runnable) field(screen, "showStateRunnable");
							assertFalse(ConcurrentUtils.HANDLER.hasCallbacks(pending));
							// A delayed hide queued before we reach the edge must also be cancelled.
							screen.onScroll(list, true, 60, false, false);
							int padding = list.getPaddingTop();
							list.scrollBy(0, -100000);
							assertTrue(RecyclerScrollTracker.isThreadAtStart(list));
							int top = list.getLayoutManager().findViewByPosition(0).getTop();
							screen.onListScrollIdle(list);
							assertFalse(ConcurrentUtils.HANDLER.hasCallbacks(pending));
							assertTrue(showing(screen)); assertEquals(1f, toolbar.getAlpha(), 0f);
							assertEquals(0f, toolbar.getTranslationY(), 0f);
							assertEquals(padding, list.getPaddingTop());
							assertEquals(top, list.getLayoutManager().findViewByPosition(0).getTop());
						}
					} finally {
						if (screen != null) screen.dispose();
						if (hadValue) Preferences.PREFERENCES.edit().put(key, old).close();
						else Preferences.PREFERENCES.edit().remove(key).close();
					}
				});
			}
		}
	}

	@Test public void registeredListsKeepIndependentDebtAndDetachRemovesCallbacks() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			RecyclerView one = list(10, 300), two = list(10, 300);
			Listener listener = new Listener(); RecyclerScrollTracker tracker = new RecyclerScrollTracker(listener);
			tracker.attach(one, true); tracker.attach(two, true);
			try {
				int threshold = Math.round(12 * one.getResources().getDisplayMetrics().density);
				one.scrollBy(0, threshold - 1); assertEquals(KEEP, listener.last(one));
				two.scrollBy(0, 1); assertEquals(KEEP, listener.last(two));
				one.scrollBy(0, 1); assertEquals(HIDE, listener.last(one));
				tracker.detach(one); int previous = listener.events.get(one).size();
				one.scrollBy(0, 100); assertEquals(previous, listener.events.get(one).size());
			} finally { tracker.detach(one); tracker.detach(two); }
		});
	}
}

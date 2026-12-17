package com.mishiranu.dashchan.ui.posting;

import static org.junit.Assert.*;
import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.widget.PostingGestureTestActivity;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;

/** Local window only, no user media, network or real transcoder. */
public class VideoSheetMotionTest {
	@Test public void backPreviewIsBoundedAndFollowsBothDirections() {
		assertEquals(0f, VideoSheetMotion.preview(0, -1), 0f);
		assertEquals(.425f, VideoSheetMotion.preview(0, .5f), .001f);
		assertEquals(.85f, VideoSheetMotion.preview(0, 2), .001f);
		assertTrue(VideoSheetMotion.preview(0, .6f) > VideoSheetMotion.preview(0, .3f));
		assertEquals(.15f, VideoSheetMotion.preview(.15f, 0), .001f);
	}

	private static VideoConversionSetup.Panel create(Context host, AtomicInteger calls) {
		Context context = ThemeEngine.attach(host);
		ThemeEngine.applyTheme(context);
		ImageView image = new ImageView(context);
		AttachmentHolder holder = new AttachmentHolder(image, null, null, image, null, null, null, null);
		holder.name = "fixture.mp4";
		holder.hash = "invalid-test-hash";
		holder.video = true;
		return VideoConversionSetup.create(context, holder,
				() -> new VideoSizeSummary(1_800_000L, -1, -1, false, false, true),
				Collections.singleton("video/mp4"), format -> calls.incrementAndGet());
	}

	private static VideoConversionActions findActions(View view) {
		if (view instanceof VideoConversionActions actions) return actions;
		if (view instanceof ViewGroup parent) {
			for (int i = 0; i < parent.getChildCount(); i++) {
				VideoConversionActions found = findActions(parent.getChildAt(i));
				if (found != null) return found;
			}
		}
		return null;
	}

	@Test public void cancelAndConvertAreSeparateSingleShotActions() throws Exception {
		try (ActivityScenario<PostingGestureTestActivity> scene = ActivityScenario.launch(PostingGestureTestActivity.class)) {
			for (int i = 0; i < 4; i++) {
				boolean convert = (i & 1) != 0;
				boolean tearDown = (i & 2) != 0;
				AtomicInteger calls = new AtomicInteger();
				AtomicReference<VideoConversionSetup.Panel> ref = new AtomicReference<>();
				CountDownLatch dismissed = new CountDownLatch(1);
				AtomicInteger dismissCount = new AtomicInteger();
				try {
					scene.onActivity(host -> {
						VideoConversionSetup.Panel panel = create(host, calls);
						ref.set(panel);
						panel.setOnDismissListener(dialog -> {
							dismissCount.incrementAndGet();
							dismissed.countDown();
						});
						panel.show();
					});
					InstrumentationRegistry.getInstrumentation().waitForIdleSync();
					scene.onActivity(host -> {
						VideoConversionSetup.Panel panel = ref.get();
						VideoConversionActions actions = findActions(panel.getWindow().getDecorView());
						assertNotNull(actions);
						assertTrue(actions.start.isEnabled());
						if (convert) {
							actions.start.performClick();
							actions.start.performClick();
						} else {
							panel.cancel();
							panel.cancel();
							actions.start.performClick();
						}
						// Exercise synchronous window removal during both kinds of exit.
						if (tearDown) panel.dismiss();
						assertEquals(convert ? 1 : 0, calls.get());
					});
					assertTrue(dismissed.await(5, TimeUnit.SECONDS));
					InstrumentationRegistry.getInstrumentation().waitForIdleSync();
					assertEquals(1, dismissCount.get());
					assertEquals(convert ? 1 : 0, calls.get());
				} finally {
					scene.onActivity(host -> { if (ref.get() != null) ref.get().dismiss(); });
				}
			}
		}
	}
}

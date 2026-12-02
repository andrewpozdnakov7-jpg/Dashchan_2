package com.mishiranu.dashchan.ui.posting;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.view.View;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.List;
import java.util.Locale;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class AttachmentGalleryPresentationTest {
	private Context localized(float scale) {
		Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
		Configuration cfg = new Configuration(base.getResources().getConfiguration());
		cfg.setLocale(Locale.forLanguageTag("ru")); cfg.fontScale = scale;
		return base.createConfigurationContext(cfg);
	}

	@Test public void sizesUseOriginalDecimalBytesAndDoNotInventZero() {
		var fmt = new AttachmentGalleryLabels.Sizes(localized(1f));
		assertNull(fmt.format(-1)); assertNull(fmt.format(0));
		assertEquals("860\u00a0КБ", fmt.format(860000L));
		assertEquals("4,7\u00a0МБ", fmt.format(4700000L));
		assertEquals("5\u00a0МБ", fmt.format(5000000L));
		assertEquals("4,7\u00a0ГБ", fmt.format(4700000000L));
	}

	@Test public void attachSideMirrorsBothTargetsWithoutCompressingTheirGap() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			for (float scale : new float[]{1f, 2f}) {
				Context c = com.mishiranu.dashchan.widget.ThemeEngine.attach(localized(scale));
				com.mishiranu.dashchan.widget.ThemeEngine.applyTheme(c);
				int w = AttachmentSelectionBar.dp(c, 320 - 2 * 12);
				for (boolean right : new boolean[]{false, true}) {
					var bar = new AttachmentSelectionBar(c, right);
					bar.attach.setText(c.getString(com.mishiranu.dashchan.R.string.attachment_gallery_attach_count, 12));
					bar.setLayoutDirection(View.LAYOUT_DIRECTION_RTL); // preference is a physical edge
					bar.setWindowLimit(w);
					bar.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.AT_MOST),
							View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
					bar.layout(0, 0, bar.getMeasuredWidth(), bar.getMeasuredHeight());
					View left = right ? bar.review : bar.attach, next = right ? bar.attach : bar.review;
					assertEquals(AttachmentSelectionBar.dp(c, 8), next.getLeft() - left.getRight());
					assertEquals(AttachmentSelectionBar.dp(c, 10), left.getLeft());
					assertTrue(next.getRight() <= w - AttachmentSelectionBar.dp(c, 10));
					for (var action : new android.widget.Button[]{bar.attach, bar.review}) {
						assertTrue(action.getHeight() >= AttachmentSelectionBar.dp(c, 48));
						var text = action.getLayout();
						assertNotNull(text); assertEquals(action.length(), text.getLineEnd(text.getLineCount() - 1));
						for (int n = 0; n < text.getLineCount(); n++) assertEquals(0, text.getEllipsisCount(n));
					}
				}
			}
		});
	}

	@Test public void narrowLabelsStackAndAnUnknownPhotoAfterVideoLeavesNoStaleBadge() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Context c = localized(2f);
			var view = new AttachmentGalleryLabels(c);
			view.bind("1:05:09", "18,3\u00a0МБ");
			int w = AttachmentGalleryAlbums.dp(c, 96);
			view.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
					View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
			view.layout(0, 0, w, view.getMeasuredHeight());
			var clock = (TextView)view.getChildAt(0);
			var size = (TextView)view.getChildAt(1);
			assertTrue(clock.getBottom() < size.getTop());
			assertEquals(w - AttachmentGalleryAlbums.dp(c,4), size.getRight());
			view.bind(null,null);
			assertEquals(View.GONE, view.getVisibility());
			assertEquals(0, size.length()); assertEquals(0, clock.length());
		});
	}

	@SuppressWarnings("deprecation")
	@Test public void externalChoicePicksContentWithBoardFiltersAndAvailableSlots() {
		Intent many = AttachmentGalleryExternal.chooser(List.of("image/png","image/jpeg"), 3, "Open in…");
		assertEquals(Intent.ACTION_CHOOSER, many.getAction());
		Intent target = many.getParcelableExtra(Intent.EXTRA_INTENT);
		assertNotNull(target); assertEquals(Intent.ACTION_GET_CONTENT,target.getAction());
		assertTrue(target.hasCategory(Intent.CATEGORY_OPENABLE)); assertNull(target.getData());
		assertEquals("image/*",target.getType()); assertTrue(target.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false));
		assertArrayEquals(new String[]{"image/png","image/jpeg"},target.getStringArrayExtra(Intent.EXTRA_MIME_TYPES));
		Intent single = AttachmentGalleryExternal.chooser(List.of("video/mp4"),1,"Open in…").getParcelableExtra(Intent.EXTRA_INTENT);
		assertEquals("video/mp4",single.getType()); assertFalse(single.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,true));
		assertTrue(AttachmentGalleryExternal.allows(List.of("image/*"),"image/webp"));
		assertFalse(AttachmentGalleryExternal.allows(List.of("image/png"),"video/mp4"));
	}
}

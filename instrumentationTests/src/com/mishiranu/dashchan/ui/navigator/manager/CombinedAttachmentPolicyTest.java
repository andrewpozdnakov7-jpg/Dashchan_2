package com.mishiranu.dashchan.ui.navigator.manager;

import static org.junit.Assert.*;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Test;

public class CombinedAttachmentPolicyTest {
	private static UiManager.ConfigurationSet configuration() {
		return new UiManager.ConfigurationSet("dvach", null, null, null, null, null, null, null, null,
				false, false, false, false, false, null);
	}

	@Test public void restoredSourceAndPreviewUseLiveAttachmentPolicy() {
		AtomicBoolean active = new AtomicBoolean(false);
		UiManager.ConfigurationSet feed = configuration();
		feed.contextCacheOnly = true;
		feed.setAttachmentNetworkActive(active::get);
		UiManager.ConfigurationSet source = feed.forChan("onechan");
		UiManager.ConfigurationSet preview = source.copy(null, false, true, null);
		assertTrue(source.isAttachmentCacheOnly());
		assertTrue(preview.isAttachmentCacheOnly());
		active.set(true);
		assertFalse(source.isAttachmentCacheOnly());
		assertFalse(preview.isAttachmentCacheOnly());
		assertTrue(feed.contextCacheOnly);
		assertTrue(preview.contextCacheOnly);
		assertSame(source, feed.forChan("onechan"));
		active.set(false);
		assertTrue(source.isAttachmentCacheOnly());
		assertTrue(preview.isAttachmentCacheOnly());
	}

	@Test public void localContextCannotInheritFeedAttachmentNetworkPermission() {
		AtomicBoolean active = new AtomicBoolean(true);
		UiManager.ConfigurationSet feed = configuration();
		feed.setAttachmentNetworkActive(active::get);
		UiManager.ConfigurationSet local = feed.copy(null, false, true, null);
		local.restrictToLocalContext();
		assertTrue(local.contextCacheOnly);
		assertTrue(local.isAttachmentCacheOnly());
		assertTrue(local.forChan("onechan").isAttachmentCacheOnly());
		assertFalse(local.hasActiveAttachmentPreviews());
		assertFalse(feed.isAttachmentCacheOnly());
	}

	@Test public void ordinaryBoardKeepsItsExistingCacheSetting() {
		UiManager.ConfigurationSet board = configuration();
		assertFalse(board.isAttachmentCacheOnly());
		board.contextCacheOnly = true;
		assertTrue(board.copy(null, false, true, null).isAttachmentCacheOnly());
	}
}

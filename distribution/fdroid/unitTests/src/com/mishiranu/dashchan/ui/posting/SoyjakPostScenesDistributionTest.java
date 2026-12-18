package com.mishiranu.dashchan.ui.posting;

import static org.junit.Assert.*;
import org.junit.Test;

public class SoyjakPostScenesDistributionTest {
	@Test public void fDroidDoesNotOfferOrExposeAnimationPack() {
		assertFalse(SoyjakPostScenes.isSupported());
		assertNull(SoyjakPostScenes.findFrame(null, "scene.png"));
		assertEquals(SoyjakPostScenes.State.IDLE, SoyjakPostScenes.getSnapshot(null).state);
		assertFalse(SoyjakPostScenes.isInstalled(null));
		assertFalse(SoyjakPostScenes.isBusy());
	}
}

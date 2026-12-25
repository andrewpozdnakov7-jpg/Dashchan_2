package com.mishiranu.dashchan.content.security;

import static org.junit.Assert.*;
import org.junit.Test;

public class VaultProgressTest {
	@Test public void archivePercentUsesBytesAndWaitsForFinalFileVerification() {
		VaultProgress value = new VaultProgress(VaultProgress.Phase.ARCHIVES);
		value.totals(2, 3_020_000_000L);
		value.read(1_420_000_000L);
		assertEquals(47, value.snapshot().percent());
		assertEquals(0, value.snapshot().files());
		value.file();
		value.read(1_600_000_000L);
		assertEquals(99, value.snapshot().percent());
		value.file();
		assertEquals(100, value.snapshot().percent());
	}

	@Test public void unavailableAndOverflowingSizesFallBackToFileCounts() {
		assertEquals(-1L, VaultProgress.addSize(15, -1));
		assertEquals(-1L, VaultProgress.addSize(-1, 25));
		assertEquals(-1L, VaultProgress.addSize(Long.MAX_VALUE, 1));
		assertEquals(42L, VaultProgress.addSize(10, 32));
		VaultProgress value = new VaultProgress(VaultProgress.Phase.ARCHIVES);
		for (long total : new long[]{0, -1}) {
			value.begin(VaultProgress.Phase.ARCHIVES);
			value.totals(4, total);
			value.read(1024);
			value.file();
			assertEquals(25, value.snapshot().percent());
		}
	}

	@Test public void enteringAnotherPhaseDropsAllPreviousCounters() {
		VaultProgress value = new VaultProgress(VaultProgress.Phase.INSTALL);
		value.entries(29, 100);
		value.read(1234);
		VaultProgress.Snapshot previous = value.snapshot();
		value.begin(VaultProgress.Phase.CLEANUP);
		assertEquals(29, previous.percent());
		assertEquals(6, value.snapshot().phase().number);
		assertEquals(-1, value.snapshot().percent());
		assertEquals(0L, value.snapshot().bytes());
		assertEquals(0, value.snapshot().files());
	}

	@Test public void incompleteTotalsNeverShowInventedProgress() {
		VaultProgress value = new VaultProgress(VaultProgress.Phase.MEDIA);
		value.read(Long.MAX_VALUE);
		value.read(4);
		value.file();
		assertEquals(Long.MAX_VALUE, value.snapshot().bytes());
		assertEquals(-1, value.snapshot().percent());
		value.begin(VaultProgress.Phase.HISTORY);
		value.entries(0, 0);
		assertEquals(-1, value.snapshot().percent());
		value.entries(64, 128);
		assertEquals(50, value.snapshot().percent());
	}

	@Test public void resumeStartsAtTheActualPersistedStep() {
		for (int i = 0; i < 6; i++) assertEquals(i + 1, VaultProgress.Phase.protecting(i).number);
		assertEquals(3, VaultProgress.Phase.ARCHIVE_CHECK.number);
		assertEquals(4, VaultProgress.Phase.DATABASE_CHECK.number);
	}
}

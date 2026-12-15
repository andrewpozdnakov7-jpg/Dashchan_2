package com.mishiranu.dashchan.chan.fourchan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class FourchanDraftFingerprintTest {
	@Test public void sameContentHasSameFingerprint() {
		List<String> first = Arrays.asList("fourchan", "b", "123", "comment", "true");
		List<String> second = new ArrayList<>(first);
		assertEquals(FourchanDraftFingerprint.compute(first), FourchanDraftFingerprint.compute(second));
		assertEquals(64, FourchanDraftFingerprint.compute(first).length());
	}

	@Test public void everyChangedFieldChangesFingerprint() {
		List<String> first = Arrays.asList("fourchan", "b", "123", "comment", "true");
		List<String> second = Arrays.asList("fourchan", "b", "123", "comment!", "true");
		assertNotEquals(FourchanDraftFingerprint.compute(first), FourchanDraftFingerprint.compute(second));
	}

	@Test public void fieldBoundariesAreUnambiguous() {
		assertNotEquals(FourchanDraftFingerprint.compute(Arrays.asList("ab", "c")),
				FourchanDraftFingerprint.compute(Arrays.asList("a", "bc")));
	}

	@Test public void nullAndEmptyAreStable() {
		assertEquals(FourchanDraftFingerprint.compute(null), FourchanDraftFingerprint.compute(new ArrayList<>()));
		assertEquals(FourchanDraftFingerprint.compute(Arrays.asList("a", null)),
				FourchanDraftFingerprint.compute(Arrays.asList("a", "")));
	}
}

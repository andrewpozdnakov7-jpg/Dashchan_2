package com.mishiranu.dashchan.chan.pikabu;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.Test;

public class PikabuCommentPlanTest {
	private static final String OP = "1000";
	private static final long NOW = 200000000L;

	private static List<String> comments(int count) {
		ArrayList<String> ids = new ArrayList<>();
		for (int i = 0; i < count; i++) ids.add(Integer.toString(2000 + i));
		return ids;
	}

	private static Set<String> all(List<String> ids) {
		HashSet<String> result = new HashSet<>(ids);
		result.add(OP);
		return result;
	}

	@Test public void fiveUnchangedChecksDoNotDownloadAnyOf904CachedComments() {
		List<String> ids = comments(904);
		Set<String> cache = all(ids);
		for (int i = 0; i < 5; i++) {
			PikabuCommentPlan.Plan plan = PikabuCommentPlan.plan(OP, ids, 904, true, Set.of(OP), cache);
			assertTrue(plan.partial());
			assertEquals(904, plan.cacheHits());
			assertTrue(plan.missing().isEmpty());
		}
	}

	@Test public void newReplyInAnOlderBranchIsFoundEvenBelowLargestCachedId() {
		List<String> ids = comments(904);
		Set<String> cache = all(ids);
		ids.add(0, "1500");
		PikabuCommentPlan.Plan plan = PikabuCommentPlan.plan(OP, ids, 905, true, Set.of(OP), cache);
		assertTrue(plan.partial());
		assertEquals(List.of("1500"), plan.missing());
		assertTrue(PikabuCommentPlan.plan(OP, ids, 905, true, Set.of(OP, "1500"), cache).missing().isEmpty());
	}

	@Test public void missing301IdsRequireTwoBatchesAndExactCoverage() {
		List<String> old = comments(904);
		List<String> tree = comments(1205);
		PikabuCommentPlan.Plan plan = PikabuCommentPlan.plan(OP, tree, 1205, true, Set.of(OP), all(old));
		assertEquals(301, plan.missing().size());
		assertEquals(2, (plan.missing().size() + PikabuCommentPlan.BATCH_SIZE - 1) / PikabuCommentPlan.BATCH_SIZE);
		assertTrue(PikabuCommentPlan.exactBatch(plan.missing().subList(0, 300), plan.missing().subList(0, 300)));
		assertFalse(PikabuCommentPlan.exactBatch(plan.missing().subList(0, 300), plan.missing().subList(0, 299)));
		assertFalse(PikabuCommentPlan.exactBatch(List.of("1", "2"), List.of("1", "1")));
		assertFalse(PikabuCommentPlan.exactBatch(List.of("1", "2"), List.of("1", "3")));
	}

	@Test public void sameCountWithDeletionAndAdditionIsNotAnIncrementalCheck() {
		List<String> old = comments(904);
		List<String> tree = comments(904);
		tree.remove(0); tree.add("9999");
		PikabuCommentPlan.Plan plan = PikabuCommentPlan.plan(OP, tree, 904, true, Set.of(OP), all(old));
		assertFalse(plan.partial());
		assertEquals("previous_ids_disappeared", plan.reason());
		assertFalse(PikabuCommentPlan.fullCoverage(OP, all(old), tree, 904, true));
		assertTrue(PikabuCommentPlan.fullCoverage(OP, all(tree), tree, 904, true));
	}

	@Test public void unreliableTreeMissingCacheAndForeignHtmlAreRejected() {
		List<String> tree = comments(3);
		assertFalse(PikabuCommentPlan.plan(OP, tree, 4, true, Set.of(OP), all(tree)).partial());
		assertFalse(PikabuCommentPlan.plan(OP, tree, 3, false, Set.of(OP), all(tree)).partial());
		assertFalse(PikabuCommentPlan.plan(OP, tree, 3, true, Set.of(OP), null).partial());
		assertFalse(PikabuCommentPlan.plan(OP, tree, 3, true, Set.of(OP, "9000"), all(tree)).partial());
		assertFalse(PikabuCommentPlan.validTree(OP, List.of("2000", "2000"), 2, true));
		assertFalse(PikabuCommentPlan.validTree(OP, List.of(OP), 1, true));
	}

	@Test public void periodicFullCheckAndAuthorizationChangeInvalidateReuse() {
		long limit = PikabuCommentPlan.FULL_RECHECK_INTERVAL;
		assertTrue(PikabuCommentPlan.canReuse(NOW, NOW - limit + 1, "anonymous", "anonymous"));
		assertFalse(PikabuCommentPlan.canReuse(NOW, NOW - limit, "anonymous", "anonymous"));
		assertFalse(PikabuCommentPlan.canReuse(NOW, NOW - 1, "anonymous", "account"));
		assertFalse(PikabuCommentPlan.canReuse(NOW, NOW - 1, null, null));
		assertFalse(PikabuCommentPlan.canReuse(NOW, NOW + 1, "anonymous", "anonymous"));
	}
}

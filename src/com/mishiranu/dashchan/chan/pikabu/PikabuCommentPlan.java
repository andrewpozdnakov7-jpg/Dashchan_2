package com.mishiranu.dashchan.chan.pikabu;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Set-based checks for partial story reads. No network or database work. */
public final class PikabuCommentPlan {
	public static final long FULL_RECHECK_INTERVAL = TimeUnit.HOURS.toMillis(24);
	public static final int BATCH_SIZE = 300;

	private PikabuCommentPlan() {}

	public record Plan(boolean partial, String reason, List<String> missing, int cacheHits) {}

	public static boolean validId(String id) {
		if (id == null) return false;
		try { int n = Integer.parseInt(id); return n > 0 && Integer.toString(n).equals(id); }
		catch (NumberFormatException e) { return false; }
	}

	public static boolean validTree(String op, List<String> ids, int expected, boolean parsedReliably) {
		if (!parsedReliably || expected < 0 || ids.size() != expected) return false;
		HashSet<String> seen = new HashSet<>();
		for (String id : ids) if (!validId(id) || id.equals(op) || !seen.add(id)) return false;
		return true;
	}

	public static boolean canReuse(long now, long fullTime, String previousContext, String currentContext) {
		return fullTime > 0L && fullTime <= now && now - fullTime < FULL_RECHECK_INTERVAL
				&& currentContext != null && currentContext.equals(previousContext);
	}

	public static Plan plan(String op, List<String> tree, int expected, boolean reliable,
			Set<String> html, Set<String> cache) {
		if (!validTree(op, tree, expected, reliable)) return new Plan(false, "tree_unreliable", List.of(), 0);
		HashSet<String> all = new HashSet<>(tree);
		all.add(op);
		if (!html.contains(op) || !all.containsAll(html)) return new Plan(false, "html_tree_mismatch", List.of(), 0);
		if (cache == null || !cache.contains(op)) return new Plan(false, "cache_missing", List.of(), 0);
		if (!all.containsAll(cache)) return new Plan(false, "previous_ids_disappeared", List.of(), 0);
		ArrayList<String> missing = new ArrayList<>();
		int cacheHits = 0;
		for (String id : tree) {
			if (!html.contains(id)) {
				if (cache.contains(id)) cacheHits++;
				else missing.add(id);
			}
		}
		return new Plan(true, missing.isEmpty() ? "no_missing_ids" : "missing_ids", missing, cacheHits);
	}

	public static boolean fullCoverage(String op, Collection<String> actual, List<String> tree,
			int expected, boolean treeReliable) {
		if (expected < 0 || actual.size() != (long) expected + 1 || !actual.contains(op)) return false;
		HashSet<String> unique = new HashSet<>();
		for (String id : actual) if (!validId(id) || !unique.add(id)) return false;
		return !treeReliable || validTree(op, tree, expected, true) && unique.containsAll(tree);
	}

	public static boolean exactBatch(Collection<String> expected, Collection<String> received) {
		return expected.size() == received.size() && new HashSet<>(received).size() == received.size()
				&& new HashSet<>(expected).equals(new HashSet<>(received));
	}
}

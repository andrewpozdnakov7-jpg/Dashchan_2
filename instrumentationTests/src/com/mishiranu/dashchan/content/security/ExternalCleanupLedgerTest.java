package com.mishiranu.dashchan.content.security;

import static org.junit.Assert.*;
import org.json.JSONObject;
import org.junit.Test;

/** Metadata-only fixtures. NEVER calls DownloadTreeCleanup or PrivacyReset.run(). */
public class ExternalCleanupLedgerTest {
	@Test public void localOnlyResetDoesNotForgetSkippedTree() throws Exception {
		JSONObject state = new JSONObject();
		ExternalCleanupLedger.skipped(state, "tree-A");
		ExternalCleanupLedger.cleared(state, null);
		assertTrue(ExternalCleanupLedger.hasIncomplete(state));
		assertEquals(ExternalCleanupLedger.identity("tree-A"), state.getJSONArray("external_cleanup_target_hashes").getString(0));
	}
	@Test public void successForAnotherTreeDoesNotCloseTheOldWarning() throws Exception {
		JSONObject state = new JSONObject();
		ExternalCleanupLedger.skipped(state, "tree-A");
		ExternalCleanupLedger.cleared(state, "tree-B");
		assertTrue(ExternalCleanupLedger.hasIncomplete(state));
		ExternalCleanupLedger.cleared(state, "tree-A");
		assertFalse(ExternalCleanupLedger.hasIncomplete(state));
	}
	@Test public void eachTargetMustBeClearedSeparatelyAndDuplicateSkipIsIdempotent() throws Exception {
		JSONObject state = new JSONObject();
		ExternalCleanupLedger.skipped(state, "tree-A"); ExternalCleanupLedger.skipped(state, "tree-A");
		ExternalCleanupLedger.skipped(state, "tree-B");
		assertEquals(2, state.getJSONArray("external_cleanup_target_hashes").length());
		ExternalCleanupLedger.cleared(state, "tree-A"); assertTrue(ExternalCleanupLedger.hasIncomplete(state));
		ExternalCleanupLedger.cleared(state, "tree-B"); assertFalse(ExternalCleanupLedger.hasIncomplete(state));
	}
	@Test public void oldBooleanWithoutATargetCannotBeClosedByAnyLaterUnrelatedSuccess() throws Exception {
		JSONObject state = new JSONObject().put("external_cleanup_incomplete", true);
		ExternalCleanupLedger.cleared(state, null);
		ExternalCleanupLedger.cleared(state, "tree-B");
		assertTrue(ExternalCleanupLedger.hasIncomplete(state));
		assertTrue(state.getBoolean("external_cleanup_unknown"));
	}
	private static JSONObject pending(String tree) throws Exception {
		return new JSONObject().put("reset_pending", true).put("reset_local_done", true).put("reset_tree", tree);
	}

	@Test public void skipSurvivesRestartBeforeGrantRelease() throws Exception {
		JSONObject state = pending("tree-A");
		PrivacyReset.resolveExternalCleanup(state, "tree-A", true);
		JSONObject reopened = SecurityStateCodec.decode(SecurityStateCodec.encode(state));
		assertEquals(PrivacyReset.RecoveryState.RESET_PENDING, PrivacyReset.recoveryState(reopened, 3));
		assertTrue(reopened.getBoolean("reset_local_done"));
		assertFalse(reopened.has("reset_tree"));
		assertTrue(ExternalCleanupLedger.hasIncomplete(reopened));
		assertEquals(ExternalCleanupLedger.identity("tree-A"), reopened.getJSONArray("external_cleanup_target_hashes").getString(0));
	}

	@Test public void completedTreeIsNotRescheduledAndAnotherWarningSurvives() throws Exception {
		JSONObject state = pending("tree-B");
		ExternalCleanupLedger.skipped(state, "tree-A");
		ExternalCleanupLedger.skipped(state, "tree-B");
		PrivacyReset.resolveExternalCleanup(state, "tree-B", false);
		JSONObject reopened = SecurityStateCodec.decode(SecurityStateCodec.encode(state));
		assertFalse(reopened.has("reset_tree"));
		assertEquals(1, reopened.getJSONArray("external_cleanup_target_hashes").length());
		assertEquals(ExternalCleanupLedger.identity("tree-A"), reopened.getJSONArray("external_cleanup_target_hashes").getString(0));
	}

	@Test public void wrongTreeAndUnfinishedLocalResetCannotRetireTheRequest() throws Exception {
		JSONObject state = pending("tree-A");
		assertThrows(java.io.IOException.class, () -> PrivacyReset.resolveExternalCleanup(state, "tree-B", true));
		state.remove("reset_local_done");
		assertThrows(java.io.IOException.class, () -> PrivacyReset.resolveExternalCleanup(state, "tree-A", true));
		assertEquals("tree-A", state.getString("reset_tree"));
		assertFalse(ExternalCleanupLedger.hasIncomplete(state));
	}

	@Test public void transferNoticeDoesNotAuthorizeOrAcknowledgeFolderCleanup() throws Exception {
		JSONObject state = new JSONObject().put("profile_generation", 4);
		ExternalCleanupLedger.noteInterruptedTransfers(state);
		assertFalse(state.has("reset_tree"));
		assertFalse(ExternalCleanupLedger.hasIncomplete(state));
		ExternalCleanupLedger.skipped(state, "tree-A");
		ExternalCleanupLedger.cleared(state, "tree-B");
		JSONObject restored = SecurityStateCodec.decode(SecurityStateCodec.encode(state));
		assertTrue(ExternalCleanupLedger.hasInterruptedTransfers(restored));
		ExternalCleanupLedger.acknowledgeTransfers(restored, 3);
		assertTrue(ExternalCleanupLedger.hasInterruptedTransfers(restored));
		restored.put("reset_pending", true);
		ExternalCleanupLedger.acknowledgeTransfers(restored, 4);
		assertTrue(ExternalCleanupLedger.hasInterruptedTransfers(restored));
		restored.remove("reset_pending");
		ExternalCleanupLedger.acknowledgeTransfers(restored, 4);
		assertFalse(ExternalCleanupLedger.hasInterruptedTransfers(restored));
		assertTrue(ExternalCleanupLedger.hasIncomplete(restored));
	}

	@Test public void receiptClassificationDoesNotInventAResetFromMissingState() throws Exception {
		JSONObject state = new JSONObject();
		assertEquals(PrivacyReset.RecoveryState.NORMAL_START, PrivacyReset.recoveryState(state, 3));
		state.put("empty_launch", "synthetic").put("profile_generation", 2)
				.put("empty_launch_generation", 2).put("empty_launch_boot", 3);
		assertEquals(PrivacyReset.RecoveryState.COMPLETED_RECEIPT, PrivacyReset.recoveryState(state, 3));
		assertEquals(PrivacyReset.RecoveryState.NORMAL_START, PrivacyReset.recoveryState(state, 4));
		state.put("reset_pending", true);
		assertEquals(PrivacyReset.RecoveryState.RESET_PENDING, PrivacyReset.recoveryState(state, 3));
	}
}

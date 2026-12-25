package com.mishiranu.dashchan.content.security;

import static org.junit.Assert.*;
import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class VaultExitTest {
	@Test public void legacyExitReadsOnlyActiveThreadsFromTheSuppliedSnapshot() throws Exception {
		String fields = "\"chanName\":\"test\",\"boardName\":\"b\",\"postNumber\":\"101\"";
		String json = "{\"data\":[{" + fields + ",\"threadNumber\":\"100\"},"
				+ "{" + fields + ",\"threadNumber\":\"200\",\"threadDeleted\":true},"
				+ "{" + fields + ",\"threadNumber\":\"300\",\"trackingActive\":false}]}";
		var threads = com.mishiranu.dashchan.content.storage.MyPostsStorage.readActiveExitThreads(
				new java.io.ByteArrayInputStream(json.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		assertEquals(1, threads.size());
		assertEquals("100", threads.get(0).threadNumber);
	}

	@Test public void removesOnlyEmptyRollbackJournals() throws Exception {
		Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
		File root = Files.createTempDirectory(context.getCacheDir().toPath(), "vault-exit-test-").toFile();
		try {
			var empty = Files.createFile(root.toPath().resolve("pages.db-journal"));
			VaultExit.removeEmptyRollbackJournal(empty);
			assertFalse(Files.exists(empty));
			VaultExit.removeEmptyRollbackJournal(empty); // Retrying an already removed journal is safe.

			var nonempty = Files.write(root.toPath().resolve("history.db-journal"), new byte[]{1});
			assertThrows(IOException.class, () -> VaultExit.removeEmptyRollbackJournal(nonempty));
			assertArrayEquals(new byte[]{1}, Files.readAllBytes(nonempty));
		} finally { PrivacyResetFiles.delete(root); }
	}

	@Test public void publishingBudgetLeavesWorkspaceForAnInterruptedRetry() {
		long mb = 1024L * 1024L;
		long pages = 100 * mb, history = mb, common = 5 * mb, remainingArchives = mb;
		long first = VaultExit.sealedSpaceRequired(remainingArchives, pages, history, common, false);
		assertTrue(first > 230 * mb);
		long resumed = VaultExit.sealedSpaceRequired(remainingArchives, pages, history, common + 2 * mb, true);
		assertTrue(first - pages - 2 * mb >= resumed);
		long reserveAfterRequiredFiles = VaultExit.sealedSpaceRequired(0, pages, history, common + 2 * mb, true);
		assertTrue(250 * mb - 120 * mb < reserveAfterRequiredFiles);
	}

	@Test public void optionalMediaCannotConsumeTheInitialRecoveryReserve() {
		long mb = 1024L * 1024;
		long required = VaultExit.sealedSpaceRequired(mb, 100 * mb, mb, 5 * mb, false);
		assertEquals(406 * mb, required);
		assertFalse(VaultExit.canStageMedia(500 * mb, required, mb, 120 * mb));
		assertTrue(VaultExit.canStageMedia(550 * mb, required, mb, 120 * mb));
		assertFalse(VaultExit.canStageMedia(Long.MAX_VALUE, required, mb, Long.MAX_VALUE));
		assertFalse(VaultExit.canStageMedia(500 * mb, required, 94 * mb, 0));
		assertFalse(VaultExit.canStageMedia(500 * mb, required, mb, -1));
	}

	@Test public void mediaFallbackExcludesArchivesAndPageState() {
		assertTrue(VaultExit.isMediaCache("cache/media/video"));
		assertTrue(VaultExit.isMediaCache("cache/thumbnails/image"));
		for (String name : java.util.List.of("history.db", "pages.db", "my-posts.json", "tabs/pages-session",
				"tabs/pages-instance-state", "tabs/saved-pages", "cache/legacy-pages/a", "archives/id/a.zip")) {
			assertFalse(VaultExit.isMediaCache(name));
		}
		long mb = 1024L * 1024;
		assertFalse(VaultExit.canRestoreCache(250 * mb, 201 * mb, 120 * mb));
		assertTrue(VaultExit.canRestoreCache(321 * mb + 64 * 1024, 201 * mb, 120 * mb));
		assertFalse(VaultExit.canRestoreCache(Long.MAX_VALUE, 1, Long.MAX_VALUE));
	}

	@Test public void interruptedPublishCanResumeWithoutRemovingTheProtectedOriginal() throws Exception {
		File parent = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
		File root = Files.createTempDirectory(parent.toPath(), "vault-exit-test-").toFile();
		try {
			File staged = new File(root, "staged");
			File target = new File(root, "target");
			File previous = new File(root, "previous");
			byte[] clear = {1, 2, 3};
			byte[] original = {4, 5, 6};
			byte[] expected = VaultStreams.sha256().digest(clear);
			Files.write(staged.toPath(), clear);
			Files.write(previous.toPath(), original); // Process stopped after moving the protected original.
			VaultExit.installCopy(staged, target, previous, expected);
			VaultExit.installCopy(staged, target, previous, expected); // Recovery reruns an installed entry.
			assertArrayEquals(clear, Files.readAllBytes(target.toPath()));
			assertArrayEquals(original, Files.readAllBytes(previous.toPath()));
			assertFalse(staged.exists());
		} finally { PrivacyResetFiles.delete(root); }
	}

	@Test public void corruptStagedCopyLeavesTheProtectedDestinationAlone() throws Exception {
		File parent = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
		File root = Files.createTempDirectory(parent.toPath(), "vault-exit-test-").toFile();
		try {
			File staged = new File(root, "staged");
			File target = new File(root, "target");
			File previous = new File(root, "previous");
			byte[] original = {4, 5, 6};
			Files.write(staged.toPath(), new byte[]{9});
			Files.write(target.toPath(), original);
			try {
				VaultExit.installCopy(staged, target, previous, VaultStreams.sha256().digest(new byte[]{1}));
				fail("Corrupted staged file accepted");
			} catch (IOException expected) {
				assertArrayEquals(original, Files.readAllBytes(target.toPath()));
				assertFalse(previous.exists());
			}
		} finally { PrivacyResetFiles.delete(root); }
	}
	@Test public void recoverySkipsEvictedCacheButRejectsMissingArchive() throws Exception {
		File parent = InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir();
		File root = Files.createTempDirectory(parent.toPath(), "vault-exit-test-").toFile();
		try {
			File staged = new File(root, "staged");
			File cached = new File(root, "cached");
			File archive = new File(root, "archive");
			byte[] clear = {1, 2, 3};
			byte[] digest = VaultStreams.sha256().digest(clear);
			Files.write(staged.toPath(), clear);
			VaultExit.installCopy(staged, cached, new File(root, "old"), digest);
			Files.delete(cached.toPath());
			for (int retry = 0; retry < 2; retry++) {
				VaultExit.verifyTransferEntry(cached, "cache/media/test", digest);
				Files.write(archive.toPath(), clear);
				VaultExit.verifyTransferEntry(archive, "archives/test/entry.zip", digest);
				Files.delete(archive.toPath());
				assertThrows(IOException.class, () ->
						VaultExit.verifyTransferEntry(archive, "archives/test/entry.zip", digest));
			}
		} finally { PrivacyResetFiles.delete(root); }
	}
}

package com.mishiranu.dashchan.content;

import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Tests the export lifetime with disposable files, without launching a share recipient. */
@RunWith(AndroidJUnit4.class)
public class DiagnosticShareStoreTest {
	@Test public void temporaryReportRemainsReadableAfterProducerDeletesStagingFile() throws Exception {
		File directory = MainApplication.getInstance().getCacheDir();
		for (String chan : new String[] {"soyjak", "onechan", "fourchan"}) {
			File source = new File(directory, chan + "-diagnostics-20991231-235959.txt");
			assertTrue(source.createNewFile());
			File share = null;
			try {
				Files.write(source.toPath(), "fixture".getBytes(StandardCharsets.UTF_8));
				share = DiagnosticShareStore.create(source);
				assertTrue(source.delete());
				assertEquals(share.getCanonicalFile(), DiagnosticShareStore.resolve(share.getName(), false));
				assertEquals("fixture", new String(Files.readAllBytes(share.toPath()), StandardCharsets.UTF_8));
			} finally {
				source.delete();
				if (share != null) {
					share.delete();
					new File(share.getParentFile(), share.getName() + ".meta").delete();
				}
			}
		}
	}

	@Test public void savedReportStillRevokesTheExportWhenDeleted() throws Exception {
		File directory = new File(MainApplication.getInstance().getCacheDir(), "video-diagnostics");
		assertTrue(directory.isDirectory() || directory.mkdirs());
		File source = File.createTempFile("video-diagnostics-test-", ".txt", directory);
		File share = null;
		try {
			Files.write(source.toPath(), "fixture".getBytes(StandardCharsets.UTF_8));
			share = DiagnosticShareStore.create(source);
			assertTrue(source.delete());
			assertNull(DiagnosticShareStore.resolve(share.getName(), false));
		} finally {
			source.delete();
			if (share != null) {
				share.delete();
				new File(share.getParentFile(), share.getName() + ".meta").delete();
			}
		}
	}
}

package com.mishiranu.dashchan.content.storage;

import android.graphics.Bitmap;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.content.model.PostNumber;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class SoyjakPendingMediaStorageTest {
	@Test
	public void receiptKeepsTheExactDraftImageUntilItsOwnSlotIsApproved() throws IOException {
		var instrumentation = InstrumentationRegistry.getInstrumentation();
		File source = File.createTempFile("pending-media-fixture", ".png", instrumentation.getTargetContext().getCacheDir());
		try {
			Bitmap bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
			bitmap.eraseColor(0xff5d9367);
			try (FileOutputStream stream = new FileOutputStream(source)) {
				assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream));
			} finally {
				bitmap.recycle();
			}
			instrumentation.runOnMainSync(() -> {
				DraftsStorage drafts = DraftsStorage.getInstance();
				String hash = drafts.storeAttachmentFile(FileHolder.obtain(source));
				assertNotNull(hash);
				File cached = drafts.getAttachmentDraftFile(hash);
				assertNotNull(cached);
				String board = "pending-media-fixture";
				String thread = "85001";
				PostNumber own = PostNumber.parseOrThrow("85002");
				PostNumber other = PostNumber.parseOrThrow("85003");
				Post.Builder merged = new Post.Builder();
				merged.number = own;
				try {
					SoyjakPendingMediaStorage.remember(board, thread, own, List.of(
							new SoyjakPendingMediaStorage.SentFile(cached, "video/mp4"),
							new SoyjakPendingMediaStorage.SentFile(cached, "image/png")));
					// Queue/draft cleanup must see the confirmed receipt as a reference to the same bytes.
					drafts.deleteUnreferencedAttachmentFiles(List.of(hash));
					assertTrue(cached.isFile());
					assertNull(SoyjakPendingMediaStorage.find(board, thread, other, 1, 2));
					assertNull(SoyjakPendingMediaStorage.find(board, "85000", own, 1, 2));
					assertNull(SoyjakPendingMediaStorage.find(board, thread, own, 1, 1));
					assertNull(SoyjakPendingMediaStorage.find(board, thread, own, 0, 2));
					assertEquals(cached, SoyjakPendingMediaStorage.find(board, thread, own, 1, 2).file());

					Post.Attachment.File first = Post.Attachment.File.createExternal(
							Uri.parse("/fixture/src/first.webm"), null, null, 0, 0, 0, false);
					merged.attachments = List.of(first);
					merged.soyjakPendingMediaPositions = List.of(1);
					SoyjakPendingMediaStorage.reconcile(board, thread, List.of(merged.build(false)));
					assertNotNull(SoyjakPendingMediaStorage.find(board, thread, own, 1, 2));

					Post.Attachment.File second = Post.Attachment.File.createExternal(
							Uri.parse("/fixture/src/second.png"), null, null, 0, 0, 0, false);
					merged.attachments = List.of(first, second);
					merged.soyjakPendingMediaPositions = List.of();
					SoyjakPendingMediaStorage.reconcile(board, thread, List.of(merged.build(false)));
					assertNull(SoyjakPendingMediaStorage.find(board, thread, own, 1, 2));
					assertFalse(cached.isFile());
				} finally {
					// Keep the fixture independent of a previous failed or interrupted run.
					merged.soyjakPendingMediaPositions = List.of();
					SoyjakPendingMediaStorage.reconcile(board, thread, List.of(merged.build(false)));
					drafts.deleteUnreferencedAttachmentFiles(List.of(hash));
				}
			});
		} finally {
			source.delete();
		}
	}
}

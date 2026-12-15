package com.mishiranu.dashchan.ui.posting;

import static org.junit.Assert.*;
import android.graphics.Bitmap;
import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import chan.content.ChanPerformer.SendPostData.Attachment;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.content.storage.DraftsStorage;
import com.mishiranu.dashchan.util.GraphicsUtils;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class PreparedReplyFilesTest {
	@Test public void receiptCannotMoveToAnotherAttemptOrThread() throws Exception {
		Bundle args = new Bundle();
		args.putString(ReplyReceipt.ATTEMPT, "A");
		args.putString("board", "g");
		args.putString("thread", "42");
		args.putString("email", "sage");
		args.putString("comment", "sent");
		Bundle result = ReplyReceipt.result(args);
		args.putString("comment", "edited");
		assertTrue(ReplyReceipt.matches(result, "A", "g", "42"));
		assertFalse(ReplyReceipt.matches(result, "B", "g", "42"));
		assertFalse(ReplyReceipt.matches(result, "A", "a", "42"));
		assertFalse(ReplyReceipt.matches(result, "A", "g", "12"));
		assertTrue(result.getBoolean(ReplyReceipt.SAGE));
		assertEquals("sent", result.getString(ReplyReceipt.COMMENT));
		assertFalse(ReplyReceipt.matchesFields(new JSONObject().put("resto", 41), "g", "42"));
		assertTrue(ReplyReceipt.matchesFields(new JSONObject().put("thread", 42), "g", "42"));
	}

	@Test public void orderedUploadUsesPreparedBytesNamesAndSizes() throws Exception {
		var instrumentation = InstrumentationRegistry.getInstrumentation();
		File source = File.createTempFile("reply-fixture", ".jpg", instrumentation.getTargetContext().getCacheDir());
		DraftsStorage storage = DraftsStorage.getInstance();
		PreparedReplyFiles prepared = new PreparedReplyFiles(2);
		ArrayList<String> refs = new ArrayList<>();
		try {
			Bitmap bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888);
			ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
			try {
				bitmap.eraseColor(0xff329952);
				assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, jpeg));
			} finally {
				bitmap.recycle();
			}
			byte[] raw = jpeg.toByteArray();
			// A synthetic APP1 marker, not a real location.
			byte[] marker = "Exif\0\0SLOOOP_PRIVATE_TEST".getBytes(StandardCharsets.US_ASCII);
			try (DataOutputStream out = new DataOutputStream(Files.newOutputStream(source.toPath()))) {
				out.write(raw, 0, 2);
				out.writeShort(0xffe1);
				out.writeShort(marker.length + 2);
				out.write(marker);
				out.write(raw, 2, raw.length - 2);
			}
			String original = storage.storeAttachmentFile(FileHolder.obtain(source));
			assertNotNull(original);
			refs.add(original);
			instrumentation.runOnMainSync(() -> storage.retainAttachmentDrafts(refs));
			FileHolder holder = storage.getAttachmentDraftFileHolder(original);
			assertNotNull(holder);
			Attachment first = new Attachment(holder, "SLOOOP_PRIVATE_NAME.jpg", null, true, true, true, false, null);
			Attachment second = new Attachment(holder, "second.jpg", null, false, true, false, false,
					new GraphicsUtils.Reencoding(GraphicsUtils.Reencoding.FORMAT_PNG, 100, 1));
			prepared.prepare(storage, new PostingAttachmentsController.SendAttachments(
					new Attachment[] {first, second}, new ArrayList<>(Arrays.asList(original, original))), null, "tech");
			assertEquals(List.of("image/jpeg", "image/png"), prepared.mimes);
			assertFalse(prepared.names.get(0).contains("SLOOOP_PRIVATE_NAME"));
			assertEquals("second.png", prepared.names.get(1));
			for (int i = 0; i < 2; i++) {
				File actual = new File(prepared.paths.get(i));
				assertEquals(storage.getAttachmentDraftFile(prepared.hashes.get(i)), actual);
				assertNotEquals(original, prepared.hashes.get(i));
				assertEquals(actual.length(), prepared.sizes[i]);
				assertFalse(new String(Files.readAllBytes(actual.toPath()), StandardCharsets.ISO_8859_1)
						.contains("SLOOOP_PRIVATE_TEST"));
			}
			assertArrayEquals(Files.readAllBytes(source.toPath()),
					Files.readAllBytes(storage.getAttachmentDraftFile(original).toPath()));
		} finally {
			instrumentation.runOnMainSync(() -> {
				storage.retainAttachmentDrafts(prepared.hashes);
				storage.releaseAttachmentDrafts(prepared.hashes);
				storage.releaseAttachmentDrafts(refs);
			});
			Files.deleteIfExists(source.toPath());
		}
	}
}

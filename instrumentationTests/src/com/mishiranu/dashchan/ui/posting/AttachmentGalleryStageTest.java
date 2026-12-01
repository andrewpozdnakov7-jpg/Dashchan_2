package com.mishiranu.dashchan.ui.posting;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.content.model.FileHolder;
import com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions;
import com.mishiranu.dashchan.ui.posting.photo.PhotoEditorContract;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class AttachmentGalleryStageTest {
	@Test public void editorSaveKeepsAnIndependentCopyForThisPickerOnly() throws Exception {
		Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
		String a = UUID.randomUUID().toString(), b = UUID.randomUUID().toString();
		AttachmentGalleryStage.open(context, a);
		AttachmentGalleryStage.open(context, b);
		byte[] before = "original".getBytes(StandardCharsets.UTF_8);
		byte[] after = "edited".getBytes(StandardCharsets.UTF_8);
		File output = File.createTempFile("editor-export-", ".tmp", context.getCacheDir());
		try {
			String source = AttachmentGalleryStage.copy(context, a, new ByteArrayInputStream(before));
			Intent intent = new Intent().putExtra(AttachmentGalleryStage.SESSION, a);
			assertNotNull(AttachmentGalleryStage.editorInput(context, intent, source));
			Files.write(output.toPath(), after);
			String edited = AttachmentGalleryStage.editorOutput(context, intent, FileHolder.obtain(output));
			assertNotEquals(source, edited);
			assertNull(AttachmentGalleryStage.file(context, b, edited));
			assertArrayEquals(before, Files.readAllBytes(AttachmentGalleryStage.file(context, a, source).toPath()));
			assertArrayEquals(after, Files.readAllBytes(AttachmentGalleryStage.file(context, a, edited).toPath()));
			PhotoAttachmentOptions.Builder requested = new PhotoAttachmentOptions.Builder();
			requested.reencode = true;
			assertNotNull(requested.build().pending(source));
			PhotoAttachmentOptions options = requested.build().applied(edited);
			Intent result = PhotoEditorContract.result(intent, edited, "cut.jpg", source, "a.jpg", 0, options, true);
			PhotoAttachmentOptions restored = AttachmentGalleryStage.options(
					AttachmentGalleryStage.edit(edited, "cut.jpg", "image/jpeg", result));
			assertTrue(restored.isApplied(edited));
			assertNull(restored.pending(edited)); // must not encode a second time when the batch is attached
		} finally {
			output.delete();
			AttachmentGalleryStage.close(context, a);
			AttachmentGalleryStage.close(context, b);
		}
	}
}

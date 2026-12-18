package com.mishiranu.dashchan.ui.posting;

import android.content.Intent;
import android.os.Bundle;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.ui.posting.photo.PhotoAttachmentOptions;
import com.mishiranu.dashchan.ui.posting.photo.PhotoEditorContract;
import java.io.File;
import java.util.ArrayList;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class DraftEditorPagesTest {
    private Intent input(String id, int index) {
        Intent input = ExperimentalImageEditorActivity.createIntent(
                InstrumentationRegistry.getInstrumentation().getTargetContext(), "same-hash", "same.jpg", index);
        return PhotoEditorContract.input(input, new PhotoAttachmentOptions.Builder().build(), id, "request", false, false);
    }

    @Test public void stableIdsSeparateDuplicateFilesAndRestoreActivePageAndHiddenChanges() {
        Intent first = input("first", 0), second = input("second", 2);
        ArrayList<Bundle> inputs = new ArrayList<>();
        inputs.add(first.getExtras());
        inputs.add(second.getExtras());
        Intent launch = new Intent(second).putParcelableArrayListExtra(DraftEditorPages.INPUT, inputs);
        String seed = UUID.randomUUID().toString().replace("-", "");
        File root = new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(), "photo-editor");
        DraftEditorPages pages = new DraftEditorPages(launch, root, seed, null);
        try {
            assertEquals(2, pages.all.size());
            assertEquals(2, pages.current().index);
            assertFalse(pages.has(1));
            assertTrue(pages.has(-1));
            File secondDirectory = pages.current().directory;
            pages.current().dirty = true;
            pages.current().saved = true;
            pages.position = 0;
            assertNotEquals(secondDirectory, pages.current().directory);
            assertFalse(pages.has(-1));
            assertEquals(1, pages.otherChanges());
            Bundle state = new Bundle();
            pages.save(state);
            DraftEditorPages restored = new DraftEditorPages(launch, root, seed, state);
            try {
                assertEquals(0, restored.current().index);
                assertEquals(1, restored.otherChanges());
                assertEquals(secondDirectory, restored.all.get(1).directory);
                assertTrue(restored.all.get(1).saved);
            } finally { restored.release(false); }
        } finally { pages.release(false); }
    }

    @Test public void standaloneInputHasNoAdjacentPage() {
        DraftEditorPages pages = new DraftEditorPages(input("solo", 3),
                InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(), "solo", null);
        try {
            assertEquals(1, pages.all.size());
            assertFalse(pages.has(-1));
            assertFalse(pages.has(1));
            assertEquals(3, pages.current().index);
        } finally { pages.release(false); }
    }
    @Test public void recreatedEditorSharesPendingSessionWrites() {
        Intent launch = input("first", 0);
        String seed = UUID.randomUUID().toString().replace("-", "");
        File root = new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(), "photo-editor");
        DraftEditorPages first = new DraftEditorPages(launch, root, seed, null);
        DraftEditorPages recreated = new DraftEditorPages(launch, root, seed, null);
        var before = first.acquireWorker();
        var after = recreated.acquireWorker();
        try {
            assertSame(before, after);
            first.releaseWorker(before);
            assertFalse(after.isShutdown());
        } finally {
            recreated.releaseWorker(after);
            first.release(false);
            recreated.release(false);
        }
        assertTrue(after.isShutdown());
    }

}

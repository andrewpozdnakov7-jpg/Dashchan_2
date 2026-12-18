package com.mishiranu.dashchan.widget;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class GroupedAttachmentPreviewTest {
    @Test public void originalUpgradePreservesBindingAndRejectsLateFallback() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            AttachmentView view = new AttachmentView(instrumentation.getTargetContext(), null);
            view.layout(0, 0, 64, 64);
            view.enableGroupedPreview();
            String first = "https://example.invalid/a.jpg", second = "https://example.invalid/b.jpg";
            Bitmap small = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888);
            Bitmap sharp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
            Bitmap frame = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
            small.eraseColor(Color.RED); sharp.eraseColor(Color.GREEN);
            try {
                view.resetImage("a"); view.setMediaResource(first);
                view.setGroupedPreviewSource(Uri.parse(first), 64, 64);
                long binding = view.getImageBindingGeneration();
                view.handleLoadedImage("a", small, false, true);
                view.applyGroupedOriginal(first, binding, sharp);
                view.handleLoadedImage("a", small, false, true);
                view.handleLoadedImage("a", null, true, true);
                assertEquals(binding, view.getImageBindingGeneration());
                assertEquals(first, view.getMediaResource());
                view.draw(new Canvas(frame));
                assertEquals(Color.GREEN, frame.getPixel(32, 32));
                view.resetImage("b"); view.setMediaResource(second);
                view.setGroupedPreviewSource(Uri.parse(second), 64, 64);
                view.handleLoadedImage("b", small, false, true);
                view.applyGroupedOriginal(first, binding, sharp);
                view.draw(new Canvas(frame));
                assertEquals(Color.RED, frame.getPixel(32, 32));
            } finally { small.recycle(); sharp.recycle(); frame.recycle(); }
        });
    }
}

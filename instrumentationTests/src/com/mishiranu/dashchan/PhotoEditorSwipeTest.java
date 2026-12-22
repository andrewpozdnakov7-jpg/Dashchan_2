package com.mishiranu.dashchan;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.ui.posting.photo.EditorCanvasView;
import com.mishiranu.dashchan.ui.posting.photo.EditorDocument;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PhotoEditorSwipeTest {
    private static void send(EditorCanvasView view, long time, int action, float... xs) {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[xs.length];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[xs.length];
        for (int i = 0; i < xs.length; i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = i;
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = xs[i];
            coords[i].y = 500;
            coords[i].pressure = 1;
        }
        MotionEvent event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, xs.length,
                props, coords, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { assertTrue(view.onTouchEvent(event)); } finally { event.recycle(); }
    }

    private static void swipe(EditorCanvasView view, int end) {
        long t = SystemClock.uptimeMillis();
        send(view, t, MotionEvent.ACTION_DOWN, 840);
        send(view, t, MotionEvent.ACTION_MOVE, 320);
        send(view, t, end, 100);
    }

    private static void pinch(EditorCanvasView view, float start, float end) {
        long t = SystemClock.uptimeMillis();
        send(view, t, MotionEvent.ACTION_DOWN, 240);
        int second = 1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        send(view, t, MotionEvent.ACTION_POINTER_DOWN | second, 240, start);
        send(view, t, MotionEvent.ACTION_MOVE, 240, end);
        send(view, t, MotionEvent.ACTION_POINTER_UP | second, 240, end);
        send(view, t, MotionEvent.ACTION_MOVE, 850);
        send(view, t, MotionEvent.ACTION_UP, 900);
    }

    @Test public void dirtyPhotoCanPageButZoomPinchRemainderCancelAndBrushCannot() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            Bitmap source = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
            EditorDocument doc = new EditorDocument();
            doc.begin();
            doc.state().mirror = true;
            doc.commit();
            ArrayList<Integer> turns = new ArrayList<>();
            ExecutorService worker = Executors.newSingleThreadExecutor();
            EditorCanvasView view = new EditorCanvasView(instrumentation.getTargetContext(), source, doc,
                    Collections.emptyMap(), worker, new EditorCanvasView.Listener() {
                        public void onChange() {}
                        public void onLimit() { fail(); }
                        public void onRenderFailure() { fail(); }
                        public boolean canPage(int step) { return true; }
                        public void onPage(int step) { turns.add(step); }
                    });
            try {
                view.layout(0, 0, 1000, 1000);
                swipe(view, MotionEvent.ACTION_CANCEL);
                pinch(view, 640, 644); // 1.01x
                swipe(view, MotionEvent.ACTION_UP);
                swipe(view, MotionEvent.ACTION_UP); // Already at the edge.
                pinch(view, 640, 510);
                assertTrue(turns.isEmpty());
                swipe(view, MotionEvent.ACTION_UP);
                assertEquals(Collections.singletonList(1), turns);
                assertTrue(doc.canUndo());
                assertTrue(doc.state().mirror);
                view.setDrawingKind(EditorDocument.Kind.PEN);
                swipe(view, MotionEvent.ACTION_UP);
                assertEquals(1, doc.state().items.size());
                view.setDrawingKind(null);
                view.setCropMode(true);
                swipe(view, MotionEvent.ACTION_CANCEL);
                assertEquals(1, turns.size());
            } finally {
                view.release();
                worker.shutdown();
                source.recycle();
            }
        });
    }

    @Test public void adjacentPhotoEntersWhileTheCurrentPhotoFollowsTheFinger() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Bitmap source = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
            source.eraseColor(Color.RED);
            Bitmap next = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
            next.eraseColor(Color.GREEN);
            Bitmap output = Bitmap.createBitmap(1000, 1000, Bitmap.Config.ARGB_8888);
            ExecutorService worker = Executors.newSingleThreadExecutor();
            EditorCanvasView view = new EditorCanvasView(
                    InstrumentationRegistry.getInstrumentation().getTargetContext(), source, new EditorDocument(),
                    Collections.emptyMap(), worker, new EditorCanvasView.Listener() {
                        public void onChange() {}
                        public void onLimit() { fail(); }
                        public void onRenderFailure() { fail(); }
                        public boolean canPage(int step) { return step == 1; }
                    });
            try {
                view.layout(0, 0, 1000, 1000);
                view.setPagePreview(1, next);
                long time = SystemClock.uptimeMillis();
                send(view, time, MotionEvent.ACTION_DOWN, 840);
                send(view, time, MotionEvent.ACTION_MOVE, 320);
                view.draw(new Canvas(output));
                assertEquals(Color.RED, output.getPixel(180, 500));
                assertEquals(Color.GREEN, output.getPixel(850, 500));
                send(view, time, MotionEvent.ACTION_CANCEL, 320);
            } finally {
                view.release();
                worker.shutdown();
                output.recycle();
                source.recycle();
            }
        });
    }
}

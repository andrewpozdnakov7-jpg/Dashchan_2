package com.mishiranu.dashchan.media;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.content.model.FileHolder;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class TiffPreviewTest {
	@Test public void cachedTiffDecodesInBothByteOrdersAndRespectsViewSize() throws Exception {
		assumeTrue("ffmpeg8".equals(BuildConfig.NATIVE_PLAYER_FFMPEG_FLAVOR));
		Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
		// Gallery cache files can have a hash for a name and no original extension.
		File file = File.createTempFile("tiff-preview-", ".cache", context.getCacheDir());
		try {
			for (ByteOrder order : new ByteOrder[] {ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN}) {
				Files.write(file.toPath(), rgbTiff(order));
				FileHolder holder = FileHolder.obtain(file);
				assertEquals(FileHolder.ImageType.IMAGE_TIFF, holder.getImageType());
				Bitmap full = holder.readImageBitmap(16, true, true);
				assertNotNull(full);
				try {
					assertEquals(2, full.getWidth());
					assertEquals(1, full.getHeight());
					assertEquals(Color.RED, full.getPixel(0, 0));
					assertEquals(Color.GREEN, full.getPixel(1, 0));
				} finally {
					full.recycle();
				}
				Bitmap reduced = holder.readImageBitmap(1, true, true);
				assertNotNull(reduced);
				try {
					assertEquals(1, reduced.getWidth());
					assertEquals(1, reduced.getHeight());
				} finally {
					reduced.recycle();
				}
			}
			Files.write(file.toPath(), new byte[] {'I', 'I', 42, 0, 8, 0, 0, 0});
			assertNull(FileHolder.obtain(file).readImageBitmap(16, true, true));
		} finally {
			Files.deleteIfExists(file.toPath());
		}
	}

	private static byte[] rgbTiff(ByteOrder order) {
		int ifdOffset = 8;
		int entries = 10;
		int bitsOffset = ifdOffset + 2 + entries * 12 + 4;
		int pixelsOffset = bitsOffset + 6;
		ByteBuffer out = ByteBuffer.allocate(pixelsOffset + 6).order(order);
		byte marker = order == ByteOrder.LITTLE_ENDIAN ? (byte) 'I' : (byte) 'M';
		out.put(marker).put(marker).putShort((short) 42).putInt(ifdOffset);
		out.putShort((short) entries);
		entry(out, 256, 4, 1, 2); // Width
		entry(out, 257, 4, 1, 1); // Height
		entry(out, 258, 3, 3, bitsOffset);
		entry(out, 259, 3, 1, 1); // No compression
		entry(out, 262, 3, 1, 2); // RGB
		entry(out, 273, 4, 1, pixelsOffset);
		entry(out, 277, 3, 1, 3); // Samples per pixel
		entry(out, 278, 4, 1, 1); // Rows per strip
		entry(out, 279, 4, 1, 6); // Strip byte count
		entry(out, 284, 3, 1, 1); // Interleaved channels
		out.putInt(0).putShort((short) 8).putShort((short) 8).putShort((short) 8);
		out.put(new byte[] {(byte) 255, 0, 0, 0, (byte) 255, 0});
		return out.array();
	}

	private static void entry(ByteBuffer out, int tag, int type, int count, int value) {
		out.putShort((short) tag).putShort((short) type).putInt(count);
		if (type == 3 && count == 1) out.putShort((short) value).putShort((short) 0);
		else out.putInt(value);
	}
}

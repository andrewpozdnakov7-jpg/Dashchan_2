package com.mishiranu.dashchan.ui.posting;

import static org.junit.Assert.assertThrows;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import org.junit.Test;

public class ReplyImageCheckTest {
	private static void verify(boolean hash, int... data) throws IOException {
		File file = File.createTempFile("reply-image", ".bin");
		try {
			byte[] bytes = new byte[data.length];
			for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) data[i];
			Files.write(file.toPath(), bytes);
			ReplyImageCheck.verify(file, hash);
		} finally {
			Files.deleteIfExists(file.toPath());
		}
	}

	@Test public void jpegRejectsExifAndTruncationAndUnexpectedTail() throws IOException {
		verify(false, 255,216, 255,218,0,2, 1,255,0,3, 255,217);
		verify(true, 255,216, 255,218,0,2, 1,255,217, 1,2,3,4,5,6);
		assertThrows(IOException.class, () -> verify(false, 255,216, 255,225,0,4,1,2, 255,218,0,2, 1,255,217));
		assertThrows(IOException.class, () -> verify(false, 255,216, 255,218,0,2, 1));
		assertThrows(IOException.class, () -> verify(false, 255,216, 255,218,0,2, 1,255,217,1));
	}

	@Test public void pngRejectsTextAndExifChunks() throws IOException {
		verify(false, 137,80,78,71,13,10,26,10, 0,0,0,1,73,68,65,84,1,0,0,0,0, 0,0,0,0,73,69,78,68,0,0,0,0);
		for (String name : new String[] {"eXIf", "tEXt", "zTXt", "iTXt", "tIME"}) {
			assertThrows(IOException.class, () -> verify(false, 137,80,78,71,13,10,26,10,
					0,0,0,1,name.charAt(0),name.charAt(1),name.charAt(2),name.charAt(3),1,0,0,0,0,
					0,0,0,1,73,68,65,84,1,0,0,0,0, 0,0,0,0,73,69,78,68,0,0,0,0));
		}
	}
}

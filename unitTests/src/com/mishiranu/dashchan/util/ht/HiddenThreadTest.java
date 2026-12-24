package com.mishiranu.dashchan.util.ht;

import java.util.List;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class HiddenThreadTest {
	@Test public void publicAndPasswordProtectedTextRoundTrip() throws Exception {
		String text = "Скрытый текст";
		for (String password : List.of("", "test password")) {
			byte[] payload = HiddenThread.buildPayload(text, Map.of(), password, null, null);
			int[] pixels = new int[320 * 240];
			Stegano.hide(pixels, payload);
			var attempts = password.isEmpty() ? List.<HiddenThreadImage.Attempt>of()
					: List.of(new HiddenThreadImage.Attempt("test", password));
			var found = HiddenThreadImage.extractFromPixels(pixels, attempts, List.of());
			assertNotNull(found);
			assertEquals(text, found.message);
			if (!password.isEmpty()) assertNull(HiddenThreadImage.extractFromPixels(pixels, List.of(), List.of()));
		}
	}

	@Test public void anArchiveCannotExpandPastTheReadLimit() throws Exception {
		byte[] payload = HiddenThread.buildPayload("text", Map.of("large.bin", new byte[4 * 1024 * 1024]),
				"", null, null);
		assertNull(HiddenThread.decryptPayload(payload, 0, ""));
	}
}

package chan.http;

import static org.junit.Assert.*;
import org.junit.Test;

public class ReaderCheckTest {
	@Test public void ordinaryHttpFailureIsNotVerification() {
		assertFalse(OkHttpTransport.isReaderChallenge(403, null));
		assertFalse(OkHttpTransport.isReaderChallenge(403, "other"));
		assertFalse(OkHttpTransport.isReaderChallenge(503, null));
		assertFalse(OkHttpTransport.isReaderChallenge(404, null));
		assertFalse(OkHttpTransport.isReaderChallenge(304, "challenge"));
	}

	@Test public void explicitReaderCheckUsesTheSiteSignal() {
		assertTrue(OkHttpTransport.isReaderChallenge(403, "challenge"));
		assertTrue(OkHttpTransport.isReaderChallenge(503, "Challenge"));
		assertTrue(OkHttpTransport.isReaderChallenge(200, "challenge"));
	}
}

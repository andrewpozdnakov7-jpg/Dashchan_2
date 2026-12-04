package chan.http;

import com.mishiranu.dashchan.chan.soyjak.SoyjakDiagnostics;
import java.util.HashMap;
import java.util.Map;

/**
 * Chan-to-transport registry.
 *
 * <p>Only chans listed here leave the legacy {@code HttpURLConnection} path. Soyjak is the
 * first user because its Cloudflare configuration rejects HTTP/1.1. Arhivach and 1chan.ca
 * can be added later with the same generic {@link OkHttpTransport}.</p>
 */
final class HttpTransports {
	private static final Map<String, HttpTransport> TRANSPORTS = new HashMap<>();

	static {
		TRANSPORTS.put("soyjak", new OkHttpTransport("soyjak", "cf_clearance",
				(name, details) -> SoyjakDiagnostics.event(name, details)));
	}

	private HttpTransports() {}

	static HttpTransport get(String chanName) {
		return chanName != null ? TRANSPORTS.get(chanName) : null;
	}
}

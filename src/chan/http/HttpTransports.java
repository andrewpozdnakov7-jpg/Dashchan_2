package chan.http;

import com.mishiranu.dashchan.chan.arhivach.ArhivachBrowserSession;
import com.mishiranu.dashchan.chan.fourchan.FourchanBrowserSession;
import com.mishiranu.dashchan.chan.onechan.OnechanBrowserSession;
import com.mishiranu.dashchan.chan.onechan.OnechanDiagnostics;
import com.mishiranu.dashchan.chan.soyjak.SoyjakDiagnostics;
import com.mishiranu.dashchan.chan.u18chan.U18chanBrowserSession;
import java.util.HashMap;
import java.util.Map;

/**
 * Chan-to-transport registry.
 *
 * <p>Only chans listed here leave the legacy {@code HttpURLConnection} path. Soyjak is the
 * first user because its Cloudflare configuration rejects HTTP/1.1. 1chan.ca uses the same
 * transport for reads, captcha and posting; Arhivach is read-only.</p>
 */
final class HttpTransports {
	private static final Map<String, HttpTransport> TRANSPORTS = new HashMap<>();

	static {
		TRANSPORTS.put("soyjak", new OkHttpTransport("soyjak", "cf_clearance",
				(name, details) -> SoyjakDiagnostics.event(name, details)));
		TRANSPORTS.put(OnechanBrowserSession.CHAN_NAME,
				new OkHttpTransport(OnechanBrowserSession.CHAN_NAME, "cf_clearance",
						(name, details) -> OnechanDiagnostics.event(name, details),
						false, true));
		TRANSPORTS.put(FourchanBrowserSession.CHAN_NAME,
				new FourchanHttpTransport());
		TRANSPORTS.put(ArhivachBrowserSession.CHAN_NAME,
				new OkHttpTransport(ArhivachBrowserSession.CHAN_NAME, "cf_clearance",
						(name, details) -> ArhivachBrowserSession.event(name, details),
						true, true));
		TRANSPORTS.put(U18chanBrowserSession.CHAN_NAME,
				new OkHttpTransport(U18chanBrowserSession.CHAN_NAME, "cf_clearance", null, false, true));
	}

	private HttpTransports() {}

	static HttpTransport get(String chanName) {
		return chanName != null ? TRANSPORTS.get(chanName) : null;
	}
}

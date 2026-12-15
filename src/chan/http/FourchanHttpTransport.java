package chan.http;

import android.net.Uri;
import com.mishiranu.dashchan.chan.fourchan.FourchanBrowserSession;
import com.mishiranu.dashchan.chan.fourchan.FourchanDiagnostics;

/**
 * HTTP/2 transport for the two 4chan endpoints that Cloudflare protects with a browser
 * check: the manual CAPTCHA and the reply POST.
 *
 * <p>Reads, board rules and the Pass authorization keep the legacy transport. Only the
 * requests that need the clearance obtained in the visible WebView are routed here, so a
 * change in the posting path cannot affect ordinary reading.</p>
 */
final class FourchanHttpTransport implements HttpTransport {
	private final HttpTransport delegate = new OkHttpTransport(
			FourchanBrowserSession.CHAN_NAME, "cf_clearance",
			(name, details) -> FourchanDiagnostics.event(name, details));

	@Override
	public HttpResponse perform(HttpRequest request) throws HttpException {
		Uri uri = request.uri;
		if (uri == null || !"sys.4chan.org".equalsIgnoreCase(uri.getHost())) return null;
		String path = uri.getPath();
		if (path == null) return null;
		if (!"/captcha".equals(path) && !path.endsWith("/post")) return null;
		return delegate.perform(request);
	}
}

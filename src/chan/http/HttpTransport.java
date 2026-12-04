package chan.http;

/**
 * Optional alternative HTTP transport for a single chan.
 *
 * <p>The default implementation stays {@code HttpURLConnection}. A transport is selected by
 * chan name in {@link HttpTransports}; returning {@code null} from {@link #perform} falls
 * back to the default path. This keeps new protocol support isolated from chans that do not
 * need it.</p>
 */
interface HttpTransport {
	HttpResponse perform(HttpRequest request) throws HttpException;

	interface Diagnostics {
		void event(String name, String details);
	}
}

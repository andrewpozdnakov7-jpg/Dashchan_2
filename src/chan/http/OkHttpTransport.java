package chan.http;

import android.net.Uri;
import android.util.Pair;
import chan.content.Chan;
import chan.util.StringUtils;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.content.AdvancedPreferences;
import com.mishiranu.dashchan.content.model.ErrorItem;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import okhttp3.Headers;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * HTTP/2-capable transport backed by OkHttp.
 *
 * <p>The platform {@code HttpURLConnection} used by {@link HttpClient} stays on HTTP/1.1 on
 * Android. Cloudflare on Soyjak rejects HTTP/1.1 even with a valid clearance cookie, so this
 * transport is selected per chan from {@link HttpTransports}. Soyjak keeps the full method
 * set. Chans registered with {@code idempotentOnly} use this transport for reads, threads,
 * thumbnails and attachments, while their posting and captcha requests stay on the legacy
 * path until they are tested separately.</p>
 *
 * <p>When {@code firewallBlockOnChallenge} is set, a confirmed site check is reported as
 * {@link ErrorItem.Type#FIREWALL_BLOCK}, which the 1chan.ca and Arhivach screens already
 * understand. Soyjak keeps its own {@code BROWSER_CHALLENGE} flow.</p>
 */
final class OkHttpTransport implements HttpTransport {
	private static final long TIMEOUT_SECONDS = 15L;

	private final String chanName;
	private final String clearanceCookie;
	private final Diagnostics diagnostics;
	private final boolean idempotentOnly;
	private final boolean firewallBlockOnChallenge;
	private final OkHttpClient client;
	private final OkHttpClient noRedirectClient;

	OkHttpTransport(String chanName, String clearanceCookie, Diagnostics diagnostics) {
		this(chanName, clearanceCookie, diagnostics, false, false);
	}

	OkHttpTransport(String chanName, String clearanceCookie, Diagnostics diagnostics,
			boolean idempotentOnly, boolean firewallBlockOnChallenge) {
		this.chanName = chanName;
		this.clearanceCookie = clearanceCookie;
		this.diagnostics = diagnostics;
		this.idempotentOnly = idempotentOnly;
		this.firewallBlockOnChallenge = firewallBlockOnChallenge;
		client = new OkHttpClient.Builder()
				.connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
				.readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
				.eventListenerFactory(NetworkActivityHttpEvents::create)
				.build();
		noRedirectClient = client.newBuilder()
				.followRedirects(false)
				.followSslRedirects(false)
				.build();
	}

	static boolean isReaderChallenge(int code, String mitigation) {
		return (code == 403 || code == 503 || code == 200) && "challenge".equalsIgnoreCase(mitigation);
	}

	@Override
	public HttpResponse perform(HttpRequest request) throws HttpException {
		boolean getLike = request.requestMethod == HttpRequest.RequestMethod.GET
				|| request.requestMethod == HttpRequest.RequestMethod.HEAD;
		if (getLike) {
			if (request.requestEntity != null) return null;
		} else if (idempotentOnly) {
			// Cloudflare rejects reads on HTTP/1.1 for these chans. Their posting and
			// captcha requests stay on the legacy path until they are tested separately.
			return null;
		} else if (request.requestMethod != HttpRequest.RequestMethod.POST
				&& request.requestMethod != HttpRequest.RequestMethod.PUT
				&& request.requestMethod != HttpRequest.RequestMethod.DELETE) {
			return null;
		}
		HttpHolder holder = request.getHolder();
		holder.checkThread();
		if (holder.isInterrupted()) {
			throw new HttpException(ErrorItem.Type.DOWNLOAD, false, false);
		}
		Chan chan = holder.chan;
		// A configured proxy keeps the legacy path: it may terminate or inspect TLS, and
		// forwarding that traffic through OkHttp would silently bypass the user's choice.
		if (HttpClient.getInstance().getProxy(chan) != null) {
			return null;
		}
		Uri uri = request.uri;
		Request.Builder builder = new Request.Builder().url(uri.toString());
		RequestBody requestBody = null;
		if (request.requestEntity != null) {
			ByteArrayOutputStream output = new ByteArrayOutputStream();
			try {
				request.requestEntity.write(output);
			} catch (IOException e) {
				throw new HttpException(ErrorItem.Type.DOWNLOAD, false, false, e);
			}
			byte[] content = output.toByteArray();
			String contentType = request.requestEntity.getContentType();
			MediaType mediaType = contentType != null ? MediaType.parse(contentType) : null;
			requestBody = RequestBody.create(content, mediaType);
		}
		switch (request.requestMethod) {
			case GET: builder.get(); break;
			case HEAD: builder.head(); break;
			case POST: builder.post(requestBody != null ? requestBody
					: RequestBody.create(new byte[0], null)); break;
			case PUT: builder.put(requestBody != null ? requestBody
					: RequestBody.create(new byte[0], null)); break;
			case DELETE: builder.method("DELETE", requestBody); break;
			default: return null;
		}
		Set<String> headerNames = new HashSet<>();
		String userAgent = null;
		if (request.headers != null) {
			for (Pair<String, String> header : request.headers) {
				if (header.first == null || header.second == null) {
					continue;
				}
				if ("Connection".equalsIgnoreCase(header.first)
						|| "Accept-Encoding".equalsIgnoreCase(header.first)
						|| "Content-Length".equalsIgnoreCase(header.first)
						|| "Host".equalsIgnoreCase(header.first)) {
					continue;
				}
				builder.header(header.first, header.second);
				headerNames.add(header.first.toLowerCase(Locale.ROOT));
				if ("User-Agent".equalsIgnoreCase(header.first)) {
					userAgent = header.second;
				}
			}
		}
		boolean userAgentProvided = userAgent != null;
		if (userAgent == null) {
			userAgent = AdvancedPreferences.getUserAgent(chanName);
			builder.header("User-Agent", userAgent);
			headerNames.add("user-agent");
		}
		applyBrowserHeaders(builder, uri, headerNames);
		if (!getLike && !headerNames.contains("origin") && uri.getAuthority() != null) {
			builder.header("Origin", "https://" + uri.getAuthority());
		}
		String cookies = buildCookies(request, chan);
		if (!cookies.isEmpty()) {
			builder.header("Cookie", cookies);
		}
		if (getLike && userAgent != null && "arhivach".equals(chanName) && !userAgentProvided
				&& cookies.isEmpty() && "https".equalsIgnoreCase(uri.getScheme())
				&& "arhivach.vc".equalsIgnoreCase(uri.getHost())) {
			// Keep the deliberate archive identification that the legacy path adds.
			String product = "Slooop/" + BuildConfig.VERSION_NAME;
			if (!userAgent.equals(product) && !userAgent.endsWith(" " + product)) {
				userAgent = userAgent + " " + product;
				builder.header("User-Agent", userAgent);
				if (diagnostics != null) diagnostics.event("archive_user_agent", "product=" + product);
			}
		}
		if (request.rangeStart >= 0 || request.rangeEnd >= 0) {
			builder.header("Range", "bytes=" + (request.rangeStart >= 0 ? request.rangeStart : "")
					+ "-" + (request.rangeEnd >= 0 ? request.rangeEnd : ""));
		}
		if (diagnostics != null) {
			diagnostics.event("native_transport", "transport=okhttp proxy=no");
			diagnostics.event("native_request", "transport=okhttp path=" + uri.getPath()
					+ " cookie=" + (cookies.isEmpty() ? "none" : "present")
					+ " cookieLen=" + cookies.length());
		}
		OkHttpClient httpClient = request.redirectHandler == HttpRequest.RedirectHandler.NONE
				? noRedirectClient : client;
		NetworkActivityHttpEvents.tag(builder, request);
		Request okRequest = builder.build();
		if (diagnostics != null && "fourchan".equalsIgnoreCase(chanName)) {
			StringBuilder headerLog = new StringBuilder();
			for (String name : new String[] {"Accept", "X-Requested-With", "Sec-Fetch-Site",
					"Sec-Fetch-Mode", "Sec-Fetch-Dest", "Origin", "Referer", "Accept-Language", "User-Agent"}) {
				String value = okRequest.header(name);
				if (value != null) {
					headerLog.append(name).append('=')
							.append(value.length() > 48 ? value.substring(0, 48) + "…" : value).append("; ");
				}
			}
			diagnostics.event("native_request_headers", headerLog.toString());
			diagnostics.event("native_request_headers_all", headersLog(okRequest.headers(), false));
		}
		Response response;
		try {
			response = httpClient.newCall(okRequest).execute();
		} catch (IOException e) {
			if (diagnostics != null) {
				diagnostics.event("native_error", "transport=okhttp type=" + e.getClass().getSimpleName());
			}
			throw HttpClient.transformConnectionIOException(e, null, uri.getHost());
		}
		int code = response.code();
		if (holder.isWatcherRead()) holder.recordWatcherResponse(code, response.header("CF-Mitigated"), response.header("Retry-After"));
		String message = response.message();
		String contentType = response.header("Content-Type");
		if (diagnostics != null) {
			diagnostics.event("native_response", "transport=okhttp status=" + code
					+ " protocol=" + response.protocol()
					+ " cfMitigated=" + (response.header("CF-Mitigated") != null)
					+ " cfRay=" + (response.header("CF-RAY") != null)
					+ " type=" + (contentType != null ? contentType : "none"));
			if ("fourchan".equalsIgnoreCase(chanName)) {
				diagnostics.event("native_response_headers", headersLog(response.headers(), true));
			}
		}
		if (holder.isAdaptiveAutomaticRead() && "challenge".equalsIgnoreCase(response.header("CF-Mitigated"))) {
			response.close();
			throw new HttpException(ErrorItem.Type.FIREWALL_BLOCK, true, false);
		}
		if (code == 304) {
			response.close();
			throw new HttpException(304, message);
		}
		// CF-Ray also accompanies ordinary denials. Limit this distinction to reader traffic.
		// Do not change 4chan's dedicated captcha transport or any posting request.
		boolean reader = getLike && (firewallBlockOnChallenge || "soyjak".equals(chanName));
		if (reader && isReaderChallenge(code, response.header("CF-Mitigated"))) {
			response.close();
			if (diagnostics != null) diagnostics.event("native_challenge", "transport=okhttp status=" + code);
			throw new HttpException(firewallBlockOnChallenge ? ErrorItem.Type.FIREWALL_BLOCK
					: ErrorItem.Type.BROWSER_CHALLENGE, true, false);
		}
		if (!reader && firewallBlockOnChallenge) {
			String cfMitigated = response.header("CF-Mitigated");
			boolean cloudflare = (code == 403 || code == 503)
					&& (cfMitigated != null || response.header("CF-RAY") != null);
			if (cloudflare) {
				response.close();
				if (diagnostics != null) {
					diagnostics.event("native_challenge", "transport=okhttp status=" + code
							+ " cfMitigated=" + (cfMitigated != null));
				}
				throw new HttpException(ErrorItem.Type.FIREWALL_BLOCK, true, false);
			}
		}
		if (code >= 400 && request.successOnly) {
			response.close();
			if (!reader && code == 403) {
				throw new HttpException(ErrorItem.Type.BROWSER_CHALLENGE, true, false);
			}
			throw new HttpException(code, message);
		}
		ResponseBody body = response.body();
		InputStream input = body != null ? body.byteStream() : new ByteArrayInputStream(new byte[0]);
		HttpResponse result = new HttpResponse(code, response.headers().toMultimap(), input, response::close);
		result.setTransportRequestUri(uri);
		String location = response.header("Location");
		if (location != null) {
			Uri redirected = HttpClient.getInstance().obtainRedirectedUri(uri, location);
			result.setTransportRedirectedUri(redirected != null ? redirected : Uri.parse(location));
			if (diagnostics != null) {
				diagnostics.event("native_redirect", "status=" + code + " target=present");
			}
		}
		return result;
	}

	/** One-line dump of all headers for the 4chan diagnostics log. */
	private static String headersLog(Headers headers, boolean response) {
		StringBuilder builder = new StringBuilder();
		for (int i = 0; i < headers.size(); i++) {
			String name = headers.name(i);
			String value = headers.value(i);
			if (builder.length() > 0) builder.append(" | ");
			builder.append(name).append(": ");
			if (!response && "cookie".equalsIgnoreCase(name)) {
				// Request cookies are dumped by the 4chan bridge with value fingerprints;
				// keep only names here (the value may contain secrets).
				builder.append(cookieNamesOnly(value));
			} else if (response && "set-cookie".equalsIgnoreCase(name)) {
				builder.append(cookieHeaderSummary(value));
			} else {
				builder.append(value.length() > 500 ? value.substring(0, 500) + "…" : value);
			}
		}
		return builder.length() == 0 ? "none" : builder.toString();
	}

	private static String cookieNamesOnly(String cookies) {
		StringBuilder builder = new StringBuilder();
		for (String pair : cookies.split(";\\s*")) {
			int equals = pair.indexOf('=');
			String name = equals > 0 ? pair.substring(0, equals).trim() : pair.trim();
			if (name.isEmpty()) continue;
			if (builder.length() > 0) builder.append(", ");
			builder.append(name);
		}
		return builder.length() == 0 ? "none" : builder.toString();
	}

	/** Name and value length of a Set-Cookie header; the value itself is not logged. */
	private static String cookieHeaderSummary(String header) {
		if (header == null) return "none";
		int semicolon = header.indexOf(';');
		String pair = semicolon >= 0 ? header.substring(0, semicolon) : header;
		int equals = pair.indexOf('=');
		String name = equals > 0 ? pair.substring(0, equals).trim() : "cookie";
		String value = equals >= 0 ? pair.substring(equals + 1) : "";
		return name + " len=" + value.length();
	}

	private String buildCookies(HttpRequest request, Chan chan) {
		String cookies = request.cookieBuilder != null ? request.cookieBuilder.build() : "";
		String clearance = chan != null && chan.configuration != null
				? chan.configuration.getCookie(clearanceCookie) : null;
		if (!StringUtils.isEmpty(clearance) && !containsCookie(cookies, clearanceCookie)) {
			if (!cookies.isEmpty()) {
				cookies += "; ";
			}
			cookies += clearanceCookie + "=" + clearance;
		}
		return cookies;
	}

	private static boolean containsCookie(String cookies, String name) {
		if (StringUtils.isEmpty(cookies)) {
			return false;
		}
		String prefix = name + "=";
		for (String part : cookies.split(";\\s*")) {
			if (part.startsWith(prefix)) {
				return true;
			}
		}
		return false;
	}

	private static void applyBrowserHeaders(Request.Builder builder, Uri uri, Set<String> headerNames) {
		String path = uri.getPath();
		path = path != null ? path.toLowerCase(Locale.ROOT) : "";
		boolean json = path.endsWith(".json");
		// A request that declares X-Requested-With is a script fetch, not a document
		// navigation. CloudFlare-protected endpoints can answer the two differently.
		boolean xhr = headerNames.contains("x-requested-with");
		boolean image = path.contains("/thumb/") || path.contains("/src/")
				|| path.contains("/captcha/") || path.contains("/uploads/")
				|| path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg")
				|| path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".avif");
		if (!headerNames.contains("accept")) {
			builder.header("Accept", json ? "application/json, text/plain, */*"
					: image ? "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"
					: "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
		}
		if (!headerNames.contains("accept-language")) {
			Locale locale = Locale.getDefault();
			String tag = locale.toLanguageTag();
			String language = locale.getLanguage();
			builder.header("Accept-Language", tag.isEmpty() || "und".equals(tag)
					? "en-US,en;q=0.9" : tag + "," + language + ";q=0.9");
		}
		if (!headerNames.contains("referer") && uri.getAuthority() != null) {
			builder.header("Referer", "https://" + uri.getAuthority() + "/");
		}
		if (!headerNames.contains("sec-fetch-site")) {
			builder.header("Sec-Fetch-Site", xhr ? "same-site" : "same-origin");
		}
		if (!headerNames.contains("sec-fetch-mode")) {
			builder.header("Sec-Fetch-Mode", xhr || json ? "cors" : image ? "no-cors" : "navigate");
		}
		if (!headerNames.contains("sec-fetch-dest")) {
			builder.header("Sec-Fetch-Dest", xhr || json ? "empty" : image ? "image" : "document");
		}
		if (!xhr && !json && !image) {
			if (!headerNames.contains("sec-fetch-user")) {
				builder.header("Sec-Fetch-User", "?1");
			}
			if (!headerNames.contains("upgrade-insecure-requests")) {
				builder.header("Upgrade-Insecure-Requests", "1");
			}
		}
	}
}

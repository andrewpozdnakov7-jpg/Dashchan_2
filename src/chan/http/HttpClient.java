package chan.http;

import android.content.Context;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Pair;
import androidx.annotation.NonNull;
import chan.content.Chan;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.chan.soyjak.SoyjakDiagnostics;
import com.mishiranu.dashchan.chan.soyjak.SoyjakHeadlessChallenge;
import com.mishiranu.dashchan.content.AdvancedPreferences;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.util.LocalNetworkPermission;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.util.IOUtils;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.SequenceInputStream;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.Authenticator;
import java.net.HttpURLConnection;
import java.net.IDN;
import java.net.InetAddress;
import java.net.ConnectException;
import java.net.NoRouteToHostException;
import java.net.UnknownHostException;
import java.net.InetSocketAddress;
import java.net.MalformedURLException;
import java.net.Proxy;
import java.net.PasswordAuthentication;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.GZIPInputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipException;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import org.brotli.dec.BrotliInputStream;

public class HttpClient {
	private static final HashMap<String, String> SHORT_RESPONSE_MESSAGES = new HashMap<>();
	private static final ThreadLocal<ProxyData> PROXY_AUTHENTICATION = new ThreadLocal<>();

	static final int HTTP_TEMPORARY_REDIRECT = 307;

	static {
		SHORT_RESPONSE_MESSAGES.put("Internal Server Error", "Internal Error");
		SHORT_RESPONSE_MESSAGES.put("Service Temporarily Unavailable", "Service Unavailable");

		SecurityProviderInstaller.installIfEnabled();
		Authenticator.setDefault(new Authenticator() {
			@Override
			protected PasswordAuthentication getPasswordAuthentication() {
				ProxyData data = PROXY_AUTHENTICATION.get();
				// Android's SOCKS implementation labels its SOCKS5 challenge as SERVER, not PROXY.
				boolean proxyChallenge = getRequestorType() == RequestorType.PROXY || data != null && data.socks &&
						getRequestorType() == RequestorType.SERVER &&
						"SOCKS5".equalsIgnoreCase(getRequestingProtocol());
				if (data == null || data.authInvalid || data.username == null || data.password == null ||
						!proxyChallenge || getRequestingHost() == null ||
						!data.host.equalsIgnoreCase(getRequestingHost()) || data.port != getRequestingPort()) {
					return null;
				}
				return new PasswordAuthentication(data.username, data.password.toCharArray());
			}
		});

		/*
		 * MediaPlayer uses MediaHTTPConnection that uses its own CookieHandler instance.
		 * This cause some bugs in application work.
		 *
		 * This CookieHandler doesn't allow the application to store cookies when chan HttpClient used.
		 */
		CookieHandler.setDefault(new CookieHandler() {
			private final CookieManager cookieManager = new CookieManager();

			private boolean isInternalRequest() {
				StackTraceElement[] elements = Thread.currentThread().getStackTrace();
				for (StackTraceElement element : elements) {
					if (HttpClient.class.getName().equals(element.getClassName())) {
						return true;
					}
				}
				return false;
			}

			@Override
			public void put(URI uri, Map<String, List<String>> responseHeaders) throws IOException {
				if (isInternalRequest()) {
					return;
				}
				cookieManager.put(uri, responseHeaders);
			}

			@Override
			public Map<String, List<String>> get(URI uri, Map<String, List<String>> requestHeaders) throws IOException {
				if (isInternalRequest()) {
					return Collections.emptyMap();
				}
				return cookieManager.get(uri, requestHeaders);
			}
		});
	}

	private static final HttpClient INSTANCE = new HttpClient();

	public static HttpClient getInstance() {
		return INSTANCE;
	}

	private HttpClient() {}

	public static class ProxyData {
		public final boolean socks;
		public final String host;
		public final int port;
		public final String username;
		public final String password;
		public final boolean authInvalid;

		public ProxyData(boolean socks, String host, int port) {
			this(socks, host, port, null, null, false);
		}

		public ProxyData(boolean socks, String host, int port, String username, String password,
				boolean authInvalid) {
			this.socks = socks;
			this.host = host;
			this.port = port;
			this.username = username;
			this.password = password;
			this.authInvalid = authInvalid;
		}

		private Proxy proxy;

		public Proxy getProxy() {
			if (proxy == null) {
				try {
					proxy = new Proxy(socks ? Proxy.Type.SOCKS : Proxy.Type.HTTP,
							InetSocketAddress.createUnresolved(host, port));
				} catch (Exception e) {
					e.printStackTrace();
				}
			}
			return proxy;
		}

		@Override
		public boolean equals(Object o) {
			if (o == this) {
				return true;
			}
			if (o instanceof ProxyData) {
				ProxyData proxyData = (ProxyData) o;
				return socks == proxyData.socks &&
						CommonUtils.equals(host, proxyData.host) &&
						port == proxyData.port &&
						CommonUtils.equals(username, proxyData.username) &&
						CommonUtils.equals(password, proxyData.password) &&
						authInvalid == proxyData.authInvalid;
			}
			return false;
		}

		@Override
		public int hashCode() {
			int result = (socks ? 1 : 0);
			result = 31 * result + (host != null ? host.hashCode() : 0);
			result = 31 * result + port;
			result = 31 * result + (username != null ? username.hashCode() : 0);
			result = 31 * result + (password != null ? password.hashCode() : 0);
			result = 31 * result + (authInvalid ? 1 : 0);
			return result;
		}
	}

	public boolean checkProxyValid(Map<String, String> map) {
		String host = map.get(Preferences.SUB_KEY_PROXY_HOST);
		String port = map.get(Preferences.SUB_KEY_PROXY_PORT);
		String username = map.get(Preferences.SUB_KEY_PROXY_USERNAME);
		String password = map.get(Preferences.SUB_KEY_PROXY_PASSWORD);
		if (StringUtils.isEmpty(host)) {
			return StringUtils.isEmpty(port) && StringUtils.isEmpty(username) && StringUtils.isEmpty(password);
		}
		if (StringUtils.isEmpty(username) != StringUtils.isEmpty(password) ||
				host.indexOf('\r') >= 0 || host.indexOf('\n') >= 0 || host.indexOf('@') >= 0) return false;
		ProxyData proxyData = getProxyData(map);
		return proxyData != null && proxyData.getProxy() != null;
	}

	public ProxyData getProxyData(Chan chan) {
		return getProxyData(Preferences.getProxy(chan));
	}

	private ProxyData getProxyData(Map<String, String> map) {
		if (map != null) {
			String host = map.get(Preferences.SUB_KEY_PROXY_HOST);
			if (!StringUtils.isEmpty(host)) {
				int port;
				try {
					port = Integer.parseInt(map.get(Preferences.SUB_KEY_PROXY_PORT));
				} catch (Exception e) {
					port = -1;
				}
				if (port > 0 && port <= 65535) {
					boolean socks = Preferences.VALUE_PROXY_TYPE_SOCKS.equals(map.get(Preferences.SUB_KEY_PROXY_TYPE));
					return new ProxyData(socks, host, port, map.get(Preferences.SUB_KEY_PROXY_USERNAME),
							map.get(Preferences.SUB_KEY_PROXY_PASSWORD),
							map.containsKey(Preferences.SUB_KEY_PROXY_AUTH_INVALID));
				}
			}
		}
		return null;
	}

	Proxy getProxy(Chan chan) {
		ProxyData proxyData = getProxyData(chan);
		synchronized (proxies) {
			ProxyData lastProxyData = proxies.get(chan.name);
			if (CommonUtils.equals(proxyData, lastProxyData)) {
				// With initialized proxy object
				proxyData = lastProxyData;
			} else {
				proxies.put(chan.name, proxyData);
			}
		}
		return proxyData != null ? proxyData.getProxy() : null;
	}

	private final HashMap<String, ProxyData> proxies = new HashMap<>();

	static ProxyData setProxyAuthentication(ProxyData data) {
		ProxyData previous = PROXY_AUTHENTICATION.get();
		if (data != null) PROXY_AUTHENTICATION.set(data);
		else PROXY_AUTHENTICATION.remove();
		return previous;
	}
	private final ThreadLocal<HandshakeSSLSocket.Session> handshakeSessions = new ThreadLocal<>();

	private SSLSocketFactory sslSocketFactory;

	static final class InterruptedHttpException extends IOException {
		public HttpException toHttp() {
			return new HttpException(null, false, false, this);
		}
	}

	private static final class RetryException extends Exception {}
	private static final class HandshakeTimeoutException extends IOException {}

	enum Encoding {
		IDENTITY("identity", false),
		GZIP("gzip", true),
		DEFLATE("deflate", true),
		BROTLI("br", true),
		UNKNOWN("", false);

		public final String name;
		public final boolean use;

		Encoding(String name, boolean use) {
			this.name = name;
			this.use = use;
		}

		public static Encoding get(HttpURLConnection connection) {
			if (connection != null) {
				String contentEncoding = connection.getContentEncoding();
				if (!StringUtils.isEmpty(contentEncoding)) {
					for (Encoding encoding : values()) {
						if (contentEncoding.equals(encoding.name)) {
							return encoding;
						}
					}
					return UNKNOWN;
				}
			}
			return IDENTITY;
		}
	}

	SSLSocketFactory getSSLSocketFactory(boolean verifyCertificate) {
		synchronized (this) {
			if (sslSocketFactory == null) {
				sslSocketFactory = HttpsURLConnection.getDefaultSSLSocketFactory();
				sslSocketFactory = new SSLSocketFactoryWrapper(sslSocketFactory,
						socket -> new HandshakeSSLSocket(socket, handshakeSessions.get()));
			}
			return sslSocketFactory;
		}
	}

	HostnameVerifier getHostnameVerifier(boolean verifyCertificate) {
		return HttpsURLConnection.getDefaultHostnameVerifier();
	}

	HttpResponse execute(HttpSession session, HttpRequest request) throws HttpException {
		handshakeSessions.set(new HandshakeSSLSocket.Session(request.connectTimeout, session.diagnostics));
		try {
			while (true) {
				try {
					return executeInternal(session, request);
				} catch (RetryException e) {
					if (session.diagnostics != null) session.diagnostics.event("http_retry");
					// Continue
				}
			}
		} catch (HttpException e) {
			if (session.diagnostics != null) {
				session.diagnostics.failure("http_failed status=" + e.getResponseCode()
						+ " type=" + e.getErrorItemAndHandle().type, e);
				session.diagnostics.finishActivity("failed");
			}
			throw e;
		} finally {
			handshakeSessions.remove();
		}
	}

	private static void encodeUriBufferPart(StringBuilder uriStringBuilder,
			char[] chars, int i, int start, boolean ascii) {
		if (!ascii) {
			for (byte b : new String(chars, start, i - start).getBytes(StandardCharsets.UTF_8)) {
				String s = Integer.toString(b & 0xff, 16).toUpperCase(Locale.US);
				uriStringBuilder.append('%');
				uriStringBuilder.append(s);
			}
		} else {
			uriStringBuilder.append(chars, start, i - start);
		}
	}

	private static void encodeUriAppend(StringBuilder uriStringBuilder, String part) {
		char[] chars = part.toCharArray();
		boolean ascii = true;
		int start = 0;
		for (int i = 0; i < chars.length; i++) {
			char c = chars[i];
			boolean ita = c < 0x80;
			if (ita != ascii) {
				encodeUriBufferPart(uriStringBuilder, chars, i, start, ascii);
				start = i;
				ascii = ita;
			}
		}
		encodeUriBufferPart(uriStringBuilder, chars, chars.length, start, ascii);
	}

	public static URL encodeUri(Uri uri) throws MalformedURLException {
		StringBuilder uriStringBuilder = new StringBuilder();
		uriStringBuilder.append(StringUtils.emptyIfNull(uri.getScheme())).append("://");
		String host = IDN.toASCII(StringUtils.emptyIfNull(uri.getHost()));
		uriStringBuilder.append(host);
		int port = uri.getPort();
		if (port != -1) {
			uriStringBuilder.append(':').append(port);
		}
		String path = uri.getEncodedPath();
		if (!StringUtils.isEmpty(path)) {
			encodeUriAppend(uriStringBuilder, path);
		}
		String query = uri.getEncodedQuery();
		if (!StringUtils.isEmpty(query)) {
			uriStringBuilder.append('?');
			encodeUriAppend(uriStringBuilder, query);
		}
		return new URL(uriStringBuilder.toString());
	}

	private HttpResponse executeInternal(HttpSession session, HttpRequest request)
			throws HttpException, RetryException {
		session.checkThread();
		session.checkExecuting();
		session.disconnectAndClear();
		session.executing = true;
		ProxyData authData = getProxyData(session.holder.chan);
		ProxyData previousAuthData = setProxyAuthentication(authData != null && session.proxy != null &&
				session.proxy.equals(authData.getProxy()) ? authData : null);
		Uri requestedUri = session.getCurrentRequestedUri();
		boolean soyjakDiagnostics = "soyjak".equals(session.holder.chan.name);
		if (soyjakDiagnostics) {
			SoyjakDiagnostics.event("native_transport",
					"proxy=" + (session.proxy != null ? "yes" : "no") + " connectionHeader=skipped");
		}
		try {
			if (authData != null && authData.authInvalid) {
				throw new HttpException(ErrorItem.Type.DOWNLOAD, false, false);
			}
			if (!session.holder.chan.locator.isWebScheme(requestedUri)) {
				throw new HttpException(ErrorItem.Type.UNSUPPORTED_SCHEME, false, false);
			}
			URL url = encodeUri(requestedUri);
			HttpURLConnection connection = (HttpURLConnection) (session.proxy != null
					? url.openConnection(session.proxy) : url.openConnection());
			if (connection instanceof HttpsURLConnection) {
				HttpsURLConnection secureConnection = (HttpsURLConnection) connection;
				if (!soyjakDiagnostics) {
					secureConnection.setSSLSocketFactory(getSSLSocketFactory(session.verifyCertificate));
				}
				secureConnection.setHostnameVerifier(getHostnameVerifier(session.verifyCertificate));
			}
			try {
				session.setConnection(connection);
			} catch (InterruptedHttpException e) {
				connection.disconnect();
				throw e;
			}

			connection.setUseCaches(false);
			connection.setConnectTimeout(request.connectTimeout);
			connection.setReadTimeout(request.readTimeout);
			connection.setInstanceFollowRedirects(false);
			if (!soyjakDiagnostics) {
				connection.setRequestProperty("Connection", request.keepAlive ? "keep-alive" : "close");
			}
			String userAgent = null;
			boolean userAgentSet = false;
			boolean acceptEncodingSet = false;
			if (request.headers != null) {
				for (Pair<String, String> header : request.headers) {
					if ("Connection".equalsIgnoreCase(header.first)) {
						continue;
					}
					connection.setRequestProperty(header.first, header.second);
					if ("User-Agent".equalsIgnoreCase(header.first)) {
						userAgent = header.second;
						userAgentSet = true;
					}
					if ("Accept-Encoding".equalsIgnoreCase(header.first)) {
						acceptEncodingSet = true;
					}
				}
			}
			if (!userAgentSet) {
				userAgent = AdvancedPreferences.getUserAgent(session.holder.chan.name);
				connection.setRequestProperty("User-Agent", userAgent);
			}
			if (!acceptEncodingSet) {
				StringBuilder acceptEncoding = new StringBuilder();
				for (Encoding encoding : Encoding.values()) {
					if (encoding.use) {
						if (acceptEncoding.length() > 0) {
							acceptEncoding.append(", ");
						}
						acceptEncoding.append(encoding.name);
					}
				}
				connection.setRequestProperty("Accept-Encoding", acceptEncoding.toString());
			}
			if ("soyjak".equals(session.holder.chan.name)) {
				// The native stack sends a much barer request than the visible WebView.
				// Under Cloudflare this is enough to reject a valid clearance cookie.
				applySoyjakBrowserHeaders(connection, requestedUri);
			}
			FirewallResolver.Identifier resolverIdentifier = new FirewallResolver
					.Identifier(userAgent, !userAgentSet);
			CookieBuilder cookieBuilder = !session.mayCheckFirewallBlock
					? request.cookieBuilder : obtainModifiedCookieBuilder(request.cookieBuilder,
					session.holder.chan, requestedUri, resolverIdentifier);
			// Identify Slooop to the archive on new read requests. Requests belonging
			// to an existing session keep the user agent used when it was created.
			if (!userAgentSet && "arhivach".equals(session.holder.chan.name) &&
					"https".equalsIgnoreCase(requestedUri.getScheme()) &&
					"arhivach.vc".equalsIgnoreCase(requestedUri.getHost()) &&
					(request.requestMethod == HttpRequest.RequestMethod.GET ||
					request.requestMethod == HttpRequest.RequestMethod.HEAD) &&
					(cookieBuilder == null || cookieBuilder.isEmpty()) &&
					StringUtils.isEmpty(connection.getRequestProperty("Cookie"))) {
				String product = "Slooop/" + BuildConfig.VERSION_NAME;
				if (!userAgent.equals(product) && !userAgent.endsWith(" " + product)) {
					connection.setRequestProperty("User-Agent", userAgent + " " + product);
				}
				if (session.diagnostics != null) session.diagnostics.event("archive_user_agent=" + product);
			}
			if (cookieBuilder != null) {
				String cookieHeader = cookieBuilder.build();
				connection.setRequestProperty("Cookie", cookieHeader);
				if (soyjakDiagnostics) {
					SoyjakDiagnostics.event("native_request", "route=" + SoyjakDiagnostics.route(requestedUri)
							+ " method=" + request.requestMethod.name()
							+ " cookie=" + (cookieHeader.isEmpty() ? "none" : "present")
							+ " cookieLen=" + cookieHeader.length()
							+ " uaFp=" + SoyjakDiagnostics.fingerprint(userAgent)
							+ " mayResolve=" + session.holder.mayResolveFirewallBlock);
				}
			} else if (soyjakDiagnostics) {
				SoyjakDiagnostics.event("native_request", "route=" + SoyjakDiagnostics.route(requestedUri)
						+ " method=" + request.requestMethod.name()
						+ " cookie=none uaFp=" + SoyjakDiagnostics.fingerprint(userAgent));
			}
			HttpValidator validator = request.validator;
			if (validator != null) {
				validator.write(connection);
			}
			if (session.diagnostics != null && session.diagnostics.recordsActivity()) {
				try {
					session.diagnostics.activityEvent("request_validators if_none_match="
							+ (connection.getRequestProperty("If-None-Match") != null)
							+ " if_modified_since=" + (connection.getRequestProperty("If-Modified-Since") != null), false);
				} catch (IllegalStateException ignored) {}
			}
			if (request.rangeStart >= 0 || request.rangeEnd >= 0) {
				connection.setRequestProperty("Range", "bytes=" +
						(request.rangeStart >= 0 ? request.rangeStart : "") + "-" +
						(request.rangeEnd >= 0 ? request.rangeEnd : ""));
			}

			boolean forceGet = session.forceGet;
			HttpRequest.RequestMethod requestMethod = request.requestMethod;
			if (forceGet && requestMethod != HttpRequest.RequestMethod.GET &&
					requestMethod != HttpRequest.RequestMethod.HEAD) {
				requestMethod = HttpRequest.RequestMethod.GET;
			}
			RequestEntity entity = forceGet ? null : request.requestEntity;
			connection.setRequestMethod(requestMethod.name());
			NetworkDiagnostics trace = session.diagnostics;
			if (trace != null && trace.recordsActivity()) {
				String acceptEncoding = connection.getRequestProperty("Accept-Encoding");
				trace.activityEvent("transport_config transport=urlconnection host=" + requestedUri.getHost()
						+ " connect_timeout_ms=" + request.connectTimeout + " read_timeout_ms=" + request.readTimeout
						+ " accept_encoding=" + (acceptEncoding != null ? acceptEncoding.replaceAll("\\s", "") : "default")
						+ " proxy=" + (session.proxy != null), false);
			}
			if (trace != null) trace.event("request_attempt method=" + requestMethod.name()
					+ " body=" + (entity != null));
			if (entity != null) {
				if (trace != null) trace.event("body_prepare_start");
				connection.setDoOutput(true);
				connection.setRequestProperty("Content-Type", entity.getContentType());
				long contentLength = entity.getContentLength();
				if (contentLength > 0) {
					connection.setFixedLengthStreamingMode(contentLength);
				}
				if (trace != null) trace.event("body_stream_open_start");
				OutputStream connectionOutput = connection.getOutputStream();
				if (trace != null) trace.event("body_stream_opened");
				// From this point a failed mutating request has an ambiguous result: opening the stream may already
				// have sent request headers, and a following write may be only partially acknowledged by the peer.
				session.holder.markRequestBodyStarted();
				try (ClientOutputStream output = new ClientOutputStream(new BufferedOutputStream(connectionOutput, 1024),
						session, forceGet ? null : request.outputListener, contentLength)) {
					entity.write(output);
					output.flush();
				}
				if (trace != null) trace.event("body_write_finished");
			}

			int responseCode;
			if (trace != null) trace.event("response_headers_wait_start");
			try {
				responseCode = connection.getResponseCode();
			} catch (NullPointerException e) {
				String message = e.getMessage();
				if (message != null && message.contains("java.net.InetAddress.getHostAddress")) {
					// okhttp 2.6 bug in com.square.okhttp.Connection.toString
					throw new HttpException(ErrorItem.Type.CONNECTION_RESET, false, true, e);
				} else {
					throw e;
				}
			}
			session.closeInput = true;
			boolean challenge = "challenge".equalsIgnoreCase(connection.getHeaderField("CF-Mitigated"));
			if (session.diagnostics != null && session.diagnostics.recordsActivity())
				session.diagnostics.activityResponse(responseCode, connection.getHeaderField("ETag") != null,
						connection.getHeaderField("Last-Modified") != null);
			if (session.holder.isWatcherRead()) session.holder.recordWatcherResponse(responseCode,
					connection.getHeaderField("CF-Mitigated"), connection.getHeaderField("Retry-After"));
			boolean soyjakChallenge = challenge && "soyjak".equals(session.holder.chan.name);
			String contentType = connection.getHeaderField("Content-Type");
			if (session.diagnostics != null) {
				session.diagnostics.event("http_response status=" + responseCode + " encoding=" + Encoding.get(connection)
						+ " cfChallenge=" + challenge
						+ " contentType=" + NetworkDiagnostics.contentType(contentType));
				if (session.diagnostics.recordsActivity()) {
					session.diagnostics.activityEvent("response_body_headers encoded_content_length="
							+ connection.getContentLengthLong() + " chunked="
							+ "chunked".equalsIgnoreCase(connection.getHeaderField("Transfer-Encoding")), false);
				}
			}
			if (soyjakDiagnostics) {
				SoyjakDiagnostics.event("native_response", "route=" + SoyjakDiagnostics.route(requestedUri)
						+ " status=" + responseCode
						+ " cfMitigated=" + challenge
						+ " type=" + NetworkDiagnostics.contentType(contentType)
						+ " encoding=" + Encoding.get(connection));
			}
			if (challenge && session.holder.isAdaptiveAutomaticRead()) {
				session.disconnectAndClear();
				throw new HttpException(ErrorItem.Type.FIREWALL_BLOCK, true, false);
			}
			if (soyjakChallenge && (!SoyjakHeadlessChallenge.ENABLED || SoyjakHeadlessChallenge.isSuppressed())) {
				if (soyjakDiagnostics) {
					SoyjakDiagnostics.event("challenge_branch", "reason=immediate headless="
							+ SoyjakHeadlessChallenge.ENABLED
							+ " suppressed=" + SoyjakHeadlessChallenge.isSuppressed());
				}
				session.disconnectAndClear();
				throw new HttpException(ErrorItem.Type.BROWSER_CHALLENGE, true, false);
			}
			HttpValidator resultValidator = HttpValidator.obtain(connection);
			String charsetName = extractCharsetName(contentType);
			session.holder.checkInterrupted();
			HttpResponse response = new HttpResponse(session, resultValidator, charsetName);
			session.response = response;

			HttpRequest.RedirectHandler redirectHandler = request.redirectHandler;
			switch (responseCode) {
				case HttpURLConnection.HTTP_MOVED_PERM:
				case HttpURLConnection.HTTP_MOVED_TEMP:
				case HttpURLConnection.HTTP_SEE_OTHER:
				case HTTP_TEMPORARY_REDIRECT: {
					boolean oldHttps = connection instanceof HttpsURLConnection;
					Uri redirectedUri = obtainRedirectedUri(requestedUri, connection.getHeaderField("Location"));
					if (redirectedUri == null) {
						throw new HttpException(ErrorItem.Type.DOWNLOAD, false, false);
					}
					session.redirectedUri = redirectedUri;
					HttpRequest.RedirectHandler.Action action;
					try {
						try {
							action = redirectHandler.onRedirect(response);
						} catch (AbstractMethodError | NoSuchMethodError e) {
							action = redirectHandler.onRedirectReached(responseCode,
									requestedUri, redirectedUri, session.holder);
						}
					} catch (HttpException e) {
						session.disconnectAndClear();
						throw e;
					}
					redirectedUri = session.redirectedUri;
					if (action == HttpRequest.RedirectHandler.Action.GET ||
							action == HttpRequest.RedirectHandler.Action.RETRANSMIT) {
						session.disconnectAndClear();
						if (redirectedUri == null) {
							throw new HttpException(ErrorItem.Type.DOWNLOAD, false, false);
						}
						boolean newHttps = "https".equals(redirectedUri.getScheme());
						if (session.verifyCertificate && oldHttps && !newHttps) {
							// Redirect from https to http is unsafe
							throw new HttpException(ErrorItem.Type.UNSAFE_REDIRECT, true, false);
						}
						if (action == HttpRequest.RedirectHandler.Action.GET) {
							session.forceGet = true;
						}
						session.redirectedUri = null;
						session.setNextRequestedUri(redirectedUri);
						if (session.nextAttempt()) {
							throw new RetryException();
						} else {
							session.disconnectAndClear();
							throw new HttpException(responseCode, session.getResponseMessage());
						}
					}
				}
			}

			if (validator != null && responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) {
				String responseMessage = connection.getResponseMessage();
				session.disconnectAndClear();
				throw new HttpException(responseCode, responseMessage);
			}

			if (session.holder.chan.name != null && session.mayCheckFirewallBlock &&
					requestMethod != HttpRequest.RequestMethod.HEAD) {
				FirewallResolver.CheckResult result;
				boolean mayResolve = session.holder.mayResolveFirewallBlock;
				try {
					result = FirewallResolver.Implementation.getInstance().checkResponse(session.holder.chan,
							requestedUri, session.holder, response, resolverIdentifier, mayResolve);
				} catch (InterruptedException e) {
					throw new InterruptedHttpException();
				}
				if (result != null) {
					if (session.holder.isAdaptiveAutomaticRead()) {
						session.holder.markWatcherChallenge();
						session.disconnectAndClear();
						throw new HttpException(ErrorItem.Type.FIREWALL_BLOCK, true, false);
					}
					if (result.resolved && session.nextAttempt()) {
						if (result.retransmitOnSuccess) {
							session.forceGet = false;
						}
						Uri redirectedUri = session.redirectedUri;
						if (redirectedUri != null) {
							session.redirectedUri = null;
							session.setNextRequestedUri(redirectedUri);
						}
						session.holder.mayResolveFirewallBlock = false;
						if (soyjakChallenge) SoyjakHeadlessChallenge.reset();
						if (soyjakDiagnostics) {
							SoyjakDiagnostics.event("firewall_retry", "route=" + SoyjakDiagnostics.route(requestedUri));
						}
						throw new RetryException();
					} else {
						session.holder.markWatcherChallenge();
						session.disconnectAndClear();
						if (soyjakChallenge) {
							// Suppress only a resolution that was really attempted, so a background
							// check that is not allowed to resolve does not block the foreground.
							if (mayResolve) SoyjakHeadlessChallenge.suppress();
							if (soyjakDiagnostics) {
								SoyjakDiagnostics.event("challenge_branch", "reason=resolver_failed mayResolve="
										+ mayResolve + " resolved=" + result.resolved);
							}
							throw new HttpException(ErrorItem.Type.BROWSER_CHALLENGE, true, false);
						}
						throw new HttpException(ErrorItem.Type.FIREWALL_BLOCK, true, false);
					}
				}
			}

			if (soyjakChallenge) {
				if (soyjakDiagnostics) {
					SoyjakDiagnostics.event("challenge_branch", "reason=resolver_absent");
				}
				session.disconnectAndClear();
				throw new HttpException(ErrorItem.Type.BROWSER_CHALLENGE, true, false);
			}

			if (request.successOnly) {
				session.checkResponseCode();
			}
			session.holder.checkInterrupted();
			return response;
		} catch (InterruptedHttpException e) {
			session.disconnectAndClear();
			throw e.toHttp();
		} catch (IOException e) {
			// Do not retransmit a request here. Read operations are retried as a whole by ChanPerformer.Safe,
			// including body download and parsing; mutating operations must remain single-shot.
			if (session.diagnostics != null) session.diagnostics.activityFailure("connection_io_failed", e);
			session.disconnectAndClear();
			throw transformConnectionIOException(e, session.proxy, requestedUri.getHost());
		} finally {
			setProxyAuthentication(previousAuthData);
			session.executing = false;
		}
	}

	static HttpException transformConnectionIOException(IOException exception, Proxy proxy, String directHost) {
		if (exception instanceof ConnectException || exception instanceof NoRouteToHostException
				|| exception instanceof SocketTimeoutException || exception instanceof UnknownHostException) {
			String host = proxy != null && proxy.address() instanceof InetSocketAddress address
					? address.getHostString() : directHost;
			if (LocalNetworkPermission.isLikelyLocalTarget(MainApplication.getInstance(), host)) {
				return new HttpException(ErrorItem.Type.LOCAL_NETWORK_PERMISSION, false, false, exception);
			}
		}
		return transformIOException(exception);
	}

	InputStream getInput(HttpURLConnection connection) throws IOException {
		try {
			return connection.getInputStream();
		} catch (FileNotFoundException e) {
			return connection.getErrorStream();
		}
	}

	InputStream open(HttpResponse response) throws HttpException {
		if (response.session == null) {
			throw new IllegalStateException();
		}
		response.session.checkThread();
		try {
			HttpURLConnection connection = response.session.connection;
			if (connection == null) {
				throw new InterruptedHttpException();
			}
			NetworkDiagnostics trace = response.session.diagnostics;
			long inputOpenedAt = trace != null && trace.recordsActivity() ? SystemClock.elapsedRealtime() : -1L;
			if (inputOpenedAt >= 0L) trace.activityEvent("response_input_open_start", false);
			InputStream input = getInput(connection);
			if (inputOpenedAt >= 0L) trace.activityEvent("response_input_open_end duration_ms="
					+ (SystemClock.elapsedRealtime() - inputOpenedAt), false);
			boolean success = false;
			ResponseBodyDiagnostics raw = null;
			try {
				if (input == null) {
					throw new HttpException(ErrorItem.Type.EMPTY_RESPONSE, false, false);
				}
				response.session.holder.checkInterrupted();
				if (response.session.diagnostics != null && response.session.diagnostics.recordsActivity()) {
					raw = new ResponseBodyDiagnostics(input, response.session.diagnostics, connection.getContentLengthLong());
					input = raw;
				}
				input = new BufferedInputStream(input, 8192);
				Encoding encoding = Encoding.get(connection);
				if (response.session.diagnostics != null) {
					response.session.diagnostics.event("body_open encoding=" + encoding);
				}
				long decoderStarted = raw != null ? SystemClock.elapsedRealtime() : -1L;
				switch (encoding) {
					case IDENTITY: {
						break;
					}
					case GZIP: {
						input = new GZIPInputStream(input);
						break;
					}
					case DEFLATE: {
						input = new DeflateInputStream(input);
						break;
					}
					case BROTLI: {
						input = new BrotliInputStream(input);
						break;
					}
					default: {
						throw new HttpException(ErrorItem.Type.DOWNLOAD, false, false);
					}
				}
				if (raw != null) {
					trace.activityEvent("body_decoder_ready encoding=" + encoding + " duration_ms="
							+ (SystemClock.elapsedRealtime() - decoderStarted) + " encoded_bytes=" + raw.bytes(), false);
				}
				success = true;
				// Fixed-length responses must not turn a premature EOF into apparently valid partial data.
				return new ClientInputStream(input, response.session, response.session.getLength(), raw);
			} finally {
				response.session.closeInput = false;
				if (!success) {
					IOUtils.close(input);
					if (raw != null) {
						response.session.diagnostics.activityBodyComplete(0L, raw.bytes(),
								"body_complete payload_rx_bytes=0 transport_rx_bytes=" + raw.bytes()
										+ " eof=false outcome=decoder_open_failed");
					}
				}
			}
		} catch (InterruptedHttpException e) {
			throw e.toHttp();
		} catch (IOException e) {
			if (response.session.diagnostics != null) {
				response.session.diagnostics.failure("body_open_failed", e);
			}
			throw transformIOException(e);
		}
	}

	private static void applySoyjakBrowserHeaders(HttpURLConnection connection, Uri uri) {
		String path = uri.getPath();
		path = path != null ? path.toLowerCase(Locale.ROOT) : "";
		boolean json = path.endsWith(".json");
		boolean image = path.contains("/thumb/") || path.contains("/src/")
				|| path.endsWith(".png") || path.endsWith(".jpg") || path.endsWith(".jpeg")
				|| path.endsWith(".gif") || path.endsWith(".webp") || path.endsWith(".avif");
		setRequestHeaderIfAbsent(connection, "Accept", json
				? "application/json, text/plain, */*"
				: image ? "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"
				: "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8");
		Locale locale = Locale.getDefault();
		String tag = locale.toLanguageTag();
		String language = locale.getLanguage();
		setRequestHeaderIfAbsent(connection, "Accept-Language", tag.isEmpty() || "und".equals(tag)
				? "en-US,en;q=0.9" : tag + "," + language + ";q=0.9");
		if (uri.getAuthority() != null) {
			setRequestHeaderIfAbsent(connection, "Referer", "https://" + uri.getAuthority() + "/");
		}
		setRequestHeaderIfAbsent(connection, "Sec-Fetch-Site", "same-origin");
		setRequestHeaderIfAbsent(connection, "Sec-Fetch-Mode",
				json ? "cors" : image ? "no-cors" : "navigate");
		setRequestHeaderIfAbsent(connection, "Sec-Fetch-Dest",
				json ? "empty" : image ? "image" : "document");
		if (!json && !image) {
			setRequestHeaderIfAbsent(connection, "Sec-Fetch-User", "?1");
			setRequestHeaderIfAbsent(connection, "Upgrade-Insecure-Requests", "1");
		}
	}

	private static void setRequestHeaderIfAbsent(HttpURLConnection connection, String name, String value) {
		if (connection.getRequestProperty(name) == null) {
			connection.setRequestProperty(name, value);
		}
	}

	CookieBuilder obtainModifiedCookieBuilder(CookieBuilder cookieBuilder, Chan chan, Uri uri,
			FirewallResolver.Identifier resolverIdentifier) {
		CookieBuilder appendCookieBuilder = FirewallResolver.Implementation
				.getInstance().collectCookies(chan, uri, resolverIdentifier, false);
		if (!appendCookieBuilder.isEmpty()) {
			cookieBuilder = new CookieBuilder(cookieBuilder);
			cookieBuilder.append(appendCookieBuilder);
		}
		return cookieBuilder;
	}

	Uri obtainRedirectedUri(Uri requestedUri, String locationHeader) {
		Uri redirectedUri;
		if (!StringUtils.isEmpty(locationHeader)) {
			redirectedUri = Uri.parse(locationHeader);
			if (redirectedUri.isRelative()) {
				Uri.Builder builder = redirectedUri.buildUpon().scheme(requestedUri.getScheme())
						.authority(requestedUri.getAuthority());
				String redirectedPath = StringUtils.emptyIfNull(redirectedUri.getPath());
				if (!redirectedPath.isEmpty() && !redirectedPath.startsWith("/")) {
					String path = StringUtils.emptyIfNull(requestedUri.getPath());
					if (!path.endsWith("/")) {
						int index = path.lastIndexOf('/');
						if (index >= 0) {
							path = path.substring(0, index + 1);
						} else {
							path = "/";
						}
					}
					path += redirectedPath;
					builder.path(path);
				}
				redirectedUri = builder.build();
			}
		} else {
			redirectedUri = requestedUri;
		}
		return redirectedUri;
	}

	static String extractCharsetName(String contentType) {
		if ("application/json".equals(contentType)) {
			// Assume UTF-8 https://tools.ietf.org/html/rfc4627#section-3
			return "UTF-8";
		}
		if (contentType != null) {
			int index = contentType.indexOf("charset=");
			if (index >= 0) {
				int end = contentType.indexOf(';', index);
				String charsetName = contentType.substring(index + 8, end >= 0 ? end : contentType.length());
				try {
					Charset.forName(charsetName);
					return charsetName;
				} catch (UnsupportedCharsetException e) {
					// Ignore
				}
			}
		}
		return null;
	}

	static String transformResponseMessage(String originalMessage) {
		String message = SHORT_RESPONSE_MESSAGES.get(originalMessage);
		return message != null ? message : originalMessage;
	}

	public static HttpException transformIOException(IOException exception) {
		ErrorItem.Type errorType;
		try {
			errorType = getErrorTypeForException(exception);
			exception.printStackTrace();
		} catch (InterruptedIOException e) {
			errorType = null;
		}
		if (errorType != null) {
			return new HttpException(errorType, false, true, exception);
		} else {
			return new HttpException(ErrorItem.Type.DOWNLOAD, false, true, exception);
		}
	}

	private static ErrorItem.Type getErrorTypeForException(IOException exception) throws InterruptedIOException {
		if (isConnectionReset(exception)) {
			return ErrorItem.Type.CONNECTION_RESET;
		}
		String message = exception.getMessage();
		if (message != null) {
			if (message.contains("thread interrupted") && exception instanceof InterruptedIOException) {
				throw (InterruptedIOException) exception;
			}
			if (message.contains("failed to connect to") && message.contains("ETIMEDOUT")) {
				return ErrorItem.Type.CONNECT_TIMEOUT;
			}
			if (message.contains("SSL handshake timed out")) {
				// SocketTimeoutException
				// Throws when connection was established but SSL handshake was timed out
				return ErrorItem.Type.CONNECT_TIMEOUT;
			}
			if (message.startsWith("Hostname ") && message.endsWith(" not verified")) {
				// IOException
				// Throws when hostname not matches certificate
				return ErrorItem.Type.INVALID_CERTIFICATE;
			}
			if (message.contains("Could not validate certificate") ||
					message.contains("Trust anchor for certification path not found")) {
				// SSLHandshakeException
				// Throws when certificate expired or not yet valid
				return ErrorItem.Type.INVALID_CERTIFICATE;
			}
		}
		if (exception instanceof SSLException) {
			return ErrorItem.Type.SSL;
		}
		if (exception instanceof SocketTimeoutException) {
			return ErrorItem.Type.READ_TIMEOUT;
		}
		if (exception instanceof HandshakeTimeoutException) {
			return ErrorItem.Type.CONNECT_TIMEOUT;
		}
		return null;
	}

	private static boolean isConnectionReset(IOException exception) {
		if (exception instanceof EOFException) {
			return true;
		}
		String message = exception.getMessage();
		return message != null && (message.contains("Connection reset by peer")
				|| message.contains("Connection closed by peer") || message.contains("unexpected end of stream")
				|| message.contains("Connection refused"));
	}

	private static void checkInterruptedAndClose(HttpSession session,
			Closeable closeable) throws InterruptedHttpException {
		try {
			session.holder.checkInterrupted();
		} catch (InterruptedHttpException e) {
			IOUtils.close(closeable);
			throw e;
		}
	}

	private static class DeflateInputStream extends InputStream {
		private final InputStream input;
		private InputStream workInput;

		public DeflateInputStream(InputStream input) {
			this.input = input;
		}

		public static InputStream createWorkInput(InputStream input) throws IOException {
			// Check zlib header and create a proper Inflater
			ByteArrayOutputStream[] output = {new ByteArrayOutputStream()};
			InputStream workInput = new InflaterInputStream(new InputStream() {
				@Override
				public int read() throws IOException {
					int result = input.read();
					if (result >= 0 && output[0] != null) {
						output[0].write(result);
					}
					return result;
				}

				@Override
				public int read(byte[] b, int off, int len) throws IOException {
					int result = input.read(b, off, len);
					if (result > 0 && output[0] != null) {
						output[0].write(b, off, result);
					}
					return result;
				}
			}, new Inflater(false));
			boolean success = false;
			int firstByte = -1;
			try {
				firstByte = workInput.read();
				success = true;
			} catch (ZipException e) {
				// Ignore exception
			}
			if (success) {
				output[0] = null;
				if (firstByte >= 0) {
					return new SequenceInputStream(new ByteArrayInputStream(new byte[] {(byte) firstByte}), workInput);
				} else {
					workInput.close();
					return new ByteArrayInputStream(new byte[0]);
				}
			} else {
				workInput.close();
				byte[] head = output[0].toByteArray();
				InputStream newInput = new SequenceInputStream(new ByteArrayInputStream(head), input);
				return new InflaterInputStream(newInput, new Inflater(true));
			}
		}

		private void ensureWorkInput() throws IOException {
			if (workInput == null) {
				workInput = createWorkInput(input);
			}
		}

		@Override
		public int read() throws IOException {
			ensureWorkInput();
			return workInput.read();
		}

		@Override
		public int read(byte[] b, int off, int len) throws IOException {
			ensureWorkInput();
			return workInput.read(b, off, len);
		}

		@Override
		public void close() throws IOException {
			input.close();
		}
	}

	private static class ClientInputStream extends InputStream {
		private final InputStream input;
		private final HttpSession session;
		private final long expectedLength;
		private final ResponseBodyDiagnostics raw;
		private long position;
		private boolean bodyReported;

		private void reportBody(boolean eof) {
			if (!bodyReported && session != null && session.diagnostics != null) {
				bodyReported = true;
				long transportBytes = raw != null ? raw.bytes() : -1L;
				session.diagnostics.activityBodyComplete(position, transportBytes, "body_complete payload_rx_bytes="
						+ position + " transport_rx_bytes=" + transportBytes + " eof=" + eof
						+ " expected_bytes=" + expectedLength);
			}
		}

		public ClientInputStream(InputStream input, HttpSession session, long expectedLength, ResponseBodyDiagnostics raw) {
			this.input = input;
			this.session = session;
			this.expectedLength = expectedLength;
			this.raw = raw;
		}

		private void logReadFailure(IOException error) {
			if (raw != null && session.diagnostics != null) {
				session.diagnostics.activityFailure("body_consumer_failed payload_rx_bytes=" + position
						+ " transport_rx_bytes=" + raw.bytes(), error);
			}
		}

		private int checkResult(int result) throws EOFException {
			if (result < 0) {
				if (expectedLength >= 0 && position < expectedLength) {
					reportBody(false);
					throw new EOFException("Unexpected end of response body: " + position + " of "
							+ expectedLength + " bytes received");
				}
				reportBody(true);
			} else {
				position += result;
			}
			return result;
		}

		@Override
		public int read() throws IOException {
			checkInterruptedAndClose(session, this);
			try {
				int result = input.read();
				return checkResult(result < 0 ? -1 : 1) < 0 ? -1 : result;
			} catch (IOException e) {
				logReadFailure(e);
				throw e;
			}
		}

		@Override
		public int read(@NonNull byte[] b) throws IOException {
			return read(b, 0, b.length);
		}

		@Override
		public int read(@NonNull byte[] b, int off, int len) throws IOException {
			checkInterruptedAndClose(session, this);
			try {
				return checkResult(input.read(b, off, len));
			} catch (IOException e) {
				logReadFailure(e);
				throw e;
			}
		}

		@Override
		public long skip(long n) throws IOException {
			checkInterruptedAndClose(session, this);
			try {
				long skipped = input.skip(n);
				position += skipped;
				return skipped;
			} catch (IOException e) {
				logReadFailure(e);
				throw e;
			}
		}

		@Override
		public int available() throws IOException {
			checkInterruptedAndClose(session, this);
			return input.available();
		}

		@Override
		public void close() throws IOException {
			try {
				input.close();
			} finally {
				reportBody(false);
				if (session != null) {
					boolean validThread = false;
					try {
						session.checkThread();
						validThread = true;
					} catch (Exception e) {
						// Ignore
					}
					if (validThread && session.response != null) {
						session.response.cleanupAndDisconnectIfEquals(this);
					}
				}
			}
		}

		@Override
		public void mark(int readlimit) {
			input.mark(readlimit);
		}

		@Override
		public boolean markSupported() {
			return input.markSupported();
		}

		@Override
		public void reset() throws IOException {
			input.reset();
		}
	}

	private static class ClientOutputStream extends OutputStream {
		private final OutputStream output;
		private final HttpSession session;

		private final HttpRequest.OutputListener listener;
		private final long contentLength;

		private final AtomicLong progress = new AtomicLong();
		private long activityWritten;
		private boolean outputReported;

		public ClientOutputStream(OutputStream output, HttpSession session,
				HttpRequest.OutputListener listener, long contentLength) {
			this.output = output;
			this.session = session;
			this.listener = contentLength > 0 ? listener : null;
			this.contentLength = contentLength;
			if (this.listener != null) {
				this.listener.onOutputProgressChange(0, contentLength);
			}
		}

		@Override
		public void write(int oneByte) throws IOException {
			checkInterruptedAndClose(session, this);
			output.write(oneByte);
			updateProgress(1);
		}

		@Override
		public void write(@NonNull byte[] buffer) throws IOException {
			checkInterruptedAndClose(session, this);
			output.write(buffer);
			updateProgress(buffer.length);
		}

		@Override
		public void write(@NonNull byte[] buffer, int offset, int length) throws IOException {
			checkInterruptedAndClose(session, this);
			output.write(buffer, offset, length);
			updateProgress(length);
		}

		private void updateProgress(long value) {
			activityWritten += value;
			if (listener != null && value > 0) {
				long progress = this.progress.addAndGet(value);
				listener.onOutputProgressChange(progress, contentLength);
			}
		}

		@Override
		public void close() throws IOException {
			try {
				output.close();
			} finally {
				if (!outputReported && session != null && session.diagnostics != null) {
					outputReported = true;
					session.diagnostics.activityEvent("body_sent payload_tx_bytes=" + activityWritten, true);
				}
			}
		}

		@Override
		public void flush() throws IOException {
			checkInterruptedAndClose(session, this);
			output.flush();
		}
	}

	private final HashMap<String, HttpURLConnection> singleConnections = new HashMap<>();
	private final HashMap<HttpURLConnection, String> singleConnectionIdentifiers = new HashMap<>();

	private final HashMap<String, AtomicBoolean> delayLocks = new HashMap<>();

	// Called from HttpSession
	void onConnect(Chan chan, HttpURLConnection connection, int delay) throws InterruptedHttpException {
		if (AdvancedPreferences.isSingleConnection(chan.name)) {
			synchronized (singleConnections) {
				while (singleConnections.containsKey(chan.name)) {
					try {
						singleConnections.wait();
					} catch (InterruptedException e) {
						Thread.currentThread().interrupt();
						throw new InterruptedHttpException();
					}
				}
				singleConnections.put(chan.name, connection);
				singleConnectionIdentifiers.put(connection, chan.name);
			}
		}
		if (delay > 0) {
			URL url = connection.getURL();
			String key = url.getAuthority();
			AtomicBoolean delayLock;
			synchronized (delayLocks) {
				delayLock = delayLocks.get(key);
				if (delayLock == null) {
					delayLock = new AtomicBoolean(false);
					delayLocks.put(key, delayLock);
				}
			}
			synchronized (delayLock) {
				try {
					while (delayLock.get()) {
						delayLock.wait();
					}
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
					return;
				}
				delayLock.set(true);
				try {
					Thread.sleep(delay);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				} finally {
					delayLock.set(false);
					delayLock.notifyAll();
				}
			}
		}
	}

	// Called from HttpSession
	void onDisconnect(HttpURLConnection connection) {
		synchronized (singleConnections) {
			String chanName = singleConnectionIdentifiers.remove(connection);
			if (chanName != null) {
				if (connection == singleConnections.get(chanName)) {
					singleConnections.remove(chanName);
					singleConnections.notifyAll();
				}
			}
		}
	}

	private static class SSLSocketFactoryWrapper extends SSLSocketFactory {
		public interface Wrapper {
			SSLSocket wrap(SSLSocket socket);
		}

		private final SSLSocketFactory factory;
		private final Wrapper wrapper;

		public SSLSocketFactoryWrapper(SSLSocketFactory factory, Wrapper wrapper) {
			this.factory = factory;
			this.wrapper = wrapper;
		}

		private Socket wrap(Socket socket) {
			if (socket instanceof SSLSocket) {
				socket = wrapper.wrap((SSLSocket) socket);
			}
			return socket;
		}

		@Override
		public String[] getDefaultCipherSuites() {
			return factory.getDefaultCipherSuites();
		}

		@Override
		public String[] getSupportedCipherSuites() {
			return factory.getSupportedCipherSuites();
		}

		@Override
		public Socket createSocket(Socket s, String host, int port, boolean autoClose) throws IOException {
			return wrap(factory.createSocket(s, host, port, autoClose));
		}

		@Override
		public Socket createSocket(String host, int port) throws IOException {
			return wrap(factory.createSocket(host, port));
		}

		@Override
		public Socket createSocket(InetAddress address, int port) throws IOException {
			return wrap(factory.createSocket(address, port));
		}

		@Override
		public Socket createSocket(String host, int port, InetAddress localAddress, int localPort) throws IOException {
			return wrap(factory.createSocket(host, port, localAddress, localPort));
		}

		@Override
		public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort)
				throws IOException {
			return wrap(factory.createSocket(address, port, localAddress, localPort));
		}
	}

	private static class HandshakeSSLSocket extends SSLSocketWrapper {
		public static class Session {
			public final int timeout;
			public final NetworkDiagnostics diagnostics;
			public long totalTime;

			public Session(int timeout, NetworkDiagnostics diagnostics) {
				this.timeout = timeout;
				this.diagnostics = diagnostics;
			}

			public boolean exceeded() {
				return totalTime >= 0.8f * timeout;
			}
		}

		private final Session session;

		public HandshakeSSLSocket(SSLSocket socket, Session session) {
			super(socket);
			this.session = session;
		}

		@Override
		public void startHandshake() throws IOException {
			if (session != null && session.exceeded()) {
				throw new HandshakeTimeoutException();
			}
			long start = SystemClock.elapsedRealtime();
			NetworkDiagnostics trace = session != null ? session.diagnostics : null;
			if (trace != null) trace.event("tls_handshake_start");
			try {
				super.startHandshake();
				if (trace != null) trace.event("tls_handshake_finished");
			} catch (IOException e) {
				long end = SystemClock.elapsedRealtime();
				if (trace != null) trace.event("tls_handshake_failed");
				if (session != null) {
					session.totalTime += end - start;
					if (session.exceeded()) {
						throw new HandshakeTimeoutException();
					}
				}
				throw e;
			}
		}
	}
}

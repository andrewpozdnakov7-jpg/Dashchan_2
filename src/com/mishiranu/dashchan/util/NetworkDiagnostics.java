package com.mishiranu.dashchan.util;

import android.net.Uri;
import android.os.SystemClock;
import chan.content.Chan;
import chan.content.ChanManager;
import com.mishiranu.dashchan.content.NetworkObserver;
import com.mishiranu.dashchan.ui.posting.PostingFormDiagnostics;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/** Opt-in network events, with detailed transport metadata in the separate activity capture. */
public final class NetworkDiagnostics {
	public enum Origin {
		UNSPECIFIED, THREAD_SCREEN, WATCH_FAVORITE, WATCH_OWN_POST, WATCH_BOTH, SEND_POST, AFTER_POST
	}

	private static final AtomicLong NEXT_REQUEST = new AtomicLong();
	private static final AtomicLong NEXT_POST = new AtomicLong();
	private final long capture, activityCapture;
	private final NetworkActivityCheck check;
	private final String operation;
	private final java.util.concurrent.atomic.AtomicBoolean activityFinished = new java.util.concurrent.atomic.AtomicBoolean();
	private final java.util.concurrent.atomic.AtomicBoolean failureContextRecorded = new java.util.concurrent.atomic.AtomicBoolean();
	private final long requestId = NEXT_REQUEST.incrementAndGet();
	private final long started = SystemClock.elapsedRealtime();

	private NetworkDiagnostics(long capture, long activityCapture, NetworkActivityCheck check, String operation) {
		this.capture = capture;
		this.activityCapture = activityCapture;
		this.check = check != null && check.matches(activityCapture) ? check : null;
		this.operation = operation;
		if (this.check != null) this.check.request();
	}

	public static NetworkDiagnostics start(Chan chan, Uri uri, Origin origin, PostTrace post) {
		return start(chan, uri, origin, post, "unspecified", false);
	}

	public static NetworkDiagnostics start(Chan chan, Uri uri, Origin origin, PostTrace post,
			String component, boolean activityOnly) {
		return start(chan, uri, origin, post, component, activityOnly, null, "unspecified");
	}

	public static NetworkDiagnostics start(Chan chan, Uri uri, Origin origin, PostTrace post,
			String component, boolean activityOnly, NetworkActivityCheck check, String operation) {
		long capture = !activityOnly && PostingFormDiagnostics.isRecording() ? PostingFormDiagnostics.captureId() : 0L;
		long activity = NetworkActivityDiagnostics.captureId();
		if (capture == 0L && activity == 0L) return null;
		String source = chan.name == null ? "app"
				: ChanManager.getInstance().isBuiltInChan(chan.name) ? chan.name : "extension";
		return start(source, route(uri, source), origin, post, component, capture, activity, check, operation, uri.getHost());
	}

	/** The source label is a fixed name for an app component, never an address. */
	public static NetworkDiagnostics startApp(String component) {
		long capture = PostingFormDiagnostics.isRecording() ? PostingFormDiagnostics.captureId() : 0L;
		long activity = NetworkActivityDiagnostics.captureId();
		return capture != 0L || activity != 0L
				? start(component, "app", Origin.UNSPECIFIED, null, component, capture, activity, null, "unspecified", null) : null;
	}

	private static NetworkDiagnostics start(String source, String route, Origin origin, PostTrace post,
			String component, long capture, long activity, NetworkActivityCheck check, String operation, String host) {
		NetworkDiagnostics trace = new NetworkDiagnostics(capture, activity, check, operation);
		NetworkObserver.Snapshot network = NetworkObserver.getInstance().getSnapshot();
		String details = "request_start source=" + source + " route=" + route + " origin=" + origin;
		String state = " available=" + network.available + " wifi=" + network.wifi + " cellular=" + network.cellular
				+ " vpn=" + network.vpn + " validated=" + network.validated;
		if (capture != 0L) trace.normalEvent(details
				+ (post != null && post.capture == capture ? " postOperation=" + post.id : "") + state);
		trace.activityEvent(details + " component=" + component
				+ (post != null && post.activityCapture == activity ? " postOperation=" + post.id : "") + state
				+ " destination_host=" + (host != null ? host.replaceAll("\\s", "_") : "unknown")
				+ " network_generation=" + NetworkObserver.getInstance().getNetworkGeneration(), true);
		return trace;
	}

	private static String route(Uri uri, String source) {
		if ("ws".equals(uri.getScheme()) || "wss".equals(uri.getScheme())) return "websocket";
		List<String> path = uri.getPathSegments();
		if (path.isEmpty()) return "root";
		String endpoint = path.get(path.size() - 1);
		if ("fourchan".equals(source)) {
			if ("captcha".equals(endpoint)) return "captcha";
			if ("post".equals(endpoint)) return "send_reply";
		}
		if ("catalog.json".equals(endpoint) || "catalog.html".equals(endpoint)) return "catalog";
		if ("post.php".equals(endpoint) && uri.getQueryParameter("id") != null) return "thread";
		if ("new_post.php".equals(endpoint)) return "send_reply";
		if ("new_thread.php".equals(endpoint)) return "send_thread";
		if (path.size() >= 2) {
			switch (path.get(path.size() - 2)) {
				case "thread": case "res": return "thread";
				case "rate_post": return "vote";
				case "thumb": return "thumbnail";
				case "src": return "attachment";
			}
		}
		return endpoint.endsWith(".json") ? "json" : "other";
	}

	public static Origin watcherOrigin(boolean favorite, boolean ownPost) {
		if (favorite) return ownPost ? Origin.WATCH_BOTH : Origin.WATCH_FAVORITE;
		return ownPost ? Origin.WATCH_OWN_POST : Origin.UNSPECIFIED;
	}

	public static PostTrace startPost(boolean newThread) {
		long capture = PostingFormDiagnostics.isRecording() ? PostingFormDiagnostics.captureId() : 0L;
		long activity = NetworkActivityDiagnostics.captureId();
		if (capture == 0L && activity == 0L) return null;
		PostTrace trace = new PostTrace(capture, activity);
		trace.event(newThread ? "queued_new_thread" : "queued_reply");
		return trace;
	}

	public static final class PostTrace {
		private final long capture, activityCapture;
		private final long id = NEXT_POST.incrementAndGet();
		private final long started = SystemClock.elapsedRealtime();

		private PostTrace(long capture, long activityCapture) {
			this.capture = capture;
			this.activityCapture = activityCapture;
		}

		/** Record fixed stage names only. */
		public void event(String stage) {
			String details = "postOperation=" + id + " elapsedMs=" + (SystemClock.elapsedRealtime() - started) + " event=" + stage;
			if (capture != 0L) PostingFormDiagnostics.recordNetwork(capture, details);
			NetworkActivityDiagnostics.event(activityCapture, details, true);
		}
	}

	public static String contentType(String value) {
		if (value == null) return "unknown";
		int separator = value.indexOf(';');
		String type = (separator >= 0 ? value.substring(0, separator) : value).trim().toLowerCase(Locale.ROOT);
		if ("text/html".equals(type)) return "html";
		if ("application/json".equals(type) || type.endsWith("+json")) return "json";
		if (type.startsWith("image/")) return "image";
		if (type.startsWith("video/")) return "video";
		if (type.startsWith("audio/")) return "audio";
		if ("text/plain".equals(type)) return "plain";
		return "other";
	}

	/** Call with fixed event names and primitive or enum fields only. */
	public void event(String details) {
		normalEvent(details);
		if (details.startsWith("captcha_bridge ") || details.startsWith("reply_bridge ")) return;
		activityEvent(details, details.startsWith("http_response") || details.startsWith("body_read")
				|| details.startsWith("body_verified") || details.contains("failed") || details.startsWith("http_retry"));
	}

	private String format(String details) {
		return "request=" + requestId + " elapsedMs=" + (SystemClock.elapsedRealtime() - started) + " event=" + details;
	}

	private void normalEvent(String details) {
		if (capture != 0L) PostingFormDiagnostics.recordNetwork(capture, format(details));
	}

	public boolean recordsActivity() {
		return activityCapture != 0L && activityCapture == NetworkActivityDiagnostics.captureId();
	}

	public void activityEvent(String details, boolean snapshot) {
		if (activityCapture == 0L) return;
		if (check != null && details.startsWith("request_attempt")) check.attempt();
		String prefix = check != null ? check.fields() + " operation=" + operation + " " : "";
		NetworkActivityDiagnostics.event(activityCapture, prefix + format(details), snapshot);
	}

	public void activityResponse(int status, boolean etag, boolean modified) {
		if (check != null) check.response(status);
		activityEvent("response_validators status=" + status + " etag=" + etag + " last_modified=" + modified, false);
	}

	public void activityBodyComplete(long payloadBytes, long transportBytes, String details) {
		if (check != null) check.body(payloadBytes, transportBytes);
		activityEvent(details, true);
	}

	public void finishActivity(String outcome) {
		if (activityCapture != 0L && activityFinished.compareAndSet(false, true)) {
			activityEvent("request_end outcome=" + outcome, true);
		}
	}

	public void failure(String stage, Throwable error) {
		normalEvent(errorDetails(stage, error));
		activityFailure(stage, error);
	}

	private static String errorDetails(String stage, Throwable error) {
		StringBuilder details = new StringBuilder(stage);
		for (int depth = 0; depth < 5 && error != null; depth++, error = error.getCause()) {
			details.append(depth == 0 ? " error=" : "/").append(error.getClass().getSimpleName());
		}
		return details.toString();
	}

	public void activityFailure(String stage, Throwable error) {
		if (!recordsActivity()) return;
		String details = errorDetails(stage, error);
		boolean networkFailure = false;
		int depth = 0;
		for (Throwable cause = error; cause != null && depth++ < 8; cause = cause.getCause()) {
			if (cause instanceof java.net.UnknownHostException) {
				details += " dns_failure=true";
				networkFailure = true;
			} else if (cause instanceof java.net.SocketTimeoutException) {
				details += " socket_timeout=true";
				networkFailure = true;
			} else if (cause instanceof java.net.SocketException || cause instanceof javax.net.ssl.SSLException
					|| cause instanceof java.io.EOFException) {
				networkFailure = true;
			} else if (stage.startsWith("body_") || stage.startsWith("transport_body_")) {
				String message = cause.getMessage();
				if (message != null && message.matches("Error code: -[0-9]+")) {
					details += " brotli_error_code=" + message.substring("Error code: ".length());
				}
			}
			if (cause instanceof java.net.UnknownHostException || cause instanceof java.net.SocketTimeoutException
					|| "libcore.io.GaiException".equals(cause.getClass().getName())) {
				String message = cause.getMessage();
				if (message != null) {
					details += " cause_" + depth + "_message="
							+ message.substring(0, Math.min(message.length(), 240)).replaceAll("[\\s\\p{Cntrl}]+", "_");
				}
			}
			if (cause.getCause() == cause) break;
		}
		activityEvent(details, true);
		if (networkFailure && failureContextRecorded.compareAndSet(false, true)) {
			activityEvent("network_failure_context stage=" + stage.split(" ", 2)[0]
					+ NetworkObserver.getInstance().describeDiagnosticState(), true);
		}
	}
}

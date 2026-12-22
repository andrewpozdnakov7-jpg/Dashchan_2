package chan.http;

import android.os.SystemClock;
import com.mishiranu.dashchan.util.NetworkActivityDiagnostics;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.List;
import java.util.StringJoiner;
import okhttp3.Call;
import okhttp3.Connection;
import okhttp3.EventListener;
import okhttp3.Handshake;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;

/** Observes the existing transport without making or modifying requests. */
final class NetworkActivityHttpEvents extends EventListener {
	private final NetworkDiagnostics trace;
	private int exchanges;
	private long dnsStarted = -1L, connectStarted, bodyStarted;
	private String dnsHost;

	private NetworkActivityHttpEvents(NetworkDiagnostics trace) { this.trace = trace; }

	static void tag(Request.Builder builder, HttpRequest request) {
		if (!NetworkActivityDiagnostics.isRecording()) return;
		HttpHolder holder = request.getHolder();
		NetworkDiagnostics trace = NetworkDiagnostics.start(holder.chan, request.uri,
				holder.requestOrigin, holder.postTrace, holder.activityComponent, true, holder.activityCheck, holder.activityOperation);
		if (trace != null) builder.tag(NetworkDiagnostics.class, trace);
	}

	static EventListener create(Call call) {
		NetworkDiagnostics trace = call.request().tag(NetworkDiagnostics.class);
		return trace != null ? new NetworkActivityHttpEvents(trace) : EventListener.NONE;
	}

	private void event(String details) { trace.activityEvent(details, false); }
	private void boundary(String details) { trace.activityEvent(details, true); }

	@Override public void callStart(Call call) {
		boundary("call_start transport=okhttp method=" + call.request().method());
	}
	@Override public void dnsStart(Call call, String domainName) {
		dnsStarted = SystemClock.elapsedRealtime();
		dnsHost = domainName;
		event("dns_start host=" + domainName);
	}
	@Override public void dnsEnd(Call call, String domainName, List<InetAddress> addresses) {
		StringJoiner ips = new StringJoiner(",");
		for (InetAddress address : addresses) ips.add(address.getHostAddress());
		event("dns_end host=" + domainName + " addresses=" + addresses.size()
				+ " resolved_ips=" + ips + " duration_ms=" + (SystemClock.elapsedRealtime() - dnsStarted));
		dnsStarted = -1L;
		dnsHost = null;
	}
	@Override public void connectStart(Call call, InetSocketAddress address, Proxy proxy) {
		connectStarted = SystemClock.elapsedRealtime();
		event("connect_start remote_ip=" + (address.getAddress() != null ? address.getAddress().getHostAddress() : "unresolved")
				+ " port=" + address.getPort() + " proxy=" + proxy.type());
	}
	@Override public void secureConnectStart(Call call) { event("tls_handshake_start"); }
	@Override public void secureConnectEnd(Call call, Handshake handshake) { event("tls_handshake_finished"); }
	@Override public void connectEnd(Call call, InetSocketAddress address, Proxy proxy, Protocol protocol) {
		event("connect_end protocol=" + protocol + " duration_ms=" + (SystemClock.elapsedRealtime() - connectStarted));
	}
	@Override public void connectFailed(Call call, InetSocketAddress address, Proxy proxy, Protocol protocol, IOException error) {
		trace.activityFailure("connect_failed duration_ms=" + (SystemClock.elapsedRealtime() - connectStarted), error);
	}
	@Override public void connectionAcquired(Call call, Connection connection) {
		event("connection_acquired protocol=" + connection.protocol());
	}
	@Override public void connectionReleased(Call call, Connection connection) { event("connection_released"); }
	@Override public void requestHeadersStart(Call call) { event("request_attempt exchange=" + ++exchanges); }
	@Override public void requestHeadersEnd(Call call, Request request) {
		event("request_validators if_none_match=" + (request.header("If-None-Match") != null)
				+ " if_modified_since=" + (request.header("If-Modified-Since") != null));
	}
	@Override public void requestBodyStart(Call call) { event("body_write_start"); }
	@Override public void requestBodyEnd(Call call, long byteCount) { boundary("body_sent payload_tx_bytes=" + byteCount); }
	@Override public void responseHeadersStart(Call call) { event("response_headers_wait_end"); }
	@Override public void responseHeadersEnd(Call call, Response response) {
		boundary("http_response status=" + response.code() + " protocol=" + response.protocol()
				+ " redirect=" + response.isRedirect() + " exchange=" + exchanges);
		trace.activityResponse(response.code(), response.header("ETag") != null, response.header("Last-Modified") != null);
		event("response_body_headers encoded_content_length=" + response.header("Content-Length", "unknown")
				+ " content_encoding=" + response.header("Content-Encoding", "identity")
				+ " chunked=" + "chunked".equalsIgnoreCase(response.header("Transfer-Encoding")));
	}
	@Override public void responseBodyStart(Call call) {
		bodyStarted = SystemClock.elapsedRealtime();
		event("body_open");
	}
	@Override public void responseBodyEnd(Call call, long byteCount) {
		trace.activityBodyComplete(-1L, byteCount, "body_complete transport_rx_bytes=" + byteCount
				+ " duration_ms=" + (SystemClock.elapsedRealtime() - bodyStarted));
	}
	@Override public void callEnd(Call call) { trace.finishActivity("complete"); }
	@Override public void callFailed(Call call, IOException error) {
		if (dnsStarted >= 0L) {
			trace.activityFailure("dns_failed host=" + dnsHost
					+ " duration_ms=" + (SystemClock.elapsedRealtime() - dnsStarted), error);
		}
		trace.activityFailure("call_failed", error);
		trace.finishActivity("failed");
	}
}

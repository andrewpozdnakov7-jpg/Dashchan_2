package chan.http;

import com.mishiranu.dashchan.util.NetworkActivityDiagnostics;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.List;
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
	@Override public void dnsStart(Call call, String domainName) { event("dns_start"); }
	@Override public void dnsEnd(Call call, String domainName, List<InetAddress> addresses) {
		event("dns_end addresses=" + addresses.size());
	}
	@Override public void connectStart(Call call, InetSocketAddress address, Proxy proxy) { event("connect_start"); }
	@Override public void secureConnectStart(Call call) { event("tls_handshake_start"); }
	@Override public void secureConnectEnd(Call call, Handshake handshake) { event("tls_handshake_finished"); }
	@Override public void connectEnd(Call call, InetSocketAddress address, Proxy proxy, Protocol protocol) {
		event("connect_end protocol=" + protocol);
	}
	@Override public void connectFailed(Call call, InetSocketAddress address, Proxy proxy, Protocol protocol, IOException error) {
		boundary("connect_failed error=" + error.getClass().getSimpleName());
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
	}
	@Override public void responseBodyStart(Call call) { event("body_open"); }
	@Override public void responseBodyEnd(Call call, long byteCount) {
		trace.activityBodyComplete(-1L, byteCount, "body_complete transport_rx_bytes=" + byteCount);
	}
	@Override public void callEnd(Call call) { trace.finishActivity("complete"); }
	@Override public void callFailed(Call call, IOException error) {
		boundary("call_failed error=" + error.getClass().getSimpleName());
		trace.finishActivity("failed");
	}
}

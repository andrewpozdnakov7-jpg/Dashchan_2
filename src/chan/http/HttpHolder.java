package chan.http;

import android.net.Uri;
import chan.annotation.Public;
import chan.content.Chan;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.util.NetworkDiagnostics;
import java.io.Closeable;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

// TODO CHAN
// Remove @Public annotation after updating all extensions which use HttpHolder in ChanPerformer.
// Added: 30.03.21 18:45
@Public
public final class HttpHolder {
	public interface Use extends Closeable {
		void close();
	}

	private Thread thread;
	private HttpSession session;
	private ArrayList<HttpSession> sessions;
	private boolean requestBodyStarted;
	NetworkDiagnostics.Origin requestOrigin = NetworkDiagnostics.Origin.UNSPECIFIED;
	NetworkDiagnostics.PostTrace postTrace;
	String activityComponent = "unspecified";
	com.mishiranu.dashchan.util.NetworkActivityCheck activityCheck;
	String activityOperation = "unspecified";

	public void setNetworkActivityCheck(com.mishiranu.dashchan.util.NetworkActivityCheck check) {
		checkThread();
		activityCheck = check;
	}

	public com.mishiranu.dashchan.util.NetworkActivityCheck getNetworkActivityCheck() { return activityCheck; }

	public void setNetworkActivityOperation(String operation) {
		checkThread();
		if (activityCheck != null) activityOperation = operation;
	}
	private boolean watcherRead, watcherAutomatic, watcherChallenge;
	private boolean automaticThreadRead, automaticNetworkDeferred;
	private int watcherStatus;
	private long watcherRetryAfter;

	public void setWatcherRead(boolean automatic) {
		checkThread();
		watcherRead = true;
		watcherAutomatic = automatic;
		if (automatic) setMayResolveFirewallBlock(false);
	}

	public boolean isWatcherRead() { return watcherRead; }
	public void setAutomaticThreadRead(boolean automatic) {
		checkThread();
		automaticThreadRead = automatic;
	}
	public boolean deferAutomaticReadIfNetworkBlocked() {
		if (!automaticThreadRead
				|| !com.mishiranu.dashchan.content.NetworkObserver.getInstance().isNetworkAccessBlocked()) return false;
		checkThread();
		automaticNetworkDeferred = true;
		return true;
	}

	public boolean wasAutomaticNetworkDeferred() { return automaticNetworkDeferred; }
	public boolean isAdaptiveAutomaticRead() { return watcherAutomatic; }
	public int getWatcherStatus() { return watcherStatus; }
	public boolean isWatcherChallenge() { return watcherChallenge; }
	public long getWatcherRetryAfter() { return watcherRetryAfter; }

	void markWatcherChallenge() { if (watcherRead) watcherChallenge = true; }

	void recordWatcherResponse(int status, String mitigation, String retryAfter) {
		if (!watcherRead) return;
		watcherStatus = status;
		watcherChallenge = "challenge".equalsIgnoreCase(mitigation);
		watcherRetryAfter = 0L;
		if (status != 429 || retryAfter == null) return;
		try {
			long seconds = Long.parseLong(retryAfter.trim());
			if (seconds >= 0L) {
				long now = System.currentTimeMillis();
				watcherRetryAfter = now + Math.min(seconds, (Long.MAX_VALUE - now) / 1000L) * 1000L;
			}
		} catch (NumberFormatException e) {
			try {
				watcherRetryAfter = java.time.ZonedDateTime.parse(retryAfter.trim(),
						java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli();
			} catch (java.time.DateTimeException ignored) {}
		}
	}

	public void setNetworkActivityComponent(String component) {
		checkThread();
		activityComponent = component;
	}

	final Chan chan;

	boolean mayResolveFirewallBlock = true;

	public HttpHolder(Chan chan) {
		this.chan = chan;
	}

	public void setNetworkDiagnostics(NetworkDiagnostics.Origin origin, NetworkDiagnostics.PostTrace post) {
		checkThread();
		requestOrigin = origin;
		postTrace = post;
	}

	void checkThread() {
		synchronized (this) {
			if (thread != Thread.currentThread()) {
				throw new IllegalStateException("This action is allowed from the initial thread only");
			}
		}
	}

	public Use use() {
		// Lock for concurrent "thread" variable access
		synchronized (this) {
			if (thread != null) {
				checkThread();
				if (sessions == null) {
					sessions = new ArrayList<>();
				}
				sessions.add(session);
				if (session != null) {
					session.disconnectAndClear();
					if (session.diagnostics != null) session.diagnostics.finishActivity("nested_request");
				}
				session = null;
				return () -> {
					releaseSession();
					session = sessions.remove(sessions.size() - 1);
				};
			} else {
				thread = Thread.currentThread();
				return this::releaseSession;
			}
		}
	}

	/**
	 * Resets the conservative marker used by mutating operations to decide whether a failed request may be retried.
	 */
	public void resetRequestBodyStarted() {
		checkThread();
		requestBodyStarted = false;
	}

	void markRequestBodyStarted() {
		checkThread();
		requestBodyStarted = true;
	}

	/**
	 * Returns whether an output stream was opened for a request body since the last reset.
	 */
	public boolean hasRequestBodyStarted() {
		checkThread();
		return requestBodyStarted;
	}

	HttpSession createSession(HttpClient client, Uri uri, Proxy proxy,
			boolean verifyCertificate, int delay, int maxAttempts) {
		checkThread();
		if (session != null) {
			session.disconnectAndClear();
			if (session.diagnostics != null) session.diagnostics.finishActivity("session_replaced");
		}
		boolean mayCheckFirewallBlock = sessions == null || sessions.isEmpty();
		session = new HttpSession(this, client, uri, proxy,
				verifyCertificate, mayCheckFirewallBlock, delay, maxAttempts);
		return session;
	}

	private void releaseSession() {
		checkThread();
		if (session != null) {
			session.disconnectAndClear();
			if (session.diagnostics != null) session.diagnostics.finishActivity("holder_released");
		}
	}

	private volatile boolean interrupted = false;

	public interface Callback {
		void onDisconnectRequested();
	}

	public void interrupt() {
		interrupted = true;
	}

	public boolean isInterrupted() {
		return interrupted;
	}

	/** Background reads must not open an interactive firewall challenge. Set within use(). */
	public void setMayResolveFirewallBlock(boolean allowed) {
		checkThread(); mayResolveFirewallBlock = allowed;
	}

	void checkInterrupted() throws HttpClient.InterruptedHttpException {
		if (isInterrupted()) {
			throw new HttpClient.InterruptedHttpException();
		}
	}

	// TODO CHAN
	// Remove this method after updating
	// alterchan chiochan chuckdfwk diochan kurisach nulltirech owlchan ponyach ponychan sevenchan shanachan taima
	// valkyria
	// Added: 18.10.20 19:08
	@Deprecated
	@Public
	public void disconnect() {
		checkThread();
		if (session != null) {
			session.disconnectAndClear();
		}
	}

	// TODO CHAN
	// Remove this method after updating
	// alterchan chiochan chuckdfwk diochan kurisach nulltirech owlchan ponyach ponychan sevenchan shanachan taima
	// valkyria
	// Added: 18.10.20 19:08
	@Deprecated
	@Public
	public HttpResponse read() throws HttpException {
		checkThread();
		if (session != null && session.response != null) {
			return session.response;
		}
		throw new HttpException(ErrorItem.Type.DOWNLOAD, false, false);
	}

	// TODO CHAN
	// Remove this method after updating
	// archiverbt chiochan chuckdfwk desustorage exach fiftyfive fourplebs horochan nulltirech onechanca ponychan
	// tiretirech
	// Added: 18.10.20 19:08
	@Deprecated
	@Public
	public void checkResponseCode() throws HttpException {
		checkThread();
		if (session != null) {
			session.checkResponseCode();
		}
	}

	// TODO CHAN
	// Remove this method after updating
	// alphachan alterchan anonfm archiverbt chiochan chuckdfwk desustorage diochan exach fiftyfive fourplebs horochan
	// kurisach nulltirech onechanca owlchan ponyach ponychan sevenchan shanachan taima tiretirech valkyria
	// Added: 18.10.20 19:08
	@Deprecated
	@Public
	public int getResponseCode() {
		checkThread();
		return session != null ? session.getResponseCode() : -1;
	}

	// TODO CHAN
	// Remove this method after updating
	// alphachan alterchan anonfm chiochan chuckdfwk diochan exach kurisach onechanca owlchan ponyach ponychan
	// Added: 18.10.20 19:08
	@Deprecated
	@Public
	public Uri getRedirectedUri() {
		checkThread();
		return session != null ? session.redirectedUri : null;
	}

	// TODO CHAN
	// Remove this method after updating
	// alterchan anonfm wizardchan
	// Added: 18.10.20 19:08
	@Deprecated
	@Public
	public Map<String, List<String>> getHeaderFields() {
		checkThread();
		return session != null ? session.getHeaderFields() : Collections.emptyMap();
	}

	// TODO CHAN
	// Remove this method after updating
	// alphachan alterchan chaosach chiochan chuckdfwk endchan exach haibane kurisach lolifox onechanca ponyach
	// Added: 18.10.20 19:08
	@Deprecated
	@Public
	public String getCookieValue(String name) {
		checkThread();
		return session != null ? session.getCookieValue(name) : null;
	}

	// TODO CHAN
	// Remove this method after updating
	// fiftyfive
	// Added: 18.10.20 19:08
	@Deprecated
	@Public
	public HttpValidator getValidator() {
		return extractValidator();
	}

	public HttpValidator extractValidator() {
		checkThread();
		return session != null && session.response != null ? session.response.getValidator() : null;
	}
}

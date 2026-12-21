package com.mishiranu.dashchan.util;

import android.os.SystemClock;
import chan.content.Chan;
import chan.content.ChanManager;
import com.mishiranu.dashchan.content.database.PagesDatabase;
import java.util.HashMap;
import java.util.UUID;

/** Correlation of one logical thread read across its existing HTTP requests. */
public final class NetworkActivityCheck {
	private static HashMap<PagesDatabase.ThreadKey, Long> references;
	private static long session, nextCheck, nextTarget;
	private static String processInstance;

	private final long capture, id, target;
	private final String instance;
	private final long started = SystemClock.elapsedRealtime();
	private long requests, attempts, payloadBytes, transportBytes;
	private int lastStatus;

	private NetworkActivityCheck(long capture, long id, long target, String instance) {
		this.capture = capture; this.id = id; this.target = target; this.instance = instance;
	}

	public static synchronized NetworkActivityCheck start(Chan chan, String board, String thread,
			NetworkDiagnostics.Origin origin, String reason, boolean reload, boolean adaptive) {
		long capture = NetworkActivityDiagnostics.captureId();
		if (capture == 0L) { clear(); return null; }
		if (session != capture) {
			clear();
			session = capture;
			processInstance = UUID.randomUUID().toString();
			references = new HashMap<>();
			NetworkActivityDiagnostics.event(capture, "event=check_ref_scope process_instance=" + processInstance, false);
		}
		if (chan.name == null) return null;
		PagesDatabase.ThreadKey key = new PagesDatabase.ThreadKey(chan.name, board, thread);
		Long target = references.get(key);
		if (target == null) { target = ++nextTarget; references.put(key, target); }
		NetworkActivityCheck check = new NetworkActivityCheck(capture, ++nextCheck, target, processInstance);
		String source = ChanManager.getInstance().isBuiltInChan(chan.name) ? chan.name : "extension";
		check.event("check_start source=" + source + " origin=" + origin + " reason=" + reason
				+ " reload=" + reload + " adaptive=" + adaptive, true);
		return check;
	}

	public static synchronized void clear() {
		references = null; nextCheck = 0L; nextTarget = 0L; session = 0L; processInstance = null;
	}

	public boolean matches(long token) { return token != 0L && token == capture; }

	public String fields() { return "check_id=" + id + " target_ref=" + target + " process_instance=" + instance; }

	public void event(String details, boolean snapshot) {
		NetworkActivityDiagnostics.event(capture, fields() + " event=" + details, snapshot);
	}

	public synchronized void request() { requests++; }
	public synchronized void attempt() { attempts++; }
	public synchronized void response(int status) { lastStatus = status; }
	public synchronized void body(long payload, long transport) {
		if (payload >= 0L) payloadBytes += payload;
		if (transport >= 0L) transportBytes += transport;
	}

	public synchronized void finish(String outcome, int newPosts, int replies, int trackedNewReplies, String mode) {
		event("check_end outcome=" + outcome + " mode=" + mode + " status=" + lastStatus
				+ " requests=" + requests + " attempts=" + attempts + " payload_rx_bytes=" + payloadBytes
				+ " transport_rx_bytes=" + transportBytes + " new_posts=" + newPosts + " replies=" + replies
				+ " tracked_new_replies=" + trackedNewReplies
				+ " duration_ms=" + (SystemClock.elapsedRealtime() - started), true);
	}
}

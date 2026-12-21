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
	private static HashMap<String, Long> feedReferences, sourceReferences;
	private static long nextFeed, nextSource, nextFeedOperation;
	private static long session, nextCheck, nextTarget;
	private static String processInstance;

	private final long capture, id, target;
	private final String instance;
	private final String boardFields;
	private final long started = SystemClock.elapsedRealtime();
	private long requests, attempts, payloadBytes, transportBytes;
	private int lastStatus;

	private NetworkActivityCheck(long capture, long id, long target, String instance) {
		this(capture, id, target, instance, null);
	}

	private NetworkActivityCheck(long capture, long id, long target, String instance, String boardFields) {
		this.capture = capture; this.id = id; this.target = target; this.instance = instance;
		this.boardFields = boardFields;
	}

	public static final class FeedOperation {
		private final long capture, feedRef, operation;
		private final String reason;

		private FeedOperation(long capture, long feedRef, long operation, String reason) {
			this.capture = capture; this.feedRef = feedRef; this.operation = operation; this.reason = reason;
		}

		public void sourceEvent(String internalKey, String details) {
			long ref;
			synchronized (NetworkActivityCheck.class) {
				if (session != capture || sourceReferences == null) return;
				ref = sourceReferences.computeIfAbsent(internalKey, unused -> ++nextSource);
			}
			event(details + " source_ref=" + ref);
		}

		public void event(String details) {
			NetworkActivityDiagnostics.event(capture, "event=" + details + " feed_ref=" + feedRef
					+ " feed_operation=" + operation + " reason=" + reason, false);
		}
	}

	private static boolean ensureCapture(long capture) {
		if (capture == 0L) { clear(); return false; }
		if (session != capture) {
			clear();
			session = capture;
			processInstance = UUID.randomUUID().toString();
			references = new HashMap<>();
			feedReferences = new HashMap<>();
			sourceReferences = new HashMap<>();
			NetworkActivityDiagnostics.event(capture, "event=check_ref_scope process_instance=" + processInstance, false);
		}
		return true;
	}

	public static synchronized FeedOperation beginFeed(String internalId, String reason, int sources) {
		long capture = NetworkActivityDiagnostics.captureId();
		if (!ensureCapture(capture)) return null;
		long feedRef = feedReferences.computeIfAbsent(internalId, unused -> ++nextFeed);
		FeedOperation operation = new FeedOperation(capture, feedRef, ++nextFeedOperation, reason);
		operation.event("feed_operation_start sources=" + sources);
		return operation;
	}

	public static synchronized NetworkActivityCheck startBoard(Chan chan, String board, int page,
			boolean combined, FeedOperation operation, boolean validator) {
		long capture = NetworkActivityDiagnostics.captureId();
		if (!ensureCapture(capture) || chan.name == null) return null;
		long sourceRef = sourceReferences.computeIfAbsent(chan.name + '\n' + board, unused -> ++nextSource);
		long readId = ++nextCheck;
		String fields = "board_read_id=" + readId + " kind=" + (combined ? "combined_feed" : "board")
				+ " source_ref=" + sourceRef + " page=" + page + " process_instance=" + processInstance;
		if (operation != null && operation.capture == capture) {
			fields += " feed_ref=" + operation.feedRef + " feed_operation=" + operation.operation
					+ " reason=" + operation.reason;
		}
		NetworkActivityCheck check = new NetworkActivityCheck(capture, readId, sourceRef, processInstance, fields);
		check.event("board_read_start source=" + (ChanManager.getInstance().isBuiltInChan(chan.name) ? chan.name : "extension")
				+ " validator=" + validator, true);
		return check;
	}

	public synchronized void finishBoard(String outcome) {
		event("board_read_end outcome=" + outcome + " status=" + lastStatus + " requests=" + requests
				+ " attempts=" + attempts + " payload_rx_bytes=" + payloadBytes
				+ " transport_rx_bytes=" + transportBytes + " duration_ms=" + (SystemClock.elapsedRealtime() - started), true);
	}

	public static synchronized NetworkActivityCheck start(Chan chan, String board, String thread,
			NetworkDiagnostics.Origin origin, String reason, boolean reload, boolean adaptive) {
		long capture = NetworkActivityDiagnostics.captureId();
		if (!ensureCapture(capture)) return null;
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
		references = null; feedReferences = null; sourceReferences = null;
		nextCheck = 0L; nextTarget = 0L; nextFeed = 0L; nextSource = 0L; nextFeedOperation = 0L;
		session = 0L; processInstance = null;
	}

	public boolean matches(long token) { return token != 0L && token == capture; }

	public String fields() { return boardFields != null ? boardFields
			: "check_id=" + id + " target_ref=" + target + " process_instance=" + instance; }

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

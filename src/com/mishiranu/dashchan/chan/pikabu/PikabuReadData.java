package com.mishiranu.dashchan.chan.pikabu;

import chan.content.ChanPerformer;
import chan.http.HttpHolder;
import chan.http.HttpValidator;
import com.mishiranu.dashchan.content.database.PagesDatabase;

/** Internal built-in performer contract; extension-facing ReadPostsData remains unchanged. */
public final class PikabuReadData extends ChanPerformer.ReadPostsData {
	public enum Mode {UNSET, FULL, INCREMENTAL, INCOMPLETE}

	final PagesDatabase.PikabuCacheSnapshot baseline;
	final boolean observation;
	private final boolean partialAllowed;
	private Mode mode = Mode.UNSET;
	private long fullTime;
	private String context;
	private int postCount;

	public PikabuReadData(String board, String thread, String lastPost, boolean partial, boolean cached,
			HttpHolder holder, HttpValidator validator, boolean observation, boolean partialAllowed,
			PagesDatabase.PikabuCacheSnapshot baseline) {
		super("pikabu", board, thread, lastPost, partial, cached, holder, validator);
		this.observation = observation;
		this.partialAllowed = partialAllowed;
		this.baseline = baseline;
	}

	boolean mayReuse(String currentContext, long now) {
		return observation && partialAllowed && baseline != null
				&& PikabuCommentPlan.canReuse(now, baseline.fullTime, baseline.context, currentContext);
	}

	void complete(Mode mode, long fullTime, String context, int postCount) {
		this.mode = mode;
		this.fullTime = fullTime;
		this.context = context;
		this.postCount = postCount;
	}

	void reset() { complete(Mode.UNSET, 0L, null, 0); }

	public Mode mode() { return mode; }
	public long fullTime() { return fullTime; }
	public String context() { return context; }
	public int postCount() { return postCount; }
	public PagesDatabase.PikabuCacheSnapshot requiredBaseline() {
		return mode == Mode.INCREMENTAL ? baseline : null;
	}
}

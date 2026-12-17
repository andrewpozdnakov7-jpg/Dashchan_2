package com.mishiranu.dashchan.ui.posting;

/** Read-only presentation snapshot; never exposes the mutable conversion job to a dialog. */
public final class VideoSizeSummary {
	public final long currentBytes, beforeBytes, afterBytes;
	public final boolean converted, busy, convertible;
	// Only a verified, changed output has an identity different from the source.
	final String resultHash, resultName;
	public VideoSizeSummary(long currentBytes, long beforeBytes, long afterBytes,
			boolean converted, boolean busy, boolean convertible) {
		this(currentBytes, beforeBytes, afterBytes, converted, busy, convertible, null, null);
	}
	VideoSizeSummary(long currentBytes, long beforeBytes, long afterBytes,
			boolean converted, boolean busy, boolean convertible, String resultHash, String resultName) {
		this.resultHash = converted ? resultHash : null;
		this.resultName = converted ? resultName : null;
		this.currentBytes = currentBytes; this.beforeBytes = beforeBytes; this.afterBytes = afterBytes;
		this.converted = converted; this.busy = busy; this.convertible = convertible;
	}
}

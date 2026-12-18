package com.mishiranu.dashchan.ui.posting;

import android.content.Context;
import java.io.File;

/** F-Droid keeps Soyjak posting animations disabled for now. */
public final class SoyjakPostScenes {
	public static final long BYTES = 4_442_000L;

	public enum State { IDLE, DOWNLOADING, INSTALLING, INSTALLED, FAILED }

	public static final class Snapshot {
		public final State state;
		public final long downloadedBytes;

		private Snapshot(State state, long downloadedBytes) {
			this.state = state;
			this.downloadedBytes = downloadedBytes;
		}
	}

	private static final Snapshot IDLE = new Snapshot(State.IDLE, 0L);

	private SoyjakPostScenes() {}

	public static boolean isSupported() {
		return false;
	}

	public static boolean isInstalled(Context context) {
		return false;
	}

	public static Snapshot getSnapshot(Context context) {
		return IDLE;
	}

	public static void register(Runnable listener) {}

	public static void unregister(Runnable listener) {}

	public static boolean isOfferDismissed(Context context) {
		return false;
	}

	public static boolean isBusy() {
		return false;
	}

	static File findFrame(Context context, String filename) {
		return null;
	}

	public static void download(Context context) {}

	public static boolean hasPackageFiles(Context context) {
		return false;
	}

	public static boolean delete(Context context) {
		return false;
	}
}

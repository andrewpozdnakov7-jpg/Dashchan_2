package com.mishiranu.dashchan.content;

import com.mishiranu.dashchan.content.model.Post;
import com.mishiranu.dashchan.media.VideoDiagnostics;
import java.util.TreeMap;

/** Local capture-scoped counters. No post identities or contents are included in the exported events. */
public final class ArhivachDiffDiagnostics {
	private static long captureId;
	private static int nextOperation;
	private ArhivachDiffDiagnostics() {}

	public record Operation(long capture, int id) {}

	public static Operation begin(String chanName) {
		if (!"arhivach".equals(chanName)) return null;
		synchronized (ArhivachDiffDiagnostics.class) {
			long capture = VideoDiagnostics.getExtendedCaptureId();
			if (capture == 0) return null;
			if (captureId != capture) { captureId = capture; nextOperation = 0; }
			return new Operation(capture, ++nextOperation);
		}
	}

	public static boolean isCurrent(Operation operation) {
		return operation != null && operation.capture() == VideoDiagnostics.getExtendedCaptureId();
	}

	public static void log(Operation operation, String fields) {
		if (operation != null) VideoDiagnostics.recordExtendedUi(operation.capture(),
				"arhivach_diff op=" + operation.id() + " " + fields);
	}

	public static final class Comparison {
		public final Operation operation;
		private final int incoming;
		private final TreeMap<String, Integer> categories = new TreeMap<>();
		public int matched, identical, serializationOnly, changed, missingOld, corruptOld, alreadyMarked, marked, restored, removed;
		private int syntheticChanged;

		public Comparison(Operation operation, int incoming) { this.operation = operation; this.incoming = incoming; }

		public void contentChanged(Post incomingPost, Post oldPost) {
			changed++;
			if (incomingPost.number.minor > 0) syntheticChanged++;
			if (oldPost != null && isCurrent(operation)) {
				try {
					for (String category : incomingPost.arhivachDifferenceCategories(oldPost)) categories.merge(category, 1, Integer::sum);
				} catch (RuntimeException e) { categories.merge("diagnostic_error", 1, Integer::sum); }
			}
		}

		public void finish(boolean preserveExisting) {
			log(operation, "stage=compare incoming=" + incoming + " matched=" + matched + " identical=" + identical
					+ " serialization_only=" + serializationOnly + " changed=" + changed + " missing_old=" + missingOld
					+ " corrupt_old=" + corruptOld + " already_marked=" + alreadyMarked + " marked=" + marked
					+ " restored=" + restored + " removed=" + removed + " new_rows=" + Math.max(0, incoming - matched)
					+ " synthetic_changed=" + syntheticChanged + " preserve_existing=" + preserveExisting
					+ " categories=" + categories);
		}
	}
}

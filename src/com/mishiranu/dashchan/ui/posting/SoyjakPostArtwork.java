package com.mishiranu.dashchan.ui.posting;

import com.mishiranu.dashchan.R;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

/** Presentation resources for a single Soyjak posting attempt. */
enum SoyjakPostArtwork {
	DOTS("dots"), PLANE("plane"), TYPING("typing"), GEM("gem"), PIGEON("pigeon");

	enum State {
		SENDING(R.string.sending__ellipsis),
		SENT(R.string.soyjak_post_status_sent),
		FAILED(R.string.soyjak_post_status_failed);

		final int labelRes;

		State(int labelRes) {
			this.labelRes = labelRes;
		}
	}

	final String key;

	SoyjakPostArtwork(String key) {
		this.key = key;
	}

	String filename(State state, boolean still) {
		return "soy_post_" + key + "_" + state.name().toLowerCase(java.util.Locale.ROOT)
				+ (still ? "_still" : "") + ".webp";
	}

	private static final List<SoyjakPostArtwork> order = new ArrayList<>();
	private static int nextIndex;
	private static SoyjakPostArtwork last;

	static synchronized SoyjakPostArtwork next() {
		if (nextIndex == order.size()) {
			order.clear();
			Collections.addAll(order, values());
			Collections.shuffle(order, ThreadLocalRandom.current());
			if (order.size() > 1 && order.get(0) == last) {
				Collections.swap(order, 0, ThreadLocalRandom.current().nextInt(1, order.size()));
			}
			nextIndex = 0;
		}
		last = order.get(nextIndex++);
		return last;
	}

	static SoyjakPostArtwork fromKey(String key) {
		for (SoyjakPostArtwork scene : values()) {
			if (scene.key.equals(key)) return scene;
		}
		// Older saved state can have no artwork key.
		return PLANE;
	}
}

package com.mishiranu.dashchan.ui.posting;

import com.mishiranu.dashchan.R;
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

	static SoyjakPostArtwork random() {
		SoyjakPostArtwork[] scenes = values();
		return scenes[ThreadLocalRandom.current().nextInt(scenes.length)];
	}

	static SoyjakPostArtwork fromKey(String key) {
		for (SoyjakPostArtwork scene : values()) {
			if (scene.key.equals(key)) return scene;
		}
		// Older saved state can have no artwork key.
		return PLANE;
	}
}

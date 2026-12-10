package com.mishiranu.dashchan.ui.posting;

import com.mishiranu.dashchan.R;
import java.util.concurrent.ThreadLocalRandom;

/** Presentation resources for a single Soyjak posting attempt. */
enum SoyjakPostArtwork {
	DOTS("dots",
			new Frames(R.drawable.soy_post_dots_sending, R.drawable.soy_post_dots_sending_still),
			new Frames(R.drawable.soy_post_dots_sent, R.drawable.soy_post_dots_sent_still),
			new Frames(R.drawable.soy_post_dots_failed, R.drawable.soy_post_dots_failed_still)),
	PLANE("plane",
			new Frames(R.drawable.soy_post_plane_sending, R.drawable.soy_post_plane_sending_still),
			new Frames(R.drawable.soy_post_plane_sent, R.drawable.soy_post_plane_sent_still),
			new Frames(R.drawable.soy_post_plane_failed, R.drawable.soy_post_plane_failed_still)),
	TYPING("typing",
			new Frames(R.drawable.soy_post_typing_sending, R.drawable.soy_post_typing_sending_still),
			new Frames(R.drawable.soy_post_typing_sent, R.drawable.soy_post_typing_sent_still),
			new Frames(R.drawable.soy_post_typing_failed, R.drawable.soy_post_typing_failed_still)),
	GEM("gem",
			new Frames(R.drawable.soy_post_gem_sending, R.drawable.soy_post_gem_sending_still),
			new Frames(R.drawable.soy_post_gem_sent, R.drawable.soy_post_gem_sent_still),
			new Frames(R.drawable.soy_post_gem_failed, R.drawable.soy_post_gem_failed_still)),
	PIGEON("pigeon",
			new Frames(R.drawable.soy_post_pigeon_sending, R.drawable.soy_post_pigeon_sending_still),
			new Frames(R.drawable.soy_post_pigeon_sent, R.drawable.soy_post_pigeon_sent_still),
			new Frames(R.drawable.soy_post_pigeon_failed, R.drawable.soy_post_pigeon_failed_still));

	enum State {
		SENDING(R.string.sending__ellipsis),
		SENT(R.string.soyjak_post_status_sent),
		FAILED(R.string.soyjak_post_status_failed);

		final int labelRes;

		State(int labelRes) {
			this.labelRes = labelRes;
		}
	}

	static final class Frames {
		final int animatedRes;
		final int stillRes;

		Frames(int animatedRes, int stillRes) {
			this.animatedRes = animatedRes;
			this.stillRes = stillRes;
		}
	}

	final String key;
	private final Frames sending;
	private final Frames sent;
	private final Frames failed;

	SoyjakPostArtwork(String key, Frames sending, Frames sent, Frames failed) {
		this.key = key;
		this.sending = sending;
		this.sent = sent;
		this.failed = failed;
	}

	Frames frames(State state) {
		switch (state) {
			case SENDING: return sending;
			case SENT: return sent;
			case FAILED: return failed;
			default: throw new AssertionError(state);
		}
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

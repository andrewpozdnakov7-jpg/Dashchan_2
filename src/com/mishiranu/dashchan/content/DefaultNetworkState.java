package com.mishiranu.dashchan.content;

import java.util.Objects;

/** Default-network event ordering, independent of Android and the calling thread. */
final class DefaultNetworkState<N, S> {
	private final S disconnected;
	private volatile S snapshot;
	private N network;
	private Boolean blocked;
	record Access<N>(N network, Boolean blocked) {}
	private long revision;
	private long networkGeneration;

	DefaultNetworkState(S disconnected) {
		this.disconnected = disconnected;
	}

	S get() { return snapshot; }
	synchronized long revision() { return revision; }
	synchronized long networkGeneration() { return networkGeneration; }
	synchronized Access<N> access() { return new Access<>(network, blocked); }
	synchronized boolean isBlocked() { return Boolean.TRUE.equals(blocked); }

	synchronized boolean blocked(N network, boolean blocked) {
		if (this.network == null || !Objects.equals(this.network, network)
				|| Objects.equals(this.blocked, blocked)) return false;
		revision++;
		this.blocked = blocked;
		return true;
	}

	synchronized void available(N network) {
		revision++;
		if (!Objects.equals(this.network, network)) {
			networkGeneration++;
			this.network = network;
			blocked = null;
			snapshot = null; // Await the new network's capabilities; never keep the old VPN/Wi-Fi flags.
		}
	}

	synchronized boolean capabilities(N network, S snapshot) {
		if (!Objects.equals(this.network, network)) return false;
		revision++;
		this.snapshot = snapshot;
		return true;
	}

	synchronized boolean lost(N network) {
		if (!Objects.equals(this.network, network)) return false;
		revision++;
		networkGeneration++;
		this.network = null;
		blocked = null;
		snapshot = disconnected;
		return true;
	}

	synchronized boolean initialize(long expectedRevision, N network, S snapshot) {
		if (revision != expectedRevision || this.snapshot != null
				|| this.network != null && !Objects.equals(this.network, network)) return false;
		revision++;
		if (!Objects.equals(this.network, network)) {
			networkGeneration++;
			blocked = null;
		}
		this.network = network;
		this.snapshot = snapshot;
		return true;
	}
}

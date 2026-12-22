package com.mishiranu.dashchan.content;

import android.app.ActivityManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.telephony.TelephonyManager;
import androidx.annotation.NonNull;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.NetworkActivityDiagnostics;
import java.net.InetAddress;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.concurrent.CopyOnWriteArraySet;

public class NetworkObserver {
	private static final NetworkObserver INSTANCE = new NetworkObserver();

	public static NetworkObserver getInstance() {
		return INSTANCE;
	}

	/** Immutable, safely published to UI and worker threads. No mutable framework objects escape. */
	public static final class Snapshot {
		private static final Snapshot DISCONNECTED = new Snapshot(null);
		public final boolean available, internet, wifi, cellular, vpn, validated, metered;

		Snapshot(NetworkCapabilities capabilities) {
			this(capabilities != null,
					capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
					capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
					capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
					capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN),
					capabilities != null && capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
					capabilities == null || !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED));
		}

		// Explicit flags also let policy fixtures avoid hidden NetworkCapabilities mutators.
		Snapshot(boolean available, boolean internet, boolean wifi, boolean cellular,
				boolean vpn, boolean validated, boolean metered) {
			this.available = available; this.internet = internet; this.wifi = wifi; this.cellular = cellular;
			this.vpn = vpn; this.validated = validated; this.metered = metered;
		}

		public boolean allowsPreload(String mode) {
			if (!internet) return false;
			if ("all".equals(mode) || "wifi_3g".equals(mode)) return true;
			return wifi && !cellular;
		}
	}

	private final ConnectivityManager connectivityManager;
	private final TelephonyManager telephonyManager;

	private final DefaultNetworkState<Network, Snapshot> state =
			new DefaultNetworkState<>(Snapshot.DISCONNECTED);
	private final CopyOnWriteArraySet<Runnable> listeners = new CopyOnWriteArraySet<>();
	private final boolean observing;
	private record BlockedNetwork(Network network, boolean blocked) {}
	private volatile BlockedNetwork blockedNetwork;

	private NetworkObserver() {
		Context context = MainApplication.getInstance();
		connectivityManager = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
		telephonyManager = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
		boolean registered = false;
		try {
			connectivityManager.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
				@Override
				public void onAvailable(@NonNull Network network) {
					state.available(network);
				}

				@Override
				public void onCapabilitiesChanged(@NonNull Network network,
						@NonNull NetworkCapabilities capabilities) {
					// Use the delivered capabilities, not synchronous queries from inside the callback.
					if (state.capabilities(network, new Snapshot(capabilities))) notifyListeners();
				}

				@Override
				public void onLost(@NonNull Network network) {
					BlockedNetwork blocked = blockedNetwork;
					if (blocked != null && blocked.network.equals(network)) blockedNetwork = null;
					if (state.lost(network)) notifyListeners();
				}

				@Override
				public void onBlockedStatusChanged(@NonNull Network network, boolean blocked) {
					blockedNetwork = new BlockedNetwork(network, blocked);
					NetworkActivityDiagnostics.event("event=network_blocked_changed network_handle="
							+ network.getNetworkHandle() + " blocked=" + blocked, true);
				}

				@Override
				public void onLinkPropertiesChanged(@NonNull Network network, @NonNull LinkProperties properties) {
					if (NetworkActivityDiagnostics.isRecording()) {
						NetworkActivityDiagnostics.event("event=network_link_changed network_handle="
								+ network.getNetworkHandle() + linkDiagnostics(properties), false);
					}
				}
			});
			registered = true;
		} catch (RuntimeException ignored) {
			// If an OEM refuses registration, retain live queries rather than an indefinitely stale cache.
		}
		observing = registered;
		getSnapshot();
	}

	public long getNetworkGeneration() { return state.networkGeneration(); }

	private static String linkDiagnostics(LinkProperties properties) {
		if (properties == null) return " link_properties=unavailable";
		StringJoiner servers = new StringJoiner(",");
		for (InetAddress server : properties.getDnsServers()) servers.add(server.getHostAddress());
		String privateDns = properties.getPrivateDnsServerName();
		return " dns_servers=" + (servers.length() > 0 ? servers.toString() : "none")
				+ " private_dns_active=" + properties.isPrivateDnsActive()
				+ " private_dns_name=" + (privateDns != null ? privateDns.replaceAll("\\s", "_") : "none")
				+ " interface=" + properties.getInterfaceName() + " mtu=" + properties.getMtu();
	}

	/** Diagnostic snapshot only. Query the framework without resolving a host or initiating traffic. */
	public String describeDiagnosticState() {
		try {
			Network active = connectivityManager.getActiveNetwork();
			NetworkCapabilities capabilities = active != null ? connectivityManager.getNetworkCapabilities(active) : null;
			BlockedNetwork blocked = blockedNetwork;
			Snapshot cached = getSnapshot();
			ActivityManager manager = MainApplication.getInstance().getSystemService(ActivityManager.class);
			String result = " network_generation=" + getNetworkGeneration()
					+ " active_network=" + (active != null ? active.getNetworkHandle() : "none")
					+ " blocked=" + (active != null && blocked != null && active.equals(blocked.network)
							? Boolean.toString(blocked.blocked) : "unknown")
					+ " callback_network=" + (blocked != null ? blocked.network.getNetworkHandle() : "none")
					+ " callback_blocked=" + (blocked != null ? Boolean.toString(blocked.blocked) : "unknown")
					+ " cached_available=" + cached.available + " cached_validated=" + cached.validated
					+ " restrict_background=" + connectivityManager.getRestrictBackgroundStatus()
					+ " app_background_restricted=" + (manager != null && manager.isBackgroundRestricted());
			if (capabilities != null) {
				result += " live_validated=" + capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
						+ " live_internet=" + capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
						+ " live_suspended=" + !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_SUSPENDED)
						+ " live_restricted=" + !capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_RESTRICTED)
						+ " live_cellular=" + capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
						+ " live_wifi=" + capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
						+ " live_vpn=" + capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
			}
			return result + linkDiagnostics(active != null ? connectivityManager.getLinkProperties(active) : null);
		} catch (RuntimeException e) {
			return " network_snapshot_error=" + e.getClass().getSimpleName();
		}
	}

	public Snapshot getSnapshot() {
		Snapshot snapshot = state.get();
		if (observing && snapshot != null) return snapshot;
		// Bootstrap or the short onAvailable -> onCapabilitiesChanged interval only.
		for (int attempt = 0; attempt < 2; attempt++) {
			long revision;
			synchronized (state) {
				snapshot = state.get();
				if (observing && snapshot != null) return snapshot;
				revision = state.revision();
			}
			Network network;
			NetworkCapabilities capabilities;
			try {
				network = connectivityManager.getActiveNetwork();
				capabilities = network != null ? connectivityManager.getNetworkCapabilities(network) : null;
			} catch (SecurityException e) {
				return Snapshot.DISCONNECTED;
			}
			Snapshot queried = new Snapshot(capabilities);
			if (!observing) return queried;
			// An incomplete answer must not freeze the cache before the first capabilities event.
			if (network != null && capabilities == null) {
				snapshot = state.get();
				return snapshot != null ? snapshot : Snapshot.DISCONNECTED;
			}
			if (state.initialize(revision, network, queried)) return queried;
		}
		snapshot = state.get();
		return snapshot != null ? snapshot : Snapshot.DISCONNECTED;
	}

	public boolean addListener(Runnable listener) {
		if (!observing) return false;
		listeners.add(listener);
		return true;
	}
	public void removeListener(Runnable listener) { listeners.remove(listener); }

	private void notifyListeners() {
		// Publish flags on Android's callback thread, dispatch gallery work on the UI thread only.
		ConcurrentUtils.HANDLER.post(() -> {
			for (Runnable listener : listeners) listener.run();
		});
	}

	public boolean hasActiveWifiTransport() {
		return getSnapshot().wifi;
	}

	public boolean isWifiConnected() {
		Snapshot snapshot = getSnapshot();
		// Preserve the existing thumbnail policy: any available non-cellular network is classified as Wi-Fi.
		return snapshot.available && !snapshot.cellular;
	}

	public boolean isVpnConnected() {
		return getSnapshot().vpn;
	}

	public String getCountryIso() {
		String countryIso = null;
		if (telephonyManager != null) {
			try {
				countryIso = telephonyManager.getNetworkCountryIso();
				if (countryIso == null || countryIso.isEmpty()) {
					countryIso = telephonyManager.getSimCountryIso();
				}
			} catch (SecurityException | UnsupportedOperationException ignored) {
				// The locale below is a safe fallback when carrier information is unavailable.
			}
		}
		if (countryIso == null || countryIso.isEmpty()) {
			countryIso = Locale.getDefault().getCountry();
		}
		return countryIso != null ? countryIso.toUpperCase(Locale.US) : "";
	}

	public boolean isWifiOrMobileConnected() {
		// Keep the existing connectivity/VPN classification, without inspecting radio generation.
		return getSnapshot().available;
	}
}

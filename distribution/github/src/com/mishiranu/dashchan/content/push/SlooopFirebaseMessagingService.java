package com.mishiranu.dashchan.content.push;

import androidx.annotation.NonNull;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import com.mishiranu.dashchan.content.Preferences;

public class SlooopFirebaseMessagingService extends FirebaseMessagingService {
	@Override
	public void onRegistered(@NonNull String installationId) {
		com.mishiranu.dashchan.util.NetworkActivityDiagnostics.event("event=push_registration_received", true);
		if (Preferences.isTrackMyPostsEnabled() && Preferences.isReplyPushEnabled()) {
			String previousInstallationId = ReplyPushPrivateStore.getFirebaseRegistrationId(this);
			ReplyPushPrivateStore.setFirebaseRegistrationId(this, installationId);
			if (!installationId.equals(previousInstallationId)) {
				ReplyPushSyncWorker.enqueueSync(this);
			}
		} else {
			ReplyPushPrivateStore.setFirebaseRegistrationId(this, null);
		}
	}

	@Override
	public void onUnregistered(@NonNull String installationId) {
		com.mishiranu.dashchan.util.NetworkActivityDiagnostics.event("event=push_unregistered", true);
		ReplyPushPrivateStore.onFirebaseUnregistered(this, installationId);
	}

	@Override
	public void onMessageReceived(@NonNull RemoteMessage remoteMessage) {
		com.mishiranu.dashchan.util.NetworkActivityDiagnostics.event("event=push_message_received", true);
		if (Preferences.isTrackMyPostsEnabled() && Preferences.isReplyPushEnabled()) {
			ReplyPushDeliveryWorker.enqueue(this, remoteMessage.getData());
		}
	}
}

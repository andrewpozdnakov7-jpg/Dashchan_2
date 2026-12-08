package com.mishiranu.dashchan.ui.preference;

import android.os.Bundle;
import android.view.View;
import androidx.annotation.NonNull;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.media.PlaybackSpeed;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.preference.core.CheckPreference;
import com.mishiranu.dashchan.ui.preference.core.Preference;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import com.mishiranu.dashchan.util.SharedPreferences;

public class PlaybackSpeedFragment extends PreferenceFragment {
	@Override
	protected SharedPreferences getPreferences() {
		return Preferences.PREFERENCES;
	}

	@Override
	public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);

		CheckPreference speedControlPreference = addCheck(true, Preferences.KEY_VIDEO_PLAYBACK_SPEED_CONTROL,
				Preferences.DEFAULT_VIDEO_PLAYBACK_SPEED_CONTROL,
				R.string.enable_video_playback_speed_control,
				R.string.enable_video_playback_speed_control__summary);
		Preference<Void> speedPresetsPreference = addButton(getString(R.string.playback_speed_presets), p ->
				PlaybackSpeedDialog.formatPlaybackSpeedPresets(Preferences.getVideoPlaybackSpeedPresets()));
		speedPresetsPreference.setOnClickListener(p -> PlaybackSpeedDialog.showPresets(getChildFragmentManager(),
				Preferences.getVideoPlaybackSpeedPresets(), playbackSpeeds -> {
					Preferences.setVideoPlaybackSpeedPresets(playbackSpeeds);
					p.invalidate();
				}));
		CheckPreference customSpeedPreference = addCheck(true, Preferences.KEY_VIDEO_CUSTOM_PLAYBACK_SPEED,
				Preferences.DEFAULT_VIDEO_CUSTOM_PLAYBACK_SPEED,
				R.string.custom_video_playback_speed,
				R.string.custom_video_playback_speed__summary);
		Preference<Void> customSpeedValuePreference = addButton(
				getString(R.string.custom_video_playback_speed_value), p ->
						PlaybackSpeedDialog.formatPlaybackSpeedSummary(requireContext(),
								Preferences.getVideoCustomPlaybackSpeedValue()));
		customSpeedValuePreference.setOnClickListener(p -> PlaybackSpeedDialog.show(getChildFragmentManager(),
				Preferences.getVideoCustomPlaybackSpeedValue(), playbackSpeed -> {
					Preferences.setVideoCustomPlaybackSpeedValue(playbackSpeed);
					if (Preferences.isRememberVideoPlaybackSpeed()
							&& Preferences.isPersistVideoPlaybackSpeed()) {
						Preferences.setSavedVideoPlaybackSpeed(playbackSpeed);
					}
					p.invalidate();
				}));
		CheckPreference holdSpeedEnabled = addCheck(true, Preferences.KEY_VIDEO_HOLD_SPEED_ENABLED,
				Preferences.DEFAULT_VIDEO_HOLD_SPEED_ENABLED, R.string.video_hold_speed_enabled,
				R.string.video_hold_speed_enabled__summary);
		Preference<Void> holdSpeedValue = addButton(getString(R.string.video_hold_speed), p -> {
			int speed = Preferences.getVideoHoldSpeed();
			return getString(R.string.playback_speed_percent__format, speed / PlaybackSpeed.ONE_PERCENT,
					PlaybackSpeed.formatHoldSpeed(speed, getResources().getConfiguration().getLocales().get(0)));
		});
		holdSpeedValue.setEnabled(holdSpeedEnabled.getValue());
		holdSpeedEnabled.setOnAfterChangeListener(p -> holdSpeedValue.setEnabled(holdSpeedEnabled.getValue()));
		holdSpeedValue.setOnClickListener(p -> PlaybackSpeedDialog.showHoldSpeed(getChildFragmentManager(),
				Preferences.getVideoHoldSpeed(), speed -> {
					Preferences.setVideoHoldSpeed(speed);
					p.invalidate();
				}));
		addCheck(true, Preferences.KEY_REMEMBER_VIDEO_PLAYBACK_SPEED,
				Preferences.DEFAULT_REMEMBER_VIDEO_PLAYBACK_SPEED,
				R.string.remember_video_playback_speed,
				R.string.remember_video_playback_speed__summary);
		addCheck(true, Preferences.KEY_PERSIST_VIDEO_PLAYBACK_SPEED,
				Preferences.DEFAULT_PERSIST_VIDEO_PLAYBACK_SPEED,
				R.string.persist_video_playback_speed,
				R.string.persist_video_playback_speed__summary);

		addDependency(Preferences.KEY_VIDEO_CUSTOM_PLAYBACK_SPEED,
				Preferences.KEY_VIDEO_PLAYBACK_SPEED_CONTROL, true);
		addDependency(Preferences.KEY_REMEMBER_VIDEO_PLAYBACK_SPEED,
				Preferences.KEY_VIDEO_PLAYBACK_SPEED_CONTROL, true);
		addDependency(Preferences.KEY_PERSIST_VIDEO_PLAYBACK_SPEED,
				Preferences.KEY_REMEMBER_VIDEO_PLAYBACK_SPEED, true);
		Runnable updateCustomSpeedValueState = () -> customSpeedValuePreference
				.setEnabled(speedControlPreference.getValue() && customSpeedPreference.getValue());
		Runnable updateSpeedControlsState = () -> {
			speedPresetsPreference.setEnabled(speedControlPreference.getValue());
			updateCustomSpeedValueState.run();
		};
		speedControlPreference.setOnAfterChangeListener(p -> updateSpeedControlsState.run());
		customSpeedPreference.setOnAfterChangeListener(p -> updateCustomSpeedValueState.run());
		updateSpeedControlsState.run();
	}

	@Override
	public void onViewStateRestored(Bundle savedInstanceState) {
		super.onViewStateRestored(savedInstanceState);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.playback_speed), null);
	}
}

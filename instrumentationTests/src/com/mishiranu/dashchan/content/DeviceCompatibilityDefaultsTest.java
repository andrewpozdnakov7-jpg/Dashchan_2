package com.mishiranu.dashchan.content;

import static org.junit.Assert.*;
import android.content.Context;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.util.SharedPreferences;
import java.util.UUID;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class DeviceCompatibilityDefaultsTest {
	@Test public void migrationEnablesBothFixesOnceForExistingAndFreshInstallations() {
		assertTrue(Preferences.DEFAULT_LENOVO_TB375FC_BACK_FIX);
		assertTrue(Preferences.DEFAULT_PIXEL_8_ANDROID_17_VIDEO_FIX);
		assertFalse(Preferences.DEFAULT_S24_ULTRA_ONEUI9_TOOLBAR_FIX);
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
			for (boolean existing : new boolean[] {false, true}) {
				String name = "device-compatibility-fixture-" + UUID.randomUUID();
				try {
					SharedPreferences preferences = new SharedPreferences(context, name);
					if (existing) preferences.edit().put(Preferences.KEY_LENOVO_TB375FC_BACK_FIX, false)
							.put(Preferences.KEY_PIXEL_8_ANDROID_17_VIDEO_FIX, false)
							.put(Preferences.KEY_S24_ULTRA_ONEUI9_TOOLBAR_FIX, true).close();
					Preferences.migrateDeviceCompatibilityDefaults(preferences);
					assertTrue(preferences.getBoolean(Preferences.KEY_LENOVO_TB375FC_BACK_FIX, false));
					assertTrue(preferences.getBoolean(Preferences.KEY_PIXEL_8_ANDROID_17_VIDEO_FIX, false));
					assertEquals(existing, preferences.getBoolean(Preferences.KEY_S24_ULTRA_ONEUI9_TOOLBAR_FIX, false));
					preferences.edit().put(Preferences.KEY_LENOVO_TB375FC_BACK_FIX, false)
							.put(Preferences.KEY_PIXEL_8_ANDROID_17_VIDEO_FIX, false).close();
					SharedPreferences reopened = new SharedPreferences(context, name);
					Preferences.migrateDeviceCompatibilityDefaults(reopened);
					assertFalse(reopened.getBoolean(Preferences.KEY_LENOVO_TB375FC_BACK_FIX, true));
					assertFalse(reopened.getBoolean(Preferences.KEY_PIXEL_8_ANDROID_17_VIDEO_FIX, true));
				} finally { context.deleteSharedPreferences(name); }
			}
		});
	}
}

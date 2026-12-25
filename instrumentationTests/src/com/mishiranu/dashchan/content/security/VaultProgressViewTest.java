package com.mishiranu.dashchan.content.security;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.R;
import java.text.NumberFormat;
import org.junit.Test;

/** Synthetic screen only. No real credentials or transfer. */
public class VaultProgressViewTest {
	private static boolean contains(View view, String text) {
		if (view.getVisibility() != View.VISIBLE) return false;
		if (view instanceof TextView label) return text.contentEquals(label.getText());
		if (view instanceof ViewGroup group) {
			for (int i = 0; i < group.getChildCount(); i++) if (contains(group.getChildAt(i), text)) return true;
		}
		return false;
	}

	@Test public void bothDirectionsUseAnIsolatedScrollableScreenAndReturnToTheForm() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
			Configuration config = new Configuration(base.getResources().getConfiguration());
			config.fontScale = 2f;
			Context context = new ContextThemeWrapper(base.createConfigurationContext(config),
					android.R.style.Theme_DeviceDefault_NoActionBar) {
				@Override public SharedPreferences getSharedPreferences(String name, int mode) {
					throw new AssertionError("Unexpected preference access");
				}
				@Override public java.io.File getDatabasePath(String name) { throw new AssertionError("No database"); }
				@Override public java.io.File getFilesDir() { throw new AssertionError("No profile files"); }
			};
			FrameLayout parent = new FrameLayout(context);
			View form = new View(context);
			parent.addView(form);
			int width = Math.round(320 * context.getResources().getDisplayMetrics().density);
			int height = Math.round(200 * context.getResources().getDisplayMetrics().density);
			for (boolean decrypt : new boolean[]{true, false}) {
				VaultProgress data = new VaultProgress(decrypt ? VaultProgress.Phase.INSTALL : VaultProgress.Phase.ARCHIVES);
				data.totals(100, decrypt ? -1 : 1000);
				data.read(470);
				data.entries(47, 100);
				VaultProgressView screen = new VaultProgressView(form, data, decrypt, false);
				screen.show();
				parent.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
						View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
				parent.layout(0, 0, width, height);
				assertFalse(screen.allowsMotion());
				assertEquals(View.GONE, form.getVisibility());
				assertTrue(screen.getChildAt(0).getHeight() > height);
				assertTrue(contains(screen, context.getString(decrypt
						? R.string.vault_progress_decrypt : R.string.vault_progress_encrypt)));
				assertTrue(contains(screen, NumberFormat.getPercentInstance(config.getLocales().get(0)).format(.47)));
				screen.dismiss();
				assertEquals(View.VISIBLE, form.getVisibility());
				assertEquals(1, parent.getChildCount());
			}
		});
	}
}

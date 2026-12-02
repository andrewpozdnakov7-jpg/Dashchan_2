package com.mishiranu.dashchan;

import static org.junit.Assert.*;
import android.content.Context;
import android.content.Intent;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.ui.posting.ExperimentalImageEditorActivity;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Run on a disposable test installation; restores the editor preference after checking its default. */
@RunWith(AndroidJUnit4.class)
public class PhotoEditorDistributionSmokeTest {
	@Test public void defaultAndExplicitDisableWorkInBothDistributions() {
		InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
			Object previous = Preferences.PREFERENCES.getAll().get(Preferences.KEY_IMAGE_EDITOR);
			Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
			try {
				Preferences.PREFERENCES.edit().remove(Preferences.KEY_IMAGE_EDITOR).close();
				assertTrue(Preferences.isImageEditorEnabled());
				Intent defaultIntent = ExperimentalImageEditorActivity.createIntent(context, "fixture-hash", "fixture.png", 3);
				assertNotNull(defaultIntent.getComponent());
				assertEquals(ExperimentalImageEditorActivity.class.getName(), defaultIntent.getComponent().getClassName());
				assertEquals("fixture-hash", defaultIntent.getStringExtra("sourceHash"));
				assertEquals("fixture.png", defaultIntent.getStringExtra("sourceName"));
				assertEquals(3, defaultIntent.getIntExtra("attachmentIndex", -1));
				assertNotNull(context.getPackageManager().resolveActivity(defaultIntent, 0));
				Preferences.PREFERENCES.edit().put(Preferences.KEY_IMAGE_EDITOR, false).close();
				assertFalse(Preferences.isImageEditorEnabled());
			} finally {
				if (previous instanceof Boolean) {
					Preferences.PREFERENCES.edit().put(Preferences.KEY_IMAGE_EDITOR, (Boolean) previous).close();
				} else {
					Preferences.PREFERENCES.edit().remove(Preferences.KEY_IMAGE_EDITOR).close();
				}
			}
		});
	}

}

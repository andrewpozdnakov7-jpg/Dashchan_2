package com.mishiranu.dashchan.content.security;

import static org.junit.Assert.*;
import android.content.Context;
import android.util.AtomicFile;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Map;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Disposable XML fixtures only; never calls full reset or accesses real preferences.xml. */
public class PresentationPreferencesFileTest {
	private File directory, file;
	@Before public void prepare() throws Exception {
		Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
		directory = new File(context.getCacheDir(), "retained-prefs-test-" + java.util.UUID.randomUUID());
		assertTrue(directory.mkdir()); file = new File(directory, "fixture.xml");
	}
	@After public void cleanup() throws Exception { PrivacyResetFiles.delete(directory); }
	private void write(String xml) throws Exception {
		try (FileOutputStream out = new FileOutputStream(file)) { out.write(xml.getBytes(StandardCharsets.UTF_8)); }
	}
	private Map<String, Object> read() throws Exception { return PresentationPreferencesFile.read(new AtomicFile(file), key -> true); }
	@Test public void transferWarningFollowsTheOnDiskJournalWithoutOpeningSharedPreferences() throws Exception {
		file = new File(directory, chan.util.DataFile.TRANSFER_PREFERENCES + ".xml");
		assertFalse(PrivacyReset.hasInterruptedTransfers(directory));
		write("<map/>");
		assertFalse(PrivacyReset.hasInterruptedTransfers(directory));
		write("<map><string name=\"rename:content://fixture/1\">temporary</string></map>");
		assertTrue(PrivacyReset.hasInterruptedTransfers(directory));
		write("<map><string name=\"content://fixture/1\">temporary</string></map>");
		assertTrue(PrivacyReset.hasInterruptedTransfers(directory));
		write("<map><broken>");
		assertTrue(PrivacyReset.hasInterruptedTransfers(directory));
		write("<map/>");
		File backup = new File(file.getPath() + ".bak");
		assertTrue(backup.createNewFile());
		assertTrue(PrivacyReset.hasInterruptedTransfers(directory));
		assertTrue(backup.isFile());
	}

	@Test public void secondRetentionUsesNewDiskValuesInTheSameProcessAndDropsPersonalKeys() throws Exception {
		write("<map><string name=\"theme\">A</string><string name=\"video_buttons_layout_v1\">layout-A</string>"
				+ "<string name=\"dvach_password\">private-fixture</string></map>");
		PresentationPreferencesFile.retain(file, PrivacyResetPolicy::keepPreference, Collections.emptyMap());
		assertEquals("A", read().get("theme")); assertFalse(read().containsKey("dvach_password"));
		// Simulate a different, already stopped writer's committed XML; do NOT replace the reset process.
		write("<map><string name=\"theme\">B</string><string name=\"video_buttons_layout_v1\">layout-B</string>"
				+ "<int name=\"text_scale\" value=\"125\"/><string name=\"settings_search_history\">private-fixture</string></map>");
		PresentationPreferencesFile.retain(file, PrivacyResetPolicy::keepPreference, Collections.emptyMap());
		assertEquals("B", read().get("theme")); assertEquals("layout-B", read().get("video_buttons_layout_v1"));
		assertEquals(125, read().get("text_scale")); assertFalse(read().containsKey("settings_search_history"));
	}
	@Test public void resetKeepsRecordingOffAndTheWidePlayerWithoutCarryingPersonalData() throws Exception {
		write("<map><boolean name=\"remember_history\" value=\"false\"/>"
				+ "<boolean name=\"private_browser\" value=\"true\"/><boolean name=\"internal_browser\" value=\"true\"/>"
				+ "<boolean name=\"track_my_posts\" value=\"true\"/><string name=\"video_panel_style_v1\">wide</string>"
				+ "<boolean name=\"data_retention_manual_downloads\" value=\"false\"/>"
				+ "<string name=\"data_retention_media_thumbnails\">memory_only</string>"
				+ "<boolean name=\"data_retention_media_thumbnails_old_cache\" value=\"true\"/>"
				+ "<string name=\"data_retention_history\">1_hour</string>"
				+ "<string name=\"data_retention_threads\">private-fixture</string>"
				+ "<string name=\"experimental_compact_dialogs\">bad-type</string>"
				+ "<string name=\"attachment_gallery_last_album\">private-fixture</string>"
				+ "<string name=\"saved_last_video_position\">private-fixture</string></map>");
		for (int pass = 0; pass < 2; pass++) {
			PresentationPreferencesFile.retainProfile(file, Collections.singletonMap("track_my_posts", false));
			Map<String, Object> values = read();
			assertEquals(8, values.size());
			assertEquals(false, values.get("remember_history"));
			assertEquals(true, values.get("private_browser"));
			assertEquals(true, values.get("internal_browser"));
			assertEquals(false, values.get("track_my_posts"));
			assertEquals("wide", values.get("video_panel_style_v1"));
			assertEquals(false, values.get("data_retention_manual_downloads"));
			assertEquals("memory_only", values.get("data_retention_media_thumbnails"));
			assertEquals("1_hour", values.get("data_retention_history"));
		}
	}

	@Test public void supportedTypesEscapingAndForcedTrackingOffRoundTrip() throws Exception {
		write("<map><string name=\"theme\">A &amp; B &lt;fixture&gt;</string><boolean name=\"flag\" value=\"true\"/>"
				+ "<int name=\"number\" value=\"42\"/><long name=\"long\" value=\"12345678901\"/>"
				+ "<float name=\"float\" value=\"1.25\"/><set name=\"set\"><string>one</string><string>two</string></set></map>");
		PresentationPreferencesFile.retain(file, key -> true, Collections.singletonMap("flag", false));
		Map<String, Object> values = read();
		assertEquals("A & B <fixture>", values.get("theme")); assertEquals(false, values.get("flag"));
		assertEquals(42, values.get("number")); assertEquals(12345678901L, values.get("long"));
		assertEquals(1.25f, values.get("float"));
		assertEquals(new java.util.HashSet<>(java.util.Arrays.asList("one", "two")), values.get("set"));
	}
	@Test public void invalidSourceFailsBeforeAnyReplacement() throws Exception {
		write("<map><string name=\"theme\">unfinished");
		byte[] before = new AtomicFile(file).readFully();
		try { PresentationPreferencesFile.retain(file, key -> true, Collections.emptyMap()); fail("Bad XML accepted"); }
		catch (IOException expected) {}
		assertArrayEquals(before, new AtomicFile(file).readFully());
	}
	@Test public void declarationsAreRejectedWithoutReplacingTheFile() throws Exception {
		write("<!DOCTYPE map [<!ENTITY fixture 'test'>]><map><string name=\"theme\">&fixture;</string></map>");
		byte[] before = new AtomicFile(file).readFully();
		try { PresentationPreferencesFile.retain(file, key -> true, Collections.emptyMap()); fail("DTD accepted"); }
		catch (IOException expected) {}
		assertArrayEquals(before, new AtomicFile(file).readFully());
	}
	@Test public void startupNoticeCounterAlsoUsesTheFreshDiskSnapshot() throws Exception {
		write("<map><int name=\"material3-acknowledgements\" value=\"1\"/></map>");
		PresentationPreferencesFile.retain(file, "material3-acknowledgements"::equals, Collections.emptyMap());
		write("<map><int name=\"material3-acknowledgements\" value=\"3\"/><string name=\"private\">fixture</string></map>");
		PresentationPreferencesFile.retain(file, "material3-acknowledgements"::equals, Collections.emptyMap());
		assertEquals(3, read().get("material3-acknowledgements")); assertEquals(1, read().size());
	}
}

package com.mishiranu.dashchan.content;

import static org.junit.Assert.*;
import com.mishiranu.dashchan.content.DataRetention.Category;
import com.mishiranu.dashchan.content.DataRetention.Mode;
import org.junit.Test;

public class DataRetentionTest {
	@Test public void fiveMinutesAreMeasuredFromTheStoredTimestamp() {
		long created = 1_000_000L;
		assertFalse(Mode.FIVE_MINUTES.isExpired(created, created + 299_999L));
		assertTrue(Mode.FIVE_MINUTES.isExpired(created, created + 300_000L));
		assertTrue(Mode.FIVE_MINUTES.isExpired(0L, created));
		assertTrue(Mode.FIVE_MINUTES.isExpired(created + 1L, created));
		assertFalse(Mode.DEFAULT.isExpired(1L, created + 300_000L));
	}

	@Test public void reportCopyCannotRestartOriginalRetentionDeadline() {
		long original = 1000000L;
		long copy = original + 240000L;
		assertEquals(original + 300000L, DiagnosticShareStore.boundedDeadline(
				Mode.FIVE_MINUTES, original, copy, 3600000L));
		assertEquals(copy + 600000L, DiagnosticShareStore.boundedDeadline(
				Mode.ONE_DAY, original, copy, 600000L));
		assertEquals(copy + 3600000L, DiagnosticShareStore.boundedDeadline(
				Mode.DEFAULT, original, copy, 3600000L));
	}

	@Test public void defaultAndUnknownPreferencesPreserveExistingPolicy() {
		assertEquals(Mode.DEFAULT, DataRetention.resolve(Category.TRANSLATIONS, null, true));
		assertEquals(Mode.DEFAULT, DataRetention.resolve(Category.MEDIA_THUMBNAILS, "unknown", true));
		assertEquals(Mode.FIFTEEN_MINUTES, DataRetention.resolve(Category.ATTACHMENT_THUMBNAILS,
				"15_minutes", true));
	}

	@Test public void existingHistorySwitchRemainsAuthoritative() {
		assertEquals(Mode.DISABLED, DataRetention.resolve(Category.HISTORY, "1_hour", false));
		assertEquals(Mode.ONE_HOUR, DataRetention.resolve(Category.HISTORY, "1_hour", true));
		assertEquals(Mode.DEFAULT, DataRetention.resolve(Category.HISTORY, "memory_only", true));
	}

	@Test public void diskOnlyStoresOfferExpirationWithoutMemoryOnly() {
		assertFalse(Category.MEDIA.supports(Mode.MEMORY_ONLY));
		assertTrue(Category.THREADS.supports(Mode.FIVE_MINUTES));
		assertTrue(Category.MEDIA.supports(Mode.FIVE_MINUTES));
		assertTrue(Category.DIAGNOSTICS.supports(Mode.FIVE_MINUTES));
		assertFalse(Category.THREADS.supports(Mode.MEMORY_ONLY));
		assertFalse(Category.DIAGNOSTICS.supports(Mode.MEMORY_ONLY));
		assertEquals(Mode.DEFAULT, DataRetention.resolve(Category.MEDIA, "memory_only", true));
		assertTrue(Category.TRANSLATIONS.supports(Mode.MEMORY_ONLY));
		assertFalse(Mode.MEMORY_ONLY.usesDisk());
	}
	@Test public void disablingNewVisitsDoesNotDisableTransferOfExistingHistory() throws Exception {
		var policy = DataRetention.vaultTransferPolicy(java.util.Map.of(
				"remember_history", false, "data_retention_history", "5_minutes"));
		assertFalse(policy.recordsHistory());
		assertTrue(policy.history().usesDisk());
		assertFalse(policy.history().isExpired(1L, 400_000L));
	}

	@Test public void savedTransferPolicyRoundTripsAndUsesOriginalMediaAge() throws Exception {
		var policy = DataRetention.vaultTransferPolicy(java.util.Map.of(
				"data_retention_media", "5_minutes", "data_retention_history", "1_hour",
				"data_retention_attachment_thumbnails", "memory_only",
				"data_retention_attachment_thumbnails_old_cache", true));
		java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
		policy.write(new java.io.DataOutputStream(bytes));
		var recovered = DataRetention.VaultTransferPolicy.read(
				new java.io.DataInputStream(new java.io.ByteArrayInputStream(bytes.toByteArray())));
		assertEquals(policy, recovered);
		assertTrue(recovered.recordsHistory());
		assertEquals(Mode.ONE_HOUR, recovered.history());
		assertTrue(recovered.allowsCache(Category.MEDIA, 1_000L, 300_999L));
		assertFalse(recovered.allowsCache(Category.MEDIA, 1_000L, 301_000L));
		assertTrue(recovered.allowsCache(Category.ATTACHMENT_THUMBNAILS, 1_000L, 301_000L));
		assertThrows(java.io.IOException.class, () -> DataRetention.vaultTransferPolicy(
				java.util.Map.of("data_retention_media", "invalid")));
	}
}

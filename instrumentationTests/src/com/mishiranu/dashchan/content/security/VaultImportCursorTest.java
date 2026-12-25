package com.mishiranu.dashchan.content.security;

import static org.junit.Assert.*;
import android.database.MatrixCursor;
import android.os.Bundle;
import android.provider.DocumentsContract;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import java.io.IOException;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class VaultImportCursorTest {
	private static void rejected(MatrixCursor cursor) {
		try { VaultImport.checkCursor(cursor); fail("Provider result must be rejected"); }
		catch (IOException expected) {}
	}
	@Test public void emptyIsDifferentFromUnavailableOrIncomplete() throws IOException {
		rejected(null);
		Bundle extras = new Bundle();
		try (MatrixCursor cursor = new MatrixCursor(new String[]{"id"}) {
			@Override public Bundle getExtras() { return extras; }
		}) {
			VaultImport.checkCursor(cursor);
			assertEquals(0, cursor.getCount());
			extras.putBoolean(DocumentsContract.EXTRA_LOADING, true);
			rejected(cursor);
			cursor.addRow(new Object[]{"partial"});
			rejected(cursor);
			extras.clear();
			extras.putBoolean(DocumentsContract.EXTRA_ERROR, false);
			VaultImport.checkCursor(cursor);
			extras.putBoolean(DocumentsContract.EXTRA_ERROR, true);
			rejected(cursor);
			extras.putString(DocumentsContract.EXTRA_ERROR, "I/O");
			rejected(cursor);
		}
	}
}

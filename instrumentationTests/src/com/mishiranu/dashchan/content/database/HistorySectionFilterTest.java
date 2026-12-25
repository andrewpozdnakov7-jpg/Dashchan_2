package com.mishiranu.dashchan.content.database;

import static org.junit.Assert.*;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.CancellationSignal;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import com.mishiranu.dashchan.content.database.HistoryDatabase.Board;
import com.mishiranu.dashchan.content.database.HistoryDatabase.HistoryItem;
import com.mishiranu.dashchan.content.database.VaultHistory.Visit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Production selection predicates against an isolated SQLite database; no user history is touched. */
@RunWith(AndroidJUnit4.class)
public class HistorySectionFilterTest {
	private SQLiteDatabase database() {
		SQLiteDatabase db = SQLiteDatabase.create(null);
		new HistoryDatabase(null).create(db);
		return db;
	}

	private void insert(SQLiteDatabase db, String site, String board, String thread, String title, long time) {
		ContentValues values = new ContentValues();
		values.put("chan_name", site);
		values.put("board_name", board);
		values.put("thread_number", thread);
		values.put("title", title);
		values.put("time", time);
		db.insertOrThrow("history", null, values);
	}

	private List<String> find(SQLiteDatabase db, String site, String query, Collection<Board> boards) {
		Expression.Filter filter = HistoryDatabase.buildHistoryFilter(site, query, boards);
		ArrayList<String> result = new ArrayList<>();
		try (Cursor cursor = db.query("history", new String[]{"thread_number"}, filter.value,
				filter.args, null, null, "time DESC")) {
			while (cursor.moveToNext()) result.add(cursor.getString(0));
		}
		return result;
	}

	@Test public void sameSectionCodeOnDifferentSitesDoesNotLeakIntoSelection() {
		try (SQLiteDatabase db = database()) {
			insert(db, "one", "b", "1", "first", 1);
			insert(db, "two", "b", "2", "second", 2);
			assertEquals(Collections.singletonList("1"), find(db, null, null,
					Collections.singletonList(new Board("one", "b"))));
		}
	}

	@Test public void multipleSectionsCombineWithTextAndOuterSiteScope() {
		try (SQLiteDatabase db = database()) {
			insert(db, "one", "mobi", "1", "phone", 1);
			insert(db, "one", "tech", "2", "phone news", 2);
			insert(db, "one", "b", "3", "phone", 3);
			insert(db, "two", "mobi", "4", "phone", 4);
			insert(db, "one", "tech", "5", "unrelated", 5);
			List<Board> selected = Arrays.asList(new Board("one", "mobi"), new Board("one", "tech"),
					new Board("two", "mobi"));
			assertEquals(Arrays.asList("4", "2", "1"), find(db, null, "phone", selected));
			assertEquals(Arrays.asList("2", "1"), find(db, "one", "phone", selected));
		}
	}

	@Test public void emptySelectionRestoresAllSectionsInNewestFirstOrder() {
		try (SQLiteDatabase db = database()) {
			insert(db, "one", "b", "1", "first", 1);
			insert(db, "two", "tech", "2", "second", 2);
			assertEquals(Arrays.asList("2", "1"), find(db, null, "", Collections.emptyList()));
			assertEquals(Collections.singletonList("1"), find(db, "one", null, Collections.emptyList()));
			assertTrue(find(db, null, null, Collections.singletonList(new Board("one", "gone"))).isEmpty());
		}
	}

	@Test public void thousandsOfSelectionsAndSqlMetacharactersRemainExact() {
		try (SQLiteDatabase db = database()) {
			String special = "x') OR 1=1 --";
			insert(db, "site'one", special, "1", "title", 1);
			insert(db, "site'one", "other", "2", "title", 2);
			ArrayList<Board> selected = new ArrayList<>();
			for (int i = 0; i < 2000; i++) selected.add(new Board("site'one", "board" + i));
			selected.add(new Board("site'one", special));
			assertEquals(Collections.singletonList("1"), find(db, null, null, selected));
		}
	}

	@Test public void sectionIdentityNormalizesAnAbsentBoardButKeepsSitesDistinct() {
		assertEquals(new Board("one", ""), new Board("one", null));
		assertEquals(new Board("one", "b").hashCode(), new Board("one", "b").hashCode());
		assertNotEquals(new Board("one", "b"), new Board("two", "b"));
	}

	@Test public void protectedHistoryMatchesLegacySearchAndSectionScope() {
		List<Visit> visits = Arrays.asList(new Visit(1, "one", "mobi", "1", 10, "Phone"),
				new Visit(2, "one", "mobi", "2", 30, "phone news"),
				new Visit(3, "one", "tech", "3", 40, "phone"),
				new Visit(4, "two", "mobi", "4", 50, "phone"),
				new Visit(5, "one", "mobi", "5", 60, null));
		List<Board> selected = Arrays.asList(new Board("one", "mobi"), new Board("two", "mobi"));
		try (SQLiteDatabase db = database();
				var protectedRows = HistoryDatabase.protectedCursor(visits, "one", "PH_NE", selected,
						new CancellationSignal())) {
			for (Visit visit : visits) {
				insert(db, visit.site(), visit.board(), visit.thread(), visit.title(), visit.time());
			}
			ArrayList<String> actual = new ArrayList<>();
			while (protectedRows.moveToNext()) actual.add(new HistoryItem().update(protectedRows).threadNumber);
			assertEquals(Arrays.asList("2", "1"), actual);
			assertEquals(find(db, "one", "PH_NE", selected), actual);
			assertEquals(Arrays.asList(new Board("one", "mobi"), new Board("one", "tech")), protectedRows.boards);
		}
	}

	@Test public void protectedTitleMatchingUsesSqliteWildcardAndCaseRules() {
		String[] titles = {"a\nb", "Телефон", "Ёж", "phone", "x😀y", "x%y", "literal [a]", "", null};
		String[] queries = {"a_b", "телефон", "ТЕЛ%", "ёж", "P%NE", "x_y", "x%%y", "[a]", "_", "missing"};
		ArrayList<Visit> visits = new ArrayList<>();
		try (SQLiteDatabase db = database()) {
			for (int i = 0; i < titles.length; i++) {
				String thread = Integer.toString(i + 1);
				insert(db, "one", "b", thread, titles[i], i + 1);
				visits.add(new Visit(i + 1, "one", "b", thread, i + 1, titles[i]));
			}
			for (String query : queries) {
				try (var protectedRows = HistoryDatabase.protectedCursor(visits, "one", query,
						Collections.emptyList(), new CancellationSignal())) {
					ArrayList<String> actual = new ArrayList<>();
					while (protectedRows.moveToNext()) actual.add(new HistoryItem().update(protectedRows).threadNumber);
					assertEquals(query, find(db, "one", query, Collections.emptyList()), actual);
				}
			}
		}
	}
}

package com.mishiranu.dashchan.content.storage;

import static org.junit.Assert.*;
import chan.text.JsonSerial;
import com.mishiranu.dashchan.content.storage.FavoriteFolders.Folder;
import com.mishiranu.dashchan.content.storage.FavoritesStorage.FavoriteItem;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

/** Pure model tests. Never start the live storage singleton. */
public class FavoriteFoldersTest {
	private final FavoriteFolders folders = new FavoriteFolders();

	private static FavoriteItem item(String board, String number) {
		return new FavoriteItem("dvach", board, number, "custom", true, true);
	}

	@Test public void existingThreadsAreUnfiledAndUnknownFiltersShowAll() {
		FavoriteItem old = item("b", "7");
		assertTrue(FavoriteFolders.matches(null, old.getFolderId()));
		assertTrue(FavoriteFolders.matches(FavoriteFolders.UNFILED, old.getFolderId()));
		assertNull(folders.validFilter("no-such-folder"));
		assertEquals("", folders.validFilter(""));
		Folder folder = folders.create("Ремонт");
		assertFalse(FavoriteFolders.matches(folder.id, old.getFolderId()));
	}

	@Test public void creationAndRenameAreTrimmedUniqueAndStable() {
		Folder a = folders.create(" Ремонт ");
		assertEquals("Ремонт", a.name);
		assertNull(folders.create(" ремонТ "));
		assertNull(folders.create(" \n\t "));
		assertNull(folders.create("x".repeat(81)));
		Folder b = folders.create("ЗОЖ");
		assertFalse(folders.rename(a.id, "зож"));
		assertTrue(folders.rename(a.id, "Кухня"));
		assertEquals(a.id, folders.list().get(0).id);
		assertEquals("Кухня", folders.get(a.id).name);
		assertFalse(folders.shift(a.id, -1));
		assertTrue(folders.shift(b.id, -1));
		assertEquals(b.id, folders.list().get(0).id);
		assertFalse(folders.shift(a.id, 1));
	}

	@Test public void bulkMove257PreservesIdentityOrderTitleAndWatcherFlags() {
		Folder folder = folders.create("Ремонт");
		ArrayList<FavoriteItem> items = new ArrayList<>();
		for (int i = 0; i < 257; i++) {
			FavoriteItem row = item("b", Integer.toString(i + 1));
			row.watcherEnabled = i % 2 == 0;
			items.add(row);
		}
		List<FavoriteItem> original = new ArrayList<>(items);
		assertEquals(257, folders.move(items, folder.id, f -> true));
		assertEquals(0, folders.move(items, folder.id, f -> true));
		assertEquals(0, folders.move(items, "stale", f -> true));
		for (int i = 0; i < items.size(); i++) {
			FavoriteItem row = items.get(i);
			assertSame(original.get(i), row);
			assertEquals(folder.id, row.getFolderId());
			assertEquals(i % 2 == 0, row.watcherEnabled);
			assertEquals("custom", row.title);
			assertTrue(row.modifiedTitle);
		}
		assertEquals(1, folders.move(items.subList(1, 2), null, f -> true));
		assertNull(items.get(1).getFolderId());
		assertEquals(folder.id, items.get(0).getFolderId());
	}

	@Test public void sameNumberOnOtherBoardsAndReaddedItemsAreIndependent() {
		Folder folder = folders.create("A");
		FavoriteItem a = item("b", "123"), b = item("mobi", "123"), stale = item("b", "123");
		FavoriteItem board = item("b", null);
		FavoriteItem other = new FavoriteItem("other", "b", "123");
		assertEquals(1, folders.move(Arrays.asList(a, a, board, stale), folder.id, f -> f != stale));
		assertNull(board.getFolderId());
		assertNull(b.getFolderId());
		assertNull(stale.getFolderId());
		assertNull(other.getFolderId());
		assertEquals(folder.id, a.getFolderId());
	}

	@Test public void deletingAReleasesOnlyItsThreadsAndInvalidatesItsFilter() {
		Folder a = folders.create("A"), b = folders.create("B");
		FavoriteItem x = item("b", "1"), y = item("b", "2");
		List<FavoriteItem> items = Arrays.asList(x, y);
		folders.move(items, a.id, f -> true);
		folders.move(items, b.id, f -> f == y);
		FavoriteItem detached = new FavoriteItem(x);
		assertTrue(folders.delete(a.id, items));
		assertEquals(2, items.size());
		assertNull(x.getFolderId());
		assertEquals(b.id, y.getFolderId());
		assertNull(folders.validFilter(a.id));
		assertEquals(a.id, detached.getFolderId());
		folders.repair(detached);
		assertNull(detached.getFolderId());
		assertTrue(x.watcherEnabled && x.modifiedTitle);
	}

	@Test public void filteredDragNeverDisplacesRowsInAnotherFolder() {
		Folder a = folders.create("A");
		FavoriteItem x = item("b", "1"), y = item("b", "2"), z = item("b", "3");
		List<FavoriteItem> items = Arrays.asList(x, y, z);
		folders.move(items, a.id, f -> f != y);
		assertFalse(FavoriteFolders.reorder(items, Arrays.asList(x, y)));
		assertFalse(FavoriteFolders.reorder(items, Arrays.asList(x, x)));
		assertTrue(FavoriteFolders.reorder(items, Arrays.asList(z, x)));
		assertEquals(Arrays.asList(z, y, x), items);
	}

	@Test public void catalogRoundTripPreservesEmptyFoldersAndDetachedNames() throws Exception {
		Folder first = folders.create("Кухня \"А\""), second = folders.create("Empty");
		folders.shift(second.id, -1);
		List<Folder> snapshot = folders.list();
		folders.rename(first.id, "Renamed");
		folders.delete(second.id, new ArrayList<>());
		FavoriteFolders copy = new FavoriteFolders();
		try (JsonSerial.Writer writer = JsonSerial.writer()) {
			FavoriteFolders.write(writer, snapshot);
			try (JsonSerial.Reader reader = JsonSerial.reader(writer.build())) {
				copy.read(reader);
			}
		}
		assertEquals(2, copy.list().size());
		assertEquals(second.id, copy.list().get(0).id);
		assertEquals("Кухня \"А\"", copy.get(first.id).name);
	}

	@Test public void malformedOptionalRecordsCannotReplaceAValidId() throws Exception {
		String data = "[false,{}, {\"id\":\"a\",\"name\":\"OK\",\"extra\":[1]},"
				+ "{\"id\":\"a\",\"name\":\"other\"},{\"id\":\"b\",\"name\":{}}]";
		try (JsonSerial.Reader reader = JsonSerial.reader(data.getBytes(StandardCharsets.UTF_8))) {
			folders.read(reader);
		}
		assertEquals(1, folders.list().size());
		assertEquals("OK", folders.get("a").name);
	}
}

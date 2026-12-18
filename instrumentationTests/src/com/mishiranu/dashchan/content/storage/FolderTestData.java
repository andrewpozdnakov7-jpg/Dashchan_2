package com.mishiranu.dashchan.content.storage;

import com.mishiranu.dashchan.content.storage.FavoritesStorage.FavoriteItem;
import java.util.Arrays;
import java.util.List;

/** Test-only access to the isolated package-private mutators. */
public final class FolderTestData {
	public final FavoriteFolders folders = new FavoriteFolders();
	public final String kitchen = folders.create("Ремонт").id;
	public final String empty = folders.create("ЗОЖ").id;
	public final List<FavoriteItem> items = Arrays.asList(new FavoriteItem("dvach", "b", "1"),
			new FavoriteItem("dvach", "b", "2"), new FavoriteItem("dvach", "mobi", "1"),
			new FavoriteItem("dvach", "b", "gone"));

	public FolderTestData() {
		folders.move(items, kitchen, item -> !"mobi".equals(item.boardName));
	}

	public void deleteKitchen() {
		folders.delete(kitchen, items);
	}
}

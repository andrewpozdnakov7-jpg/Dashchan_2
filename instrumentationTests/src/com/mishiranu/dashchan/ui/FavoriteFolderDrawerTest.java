package com.mishiranu.dashchan.ui;

import static org.junit.Assert.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.storage.FavoriteFolders;
import com.mishiranu.dashchan.content.storage.FavoritesStorage.FavoriteItem;
import com.mishiranu.dashchan.content.storage.FolderTestData;
import com.mishiranu.dashchan.ui.DrawerContentController.ListItem;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class FavoriteFolderDrawerTest {
	private final FolderTestData data = new FolderTestData();
	private final DrawerContentController model = new DrawerContentController(
			InstrumentationRegistry.getInstrumentation().getTargetContext(), () -> "dvach", null,
			item -> "gone".equals(item.threadNumber), item -> "2".equals(item.threadNumber));

	private void display(String filter) {
		model.favoriteFoldersEnabled = true;
		model.folderFilter = filter;
		model.favoritesGroupedByBoard = true;
		model.favoritesUnreadFirst = true;
		model.updateListFavorites(Collections.singletonList(new FavoriteItem("dvach", "b", null)),
				data.items, true, false, data.folders);
	}

	private static List<String> rows(List<ListItem> snapshot) {
		List<String> result = new ArrayList<>();
		for (ListItem item : snapshot) if (item.type == ListItem.Type.FAVORITE) {
			result.add(item.boardName + "/" + item.threadNumber);
		}
		return result;
	}

	@Test public void filterPrecedesGroupingAndSelectionButPreservesCountAndBoards() {
		display(data.kitchen);
		assertEquals(3, model.totalThreadCount());
		assertEquals(2, model.getVisibleFavoriteThreadCount());
		assertEquals(Arrays.asList("b/1", "b/2", "b/null"), rows(model.favorites));
		assertEquals(Arrays.asList("b/2", "b/1", "b/null"), rows(model.displayedFavorites));
		assertEquals(Integer.valueOf(1), model.folderCounts().get(FavoriteFolders.UNFILED));
		assertEquals(ListItem.Type.FOLDER_FILTER, model.displayedFavorites.get(1).type);
		assertEquals(2, model.displayedFavorites.get(1).badgeCount);
		assertEquals("Ремонт", model.displayedFavorites.get(1).title);
		assertTrue(model.removeFavoriteThreadFromList("dvach", "mobi", "1", false));
		assertEquals(2, model.totalThreadCount());
		assertEquals(2, model.getVisibleFavoriteThreadCount());
	}

	@Test public void emptyFolderStillHasResetAndDeleteFallsBackToAll() {
		display(data.empty);
		assertEquals(ListItem.Type.FOLDER_FILTER, model.displayedFavorites.get(1).type);
		assertEquals(0, model.displayedFavorites.get(1).badgeCount);
		assertEquals(Collections.singletonList("b/null"), rows(model.favorites));
		display(data.kitchen);
		data.deleteKitchen();
		display(model.folderFilter);
		assertNull(model.folderFilter);
		assertEquals(3, model.getVisibleFavoriteThreadCount());
		display(FavoriteFolders.UNFILED);
		assertEquals(3, model.getVisibleFavoriteThreadCount());
	}

	@Test public void emptyCatalogKeepsFolderPickerAndActiveFilter() {
		model.favoriteFoldersEnabled = true;
		model.folderFilter = data.empty;
		model.updateListFavorites(Collections.emptyList(), Collections.emptyList(), true, false, data.folders);
		assertEquals(data.empty, model.folderFilter);
		assertEquals(0, model.totalThreadCount());
		assertEquals(ListItem.Type.FOLDER_FILTER, model.displayedFavorites.get(1).type);
		assertEquals(0, model.displayedFavorites.get(1).badgeCount);
	}

	@Test public void selectionExpandsGroupsTemporarilyAndCollapseHidesChip() {
		model.collapsedFavoriteBoardGroups.add(Preferences.favoriteBoardGroupKey("dvach", "b"));
		display(data.kitchen);
		assertEquals(Collections.singletonList("b/null"), rows(model.displayedFavorites));
		model.expandGroupsForSelection = true;
		model.updateDisplayedFavorites(false);
		assertEquals(3, rows(model.displayedFavorites).size());
		model.expandGroupsForSelection = false;
		model.updateDisplayedFavorites(true);
		for (ListItem item : model.displayedFavorites) assertNotEquals(ListItem.Type.FOLDER_FILTER, item.type);
		model.updateDisplayedFavorites(false);
		assertEquals(Collections.singletonList("b/null"), rows(model.displayedFavorites));
	}

	@Test public void offRestoresFlatListAndDoesNotMutateAssignments() {
		display(FavoriteFolders.UNFILED);
		assertEquals(Arrays.asList("mobi/1", "b/null"), rows(model.favorites));
		model.favoriteFoldersEnabled = false;
		model.updateListFavorites(Collections.emptyList(), data.items, true, false, data.folders);
		assertNull(model.folderFilter);
		assertEquals(3, model.getVisibleFavoriteThreadCount());
		for (ListItem item : model.displayedFavorites) assertNotEquals(ListItem.Type.FOLDER_FILTER, item.type);
		display(data.kitchen);
		assertEquals(2, model.getVisibleFavoriteThreadCount());
	}
}

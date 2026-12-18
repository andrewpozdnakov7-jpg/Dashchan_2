package com.mishiranu.dashchan.content.storage;

import chan.text.JsonSerial;
import chan.text.ParseException;
import com.mishiranu.dashchan.content.storage.FavoritesStorage.FavoriteItem;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/** Ordered, flat folders. Only FavoritesStorage mutates a live catalog, on the model thread. */
public final class FavoriteFolders {
	// null is the "All" filter. The empty string is a filter only, never persisted as a folder ID.
	public static final String UNFILED = "";

	public static final class Folder {
		public final String id, name;

		private Folder(String id, String name) {
			this.id = id;
			this.name = name;
		}
	}

	private final LinkedHashMap<String, Folder> folders = new LinkedHashMap<>();

	FavoriteFolders() {}

	public List<Folder> list() {
		return new ArrayList<>(folders.values());
	}

	public Folder get(String id) {
		return folders.get(id);
	}

	public String validFilter(String filter) {
		return UNFILED.equals(filter) || folders.containsKey(filter) ? filter : null;
	}

	public static boolean matches(String filter, String folderId) {
		return filter == null || filter.equals(folderId != null ? folderId : UNFILED);
	}

	public static String cleanName(String name) {
		return name == null ? "" : name.replace('\r', ' ').replace('\n', ' ')
				.replace('\t', ' ').replace('\u00a0', ' ').replace('\u3000', ' ').trim();
	}

	public boolean canName(String id, String name) {
		String clean = cleanName(name);
		if (clean.isEmpty() || clean.length() > 80) return false;
		for (Folder folder : folders.values()) {
			if (!folder.id.equals(id) && folder.name.equalsIgnoreCase(clean)) return false;
		}
		return true;
	}

	Folder create(String name) {
		if (!canName(null, name)) return null;
		Folder folder = new Folder(UUID.randomUUID().toString(), cleanName(name));
		folders.put(folder.id, folder);
		return folder;
	}

	boolean rename(String id, String name) {
		if (!folders.containsKey(id) || !canName(id, name)) return false;
		folders.put(id, new Folder(id, cleanName(name)));
		return true;
	}

	boolean shift(String id, int step) {
		if (!folders.containsKey(id) || (step != -1 && step != 1)) return false;
		List<Folder> ordered = list();
		int index = ordered.indexOf(get(id));
		int to = index + step;
		if (to < 0 || to >= ordered.size()) return false;
		Collections.swap(ordered, index, to);
		folders.clear();
		for (Folder folder : ordered) folders.put(folder.id, folder);
		return true;
	}

	boolean delete(String id, Collection<FavoriteItem> items) {
		if (folders.remove(id) == null) return false;
		for (FavoriteItem item : items) {
			if (id.equals(item.folderId)) item.folderId = null;
		}
		return true;
	}

	void repair(FavoriteItem item) {
		if (item.threadNumber == null || !folders.containsKey(item.folderId)) item.folderId = null;
	}

	int move(Collection<FavoriteItem> selected, String destination, Predicate<FavoriteItem> current) {
		if (destination != null && !folders.containsKey(destination)) return 0;
		int changed = 0;
		for (FavoriteItem item : selected) {
			if (item.threadNumber != null && !Objects.equals(item.folderId, destination) && current.test(item)) {
				item.folderId = destination;
				changed++;
			}
		}
		return changed;
	}

	static boolean reorder(List<FavoriteItem> all, List<FavoriteItem> order) {
		if (order.size() < 2) return false;
		FavoriteItem first = order.get(0);
		HashSet<FavoriteItem> slots = new HashSet<>();
		for (FavoriteItem item : order) {
			if (item.threadNumber == null || !Objects.equals(first.chanName, item.chanName)
					|| !Objects.equals(first.folderId, item.folderId) || !slots.add(item)) return false;
		}
		ArrayList<Integer> positions = new ArrayList<>(order.size());
		for (int i = 0; i < all.size(); i++) {
			if (slots.contains(all.get(i))) positions.add(i);
		}
		if (positions.size() != order.size()) return false;
		for (int i = 0; i < order.size(); i++) all.set(positions.get(i), order.get(i));
		return true;
	}

	static String readScalar(JsonSerial.Reader reader) throws IOException, ParseException {
		if (reader.valueType() == JsonSerial.ValueType.SCALAR) return reader.nextString();
		reader.skip();
		return null;
	}

	void read(JsonSerial.Reader reader) throws IOException, ParseException {
		if (reader.valueType() != JsonSerial.ValueType.ARRAY) {
			reader.skip();
			return;
		}
		reader.startArray();
		while (!reader.endStruct()) {
			if (reader.valueType() != JsonSerial.ValueType.OBJECT) {
				reader.skip();
				continue;
			}
			String id = null, name = null;
			reader.startObject();
			while (!reader.endStruct()) {
				switch (reader.nextName()) {
					case "id": id = readScalar(reader); break;
					case "name": name = readScalar(reader); break;
					default: reader.skip();
				}
			}
			name = cleanName(name);
			if (id != null && !id.trim().isEmpty() && !name.isEmpty() && !folders.containsKey(id)) {
				folders.put(id, new Folder(id, name));
			}
		}
	}

	static void write(JsonSerial.Writer writer, List<Folder> snapshot) throws IOException {
		writer.startArray();
		for (Folder folder : snapshot) {
			writer.startObject();
			writer.name("id");
			writer.value(folder.id);
			writer.name("name");
			writer.value(folder.name);
			writer.endObject();
		}
		writer.endArray();
	}
}

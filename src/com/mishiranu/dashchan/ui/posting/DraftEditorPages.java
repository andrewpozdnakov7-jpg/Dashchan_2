package com.mishiranu.dashchan.ui.posting;

import android.content.Intent;
import android.os.Bundle;
import com.mishiranu.dashchan.ui.posting.photo.PhotoEditorContract;
import com.mishiranu.dashchan.util.AndroidUtils;
import com.mishiranu.dashchan.ui.posting.photo.PhotoEditorSessionFiles;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.UUID;

/** The posting editor owns the page order. A picker or a standalone edit has one page. */
final class DraftEditorPages {
    static final String INPUT = "draftEditorPages", RESULTS = "draftEditorResults";
    private static final String POSITION = "draftEditorPosition", FLAGS = "draftEditorFlags";
    private static final int DIRTY = 1, ANIMATED = 2, SESSION = 4;
    // A replacement Activity must read only after the previous instance has flushed its snapshots.
    // Keep this queue for precisely as long as an Activity or its queued cleanup owns the session.
    private static final HashMap<String, SessionWorker> workers = new HashMap<>();
    private static final class SessionWorker {
        final ExecutorService executor = Executors.newSingleThreadExecutor(r -> new Thread(r, "PhotoEditorWorker"));
        int owners;
    }

    final String seed;
    final ArrayList<Page> all = new ArrayList<>();
    int position;

    static final class Page {
        final Intent input;
        final File directory;
        final String hash, name;
        final int index;
        boolean dirty, animated, saved;

        Page(Intent input, File root, String key) {
            this.input = input;
            directory = new File(root, key);
            hash = input.getStringExtra(ExperimentalImageEditorActivity.EXTRA_SOURCE_HASH);
            name = input.getStringExtra(ExperimentalImageEditorActivity.EXTRA_SOURCE_NAME);
            index = input.getIntExtra(ExperimentalImageEditorActivity.EXTRA_ATTACHMENT_INDEX, -1);
        }
    }

    DraftEditorPages(Intent launch, File root, String seed, Bundle state) {
        this.seed = seed;
        ArrayList<Bundle> list = AndroidUtils.getParcelableArrayListExtra(launch, INPUT, Bundle.class);
        String selected = launch.getStringExtra(PhotoEditorContract.ID);
        String request = launch.getStringExtra(PhotoEditorContract.REQUEST);
        if (list != null && list.size() > 1 && selected != null && request != null) {
            HashSet<String> ids = new HashSet<>();
            for (Bundle item : list) {
                String id = item != null ? item.getString(PhotoEditorContract.ID) : null;
                if (id == null || !ids.add(id) || !request.equals(item.getString(PhotoEditorContract.REQUEST))) break;
                String key = UUID.nameUUIDFromBytes((seed + "/" + id).getBytes(StandardCharsets.UTF_8))
                        .toString().replace("-", "");
                Page page = new Page(new Intent().replaceExtras(item), root, key);
                if (page.hash == null || page.name == null || page.index < 0 || PhotoEditorContract.read(page.input) == null) break;
                if (selected.equals(id)) position = all.size();
                all.add(page);
            }
            if (all.size() != list.size() || !ids.contains(selected)) all.clear();
        }
        if (all.isEmpty()) {
            position = 0;
            all.add(new Page(launch, root, seed));
        }
        if (state != null && all.size() > 1) {
            int active = state.getInt(POSITION, position);
            int[] flags = state.getIntArray(FLAGS);
            if (active >= 0 && active < all.size() && flags != null && flags.length == all.size()) {
                position = active;
                for (int i = 0; i < flags.length; i++) {
                    Page page = all.get(i);
                    page.dirty = (flags[i] & DIRTY) != 0;
                    page.animated = (flags[i] & ANIMATED) != 0;
                    page.saved = (flags[i] & SESSION) != 0;
                }
            }
        }
        for (Page page : all) PhotoEditorSessionFiles.register(page.directory);
    }

    ExecutorService acquireWorker() {
        synchronized (workers) {
            SessionWorker worker = workers.computeIfAbsent(seed, key -> new SessionWorker());
            worker.owners++;
            return worker.executor;
        }
    }

    void releaseWorker(ExecutorService executor) {
        synchronized (workers) {
            SessionWorker worker = workers.get(seed);
            if (worker != null && worker.executor == executor && --worker.owners == 0) {
                workers.remove(seed);
                executor.shutdown();
            }
        }
    }

    Page current() { return all.get(position); }
    boolean has(int step) {
        return (step == 1 || step == -1) && position + step >= 0 && position + step < all.size();
    }

    int otherChanges() {
        int count = 0;
        for (Page page : all) if (page != current() && page.dirty) count++;
        return count;
    }

    void save(Bundle state) {
        if (all.size() == 1) return;
        int[] flags = new int[all.size()];
        for (int i = 0; i < flags.length; i++) {
            Page page = all.get(i);
            flags[i] = (page.dirty ? DIRTY : 0) | (page.animated ? ANIMATED : 0) | (page.saved ? SESSION : 0);
        }
        state.putInt(POSITION, position);
        state.putIntArray(FLAGS, flags);
    }

    void release(boolean remove) {
        for (Page page : all) {
            if (remove) PhotoEditorSessionFiles.remove(page.directory);
            PhotoEditorSessionFiles.unregister(page.directory);
        }
    }
}

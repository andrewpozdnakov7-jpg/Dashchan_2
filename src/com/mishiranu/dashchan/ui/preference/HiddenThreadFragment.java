package com.mishiranu.dashchan.ui.preference;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import chan.content.Chan;
import chan.content.ChanManager;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.HiddenThreadMedia;
import com.mishiranu.dashchan.content.HiddenThreadSettings;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.database.ChanDatabase;
import com.mishiranu.dashchan.content.security.HiddenThreadSecrets;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.HiddenThreadUi;
import com.mishiranu.dashchan.ui.preference.core.PreferenceFragment;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.SharedPreferences;
import com.mishiranu.dashchan.widget.ClickableToast;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;

public class HiddenThreadFragment extends PreferenceFragment {
	private final androidx.activity.result.ActivityResultLauncher<String[]> importPasswords =
			registerForActivityResult(new ActivityResultContracts.OpenDocument(), this::previewPasswordImport);
	private final androidx.activity.result.ActivityResultLauncher<String> exportPasswords =
			registerForActivityResult(new ActivityResultContracts.CreateDocument("text/plain"), this::writePasswords);

	@Override protected SharedPreferences getPreferences() { return Preferences.PREFERENCES; }

	@Override public void onViewCreated(@NonNull View view, Bundle state) {
		super.onViewCreated(view, state);
		refresh();
	}

	@Override public void onViewStateRestored(Bundle state) {
		super.onViewStateRestored(state);
		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.hidden_thread), null);
	}

	private void refresh() {
		removeAllPreferences();
		addCheck(true, HiddenThreadSettings.ENABLED, false, R.string.hidden_thread_enable,
				R.string.hidden_thread_summary).setOnAfterChangeListener(p -> {
					HiddenThreadMedia.invalidate();
					refresh();
				});
		boolean enabled = HiddenThreadSettings.enabled();
		var boards = addButton(R.string.hidden_thread_boards, R.string.hidden_thread_boards_summary);
		boards.setOnClickListener(p -> selectForum());
		boards.setEnabled(enabled);
		var prefetch = addCheck(true, HiddenThreadSettings.PREFETCH, false, R.string.hidden_thread_prefetch,
				R.string.hidden_thread_prefetch_summary);
		prefetch.setEnabled(enabled);
		prefetch.setOnBeforeChangeListener((p, value) -> {
			if (!value) return true;
			HiddenThreadUi.dialog(requireContext()).setTitle(R.string.hidden_thread_prefetch)
					.setMessage(R.string.hidden_thread_prefetch_summary)
					.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(android.R.string.ok, (d, w) -> {
						if (!isResumed() || !HiddenThreadSettings.enabled()) return;
						try (var editor = getPreferences().edit()) {
							editor.put(HiddenThreadSettings.PREFETCH, true);
						}
						refresh();
					}).show();
			return false;
		});
		var importPasswordsPreference = addButton(R.string.hidden_thread_import_passwords,
				R.string.hidden_thread_import_passwords_summary);
		importPasswordsPreference.setEnabled(enabled);
		importPasswordsPreference.setOnClickListener(p -> {
			try {
				importPasswords.launch(new String[] {"text/plain"});
			} catch (ActivityNotFoundException e) {
				ClickableToast.show(R.string.hidden_thread_password_file_error);
			}
		});
		var exportPasswordsPreference = addButton(R.string.hidden_thread_export_passwords, 0);
		exportPasswordsPreference.setEnabled(enabled);
		exportPasswordsPreference.setOnClickListener(p -> confirmPasswordExport());
		var importKey = addButton(R.string.hidden_thread_import_key, R.string.hidden_thread_import_key_summary);
		importKey.setOnClickListener(p -> importKey());
		importKey.setEnabled(enabled);
		addButton(R.string.hidden_thread_forget, 0).setOnClickListener(p -> HiddenThreadUi.dialog(requireContext())
				.setTitle(R.string.hidden_thread_forget).setMessage(R.string.hidden_thread_forget_summary)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(android.R.string.ok, (d, w) -> forgetSecrets()).show());
	}

	private void previewPasswordImport(Uri uri) {
		Context context = getContext();
		if (uri == null || context == null || !HiddenThreadMedia.available(context)) return;
		Context app = context.getApplicationContext();
		long generation = HiddenThreadMedia.generation();
		if (!HiddenThreadMedia.run(() -> {
			try {
				if (!canTransferPasswords(app, generation)) return;
				var input = HiddenThreadSecrets.readPasswordFile(app, uri);
				var summary = input.preview(app);
				ConcurrentUtils.HANDLER.post(() -> {
					if (!isResumed() || !canTransferPasswords(app, generation)) return;
					var dialog = HiddenThreadUi.dialog(requireContext()).setTitle(R.string.hidden_thread_import_passwords)
							.setMessage(getString(R.string.hidden_thread_import_passwords_preview,
									summary.added(), summary.alreadySaved(), summary.overLimit()));
					if (summary.added() > 0) {
						dialog.setNegativeButton(android.R.string.cancel, null)
								.setPositiveButton(R.string.hidden_thread_import_passwords, (d, w) -> {
									if (canTransferPasswords(app, generation)) applyPasswordImport(app, input, generation);
								});
					} else {
						dialog.setPositiveButton(android.R.string.ok, null);
					}
					HiddenThreadUi.protect(dialog.create()).show();
				});
			} catch (Exception e) {
				postPasswordFileError(app, generation);
			}
		})) ClickableToast.show(R.string.hidden_thread_busy);
	}

	private void applyPasswordImport(Context app, HiddenThreadSecrets.PasswordImport input, long generation) {
		if (!HiddenThreadMedia.run(() -> {
			try {
				if (!canTransferPasswords(app, generation)) return;
				var summary = input.apply(app);
				if (!canTransferPasswords(app, generation)) return;
				if (summary.added() > 0) HiddenThreadMedia.invalidate();
				ConcurrentUtils.HANDLER.post(() -> {
					if (isResumed() && HiddenThreadMedia.available(app)) {
						ClickableToast.show(getString(R.string.hidden_thread_passwords_imported, summary.added()));
					}
				});
			} catch (Exception e) {
				postPasswordFileError(app, generation);
			}
		})) ClickableToast.show(R.string.hidden_thread_busy);
	}

	private void confirmPasswordExport() {
		HiddenThreadUi.protect(HiddenThreadUi.dialog(requireContext())
				.setTitle(R.string.hidden_thread_export_passwords)
				.setMessage(R.string.hidden_thread_export_passwords_warning)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(R.string.hidden_thread_export_passwords, (d, w) -> {
					if (!isResumed() || !HiddenThreadMedia.available(requireContext())) return;
					try {
						exportPasswords.launch("HiddenThread-passwords.txt");
					} catch (ActivityNotFoundException e) {
						ClickableToast.show(R.string.hidden_thread_password_file_error);
					}
				}).create()).show();
	}

	private void writePasswords(Uri uri) {
		Context context = getContext();
		if (uri == null || context == null || !HiddenThreadMedia.available(context)) return;
		Context app = context.getApplicationContext();
		long generation = HiddenThreadMedia.generation();
		if (!HiddenThreadMedia.run(() -> {
			try {
				if (!canTransferPasswords(app, generation)) return;
				int count = HiddenThreadSecrets.exportPasswordFile(app, uri);
				ConcurrentUtils.HANDLER.post(() -> {
					if (isResumed() && canTransferPasswords(app, generation)) {
						ClickableToast.show(count > 0 ? getString(R.string.hidden_thread_passwords_exported, count)
								: getString(R.string.hidden_thread_no_passwords));
					}
				});
			} catch (Exception e) {
				postPasswordFileError(app, generation);
			}
		})) ClickableToast.show(R.string.hidden_thread_busy);
	}

	private static boolean canTransferPasswords(Context context, long generation) {
		return HiddenThreadMedia.available(context) && generation == HiddenThreadMedia.generation();
	}

	private void postPasswordFileError(Context context, long generation) {
		ConcurrentUtils.HANDLER.post(() -> {
			if (isResumed() && canTransferPasswords(context, generation)) {
				ClickableToast.show(R.string.hidden_thread_password_file_error);
			}
		});
	}

	private void selectForum() {
		ArrayList<Chan> forums = new ArrayList<>();
		ArrayList<String> titles = new ArrayList<>();
		for (Chan chan : ChanManager.getInstance().getAvailableChans()) {
			forums.add(chan);
			titles.add(chan.configuration.getTitle());
		}
		HiddenThreadUi.dialog(requireContext()).setTitle(R.string.hidden_thread_boards)
				.setItems(titles.toArray(new String[0]), (d, which) -> loadBoards(forums.get(which))).show();
	}

	private void loadBoards(Chan chan) {
		ConcurrentUtils.PARALLEL_EXECUTOR.execute(() -> {
			LinkedHashMap<String, String> boards = new LinkedHashMap<>();
			try (ChanDatabase.BoardCursor cursor = chan.configuration.getBoards(null, null)) {
				ChanDatabase.BoardItem item = new ChanDatabase.BoardItem();
				while (cursor != null && cursor.moveToNext()) {
					item.update(cursor);
					boards.put(item.boardName, chan.configuration.formatBoardTitle(item.boardName, item.extra1));
				}
			} catch (RuntimeException ignored) {
				// Manually entered board names remain available when the board database cannot be read.
			}
			ConcurrentUtils.HANDLER.post(() -> {
				if (isResumed()) selectBoards(chan, boards);
			});
		});
	}

	private void selectBoards(Chan chan, LinkedHashMap<String, String> available) {
		Set<String> selected = HiddenThreadSettings.boards(chan.name);
		for (String board : selected) available.putIfAbsent(board, "/" + board + "/");
		ArrayList<String> codes = new ArrayList<>(available.keySet());
		boolean[] checked = new boolean[codes.size()];
		for (int i = 0; i < codes.size(); i++) checked[i] = selected.contains(codes.get(i));
		HiddenThreadUi.dialog(requireContext()).setTitle(chan.configuration.getTitle())
				.setMultiChoiceItems(available.values().toArray(new String[0]), checked, (d, i, value) -> {
					if (value) selected.add(codes.get(i));
					else selected.remove(codes.get(i));
				}).setNeutralButton(R.string.hidden_thread_add_board, (d, w) -> addBoard(chan, available, selected))
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(android.R.string.ok, (d, w) -> HiddenThreadSettings.setBoards(chan.name, selected))
				.show();
	}

	private void addBoard(Chan chan, LinkedHashMap<String, String> available, Set<String> selected) {
		var fields = HiddenThreadUi.fields(requireContext());
		var input = HiddenThreadUi.input(fields, R.string.hidden_thread_board_code, false, false);
		HiddenThreadUi.dialog(requireContext()).setTitle(R.string.hidden_thread_add_board).setView(fields)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(android.R.string.ok, (d, w) -> {
					String code = input.getText().toString().trim().replaceAll("^/+|/+$", "");
					if (!code.matches("[A-Za-z0-9_][A-Za-z0-9_/-]{0,62}")) {
						ClickableToast.show(R.string.hidden_thread_invalid_board);
						return;
					}
					var next = new LinkedHashSet<>(selected);
					next.add(code);
					HiddenThreadSettings.setBoards(chan.name, next);
					selectBoards(chan, available);
				}).show();
	}

	private void importKey() {
		Activity activity = requireActivity();
		Context app = activity.getApplicationContext();
		var fields = HiddenThreadUi.fields(activity);
		var input = HiddenThreadUi.input(fields, R.string.hidden_thread_private_key, true, false);
		HiddenThreadUi.protect(HiddenThreadUi.dialog(activity).setTitle(R.string.hidden_thread_import_key).setView(fields)
				.setNegativeButton(android.R.string.cancel, null)
				.setPositiveButton(android.R.string.ok, (d, w) -> {
					String value = input.getText().toString().trim();
					input.getText().clear();
					if (!HiddenThreadMedia.run(() -> {
						try {
							String publicKey = HiddenThreadSecrets.importPrivateKey(app, value);
							HiddenThreadMedia.invalidate();
							ConcurrentUtils.HANDLER.post(() -> {
								if (isResumed() && HiddenThreadMedia.available(activity)) {
									HiddenThreadUi.dialog(activity).setTitle(R.string.hidden_thread_public_key)
											.setMessage(publicKey).setPositiveButton(android.R.string.ok, null).show();
								}
							});
						} catch (Exception e) {
							ConcurrentUtils.HANDLER.post(() -> ClickableToast.show(R.string.hidden_thread_key_error));
						}
					})) ClickableToast.show(R.string.hidden_thread_busy);
				}).create()).show();
	}

	private void forgetSecrets() {
		Context context = requireContext().getApplicationContext();
		HiddenThreadMedia.invalidate();
		if (!HiddenThreadMedia.run(() -> {
			try {
				HiddenThreadSecrets.clear(context);
				HiddenThreadMedia.invalidate();
				ConcurrentUtils.HANDLER.post(() -> ClickableToast.show(R.string.hidden_thread_forgotten));
			} catch (Exception e) {
				ConcurrentUtils.HANDLER.post(() -> ClickableToast.show(R.string.hidden_thread_key_error));
			}
		})) ClickableToast.show(R.string.hidden_thread_busy);
	}
}

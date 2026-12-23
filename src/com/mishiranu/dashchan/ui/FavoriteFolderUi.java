package com.mishiranu.dashchan.ui;

import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.NestedScrollView;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.security.AppSecurity;
import com.mishiranu.dashchan.content.storage.FavoriteFolders;
import com.mishiranu.dashchan.content.storage.FavoriteFolders.Folder;
import com.mishiranu.dashchan.content.storage.FavoritesStorage;
import com.mishiranu.dashchan.content.storage.FavoritesStorage.FavoriteItem;
import com.mishiranu.dashchan.util.InterfaceMotion;
import com.mishiranu.dashchan.util.ResourceUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.AppearanceColors;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.MotionDialogBuilder;
import com.mishiranu.dashchan.widget.SafePasteEditText;
import com.mishiranu.dashchan.widget.ThemeEngine;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Shared folder picker and manager. Retained factories capture data, never an Activity or drawer. */
public final class FavoriteFolderUi {
	public static final String MANAGED = "favoriteFolders.managed";
	private static final String REFRESH = "favoriteFolders.refresh";
	private static final String SHEET = "favoriteFolders.sheet";
	private enum Mode {FILTER, MOVE, MANAGE}

	private FavoriteFolderUi() {}

	static void open(FragmentManager fm) {
		if (Preferences.isFavoriteFoldersEnabled()) {
			show(fm, Mode.FILTER, Collections.emptyList());
		} else {
			new InstanceDialog(fm, null, p -> MotionDialogBuilder.standard(p.getContext())
					.setTitle(R.string.favorite_folders).setMessage(R.string.favorite_folders_summary)
					.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(R.string.favorite_folder_enable, (d, which) -> {
						Preferences.enableFavoriteFolders();
						show(p.getFragmentManager(), Mode.FILTER, Collections.emptyList());
					}).create());
		}
	}

	public static void manage(FragmentManager fm) {
		show(fm, Mode.MANAGE, Collections.emptyList());
	}

	static void move(FragmentManager fm, List<FavoriteItem> items) {
		if (!items.isEmpty()) show(fm, Mode.MOVE, new ArrayList<>(items));
	}

	private static DrawerForm drawer(InstanceDialog.Provider provider) {
		return provider.getActivity() instanceof MainActivity main ? main.drawerForFolders() : null;
	}

	private static void show(FragmentManager fm, Mode mode, List<FavoriteItem> items) {
		new InstanceDialog(fm, SHEET, p -> {
			if (!Preferences.isFavoriteFoldersEnabled() || mode != Mode.MANAGE && drawer(p) == null) {
				return p.createDismissDialog();
			}
			return new Sheet(p, mode, items).create();
		});
	}

	private static final class Sheet {
		private final InstanceDialog.Provider provider;
		private final FragmentManager fm;
		private final Mode mode;
		private final List<FavoriteItem> selected;
		private final Context context;
		private final AppearanceColors palette;
		private final LinearLayout body;
		private final DrawerForm drawer;
		private final FavoritesStorage storage = FavoritesStorage.getInstance();

		Sheet(InstanceDialog.Provider provider, Mode mode, List<FavoriteItem> selected) {
			this.provider = provider;
			this.mode = mode;
			this.selected = selected;
			fm = provider.getFragmentManager();
			context = provider.getContext();
			drawer = drawer(provider);
			palette = AppearanceColors.drawerCompact(ThemeEngine.getTheme(context));
			body = new LinearLayout(context);
			body.setOrientation(LinearLayout.VERTICAL);
		}

		private int dp(int value) {
			return Math.round(ResourceUtils.obtainDensity(context) * value);
		}

		BottomSheetDialog create() {
			// A draggable, scrollable chooser needs BottomSheetBehavior. A standard AlertDialog
			// has no drag state. Reuse the protected gallery host, with the drawer palette.
			BottomSheetDialog dialog = new BottomSheetDialog(new ContextThemeWrapper(context,
					R.style.Theme_Slooop_PhotoFileOptions), R.style.AttachmentGalleryDialogTheme);
			AppSecurity.protectDialog(dialog);
			NestedScrollView scroll = new NestedScrollView(context);
			GradientDrawable background = new GradientDrawable();
			float r = dp(24);
			background.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
			background.setColor(palette.surface);
			scroll.setBackground(background);
			scroll.setClipToOutline(true);
			scroll.addView(body, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
			body.setPadding(dp(12), dp(10), dp(12), dp(12));
			ViewCompat.setOnApplyWindowInsetsListener(scroll, (v, insets) -> {
				androidx.core.graphics.Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars()
						| WindowInsetsCompat.Type.displayCutout());
				body.setPadding(dp(12) + bars.left, dp(10), dp(12) + bars.right, dp(12) + bars.bottom);
				return insets;
			});
			populate();
			if (mode != Mode.MOVE) fm.setFragmentResultListener(REFRESH,
					provider.getLifecycleOwner(), (key, result) -> populate());
			dialog.setContentView(scroll, new FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT));
			FrameLayout sheet = dialog.findViewById(com.google.android.material.R.id.design_bottom_sheet);
			if (sheet != null) sheet.setBackgroundColor(Color.TRANSPARENT);
			if (!InterfaceMotion.isEnabled() && dialog.getWindow() != null) {
				dialog.getWindow().setWindowAnimations(0);
			}
			dialog.getBehavior().setMaxWidth(dp(600));
			dialog.getBehavior().setSkipCollapsed(true);
			dialog.getBehavior().setState(BottomSheetBehavior.STATE_EXPANDED);
			dialog.setDismissWithAnimation(InterfaceMotion.isEnabled() && InterfaceMotion.duration(180) > 0);
			return dialog;
		}

		private void populate() {
			body.removeAllViews();
			View grip = new View(context);
			GradientDrawable mark = new GradientDrawable();
			mark.setCornerRadius(dp(2));
			mark.setColor(palette.onSurfaceVariant);
			grip.setBackground(mark);
			LinearLayout.LayoutParams gripParams = new LinearLayout.LayoutParams(dp(36), dp(4));
			gripParams.gravity = Gravity.CENTER_HORIZONTAL;
			gripParams.bottomMargin = dp(12);
			body.addView(grip, gripParams);
			LinearLayout header = new LinearLayout(context);
			header.setGravity(Gravity.CENTER_VERTICAL);
			header.setMinimumHeight(dp(48));
			header.setPaddingRelative(dp(12), 0, 0, 0);
			TextView title = text(palette.onSurface, 22);
			title.setText(mode == Mode.FILTER ? R.string.favorite_folders : mode == Mode.MANAGE
					? R.string.favorite_folder_manage : R.string.favorite_folder_move);
			InterfaceAppearance.standardDialogTitle(title);
			title.setTextColor(palette.onSurface);
			title.setAccessibilityHeading(true);
			header.addView(title, new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1));
			if (mode == Mode.FILTER) {
				ImageView settings = icon(R.drawable.ic_settings, palette.onSurfaceVariant);
				settings.setPadding(dp(12), dp(12), dp(12), dp(12));
				settings.setContentDescription(context.getString(R.string.favorite_folder_manage));
				ViewUtils.setSelectableItemBackground(settings);
				settings.setOnClickListener(v -> {
					provider.dismiss();
					manage(fm);
				});
				header.addView(settings, dp(48), dp(48));
			}
			body.addView(header, MATCH_PARENT, WRAP_CONTENT);
			if (mode == Mode.MOVE) {
				TextView caption = text(palette.onSurfaceVariant, 14);
				caption.setMaxLines(2);
				caption.setEllipsize(TextUtils.TruncateAt.END);
				caption.setPaddingRelative(dp(12), 0, dp(12), dp(8));
				FavoriteItem first = selected.get(0);
				String titleText = !TextUtils.isEmpty(first.title) ? first.title : "#" + first.threadNumber;
				caption.setText(selected.size() == 1 ? titleText
						: context.getString(R.string.favorite_folder_selection, selected.size()));
				body.addView(caption, MATCH_PARENT, WRAP_CONTENT);
			}

			List<Folder> folders = storage.getFolders().list();
			if (mode == Mode.MANAGE) {
				for (int i = 0; i < folders.size(); i++) {
					Folder folder = folders.get(i);
					boolean up = i > 0, down = i + 1 < folders.size();
					row(folder.name, null, false, R.drawable.ic_favorite_folder, false,
							() -> actions(fm, folder.id, up, down));
				}
			} else {
				Map<String, Integer> counts = drawer.folderCounts();
				String active = mode == Mode.FILTER ? drawer.folderFilter() : selected.get(0).getFolderId();
				boolean same = true;
				for (FavoriteItem item : selected) {
					if (!Objects.equals(item.getFolderId(), active)) same = false;
				}
				if (mode == Mode.FILTER) {
					int total = 0;
					for (int value : counts.values()) total += value;
					row(context.getString(R.string.favorite_folder_all), total, active == null,
							R.drawable.ic_favorite_folder, false, () -> choose(null));
				}
				boolean unfiled = mode == Mode.FILTER ? FavoriteFolders.UNFILED.equals(active) : same && active == null;
				row(context.getString(R.string.favorite_folder_unfiled), counts.getOrDefault(FavoriteFolders.UNFILED, 0),
						unfiled, R.drawable.ic_favorite_folder, false,
						() -> choose(mode == Mode.FILTER ? FavoriteFolders.UNFILED : null));
				for (Folder folder : folders) {
					row(folder.name, counts.getOrDefault(folder.id, 0), same && folder.id.equals(active),
							R.drawable.ic_favorite_folder, false, () -> choose(folder.id));
				}
			}
			row(context.getString(R.string.favorite_folder_create), null, false, R.drawable.ic_add, true,
					() -> edit(fm, mode, selected, null));
		}

		private void choose(String id) {
			if (!Preferences.isFavoriteFoldersEnabled()) { provider.dismiss(); return; }
			if (mode == Mode.FILTER) {
				drawer.filterFavorites(id);
			} else {
				if (id != null && storage.getFolders().get(id) == null) {
					populate();
					return;
				}
				int changed = storage.moveToFolder(selected, id);
				drawer.finishFavoriteSelection();
				if (changed > 0) moved(context, id);
			}
			provider.dismiss();
		}

		private TextView text(int color, int size) {
			TextView text = new TextView(context);
			ThemeEngine.applyStyle(text);
			ViewUtils.setTextSizeScaled(text, size);
			text.setTextColor(color);
			return text;
		}

		private ImageView icon(int res, int color) {
			ImageView icon = new ImageView(context);
			icon.setImageResource(res);
			icon.setImageTintList(ColorStateList.valueOf(color));
			return icon;
		}

		private void row(String name, Integer count, boolean checked, int icon, boolean create, Runnable action) {
			LinearLayout row = new LinearLayout(context);
			row.setGravity(Gravity.CENTER_VERTICAL);
			row.setMinimumHeight(dp(52));
			row.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
			int color = checked || create ? palette.onPrimaryContainer : palette.onSurface;
			row.addView(icon(checked ? R.drawable.ic_editor_done : icon,
					checked || create ? color : palette.onSurfaceVariant), dp(22), dp(22));
			TextView label = text(color, 16);
			label.setText(name);
			// modalChoiceRow owns and resets label padding in the new interface.
			LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(0, WRAP_CONTENT, 1);
			labelParams.setMarginStart(dp(16));
			labelParams.setMarginEnd(dp(8));
			row.addView(label, labelParams);
			if (count != null) {
				TextView badge = text(checked ? color : palette.onSurfaceVariant, 14);
				badge.setText(Integer.toString(count));
				row.addView(badge, WRAP_CONTENT, WRAP_CONTENT);
			} else if (!create) {
				row.addView(icon(ResourceUtils.getResourceId(context, R.attr.iconButtonMore, 0),
						palette.onSurfaceVariant), dp(22), dp(22));
			}
			body.addView(row, MATCH_PARENT, WRAP_CONTENT);
			InterfaceAppearance.modalChoiceRow(row, label);
			label.setTextColor(color);
			ViewUtils.setSelectableItemBackground(row);
			if (checked) {
				GradientDrawable shape = new GradientDrawable();
				shape.setColor(palette.primaryContainer);
				shape.setCornerRadius(dp(24));
				row.setBackground(new android.graphics.drawable.RippleDrawable(
						ColorStateList.valueOf(palette.ripple), shape, null));
			}
			if (count != null) {
				row.setContentDescription(context.getResources().getQuantityString(
						R.plurals.drawer_heading_thread_count, count, name, count));
			}
			row.setSelected(checked);
			row.setOnClickListener(v -> action.run());
		}
	}

	private static void actions(FragmentManager fm, String id, boolean up, boolean down) {
		new InstanceDialog(fm, null, p -> {
			Folder folder = FavoritesStorage.getInstance().getFolders().get(id);
			if (folder == null) return p.createDismissDialog();
			FragmentManager current = p.getFragmentManager();
			DialogMenu menu = new DialogMenu(p.getContext()).setTitle(folder.name);
			menu.add(R.string.rename, () -> edit(current, Mode.MANAGE, Collections.emptyList(), id));
			if (up) menu.add(R.string.favorite_folder_up, () -> shift(current, id, -1));
			if (down) menu.add(R.string.favorite_folder_down, () -> shift(current, id, 1));
			menu.add(R.string.delete, () -> confirmDelete(current, id));
			return menu.create();
		});
	}

	private static void shift(FragmentManager fm, String id, int step) {
		FavoritesStorage.getInstance().shiftFolder(id, step);
		managed(fm);
	}

	private static void managed(FragmentManager fm) {
		fm.setFragmentResult(REFRESH, new Bundle());
		if (fm.findFragmentByTag(SHEET) instanceof InstanceDialog sheet && sheet.getParentFragment() != null) {
			fm.setFragmentResult(MANAGED, new Bundle());
		}
	}

	private static void confirmDelete(FragmentManager fm, String id) {
		new InstanceDialog(fm, null, p -> {
			Folder folder = FavoritesStorage.getInstance().getFolders().get(id);
			if (folder == null) return p.createDismissDialog();
			return MotionDialogBuilder.standard(p.getContext(), true).withPredictiveDismissal()
					.setTitle(p.getContext().getString(R.string.favorite_folder_delete, folder.name))
					.setMessage(R.string.favorite_folder_delete_summary)
					.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(R.string.delete, (dialog, which) -> {
						FavoritesStorage.getInstance().deleteFolder(id);
						managed(p.getFragmentManager());
					}).create();
		});
	}

	private static void moved(Context context, String id) {
		Folder folder = FavoritesStorage.getInstance().getFolders().get(id);
		ClickableToast.show(folder != null ? context.getString(R.string.favorite_folder_moved, folder.name)
				: context.getString(R.string.favorite_folder_removed));
	}

	private static void edit(FragmentManager fm, Mode mode, List<FavoriteItem> items, String id) {
		new InstanceDialog(fm, null, p -> {
			Context context = p.getContext();
			FavoritesStorage storage = FavoritesStorage.getInstance();
			Folder current = storage.getFolders().get(id);
			if (id != null && current == null) return p.createDismissDialog();
			EditText input = new SafePasteEditText(context);
			input.setId(android.R.id.edit);
			input.setHint(R.string.favorite_folder_name);
			input.setSingleLine(true);
			input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(80)});
			if (current != null) {
				input.setText(current.name);
				input.selectAll();
			}
			LinearLayout box = new LinearLayout(context);
			if (!InterfaceAppearance.isEnabled(context)) {
				int pad = context.getResources().getDimensionPixelSize(R.dimen.dialog_padding_view);
				box.setPadding(pad, pad, pad, pad);
			}
			box.addView(input, MATCH_PARENT, WRAP_CONTENT);
			AlertDialog dialog = MotionDialogBuilder.standard(context).withPredictiveDismissal().setInputView(box)
					.setTitle(id == null ? R.string.favorite_folder_create : R.string.rename)
					.setNegativeButton(android.R.string.cancel, null)
					.setPositiveButton(id == null ? R.string.favorite_folder_create_action : R.string.save, null)
					.create();
			dialog.setOnShowListener(d -> {
				input.requestFocus();
				dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
					if (!Preferences.isFavoriteFoldersEnabled()) { dialog.dismiss(); return; }
					String name = FavoriteFolders.cleanName(input.getText().toString());
					if (name.isEmpty()) {
						input.setError(context.getString(R.string.favorite_folder_name));
						return;
					}
					if (reserved(context, name) || !storage.getFolders().canName(id, name)) {
						input.setError(context.getString(R.string.favorite_folder_duplicate));
						return;
					}
					FragmentManager manager = p.getFragmentManager();
					if (id != null) {
						if (!storage.renameFolder(id, name)) return;
					} else {
						Folder created = storage.createFolder(name, items);
						if (created == null) {
							input.setError(context.getString(R.string.favorite_folder_stale));
							return;
						}
						if (mode == Mode.MOVE) {
							DrawerForm drawer = drawer(p);
							if (drawer != null) drawer.finishFavoriteSelection();
							moved(context, created.id);
						}
					}
					if (mode != Mode.MOVE) managed(manager);
					else {
						Fragment picker = manager.findFragmentByTag(SHEET);
						if (picker instanceof InstanceDialog sheet) sheet.dismiss();
					}
					dialog.dismiss();
				});
			});
			if (dialog.getWindow() != null) dialog.getWindow().setSoftInputMode(
					WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
			return dialog;
		});
	}

	private static boolean reserved(Context context, String name) {
		return name.equalsIgnoreCase(context.getString(R.string.favorite_folder_all))
				|| name.equalsIgnoreCase(context.getString(R.string.favorite_folder_unfiled));
	}
}

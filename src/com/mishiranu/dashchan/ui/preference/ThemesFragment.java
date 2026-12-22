package com.mishiranu.dashchan.ui.preference;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Pair;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.MimeTypeMap;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.ViewModelProvider;
import androidx.recyclerview.widget.RecyclerView;
import chan.content.Chan;
import chan.http.HttpException;
import chan.http.HttpHolder;
import chan.http.HttpRequest;
import chan.util.CommonUtils;
import chan.util.StringUtils;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.content.async.HttpHolderTask;
import com.mishiranu.dashchan.content.async.ReadUpdateTask;
import com.mishiranu.dashchan.content.async.TaskViewModel;
import com.mishiranu.dashchan.content.model.ErrorItem;
import com.mishiranu.dashchan.content.service.DownloadService;
import com.mishiranu.dashchan.ui.DialogMenu;
import com.mishiranu.dashchan.ui.FragmentHandler;
import com.mishiranu.dashchan.ui.preference.core.Preference;
import com.mishiranu.dashchan.util.ConcurrentUtils;
import com.mishiranu.dashchan.util.ListViewUtils;
import com.mishiranu.dashchan.util.ViewUtils;
import com.mishiranu.dashchan.widget.ClickableToast;
import com.mishiranu.dashchan.widget.DividerItemDecoration;
import com.mishiranu.dashchan.widget.SimpleViewHolder;
import com.mishiranu.dashchan.widget.ThemeEngine;
import com.mishiranu.dashchan.widget.ThemeChoiceRow;
import com.mishiranu.dashchan.widget.InterfaceAppearance;
import com.mishiranu.dashchan.widget.ViewFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public class ThemesFragment extends BaseListFragment {
	@Override protected boolean useStandardServiceAppearance() { return true; }
	private final ActivityResultLauncher<Intent> themePicker = com.mishiranu.dashchan.content.security.ProtectedActivityResults.register(this, "theme",
			new ActivityResultContracts.StartActivityForResult(),
			result -> onThemeSelected(result.getResultCode(), result.getData()));

	private static final String EXTRA_AVAILABLE_THEMES = "availableThemes";
	private static final int MAX_IMPORTED_THEME_BYTES = 1024 * 1024;
	private static final String URI_TRIXI_THEMES = "//raw.githubusercontent.com/" +
			"TrixiEther/Dashchan-Meta/master/update/themes.json";

	private List<JSONObject> availableJsonThemes;

	@Override
	public void onViewCreated(@NonNull View view, Bundle savedInstanceState) {
		super.onViewCreated(view, savedInstanceState);

		((FragmentHandler) requireActivity()).setTitleSubtitle(getString(R.string.themes), null);
		RecyclerView recyclerView = getRecyclerView();
		recyclerView.setAdapter(new Adapter(recyclerView.getContext(), (theme, installed, longClick) -> {
			if (longClick) {
				String json;
				try {
					json = theme.toJsonObject().toString(4);
				} catch (JSONException e) {
					throw new RuntimeException(e);
				}
				new ContextMenuDialog(theme.name, json, installed && !theme.builtIn)
						.show(getChildFragmentManager(), ContextMenuDialog.class.getName());
			} else {
				installTheme(theme, installed);
			}
			return true;
		}));
		updateThemes();

		ThemesViewModel viewModel = new ViewModelProvider(this).get(ThemesViewModel.class);
		ArrayList<String> availableThemes = savedInstanceState != null
				? savedInstanceState.getStringArrayList(EXTRA_AVAILABLE_THEMES) : null;
		if (availableThemes != null) {
			availableJsonThemes = new ArrayList<>();
			for (String string : availableThemes) {
				try {
					availableJsonThemes.add(new JSONObject(string));
				} catch (JSONException e) {
					throw new RuntimeException(e);
				}
			}
			updateThemes();
		} else {
			if (!viewModel.hasTaskOrValue()) {
				ReadThemesTask task = new ReadThemesTask(viewModel);
				task.execute(ConcurrentUtils.PARALLEL_EXECUTOR);
				viewModel.attach(task);
			}
			viewModel.observe(getViewLifecycleOwner(), result -> {
				if (result.second != null) {
					availableJsonThemes = result.second;
					updateThemes();
				} else {
					availableJsonThemes = Collections.emptyList();
					updateThemes();
					ClickableToast.show(result.first);
				}
			});
		}
	}

	@Override
	public void onSaveInstanceState(@NonNull Bundle outState) {
		super.onSaveInstanceState(outState);

		if (availableJsonThemes != null) {
			ArrayList<String> availableThemes = new ArrayList<>();
			for (JSONObject jsonObject : this.availableJsonThemes) {
				availableThemes.add(jsonObject.toString());
			}
			outState.putStringArrayList(EXTRA_AVAILABLE_THEMES, availableThemes);
		}
	}

	@Override
	public void onCreateOptionsMenu(Menu menu, boolean primary) {
		menu.add(0, R.id.menu_add_theme, 0, R.string.add_theme)
				.setIcon(((FragmentHandler) requireActivity()).getActionBarIcon(R.attr.iconActionAddRule))
				.setShowAsActionFlags(MenuItem.SHOW_AS_ACTION_IF_ROOM);
	}

	@Override
	public boolean onMenuItemSelected(@NonNull MenuItem item) {
		if (item.getItemId() == R.id.menu_add_theme) {
			// Check Android supports "application/json" MIME-type
			String mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension("json");
			if (StringUtils.isEmpty(mimeType) || "application/octet-stream".equals(mimeType)) {
				mimeType = "*/*";
			}
			// SHOW_ADVANCED to show folder navigation
			Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
					.setType(mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
					.putExtra("android.content.extra.SHOW_ADVANCED", true);
			themePicker.launch(intent);
			return true;
		}
		return super.onMenuItemSelected(item);
	}

	private void onThemeSelected(int resultCode, Intent data) {
		if (resultCode == Activity.RESULT_OK && data != null) {
			if ((data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0) {
				ClickableToast.show(R.string.no_access_to_memory);
				return;
			}
			Uri uri = data.getData();
			if (uri != null) {
				byte[] array;
				try {
					array = readImportedTheme(requireContext().getContentResolver(), uri);
				} catch (IOException | SecurityException e) {
					e.printStackTrace();
					array = null;
					ClickableToast.show(R.string.no_access_to_memory);
				}
				if (array != null && array.length > 0) {
					JSONObject jsonObject;
					try {
						jsonObject = new JSONObject(new String(array, StandardCharsets.UTF_8));
					} catch (JSONException e) {
						jsonObject = null;
					}
					ThemeEngine.Theme theme = jsonObject != null
							? prepareImportedTheme(jsonObject) : null;
					if (theme != null) {
						installTheme(theme, false);
					} else {
						ClickableToast.show(R.string.invalid_data_format);
					}
				} else if (array != null) {
					ClickableToast.show(R.string.invalid_data_format);
				}
			}
		}
	}

	private static byte[] readImportedTheme(ContentResolver resolver, Uri uri) throws IOException {
		if (!ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
			return new byte[0];
		}
		String path = uri.getPath();
		if (StringUtils.isEmpty(uri.getAuthority()) || path == null || path.contains("..")
				|| path.startsWith("/data")) {
			return new byte[0];
		}
		try (InputStream input = resolver.openInputStream(uri)) {
			if (input == null) {
				throw new IOException("Input stream is empty");
			}
			ByteArrayOutputStream output = new ByteArrayOutputStream();
			byte[] buffer = new byte[8192];
			int count;
			while ((count = input.read(buffer)) != -1) {
				if (count > MAX_IMPORTED_THEME_BYTES - output.size()) {
					return new byte[0];
				}
				output.write(buffer, 0, count);
			}
			return output.toByteArray();
		}
	}

	private ThemeEngine.Theme prepareImportedTheme(JSONObject jsonObject) {
		ThemeEngine.Theme theme = ThemeEngine.parseTheme(requireContext(), jsonObject);
		if (theme == null) {
			return null;
		}
		HashSet<String> names = new HashSet<>();
		for (ThemeEngine.Theme existingTheme : ThemeEngine.getThemes()) {
			names.add(existingTheme.name);
		}
		if (!names.contains(theme.name)) {
			return theme;
		}
		String uniqueName;
		for (int index = 1;; index++) {
			uniqueName = theme.name + "_" + index;
			if (!names.contains(uniqueName)) {
				break;
			}
		}
		try {
			jsonObject.put("name", uniqueName);
		} catch (JSONException e) {
			return null;
		}
		theme = ThemeEngine.parseTheme(requireContext(), jsonObject);
		if (theme != null) {
			ClickableToast.show(getString(R.string.theme_imported_as_format, uniqueName));
		}
		return theme;
	}

	@Override
	protected DividerItemDecoration.Configuration configureDivider
			(DividerItemDecoration.Configuration configuration, int position) {
		return ((Adapter) getRecyclerView().getAdapter()).configureDivider(configuration, position);
	}

	private void updateThemes() {
		ArrayList<ListItem> listItems = new ArrayList<>();
		HashSet<String> knownThemeNames = new HashSet<>();
		if (availableJsonThemes == null) {
			listItems.add(new ListItem(null, false, getString(R.string.loading_themes__ellipsis)));
		}
		boolean installedAdded = false;
		for (ThemeEngine.Theme theme : ThemeEngine.getThemes()) {
			knownThemeNames.add(theme.name);
			if (!theme.builtIn && !installedAdded) {
				listItems.add(new ListItem(null, false, getString(R.string.installed__plural)));
				installedAdded = true;
			}
			listItems.add(new ListItem(theme, true, null));
		}
		ArrayList<ThemeEngine.Theme> availableThemes = new ArrayList<>();
		if (availableJsonThemes != null) {
			for (JSONObject jsonObject : availableJsonThemes) {
				ThemeEngine.Theme theme = ThemeEngine.parseTheme(requireContext(), jsonObject);
				if (theme != null && knownThemeNames.add(theme.name)) {
					availableThemes.add(theme);
				}
			}
			Collections.sort(availableThemes);
		}
		if (!availableThemes.isEmpty()) {
			listItems.add(new ListItem(null, false, getString(R.string.available__plural)));
			for (ThemeEngine.Theme theme : availableThemes) {
				listItems.add(new ListItem(theme, false, null));
			}
		}
		Adapter adapter = (Adapter) getRecyclerView().getAdapter();
		adapter.listItems = listItems;
		adapter.notifyDataSetChanged();
	}

	private void installTheme(ThemeEngine.Theme theme, boolean installed) {
		if (!installed) {
			if (ThemeEngine.addTheme(theme)) {
				updateThemes();
			} else {
				ClickableToast.show(R.string.built_in_theme_name_conflict);
				return;
			}
		}
		if (!installed || !theme.name.equals(Preferences.getTheme(requireContext()))) {
			Preferences.setThemeForCurrentMode(requireContext(), theme.name);
			requireActivity().recreate();
		}
	}

	private void deleteTheme(String name) {
		if (ThemeEngine.deleteTheme(name)) {
			updateThemes();
			if (name.equals(Preferences.getTheme(requireContext()))) {
				requireActivity().recreate();
			}
		}
	}

	private static class ListItem {
		public final ThemeEngine.Theme theme;
		public final boolean installed;
		public final String title;

		private ListItem(ThemeEngine.Theme theme, boolean installed, String title) {
			this.theme = theme;
			this.installed = installed;
			this.title = title;
		}
	}

	private static class Adapter extends RecyclerView.Adapter<RecyclerView.ViewHolder>
			implements ListViewUtils.ClickCallback<Void, RecyclerView.ViewHolder> {
		private enum ViewType {ITEM, HEADER}

		private interface Callback {
			boolean onThemeClick(ThemeEngine.Theme theme, boolean installed, boolean longClick);
		}

		private static class ItemViewHolder extends RecyclerView.ViewHolder {
			public final Preference.Runtime.IconViewHolder holder;
			public final ThemeChoiceRow row;

			public ItemViewHolder(Preference.Runtime.IconViewHolder iconViewHolder) {
				super(iconViewHolder.view);
				ViewUtils.setSelectableItemBackground(itemView);
				this.holder = iconViewHolder;
				iconViewHolder.summary.setVisibility(View.GONE);
				row = new ThemeChoiceRow(iconViewHolder, false);
			}
		}

		private final Callback callback;
		private final Preference.Runtime<?> iconPreference;

		private List<ListItem> listItems = Collections.emptyList();

		public Adapter(Context context, Callback callback) {
			this.callback = callback;
			iconPreference = new Preference.Runtime<>(context, "", null, "title", p -> null);
		}

		public DividerItemDecoration.Configuration configureDivider
				(DividerItemDecoration.Configuration configuration, int position) {
			ListItem next = listItems.size() > position + 1 ? listItems.get(position + 1) : null;
			return configuration.need(next != null && next.title != null);
		}

		@Override
		public int getItemCount() {
			return listItems.size();
		}

		@Override
		public int getItemViewType(int position) {
			return (listItems.get(position).title != null ? ViewType.HEADER : ViewType.ITEM).ordinal();
		}

		@Override
		public boolean onItemClick(RecyclerView.ViewHolder holder, int position, Void nothing, boolean longClick) {
			ListItem listItem = listItems.get(position);
			return callback.onThemeClick(listItem.theme, listItem.installed, longClick);
		}

		@NonNull
		@Override
		public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
			switch (ViewType.values()[viewType]) {
				case ITEM: {
					return ListViewUtils.bind(new ItemViewHolder(iconPreference.createIconViewHolder(parent)),
							true, null, this);
				}
				case HEADER: {
					return new SimpleViewHolder(ViewFactory.makeListTextHeader(parent, true));
				}
				default: {
					throw new IllegalStateException();
				}
			}
		}

		@Override
		public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
			ListItem listItem = listItems.get(position);
			switch (ViewType.values()[holder.getItemViewType()]) {
				case ITEM: {
					((ItemViewHolder) holder).row.bind(listItem.theme, listItem.installed);
					break;
				}
				case HEADER: {
					((TextView) holder.itemView).setText(listItem.title);
					InterfaceAppearance.refreshTree(holder.itemView);
					break;
				}
			}
		}
	}

	public static class ContextMenuDialog extends DialogFragment {
		private static final String EXTRA_NAME = "name";
		private static final String EXTRA_JSON = "json";
		private static final String EXTRA_CAN_DELETE = "canDelete";

		public ContextMenuDialog() {}

		public ContextMenuDialog(String name, String json, boolean canDelete) {
			Bundle args = new Bundle();
			args.putString(EXTRA_NAME, name);
			args.putString(EXTRA_JSON, json);
			args.putBoolean(EXTRA_CAN_DELETE, canDelete);
			setArguments(args);
		}

		@NonNull
		@Override
		public AlertDialog onCreateDialog(Bundle savedInstanceState) {
			String name = requireArguments().getString(EXTRA_NAME);
			DialogMenu dialogMenu = new DialogMenu(requireContext());
			dialogMenu.add(R.string.save, () -> {
				DownloadService.Binder binder = ((FragmentHandler) requireActivity()).getDownloadBinder();
				if (binder != null) {
					String json = requireArguments().getString(EXTRA_JSON);
					binder.downloadStorage(new ByteArrayInputStream(json.getBytes()),
							null, null, null, null, name + ".json", false, true);
				}
			});
			if (requireArguments().getBoolean(EXTRA_CAN_DELETE)) {
				dialogMenu.add(R.string.delete, () -> {
					ThemesFragment themesFragment = (ThemesFragment) getParentFragment();
					themesFragment.getView().post(() -> themesFragment
							.deleteTheme(requireArguments().getString(EXTRA_NAME)));
				});
			}
			AlertDialog dialog = dialogMenu.create();
			if (isCancelable()) com.mishiranu.dashchan.widget.PredictiveBackMotion.installDialogDismissal(dialog);
			return dialog;
		}
	}

	public static class ThemesViewModel extends TaskViewModel<ReadThemesTask, Pair<ErrorItem, List<JSONObject>>> {}

	private static class ReadThemesTask extends HttpHolderTask<Void, Pair<ErrorItem, List<JSONObject>>> {
		private final ThemesViewModel viewModel;

		public ReadThemesTask(ThemesViewModel viewModel) {
			super(Chan.getFallback());
			this.viewModel = viewModel;
		}

		@Override
		protected Pair<ErrorItem, List<JSONObject>> run(HttpHolder holder) {
			ArrayList<JSONObject> themes = new ArrayList<>();
			HashSet<String> themeNames = new HashSet<>();
			ErrorItem errorItem = null;
			for (String uriString : new String[] {BuildConfig.URI_THEMES, URI_TRIXI_THEMES}) {
				Pair<ErrorItem, List<JSONObject>> result = readThemes(holder, uriString);
				if (result.second != null) {
					for (JSONObject jsonObject : result.second) {
						String name = jsonObject.optString("name");
						if (!StringUtils.isEmpty(name) && themeNames.add(name)) {
							themes.add(jsonObject);
						}
					}
				} else if (errorItem == null) {
					errorItem = result.first;
				}
			}
			return themes.isEmpty() ? new Pair<>(errorItem != null
					? errorItem : new ErrorItem(ErrorItem.Type.EMPTY_RESPONSE), null) : new Pair<>(null, themes);
		}

		private Pair<ErrorItem, List<JSONObject>> readThemes(HttpHolder holder, String uriString) {
			try {
				Uri uri = Chan.getFallback().locator.setSchemeIfEmpty(Uri.parse(uriString), null);
				int redirects = 0;
				while (redirects++ < 5) {
					JSONObject jsonObject = new JSONObject(new HttpRequest(uri, holder).perform().readString());
					if (jsonObject == null) {
						return new Pair<>(new ErrorItem(ErrorItem.Type.INVALID_RESPONSE), null);
					}
					String redirect = CommonUtils.optJsonString(jsonObject, "redirect");
					if (redirect != null) {
						uri = ReadUpdateTask.normalizeRelativeUri(uri, redirect);
						continue;
					}
					JSONArray jsonArray = jsonObject.getJSONArray("themes");
					ArrayList<JSONObject> themes = new ArrayList<>();
					for (int i = 0; i < jsonArray.length(); i++) {
						themes.add(jsonArray.getJSONObject(i));
					}
					return new Pair<>(null, themes);
				}
				return new Pair<>(new ErrorItem(ErrorItem.Type.EMPTY_RESPONSE), null);
			} catch (HttpException e) {
				return new Pair<>(e.getErrorItemAndHandle(), null);
			} catch (JSONException e) {
				return new Pair<>(new ErrorItem(ErrorItem.Type.INVALID_RESPONSE), null);
			}
		}

		@Override
		protected void onComplete(Pair<ErrorItem, List<JSONObject>> result) {
			viewModel.handleResult(result);
		}
	}
}

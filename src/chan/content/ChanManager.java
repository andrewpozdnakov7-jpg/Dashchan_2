package chan.content;

import android.content.Intent;
import android.content.Context;
import android.content.IntentFilter;
import android.content.pm.ApplicationInfo;
import android.content.pm.FeatureInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.Log;
import androidx.annotation.NonNull;
import androidx.core.content.pm.PackageInfoCompat;
import chan.util.StringUtils;
import com.mishiranu.dashchan.BuildConfig;
import com.mishiranu.dashchan.R;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.LocaleManager;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.graphics.ChanIconDrawable;
import com.mishiranu.dashchan.media.VideoPlayer;
import com.mishiranu.dashchan.util.AndroidUtils;
import com.mishiranu.dashchan.util.Hasher;
import com.mishiranu.dashchan.util.WeakObservable;
import dalvik.system.DelegateLastClassLoader;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.regex.Pattern;

public class ChanManager {
	public static final int MAX_VERSION = 1;
	public static final int MIN_VERSION = 1;

	public static final String EXTENSION_NAME_CLIENT = "client";
	public static final String EXTENSION_NAME_META = "meta";
	public static final String EXTENSION_NAME_LIB_WEBM = BuildConfig.LIB_WEBM_EXTENSION_NAME;
	public static final List<String> EXTENSION_NAMES_LIB_WEBM =
			Collections.unmodifiableList(Arrays.asList(BuildConfig.LIB_WEBM_EXTENSION_NAMES));

	private static final Set<String> RESERVED_EXTENSION_NAMES;
	private static final Set<String> RESERVED_CHAN_NAMES;

	static {
		HashSet<String> reservedExtensionNames = new HashSet<>();
		reservedExtensionNames.add(EXTENSION_NAME_CLIENT);
		reservedExtensionNames.add(EXTENSION_NAME_META);
		// The player is bundled. Never register the obsolete external video engines.
		Collections.addAll(reservedExtensionNames, "webm", "webm2");
		Collections.addAll(reservedExtensionNames, Preferences.SPECIAL_EXTENSION_NAMES);
		RESERVED_EXTENSION_NAMES = Collections.unmodifiableSet(reservedExtensionNames);
		HashSet<String> reservedChanNames = new HashSet<>(reservedExtensionNames);
		reservedChanNames.addAll(EXTENSION_NAMES_LIB_WEBM);
		RESERVED_CHAN_NAMES = Collections.unmodifiableSet(reservedChanNames);
	}

	private static final String[] FEATURES_CHAN_EXTENSION = BuildConfig.CHAN_EXTENSION_FEATURE_NAMES;
	private static final String META_CHAN_EXTENSION_NAME = "chan.extension.name";
	private static final String META_CHAN_EXTENSION_TITLE = "chan.extension.title";
	private static final String META_CHAN_EXTENSION_VERSION = "chan.extension.version";
	private static final String META_CHAN_EXTENSION_ICON = "chan.extension.icon";
	private static final String META_CHAN_EXTENSION_SOURCE = "chan.extension.source";
	private static final String META_CHAN_EXTENSION_CLASS_CONFIGURATION = "chan.extension.class.configuration";
	private static final String META_CHAN_EXTENSION_CLASS_PERFORMER = "chan.extension.class.performer";
	private static final String META_CHAN_EXTENSION_CLASS_LOCATOR = "chan.extension.class.locator";
	private static final String META_CHAN_EXTENSION_CLASS_MARKUP = "chan.extension.class.markup";

	private static final String[] FEATURES_LIB_EXTENSION = BuildConfig.LIB_EXTENSION_FEATURE_NAMES;
	private static final String META_LIB_EXTENSION_NAME = "lib.extension.name";
	private static final String META_LIB_EXTENSION_TITLE = "lib.extension.title";
	private static final String META_LIB_EXTENSION_SOURCE = "lib.extension.source";
	private static final String BUILTIN_DVACH_NAME = "dvach";
	private static final String BUILTIN_FOURCHAN_NAME = "fourchan";
	private static final String BUILTIN_EJCHAN_NAME = "ejchan";
	private static final String BUILTIN_APACHAN_NAME = "apachan";
	private static final String BUILTIN_ALPHACHAN_NAME = "alphachan";
	private static final String BUILTIN_ARHIVACH_NAME = "arhivach";
	private static final String BUILTIN_ZCHAN_NAME = "zchan";
	private static final String BUILTIN_ENDCHAN_NAME = "endchan";
	private static final String BUILTIN_KOHLCHAN_NAME = "kohlchan";
	private static final String BUILTIN_PIKABU_NAME = "pikabu";
	private static final String BUILTIN_D3_NAME = "d3ru";
	private static final String BUILTIN_E444_NAME = "e444";
	private static final String BUILTIN_SOYJAK_NAME = "soyjak";
	private static final String BUILTIN_AOBA_NAME = "aoba";
	private static final String BUILTIN_ONECHAN_NAME = "onechan";
	public static final String BUILTIN_ONECHAN_CA_NAME = "onechancaexp";
	private static final String BUILTIN_ANCHORCHAN_NAME = "anchorchan";
	private static final String BUILTIN_CHAN014_NAME = "chan014";
	private static final String BUILTIN_DOBROCHAN_NAME = "dobrochan";
	private static final String BUILTIN_U18CHAN_NAME = "u18chan";
	private static final String[] BUILTIN_REPLACED_PACKAGE_NAMES = {
			"com.mishiranu.dashchan.chan.dvach", "io.dashchan2.chan.dvach",
			"com.mishiranu.dashchan.chan.fourchan", "io.dashchan2.chan.fourchan",
			"com.mishiranu.dashchan.chan.ejchan", "io.dashchan2.chan.ejchan",
			"com.mishiranu.dashchan.chan.apachan", "io.dashchan2.chan.apachan",
			"com.mishiranu.dashchan.chan.arhivach", "io.dashchan2.chan.arhivach",
			"com.mishiranu.dashchan.chan.zchan", "io.dashchan2.chan.zchan",
			"com.mishiranu.dashchan.chan.endchan", "io.dashchan2.chan.endchan",
			"com.mishiranu.dashchan.chan.kohlchan", "io.dashchan2.chan.kohlchan",
			"com.mishiranu.dashchan.chan.pikabu", "io.dashchan2.chan.pikabu",
			"com.mishiranu.dashchan.chan.d3ru", "io.dashchan2.chan.d3ru",
			"com.mishiranu.dashchan.chan.e444", "io.dashchan2.chan.e444"};

	private static final int PACKAGE_MANAGER_SIGNATURE_FLAGS = PackageManager.GET_SIGNING_CERTIFICATES;

	private final Chan fallbackChan;
	private final Fingerprints applicationFingerprints;
	private volatile Map<String, Extension> extensions;
	private List<String> sortedExtensionNames;
	private Map<String, List<String>> archiveMap = Collections.emptyMap();

	private static final Pattern VALID_EXTENSION_NAME = Pattern.compile("[a-z][a-z0-9]{3,14}");

	private static final ChanManager INSTANCE;

	static {
		INSTANCE = new ChanManager();
	}

	public static ChanManager getInstance() {
		return INSTANCE;
	}

	public static final class Fingerprints implements Parcelable {
		public final Set<String> fingerprints;

		public Fingerprints(Set<String> fingerprints) {
			this.fingerprints = fingerprints;
		}

		@Override
		public boolean equals(Object o) {
			return o instanceof Fingerprints && ((Fingerprints) o).fingerprints.equals(fingerprints);
		}

		@Override
		public int hashCode() {
			return fingerprints.hashCode();
		}

		@Override
		public String toString() {
			ArrayList<String> list = new ArrayList<>(fingerprints);
			Collections.sort(list);
			StringBuilder builder = new StringBuilder();
			for (String fingerprint : list) {
				if (builder.length() > 0) {
					builder.append('.');
				}
				builder.append(fingerprint);
			}
			return builder.toString();
		}

		@Override
		public int describeContents() {
			return 0;
		}

		@Override
		public void writeToParcel(Parcel dest, int flags) {
			dest.writeInt(fingerprints.size());
			for (String fingerprint : fingerprints) {
				dest.writeString(fingerprint);
			}
		}

		public static final Creator<Fingerprints> CREATOR = new Creator<Fingerprints>() {
			@Override
			public Fingerprints createFromParcel(Parcel source) {
				int fingerprintsSize = source.readInt();
				HashSet<String> fingerprints = new HashSet<>();
				for (int i = 0; i < fingerprintsSize; i++) {
					String fingerprint = source.readString();
					fingerprints.add(fingerprint);
				}
				return new Fingerprints(Collections.unmodifiableSet(fingerprints));
			}

			@Override
			public Fingerprints[] newArray(int size) {
				return new Fingerprints[size];
			}
		};
	}

	public static class ExtensionItem {
		public enum Type {CHAN, LIBRARY}
		public enum TrustState {UNTRUSTED, TRUSTED, DISCARDED}

		public final Type type;
		public final String name;
		public final String title;
		public final TrustState trustState;
		public final String packageName;
		public final String versionName;
		public final long versionCode;
		private final ApplicationInfo applicationInfo;
		public final Fingerprints fingerprints;
		public final int apiVersion;
		public final boolean supported;
		public final int iconResId;
		public final Uri updateUri;
		public final String loadError;
		public final boolean builtIn;

		public final String classConfiguration;
		public final String classPerformer;
		public final String classLocator;
		public final String classMarkup;

		public String getNativeLibraryDir() {
			return applicationInfo.nativeLibraryDir;
		}

		public String getSourceDir() {
			return applicationInfo.sourceDir;
		}

		private ExtensionItem(Type type, String name, String title, TrustState trustState,
				String packageName, String versionName, long versionCode, ApplicationInfo applicationInfo,
				Fingerprints fingerprints, int apiVersion, boolean supported, int iconResId, Uri updateUri,
				String loadError, String classConfiguration, String classPerformer, String classLocator,
				String classMarkup, boolean builtIn) {
			this.type = type;
			this.name = name;
			this.title = title;
			this.trustState = trustState;
			this.packageName = packageName;
			this.versionName = versionName;
			this.versionCode = versionCode;
			this.applicationInfo = applicationInfo;
			this.fingerprints = fingerprints;
			this.apiVersion = apiVersion;
			this.supported = supported;
			this.iconResId = iconResId;
			this.updateUri = updateUri;
			this.loadError = loadError;
			this.builtIn = builtIn;

			this.classConfiguration = classConfiguration;
			this.classPerformer = classPerformer;
			this.classLocator = classLocator;
			this.classMarkup = classMarkup;
		}

		public ExtensionItem(String name, String title, String packageName,
				String versionName, long versionCode, ApplicationInfo applicationInfo,
				Fingerprints fingerprints, int apiVersion, boolean supported, int iconResId, Uri updateUri,
				String classConfiguration, String classPerformer, String classLocator, String classMarkup) {
			this(Type.CHAN, name, title, TrustState.UNTRUSTED,
					packageName, versionName, versionCode, applicationInfo,
					fingerprints, apiVersion, supported, iconResId, updateUri,
					null, classConfiguration, classPerformer, classLocator, classMarkup, false);
		}

		public ExtensionItem(String name, String title, String packageName,
				String versionName, long versionCode, ApplicationInfo applicationInfo,
				Fingerprints fingerprints, Uri updateUri) {
			this(Type.LIBRARY, name, title, TrustState.UNTRUSTED,
					packageName, versionName, versionCode, applicationInfo,
					fingerprints, 0, true, 0, updateUri, null, null, null, null, null, false);
		}

		public ExtensionItem changeTrustState(boolean trusted) {
			if (this.trustState != TrustState.UNTRUSTED) {
				throw new IllegalStateException();
			}
			TrustState trustState = trusted ? TrustState.TRUSTED : TrustState.DISCARDED;
			return new ExtensionItem(type, name, title, trustState,
					packageName, versionName, versionCode, applicationInfo,
					fingerprints, apiVersion, supported, iconResId, updateUri,
					loadError, classConfiguration, classPerformer, classLocator, classMarkup, builtIn);
		}

		public ExtensionItem changeLoadError(String loadError) {
			return new ExtensionItem(type, name, title, trustState,
					packageName, versionName, versionCode, applicationInfo,
					fingerprints, apiVersion, supported, iconResId, updateUri,
					loadError, classConfiguration, classPerformer, classLocator, classMarkup, builtIn);
		}
	}

	public interface Callback {
		void onRestartRequiredChanged();
		void onUntrustedExtensionInstalled();
		void onChanInstalled(Chan chan);
		void onChanUninstalled(Chan chan);
	}

	private static class Extension {
		public final ExtensionItem item;
		public final Chan chan;

		private Extension(ExtensionItem item, Chan chan) {
			this.item = item;
			this.chan = chan;
		}
	}

	private static class LoadChanResult {
		public final Chan chan;
		public final String error;

		private LoadChanResult(Chan chan, String error) {
			this.chan = chan;
			this.error = error;
		}
	}

	private static String extendClassName(String className, String packageName) {
		if (className.startsWith(".")) {
			className = packageName + className;
		}
		return className;
	}

	private static Map<String, Extension> extensionsMap(List<Extension> extensions) {
		LinkedHashMap<String, Extension> map = new LinkedHashMap<>();
		for (Extension extension : extensions) {
			map.put(extension.item.name, extension);
		}
		return Collections.unmodifiableMap(map);
	}

	private static Extension loadBuiltinDvach(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_DVACH_NAME, "2ch.su",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_dvach, null, null,
				"com.mishiranu.dashchan.chan.dvach.DvachChanConfiguration",
				"com.mishiranu.dashchan.chan.dvach.DvachChanPerformer",
				"com.mishiranu.dashchan.chan.dvach.DvachChanLocator",
				"com.mishiranu.dashchan.chan.dvach.DvachChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinFourchan(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_FOURCHAN_NAME, "4chan",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_fourchan, null, null,
				"com.mishiranu.dashchan.chan.fourchan.FourchanChanConfiguration",
				"com.mishiranu.dashchan.chan.fourchan.FourchanChanPerformer",
				"com.mishiranu.dashchan.chan.fourchan.FourchanChanLocator",
				"com.mishiranu.dashchan.chan.fourchan.FourchanChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinEjchan(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_EJCHAN_NAME, "Ejchan",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_ejchan, null, null,
				"com.mishiranu.dashchan.chan.ejchan.EjchanChanConfiguration",
				"com.mishiranu.dashchan.chan.ejchan.EjchanChanPerformer",
				"com.mishiranu.dashchan.chan.ejchan.EjchanChanLocator",
				"com.mishiranu.dashchan.chan.ejchan.EjchanChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinApachan(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_APACHAN_NAME, "Apachan",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_apachan, null, null,
				"com.mishiranu.dashchan.chan.apachan.ApachanChanConfiguration",
				"com.mishiranu.dashchan.chan.apachan.ApachanChanPerformer",
				"com.mishiranu.dashchan.chan.apachan.ApachanChanLocator",
				"com.mishiranu.dashchan.chan.apachan.ApachanChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinAlphachan(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_ALPHACHAN_NAME, "Alphachan",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_public, null, null,
				"com.mishiranu.dashchan.chan.alphachan.AlphachanChanConfiguration",
				"com.mishiranu.dashchan.chan.alphachan.AlphachanChanPerformer",
				"com.mishiranu.dashchan.chan.alphachan.AlphachanChanLocator",
				"com.mishiranu.dashchan.chan.apachan.ApachanChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinArhivach(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_ARHIVACH_NAME, "Arhivach",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_arhivach, null, null,
				"com.mishiranu.dashchan.chan.arhivach.ArhivachChanConfiguration",
				"com.mishiranu.dashchan.chan.arhivach.ArhivachChanPerformer",
				"com.mishiranu.dashchan.chan.arhivach.ArhivachChanLocator",
				"com.mishiranu.dashchan.chan.arhivach.ArhivachChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinZchan(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_ZCHAN_NAME, "Zchan",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_zchan, null, null,
				"com.mishiranu.dashchan.chan.zchan.ZchanChanConfiguration",
				"com.mishiranu.dashchan.chan.zchan.ZchanChanPerformer",
				"com.mishiranu.dashchan.chan.zchan.ZchanChanLocator",
				"com.mishiranu.dashchan.chan.zchan.ZchanChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinEndchan(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_ENDCHAN_NAME, "Endchan",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_endchan, null, null,
				"com.mishiranu.dashchan.chan.endchan.EndchanChanConfiguration",
				"com.mishiranu.dashchan.chan.endchan.EndchanChanPerformer",
				"com.mishiranu.dashchan.chan.endchan.EndchanChanLocator",
				"com.mishiranu.dashchan.chan.endchan.EndchanChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinKohlchan(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_KOHLCHAN_NAME, "Kohlchan",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_kohlchan, null, null,
				"com.mishiranu.dashchan.chan.kohlchan.KohlchanChanConfiguration",
				"com.mishiranu.dashchan.chan.kohlchan.KohlchanChanPerformer",
				"com.mishiranu.dashchan.chan.kohlchan.KohlchanChanLocator",
				"com.mishiranu.dashchan.chan.kohlchan.KohlchanChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinPikabu(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_PIKABU_NAME, "Pikabu",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_pikabu, null, null,
				"com.mishiranu.dashchan.chan.pikabu.PikabuChanConfiguration",
				"com.mishiranu.dashchan.chan.pikabu.PikabuChanPerformer",
				"com.mishiranu.dashchan.chan.pikabu.PikabuChanLocator",
				"com.mishiranu.dashchan.chan.pikabu.PikabuChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinD3(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem extensionItem = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_D3_NAME, "d3.ru",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_d3, null, null,
				"com.mishiranu.dashchan.chan.d3ru.D3ChanConfiguration",
				"com.mishiranu.dashchan.chan.d3ru.D3ChanPerformer",
				"com.mishiranu.dashchan.chan.d3ru.D3ChanLocator",
				"com.mishiranu.dashchan.chan.d3ru.D3ChanMarkup", true);
		LoadChanResult result = loadChan(extensionItem, application.getPackageManager());
		return new Extension(extensionItem.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinE444(Fingerprints applicationFingerprints) {
        MainApplication application = MainApplication.getInstance();
        ExtensionItem item = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_E444_NAME, "ЭЧ",
                ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
                MAX_VERSION, true, R.drawable.ic_custom_e444, null, null,
                "com.mishiranu.dashchan.chan.e444.E444ChanConfiguration",
                "com.mishiranu.dashchan.chan.e444.E444ChanPerformer",
                "com.mishiranu.dashchan.chan.e444.E444ChanLocator",
                "com.mishiranu.dashchan.chan.e444.E444ChanMarkup", true);
        LoadChanResult result = loadChan(item, application.getPackageManager());
        return new Extension(item.changeLoadError(result.error), result.chan);
    }

	private static Extension loadBuiltinSoyjak(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem item = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_SOYJAK_NAME, "soyjak.st",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_custom_soyjak, null, null,
				"com.mishiranu.dashchan.chan.soyjak.SoyjakChanConfiguration",
				"com.mishiranu.dashchan.chan.soyjak.SoyjakChanPerformer",
				"com.mishiranu.dashchan.chan.soyjak.SoyjakChanLocator",
				"com.mishiranu.dashchan.chan.soyjak.SoyjakChanMarkup", true);
		LoadChanResult result = loadChan(item, application.getPackageManager());
		return new Extension(item.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinAoba(Fingerprints applicationFingerprints) {
		MainApplication application = MainApplication.getInstance();
		ExtensionItem item = new ExtensionItem(ExtensionItem.Type.CHAN, BUILTIN_AOBA_NAME, "Aoba Channel",
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_public, null, null,
				"com.mishiranu.dashchan.chan.aoba.AobaChanConfiguration",
				"com.mishiranu.dashchan.chan.aoba.AobaChanPerformer",
				"com.mishiranu.dashchan.chan.aoba.AobaChanLocator",
				"com.mishiranu.dashchan.chan.aoba.AobaChanMarkup", true);
		LoadChanResult result = loadChan(item, application.getPackageManager());
		return new Extension(item.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinOnechan(Fingerprints applicationFingerprints, boolean ca) {
		MainApplication application = MainApplication.getInstance();
		String name = ca ? BUILTIN_ONECHAN_CA_NAME : BUILTIN_ONECHAN_NAME;
		String title = ca ? "1chan.ca" : "1chan.ink";
		ExtensionItem item = new ExtensionItem(ExtensionItem.Type.CHAN, name, title,
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_public, null, null,
				"com.mishiranu.dashchan.chan.onechan.OnechanChanConfiguration",
				"com.mishiranu.dashchan.chan.onechan.OnechanChanPerformer",
				ca ? "com.mishiranu.dashchan.chan.onechan.OnechanCaLocator"
						: "com.mishiranu.dashchan.chan.onechan.OnechanChanLocator",
				"com.mishiranu.dashchan.chan.onechan.OnechanChanMarkup", true);
		LoadChanResult result = loadChan(item, application.getPackageManager());
		return new Extension(item.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinForum(Fingerprints applicationFingerprints, String name,
			String title, String classPrefix, int icon) {
		MainApplication application = MainApplication.getInstance();
		String prefix = "com.mishiranu.dashchan.chan." + name + "." + classPrefix;
		ExtensionItem item = new ExtensionItem(ExtensionItem.Type.CHAN, name, title,
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, icon, null, null, prefix + "Configuration", prefix + "Performer",
				prefix + "Locator", prefix + "Markup", true);
		LoadChanResult result = loadChan(item, application.getPackageManager());
		return new Extension(item.changeLoadError(result.error), result.chan);
	}

	private static Extension loadBuiltinItalianChan(Fingerprints applicationFingerprints, String name,
			String title, String locatorClass) {
		MainApplication application = MainApplication.getInstance();
		String prefix = "com.mishiranu.dashchan.chan.vichan.ItalianChan";
		ExtensionItem item = new ExtensionItem(ExtensionItem.Type.CHAN, name, title,
				ExtensionItem.TrustState.TRUSTED, application.getPackageName(), BuildConfig.VERSION_NAME,
				BuildConfig.VERSION_CODE, application.getApplicationInfo(), applicationFingerprints,
				MAX_VERSION, true, R.drawable.ic_public, null, null, prefix + "Configuration", prefix + "Performer",
				prefix + "Locator$" + locatorClass, prefix + "Markup", true);
		LoadChanResult result = loadChan(item, application.getPackageManager());
		return new Extension(item.changeLoadError(result.error), result.chan);
	}

	private ChanManager() {
		String packageName = MainApplication.getInstance().getPackageName();
		Chan.Provider fallbackChanProvider = new Chan.Provider(null);
		Chan fallbackChan = new Chan(null, packageName, new ChanConfiguration(fallbackChanProvider),
				new ChanPerformer(fallbackChanProvider), new ChanLocator(fallbackChanProvider),
				new ChanMarkup(fallbackChanProvider), 0);
		fallbackChanProvider.set(fallbackChan);
		this.fallbackChan = fallbackChan;

		if (MainApplication.getInstance().isMainProcess()) {
			PackageManager packageManager = MainApplication.getInstance().getPackageManager();
			try {
				applicationFingerprints = extractFingerprints(packageManager
						.getPackageInfo(packageName, PACKAGE_MANAGER_SIGNATURE_FLAGS));
				if (applicationFingerprints.fingerprints.isEmpty()) {
					throw new RuntimeException();
				}
			} catch (PackageManager.NameNotFoundException e) {
				throw new RuntimeException(e);
			}
			List<PackageInfo> packages = packageManager.getInstalledPackages(PackageManager.GET_CONFIGURATIONS
				| PACKAGE_MANAGER_SIGNATURE_FLAGS);

			ArrayList<Extension> extensions = new ArrayList<>();
			HashSet<String> usedExtensionNames = new HashSet<>();
			HashSet<String> loadedPackageNames = new HashSet<>();
			Extension builtInDvach = loadBuiltinDvach(applicationFingerprints);
			extensions.add(builtInDvach);
			usedExtensionNames.add(builtInDvach.item.name);
			Extension builtInFourchan = loadBuiltinFourchan(applicationFingerprints);
			extensions.add(builtInFourchan);
			usedExtensionNames.add(builtInFourchan.item.name);
			Extension builtInEjchan = loadBuiltinEjchan(applicationFingerprints);
			extensions.add(builtInEjchan);
			usedExtensionNames.add(builtInEjchan.item.name);
			Extension builtInApachan = loadBuiltinApachan(applicationFingerprints);
			extensions.add(builtInApachan);
			usedExtensionNames.add(builtInApachan.item.name);
			Extension builtInAlphachan = loadBuiltinAlphachan(applicationFingerprints);
			extensions.add(builtInAlphachan);
			usedExtensionNames.add(builtInAlphachan.item.name);
			Extension builtInArhivach = loadBuiltinArhivach(applicationFingerprints);
			extensions.add(builtInArhivach);
			usedExtensionNames.add(builtInArhivach.item.name);
			Extension builtInZchan = loadBuiltinZchan(applicationFingerprints);
			extensions.add(builtInZchan);
			usedExtensionNames.add(builtInZchan.item.name);
			Extension builtInEndchan = loadBuiltinEndchan(applicationFingerprints);
			extensions.add(builtInEndchan);
			usedExtensionNames.add(builtInEndchan.item.name);
			Extension builtInKohlchan = loadBuiltinKohlchan(applicationFingerprints);
			extensions.add(builtInKohlchan);
			usedExtensionNames.add(builtInKohlchan.item.name);
			Extension builtInPikabu = loadBuiltinPikabu(applicationFingerprints);
			extensions.add(builtInPikabu);
			usedExtensionNames.add(builtInPikabu.item.name);
			Extension builtInD3 = loadBuiltinD3(applicationFingerprints);
			extensions.add(builtInD3);
			usedExtensionNames.add(builtInD3.item.name);
			Extension builtInE444 = loadBuiltinE444(applicationFingerprints);
			extensions.add(builtInE444);
			usedExtensionNames.add(builtInE444.item.name);
			Extension builtInSoyjak = loadBuiltinSoyjak(applicationFingerprints);
			extensions.add(builtInSoyjak);
			usedExtensionNames.add(builtInSoyjak.item.name);
			Extension builtInAoba = loadBuiltinAoba(applicationFingerprints);
			extensions.add(builtInAoba);
			usedExtensionNames.add(builtInAoba.item.name);
			extensions.add(loadBuiltinOnechan(applicationFingerprints, false));
			usedExtensionNames.add(BUILTIN_ONECHAN_NAME);
			extensions.add(loadBuiltinOnechan(applicationFingerprints, true));
			usedExtensionNames.add(BUILTIN_ONECHAN_CA_NAME);
			extensions.add(loadBuiltinForum(applicationFingerprints, BUILTIN_ANCHORCHAN_NAME,
					"Anchorchan", "Anchorchan", R.drawable.ic_public));
			usedExtensionNames.add(BUILTIN_ANCHORCHAN_NAME);
			extensions.add(loadBuiltinForum(applicationFingerprints, BUILTIN_CHAN014_NAME, "014chan", "Chan014",
					R.drawable.ic_public));
			usedExtensionNames.add(BUILTIN_CHAN014_NAME);
			extensions.add(loadBuiltinForum(applicationFingerprints, BUILTIN_DOBROCHAN_NAME, "Доброчан", "Dobrochan",
					R.drawable.ic_forum_dobrochan));
			usedExtensionNames.add(BUILTIN_DOBROCHAN_NAME);
			extensions.add(loadBuiltinForum(applicationFingerprints, BUILTIN_U18CHAN_NAME, "U-18Chan", "U18chan",
					R.drawable.ic_forum_u18chan));
			usedExtensionNames.add(BUILTIN_U18CHAN_NAME);
			extensions.add(loadBuiltinItalianChan(applicationFingerprints, "diochan", "DioChan", "Diochan"));
			usedExtensionNames.add("diochan");
			extensions.add(loadBuiltinItalianChan(applicationFingerprints, "vecchiochan", "Vecchiochan", "Vecchiochan"));
			usedExtensionNames.add("vecchiochan");
			Collections.addAll(loadedPackageNames, BUILTIN_REPLACED_PACKAGE_NAMES);
			for (String knownPackageName : BuildConfig.KNOWN_CHAN_EXTENSION_PACKAGES) {
				loadKnownExtension(packageManager, knownPackageName, loadedPackageNames,
						applicationFingerprints, usedExtensionNames, extensions);
			}
			for (String knownPackageName : BuildConfig.KNOWN_LIB_EXTENSION_PACKAGES) {
				loadKnownExtension(packageManager, knownPackageName, loadedPackageNames,
						applicationFingerprints, usedExtensionNames, extensions);
			}
			for (PackageInfo packageInfo : packages) {
				if (loadedPackageNames.contains(packageInfo.packageName)) {
					continue;
				}
				Extension extension = loadExtension(packageInfo, applicationFingerprints,
						usedExtensionNames, Collections.emptyMap());
				if (extension != null) {
					extensions.add(extension);
					usedExtensionNames.add(extension.item.name);
					loadedPackageNames.add(extension.item.packageName);
				}
			}

			this.extensions = extensionsMap(extensions);
			updateExtensions(null, null, true);
			registerReceiver();

			Preferences.PREFERENCES.register(key -> {
				if (Preferences.KEY_CHANS_ORDER.equals(key)) {
					updateExtensions(null, null, true);
				} else {
					String chanName = Preferences.getChanNameByEnabledKey(key);
					if (chanName != null) {
						notifyChanEnabledChanged(chanName);
					}
				}
			});
		} else {
			this.applicationFingerprints = new Fingerprints(Collections.emptySet());
			this.extensions = Collections.emptyMap();
		}
	}

	private void registerReceiver() {
		IntentFilter filter = new IntentFilter();
		filter.addAction(Intent.ACTION_PACKAGE_ADDED);
		filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
		filter.addDataScheme("package");
		AndroidUtils.registerSystemReceiver(MainApplication.getInstance(),
				AndroidUtils.createReceiver((receiver, context, intent) -> {
			Uri uri = intent.getData();
			if (uri == null) {
				return;
			}
			String packageName = uri.getSchemeSpecificPart();
			if (packageName == null) {
				return;
			}
			if (isKnownPackage(packageName, BUILTIN_REPLACED_PACKAGE_NAMES)) {
				return;
			}
			if (Intent.ACTION_PACKAGE_ADDED.equals(intent.getAction())) {
				PackageInfo packageInfo;
				try {
					packageInfo = context.getPackageManager().getPackageInfo(packageName,
							PackageManager.GET_CONFIGURATIONS | PACKAGE_MANAGER_SIGNATURE_FLAGS);
				} catch (PackageManager.NameNotFoundException e) {
					return;
				}
				boolean chanExtension = isChanExtension(packageInfo);
				boolean libExtension = isLibExtension(packageInfo);
				if (isObsoleteWebmExtensionName(readExtensionName(packageInfo, chanExtension, libExtension))) {
					return;
				}
				boolean knownPackage = isKnownPackage(packageName, BuildConfig.KNOWN_CHAN_EXTENSION_PACKAGES) ||
						isKnownPackage(packageName, BuildConfig.KNOWN_LIB_EXTENSION_PACKAGES);
				if (knownPackage && hasLoadedExtensionNameConflict(packageInfo, chanExtension, libExtension)) {
					markRestartRequired();
					return;
				}
				if (chanExtension) {
					Map<String, Extension> extensions = this.extensions;
					Extension newExtension = loadExtension(packageInfo, true, false,
							applicationFingerprints, Collections.emptySet(), extensions);
					if (newExtension != null) {
						boolean newTrusted = newExtension.item.trustState == ExtensionItem.TrustState.TRUSTED;
						Extension oldExtension = extensions.get(newExtension.item.name);
						if (oldExtension == null) {
							updateExtensions(newExtension, null, true);
							for (Callback callback : observable) {
								if (newTrusted) {
									callback.onChanInstalled(newExtension.chan);
								} else {
									callback.onUntrustedExtensionInstalled();
								}
							}
						} else {
							boolean oldTrusted = oldExtension.item.trustState == ExtensionItem.TrustState.TRUSTED;
							updateExtensions(newExtension, null, newTrusted || oldTrusted);
							for (Callback callback : observable) {
								if (newTrusted) {
									callback.onChanInstalled(newExtension.chan);
								} else {
									if (oldTrusted) {
										callback.onChanUninstalled(oldExtension.chan);
									}
									callback.onUntrustedExtensionInstalled();
								}
							}
						}
					}
				} else if (libExtension) {
					markRestartRequired();
				}
			} else if (Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())) {
				for (Extension extension : extensions.values()) {
					if (packageName.equals(extension.item.packageName)) {
						if (extension.item.type == ExtensionItem.Type.CHAN) {
							if (!intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) {
								updateExtensions(null, extension.item.name,
										extension.item.trustState == ExtensionItem.TrustState.TRUSTED);
								if (extension.chan != null) {
									for (Callback callback : observable) {
										callback.onChanUninstalled(extension.chan);
									}
								}
							}
						} else if (extension.item.type == ExtensionItem.Type.LIBRARY) {
							markRestartRequired();
						}
						break;
					}
				}
			}
		}), filter);
	}

	private void markRestartRequired() {
		if (!restartRequired) {
			restartRequired = true;
			for (Callback callback : observable) {
				callback.onRestartRequiredChanged();
			}
		}
	}

	private boolean hasLoadedExtensionNameConflict(PackageInfo packageInfo, boolean chanExtension, boolean libExtension) {
		String extensionName = readExtensionName(packageInfo, chanExtension, libExtension);
		if (extensionName == null) {
			return false;
		}
		Extension loadedExtension = extensions.get(extensionName);
		return loadedExtension != null && !loadedExtension.item.packageName.equals(packageInfo.packageName);
	}

	private void updateExtensions(Extension newExtension, String deleteExtensionName, boolean updateArchiveMap) {
		List<String> orderedChanNames = Preferences.getChansOrder();
		if (orderedChanNames == null) {
			orderedChanNames = Collections.emptyList();
		}
		LinkedHashMap<String, Extension> extensions = new LinkedHashMap<>(this.extensions);
		if (newExtension != null) {
			extensions.put(newExtension.item.name, newExtension);
		}
		if (deleteExtensionName != null) {
			extensions.remove(deleteExtensionName);
		}
		LinkedHashMap<String, Extension> ordered = new LinkedHashMap<>();
		for (String chanName : orderedChanNames) {
			Extension extension = extensions.get(chanName);
			if (extension != null) {
				ordered.put(extension.item.name, extension);
			}
		}
		extensions.keySet().removeAll(orderedChanNames);
		ordered.putAll(extensions);
		this.extensions = Collections.unmodifiableMap(ordered);
		sortedExtensionNames = null;

		if (updateArchiveMap) {
			Map<String, List<String>> archiveMap = new HashMap<>();
			for (Extension extension : ordered.values()) {
				ChanConfiguration.Archivation archivation = extension.chan != null ?
						extension.chan.configuration.safe().obtainArchivation() : null;
				if (archivation != null) {
					for (String host : archivation.hosts) {
						String chanName = getChanNameByHost(host);
						if (chanName != null) {
							List<String> archiveChanNames = archiveMap.get(chanName);
							if (archiveChanNames == null) {
								archiveChanNames = new ArrayList<>();
								archiveMap.put(chanName, archiveChanNames);
							}
							archiveChanNames.add(extension.item.name);
						}
					}
				}
			}
			this.archiveMap = Collections.unmodifiableMap(archiveMap);
		}
	}

	private boolean isExtension(PackageInfo packageInfo, String[] expectedFeatures) {
		FeatureInfo[] features = packageInfo.reqFeatures;
		if (features != null) {
			for (FeatureInfo featureInfo : features) {
				for (String expectedFeature : expectedFeatures) {
					if (expectedFeature.equals(featureInfo.name)) {
						return true;
					}
				}
			}
		}
		return false;
	}

	private boolean isChanExtension(PackageInfo packageInfo) {
		return isExtension(packageInfo, FEATURES_CHAN_EXTENSION) ||
				isKnownPackage(packageInfo.packageName, BuildConfig.KNOWN_CHAN_EXTENSION_PACKAGES);
	}

	private boolean isLibExtension(PackageInfo packageInfo) {
		return isExtension(packageInfo, FEATURES_LIB_EXTENSION) ||
				isKnownPackage(packageInfo.packageName, BuildConfig.KNOWN_LIB_EXTENSION_PACKAGES);
	}

	private static boolean isKnownPackage(String packageName, String[] packageNames) {
		for (String knownPackageName : packageNames) {
			if (knownPackageName.equals(packageName)) {
				return true;
			}
		}
		return false;
	}

	private Extension loadExtension(PackageInfo packageInfo, Fingerprints applicationFingerprints,
			Collection<String> usedExtensionNames, Map<String, Extension> extensions) {
		boolean chanExtension = isChanExtension(packageInfo);
		boolean libExtension = isLibExtension(packageInfo);
		return chanExtension || libExtension ? loadExtension(packageInfo, chanExtension, libExtension,
				applicationFingerprints, usedExtensionNames, extensions) : null;
	}

	private void loadKnownExtension(PackageManager packageManager, String packageName,
			Collection<String> loadedPackageNames, Fingerprints applicationFingerprints,
			Collection<String> usedExtensionNames, Collection<Extension> loadedExtensions) {
		if (loadedPackageNames.contains(packageName)) {
			return;
		}
		try {
			PackageInfo packageInfo = packageManager.getPackageInfo(packageName,
					PackageManager.GET_CONFIGURATIONS | PACKAGE_MANAGER_SIGNATURE_FLAGS);
			Extension extension = loadExtension(packageInfo, applicationFingerprints,
					usedExtensionNames, Collections.emptyMap());
			if (extension != null) {
				loadedExtensions.add(extension);
				usedExtensionNames.add(extension.item.name);
				loadedPackageNames.add(extension.item.packageName);
			}
		} catch (PackageManager.NameNotFoundException e) {
			// Known parallel-package extension is not installed.
		}
	}

	private static Extension loadExtension(PackageInfo packageInfo,
			boolean chanExtension, boolean libExtension, Fingerprints applicationFingerprints,
			Collection<String> usedExtensionNames, Map<String, Extension> extensions) {
		if (!chanExtension && !libExtension) {
			throw new IllegalArgumentException();
		}
		PackageManager packageManager = MainApplication.getInstance().getPackageManager();
		ApplicationInfo applicationInfo;
		try {
			applicationInfo = packageManager.getApplicationInfo(packageInfo.packageName,
					PackageManager.GET_META_DATA);
		} catch (PackageManager.NameNotFoundException e) {
			return null;
		}
		long versionCode = PackageInfoCompat.getLongVersionCode(packageInfo);
		Bundle data = applicationInfo.metaData;
		if (data == null) {
			Log.e("ChanManager", "Missing extension metadata: " + packageInfo.packageName);
			return null;
		}
		String name = data.getString(chanExtension ? META_CHAN_EXTENSION_NAME
				: libExtension ? META_LIB_EXTENSION_NAME : null);
		if (isObsoleteWebmExtensionName(name)) {
			return null;
		}
		if (name == null || !VALID_EXTENSION_NAME.matcher(name).matches() ||
				(chanExtension ? RESERVED_CHAN_NAMES : RESERVED_EXTENSION_NAMES).contains(name)) {
			Log.e("ChanManager", "Invalid extension name: " + name);
			return null;
		}
		boolean nameConflict;
		if (usedExtensionNames.contains(name)) {
			nameConflict = true;
		} else {
			Extension extension = extensions.get(name);
			nameConflict = extension != null && !extension.item.packageName.equals(packageInfo.packageName);
		}
		if (nameConflict) {
			Log.e("ChanManager", "Extension name conflict: " + name + " already exists");
			return null;
		}
		String title = data.getString(chanExtension ? META_CHAN_EXTENSION_TITLE
				: libExtension ? META_LIB_EXTENSION_TITLE : null);
		if (title == null) {
			title = name;
		}
		Fingerprints fingerprints = extractFingerprints(packageInfo);
		ExtensionItem extensionItem;
		if (chanExtension) {
			int invalidVersion = Integer.MIN_VALUE;
			int apiVersion = data.getInt(META_CHAN_EXTENSION_VERSION, invalidVersion);
			if (apiVersion == invalidVersion) {
				Log.e("ChanManager", "Invalid extension version");
				return null;
			}
			int iconResId = data.getInt(META_CHAN_EXTENSION_ICON);
			String source = data.getString(META_CHAN_EXTENSION_SOURCE);
			Uri updateUri = source != null ? Uri.parse(source) : null;
			String classConfiguration = data.getString(META_CHAN_EXTENSION_CLASS_CONFIGURATION);
			String classPerformer = data.getString(META_CHAN_EXTENSION_CLASS_PERFORMER);
			String classLocator = data.getString(META_CHAN_EXTENSION_CLASS_LOCATOR);
			String classMarkup = data.getString(META_CHAN_EXTENSION_CLASS_MARKUP);
			if (classConfiguration == null || classPerformer == null || classLocator == null
					|| classMarkup == null) {
				Log.e("ChanManager", "Undefined extension class");
				return null;
			}
			classConfiguration = extendClassName(classConfiguration, packageInfo.packageName);
			classPerformer = extendClassName(classPerformer, packageInfo.packageName);
			classLocator = extendClassName(classLocator, packageInfo.packageName);
			classMarkup = extendClassName(classMarkup, packageInfo.packageName);
			boolean supported = apiVersion >= MIN_VERSION && apiVersion <= MAX_VERSION;
			extensionItem = new ExtensionItem(name, title, packageInfo.packageName,
					packageInfo.versionName, versionCode, applicationInfo,
					fingerprints, apiVersion, supported, iconResId, updateUri,
					classConfiguration, classPerformer, classLocator, classMarkup);
		} else if (libExtension) {
			String source = data.getString(META_LIB_EXTENSION_SOURCE);
			Uri updateUri = source != null ? Uri.parse(source) : null;
			extensionItem = new ExtensionItem(name, title, packageInfo.packageName,
					packageInfo.versionName, versionCode, applicationInfo, fingerprints, updateUri);
		} else {
			throw new RuntimeException();
		}
		Chan chan = null;
		if (fingerprints.equals(applicationFingerprints) ||
				Preferences.isExtensionTrusted(packageInfo.packageName, fingerprints.toString())) {
			if (extensionItem.type == ExtensionItem.Type.CHAN) {
				LoadChanResult result = loadChan(extensionItem, packageManager);
				chan = result.chan;
				extensionItem = extensionItem.changeLoadError(result.error);
				extensionItem = extensionItem.changeTrustState(chan != null);
			} else {
				extensionItem = extensionItem.changeTrustState(true);
			}
		}
		return new Extension(extensionItem, chan);
	}

	private static String readExtensionName(PackageInfo packageInfo, boolean chanExtension, boolean libExtension) {
		if (!chanExtension && !libExtension) {
			return null;
		}
		PackageManager packageManager = MainApplication.getInstance().getPackageManager();
		ApplicationInfo applicationInfo;
		try {
			applicationInfo = packageManager.getApplicationInfo(packageInfo.packageName,
					PackageManager.GET_META_DATA);
		} catch (PackageManager.NameNotFoundException e) {
			return null;
		}
		Bundle data = applicationInfo.metaData;
		if (data == null) {
			Log.e("ChanManager", "Missing extension metadata: " + packageInfo.packageName);
			return null;
		}
		return data.getString(chanExtension ? META_CHAN_EXTENSION_NAME
				: libExtension ? META_LIB_EXTENSION_NAME : null);
	}

	private static LoadChanResult loadChan(ExtensionItem chanItem, PackageManager packageManager) {
		if (chanItem.supported) {
			String chanName = chanItem.name;
			try {
				ClassLoader classLoader;
				Context application = MainApplication.getInstance();
				Context resourceContext;
				if (chanItem.builtIn) {
					classLoader = ChanManager.class.getClassLoader();
					resourceContext = application;
				} else {
					String nativeLibraryDir = chanItem.applicationInfo.nativeLibraryDir;
					if (nativeLibraryDir != null && !new File(nativeLibraryDir).exists()) {
						nativeLibraryDir = null;
					}
					String dexPath = chanItem.applicationInfo.sourceDir;
					ClassLoader parent = ChanManager.class.getClassLoader();
					classLoader = new DelegateLastClassLoader(dexPath, nativeLibraryDir, parent);
					// Resources only: do not load package code or bypass its security through this context.
					resourceContext = application.createPackageContext(chanItem.packageName, 0);
				}
				ChanResources resources = new ChanResources(resourceContext, LocaleManager.getInstance()
						.createEffectiveConfiguration(application.getResources().getConfiguration()));
				Chan.Provider chanProvider = new Chan.Provider(null);
				ChanConfiguration configuration = ChanConfiguration.INITIALIZER.initialize(classLoader,
						chanItem.classConfiguration, chanName, chanProvider, resources);
				ChanPerformer performer = ChanPerformer.INITIALIZER.initialize(classLoader,
						chanItem.classPerformer, chanName, chanProvider, resources);
				ChanLocator locator = ChanLocator.INITIALIZER.initialize(classLoader,
						chanItem.classLocator, chanName, chanProvider, resources);
				ChanMarkup markup = ChanMarkup.INITIALIZER.initialize(classLoader,
						chanItem.classMarkup, chanName, chanProvider, resources);
				Chan chan = new Chan(chanName, chanItem.packageName, configuration, performer, locator, markup,
						chanItem.iconResId);
				chanProvider.set(chan);
				return new LoadChanResult(chan, null);
			} catch (Exception | LinkageError e) {
				e.printStackTrace();
				return new LoadChanResult(null, formatLoadChanError(e));
			}
		}
		return new LoadChanResult(null, "Unsupported API version: " + chanItem.apiVersion
				+ ", supported range: " + MIN_VERSION + ".." + MAX_VERSION);
	}

	private static String formatLoadChanError(Throwable throwable) {
		StringBuilder builder = new StringBuilder();
		builder.append(throwable.getClass().getName());
		String message = throwable.getMessage();
		if (!StringUtils.isEmpty(message)) {
			builder.append(": ").append(message);
		}
		StackTraceElement[] stackTrace = throwable.getStackTrace();
		int count = Math.min(stackTrace.length, 4);
		for (int i = 0; i < count; i++) {
			builder.append('\n').append("at ").append(stackTrace[i]);
		}
		Throwable cause = throwable.getCause();
		if (cause != null) {
			builder.append('\n').append("caused by ").append(cause.getClass().getName());
			String causeMessage = cause.getMessage();
			if (!StringUtils.isEmpty(causeMessage)) {
				builder.append(": ").append(causeMessage);
			}
		}
		return builder.toString();
	}

	public static boolean isObsoleteWebmExtensionName(String name) {
		return "webm".equals(name) || "webm2".equals(name);
	}

	public void loadLibraries() {
		if (Preferences.isUseVideoPlayer()) {
			VideoPlayer.loadLibraries(MainApplication.getInstance());
		}
	}

	public void changeUntrustedExtensionState(String extensionName, boolean trusted) {
		Extension extension = extensions.get(extensionName);
		if (extension == null || extension.item.trustState != ExtensionItem.TrustState.UNTRUSTED) {
			return;
		}
		if (trusted) {
			Preferences.setExtensionTrusted(extension.item.packageName, extension.item.fingerprints.toString());
			if (extension.item.type == ExtensionItem.Type.CHAN) {
				LoadChanResult result = loadChan(extension.item, MainApplication.getInstance().getPackageManager());
				Chan chan = result.chan;
				ExtensionItem extensionItem = extension.item.changeLoadError(result.error);
				Extension newExtension = new Extension(extensionItem.changeTrustState(chan != null), chan);
				updateExtensions(newExtension, null, chan != null);
				if (chan != null) {
					for (Callback callback : observable) {
						callback.onChanInstalled(chan);
					}
				}
			} else if (extension.item.type == ExtensionItem.Type.LIBRARY) {
				Extension newExtension = new Extension(extension.item.changeTrustState(true), null);
				updateExtensions(newExtension, null, false);
			}
		} else {
			Extension newExtension = new Extension(extension.item.changeTrustState(false), null);
			updateExtensions(newExtension, null, false);
		}
	}

	public static final class Initializer {
		public static class Holder {
			public final String chanName;
			public final Chan.Provider chanProvider;
			final ChanResources chanResources;

			private Holder(String chanName, Chan.Provider chanProvider, ChanResources resources) {
				this.chanName = chanName;
				chanResources = resources;
				this.chanProvider = chanProvider;
			}
		}

		private Holder holder;

		@SuppressWarnings("unchecked")
		<T extends Chan.Linked> T initialize(ClassLoader classLoader, String className, String chanName,
				Chan.Provider chanProvider, ChanResources resources) throws LinkageError, Exception {
			synchronized (this) {
				holder = new Holder(chanName, chanProvider, resources);
				T result;
				try {
					result = (T) Class.forName(className, false, classLoader).getDeclaredConstructor().newInstance();
				} finally {
					holder = null;
				}
				result.init();
				return result;
			}
		}

		public Holder consume() {
			if (holder != null) {
				Holder holder = this.holder;
				this.holder = null;
				return holder;
			} else {
				throw new IllegalStateException("You can't initiate instance of this object by yourself.");
			}
		}
	}

	private static class ExtensionsIterable<T> implements Iterable<T> {
		public interface FilterMap<T> {
			T filterMap(Extension extension);
		}

		private final Collection<Extension> extensions;
		private final FilterMap<T> filterMap;

		private ExtensionsIterable(Collection<Extension> extensions, FilterMap<T> filterMap) {
			this.extensions = extensions;
			this.filterMap = filterMap;
		}

		@NonNull
		@Override
		public Iterator<T> iterator() {
			Iterator<Extension> iterator = extensions.iterator();
			return new Iterator<T>() {
				private T next;

				private boolean findNext() {
					while (iterator.hasNext()) {
						T next = filterMap.filterMap(iterator.next());
						if (next != null) {
							this.next = next;
							return true;
						}
					}
					return false;
				}

				@Override
				public boolean hasNext() {
					return next != null || findNext();
				}

				@Override
				public T next() {
					if (next == null && !findNext()) {
						throw new NoSuchElementException();
					}
					T next = this.next;
					this.next = null;
					return next;
				}
			};
		}
	}

	private static final ExtensionsIterable.FilterMap<ExtensionItem> FILTER_MAP_EXTENSION_ITEMS
			= extension -> extension.item;
	private static final ExtensionsIterable.FilterMap<Chan> FILTER_MAP_ALL_CHANS
			= extension -> extension.chan;
	private static final ExtensionsIterable.FilterMap<Chan> FILTER_MAP_AVAILABLE_CHAN_NAMES
			= extension -> extension.chan != null && Preferences.isChanEnabled(extension.item.name)
					? extension.chan : null;

	public Iterable<ExtensionItem> getExtensionItems() {
		return new ExtensionsIterable<>(extensions.values(), FILTER_MAP_EXTENSION_ITEMS);
	}

	public ExtensionItem getFirstUntrustedExtension() {
		for (Extension extension : extensions.values()) {
			if (extension.item.trustState == ExtensionItem.TrustState.UNTRUSTED) {
				return extension.item;
			}
		}
		return null;
	}

	public List<String> getArchiveChanNames(String chanName) {
		List<String> list = archiveMap.get(chanName);
		return list != null ? Collections.unmodifiableList(list) : Collections.emptyList();
	}

	public boolean isExistingChanName(String chanName) {
		Extension extension = extensions.get(chanName);
		return extension != null && extension.item.type == ExtensionItem.Type.CHAN;
	}

	public boolean isBuiltInChan(String chanName) {
		Extension extension = extensions.get(chanName);
		return extension != null && extension.item.type == ExtensionItem.Type.CHAN && extension.item.builtIn;
	}

	public Iterable<Chan> getAllChans() {
		return new ExtensionsIterable<>(extensions.values(), FILTER_MAP_ALL_CHANS);
	}

	public Iterable<Chan> getAvailableChans() {
		return new ExtensionsIterable<>(extensions.values(), FILTER_MAP_AVAILABLE_CHAN_NAMES);
	}

	public boolean hasMultipleAvailableChans() {
		int count = 0;
		for (Extension extension : extensions.values()) {
			if (extension.chan != null && Preferences.isChanEnabled(extension.item.name) && ++count >= 2) {
				return true;
			}
		}
		return false;
	}

	public int compareChanNames(String lhs, String rhs) {
		if (sortedExtensionNames == null) {
			sortedExtensionNames = Collections.unmodifiableList(new ArrayList<>(extensions.keySet()));
		}
		return sortedExtensionNames.indexOf(lhs) - sortedExtensionNames.indexOf(rhs);
	}

	public Chan getDefaultChan() {
		for (Extension extension : extensions.values()) {
			if (extension.chan != null && Preferences.isChanEnabled(extension.item.name)) {
				return extension.chan;
			}
		}
		return null;
	}

	String getChanNameByHost(String host) {
		if (host != null) {
			for (Extension extension : extensions.values()) {
				if (extension.chan != null && Preferences.isChanEnabled(extension.item.name)
						&& extension.chan.locator.isChanHost(host)) {
					return extension.item.name;
				}
			}
		}
		return null;
	}

	private void notifyChanEnabledChanged(String chanName) {
		Extension extension = extensions.get(chanName);
		if (extension == null || extension.chan == null) {
			return;
		}
		boolean enabled = Preferences.isChanEnabled(chanName);
		for (Callback callback : observable) {
			if (enabled) {
				callback.onChanInstalled(extension.chan);
			} else {
				callback.onChanUninstalled(extension.chan);
			}
		}
	}

	public ChanIconDrawable getIcon(Chan chan) {
		if (chan == null) {
			return null;
		}
		if (chan.name != null) {
			Chan current = getChan(chan.name);
			if (current.name != null) chan = current;
		}
		Resources resources = chan.configuration.getResources();
		Drawable drawable = null;
		if (chan.iconResId != 0) {
			try {
				drawable = resources.getDrawable(chan.iconResId, null);
			} catch (Resources.NotFoundException e) {
				// An invalid or removed icon must not prevent loading the extension.
			}
		}
		// The tab artwork needs both colors to keep the glasses and face readable.
		boolean preserveColors = drawable != null && BUILTIN_SOYJAK_NAME.equals(chan.name)
				&& chan.iconResId == R.drawable.ic_custom_soyjak;
		if (drawable == null) {
			resources = MainApplication.getInstance().getResources();
			drawable = resources.getDrawable(R.drawable.ic_extension, null);
		}
		Drawable.ConstantState state = drawable.getConstantState();
		return new ChanIconDrawable((state != null ? state.newDrawable(resources)
				: drawable).mutate(), preserveColors);
	}

	public void updateConfiguration(Configuration newConfig) {
		fallbackChan.configuration.updateResources(newConfig);
		for (Extension extension : extensions.values()) {
			if (extension.chan != null) {
				extension.chan.configuration.updateResources(newConfig);
			}
		}
	}

	public boolean isExtensionPackage(String packageName) {
		for (Extension extension : extensions.values()) {
			if (packageName.equals(extension.item.packageName)) {
				return true;
			}
		}
		return false;
	}

	private static Fingerprints extractFingerprints(PackageInfo packageInfo) {
		HashSet<String> fingerprints = new HashSet<>();
		android.content.pm.Signature[] signaturesArray = packageInfo.signingInfo != null
				? packageInfo.signingInfo.getApkContentsSigners() : null;
		List<android.content.pm.Signature> signatures = signaturesArray != null
				? Arrays.asList(signaturesArray) : Collections.emptyList();
		for (android.content.pm.Signature signature : signatures) {
			if (signature != null) {
				fingerprints.add(StringUtils.formatHex(Hasher
						.getInstanceSha256().calculate(signature.toByteArray())));
			}
		}
		return new Fingerprints(Collections.unmodifiableSet(fingerprints));
	}

	public Fingerprints getApplicationFingerprints() {
		return applicationFingerprints;
	}

	public Fingerprints getFingerprints(File file) {
		PackageManager packageManager = MainApplication.getInstance().getPackageManager();
		PackageInfo packageInfo;
		try {
			packageInfo = packageManager.getPackageArchiveInfo(file.getPath(), PACKAGE_MANAGER_SIGNATURE_FLAGS);
		} catch (Exception e) {
			e.printStackTrace();
			return null;
		}
		if (packageInfo == null) {
			Log.e("ChanManager", "Invalid package file: " + file.getName());
			return null;
		}
		return extractFingerprints(packageInfo);
	}

	Chan getFallbackChan() {
		return fallbackChan;
	}

	Chan getChan(String chanName) {
		Extension extension = extensions.get(chanName);
		Chan chan = extension != null ? extension.chan : null;
		return chan != null ? chan : fallbackChan;
	}

	private boolean restartRequired = false;

	public boolean isRestartRequired() {
		return restartRequired;
	}

	public final WeakObservable<Callback> observable = new WeakObservable<>();
}

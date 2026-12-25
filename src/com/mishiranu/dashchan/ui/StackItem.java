package com.mishiranu.dashchan.ui;

import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;

public class StackItem implements Parcelable {
	public interface ReplaceFragment {
		Fragment replace(Fragment fragment);
	}

	public interface SaveFragment {
		Fragment.SavedState save(FragmentManager fragmentManager, Fragment fragment);
	}

	public final String className;
	public final Bundle arguments;
	public final Fragment.SavedState savedState;
	final Object backPreviewKey;

	public StackItem(String className, Bundle arguments, Fragment.SavedState savedState) {
		this.className = className;
		this.arguments = arguments;
		this.savedState = savedState;
		backPreviewKey = ContentFragment.readBackPreviewKey(arguments);
		ContentFragment.registerRestoredBackPreviewRoute(arguments);
	}

	public StackItem(FragmentManager fragmentManager, Fragment fragment, SaveFragment saveFragment) {
		this(fragment.getClass().getName(), fragment instanceof ContentFragment
				? ((ContentFragment) fragment).copyBackPreviewArguments() : fragment.getArguments(), saveFragment != null
				? saveFragment.save(fragmentManager, fragment) : fragmentManager.saveFragmentInstanceState(fragment));
	}

	public Fragment create(ReplaceFragment replaceFragment) {
		// Older test installs could persist this GitHub-only settings screen in saved-pages.
		// Its nested dialogs and scroll state do not belong to the F-Droid security screen.
		if (!com.mishiranu.dashchan.BuildConfig.ENABLE_EXPERIMENTAL_SECURITY_SETTINGS
				&& "com.mishiranu.dashchan.ui.preference.DataRetentionFragment".equals(className)) {
			Fragment security = new com.mishiranu.dashchan.ui.preference.SecurityFragment();
			return replaceFragment != null ? replaceFragment.replace(security) : security;
		}
		Fragment fragment;
		try {
			fragment = (Fragment) Class.forName(className).getDeclaredConstructor().newInstance();
		} catch (ReflectiveOperationException e) {
			throw new RuntimeException(e);
		}
		if (arguments != null) {
			fragment.setArguments(new Bundle(arguments));
		}
		if (replaceFragment != null) {
			fragment = replaceFragment.replace(fragment);
			// Reusing scroll/retained data for another logical page must not reuse its pixels.
			if (fragment instanceof ContentFragment) ((ContentFragment) fragment).resetBackPreviewKey();
		}
		if (savedState != null) {
			fragment.setInitialSavedState(savedState);
		}
		return fragment;
	}

	@Override
	public int describeContents() {
		return 0;
	}

	@Override
	public void writeToParcel(Parcel dest, int flags) {
		dest.writeString(className);
		dest.writeByte((byte) (arguments != null ? 1 : 0));
		if (arguments != null) {
			// Refresh only the serialized copy; never mutate the live navigation arguments.
			Bundle copy = new Bundle(arguments);
			if (backPreviewKey != null) ContentFragment.stampBackPreviewProcess(copy);
			copy.writeToParcel(dest, flags);
		}
		dest.writeByte((byte) (savedState != null ? 1 : 0));
		if (savedState != null) {
			savedState.writeToParcel(dest, flags);
		}
	}

	public static final Creator<StackItem> CREATOR = new Creator<StackItem>() {
		@Override
		public StackItem createFromParcel(Parcel in) {
			String className = in.readString();
			Bundle arguments = in.readByte() != 0 ? Bundle.CREATOR.createFromParcel(in) : null;
			if (arguments != null) {
				arguments.setClassLoader(getClass().getClassLoader());
			}
			Fragment.SavedState savedState = in.readByte() != 0
					? Fragment.SavedState.CREATOR.createFromParcel(in) : null;
			return new StackItem(className, arguments, savedState);
		}

		@Override
		public StackItem[] newArray(int size) {
			return new StackItem[size];
		}
	};
}

package com.mishiranu.dashchan.ui.posting;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Process;
import com.mishiranu.dashchan.BuildConfig;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;

/** Picker, not a viewer: launch without a source URI. Only import the returned, readable content. */
final class AttachmentGalleryExternal {
	static final String URIS = "externalUris", COUNT = "externalCount";

	static Intent chooser(Collection<String> allowed, int slots, CharSequence title) {
		ArrayList<String> types = PostingAttachmentsController.buildMimeTypeList(allowed);
		Intent pick = new Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE);
		if (types.size() == 1) pick.setType(types.get(0));
		else {
			String common = null;
			for (String type : types) {
				int slash = type.indexOf('/');
				String family = slash > 0 ? type.substring(0, slash) : "*";
				if (common == null) common = family;
				else if (!common.equals(family)) { common = "*"; break; }
			}
			pick.setType((common != null ? common : "*") + "/*");
			if (!types.isEmpty() && !types.contains("*/*")) pick.putExtra(Intent.EXTRA_MIME_TYPES, types.toArray(new String[0]));
		}
		pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, slots > 1);
		return Intent.createChooser(pick, title);
	}

	static boolean readable(Context c, Uri uri) {
		if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null) return false;
		String authority = uri.getAuthority();
		authority = authority.substring(authority.lastIndexOf('@') + 1);
		if (authority.isEmpty() || BuildConfig.FILE_PROVIDER_AUTHORITY.equalsIgnoreCase(authority)
				|| (c.getPackageName() + ".security.session").equalsIgnoreCase(authority)) return false;
		return c.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
				== PackageManager.PERMISSION_GRANTED;
	}

	static boolean allows(Collection<String> allowed, String mime) {
		if (mime == null || !mime.contains("/") || mime.contains("*")) return false;
		if (allowed.isEmpty()) return true;
		for (String pattern : allowed) if (ClipDescription.compareMimeTypes(mime, pattern)) return true;
		return false;
	}

	static Bundle collect(Context c, Intent data, int slots, Bundle existing) {
		Bundle result = new Bundle();
		LinkedHashSet<Uri> seen = new LinkedHashSet<>();
		ArrayList<String> accepted = new ArrayList<>();
		if (data != null && (data.getFlags() & Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0) {
			if (data.getData() != null) seen.add(data.getData());
			ClipData clip = data.getClipData();
			for (int i=0; clip != null && i<clip.getItemCount(); i++) {
				Uri u = clip.getItemAt(i).getUri(); if (u != null) seen.add(u);
			}
			for (Uri u : seen) {
				if (accepted.size() >= slots) break;
				if (!existing.containsKey(u.toString()) && readable(c, u)) accepted.add(u.toString());
			}
		}
		result.putStringArrayList(URIS, accepted); result.putInt(COUNT, seen.size());
		return result;
	}
	private AttachmentGalleryExternal() {}
}

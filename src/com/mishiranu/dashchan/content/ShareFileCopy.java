package com.mishiranu.dashchan.content;

import com.mishiranu.dashchan.util.IOUtils;
import java.io.File;

final class ShareFileCopy {
	private ShareFileCopy() {}

	/** Destination is a new, private staging file, never the original user's file. */
	static boolean copy(File source, File destination) {
		if (com.mishiranu.dashchan.content.security.VaultStreams.protectedFile(destination)) {
			try (java.io.InputStream input = com.mishiranu.dashchan.content.security.VaultStreams.read(source);
					java.io.OutputStream output = com.mishiranu.dashchan.content.security.VaultStreams.write(destination)) {
				IOUtils.copyStream(input, output);
				return true;
			} catch (java.io.IOException e) { destination.delete(); return false; }
		}
		if (IOUtils.copyInternalFile(source, destination)) return true;
		destination.delete();
		return false;
	}
}

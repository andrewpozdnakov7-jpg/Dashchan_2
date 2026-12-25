package com.mishiranu.dashchan.content.security;

import android.content.Context;
import android.net.Uri;
import android.util.Pair;
import chan.util.DataFile;
import com.mishiranu.dashchan.content.LocalArchiveManager;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.Preferences;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javax.crypto.Mac;

/** App-owned archive tree. The same logical names are used by the existing snapshot
 * and ZIP validation code. No decrypted file or provider URI escapes through getFileOrUri. */
public final class VaultArchive extends DataFile {
	private final String name, token;
	private final VaultArchive parent;
	private final File physical;
	private final VaultKeys.Session session;
	private VaultArchive(VaultKeys.Session session) {
		super(Target.DOWNLOADS, "");
		this.session = session;
		name = token = "";
		parent = null;
		physical = new File(MainApplication.getInstance().getFilesDir(), "vault-archives-v1");
	}
	private VaultArchive(VaultArchive parent, String name) {
		super(Target.DOWNLOADS, parent.getRelativePath().isEmpty() ? name : parent.getRelativePath() + "/" + name);
		if (!isValidSegment(name) || name.contains("/") || name.contains("\\") || name.indexOf(0) >= 0)
			throw new IllegalArgumentException("Invalid archive segment");
		this.name = name;
		this.parent = parent;
		session = parent.session;
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(session.names());
			token = android.util.Base64.encodeToString(mac.doFinal(VaultKeys.bytes(getRelativePath())),
					android.util.Base64.URL_SAFE | android.util.Base64.NO_WRAP | android.util.Base64.NO_PADDING);
			physical = new File(parent.physical, token);
		} catch (Exception e) { throw new IllegalStateException("Archive locked", e); }
	}
	public static DataFile root() {
		if (!ProfileVault.enabled()) return DataFile.obtain(Target.DOWNLOADS, "");
		if (ProfileVault.migrating()) return new VaultArchive((VaultKeys.Session) null);
		try { return new VaultArchive(ProfileVault.require()); }
		catch (IOException e) { return new VaultArchive((VaultKeys.Session) null); }
	}
	public static boolean isCurrentRoot(DataFile root) {
		if (root instanceof VaultArchive vault) return ProfileVault.enabled() && !ProfileVault.migrating()
				&& vault.parent == null && vault.ready();
		return !ProfileVault.enabled() && root != null;
	}
	public static DataFile directory() { return root().getChild(LocalArchiveManager.DIRECTORY_ARCHIVE); }

	public static File restoredArchiveDirectory() {
		return new File(MainApplication.getInstance().getFilesDir(), VaultExit.ARCHIVES);
	}

	public static List<DataFile> restoredArchiveSets() {
		DataFile parent = ProfileVault.enabled() ? root().getChild(VaultExit.ARCHIVE_SETS)
				: DataFile.obtain(Target.RESTORED_ARCHIVES, "");
		List<DataFile> children = parent.getChildren();
		ArrayList<DataFile> sets = new ArrayList<>();
		if (children != null) {
			for (DataFile child : children) {
				if (child.isDirectory() && VaultExit.groupId(child.getName())) sets.add(child);
			}
		}
		return sets;
	}

	static void protectRestoredArchives(Context context, VaultKeys.Session lease, VaultProgress progress) throws IOException {
		File ordinary = new File(context.getFilesDir(), VaultExit.ARCHIVES);
		if (!ordinary.exists()) return;
		File[] groups = ordinary.listFiles();
		if (groups == null || Files.isSymbolicLink(ordinary.toPath())) throw new IOException("Cannot list restored archives");
		VaultArchive target = new VaultArchive(new VaultArchive(lease), VaultExit.ARCHIVE_SETS);
		for (File group : groups) {
			ProfileVault.migrationId();
			if (!VaultExit.groupId(group.getName()) || !group.isDirectory() || Files.isSymbolicLink(group.toPath())) {
				throw new IOException("Invalid restored archive directory");
			}
			protectRestoredGroup(target, group, group.getName(), 0, progress);
			ProfileVault.migrationId();
			PrivacyResetFiles.delete(group);
			VaultStreams.sync(ordinary);
		}
	}

	private static void protectRestoredGroup(VaultArchive target, File directory, String prefix, int depth,
			VaultProgress progress)
			throws IOException {
		if (depth > 32) throw new IOException("Archive nesting too deep");
		File[] files = directory.listFiles();
		if (files == null) throw new IOException("Restored archive unavailable");
		for (File item : files) {
			ProfileVault.migrationId();
			VaultExit.child(directory, item.getName());
			String path = prefix + "/" + item.getName();
			if (item.isDirectory()) protectRestoredGroup(target, item, path, depth + 1, progress);
			else if (item.isFile()) {
				try (InputStream input = new FileInputStream(item)) {
					target.importFile(path, input, item.length(), item.lastModified(), progress);
					progress.file();
				}
			} else throw new IOException("Invalid restored archive file");
		}
	}
	@Override public Pair<File, Uri> getFileOrUri() { return new Pair<>(null, null); }
	@Override public String getName() { return name; }
	public static boolean needsSessionRefresh(DataFile file) {
		return file instanceof VaultArchive vault && !vault.ready();
	}

	public static boolean sameProtectedProfile(DataFile oldFile, DataFile newFile) {
		return oldFile instanceof VaultArchive old && newFile instanceof VaultArchive current
				&& old.session != null && current.ready() && old.session.id.equals(current.session.id);
	}

	private boolean ready() {
		try { return session != null && ProfileVault.require() == session; }
		catch (IOException e) { return false; }
	}
	@Override public boolean exists() { return ready() && physical.exists(); }
	@Override public boolean isDirectory() { return exists() && physical.isDirectory(); }
	@Override public long getLastModified() { return exists() ? physical.lastModified() : 0L; }
	@Override public DataFile getChild(String relative) {
		if (!ready()) return this;
		VaultArchive child = this;
		for (String segment : relative.split("/")) {
			if (!segment.isEmpty()) child = new VaultArchive(child, segment);
		}
		return child;
	}
	private File index() { return new File(parent.physical, token + ".idx"); }
	private static void publish(File temp, File dest) throws IOException {
		Files.move(temp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
		VaultStreams.sync(dest.getParentFile());
	}
	private void prepare(boolean directory) throws IOException {
		if (!ready()) throw new IOException("Archive locked");
		if (parent != null) {
			parent.prepare(true);
			if (!index().isFile()) {
				File temp = File.createTempFile("idx", ".tmp", parent.physical);
				try {
					try (FileOutputStream out = new FileOutputStream(temp)) {
						out.write(ProfileVault.encode("name/" + token, VaultKeys.bytes(name)));
						out.getFD().sync();
					}
					publish(temp, index());
				} finally { temp.delete(); }
			}
		}
		if (directory && !physical.isDirectory() && !physical.mkdir() && !physical.isDirectory())
			throw new IOException("Cannot create protected directory");
	}
	@Override public List<DataFile> getChildren() {
		if (!ready()) return null;
		if (!exists()) return new ArrayList<>();
		File[] entries = physical.listFiles();
		if (entries == null) return null;
		ArrayList<DataFile> result = new ArrayList<>();
		try {
			for (File entry : entries) {
				String t = entry.getName();
				if (t.endsWith(".idx") || t.endsWith(".tmp")) continue;
				if (!t.matches("[A-Za-z0-9_-]{43}") || Files.isSymbolicLink(entry.toPath())) return null;
				File meta = new File(physical, t + ".idx");
				if (meta.length() > 8192) return null;
				String decoded = new String(ProfileVault.decode("name/" + t, Files.readAllBytes(meta.toPath())), StandardCharsets.UTF_8);
				VaultArchive child = new VaultArchive(this, decoded);
				if (!t.equals(child.token)) return null;
				result.add(child);
			}
			return result;
		} catch (IOException | RuntimeException e) { return null; }
	}
	@Override public boolean delete() {
		if (!ready() || parent == null) return false;
		if (physical.exists() && !physical.delete()) return false;
		return !index().exists() || index().delete();
	}
	@Override public InputStream openInputStream() throws IOException {
		if (!ready() || parent == null) throw new IOException("Archive locked");
		return VaultStreams.read(physical, "archive/" + getRelativePath());
	}
	@Override public OutputStream openOutputStream() throws IOException {
		throw new IOException("Protected archives require explicit commit");
	}
	public static ArchiveWrite begin(DataFile file, boolean truncate) throws IOException {
		if (file instanceof VaultArchive vault) return vault.begin();
		if (ProfileVault.enabled()) throw new IOException("Unprotected archive destination");
		if (file.getTarget().isExternal()) return ArchiveWrite.beginDocument(file, false);
		return new ArchiveWrite(new ArchiveWrite.Backend() {
			@Override public InputStream staged() throws IOException { return file.openInputStream(); }
			@Override public void publish(byte[] digest, java.util.function.BooleanSupplier permitted) {}
			@Override public void discard() {}
		}, truncate ? file.openTruncatedOutputStream() : file.openOutputStream(), null);
	}
	private ArchiveWrite begin() throws IOException {
		if (parent == null || ProfileVault.migrating()) throw new IOException("Invalid archive destination");
		prepare(false);
		String purpose = "archive/" + getRelativePath();
		java.security.MessageDigest digest = VaultStreams.sha256();
		File staging = File.createTempFile("arc", ".tmp", parent.physical);
		try {
			return new ArchiveWrite(new ArchiveWrite.Backend() {
				@Override public InputStream staged() throws IOException {
					if (!ready()) throw new IOException("Archive locked");
					return VaultStreams.read(staging, purpose);
				}
				@Override public void publish(byte[] expected, java.util.function.BooleanSupplier permitted) throws IOException {
					VaultStreams.verifyFinal(staging, purpose, expected);
					if (Thread.currentThread().isInterrupted() || !permitted.getAsBoolean() || !ready())
						throw new InterruptedIOException();
					VaultArchive.publish(staging, physical);
				}
				@Override public void discard() { staging.delete(); }
			}, VaultStreams.write(staging, purpose), digest);
		} catch (IOException | RuntimeException e) { staging.delete(); throw e; }
	}
	static VaultArchive importDirectory(VaultKeys.Session lease) throws IOException {
		if (!ProfileVault.migrating() || ProfileVault.require() != lease) throw new IOException("Import not authorized");
		return new VaultArchive(new VaultArchive(lease), LocalArchiveManager.DIRECTORY_ARCHIVE);
	}
	void collectImported(java.util.Set<String> paths, String prefix, int depth) throws IOException {
		if (depth > 4 || !ready()) throw new IOException("Invalid import state");
		List<DataFile> entries = getChildren();
		if (entries == null) throw new IOException("Protected inventory unavailable");
		for (DataFile child : entries) {
			String path = prefix + child.getName();
			if (child.isDirectory()) ((VaultArchive) child).collectImported(paths, path + "/", depth + 1);
			else if (!paths.add(path)) throw new IOException("Duplicate import path");
		}
	}
	boolean importFile(String path, InputStream input, long size, long modified, VaultProgress progress)
			throws IOException {
		if (!ready() || !ProfileVault.migrating()) throw new IOException("Invalid import session");
		VaultArchive dst = (VaultArchive) getChild(path);
		if (dst == this || !dst.ready()) throw new IOException("Missing import destination");
		String purpose = "archive/" + dst.getRelativePath();
		class Counted extends FilterInputStream {
			long bytes;
			Counted(InputStream stream) { super(stream); }
			@Override public int read(byte[] b, int off, int len) throws IOException {
				int n = super.read(b, off, len);
				if (n > 0) { bytes += n; progress.read(n); }
				return n;
			}
			void check() throws IOException {
				if (size >= 0 && bytes != size) throw new EOFException("Archive source length changed");
			}
		}
		Counted counted = new Counted(input);
		boolean exists = dst.exists();
		byte[] expected;
		if (exists) {
			expected = VaultStreams.digest(counted);
			counted.check();
		} else {
			dst.prepare(false);
			File temp = File.createTempFile("imp", ".tmp", dst.parent.physical);
			try {
				expected = VaultStreams.copyVerified(counted, temp, purpose);
				counted.check();
				if (!dst.ready() || Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
				if (modified > 0 && !temp.setLastModified(modified)) throw new IOException("Cannot preserve archive time");
				publish(temp, dst.physical);
			} finally { temp.delete(); }
		}
		VaultStreams.verifyFinal(dst.physical, purpose, expected);
		return exists;
	}
}

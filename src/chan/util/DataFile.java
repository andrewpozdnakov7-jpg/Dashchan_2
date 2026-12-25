package chan.util;

import com.mishiranu.dashchan.content.security.VaultStreams;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Pair;
import chan.annotation.Public;
import com.mishiranu.dashchan.content.CacheManager;
import com.mishiranu.dashchan.content.FileProvider;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.content.Preferences;
import com.mishiranu.dashchan.util.MimeTypes;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.BooleanSupplier;

@Public
public abstract class DataFile {
	public enum Target {
		CACHE(CacheManager.getInstance()::getMediaDirectory),
		UPDATES(FileProvider::getUpdatesDirectory),
		RESTORED_ARCHIVES(com.mishiranu.dashchan.content.security.VaultArchive::restoredArchiveDirectory),
		DOWNLOADS(SafFile.SafTarget.DOWNLOADS);

		private interface Directory {
			File getDirectory();
		}

		private final SafFile.SafTarget safTarget;
		private final Directory directory;

		Target(Directory directory) {
			this.safTarget = null;
			this.directory = directory;
		}

		Target(SafFile.SafTarget safTarget) {
			this.safTarget = safTarget;
			this.directory = null;
		}

		public boolean isExternal() {
			return safTarget != null;
		}
	}

	public static boolean isValidSegment(String segment) {
		return segment != null && !segment.isEmpty() && !segment.equals(".") && !segment.equals("..");
	}

	private static String validatePath(String path) {
		if (StringUtils.isEmpty(path)) {
			return "";
		} else {
			StringBuilder newPath = new StringBuilder();
			for (String segment : path.split("/")) {
				if (isValidSegment(segment)) {
					if (newPath.length() > 0) {
						newPath.append('/');
					}
					newPath.append(segment);
				}
			}
			return newPath.toString();
		}
	}

	public static DataFile obtain(Target target, String path) {
		if (target.safTarget != null) {
			return new SafFile(target, validatePath(path));
		} else {
			return new RegularFile(target, validatePath(path));
		}
	}

	/** A single export destination chosen explicitly in the system folder picker. */
	public static DataFile obtainExportDocument(Uri tree, String name) throws IOException {
		if (tree == null || !DocumentsContract.isTreeUri(tree) || !isValidSegment(name)
				|| name.contains("/") || name.contains("\\")) throw new IOException("Invalid export destination");
		Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
		return new SafFile(Target.DOWNLOADS, name, SafFile.resolveChild(root, name));
	}

	public static DataFile obtainCacheFile(File file) {
		return new RegularFile(Target.CACHE, file.getName(), file.getParentFile());
	}

	private final Target target;
	private final String path;

	protected DataFile(Target target, String path) {
		this.target = target;
		this.path = path;
	}

	public Target getTarget() {
		return target;
	}

	public String getRelativePath() {
		return path;
	}

	public abstract Pair<File, Uri> getFileOrUri();

	public abstract boolean exists();

	@Public
	public abstract String getName();

	@Public
	public abstract boolean isDirectory();

	@Public
	public abstract long getLastModified();

	@Public
	public abstract DataFile getChild(String path);

	@Public
	public abstract List<DataFile> getChildren();

	@Public
	public abstract boolean delete();

	@Public
	public abstract InputStream openInputStream() throws IOException;

	@Public
	public abstract OutputStream openOutputStream() throws IOException;

	/** Open for a full replacement when older bytes must be discarded. */
	public OutputStream openTruncatedOutputStream() throws IOException {
		return openOutputStream();
	}

	/** A staged document owns only the exact URIs it creates. */
	public interface StagedDocument {
		OutputStream openOutput() throws IOException;
		InputStream openInput() throws IOException;
		default void publish(BooleanSupplier permitted) throws IOException { publish(null, permitted); }
		void publish(byte[] expectedDigest, BooleanSupplier permitted) throws IOException;
		void discard();
	}

	public static final String TRANSFER_PREFERENCES = "saf-transfer-journal";

	public static void recoverStagedDownloads(Context context) {
		SafTransferJournal.recover(context);
	}

	public final StagedDocument stageDocument(boolean allowAlternateName) throws IOException {
		if (this instanceof SafFile saf) return saf.stage(allowAlternateName);
		throw new IOException("Not a document-provider file");
	}

	private static class RegularFile extends DataFile {
		private final File directory;
		private final File file;

		private RegularFile(Target target, String path) {
			this(target, path, null);
		}

		private RegularFile(Target target, String path, File directory) {
			super(target, path);
			if (target.directory == null) {
				throw new IllegalArgumentException("Target requires SAF");
			}
			this.directory = directory != null ? directory : target.directory.getDirectory();
			file = StringUtils.isEmpty(path) ? this.directory
					: target == Target.CACHE && com.mishiranu.dashchan.content.security.VaultCacheFiles.packed(this.directory)
					? com.mishiranu.dashchan.content.security.VaultCacheFiles.child(this.directory, path)
					: new File(this.directory, path);
		}

		@Override
		public Pair<File, Uri> getFileOrUri() {
			return new Pair<>(file, null);
		}

		@Override
		public boolean exists() {
			return file.exists();
		}

		@Override
		public String getName() {
			return file.getName();
		}

		@Override
		public boolean isDirectory() {
			return file.isDirectory();
		}

		@Override
		public long getLastModified() {
			return file.lastModified();
		}

		@Override
		public DataFile getChild(String path) {
			String relativePath = getRelativePath();
			if (StringUtils.isEmpty(path)) {
				return this;
			} else if (relativePath.isEmpty()) {
				return new RegularFile(getTarget(), validatePath(path), directory);
			} else {
				return new RegularFile(getTarget(), validatePath(relativePath + "/" + path), directory);
			}
		}

		@Override
		public List<DataFile> getChildren() {
			String[] names = file.list();
			if (names != null) {
				ArrayList<DataFile> files = new ArrayList<>(names.length);
				for (String name : names) {
					files.add(getChild(name));
				}
				return files;
			}
			return null;
		}

		@Override
		public boolean delete() {
			return file.delete();
		}

		@Override
		public InputStream openInputStream() throws IOException {
			return VaultStreams.read(file);
		}

		@Override
		public OutputStream openOutputStream() throws IOException {
			file.getParentFile().mkdirs();
			return VaultStreams.write(file);
		}
	}

	private static class SafFile extends DataFile {
		private enum SafTarget {
			DOWNLOADS(Preferences::getDownloadUriTree);

			private interface UriTree {
				Uri getUriTree(Context context);
			}

			private final UriTree uriTree;

			SafTarget(UriTree uriTree) {
				this.uriTree = uriTree;
			}
		}

		private enum CursorExtra {LOADING, ERROR}

		private static class Resolution {
			public final Uri documentUri;
			public final String unresolvedPath;
			public final CursorExtra cursorExtra;
			public final boolean isDirectory;
			public final long lastModified;

			private Resolution(Uri documentUri, String unresolvedPath, CursorExtra cursorExtra,
					boolean isDirectory, long lastModified) {
				this.documentUri = documentUri;
				this.unresolvedPath = unresolvedPath;
				this.cursorExtra = cursorExtra;
				this.isDirectory = isDirectory;
				this.lastModified = lastModified;
			}
		}

		private Resolution resolution;
		private String publishedPath;

		private SafFile(Target target, String path, Resolution resolution) {
			super(target, path);
			this.resolution = resolution;
		}

		private SafFile(Target target, String path) {
			this(target, path, resolveChild(getDocumentUriFromTree(target.safTarget), path));
		}

		private static ContentResolver getContentResolver() {
			return MainApplication.getInstance().getContentResolver();
		}

		private static Uri getDocumentUriFromTree(SafTarget safTarget) {
			Uri treeUri = safTarget.uriTree.getUriTree(MainApplication.getInstance());
			return treeUri != null ? DocumentsContract.buildDocumentUriUsingTree(treeUri,
					DocumentsContract.getTreeDocumentId(treeUri)) : null;
		}

		private static Resolution resolveChild(Uri documentUri, String path) {
			if (StringUtils.isEmpty(path)) {
				return new Resolution(documentUri, null, null, true, 0L);
			} else if (documentUri == null) {
				return new Resolution(null, path, null, false, 0L);
			} else {
				String[] segments = path.split("/");
				boolean success = true;
				CursorExtra cursorExtra = null;
				for (int i = 0; i < segments.length - 1; i++) {
					String segment = segments[i];
					Object uriOrExtra = findChildDocumentUriOrExtra(documentUri, segment, null);
					if (uriOrExtra instanceof Uri) {
						documentUri = (Uri) uriOrExtra;
						segments[i] = null;
					} else {
						success = false;
						cursorExtra = (CursorExtra) uriOrExtra;
						break;
					}
				}
				if (success) {
					String name = segments[segments.length - 1];
					ChildExtra childExtra = new ChildExtra();
					Object uriOrExtra = findChildDocumentUriOrExtra(documentUri, name, childExtra);
					if (uriOrExtra instanceof Uri) {
						return new Resolution((Uri) uriOrExtra, null, null,
								childExtra.isDirectory, childExtra.lastModified);
					} else {
						return new Resolution(documentUri, name, (CursorExtra) uriOrExtra, true, 0L);
					}
				} else {
					StringBuilder builder = new StringBuilder();
					for (String segment : segments) {
						if (segment != null) {
							if (builder.length() > 0) {
								builder.append('/');
							}
							builder.append(segment);
						}
					}
					return new Resolution(documentUri, builder.toString(), cursorExtra, true, 0L);
				}
			}
		}

		private static class ChildExtra {
			public boolean isDirectory;
			public long lastModified;
		}

		private static final String[] PROJECTION_CHILD_SIMPLE = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
				DocumentsContract.Document.COLUMN_DISPLAY_NAME};
		private static final String[] PROJECTION_CHILD_EXTRA = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
				DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
				DocumentsContract.Document.COLUMN_LAST_MODIFIED};

		private static Object findChildDocumentUriOrExtra(Uri documentUri, String displayName, ChildExtra childExtra) {
			String[] projection = childExtra != null ? PROJECTION_CHILD_EXTRA : PROJECTION_CHILD_SIMPLE;
			Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(documentUri,
					DocumentsContract.getDocumentId(documentUri));
			try (Cursor cursor = getContentResolver().query(childrenUri, projection, null, null, null)) {
				if (cursor == null) {
					return null;
				}
				boolean loading = cursor.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING);
				boolean error = cursor.getExtras().getBoolean(DocumentsContract.EXTRA_ERROR);
				while (cursor.moveToNext()) {
					if (displayName.toLowerCase(Locale.getDefault()).equals(StringUtils
							.emptyIfNull(cursor.getString(1)).toLowerCase(Locale.getDefault()))) {
						Uri childDocumentUri = DocumentsContract
								.buildDocumentUriUsingTree(documentUri, cursor.getString(0));
						if (childExtra != null) {
							childExtra.isDirectory = DocumentsContract.Document.MIME_TYPE_DIR
									.equals(cursor.getString(2));
							childExtra.lastModified = cursor.getLong(3);
						}
						return childDocumentUri;
					}
				}
				return loading ? CursorExtra.LOADING : error ? CursorExtra.ERROR : null;
			} catch (SecurityException e) {
				e.printStackTrace();
				return null;
			}
		}

		@Override
		public Pair<File, Uri> getFileOrUri() {
			Resolution resolution = this.resolution;
			return new Pair<>(null, exists(resolution) ? resolution.documentUri : null);
		}

		private static boolean exists(Resolution resolution) {
			return resolution.documentUri != null && resolution.unresolvedPath == null;
		}

		@Override
		public boolean exists() {
			return exists(resolution);
		}

		@Override
		public String getRelativePath() {
			return publishedPath != null ? publishedPath : super.getRelativePath();
		}

		@Override
		public String getName() {
			String relativePath = getRelativePath();
			if (relativePath.isEmpty()) {
				Uri documentUri = getDocumentUriFromTree(getTarget().safTarget);
				if (documentUri == null) {
					return null;
				}
				String[] projection = {DocumentsContract.Document.COLUMN_DISPLAY_NAME};
				try (Cursor cursor = getContentResolver().query(documentUri, projection, null, null, null)) {
					if (cursor == null) {
						return null;
					}
					if (cursor.moveToFirst()) {
						return cursor.getString(0);
					} else {
						return null;
					}
				} catch (SecurityException e) {
					e.printStackTrace();
					return null;
				}
			} else {
				int index = relativePath.lastIndexOf('/');
				return index >= 0 ? relativePath.substring(index + 1) : relativePath;
			}
		}

		@Override
		public boolean isDirectory() {
			return resolution.isDirectory;
		}

		@Override
		public long getLastModified() {
			return resolution.lastModified;
		}

		@Override
		public DataFile getChild(String path) {
			if (StringUtils.isEmpty(path)) {
				return this;
			} else {
				String relativePath = getRelativePath();
				String fullPath = validatePath(relativePath.isEmpty() ? path : relativePath + "/" + path);
				String unresolvedPath = validatePath(resolution.unresolvedPath != null
						? resolution.unresolvedPath + "/" + path : path);
				Resolution resolution = resolveChild(this.resolution.documentUri, unresolvedPath);
				return new SafFile(getTarget(), fullPath, resolution);
			}
		}

		@Override
		public List<DataFile> getChildren() {
			Resolution resolution = this.resolution;
			if (exists(resolution) && resolution.isDirectory) {
				Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(resolution.documentUri,
						DocumentsContract.getDocumentId(resolution.documentUri));
				try (Cursor cursor = getContentResolver().query(childrenUri,
						PROJECTION_CHILD_EXTRA, null, null, null)) {
					if (cursor == null) {
						return Collections.emptyList();
					}
					String relativePath = getRelativePath();
					ArrayList<DataFile> result = new ArrayList<>(cursor.getCount());
					while (cursor.moveToNext()) {
						Uri documentUri = DocumentsContract.buildDocumentUriUsingTree(childrenUri, cursor.getString(0));
						String name = cursor.getString(1);
						boolean isDirectory = DocumentsContract.Document.MIME_TYPE_DIR
								.equals(cursor.getString(2));
						long lastModified = cursor.getLong(3);
						String path = relativePath.isEmpty() ? name : relativePath + "/" + name;
						result.add(new SafFile(getTarget(), path, new Resolution(documentUri,
								null, null, isDirectory, lastModified)));
					}
					return result;
				} catch (SecurityException e) {
					e.printStackTrace();
					return null;
				}
			} else {
				return null;
			}
		}

		@Override
		public boolean delete() {
			Resolution resolution = this.resolution;
			if (exists(resolution)) {
				try {
					Uri documentUri = DocumentsContract.buildDocumentUriUsingTree(resolution.documentUri,
							DocumentsContract.getTreeDocumentId(resolution.documentUri));
					this.resolution = new Resolution(documentUri, getRelativePath(), null, false, 0L);
					return DocumentsContract.deleteDocument(getContentResolver(), resolution.documentUri);
				} catch (FileNotFoundException | SecurityException e) {
					e.printStackTrace();
				}
			}
			return false;
		}

		@Override
		public InputStream openInputStream() throws IOException {
			Resolution resolution = this.resolution;
			if (!exists(resolution)) {
				throw new FileNotFoundException("File not found");
			}
			try {
				return getContentResolver().openInputStream(resolution.documentUri);
			} catch (SecurityException e) {
				throw new IOException(e);
			}
		}

		@Override
		public OutputStream openOutputStream() throws IOException {
			return openOutputStream("w");
		}

		@Override
		public OutputStream openTruncatedOutputStream() throws IOException {
			return openOutputStream("wt");
		}

		private StagedDocument stage(boolean allowAlternateName) throws IOException {
			String path = getRelativePath();
			int slash = path.lastIndexOf('/');
			String parentPath = slash >= 0 ? path.substring(0, slash) : "";
			String requestedName = path.substring(slash + 1);
			if (!isValidSegment(requestedName)) throw new IOException("Missing document name");
			Uri rawRoot = resolution.documentUri;
			Uri root = rawRoot != null ? DocumentsContract.buildDocumentUriUsingTree(rawRoot,
					DocumentsContract.getTreeDocumentId(rawRoot)) : getDocumentUriFromTree(getTarget().safTarget);
			if (root == null) throw new IOException("Download directory unavailable");
			ContentResolver resolver = getContentResolver();
			try {
				Resolution parent = resolveChild(root, parentPath);
				if (parent.documentUri == null || parent.cursorExtra != null || exists(parent) && !parent.isDirectory)
					throw new IOException("Destination directory unavailable");
				Uri directory = createDirectories(parent.documentUri, parent.unresolvedPath);
				String extension = StringUtils.getFileExtension(requestedName);
				String mime = MimeTypes.forExtension(extension, "application/octet-stream");
				String suffix = StringUtils.isEmpty(extension) ? "" : "." + extension;
				Uri old = resolution.documentUri;
				String temporaryName = ".slooop-transfer-" + UUID.randomUUID() + suffix;
				Uri temporary = createDocument(resolver, directory, mime, temporaryName);
				if (temporary.equals(old)) throw new IOException("Provider returned the existing document");
				Context application = MainApplication.getInstance();
				try { SafTransferJournal.start(application, temporary, temporaryName); }
				catch (IOException | RuntimeException e) { deleteCreated(resolver, temporary); throw e; }
				return new StagedDocument() {
					private Uri staged = temporary;
					private boolean renamePrepared;
					private boolean renamed;
					@Override public OutputStream openOutput() throws IOException { return openWrite(resolver, staged); }
					@Override public InputStream openInput() throws IOException { return openRead(resolver, staged); }
					@Override public void publish(byte[] expectedDigest, BooleanSupplier permitted) throws IOException {
						ensurePermitted(permitted);
						Object occupied = findChildDocumentUriOrExtra(directory, requestedName, null);
						if (occupied instanceof CursorExtra || occupied instanceof Uri && !allowAlternateName)
							throw new IOException("Destination is unavailable");
						String name = occupied instanceof Uri ? requestedName.substring(0, requestedName.length() - suffix.length())
								+ " (" + UUID.randomUUID().toString().substring(0, 8) + ")" + suffix : requestedName;
						Uri published = null;
						boolean temporaryReleased = true;
						try {
							if (supportsRename(resolver, staged)) {
								String renameName = name;
								if (expectedDigest != null) {
									renameName = unpublishedExportName(requestedName, suffix);
									if (findChildDocumentUriOrExtra(directory, renameName, null) != null)
										throw new IOException("Archive name unavailable");
									SafTransferJournal.startRename(application, temporary, directory, renameName);
									renamePrepared = true;
								}
								try { published = DocumentsContract.renameDocument(resolver, staged, renameName); }
								catch (UnsupportedOperationException ignored) { /* Use a new document instead. */ }
								if (published != null) {
									if (published.equals(old) || published.equals(occupied))
										throw new IOException("Provider reused an existing document");
									staged = published;
									ensurePermitted(permitted);
									if (expectedDigest != null) {
										renamed = true;
										if (!renameName.equals(getDisplayName(resolver, published, ""))) {
											throw new IOException("Provider changed temporary export name");
										}
										verifyPublished(resolver, published, expectedDigest, permitted);
										SafTransferJournal.completeRename(application, temporary);
									}
								}
							}
							if (published == null) {
								// Providers without rename require a second write. Reserve a
								// unique name so recovery cannot remove an existing export.
								String copyName = expectedDigest == null ? name : unpublishedExportName(requestedName, suffix);
								Uri copy = createDocument(resolver, directory, mime, copyName);
								if (copy.equals(old) || copy.equals(occupied) || copy.equals(staged))
									throw new IOException("Provider returned an existing document");
								boolean complete = false;
								boolean registered = false;
								try {
									if (expectedDigest != null) {
										if (!SafTransferJournal.isUnpublishedExportName(copyName)
												|| !copyName.equals(getDisplayName(resolver, copy, ""))) {
											throw new IOException("Provider changed temporary export name");
										}
										SafTransferJournal.start(application, copy, copyName);
										registered = true;
									}
									try (InputStream input = openRead(resolver, staged); OutputStream output = openWrite(resolver, copy)) {
										byte[] buffer = new byte[64 * 1024];
										for (int count; (count = input.read(buffer)) != -1;) {
											ensurePermitted(permitted);
											output.write(buffer, 0, count);
										}
									}
									ensurePermitted(permitted);
									if (expectedDigest != null) {
										verifyPublished(resolver, copy, expectedDigest, permitted);
										SafTransferJournal.completeExport(application, copy);
									}
									complete = true;
								} finally {
									if (!complete) {
										boolean deleted = deleteCreated(resolver, copy);
										if (registered) SafTransferJournal.finish(application, copy, deleted);
									}
								}
								published = copy;
								temporaryReleased = deleteCreated(resolver, staged);
							}
						} catch (SecurityException e) { throw new IOException(e); }
						staged = null;
						SafTransferJournal.finish(application, temporary, temporaryReleased);
						String displayName = getDisplayName(resolver, published, name);
						if (!allowAlternateName && !requestedName.equals(displayName)) {
							deleteCreated(resolver, published);
							throw new IOException("Provider changed an archive document name");
						}
						resolution = new Resolution(published, null, null, false, System.currentTimeMillis());
						publishedPath = parentPath.isEmpty() ? displayName : parentPath + "/" + displayName;
					}
					@Override public void discard() {
						if (staged != null) {
							boolean deleted = deleteCreated(resolver, staged);
							if (renamePrepared) SafTransferJournal.finishRename(application, temporary, deleted && renamed);
							else SafTransferJournal.finish(application, temporary, deleted || !temporary.equals(staged));
							staged = null;
						}
					}
				};
			} catch (SecurityException e) { throw new IOException(e); }
		}

		private static String unpublishedExportName(String requestedName, String suffix) {
			return requestedName.substring(0, requestedName.length() - suffix.length()) + " (slooop-export-"
					+ UUID.randomUUID().toString().replace("-", "") + ")" + suffix;
		}

		private static void verifyPublished(ContentResolver resolver, Uri document, byte[] expected,
				BooleanSupplier permitted) throws IOException {
			java.security.MessageDigest digest;
			try { digest = java.security.MessageDigest.getInstance("SHA-256"); }
			catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
			byte[] buffer = new byte[64 * 1024];
			try (InputStream input = openRead(resolver, document)) {
				for (int count; (count = input.read(buffer)) != -1;) {
					ensurePermitted(permitted);
					digest.update(buffer, 0, count);
				}
			} finally { java.util.Arrays.fill(buffer, (byte) 0); }
			ensurePermitted(permitted);
			if (!java.security.MessageDigest.isEqual(expected, digest.digest())) {
				throw new IOException("Published archive does not match the verified copy");
			}
		}

		private static void ensurePermitted(BooleanSupplier permitted) throws InterruptedIOException {
			if (Thread.currentThread().isInterrupted() || !permitted.getAsBoolean()) throw new InterruptedIOException();
		}

		private static Uri createDocument(ContentResolver resolver, Uri parent, String mime, String name) throws IOException {
			Uri uri = DocumentsContract.createDocument(resolver, parent, mime, name);
			if (uri == null) throw new IOException("Cannot create destination document");
			return uri;
		}

		private static OutputStream openWrite(ContentResolver resolver, Uri uri) throws IOException {
			try {
				OutputStream output = resolver.openOutputStream(uri, "w");
				if (output == null) throw new IOException("Document output unavailable");
				return output;
			} catch (SecurityException e) { throw new IOException(e); }
		}

		private static InputStream openRead(ContentResolver resolver, Uri uri) throws IOException {
			try {
				InputStream input = resolver.openInputStream(uri);
				if (input == null) throw new IOException("Document input unavailable");
				return input;
			} catch (SecurityException e) { throw new IOException(e); }
		}

		private static boolean supportsRename(ContentResolver resolver, Uri uri) {
			String[] fields = {DocumentsContract.Document.COLUMN_FLAGS};
			try (Cursor cursor = resolver.query(uri, fields, null, null, null)) {
				return cursor != null && cursor.moveToFirst()
						&& (cursor.getInt(0) & DocumentsContract.Document.FLAG_SUPPORTS_RENAME) != 0;
			}
		}

		private static String getDisplayName(ContentResolver resolver, Uri uri, String fallback) {
			String[] fields = {DocumentsContract.Document.COLUMN_DISPLAY_NAME};
			try (Cursor cursor = resolver.query(uri, fields, null, null, null)) {
				if (cursor != null && cursor.moveToFirst()) {
					String name = cursor.getString(0);
					if (isValidSegment(name) && !name.contains("/")) return name;
				}
			} catch (RuntimeException ignored) { /* The document is already published. */ }
			return fallback;
		}

		private static boolean deleteCreated(ContentResolver resolver, Uri uri) {
			try { return DocumentsContract.deleteDocument(resolver, uri); }
			catch (FileNotFoundException | RuntimeException ignored) { return false; }
		}

		private static Uri createDirectories(Uri root, String path) throws IOException {
			Uri directory = root;
			if (!StringUtils.isEmpty(path)) for (String segment : path.split("/")) {
				directory = createDocument(getContentResolver(), directory, DocumentsContract.Document.MIME_TYPE_DIR, segment);
			}
			return directory;
		}

		private OutputStream openOutputStream(String existingMode) throws IOException {
			Resolution resolution = this.resolution;
			boolean mayUpdateResolution = true;
			if (resolution.documentUri == null) {
				Uri documentUri = getDocumentUriFromTree(getTarget().safTarget);
				if (documentUri == null) {
					throw new FileNotFoundException("No access");
				}
				resolution = resolveChild(documentUri, resolution.unresolvedPath);
				this.resolution = resolution;
				mayUpdateResolution = false;
			}
			if (exists(resolution)) {
				try {
					return getContentResolver().openOutputStream(resolution.documentUri, existingMode);
				} catch (SecurityException e) {
					throw new IOException(e);
				}
			}
			if (StringUtils.isEmpty(resolution.unresolvedPath)) {
				throw new FileNotFoundException("No access");
			}
			if (mayUpdateResolution && resolution.cursorExtra != null) {
				resolution = resolveChild(resolution.documentUri, resolution.unresolvedPath);
				this.resolution = resolution;
			}
			if (resolution.cursorExtra != null) {
				throw new IOException("Tree is not ready: " + resolution.cursorExtra.name());
			}
			String[] segments = resolution.unresolvedPath.split("/");
			Uri childDocumentUri = resolution.documentUri;
			for (int i = 0; i < segments.length - 1; i++) {
				String displayName = segments[i];
				try {
					childDocumentUri = DocumentsContract.createDocument(getContentResolver(), childDocumentUri,
							DocumentsContract.Document.MIME_TYPE_DIR, displayName);
				} catch (SecurityException e) {
					throw new IOException(e);
				}
				if (childDocumentUri == null) {
					throw new FileNotFoundException("Couldn't create a directory " + displayName);
				}
			}
			String name = segments[segments.length - 1];
			String mimeType = MimeTypes.forExtension(StringUtils.getFileExtension(name), "application/octet-stream");
			try {
				Uri documentUri = DocumentsContract.createDocument(getContentResolver(),
						childDocumentUri, mimeType, name);
				if (documentUri == null) {
					throw new FileNotFoundException("Couldn't create a file " + name);
				}
				this.resolution = new Resolution(documentUri, null, null, false, System.currentTimeMillis());
				return getContentResolver().openOutputStream(documentUri);
			} catch (SecurityException e) {
				throw new IOException(e);
			}
		}
	}
}

package com.mishiranu.dashchan.content.security;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.storage.StorageManager;
import android.system.ErrnoException;
import android.system.OsConstants;
import android.util.AtomicFile;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.util.IOUtils;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.SeekableByteChannel;
import java.security.GeneralSecurityException;
import java.util.UUID;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/** No decrypted media staging on disk. A native decoder gets a revocable read-only descriptor. */
public final class VaultStreams {
	private VaultStreams() {}
	private static final Set<Closeable> handles = Collections.newSetFromMap(new WeakHashMap<>());
	private static final class ProxyThread {
		static final Handler handler;
		static {
			HandlerThread thread = new HandlerThread("ProtectedMedia");
			thread.start();
			handler = new Handler(thread.getLooper());
		}
	}
	static void revoke() {
		ArrayList<Closeable> expired;
		synchronized (handles) {
			if (handles.isEmpty()) return;
			expired = new ArrayList<>(handles);
			handles.clear();
		}
		ProxyThread.handler.post(() -> {
			for (Closeable item : expired) try { item.close(); } catch (IOException | RuntimeException ignored) {}
		});
	}
	private static <T extends Closeable> T track(VaultKeys.Session lease, T item) throws IOException {
		synchronized (handles) {
			try { lease.check(); }
			catch (IOException failure) { item.close(); throw failure; }
			handles.add(item);
		}
		return item;
	}
	private static void check(VaultKeys.Session lease) throws IOException {
		if (ProfileVault.require() != lease) throw new IOException("Media session ended");
	}
	public static boolean protectedFile(File file) {
		if (file == null) return false;
		File dir = file.getParentFile();
		if (dir == null || MainApplication.getInstance() == null) return false;
		File root = ProfileVault.directory();
		File parent = dir.getParentFile();
		if (root.equals(parent)) return true;
		return parent != null && root.equals(parent.getParentFile())
				&& ("photo-editor".equals(parent.getName()) && dir.getName().matches("[0-9a-f]{32}")
				|| "attachment-picker-v1".equals(parent.getName()) && isPickerSession(dir.getName()));
	}
	private static boolean isPickerSession(String name) {
		if (name.length() != 36) return false;
		try { return UUID.fromString(name).toString().equals(name); }
		catch (IllegalArgumentException e) { return false; }
	}
	public static String purpose(File file) {
		File dir = file.getParentFile();
		File parent = dir.getParentFile();
		if (parent != null && "attachment-picker-v1".equals(parent.getName())) {
			// A temporary picker copy is renamed to its content hash after encryption.
			return "attachment-picker-v1/" + dir.getName();
		}
		String name = file.getName();
		if (parent != null && "photo-editor".equals(parent.getName())) {
			return "photo-editor/" + dir.getName() + "/" + name;
		}
		if (name.endsWith(".part")) name = name.substring(0, name.length() - 5);
		return file.getParentFile().getName() + "/" + name;
	}
	public static InputStream read(File file) throws IOException {
		return protectedFile(file) ? read(file, purpose(file)) : new FileInputStream(file);
	}
	public static OutputStream write(File file) throws IOException {
		return protectedFile(file) ? write(file, purpose(file)) : new FileOutputStream(file);
	}
	public static OutputStream writeWorkspace(File file) throws IOException {
		if (ProfileVault.enabled() && !protectedFile(file)) throw new IOException("Stale media workspace");
		return write(file);
	}
	public static OutputStream writeFor(File file, File finalName) throws IOException {
		if (ProfileVault.enabled() && !protectedFile(finalName)) throw new IOException("Stale thumbnail destination");
		return protectedFile(finalName) ? write(file, purpose(finalName)) : new FileOutputStream(file);
	}
	public static InputStream read(File file, String purpose) throws IOException {
		VaultKeys.Session lease = ProfileVault.require();
		File input = VaultCacheFiles.wrap(file);
		InputStream stream = VaultCacheFiles.packed(input)
				? Channels.newInputStream(VaultCacheFiles.input(input)) : new FileInputStream(input);
		return protectedInput(stream, purpose, lease);
	}
	static InputStream readUnpacked(File file) throws IOException {
		VaultKeys.Session lease = ProfileVault.require();
		return protectedInput(new FileInputStream(file), purpose(file), lease);
	}

	private static InputStream protectedInput(InputStream raw, String purpose, VaultKeys.Session lease)
			throws IOException {
		try {
			InputStream clear = lease.stream().newDecryptingStream(raw, VaultKeys.bytes(purpose));
			track(lease, clear);
			return new SessionInputStream(clear, () -> check(lease), () -> {
				synchronized (handles) { handles.remove(clear); }
			});
		} catch (Exception e) { raw.close(); throw new IOException("Cannot read protected media", e); }
	}
	public static OutputStream write(File file, String purpose) throws IOException {
		VaultKeys.Session lease = ProfileVault.require();
		File output = VaultCacheFiles.wrap(file);
		return protectedOutput(VaultCacheFiles.packed(output)
				? VaultCacheFiles.output(output) : new FileOutputStream(output), purpose, lease);
	}
	public static OutputStream writeMedia(File file, File finalName, long expectedBytes) throws IOException {
		if (!VaultCacheFiles.packed(file)) return writeFor(file, finalName);
		if (!protectedFile(finalName)) throw new IOException("Stale protected media destination");
		VaultKeys.Session lease = ProfileVault.require();
		return protectedOutput(VaultCacheFiles.mediaOutput(file, expectedBytes), purpose(finalName), lease);
	}

	private static OutputStream protectedOutput(OutputStream raw, String purpose, VaultKeys.Session lease)
			throws IOException {
		try {
			OutputStream cipher = lease.stream().newEncryptingStream(raw, VaultKeys.bytes(purpose));
			return new OutputStream() {
				private boolean closed;
				@Override public void write(int b) throws IOException { check(lease); cipher.write(b); }
				@Override public void write(byte[] b, int off, int len) throws IOException {
					check(lease); cipher.write(b, off, len);
				}
				@Override public void flush() throws IOException { check(lease); cipher.flush(); }
				@Override public void close() throws IOException {
					if (closed) return;
					closed = true;
					try { cipher.close(); check(lease); } finally { raw.close(); }
				}
			};
		} catch (Exception e) { raw.close(); throw new IOException("Cannot write protected media", e); }
	}
	public static byte[] readAtomic(AtomicFile file) throws IOException {
		if (!protectedFile(file.getBaseFile())) return file.readFully();
		VaultKeys.Session lease = ProfileVault.require();
		try (InputStream input = protectedInput(file.openRead(), purpose(file.getBaseFile()), lease)) {
			ByteArrayOutputStream output = new ByteArrayOutputStream();
			IOUtils.copyStream(input, output);
			return output.toByteArray();
		}
	}

	public interface AtomicWriter {
		void write(OutputStream output) throws IOException;
	}

	public static void writeAtomic(AtomicFile file, AtomicWriter writer) throws IOException {
		boolean protect = protectedFile(file.getBaseFile());
		if (ProfileVault.enabled() && !protect) throw new IOException("Stale editor workspace");
		VaultKeys.Session lease = protect ? ProfileVault.require() : null;
		FileOutputStream raw = file.startWrite();
		try {
			if (lease != null) {
				// AtomicFile owns the raw stream until it synchronizes and publishes the ciphertext.
				OutputStream sink = new FilterOutputStream(raw) {
					@Override public void write(byte[] b, int off, int len) throws IOException { out.write(b, off, len); }
					@Override public void close() throws IOException { flush(); }
				};
				try (OutputStream cipher = protectedOutput(sink, purpose(file.getBaseFile()), lease)) {
					writer.write(cipher);
				}
			} else writer.write(raw);
			if (lease != null) check(lease);
			file.finishWrite(raw);
		} catch (IOException | RuntimeException | OutOfMemoryError e) {
			file.failWrite(raw);
			throw e;
		}
	}

	private static SeekableByteChannel channel(File file, VaultKeys.Session lease) throws IOException {
		File input = VaultCacheFiles.wrap(file);
		SeekableByteChannel raw = VaultCacheFiles.packed(input)
				? VaultCacheFiles.input(input) : new FileInputStream(input).getChannel();
		try {
			SeekableByteChannel channel = lease.stream().newSeekableDecryptingChannel(raw,
					VaultKeys.bytes(purpose(file)));
			// Tink's keyset wrapper must select the authenticated key before size().
			if (channel.read(ByteBuffer.allocate(1)) != 1) throw new EOFException("Empty media");
			channel.position(0);
			return track(lease, channel);
		} catch (Exception e) { raw.close(); throw new IOException("Protected file unavailable", e); }
	}
	public static android.graphics.ImageDecoder.Source image(File file) throws IOException {
		if (!protectedFile(file)) return android.graphics.ImageDecoder.createSource(file);
		return android.graphics.ImageDecoder.createSource(() -> new android.content.res.AssetFileDescriptor(
				descriptor(file), 0, android.content.res.AssetFileDescriptor.UNKNOWN_LENGTH));
	}
	public static long size(File file) {
		if (!protectedFile(file)) return file.length();
		try (SeekableByteChannel in = channel(file, ProfileVault.require())) { return in.size(); }
		catch (IOException e) { return 0L; }
	}
	public static ParcelFileDescriptor descriptor(File file) throws IOException {
		if (!protectedFile(file)) return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
		VaultKeys.Session lease = ProfileVault.require();
		SeekableByteChannel channel = channel(file, lease);
		try {
			StorageManager storage = MainApplication.getInstance().getSystemService(StorageManager.class);
			return storage.openProxyFileDescriptor(ParcelFileDescriptor.MODE_READ_ONLY, new ProxyFileDescriptorCallback() {
				@Override public long onGetSize() throws ErrnoException {
					try { check(lease); long size = channel.size(); check(lease); return size; }
					catch (Exception e) { throw new ErrnoException("size", OsConstants.EIO); }
				}
				@Override public int onRead(long offset, int size, byte[] data) throws ErrnoException {
					try {
						check(lease);
						if (offset >= channel.size()) { check(lease); return 0; }
						channel.position(offset);
						ByteBuffer out = ByteBuffer.wrap(data, 0, size);
						while (out.hasRemaining() && channel.read(out) > 0) {}
						check(lease);
						return out.position();
					} catch (Exception e) {
						java.util.Arrays.fill(data, (byte) 0);
						throw new ErrnoException("read", OsConstants.EIO);
					}
				}
				@Override public void onRelease() {
					synchronized (handles) { handles.remove(channel); }
					try { channel.close(); } catch (IOException ignored) {}
				}
			}, ProxyThread.handler);
		} catch (IOException | RuntimeException e) {
			channel.close(); throw new IOException("Cannot open proxy file", e);
		}
	}
	static java.security.MessageDigest sha256() throws IOException {
		try { return java.security.MessageDigest.getInstance("SHA-256"); }
		catch (GeneralSecurityException error) { throw new IOException(error); }
	}
	static void sync(File file) throws IOException {
		try {
			FileDescriptor descriptor = android.system.Os.open(file.getAbsolutePath(),
					OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC, 0);
			try { android.system.Os.fsync(descriptor); }
			finally { android.system.Os.close(descriptor); }
		} catch (ErrnoException error) { throw new IOException("Storage synchronization failed", error); }
	}
	static byte[] digest(InputStream in) throws IOException {
		java.security.MessageDigest result = sha256();
		byte[] buffer = new byte[32768];
		try {
			for (int n; (n = in.read(buffer)) != -1;) {
				if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
				result.update(buffer, 0, n);
			}
			return result.digest();
		} finally { java.util.Arrays.fill(buffer, (byte) 0); }
	}
	public static void verifyFinal(File file, String purpose, byte[] expected) throws IOException {
		if (!file.isFile() || java.nio.file.Files.isSymbolicLink(file.toPath())) throw new IOException("Missing protected copy");
		sync(file);
		sync(file.getParentFile());
		try (InputStream in = read(file, purpose)) {
			if (!java.security.MessageDigest.isEqual(expected, digest(in))) throw new IOException("Conflicting protected copy");
		}
	}
	public static void migrateMedia(File source, File target) throws IOException {
		migrateMedia(source, target, bytes -> {});
	}
	public static void migrateMedia(File source, File target, java.util.function.LongConsumer onBytes) throws IOException {
		VaultKeys.Session lease = ProfileVault.require();
		String purpose = purpose(target);
		CacheMigration.move(source, target, ProfileVault.directory(), new CacheMigration.Storage() {
			// Count only the original stream, never verification passes over the destination.
			private InputStream original(File file) throws IOException {
				return new FilterInputStream(new FileInputStream(file)) {
					@Override public int read(byte[] b, int off, int len) throws IOException {
						int n = super.read(b, off, len);
						if (n > 0) onBytes.accept(n);
						return n;
					}
				};
			}
			@Override public byte[] fingerprint(File file) throws IOException {
				try (InputStream input = original(file)) { return digest(input); }
			}
			@Override public byte[] copy(File file, File temp) throws IOException {
				try (InputStream input = original(file)) { return copyVerified(input, temp, purpose); }
			}
			@Override public void verifyFinal(File file, byte[] expected) throws IOException {
				VaultStreams.verifyFinal(file, purpose, expected);
				sync(ProfileVault.directory());
			}
		}, () -> {
			try { return ProfileVault.migrating() && ProfileVault.require() == lease; }
			catch (IOException e) { return false; }
		});
	}
	public static byte[] copyVerified(InputStream source, File temp, String purpose) throws IOException {
		java.security.MessageDigest original = sha256();
		try (OutputStream out = write(temp, purpose)) {
			byte[] buffer = new byte[32768];
			try {
				for (int n; (n = source.read(buffer)) != -1;) {
					if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
					original.update(buffer, 0, n);
					out.write(buffer, 0, n);
				}
			} finally { java.util.Arrays.fill(buffer, (byte) 0); }
		}
		byte[] hash = original.digest();
		verifyFinal(temp, purpose, hash);
		return hash;
	}
}

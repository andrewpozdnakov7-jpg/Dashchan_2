package com.mishiranu.dashchan.content.security;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.ParcelFileDescriptor;
import android.os.ProxyFileDescriptorCallback;
import android.os.storage.StorageManager;
import android.system.ErrnoException;
import android.system.OsConstants;
import com.mishiranu.dashchan.content.MainApplication;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.SeekableByteChannel;
import java.security.GeneralSecurityException;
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
		return dir != null && dir.getParentFile() != null && "vault-v1".equals(dir.getParentFile().getName())
				&& MainApplication.getInstance() != null && ProfileVault.directory().equals(dir.getParentFile());
	}
	public static String purpose(File file) {
		String name = file.getName();
		if (name.endsWith(".part")) name = name.substring(0, name.length() - 5);
		return file.getParentFile().getName() + "/" + name;
	}
	public static InputStream read(File file) throws IOException {
		return protectedFile(file) ? read(file, purpose(file)) : new FileInputStream(file);
	}
	public static OutputStream write(File file) throws IOException {
		return protectedFile(file) ? write(file, purpose(file)) : new FileOutputStream(file);
	}
	public static OutputStream writeFor(File file, File finalName) throws IOException {
		if (ProfileVault.enabled() && !protectedFile(finalName)) throw new IOException("Stale thumbnail destination");
		return protectedFile(finalName) ? write(file, purpose(finalName)) : new FileOutputStream(file);
	}
	public static InputStream read(File file, String purpose) throws IOException {
		VaultKeys.Session lease = ProfileVault.require();
		InputStream raw = new FileInputStream(file);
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
		FileOutputStream raw = new FileOutputStream(file);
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
	private static SeekableByteChannel channel(File file, VaultKeys.Session lease) throws IOException {
		FileInputStream raw = new FileInputStream(file);
		try {
			SeekableByteChannel channel = lease.stream().newSeekableDecryptingChannel(raw.getChannel(),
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
		VaultKeys.Session lease = ProfileVault.require();
		String purpose = purpose(target);
		CacheMigration.move(source, target, ProfileVault.directory(), new CacheMigration.Storage() {
			@Override public byte[] fingerprint(File file) throws IOException {
				try (InputStream input = new FileInputStream(file)) { return digest(input); }
			}
			@Override public byte[] copy(File file, File temp) throws IOException {
				try (InputStream input = new FileInputStream(file)) { return copyVerified(input, temp, purpose); }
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

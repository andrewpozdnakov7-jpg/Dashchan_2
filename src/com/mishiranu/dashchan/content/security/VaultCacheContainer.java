package com.mishiranu.dashchan.content.security;

import android.system.ErrnoException;
import android.system.Os;
import java.io.FileDescriptor;
import java.io.InterruptedIOException;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.SeekableByteChannel;
import java.nio.file.Files;
import java.security.SecureRandom;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Collection;

/** Storage for already encrypted media. The two encrypted index slots are its recovery journal. */
final class VaultCacheContainer implements java.io.Closeable {
	private static final int BLOCK = 32 * 1024;
	private static final int SLOT = 8 * 1024 * 1024;
	private static final int HEADER = 40;
	private static final int DATA = SLOT * 2;
	private static final int VERSION = 1;
	private static final int MAX_ENTRIES = 40_000;

	private record Entry(long length, long modified, int[] blocks) {}
	private record Index(long generation, LinkedHashMap<String, Entry> entries) {}

	private final FileChannel channel;
	private final FileDescriptor descriptor;
	private final VaultKeys.Session session;
	private final LeaseCheck leaseCheck;
	private final String purpose;
	private final int capacity;
	private final long size;
	private final boolean exitOnly;
	private final BitSet occupied = new BitSet();
	private final Map<Entry, Integer> readers = new HashMap<>();
	private final ArrayList<Writer> writers = new ArrayList<>();
	private final LinkedHashMap<String, Boolean> touched = new LinkedHashMap<>(16, 0.75f, true);
	private LinkedHashMap<String, Entry> entries;
	private long generation = -1;

	VaultCacheContainer(File file, long size, VaultKeys.Session session) throws IOException {
		this(file, size, session, () -> {
			if (ProfileVault.require() != session) throw new IOException("Cache session ended");
		});
	}

	interface LeaseCheck { void check() throws IOException; }

	VaultCacheContainer(File file, long size, VaultKeys.Session session, LeaseCheck leaseCheck) throws IOException {
		this(file, size, session, leaseCheck, false);
	}

	// An exit snapshot must not apply a new quota, create a file or repair the source journal.
	static VaultCacheContainer openForExit(File file, VaultKeys.Session session, LeaseCheck check) throws IOException {
		long storedSize = file.length();
		if (!file.isFile() || storedSize < DATA + BLOCK
				|| storedSize > com.mishiranu.dashchan.content.Preferences.MAX_CACHE_SIZE * 1_000_000L) {
			throw new IOException("Unexpected source cache size");
		}
		return new VaultCacheContainer(file, storedSize, session, check, true);
	}

	private VaultCacheContainer(File file, long size, VaultKeys.Session session, LeaseCheck leaseCheck,
			boolean exitOnly) throws IOException {
		this.exitOnly = exitOnly;
		this.session = session;
		this.leaseCheck = leaseCheck;
		this.size = size;
		purpose = "cache-container-v1/" + file.getName();
		capacity = Math.toIntExact((size - DATA) / BLOCK);
		if (capacity <= 0 || Files.isSymbolicLink(file.toPath())) throw new IOException("Invalid cache container");
		RandomAccessFile randomAccess = new RandomAccessFile(file, exitOnly ? "r" : "rw");
		descriptor = randomAccess.getFD();
		channel = randomAccess.getChannel();
		try {
			if (channel.tryLock(0L, Long.MAX_VALUE, exitOnly) == null) {
				throw new IOException("Cache container already open");
			}
			Index first = fileSize() == size ? readSlot(0) : null;
			Index second = fileSize() == size ? readSlot(1) : null;
			Index latest = first == null ? second : second == null || first.generation() > second.generation() ? first : second;
			if (latest != null) {
				generation = latest.generation();
				entries = latest.entries();
				// Dot entries are unpublished transfers. A downloaded object is visible after the move.
				LinkedHashMap<String, Entry> recovered = new LinkedHashMap<>(entries);
				if (recovered.keySet().removeIf(key -> key.contains("/.") || key.endsWith(".part")
						|| key.endsWith(".incomplete") || recoveredIncomplete(key, entries))) {
					if (exitOnly) entries = recovered;
					else commit(recovered);
				}
			} else {
				if (exitOnly) throw new IOException("No readable cache index for transfer");
				check();
				initialize();
			}
			rebuildAllocation();
		} catch (IOException | RuntimeException e) {
			try { channel.close(); } catch (IOException failure) { e.addSuppressed(failure); }
			throw e;
		}
	}

	private static boolean recoveredIncomplete(String key, Map<String, Entry> entries) {
		return entries.containsKey(key + ".incomplete");
	}

	private void check() throws IOException {
		if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
		if (!channel.isOpen()) throw new IOException("Cache session ended");
		leaseCheck.check();
		session.check();
	}

	private byte[] protect(String label, byte[] input, boolean read) throws IOException {
		check();
		try {
			byte[] aad = VaultKeys.bytes("Slooop/v1/" + label);
			byte[] output = read ? VaultKeys.open(session.records(), input, aad)
					: VaultKeys.seal(session.records(), input, aad);
			check();
			return output;
		} catch (GeneralSecurityException error) { throw new IOException("Invalid cache record", error); }
	}

	private void initialize() throws IOException {
		truncate();
		try {
			android.system.Os.posix_fallocate(descriptor, 0, size);
		} catch (android.system.ErrnoException error) {
			// Some filesystems provide sequential allocation but no fallocate implementation.
			if (error.errno != android.system.OsConstants.EOPNOTSUPP
					&& error.errno != android.system.OsConstants.ENOSYS) {
				truncate();
				throw new IOException("Cannot reserve cache container", error);
			}
		}
		// Write every byte of the reserved space, including unused blocks.
		SecureRandom random = new SecureRandom();
		byte[] fill = new byte[256 * 1024];
		for (long at = 0; at < size;) {
			check();
			random.nextBytes(fill);
			int count = (int) Math.min(fill.length, size - at);
			writeAt(at, ByteBuffer.wrap(fill, 0, count));
			at += count;
		}
		sync();
		commit(new LinkedHashMap<>());
	}

	private Index readSlot(int slot) throws IOException {
		long offset = (long) slot * SLOT;
		byte[] envelope = new byte[HEADER];
		readAt(offset, ByteBuffer.wrap(envelope));
		byte[] header;
		try {
			header = protect(purpose + "/header/" + slot, envelope, true);
		} catch (IOException invalid) {
			check();
			return null;
		}
		ByteBuffer fields = ByteBuffer.wrap(header);
		int version = fields.getInt();
		long sequence = fields.getLong();
		if (version != VERSION || sequence < 0 || (sequence & 1) != slot) return null;
		// The encrypted index begins with a fixed-width, separately authenticated length record.
		byte[] lengthRecord = new byte[32];
		readAt(offset + HEADER, ByteBuffer.wrap(lengthRecord));
		try {
			String label = purpose + "/index/" + sequence;
			int length = ByteBuffer.wrap(protect(label + "/length", lengthRecord, true)).getInt();
			if (length < 32 || length > SLOT - HEADER - lengthRecord.length) return null;
			byte[] encrypted = new byte[length];
			readAt(offset + HEADER + lengthRecord.length, ByteBuffer.wrap(encrypted));
			byte[] raw = protect(label, encrypted, true);
			try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(raw))) {
				int count = input.readInt();
				if (count < 0 || count > MAX_ENTRIES) return null;
				LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
				BitSet used = new BitSet(capacity);
				for (int i = 0; i < count; i++) {
					String name = input.readUTF();
					long lengthBytes = input.readLong();
					long modified = input.readLong();
					if (lengthBytes < 0 || lengthBytes > (long) capacity * BLOCK) return null;
					int[] blocks = new int[(int) ((lengthBytes + BLOCK - 1) / BLOCK)];
					for (int j = 0; j < blocks.length; j++) {
						int block = input.readInt();
						if (block < 0 || block >= capacity || used.get(block)) return null;
						used.set(block);
						blocks[j] = block;
					}
					if (entries.put(name, new Entry(lengthBytes, modified, blocks)) != null) return null;
				}
				return input.read() == -1 ? new Index(sequence, entries) : null;
			} finally { Arrays.fill(raw, (byte) 0); }
		} catch (IOException invalid) {
			check();
			return null;
		}
	}

	private void commit(LinkedHashMap<String, Entry> replacement) throws IOException {
		if (exitOnly) throw new IOException("Read-only transfer cache");
		check();
		long sequence = generation + 1;
		int slot = (int) (sequence & 1);
		long offset = (long) slot * SLOT;
		String label = purpose + "/index/" + sequence;
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (DataOutputStream output = new DataOutputStream(bytes)) {
			output.writeInt(replacement.size());
			for (var item : replacement.entrySet()) {
				output.writeUTF(item.getKey());
				Entry entry = item.getValue();
				output.writeLong(entry.length());
				output.writeLong(entry.modified());
				for (int block : entry.blocks()) output.writeInt(block);
			}
		}
		byte[] raw = bytes.toByteArray();
		byte[] encrypted;
		try { encrypted = protect(label, raw, false); }
		finally { Arrays.fill(raw, (byte) 0); }
		byte[] length = protect(label + "/length",
				ByteBuffer.allocate(4).putInt(encrypted.length).array(), false);
		if (HEADER + length.length + encrypted.length > SLOT) throw new IOException("Cache index full");
		byte[] header = protect(purpose + "/header/" + slot,
				ByteBuffer.allocate(12).putInt(VERSION).putLong(sequence).array(), false);
		// Persist blobs and the inactive index before publishing its authenticated header.
		boolean publishingHeader = false;
		try {
			writeAt(offset + HEADER, ByteBuffer.wrap(length));
			writeAt(offset + HEADER + length.length, ByteBuffer.wrap(encrypted));
			sync();
			leaseCheck.check();
			session.check();
			publishingHeader = true;
			writeAt(offset, ByteBuffer.wrap(header));
			sync();
		} catch (IOException failure) {
			if (publishingHeader) {
				try { channel.close(); } catch (IOException close) { failure.addSuppressed(close); }
			}
			throw failure;
		}
		entries = replacement;
		touched.keySet().retainAll(entries.keySet());
		generation = sequence;
		rebuildAllocation();
	}

	private void rebuildAllocation() {
		occupied.clear();
		for (Entry entry : entries.values()) for (int block : entry.blocks()) occupied.set(block);
		for (Entry entry : readers.keySet()) for (int block : entry.blocks()) occupied.set(block);
		for (Writer writer : writers) for (int block : writer.blocks) occupied.set(block);
	}

	private long fileSize() throws IOException {
		try { return Os.fstat(descriptor).st_size; }
		catch (ErrnoException error) { throw new IOException("Cannot stat cache container", error); }
	}

	private void truncate() throws IOException {
		try { Os.ftruncate(descriptor, 0); }
		catch (ErrnoException error) { throw new IOException("Cannot reset cache container", error); }
	}

	private void sync() throws IOException {
		try { Os.fsync(descriptor); }
		catch (ErrnoException error) { throw new IOException("Cannot sync cache container", error); }
	}

	// The channel owns the file lock and descriptor lifetime. Positional I/O must
	// not close it when an unrelated gallery worker is interrupted.
	private void readAt(long offset, ByteBuffer buffer) throws IOException {
		try {
			while (buffer.hasRemaining()) {
				int position = buffer.position();
				int count = Os.pread(descriptor, buffer, offset);
				if (count <= 0) throw new EOFException("Incomplete cache container");
				buffer.position(position + count);
				offset += count;
			}
		} catch (ErrnoException error) { throw new IOException("Cannot read cache container", error); }
	}

	private void writeAt(long offset, ByteBuffer buffer) throws IOException {
		try {
			while (buffer.hasRemaining()) {
				int position = buffer.position();
				int count = Os.pwrite(descriptor, buffer, offset);
				if (count <= 0) throw new IOException("Cannot write cache container");
				buffer.position(position + count);
				offset += count;
			}
		} catch (ErrnoException error) { throw new IOException("Cannot write cache container", error); }
	}

	boolean openFor(VaultKeys.Session lease, long size) {
		return channel.isOpen() && session == lease && this.size == size;
	}

	synchronized String[] names(String prefix) throws IOException {
		check();
		return entries.keySet().stream().filter(key -> key.startsWith(prefix))
				.map(key -> key.substring(prefix.length())).toArray(String[]::new);
	}

	synchronized long stat(String name, boolean modified) throws IOException {
		check();
		Entry entry = entries.get(name);
		return entry == null ? -1 : modified ? entry.modified() : entry.length();
	}

	synchronized boolean remove(String name) throws IOException {
		check();
		if (!entries.containsKey(name)) return false;
		LinkedHashMap<String, Entry> next = new LinkedHashMap<>(entries);
		next.remove(name);
		commit(next);
		return true;
	}

	synchronized void removeAll(Collection<String> names) throws IOException {
		check();
		LinkedHashMap<String, Entry> next = new LinkedHashMap<>(entries);
		if (next.keySet().removeAll(names)) commit(next);
	}

	synchronized void touch(String name) throws IOException {
		check();
		if (entries.containsKey(name)) touched.put(name, true);
	}

	synchronized boolean move(String from, String to) throws IOException {
		check();
		Entry entry = entries.get(from);
		if (entry == null) return false;
		LinkedHashMap<String, Entry> next = new LinkedHashMap<>(entries);
		next.remove(from);
		next.put(to, entry);
		commit(next);
		return true;
	}

	synchronized boolean modified(String name, long time) throws IOException {
		check();
		Entry entry = entries.get(name);
		if (entry == null) return false;
		LinkedHashMap<String, Entry> next = new LinkedHashMap<>(entries);
		next.put(name, new Entry(entry.length(), time, entry.blocks()));
		commit(next);
		return true;
	}

	synchronized OutputStream output(String name) throws IOException {
		return output(name, -1, true);
	}

	synchronized OutputStream output(String name, long maximumCiphertext, boolean allowIncrementalEviction)
			throws IOException {
		check();
		if (exitOnly) throw new IOException("Read-only transfer cache");
		if (!allowIncrementalEviction && !entries.containsKey(name) && entries.size() >= MAX_ENTRIES) {
			throw new VaultCacheFiles.CapacityException();
		}
		int reserve = 0;
		if (maximumCiphertext >= 0) {
			if (maximumCiphertext > (long) capacity * BLOCK) throw new VaultCacheFiles.CapacityException();
			reserve = (int) ((maximumCiphertext + BLOCK - 1) / BLOCK);
			int needed = reserve - (capacity - occupied.cardinality());
			if (needed > 0) evict(name, needed, true);
			if (reserve > capacity - occupied.cardinality()) throw new VaultCacheFiles.CapacityException();
		}
		Writer writer = new Writer(name, maximumCiphertext, allowIncrementalEviction);
		for (int i = 0; i < reserve; i++) {
			int block = occupied.nextClearBit(0);
			occupied.set(block);
			writer.blocks.add(block);
		}
		writers.add(writer);
		return new java.io.BufferedOutputStream(writer, BLOCK);
	}

	private final class Writer extends OutputStream {
		final String name;
		final ArrayList<Integer> blocks = new ArrayList<>();
		long length;
		boolean failed, closed;

		final long maximumCiphertext;
		final boolean allowIncrementalEviction;

		Writer(String name, long maximumCiphertext, boolean allowIncrementalEviction) {
			this.name = name;
			this.maximumCiphertext = maximumCiphertext;
			this.allowIncrementalEviction = allowIncrementalEviction;
		}

		@Override public void write(int value) throws IOException { write(new byte[] {(byte) value}, 0, 1); }

		@Override public void write(byte[] buffer, int offset, int count) throws IOException {
			synchronized (VaultCacheContainer.this) {
				if (closed || failed) throw new IOException("Cache writer unavailable");
				try {
					check();
					if (maximumCiphertext >= 0 && count > maximumCiphertext - length) {
						throw new VaultCacheFiles.CapacityException();
					}
					while (count > 0) {
						int within = (int) (length % BLOCK);
						int blockIndex = (int) (length / BLOCK);
						if (blockIndex == blocks.size()) {
							int block = occupied.nextClearBit(0);
							if (block >= capacity && allowIncrementalEviction) {
								evict(name, 64, false);
								block = occupied.nextClearBit(0);
							}
							if (block >= capacity) throw new VaultCacheFiles.CapacityException();
							occupied.set(block);
							blocks.add(block);
						}
						int part = Math.min(BLOCK - within, count);
						long position = DATA + (long) blocks.get(blockIndex) * BLOCK + within;
						writeAt(position, ByteBuffer.wrap(buffer, offset, part));
						length += part;
						offset += part;
						count -= part;
					}
				} catch (IOException e) { failed = true; throw e; }
			}
		}

		@Override public void close() throws IOException {
			synchronized (VaultCacheContainer.this) {
				if (closed) return;
				closed = true;
				try {
					if (failed) throw new IOException("Incomplete cache write");
					check();
					if (!entries.containsKey(name) && entries.size() >= MAX_ENTRIES && allowIncrementalEviction) {
						evict(name, 64, false);
					}
					if (!entries.containsKey(name) && entries.size() >= MAX_ENTRIES) throw new VaultCacheFiles.CapacityException();
					int used = (int) ((length + BLOCK - 1) / BLOCK);
					blocks.subList(used, blocks.size()).clear();
					LinkedHashMap<String, Entry> next = new LinkedHashMap<>(entries);
					next.put(name, new Entry(length, System.currentTimeMillis(),
							blocks.stream().mapToInt(Integer::intValue).toArray()));
					commit(next);
				} finally {
					writers.remove(this);
					rebuildAllocation();
				}
			}
		}
	}

	private void evict(String writing, int required, boolean complete) throws IOException {
		LinkedHashMap<String, Entry> next = new LinkedHashMap<>(entries);
		int freed = 0;
		ArrayList<String> candidates = new ArrayList<>();
		for (String key : entries.keySet()) if (!touched.containsKey(key)) candidates.add(key);
		candidates.addAll(touched.keySet());
		for (String key : candidates) {
			Entry entry = entries.get(key);
			if (key.equals(writing) || writing.equals(key + ".part") || key.contains("/.")
					|| key.endsWith(".part") || key.endsWith(".incomplete")
					|| entries.containsKey(key + ".incomplete") || readers.containsKey(entry)) continue;
			next.remove(key);
			freed += entry.blocks().length;
			if (freed >= required) break;
		}
		if (next.size() != entries.size() && (!complete || freed >= required)) commit(next);
	}

	synchronized SeekableByteChannel input(String name) throws IOException {
		check();
		Entry entry = entries.get(name);
		if (entry == null) throw new java.io.FileNotFoundException("Cache entry missing");
		readers.merge(entry, 1, Integer::sum);
		return new SeekableByteChannel() {
			private long position;
			private boolean closed;

			@Override public int read(ByteBuffer buffer) throws IOException {
				synchronized (VaultCacheContainer.this) {
					checkRead();
					if (!buffer.hasRemaining()) return 0;
					if (position >= entry.length()) return -1;
					int length = (int) Math.min(buffer.remaining(), entry.length() - position);
					for (int remaining = length; remaining > 0;) {
						int within = (int) (position % BLOCK);
						int count = Math.min(remaining, BLOCK - within);
						int oldLimit = buffer.limit();
						buffer.limit(buffer.position() + count);
						try {
							long at = DATA + (long) entry.blocks()[(int) (position / BLOCK)] * BLOCK + within;
							readAt(at, buffer);
						} finally { buffer.limit(oldLimit); }
						position += count;
						remaining -= count;
					}
					return length;
				}
			}

			private void checkRead() throws IOException {
				if (closed) throw new java.nio.channels.ClosedChannelException();
				check();
			}
			@Override public int write(ByteBuffer buffer) { throw new java.nio.channels.NonWritableChannelException(); }
			@Override public SeekableByteChannel truncate(long size) { throw new java.nio.channels.NonWritableChannelException(); }
			@Override public long position() throws IOException { checkRead(); return position; }
			@Override public SeekableByteChannel position(long value) throws IOException {
				checkRead();
				if (value < 0) throw new IllegalArgumentException("Negative cache offset");
				position = value;
				return this;
			}
			@Override public long size() throws IOException { checkRead(); return entry.length(); }
			@Override public boolean isOpen() { return !closed && channel.isOpen(); }
			@Override public void close() {
				synchronized (VaultCacheContainer.this) {
					if (closed) return;
					closed = true;
					readers.computeIfPresent(entry, (key, count) -> count == 1 ? null : count - 1);
					rebuildAllocation();
				}
			}
		};
	}

	@Override public synchronized void close() throws IOException {
		channel.close();
		entries.clear();
	}
}

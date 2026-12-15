package com.mishiranu.dashchan.util;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Reads only diagnostic fields from debuggerd/proto/tombstone.proto. The raw trace stays with Android. */
final class NativeCrashTrace {
	private static final int MAX_INPUT = 8 * 1024 * 1024;
	private static final int MAX_OUTPUT = 40 * 1024;
	private static final int MAX_FRAMES = 64;
	private static final int MAX_OTHER_THREADS = 16;
	private static final Pattern LIBRARY = Pattern.compile("lib[A-Za-z0-9_+.-]{1,112}\\.so");
	private static final Pattern SYMBOL = Pattern.compile("[A-Za-z0-9_.$<>,:*&()~ \\[\\]+-]{1,160}");
	private static final Pattern BUILD_ID = Pattern.compile("[0-9a-fA-F]{8,128}");

	private static final Pattern ANR_NATIVE_FRAME = Pattern.compile("\\s*native: #([0-9]{1,3}) pc ([0-9a-fA-F]{1,16})"
			+ "\\s+(\\S+)(?: \\((.{1,160})\\+([0-9]{1,20})\\))?(?: \\(BuildId: ([0-9a-fA-F]{8,128})\\))?\\s*");

	static String anrFrame(String line) {
		if (line.length() > 500) return null;
		java.util.regex.Matcher match = ANR_NATIVE_FRAME.matcher(line);
		if (!match.matches()) return null;
		String module = moduleName(match.group(3));
		if (module.isEmpty()) return "  #" + match.group(1) + " <unmapped or private module>";
		String symbol = match.group(4), buildId = match.group(6);
		return "  #" + match.group(1) + " pc " + match.group(2) + " " + module
				+ (symbol != null && SYMBOL.matcher(symbol).matches() ? " (" + symbol + "+" + match.group(5) + ")" : "")
				+ (buildId != null ? " (BuildId: " + buildId.toLowerCase(Locale.ROOT) + ")" : "");
	}

	static String read(InputStream input) {
		NativeCrashTrace trace = new NativeCrashTrace();
		boolean incomplete = false;
		try {
			trace.readTombstone(new Reader(input));
		} catch (IOException e) {
			incomplete = true;
		}
		return trace.format(incomplete);
	}

	private int arch, pid, tid, signal, signalCode;
	private long uptime, pageSize;
	private ThreadTrace crashed, main;
	private final ArrayList<ThreadTrace> others = new ArrayList<>();
	private final ArrayList<String> memoryErrors = new ArrayList<>();
	private boolean threadsOmitted, outputOmitted;

	private void readTombstone(Reader reader) throws IOException {
		for (int tag; (tag = reader.tag(MAX_INPUT, true)) != 0;) {
			switch (tag) {
				case 8: arch = (int) reader.varint(MAX_INPUT); break; // arch = 1
				case 40: pid = (int) reader.varint(MAX_INPUT); break; // pid = 5
				case 48: tid = (int) reader.varint(MAX_INPUT); break; // tid = 6
				case 82: readSignal(reader, reader.messageEnd(MAX_INPUT)); break; // signal_info = 10
				case 122: readCause(reader, reader.messageEnd(MAX_INPUT)); break; // causes = 15
				case 130: remember(readThreadEntry(reader, reader.messageEnd(MAX_INPUT))); break; // threads = 16
				case 160: uptime = reader.varint(MAX_INPUT); break; // process_uptime = 20
				case 176: pageSize = reader.varint(MAX_INPUT); break; // page_size = 22
				default: reader.skip(tag, MAX_INPUT); break;
			}
		}
	}

	private void readSignal(Reader reader, int end) throws IOException {
		for (int tag; (tag = reader.tag(end, false)) != 0;) {
			switch (tag) {
				case 8: signal = (int) reader.varint(end); break;
				case 24: signalCode = (int) reader.varint(end); break;
				default: reader.skip(tag, end); break;
			}
		}
	}

	private void readCause(Reader reader, int end) throws IOException {
		for (int tag; (tag = reader.tag(end, false)) != 0;) {
			if (tag != 18) { // memory_error = 2
				reader.skip(tag, end);
				continue;
			}
			int errorEnd = reader.messageEnd(end);
			int tool = 0, type = 0;
			for (int errorTag; (errorTag = reader.tag(errorEnd, false)) != 0;) {
				switch (errorTag) {
					case 8: tool = (int) reader.varint(errorEnd); break;
					case 16: type = (int) reader.varint(errorEnd); break;
					default: reader.skip(errorTag, errorEnd); break;
				}
			}
			if (memoryErrors.size() < 8) memoryErrors.add(tool + "/" + type);
		}
	}

	private static ThreadTrace readThreadEntry(Reader reader, int end) throws IOException {
		int id = 0;
		ThreadTrace thread = null;
		for (int tag; (tag = reader.tag(end, false)) != 0;) {
			switch (tag) {
				case 8: id = (int) reader.varint(end); break;
				case 18: thread = readThread(reader, reader.messageEnd(end)); break;
				default: reader.skip(tag, end); break;
			}
		}
		if (thread != null && id > 0) thread.id = id;
		return thread;
	}

	private static ThreadTrace readThread(Reader reader, int end) throws IOException {
		ThreadTrace thread = new ThreadTrace();
		for (int tag; (tag = reader.tag(end, false)) != 0;) {
			switch (tag) {
				case 8: thread.id = (int) reader.varint(end); break; // id = 1
				case 34: // current_backtrace = 4
					if (thread.frames.size() < MAX_FRAMES) {
						thread.frames.add(readFrame(reader, reader.messageEnd(end)));
					} else {
						thread.framesOmitted = true;
						reader.skip(tag, end);
					}
					break;
				default: reader.skip(tag, end); break;
			}
		}
		return thread;
	}

	private static Frame readFrame(Reader reader, int end) throws IOException {
		long relativePc = 0, functionOffset = 0, fileOffset = 0;
		String module = "", symbol = "", buildId = "";
		for (int tag; (tag = reader.tag(end, false)) != 0;) {
			switch (tag) {
				case 8: relativePc = reader.varint(end); break;
				case 34: symbol = reader.string(end, 160); break;
				case 40: functionOffset = reader.varint(end); break;
				case 50: module = moduleName(reader.string(end, 1024)); break;
				case 56: fileOffset = reader.varint(end); break;
				case 66: buildId = reader.string(end, 128); break;
				default: reader.skip(tag, end); break;
			}
		}
		// In an unmapped frame debuggerd may use the absolute PC in rel_pc.
		return module.isEmpty() ? new Frame(0, "", "", 0, 0, "")
				: new Frame(relativePc, module, SYMBOL.matcher(symbol).matches() ? symbol : "",
						functionOffset, fileOffset, BUILD_ID.matcher(buildId).matches() ? buildId : "");
	}

	private static String moduleName(String path) {
		String name = path.substring(Math.max(path.lastIndexOf('/'), path.lastIndexOf('!')) + 1);
		return LIBRARY.matcher(name).matches() || name.equals("[vdso]") || name.equals("linker")
				|| name.equals("linker64") || name.equals("app_process32") || name.equals("app_process64") ? name : "";
	}

	private void remember(ThreadTrace thread) {
		if (thread == null || thread.id <= 0 || thread.frames.isEmpty()) return;
		if (thread.id == tid) crashed = thread;
		else if (thread.id == pid) main = thread;
		else if (others.size() < MAX_OTHER_THREADS) others.add(thread);
		else threadsOmitted = true;
	}

	private String format(boolean incomplete) {
		// Protobuf map fields can precede the PID/TID fields.
		if (crashed == null) crashed = find(tid, others);
		if (main == null && pid != tid) main = find(pid, others);
		if (crashed == null && main == null && others.isEmpty() && signal == 0) {
			return "Native system trace: no readable signal or frames.\n";
		}
		StringBuilder text = new StringBuilder("Filtered native system trace\n");
		text.append("Architecture: ").append(switch (arch) {
			case 0 -> "arm";
			case 1 -> "arm64";
			case 2 -> "x86";
			case 3 -> "x86_64";
			case 4 -> "riscv64";
			default -> "unknown";
		}).append("\nCrash TID: ").append(tid);
		if (signal != 0) text.append("\nSignal/code: ").append(signal).append('/').append(signalCode);
		if (uptime > 0) text.append("\nProcess uptime seconds: ").append(uptime);
		if (pageSize > 0) text.append("\nProcess page size bytes: ").append(pageSize);
		if (!memoryErrors.isEmpty()) text.append("\nMemory error tool/type: ").append(String.join(", ", memoryErrors));
		text.append('\n');
		if (crashed != null) appendThread(text, crashed, "Crashing thread", MAX_FRAMES);
		else text.append("Crashing thread frames: unavailable\n");
		if (main != null && main != crashed) appendThread(text, main, "Main thread", 40);
		for (ThreadTrace thread : others) {
			if (thread != crashed && thread != main) appendThread(text, thread, "Other thread", 16);
			if (outputOmitted) break;
		}
		if (incomplete || threadsOmitted || outputOmitted) text.append("Native trace is partial.\n");
		return text.toString();
	}

	private static ThreadTrace find(int id, List<ThreadTrace> threads) {
		for (ThreadTrace thread : threads) if (thread.id == id) return thread;
		return null;
	}

	private void appendThread(StringBuilder text, ThreadTrace thread, String role, int maxFrames) {
		if (text.length() >= MAX_OUTPUT) { outputOmitted = true; return; }
		text.append(role).append(" (TID ").append(thread.id).append("):\n");
		for (int i = 0; i < Math.min(maxFrames, thread.frames.size()); i++) {
			if (text.length() >= MAX_OUTPUT) { outputOmitted = true; break; }
			Frame frame = thread.frames.get(i);
			text.append("  #").append(i < 10 ? "0" : "").append(i);
			if (frame.module.isEmpty()) {
				text.append(" <unmapped or private module>\n");
				continue;
			}
			String offset = Long.toUnsignedString(frame.relativePc, 16);
			text.append(" pc ");
			for (int zero = offset.length(); zero < 8; zero++) text.append('0');
			text.append(offset).append(' ').append(frame.module);
			if (frame.fileOffset != 0) text.append(" [file offset 0x").append(Long.toUnsignedString(frame.fileOffset, 16)).append(']');
			if (!frame.symbol.isEmpty()) text.append(" (").append(frame.symbol).append('+')
					.append(Long.toUnsignedString(frame.functionOffset)).append(')');
			if (!frame.buildId.isEmpty()) text.append(" (BuildId: ").append(frame.buildId.toLowerCase(Locale.ROOT)).append(')');
			text.append('\n');
		}
		if (thread.framesOmitted || thread.frames.size() > maxFrames) text.append("  More frames omitted.\n");
	}

	private static final class ThreadTrace {
		int id;
		boolean framesOmitted;
		final ArrayList<Frame> frames = new ArrayList<>();
	}

	private record Frame(long relativePc, String module, String symbol, long functionOffset, long fileOffset, String buildId) {}

	private static final class Reader {
		private final InputStream input;
		private final byte[] discard = new byte[4096];
		private int offset;

		Reader(InputStream input) {
			this.input = new BufferedInputStream(input);
		}

		int tag(int end, boolean root) throws IOException {
			if (offset == end) {
				if (root && input.read() != -1) throw new IOException("Tombstone input limit");
				return 0;
			}
			int first = input.read();
			if (first == -1 && root) return 0;
			if (first == -1) throw new EOFException();
			offset++;
			long tag = varint(first, end);
			if (tag < 8 || tag > 0xffffffffL) throw new IOException("Invalid protobuf tag");
			return (int) tag;
		}

		long varint(int end) throws IOException {
			return varint(readByte(end), end);
		}

		private long varint(int first, int end) throws IOException {
			long value = first & 127;
			int next = first;
			for (int shift = 7; (next & 128) != 0; shift += 7) {
				next = readByte(end);
				if (shift == 63 && next > 1) throw new IOException("Invalid protobuf varint");
				value |= (long) (next & 127) << shift;
			}
			return value;
		}

		private int readByte(int end) throws IOException {
			if (offset >= end) throw new EOFException();
			int next = input.read();
			if (next == -1) throw new EOFException();
			offset++;
			return next;
		}

		int messageEnd(int end) throws IOException {
			long length = varint(end);
			if (length < 0 || length > end - offset) throw new EOFException();
			return offset + (int) length;
		}

		String string(int end, int maxLength) throws IOException {
			int stringEnd = messageEnd(end);
			if (stringEnd - offset > maxLength) {
				skipBytes(stringEnd - offset, end);
				return "";
			}
			byte[] bytes = new byte[stringEnd - offset];
			for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) readByte(stringEnd);
			return new String(bytes, StandardCharsets.UTF_8);
		}

		void skip(int tag, int end) throws IOException {
			switch (tag & 7) {
				case 0: varint(end); break;
				case 1: skipBytes(8, end); break;
				case 2:
					int fieldEnd = messageEnd(end);
					skipBytes(fieldEnd - offset, end);
					break;
				case 5: skipBytes(4, end); break;
				default: throw new IOException("Invalid protobuf wire type");
			}
		}

		private void skipBytes(int count, int end) throws IOException {
			if (count < 0 || count > end - offset) throw new EOFException();
			while (count > 0) {
				int read = input.read(discard, 0, Math.min(count, discard.length));
				if (read < 0) throw new EOFException();
				if (read == 0) { readByte(end); count--; }
				else { offset += read; count -= read; }
			}
		}
	}
}

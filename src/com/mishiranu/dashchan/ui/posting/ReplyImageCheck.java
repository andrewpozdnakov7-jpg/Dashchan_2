package com.mishiranu.dashchan.ui.posting;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** Independent check of the final JPEG/PNG after a requested privacy transform.
 * A null transformation can mean either a clean image or an interrupted read.
 */
final class ReplyImageCheck {
	private ReplyImageCheck() {}

	static void verify(File file, boolean uniqueHash) throws IOException {
		try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
			int prefix = in.readUnsignedShort();
			if (prefix == 0xffd8) {
				jpeg(in);
			} else if (prefix == 0x8950 && in.readUnsignedShort() == 0x4e47 && in.readInt() == 0x0d0a1a0a) {
				png(in);
			} else {
				throw new IOException();
			}
			// ChanFileOpenable appends exactly six bytes for a unique hash.
			if (uniqueHash) in.readFully(new byte[6]);
			if (in.read() != -1) throw new IOException();
		}
	}

	private static void skip(DataInputStream in, int bytes) throws IOException {
		if (bytes < 0 || in.skipBytes(bytes) != bytes) throw new IOException();
	}

	private static void jpeg(DataInputStream in) throws IOException {
		boolean scan = false, image = false;
		while (true) {
			int b = in.readUnsignedByte();
			if (b != 0xff) {
				if (!scan) throw new IOException();
				continue;
			}
			int marker;
			do { marker = in.readUnsignedByte(); } while (marker == 0xff);
			if (scan && (marker == 0 || marker >= 0xd0 && marker <= 0xd7)) continue;
			if (marker == 0xd9 && image) return;
			// APP1 includes EXIF and XMP. Re-encoding can add a fresh JFIF/ICC header.
			if (marker == 0xe1 || marker == 0xed || marker == 0xfe || marker == 0 || marker == 0xd9) {
				throw new IOException();
			}
			skip(in, in.readUnsignedShort() - 2);
			scan = marker == 0xda;
			image |= scan;
		}
	}

	private static void png(DataInputStream in) throws IOException {
		boolean image = false;
		while (true) {
			int length = in.readInt();
			int type = in.readInt();
			// eXIf, iTXt, tEXt, zTXt, tIME.
			if (type == 0x65584966 || type == 0x69545874 || type == 0x74455874
					|| type == 0x7a545874 || type == 0x74494d45) throw new IOException();
			skip(in, length);
			in.readInt(); // CRC
			image |= type == 0x49444154;
			if (type == 0x49454e44) {
				if (!image || length != 0) throw new IOException();
				return;
			}
		}
	}
}

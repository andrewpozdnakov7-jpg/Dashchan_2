package com.mishiranu.dashchan.content.model;

import com.mishiranu.dashchan.content.security.VaultStreams;

import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Rect;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Pair;
import chan.util.DataFile;
import chan.util.StringUtils;
import com.mishiranu.dashchan.content.MainApplication;
import com.mishiranu.dashchan.media.JpegData;
import com.mishiranu.dashchan.media.PngData;
import com.mishiranu.dashchan.media.VideoPlayer;
import com.mishiranu.dashchan.media.WebViewDecoder;
import com.mishiranu.dashchan.util.GraphicsUtils;
import com.mishiranu.dashchan.util.IOUtils;
import com.mishiranu.dashchan.util.MimeTypes;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;

public abstract class FileHolder {
	public abstract String getName();
	public abstract int getSize();
	public abstract InputStream openInputStream() throws IOException;
	public abstract ParcelFileDescriptor openFileDescriptor() throws IOException;

	public String getExtension() {
		return StringUtils.getFileExtension(getName());
	}

	public enum ImageType {NOT_IMAGE, IMAGE_JPEG, IMAGE_PNG, IMAGE_GIF, IMAGE_WEBP, IMAGE_BMP, IMAGE_SVG,
		IMAGE_HEIF, IMAGE_AVIF, IMAGE_TIFF}

	private static class ImageData {
		public final ImageType type;
		public final JpegData jpegData;
		public final PngData pngData;
		public final int width;
		public final int height;

		public ImageData(ImageType type, JpegData jpegData, PngData pngData, int width, int height) {
			this.type = type;
			this.jpegData = jpegData;
			this.pngData = pngData;
			this.width = width;
			this.height = height;
		}

		public int getRotation() {
			JpegData jpegData = this.jpegData;
			return jpegData != null && jpegData.exifData != null ? jpegData.exifData.getRotation() : 0;
		}

		public Float getGammaCorrectionForSkia() {
			if (GraphicsUtils.SKIA_SUPPORTS_GAMMA_CORRECTION) {
				return null;
			} else {
				PngData pngData = this.pngData;
				return pngData != null ? pngData.getGammaCorrection() : null;
			}
		}

		public boolean isRegionDecoderSupported() {
			JpegData jpegData = this.jpegData;
			return type != ImageType.IMAGE_TIFF && (jpegData == null || !jpegData.forbidRegionDecoder);
		}
	}

	private transient ImageData imageData;

	private static final XmlPullParserFactory PARSER_FACTORY;

	static {
		try {
			PARSER_FACTORY = XmlPullParserFactory.newInstance();
		} catch (XmlPullParserException e) {
			throw new RuntimeException(e);
		}
	}

	private static final int[] SIGNATURE_JPEG = {0xff, 0xd8, 0xff};
	private static final int[] SIGNATURE_PNG = {0x89, 'P', 'N', 'G', '\r', '\n', 0x1a, '\n'};
	private static final int[] SIGNATURE_GIF = {'G', 'I', 'F', '8', -1, 'a'};
	private static final int[] SIGNATURE_WEBP = {'R', 'I', 'F', 'F', -1, -1, -1, -1, 'W', 'E', 'B', 'P'};
	private static final int[] SIGNATURE_BMP = {'B', 'M'};
	private static final int[] SIGNATURE_TIFF_LE = {'I', 'I', 42, 0};
	private static final int[] SIGNATURE_TIFF_BE = {'M', 'M', 0, 42};

	private static boolean startsWith(byte[] where, int[] what) {
		if (where == null || what == null) {
			return false;
		}
		if (what.length > where.length) {
			return false;
		}
		for (int i = 0; i < what.length; i++) {
			if (what[i] >= 0 && what[i] != (where[i] & 0xff)) {
				return false;
			}
		}
		return true;
	}

	private ImageData obtainImageData() {
		ImageType type = ImageType.NOT_IMAGE;
		JpegData jpegData = null;
		PngData pngData = null;
		int width = -1;
		int height = -1;
		BitmapFactory.Options options = new BitmapFactory.Options();
		options.inJustDecodeBounds = true;
		readBitmapSimple(options);
		if (options.outWidth > 0 && options.outHeight > 0) {
			// Identical ISOBMFF signatures can wrap different codecs. Use the format
			// identified by the platform decoder, including for files without an extension.
			if ("image/heif".equals(options.outMimeType) || "image/heic".equals(options.outMimeType)) {
				return new ImageData(ImageType.IMAGE_HEIF, null, null, options.outWidth, options.outHeight);
			}
			if ("image/avif".equals(options.outMimeType)) {
				return new ImageData(ImageType.IMAGE_AVIF, null, null, options.outWidth, options.outHeight);
			}
			if ("image/tiff".equals(options.outMimeType)) {
				return new ImageData(ImageType.IMAGE_TIFF, null, null, options.outWidth, options.outHeight);
			}
			byte[] signature = null;
			boolean success = false;
			try (InputStream input = openInputStream()) {
				signature = new byte[12];
				success = IOUtils.readExactlyCheck(input, signature, 0, signature.length);
			} catch (IOException e) {
				// Ignore
			}
			if (success) {
				if (startsWith(signature, SIGNATURE_PNG)) {
					type = ImageType.IMAGE_PNG;
				} else if (startsWith(signature, SIGNATURE_JPEG)) {
					type = ImageType.IMAGE_JPEG;
				} else if (startsWith(signature, SIGNATURE_GIF)) {
					type = ImageType.IMAGE_GIF;
				} else if (startsWith(signature, SIGNATURE_WEBP)) {
					type = ImageType.IMAGE_WEBP;
				} else if (startsWith(signature, SIGNATURE_BMP)) {
					type = ImageType.IMAGE_BMP;
				}
				if (type != ImageType.NOT_IMAGE) {
					boolean swapDimensions = false;
					if (type == ImageType.IMAGE_JPEG) {
						try (InputStream input = openInputStream()) {
							jpegData = JpegData.extract(input);
						} catch (IOException e) {
							// Ignore
						}
						if (jpegData != null && jpegData.exifData != null) {
							int rotation = jpegData.exifData.getRotation();
							swapDimensions = rotation % 180 != 0;
						}
					} else if (type == ImageType.IMAGE_PNG) {
						try (InputStream input = openInputStream()) {
							pngData = PngData.extract(input);
						} catch (IOException e) {
							// Ignore
						}
					}
					if (swapDimensions) {
						width = options.outHeight;
						height = options.outWidth;
					} else {
						width = options.outWidth;
						height = options.outHeight;
					}
				}
			}
		} else {
			try (BufferedInputStream input = new BufferedInputStream(openInputStream())) {
				byte[] signature = new byte[4];
				input.mark(signature.length);
				if (IOUtils.readExactlyCheck(input, signature, 0, signature.length)
						&& (startsWith(signature, SIGNATURE_TIFF_LE) || startsWith(signature, SIGNATURE_TIFF_BE))) {
					return new ImageData(ImageType.IMAGE_TIFF, null, null, -1, -1);
				}
				input.reset();
				XmlPullParser parser = PARSER_FACTORY.newPullParser();
				parser.setInput(input, null);
				int token;
				OUTER: while ((token = parser.next()) != XmlPullParser.END_DOCUMENT) {
					switch (token) {
						case XmlPullParser.START_TAG: {
							if ("svg".equals(parser.getName())) {
								String widthString = parser.getAttributeValue(null, "width");
								String heightString = parser.getAttributeValue(null, "height");
								if (widthString != null && heightString != null) {
									try {
										width = Integer.parseInt(widthString);
										height = Integer.parseInt(heightString);
									} catch (NumberFormatException e) {
										width = -1;
										height = -1;
									}
								}
								type = ImageType.IMAGE_SVG;
								break OUTER;
							}
							break;
						}
					}
				}
			} catch (IOException | XmlPullParserException e) {
				// Ignore
			}
		}
		return new ImageData(type, jpegData, pngData, width, height);
	}

	private ImageData getImageData() {
		if (imageData == null) {
			synchronized (this) {
				if (imageData == null) {
					imageData = obtainImageData();
				}
			}
		}
		return imageData;
	}

	public ImageType getImageType() {
		return getImageData().type;
	}

	public boolean isImage() {
		return getImageData().type != ImageType.NOT_IMAGE;
	}

	public JpegData getJpegData() {
		return getImageData().jpegData;
	}

	public PngData getPngData() {
		return getImageData().pngData;
	}

	public int getImageRotation() {
		return getImageData().getRotation();
	}

	public Float getImageGammaCorrectionForSkia() {
		return getImageData().getGammaCorrectionForSkia();
	}

	public boolean isImageRegionDecoderSupported() {
		return getImageData().isRegionDecoderSupported();
	}

	public int getImageWidth() {
		return getImageData().width;
	}

	public int getImageHeight() {
		return getImageData().height;
	}

	public Bitmap readImageBitmap(int maxSize, boolean mayUseRegionDecoder, boolean mayUseWebViewDecoder) {
		return readImageBitmap(maxSize, mayUseRegionDecoder, mayUseWebViewDecoder, false);
	}

	/** Mutable sRGB pixels for an owner that edits its decode in place, without another full-size copy. */
	public Bitmap readImageBitmap(int maxSize, boolean mayUseRegionDecoder, boolean mayUseWebViewDecoder,
			boolean mutable) {
		ImageData imageData = getImageData();
		if (imageData.type == ImageType.IMAGE_TIFF) {
			try (ParcelFileDescriptor descriptor = openFileDescriptor()) {
				return VideoPlayer.decodeTiff(MainApplication.getInstance(), descriptor, maxSize);
			} catch (IOException e) {
				return null;
			}
		}
		if (imageData.type != ImageType.NOT_IMAGE) {
			BitmapFactory.Options options = new BitmapFactory.Options();
			if (mutable) {
				options.inMutable = true;
				options.inPreferredConfig = Bitmap.Config.ARGB_8888;
				options.inPreferredColorSpace = android.graphics.ColorSpace.get(android.graphics.ColorSpace.Named.SRGB);
			}
			options.inSampleSize = calculateInSampleSize(maxSize, imageData.width, imageData.height);
			Bitmap bitmap = readBitmapInternal(options, mayUseRegionDecoder, mayUseWebViewDecoder);
			if (bitmap != null) {
				int rotation = imageData.getRotation();
				bitmap = GraphicsUtils.applyRotation(bitmap, rotation);
				Float gammaCorrection = imageData.getGammaCorrectionForSkia();
				if (gammaCorrection != null) {
					bitmap = GraphicsUtils.applyGammaCorrection(bitmap, gammaCorrection);
				}
			}
			return bitmap;
		}
		return null;
	}

	private Bitmap readBitmapInternal(BitmapFactory.Options options, boolean mayUseRegionDecoder,
			boolean mayUseWebViewDecoder) {
		ImageData imageData = getImageData();
		if (imageData.type == ImageType.NOT_IMAGE) {
			return null;
		}
		if (imageData.type != ImageType.IMAGE_SVG) {
			Bitmap bitmap = readBitmapSimple(options);
			if (bitmap != null) {
				return bitmap;
			}
			if (mayUseRegionDecoder && imageData.isRegionDecoderSupported()) {
				BitmapRegionDecoder decoder = null;
				try (InputStream input = openInputStream()) {
					decoder = GraphicsUtils.createBitmapRegionDecoder(input);
					return decoder.decodeRegion(new Rect(0, 0, decoder.getWidth(), decoder.getHeight()), options);
				} catch (IOException e) {
					e.printStackTrace();
				} finally {
					if (decoder != null) {
						decoder.recycle();
					}
				}
			}
		}
		if (mayUseWebViewDecoder) {
			return WebViewDecoder.loadBitmap(this, options);
		}
		return null;
	}

	private Bitmap readBitmapSimple(BitmapFactory.Options options) {
		try (InputStream input = openInputStream()) {
			return BitmapFactory.decodeStream(input, null, options);
		} catch (IOException e) {
			e.printStackTrace();
			return null;
		}
	}

	public static int calculateInSampleSize(int max, int width, int height) {
		if (width > max || height > max) {
			int size = Math.max(width, height);
			int scale = (size + max - 1) / max;
			int inSampleSize = 1;
			while (scale > inSampleSize) {
				inSampleSize *= 2;
			}
			return inSampleSize;
		}
		return 1;
	}

	private static class FileFileHolder extends FileHolder {
		private final File file;

		public FileFileHolder(File file) {
			this.file = file;
		}

		@Override
		public String getName() {
			return file.getName();
		}

		@Override
		public int getSize() {
			return (int) VaultStreams.size(file);
		}

		@Override
		public InputStream openInputStream() throws IOException {
			return VaultStreams.read(file);
		}

		@Override
		public ParcelFileDescriptor openFileDescriptor() throws IOException {
			ParcelFileDescriptor descriptor = VaultStreams.descriptor(file);
			if (descriptor == null) {
				throw new FileNotFoundException("File descriptor is null");
			}
			return descriptor;
		}

		@Override
		public boolean equals(Object o) {
			if (o == this) {
				return true;
			}
			if (o instanceof FileFileHolder) {
				return ((FileFileHolder) o).file.equals(file);
			}
			return false;
		}

		@Override
		public int hashCode() {
			return file.hashCode();
		}
	}

	private static class ContentFileHolder extends FileHolder {
		private final String uriString;
		private final String name;
		private final int size;

		public ContentFileHolder(Uri uri, String name, int size, boolean calculateSize) {
			this.uriString = uri.toString();
			this.name = name;
			if (calculateSize) {
				try (InputStream input = openInputStream()) {
					long newSize = 0;
					byte[] buffer = new byte[8192];
					int count;
					while ((count = input.read(buffer)) != -1) {
						newSize += count;
						if (newSize > Integer.MAX_VALUE) {
							newSize = -1;
							break;
						}
					}
					size = (int) newSize;
				} catch (IOException e) {
					// Ignore
				}
			}
			this.size = size;
		}

		@Override
		public String getName() {
			return name;
		}

		@Override
		public int getSize() {
			return size;
		}

		@Override
		public InputStream openInputStream() throws IOException {
			Uri uri = toUri();
			String path = uri.getPath();
			if (!"content".equals(uri.getScheme()) || StringUtils.isEmpty(uri.getAuthority())
					|| path == null || path.contains("..") || path.startsWith("/data")) {
				throw new IOException("Unsafe content URI");
			}
			try {
				InputStream inputStream = MainApplication.getInstance()
						.getContentResolver().openInputStream(uri);
				if (inputStream == null) {
					throw new IOException("InputStream is empty");
				}
				return inputStream;
			} catch (SecurityException e) {
				throw new IOException(e);
			} catch (Exception e) {
				e.printStackTrace();
				throw new IOException(e);
			}
		}

		@Override
		public ParcelFileDescriptor openFileDescriptor() throws IOException {
			Uri uri = toUri();
			String path = uri.getPath();
			if (!"content".equals(uri.getScheme()) || StringUtils.isEmpty(uri.getAuthority())
					|| path == null || path.contains("..") || path.startsWith("/data")) {
				throw new IOException("Unsafe content URI");
			}
			try {
				ParcelFileDescriptor descriptor = MainApplication.getInstance()
						.getContentResolver().openFileDescriptor(uri, "r");
				if (descriptor == null) {
					throw new FileNotFoundException("File descriptor is null");
				}
				return descriptor;
			} catch (SecurityException | IllegalArgumentException e) {
				throw new IOException(e);
			}
		}

		private Uri toUri() {
			return Uri.parse(uriString);
		}

		@Override
		public boolean equals(Object o) {
			if (o == this) {
				return true;
			}
			if (o instanceof ContentFileHolder) {
				return ((ContentFileHolder) o).uriString.equals(uriString);
			}
			return false;
		}

		@Override
		public int hashCode() {
			return uriString.hashCode();
		}
	}

	private static long fileNameStart = System.currentTimeMillis();

	public static FileHolder obtain(File file) {
		return new FileFileHolder(file);
	}

	public static FileHolder obtain(Uri uri) {
		return obtain(uri, true);
	}

	public static FileHolder obtainForStreaming(Uri uri) {
		return obtain(uri, false);
	}

	private static FileHolder obtain(Uri uri, boolean calculateSize) {
		String scheme = uri.getScheme();
		// Uri instances accepted here originate outside the app (document picker,
		// sharing or receive-content). Never turn an external file:// path into a
		// File; internal files must use obtain(File), where the caller owns the path.
		String path = uri.getPath();
		if ("content".equals(scheme) && !StringUtils.isEmpty(uri.getAuthority())
				&& path != null && !path.contains("..") && !path.startsWith("/data")) {
			try (Cursor cursor = MainApplication.getInstance()
					.getContentResolver().query(uri, null, null, null, null)) {
				if (cursor != null && cursor.moveToFirst()) {
					int nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
					int sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE);
					if (sizeIndex >= 0 || !calculateSize) {
						String name = nameIndex >= 0 ? cursor.getString(nameIndex) : null;
						long longSize = sizeIndex >= 0 ? cursor.getLong(sizeIndex) : -1;
						int size = longSize >= 0 && longSize <= Integer.MAX_VALUE ? (int) longSize : -1;
						if (StringUtils.isEmpty(name)) {
							// Some providers omit DISPLAY_NAME. Use a filename-like URI segment,
							// but do not mistake an opaque document ID for a filename.
							String segment = uri.getLastPathSegment();
							if (!StringUtils.isEmpty(segment)) {
								int separator = Math.max(segment.lastIndexOf('/'), segment.lastIndexOf(':'));
								String candidate = segment.substring(separator + 1);
								if (!candidate.startsWith(".")
										&& !StringUtils.isEmpty(StringUtils.getFileExtension(candidate))) {
									name = candidate;
								}
							}
						}
						if (StringUtils.isEmpty(name)) {
							int mimeTypeIndex = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE);
							if (mimeTypeIndex >= 0) {
								String mimeType = cursor.getString(mimeTypeIndex);
								if (mimeType != null) {
									String extension = MimeTypes.toExtension(mimeType);
									if (!StringUtils.isEmpty(extension)) {
										name = ++fileNameStart + "." + extension;
									}
								}
							}
						}
						if (StringUtils.isEmpty(name)) {
							name = ++fileNameStart + ".bin";
						}
						return new ContentFileHolder(uri, name, size, calculateSize);
					}
				}
			} catch (SecurityException e) {
				e.printStackTrace();
				return null;
			} catch (IllegalArgumentException e) {
				// A document provider may reject a URI when the file was removed after
				// it had been resolved. Treat it as an unavailable file.
				return null;
			} catch (RuntimeException e) {
				android.util.Log.w("FileHolder", "provider_failed type=" + e.getClass().getSimpleName());
				return null;
			}
		}
		return null;
	}

	public static FileHolder obtain(DataFile file) {
		Pair<File, Uri> fileOrUri = file.getFileOrUri();
		if (fileOrUri.first != null) {
			return obtain(fileOrUri.first);
		} else if (fileOrUri.second != null) {
			return obtain(fileOrUri.second);
		} else {
			return null;
		}
	}
}

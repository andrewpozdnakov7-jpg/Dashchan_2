#include <android/bitmap.h>
#include <errno.h>
#include <jni.h>
#include <stdint.h>
#include <sys/stat.h>
#include <unistd.h>

#include <libavcodec/avcodec.h>
#include <libavutil/frame.h>
#include <libswscale/swscale.h>

enum {
	TIFF_MAX_FILE_BYTES = 64 * 1024 * 1024,
	TIFF_MAX_PIXELS = 32 * 1024 * 1024,
	TIFF_MAX_BITMAP_SIDE = 4096,
};

/* This route receives a staged file or a regular cached attachment. The TIFF
 * codec consumes one packet containing the entire file, including the IFD. */
static int read_tiff_packet(int fd, AVPacket * packet) {
	struct stat info;
	if (fstat(fd, &info) != 0 || !S_ISREG(info.st_mode) || info.st_size < 8 ||
			info.st_size > TIFF_MAX_FILE_BYTES || av_new_packet(packet, (int) info.st_size) < 0) {
		return 0;
	}
	for (int offset = 0; offset < packet->size;) {
		ssize_t count = pread(fd, packet->data + offset, (size_t) (packet->size - offset), offset);
		if (count < 0 && errno == EINTR) continue;
		if (count <= 0) return 0;
		offset += (int) count;
	}
	return 1;
}

static AVFrame * decode_tiff_frame(int fd) {
	const AVCodec * codec = avcodec_find_decoder(AV_CODEC_ID_TIFF);
	if (codec == NULL) return NULL;

	AVFrame * frame = av_frame_alloc();
	AVPacket * packet = av_packet_alloc();
	AVCodecContext * decoder = avcodec_alloc_context3(codec);
	if (frame == NULL || packet == NULL || decoder == NULL) goto failure;

	decoder->max_pixels = TIFF_MAX_PIXELS;
	decoder->thread_count = 1;
	if (!read_tiff_packet(fd, packet) || avcodec_open2(decoder, codec, NULL) < 0 ||
			avcodec_send_packet(decoder, packet) < 0 || avcodec_receive_frame(decoder, frame) < 0 ||
			frame->width <= 0 || frame->height <= 0 || (int64_t) frame->width * frame->height > TIFF_MAX_PIXELS) {
		goto failure;
	}
	avcodec_free_context(&decoder);
	av_packet_free(&packet);
	return frame;

failure:
	avcodec_free_context(&decoder);
	av_packet_free(&packet);
	av_frame_free(&frame);
	return NULL;
}

static jobject create_bitmap(JNIEnv * env, int width, int height) {
	jclass bitmap_class = (*env)->FindClass(env, "android/graphics/Bitmap");
	if (bitmap_class == NULL) return NULL;
	jclass config_class = (*env)->FindClass(env, "android/graphics/Bitmap$Config");
	if (config_class == NULL) return NULL;
	jfieldID config_field = (*env)->GetStaticFieldID(env, config_class, "ARGB_8888", "Landroid/graphics/Bitmap$Config;");
	if (config_field == NULL) return NULL;
	jmethodID create = (*env)->GetStaticMethodID(env, bitmap_class, "createBitmap",
			"(IILandroid/graphics/Bitmap$Config;)Landroid/graphics/Bitmap;");
	if (create == NULL) return NULL;
	jobject config = (*env)->GetStaticObjectField(env, config_class, config_field);
	if (config == NULL) return NULL;
	return (*env)->CallStaticObjectMethod(env, bitmap_class, create, width, height, config);
}

static jobject copy_bitmap(JNIEnv * env, const AVFrame * rgba) {
	jobject bitmap = create_bitmap(env, rgba->width, rgba->height);
	if ((*env)->ExceptionCheck(env) || bitmap == NULL) return NULL;

	AndroidBitmapInfo info;
	void * pixels = NULL;
	if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
			info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
			info.width != (uint32_t) rgba->width || info.height != (uint32_t) rgba->height ||
			info.stride < info.width * 4 || AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
		return NULL;
	}
	for (int y = 0; y < rgba->height; y++) {
		const uint8_t * src = rgba->data[0] + (size_t) y * rgba->linesize[0];
		uint8_t * dst = (uint8_t *) pixels + (size_t) y * info.stride;
		for (int x = 0; x < rgba->width; x++, src += 4, dst += 4) {
			unsigned int alpha = src[3];
			// Canvas expects a premultiplied Android bitmap.
			dst[0] = (src[0] * alpha + 127) / 255;
			dst[1] = (src[1] * alpha + 127) / 255;
			dst[2] = (src[2] * alpha + 127) / 255;
			dst[3] = (uint8_t) alpha;
		}
	}
	return AndroidBitmap_unlockPixels(env, bitmap) == ANDROID_BITMAP_RESULT_SUCCESS ? bitmap : NULL;
}

JNIEXPORT jobject JNICALL Java_com_mishiranu_dashchan_media_VideoPlayer_00024Holder_decodeTiff(
		JNIEnv * env, jobject instance, jint fd, jint max_size) {
	(void) instance;
	AVFrame * frame = decode_tiff_frame(fd);
	if (frame == NULL) return NULL;

	int limit = max_size > 0 && max_size < TIFF_MAX_BITMAP_SIDE ? max_size : TIFF_MAX_BITMAP_SIDE;
	int longest = frame->width > frame->height ? frame->width : frame->height;
	int width = longest > limit ? (int) ((int64_t) frame->width * limit / longest) : frame->width;
	int height = longest > limit ? (int) ((int64_t) frame->height * limit / longest) : frame->height;
	if (width == 0) width = 1;
	if (height == 0) height = 1;

	jobject bitmap = NULL;
	AVFrame * rgba = av_frame_alloc();
	if (rgba != NULL) {
		rgba->width = width;
		rgba->height = height;
		rgba->format = AV_PIX_FMT_RGBA;
		struct SwsContext * scale = sws_getContext(frame->width, frame->height, frame->format, width, height,
				AV_PIX_FMT_RGBA, SWS_BILINEAR, NULL, NULL, NULL);
		int converted = scale != NULL && av_frame_get_buffer(rgba, 32) >= 0 &&
				sws_scale(scale, (const uint8_t * const *) frame->data, frame->linesize, 0, frame->height,
						rgba->data, rgba->linesize) == height;
		sws_freeContext(scale);
		av_frame_free(&frame);
		if (converted) bitmap = copy_bitmap(env, rgba);
		av_frame_free(&rgba);
	} else {
		av_frame_free(&frame);
	}
	return bitmap;
}

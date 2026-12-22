#include "frame_bitmap.h"

#include <android/bitmap.h>
#include <libswscale/swscale.h>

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

jobject makeScaledFrameBitmap(JNIEnv * env, const AVFrame * frame, int max_side, AVRational sar) {
	if (frame->width <= 0 || frame->height <= 0 || max_side <= 0) return NULL;
	int width = frame->width;
	int height = frame->height;
	if (sar.num > 0 && sar.den > 0) {
		if (sar.num < sar.den) width = (int) (((int64_t) width * sar.num + sar.den / 2) / sar.den);
		else if (sar.num > sar.den) height = (int) (((int64_t) height * sar.den + sar.num / 2) / sar.num);
	}
	int longest = width > height ? width : height;
	if (longest > max_side) {
		width = (int) ((int64_t) width * max_side / longest);
		height = (int) ((int64_t) height * max_side / longest);
	}
	if (width == 0) width = 1;
	if (height == 0) height = 1;

	AVFrame * rgba = av_frame_alloc();
	if (!rgba) return NULL;
	rgba->width = width;
	rgba->height = height;
	rgba->format = AV_PIX_FMT_RGBA;
	struct SwsContext * scale = sws_getContext(frame->width, frame->height, frame->format, width, height,
			AV_PIX_FMT_RGBA, SWS_BILINEAR, NULL, NULL, NULL);
	int converted = scale != NULL && av_frame_get_buffer(rgba, 32) >= 0 &&
			sws_scale(scale, (const uint8_t * const *) frame->data, frame->linesize, 0, frame->height,
					rgba->data, rgba->linesize) == height;
	sws_freeContext(scale);
	jobject bitmap = converted ? copy_bitmap(env, rgba) : NULL;
	av_frame_free(&rgba);
	return bitmap;
}

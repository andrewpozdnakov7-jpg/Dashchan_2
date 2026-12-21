#include "frame_bitmap.h"

#include <errno.h>
#include <stdint.h>
#include <sys/stat.h>
#include <unistd.h>

#include <libavcodec/avcodec.h>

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

JNIEXPORT jobject JNICALL Java_com_mishiranu_dashchan_media_VideoPlayer_00024Holder_decodeTiff(
		JNIEnv * env, jobject instance, jint fd, jint max_size) {
	(void) instance;
	AVFrame * frame = decode_tiff_frame(fd);
	if (frame == NULL) return NULL;

	int limit = max_size > 0 && max_size < TIFF_MAX_BITMAP_SIDE ? max_size : TIFF_MAX_BITMAP_SIDE;
	jobject bitmap = makeScaledFrameBitmap(env, frame, limit, (AVRational) {1, 1});
	av_frame_free(&frame);
	return bitmap;
}

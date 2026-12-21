#ifndef _FILE_OFFSET_BITS
#define _FILE_OFFSET_BITS 64
#endif
#ifndef _POSIX_C_SOURCE
#define _POSIX_C_SOURCE 200809L
#endif

#include "frame_bitmap.h"
#include "player_internal.h"

#include <errno.h>
#include <stdio.h>
#include <sys/stat.h>
#include <unistd.h>

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/mem.h>
#include <libavutil/time.h>

enum {
	THUMBNAIL_IO_BUFFER = 32 * 1024,
	THUMBNAIL_READ_LIMIT = 4 * 1024 * 1024,
	THUMBNAIL_TIME_LIMIT_US = 400 * 1000,
	THUMBNAIL_PACKET_LIMIT = 128,
	THUMBNAIL_MAX_PIXELS = 16 * 1024 * 1024,
	THUMBNAIL_MAX_SIDE = 1024,
};

typedef struct {
	int fd;
	int64_t start;
	int64_t length;
	int64_t position;
	int read_budget;
	int64_t deadline;
	JNIEnv * env;
	jobject cancellation;
	jmethodID is_canceled;
} ThumbnailInput;

static int thumbnail_interrupted(void * opaque) {
	ThumbnailInput * input = opaque;
	JNIEnv * env = input->env;
	if (av_gettime_relative() >= input->deadline || (*env)->ExceptionCheck(env)) return 1;
	return (*env)->CallBooleanMethod(env, input->cancellation, input->is_canceled) || (*env)->ExceptionCheck(env);
}

static int thumbnail_read(void * opaque, uint8_t * buffer, int size) {
	ThumbnailInput * input = opaque;
	if (thumbnail_interrupted(input)) return AVERROR_EXIT;
	int64_t remaining = input->length - input->position;
	if (remaining <= 0 || input->read_budget <= 0) return AVERROR_EOF;
	if (size > remaining) size = (int) remaining;
	if (size > input->read_budget) size = input->read_budget;
	ssize_t count = pread(input->fd, buffer, (size_t) size, input->start + input->position);
	if (count < 0) return AVERROR(errno);
	if (count == 0) return AVERROR_EOF;
	input->position += count;
	input->read_budget -= (int) count;
	return (int) count;
}

static int64_t thumbnail_seek(void * opaque, int64_t offset, int whence) {
	ThumbnailInput * input = opaque;
	if (thumbnail_interrupted(input)) return AVERROR_EXIT;
	whence &= ~AVSEEK_FORCE;
	if (whence == AVSEEK_SIZE) return input->length;
	int64_t base;
	switch (whence) {
		case SEEK_SET: base = 0; break;
		case SEEK_CUR: base = input->position; break;
		case SEEK_END: base = input->length; break;
		default: return AVERROR(EINVAL);
	}
	if (offset < -base || offset > input->length - base) return AVERROR(EINVAL);
	input->position = base + offset;
	return input->position;
}

static int reject_external_io(AVFormatContext * format, AVIOContext ** io, const char * url,
		int flags, AVDictionary ** options) {
	(void) format;
	(void) io;
	(void) url;
	(void) flags;
	(void) options;
	return AVERROR(EACCES);
}

static int first_video_stream(AVFormatContext * format) {
	for (unsigned int index = 0; index < format->nb_streams; index++) {
		AVStream * stream = format->streams[index];
		if (stream->codecpar->codec_type == AVMEDIA_TYPE_VIDEO &&
				!(stream->disposition & AV_DISPOSITION_ATTACHED_PIC)) return (int) index;
	}
	return -1;
}

static int decode_first_frame(AVFormatContext * format, int stream_index, AVCodecContext * decoder,
		AVPacket * packet, AVFrame * frame, ThumbnailInput * input) {
	for (int i = 0; i < THUMBNAIL_PACKET_LIMIT && !thumbnail_interrupted(input); i++) {
		if (av_read_frame(format, packet) < 0) break;
		int result = AVERROR(EAGAIN);
		if (packet->stream_index == stream_index) {
			result = avcodec_send_packet(decoder, packet);
			if (result >= 0) result = avcodec_receive_frame(decoder, frame);
		}
		av_packet_unref(packet);
		if (result == 0) return 1;
		if (result != AVERROR(EAGAIN)) break;
	}
	// A decoder can still hold the first frame when reading a truncated file ends.
	return !thumbnail_interrupted(input) && avcodec_send_packet(decoder, NULL) >= 0 &&
			avcodec_receive_frame(decoder, frame) >= 0;
}

JNIEXPORT jobject JNICALL Java_com_mishiranu_dashchan_media_VideoPlayer_00024Holder_decodeVideoThumbnail(
		JNIEnv * env, jobject instance, jint fd, jlong start, jlong declared_length, jint max_side,
		jobject cancellation, jintArray rotation) {
	(void) instance;
	struct stat info;
	if (max_side <= 0 || start < 0 || fstat(fd, &info) != 0 || !S_ISREG(info.st_mode) || start >= info.st_size) return NULL;
	int64_t length = info.st_size - start;
	if (declared_length >= 0 && declared_length < length) length = declared_length;
	if (length < 8) return NULL;

	jclass signal_class = (*env)->GetObjectClass(env, cancellation);
	if (!signal_class) return NULL;
	jmethodID is_canceled = (*env)->GetMethodID(env, signal_class, "isCanceled", "()Z");
	if (!is_canceled) return NULL;
	ThumbnailInput input = {
		.fd = fd, .start = start, .length = length, .read_budget = THUMBNAIL_READ_LIMIT,
		.deadline = av_gettime_relative() + THUMBNAIL_TIME_LIMIT_US,
		.env = env, .cancellation = cancellation, .is_canceled = is_canceled,
	};
	if (thumbnail_interrupted(&input)) return NULL;

	uint8_t * buffer = av_malloc(THUMBNAIL_IO_BUFFER);
	if (!buffer) return NULL;
	AVIOContext * io = avio_alloc_context(buffer, THUMBNAIL_IO_BUFFER, 0, &input,
			thumbnail_read, NULL, thumbnail_seek);
	if (!io) {
		av_free(buffer);
		return NULL;
	}

	jobject bitmap = NULL;
	AVCodecContext * decoder = NULL;
	AVPacket * packet = NULL;
	AVFrame * frame = NULL;
	AVFormatContext * format = avformat_alloc_context();
	if (!format) goto finish;
	format->pb = io;
	format->flags |= AVFMT_FLAG_CUSTOM_IO;
	format->io_open = reject_external_io;
	format->interrupt_callback.callback = thumbnail_interrupted;
	format->interrupt_callback.opaque = &input;
	// Identify the container from its header within the thumbnail I/O budget.
	AVDictionary * options = NULL;
	av_dict_set(&options, "format_whitelist", "mov,matroska,webm,avi", 0);
	int opened = avformat_open_input(&format, "", NULL, &options);
	av_dict_free(&options);
	if (opened < 0) goto finish;
	int index = first_video_stream(format);
	if (index < 0 || thumbnail_interrupted(&input)) goto finish;
	AVStream * stream = format->streams[index];
	const AVCodec * codec = avcodec_find_decoder(stream->codecpar->codec_id);
	if (!codec) goto finish;
	decoder = avcodec_alloc_context3(codec);
	if (!decoder || avcodec_parameters_to_context(decoder, stream->codecpar) < 0) goto finish;
	decoder->max_pixels = THUMBNAIL_MAX_PIXELS;
	decoder->thread_count = 1;
	if (avcodec_open2(decoder, codec, NULL) < 0) goto finish;

	packet = av_packet_alloc();
	frame = av_frame_alloc();
	if (!packet || !frame || !decode_first_frame(format, index, decoder, packet, frame, &input) ||
			thumbnail_interrupted(&input) || (int64_t) frame->width * frame->height > THUMBNAIL_MAX_PIXELS) goto finish;
	AVRational sar = av_guess_sample_aspect_ratio(format, stream, frame);
	if (sar.num <= 0 || sar.den <= 0) sar = decoder->sample_aspect_ratio;
	bitmap = makeScaledFrameBitmap(env, frame, max_side < THUMBNAIL_MAX_SIDE ? max_side : THUMBNAIL_MAX_SIDE, sar);
	if (bitmap) {
		jint angle = playerReadVideoRotation(stream);
		(*env)->SetIntArrayRegion(env, rotation, 0, 1, &angle);
	}

finish:
	av_frame_free(&frame);
	av_packet_free(&packet);
	avcodec_free_context(&decoder);
	avformat_close_input(&format);
	av_freep(&io->buffer);
	avio_context_free(&io);
	return bitmap;
}

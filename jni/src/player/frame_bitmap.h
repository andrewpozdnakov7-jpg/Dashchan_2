#ifndef PLAYER_FRAME_BITMAP_H
#define PLAYER_FRAME_BITMAP_H

#include <jni.h>
#include <libavutil/frame.h>

jobject makeScaledFrameBitmap(JNIEnv * env, const AVFrame * frame, int max_side, AVRational sar);

#endif

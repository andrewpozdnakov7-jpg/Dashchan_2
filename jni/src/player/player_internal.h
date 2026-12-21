#ifndef PLAYER_INTERNAL_H
#define PLAYER_INTERNAL_H

#include "util.h"
#include "player_video_policy.h"

#include <jni.h>
#include <pthread.h>
#include <stdint.h>

#include <SLES/OpenSLES.h>
#include <SLES/OpenSLES_Android.h>
#include <android/native_window_jni.h>

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>

#define INDEX_NO_STREAM -1
#define AUDIO_OUTPUT_QUEUE_CAPACITY 2
#define PLAYBACK_SPEED_DEFAULT 1000
#define PLAYBACK_SPEED_MIN 10
#define PLAYBACK_SPEED_MAX 10000
#define WINDOW_FORMAT_YV12 0x32315659

#define POINTER_CAST(addr) (void *) (long) (addr)
#define UNLOCK_AND_GOTO(mutex, label) {pthread_mutex_unlock(mutex); goto label;}

#define BRIDGE_MESSAGE_PLAYBACK_COMPLETE 1
#define BRIDGE_MESSAGE_SIZE_CHANGED 2
#define BRIDGE_MESSAGE_START_SEEKING 3
#define BRIDGE_MESSAGE_END_SEEKING 4
#define BRIDGE_MESSAGE_PLAYBACK_ERROR 5

#define PACKET_HOLDER_MEDIA 0
#define PACKET_HOLDER_END_OF_STREAM 1
#define PACKET_HOLDER_SURFACE_REQUEST 2

#define PAUSED_SEEK_NONE 0
#define PAUSED_SEEK_DECODING 1
#define PAUSED_SEEK_FRAME_QUEUED 2

#define PLAYER_SEND_MESSAGE(env, p, b, what) \
	(*(env))->CallVoidMethod((env), (p)->bridge.native, (b)->methodOnMessage, (what))

#define HAS_STREAM(p, stream) ((p)->av.stream##StreamIndex != INDEX_NO_STREAM)
#define GET_STREAM(p, stream) ((p)->av.format->streams[(p)->av.stream##StreamIndex])
#define GET_CONTEXT(p, stream) ((p)->av.stream##Context)

typedef struct Player Player;
typedef struct Bridge Bridge;
typedef struct PacketHolder PacketHolder;
typedef struct AudioBuffer AudioBuffer;
typedef struct VideoFrameExtra VideoFrameExtra;
typedef struct ScaleHolder ScaleHolder;

enum {
	DIAGNOSTICS_AUDIO_STAGE_IDLE,
	DIAGNOSTICS_AUDIO_STAGE_WAIT_FRAME_MUTEX,
	DIAGNOSTICS_AUDIO_STAGE_DECODE_FRAME,
	DIAGNOSTICS_AUDIO_STAGE_WAIT_SLEEP_BUFFER_MUTEX,
	DIAGNOSTICS_AUDIO_STAGE_QUEUE_BUFFER
};

enum {
	DIAGNOSTICS_MEDIACODEC_STAGE_IDLE,
	DIAGNOSTICS_MEDIACODEC_STAGE_WAIT_FRAME_MUTEX,
	DIAGNOSTICS_MEDIACODEC_STAGE_SEND_PACKET,
	DIAGNOSTICS_MEDIACODEC_STAGE_RECEIVE_FRAME,
	DIAGNOSTICS_MEDIACODEC_STAGE_WAIT_SLEEP_DRAW_MUTEX,
	DIAGNOSTICS_MEDIACODEC_STAGE_RENDER_FRAME,
	DIAGNOSTICS_MEDIACODEC_STAGE_WAIT_RENDER_TIME,
	DIAGNOSTICS_MEDIACODEC_STAGE_SCHEDULE_BUFFER,
	DIAGNOSTICS_MEDIACODEC_STAGE_RELEASE_BUFFER,
	DIAGNOSTICS_MEDIACODEC_STAGE_FINISH_SEEK,
	DIAGNOSTICS_MEDIACODEC_STAGE_RECORD_OUTPUT,
	DIAGNOSTICS_MEDIACODEC_STAGE_UNREF_FRAME,
	DIAGNOSTICS_MEDIACODEC_STAGE_UNLOCK_FRAME_MUTEX
};

struct Player {
	// Lifecycle-owned configuration and terminal state.
	struct PlayerMetaState {
		int interrupt;
		int errorCode;
		int seekAnyFrame;
		int audioEnabled;
		unsigned int diagnosticsId;
	} meta;

	// Demux owns the descriptor/range state while holding controlMutex.
	struct PlayerFileState {
		int fd;
		long start;
		long end;
		long total;
		int cancelSeek;
		pthread_cond_t controlCond;
		pthread_mutex_t controlMutex;
	} file;

	// JNI bridge objects are created by the lifecycle facade and reused by workers.
	struct PlayerBridgeState {
		jobject native;
		Bridge * methods; // Immutable after init, before any worker starts.
	} bridge;

	// Container and codec contexts are initialized and destroyed by the lifecycle facade.
	struct PlayerAvState {
		AVFormatContext * format;
		int audioStreamIndex;
		int videoStreamIndex;
		AVCodecContext * audioContext;
		AVCodecContext * videoContext;
		// Immutable after init: presentation rotation, clockwise, separate from coded dimensions.
		int videoRotation;
		AVRational videoSampleAspectRatio;
		int64_t timelineOffsetMs;

		struct {
			int initialized;
			int probeRequired;
			int probeThreadStarted;
			pthread_t probeThread;
			int64_t declaredMs __attribute__((aligned(8)));
			int64_t effectiveMs __attribute__((aligned(8)));
		} duration;
	} av;

	// Demux coordinates worker generations; each decoder owns its frame mutex.
	struct PlayerDecodeState {
		struct {
			int finished;
			int threadStarted;
			pthread_t thread;
			pthread_mutex_t readMutex;
			pthread_cond_t flowCond;
			pthread_mutex_t flowMutex;
			uint64_t generation __attribute__((aligned(8)));
			// Atomic: a flushed demux/decoder transaction must commit before playback reads resume.
			int seekPending;
			// readMutex distinguishes playback demux from initialization and seek probing.
			int readingForPlayback;
			int buffering;
			uint64_t bufferingSerial;
			int64_t bufferingReportTime;
		} packets;

		struct {
			int threadStarted;
			pthread_t thread;
			pthread_mutex_t frameMutex;
			int diagnosticsStage;
		} audio;

		struct {
			int threadStarted;
			pthread_t thread;
			pthread_mutex_t frameMutex;
			int diagnosticsStage;
			uint64_t diagnosticsFrameSerial __attribute__((aligned(8)));
			int64_t diagnosticsFramePosition __attribute__((aligned(8)));
		} video;
	} decode;

	// Playback completion and pause state are serialized by finishMutex.
	struct PlayerPlaybackState {
		int playing;
		int pausedSeekState;
		pthread_cond_t finishCond;
		pthread_mutex_t finishMutex;
	} play;

	// Audio pipeline state is owned by player_audio.c.
	struct PlayerAudioState {
		struct {
			SLObjectItf outputMix;
			SLObjectItf player;
			SLPlayItf play;
			SLAndroidSimpleBufferQueueItf queue;
			SLVolumeItf volume;
		} sl;

		BlockingQueue packetQueue;
		int finished;
		int resampleSampleRate;
		uint64_t resampleChannels;
		int localVolume;
		int boostDb;
		int bufferNeedEnqueueAfterDecode;
		BlockingQueue bufferQueue;
		AudioBuffer * buffer;
		struct {
			AudioBuffer * buffer;
			int offset;
			int size;
		} outputChunks[AUDIO_OUTPUT_QUEUE_CAPACITY];
		int outputChunkHead;
		int outputChunkCount;
		int outputRestartPending;
		int64_t outputProgressTime;
		SLmillisecond outputPlayPosition;
		SLuint32 outputPlayIndex;
		int outputRecoveryAttempts;
		int outputRecoveryFailed;
		pthread_cond_t sleepCond;
		pthread_cond_t bufferCond;
		pthread_mutex_t sleepBufferMutex;
	} audio;

	// Video output, software decode and MediaCodec share the video lock contract.
	struct PlayerVideoState {
		BlockingQueue packetQueue;
		int finished;
		int hardwareAccelerationRequested;
		int hardwareDecoderActive;
		int hardwareDecoderFailed;
		int hardwareSurfaceInitialized;
		int hardwareDecodeErrors;
		// Decoder thread, protected by sleepDrawMutex; independent of diagnostic capture.
		int64_t hardwareLastFramePresentedAt;
		// Owned by the video worker under frameMutex. Returned BEFORE flush/codec replacement.
		AVFrame * hardwareOutput[HARDWARE_OUTPUT_CAPACITY];
		int hardwareOutputCount;
		int hardwareDraining;
		int hardwareDecoderEof;
		int64_t hardwareOutputSlot;
		int hardwareOutputSpeed;
		int64_t hardwareDecodedPosition;
		int64_t hardwareLateSince;
		int64_t hardwareLastCatchup;
		int64_t hardwareCatchupScanAt;
		int64_t hardwareCatchupTarget;
		int hardwareCatchingUp;
		int64_t hardwarePumpReportAt;
		uint64_t hardwareCadenceDrops;
		uint64_t hardwareSupersededDrops;
		uint64_t hardwareCatchups;
		uint64_t hardwarePacketsSkipped;
		jobject activeSurface;
		jobject pendingSurface;
		int64_t pendingSurfaceGeneration __attribute__((aligned(8)));
		int pendingSurfaceWidth;
		int pendingSurfaceHeight;
		int surfaceRequestPending;
		int surfaceWidth;
		int surfaceHeight;
		pthread_mutex_t surfaceMutex;
		pthread_cond_t sleepCond;
		pthread_mutex_t sleepDrawMutex;
		pthread_cond_t queueCond;
		pthread_mutex_t queueMutex;
		BufferQueue * bufferQueue;
		int drawThreadStarted;
		pthread_t drawThread;
		ANativeWindow * window;
		int format;
		int softwareOutputLevel;
		// Controller fields are owned by video.frameMutex; epochs are atomic.
		VideoLoadControl softwareLoad;
		unsigned int softwareRateRevision;
		unsigned int softwareObservedRateRevision;
		unsigned int softwareOutputEpoch;
		int softwareSlowConversions;
		int softwareDecoderDiscardActive;
		int64_t softwareDecoderDiscardStartedAt __attribute__((aligned(8)));
		int softwareSeekFastActive;
		int softwareSeekFastPackets;
		int softwareSeekFastFrames;
		int64_t softwareSeekFastTargetPosition __attribute__((aligned(8)));
		int64_t softwareSeekFastRestorePosition __attribute__((aligned(8)));
		int64_t softwareSeekFastStartedAt __attribute__((aligned(8)));

		struct {
			uint8_t * data;
			int width;
			int height;
			int size;
			int dataSize;
			uint64_t frameGeneration;
		} lastBuffer;
	} video;

	// Cross-stream clocks and seek recovery state are committed by player_seek.c.
	struct PlayerSyncState {
		int playbackSpeed;
		int64_t audioPosition;
		int64_t videoPosition;
		int audioPositionNotSync;
		int videoPositionNotSync;
		int64_t startTime;
		int64_t pausedPosition;
		int64_t lastDrawTimes[2];
		int seekFirstVideoPacketPending;
		int seekDiscardBeforeTarget;
		int64_t seekTargetPosition;

		struct {
			int audioWorkFrame;
			int videoWorkFrame;
			int drawWorkFrame;
		} skip;
	} sync;
};

// The stop flag is read by workers and the OpenSL callback outside their individual locks.
// Relaxed access is sufficient: ownership cleanup is ordered by mutexes and pthread_join.
static inline int playerIsInterrupted(const Player * player) {
	return __atomic_load_n(&player->meta.interrupt, __ATOMIC_RELAXED);
}
static inline void playerInterrupt(Player * player) {
	__atomic_store_n(&player->meta.interrupt, 1, __ATOMIC_RELAXED);
}

struct Bridge {
	jmethodID methodOnSeek;
	jmethodID methodOnMessage;
	jmethodID methodOnPlaybackComplete;
	jmethodID methodOnNetworkBuffering;
	jmethodID methodOnDurationChanged;
	jmethodID methodOnSurfaceApplied;
	jmethodID methodOnCrashTrace;
	jmethodID methodFindHardwareVideoDecoder;
};

struct PacketHolder {
	AVPacket * packet;
	int type;
	uint64_t generation;
};

struct AudioBuffer {
	uint8_t * buffer;
	int size;
	int index;
	int pendingChunks;
	int frameSize;
	int64_t position;
	int64_t divider;
};

struct VideoFrameExtra {
	unsigned int outputEpoch;
	int width;
	int height;
	int64_t position;
};

struct ScaleHolder {
	int bufferSize;
	uint8_t * scaleBuffer;
	uint8_t * scaleData[4];
	int scaleLinesize[4];
};

JavaVM * playerGetJavaVM(void);
int playerReadVideoRotation(const AVStream * stream);
int playerGetSkipFlag(int * flag);
void playerSetSkipFlag(int * flag, int value);
void playerApplyPlaying(Player * player, int playing);
int playerVideoCanDecode(Player * player);
int playerVideoCanPresent(Player * player);
void playerVideoSetPausedSeekPending(Player * player, int pending);
int playerVideoMarkPausedSeekFrameQueued(Player * player);
void playerVideoCompletePausedSeekFrame(Player * player);
void playerVideoCompleteSeekAtEof(Player * player, JNIEnv * env, uint64_t generation);
void playerSetDiagnosticsAudioStage(Player * player, int stage);
void playerSetDiagnosticsMediaCodecStage(Player * player, int stage, int64_t framePosition);
Bridge * playerObtainBridge(Player * player, JNIEnv * env);

// Stable codes consumed by VideoPlayer.NativeBridge.onCrashTrace.
typedef enum {
	VIDEO_CRASH_OUTPUT_BEGIN = 1,
	VIDEO_CRASH_OUTPUT_BACKEND = 2,
	VIDEO_CRASH_SEEK_REQUEST = 3,
	VIDEO_CRASH_REWIND_BEGIN = 4,
	VIDEO_CRASH_REWIND_RESULT = 5,
	VIDEO_CRASH_SEEK_RESULT = 6,
	VIDEO_CRASH_BACKEND_FALLBACK = 7,
} VideoCrashEvent;
void playerRecordCrashEvent(JNIEnv * env, Player * player, VideoCrashEvent event, int64_t value, int detail);
void playerCloseAndFreeCodecContext(AVCodecContext ** context);
void playerCloseAndFreeVideoCodecContext(Player * player, AVCodecContext ** context);
void playerPacketQueueFreeCallback(void * data);
void playerMarkStreamFinished(Player * player, int video);
int playerDecodeFrame(Player * player, int video, AVCodecContext * context, const PacketHolder * holder, AVFrame * frame,
		int * packetSent);
PacketHolder * playerCreateSurfaceRequestPacketHolder(void);
void playerLogDestroyStage(Player * player, const char * stage);
void playerNotifyDurationChanged(Player * player, int64_t duration);
void playerReportPlaybackError(Player * player);

#endif // PLAYER_INTERNAL_H

package com.mishiranu.dashchan.media.compression;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.Metadata;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.muxer.BufferInfo;
import androidx.media3.muxer.Muxer;
import androidx.media3.muxer.MuxerException;
import androidx.media3.muxer.SeekableMuxerOutput;
import androidx.media3.muxer.WebmMuxer;
import com.google.common.collect.ImmutableList;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;

@UnstableApi
final class WebmOutput implements Muxer.Factory {
	@Override public Muxer create(String path) throws MuxerException {
		try {
			WebmMuxer muxer = new WebmMuxer.Builder(SeekableMuxerOutput.of(path)).build();
			return new Muxer() {
				private byte[] opusHeader;

				@Override public int addTrack(Format format) throws MuxerException {
					// WebmMuxer 1.11.1 requires a language when writing each track header.
					if (format.language == null || format.language.isEmpty()) {
						format = format.buildUpon().setLanguage(C.LANGUAGE_UNDETERMINED).build();
					}
					if (MimeTypes.AUDIO_OPUS.equals(format.sampleMimeType)) {
						try {
							if (format.initializationData.isEmpty()) throw new IOException("Missing Opus codec data");
							opusHeader = WebmOpusHeaders.identificationHeader(format.initializationData.get(0));
							format = format.buildUpon().setInitializationData(
									List.of(WebmOpusHeaders.reserveTrackHeaderSpace(opusHeader))).build();
						} catch (IOException e) {
							throw new MuxerException("Invalid WebM Opus codec data", e);
						}
					}
					return muxer.addTrack(format);
				}

				@Override public void writeSampleData(int trackId, ByteBuffer data, BufferInfo info)
						throws MuxerException {
					muxer.writeSampleData(trackId, data, info);
				}

				@Override public void addMetadataEntry(Metadata.Entry entry) {
					// Media3 1.11.1's WebmMuxer throws for every metadata entry.
				}

				@Override public void close() throws MuxerException {
					muxer.close();
					if (opusHeader != null) {
						try {
							WebmOpusHeaders.finalizeTrack(path, opusHeader);
						} catch (IOException e) {
							throw new MuxerException("Cannot finalize the WebM Opus track", e);
						}
					}
				}
			};
		} catch (IOException e) {
			throw new MuxerException("Cannot open WebM output", e);
		}
	}

	@Override public ImmutableList<String> getSupportedSampleMimeTypes(@C.TrackType int trackType) {
		return switch (trackType) {
			case C.TRACK_TYPE_VIDEO -> ImmutableList.of(MimeTypes.VIDEO_VP8, MimeTypes.VIDEO_VP9);
			case C.TRACK_TYPE_AUDIO -> ImmutableList.of(MimeTypes.AUDIO_OPUS, MimeTypes.AUDIO_VORBIS);
			default -> ImmutableList.of();
		};
	}
}

package ru.mailcloud.web;

import android.content.Context;
import android.media.MediaFormat;
import android.os.Handler;

import androidx.annotation.Nullable;
import androidx.media3.common.Format;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.Renderer;
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector;
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer;
import androidx.media3.exoplayer.video.VideoRendererEventListener;

import java.util.ArrayList;
import java.util.function.IntSupplier;

/**
 * Applies user-requested rotation in the hardware decoder's output-surface
 * configuration. Unlike Media3 video Effects, this does not run an OpenGL
 * transformation for every decoded frame.
 */
@UnstableApi
final class ManualRotationRenderersFactory extends DefaultRenderersFactory {

    private final IntSupplier manualRotationDegrees;

    ManualRotationRenderersFactory(Context context, IntSupplier manualRotationDegrees) {
        super(context);
        this.manualRotationDegrees = manualRotationDegrees;
    }

    @Override
    protected void buildVideoRenderers(
            Context context,
            int extensionRendererMode,
            MediaCodecSelector mediaCodecSelector,
            boolean enableDecoderFallback,
            Handler eventHandler,
            VideoRendererEventListener eventListener,
            long allowedVideoJoiningTimeMs,
            ArrayList<Renderer> out) {

        MediaCodecVideoRenderer.Builder builder =
                new MediaCodecVideoRenderer.Builder(context)
                        .setCodecAdapterFactory(getCodecAdapterFactory())
                        .setMediaCodecSelector(mediaCodecSelector)
                        .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
                        .setEnableDecoderFallback(enableDecoderFallback)
                        .setEventHandler(eventHandler)
                        .setEventListener(eventListener)
                        .setMaxDroppedFramesToNotify(MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY);

        out.add(new ManualRotationVideoRenderer(builder, manualRotationDegrees));
    }

    private static final class ManualRotationVideoRenderer extends MediaCodecVideoRenderer {

        private final IntSupplier manualRotationDegrees;

        ManualRotationVideoRenderer(
                MediaCodecVideoRenderer.Builder builder,
                IntSupplier manualRotationDegrees) {
            super(builder);
            this.manualRotationDegrees = manualRotationDegrees;
        }

        @Override
        protected MediaFormat getMediaFormat(
                Format format,
                String codecMimeType,
                CodecMaxValues codecMaxValues,
                float codecOperatingRate,
                boolean deviceNeedsNoPostProcessWorkaround,
                int tunnelingAudioSessionId) {

            MediaFormat mediaFormat = super.getMediaFormat(
                    format,
                    codecMimeType,
                    codecMaxValues,
                    codecOperatingRate,
                    deviceNeedsNoPostProcessWorkaround,
                    tunnelingAudioSessionId);

            mediaFormat.setInteger(
                    MediaFormat.KEY_ROTATION,
                    combinedRotation(format.rotationDegrees, manualRotationDegrees.getAsInt()));
            return mediaFormat;
        }

        @Override
        protected void onOutputFormatChanged(Format format, @Nullable MediaFormat mediaFormat) {
            Format rotatedFormat = format.buildUpon()
                    .setRotationDegrees(
                            combinedRotation(format.rotationDegrees, manualRotationDegrees.getAsInt()))
                    .build();
            super.onOutputFormatChanged(rotatedFormat, mediaFormat);
        }

        private static int combinedRotation(int encodedRotation, int manualRotation) {
            int value = (encodedRotation + manualRotation) % 360;
            return value < 0 ? value + 360 : value;
        }
    }
}

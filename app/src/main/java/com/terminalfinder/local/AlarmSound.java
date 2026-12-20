package com.terminalfinder.local;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

final class AlarmSound implements AutoCloseable {
    private static final int SAMPLE_RATE = 22050;
    private static final short[] SIGNAL = buildSignal();

    private final AudioTrack track;

    AlarmSound() {
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setSampleRate(SAMPLE_RATE)
                        .build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(SIGNAL.length * Short.BYTES)
                .build();
        try {
            if (track.write(SIGNAL, 0, SIGNAL.length) != SIGNAL.length
                    || track.setLoopPoints(0, SIGNAL.length, -1) != AudioTrack.SUCCESS) {
                throw new IllegalStateException("Alarm signal could not be loaded");
            }
            track.play();
            if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                throw new IllegalStateException("Alarm playback did not start");
            }
        } catch (RuntimeException error) {
            track.release();
            throw error;
        }
    }

    private static short[] buildSignal() {
        int duration = SAMPLE_RATE / 4;
        int gap = SAMPLE_RATE / 10;
        int ramp = SAMPLE_RATE / 100;
        short[] signal = new short[SAMPLE_RATE];
        int[] frequencies = {960, 1450};
        for (int tone = 0; tone < frequencies.length; tone++) {
            int start = tone * (duration + gap);
            double step = 2 * Math.PI * frequencies[tone] / SAMPLE_RATE;
            for (int i = 0; i < duration; i++) {
                double envelope = Math.min(1.0, (double) Math.min(i, duration - i - 1) / ramp);
                signal[start + i] = (short) (Short.MAX_VALUE * 0.92 * envelope * Math.sin(step * i));
            }
        }
        return signal;
    }

    @Override public void close() {
        try {
            track.stop();
        } finally {
            track.release();
        }
    }
}

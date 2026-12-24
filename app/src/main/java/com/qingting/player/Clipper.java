package com.qingting.player;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.IntConsumer;

/** 剪辑：解码选中的一段，加淡入淡出，存成新的 M4A。原文件不会改动。请在后台线程调用。 */
final class Clipper {
    private static final long WAIT_US = 10_000;

    private Clipper() {}

    interface Pcm {
        /** samples 为交错的 16 位采样，count 是有效长度。 */
        void data(short[] samples, int count, int channels, int rate, long timeUs) throws IOException;
    }

    /** 解码 [startUs, endUs) 附近的内容。 */
    static void decode(Context c, Uri uri, long startUs, long endUs, AtomicBoolean cancel, Pcm sink)
            throws IOException {
        MediaExtractor in = new MediaExtractor();
        MediaCodec codec = null;
        try {
            in.setDataSource(c, uri, null);
            MediaFormat format = null;
            for (int i = 0; i < in.getTrackCount() && format == null; i++) {
                MediaFormat f = in.getTrackFormat(i);
                String mime = f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.startsWith("audio/")) {
                    in.selectTrack(i);
                    format = f;
                }
            }
            if (format == null) throw new IOException("no audio");
            codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME));
            codec.configure(format, null, null, 0);
            codec.start();
            if (startUs > 0) in.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC);

            int rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE);
            int channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
            boolean isFloat = false, fed = false;
            short[] buf = new short[8192];
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (!cancel.get()) {
                if (!fed) {
                    int i = codec.dequeueInputBuffer(WAIT_US);
                    if (i >= 0) {
                        int n = in.readSampleData(codec.getInputBuffer(i), 0);
                        long t = in.getSampleTime();
                        if (n < 0 || t >= endUs) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            fed = true;
                        } else {
                            codec.queueInputBuffer(i, 0, n, t, 0);
                            in.advance();
                        }
                    }
                }
                int o = codec.dequeueOutputBuffer(info, WAIT_US);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat f = codec.getOutputFormat();
                    rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE);
                    channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT);
                    int enc = f.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            ? f.getInteger(MediaFormat.KEY_PCM_ENCODING) : AudioFormat.ENCODING_PCM_16BIT;
                    if (enc != AudioFormat.ENCODING_PCM_16BIT && enc != AudioFormat.ENCODING_PCM_FLOAT) {
                        throw new IOException("pcm " + enc);
                    }
                    isFloat = enc == AudioFormat.ENCODING_PCM_FLOAT;
                } else if (o >= 0) {
                    ByteBuffer b = codec.getOutputBuffer(o).order(ByteOrder.nativeOrder());
                    b.position(info.offset).limit(info.offset + info.size);
                    int n = info.size / (isFloat ? 4 : 2);
                    if (buf.length < n) buf = new short[n];
                    if (isFloat) {
                        for (int k = 0; k < n; k++) {
                            buf[k] = (short) Math.max(-32768, Math.min(32767, Math.round(b.getFloat() * 32767)));
                        }
                    } else {
                        b.asShortBuffer().get(buf, 0, n);
                    }
                    if (n > 0) sink.data(buf, n, channels, rate, info.presentationTimeUs);
                    boolean end = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    codec.releaseOutputBuffer(o, false);
                    if (end) return;
                }
            }
        } catch (RuntimeException e) {   // 各家解码器出错时抛的类型不一
            throw new IOException(e);
        } finally {
            if (codec != null) codec.release();
            in.release();
        }
    }

    /** 逐步填充 peaks（0 到 1），每填一批调用一次 progress。 */
    static void peaks(Context c, Song s, float[] peaks, AtomicBoolean cancel, Runnable progress)
            throws IOException {
        long total = Math.max(1, s.duration * 1000);
        int[] last = {0};
        decode(c, s.uri(), 0, Long.MAX_VALUE, cancel, (pcm, n, ch, rate, t) -> {
            int at = 0;
            for (int i = 0; i < n; i += ch) {
                long us = t + (long) (i / ch) * 1_000_000 / rate;
                at = (int) Math.min(peaks.length - 1, us * peaks.length / total);
                peaks[at] = Math.max(peaks[at], Math.abs(pcm[i]) / 32768f);
            }
            if (at - last[0] >= peaks.length / 25) {
                last[0] = at;
                progress.run();
            }
        });
        progress.run();
    }

    /** 剪出一段并放进媒体库，返回新文件。取消时返回 null。 */
    static Uri save(Context c, Song s, String name, long startMs, long endMs, boolean fadeIn,
                    boolean fadeOut, AtomicBoolean cancel, IntConsumer percent) throws IOException {
        String file = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_") + ".m4a";
        if (Build.VERSION.SDK_INT < 29) {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_MUSIC), "清听剪辑");
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("mkdir");
            File f = new File(dir, file);
            for (int i = 2; f.exists(); i++) f = new File(dir, file.replace(".m4a", " (" + i + ").m4a"));
            boolean ok = false;
            try (ParcelFileDescriptor fd = ParcelFileDescriptor.open(f,
                    ParcelFileDescriptor.MODE_CREATE | ParcelFileDescriptor.MODE_READ_WRITE)) {
                ok = encode(c, s, fd, startMs * 1000, endMs * 1000, fadeIn, fadeOut, cancel, percent);
            } finally {
                if (!ok) f.delete();
            }
            if (!ok) return null;
            MediaScannerConnection.scanFile(c, new String[]{f.getPath()}, null, null);
            return Uri.fromFile(f);
        }
        ContentResolver r = c.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Audio.Media.DISPLAY_NAME, file);
        v.put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4");
        v.put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/清听剪辑");
        v.put(MediaStore.Audio.Media.IS_PENDING, 1);
        Uri out = r.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, v);
        if (out == null) throw new IOException("insert");
        boolean ok = false;
        try (ParcelFileDescriptor fd = r.openFileDescriptor(out, "rw")) {
            ok = encode(c, s, fd, startMs * 1000, endMs * 1000, fadeIn, fadeOut, cancel, percent);
        } finally {
            if (!ok) r.delete(out, null, null);
        }
        if (!ok) return null;
        ContentValues done = new ContentValues();
        done.put(MediaStore.Audio.Media.IS_PENDING, 0);
        r.update(out, done, null, null);
        return out;
    }

    private static boolean encode(Context c, Song s, ParcelFileDescriptor fd, long startUs, long endUs,
                                  boolean fadeIn, boolean fadeOut, AtomicBoolean cancel,
                                  IntConsumer percent) throws IOException {
        Encoder enc = new Encoder(fd, startUs, endUs, fadeIn, fadeOut, percent);
        try {
            decode(c, s.uri(), startUs, endUs, cancel, enc);
            if (cancel.get()) return false;
            enc.finish();
            return true;
        } catch (RuntimeException e) {
            throw new IOException(e);
        } finally {
            enc.release();
        }
    }

    private static final class Encoder implements Pcm {
        final long startUs, endUs, fadeUs;
        final boolean fadeIn, fadeOut;
        final MediaMuxer muxer;
        final IntConsumer percent;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        MediaCodec codec;
        int track = -1, channels, step, rate;
        long written;           // 已送入编码器的帧数
        boolean muxing;
        boolean ended;          // 编码器已给出最后一块
        ByteBuffer pending;     // 等待编码的 PCM

        Encoder(ParcelFileDescriptor fd, long startUs, long endUs, boolean fadeIn, boolean fadeOut,
                IntConsumer percent) throws IOException {
            this.startUs = startUs;
            this.endUs = endUs;
            this.fadeIn = fadeIn;
            this.fadeOut = fadeOut;
            this.percent = percent;
            fadeUs = Math.min(2_000_000, (endUs - startUs) / 2);
            muxer = new MediaMuxer(fd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        }

        private void open(int inChannels, int inRate) throws IOException {
            channels = Math.min(2, inChannels);
            step = (inRate + 47_999) / 48_000;   // AAC 最高 48 kHz，高解析音源按整数倍降采样
            rate = inRate / step;
            MediaFormat f = MediaFormat.createAudioFormat("audio/mp4a-latm", rate, channels);
            f.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            f.setInteger(MediaFormat.KEY_BIT_RATE, rate < 32_000 ? 64_000 * channels : 128_000 * channels);
            codec = MediaCodec.createEncoderByType("audio/mp4a-latm");
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            codec.start();
            pending = ByteBuffer.allocate(4096 * channels).order(ByteOrder.nativeOrder());
        }

        @Override
        public void data(short[] pcm, int n, int ch, int inRate, long timeUs) throws IOException {
            if (codec == null) open(ch, inRate);
            int frames = n / ch;
            for (int i = 0; i + step <= frames; i += step) {
                long us = timeUs + (long) i * 1_000_000 / inRate;
                if (us < startUs) continue;
                if (us >= endUs) break;
                float gain = 1;
                if (fadeIn) gain = Math.min(gain, (us - startUs) / (float) fadeUs);
                if (fadeOut) gain = Math.min(gain, (endUs - us) / (float) fadeUs);
                for (int k = 0; k < channels; k++) {
                    int sum = 0;
                    for (int j = 0; j < step; j++) sum += pcm[(i + j) * ch + k];
                    pending.putShort((short) (sum / step * gain));
                }
                if (!pending.hasRemaining()) push(false);
            }
            percent.accept((int) Math.max(0, Math.min(99, (timeUs - startUs) * 100 / (endUs - startUs))));
        }

        private void push(boolean end) throws IOException {
            pending.flip();
            do {
                int i = codec.dequeueInputBuffer(WAIT_US);
                if (i >= 0) {
                    ByteBuffer b = codec.getInputBuffer(i);
                    int n = Math.min(b.remaining(), pending.remaining());
                    int limit = pending.limit();
                    pending.limit(pending.position() + n);
                    b.put(pending);
                    pending.limit(limit);
                    boolean last = end && !pending.hasRemaining();
                    codec.queueInputBuffer(i, 0, n, written * 1_000_000 / rate,
                            last ? MediaCodec.BUFFER_FLAG_END_OF_STREAM : 0);
                    written += n / (2 * channels);
                    if (last) end = false;
                }
                drain(0);
            } while (pending.hasRemaining() || end);
            pending.clear();
        }

        /** 返回 true 表示编码全部结束。 */
        private boolean drain(long wait) {
            while (!ended) {
                int o = codec.dequeueOutputBuffer(info, wait);
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.getOutputFormat());
                    muxer.start();
                    muxing = true;
                } else if (o >= 0) {
                    boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                    if (info.size > 0 && !config) muxer.writeSampleData(track, codec.getOutputBuffer(o), info);
                    codec.releaseOutputBuffer(o, false);
                    if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) ended = true;
                } else {
                    return false;
                }
            }
            return true;
        }

        void finish() throws IOException {
            if (codec == null) throw new IOException("empty");
            push(true);
            long limit = System.currentTimeMillis() + 10_000;
            while (!drain(WAIT_US)) {
                if (System.currentTimeMillis() > limit) throw new IOException("encoder timeout");
            }
            muxer.stop();
            muxing = false;
            percent.accept(100);
        }

        void release() {
            if (codec != null) codec.release();
            try {
                if (muxing) muxer.stop();
            } catch (RuntimeException ignored) {
                // 半途而废的文件，外面会删掉
            }
            muxer.release();
        }
    }
}
